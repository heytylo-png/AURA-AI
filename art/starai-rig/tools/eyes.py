"""Clean eye layers for blinking: takes the hair strands out of the eye art and makes the blink states.

Where bang strands cross her brows and eyelids, the cut in cut_hair.py left those strand pieces in the
body layer (they touch the lashes and brows, which must stay put). This script, with one cloud job,
moves them into the hair pieces where they belong, so they swing with the hair above the eyes:

  prep    finds the strands (thin dark lines that are not part of a long, nearly flat line like a brow
          or eyelid crease; hair masses left alone) in the body layer and in the approved half-lidded
          and closed eyes, and writes for the cloud job: tools/sources/eyes_*_src.png and tight masks
          around the strands, tools/masks/eye_strands_*.png (the strand itself in *_core.png).
          The cloud job (tools/eye_jobs.json) paints only inside those masks -> parts/raw/eyes_*_raw.png
          (brows, creases and skin continued where the strands were; eyes, irises, lashes, brows and
          everything else stay exactly as drawn because they are outside the masks)
  build   - outfits/painter_coat/under_hair.png  the open eyes without strands
          - parts/hair_*.png                     the strands added to the hair piece they belong to,
                                                 edges un-mixed against what's beneath (V2 standard)
          - parts/face_blink_half.png, parts/face_blink_closed.png
                                                 the approved half-lidded and closed eyes, without strands,
                                                 as patches on the canvas (brows excluded, so the brows never
                                                 change during a blink)
          - previews/eyes_clean.png              before/after sheet

Run from the repo root: python3 art/starai-rig/tools/eyes.py prep|build
"""
import os
import sys

import cv2
import numpy as np
from scipy import ndimage as ndi

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
GREY = np.array([213, 207, 207], np.float32)          # master_grey, BGR
HAIR = ["hair_bangs_center", "hair_front_lock_r", "hair_front_lock_l", "hair_side_tuft_r", "hair_side_tuft_l",
        "hair_ahoge"]
STATES = {"half": "parts/face_eyes_half.png", "closed": "parts/face_eyes_closed.png"}
# Each eye's blink patch: x range, and the bottom (skin below the lower lashes). The top follows the
# brows (found from the art), so the brows are never part of a patch.
EYES = {"r": {"x": (394, 499), "bottom": 340}, "l": {"x": (536, 652), "bottom": 336}}


def path(*p):
    return os.path.join(ROOT, *p)


def read(rel, flags=cv2.IMREAD_UNCHANGED):
    img = cv2.imread(path(rel), flags)
    if img is None:
        sys.exit(f"missing {rel}")
    return img


def flat(rgba, under=None):
    a = rgba[..., 3:4].astype(np.float32) / 255.0
    base = GREY if under is None else under.astype(np.float32)
    return rgba[..., :3].astype(np.float32) * a + base * (1 - a)


# ---------- build ----------

# The top of each eye's upper lash line (canvas x, y), traced from the master: strands are only looked
# for above it (below it are the eyes themselves, whose pupils and lashes also look like dark lines).
LASH_TOP = {"r": [(396, 284), (420, 286), (450, 288), (475, 292), (490, 298), (497, 306)],
            "l": [(538, 302), (548, 294), (570, 290), (590, 281), (600, 276), (610, 273), (622, 273), (632, 278),
                  (645, 284), (655, 286)]}
# the same for the half-closed and closed eyes (their lash lines sit lower)
STATE_LASH_TOP = {
    "half": {"r": [(396, 290), (410, 288), (440, 287), (470, 288), (490, 293), (497, 300)],
             "l": [(538, 300), (550, 290), (570, 282), (600, 281), (630, 280), (655, 279)]},
    "closed": {"r": [(396, 322), (412, 317), (425, 311), (450, 309), (475, 309), (488, 311), (497, 316)],
               "l": [(538, 316), (555, 310), (570, 308), (600, 307), (625, 307), (640, 310), (655, 316)]},
}
FACE = (405, 240, 650, 346)   # where embedded strands can be: x0, y0, x1, y1


def lum(img):
    return cv2.cvtColor(np.clip(img, 0, 255).astype(np.uint8), cv2.COLOR_BGR2LAB)[..., 0].astype(np.float32) * 100 / 255


