#!/usr/bin/env python3
"""Two fixes on the cardigan puppet face, run after tools/face_cut.py (owner-approved 2026-12-17):

1. Brows above the hair, with no old brow left behind. Her art draws the brows over the hair that crosses them, so
   the bangs piece and the strands baked on the face carry bits of the brows (and the bangs piece ends along the
   brow line). Those bits stayed behind when a brow moved. Here the brows' ink is taken out of both hair layers
   (outfits/cardigan/face/hair_bangs_center.png is the puppet's copy of the bangs piece; the approved
   outfits/cardigan/hair_bangs_center.png is untouched) and the puppet pose draws the brows in their own layer
   above the hair (puppet_only / puppet_skip in rig/puppet/cardigan_front_puppet.json).
2. A larger mouth from the owner's drawn parts (reference/ref_drawn_parts_kit.png): the closed line 38 px wide (her
   original is 29), and the open mouth is the drawn inside, teeth and tongue, squashed by how open the mouth is
   (puppet.py mouth style "drawn"), up to 46 px wide.

    python3 tools/face_fixes.py
"""
import json
import math
import os
import sys

import cv2
import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
OUT = "outfits/cardigan/face"
RIG = os.path.join(ROOT, "rig", "face_rigs", "cardigan.json")
W, H = 1024, 1536
PBOX = (380, 150, 680, 440)
SS = 4
MOUTH_W = 38
OPEN_W = 46
MOUTH = dict(line=(973, 902), interior=(1187, 895), teeth=(1186, 968), tongue=(1186, 1032))    # kit sheet points


def save(name, layer):
    a = layer[..., 3]
    rgb = np.where(a[..., None] > 1e-4, layer[..., :3] / np.maximum(a[..., None], 1e-4), 0)
    img = np.zeros((H, W, 4), np.uint8)
    bx0, by0, bx1, by1 = PBOX
    img[by0:by1, bx0:bx1, :3] = np.clip(np.rint(rgb), 0, 255)
    img[by0:by1, bx0:bx1, 3] = np.clip(np.rint(a * 255), 0, 255)
    Image.fromarray(img).save(os.path.join(ROOT, OUT, name + ".png"))
    return f"{OUT}/{name}.png"


def sheet(name):
    a = np.array(Image.open(name).convert("RGBA")).astype(np.float32)
    al = a[..., 3] / 255.0
    al[al < 0.06] = 0
    pm = np.dstack([a[..., :3] * al[..., None], al])            # premultiplied colour (0-255), alpha (0-1)
    m = cv2.morphologyEx((al > 0.16).astype(np.uint8), cv2.MORPH_CLOSE, np.ones((3, 3), np.uint8))
    _, cc, st, _ = cv2.connectedComponentsWithStats(m, connectivity=8)
    return pm, cc, st


