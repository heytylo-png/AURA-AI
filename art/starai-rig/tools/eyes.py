"""Clean eye layers for blinking: takes the hair strands out of the eye art and makes the blink states.

Where bang strands cross her brows and eyes, the cut in cut_hair.py left those strand pieces in the
body layer (they touch the lashes and brows, which must stay put). This script, with one cloud job,
moves them into the hair pieces where they belong, so they swing with the hair above the eyes:

  prep    writes the pictures for the cloud job (tools/sources/eyes_*_src.png: the body layer with
          open, half-closed or closed eyes) and the eye-band mask (tools/masks/eye_band.png).
          The cloud job (tools/eye_jobs.json) paints each without the strands -> parts/raw/eyes_*_raw.png
  build   compares each painting with its source: only pixels the strands covered are taken from the
          painting; everything else stays exactly as drawn (eye shape, irises, lashes, brows). Then:
            - outfits/painter_coat/under_hair.png  eye band without strands (open eyes)
            - parts/hair_*.png                     the strand pieces added, edges un-mixed (V2 standard)
            - parts/face_blink_half.png, parts/face_blink_closed.png
                                                   the approved half-lidded and closed eyes, without
                                                   strands, as patches on the canvas (brows excluded, so
                                                   the brows never change during a blink)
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
BAND = (392, 236, 655, 346)                           # x0, y0, x1, y1: brows, eyes and the bridge between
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


def band_mask(shape):
    m = np.zeros(shape, np.uint8)
    x0, y0, x1, y1 = BAND
    cv2.rectangle(m, (x0 + 10, y0), (x1 - 10, y1), 255, -1)
    cv2.rectangle(m, (x0, y0 + 10), (x1, y1 - 10), 255, -1)
    for cx, cy in ((x0 + 10, y0 + 10), (x1 - 10, y0 + 10), (x0 + 10, y1 - 10), (x1 - 10, y1 - 10)):
        cv2.circle(m, (cx, cy), 10, 255, -1)
    return m


def prep():
    body = read("outfits/painter_coat/under_hair.png")
    open_src = flat(body)
    os.makedirs(path("tools", "sources"), exist_ok=True)
    os.makedirs(path("tools", "masks"), exist_ok=True)
    cv2.imwrite(path("tools", "sources", "eyes_open_src.png"), np.clip(open_src + 0.5, 0, 255).astype(np.uint8))
    for name, rel in STATES.items():
        src = flat(read(rel), open_src)
        cv2.imwrite(path("tools", "sources", f"eyes_{name}_src.png"), np.clip(src + 0.5, 0, 255).astype(np.uint8))
    cv2.imwrite(path("tools", "masks", "eye_band.png"), band_mask(body.shape[:2]))
    print("wrote tools/sources/eyes_{open,half,closed}_src.png and tools/masks/eye_band.png")


# ---------- build ----------

def lum(img):
    return cv2.cvtColor(np.clip(img, 0, 255).astype(np.uint8), cv2.COLOR_BGR2LAB)[..., 0].astype(np.float32) * 100 / 255


def strand_mask(src, clean, near, exclude):
    """Pixels the painting changed from a darker strand to what's underneath, connected to the hair.
    'exclude': areas to leave alone (under the side hair, which already has its own filled body beneath)."""
    d = np.abs(src - clean).max(-1)
    m = (d > 28) & (lum(src) < lum(clean) - 8)
    m &= (band_mask(src.shape[:2]) > 0) & ~exclude
    m = ndi.binary_closing(m, iterations=1)
    lab, n = ndi.label(m, structure=np.ones((3, 3)))
    keep = np.zeros_like(m)
    for i in range(1, n + 1):
        comp = lab == i
        if comp.sum() >= 12 and (comp & near).any():
            keep |= comp
    return keep


def unmix(src, clean, mask, ring=2):
    """Strand layer from src over clean: alpha 1 inside, edges projected (V2 un-mixing)."""
    zone = ndi.binary_dilation(mask, iterations=ring)
    edge = zone & ~ndi.binary_erosion(mask, iterations=1)
    core = mask & ~edge
    if not core.any():
        core = mask
    _, (iy, ix) = ndi.distance_transform_edt(~core, return_indices=True)
    alpha = np.zeros(mask.shape, np.float32)
    colour = src.copy()
    alpha[core] = 1.0
    F = src[iy[edge], ix[edge]]
    C = clean[edge]
    S = src[edge]
    fb = F - C
    a = np.clip(((S - C) * fb).sum(-1) / np.maximum((fb * fb).sum(-1), 1.0), 0.0, 1.0)
    alpha[edge] = a
    colour[edge] = np.clip(C + (S - C) / np.maximum(a, 0.08)[:, None], 0, 255)
    return alpha, colour


def brow_line(img, eye):
    """Lowest brow pixel per column above the eye (dark pixels in the brow zone), smoothed."""
    x0, x1 = eye["x"]
    L = lum(img)
    top = np.full(x1 - x0, 0, np.float32)
    for j, x in enumerate(range(x0, x1)):
        col = L[244:300, x] < 38
        # the brow is the first dark run from the top; stop at the first light gap after it
        ys = np.where(col)[0]
        if len(ys):
            run_end = ys[0]
            for y in ys[1:]:
                if y - run_end > 2:
                    break
                run_end = y
            top[j] = 244 + run_end
        else:
            top[j] = 0
    good = top > 0
    if good.any():
        top[~good] = np.interp(np.where(~good)[0], np.where(good)[0], top[good])
    return ndi.maximum_filter1d(top, 9)


def build():
    body = read("outfits/painter_coat/under_hair.png")
    open_src = cv2.imread(path("tools", "sources", "eyes_open_src.png")).astype(np.float32)
    pieces = {n: read(f"parts/{n}.png") for n in HAIR}
    hair_a = np.zeros(body.shape[:2], np.float32)
    for p in pieces.values():
        hair_a = np.maximum(hair_a, p[..., 3] / 255.0)
    near_hair = ndi.binary_dilation(hair_a > 0.3, iterations=3)
    side_a = np.zeros_like(hair_a)
    for k in ("hair_front_lock_r", "hair_front_lock_l", "hair_side_tuft_r", "hair_side_tuft_l"):
        side_a = np.maximum(side_a, pieces[k][..., 3] / 255.0)
    under_side = side_a > 0.5

    # 1. open eyes: strands out of the body, into the hair pieces
    open_ai = read("parts/raw/eyes_open_raw.png", cv2.IMREAD_COLOR).astype(np.float32)
    q = strand_mask(open_src, open_ai, near_hair, under_side)
    alpha, colour = unmix(open_src, open_ai, q)
    w = cv2.GaussianBlur(ndi.binary_dilation(q, iterations=2).astype(np.float32), (0, 0), 1.0)
    new_body = body.copy()
    rgb = body[..., :3].astype(np.float32)
    new_body[..., :3] = np.clip(rgb * (1 - w[..., None]) + open_ai * w[..., None] + 0.5, 0, 255).astype(np.uint8)
    # which piece each strand belongs to: the hair piece it touches most
    lab, n = ndi.label(alpha > 0.02, structure=np.ones((3, 3)))
    owners = {}
    for i in range(1, n + 1):
        comp = lab == i
        ring = ndi.binary_dilation(comp, iterations=4) & ~comp
        best = max(HAIR, key=lambda k: (pieces[k][..., 3][ring] > 76).sum())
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
    print("strand pixels moved into hair pieces:", report)

    # 2. blink states: the approved half and closed eyes, strands out, brows excluded
    near = ndi.binary_dilation(q | (hair_a > 0.3), iterations=6)
    open_clean = new_body[..., :3].astype(np.float32)
    patches = {}
    for name in STATES:
        src = cv2.imread(path("tools", "sources", f"eyes_{name}_src.png")).astype(np.float32)
        ai = read(f"parts/raw/eyes_{name}_raw.png", cv2.IMREAD_COLOR).astype(np.float32)
        qk = strand_mask(src, ai, near, under_side)
        wk = cv2.GaussianBlur(ndi.binary_dilation(qk, iterations=2).astype(np.float32), (0, 0), 1.0)
        clean = src * (1 - wk[..., None]) + ai * wk[..., None]
        m = np.zeros(body.shape[:2], np.float32)
        for eye in EYES.values():
            x0, x1 = eye["x"]
            top = np.maximum(brow_line(open_clean, eye), brow_line(clean, eye)) + 3
            for j, x in enumerate(range(x0, x1)):
                m[int(np.ceil(top[j])):eye["bottom"], x] = 1.0
        # never over the moving side hair (it covers this area and must show the body beneath when it swings)
        m *= ~under_side
        a = cv2.GaussianBlur(m, (0, 0), 1.6)
        patch = np.zeros(body.shape, np.uint8)
        patch[..., :3] = np.clip(clean + 0.5, 0, 255).astype(np.uint8)
        patch[..., 3] = np.clip(a * 255 + 0.5, 0, 255).astype(np.uint8)
        patches[name] = patch
        print(f"{name}: strand pixels removed {int(qk.sum())}, patch area {int((a > 0.5).sum())} px")

    cv2.imwrite(path("outfits", "painter_coat", "under_hair.png"), new_body)
    for k, p in pieces.items():
        cv2.imwrite(path("parts", f"{k}.png"), p)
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