def below_lash(shape, lines=None):
    m = np.zeros(shape, bool)
    gy, gx = np.mgrid[0:shape[0], 0:shape[1]]
    for pts in (lines or LASH_TOP).values():
        xs, ys = zip(*pts)
        sel = (gx >= xs[0]) & (gx <= xs[-1])
        top = np.interp(gx, xs, ys)
        m |= sel & (gy >= top)
    return m


def line_open(mask, angles, length):
    """Parts of mask that contain a straight run of 'length' px at one of the angles (degrees)."""
    m8 = mask.astype(np.uint8)
    acc = np.zeros(mask.shape, bool)
    c = length // 2
    for ang in angles:
        k = np.zeros((length, length), np.uint8)
        dx, dy = np.cos(np.radians(ang)), np.sin(np.radians(ang))
        cv2.line(k, (int(round(c - dx * c)), int(round(c - dy * c))), (int(round(c + dx * c)), int(round(c + dy * c))), 1, 1)
        acc |= cv2.morphologyEx(m8, cv2.MORPH_OPEN, k) > 0
    return acc


def flat_band(img, region):
    """Brows and eyelid creases: long, nearly flat dark lines, closed along their direction so the gaps
    where strands cross them are included."""
    L = lum(img)
    dark = (L < 45) & region
    thick = ndi.distance_transform_edt(dark) > 6
    mass = ndi.binary_dilation(thick, iterations=3) & dark
    flat = line_open(dark & ~mass, range(-25, 26, 5), 21)
    band = np.zeros_like(flat)
    for side, ang in BROW_ANGLE.items():
        k = np.zeros((17, 17), np.uint8)
        dx, dy = np.cos(np.radians(ang)), np.sin(np.radians(ang))
        cv2.line(k, (int(round(8 - 8 * dx)), int(round(8 - 8 * dy))), (int(round(8 + 8 * dx)), int(round(8 + 8 * dy))), 1, 1)
        closed = cv2.morphologyEx(flat.astype(np.uint8), cv2.MORPH_CLOSE, k) > 0
        half = np.zeros_like(flat)
        if side == "r":
            half[:, :512] = True
        else:
            half[:, 512:] = True
        band |= closed & half
    return band & region


def find_strands(img, region, min_px=12):
    """Hair strands in the region: thin dark lines that are not part of a long, nearly flat line.
    Brows and eyelid creases are long and nearly flat, so they (and a strand's crossing of them) stay
    out; thick dark areas (hair masses) stay out too."""
    L = lum(img)
    dark = (L < 45) & region
    thick = ndi.distance_transform_edt(dark) > 6
    mass = ndi.binary_dilation(thick, iterations=3) & dark
    flat_long = line_open(dark & ~mass, range(-25, 26, 5), 21)
    s = dark & ~mass & ~ndi.binary_dilation(flat_long, iterations=1)
    lab, n = ndi.label(s, structure=np.ones((3, 3)))
    sizes = ndi.sum(np.ones_like(L), lab, range(1, n + 1))
    return np.isin(lab, [i + 1 for i, z in enumerate(sizes) if z >= min_px])


# Brow direction on each side of the face (degrees, image coords: positive = down to the right).
BROW_ANGLE = {"r": 9.0, "l": -12.0}


def along_fill(img, mask, max_reach=24):
    """Fills each masked pixel from the nearest unmasked pixels on either side along the brow direction,
    so brows, eyelid creases and skin shading continue straight through where a strand was."""
    out = img.copy()
    H, W = mask.shape
    ys, xs = np.where(mask)
    for y, x in zip(ys, xs):
        ang = np.radians(BROW_ANGLE["r"] if x < 512 else BROW_ANGLE["l"])
        dx, dy = np.cos(ang), np.sin(ang)
        ends = []
        for sgn in (-1, 1):
            for t in range(1, max_reach):
                px, py = x + sgn * t * dx, y + sgn * t * dy
                ix, iy = int(round(px)), int(round(py))
                if not (0 <= ix < W and 0 <= iy < H):
                    break
                if not mask[iy, ix]:
                    x0, y0 = int(np.floor(px)), int(np.floor(py))
                    fx, fy = px - x0, py - y0
                    v = (img[y0, x0] * (1 - fx) * (1 - fy) + img[y0, x0 + 1] * fx * (1 - fy)
                         + img[y0 + 1, x0] * (1 - fx) * fy + img[y0 + 1, x0 + 1] * fx * fy)
                    ends.append((t, v))
                    break
        if len(ends) == 2:
            (ta, va), (tb, vb) = ends
            out[y, x] = (va * tb + vb * ta) / (ta + tb)
        elif ends:
            out[y, x] = ends[0][1]
    return out


