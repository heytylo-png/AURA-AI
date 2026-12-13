"""Starai's expression layers (Phase 2, stage 2): skeptical brow, smirk, soft smile. Version 1.

Nothing is repainted. Each expression moves her own approved features: a brow is lifted and arched, a mouth
corner curled, by a smooth local warp of the outfit's body art (the hair-free face the hair moves over). The
warp is strongest on the feature and fades to nothing within a few pixels, so the skin around it only
stretches a little and the patch meets the face invisibly. Her style, line weight and colours cannot drift
because every pixel is her own.

Compatibility:
- Blinking: a blink's lid art changes some pixels near the brows. The warp never touches those pixels and never
  moves anything by more than its distance to them, so a lifted brow can never pull open-eye pixels over a
  closing lid. The brow layers are drawn after the lids.
- Talking: the resting-mouth expression is drawn under the talking mouths and fades out while she speaks
  (render_rig), so her talking shapes stay exactly as approved.
- Hair, breathing, head motion: the layers ride on the head like the eye and mouth layers, under the hair.

Writes, per outfit: outfits/<outfit>/expr_<channel>_<name>.png (full canvas, transparent outside the patch) and
previews/expressions_<outfit>_closeups.png (neutral and each expression, at 3x, on light and dark).

Run from the repo root:  python3 art/starai-rig/tools/expressions.py
"""
import json
import os
import sys

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")

# Feature lines measured on each outfit's body art (canvas px). Brows run from the inner end (by the nose) to the
# outer end; "her_l" is Starai's own left (the viewer's right). Mouths run from the viewer's left corner.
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

# How each expression moves each feature: lift(t) in canvas px (positive = up) along the feature,
# t = 0 at its first point, 1 at its last. Falloffs: how far above/below the line the warp fades out.
def skeptical_lift(t):          # her left brow: inner end held, arch lifted, the tail a little higher
    return 9.0 * np.sin(np.pi * np.clip(t, 0, 1) * 0.8) ** 1.2


def skeptical_lower(t):         # her right brow: a slight frown at the inner end
    return -2.5 * (1 - np.clip(t, 0, 1)) ** 1.5


def smirk(t):                   # the viewer's-right corner (her left) curls up; the rest stays
    # a clear one-sided upward hook at that corner; the other corner settles a touch lower
    u = np.clip((t - 0.5) / 0.5, 0, 1)
    return 8.5 * u ** 2.0 - 0.9 * np.exp(-((t - 0.45) / 0.18) ** 2) - 0.6 * np.clip(1 - t / 0.25, 0, 1)


def soft_smile(t):              # both corners up a little, the middle barely moves
    return 5.5 * np.abs(2 * np.clip(t, 0, 1) - 1) ** 1.5 - 0.7


EXPRESSIONS = {
    # name: (channel, [(feature, lift, up_falloff, down_falloff, half_thickness)])
    # (the skeptical brow is a cloud edit, finished by finish_brows(); moving her brow procedurally left her
    # brows thin and smudged)
    "smirk": ("mouth_expr", [("mouth", smirk, 10, 9, 1.5)]),
    "soft_smile": ("mouth_expr", [("mouth", soft_smile, 10, 9, 1.5)]),
}
END_FADE = 7.0       # px beyond a feature's ends over which the warp fades out


def smooth(e0, e1, x):
    k = np.clip((x - e0) / (e1 - e0), 0, 1)
    return k * k * (3 - 2 * k)


def lid_changes(pose, body):
    """Pixels any blink layer changes (the warp must neither touch them nor pull from them)."""
    chg = np.zeros(body.shape[:2], bool)
    for l in pose["layers"]:
        if l.get("state", [None])[0] == "eyes":
            L = np.array(Image.open(os.path.join(ROOT, l["file"])).convert("RGBA")).astype(float)
            a = L[..., 3:] / 255
            comp = L[..., :3] * a + body[..., :3] * (1 - a)
            chg |= np.abs(comp - body[..., :3]).max(-1) > 2
    return chg


