"""Prepares Starai's secondary-physics art (rig stage 6). Version 1.

  bow    Cuts the red bow from the master into five pieces: the knot (anchored to the collar), her right
         and left loops, her right and left tails. Pixels are copied exactly from the master, so at rest
         the pieces reproduce the original. Each loop is extended a few pixels under the knot and each
         tail under the knot and its loop (hidden at rest), so nothing opens up when they move.
         The knit hidden under the loops and tails is rebuilt as its own patch layer
         (outfits/painter_coat/bow_under.png): the turtleneck's ribs run vertically, so each column is
         continued from the knit just below the bow (mirrored), with its shading interpolated between the
         knit above and below. The approved body layer (under_hair.png) is not changed.
  cloth  Masks for the coat's lower front panels and sleeves (outfits/painter_coat/cloth_*.png): which
         pixels belong to each moving cloth region. The front edges are found row by row (the coat's
         lit edge ends where its shadow on the skirt begins); hands and thighs (skin) are never part of a
         region; the outer sides include a margin of empty background so the edge moves with its
         anti-aliasing intact.

  earrings  Paints the earrings' own copy out of the layers under them (body, crown, front locks), so a
         swinging star leaves no ghost.
  solid  Fixes the body layer's pale enclosed parts below the neck (skirt stripes, button highlights), which the
         background removal had made partly transparent (see clean_under.py step 5).

Usage (repo root):  python3 art/starai-rig/tools/secondary.py [solid] [earrings] [bow] [cloth] [--preview]
"""
import os
import sys

import cv2
import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage as ndi

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
MASTER = "base/base_painter_coat.png"
BODY = "outfits/painter_coat/under_hair.png"

# ---- the bow (canvas pixels, read off the master) ----
BOW_BOX = (460, 505, 606, 612)            # x0, y0, x1, y1
KNOT = (521, 523, 542, 551)               # x0, y0, x1, y1 (exclusive)
CENTER_X = 531.5
# loop above / tail below: the line along each loop's lower outline, (x, y) to (x, y)
SPLIT = {"r": ((470, 564), (521, 547)), "l": ((541, 547), (596, 564))}
PIVOTS = {"knot": (531.5, 537), "loop_r": (522, 536), "loop_l": (541, 536), "tail_r": (523, 548), "tail_l": (539, 548)}


def load_rgb(path):
    return np.array(Image.open(os.path.join(ROOT, path)).convert("RGB")).astype(np.float32)


def save_rgba(rgb, alpha, path):
    out = np.dstack([np.clip(rgb, 0, 255), np.clip(alpha, 0, 1) * 255]).astype(np.uint8)
    Image.fromarray(out, "RGBA").save(os.path.join(ROOT, path))


def lum(rgb):
    return rgb.mean(-1)


def bow_masks(master):
    H, W = master.shape[:2]
    x0, y0, x1, y1 = BOW_BOX
    box = np.zeros((H, W), bool)
    box[y0:y1, x0:x1] = True
    R, G, B = master[..., 0], master[..., 1], master[..., 2]
    red = (R - np.maximum(G, B) > 35) & (R > 80) & box
    red = ndi.binary_opening(red, iterations=1)
    lab, n = ndi.label(red)
    sizes = ndi.sum(red, lab, range(1, n + 1))
    red = np.isin(lab, 1 + np.flatnonzero(sizes > 200))
    # the dark outline around the red: darker than the knit, next to red
    outline = (lum(master) < 36) & ndi.binary_dilation(red, iterations=3) & box
    bow = ndi.binary_fill_holes(red | outline)
    bow = ndi.binary_opening(bow, iterations=1) | red
    gy, gx = np.mgrid[0:H, 0:W]
    kx0, ky0, kx1, ky1 = KNOT
    knot = bow & (gx >= kx0) & (gx < kx1) & (gy >= ky0) & (gy < ky1)
    pieces = {"knot": knot}
    for side in ("r", "l"):
        (ax, ay), (bx, by) = SPLIT[side]
        below = (gy - ay) * (bx - ax) - (gx - ax) * (by - ay) > 0          # under the split line
        if bx < ax:
            below = ~below
        half = (gx < CENTER_X) if side == "r" else (gx >= CENTER_X)
        rest = bow & half & ~knot
        pieces["loop_" + side] = rest & ~below
        pieces["tail_" + side] = rest & below
    # the outline's soft outer edge (2 px) goes with the nearest piece, so no ghost outline stays behind
    names = list(pieces)
    lab = np.zeros((H, W), np.int32)
    for k, nm in enumerate(names, 1):
        lab[pieces[nm]] = k
    ring = ndi.binary_dilation(bow, iterations=2) & box & ~bow
    _, (iy, ix) = ndi.distance_transform_edt(lab == 0, return_indices=True)
    near = lab[iy, ix]
    for k, nm in enumerate(names, 1):
        pieces[nm] = pieces[nm] | (ring & (near == k))
    bow = bow | ring
    return bow, pieces