def part(sh, pt):
    """The drawn part whose box centre is nearest to pt: its premultiplied pixels and where it sits on the sheet."""
    pm, cc, st = sh
    cx, cy = st[:, 0] + st[:, 2] / 2, st[:, 1] + st[:, 3] / 2
    d = (cx - pt[0]) ** 2 + (cy - pt[1]) ** 2
    d[0] = 1e18
    d[st[:, 4] < 25] = 1e18
    i = int(np.argmin(d))
    x, y, w, h = (int(v) for v in st[i, :4])
    pad = 6
    x0, y0 = max(x - pad, 0), max(y - pad, 0)
    x1, y1 = min(x + w + pad, pm.shape[1]), min(y + h + pad, pm.shape[0])
    lab = cc[y0:y1, x0:x1]
    m = cv2.dilate((lab == i).astype(np.uint8), np.ones((7, 7), np.uint8)) > 0
    other = cv2.dilate(((lab != i) & (lab != 0)).astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
    return {"pm": pm[y0:y1, x0:x1] * (m & ~other)[..., None], "x0": float(x0), "y0": float(y0)}


def moved(p, dx, dy):
    return {"pm": p["pm"], "x0": p["x0"] + dx, "y0": p["y0"] + dy}


def bbox(p):
    ys, xs = np.nonzero(p["pm"][..., 3] > 0.5)
    return xs.min() + p["x0"], ys.min() + p["y0"], xs.max() + p["x0"], ys.max() + p["y0"]


def sim(scale, deg, src, dst):
    c, s_ = math.cos(math.radians(deg)) * scale, math.sin(math.radians(deg)) * scale
    A = np.array([[c, -s_], [s_, c]])
    return np.hstack([A, (np.asarray(dst, float) - A @ np.asarray(src, float))[:, None]])


def place(p, M):
    """The part drawn on the head box by M (sheet px -> canvas px): premultiplied RGBA at canvas size."""
    bx0, by0, bx1, by1 = PBOX
    A, t = M[:, :2], M[:, 2]
    t2 = A @ np.array([p["x0"], p["y0"]]) + t
    Mss = np.zeros((2, 3))
    Mss[:, :2] = SS * A
    Mss[:, 2] = SS * (t2 - np.array([bx0, by0]) + 0.5) - 0.5
    big = cv2.warpAffine(p["pm"], Mss, ((bx1 - bx0) * SS, (by1 - by0) * SS), flags=cv2.INTER_LINEAR,
                         borderMode=cv2.BORDER_CONSTANT, borderValue=0)
    return cv2.resize(big, (bx1 - bx0, by1 - by0), interpolation=cv2.INTER_AREA)


def col_edges(layer, thr=0.5):
    """Canvas columns of a placed layer: x0 and per column the first and last inked canvas row."""
    a = layer[..., 3] > thr
    cols = np.nonzero(a.any(0))[0]
    c0, c1 = cols.min(), cols.max() + 1
    sub = a[:, c0:c1]
    any_ = sub.any(0)
    top = np.where(any_, sub.argmax(0), np.nan) + PBOX[1]
    bot = np.where(any_, sub.shape[0] - 1 - sub[::-1].argmax(0), np.nan) + PBOX[1]
    return int(c0 + PBOX[0]), top, bot


def clean_brow_ink(bangs_path, strands_path, foot):
    """Copies of the two hair layers that cross her brows (the bangs piece, which swings, and the strands baked on
    the face) without the approved brows' ink. Her art draws the brows over that hair, so both layers carry bits of
    the old brows, and the bangs piece ends along the old brow line; those bits stay behind when a brow moves or
    changes. Under the old brows' footprint each column is rebuilt from the hair just above and below it:
      hair above and below    -> the hair continues across
      hair on one side only   -> it ends at its own light outline (the old brow stroke beyond it goes)
      no hair                 -> nothing (the forehead shows)"""
    B = np.array(Image.open(os.path.join(ROOT, bangs_path)).convert("RGBA")).astype(np.float32)
    S = np.array(Image.open(os.path.join(ROOT, strands_path)).convert("RGBA")).astype(np.float32)
    Bo, So = B.copy(), S.copy()

    def end_at_outline(px, from_top):
        """Which pixels of a run stay when the hair ends inside it: up to its light outline, seen from the hair's side."""
        if not from_top:
            return end_at_outline(px[::-1], True)[::-1]
        n = len(px)
        opaque = px[:, 3] > 127
        L = 0.299 * px[:, 0] + 0.587 * px[:, 1] + 0.114 * px[:, 2]
        keep = np.zeros(n, bool)
        light = np.nonzero(opaque & (L > 95))[0]
        if len(light):
            k = light.max() + 1
        else:
            black = np.nonzero(opaque & (L < 38))[0]
            k = black.min() if len(black) else n // 2
        keep[:k] = opaque[:k]
        return keep

    for x in np.unique(np.nonzero(foot)[1]):
        rows = np.nonzero(foot[:, x])[0]
        for run in np.split(rows, np.nonzero(np.diff(rows) > 1)[0] + 1):
            y0, y1 = int(run[0]), int(run[-1])
            up, dn = y0 - 1, y1 + 1
            n = y1 - y0 + 1
            t = ((np.arange(n) + 1.0) / (n + 1))[:, None]
            ub, us = B[up, x, 3] > 127, S[up, x, 3] > 127
            db, ds = B[dn, x, 3] > 127, S[dn, x, 3] > 127
            sl = (slice(y0, y1 + 1), x)
            if (ub or us) and (db or ds):
                c_up = B[up, x, :3] if ub else S[up, x, :3]
                c_dn = B[dn, x, :3] if db else S[dn, x, :3]
                tgt = Bo if ub else So
                tgt[sl][:, :3] = c_up * (1 - t) + c_dn * t
                tgt[sl][:, 3] = 255
                if not ub:
                    Bo[sl][:, 3] = 0
            elif ub or us:
                L_, Lo_, other = (B, Bo, So) if ub else (S, So, Bo)
                Lo_[sl][:, 3] = np.where(end_at_outline(L_[sl], True), 255, 0)
                other[sl][:, 3] = 0
            elif db or ds:
                L_, Lo_, other = (B, Bo, So) if db else (S, So, Bo)
                Lo_[sl][:, 3] = np.where(end_at_outline(L_[sl], False), 255, 0)
                other[sl][:, 3] = 0
            else:
                Bo[sl][:, 3] = 0
                So[sl][:, 3] = 0
    # what is left of the old brows' edges on the face: hair-thin lines along the footprint, then thin or tiny loose
    # bits beside it
    solid = (So[..., 3] > 127).astype(np.uint8)
    thin = (solid > 0) & (cv2.morphologyEx(solid, cv2.MORPH_OPEN, np.ones((3, 3), np.uint8)) == 0)
    So[thin & (cv2.dilate(foot.astype(np.uint8), np.ones((15, 15), np.uint8)) > 0), 3] = 0
    zone = cv2.dilate(foot.astype(np.uint8), np.ones((17, 17), np.uint8)) > 0
    n_, cc, st, _ = cv2.connectedComponentsWithStats((So[..., 3] > 127).astype(np.uint8), connectivity=8)
    dt = cv2.distanceTransform((So[..., 3] > 127).astype(np.uint8), cv2.DIST_L2, 3)
    for i in range(1, n_):
        m = cc == i
        if (m & zone).sum() >= 0.6 * st[i, 4] and (st[i, 4] < 30 or dt[m].max() <= 1.5):
            So[m, 3] = 0
    os.makedirs(os.path.join(ROOT, OUT), exist_ok=True)
    for name, img in (("hair_bangs_center", Bo), ("hair_strands", So)):
        Image.fromarray(np.clip(np.rint(img), 0, 255).astype(np.uint8)).save(os.path.join(ROOT, OUT, name + ".png"))
    return f"{OUT}/hair_strands.png"


def smooth_brow(path, name):
    """The brow redrawn along its own line with its own thickness, both smoothed: where hair crossed it, the cut kept
    bumps and knots, which showed once the brow sits above the hair. Colour: the brow's own darkest ink."""
    img = np.array(Image.open(os.path.join(ROOT, path)).convert("RGBA")).astype(np.float32)
    a = img[..., 3] / 255.0
    cols = np.nonzero((a > 0.3).any(0))[0]
    x0, x1 = int(cols.min()), int(cols.max()) + 1
    xs = np.arange(x0, x1)
    yy = np.arange(H, dtype=np.float32)[:, None]
    sub = a[:, x0:x1]
    mass = sub.sum(0)
    mid = (sub * yy).sum(0) / np.maximum(mass, 1e-6)
    u = (xs - x0) / max(x1 - 1 - x0, 1)
    ok = mass > 0.5
    mid_s = np.polyval(np.polyfit(u[ok], mid[ok], 3), u)
    th = cv2.medianBlur(np.clip(mass, 0, 255).astype(np.uint8).reshape(1, -1), 9).ravel().astype(np.float32)
    th = np.polyval(np.polyfit(u[ok], th[ok], 3), u)
    th = np.clip(th, 0.8, np.percentile(mass[ok], 80))
    taper = np.clip(np.minimum(u, 1 - u) / 0.06, 0.35, 1.0)
    th = th * taper
    d = np.abs(yy - mid_s[None, :])
    na = np.clip(th[None, :] / 2 + 0.5 - d, 0, 1)
    ink = np.median(img[..., :3][(a > 0.8)], axis=0)
    out = np.zeros((H, W, 4), np.float32)
    out[:, x0:x1, :3] = ink
    out[:, x0:x1, 3] = na * 255
    Image.fromarray(np.clip(np.rint(out), 0, 255).astype(np.uint8)).save(os.path.join(ROOT, OUT, name + ".png"))
    return f"{OUT}/{name}.png"


def main():
    geo = json.load(open(RIG))
    old = geo
    files = geo["files"]
    kit_sh = sheet(os.path.join(ROOT, "reference", "ref_drawn_parts_kit.png"))

    # ---------- mouth ----------
    om = old["mouth"]
    line_old = np.array(om["line"], float)
    y_line = float(np.median(line_old))
    line = part(kit_sh, MOUTH["line"])
    lx0, ly0, lx1, ly1 = bbox(line)
    slope = np.polyfit(np.arange(len(line_old)), line_old, 1)[0]
    Ml = sim(MOUTH_W / (lx1 - lx0 + 1), math.degrees(math.atan(slope)), ((lx0 + lx1) / 2, (ly0 + ly1) / 2),
             (om["cx"], y_line))
    layer = place(line, Ml)
    files["mouth_upper"] = save("mouth_upper", layer)
    mx0, mtop, mbot = col_edges(layer, 0.3)
    mline = (mtop + mbot) / 2
    okm = ~np.isnan(mline)
    mline = np.interp(np.arange(len(mline)), np.nonzero(okm)[0], mline[okm])
    # the open mouth as drawn (inside, teeth at the top, tongue at the bottom, all within the drawn outline), its top
    # edge on the mouth line; the engine squashes it by how open the mouth is (puppet.py, mouth style "drawn")
    inside = part(kit_sh, MOUTH["interior"])
    qx0, qy0, qx1, qy1 = bbox(inside)
    qw, qh = qx1 - qx0 + 1, qy1 - qy0 + 1
    so = OPEN_W / qw
    Mm = sim(so, 0, ((qx0 + qx1) / 2, qy0), (om["cx"], y_line - 0.5))
    inner_ok = cv2.erode((inside["pm"][..., 3] > 0.5).astype(np.uint8), np.ones((9, 9), np.uint8)).astype(np.float32)
    inner_ok = cv2.GaussianBlur(inner_ok, (0, 0), 1.0)

    def into_mouth(pt, x_mid, y_top=None, y_bottom=None):
        p = part(kit_sh, pt)
        px0, py0, px1, py1 = bbox(p)
        dx = x_mid - (px0 + px1) / 2
        dy = (y_top - py0) if y_top is not None else (y_bottom - py1)
        p = moved(p, round(dx), round(dy))
        canvas = np.zeros_like(inside["pm"])
        ox, oy = int(p["x0"] - inside["x0"]), int(p["y0"] - inside["y0"])
        ph, pw = p["pm"].shape[:2]
        ax0, ay0 = max(ox, 0), max(oy, 0)
        ax1, ay1 = min(ox + pw, canvas.shape[1]), min(oy + ph, canvas.shape[0])
        canvas[ay0:ay1, ax0:ax1] = p["pm"][ay0 - oy:ay1 - oy, ax0 - ox:ax1 - ox]
        return {"pm": canvas * inner_ok[..., None], "x0": inside["x0"], "y0": inside["y0"]}

    teeth = into_mouth(MOUTH["teeth"], (qx0 + qx1) / 2, y_bottom=qy0 + 0.30 * qh)
    tongue = into_mouth(MOUTH["tongue"], (qx0 + qx1) / 2, y_top=qy0 + 0.58 * qh)
    files["mouth_interior"] = save("mouth_interior", place(inside, Mm))
    files["mouth_teeth"] = save("mouth_teeth", place(teeth, Mm))
    files["mouth_tongue"] = save("mouth_tongue", place(tongue, Mm))
    geo_mouth = {"style": "drawn", "x0": mx0, "line": [round(float(v), 2) for v in mline], "cx": float(om["cx"]),
                 "width": len(mline),
                 "open": {"cx": float(om["cx"]), "top": round(y_line - 0.5, 2), "width": OPEN_W, "height": round(qh * so, 2)}}

    geo["mouth"] = geo_mouth
    for k in ("mouth_lower", "mouth_rim"):
        files[k] = save(k, np.zeros((PBOX[3] - PBOX[1], PBOX[2] - PBOX[0], 4), np.float32))

    # ---------- the brows' ink out of the hair that crosses them ----------
    foot = np.zeros((H, W), np.float32)
    for sd in ("r", "l"):
        foot = np.maximum(foot, np.array(Image.open(os.path.join(ROOT, files[f"brow_{sd}"])).convert("RGBA"))[..., 3] / 255.0)
    foot = cv2.dilate((foot > 0.1).astype(np.uint8), np.ones((5, 3), np.uint8)) > 0
    files["hair_strands"] = clean_brow_ink("outfits/cardigan/hair_bangs_center.png", files["hair_strands"], foot)
    # light hair outlines along the brows that the cut gave to the upper lids (as creases) leave the lids too
    for sd in ("r", "l"):
        f = os.path.join(ROOT, files[f"lid_upper_{sd}"])
        li = np.array(Image.open(f).convert("RGBA"))
        Ll = 0.299 * li[..., 0] + 0.587 * li[..., 1] + 0.114 * li[..., 2]
        near = cv2.dilate(foot.astype(np.uint8), np.ones((15, 15), np.uint8)) > 0
        li[near & (Ll > 110), 3] = 0
        Image.fromarray(li).save(f)

    # ---------- the brows as clean strokes (drawn above the hair now, so the bumps where hair crossed would show) ----------
    for sd in ("r", "l"):
        files[f"brow_{sd}"] = smooth_brow(files[f"brow_{sd}"], f"brow_{sd}")

    geo["files"] = files
    with open(RIG, "w") as f:
        json.dump(geo, f, indent=1)
    print("cardigan: mouth from the drawn parts, brows' ink out of the bangs and strands")


if __name__ == "__main__":
    main()
