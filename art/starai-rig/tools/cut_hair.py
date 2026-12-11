"""Cuts Starai's hair into the moving pieces from the owner's segmentation diagram
(reference/ref_hair_segmentation.png), from the painter coat master.

Hair is found by colour (dark, low saturation). Lashes and brows are dark too, so inside the eye
areas a pixel only counts as hair if the approved eye pieces left it unchanged: the eye pieces
repainted eyes and brows but kept the strands over them, so whatever differs between them and the
master is eye or brow, not hair.

Writes, under art/starai-rig/:
  parts/hair_<piece>.png                full-canvas pieces, cut from the master
  tools/masks/hair_moving.png           white where the moving strands are (repainted underneath)
  previews/hair_segmentation.png        the split, coloured like the owner's diagram

Side names are Star's own: hair_front_lock_r is the lock on HER right (left side of the picture).
Run from the repo root:  python3 art/starai-rig/tools/cut_hair.py
"""
import json
import os

import numpy as np
from PIL import Image, ImageDraw, ImageFilter
from scipy import ndimage as ndi

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
SRC = "base/base_painter_coat.png"

# Zones on the 1024x1536 canvas. Each piece = hair pixels inside its zone, assigned in this order.
ZONES = {
    "front_lock_r": [(392, 205), (440, 205), (440, 300), (428, 392), (386, 392), (382, 300)],
    "front_lock_l": [(602, 205), (656, 205), (668, 300), (664, 382), (624, 382), (606, 300)],
    "bangs_center": [(430, 150), (612, 150), (640, 245), (612, 335), (430, 340), (402, 245)],
    "side_tuft_r": [(392, 190), (330, 198), (268, 255), (250, 330), (262, 420), (318, 486), (402, 486),
                    (384, 392), (380, 300), (392, 205)],
    "side_tuft_l": [(652, 190), (706, 198), (772, 262), (792, 322), (770, 420), (724, 478), (652, 478),
                    (664, 382), (668, 300), (656, 205)],
}
# The ahoge is found by shape: the thin strand standing out above the crown.
AHOGE_AREA = (250, 0, 535, 210)
# Where each piece is attached (it swings from here) and how far down it bends.
PIVOTS = {
    "ahoge": {"pivot": [503, 62], "length": 230},
    "bangs_center": {"pivot": [521, 150], "length": 190},
    "front_lock_r": {"pivot": [414, 212], "length": 175},
    "front_lock_l": {"pivot": [630, 212], "length": 165},
    "side_tuft_r": {"pivot": [372, 205], "length": 270},
    "side_tuft_l": {"pivot": [676, 205], "length": 260},
}
COLOURS = {"ahoge": (220, 30, 45), "bangs_center": (240, 210, 40), "front_lock_r": (245, 140, 40),
           "front_lock_l": (110, 200, 70), "side_tuft_r": (40, 200, 210), "side_tuft_l": (50, 110, 230),
           "crown_back": (150, 70, 210)}


def poly_mask(size, pts):
    m = Image.new("L", size, 0)
    ImageDraw.Draw(m).polygon(pts, fill=255)
    return np.array(m) > 0


def main():
    master = Image.open(os.path.join(ROOT, SRC)).convert("RGBA")
    W, H = master.size
    a = np.array(master).astype(int)
    rgb = a[..., :3]
    lum = rgb.mean(-1)
    sat = rgb.max(-1) - rgb.min(-1)
    yy, xx = np.mgrid[0:H, 0:W]

    hair = (yy < 500) & (xx > 240) & (xx < 800) & (lum < 118) & (sat < 75)
    hair &= ~((yy > 425) & (xx > 432) & (xx < 640))  # turtleneck and coat under the chin
    hair &= ~((yy > 440) & (xx > 395) & (xx < 668))  # coat collar either side of the neck
    hair &= ~((yy > 455) & ((rgb[..., 2] - rgb[..., 0]) > 6))  # navy coat, not hair, at the very bottom

    # Eye and brow features: wherever an approved eye piece differs from the master.
    features = np.zeros((H, W), bool)
    for name in ["eyes_closed", "eyes_half", "eyes_sleepy", "eyes_brow_up", "eyes_soft", "eyes_wide"]:
        p = os.path.join(ROOT, "parts", f"face_{name}.png")
        if not os.path.exists(p):
            continue
        piece = np.array(Image.open(p)).astype(int)
        inside = piece[..., 3] > 200
        diff = np.abs(piece[..., :3] - rgb).max(-1)
        features |= inside & (diff > 45)
    features = ndi.binary_dilation(ndi.binary_opening(features, iterations=1), iterations=2)
    hair &= ~features

    # Clean speckle, keep strands whole.
    hair = ndi.binary_closing(hair, iterations=1)

    pieces = {}
    taken = np.zeros((H, W), bool)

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
    ahoge &= ~((yy > 150) & (xx > 330))  # not the stray strand lying along the crown's edge
    pieces["ahoge"] = ahoge
    taken |= ahoge

    for name, pts in ZONES.items():
        m = hair & poly_mask((W, H), pts) & ~taken
        pieces[name] = m
        taken |= m
    pieces["crown_back"] = hair & ~taken

    os.makedirs(os.path.join(ROOT, "parts"), exist_ok=True)
    os.makedirs(os.path.join(ROOT, "tools", "masks"), exist_ok=True)
    os.makedirs(os.path.join(ROOT, "previews"), exist_ok=True)

    # Each piece: the master's pixels, soft 1 px edge. Anti-aliased hair edges come along by
    # growing the mask one pixel into lighter neighbours.
    info = {}
    for name, m in pieces.items():
        grown = ndi.binary_dilation(m, iterations=1)
        alpha = Image.fromarray((grown * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(0.7))
        out = master.copy()
        out.putalpha(alpha)
        out.save(os.path.join(ROOT, "parts", f"hair_{name}.png"))
        ys, xs = np.where(m)
        info[name] = {"pixels": int(m.sum()),
                      "box": [int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max())] if len(xs) else None}

    moving = np.zeros((H, W), bool)
    for name in PIVOTS:
        moving |= pieces[name]
    fill = ndi.binary_dilation(moving, iterations=4) & ~features
    Image.fromarray((fill * 255).astype(np.uint8)).save(os.path.join(ROOT, "tools", "masks", "hair_moving.png"))

    # Segmentation preview, coloured like the owner's diagram.
    over = rgb.astype(float).copy()
    for name, m in pieces.items():
        over[m] = over[m] * 0.35 + np.array(COLOURS[name]) * 0.65
    img = Image.fromarray(over.clip(0, 255).astype(np.uint8))
    d = ImageDraw.Draw(img)
    for name, p in PIVOTS.items():
        x, y = p["pivot"]
        d.ellipse([x - 6, y - 6, x + 6, y + 6], outline=(255, 255, 255), width=3)
    img.crop((220, 0, 820, 520)).resize((1200, 1040), Image.LANCZOS).save(
        os.path.join(ROOT, "previews", "hair_segmentation.png"))
    print(json.dumps(info, indent=1))


if __name__ == "__main__":
    main()
