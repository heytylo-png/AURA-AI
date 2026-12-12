"""The cozy cardigan's own face rig: hair pieces, what lies under them, blink lids and mouth shapes. Version 1.

The cardigan master's face and hair are drawn differently from the painter coat's (strand by strand), so
they get their own pieces, cut from base/base_cardigan.png by the same standards as the coat:

  cut     Hair segmentation like tools/cut_hair.py (the owner's segmentation diagram): ahoge (found by shape),
          bangs, her right and left front locks, side tufts, crown (static). Hair is dark, low-saturation
          colour; her eyes (below each upper lash line) and brows (long, nearly flat dark lines in the brow band)
          are kept out, so the bang strands that cross her brows and run between her eyes go with the bangs
          (the coat needed a separate pass for that, tools/eyes.py). Zones start rough; the cuts between pieces
          move onto the dark outlines between strands (watershed), neighbours overlap by a few soft pixels.
          Writes tools/masks/cardigan_hair_*.png and tools/cardigan_hair_jobs.json: one cloud job (tight mask:
          the moving strands only) that paints what is under them (forehead, temples, the brows and eyelids
          under the strands, inner hair, background), with her eyes, brows and earrings outside the mask.
  build   After the cloud job (reads outfits/cardigan/under_accessories.png from tools/cardigan.py): merges what lies under the hair into the cardigan body (the master and the
          rebuilt accessory areas are kept everywhere else; the original hair kept under seams and roots),
          writes the hair pieces (soft V2 edges), the static crown included.
  lids    Blink lids for the cardigan's eyes (tools/blink_lids.py's method: lids painted onto her open eyes,
          states closing / half / closed), geometry traced from this master.
  mouth   The coat's approved talking mouth shapes (small, open, oo, wide), placed on the cardigan's lips at her
          face's scale, lip line painted out under them.

Run from the repo root: python3 art/starai-rig/tools/cardigan_face.py cut|build|lids|mouth
"""
import json
import os
import sys

import cv2
import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage as ndi

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from rigutil import background_colour, figure_alpha, soften  # noqa: E402

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
MASTER = "base/base_cardigan.png"
OUT = "outfits/cardigan"
MASKS = "tools/masks"

ZONES = {
    "front_lock_r": [(398, 200), (447, 200), (452, 280), (445, 345), (405, 345), (398, 280)],
    "front_lock_l": [(598, 195), (648, 195), (658, 280), (652, 340), (612, 340), (604, 280)],
    "bangs_center": [(430, 95), (618, 95), (645, 200), (615, 300), (440, 300), (405, 200)],
    "side_tuft_r": [(400, 165), (330, 175), (262, 250), (250, 330), (268, 420), (330, 455), (410, 455), (400, 345),
                    (398, 280), (398, 200)],
    "side_tuft_l": [(648, 160), (700, 165), (775, 245), (795, 300), (775, 400), (720, 455), (650, 455), (652, 340),
                    (658, 280), (648, 195)],
}
MOVING = ["ahoge", "bangs_center", "front_lock_r", "front_lock_l", "side_tuft_r", "side_tuft_l"]
AHOGE_AREA = (262, 0, 565, 205)
# the top of each eye's upper lash line (canvas x, y): below it is the eye itself, never hair
LASH_TOP = {"r": [(403, 276), (420, 270), (445, 268), (470, 272), (490, 279), (502, 292), (504, 318)],
            "l": [(536, 300), (540, 289), (550, 279), (566, 271), (590, 265), (610, 262), (626, 263), (641, 268),
                  (652, 276), (656, 300)]}
COLOURS = {"ahoge": (220, 30, 45), "bangs_center": (240, 210, 40), "front_lock_r": (245, 140, 40),
           "front_lock_l": (110, 200, 70), "side_tuft_r": (40, 200, 210), "side_tuft_l": (50, 110, 230),
           "crown_back": (150, 70, 210)}


def P(*p):
    return os.path.join(ROOT, *p)


def poly_mask(shape, pts):
    m = Image.new("L", (shape[1], shape[0]), 0)
    ImageDraw.Draw(m).polygon([tuple(p) for p in pts], fill=255)
    return np.array(m) > 0