def clean_strands(img, strands, region, anchors=None):
    """Paint the face back under the strands (and their crossings of the brows), growing the mask over
    their soft (anti-aliased) edges. 'anchors': hair already in a piece, which a strand may continue.
    Returns the painted image and the strand mask used."""
    L = lum(img)
    dark = L < 45
    # where a strand crosses a brow or crease: continue it straight through with its own width (closings
    # along steep directions only), so only the strand, not a chunk of brow, joins the hair
    ends = (strands | (anchors if anchors is not None else False)).astype(np.uint8)
    bridged = np.zeros_like(strands)
    for ang in (55, 70, 90, 110, 125):
        k = np.zeros((19, 19), np.uint8)
        dx, dy = np.cos(np.radians(ang)), np.sin(np.radians(ang))
        cv2.line(k, (int(round(9 - 9 * dx)), int(round(9 - 9 * dy))), (int(round(9 + 9 * dx)), int(round(9 + 9 * dy))), 1, 1)
        bridged |= cv2.morphologyEx(ends, cv2.MORPH_CLOSE, k) > 0
    bridged &= dark & region & ~strands & ~(anchors if anchors is not None else False)
    bridged &= ndi.binary_dilation(strands, iterations=12)
    m = strands | bridged
    fill = along_fill(img, m)
    for _ in range(3):
        ring = ndi.binary_dilation(m, iterations=1) & ~m & region
        darker = ring & (L < lum(fill) - 4)
        if not darker.any():
            break
        m |= darker
        fill = along_fill(img, m)
    # a touch of softening inside the filled area only
    soft = cv2.GaussianBlur(fill, (0, 0), 0.7)
    fill[m] = soft[m]
    return fill, m


def unmix(src, clean, mask, ring=2):
    """Strand layer from src over clean: alpha 1 in the core, edges projected (V2 un-mixing)."""
    zone = ndi.binary_dilation(mask, iterations=ring)
    core = ndi.binary_erosion(mask, iterations=1)
    if not core.any():
        core = mask
    edge = zone & ~core
    _, (iy, ix) = ndi.distance_transform_edt(~core, return_indices=True)
    alpha = np.zeros(mask.shape, np.float32)
    colour = src.copy()
    alpha[core] = 1.0
    F, C, S = src[iy[edge], ix[edge]], clean[edge], src[edge]
    fb = F - C
    a = np.clip(((S - C) * fb).sum(-1) / np.maximum((fb * fb).sum(-1), 1.0), 0.0, 1.0)
    alpha[edge] = a
    colour[edge] = np.clip(C + (S - C) / np.maximum(a, 0.08)[:, None], 0, 255)
    return alpha, colour


def brow_line(img, eye, region):
    """Bottom of the brow per column: the first long flat dark line from the top (the brow, not the
    eyelid crease below it), never lower than a few px above the open eye's lash line. Smoothed."""
    x0, x1 = eye["x"]
    band = flat_band(img, region)
    gy = np.arange(img.shape[0])
    lash = below_lash(img.shape[:2])
    top = np.zeros(x1 - x0, np.float32)
    for j, x in enumerate(range(x0, x1)):
        lash_y = np.argmax(lash[:, x]) if lash[:, x].any() else 340
        ys = np.where(band[244:lash_y - 3, x])[0]
        if len(ys):
            run_end = ys[0]
            for y in ys[1:]:
                if y - run_end > 1:
                    break
                run_end = y
            top[j] = 244 + run_end
    good = top > 0
    if good.any() and not good.all():
        top[~good] = np.interp(np.where(~good)[0], np.where(good)[0], top[good])
    del gy
    return ndi.maximum_filter1d(top, 7)


def merge_fill(src, ai, core, region):
    """What goes where the strands were: the cloud painting over skin; along brows and eyelid creases the
    original line continued straight through the gap (the painting draws brows thinner); everywhere
    else the original. Also takes the painting on the strands' soft edges over skin."""
    band = flat_band(src, region)
    out = src.copy()
    skin_core = core & ~band
    out[skin_core] = ai[skin_core]
    ring = ndi.binary_dilation(core, iterations=3) & ~core & ~band
    edge = ring & (lum(src) < lum(ai) - 3)
    out[edge] = ai[edge]
    line_core = core & band
    if line_core.any():
        along = along_fill(src, line_core)
        out[line_core] = along[line_core]
    return out


