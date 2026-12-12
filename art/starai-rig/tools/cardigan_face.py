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
  build   After the cloud job: merges what lies under the hair into the cardigan body (the master and the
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
    eyes = eye_mask(master)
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


if __name__ == "__main__":
    step = sys.argv[1] if len(sys.argv) > 1 else "cut"
    {"cut": cut}[step]()