def extend(master, own, into, px):
    """The piece continued under 'into' (what covers it at rest) by up to px pixels, colour inpainted."""
    grow = ndi.binary_dilation(own, iterations=px) & into & ~own
    img = master.astype(np.uint8)
    hole = grow.astype(np.uint8) * 255
    # inpaint only from the piece itself: hide everything else
    work = img.copy()
    other = ~(own | grow)
    work[other] = 0
    known = own.astype(np.uint8)
    filled = cv2.inpaint(work, hole, 4, cv2.INPAINT_TELEA)
    # TELEA can pull in zeros from the hidden surroundings near the edge: re-fill those from the nearest own pixel
    _, (iy, ix) = ndi.distance_transform_edt(~own, return_indices=True)
    near = master[iy, ix]
    out = master.copy()
    f = filled.astype(np.float32)
    dark = f.mean(-1) < 0.6 * near.mean(-1)
    f[dark] = near[dark]
    out[grow] = f[grow]
    del known
    return out, own | grow


def knit_fill(body_rgb, hole, bow):
    """Rebuilds the knit inside 'hole': each column mirrored from the knit below the whole bow, its
    shading interpolated between the nearest knit above and below (bow pixels never used)."""
    H, W = hole.shape
    ys, xs = np.where(hole)
    known = (~bow).astype(np.float32)
    kb = cv2.GaussianBlur(body_rgb * known[..., None], (0, 0), 2.0) / np.maximum(cv2.GaussianBlur(known, (0, 0), 2.0), 1e-3)[..., None]
    tex = body_rgb.copy()
    target = body_rgb.copy()
    for x in range(xs.min(), xs.max() + 1):
        rows = np.flatnonzero(hole[:, x])
        if len(rows) == 0:
            continue
        sx = int(np.clip(x, 474, 592))           # stay on the sweater (coat lapels beyond)
        brows = np.flatnonzero(bow[:, x] | bow[:, sx])
        b = max(rows.max(), brows.max())
        a = min(rows.min(), brows.min())
        for y in rows:
            tex[y, x] = body_rgb[min(H - 1, b + (b - y) + 1), sx]
        top, bot = kb[a - 2, x], kb[b + 2, x]
        u = (rows - (a - 2)) / float((b + 2) - (a - 2))
        target[rows, x] = top[None] * (1 - u[:, None]) + bot[None] * u[:, None]
    m = hole.astype(np.float32)
    tex_low = cv2.GaussianBlur(tex * m[..., None], (0, 0), 4.0) / np.maximum(cv2.GaussianBlur(m, (0, 0), 4.0), 1e-3)[..., None]
    tg = cv2.GaussianBlur(target * m[..., None], (0, 0), 3.0) / np.maximum(cv2.GaussianBlur(m, (0, 0), 3.0), 1e-3)[..., None]
    out = body_rgb.copy()
    out[hole] = (tex - tex_low + tg)[hole]
    return out


def build_bow(preview):
    master = load_rgb(MASTER)
    body = np.array(Image.open(os.path.join(ROOT, BODY)).convert("RGBA")).astype(np.float32)
    bow, P = bow_masks(master)
    print("bow pixels", int(bow.sum()), {k: int(v.sum()) for k, v in P.items()})
    loops = P["loop_r"] | P["loop_l"]
    for side in ("r", "l"):
        lp, tl = "loop_" + side, "tail_" + side
        rgb, m = extend(master, P[lp], P["knot"], 8)
        save_rgba(rgb, m, f"parts/acc_bow_loop_{side}.png")
        rgb, m = extend(master, P[tl], P["knot"] | loops, 7)
        save_rgba(rgb, m, f"parts/acc_bow_tail_{side}.png")
    save_rgba(master, P["knot"], "parts/acc_bow_knot.png")
    hole = loops | P["tail_r"] | P["tail_l"]
    filled = knit_fill(body[..., :3], hole, bow)
    save_rgba(filled, hole, "outfits/painter_coat/bow_under.png")
    if preview:
        x0, y0, x1, y1 = 440, 480, 630, 640
        S = 4
        a = master[y0:y1, x0:x1]
        b = body[..., :3].copy()
        b[hole] = filled[hole]
        b = b[y0:y1, x0:x1]
        tint = master.copy()
        cols = {"knot": (255, 220, 0), "loop_r": (0, 160, 255), "loop_l": (0, 255, 120), "tail_r": (255, 0, 200), "tail_l": (255, 120, 0)}
        for k, c in cols.items():
            tint[P[k]] = tint[P[k]] * 0.35 + np.array(c) * 0.65
        t = tint[y0:y1, x0:x1]
        row = np.clip(np.hstack([a, t, b]), 0, 255).astype(np.uint8)
        im = Image.fromarray(row).resize((row.shape[1] * S, row.shape[0] * S), Image.NEAREST)
        im.save("/tmp/s6/bow_prep.png")
    return P


