"""Blink lids for Adult Starai, painted on her own open eyes.

Adapted from the other Star app's approved blink painter (heytylo-png/star-app-2-live,
scripts/paint-blink-lids.py, "pass 4b", approved by the owner 2026-09-26): the lids are painted onto
the open-eye art, nothing is copied from another picture.

  * each eye's opening (upper lash, white, iris, lower lid line) is found in the art and its outline
    smoothed; every shape is drawn at 8x and averaged down, so all edges are antialiased.
  * skin under a lid = a screened-Poisson fill: continuous with her own skin around the opening,
    relaxing to a tone carried down from the shadow band just above the opening to the closed lash
    line (where the lash hides the change to the cheek tone), with a light grain like her cheek.
  * closing (02) and half (03): skin above a new lid-edge curve, her own dark upper lash painted as
    one tapered stroke on that curve (thickness measured off her lash, outer flick kept), a soft
    contact shadow under it; the iris and white below the curve are her own pixels.
  * closed (04): the whole opening becomes skin and one tapered crescent lash is painted low in it.
  * lid-edge curves go from her open lid line toward the closed line: 02 just covers the iris
    highlight (about a quarter of the iris), 03 crosses the middle of the iris, so the lash flattens
    as it falls, as in the reference.
Brows, face and everything outside the eye openings are untouched. The hair strands over the eyes
are their own layer above, so nothing needs tapering here.

Writes parts/face_blink_closing.png, face_blink_half.png, face_blink_closed.png (patches on the
canvas, drawn over the open eyes and under the hair) and previews/blink_lids.png.
Run from the repo root after tools/eyes.py build:  python3 art/starai-rig/tools/blink_lids.py [painter_coat|cardigan]
(cardigan: after tools/cardigan_face.py build; writes outfits/cardigan/face_blink_*.png)
"""
import os

import cv2
import numpy as np
from scipy import ndimage as ndi
from scipy.sparse import csr_matrix, lil_matrix
from scipy.sparse.linalg import spsolve

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
S = 8                     # supersampling for antialiased shapes
FRACTION = {"closing": 0.38, "half": 0.72}     # how far each lid edge has gone from open toward closed
LASH_UP = 0.42            # share of the closed lash's thickness above its centre line
LAM = 1 / 14.0 ** 2       # screened-Poisson: how quickly the fill relaxes to the base tone (small: follows her skin around)
GRAIN = np.zeros(3)       # set in main() from her cheek

