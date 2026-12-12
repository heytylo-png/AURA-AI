"""Renders preview videos of Starai's rig. Version 3.

The rig lives in separate files under art/starai-rig/rig/ (see index.json):
  poses/*.json     the art, draw order, attachments, pivots and bend shapes of one pose
  physics/*.json   each piece's own spring (same in every preset and pose)
  presets/*.json   what pushes the hair (indoor idle, outdoor breeze), per piece gain and delay

How a piece moves: it swings about its pivot by an angle from its damped spring, pushed by the
active preset. It bends rather than turning stiffly: a point's share of the swing grows with its
distance from the pivot (0 at the root, full at "start + length"), and a piece may also have a
quicker "tip" spring that only flexes the outer part. A rotation keeps the distance from the pivot,
so each output pixel maps back to exactly one source pixel: the warp leaves no holes.

Switching presets blends what pushes the hair over index.json's transition_seconds; the springs
keep running, so nothing snaps or resets. Motion levels (full, reduced, off) scale it all.

Usage (repo root):
  python3 art/starai-rig/tools/render_rig.py OUT.mp4
      [--timeline indoor_idle@0,outdoor_breeze@8]   preset changes (name@seconds); default: the default preset
      [--motion full|reduced|off] [--live --seed N]  live = random gusts/shifts as the app would make them
      [--bg light|dark|grey|both] [--seconds 10] [--fps 30] [--rest-check]
"""
import argparse
import hashlib
import json
import math
import os
import random
import subprocess

import cv2
import numpy as np

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
RIG = os.path.join(ROOT, "rig")


def load_json(*parts):
    return json.load(open(os.path.join(*parts)))


def load_rig():
    index = load_json(RIG, "index.json")
    pose = load_json(RIG, index["pose"])
    physics = load_json(RIG, index["physics"])["pieces"]
    presets = {name: load_json(RIG, path) for name, path in index["presets"].items()}
    return index, pose, physics, presets


# ---------- what pushes the hair ----------

def bumps(schedule, width, t):
    return sum(s * math.exp(-((t - tg) / width) ** 2) for tg, s in schedule)


def live_schedule(spec, seconds, rng):
    """Random times and strengths, as the app would generate them while running."""
    out, t = [], rng.uniform(*spec["every_seconds"]) * 0.5
    while t < seconds + 2:
        s = rng.uniform(*spec["strength"])
        if spec.get("either_direction"):
            s *= rng.choice((-1, 1))
        out.append([t, s])
        t += rng.uniform(*spec["every_seconds"])
    return out


class Drift:
    """A piece's own slow sway: a few out-of-step waves, seeded by the piece, averaging to zero."""

    def __init__(self, key, spec):
        rng = random.Random(int(hashlib.sha256(key.encode()).hexdigest()[:8], 16))
        lo, hi = spec["speed_hz"]
        comps = []
        for _ in range(spec["components"]):
            comps.append((rng.uniform(0.5, 1.0), rng.uniform(lo, hi), rng.uniform(0, 2 * math.pi)))
        total = sum(a for a, _, _ in comps)
        self.comps = [(a / total, f, p) for a, f, p in comps]

    def __call__(self, t):
        return sum(a * math.sin(2 * math.pi * f * t + p) for a, f, p in self.comps)


class Push:
    """One preset's push on one part (main or tip) of one piece, as a function of time."""

    def __init__(self, preset, piece, part, level, schedules):
        d = preset["driver"]
        r = preset["response"].get(piece, {})
        self.kind = d["type"]
        pre = "tip_" if part == "tip" else ""
        self.lag = r.get(pre + "lag", r.get("lag", 0.0))
        self.amp = level["amplitude"]
        if self.kind == "wind":
            self.waves = d["waves"]
            self.gusts = schedules["gusts"]
            self.width = d["gusts"]["width"]
            self.gain = r.get(pre + "gain", 0.0)
            self.gust_scale = level["gusts"]
        else:
            self.drift = Drift(f"{piece}:{part}", d["drift"])
            self.shifts = schedules["shifts"]
            self.width = d["shifts"]["width"]
            self.drift_gain = r.get(pre + "drift", 0.0)
            self.shift_gain = r.get(pre + "shift", 0.0) * level["shifts"]

    def __call__(self, t):
        t = t - self.lag
        if self.kind == "wind":
            v = sum(a * math.sin(2 * math.pi * f * t + ph) for a, f, ph in self.waves)
            v += self.gust_scale * bumps(self.gusts, self.width, t)
            return self.amp * self.gain * v
        v = self.drift_gain * self.drift(t) + self.shift_gain * bumps(self.shifts, self.width, t)
        return self.amp * v


