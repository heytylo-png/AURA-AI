"""Lossless, deterministic visual QA for the cardigan face puppet (PR #168).

Run from any directory:
    python art/starai-rig/tools/puppet_visual_qa.py /tmp/cardigan-before
    python art/starai-rig/tools/puppet_visual_qa.py /tmp/cardigan-after --compare /tmp/cardigan-before

Uses the actual rig layer stack (including foreground hair). No asset edits, paid
jobs, or Android changes. PNGs are not video-compressed. Review the contact sheet
and individual frames; differences are diagnostic, not automatic proof of quality.
"""
import argparse
import json
from pathlib import Path

import cv2
import numpy as np

import puppet
import render_rig as rig

POSE = "puppet/cardigan_front_puppet.json"
CASES = [
    ("neutral", {}),
    ("gaze_left", {"gaze_x": -1.0}),
    ("gaze_right", {"gaze_x": 1.0}),
    ("gaze_up", {"gaze_y": -1.0}),
    ("gaze_down", {"gaze_y": 1.0}),
    ("brow_raise", {"brow_raise_r": 1.0, "brow_raise_l": 1.0}),
    ("skeptical_brow", {"brow_raise_r": 1.0, "brow_angle_l": -1.0}),
    ("brow_lower", {"brow_raise_r": -1.0, "brow_raise_l": -1.0}),
    ("half_blink", {"eye_open_r": 0.28, "eye_open_l": 0.28}),
    ("closed_blink", {"eye_open_r": 0.0, "eye_open_l": 0.0}),
    ("eye_smile", {"eye_smile_r": 1.0, "eye_smile_l": 1.0}),
    ("closed_eye_smile", {"eye_open_r": 0.0, "eye_open_l": 0.0,
                         "eye_smile_r": 1.0, "eye_smile_l": 1.0}),
    ("speech_oo", {"mouth_open": 0.45, "mouth_width": 0.58}),
    ("speech_wide", {"mouth_open": 0.95, "mouth_width": 1.02}),
    ("speech_gaze_brow", {"mouth_open": 0.55, "gaze_x": 1.0,
                          "brow_raise_r": 0.8}),
    ("speech_blink_smile", {"mouth_open": 0.55, "eye_open_r": 0.0,
                            "eye_open_l": 0.0, "eye_smile_r": 0.7,
                            "eye_smile_l": 0.7, "mouth_form": 0.6}),
]


def save_png(path, pixels):
    if not cv2.imwrite(str(path), pixels):
        raise OSError(f"Could not write {path}")


def as_bgr(pixels):
    if not np.isfinite(pixels).all():
        raise ValueError("Renderer produced NaN or infinity")
    return np.clip(np.rint(pixels), 0, 255).astype(np.uint8)


def difference(a, b):
    if a.shape != b.shape:
        raise ValueError(f"Incompatible comparison shapes: {a.shape}, {b.shape}")
    d = np.abs(a.astype(np.int16) - b.astype(np.int16)).max(axis=2)
    return {"mean_max_channel": float(d.mean()), "p99": float(np.percentile(d, 99)),
            "max": int(d.max()), "pixels_over_24": int((d > 24).sum()),
            "pixel_count": int(d.size)}, d


def driver_checks():
    # Verify the independent parameter drivers compose, not replace each other.
    track = [[0.0, {"eye_open_r": 0.8, "eye_open_l": 0.6,
                    "gaze_x": 0.7, "brow_raise_r": 0.5, "mouth_form": 0.4}]]
    frames = puppet.frame_params(track, 3, 30,
                                 ["open", "half", "closed"],
                                 ["wide", "wide", "wide"])
    for i, scale in enumerate([1.0, 0.28, 0.0]):
        p = frames[i]
        if not (np.isclose(p["eye_open_r"], 0.8 * scale)
                and np.isclose(p["eye_open_l"], 0.6 * scale)
                and np.isclose(p["gaze_x"], 0.7)
                and np.isclose(p["brow_raise_r"], 0.5)
                and np.isclose(p["mouth_form"], 0.4)
                and 0.0 < p["mouth_open"] <= 1.0):
            raise RuntimeError(f"Combined parameter driver check failed: {p}")
    return {"combined_blink_gaze_brow_speech": "pass"}