def setup():
    body = read("outfits/painter_coat/under_hair.png")
    shape = body.shape[:2]
    pieces = {n: read(f"parts/{n}.png") for n in HAIR}
    side_a = np.zeros(shape, np.float32)
    for k in ("hair_front_lock_r", "hair_front_lock_l", "hair_side_tuft_r", "hair_side_tuft_l"):
        side_a = np.maximum(side_a, pieces[k][..., 3] / 255.0)
    under_side = side_a > 0.5
    face = np.zeros(shape, bool)
    x0, y0, x1, y1 = FACE
    face[y0:y1, x0:x1] = True
    anchors = (pieces["hair_bangs_center"][..., 3] > 128) & ~under_side
    return body, pieces, under_side, face, anchors


def strand_core(img, region, anchors, name):
    q = find_strands(img, region, min_px=12 if name == "open" else 8)
    return clean_strands(img, q, region, anchors)[1]


def regions(shape, face, under_side):
    out = {"open": face & ~below_lash(shape) & ~under_side}
    for name in STATES:
        out[name] = face & ~below_lash(shape, STATE_LASH_TOP[name]) & ~under_side
    return out


def prep():
    """Strand masks and source pictures for the cloud job."""
    body, pieces, under_side, face, anchors = setup()
    rgb = body[..., :3].astype(np.float32)
    shape = body.shape[:2]
    os.makedirs(path("tools", "sources"), exist_ok=True)
    os.makedirs(path("tools", "masks"), exist_ok=True)
    reg = regions(shape, face, under_side)
    jobs = {"open": (rgb, reg["open"])}
    for name, rel in STATES.items():
        jobs[name] = (flat(read(rel), rgb), reg[name])
    for name, (img, region) in jobs.items():
        core = strand_core(img, region, anchors, name)
        mask = ndi.binary_dilation(core, iterations=3) & ~under_side
        cv2.imwrite(path("tools", "sources", f"eyes_{name}_src.png"), np.clip(img + 0.5, 0, 255).astype(np.uint8))
        cv2.imwrite(path("tools", "masks", f"eye_strands_{name}_core.png"), core.astype(np.uint8) * 255)
        cv2.imwrite(path("tools", "masks", f"eye_strands_{name}.png"), mask.astype(np.uint8) * 255)
        print(f"{name}: strand pixels {int(core.sum())}, mask {int(mask.sum())}")