def distance_below(mask):
    """For each pixel, how far down (px) to the nearest masked pixel in its column (large if none)."""
    H, W = mask.shape
    out = np.full((H, W), 1e4)
    nxt = np.full(W, 1e4)
    for y in range(H - 1, -1, -1):
        nxt = np.where(mask[y], 0.0, nxt + 1)
        out[y] = nxt
    return out


def fill_skin(rgb, hole, sigma=4.0):
    """Fill hole pixels with the smooth skin around them (blurred from nearby light, non-hole pixels only)."""
    lum = rgb @ np.array([0.3, 0.59, 0.11])
    valid = (~hole & (lum > 135)).astype(np.float32)
    num = cv2.GaussianBlur(rgb * valid[..., None], (0, 0), sigma)
    den = cv2.GaussianBlur(valid, (0, 0), sigma)[..., None]
    smooth_skin = num / np.maximum(den, 1e-4)
    out = rgb.copy()
    out[hole] = smooth_skin[hole]
    return out


def fill_columns(rgb, hole):
    """Fill hole pixels per column, straight across from the pixel just above to the one just below."""
    out = rgb.copy()
    H, W = hole.shape
    for x in np.nonzero(hole.any(0))[0]:
        col = hole[:, x]
        y = 0
        while y < H:
            if col[y]:
                y0 = y
                while y < H and col[y]:
                    y += 1
                a, b = max(y0 - 1, 0), min(y, H - 1)
                n = y - y0 + 1
                for k, yy in enumerate(range(y0, y), 1):
                    out[yy, x] = rgb[a, x] * (1 - k / n) + rgb[b, x] * (k / n)
            else:
                y += 1
    return out


def refine_line(body, points, reach=6):
    """The brow's true centre line: darkness-weighted centre of each column within reach of the rough line,
    smoothed (quadratic), sampled every 4 px."""
    pts = np.array(points, float)
    order = np.argsort(pts[:, 0])
    lum = body[..., :3] @ np.array([0.3, 0.59, 0.11])
    xs, ys = [], []
    for x in range(int(pts[:, 0].min()), int(pts[:, 0].max()) + 1):
        y0 = np.interp(x, pts[order, 0], pts[order, 1])
        lo, hi = int(round(y0 - reach)), int(round(y0 + reach)) + 1
        w = np.clip(150 - lum[lo:hi, x], 0, None) * (body[lo:hi, x, 3] > 200)
        if w.sum() > 30:
            xs.append(x)
            ys.append(lo + (w * np.arange(hi - lo)).sum() / w.sum())
    c = np.polyfit(xs, ys, 2)
    first, last = pts[0, 0], pts[-1, 0]
    return [(float(x), float(np.polyval(c, x))) for x in np.linspace(first, last, max(3, int(abs(last - first) / 4)))]


def brow_alpha(body, points, half=4.5):
    """How much of each pixel near the brow line is brow (0 skin .. 1 the brow's core), soft edges included.
    Pixels in mostly-dark surroundings are hair, not brow, and stay 0."""
    H, W = body.shape[:2]
    pts = np.array(points, float)
    order = np.argsort(pts[:, 0])
    yy, xx = np.mgrid[0:H, 0:W].astype(float)
    yc = np.interp(xx, pts[order, 0], pts[order, 1])
    lo, hi = pts[:, 0].min(), pts[:, 0].max()
    trim = 3          # keep clear of the side hair the brow's outer end runs into
    lo, hi = (lo, hi - trim) if pts[-1, 0] > pts[0, 0] else (lo + trim, hi)
    near = (np.abs(yy - yc) <= half + 1.5) & (xx >= lo) & (xx <= hi)
    lum = body[..., :3] @ np.array([0.3, 0.59, 0.11])
    band = near & (body[..., 3] > 200)
    skin = np.median(lum[band & (lum > 150)])
    core = np.percentile(lum[band & (lum < 110)], 10)
    a = np.clip((skin - 4 - lum) / (skin - 4 - core), 0, 1)
    return np.where(band, a, 0.0).astype(np.float32)


