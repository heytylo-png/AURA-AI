"""Exports Starai's rig into the Android app (app/src/main/assets/rig/). Version 1.

One animation engine, one set of shared settings, independent artwork and configuration per outfit:

  rig/shared.json                 motion levels, presets (incl. their preview schedules and live settings), the
                                  springs of every piece (hair + secondary, by id, with classes), body motion,
                                  blinking, talking; plus what the engine needs precomputed: each slow sway's
                                  wave components (the renderer seeds them from a hash of the piece's name) and the
                                  preview breaths (for the parity tests)
  rig/outfits/<outfit>/pose.json  that outfit's layers in draw order: file, crop box on the 1024x1536 canvas,
                                  parent, pivot, bend, rigid, state, follows, hangs_from, and each swinging
                                  piece's lever (where its moving weight sits, measured from its pixels here, so
                                  the phone never has to); body regions; cloth regions
  rig/outfits/<outfit>/*.webp     each layer cropped to its pixels (lossless: every pixel exactly as approved)

Checks after writing (fails loudly): every exported layer, decoded and put back on the canvas, matches its
source (alpha exactly, colour within a small tolerance where visible), and the assembled rest pose of each
outfit from the exported files matches the one from the source files.

Also writes the parity traces for the app's unit tests (app/src/test/resources/rig/golden_<outfit>.json):
the Python renderer's preview motion (no randomness) for a few cases, per frame at 30 fps.

Run from the repo root:  python3 art/starai-rig/tools/export_app_rig.py
Check that the committed app assets are current (CI):  python3 art/starai-rig/tools/export_app_rig.py --check
"""
import argparse
import shutil
import tempfile
import zlib
import hashlib
import io
import json
import os
import random
import sys

import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render_rig as R  # noqa: E402

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
REPO = os.path.join(ROOT, "..", "..")
OUT = os.path.join(REPO, "app", "src", "main", "assets", "rig")
GOLDEN = os.path.join(REPO, "app", "src", "test", "resources", "rig")
OUTFITS = {"painter_coat": "poses/painter_coat_front.json", "cardigan": "poses/cardigan_front.json"}
WEBP_QUALITY = 92
KEEP = ("id", "parent", "pivot", "anchor", "bend", "tip_bend", "rigid", "state", "follows", "hangs_from",
        "hangs_from_pivot")
GOLDEN_SECONDS = 6
GOLDEN_FPS = 30


def drift_components(key, spec):
    """The same waves render_rig.Drift makes for this key (seeded by the key's hash)."""
    rng = random.Random(int(hashlib.sha256(key.encode()).hexdigest()[:8], 16))
    lo, hi = spec["speed_hz"]
    comps = [(rng.uniform(0.5, 1.0), rng.uniform(lo, hi), rng.uniform(0, 2 * np.pi)) for _ in range(spec["components"])]
    total = sum(a for a, _, _ in comps)
    return [[a / total, f, p] for a, f, p in comps]


def preview_breaths(spec, n=80):
    """The breaths render_rig.breath_curve draws in preview mode: [period, depth] each."""
    rng = random.Random(spec["preview_seed"])
    out = []
    for _ in range(n):
        P = spec["period_seconds"] * (1 + rng.uniform(-1, 1) * spec["period_variation"])
        D = 1 + rng.uniform(-1, 1) * spec["depth_variation"]
        out.append([P, D])
    return out


def crop_box(alpha):
    """The art's pixels plus one transparent pixel all round (so the GPU's edge sampling sees transparency,
    as cv2.remap's constant border does)."""
    ys, xs = np.nonzero(alpha > 0)
    if len(ys) == 0:
        return None
    H, W = alpha.shape
    return [max(0, int(xs.min()) - 1), max(0, int(ys.min()) - 1), min(W, int(xs.max()) + 2), min(H, int(ys.max()) + 2)]


def webp_bytes(rgba):
    buf = io.BytesIO()
    Image.fromarray(rgba, "RGBA").save(buf, "WEBP", lossless=True, quality=100, method=6, exact=True)
    return buf.getvalue()