# Traced on the clean body layer (outfits/painter_coat/under_hair.png), canvas pixels.
# r = her right eye (left of the picture), l = her left eye. For each eye:
#   open:   the opening's outline (upper lash with its outer flick, white, iris, lower lid line)
#   lid:    the open lid edge (lower edge of the upper lash), corner to corner, x ascending
#   closed: the closed lash line, corner to corner: low in the opening, meeting the lid at both corners
#   thick:  the upper lash's thickness along x, measured off her lash (thick outside, fine inside)
#   highlight: the iris highlight (x0, x1, lowest y): the closing lid covers it
#   outer:  which end is the outer corner
EYES = {
    "r": {"box": (392, 280, 500, 332), "outer": "left",
          "open": [(398, 292.5), (404, 290.5), (412, 289.5), (420, 289), (428, 288.5), (436, 288.3), (444, 288.3),
                   (452, 288.6), (460, 289.4), (468, 291), (475, 293.3), (481, 296.5), (486, 300.5), (490, 305),
                   (493, 309.5), (491, 313.5), (487, 317.5), (481, 321.5), (474, 324.8), (466, 326.4), (457, 326.6),
                   (449, 325), (442, 321.8), (435, 317.5), (429, 312), (425, 306.5), (422, 302.5), (414, 300.5),
                   (406, 299), (400, 296)],
          "lid": [(422, 302.5), (428, 300.5), (436, 299), (444, 298), (452, 297.5), (460, 297.5), (468, 298.3),
                  (475, 300), (481, 302.5), (486, 305.5), (490, 308.5), (493, 309.5)],
          "closed": [(422, 302.8), (428, 306.5), (435, 310.2), (443, 313.2), (451, 315), (459, 315.8), (467, 315.6),
                     (474, 314.6), (480, 313.3), (486, 311.8), (493, 310)],
          "thick": [(422, 10), (430, 11), (440, 10), (450, 9), (460, 8), (470, 6.5), (478, 5.5), (485, 4), (490, 2.2),
                    (493, 0.6)],
          "highlight": (455, 462, 303)},
    "l": {"box": (552, 272, 634, 322), "outer": "right",
          "open": [(557, 300.5), (560, 296), (564, 292.5), (569, 289.5), (575, 286.5), (582, 283.5), (590, 281),
                   (598, 279.3), (606, 278.2), (614, 277.6), (621, 277.8), (627, 278.5), (630, 279.5), (627, 282.5),
                   (622, 286), (619, 291), (616, 297), (612, 303.5), (607, 309), (600, 313.8), (592, 317), (583, 318.4),
                   (574, 317.6), (567, 315), (562, 311), (559, 306)],
          "lid": [(557, 300.5), (561, 298.5), (566, 296), (572, 293.5), (580, 291), (588, 289.2), (596, 287.8),
                  (604, 286.6), (612, 286.2), (618, 287), (621, 288)],
          "closed": [(557, 300.8), (562, 303.8), (568, 306.8), (575, 309), (583, 310.2), (591, 310), (599, 308.5),
                     (606, 305.8), (612, 301.5), (617, 296), (621, 289)],
          "thick": [(557, 0.6), (561, 2.5), (566, 4.5), (572, 5.5), (580, 6.5), (590, 7.5), (600, 8), (610, 8),
                    (616, 8.5), (621, 9)],
          "highlight": (576, 583, 296)},
}


# The cozy cardigan's eyes (drawn differently from the coat's), traced on its master, same conventions.
# Her left eye's outer corner sits under the front lock of hair, which is drawn above the lids. The opening's outline takes in
# the whole upper lash with its outer flick (2026-12-12: the first trace left lash tips visible on the closed lids).
EYES_CARDIGAN = {
    "r": {"box": (410, 265, 500, 315), "outer": "left",
          "open": [(409, 282), (414, 279.5), (419, 276.5), (424, 273), (432, 270.5), (440, 269.5), (450, 270), (460, 272),
                   (470, 274.5), (480, 277.5), (487, 283), (491, 290), (488, 297), (483, 301), (475, 305), (465, 307), (455, 307), (446, 305),
                   (438, 301), (431, 296), (426, 291), (421, 286)],
          "lid": [(409, 281.5), (417, 283.5), (426, 284.5), (432, 283), (440, 281.5), (448, 280), (456, 279.5), (464, 280), (472, 281.5),
                  (479, 283.5), (485, 287), (490, 291)],
          "closed": [(409, 281.8), (417, 285), (426, 289.5), (432, 293), (440, 297.5), (448, 300.5), (456, 302), (464, 301.8), (472, 300),
                     (479, 297.5), (485, 294), (490, 291)],
          "thick": [(409, 3), (417, 8), (426, 11), (435, 10), (445, 9), (455, 8), (465, 6.5), (475, 5), (483, 3.5), (488, 1.8), (490, 0.6)],
          "highlight": (458, 466, 285)},
    "l": {"box": (543, 255, 625, 302), "outer": "right",
          "open": [(553, 286), (550, 281), (554, 276.5), (561, 271.5), (569, 266.5), (579, 262), (589, 258.5), (599, 256),
                   (609, 255), (617, 256), (624, 259.5), (627, 264), (624, 269.5), (614, 273), (609, 279), (603, 285.5), (597, 290.5),
                   (590, 294), (582, 295.5), (572, 296), (562, 294.5), (556, 291)],
          "lid": [(553, 286), (556, 281.5), (563, 276.5), (572, 273), (582, 270.2), (592, 268), (602, 267.2),
                  (611, 268.5), (616, 270)],
          "closed": [(553, 286.3), (558, 289), (566, 291.5), (575, 293), (585, 293.3), (594, 292), (602, 289),
                     (609, 284), (613, 279), (616, 270.5)],
          "thick": [(553, 0.6), (558, 2.5), (565, 4.5), (575, 6), (585, 7.5), (595, 8), (605, 8.5), (612, 9), (616, 9)],
          "highlight": (569, 574, 277)},
}
OUTFITS = {
    "painter_coat": {"body": ("outfits", "painter_coat", "under_hair.png"), "eyes": EYES, "out": "parts/face_blink_{}.png",
                     "cheeks": [(334, 344, 440, 470), (328, 338, 575, 605)], "sheet": (386, 262, 660, 340),
                     "preview": "previews/blink_lids.png"},
    "cardigan": {"body": ("outfits", "cardigan", "under_clean.png"), "eyes": EYES_CARDIGAN, "out": "outfits/cardigan/face_blink_{}.png",
                 "grain_scale": 0.6,
                 "cheeks": [(312, 322, 440, 470), (306, 316, 570, 600)], "sheet": (400, 250, 665, 325),
                 "preview": "previews/cardigan_blink_lids.png"},
}


