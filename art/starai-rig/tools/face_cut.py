"""Phase B: cut an outfit's approved face into puppet parts (no paid jobs; hidden areas get LOCAL placeholder fills).

    python3 tools/face_cut.py cardigan

Reads the outfit's face layer (outfits/<outfit>/under.png: the master with the hair pieces lifted off) and writes
outfits/<outfit>/face/*.png (full canvas, RGBA) plus rig/face_rigs/<outfit>.json (the geometry the puppet needs:
eye apertures as upper/lower curves, iris circles, brow lines, the mouth line and the open-mouth source).

Parts (each the master's own pixels; nothing redrawn, nothing made symmetric):
  base.png            the face layer with every moving feature and the residual hair outlines removed
                      (PLACEHOLDER fill: OpenCV inpainting; the approved paid tight-mask fills replace it)
  ear_r/l             ears (also left in the base for now; the base under them is a Phase C fill)
  blush_r/l           optional soft tint, opacity 0 by default
  eye_white_r/l       the eye white, completed behind the iris (placeholder fill)
  iris_r/l            iris with its dark rim, completed as a circle (placeholder fill under the lid)
  pupil_r/l, highlight_r/l
  lid_upper_r/l       upper lid line, lashes and wing      lid_lower_r/l  lower lid line
  brow_r/l            the brow stroke only (hair strands crossing it excluded)
  mouth_upper, mouth_lower       the closed mouth's contours
  mouth_interior, mouth_teeth, mouth_tongue, mouth_rim   from the approved "wide" talking shape
The nose stays in the base (fixed in Phase B).

Exactness: line parts are un-mixed against everything drawn below them at rest, so the rest pose rebuilds the
original face; tools/puppet.py --rest-check measures it.
"""
import json
import os
import sys

import cv2
import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)

# Rough brow and mouth lines per outfit (her right = viewer's left), refined from the pixels by refine_line.
FEATURES = {
    "painter_coat": {
        "brow_her_r": [(492, 279), (455, 272), (417, 267)],
        "brow_her_l": [(540, 277), (577, 263), (613, 254)],
        "mouth": [(514, 391), (529, 389), (544, 390)],
    },
    "cardigan": {
        "brow_her_r": [(500, 258), (456, 252), (412, 248)],
        "brow_her_l": [(535, 262), (577, 250), (619, 242)],
        "mouth": [(513, 365), (527, 363), (540, 363)],
    },
}


def refine_line(body, points, reach=6):
    """A brow's centre line: darkness-weighted centre of each column within reach of the rough line, smoothed
    (quadratic), sampled every 4 px."""
    pts = np.array(points, float)
    order = np.argsort(pts[:, 0])
    lum_ = body[..., :3] @ np.array([0.3, 0.59, 0.11])
    xs, ys = [], []
    for x in range(int(pts[:, 0].min()), int(pts[:, 0].max()) + 1):
        y0 = np.interp(x, pts[order, 0], pts[order, 1])
        lo, hi = int(round(y0 - reach)), int(round(y0 + reach)) + 1
        w = np.clip(150 - lum_[lo:hi, x], 0, None) * (body[lo:hi, x, 3] > 200)
        if w.sum() > 30:
            xs.append(x)
            ys.append(lo + (w * np.arange(hi - lo)).sum() / w.sum())
    c = np.polyfit(xs, ys, 2)
    first, last = pts[0, 0], pts[-1, 0]
    return [(float(x), float(np.polyval(c, x))) for x in np.linspace(first, last, max(3, int(abs(last - first) / 4)))]

# Per outfit: rough boxes only (the masks come from the pixels inside them).
CFG = {
    "cardigan": {
        "face": "outfits/cardigan/under.png",
        "eyes": {"r": (400, 255, 502, 322), "l": (542, 244, 630, 312)},     # her right eye is on the viewer's left
        "mouth_box": (498, 350, 556, 376),
        "nose_box": (508, 300, 532, 336),
        "ears": {"r": (404, 300, 30, 46), "l": (628, 292, 28, 46)},        # ellipse centre and radii
        "blush": {"r": (458, 330, 26, 11), "l": (590, 322, 26, 11)},
        "open_shape": "outfits/cardigan/face_mouth_wide.png",
        "closed_lids": "outfits/cardigan/face_blink_closed.png",
        "blink_keys": {"closing": "outfits/cardigan/face_blink_closing.png", "half": "outfits/cardigan/face_blink_half.png"},
        "skin": (238, 170, 136),
        "head_box": (380, 150, 680, 440),
    },
}


def smooth01(x):
    x = np.clip(x, 0, 1)
    return x * x * (3 - 2 * x)


def lum(rgb):
    return rgb[..., :3] @ np.array([0.3, 0.59, 0.11])


def save(outfit, name, rgb, a):
    out = np.zeros(rgb.shape[:2] + (4,), np.uint8)
    out[..., :3] = np.clip(np.rint(rgb), 0, 255)
    out[..., 3] = np.clip(np.rint(a * 255), 0, 255)
    out[out[..., 3] == 0] = 0
    d = os.path.join(ROOT, "outfits", outfit, "face")
    os.makedirs(d, exist_ok=True)
    Image.fromarray(out, "RGBA").save(os.path.join(d, f"{name}.png"))
    return f"outfits/{outfit}/face/{name}.png"


def inpaint(rgb, mask, r=4):
    return cv2.inpaint(np.clip(rgb, 0, 255).astype(np.uint8), mask.astype(np.uint8), r, cv2.INPAINT_TELEA).astype(np.float32)


