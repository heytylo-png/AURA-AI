"""Phase A: the puppet face engine (reference implementation; the app's Kotlin engine follows it).

Parameters, not patches. Each face part is a transparent layer (tools/face_cut.py) bent by a deformer that reads
named parameters; apertures (the eye openings, the open mouth) are rebuilt from curves every frame and clip what
sits inside them. Blinking, talking, gaze and expressions each drive parameters and combine:

  eye_open_r/l  0..1   expression openness x blink (multiplied); the closed end is the approved blink's lid line     eye_smile_r/l  0..1  lower lid lift
  gaze_x, gaze_y -1..1 iris, pupil and highlight inside the aperture (highlight moves less)
  brow_raise_r/l -1..1 whole brow up/down    brow_inner_r/l -1..1 inner end    brow_angle_r/l -1..1 outer end
  mouth_open 0..1  (talk flap or voice adds to the expression's)    mouth_width 0.5..1.2
  mouth_form -1..1 frown..smile    mouth_corner_r/l -1..1 one corner (a smirk)    blush 0..1 (default 0)

Deformers used here:
  column shift  a layer's pixels move up/down by a per-column amount (lids follow their curve, brows bend)
  translate     iris, pupil and highlight follow gaze
  map           the open-mouth parts are mapped from the approved wide shape into the current mouth opening
  clip          eye and mouth apertures, antialiased, computed from the curves at their current shape

Sides: _r is her right (the viewer's left), as everywhere in the rig.

    python3 tools/puppet.py cardigan --rest-check      rest pose vs the original face layer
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

DEFAULTS = {
    "eye_open_r": 1.0, "eye_open_l": 1.0, "eye_smile_r": 0.0, "eye_smile_l": 0.0, "gaze_x": 0.0, "gaze_y": 0.0,
    "brow_raise_r": 0.0, "brow_raise_l": 0.0, "brow_inner_r": 0.0, "brow_inner_l": 0.0,
    "brow_angle_r": 0.0, "brow_angle_l": 0.0, "mouth_open": 0.0, "mouth_width": 1.0, "mouth_form": 0.0,
    "mouth_corner_r": 0.0, "mouth_corner_l": 0.0, "blush": 0.0,
}
# How far (px on the master canvas) each parameter moves things at its full value.
GAZE_PX = (3.2, 1.6)            # iris and pupil; the highlight moves HIGHLIGHT_SHARE of that
HIGHLIGHT_SHARE = 0.55
BROW_PX = {"raise": 5.0, "inner": 4.5, "angle": 3.5}
SMILE_LIFT = 0.42               # eye smile: share of the eye height the lower lid rises in the middle
CLOSED_AT = 0.12                # closed lid line: this share of the eye height above the lower lid
BLINK_KEY_OPEN = {"closing": 0.55, "half": 0.28}   # the openness of the approved blink's in-between frames
CLOSE_BLEND = 0.12              # below this openness the open lid fades into the approved closed lid line
MOUTH_FORM_PX = 3.6             # corner lift at full smile
MOUTH_CORNER_PX = 4.5           # one corner, at full value
# talking mouth states -> (mouth_open, mouth_width), and how fast the mouth follows (seconds)
TALK = {"closed": (0.0, 1.0), "small": (0.2, 1.0), "open": (0.55, 0.92), "oo": (0.45, 0.58), "wide": (0.95, 1.02)}
MOUTH_EASE = 0.035


def _load(path):
    a = np.array(Image.open(os.path.join(ROOT, path)).convert("RGBA")).astype(np.float32)
    return a[..., :3], a[..., 3] / 255.0


def smooth(x):
    x = np.clip(x, 0.0, 1.0)
    return x * x * (3 - 2 * x)


class Puppet:
    def __init__(self, outfit, box=(380, 190, 680, 420)):
        self.geo = json.load(open(os.path.join(ROOT, "rig", "face_rigs", f"{outfit}.json")))
        self.box = box
        x0, y0, x1, y1 = box
        self.parts = {}
        for name, f in self.geo["files"].items():
            rgb, a = _load(f)
            self.parts[name] = (rgb[y0:y1, x0:x1].copy(), a[y0:y1, x0:x1].copy())
        self.gy, self.gx = np.mgrid[y0:y1, x0:x1].astype(np.float32)
        self.cols = np.arange(x0, x1, dtype=np.float32)

    # ---------- helpers ----------
    def _curve(self, x0, ys, fade=10.0):
        """A per-column array over the box from values starting at canvas column x0; beyond the ends the edge value
        fades to zero over `fade` px."""
        xs = x0 + np.arange(len(ys), dtype=np.float32)
        v = np.interp(self.cols, xs, ys)
        d = np.maximum(xs[0] - self.cols, 0) + np.maximum(self.cols - xs[-1], 0)
        return v * np.clip(1 - d / fade, 0, 1)

    def _shift(self, name, dcol):
        """Layer moved down by dcol (per column)."""
        rgb, a = self.parts[name]
        my = (self.gy - dcol[None, :]).astype(np.float32)
        mx = self.gx.astype(np.float32)
        return self._remap(rgb, a, mx, my)

    def _remap(self, rgb, a, mx, my):
        x0, y0 = self.box[:2]
        pm = rgb * a[..., None]
        pm2 = cv2.remap(pm, mx - x0, my - y0, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        a2 = cv2.remap(a, mx - x0, my - y0, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        return pm2, a2

    @staticmethod
    def _between(gy, top, bot):
        return np.clip(gy - top[None, :] + 1.0, 0, 1) * np.clip(bot[None, :] - gy + 1.0, 0, 1)

    # ---------- the face at a set of parameter values ----------
    def render(self, p, only=None, skip=()):
        """The face at parameters p. only="brows" draws just the brows (a pose puts them in a layer of their own above
        the hair, where her art shows them); skip=("brows",) leaves them out of the face."""
        q = dict(DEFAULTS)
        q.update(p or {})
        x0, y0, x1, y1 = self.box
        h, w = y1 - y0, x1 - x0
        acc = np.zeros((h, w, 3), np.float32)       # premultiplied
        al = np.zeros((h, w), np.float32)

        def put(pm, a, clip=None):
            nonlocal acc, al
            if clip is not None:
                pm = pm * clip[..., None]
                a = a * clip
            acc = pm + acc * (1 - a[..., None])
            al = a + al * (1 - a)

        def put_layer(name, scale=1.0):
            rgb, a = self.parts[name]
            put(rgb * (a * scale)[..., None], a * scale)

        if only == "brows":
            self._brows(q, put)
            rgb = np.where(al[..., None] > 1e-4, acc / np.maximum(al[..., None], 1e-4), 0)
            return rgb, al
        put_layer("ear_r")
        put_layer("ear_l")
        if q["blush"] > 0.001:
            put_layer("blush_r", q["blush"])
            put_layer("blush_l", q["blush"])

        for s in ("r", "l"):
            e = self.geo["eyes"][s]
            top0 = np.array(e["top"], np.float32)
            bot0 = np.array(e["bottom"], np.float32)
            n = len(top0)
            u = (np.arange(n) + 0.5) / n
            hgt = bot0 - top0
            bot = bot0 - q[f"eye_smile_{s}"] * SMILE_LIFT * hgt * np.sin(np.pi * u) ** 1.2
            target = bot - CLOSED_AT * hgt
            o = float(np.clip(q[f"eye_open_{s}"], 0, 1))
            # the upper lid passes through the approved blink's keyforms (open, closing, half, closed): its edge is
            # interpolated between their measured positions, and its line cross-fades between their lines
            keys = [(1.0, top0, f"lid_upper_{s}")]
            for ko, kn in ((BLINK_KEY_OPEN["closing"], "closing"), (BLINK_KEY_OPEN["half"], "half")):
                if f"top_{kn}" in e and f"lid_{kn}_{s}" in self.parts:
                    keys.append((ko, np.array(e[f"top_{kn}"], np.float32) + (1 - ko) * (bot - bot0), f"lid_{kn}_{s}"))
            keys.append((0.0, target, None))
            for i in range(len(keys) - 1):
                if keys[i + 1][0] <= o <= keys[i][0]:
                    ka, kb = keys[i], keys[i + 1]
                    break
            u = (ka[0] - o) / max(ka[0] - kb[0], 1e-6)
            top = np.minimum((1 - u) * ka[1] + u * kb[1], bot)
            topc = self._curve(e["x0"], top, fade=0.01)
            botc = self._curve(e["x0"], bot, fade=0.01)
            inside = (self.cols >= e["x0"]) & (self.cols < e["x0"] + n)
            # the opening closes completely with the lid (the lid line sits on top of what is left)
            ctop = np.minimum(top + (1 - o) * (CLOSED_AT * hgt + 2.0), bot)
            open_amt = np.clip(self._curve(e["x0"], bot - ctop, fade=0.01), 0, 1)      # 0 where the lids have met
            clip = self._between(self.gy, self._curve(e["x0"], ctop, fade=0.01), botc) * (inside * open_amt)[None, :]
            # eye white, then iris, pupil and highlight following the gaze, all inside the aperture
            put_layer_c = lambda name, dx, dy: put(*self._remap(*self.parts[name], self.gx - dx, self.gy - dy), clip=clip)
            put_layer_c(f"eye_white_{s}", 0.0, 0.0)
            gx, gy = q["gaze_x"] * GAZE_PX[0], q["gaze_y"] * GAZE_PX[1]
            put_layer_c(f"iris_{s}", gx, gy)
            put_layer_c(f"pupil_{s}", gx, gy)
            put_layer_c(f"highlight_{s}", gx * HIGHLIGHT_SHARE, gy * HIGHLIGHT_SHARE)
            # the skin the upper lid uncovers as it comes down: the approved closed blink's lid skin, above the
            # moving lid line only (so the flat fill under the open lid never shows)
            if f"closed_skin_{s}" in self.parts and o < 0.999:
                xs_ = e["x0"] + np.arange(n, dtype=np.float32)
                tc = np.interp(self.cols, xs_, top)
                above = np.clip(tc[None, :] - self.gy + 1.5, 0, 1)
                ws = float(smooth(min(1.0, (1 - o) / 0.5)))
                rgb_, a_ = self.parts[f"closed_skin_{s}"]
                a_ = a_ * above * ws
                put(rgb_ * a_[..., None], a_)
            # lids ride on their curves; near closing the open lid hands over to the approved closed lid line
            put(*self._shift(f"lid_lower_{s}", self._curve(e["x0"], bot - bot0)))
            # both lines sit on the same edge; each is fully drawn over its half of the way (a union, not a
            # see-through mix of two lines)
            wa, wb = min(1.0, 2 * (1 - u)), min(1.0, 2 * u)
            wc = wb if kb[2] is None and f"lid_closed_{s}" in self.parts else 0.0
            for (ko, kt, kname), w in ((ka, wa), (kb, wb)):
                if kname is None or w < 0.001:
                    continue
                pm, a = self._shift(kname, self._curve(e["x0"], top - kt, fade=12.0 if ko == 1.0 else 8.0))
                put(pm * w, a * w)
            if wc > 0.001 and f"closed_skin_{s}" in self.parts:
                put_layer(f"closed_skin_{s}", wc)
            if wc > 0.001:
                pm, a = self._shift(f"lid_closed_{s}", self._curve(e["x0"], bot - bot0, fade=8.0))
                put(pm * wc, a * wc)

        # strands baked into the face layer: over the eyes and skin, under the brows (her brows show over the hair
        # that crosses them)
        put_layer("hair_strands")
        if "brows" not in skip:
            self._brows(q, put)

        self._mouth(q, put)
        rgb = np.where(al[..., None] > 1e-4, acc / np.maximum(al[..., None], 1e-4), 0)
        return rgb, al

    def _brows(self, q, put):
        for s in ("r", "l"):
            b = self.geo["brows"][s]
            mid = np.array(b["mid"], np.float32)
            xs = b["x0"] + np.arange(len(mid))
            t = np.clip((xs - b["inner_x"]) / (b["outer_x"] - b["inner_x"]), 0, 1)
            d = -(q[f"brow_raise_{s}"] * BROW_PX["raise"] + q[f"brow_inner_{s}"] * BROW_PX["inner"] * (1 - t) ** 1.5
                  + q[f"brow_angle_{s}"] * BROW_PX["angle"] * (t - 0.35))
            put(*self._shift(f"brow_{s}", self._curve(b["x0"], d, fade=6.0)))

    def _mouth_drawn(self, q, put):
        """A drawn open mouth (faces whose mouth has style "drawn"): the open-mouth art itself, squashed from its top
        edge by how open the mouth is and narrowed toward the closed line's width; the closed line fades out as the
        mouth opens. Smile, frown and corner lifts bend both."""
        m = self.geo["mouth"]
        cx, w0, o_ = m["cx"], m["width"], m["open"]
        half = max(w0, o_["width"]) / 2
        u = np.clip((self.cols - cx) / half, -1, 1)
        corner = np.where(u < 0, q["mouth_corner_r"], q["mouth_corner_l"])
        lift = q["mouth_form"] * MOUTH_FORM_PX * np.abs(u) ** 1.8 + corner * MOUTH_CORNER_PX * np.abs(u) ** 2.2
        dcol = (-lift + 0.6 * q["mouth_form"] * (1 - np.abs(u) ** 2)) * (np.abs(self.cols - cx) <= half + 3)
        op = float(np.clip(q["mouth_open"], 0, 1))
        wf = 1 + (q["mouth_width"] - 1) * smooth(op * 4)
        x0, y0 = self.box[:2]
        if op > 0.003:
            wsc = (w0 * 0.9 + (o_["width"] - w0 * 0.9) * float(smooth(op))) / o_["width"] * wf
            vs = max(op, 0.04)
            mx = (o_["cx"] + (self.gx - cx) / wsc).astype(np.float32)
            my = (o_["top"] + (self.gy - dcol[None, :] - o_["top"]) / vs).astype(np.float32)
            fade = float(smooth(op / 0.12))
            k = int(round(1 / vs))
            for name in ("mouth_interior", "mouth_tongue", "mouth_teeth"):
                rgb, a = self.parts[name]
                pm = rgb * a[..., None]
                if k > 1:                              # squashed a lot: average the rows it is squashed from
                    pm, a = cv2.blur(pm, (1, k)), cv2.blur(a, (1, k))
                pm2 = cv2.remap(pm, mx - x0, my - y0, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
                a2 = cv2.remap(a, mx - x0, my - y0, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
                put(pm2 * fade, a2 * fade)
        la = 1 - float(smooth(op / 0.18))
        if la > 0.003:
            pm, a = self._remap(*self.parts["mouth_upper"], self.gx.astype(np.float32),
                                (self.gy - dcol[None, :]).astype(np.float32))
            put(pm * la, a * la)

    def _mouth(self, q, put):
        if self.geo["mouth"].get("style") == "drawn":
            return self._mouth_drawn(q, put)
        m = self.geo["mouth"]
        line0 = np.array(m["line"], np.float32)
        n = len(line0)
        cx, w0 = m["cx"], m["width"]
        xs = m["x0"] + np.arange(n, dtype=np.float32)
        u = np.clip((xs - cx) / (w0 / 2), -1, 1)                  # -1 = viewer's left = her right corner
        corner = np.where(u < 0, q["mouth_corner_r"], q["mouth_corner_l"])
        lift = q["mouth_form"] * MOUTH_FORM_PX * np.abs(u) ** 1.8 + corner * MOUTH_CORNER_PX * np.abs(u) ** 2.2
        dy = -lift + 0.6 * q["mouth_form"] * (1 - np.abs(u) ** 2)
        op = float(np.clip(q["mouth_open"], 0, 1))
        wf = 1 + (q["mouth_width"] - 1) * smooth(op * 4)
        src = m["open_source"]
        s_top = np.array(src["top"], np.float32)
        s_bot = np.array(src["bottom"], np.float32)
        s_n = len(s_top)
        s_cx = src["x0"] + s_n / 2
        hmax = float(np.max(s_bot - s_top))
        # the opening: under the (moved) upper contour, its depth an ellipse across the narrowed width
        aw = w0 / 2 * wf * 0.92
        uu = np.clip((self.cols - cx) / aw, -1, 1)
        inside = np.abs((self.cols - cx) / aw) < 1
        upper = self._curve(m["x0"], line0 + dy, fade=0.01) + np.interp(self.cols, xs, line0 + dy) * 0  # absolute
        upper = np.interp(self.cols, xs, line0 + dy)
        depth = op * hmax * np.sqrt(np.clip(1 - uu ** 2, 0, 1))
        lower = upper + depth
        if op > 0.003:
            clip = self._between(self.gy, upper - 0.5, lower + 0.8) * inside[None, :]
            # map each pixel of the opening to the approved wide shape
            sx = s_cx + (self.gx - cx) / aw * (s_n / 2)
            st = np.interp(sx, src["x0"] + np.arange(s_n), s_top)
            sb = np.interp(sx, src["x0"] + np.arange(s_n), s_bot)
            v = (self.gy - upper[None, :]) / np.maximum(depth[None, :], 1e-3)
            sy = st + np.clip(v, 0, 1) * (sb - st)
            fade = float(smooth(op * 3.0))
            for name in ("mouth_interior", "mouth_tongue", "mouth_teeth", "mouth_rim"):
                pm, a = self._remap(*self.parts[name], sx.astype(np.float32), sy.astype(np.float32))
                put(pm * fade, a * fade, clip=clip)
        # contours: the closed mouth's own lines, bent by the expression and following the opening
        dcol = np.interp(self.cols, xs, dy) * (np.abs(self.cols - cx) <= w0 / 2 + 3)
        rgb, a = self.parts["mouth_upper"]
        mx = (cx + (self.gx - cx) / wf).astype(np.float32)
        put(*self._remap(rgb, a, mx, (self.gy - dcol[None, :]).astype(np.float32)))
        rgb, a = self.parts["mouth_lower"]
        put(*self._remap(rgb, a, mx, (self.gy - (dcol + depth)[None, :]).astype(np.float32)))


# ---------- drivers: blink, talk, expression track -> parameters per frame ----------
BLINK_OPEN = {"open": 1.0, "closing": 0.55, "half": 0.28, "closed": 0.0}


def track_at(track, t):
    """Keyframed parameters [[t, {param: value}], ...] eased (smoothstep) between keys."""
    out = dict(DEFAULTS)
    if not track:
        return out
    keys = sorted(track, key=lambda k: k[0])
    names = {n for _, d in keys for n in d}
    for name in names:
        pts = [(tk, d[name]) for tk, d in keys if name in d]
        if t <= pts[0][0]:
            out[name] = pts[0][1]
            continue
        if t >= pts[-1][0]:
            out[name] = pts[-1][1]
            continue
        for (ta, va), (tb, vb) in zip(pts, pts[1:]):
            if ta <= t <= tb:
                out[name] = va + (vb - va) * float(smooth((t - ta) / max(tb - ta, 1e-6)))
                break
    return out


def frame_params(track, n_frames, fps, eye_states=None, mouth_states=None):
    """Per-frame parameters: the expression track, eyes multiplied by the blink, the talking mouth added."""
    out = []
    mo, mw = 0.0, 1.0
    k = 1 - math.exp(-1.0 / (fps * MOUTH_EASE))
    for i in range(n_frames):
        p = track_at(track, i / fps)
        if eye_states is not None:
            b = BLINK_OPEN.get(eye_states[i], 1.0)
            p["eye_open_r"] *= b
            p["eye_open_l"] *= b
        to, tw = (0.0, 1.0)
        if mouth_states is not None and mouth_states[i] is not None:
            to, tw = TALK.get(mouth_states[i], (0.0, 1.0))
        mo += (to - mo) * k
        mw += (tw - mw) * k
        p["mouth_open"] = float(np.clip(p["mouth_open"] + mo, 0, 1))
        if mo > 0.02:
            p["mouth_width"] = p["mouth_width"] * mw
        out.append(p)
    return out


def rest_check(outfit):
    pz = Puppet(outfit)
    x0, y0, x1, y1 = pz.box
    rgb, a = pz.render({})
    base_rgb, base_a = _load(pz.geo["files"]["base"])
    orig, oa = _load(f"outfits/{outfit}/under.png")
    comp = rgb * a[..., None] + base_rgb[y0:y1, x0:x1] * (1 - a[..., None])
    o = orig[y0:y1, x0:x1]
    face = oa[y0:y1, x0:x1] > 0.5
    d = np.abs(comp - o).max(-1)[face]
    print(f"{outfit}: rest pose vs the original face layer: mean {d.mean():.3f}, 99.9th pct {np.percentile(d, 99.9):.1f}, "
          f"max {d.max():.1f} (0-255); pixels off by more than 3: {(d > 3).sum()} of {d.size}")
    return comp, o


if __name__ == "__main__":
    outfit = sys.argv[1] if len(sys.argv) > 1 else "cardigan"
    if "--rest-check" in sys.argv:
        rest_check(outfit)