def catmull(pts, closed=True, n=12):
    """Catmull-Rom spline through the points (as in the other app's painter)."""
    P = np.array(pts, float)
    out = []
    m = len(P)
    rng = range(m) if closed else range(m - 1)
    for i in rng:
        p0 = P[(i - 1) % m] if closed or i > 0 else P[i]
        p1, p2 = P[i], P[(i + 1) % m]
        p3 = P[(i + 2) % m] if closed or i + 2 < m else P[(i + 1) % m]
        for t in np.linspace(0, 1, n, endpoint=False):
            t2, t3 = t * t, t * t * t
            out.append(0.5 * ((2 * p1) + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t2 + (-p0 + 3 * p1 - 3 * p2 + p3) * t3))
    if not closed:
        out.append(P[-1])
    return np.array(out)


def path(*p):
    return os.path.join(ROOT, *p)


def lum(img):
    return cv2.cvtColor(np.clip(img, 0, 255).astype(np.uint8), cv2.COLOR_BGR2LAB)[..., 0].astype(np.float32) * 100 / 255


def chroma(img):
    lab = cv2.cvtColor(np.clip(img, 0, 255).astype(np.uint8), cv2.COLOR_BGR2LAB).astype(np.float32)
    return np.hypot(lab[..., 1] - 128, lab[..., 2] - 128)


def smooth1d(v, sig):
    return ndi.gaussian_filter1d(v, sig, mode="nearest")


# ---------- geometry ----------

def curve_fn(pts):
    """y as a function of x along an open spline through the points."""
    sp = catmull(pts, closed=False)
    o = np.argsort(sp[:, 0])
    return lambda x: np.interp(x, sp[o, 0], sp[o, 1])


def eye_geometry(spec):
    x0, y0, x1, y1 = spec["box"]
    h, w = y1 - y0, x1 - x0
    outline = [(x - x0, y - y0) for x, y in catmull(spec["open"], closed=True)]
    cover = raster([outline], (h, w))
    lid, closed = curve_fn(spec["lid"]), curve_fn(spec["closed"])
    tx, tv = zip(*spec["thick"])
    xa, xb = spec["lid"][0][0], spec["lid"][-1][0]
    return {"x0": x0, "y0": y0, "h": h, "w": w, "o": cover > 0.5, "cover": cover, "span": (xa, xb),
            "lid": lid, "closed": closed, "thick": lambda x: np.interp(x, tx, tv)}


# ---------- drawing helpers (8x supersampled, averaged down) ----------