def harmonic(rgb, unknown, iters=600):
    """Smooth fill: every unknown pixel becomes the average of its neighbours until it settles (a Laplace fill),
    so the skin's own shading continues across the hole with no texture or smear. Starts from inpainting."""
    out = inpaint(rgb, unknown, 5)
    ys, xs = np.nonzero(unknown)
    if not len(ys):
        return out
    y0, y1, x0, x1 = max(ys.min() - 2, 0), ys.max() + 3, max(xs.min() - 2, 0), xs.max() + 3
    sub = out[y0:y1, x0:x1].copy()
    m = unknown[y0:y1, x0:x1]
    k = np.array([[0, 0.25, 0], [0.25, 0, 0.25], [0, 0.25, 0]], np.float32)
    for _ in range(iters):
        avg = cv2.filter2D(sub, -1, k, borderType=cv2.BORDER_REPLICATE)
        sub[m] = avg[m]
    out[y0:y1, x0:x1] = sub
    return out


def unmix(orig, below, ink_lum=18.0, core=None):
    """Alpha and colour for a dark line drawn over `below` that gives exactly `orig` where it can."""
    lo, lb = lum(orig), lum(below)
    a = np.clip((lb - lo) / np.maximum(lb - ink_lum, 1.0), 0, 1)
    if core is not None:
        a = np.where(core, np.maximum(a, 0.0), 0.0)
    a = np.where(a > 0.02, a, 0.0)
    col = np.where(a[..., None] > 0, (orig - (1 - a[..., None]) * below) / np.maximum(a[..., None], 1e-3), 0)
    return np.clip(col, 0, 255), a


def curves_of(mask, x0, x1):
    """Top and bottom of a mask per column (NaN where empty), smoothed a little."""
    top = np.full(x1 - x0, np.nan)
    bot = np.full(x1 - x0, np.nan)
    for i, x in enumerate(range(x0, x1)):
        ys = np.nonzero(mask[:, x])[0]
        if len(ys):
            top[i], bot[i] = ys.min(), ys.max()
    return top, bot