def line_open(mask, angles, length):
    m8 = mask.astype(np.uint8)
    acc = np.zeros(mask.shape, bool)
    c = length // 2
    for ang in angles:
        k = np.zeros((length, length), np.uint8)
        dx, dy = np.cos(np.radians(ang)), np.sin(np.radians(ang))
        cv2.line(k, (int(round(c - dx * c)), int(round(c - dy * c))), (int(round(c + dx * c)), int(round(c + dy * c))), 1, 1)
        acc |= cv2.morphologyEx(m8, cv2.MORPH_OPEN, k) > 0
    return acc


# her brows, traced along each stroke (canvas x, y); the brow is the dark pixels within a few px of it
BROWS = {"r": [(416, 249), (440, 251), (465, 255), (493, 262)],
         "l": [(547, 258), (565, 251), (585, 246), (606, 242), (612, 244)]}
EYE_BOX = {"r": (400, 255, 510, 322), "l": (528, 250, 665, 318)}


def eye_mask(master):
    """Each eye: its whites and iris (one connected shape), grown to take the lashes, up to the upper lash line."""
    H, W = master.shape[:2]
    rgb = master.astype(np.uint8)
    hsv = cv2.cvtColor(rgb, cv2.COLOR_RGB2HSV).astype(int)
    L = master.astype(int).mean(-1)
    white = (L > 200) & (hsv[..., 1] < 40)
    iris = (hsv[..., 0] >= 5) & (hsv[..., 0] <= 25) & (hsv[..., 1] > 150) & (hsv[..., 2] > 60)
    pupil_ring = (L < 70)
    gy, gx = np.mgrid[0:H, 0:W]
    out = np.zeros((H, W), bool)
    for side, (x0, y0, x1, y1) in EYE_BOX.items():
        box = np.zeros((H, W), bool)
        box[y0:y1, x0:x1] = True
        m = ndi.binary_closing((white | iris) & box, iterations=3)
        lab, n = ndi.label(m)
        if n:
            sizes = ndi.sum(m, lab, range(1, n + 1))
            m = lab == 1 + int(np.argmax(sizes))
        m = ndi.binary_fill_holes(m | (ndi.binary_fill_holes(ndi.binary_dilation(m, iterations=3)) & pupil_ring))
        m = ndi.binary_dilation(m, iterations=5)                       # lashes and lid lines around it
        xs, ys = zip(*LASH_TOP[side])
        top = np.interp(gx, xs, ys)
        cols = np.flatnonzero(m.any(0))
        span = (gx >= cols.min()) & (gx <= cols.max()) & (gx >= xs[0]) & (gx <= xs[-1])
        bottom = np.full(W, -1)
        bottom[cols] = [np.flatnonzero(m[:, c]).max() for c in cols]
        between = span & (gy >= top) & (gy <= bottom[None, :])
        out |= (m | between) & box
    return out


def lash_mask(shape):
    """Each eye's whole opening with its upper lash and outer flick: the outline the blink lids use
    (tools/blink_lids.py EYES_CARDIGAN), so the lash stays with the eye (never in a hair piece) and the
    closed lid covers all of it."""
    from blink_lids import EYES_CARDIGAN, catmull
    m = np.zeros(shape, np.uint8)
    for spec in EYES_CARDIGAN.values():
        pts = np.round(catmull(spec["open"], closed=True)).astype(np.int32)
        cv2.fillPoly(m, [pts], 1)
    return ndi.binary_dilation(m > 0, iterations=1)


def brow_mask(dark):
    H, W = dark.shape
    out = np.zeros((H, W), bool)
    for pts in BROWS.values():
        line = np.zeros((H, W), np.uint8)
        cv2.polylines(line, [np.array(pts, np.int32)], False, 1, 1, cv2.LINE_8)
        near = ndi.distance_transform_edt(line == 0) <= 4.5
        out |= near & dark
        out |= ndi.distance_transform_edt(line == 0) <= 1.5      # the stroke itself, even where it is paler
    return out