def weights(timeline, preset_names, t, transition):
    """How much each preset pushes at time t: smooth blends at each change."""
    w = {n: 0.0 for n in preset_names}
    current = timeline[0][0]
    w[current] = 1.0
    for name, start in timeline[1:]:
        if t < start:
            break
        k = min(1.0, (t - start) / transition) if transition > 0 else 1.0
        k = k * k * (3 - 2 * k)
        for n in w:
            w[n] *= (1 - k)
        w[name] += k
    return w


def simulate(spring, pushes, timeline, seconds, fps, transition, damping_scale, substeps=8):
    """Angle (degrees) per frame from a damped spring pushed by the blended presets."""
    omega = 2 * math.pi * spring["freq"]
    zeta = spring["damping"] * damping_scale
    dt = 1.0 / (fps * substeps)
    theta = vel = 0.0
    names = list(pushes)
    single = len(timeline) == 1
    out = []
    for i in range(int(seconds * fps) * substeps):
        t = i * dt
        if single:
            target = pushes[timeline[0][0]](t)
        else:
            w = weights(timeline, names, t, transition)
            target = sum(w[n] * pushes[n](t) for n in names if w[n] > 0)
        vel += (omega * omega * (target - theta) - 2 * zeta * omega * vel) * dt
        theta += vel * dt
        if i % substeps == 0:
            out.append(theta)
    return out


# ---------- drawing ----------