def export_outfit(outfit, pose_file, index, physics, keys):
    pose = R.load_json(R.RIG, pose_file)
    W, H = pose["canvas"]
    full = (0, 0, W, H)
    out_dir = os.path.join(OUT, "outfits", outfit)
    os.makedirs(out_dir, exist_ok=True)
    for f in os.listdir(out_dir):
        os.remove(os.path.join(out_dir, f))
    layers = [R.Layer(s, pose["canvas"], full) for s in pose["layers"]]
    R.attach_levers(pose, layers)
    exported, total, worst = [], 0, 0.0
    for spec, L in zip(pose["layers"], layers):
        if "tone" in spec:          # talking shapes with an expression's curl: the app draws expressions in stage 2b
            continue
        src = np.array(Image.open(os.path.join(ROOT, spec["file"])).convert("RGBA"))
        box = crop_box(src[..., 3])
        if box is None:
            continue
        x0, y0, x1, y1 = box
        data = webp_bytes(np.ascontiguousarray(src[y0:y1, x0:x1]))
        name = f"{spec['id']}.webp"
        with open(os.path.join(out_dir, name), "wb") as f:
            f.write(data)
        total += len(data)
        # round trip: alpha exact, colour close where it shows
        back = np.array(Image.open(io.BytesIO(data)).convert("RGBA")).astype(int)
        a_src = src[y0:y1, x0:x1, 3].astype(int)
        if np.abs(back[..., 3] - a_src).max() > 0:
            sys.exit(f"export: {outfit}/{name}: alpha changed")
        vis = a_src > 64
        if vis.any():
            err = np.abs(back[..., :3] - src[y0:y1, x0:x1, :3].astype(int)).max(-1)[vis]
            worst = max(worst, float(np.percentile(err, 99)))
        e = {k: spec[k] for k in KEEP if k in spec}
        e["file"] = name
        e["box"] = box
        e["margin"] = 40 if "pivot" in spec else 8      # how far the drawn art may move beyond its box (render_rig.Layer)
        if "pivot" in spec and "follows" not in spec and spec.get("_lever") is not None:
            e["lever"] = [round(v, 3) for v in spec["_lever"]]
            if spec.get("_tip_lever") is not None:
                e["tip_lever"] = [round(v, 3) for v in spec["_tip_lever"]]
            keys.add(f"{spec['id']}:main")
            if "tip_bend" in spec:
                keys.add(f"{spec['id']}:tip")
        exported.append(e)
    for r in pose.get("cloth", {}).get("regions", []):
        keys.add(f"{r['id']}:main")
    cloth = export_cloth(pose, layers, out_dir)
    out_pose = {
        "about": f"{outfit}: exported from art/starai-rig/rig/{pose_file} by tools/export_app_rig.py. Layers in draw order; boxes on the {W}x{H} canvas.",
        "outfit": outfit, "canvas": [W, H], "layers": exported, "body": pose.get("body"),
        "cloth": cloth,
    }
    with open(os.path.join(out_dir, "pose.json"), "w") as f:
        json.dump(out_pose, f, indent=1)
        f.write("\n")
    if worst > 0:
        sys.exit(f"export: {outfit}: colour off by {worst:.1f} (99th percentile) on some layer")
    print(f"{outfit}: {len(exported)} layers, {total / 1e6:.2f} MB of WebP; worst colour error (99th pct, visible) {worst:.1f}")
    rest_check(outfit, pose, out_dir, exported)
    return pose