def build():
    body, pieces, under_side, face, anchors = setup()
    shape = body.shape[:2]

    # 1. open eyes: the painting under the strands goes into the body; the strands go into the hair
    src = cv2.imread(path("tools", "sources", "eyes_open_src.png")).astype(np.float32)
    ai = read("parts/raw/eyes_open_raw.png", cv2.IMREAD_COLOR).astype(np.float32)
    reg = regions(shape, face, under_side)
    painted = cv2.imread(path("tools", "masks", "eye_strands_open.png"), 0) > 0
    core = strand_core(src, reg["open"], anchors, "open") & ndi.binary_erosion(painted, iterations=2)
    filled = merge_fill(src, ai, core, face & ~under_side)
    alpha, colour = unmix(src, filled, core, ring=3)
    # where a strand crosses a brow, its pixels there are brow-dark; give them the strand's own colour
    crossing = core & flat_band(src, face & ~under_side)
    plain = core & ~crossing
    if crossing.any() and plain.any():
        _, (iy, ix) = ndi.distance_transform_edt(~plain, return_indices=True)
        colour[crossing] = src[iy[crossing], ix[crossing]]
    new_body = body.copy()
    new_body[..., :3] = np.clip(filled + 0.5, 0, 255).astype(np.uint8)
    lab, n = ndi.label(alpha > 0.02, structure=np.ones((3, 3)))
    owners = {}
    for i in range(1, n + 1):
        comp = lab == i
        ring = ndi.binary_dilation(comp, iterations=6) & ~comp
        best = max(HAIR, key=lambda k: (pieces[k][..., 3][ring] > 76).sum())
        if (pieces[best][..., 3][ring] > 76).sum() == 0:
            best = "hair_bangs_center"
        owners.setdefault(best, np.zeros_like(comp))
        owners[best] |= comp
    report = {}
    for k, comp in owners.items():
        p = pieces[k].astype(np.float32)
        a_old = p[..., 3] / 255.0
        a_new = alpha * comp
        pm = p[..., :3] * a_old[..., None] + colour * (a_new * (1 - a_old))[..., None]
        a = a_old + a_new * (1 - a_old)
        out = p.copy()
        out[..., :3] = np.where(a[..., None] > 1e-4, pm / np.maximum(a, 1e-4)[..., None], p[..., :3])
        out[..., 3] = a * 255
        pieces[k] = np.clip(out + 0.5, 0, 255).astype(np.uint8)
        report[k] = int((a_new > 0.5).sum())
    print("strand pixels moved from the face into hair pieces:", report)

    # 2. blink states: the approved half and closed eyes with the strands painted out, brows excluded
    clean = new_body[..., :3].astype(np.float32)
    patches = {}
    for name in STATES:
        ssrc = cv2.imread(path("tools", "sources", f"eyes_{name}_src.png")).astype(np.float32)
        sai = read(f"parts/raw/eyes_{name}_raw.png", cv2.IMREAD_COLOR).astype(np.float32)
        painted = cv2.imread(path("tools", "masks", f"eye_strands_{name}.png"), 0) > 0
        score = strand_core(ssrc, reg[name], anchors, name) & ndi.binary_erosion(painted, iterations=2)
        state = merge_fill(ssrc, sai, score, face & ~under_side)
        m = np.zeros(shape, np.float32)
        for eye in EYES.values():
            ex0, ex1 = eye["x"]
            top = np.maximum(brow_line(clean, eye, face), brow_line(state, eye, face)) + 3
            for j, x in enumerate(range(ex0, ex1)):
                m[int(np.ceil(top[j])):eye["bottom"], x] = 1.0
        m *= ~under_side
        a = cv2.GaussianBlur(m, (0, 0), 1.6)
        patch = np.zeros(body.shape, np.uint8)
        patch[..., :3] = np.clip(state + 0.5, 0, 255).astype(np.uint8)
        patch[..., 3] = np.clip(a * 255 + 0.5, 0, 255).astype(np.uint8)
        patches[name] = patch
        print(f"{name}: patch area {int((a > 0.5).sum())} px")

    cv2.imwrite(path("outfits", "painter_coat", "under_hair.png"), new_body)
    for k in owners:   # only the pieces that got strands
        cv2.imwrite(path("parts", f"{k}.png"), pieces[k])
    for name, p in patches.items():
        cv2.imwrite(path("parts", f"face_blink_{name}.png"), p)
    sheet(body, new_body, pieces, patches)


def sheet(old_body, new_body, pieces, patches):
    """Before/after: body only (old, new), then the full rest pose and each blink state, light and dark."""
    x0, y0, x1, y1 = 360, 200, 690, 380

    def comp(body, extra=None, bg=GREY):
        out = flat(body, np.broadcast_to(bg, body.shape[:2] + (3,)))
        if extra is not None:
            out = flat(extra, out)
        for k in HAIR:
            out = flat(pieces[k], out)
        return out

    rows = [flat(old_body)[y0:y1, x0:x1], flat(new_body)[y0:y1, x0:x1]]
    for bg in (np.array([247, 245, 245], np.float32), np.array([22, 18, 18], np.float32)):
        rows.append(np.hstack([comp(new_body, None, bg)[y0:y1, x0:x1], comp(new_body, patches["half"], bg)[y0:y1, x0:x1],
                               comp(new_body, patches["closed"], bg)[y0:y1, x0:x1]]))
    top = np.hstack(rows[:2] + [np.full((y1 - y0, x1 - x0, 3), 60, np.float32)])
    img = np.vstack([top] + rows[2:])
    img = cv2.resize(np.clip(img, 0, 255).astype(np.uint8), None, fx=1.6, fy=1.6, interpolation=cv2.INTER_CUBIC)
    cv2.imwrite(path("previews", "eyes_clean.png"), img)


if __name__ == "__main__":
    {"prep": prep, "build": build}[sys.argv[1] if len(sys.argv) > 1 else "prep"]()