class Layer:
    def __init__(self, spec, canvas):
        self.spec = spec
        img = cv2.imread(os.path.join(ROOT, spec["file"]), cv2.IMREAD_UNCHANGED)
        if img.shape[2] == 3:
            img = cv2.cvtColor(img, cv2.COLOR_BGR2BGRA)
        a = img[..., 3].astype(np.float32) / 255.0
        self.pm = img[..., :3].astype(np.float32) * a[..., None]
        self.alpha = a
        ys, xs = np.where(a > 0.003)
        W, H = canvas
        m = 40 if "pivot" in spec else 0
        self.box = (max(0, xs.min() - m), max(0, ys.min() - m), min(W, xs.max() + m + 1), min(H, ys.max() + m + 1))
        self.moves = "pivot" in spec
        if self.moves:
            x0, y0, x1, y1 = self.box
            gy, gx = np.mgrid[y0:y1, x0:x1].astype(np.float32)
            px, py = spec["pivot"]
            self.dx, self.dy = gx - px, gy - py
            r = np.sqrt(self.dx ** 2 + self.dy ** 2)
            b = spec["bend"]
            u = np.clip((r - b["start"]) / b["length"], 0.0, 1.0)
            self.share = (u ** b.get("curve", 1.5)).astype(np.float32)
            self.tip_share = None
            tb = spec.get("tip_bend")
            if tb:
                v = np.clip((u - tb["from"]) / (1.0 - tb["from"]), 0.0, 1.0)
                self.tip_share = (v ** tb.get("curve", 1.5)).astype(np.float32)
            self.pivot = (px, py)

    def draw(self, angle, tip_angle=0.0):
        x0, y0, x1, y1 = self.box
        if not self.moves or (abs(angle) < 1e-4 and abs(tip_angle) < 1e-4):
            return self.pm[y0:y1, x0:x1], self.alpha[y0:y1, x0:x1]
        field = np.radians(angle) * self.share
        if self.tip_share is not None:
            field = field + np.radians(tip_angle) * self.tip_share
        c, s = np.cos(-field), np.sin(-field)
        px, py = self.pivot
        mx = (px + c * self.dx - s * self.dy).astype(np.float32)
        my = (py + s * self.dx + c * self.dy).astype(np.float32)
        pm = cv2.remap(self.pm, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        al = cv2.remap(self.alpha, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        return pm, al


def compose(layers, angles, i, bg, size):
    W, H = size
    out = np.empty((H, W, 3), np.float32)
    out[:] = bg
    for L in layers:
        main, tip = angles.get(L.spec["id"], (None, None))
        pm, al = L.draw(main[i] if main else 0.0, tip[i] if tip else 0.0)
        x0, y0, x1, y1 = L.box
        out[y0:y1, x0:x1] = pm + out[y0:y1, x0:x1] * (1.0 - al[..., None])
    return out


def all_angles(index, pose, physics, presets, timeline, motion, seconds, fps, live=False, seed=1):
    level = index["motion_levels"][motion]
    rng = random.Random(seed)
    schedules = {}
    for name, p in presets.items():
        d = p["driver"]
        key = "gusts" if d["type"] == "wind" else "shifts"
        spec = d[key]
        schedules[name] = {key: live_schedule(spec["live"], seconds, rng) if live else spec["preview_schedule"]}
    out = {}
    for L in pose["layers"]:
        if "pivot" not in L or physics.get(L["id"], {}).get("static"):
            continue
        ph = physics[L["id"]]
        parts = [("main", ph["spring"])] + ([("tip", ph["tip_spring"])] if "tip_spring" in ph and "tip_bend" in L else [])
        res = []
        for part, spring in parts:
            pushes = {n: Push(p, L["id"], part, level, schedules[n]) for n, p in presets.items()}
            res.append(simulate(spring, pushes, timeline, seconds, fps, index["transition_seconds"], level["damping_scale"]))
        out[L["id"]] = (res[0], res[1] if len(res) > 1 else None)
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out")
    ap.add_argument("--timeline", default=None)
    ap.add_argument("--motion", default="full", choices=["full", "reduced", "off"])
    ap.add_argument("--live", action="store_true")
    ap.add_argument("--seed", type=int, default=1)
    ap.add_argument("--bg", default="both", choices=["light", "dark", "grey", "both"])
    ap.add_argument("--seconds", type=float, default=10)
    ap.add_argument("--fps", type=int, default=30)
    ap.add_argument("--rest-check", action="store_true")
    args = ap.parse_args()

    index, pose, physics, presets = load_rig()
    if args.timeline:
        timeline = [(s.split("@")[0], float(s.split("@")[1])) for s in args.timeline.split(",")]
    else:
        timeline = [(index["default_preset"], 0.0)]
    angles = all_angles(index, pose, physics, presets, timeline, args.motion, args.seconds, args.fps, args.live, args.seed)
    layers = [Layer(s, pose["canvas"]) for s in pose["layers"]]
    size = tuple(pose["canvas"])
    bgs = index["backgrounds"]
    vx0, vy0, vx1, vy1 = pose["view"]

    if args.rest_check:
        rest = compose(layers, {}, 0, np.array(bgs["master_grey"][::-1], np.float32), size)
        master = cv2.imread(os.path.join(ROOT, "base", "base_painter_coat.png")).astype(np.float32)
        diff = np.abs(rest - master).max(-1)
        print(f"rest pose vs original: mean difference {diff.mean():.3f} (0-255 scale); "
              f"pixels off by more than 24: {(diff > 24).sum()} of {diff.size}")
    for k, (m, t) in angles.items():
        extra = f", tip {min(t):+.2f}..{max(t):+.2f}" if t else ""
        print(f"  {k}: {min(m):+.2f}..{max(m):+.2f} degrees{extra}")

    which = ["light", "dark"] if args.bg == "both" else [args.bg if args.bg != "grey" else "master_grey"]
    vw, vh = (vx1 - vx0) // 2 * 2, (vy1 - vy0) // 2 * 2
    ff = subprocess.Popen(
        ["ffmpeg", "-loglevel", "error", "-y", "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", f"{vw * len(which)}x{vh}",
         "-r", str(args.fps), "-i", "-", "-c:v", "libx264", "-preset", "veryfast", "-crf", "18",
         "-pix_fmt", "yuv420p", "-movflags", "+faststart", args.out], stdin=subprocess.PIPE)
    for i in range(int(args.seconds * args.fps)):
        tiles = []
        for name in which:
            frame = compose(layers, angles, i, np.array(bgs[name][::-1], np.float32), size)
            tiles.append(np.clip(frame[vy0:vy0 + vh, vx0:vx0 + vw], 0, 255).astype(np.uint8))
        ff.stdin.write(np.hstack(tiles).tobytes())
    ff.stdin.close()
    ff.wait()
    print(f"wrote {args.out} ({' -> '.join(f'{n}@{s:g}s' for n, s in timeline)}, motion {args.motion}, {' | '.join(which)})")


if __name__ == "__main__":
    main()