def raster(polys, shape):
    h, w = shape
    im = np.zeros((h * S, w * S), np.uint8)
    for p in polys:
        pts = np.round(np.array(p) * S * 16).astype(np.int32)
        cv2.fillPoly(im, [pts], 255, lineType=cv2.LINE_AA, shift=4)
    return cv2.resize(im.astype(np.float32) / 255, (w, h), interpolation=cv2.INTER_AREA)


def strip(xs, upper, lower):
    """Polygon between two curves over columns xs (local coords, pixel centres)."""
    pts = [(x + 0.5, y) for x, y in zip(xs, upper)] + [(x + 0.5, y) for x, y in zip(xs[::-1], lower[::-1])]
    return pts


# ---------- skin fill (screened Poisson, after the other app's painter) ----------

def skin_fill(sub, unknown, skinlike, base):
    h, w = unknown.shape
    res = sub - base
    idx = -np.ones((h, w), int)
    pts = np.argwhere(unknown)
    idx[unknown] = np.arange(len(pts))
    n = len(pts)
    A = lil_matrix((n, n))
    b = np.zeros((n, 3))
    for k, (y, x) in enumerate(pts):
        d = 0
        for dy, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            yy, xx = y + dy, x + dx
            if not (0 <= yy < h and 0 <= xx < w):
                continue
            if unknown[yy, xx]:
                A[k, idx[yy, xx]] = -1
                d += 1
            elif skinlike[yy, xx]:
                b[k] += res[yy, xx]
                d += 1
        A[k, k] = d + LAM
    A = csr_matrix(A)
    out = sub.copy()
    sol = np.stack([spsolve(A, b[:, c]) for c in range(3)], 1)
    out[unknown] = base[unknown] + sol
    return out


def band_base(sub, g, skinlike):
    """Per column: the lid tone from the band just above the opening, carried down to the closed lash
    line, easing into the cheek tone sampled just below the opening (the lash hides the change)."""
    h, w = g["h"], g["w"]
    T = np.full((w, 3), np.nan)
    Bt = np.full((w, 3), np.nan)
    for c in range(w):
        ys = np.where(g["o"][:, c])[0]
        if not len(ys):
            continue
        t, b = ys[0], ys[-1]
        up = [y for y in range(max(t - 9, 0), t) if skinlike[y, c]]
        dn = [y for y in range(b + 1, min(b + 9, h)) if skinlike[y, c]]
        if len(up) >= 2:
            T[c] = np.median(sub[up, c], 0)
        if len(dn) >= 2:
            Bt[c] = np.median(sub[dn, c], 0)
    xs = np.arange(w)

    def fill(Arr):
        Arr = Arr.copy()
        for k in range(3):
            okk = ~np.isnan(Arr[:, k])
            Arr[:, k] = np.interp(xs, xs[okk], Arr[okk, k])
        return np.stack([smooth1d(Arr[:, k], 6.0) for k in range(3)], 1)

    T, Bt = fill(T), fill(Bt)
    xa, xb = g["span"]
    cx = np.clip(xs + g["x0"], xa, xb)
    line = g["closed"](cx) - g["y0"]
    yy = np.arange(h)[:, None]
    frac = np.clip((yy - (line[None, :] - 3.0)) / 5.0, 0, 1)
    frac = frac * frac * (3 - 2 * frac)
    return T[None] * (1 - frac[..., None]) + Bt[None] * frac[..., None]


def lid_edge(g, spec, which, xs_canvas):
    lid, closed = g["lid"](xs_canvas), g["closed"](xs_canvas)
    edge = lid + FRACTION[which] * (closed - lid)
    if which == "closing":
        hx0, hx1, hy = spec["highlight"]
        sel = (xs_canvas >= hx0) & (xs_canvas <= hx1)
        need = (hy + 1.5 - edge[sel]).max() if sel.any() else 0
        if need > 0:          # make sure the iris highlight is covered, easing the extra drop out sideways
            edge = edge + need * np.exp(-((xs_canvas - (hx0 + hx1) / 2) / 12.0) ** 2)
    return edge


