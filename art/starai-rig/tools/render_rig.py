"""Renders a preview video of Starai's rig (art/starai-rig/rig.json).

How a piece moves: each piece swings about its pivot by an angle from a damped spring that is
pushed by a shared breeze. It bends rather than turning stiffly: a point's share of the swing
grows with its distance from the pivot (0 at the root, full at "start + length"), so the root
stays attached and the tips move most. Because a rotation keeps distance from the pivot, each
output pixel maps back to exactly one source pixel, so the warp has no holes.

Usage (repo root):
  python3 art/starai-rig/tools/render_rig.py OUT.mp4 [--seconds 10] [--fps 30] [--rest-check]
"""
import argparse
import json
import math
import os
import subprocess

import cv2
import numpy as np

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")


def wind_signal(spec, t):
    v = sum(a * math.sin(2 * math.pi * f * t + ph) for a, f, ph in spec["waves"])
    w = spec.get("gust_width", 0.35)
    v += sum(s * math.exp(-((t - tg) / w) ** 2) for tg, s in spec.get("gusts", []))
    return v


def simulate(layer, wind, seconds, fps, substeps=8):
    """Angle (degrees) per frame from a damped spring driven by the breeze."""
    p = layer["physics"]
    omega = 2 * math.pi * p["freq"]
    zeta = p["damping"]
    dt = 1.0 / (fps * substeps)
    theta, vel = 0.0, 0.0
    out = []
    n = int(seconds * fps)
    for i in range(n * substeps):
        t = i * dt
        target = p["wind"] * wind_signal(wind, t - p.get("lag", 0.0))
        acc = omega * omega * (target - theta) - 2 * zeta * omega * vel
        vel += acc * dt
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
        a = img[..., 3:4].astype(np.float32) / 255.0
        self.pm = (img[..., :3].astype(np.float32) * a)  # premultiplied colour
        self.alpha = a[..., 0]
        self.moves = "pivot" in spec
        if self.moves:
            ys, xs = np.where(self.alpha > 0.01)
            m = 40  # room for the swing
            W, H = canvas
            self.box = (max(0, xs.min() - m), max(0, ys.min() - m), min(W, xs.max() + m + 1), min(H, ys.max() + m + 1))
            x0, y0, x1, y1 = self.box
            gy, gx = np.mgrid[y0:y1, x0:x1].astype(np.float32)
            px, py = spec["pivot"]
            self.dx, self.dy = gx - px, gy - py
            r = np.sqrt(self.dx ** 2 + self.dy ** 2)
            b = spec["bend"]
            u = np.clip((r - b["start"]) / b["length"], 0.0, 1.0)
            self.share = (u ** b.get("curve", 1.5)).astype(np.float32)
            self.pivot = (px, py)

    def draw(self, angle_deg):
        """This layer's premultiplied colour and alpha for one frame, as (box, pm, alpha)."""
        if not self.moves or abs(angle_deg) < 1e-4:
            return None
        a = -np.radians(angle_deg) * self.share  # inverse rotation: where each output pixel comes from
        c, s = np.cos(a), np.sin(a)
        px, py = self.pivot
        mx = (px + c * self.dx - s * self.dy).astype(np.float32)
        my = (py + s * self.dx + c * self.dy).astype(np.float32)
        pm = cv2.remap(self.pm, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        al = cv2.remap(self.alpha, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        return pm, al


def compose(layers, angles, frame_index):
    base = None
    for L in layers:
        if base is None:
            base = L.pm.copy()  # the body layer is opaque
            continue
        moved = L.draw(angles[L.spec["id"]][frame_index]) if L.moves else None
        if moved is None:
            pm, al, box = L.pm, L.alpha, (0, 0, base.shape[1], base.shape[0])
            x0, y0, x1, y1 = box
            pm, al = pm[y0:y1, x0:x1], al[y0:y1, x0:x1]
            if L.moves:
                x0, y0, x1, y1 = L.box
                pm, al = L.pm[y0:y1, x0:x1], L.alpha[y0:y1, x0:x1]
        else:
            pm, al = moved
            x0, y0, x1, y1 = L.box
        region = base[y0:y1, x0:x1]
        base[y0:y1, x0:x1] = pm + region * (1.0 - al[..., None])
    return base


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out")
    ap.add_argument("--seconds", type=float, default=10)
    ap.add_argument("--fps", type=int, default=30)
    ap.add_argument("--rest-check", action="store_true")
    ap.add_argument("--scale", type=float, default=1.0)
    args = ap.parse_args()

    rig = json.load(open(os.path.join(ROOT, "rig.json")))
    layers = [Layer(s, rig["canvas"]) for s in rig["layers"]]
    angles = {L.spec["id"]: (simulate(L.spec, rig["wind"], args.seconds, args.fps) if L.moves else None) for L in layers}
    vx0, vy0, vx1, vy1 = rig["view"]

    if args.rest_check:
        rest = {k: ([0.0] if v is not None else None) for k, v in angles.items()}
        img = compose(layers, rest, 0)
        master = cv2.imread(os.path.join(ROOT, "base", "base_painter_coat.png"))
        diff = np.abs(img - master.astype(np.float32)).max(-1)
        print(f"rest frame vs master: mean difference {diff.mean():.2f}, pixels off by >24: {(diff > 24).sum()}")
        for k, v in angles.items():
            if v is not None:
                print(f"{k}: swings between {min(v):+.2f} and {max(v):+.2f} degrees")

    W, H = int((vx1 - vx0) * args.scale) // 2 * 2, int((vy1 - vy0) * args.scale) // 2 * 2
    ff = subprocess.Popen(
        ["ffmpeg", "-loglevel", "error", "-y", "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", f"{W}x{H}",
         "-r", str(args.fps), "-i", "-", "-c:v", "libx264", "-preset", "veryfast", "-crf", "18",
         "-pix_fmt", "yuv420p", "-movflags", "+faststart", args.out],
        stdin=subprocess.PIPE)
    for i in range(int(args.seconds * args.fps)):
        frame = compose(layers, angles, i)[vy0:vy1, vx0:vx1]
        frame = np.clip(frame, 0, 255).astype(np.uint8)
        if args.scale != 1.0:
            frame = cv2.resize(frame, (W, H), interpolation=cv2.INTER_AREA)
        ff.stdin.write(frame[:H, :W].tobytes())
    ff.stdin.close()
    ff.wait()
    print(f"wrote {args.out}")


if __name__ == "__main__":
    main()