def segment(master):
    H, W = master.shape[:2]
    rgb = master.astype(int)
    lum = rgb.mean(-1)
    sat = rgb.max(-1) - rgb.min(-1)
    yy, xx = np.mgrid[0:H, 0:W]
    hair = (yy < 470) & (xx > 240) & (xx < 810) & (lum < 118) & (sat < 75)
    hair &= ~((yy > 392) & (xx > 455) & (xx < 615))                 # turtleneck
    hair &= ~((yy > 430) & (xx > 440) & (xx < 630))
    ear = np.zeros((H, W), bool)
    for side in ("r", "l"):
        a = np.array(Image.open(P(OUT, f"acc_earring_{side}.png")))[..., 3] > 20
        ear |= ndi.binary_dilation(a, iterations=1)
    eyes = eye_mask(master) | lash_mask((H, W))
    brows = brow_mask((lum < 80) & ~eyes)
    features = ndi.binary_dilation(eyes | brows, iterations=1)
    hair &= ~features & ~ear
    hair = ndi.binary_closing(hair, iterations=1) & ~features & ~ear

    # ahoge by shape: thin strands standing out above the crown
    disk = np.hypot(*np.mgrid[-9:10, -9:10]) <= 9
    body = ndi.binary_opening(hair, structure=disk)
    x0, y0, x1, y1 = AHOGE_AREA
    area = np.zeros((H, W), bool)
    area[y0:y1, x0:x1] = True
    ahoge = hair & ~body & area & ~((yy > 118) & (xx > 345))
    lab, n = ndi.label(ndi.binary_dilation(ahoge, iterations=2))
    sizes = ndi.sum(ahoge, lab, range(1, n + 1))
    keep = [i + 1 for i, s_ in enumerate(sizes) if s_ >= max(sizes) * 0.25] if n else []
    ahoge &= np.isin(lab, keep)

    rest = hair & ~ahoge
    markers = np.zeros((H, W), np.int16)
    allowed = {}
    for i, name in enumerate(ZONES, start=1):
        poly = poly_mask((H, W), ZONES[name])
        markers[rest & ndi.binary_erosion(poly, iterations=10)] = i
        allowed[i] = ndi.binary_dilation(poly, iterations=16)
    crown_id = len(ZONES) + 1
    crown_seed = rest & ((yy < 92) | ((yy > 380) & (xx > 380) & (xx < 700) & ~((xx > 445) & (xx < 625))))
    markers[crown_seed & (markers == 0)] = crown_id
    elev = (255 - np.clip(ndi.gaussian_filter(lum.astype(float), 0.8), 0, 255)).astype(np.uint8)
    elev[~rest] = 255
    labels = ndi.watershed_ift(elev, markers).astype(np.int16)
    zone_first = np.zeros((H, W), np.int16)
    taken = np.zeros((H, W), bool)
    for i, name in enumerate(ZONES, start=1):
        m = rest & poly_mask((H, W), ZONES[name]) & ~taken
        zone_first[m] = i
        taken |= m
    zone_first[rest & ~taken] = crown_id
    for i in range(1, crown_id):
        bad = (labels == i) & ~allowed[i]
        labels[bad] = zone_first[bad]
    labels[~rest] = 0
    fix = (labels <= 0) & rest
    labels[fix] = zone_first[fix]
    for i in range(1, crown_id + 1):
        m = labels == i
        lab_i, n_i = ndi.label(m)
        if n_i > 1:
            sz = ndi.sum(m, lab_i, range(1, n_i + 1))
            for j, s_ in enumerate(sz, start=1):
                if s_ < 60:
                    isl = lab_i == j
                    ring = ndi.binary_dilation(isl, iterations=2) & ~isl & rest
                    vals = labels[ring]
                    vals = vals[vals > 0]
                    if len(vals):
                        labels[isl] = np.bincount(vals).argmax()
    pieces = {"ahoge": ahoge}
    for i, name in enumerate(ZONES, start=1):
        pieces[name] = labels == i
    pieces["crown_back"] = labels == crown_id
    return pieces, hair | ahoge, features, ear