def export_cloth(pose, layers, out_dir):
    """The coat's cloth regions as two data textures, raw RGBA rows compressed with zlib (no image decoder
    between here and the GPU: Android's PNG decoding changed these bytes on the emulator):
    cloth_masks.z: red = bit i set where region i is, bit 7 where 'front' (her hands) is;
    cloth_runs.z: region i's rows stacked (height = regions x box height): how many region pixels lie to the
    left (red + low 4 bits of blue x 256) and to the right (green + high 4 bits of blue x 256) of each pixel,
    itself included: render_rig.Cloth's left/right. The box is the body layer's box clipped to the cloth box,
    as render_rig.attach_levers makes it."""
    cl = pose.get("cloth")
    body = next((L for L in layers if L.spec["id"] == "body"), None)
    if not cl or body is None or body.cloth is None:
        return None
    c = body.cloth
    x0, y0, x1, y1 = c.box
    H, W = y1 - y0, x1 - x0
    if len(c.regions) > 7 or W > 4095:
        sys.exit("export: cloth needs at most 7 regions and a box under 4096 px wide")
    bits = np.zeros((H, W), np.uint8)
    for i, r in enumerate(c.regions):
        bits |= (r["mask"].astype(np.uint8) << i)
    if c.front is not None:
        bits |= (c.front.astype(np.uint8) << 7)
    masks = np.zeros((H, W, 4), np.uint8)
    masks[..., 0] = bits
    masks[..., 3] = 255
    with open(os.path.join(out_dir, "cloth_masks.z"), "wb") as f:
        f.write(zlib.compress(np.ascontiguousarray(masks).tobytes(), 9))
    runs = np.zeros((H * len(c.regions), W, 4), np.uint8)
    for i, r in enumerate(c.regions):
        left, right = r["left"], r["right"]
        sl = runs[i * H:(i + 1) * H]
        sl[..., 0] = left & 255
        sl[..., 1] = right & 255
        sl[..., 2] = ((left >> 8) & 15) | (((right >> 8) & 15) << 4)
        sl[..., 3] = 255
    with open(os.path.join(out_dir, "cloth_runs.z"), "wb") as f:
        f.write(zlib.compress(np.ascontiguousarray(runs).tobytes(), 9))
    regions = []
    for spec, r in zip(cl["regions"], c.regions):
        e = {k: spec[k] for k in ("id", "from_y", "to_y", "sign") if k in spec}
        e["soft_start"] = spec.get("soft_start", 0.15)
        if "rigid_below_y" in spec:
            k = int(spec["rigid_below_y"] - y0)
            if 0 <= k < H:
                e["rigid_row"] = y0 + k        # rows below take this row's ramp (render_rig.Cloth)
        regions.append(e)
    return {"box": [int(x0), int(y0), int(x1), int(y1)], "masks": "cloth_masks.z", "runs": "cloth_runs.z",
            "front": c.front is not None, "regions": regions}


def rest_check(outfit, pose, out_dir, exported):
    """The assembled rest pose from the exported files vs from the source files."""
    W, H = pose["canvas"]

    def assemble(get):
        acc = np.zeros((H, W, 3), np.float32)
        al = np.zeros((H, W), np.float32)
        for spec in pose["layers"]:
            if "state" in spec:
                continue
            img = get(spec)
            if img is None:
                continue
            a = img[..., 3:4] / 255.0
            acc = img[..., :3] * a + acc * (1 - a)
            al = a[..., 0] + al * (1 - a[..., 0])
        return acc, al

    def src(spec):
        return np.array(Image.open(os.path.join(ROOT, spec["file"])).convert("RGBA")).astype(np.float32)

    by = {e["id"]: e for e in exported}

    def exp(spec):
        e = by.get(spec["id"])
        if e is None:
            return None
        x0, y0, x1, y1 = e["box"]
        img = np.zeros((H, W, 4), np.float32)
        img[y0:y1, x0:x1] = np.array(Image.open(os.path.join(out_dir, e["file"])).convert("RGBA")).astype(np.float32)
        return img

    a_rgb, a_al = assemble(src)
    b_rgb, b_al = assemble(exp)
    d = np.abs(a_rgb - b_rgb).max(-1)
    print(f"{outfit}: rest pose from the exported files vs the source: mean {d.mean():.3f}, "
          f"alpha max {np.abs(a_al - b_al).max():.4f}")
    if d.mean() > 0.6 or np.abs(a_al - b_al).max() > 0.002:
        sys.exit(f"export: {outfit}: exported rest pose differs from the source")


def golden(outfit, pose_file, index, physics, presets, body):
    """Preview-mode motion from the Python renderer, for the app's parity tests."""
    pose = R.load_json(R.RIG, pose_file)
    full = (0, 0) + tuple(pose["canvas"])
    layers = [R.Layer(s, pose["canvas"], full) for s in pose["layers"]]
    R.attach_levers(pose, layers)
    cases = {
        "indoor_full": ([("indoor_idle", 0.0)], "full"),
        "breeze_full": ([("outdoor_breeze", 0.0)], "full"),
        "switch_full": ([("indoor_idle", 0.0), ("outdoor_breeze", 2.0)], "full"),
        "breeze_reduced": ([("outdoor_breeze", 0.0)], "reduced"),
    }
    out = {"fps": GOLDEN_FPS, "seconds": GOLDEN_SECONDS, "substeps": R.SUBSTEPS, "cases": {}}
    for name, (timeline, level) in cases.items():
        angles, frames, _, _ = R.simulate_all(index, pose, physics, presets, body, timeline, level, GOLDEN_SECONDS,
                                              GOLDEN_FPS, live=False, seed=1)
        c = {"timeline": [[n, t] for n, t in timeline], "level": level, "pieces": {}}
        for k, (m, t) in angles.items():
            c["pieces"][k] = {"main": [round(float(v), 5) for v in m]}
            if t is not None:
                c["pieces"][k]["tip"] = [round(float(v), 5) for v in t]
        if frames is not None:
            if frames.cloth:
                for k, v in frames.cloth.items():
                    c["pieces"][k] = {"main": [round(float(x), 5) for x in v]}
            c["body"] = {"lift": [round(float(v), 5) for v in frames.lift], "extra": [round(float(v), 5) for v in frames.extra],
                         "roll": [round(float(v), 7) for v in frames.roll],
                         "head_x": [round(float(frames.head_at(i)[0]), 5) for i in range(len(frames.lift))],
                         "head_y": [round(float(frames.head_at(i)[1]), 5) for i in range(len(frames.lift))],
                         "head_roll": [round(float(frames.head_at(i)[2]), 7) for i in range(len(frames.lift))]}
        out["cases"][name] = c
    os.makedirs(GOLDEN, exist_ok=True)
    with open(os.path.join(GOLDEN, f"golden_{outfit}.json"), "w") as f:
        json.dump(out, f, separators=(",", ":"))
    print(f"{outfit}: golden traces written ({len(cases)} cases)")