def sheet(images, labels, path):
    h, w = images[0].shape[:2]
    cols, label_h = 4, 28
    rows = (len(images) + cols - 1) // cols
    out = np.full((rows * (h + label_h), cols * w, 3), 245, np.uint8)
    for i, (img, label) in enumerate(zip(images, labels)):
        y, x = (i // cols) * (h + label_h), (i % cols) * w
        out[y:y+h, x:x+w] = img
        cv2.putText(out, label, (x + 5, y + h + 19),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.48, (30, 30, 30), 1, cv2.LINE_AA)
    save_png(path, out)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("out", type=Path)
    ap.add_argument("--compare", type=Path, help="Previous QA output directory")
    args = ap.parse_args()
    if args.compare and args.compare.resolve() == args.out.resolve():
        ap.error("Comparison directory must differ from output directory")
    if args.out.exists() and any(args.out.iterdir()):
        ap.error("Output directory must be empty (preserves previous baselines)")
    args.out.mkdir(parents=True, exist_ok=True)
    checks = driver_checks()
    index, pose, _, _, _ = rig.load_rig(POSE)
    # Include temples, forehead, chin and hair occlusion in the same native crop.
    view = (350, 150, 710, 445)
    layers = [rig.Layer(spec, pose["canvas"], view) for spec in pose["layers"]]
    rig.attach_levers(pose, layers)
    puppets = [layer for layer in layers if layer.puppet is not None]
    if len(puppets) != 1:
        raise RuntimeError(f"Expected one face puppet, got {len(puppets)}")
    parameters = [dict(puppet.DEFAULTS, **p) for _, p in CASES]
    puppets[0].track = parameters
    report = {"pose": POSE, "view": list(view), "driver_checks": checks,
              "cases": {}, "note": "Image differences do not determine visual approval."}
    baseline = None
    if args.compare:
        baseline = json.loads((args.compare / "report.json").read_text())
        if baseline["pose"] != POSE or baseline["view"] != list(view):
            raise ValueError("Baseline uses a different pose or crop")
        for (name, _), p in zip(CASES, parameters):
            if baseline["cases"][name]["parameters"] != p:
                raise ValueError(f"Baseline parameters differ for {name}")
    images = []
    names = []
    for i, (name, _) in enumerate(CASES):
        drawn = rig.render_layers(layers, {}, None, i, pose.get("body"))
        img = as_bgr(rig.composite(drawn, np.array(
            index["backgrounds"]["master_grey"][::-1], np.float32), view))
        save_png(args.out / f"{name}.png", img)
        record = {"parameters": parameters[i]}
        if baseline is not None:
            before = cv2.imread(str(args.compare / f"{name}.png"))
            if before is None:
                raise FileNotFoundError(args.compare / f"{name}.png")
            stats, d = difference(img, before)
            record["vs_baseline"] = stats
            save_png(args.out / f"{name}_diff.png",
                     np.clip(d * 4, 0, 255).astype(np.uint8))
        report["cases"][name] = record
        images.append(img)
        names.append(name)
    x0, y0, x1, y1 = view
    master = cv2.imread(str(Path(rig.ROOT) / pose["validation"]["master"]))
    if master is None:
        raise FileNotFoundError(pose["validation"]["master"])
    master = master[y0:y1, x0:x1]
    stats, d = difference(images[0], master)
    report["neutral_vs_master_crop"] = stats
    save_png(args.out / "approved_master_crop.png", master)
    save_png(args.out / "neutral_master_diff.png", np.clip(d * 4, 0, 255).astype(np.uint8))
    sheet(images, names, args.out / "contact_sheet.png")
    (args.out / "report.json").write_text(json.dumps(report, indent=2) + "\n")
    print(f"Wrote {len(images)} lossless QA frames and report to {args.out}")
    print("Neutral crop vs master:", stats)


if __name__ == "__main__":
    main()