def cut():
    master = np.array(Image.open(P(MASTER)).convert("RGB"))
    H, W = master.shape[:2]
    pieces, hair_all, features, ear = segment(master)
    os.makedirs(P(MASKS), exist_ok=True)
    moving = np.zeros((H, W), bool)
    for n in MOVING:
        moving |= pieces[n]
    # the cloud job paints only here: the moving strands, grown a little, never her eyes, brows or earrings
    fill = ndi.binary_dilation(moving, iterations=4) & ~features & ~ear
    Image.fromarray((fill * 255).astype(np.uint8)).save(P(MASKS, "cardigan_hair_moving.png"))
    Image.fromarray((moving * 255).astype(np.uint8)).save(P(MASKS, "cardigan_hair_moving_exact.png"))
    lab = np.zeros((H, W), np.uint8)
    for k, n in enumerate(["ahoge"] + list(ZONES) + ["crown_back"], start=1):
        lab[pieces[n]] = k
    Image.fromarray(lab).save(P(MASKS, "cardigan_hair_labels.png"))
    jobs = {
        "about": "What lies behind the cardigan Starai's moving hair (tools/cardigan_face.py cut). The masked area (the moving strands) is repainted as what would show if they swung away; everything else is the master unchanged.",
        "source": MASTER,
        "crop": [250, 0, 810, 560],
        "preview_box": [250, 0, 810, 560],
        "regions": {},
        "grow": 3,
        "feather": 1,
        "style": "This is Starai, an anime illustration with black hair and warm amber-gold eyes. Repaint only the transparent (masked) area. Keep the exact same art style, line weight, colours and lighting as the rest of the picture so the change blends in invisibly. Do not change anything outside the mask.",
        "jobs": [{
            "piece": "cardigan_under_hair",
            "mask_file": f"{MASKS}/cardigan_hair_moving.png",
            "out": f"{OUT}/under_hair_raw.png",
            "full_canvas": True,
            "prompt": "Remove the loose front and side hair strands in the masked area and paint what is underneath them: her bare forehead and temples (smooth warm skin, no strands), her eyebrows and eyelid creases continued naturally where strands crossed them, the tops of her ears, a short smooth inner layer of the same black hair hugging her head that ends higher up than the removed strands, and the plain flat light-gray background around her head. No loose strands, no bangs, no ahoge in the masked area. Keep her eyes, eyebrows and earrings exactly as they are."
        }]}
    with open(P("tools", "cardigan_hair_jobs.json"), "w") as f:
        json.dump(jobs, f, indent=2)
        f.write("\n")
    info = {n: int(m.sum()) for n, m in pieces.items()}
    print("pieces:", info, "| cloud mask px:", int(fill.sum()))
    over = master.astype(float).copy()
    for n, m in pieces.items():
        over[m] = over[m] * 0.35 + np.array(COLOURS[n]) * 0.65
    over[features] = over[features] * 0.4 + np.array((255, 255, 255)) * 0.6
    Image.fromarray(over.clip(0, 255).astype(np.uint8)).crop((220, 0, 820, 520)).resize((1200, 1040), Image.LANCZOS).save(
        P("previews", "cardigan_hair_segmentation.png"))


def bridge_brows(img, painted, master):
    """Where strands crossed a brow, the brow is continued along its own direction: each painted pixel in a
    brow's band takes the colour of the nearest unpainted band pixel at the same distance from the brow line."""
    H, W = painted.shape
    out = img.copy()
    gy, gx = np.mgrid[0:H, 0:W]
    for pts in BROWS.values():
        P0 = np.array(pts, float)
        seg_t, seg_d = np.full((H, W), np.inf), np.zeros((H, W))
        best = np.full((H, W), np.inf)
        acc = 0.0
        for (ax, ay), (bx, by) in zip(P0[:-1], P0[1:]):
            vx, vy = bx - ax, by - ay
            L = np.hypot(vx, vy)
            ux, uy = vx / L, vy / L
            t = np.clip((gx - ax) * ux + (gy - ay) * uy, 0, L)
            px, py = ax + t * ux, ay + t * uy
            dist = np.hypot(gx - px, gy - py)
            sgn = np.sign((gx - ax) * (-uy) + (gy - ay) * ux)
            better = dist < best
            best[better] = dist[better]
            seg_t[better] = (acc + t)[better]
            seg_d[better] = (sgn * dist)[better]
            acc += L
        band = best <= 6.5
        todo = band & painted
        if not todo.any():
            continue
        src = band & ~painted
        dq = np.round(seg_d).astype(int)
        for d in np.unique(dq[todo]):
            row_src = src & (dq == d)
            row_todo = todo & (dq == d)
            if not row_src.any():
                continue
            ts, tt = seg_t[row_src], seg_t[row_todo]
            o = np.argsort(ts)
            ys, xs = np.nonzero(row_src)
            ys, xs = ys[o], xs[o]
            k = np.clip(np.searchsorted(ts[o], tt), 0, len(o) - 1)
            k2 = np.clip(k - 1, 0, len(o) - 1)
            nearer = np.abs(ts[o][k2] - tt) < np.abs(ts[o][k] - tt)
            k = np.where(nearer, k2, k)
            ty, tx = np.nonzero(row_todo)
            out[ty, tx] = master[ys[k], xs[k]]
    return out


