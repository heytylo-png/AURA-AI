"""Renders a preview video of Starai's rig (art/starai-rig/rig.json). Version 2.

How a piece moves: each piece swings about its pivot by an angle from a damped spring pushed by
the chosen preset's driving signal (a breeze outdoors, small drifts and nudges indoors). It bends
rather than turning stiffly: a point's share of the swing grows with its distance from the pivot
(0 at the root, full at "start + length"). A piece may also have a "tip": a second, quicker spring
that only bends the outer part of the strands. Because a rotation keeps the distance from the
pivot, each output pixel maps back to exactly one source pixel, so the warp leaves no holes.

Usage (repo root):
  python3 art/starai-rig/tools/render_rig.py OUT.mp4 [--preset indoor_idle|outdoor_breeze]
      [--bg light|dark|grey|both] [--seconds 10] [--fps 30] [--rest-check]
"""
import argparse
import json
import math
import os
import subprocess

import cv2
import numpy as np

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")


def drive(preset, t):
    v = sum(a * math.sin(2 * math.pi * f * t + ph) for a, f, ph in preset["waves"])
    w = preset.get("gust_width", 0.35)
    return v + sum(s * math.exp(-((t - tg) / w) ** 2) for tg, s in preset.get("gusts", []))


def spring(params, preset, seconds, fps, substeps=8):
    """Angle (degrees) per frame from a damped spring driven by the preset."""
    omega = 2 * math.pi * params["freq"]
    zeta = params["damping"]
    dt = 1.0 / (fps * substeps)
    theta = vel = 0.0
    out = []
    for i in range(int(seconds * fps) * substeps):
        target = params["wind"] * drive(preset, i * dt - params.get("lag", 0.0))
        vel += (omega * omega * (target - theta) - 2 * zeta * omega * vel) * dt
        theta += vel * dt
        if i % substeps == 0:
            out.append(theta)
    return out


class Layer:
    def __init__(self, spec, canvas):
        self.spec = spec
        img = cv2.imread(os.path.join(ROOT, spec["file"]), cv2.IMREAD_UNCHANGED)
        if img.shape[2] == 3:
            img = cv2.cvtColor(img, cv2.COLOR_BGR2BGRA)
        a = img[..., 3].astype(np.float32) / 255.0
        self.pm = img[..., :3].astype(np.float32) * a[..., None]  # premultiplied colour
        self.alpha = a
        ys, xs = np.where(a > 0.003)
        W, H = canvas
        m = 40 if "pivot" in spec else 0  # room for the swing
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
            tip = spec.get("tip")
            self.tip_share = None
            if tip:
                v = np.clip((u - tip["from"]) / (1.0 - tip["from"]), 0.0, 1.0)
                self.tip_share = (v ** tip.get("curve", 1.5)).astype(np.float32)
            self.pivot = (px, py)

    def cut(self):
        x0, y0, x1, y1 = self.box
        return self.pm[y0:y1, x0:x1], self.alpha[y0:y1, x0:x1]

    def draw(self, angle, tip_angle=0.0):
        """This layer's premultiplied colour and alpha inside its box, bent by the given angles."""
        if not self.moves or (abs(angle) < 1e-4 and abs(tip_angle) < 1e-4):
            return self.cut()
        field = np.radians(angle) * self.share
        if self.tip_share is not None:
            field = field + np.radians(tip_angle) * self.tip_share
        a = -field  # inverse rotation: where each output pixel comes from
        c, s = np.cos(a), np.sin(a)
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
        lid = L.spec["id"]
        main, tip = angles.get(lid, (None, None))
        pm, al = L.draw(main[i] if main else 0.0, tip[i] if tip else 0.0)
        x0, y0, x1, y1 = L.box
        region = out[y0:y1, x0:x1]
        out[y0:y1, x0:x1] = pm + region * (1.0 - al[..., None])
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out")
    ap.add_argument("--preset", default=None)
    ap.add_argument("--bg", default="both", choices=["light", "dark", "grey", "both"])
    ap.add_argument("--seconds", type=float, default=10)
    ap.add_argument("--fps", type=int, default=30)
    ap.add_argument("--rest-check", action="store_true")
    args = ap.parse_args()

    rig = json.load(open(os.path.join(ROOT, "rig.json")))
    preset_name = args.preset or rig["presets"]["default"]
    preset = rig["presets"][preset_name]
    layers = [Layer(s, rig["canvas"]) for s in rig["layers"]]
    angles = {}
    for L in layers:
        if L.moves:
            tip = L.spec.get("tip")
            angles[L.spec["id"]] = (spring(L.spec["physics"], preset, args.seconds, args.fps),
                                    spring(tip, preset, args.seconds, args.fps) if tip else None)
    bgs = rig["backgrounds"]
    size = tuple(rig["canvas"])
    vx0, vy0, vx1, vy1 = rig["view"]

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
    W = vw * len(which)
    ff = subprocess.Popen(
        ["ffmpeg", "-loglevel", "error", "-y", "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", f"{W}x{vh}",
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
    print(f"wrote {args.out} ({preset_name}, {' | '.join(which)})")


if __name__ == "__main__":
    main()
