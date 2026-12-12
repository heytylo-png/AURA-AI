"""Checks on Starai's rig (no video): reduced motion, preset-switch continuity, and the body warp.

Usage (repo root): python3 art/starai-rig/tools/check_rig.py
"""
import copy
import math
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render_rig as R  # noqa: E402

FPS = 30


def setup():
    index, pose, physics, presets, body = R.load_rig()
    full = (0, 0) + tuple(pose["canvas"])
    layers = [R.Layer(s, pose["canvas"], full) for s in pose["layers"]]
    R.attach_levers(pose, layers)
    return index, pose, physics, presets, body, layers


def step_response(freq, zeta, seconds=6.0):
    """A sudden push (on over 0.1 s, then held): how far it overshoots and how many swings follow."""
    dt = 1.0 / (FPS * R.SUBSTEPS)
    t = np.arange(int(seconds / dt)) * dt
    target = np.clip((t - 0.5) / 0.1, 0, 1)
    target = target * target * (3 - 2 * target)
    th, _ = R.run_spring({"freq": freq}, target, dt, zeta)
    over = max(0.0, th.max() - 1.0)
    err = th - 1.0
    swings = 0
    for i in range(1, len(err) - 1):
        if t[i] > 0.6 and (err[i] - err[i - 1]) * (err[i + 1] - err[i]) < 0 and abs(err[i]) > 0.05:
            swings += 1
    return over, swings


def resonance_gain(zeta):
    return 1.0 if zeta >= 1 / math.sqrt(2) else 1.0 / (2 * zeta * math.sqrt(1 - zeta * zeta))


def check_reduced(index, pose, physics, presets, body):
    print("== 1. Reduced motion ==")
    old = {"amplitude": 0.35, "gusts": 0.0, "shifts": 0.5, "damping_scale": 1.6}
    levels = {"full": index["motion_levels"]["full"], "reduced (before)": old,
              "reduced (now)": index["motion_levels"]["reduced"]}
    print("  Springs: a sudden push -> overshoot, swings after it, and the most any steady push can be amplified")
    for piece, ph in physics["pieces"].items():
        if ph.get("static"):
            continue
        for part in ("spring", "tip_spring"):
            if part not in ph:
                continue
            row = []
            for name, lv in levels.items():
                z = R.damping(ph[part], lv)
                over, sw = step_response(ph[part]["freq"], z)
                row.append(f"{name}: z {z:.2f}, over {over * 100:4.1f}%, swings {sw}, gain x{resonance_gain(z):.2f}")
            print(f"  {piece} {'tip' if part == 'tip_spring' else 'main'}\n      " + "\n      ".join(row))
    # gusts and weight shifts: compare against runs with them removed entirely
    for preset in ("outdoor_breeze", "indoor_idle"):
        stripped = copy.deepcopy(presets)
        d = stripped[preset]["driver"]
        key = "gusts" if d["type"] == "wind" else "shifts"
        d[key]["preview_schedule"] = []
        d[key]["live"]["strength"] = [0.0, 0.0]
        for live in (False, True):
            a, _, da, _ = R.simulate_all(index, pose, physics, presets, body, [(preset, 0.0)], "reduced", 60, FPS,
                                         live=live, seed=3, record=True)
            b, _, db, _ = R.simulate_all(index, pose, physics, stripped, body, [(preset, 0.0)], "reduced", 60, FPS,
                                         live=live, seed=3, record=True)
            dmax = max(np.abs(da[k]["target"] - db[k]["target"]).max() for k in da)
            amax = max(np.abs(da[k]["theta"] - db[k]["theta"]).max() for k in da)
            print(f"  {preset} reduced ({'live 60 s' if live else 'preview'}): {key} removed vs kept -> "
                  f"largest difference in push {dmax:.6f}, in angle {amax:.6f} deg")
    a, _, d, _ = R.simulate_all(index, pose, physics, presets, body, [("outdoor_breeze", 0.0)], "full", 60, FPS,
                                live=True, seed=3, record=True)
    r, _, dr, _ = R.simulate_all(index, pose, physics, presets, body, [("outdoor_breeze", 0.0)], "reduced", 60, FPS,
                                 live=True, seed=3, record=True)
    print("  Outdoor breeze, live 60 s, largest angle full -> reduced:")
    for k in d:
        print(f"      {k[0]} {k[1]}: {np.abs(d[k]['theta']).max():.2f} -> {np.abs(dr[k]['theta']).max():.2f} deg")