def build():
    """Merges what lies under the moving hair into the cardigan body and writes the hair pieces."""
    master = np.array(Image.open(P(MASTER)).convert("RGB")).astype(np.float32)
    raw = np.array(Image.open(P(OUT, "under_hair_raw.png")).convert("RGB")).astype(np.float32)
    body = np.array(Image.open(P(OUT, "under_accessories.png")).convert("RGBA")).astype(np.float32)
    H, W = master.shape[:2]
    pieces, hair_all, features, ear = segment(master.astype(np.uint8))
    bg = background_colour(master)
    fig_a, unmixed = figure_alpha(master, bg, keep_outline=True)
    moving = np.zeros((H, W), bool)
    for n in MOVING:
        moving |= pieces[n]
    fill = np.array(Image.open(P(MASKS, "cardigan_hair_moving.png"))) > 127
    # keep the original hair under every seam (piece meets piece or crown): if pieces part, hair shows
    lab = np.zeros((H, W), np.int16)
    for k, n in enumerate(["ahoge"] + list(ZONES) + ["crown_back"], start=1):
        lab[pieces[n]] = k
    seam = np.zeros((H, W), bool)
    for dy, dx in ((0, 1), (1, 0), (1, 1), (1, -1)):
        a2 = np.roll(np.roll(lab, -dy, 0), -dx, 1)
        seam |= (lab > 0) & (a2 > 0) & (lab != a2)
    # (only where what lies beneath is hair too: across her forehead and brows the painted skin is right)
    keep = ndi.binary_dilation(seam, iterations=4) & hair_all & (raw.mean(-1) < 90)
    # only what the moving pieces cover (with their soft edges): next to them the original art stays, which
    # is also exactly what shows there when the hair moves
    covered = ndi.binary_dilation(moving, iterations=1) | (ndi.binary_dilation(moving, iterations=3) & hair_all)
    use = fill & covered & ~keep & ~ear & ~features
    # the painted area: brows continued where strands crossed them; faint grey ghosts next to the
    # background made background again
    painted = raw.copy()
    painted = bridge_brows(painted, use & ~features, master)
    a_raw, un_raw = figure_alpha(painted, bg, keep_outline=True)
    hsv = cv2.cvtColor(np.clip(painted, 0, 255).astype(np.uint8), cv2.COLOR_RGB2HSV).astype(int)
    ghost = use & (np.abs(painted - bg).max(-1) < 48) & (hsv[..., 1] < 40)
    lab_g, n_g = ndi.label(ghost)
    a_raw[ghost] = 0.0
    w = cv2.GaussianBlur(use.astype(np.float32), (0, 0), 1.2) * use.astype(np.float32)
    w = np.maximum(w, use.astype(np.float32) * 0.999)
    w = cv2.GaussianBlur(w, (0, 0), 0.8)
    new = body.copy()
    new[..., :3] = body[..., :3] * (1 - w[..., None]) + un_raw * w[..., None]
    new[..., 3] = body[..., 3] * (1 - w) + a_raw * 255 * w
    Image.fromarray(np.clip(new, 0, 255).astype(np.uint8), "RGBA").save(P(OUT, "under.png"))
    print("body: painted in under the moving hair:", int(use.sum()), "px; ghosts cleared:", int(ghost.sum()), "px")

    # hair pieces: the master's hair (V2 edges), filled in behind the earrings, soft overlap with neighbours
    base8 = np.clip(master, 0, 255).astype(np.uint8)
    ear_big = np.zeros(ear.shape, bool)                  # each earring with its soft gold edge
    for side in ("r", "l"):
        a = np.array(Image.open(P(OUT, f"acc_earring_{side}.png")))[..., 3]
        ear_big |= ndi.binary_dilation(a > 5, iterations=3)
    for n in MOVING:
        m = pieces[n]
        rgb = unmixed.copy()
        filled = m.copy()
        hole = ear_big & ndi.binary_fill_holes(m | ear_big) & ndi.binary_dilation(m, iterations=6)
        if hole.sum() > 20:
            ip = cv2.inpaint(base8, (hole * 255).astype(np.uint8), 5, cv2.INPAINT_TELEA).astype(np.float32)
            ok = hole & (ip.mean(-1) < 120)
            rgb[ok] = ip[ok]
            filled |= ok
            m = m & ~hole                                 # no earring-tinted hair left in the piece
        grown = ndi.binary_dilation(filled, iterations=1) | (ndi.binary_dilation(filled, iterations=3) & hair_all)
        alpha = soften(grown, blur=0.8) * np.where(filled & ~m, 1.0, fig_a)
        Image.fromarray(np.dstack([np.clip(rgb, 0, 255), np.clip(alpha, 0, 1) * 255]).astype(np.uint8), "RGBA").save(
            P(OUT, f"hair_{n}.png"))
        print(f"hair_{n}: {int(m.sum())} px (+{int((filled & ~m).sum())} behind an earring)")
    split_hook_hair()
    exact_rest(master)