# ---- cloth regions ----
def front_edge(L, y_lo, y_hi, est, side):
    """x of the coat's front edge per row: the lit edge ends where the cast shadow (L < 34) begins.
    side 'r' (her right, viewer's left): coat is left of the edge; 'l': coat is right of it."""
    xs = {}
    for y in range(y_lo, y_hi + 1):
        e = int(round(np.interp(y, *zip(*est))))
        win = L[y, e - 18:e + 18]
        dark = np.flatnonzero(win < 34)
        if len(dark) == 0:
            continue
        xs[y] = (e - 18 + dark[0]) if side == "r" else (e - 18 + dark[-1] + 1)
    ys = np.array(sorted(xs))
    vals = np.array([xs[y] for y in ys], np.float32)
    med = ndi.median_filter(vals, size=9)
    sm = ndi.gaussian_filter1d(med, 3)
    full = np.interp(np.arange(y_lo, y_hi + 1), ys, sm)
    return full


def build_cloth(preview):
    master = load_rgb(MASTER)
    body = np.array(Image.open(os.path.join(ROOT, BODY)).convert("RGBA"))
    alpha = body[..., 3] > 0
    H, W = alpha.shape
    L = lum(master)
    R, G, B = master[..., 0], master[..., 1], master[..., 2]
    skin = ndi.binary_dilation((R > 95) & (R - B > 30) & (R - G > 12), iterations=2)
    gy, gx = np.mgrid[0:H, 0:W]

    def poly(points):
        im = Image.new("L", (W, H), 0)
        ImageDraw.Draw(im).polygon([tuple(p) for p in points], fill=255)
        return np.array(im) > 0

    regions = {}
    # front edges, rough estimates (y, x) read off the master, refined row by row
    e_r = front_edge(L, 1000, 1440, [(1000, 452), (1060, 441), (1150, 429), (1250, 415), (1340, 400), (1440, 386)], "r")
    e_l = front_edge(L, 1000, 1440, [(1000, 588), (1060, 595), (1150, 604), (1250, 620), (1340, 626), (1440, 636)], "l")
    yy = np.arange(1000, 1441)
    inside_r = np.zeros((H, W), bool)
    inside_l = np.zeros((H, W), bool)
    for y, xr, xl in zip(yy, e_r, e_l):
        inside_r[y, :int(round(xr))] = True
        inside_l[y, int(round(xl)):] = True
    not_sleeve_r = gx >= 248
    not_sleeve_l = gx <= 778
    regions["coat_hem_r"] = inside_r & not_sleeve_r & ~skin & (gx > 150)
    regions["coat_hem_l"] = inside_l & not_sleeve_l & ~skin & (gx < 880)
    # outer margins: empty background beside the hem's outer sides (no hands: skin excluded)
    regions["coat_hem_r"] |= poly([(150, 1260), (250, 1260), (250, 1445), (150, 1445)]) & ~alpha & ~skin
    regions["coat_hem_l"] |= poly([(775, 1260), (880, 1260), (880, 1445), (775, 1445)]) & ~alpha & ~skin
    # sleeves: from above the elbow to the cuff's lower edge, plus background margin outside
    sl_r = poly([(20, 880), (262, 880), (250, 990), (247, 1080), (245, 1262), (20, 1262)])
    sl_l = poly([(1004, 880), (764, 880), (776, 990), (778, 1080), (781, 1265), (1004, 1265)])
    regions["coat_sleeve_r"] = sl_r & ~skin
    regions["coat_sleeve_l"] = sl_l & ~skin
    regions["coat_hem_r"] &= ~regions["coat_sleeve_r"]
    regions["coat_hem_l"] &= ~regions["coat_sleeve_l"]
    # her hands hang in front of the coat: cloth passes behind them
    hands = (R > 95) & (R - B > 30) & (R - G > 12) & ((gx < 215) | (gx > 810)) & (gy > 1240)
    Image.fromarray(ndi.binary_dilation(hands, iterations=1).astype(np.uint8) * 255).save(
        os.path.join(ROOT, "outfits/painter_coat/cloth_front.png"))
    for k, m in regions.items():
        m = ndi.binary_opening(m, iterations=1) | (m & ~alpha)
        regions[k] = m
        Image.fromarray(m.astype(np.uint8) * 255).save(os.path.join(ROOT, f"outfits/painter_coat/cloth_{k}.png"))
        print(k, int(m.sum()), "px")
    if preview:
        v = master.copy() * 0.55
        cols = {"coat_hem_r": (0, 120, 255), "coat_hem_l": (0, 220, 120), "coat_sleeve_r": (255, 120, 0), "coat_sleeve_l": (255, 0, 160)}
        for k, c in cols.items():
            v[regions[k]] = v[regions[k]] * 0.5 + np.array(c) * 0.5
        Image.fromarray(v[860:1460].astype(np.uint8)).save("/tmp/s6/cloth_masks.png")
        z = np.hstack([master[1040:1440, 360:470], v[1040:1440, 360:470], master[1040:1440, 560:670], v[1040:1440, 560:670]])
        Image.fromarray(z.astype(np.uint8)).resize((z.shape[1] * 2, z.shape[0] * 2), Image.NEAREST).save("/tmp/s6/cloth_edges.png")
    return regions


