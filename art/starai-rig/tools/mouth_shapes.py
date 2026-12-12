"""Talking mouth shapes for Adult Starai, modelled on the other Star app's talking mouth.

The other app (heytylo-png/star-app-2-live, ANIMATION.md "Idle talking mouth", src/lib/rai-motion.ts)
uses five mouth frames: 01 closed (the rest face), 02 small (a flat lens with a sliver of teeth),
03 open (an oval with upper teeth and tongue), 04 oo (a small round) and 05 wide (a big open mouth,
only on excited lines). This script makes the same set for Starai from her own art:

  * 01 closed is her resting mouth (the body art itself; no patch).
  * 03 open, 04 oo and 05 wide are her approved talk pieces (face_mouth_talk_e, _talk_u, _talk_a),
    with only the mouth shape lifted out and scaled to the reference's proportions (sized against her
    own closed mouth), so the style, outline, teeth and tongue are exactly her approved art.
  * 02 small is the same open mouth flattened to a lens, as in the reference.
  * every shape sits on her face with the closed lip line painted out under it, opening downward
    from her lip line; nothing outside the mouth changes.

Writes parts/face_mouth_small.png, face_mouth_open.png, face_mouth_oo.png, face_mouth_wide.png
(patches on the canvas, drawn over the body and under the hair) and previews/mouth_shapes.png.
Run from the repo root:  python3 art/starai-rig/tools/mouth_shapes.py [cardigan]
(cardigan: the same shapes placed on the cardigan's lips, outfits/cardigan/face_mouth_*.png)
"""
import os

import cv2
import numpy as np
from scipy import ndimage as ndi

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
BOX = (488, 366, 574, 426)          # the work area around her mouth (x0, y0, x1, y1)
LINE = (508, 384, 552, 399)         # her closed lip line lies inside this box
LIP_X = (513.5, 546.0)              # left and right ends of her closed lip line
LIP_TOP = 388.5                     # every open shape starts just above the lip line and opens down
# size of each shape (width, height in px): the reference's shapes scaled to her face (1.2x, from the
# nose-to-mouth distance; her closed mouth is a little narrower than the reference's)
SHAPES = {"small": ("talk_e", 32.0, 9.0), "open": ("talk_e", 26.0, 14.5), "oo": ("talk_u", 13.0, 15.5),
          "wide": ("talk_a", 38.0, 34.0)}


def path(*p):
    return os.path.join(ROOT, *p)


def lum(img):
    return cv2.cvtColor(np.clip(img, 0, 255).astype(np.uint8), cv2.COLOR_BGR2LAB)[..., 0].astype(np.float32) * 100 / 255


def clean_face(body):
    """Her face with the closed lip line painted out (smooth skin there)."""
    x0, y0, x1, y1 = LINE
    sub = body[y0:y1, x0:x1]
    L = lum(sub)
    skin = np.median(L)
    line = L < skin - 6
    line = ndi.binary_dilation(line, iterations=1)
    m = np.zeros(body.shape[:2], np.uint8)
    m[y0:y1, x0:x1] = line.astype(np.uint8) * 255
    return cv2.inpaint(np.clip(body, 0, 255).astype(np.uint8), m, 4, cv2.INPAINT_TELEA).astype(np.float32)


def lift_mouth(piece_rgb, clean):
    """The mouth shape from an approved talk piece: colour and a soft alpha (un-mixed from the skin)."""
    x0, y0, x1, y1 = BOX
    p, c = piece_rgb[y0:y1, x0:x1], clean[y0:y1, x0:x1]
    d = np.abs(p - c).max(-1)
    core = ndi.binary_fill_holes(ndi.binary_closing(d > 40, iterations=1))
    lab, n = ndi.label(core)
    if n:
        core = lab == (np.argmax(ndi.sum(np.ones_like(d), lab, range(1, n + 1))) + 1)
    inner = ndi.binary_erosion(core, iterations=1)
    zone = ndi.binary_dilation(core, iterations=2)
    edge = zone & ~inner
    _, (iy, ix) = ndi.distance_transform_edt(~inner, return_indices=True)
    alpha = inner.astype(np.float32)
    col = p.copy()
    F = p[iy[edge], ix[edge]]
    C, S = c[edge], p[edge]
    fb = F - C
    a = np.clip(((S - C) * fb).sum(-1) / np.maximum((fb * fb).sum(-1), 1.0), 0, 1)
    alpha[edge] = a
    col[edge] = np.clip(C + (S - C) / np.maximum(a, 0.08)[:, None], 0, 255)
    ys, xs = np.where(alpha > 0.02)
    return col[ys.min():ys.max() + 1, xs.min():xs.max() + 1], alpha[ys.min():ys.max() + 1, xs.min():xs.max() + 1]