def split_hook_hair():
    """The hair over each earring's hook comes out of its piece into its own layer (drawn above the earring,
    moving with its piece): exactly those pixels, so piece + layer are the piece again at rest."""
    for side, owners in (("r", ("hair_front_lock_r", "hair_side_tuft_r")), ("l", ("hair_front_lock_l",))):
        mpath = P(MASKS, f"cardigan_hook_hair_{side}.png")
        if not os.path.exists(mpath):           # from the static rig's hair-over-hook layer (tools/cardigan.py)
            a = np.array(Image.open(P(OUT, f"occ_hair_over_earring_{side}.png")))[..., 3]
            Image.fromarray(((a > 20) * 255).astype(np.uint8)).save(mpath)
        zone = ndi.binary_dilation(np.array(Image.open(mpath)) > 127, iterations=3)
        for o in owners:
            whole = np.array(Image.open(P(OUT, f"{o}.png"))).astype(np.float32)
            bit = whole.copy()
            bit[..., 3] *= zone
            f = P(OUT, f"hair_over_earring_{side}_{o.replace('hair_', '')}.png")
            if bit[..., 3].max() < 1:
                if os.path.exists(f):
                    os.remove(f)
                continue
            whole[..., 3] *= ~zone
            Image.fromarray(np.clip(whole, 0, 255).astype(np.uint8), "RGBA").save(P(OUT, f"{o}.png"))
            Image.fromarray(np.clip(bit, 0, 255).astype(np.uint8), "RGBA").save(f)
    for side in ("r", "l"):
        old = P(OUT, f"occ_hair_over_earring_{side}.png")
        if os.path.exists(old):
            os.remove(old)