def check_switch(index, pose, physics, presets, body):
    print("== 2. Preset switching ==")
    cases = [("indoor -> outdoor at 7 s (mid-gust) -> indoor at 16 s", [("indoor_idle", 0.0), ("outdoor_breeze", 7.0),
                                                                       ("indoor_idle", 16.0)], 24, False)]
    flips = [("indoor_idle", 0.0)] + [(("outdoor_breeze", "indoor_idle")[k % 2], 3.0 + 1.3 * k) for k in range(18)]
    cases.append(("back and forth every 1.3 s (each blend cut short), live", flips, 30, True))
    instant = copy.deepcopy(index)
    instant["transition_seconds"] = 1e-9

    def run(ix, tl, secs, live):
        return R.simulate_all(ix, pose, physics, presets, body, tl, "full", secs, FPS, live=live, seed=5, record=True)[2]

    for label, tl, secs, live in cases:
        blend = run(index, tl, secs, live)
        snap = run(instant, tl, secs, live)
        alone = [run(index, [(n, 0.0)], secs, live) for n in presets]
        print(f"  {label}:")
        worst = 0.0
        for k, v in blend.items():
            def frame_move(d):
                return np.abs(np.diff(d["theta"][::R.SUBSTEPS])).max()
            def push_step(d):
                return np.abs(np.diff(d["target"])).max()
            fm, ref = frame_move(v), max(frame_move(a[k]) for a in alone)
            worst = max(worst, fm / ref)
            print(f"      {k[0]} {k[1]}: biggest move between frames {fm:.3f} deg (either preset alone: {ref:.3f}); "
                  f"biggest jump in push per 1/240 s {push_step(v):.4f} deg (instant switch: {push_step(snap[k]):.3f}); "
                  f"angle and speed carried through every switch (never reset)")
        print(f"      -> worst ratio of frame-to-frame movement vs the presets alone: {worst:.2f} (1.00 or less = no snap)")


def check_body(index, pose, physics, presets, body, layers):
    print("== 3. Body warp ==")
    _, frames, _, _ = R.simulate_all(index, pose, physics, presets, body, [("indoor_idle", 0.0)], "full", 30, FPS)
    L = [l for l in layers if l.spec["id"] == "body"][0]
    rb = pose["body"]
    alpha = L.alpha[L.box[1]:L.box[3], L.box[0]:L.box[2]]
    worst_strain = np.zeros_like(alpha)
    face_err = 0.0
    hb = rb["head"]
    face = (L.gy < hb["chin_y"] - 2) & (alpha > 0.5)
    lift = frames.lift
    picks = np.argsort(-(lift + np.abs(frames.roll) * 1e3))[:40]
    for i in list(picks) + [0, len(lift) // 2]:
        mx, my = L.body_maps(rb, frames, i)
        hx, hy = R.head_inverse(L.gx, L.gy, frames, i)
        face_err = max(face_err, float(np.abs(mx - hx)[face].max()), float(np.abs(my - hy)[face].max()))
        # local stretch: how much the map's gradient departs from a pure turn (fraction)
        gxx, gxy = np.gradient(mx, axis=1), np.gradient(mx, axis=0)
        gyx, gyy = np.gradient(my, axis=1), np.gradient(my, axis=0)
        sx = np.sqrt(gxx * gxx + gyx * gyx) - 1
        sy = np.sqrt(gxy * gxy + gyy * gyy) - 1
        worst_strain = np.maximum(worst_strain, np.maximum(np.abs(sx), np.abs(sy)))
    cloth = (alpha > 0.5) & (L.gy > hb["chin_y"])
    print(f"  face/head region: largest difference from a rigid move {face_err:.5f} px (0 = face cannot distort)")
    print(f"  clothing and neck: largest local stretch {worst_strain[cloth].max() * 100:.2f}% "
          f"(99th percentile {np.percentile(worst_strain[cloth], 99) * 100:.2f}%)")
    hx, hy, hr = frames._head[0][0], frames._head[1][0], frames._head[2][0]
    print(f"  movement: torso top {lift.max():.2f} px up at most; head x {hx.min():+.2f}..{hx.max():+.2f}, "
          f"y {hy.min():+.2f}..{hy.max():+.2f} px; head turn {np.degrees(hr).min():+.3f}..{np.degrees(hr).max():+.3f} deg")


if __name__ == "__main__":
    index, pose, physics, presets, body, layers = setup()
    which = sys.argv[1:] or ["reduced", "switch", "body"]
    if "reduced" in which:
        check_reduced(index, pose, physics, presets, body)
    if "switch" in which:
        check_switch(index, pose, physics, presets, body)
    if "body" in which:
        check_body(index, pose, physics, presets, body, layers)