def place(clean, col, alpha, w, h):
    """Scale the shape to w x h and put it on the face, centred on her lip line, opening downward."""
    W, H = int(np.ceil(w)) + 4, int(np.ceil(h)) + 4
    big = 8
    pm = cv2.resize(col * alpha[..., None], (int(w * big), int(h * big)), interpolation=cv2.INTER_CUBIC)
    al = cv2.resize(alpha, (int(w * big), int(h * big)), interpolation=cv2.INTER_CUBIC)
    cx = (LIP_X[0] + LIP_X[1]) / 2
    left, top = cx - w / 2, LIP_TOP
    # place at sub-pixel position on an 8x canvas, then average down
    ox, oy = int(np.floor(left)) - 2, int(np.floor(top)) - 2
    canvas_pm = np.zeros((H * big, W * big, 3), np.float32)
    canvas_a = np.zeros((H * big, W * big), np.float32)
    sx, sy = int(round((left - ox) * big)), int(round((top - oy) * big))
    canvas_pm[sy:sy + pm.shape[0], sx:sx + pm.shape[1]] = pm
    canvas_a[sy:sy + al.shape[0], sx:sx + al.shape[1]] = np.clip(al, 0, 1)
    pm_s = cv2.resize(canvas_pm, (W, H), interpolation=cv2.INTER_AREA)
    a_s = np.clip(cv2.resize(canvas_a, (W, H), interpolation=cv2.INTER_AREA), 0, 1)
    out = clean.copy()
    sub = out[oy:oy + H, ox:ox + W]
    sub[:] = pm_s + sub * (1 - a_s[..., None])
    return out


# Where the shapes go on another outfit's face (its own lips): the coat's shapes are lifted as above, then
# placed here, scaled to that face (cardigan: its face is ~0.92 of the coat's, eye to eye and lip width).
TARGETS = {
    "cardigan": {"body": ("outfits", "cardigan", "under.png"), "box": (480, 342, 572, 402), "line": (504, 357, 548, 371),
                 "lip_x": (511.0, 541.0), "lip_top": 363.5, "scale": 0.92, "out": "outfits/cardigan/face_mouth_{}.png",
                 "sheet": (488, 348, 562, 396), "preview": "previews/cardigan_mouth_shapes.png"},
}


def main(target=None):
    global BOX, LINE, LIP_X, LIP_TOP
    body = cv2.imread(path("outfits", "painter_coat", "under_hair.png"), cv2.IMREAD_UNCHANGED)
    rgb = body[..., :3].astype(np.float32)
    clean = clean_face(rgb)
    lifted = {}
    for name, (src, w, h) in SHAPES.items():
        if src not in lifted:
            pc = cv2.imread(path("parts", f"face_mouth_{src}.png"), cv2.IMREAD_UNCHANGED).astype(np.float32)
            a = pc[..., 3:4] / 255
            lifted[src] = lift_mouth(pc[..., :3] * a + rgb * (1 - a), clean)
    scale, out, sheet_box, preview = 1.0, "parts/face_mouth_{}.png", (496, 372, 566, 420), "previews/mouth_shapes.png"
    if target:
        t = TARGETS[target]
        body = cv2.imread(path(*t["body"]), cv2.IMREAD_UNCHANGED)
        rgb = body[..., :3].astype(np.float32)
        BOX, LINE, LIP_X, LIP_TOP = t["box"], t["line"], t["lip_x"], t["lip_top"]
        clean = clean_face(rgb)
        scale, out, sheet_box, preview = t["scale"], t["out"], t["sheet"], t["preview"]
    x0, y0, x1, y1 = BOX
    tiles = [rgb]
    for name, (src, w, h) in SHAPES.items():
        col, al = lifted[src]
        frame = place(clean, col, al, w * scale, h * scale)
        changed = np.abs(frame - rgb).max(-1) > 0.5
        mask = np.zeros(rgb.shape[:2], np.float32)
        mask[y0:y1, x0:x1] = ndi.binary_dilation(changed[y0:y1, x0:x1], iterations=2)
        mask = np.clip(cv2.GaussianBlur(mask, (0, 0), 0.7) * 1.6, 0, 1)
        patch = np.zeros(rgb.shape[:2] + (4,), np.uint8)
        patch[..., :3] = np.clip(np.rint(frame), 0, 255).astype(np.uint8)
        patch[..., 3] = np.clip(np.rint(mask * 255), 0, 255).astype(np.uint8)
        cv2.imwrite(path(out.format(name)), patch)
        tiles.append(frame)
    sx0, sy0, sx1, sy1 = sheet_box
    sheet = np.hstack([cv2.resize(np.clip(t[sy0:sy1, sx0:sx1], 0, 255).astype(np.uint8), None, fx=5, fy=5,
                                  interpolation=cv2.INTER_CUBIC) for t in tiles])
    cv2.imwrite(path(preview), sheet)
    print("made mouth shapes:", ", ".join(SHAPES), f"({target or 'painter_coat'})")


if __name__ == "__main__":
    import sys
    main(sys.argv[1] if len(sys.argv) > 1 else None)