def lid_shade(res, lx, line, cover, depth=0.07, reach=6.0):
    """A soft shadow on the lid just above the lash line (as in the reference), inside the covered area."""
    h, w = res.shape[:2]
    yy = np.arange(h)[:, None].astype(np.float32)
    ly = np.full(w, np.nan, np.float32)
    ly[lx[(lx >= 0) & (lx < w)]] = np.asarray(line)[(lx >= 0) & (lx < w)]
    okk = ~np.isnan(ly)
    if not okk.any():
        return res
    ly = np.interp(np.arange(w), np.where(okk)[0], ly[okk])
    d = ly[None, :] - yy                                   # px above the lash line
    k = np.clip(1 - d / reach, 0, 1) * (d >= -0.5)
    k = k * k * cover
    return res * (1 - depth * k[..., None])


# ---------- one frame ----------

def paint(img, which, geo, grain_rng):
    out = img.copy()
    changed = np.zeros(img.shape[:2], np.float32)
    for e, spec in EYES.items():
        g = geo[e]
        x0, y0, x1, y1 = spec["box"]
        sub = img[y0:y1, x0:x1].copy()
        h, w = sub.shape[:2]
        L, C = lum(sub), chroma(sub)
        o = g["o"]
        skinlike = (L > 58) & (C > 15) & ~ndi.binary_dilation(o, iterations=1)
        base = band_base(sub, g, skinlike)
        gstd = GRAIN
        noise = cv2.GaussianBlur(grain_rng.standard_normal((h, w)).astype(np.float32), (0, 0), 0.5)
        noise /= max(noise.std(), 1e-6)
        dark = (L < 18) & o
        lash_col = np.median(sub[dark], 0) if dark.any() else np.array([20., 12., 14.])
        xa, xb = g["span"]
        # the lids only cover between the eye corners; the outer flick of the lash stays as drawn
        gx = np.arange(w)[None, :] + x0
        in_span = ((gx >= xa - 0.5) & (gx <= xb + 0.5)) & np.ones((h, 1), bool)
        om = o & in_span
        if which == "closed":
            # the closed lid also takes the lower lashes' little ticks just under the opening
            down = om.copy()
            for k in range(1, 5):
                down[k:] |= om[:-k]
            om = down & in_span
        for it in range(4):   # take in any leftover lash edge just outside the traced outline
            ring = ndi.binary_dilation(om, iterations=1) & ~om & in_span
            dark_enough = L < (62 if it < 2 else 40)
            om |= ring & dark_enough | ring & (C < 13) & (L > 55)     # lash edge, or eye-white

        F = skin_fill(sub, ndi.binary_dilation(om, iterations=1), skinlike & ~ndi.binary_dilation(om, iterations=1), base)
        F = np.clip(F + noise[..., None] * gstd[None, None, :] * 0.8, 0, 255)
        opening = cv2.GaussianBlur(om.astype(np.float32), (0, 0), 0.6)
        if which != "closed":
            # ease the lid in over a few px from the outer corner, where the moved lash meets her own flick
            xo = xa if spec["outer"] == "left" else xb
            dist = np.abs(np.arange(w) + x0 - xo)
            ramp = np.clip(dist / 6.0, 0, 1)
            opening = opening * (ramp * ramp * (3 - 2 * ramp))[None, :]
        cxs = np.arange(int(np.floor(xa)), int(np.ceil(xb)) + 1)        # canvas columns, corner to corner
        lx = cxs - x0                                                      # local columns
        if which == "closed":
            cover = opening
            u = np.clip((cxs - xa) / (xb - xa), 0, 1)
            uo = 1 - u if spec["outer"] == "left" else u                    # 1 at the outer corner
            th = 4.4 * np.sin(np.pi * u) ** 0.7 * (0.85 + 0.3 * uo)
            cy = g["closed"](cxs) - y0
            polys = [strip(lx, cy - th * LASH_UP, cy + th * (1 - LASH_UP))]
            # outer end: a short flick continuing the closed line outward and a little up
            k, k2 = (0, 4) if spec["outer"] == "left" else (-1, -5)
            px, py = lx[k] + 0.5, cy[k]
            dxv, dyv = lx[k] - lx[k2], cy[k] - cy[k2]
            nrm = np.hypot(dxv, dyv) or 1
            tipx, tipy = px + dxv / nrm * 5.5, py + dyv / nrm * 5.5 - 1.8
            polys.append([(px, py - 1.5), (tipx, tipy), (px, py + 1.3)])
            lash = raster(polys, (h, w))
            res = sub * (1 - cover[..., None]) + F * cover[..., None]
            res = lid_shade(res, lx, cy - th * LASH_UP, cover)
            res = res * (1 - lash[..., None]) + lash_col * lash[..., None]
        else:
            edge = lid_edge(g, spec, which, cxs) - y0
            above = raster([strip(lx, np.full(len(lx), -2.0), edge)], (h, w))
            cover = above * opening
            th = g["thick"](cxs)
            lash = raster([strip(lx, edge - th, edge + 0.6)], (h, w))
            res = sub * (1 - cover[..., None]) + F * cover[..., None]
            res = lid_shade(res, lx, edge - th, cover)
            shadow = raster([strip(lx, edge + 0.6, edge + 3.4)], (h, w))
            shadow = cv2.GaussianBlur(shadow, (0, 0), 0.9) * o * (1 - cover)
            res = res * (1 - 0.22 * shadow[..., None])
            res = res * (1 - lash[..., None]) + lash_col * lash[..., None]
        out[y0:y1, x0:x1] = res
        changed[y0:y1, x0:x1] = np.maximum(changed[y0:y1, x0:x1], (np.abs(res - sub).max(-1) > 0.5).astype(np.float32))
    return out, changed