VIEW_MARGIN = 24


def frame_and_rest(outfits):
    """One frame for every outfit (so switching outfit never resizes her): the union of their layers' boxes
    plus room to move, and each outfit's assembled rest pose cut to it (rest.webp: shown until the GPU's
    first frame, and wherever the rig can't run; it fades out under the first frame)."""
    boxes = []
    for outfit in outfits:
        p = json.load(open(os.path.join(OUT, "outfits", outfit, "pose.json")))
        W, H = p["canvas"]
        boxes += [l["box"] for l in p["layers"] if "state" not in l]
    view = [max(0, min(b[0] for b in boxes) - VIEW_MARGIN), max(0, min(b[1] for b in boxes) - VIEW_MARGIN),
            min(W, max(b[2] for b in boxes) + VIEW_MARGIN), min(H, max(b[3] for b in boxes) + VIEW_MARGIN)]
    for outfit in outfits:
        d = os.path.join(OUT, "outfits", outfit)
        p = json.load(open(os.path.join(d, "pose.json")))
        acc = np.zeros((H, W, 4), np.float32)
        for l in p["layers"]:
            if "state" in l:
                continue
            x0, y0, x1, y1 = l["box"]
            im = np.array(Image.open(os.path.join(d, l["file"])).convert("RGBA")).astype(np.float32) / 255.0
            a = im[..., 3:4]
            sl = acc[y0:y1, x0:x1]
            sl[..., :3] = im[..., :3] * a + sl[..., :3] * (1 - a)
            sl[..., 3:] = a + sl[..., 3:] * (1 - a)
        x0, y0, x1, y1 = view
        cut = acc[y0:y1, x0:x1]
        rgb = np.where(cut[..., 3:] > 0, cut[..., :3] / np.maximum(cut[..., 3:], 1e-6), 0)
        out = np.dstack([np.clip(np.rint(rgb * 255), 0, 255), np.clip(np.rint(cut[..., 3:] * 255), 0, 255)]).astype(np.uint8)
        buf = io.BytesIO()     # a placeholder for a moment: lossy colour (mean ~3/255 off), exact alpha
        Image.fromarray(out, "RGBA").save(buf, "WEBP", quality=92, alpha_quality=100, method=6)
        data = buf.getvalue()
        with open(os.path.join(d, "rest.webp"), "wb") as f:
            f.write(data)
        print(f"{outfit}: rest.webp {len(data) / 1e3:.0f} kB")
    return view


def main():
    global OUT, GOLDEN
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="export to a scratch folder and compare with the committed assets")
    args = ap.parse_args()
    if args.check:
        committed = (OUT, GOLDEN)
        tmp = tempfile.mkdtemp()
        OUT, GOLDEN = os.path.join(tmp, "rig"), os.path.join(tmp, "golden")
        try:
            export()
            compare(OUT, committed[0])
            compare(GOLDEN, committed[1])
        finally:
            shutil.rmtree(tmp)
        print("app rig assets are current")
        return
    export()