def build_solid():
    """Applies clean_under.py's interior fix to the current body layer (the later eye clean-up kept its
    alpha): light parts enclosed by the figure below the neck become solid again, colour from the master."""
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    from rigutil import background_colour, interior_keep
    master = load_rgb(MASTER)
    body = np.array(Image.open(os.path.join(ROOT, BODY)).convert("RGBA"))
    keep = interior_keep(master, background_colour(master), 700)
    fix = keep & (body[..., 3] < 255)
    body[fix, :3] = np.clip(master[fix], 0, 255).astype(np.uint8)
    body[fix, 3] = 255
    Image.fromarray(body, "RGBA").save(os.path.join(ROOT, BODY))
    print("body layer: enclosed pixels made solid again:", int(fix.sum()))


EARRING_UNDER = ["outfits/painter_coat/under_hair.png", "parts/hair_crown_back.png",
                 "parts/hair_front_lock_r.png", "parts/hair_front_lock_l.png"]


def build_earrings():
    """Removes the copy of each earring from the layers under it (clean_under.py step 3 had kept the original
    there while the earrings were still): each layer is painted in from its own pixels around the earring,
    so a swinging star leaves no ghost behind. At rest the earring layer covers the spot."""
    region = np.zeros((1536, 1024), bool)
    for side in ("r", "l"):
        a = np.array(Image.open(os.path.join(ROOT, f"parts/acc_earring_{side}.png")))[..., 3]
        region |= ndi.binary_dilation(a > 8, iterations=2)
    for f in EARRING_UNDER:
        im = np.array(Image.open(os.path.join(ROOT, f)).convert("RGBA"))
        hit = region & (im[..., 3] > 0)
        if not hit.any():
            continue
        bgr = np.ascontiguousarray(im[..., :3])
        hole = (hit | (region & (im[..., 3] < 128))).astype(np.uint8) * 255
        filled = cv2.inpaint(bgr, hole, 4, cv2.INPAINT_NS)
        im[hit, :3] = filled[hit]
        Image.fromarray(im, "RGBA").save(os.path.join(ROOT, f))
        print(f"earring copy painted out of {f}: {int(hit.sum())} px")


def main():
    args = sys.argv[1:]
    preview = "--preview" in args
    todo = [a for a in args if not a.startswith("--")] or ["solid", "earrings", "bow", "cloth"]
    os.makedirs("/tmp/s6", exist_ok=True)
    if "solid" in todo:
        build_solid()
    if "earrings" in todo:
        build_earrings()
    if "bow" in todo:
        build_bow(preview)
    if "cloth" in todo:
        build_cloth(preview)


if __name__ == "__main__":
    main()