def patch(img, frame, changed):
    a = cv2.GaussianBlur(ndi.binary_dilation(changed > 0, iterations=2).astype(np.float32), (0, 0), 0.7)
    a = np.clip(a * 1.6, 0, 1)
    p = np.zeros(img.shape[:2] + (4,), np.uint8)
    p[..., :3] = np.clip(np.rint(frame), 0, 255).astype(np.uint8)
    p[..., 3] = np.clip(np.rint(a * 255), 0, 255).astype(np.uint8)
    return p


def main(outfit="painter_coat"):
    global GRAIN, EYES
    cfg = OUTFITS[outfit]
    EYES = cfg["eyes"]
    body = cv2.imread(path(*cfg["body"]), cv2.IMREAD_UNCHANGED)
    img = body[..., :3].astype(np.float32)
    # skin grain: high-pass spread of her plain cheek under each eye (as the other app's painter does)
    cheeks = [img[y0:y1, x0:x1] for (y0, y1, x0, x1) in cfg["cheeks"]]
    GRAIN = np.mean([(c - cv2.GaussianBlur(c, (0, 0), 1.2)).reshape(-1, 3).std(0) for c in cheeks], 0) * cfg.get("grain_scale", 1.0)
    geo = {e: eye_geometry(spec) for e, spec in EYES.items()}
    rng = np.random.default_rng(807)
    frames = {}
    for which in ("closing", "half", "closed"):
        f, ch = paint(img, which, geo, rng)
        frames[which] = f
        cv2.imwrite(path(cfg["out"].format(which)), patch(img, f, ch))
    # proof sheet: the eye area of open, closing, half, closed at 3x
    x0, y0, x1, y1 = cfg["sheet"]
    tiles = [img] + [frames[k] for k in ("closing", "half", "closed")]
    sheet = np.vstack([cv2.resize(np.clip(t[y0:y1, x0:x1], 0, 255).astype(np.uint8), None, fx=3, fy=3,
                                  interpolation=cv2.INTER_CUBIC) for t in tiles])
    cv2.imwrite(path(cfg["preview"]), sheet)
    print(f"painted closing, half and closed lids onto her open eyes ({outfit})")


if __name__ == "__main__":
    import sys
    main(sys.argv[1] if len(sys.argv) > 1 else "painter_coat")