def same_json(a, b, path=""):
    if isinstance(a, dict) and isinstance(b, dict):
        if set(a) != set(b):
            return f"{path}: keys differ ({sorted(set(a) ^ set(b))[:5]})"
        for k in a:
            r = same_json(a[k], b[k], f"{path}.{k}")
            if r:
                return r
        return None
    if isinstance(a, list) and isinstance(b, list):
        if len(a) != len(b):
            return f"{path}: lengths differ"
        for i, (x, y) in enumerate(zip(a, b)):
            r = same_json(x, y, f"{path}[{i}]")
            if r:
                return r
        return None
    if isinstance(a, (int, float)) and isinstance(b, (int, float)) and not isinstance(a, bool):
        return None if abs(a - b) <= 2e-4 * max(1.0, abs(a)) else f"{path}: {a} vs {b}"
    return None if a == b else f"{path}: {a!r} vs {b!r}"


def compare(fresh, committed):
    """Same files; JSON equal (numbers to 2e-4); images equal pixel for pixel (rest.webp, lossy, to a mean of 1/255)."""
    names = sorted(os.path.relpath(os.path.join(d, f), fresh) for d, _, fs in os.walk(fresh) for f in fs)
    have = sorted(os.path.relpath(os.path.join(d, f), committed) for d, _, fs in os.walk(committed) for f in fs)
    if names != have:
        sys.exit(f"export --check: files differ: {sorted(set(names) ^ set(have))[:10]} (run tools/export_app_rig.py)")
    for n in names:
        a, b = os.path.join(fresh, n), os.path.join(committed, n)
        if n.endswith(".json"):
            r = same_json(json.load(open(a)), json.load(open(b)))
            if r:
                sys.exit(f"export --check: {n} is out of date ({r}); run tools/export_app_rig.py")
        elif n.endswith(".z"):
            if zlib.decompress(open(a, "rb").read()) != zlib.decompress(open(b, "rb").read()):
                sys.exit(f"export --check: {n} differs from the art; run tools/export_app_rig.py")
        else:
            x = np.array(Image.open(a).convert("RGBA")).astype(int)
            y = np.array(Image.open(b).convert("RGBA")).astype(int)
            if x.shape != y.shape:
                sys.exit(f"export --check: {n} changed size; run tools/export_app_rig.py")
            d = np.abs(x - y)
            if (n.endswith("rest.webp") and d.mean() > 1.0) or (not n.endswith("rest.webp") and d.max() > 0):
                sys.exit(f"export --check: {n} differs from the art (max {d.max()}); run tools/export_app_rig.py")


def export():
    index, _, physics, presets, body = R.load_rig()
    keys = set()
    for outfit, pf in OUTFITS.items():
        export_outfit(outfit, pf, index, physics, keys)
    view = frame_and_rest(OUTFITS)
    keys.add("body:sway")
    drifts = {}
    for k in sorted(keys):
        spec = body["sway"] if k == "body:sway" else presets["indoor_idle"]["driver"]["drift"]
        drifts[k] = drift_components(k, spec)
    shared = {
        "about": "Shared by every outfit: exported from art/starai-rig/rig by tools/export_app_rig.py. The app's engine (com.example.rig) reads this and one outfit's pose.json.",
        "outfits": list(OUTFITS),
        "view": view,
        "substeps_per_30fps_frame": R.SUBSTEPS, "substep_seconds": 1.0 / (30 * R.SUBSTEPS),
        "motion_levels": {k: v for k, v in index["motion_levels"].items() if k != "about"},
        "transition_seconds": index["transition_seconds"], "default_preset": index["default_preset"],
        "presets": presets, "pieces": physics["pieces"],
        "body_coupling_gain": physics.get("body_coupling", {}).get("gain", 0.0),
        "secondary_coupling_gain": physics.get("secondary_coupling", {}).get("gain", physics.get("body_coupling", {}).get("gain", 0.0)),
        "body": {k: v for k, v in body.items() if k not in ("blink", "talk")},
        "blink": body.get("blink"), "talk": body.get("talk"),
        "drifts": drifts, "preview_breaths": preview_breaths(body["breathing"]),
    }
    with open(os.path.join(OUT, "shared.json"), "w") as f:
        json.dump(shared, f, indent=1)
        f.write("\n")
    print(f"shared.json: {len(drifts)} sway keys")
    for outfit, pf in OUTFITS.items():
        golden(outfit, pf, index, physics, presets, body)
    total = sum(os.path.getsize(os.path.join(dp, f)) for dp, _, fs in os.walk(OUT) for f in fs)
    print(f"app assets: {total / 1e6:.2f} MB")


if __name__ == "__main__":
    main()