def exact_rest(master):
    """Under the hair pieces' soft edges the body takes the colour that makes 'hair over body' equal the
    master at rest (solved per pixel; only where the body is solid and the hair only partly covers it)."""
    body = np.array(Image.open(P(OUT, "under.png")).convert("RGBA")).astype(np.float32)
    A = np.zeros(master.shape[:2], np.float32)
    Ppm = np.zeros_like(master)
    files = [f"hair_{n}.png" for n in ["side_tuft_r", "side_tuft_l", "front_lock_r", "front_lock_l"]]
    files += sorted(f for f in os.listdir(P(OUT)) if f.startswith("hair_over_earring_"))
    files += ["hair_bangs_center.png", "hair_ahoge.png"]
    for fn in files:
        im = np.array(Image.open(P(OUT, fn))).astype(np.float32)
        a = im[..., 3] / 255.0
        Ppm = im[..., :3] * a[..., None] + Ppm * (1 - a[..., None])
        A = a + A * (1 - a)
    above = np.zeros(A.shape, bool)                       # what is drawn over the hair at rest: the earrings
    for side in ("r", "l"):
        a = np.array(Image.open(P(OUT, f"acc_earring_{side}.png")))[..., 3]
        above |= ndi.binary_dilation(a > 5, iterations=3)
    # wherever no hair covers it at rest, the body is exactly the approved static body
    static = np.array(Image.open(P(OUT, "under_accessories.png")).convert("RGBA")).astype(np.float32)
    bare = A <= 0.02
    body[bare] = static[bare]
    # the body before the edge solve: what the blink lids are painted from (plain skin around the eyes)
    Image.fromarray(np.clip(body, 0, 255).astype(np.uint8), "RGBA").save(P(OUT, "under_clean.png"))
    ring = (A > 0.02) & (A < 0.97) & (body[..., 3] > 240) & ~above
    u = (master - Ppm) / np.maximum(1 - A, 1e-3)[..., None]
    body[ring, :3] = np.clip(u[ring], 0, 255)
    Image.fromarray(np.clip(body, 0, 255).astype(np.uint8), "RGBA").save(P(OUT, "under.png"))
    print("body: solved under the hair's soft edges so the rest pose is the master:", int(ring.sum()), "px")


# hair pivots and bends: the coat's standards, placed at each cardigan piece's root
HAIR_SPECS = {
    "hair_side_tuft_r": {"pivot": [395, 182], "bend": {"start": 15, "length": 265, "curve": 1.6}},
    "hair_side_tuft_l": {"pivot": [655, 176], "bend": {"start": 15, "length": 250, "curve": 1.6}},
    "hair_front_lock_r": {"pivot": [425, 208], "bend": {"start": 10, "length": 145, "curve": 1.5}},
    "hair_front_lock_l": {"pivot": [619, 208], "bend": {"start": 10, "length": 155, "curve": 1.5}},
    "hair_bangs_center": {"pivot": [532, 110], "bend": {"start": 25, "length": 185, "curve": 1.6},
                          "tip_bend": {"from": 0.45, "curve": 1.4}},
    "hair_ahoge": {"pivot": [500, 62], "bend": {"start": 0, "length": 250, "curve": 1.2}},
}


