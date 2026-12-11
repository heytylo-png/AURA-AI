"""Cuts Starai's hair into the moving pieces from the owner's segmentation diagram
(reference/ref_hair_segmentation.png), from the painter coat master. Version 2.

- Hair is found by colour (dark, low saturation). Lashes and brows are kept out by checking them
  against the approved eye pieces (whatever those changed is eye or brow, not hair).
- The ahoge is found by shape: the thin strand standing out above the crown.
- The other pieces start from rough zones, then the cuts between them are moved onto the dark
  outlines between strands (a watershed on darkness), so no cut runs straight across a strand.
- Neighbouring pieces overlap by a few soft pixels, so a small difference in their swing never
  opens a gap.
- The earrings become their own layer on top of the hair, and the hair behind them is filled in,
  so a swinging lock never carries an earring-shaped hole.
- Outer edges are separated from the grey background and un-mixed, so they stay clean on light
  and dark backgrounds.

Writes, under art/starai-rig/:
  parts/hair_<piece>.png, parts/acc_earring_<side>.png
  tools/masks/hair_moving.png, hair_moving_exact.png, hair_seams.png, earrings.png, hair_labels.png
  previews/hair_segmentation.png

Side names are Star's own: _r is HER right (left side of the picture).
Run from the repo root:  python3 art/starai-rig/tools/cut_hair.py
"""
import json
import os
import sys

import cv2
import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage as ndi

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from rigutil import background_colour, eyes_keep, figure_alpha, soften  # noqa: E402

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
SRC = "base/base_painter_coat.png"

ZONES = {
    "front_lock_r": [(392, 205), (440, 205), (440, 300), (428, 392), (386, 392), (382, 300)],
    "front_lock_l": [(602, 205), (656, 205), (668, 300), (664, 382), (624, 382), (606, 300)],
    "bangs_center": [(430, 150), (612, 150), (640, 245), (612, 335), (430, 340), (402, 245)],
    "side_tuft_r": [(392, 190), (330, 198), (268, 255), (250, 330), (262, 420), (318, 486), (402, 486),
                    (384, 392), (380, 300), (392, 205)],
    "side_tuft_l": [(652, 190), (706, 198), (772, 262), (792, 322), (770, 420), (724, 478), (652, 478),
                    (664, 382), (668, 300), (656, 205)],
}
MOVING = ["ahoge", "bangs_center", "front_lock_r", "front_lock_l", "side_tuft_r", "side_tuft_l"]
AHOGE_AREA = (250, 0, 535, 210)
EARRINGS = {"r": (422, 378), "l": (635, 373)}
COLOURS = {"ahoge": (220, 30, 45), "bangs_center": (240, 210, 40), "front_lock_r": (245, 140, 40),
           "front_lock_l": (110, 200, 70), "side_tuft_r": (40, 200, 210), "side_tuft_l": (50, 110, 230),
           "crown_back": (150, 70, 210)}


def poly_mask(size, pts):
    m = Image.new("L", size, 0)
    ImageDraw.Draw(m).polygon(pts, fill=255)
    return np.array(m) > 0


def save_rgba(path, rgb, alpha):
    a = (np.clip(alpha, 0, 1) * 255).astype(np.uint8)
    Image.fromarray(np.dstack([np.clip(rgb, 0, 255).astype(np.uint8), a]), "RGBA").save(path)