def cut(outfit):
    c = CFG[outfit]
    src = np.array(Image.open(os.path.join(ROOT, c["face"])).convert("RGBA")).astype(np.float32)
    H, W = src.shape[:2]
    rgb = src[..., :3].copy()
    L = lum(rgb)
    hsv = cv2.cvtColor(np.clip(rgb, 0, 255).astype(np.uint8), cv2.COLOR_RGB2HSV).astype(np.float32)
    hue, sat = hsv[..., 0], hsv[..., 1] / 255
    zero = np.zeros((H, W), bool)
    skinlike = (L > 150) & (sat > 0.18) & (sat < 0.55) & (hue < 25)
    geo = {"outfit": outfit, "canvas": [W, H], "eyes": {}, "brows": {}, "mouth": {}}
    parts = {}
    remove = zero.copy()            # everything taken out of the base

    # ---------- eyes ----------
    eye_parts = {}
    for side, (x0, y0, x1, y1) in c["eyes"].items():
        box = zero.copy()
        box[y0:y1, x0:x1] = True
        white = box & (L > 140) & (sat < 0.24)
        iris = box & (sat > 0.5) & (hue >= 5) & (hue <= 25) & (L > 40)
        n, cc, st, _ = cv2.connectedComponentsWithStats(iris.astype(np.uint8))
        k = 1 + int(np.argmax(st[1:, 4]))
        core = cc == k
        # the iris as an ellipse fitted to its saturated core plus its dark rim (anime irises are taller than wide)
        rimmed = cv2.dilate(core.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
        rimmed |= box & (L < 120) & (cv2.dilate(core.astype(np.uint8), np.ones((7, 7), np.uint8)) > 0) & (sat > 0.35)
        cs_i, _ = cv2.findContours(rimmed.astype(np.uint8), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
        (ix, iy), (ew, eh), eang = cv2.fitEllipse(max(cs_i, key=cv2.contourArea))
        yy, xx = np.mgrid[0:H, 0:W]
        circle = cv2.ellipse(np.zeros((H, W), np.uint8), (int(round(ix)), int(round(iy))),
                             (int(round(ew / 2)), int(round(eh / 2))), eang, 0, 360, 1, -1) > 0
        circle &= ~(white & ~(cv2.erode(circle.astype(np.uint8), np.ones((5, 5), np.uint8)) > 0))
        ir = float(max(ew, eh) / 2)
        # the aperture: white and iris pixels joined, holes filled, the largest piece
        shade = box & (L > 105) & (sat < 0.34) & ~skinlike     # shaded white near the lids and the iris
        ap = (white | shade | (circle & (L < 250))) & box
        ap = cv2.morphologyEx(ap.astype(np.uint8), cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (5, 5)))
        n, cc, st, _ = cv2.connectedComponentsWithStats(ap)
        ap = cc == 1 + int(np.argmax(st[1:, 4]))
        cs, _ = cv2.findContours(ap.astype(np.uint8), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
        hull = cv2.convexHull(max(cs, key=cv2.contourArea))
        ap = cv2.fillPoly(np.zeros((H, W), np.uint8), [hull], 1) > 0
        ap &= (L > 60) | circle            # the hull's dark edge pixels belong to the lid lines
        ys, xs = np.nonzero(ap)
        ax0, ax1 = int(xs.min()), int(xs.max()) + 1
        top, bot = curves_of(ap, ax0, ax1)
        irisL = ap & circle
        pupil = irisL & (L < 62) & ((xx - ix) ** 2 + (yy - iy) ** 2 <= (0.62 * ir) ** 2)
        pupil = cv2.morphologyEx(pupil.astype(np.uint8), cv2.MORPH_OPEN, np.ones((2, 2), np.uint8)) > 0
        hl = irisL & (L > 225) & (sat < 0.3) & (cv2.erode(circle.astype(np.uint8), np.ones((5, 5), np.uint8)) > 0)
        hl = cv2.dilate(hl.astype(np.uint8), np.ones((2, 2), np.uint8)).astype(bool) & irisL
        # lids: the dark lines hugging the aperture (the largest dark piece above it is the lash line with its wing)
        band = cv2.dilate(ap.astype(np.uint8), cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (31, 23))) > 0
        dark = band & ~ap & (L < 150) & box
        upper_zone = yy < np.interp(xx, np.arange(ax0, ax1), np.nan_to_num((top + bot) / 2, nan=np.nanmean((top + bot) / 2)))
        up = dark & upper_zone
        n, cc, st, _ = cv2.connectedComponentsWithStats((up & (L < 90)).astype(np.uint8))
        k = 1 + int(np.argmax(st[1:, 4]))
        lash_core = cc == k
        # the whole lash line with its wing and inner corner: dark pixels joined to the core, inside an ellipse
        # around the aperture and no higher than 10 px over its top (so neither the brow nor hair can join)
        acx, acy = (ax0 + ax1) / 2, (np.nanmin(top) + np.nanmax(bot)) / 2
        zone = cv2.ellipse(np.zeros((H, W), np.uint8), (int(acx), int(acy)),
                           (int((ax1 - ax0) / 2 + 18), int((np.nanmax(bot) - np.nanmin(top)) / 2 + 9)), 0, 0, 360, 1, -1) > 0
        top_ext = np.interp(xx, np.arange(ax0, ax1), np.nan_to_num(top, nan=np.nanmin(top)))
        zone &= yy >= top_ext - 13
        dk = zone & (L < 115) & ~ap & upper_zone
        n, cc2, st2, _ = cv2.connectedComponentsWithStats(dk.astype(np.uint8))
        ids = np.unique(cc2[lash_core & dk])
        lash = np.isin(cc2, ids[ids > 0])
        # the inner corner's own dark pieces (not joined to the line) count too
        near_ap = cv2.dilate(ap.astype(np.uint8), np.ones((9, 9), np.uint8)) > 0
        for i in range(1, n):
            if st2[i, 4] >= 6 and i not in ids and (near_ap & (cc2 == i)).sum() >= 0.5 * st2[i, 4]:
                lash |= cc2 == i
        lash = (cv2.dilate(lash.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0) & zone & ~ap & (L < 135)
        low = dark & ~upper_zone
        lowc = cv2.dilate(ap.astype(np.uint8), np.ones((7, 7), np.uint8)) > 0
        lower = low & lowc & ~lash
        geo["eyes"][side] = {"x0": ax0, "top": [round(float(v), 2) for v in top], "bottom": [round(float(v), 2) for v in bot],
                             "iris": [round(float(ix), 2), round(float(iy), 2), round(float(ew) / 2, 2), round(float(eh) / 2, 2), round(float(eang), 1)]}
        eye_parts[side] = dict(ap=ap, iris=irisL, circle=circle, pupil=pupil, hl=hl, lash=lash, lower=lower, box=box)
        remove |= cv2.dilate((ap | lash | lower).astype(np.uint8), np.ones((5, 5), np.uint8)) > 0
        # eye-white slivers at the corners, just outside the measured opening
        corner = (cv2.dilate(ap.astype(np.uint8), np.ones((11, 11), np.uint8)) > 0) & (L > 175) & (sat < 0.3) & ~ap
        remove |= cv2.dilate(corner.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0

    # ---------- brows ----------
    brow_masks, brow_rgb, brow_a = {}, {}, {}
    for side, feat in (("r", "brow_her_r"), ("l", "brow_her_l")):
        pts = np.array(refine_line(src, FEATURES[outfit][feat]))
        xs_ = pts[:, 0]
        order = np.argsort(xs_)
        bx0, bx1 = int(np.floor(xs_.min())) - 2, int(np.ceil(xs_.max())) + 3
        top = np.full(bx1 - bx0, np.nan)
        bot = np.full(bx1 - bx0, np.nan)
        for i, x in enumerate(range(bx0, bx1)):
            yc = float(np.interp(x, xs_[order], pts[order, 1]))
            col = L[int(yc) - 9:int(yc) + 10, x]
            d = np.nonzero(col < 120)[0]
            if len(d):
                # the run of dark pixels through the centre line only
                ci = 9
                run = d[np.abs(d - ci).argmin()]
                a = b = run
                while a - 1 in d:
                    a -= 1
                while b + 1 in d:
                    b += 1
                top[i], bot[i] = int(yc) - 9 + a, int(yc) - 9 + b
        th = bot - top
        cen = (top + bot) / 2
        idx = np.arange(len(th))
        xcol = bx0 + idx
        # the brow's own line: a quadratic fitted to the dark runs, refitted without the runs far from it
        ok = ~np.isnan(th) & (th <= 7)
        for _ in range(4):
            co = np.polyfit(xcol[ok], cen[ok], 2)
            res = np.abs(np.polyval(co, xcol) - cen)
            ok = ~np.isnan(th) & (th <= 7) & (res < 2.0)
        mid = np.polyval(co, xcol)
        med = float(np.percentile(th[ok], 70))
        bad = ~ok
        t = np.clip((xcol - pts[0, 0]) / (pts[-1, 0] - pts[0, 0]), 0, 1)       # 0 inner end, 1 outer end
        # thickness: her own brow's, column by column where it shows clean, carried across the crossings
        th_ok = np.where(ok, th, np.nan)
        th_i = np.interp(idx, idx[ok], th_ok[ok]) if ok.sum() > 2 else np.full(len(idx), med)
        th_i = np.convolve(np.pad(th_i, 2, mode="edge"), np.ones(5) / 5, "valid")
        half = np.clip(th_i, 1.0, med + 1.0) / 2 * (1 - 0.35 * smooth01((t - 0.8) / 0.2))
        m = zero.copy()
        for i, x in enumerate(range(bx0, bx1)):
            y_a, y_b = int(np.floor(mid[i] - half[i] - 1)), int(np.ceil(mid[i] + half[i] + 1))
            m[y_a:y_b + 1, x] = True
        # the brow as one continuous stroke at its own height and thickness; where a strand crossed it, its colour is
        # carried in from the brow on either side
        prof = np.zeros((H, W), np.float32)
        for i, x in enumerate(range(bx0, bx1)):
            yc = np.arange(H, dtype=np.float32)
            prof[:, x] = np.clip(half[i] + 0.8 - np.abs(yc - mid[i]), 0, 1)
        bad_cols = np.zeros((H, W), bool)
        bad_cols[:, bx0:bx1] = bad[None, :]
        known = m & (L < 150) & ~bad_cols
        ink = np.median(rgb[m & (L < 90)], axis=0)
        brow_rgb[side] = np.where(known[..., None], rgb, ink)
        print(f"  brow {side}: {int(bad.sum())} of {len(bad)} columns crossed by strands or blobs; ink {ink.round()}")
        brow_a[side] = prof * m
        brow_masks[side] = m
        geo["brows"][side] = {"x0": bx0, "mid": [round(float(v), 2) for v in mid], "crossed": [bool(v) for v in (np.nan_to_num(th, nan=0) > 7)],
                              "inner_x": float(pts[0, 0]), "outer_x": float(pts[-1, 0])}
        remove |= cv2.dilate(m.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0

    # ---------- mouth ----------
    mx0, my0, mx1, my1 = c["mouth_box"]
    mbox = zero.copy()
    mbox[my0:my1, mx0:mx1] = True
    skin_ref = np.median(rgb[mbox & skinlike], axis=0)
    dev = np.abs(rgb - skin_ref).max(-1)
    mline = mbox & (L < lum(skin_ref) - 22)
    n, cc, st, _ = cv2.connectedComponentsWithStats(mline.astype(np.uint8))
    keep = [i for i in range(1, n) if st[i, 4] >= 6]
    mline = np.isin(cc, keep)
    ys, xs = np.nonzero(mline)
    m_top, m_bot = curves_of(mline, int(xs.min()), int(xs.max()) + 1)
    mx_a, mx_b = int(xs.min()), int(xs.max()) + 1
    mid_line = (m_top + m_bot) / 2
    ok = ~np.isnan(mid_line)
    mid_line = np.interp(np.arange(len(mid_line)), np.nonzero(ok)[0], mid_line[ok])
    upper = cv2.dilate(mline.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
    upper &= mbox & (dev > 10)
    below_line = zero.copy()
    for i, x in enumerate(range(mx_a, mx_b)):
        below_line[int(mid_line[i]) + 3:int(mid_line[i]) + 9, x] = True
    lower = below_line & mbox & (dev > 6) & ~upper
    geo["mouth"] = {"x0": mx_a, "line": [round(float(v), 2) for v in mid_line], "cx": (mx_a + mx_b) / 2,
                    "width": mx_b - mx_a}
    remove |= cv2.dilate((upper | lower).astype(np.uint8), np.ones((3, 3), np.uint8)) > 0

    # ---------- residual hair outlines inside the face ----------
    eyes_big_s = zero.copy()
    for (ex0, ey0, ex1, ey1) in c["eyes"].values():
        eyes_big_s[ey0 - 30:ey1 + 6, ex0 - 16:ex1 + 16] = True
    hb = zero.copy()
    hx0, hy0, hx1, hy1 = c["head_box"]
    hb[hy0:hy1, hx0:hx1] = True
    face = cv2.morphologyEx((skinlike & hb).astype(np.uint8), cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (31, 31)))
    cs, _ = cv2.findContours(face, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    face = cv2.drawContours(np.zeros((H, W), np.uint8), [max(cs, key=cv2.contourArea)], -1, 1, -1)
    face = cv2.erode(face, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (13, 13))) > 0
    nx0, ny0, nx1, ny1 = c["nose_box"]
    nose = zero.copy()
    nose[ny0:ny1, nx0:nx1] = True
    ears = zero.copy()
    for side, (ex, ey, ea, eb) in c["ears"].items():
        e = cv2.ellipse(np.zeros((H, W), np.uint8), (ex, ey), (ea, eb), 0, 0, 360, 1, -1) > 0
        ears |= e
    # strand outlines are thin (1-3 px) light or dark lines: what a 7 px opening/closing takes away
    k7 = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (7, 7))
    g = np.clip(rgb, 0, 255).astype(np.uint8)
    thin = np.maximum(cv2.morphologyEx(g, cv2.MORPH_TOPHAT, k7).max(-1), cv2.morphologyEx(g, cv2.MORPH_BLACKHAT, k7).max(-1))
    stray = face & ~nose & ~ears & ~remove & (thin > 10)
    stray = cv2.dilate(stray.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
    # below the mouth there is no hair over the face: the jaw outline and neck shading stay exactly as drawn
    mx0_, _, mx1_, my1_ = c["mouth_box"]
    jaw = (yy > my1_ + 6) & (xx > mx0_ - 60) & (xx < mx1_ + 60)
    stray &= ~jaw
    # the brow ends' rough fill (hair-coloured blobs) left in the face layer under the hair pieces
    blobs = zero.copy()
    for side, m in brow_masks.items():
        zone = cv2.dilate(m.astype(np.uint8), cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (41, 21))) > 0
        blobs |= zone & (L < 120) & ~m & ~cv2.dilate(sum(eye_parts[s]["lash"] for s in eye_parts).astype(np.uint8), np.ones((5, 5), np.uint8)).astype(bool)
    # blobs only where the hair pieces cover them at rest (visible parts are part of how she looks now)
    pose = json.load(open(os.path.join(ROOT, "rig", "poses", f"{outfit}_front.json")))
    cover = np.zeros((H, W), np.float32)
    for l in pose["layers"]:
        if l["id"].startswith("hair_"):
            cover = np.maximum(cover, np.array(Image.open(os.path.join(ROOT, l["file"])).convert("RGBA"))[..., 3] / 255.0)
    blobs &= cv2.erode((cover > 0.9).astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
    hair_like = stray | blobs
    # hair strands baked into the face layer that show at rest (dark strands and their light outlines): lifted into
    # their own layer drawn over the face parts, so the brows and lids are clean and the look at rest is unchanged
    feats = zero.copy()
    for p_ in eye_parts.values():
        feats |= p_["ap"] | p_["lash"] | p_["lower"]
    feats |= upper | lower | nose | ears
    core_b = zero.copy()
    for side_, b_ in geo["brows"].items():
        mid_ = np.array(b_["mid"])
        for i_, x_ in enumerate(range(b_["x0"], b_["x0"] + len(mid_))):
            if b_["crossed"][i_]:
                continue                       # a strand crosses here: it stays over the brow, as at rest
            core_b[int(round(mid_[i_])) - 1:int(round(mid_[i_])) + 2, x_] = True
    # strands (dark hair and its outlines) keep the look at rest on their own layer; around each eye the thin lines
    # are lid creases, not hair: they go with the eyelids (only very dark hair stays a strand there)
    lidband = zero.copy()
    for s_, p_ in eye_parts.items():
        e_ = geo["eyes"][s_]
        t_ = np.interp(xx, e_["x0"] + np.arange(len(e_["top"])), e_["top"])
        b_ = np.interp(xx, e_["x0"] + np.arange(len(e_["bottom"])), e_["bottom"])
        xs_ = e_["x0"], e_["x0"] + len(e_["top"])
        band_ = (yy >= t_ - 12) & (yy <= b_ + 5) & (xx >= xs_[0] - 14) & (xx <= xs_[1] + 14)
        creases = band_ & stray & ~p_["ap"] & ~p_["lash"] & ~p_["lower"] & ~((L < 95) & (sat < 0.5)) & (L < 165)
        mid_ = (t_ + b_) / 2
        p_["lash"] = p_["lash"] | (creases & (yy < mid_))
        p_["lower"] = p_["lower"] | (creases & (yy >= mid_))
        lidband |= band_
    feats = zero.copy()
    for p_ in eye_parts.values():
        feats |= p_["ap"] | p_["lash"] | p_["lower"]
    feats |= upper | lower | nose | ears
    # (a strand's light outline crossing a brow stays a strand: at rest it covers the brow there, as in her art)
    strands = hb & (face | eyes_big_s) & ~feats & ((((L < 125) & (sat < 0.5)) & ~core_b) | (stray & (L > 120)))
    strands &= ~(lidband & ~((L < 95) & (sat < 0.5)))
    strands &= ~jaw
    strands &= ~(cv2.erode((cover > 0.9).astype(np.uint8), np.ones((3, 3), np.uint8)) > 0)    # hidden: just fill
    n_, cc_, st_, _ = cv2.connectedComponentsWithStats(strands.astype(np.uint8))
    strands = np.isin(cc_, [i for i in range(1, n_) if st_[i, 4] >= 4])
    strands = ((cv2.dilate(strands.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0) & hb & ~feats & ~core_b & ~lidband) | \
        (strands & lidband)
    # the brows are drawn over the baked strands now: strand pixels the brow covers at rest leave the strand layer,
    # so a moved brow leaves no copy of itself behind
    under_brow = (sum(brow_a.values()) > 0.3)
    strands &= ~under_brow
    # where hair lies above and below the brow, the hair continues behind it (so a raised brow uncovers hair)
    dark_str = strands & (L < 110)
    bridged = cv2.morphologyEx(dark_str.astype(np.uint8), cv2.MORPH_CLOSE, np.ones((13, 3), np.uint8)) > 0
    behind_brow = under_brow & bridged & ~strands
    strand_rgb = rgb.copy()
    if behind_brow.any():
        ys_, xs_ = np.nonzero(behind_brow)
        bx_ = (slice(max(ys_.min() - 12, 0), ys_.max() + 13), slice(max(xs_.min() - 12, 0), xs_.max() + 13))
        src_ = ~dark_str[bx_]
        strand_rgb[bx_] = cv2.inpaint(np.clip(rgb[bx_], 0, 255).astype(np.uint8), src_.astype(np.uint8), 4, cv2.INPAINT_TELEA).astype(np.float32)
        strand_rgb = np.where(behind_brow[..., None], strand_rgb, rgb)
    strands |= behind_brow
    # ---------- base: placeholder fill ----------
    fill = remove | hair_like | strands
    # skin only feeds the fill: every non-skin pixel of the head is masked while inpainting, and only `fill` is kept
    eyes_big = zero.copy()
    for (x0, y0, x1, y1) in c["eyes"].values():
        eyes_big[y0 - 8:y1 + 6, x0 - 16:x1 + 16] = True
    shadowskin = (L > 95) & (sat > 0.15) & (sat < 0.62) & (hue < 25)     # skin, shadowed skin by the hair included
    feed = fill | (hb & (face | eyes_big) & ~shadowskin & ~nose & ~ears)
    base = np.where(fill[..., None], harmonic(rgb, feed), rgb)
    # under the brows and strands inside her hair mass, the base is hair, not skin: filled from the dark hair around
    darkfrac = cv2.blur(((L < 110) & ~remove).astype(np.float32), (15, 15))
    hairy = fill & (darkfrac > 0.45) & ~eyes_big
    if hairy.any():
        hm = hairy | ~((L < 110) & ~fill)
        ys_, xs_ = np.nonzero(hairy)
        bx_ = (slice(max(ys_.min() - 20, 0), ys_.max() + 21), slice(max(xs_.min() - 20, 0), xs_.max() + 21))
        hfill = base.copy()
        hfill[bx_] = cv2.inpaint(np.clip(rgb[bx_], 0, 255).astype(np.uint8), hm[bx_].astype(np.uint8), 5, cv2.INPAINT_TELEA).astype(np.float32)
        base = np.where(hairy[..., None], hfill, base)
    # second pass: anything still not smooth skin on the face (specks and bits of outline) is filled the same way
    zone_ = hb & face & ~nose & ~ears & ~eyes_big & ~jaw
    for k_, thr in ((9, 7), (31, 5)):
        med = cv2.medianBlur(np.clip(base, 0, 255).astype(np.uint8), k_).astype(np.float32)
        left = zone_ & (np.abs(base - med).max(-1) > thr)
        left = (cv2.dilate(left.astype(np.uint8), np.ones((5, 5), np.uint8)) > 0) & zone_
        if left.any():
            base = np.where(left[..., None], harmonic(base, left), base)
            fill |= left
    # eye sockets: the approved closed-blink lid skin where it exists (its lid line itself is filled smoothly)
    if c.get("closed_lids"):
        cl0 = np.array(Image.open(os.path.join(ROOT, c["closed_lids"])).convert("RGBA")).astype(np.float32)
        ca0 = cl0[..., 3] / 255
        comp0 = cl0[..., :3] * ca0[..., None] + rgb * (1 - ca0[..., None])
        lid_line = cv2.dilate(((ca0 > 0.3) & (lum(comp0) < 150)).astype(np.uint8), np.ones((5, 5), np.uint8)) > 0
        sockets = fill & eyes_big
        use = sockets & np.zeros_like(sockets)        # (the blink patch's own skin left a tone seam: smooth fill only)
        lidskin = np.where(use[..., None], comp0, base)
        lidskin = np.where((sockets & ~use)[..., None], harmonic(lidskin, sockets & ~use), lidskin)
        base = np.where(sockets[..., None], lidskin, base)
    base_a = src[..., 3] / 255
    parts["base"] = (base, base_a)

    # ---------- parts, drawn in order, each un-mixed against what is under it at rest ----------
    below = base.copy()
    order = []

    def over(name, col, a):
        nonlocal below
        parts[name] = (col, a)
        order.append(name)
        below = col * a[..., None] + below * (1 - a[..., None])

    for side, (ex, ey, ea, eb) in c["ears"].items():
        e = cv2.ellipse(np.zeros((H, W), np.uint8), (ex, ey), (ea, eb), 0, 0, 360, 1, -1) > 0
        e &= (L > 90) & (base_a > 0.5) & ~skinlike | (e & skinlike)
        e &= ~eyes_big_s & ~(cv2.dilate(remove.astype(np.uint8), np.ones((5, 5), np.uint8)) > 0)   # the ear only
        over(f"ear_{side}", rgb, e.astype(np.float32))
    for side, (bx, by, ba, bb) in c["blush"].items():
        g = np.exp(-(((np.mgrid[0:H, 0:W][1] - bx) / ba) ** 2 + ((np.mgrid[0:H, 0:W][0] - by) / bb) ** 2) * 1.6)
        col = np.broadcast_to(np.array([236.0, 120.0, 122.0]), (H, W, 3)).copy()
        parts[f"blush_{side}"] = (col, (0.45 * g).astype(np.float32))      # drawn at the blush parameter (0 = off)
    for side, p in eye_parts.items():
        ap = p["ap"]
        # eye white: her own white wherever it shows; behind the iris (and its rim) a smooth fill from that white,
        # so a look to the side uncovers white that matches, with no arc left behind
        near_c = cv2.dilate(p["circle"].astype(np.uint8), cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (9, 9))) > 0
        whiteish = (L > 175) & (sat < 0.3)
        near3 = cv2.dilate(p["circle"].astype(np.uint8), cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (5, 5))) > 0
        rim = ap & ~p["circle"] & near3 & (L < 120)                       # the iris's dark outline
        # the light ring hugging the iris is filled smoothly in the eye white (so no arc stays behind when it moves)
        ring = ap & ~p["circle"] & near3 & ~rim
        # light pixels on the ellipse's own edge (the white under the lash line, eye white) stay with the eye white
        inner5 = cv2.erode(p["circle"].astype(np.uint8), cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (7, 7))) > 0
        light_edge = p["circle"] & ap & ~inner5 & (L > 165) & (sat < 0.4) & ~p["hl"]
        known_w = (ap & ~p["circle"] & ~rim & ~ring & ~p["pupil"] & ~p["hl"]) | light_edge
        around = cv2.dilate(ap.astype(np.uint8), np.ones((7, 7), np.uint8)) > 0
        # (outside the eye the fill leans on her shaded eye-white colour at the lids, not on pure white)
        lid_white = np.median(rgb[known_w & ~(cv2.erode(ap.astype(np.uint8), np.ones((5, 5), np.uint8)) > 0)], axis=0)
        wrgb = harmonic(np.where(known_w[..., None], rgb, lid_white), around & ~known_w, iters=900)
        # under the upper lid the eye white is in the lid's shadow (as her art shows at the lid line): the filled part
        # behind the iris darkens toward the lid, so looking down uncovers shaded white, not a bright ring
        e_ = geo["eyes"][side]
        topc = np.interp(xx, e_["x0"] + np.arange(len(e_["top"])), np.array(e_["top"], float))
        dtop = np.clip((yy - topc) / 7.0, 0, 1) ** 0.8
        # the lid's shadow on the white: her eye white darkened toward her lash colour (as at her lid line)
        whites_ = rgb[known_w & (L > 175)]
        lash_ = rgb[p["lash"] & (L < 70)]
        shade = 0.6 * (np.median(whites_, axis=0) if len(whites_) else lid_white) + 0.4 * (np.median(lash_, axis=0) if len(lash_) else np.array([60.0, 40, 40]))
        filled_w = around & ~known_w
        wrgb = np.where(filled_w[..., None], wrgb * dtop[..., None] + shade * (1 - dtop[..., None]), wrgb)
        over(f"eye_white_{side}", wrgb, ap.astype(np.float32))
        # iris: its pixels and dark rim, completed as an ellipse under the lid from its own colours
        iris_px = ((p["circle"] & ap) | rim) & ~light_edge
        iris_full = (p["circle"] | rim) & ~light_edge
        ys_, xs_ = np.nonzero(iris_full)
        bx = (slice(ys_.min() - 3, ys_.max() + 4), slice(xs_.min() - 3, xs_.max() + 4))
        ir_rgb = rgb.copy()
        sub = np.clip(rgb[bx], 0, 255).astype(np.uint8)
        fillm = (~iris_px[bx] | p["pupil"][bx] | p["hl"][bx]).astype(np.uint8)
        ir_rgb[bx] = cv2.inpaint(sub, fillm, 4, cv2.INPAINT_TELEA).astype(np.float32)   # only from iris colours
        ir_rgb = np.where(iris_px[..., None] & ~(p["pupil"] | p["hl"])[..., None], rgb, ir_rgb)
        parts[f"iris_{side}"] = (ir_rgb, iris_full.astype(np.float32))
        order.append(f"iris_{side}")
        below = np.where(iris_px[..., None], rgb, below)
        pup_a = p["pupil"].astype(np.float32)
        parts[f"pupil_{side}"] = (rgb, pup_a)
        order.append(f"pupil_{side}")
        hl_col, hl_a = rgb, p["hl"].astype(np.float32)
        parts[f"highlight_{side}"] = (hl_col, hl_a)
        order.append(f"highlight_{side}")
        # lids are un-mixed against the skin they will move over (not the eye white), so no white rides along
        # the lower lid line: her line colour (no un-mixed reds that smear when it rises over skin), its alpha from
        # how dark it is over what lies under it at rest
        _, a = unmix(rgb, below, core=p["lower"])
        ink_l = np.median(rgb[p["lower"] & (L < 110)], axis=0) if (p["lower"] & (L < 110)).any() else np.array([70.0, 40, 35])
        col = np.broadcast_to(ink_l, rgb.shape).copy()
        over(f"lid_lower_{side}", col, a)
        col, a = unmix(rgb, base, core=p["lash"])
        over(f"lid_upper_{side}", col, a)
    # the closed keyform: the approved blink's closed lid line (thin curved line and its wing), drawn as the eye
    # closes; its skin comes from the eye-socket fill under it
    cl = np.array(Image.open(os.path.join(ROOT, c["closed_lids"])).convert("RGBA")).astype(np.float32)
    cla = cl[..., 3] / 255
    comp = cl[..., :3] * cla[..., None] + rgb * (1 - cla[..., None])
    Lc = lum(comp)
    for side, p in eye_parts.items():
        zone = cv2.dilate((p["ap"] | p["lash"] | p["lower"]).astype(np.uint8), np.ones((9, 9), np.uint8)) > 0
        line = zone & (cla > 0.5) & (Lc < 120)
        n_, cc_, st_, _ = cv2.connectedComponentsWithStats(line.astype(np.uint8))
        keep_ = [i for i in range(1, n_) if st_[i, 4] >= 15]
        line = cv2.dilate(np.isin(cc_, keep_).astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
        line &= zone & (cla > 0.3)
        skin_l = np.median(Lc[zone & (cla > 0.5) & (Lc > 150)])
        a_ = np.clip((skin_l - Lc) / max(skin_l - 25, 1), 0, 1) * line
        ink_ = np.median(comp[line & (Lc < 70)], axis=0)
        parts[f"lid_closed_{side}"] = (np.broadcast_to(ink_, comp.shape).copy(), a_.astype(np.float32))
        # the closed eye's skin, straight from the approved closed blink: faded in as the lids meet, so the closed
        # eye is the approved one (no flat fill showing at the temples); never over the brows, which move
        big = cv2.dilate((p["ap"] | p["lash"] | p["lower"]).astype(np.uint8), np.ones((17, 17), np.uint8)) > 0
        skin_m = cv2.GaussianBlur((big & (cla > 0.02)).astype(np.float32), (0, 0), 2.5) * (cla > 0.0)
        browz = cv2.dilate(sum(m.astype(np.uint8) for m in brow_masks.values()), np.ones((5, 5), np.uint8)) > 0
        skin_m = np.where(browz, 0, skin_m)
        parts[f"closed_skin_{side}"] = (comp.copy(), skin_m.astype(np.float32))
        ys_, xs_ = np.nonzero(a_ > 0.5)
        geo["eyes"][side]["closed_line"] = [int(xs_.min()), int(xs_.max())]
    # the approved blink's in-between lid lines (closing, half): keyforms the moving upper lid blends through, so a
    # blink passes through the approved shapes; each is kept with where its lid edge sits per column
    for key, kpath in c.get("blink_keys", {}).items():
        kim = np.array(Image.open(os.path.join(ROOT, kpath)).convert("RGBA")).astype(np.float32)
        ka = kim[..., 3] / 255
        kc = kim[..., :3] * ka[..., None] + rgb * (1 - ka[..., None])
        Lk = lum(kc)
        for side, p in eye_parts.items():
            e = geo["eyes"][side]
            t0 = np.array(e["top"]); b0 = np.array(e["bottom"]); n0 = len(t0); ex0 = e["x0"]
            zone = cv2.dilate((p["ap"] | p["lash"]).astype(np.uint8), np.ones((9, 9), np.uint8)) > 0
            dark = zone & (ka > 0.5) & (Lk < 110)
            n_, cc_, st_, cen_ = cv2.connectedComponentsWithStats(dark.astype(np.uint8))
            mid = np.interp(cen_[:, 0], ex0 + np.arange(n0), b0 - 0.3 * (b0 - t0))
            keep_ = [i for i in range(1, n_) if st_[i, 2] >= 20 and cen_[i, 1] < mid[i]]
            line = np.isin(cc_, keep_)
            line = cv2.dilate(line.astype(np.uint8), np.ones((3, 3), np.uint8)).astype(bool) & zone & (ka > 0.3)
            skin_l = np.median(Lk[zone & (ka > 0.5) & (Lk > 150)])
            a_ = np.clip((skin_l - Lk) / max(skin_l - 25, 1), 0, 1) * line
            ink_ = np.median(kc[line & (Lk < 70)], axis=0)
            parts[f"lid_{key}_{side}"] = (np.broadcast_to(ink_, kc.shape).copy(), a_.astype(np.float32))
            # lid edge: lowest strong ink per column over the eye's columns (the open lid's edge where none)
            edge = []
            for j in range(n0):
                ys = np.nonzero(a_[:, ex0 + j] > 0.5)[0]
                edge.append(float(ys.max()) if len(ys) else np.nan)
            edge = np.array(edge)
            ok = ~np.isnan(edge)
            edge = np.interp(np.arange(n0), np.nonzero(ok)[0], edge[ok]) if ok.any() else t0
            edge = cv2.GaussianBlur(edge.astype(np.float32).reshape(1, -1), (0, 0), 2.0).ravel()
            geo["eyes"][side][f"top_{key}"] = [round(float(v), 2) for v in np.minimum(np.maximum(edge, t0), b0)]
    for side, m in brow_masks.items():
        # where the brow shows clean (no strand across it) it is un-mixed exactly; across a strand, the carried stroke
        # a smooth stroke (the brow's own line, thickness and taper); its colour is the original brow's where the
        # brow shows clean, its ink where a strand or blob crossed it
        ucol, ua = unmix(rgb, below, core=m)
        clean = (L < 120) & m & (ua > 0.5)
        col = np.where(clean[..., None], ucol, brow_rgb[side])
        line_px = m & (L < 100) & (brow_a[side] > 0.9)
        col = np.where(clean[..., None], col, np.median(rgb[line_px], axis=0))
        a = brow_a[side]
        over(f"brow_{side}", col, a)
    col, a = unmix(rgb, below, core=lower)
    # the lower lip is lighter than the skin in places: keep those pixels exactly
    lighter = lower & (L > lum(below) + 2)
    col = np.where(lighter[..., None], rgb, col)
    a = np.where(lighter, 1.0, a)
    over("mouth_lower", col, a)
    col, a = unmix(rgb, below, core=upper)
    over("mouth_upper", col, a)
    over("hair_strands", strand_rgb, strands.astype(np.float32))

    # ---------- the open-mouth source (approved "wide" shape) ----------
    shp = np.array(Image.open(os.path.join(ROOT, c["open_shape"])).convert("RGBA")).astype(np.float32)
    sa = shp[..., 3] / 255
    srgb = shp[..., :3]
    sl = lum(srgb)
    shsv = cv2.cvtColor(np.clip(srgb, 0, 255).astype(np.uint8), cv2.COLOR_RGB2HSV).astype(np.float32)
    sdev = np.abs(srgb - skin_ref).max(-1)
    hole = (sa > 0.5) & (sdev > 30)
    hole = cv2.morphologyEx(hole.astype(np.uint8), cv2.MORPH_CLOSE, np.ones((3, 3), np.uint8)) > 0
    n, cc, st, _ = cv2.connectedComponentsWithStats(hole.astype(np.uint8))
    hole = cc == 1 + int(np.argmax(st[1:, 4]))
    cs, _ = cv2.findContours(hole.astype(np.uint8), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    hole = cv2.drawContours(np.zeros((H, W), np.uint8), cs, -1, 1, -1) > 0
    ys, xs = np.nonzero(hole)
    rim = hole & ~(cv2.erode(hole.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0) | (hole & (sl < 70))
    inner = hole & ~rim
    teeth = inner & (sl > 185) & (shsv[..., 1] < 70)
    tongue = inner & (shsv[..., 1] > 90) & (sl > 105) & ~teeth
    tongue &= np.mgrid[0:H, 0:W][0] > ys.mean()
    interior = inner & ~teeth & ~tongue
    for name, m in (("mouth_interior", interior | teeth | tongue), ("mouth_tongue", tongue), ("mouth_teeth", teeth),
                    ("mouth_rim", rim)):
        parts[name] = (srgb, m.astype(np.float32))
    s_top, s_bot = curves_of(hole, int(xs.min()), int(xs.max()) + 1)
    geo["mouth"]["open_source"] = {"x0": int(xs.min()), "top": [round(float(v), 2) for v in s_top],
                                   "bottom": [round(float(v), 2) for v in s_bot]}

    files = {name: save(outfit, name, col, a) for name, (col, a) in parts.items()}
    # a review sheet of the masks
    geo["files"] = files
    geo["draw_order"] = ["ear_r", "ear_l", "blush_r", "blush_l"] + [f"{p}_{s}" for s in ("r", "l") for p in
                         ("eye_white", "iris", "pupil", "highlight", "lid_lower", "lid_upper")] + \
                        ["brow_r", "brow_l", "mouth_interior", "mouth_tongue", "mouth_teeth", "mouth_rim", "mouth_lower", "mouth_upper", "hair_strands"]
    geo["placeholder_fills"] = {"base": int(fill.sum()), "hair_outlines_removed": int(hair_like.sum())}
    os.makedirs(os.path.join(ROOT, "rig", "face_rigs"), exist_ok=True)
    with open(os.path.join(ROOT, "rig", "face_rigs", f"{outfit}.json"), "w") as f:
        json.dump(geo, f, indent=1)
    masks = {"brow": sum(brow_masks.values()) > 0, "remove": remove, "hair_outlines": hair_like}
    for s, p in eye_parts.items():
        for k in ("ap", "iris", "pupil", "hl", "lash", "lower"):
            masks[f"{k}_{s}"] = p[k]
    masks["mouth_upper"], masks["mouth_lower"] = upper, lower
    np.savez_compressed("/tmp/face_masks_%s.npz" % outfit, **{k: v.astype(bool) for k, v in masks.items()})
    print(f"{outfit}: {len(files)} parts; placeholder fill {int(fill.sum())} px (hair outlines {int(hair_like.sum())} px)")


if __name__ == "__main__":
    cut(sys.argv[1] if len(sys.argv) > 1 else "cardigan")