def write_pose():
    """Turns the static cardigan pose into the animated one (draft): face states, hair pieces, body regions."""
    path_pose = P("rig", "poses", "cardigan_front.json")
    pose = json.load(open(path_pose))
    old = {L["id"]: L for L in pose["layers"]}
    by = lambda i: old[i]
    lay = [by("body")]
    for k in ("acc_bow_tail_r", "acc_bow_tail_l", "acc_bow_loop_r", "acc_bow_loop_l", "acc_bow_knot", "acc_pendant", "acc_satchel"):
        lay.append(by(k))
    sat = by("acc_satchel")
    for k in ("acc_tassel_red", "acc_tassel_cream"):
        L = dict(by(k))
        L.update(hangs_from="acc_satchel", hangs_from_pivot=sat["pivot"])
        lay.append(L)
    lay += [by("occ_strap_end"), by("occ_arm_r")]
    for st in ("closing", "half", "closed"):
        lay.append({"id": f"eyes_{st}", "file": f"{OUT}/face_blink_{st}.png", "parent": "head", "state": ["eyes", st],
                    "label": f"Blink: {st} (lids painted on her open eyes, tools/blink_lids.py cardigan)"})
    for st in ("small", "open", "oo", "wide"):
        lay.append({"id": f"mouth_{st}", "file": f"{OUT}/face_mouth_{st}.png", "parent": "head", "state": ["mouth", st],
                    "label": f"Talking mouth: {st} (the coat's approved shape on her lips, tools/mouth_shapes.py cardigan)"})
    labels = {"hair_side_tuft_r": "Hair: her right side tuft", "hair_side_tuft_l": "Hair: her left side tuft",
              "hair_front_lock_r": "Hair: her right front lock", "hair_front_lock_l": "Hair: her left front lock",
              "hair_bangs_center": "Hair: bangs, with the strands that cross her brows", "hair_ahoge": "Hair: ahoge"}
    for k in ("hair_side_tuft_r", "hair_side_tuft_l", "hair_front_lock_r", "hair_front_lock_l"):
        lay.append(dict(id=k, file=f"{OUT}/{k}.png", parent="head", label=labels[k], **HAIR_SPECS[k]))
    lay += [by("acc_earring_r"), by("acc_earring_l")]
    # the hair over each earring's hook (split out of its piece by build): drawn above the earring, moves with it
    for side, owners in (("r", ("hair_front_lock_r", "hair_side_tuft_r")), ("l", ("hair_front_lock_l",))):
        for o in owners:
            f = f"{OUT}/hair_over_earring_{side}_{o.replace('hair_', '')}.png"
            if not os.path.exists(P(f)):
                continue
            lay.append(dict(id=f"hair_over_earring_{side}_{o.replace('hair_', '')}", file=f, parent="head", follows=o,
                            label=f"The bit of {labels[o].lower()} over her {'right' if side == 'r' else 'left'} earring's hook: drawn above the earring, moves with its piece",
                            **HAIR_SPECS[o]))
    for k in ("hair_bangs_center", "hair_ahoge"):
        lay.append(dict(id=k, file=f"{OUT}/{k}.png", parent="head", label=labels[k], **HAIR_SPECS[k]))
    pose["layers"] = lay
    pose["body"] = {
        "about": "Measured on the cardigan master (rig/body/body.json says how much it moves). The head (face, hair pieces, earrings) is rigid on its neck; the torso carries the breath fully above full_above_y and fades to nothing at still_below_y.",
        "head": {"neck_point": [532, 425], "chin_y": 412, "hair_end_y": 470, "neck_x": [462, 605], "blend_px": 70, "side_blend_px": 60},
        "torso": {"full_above_y": 470, "still_below_y": 1060, "hip_pivot": [515, 1100]},
        "shoulders": {"points": [[335, 520], [722, 520]], "radius_px": 85}}
    pose["validation"]["attachments"] = [
        {"piece": "acc_pendant", "to": "body", "to_mask": f"{MASKS}/cardigan_chain.png", "what": "its bail on the necklace chain", "within_px": 3},
        {"piece": "acc_satchel", "to": "occ_strap_end", "what": "its ring on the strap", "within_px": 3},
        {"piece": "acc_tassel_red", "to": "acc_satchel", "what": "its link on the satchel's buckle", "within_px": 3},
        {"piece": "acc_tassel_cream", "to": "acc_satchel", "what": "its clasp on the satchel", "within_px": 3}]
    m8 = np.array(Image.open(P(MASTER)).convert("RGB"))
    hv = cv2.cvtColor(m8, cv2.COLOR_RGB2HSV).astype(int)
    chain = (hv[..., 0] >= 8) & (hv[..., 0] <= 32) & (hv[..., 1] > 80) & (hv[..., 2] > 90)
    box = np.zeros(chain.shape, bool)
    box[482:600, 440:640] = True
    pend = np.array(Image.open(P(OUT, "acc_pendant.png")))[..., 3] > 20
    chain &= box & ~ndi.binary_dilation(pend, iterations=1)
    Image.fromarray((chain * 255).astype(np.uint8)).save(P(MASKS, "cardigan_chain.png"))
    pose["view"] = [180, 0, 860, 680]
    pose["views"] = {"head": [180, 0, 860, 680], "upper": [112, 0, 912, 1120], "full": [64, 0, 960, 1536],
                     "face": [380, 180, 680, 406], "lowerface": [440, 320, 620, 410]}
    pose["about"] = ("DRAFT (rig stage 7, winter): the cozy cardigan, front pose, from its approved master (tools/cardigan.py, "
                     "tools/cardigan_face.py). Its own hair pieces, blink lids and mouth placement (its face is drawn "
                     "differently from the painter coat's); the same engine, presets, blink and speech timing.")
    with open(path_pose, "w") as f:
        json.dump(pose, f, indent=2)
        f.write("\n")
    print("pose written:", len(lay), "layers")


if __name__ == "__main__":
    step = sys.argv[1] if len(sys.argv) > 1 else "cut"
    {"cut": cut, "build": build, "pose": write_pose}[step]()