def feature_field(points, lift, up, down, half, shape):
    """Upward shift (px) at every pixel for one feature (0 away from it)."""
    H, W = shape
    pts = np.array(points, float)
    xs = pts[:, 0]
    order = np.argsort(xs)
    x0, x1 = xs.min(), xs.max()
    yy, xx = np.mgrid[0:H, 0:W].astype(float)
    yc = np.interp(xx, xs[order], pts[order, 1])
    # t along the feature from its first point to its last
    t = (xx - pts[0, 0]) / (pts[-1, 0] - pts[0, 0])
    dy = yy - yc
    wv = np.where(dy < 0, 1 - smooth(0, up, -dy - half), 1 - smooth(0, down, dy - half))
    wx = smooth(x0 - END_FADE, x0, xx) * (1 - smooth(x1, x1 + END_FADE, xx))
    return lift(t) * wv * wx


def make(outfit):
    pose = json.load(open(os.path.join(ROOT, "rig", "poses", f"{outfit}_front.json")))
    body_file = pose["layers"][0]["file"]
    body = np.array(Image.open(os.path.join(ROOT, body_file)).convert("RGBA")).astype(np.float32)
    H, W = body.shape[:2]
    chg = lid_changes(pose, body)
    room = distance_below(chg)            # how far a pixel may pull from below without reaching lid pixels
    feats = dict(FEATURES[outfit])
    for k in feats:
        if k.startswith("brow"):
            feats[k] = refine_line(body, feats[k])
    made = {}
    for name, (channel, parts) in EXPRESSIONS.items():
        D = np.zeros((H, W))
        for feat, lift, up, down, half in parts:
            D += feature_field(feats[feat], lift, up, down, half, (H, W))
        # never touch lid pixels; never pull (upward lift samples from below) from them
        D = np.where(chg, 0.0, D)
        D = np.where(D > 0, np.minimum(D, np.maximum(room - 1.0, 0.0)), D)
        mapx = np.tile(np.arange(W, dtype=np.float32), (H, 1))
        mapy = (np.arange(H, dtype=np.float32)[:, None] + D).astype(np.float32)
        # premultiplied warp (edges stay clean), then back to straight alpha
        pm = body.copy()
        pm[..., :3] *= pm[..., 3:] / 255
        warped = cv2.remap(pm, mapx, mapy, cv2.INTER_CUBIC, borderMode=cv2.BORDER_REPLICATE)
        warped = np.clip(warped, 0, 255)
        if channel == "brows":
            # The brow moves as one rigid piece (its exact shape and weight kept): turned up about its inner end
            # and lifted. Where it was, the skin is filled column by column from the skin just above and below.
            # Nothing else moves (the faint strand lines hidden under the hair stay exactly where they are).
            mix = body[..., :3].copy()
            for feat, lift, *_ in parts:
                line = feats[feat]
                alpha = brow_alpha(body, line)
                hole = cv2.dilate((alpha > 0.03).astype(np.uint8), np.ones((5, 5), np.uint8)) > 0
                hole &= ~chg
                mix = fill_skin(mix, hole)
                (xi, yi), (xo, yo) = line[0], line[-1]
                rise = float(lift(1.0))
                ang = np.degrees(np.arctan2(rise, abs(xo - xi)))      # outer end up by `rise`
                ang = ang if xo > xi else -ang
                M = cv2.getRotationMatrix2D((xi, yi), ang, 1.0)
                M[1, 2] -= float(lift(0.15))                        # a small lift of the whole brow
                sprite = np.dstack([body[..., :3] * alpha[..., None], alpha]).astype(np.float32)
                moved = cv2.warpAffine(sprite, M, (W, H), flags=cv2.INTER_CUBIC, borderMode=cv2.BORDER_CONSTANT)
                ma = np.clip(moved[..., 3:4], 0, 1)
                ma = np.where(chg[..., None], 0, ma)
                col = moved[..., :3] / np.maximum(moved[..., 3:4], 1e-4)
                mix = mix * (1 - ma) + col * ma
            warped = np.concatenate([mix * body[..., 3:4] / 255, body[..., 3:4]], -1)
        a = warped[..., 3:4]
        rgb = np.where(a > 0, warped[..., :3] * 255 / np.maximum(a, 1e-3), 0)
        region = np.abs(D) > 0.02
        if channel == "brows":
            region &= np.abs(rgb - body[..., :3]).max(-1) > 1.5
        region = cv2.dilate(region.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
        out = np.zeros((H, W, 4), np.uint8)
        out[..., :3] = np.clip(np.rint(rgb), 0, 255).astype(np.uint8)
        out[..., 3] = np.where(region, np.clip(np.rint(a[..., 0]), 0, 255), 0).astype(np.uint8)
        out[~region] = 0
        f = f"outfits/{outfit}/expr_{channel}_{name}.png"
        Image.fromarray(out, "RGBA").save(os.path.join(ROOT, f))
        ys, xs = np.nonzero(region)
        made[name] = {"file": f, "channel": channel, "box": [int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1],
                      "max_shift_px": round(float(np.abs(D).max()), 2)}
        print(f"{outfit} {name}: {f} box {made[name]['box']} max shift {made[name]['max_shift_px']} px")
        if channel == "mouth_expr":
            talk_variants(outfit, pose, body, name, D)
    return made


TALK_SHAPES = ("small", "open", "oo", "wide")
TALK_CURL = 0.8          # a talking mouth keeps most of the expression's curl


def talk_variants(outfit, pose, body, name, D):
    """Each talking mouth shape with the expression's curl: her body with that shape on it, warped by the same field
    as the resting mouth (a little less), as a patch that also covers everything the resting-mouth layer covers, so
    neither the plain shape nor the neutral lips show beside it. outfits/<outfit>/talk_<shape>_<name>.png."""
    H, W = body.shape[:2]
    D = D * TALK_CURL
    mapx = np.tile(np.arange(W, dtype=np.float32), (H, 1))
    mapy = (np.arange(H, dtype=np.float32)[:, None] + D).astype(np.float32)
    full_region = np.abs(D / TALK_CURL) > 0.02
    for shape in TALK_SHAPES:
        spec = next(l for l in pose["layers"] if l.get("state") == ["mouth", shape])
        L = np.array(Image.open(os.path.join(ROOT, spec["file"])).convert("RGBA")).astype(np.float32)
        la = L[..., 3:] / 255
        comp = body.copy()
        comp[..., :3] = L[..., :3] * la + body[..., :3] * (1 - la)
        pm = comp.copy()
        pm[..., :3] *= pm[..., 3:] / 255
        warped = np.clip(cv2.remap(pm, mapx, mapy, cv2.INTER_CUBIC, borderMode=cv2.BORDER_REPLICATE), 0, 255)
        a = warped[..., 3:4]
        rgb = np.where(a > 0, warped[..., :3] * 255 / np.maximum(a, 1e-3), 0)
        region = full_region | (cv2.dilate((la[..., 0] > 0.01).astype(np.uint8), np.ones((5, 5), np.uint8)) > 0)
        region = cv2.dilate(region.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
        out = np.zeros((H, W, 4), np.uint8)
        out[..., :3] = np.clip(np.rint(rgb), 0, 255).astype(np.uint8)
        out[..., 3] = np.where(region, np.clip(np.rint(a[..., 0]), 0, 255), 0).astype(np.uint8)
        out[~region] = 0
        f = f"outfits/{outfit}/talk_{shape}_{name}.png"
        Image.fromarray(out, "RGBA").save(os.path.join(ROOT, f))
    print(f"{outfit} {name}: talking variants {', '.join(TALK_SHAPES)} (curl x{TALK_CURL})")


def closeups(outfit, made):
    """Neutral and each expression, face at 3x, as the rest pose shows them (hair on top), light and dark."""
    import render_rig as R
    pose = R.load_json(R.RIG, f"poses/{outfit}_front.json")
    full = (0, 0) + tuple(pose["canvas"])
    layers = [R.Layer(s, pose["canvas"], full) for s in pose["layers"]]
    names = ["neutral"] + list(made)
    box = {"painter_coat": (380, 200, 680, 450), "cardigan": (380, 185, 680, 435)}[outfit]
    tiles = []
    for bgc in ((236, 236, 236), (26, 26, 30)):
        row = []
        for n in names:
            canvas = np.zeros((pose["canvas"][1], pose["canvas"][0], 3), np.float32)
            canvas[:] = bgc
            extra = None if n == "neutral" else made[n]["file"]
            for L in layers:
                if L.empty or L.state is not None:
                    continue
                img = np.array(Image.open(os.path.join(ROOT, L.spec["file"])).convert("RGBA")).astype(np.float32)
                a = img[..., 3:] / 255
                canvas = img[..., :3] * a + canvas * (1 - a)
                if L.spec["id"] == "body" and False:
                    pass
                # expression patches go right after the body (under the hair), as the rig draws them
                if L.spec["id"] == "body" and extra is not None:
                    e = np.array(Image.open(os.path.join(ROOT, extra)).convert("RGBA")).astype(np.float32)
                    ea = e[..., 3:] / 255
                    canvas = e[..., :3] * ea + canvas * (1 - ea)
            x0, y0, x1, y1 = box
            c = cv2.resize(canvas[y0:y1, x0:x1], None, fx=3, fy=3, interpolation=cv2.INTER_CUBIC)
            row.append(np.clip(c, 0, 255).astype(np.uint8))
        tiles.append(np.hstack(row))
    sheet = np.vstack(tiles)
    im = Image.fromarray(sheet)
    d = ImageDraw.Draw(im)
    try:
        font = ImageFont.truetype("DejaVuSans.ttf", 30)
    except OSError:
        font = ImageFont.load_default()
    w = (box[2] - box[0]) * 3
    for i, n in enumerate(names):
        d.text((i * w + 14, 10), n.replace("_", " "), fill=(20, 20, 20), font=font)
    out = os.path.join(ROOT, "previews", f"expressions_{outfit}_closeups.png")
    im.save(out)
    print("wrote", out)


PATCHES = {   # cloud patch -> (expression layer file stem, trim off side hair, keep clear of blink pixels)
    "brow_skeptical": ("expr_brows_skeptical", True, True),
    "brows_soft": ("expr_brows_soft", True, True),
}


def soft_eyes(outfit, upper=0.10, lower=0.22):
    """Warm, smiling eyes from her own eye art: each eye drawn a little shorter, the upper lid coming down by
    `upper` and the lower lid up by `lower` of the eye's half height (a smile lifts the lower lid most). A warp of
    her own pixels, so her liner, lashes and irises are exactly hers. Fades to no movement at the eye's edges."""
    pose = json.load(open(os.path.join(ROOT, "rig", "poses", f"{outfit}_front.json")))
    body = np.array(Image.open(os.path.join(ROOT, pose["layers"][0]["file"])).convert("RGBA")).astype(np.float32)
    H, W = body.shape[:2]
    chg = lid_changes(pose, body).astype(np.uint8)
    n, lab, stats, cent = cv2.connectedComponentsWithStats(cv2.dilate(chg, np.ones((7, 7), np.uint8)))
    eyes = sorted(range(1, n), key=lambda i: -stats[i, cv2.CC_STAT_AREA])[:2]
    yy, xx = np.mgrid[0:H, 0:W].astype(np.float32)
    D = np.zeros((H, W), np.float32)
    win = np.zeros((H, W), np.float32)
    for i in eyes:
        x0, y0, w, h = stats[i, :4]
        cx, cy, ax, hy = x0 + w / 2, y0 + h * 0.55, w / 2, h / 2
        wx = np.exp(-(np.abs(xx - cx) / (ax * 0.85)) ** 4)
        v = (yy - cy) / hy                                  # -1 at the upper lid, +1 at the lower lid
        k = np.where(v < 0, upper, lower)
        wy = np.exp(-(np.abs(v) / 1.35) ** 6)               # whole eye moves, fading out just past the lids
        # sample from farther out: content moves toward the centre line
        D += (yy - cy) * k * wx * wy
        win = np.maximum(win, wx * np.exp(-(np.abs(v) / 1.6) ** 6))
    mapx = xx
    mapy = yy + D
    pm = body.copy()
    pm[..., :3] *= pm[..., 3:] / 255
    warped = np.clip(cv2.remap(pm, mapx, mapy, cv2.INTER_CUBIC, borderMode=cv2.BORDER_REPLICATE), 0, 255)
    a = warped[..., 3:4]
    rgb = np.where(a > 0, warped[..., :3] * 255 / np.maximum(a, 1e-3), 0)
    region = (np.abs(D) > 0.05) & (win > 0.02)
    out = np.zeros((H, W, 4), np.uint8)
    out[..., :3] = np.clip(np.rint(rgb), 0, 255).astype(np.uint8)
    out[..., 3] = np.where(region, np.clip(np.rint(a[..., 0] * np.clip(win * 1.5, 0, 1)), 0, 255), 0).astype(np.uint8)
    out[out[..., 3] == 0] = 0
    f = f"outfits/{outfit}/expr_eyes_expr_soft.png"
    Image.fromarray(out, "RGBA").save(os.path.join(ROOT, f))
    ys, xs = np.nonzero(out[..., 3])
    print(f"{outfit} soft eyes: {f} box {[int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1]} max shift {np.abs(D).max():.1f} px")


def finish_patches():
    """The cloud patches (outfits/<outfit>/expr_<kind>_raw.png) made into expression layers: brows never over her
    side hair (where an edit painted skin over hair) and never on or near anything a blink changes."""
    for outfit in FEATURES:
        pose = json.load(open(os.path.join(ROOT, "rig", "poses", f"{outfit}_front.json")))
        body = np.array(Image.open(os.path.join(ROOT, pose["layers"][0]["file"])).convert("RGBA")).astype(np.float32)
        chg = lid_changes(pose, body)
        lum = body[..., :3] @ np.array([0.3, 0.59, 0.11])
        hair = cv2.blur((lum < 95).astype(np.float32), (11, 11)) > 0.6
        hair = cv2.dilate(hair.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0
        # her brows are as dark as her hair: along the inner part of each brow (where the expressions move it) the
        # band is never trimmed, or the neutral brow shows through. Toward the tail the brow runs under hair
        # strands, and there an edit may only add darker art, never paint skin over what is dark.
        band = np.zeros(lum.shape, np.uint8)
        for feat in ("brow_her_r", "brow_her_l"):
            pts = np.array(refine_line(body, FEATURES[outfit][feat]))
            inner = pts[: max(2, int(len(pts) * 0.62))]
            cv2.polylines(band, [np.rint(inner).astype(np.int32)], False, 1, 11)
        # inside that band only a thin core on the brow's own line may be painted over; a hair strand crossing
        # the band beside it keeps its colour (an edit painted skin over one at the inner end of a brow)
        core = np.zeros(lum.shape, np.uint8)
        for feat in ("brow_her_r", "brow_her_l"):
            pts = np.array(refine_line(body, FEATURES[outfit][feat]))
            cv2.polylines(core, [np.rint(pts).astype(np.int32)], False, 1, 5)
        hair_in_band = (band > 0) & (core == 0) & (lum < 115)
        hair &= band == 0
        near_lid = cv2.dilate(chg.astype(np.uint8), np.ones((5, 5), np.uint8)) > 0
        for kind, (stem, no_hair, no_lid) in PATCHES.items():
            rawf = os.path.join(ROOT, f"outfits/{outfit}/expr_{kind}_raw.png")
            if not os.path.exists(rawf):
                continue
            raw = np.array(Image.open(rawf).convert("RGBA")).astype(np.float32)
            if kind == "eyes_soft":
                # keep the edit's lids and lines, but not the shadow it added under her eyes: where both her face
                # and the edit are plain skin, her own skin shows
                rl = raw[..., :3] @ np.array([0.3, 0.59, 0.11])
                skin = cv2.GaussianBlur(((lum > 150) & (rl > 115)).astype(np.float32), (0, 0), 1.0)[..., None]
                raw[..., :3] = raw[..., :3] * (1 - skin) + body[..., :3] * skin
            keep = np.ones(chg.shape, bool)
            if no_hair:
                rl = raw[..., :3] @ np.array([0.3, 0.59, 0.11])
                over = ((hair & (rl > lum + 12)) | (hair_in_band & (rl > lum + 30))).astype(np.uint8)
                keep &= ~(cv2.dilate(over, np.ones((3, 3), np.uint8)) > 0)
            if no_hair:
                # no pinholes or one-pixel slivers along the trim (they read as a stepped, dashed brow edge)
                k = keep.astype(np.uint8)
                k = cv2.morphologyEx(k, cv2.MORPH_OPEN, np.ones((3, 3), np.uint8))
                k = cv2.morphologyEx(k, cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (5, 5)))
                keep = k > 0
            if no_lid:
                keep &= ~near_lid
            a = raw[..., 3] / 255 * cv2.GaussianBlur(keep.astype(np.float32), (0, 0), 1.1 if no_hair else 0.8)
            out = np.zeros(raw.shape, np.uint8)
            out[..., :3] = np.clip(np.rint(raw[..., :3]), 0, 255).astype(np.uint8)
            out[..., 3] = np.clip(np.rint(a * 255), 0, 255).astype(np.uint8)
            out[out[..., 3] == 0] = 0
            f = f"outfits/{outfit}/{stem}.png"
            Image.fromarray(out, "RGBA").save(os.path.join(ROOT, f))
            ys, xs = np.nonzero(out[..., 3])
            print(f"{outfit} {kind}: {f} box {[int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1]}")


def trim_lids():
    """The blink lids, kept only where they change her face (alpha 0 where a lid pixel already equals the face under
    it). Over her neutral face a blink looks exactly as before (checked: max difference printed, must be <= 2); over
    an expression the unchanged parts of the eye no longer snap back to neutral mid-blink."""
    for outfit in FEATURES:
        pose = json.load(open(os.path.join(ROOT, "rig", "poses", f"{outfit}_front.json")))
        body = np.array(Image.open(os.path.join(ROOT, pose["layers"][0]["file"])).convert("RGBA")).astype(np.float32)
        for l in pose["layers"]:
            if l.get("state", [None])[0] != "eyes":
                continue
            f = os.path.join(ROOT, l["file"])
            L = np.array(Image.open(f).convert("RGBA")).astype(np.float32)
            a = L[..., 3:] / 255
            before = L[..., :3] * a + body[..., :3] * (1 - a)
            changed = np.abs(before - body[..., :3]).max(-1) > 1.0
            keep = cv2.dilate(changed.astype(np.uint8), np.ones((3, 3), np.uint8)).astype(np.float32)
            keep = np.maximum(keep, cv2.GaussianBlur(keep, (0, 0), 0.7))
            L2 = L.copy()
            L2[..., 3] = L[..., 3] * np.clip(keep, 0, 1)
            a2 = L2[..., 3:] / 255
            after = L2[..., :3] * a2 + body[..., :3] * (1 - a2)
            d = np.abs(after - before).max()
            if d > 2.0:
                sys.exit(f"trim_lids: {l['id']} would change by {d:.2f}")
            out = np.clip(np.rint(L2), 0, 255).astype(np.uint8)
            out[out[..., 3] == 0] = 0
            Image.fromarray(out, "RGBA").save(f)
            print(f"{outfit} {l['id']}: kept {int((L2[..., 3] > 0).sum())} of {int((L[..., 3] > 0).sum())} px; "
                  f"over her neutral face it changes by at most {d:.2f}/255")


def masks():
    """Tight masks for the cloud edits (tools/expression_jobs.json), per outfit:
    brow_skeptical  her left brow: from near its inner end to past its outer end, from well above (where it is
                    lifted to) down over its old lower edge, clear of anything a blink changes;
    brows_soft      both brows, full length, a little above and below;
    eyes_soft       both eyes: what the blinks change plus the lower lids (soft, smiling lids)."""
    for outfit in FEATURES:
        pose = json.load(open(os.path.join(ROOT, "rig", "poses", f"{outfit}_front.json")))
        body = np.array(Image.open(os.path.join(ROOT, pose["layers"][0]["file"])).convert("RGBA")).astype(np.float32)
        H, W = body.shape[:2]
        chg = lid_changes(pose, body)
        near_lid = cv2.dilate(chg.astype(np.uint8), np.ones((5, 5), np.uint8)).astype(bool)
        yy, xx = np.mgrid[0:H, 0:W].astype(float)
        out = {}
        bands = []
        for feat in ("brow_her_r", "brow_her_l"):
            line = np.array(refine_line(body, FEATURES[outfit][feat]))
            lo, hi = line[:, 0].min(), line[:, 0].max()
            yc = np.interp(xx, np.sort(line[:, 0]), line[np.argsort(line[:, 0]), 1])
            bands.append((feat, line, lo, hi, yc))
        # skeptical: her left brow
        feat, line, lo, hi, yc = bands[1]
        xi, xo = line[0, 0], line[-1, 0]
        x_from = xi + 0.12 * (xo - xi)
        out["brow_skeptical"] = (xx >= x_from) & (xx <= xo + 5) & (yy >= yc - 24) & (yy <= yc + 7) & ~near_lid
        # soft: both brows
        soft = np.zeros((H, W), bool)
        for feat, line, lo, hi, yc in bands:
            soft |= (xx >= lo - 3) & (xx <= hi + 3) & (yy >= yc - 12) & (yy <= yc + 6)
        out["brows_soft"] = soft & ~near_lid
        # soft eyes: the blink area plus the lower lids
        eyes = cv2.dilate(chg.astype(np.uint8), np.ones((5, 9), np.uint8)).astype(bool)
        down = np.zeros_like(eyes)
        down[6:] = eyes[:-6]
        out["eyes_soft"] = (eyes | down) & ~out["brows_soft"]
        for k, m in out.items():
            f = os.path.join(ROOT, "tools", "masks", f"{outfit}_{k}.png")
            Image.fromarray((m * 255).astype(np.uint8)).save(f)
            ys, xs = np.nonzero(m)
            print(outfit, k, xs.min(), ys.min(), xs.max(), ys.max(), int(m.sum()), "px")


if __name__ == "__main__":
    if sys.argv[1:] == ["masks"]:
        masks()
        sys.exit()
    if sys.argv[1:] == ["trim_lids"]:
        trim_lids()
        sys.exit()
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    finish_patches()
    for o in FEATURES:
        make(o)
        soft_eyes(o)