def main():
    master = np.array(Image.open(os.path.join(ROOT, SRC)).convert("RGB"))
    H, W = master.shape[:2]
    rgb = master.astype(int)
    lum = rgb.mean(-1)
    sat = rgb.max(-1) - rgb.min(-1)
    yy, xx = np.mgrid[0:H, 0:W]
    bg = background_colour(master)
    fig_a, unmixed = figure_alpha(master, bg, keep_solid=eyes_keep(master.shape[:2]))

    hair = (yy < 500) & (xx > 240) & (xx < 800) & (lum < 118) & (sat < 75)
    hair &= ~((yy > 425) & (xx > 432) & (xx < 640))
    hair &= ~((yy > 440) & (xx > 395) & (xx < 668))
    hair &= ~((yy > 455) & ((rgb[..., 2] - rgb[..., 0]) > 6))

    features = np.zeros((H, W), bool)
    for name in ["eyes_closed", "eyes_half", "eyes_sleepy", "eyes_brow_up", "eyes_soft", "eyes_wide"]:
        p = os.path.join(ROOT, "parts", f"face_{name}.png")
        if os.path.exists(p):
            piece = np.array(Image.open(p)).astype(int)
            features |= (piece[..., 3] > 200) & (np.abs(piece[..., :3] - rgb).max(-1) > 45)
    features = ndi.binary_dilation(ndi.binary_opening(features, iterations=1), iterations=2)
    hair &= ~features

    # Earrings: gold, near each ear; outline and hook included by growing a little.
    r, g, b = [master[..., i].astype(float) for i in range(3)]
    gold = ((g - b) > 52) & (g / np.maximum(r, 1) > 0.70) & (r > 110)
    earrings = {}
    for side, (cx, cy) in EARRINGS.items():
        m = gold & (np.hypot(xx - cx, yy - cy) < 45)
        m = ndi.binary_fill_holes(ndi.binary_closing(m, iterations=2))
        earrings[side] = ndi.binary_dilation(m, iterations=2)
    ear_all = earrings["r"] | earrings["l"]
    hair = ndi.binary_closing(hair & ~ear_all, iterations=1) & ~ear_all

    # Ahoge by shape.
    disk = np.hypot(*np.mgrid[-9:10, -9:10]) <= 9
    body = ndi.binary_opening(hair, structure=disk)
    x0, y0, x1, y1 = AHOGE_AREA
    area = np.zeros((H, W), bool)
    area[y0:y1, x0:x1] = True
    ahoge = hair & ~body & area
    lab, n = ndi.label(ndi.binary_dilation(ahoge, iterations=2))
    sizes = ndi.sum(ahoge, lab, range(1, n + 1))
    biggest = [i + 1 for i, s in enumerate(sizes) if s >= max(sizes) * 0.25] if n else []
    ahoge &= np.isin(lab, biggest)
    ahoge &= ~((yy > 150) & (xx > 330))

    # Zones, then the cuts moved onto the dark outlines between strands.
    rest = hair & ~ahoge
    markers = np.zeros((H, W), np.int16)
    allowed = {}
    for i, name in enumerate(ZONES, start=1):
        poly = poly_mask((W, H), ZONES[name])
        markers[rest & ndi.binary_erosion(poly, iterations=10)] = i
        allowed[i] = ndi.binary_dilation(poly, iterations=16)
    crown_id = len(ZONES) + 1
    crown_seed = rest & ((yy < 135) | ((yy > 400) & (xx > 395) & (xx < 662)))
    markers[crown_seed & (markers == 0)] = crown_id
    # Elevation: dark outlines are ridges the flood stops at; non-hair is a wall.
    elev = (255 - np.clip(ndi.gaussian_filter(lum.astype(float), 0.8), 0, 255)).astype(np.uint8)
    elev[~rest] = 255
    labels = ndi.watershed_ift(elev, markers).astype(np.int16)
    zone_first = np.zeros((H, W), np.int16)
    taken = np.zeros((H, W), bool)
    for i, name in enumerate(ZONES, start=1):
        m = rest & poly_mask((W, H), ZONES[name]) & ~taken
        zone_first[m] = i
        taken |= m
    zone_first[rest & ~taken] = crown_id
    for i in range(1, crown_id):
        bad = (labels == i) & ~allowed[i]
        labels[bad] = zone_first[bad]
    labels[~rest] = 0
    fix = (labels <= 0) & rest
    labels[fix] = zone_first[fix]
    # Tidy: tiny islands join their surroundings.
    for i in range(1, crown_id + 1):
        m = labels == i
        lab_i, n_i = ndi.label(m)
        if n_i > 1:
            sz = ndi.sum(m, lab_i, range(1, n_i + 1))
            for j, s in enumerate(sz, start=1):
                if s < 60:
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

    # Seams: where two different pieces meet (moving-moving or moving-crown).
    lab_all = np.zeros((H, W), np.int16)
    order = ["ahoge"] + list(ZONES) + ["crown_back"]
    for k, name in enumerate(order, start=1):
        lab_all[pieces[name]] = k
    seam = np.zeros((H, W), bool)
    for dy, dx in ((0, 1), (1, 0), (1, 1), (1, -1)):
        a2 = np.roll(np.roll(lab_all, -dy, 0), -dx, 1)
        seam |= (lab_all > 0) & (a2 > 0) & (lab_all != a2)

    out_dir = os.path.join(ROOT, "parts")
    masks = os.path.join(ROOT, "tools", "masks")
    os.makedirs(out_dir, exist_ok=True)
    os.makedirs(masks, exist_ok=True)
    os.makedirs(os.path.join(ROOT, "previews"), exist_ok=True)
    info = {}
    hair_all = hair | ahoge
    base8 = np.clip(unmixed, 0, 255).astype(np.uint8)
    for name, m in pieces.items():
        rgb_piece = unmixed.copy()
        filled = m.copy()
        # The hair behind an earring: filled from the surrounding hair, so the piece is whole.
        for side, em in earrings.items():
            hole = em & ndi.binary_fill_holes(m | em) & ndi.binary_dilation(m, iterations=6)
            if hole.sum() > 20 and (ndi.binary_dilation(hole, iterations=3) & m).sum() > hole.sum() // 2:
                ip = cv2.inpaint(base8, (hole * 255).astype(np.uint8), 5, cv2.INPAINT_TELEA).astype(np.float32)
                use = hole & (ip.mean(-1) < 120)
                rgb_piece[use] = ip[use]
                filled |= use
        # Soft edge: 1 px all round, 3 px more where it overlaps a neighbouring hair piece.
        grown = ndi.binary_dilation(filled, iterations=1) | (ndi.binary_dilation(filled, iterations=3) & hair_all)
        alpha = soften(grown, blur=0.8) * fig_a
        save_rgba(os.path.join(out_dir, f"hair_{name}.png"), rgb_piece, alpha)
        ys, xs = np.where(m)
        info[name] = {"pixels": int(m.sum()), "filled_behind_earring": int((filled & ~m).sum()),
                      "box": [int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max())]}

    for side, em in earrings.items():
        save_rgba(os.path.join(out_dir, f"acc_earring_{side}.png"), unmixed, soften(em, blur=0.6) * fig_a)
        ys, xs = np.where(em)
        info[f"earring_{side}"] = {"pixels": int(em.sum()), "box": [int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max())]}

    moving = np.zeros((H, W), bool)
    for name in MOVING:
        moving |= pieces[name]
    fill = ndi.binary_dilation(moving, iterations=4) & ~features
    Image.fromarray((fill * 255).astype(np.uint8)).save(os.path.join(masks, "hair_moving.png"))
    Image.fromarray((moving * 255).astype(np.uint8)).save(os.path.join(masks, "hair_moving_exact.png"))
    Image.fromarray((seam * 255).astype(np.uint8)).save(os.path.join(masks, "hair_seams.png"))
    Image.fromarray((ear_all * 255).astype(np.uint8)).save(os.path.join(masks, "earrings.png"))

    over = rgb.astype(float).copy()
    for name, m in pieces.items():
        over[m] = over[m] * 0.35 + np.array(COLOURS[name]) * 0.65
    over[ear_all] = over[ear_all] * 0.3 + 255 * 0.7
    over[seam] = [255, 255, 255]
    Image.fromarray(over.clip(0, 255).astype(np.uint8)).crop((220, 0, 820, 520)).resize((1200, 1040), Image.LANCZOS).save(
        os.path.join(ROOT, "previews", "hair_segmentation.png"))
    print(json.dumps(info))


if __name__ == "__main__":
    main()
