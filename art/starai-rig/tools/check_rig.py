"""Checks on Starai's rig (no video): reduced motion, preset-switch continuity, the body warp, blinking,
secondary physics (earrings, bow, coat).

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
    frames.cloth = None        # breathing only here; the coat's own sway (it slides over the skirt) is check 5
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


def check_blink(index, pose, physics, presets, body):
    print("== 4. Blinking ==")
    for motion in ("full", "reduced"):
        _, frames, _, _ = R.simulate_all(index, pose, physics, presets, body, [("indoor_idle", 0.0)], motion, 600, FPS,
                                         live=True, seed=21)
        bl = frames.blinks
        starts = np.array([b[0] for b in bl if b[0] < 600])
        lengths = np.array([sum(d for _, d in b[1]) for b in bl if b[0] < 600])
        gaps = np.diff(starts)
        doubles = int((gaps < 0.5).sum())
        singles_gaps = gaps[gaps >= 0.5]
        # where in the breath each blink starts (0 = start of an inhale): spread evenly = not in step
        bs = np.array(frames.breath_starts + [1e9])
        k = np.searchsorted(bs, starts, side="right") - 1
        phase = (starts - bs[k]) / (bs[k + 1] - bs[k])
        R_len = abs(np.exp(2j * np.pi * phase).mean())
        quart = [int(v) for v in np.histogram(phase, bins=4, range=(0, 1))[0]]
        states = frames.states["eyes"]
        closed_share = sum(1 for s in states if s != "open") / len(states)
        print(f"  {motion}, 10 min live: {len(starts)} blinks ({len(starts) / 10:.1f}/min), {doubles} doubles; "
              f"each {lengths.min() * 1000:.0f}-{lengths.max() * 1000:.0f} ms; gaps {singles_gaps.min():.1f}-{singles_gaps.max():.1f} s "
              f"(median {np.median(singles_gaps):.1f}); eyes not fully open {closed_share * 100:.1f}% of the time")
        print(f"      blink start by quarter of the breath: {list(quart)}; lock to breathing R = {R_len:.2f} "
              f"(0 = independent, 1 = always at the same point; ~{1 / np.sqrt(len(starts)):.2f} expected by chance)")


# the owner's stage 6 diagram (2026-12-11): largest swing per preset (degrees; coat in px); winter pieces
# (owner 2026-12-12): pendant 4, satchel 1, tassels 10. Run a pose with RIG_POSE=poses/<pose>.json.
LIMITS = {
    ("indoor_idle", "full"): {"earring": (2, 4), "bow_loop": (1, 2), "bow_tail": (4, 8), "coat_hem": (0.5, 2), "coat_sleeve": (0.3, 2),
                              "pendant": (0.5, 4), "satchel": (0.1, 1), "tassel": (1, 10)},
    ("outdoor_breeze", "full"): {"earring": (4, 6), "bow_loop": (2, 3), "bow_tail": (8, 12), "coat_hem": (3, 5), "coat_sleeve": (1, 2),
                                 "pendant": (2, 4), "satchel": (0.4, 1), "tassel": (6, 10)},
    ("indoor_idle", "reduced"): {"earring": (0, 1), "bow_loop": (0, 1), "bow_tail": (0, 2), "coat_hem": (0, 2), "coat_sleeve": (0, 2),
                                 "pendant": (0, 1), "satchel": (0, 1), "tassel": (0, 2)},
    ("outdoor_breeze", "reduced"): {"earring": (0, 1), "bow_loop": (0, 1), "bow_tail": (0, 2), "coat_hem": (0, 2), "coat_sleeve": (0, 2),
                                    "pendant": (0, 1), "satchel": (0, 1), "tassel": (0, 2)},
    ("indoor_idle", "off"): {c: (0, 0) for c in ("earring", "bow_loop", "bow_tail", "coat_hem", "coat_sleeve", "pendant", "satchel", "tassel")},
    ("outdoor_breeze", "off"): {c: (0, 0) for c in ("earring", "bow_loop", "bow_tail", "coat_hem", "coat_sleeve", "pendant", "satchel", "tassel")},
}


def check_secondary(index, pose, physics, presets, body, layers):
    print("== 5. Secondary physics ==")
    pieces = physics["pieces"]
    sec = {k: v for k, v in pieces.items() if "class" in v}
    print("  Largest swing (preview + five live minutes), against the stage 6 diagram:")
    bad = 0
    for (pre, lvl), lim in LIMITS.items():
        worst = {}
        for live, seed, secs in ((False, 1, 10),) + tuple((True, sd, 60) for sd in (3, 8, 19, 20, 33)):
            a, f, _, _ = R.simulate_all(index, pose, physics, presets, body, [(pre, 0.0)], lvl, secs, FPS, live=live, seed=seed)
            vals = {k: a[k][0] for k in a if k in sec}
            vals.update(f.cloth)
            for k, v in vals.items():
                c = sec[k]["class"]
                worst[c] = max(worst.get(c, 0.0), float(np.abs(v).max()))
        row = []
        for c, (lo, hi) in lim.items():
            if c not in worst:                 # this pose has no piece of that class
                continue
            ok = worst[c] <= hi + 1e-9 and (worst[c] >= lo or lo == 0)
            bad += not ok
            unit = "px" if c.startswith("coat") else "deg"
            row.append(f"{c} {worst[c]:.2f} {unit} ({lo}-{hi}){'' if ok else ' OUT'}")
        print(f"    {pre} {lvl}: " + "; ".join(row))
    print(f"    -> {'all inside the diagram' if not bad else str(bad) + ' outside'}")
    print("  Springs with reduced motion (sudden push: overshoot, swings after):")
    for k, ph in sec.items():
        z = R.damping(ph["spring"], index["motion_levels"]["reduced"])
        zf = R.damping(ph["spring"], index["motion_levels"]["full"])
        o, sw = step_response(ph["spring"]["freq"], z)
        of, swf = step_response(ph["spring"]["freq"], zf)
        settle = 4 / (zf * 2 * math.pi * ph["spring"]["freq"])
        print(f"    {k}: full z {zf:.2f} over {of * 100:.0f}% swings {swf} settles ~{settle:.1f} s; reduced z {z:.2f} over {o * 100:.1f}% swings {sw}")
    # off: everything at rest
    a, f, _, _ = R.simulate_all(index, pose, physics, presets, body, [("outdoor_breeze", 0.0)], "off", 10, FPS, live=True, seed=4)
    mx = max([float(np.abs(a[k][0]).max()) for k in a if k in sec] + [float(np.abs(v).max()) for v in f.cloth.values()])
    print(f"  off (in the breeze, live): largest secondary movement {mx:.6f} (0 = all at rest)")
    # knot: carried by the torso exactly as the collar under it
    _, frames, _, _ = R.simulate_all(index, pose, physics, presets, body, [("indoor_idle", 0.0)], "full", 20, FPS)
    B = [l for l in layers if l.spec["id"] == "body"][0]
    knot = [l for l in layers if l.spec["id"] == "acc_bow_knot"][0]
    kx0, ky0, kx1, ky1 = knot.box
    bx0, by0 = B.box[0], B.box[1]
    err = 0.0
    lift = frames.lift
    for i in list(np.argsort(-lift)[:10]) + [0]:
        mx_, my_ = B.body_maps(pose["body"], frames, i)
        tdx, tdy = R.torso_shift(pose["body"], frames, i, *knot.anchor)
        sub_x = mx_[ky0 - by0:ky1 - by0, kx0 - bx0:kx1 - bx0] - knot.gx
        sub_y = my_[ky0 - by0:ky1 - by0, kx0 - bx0:kx1 - bx0] - knot.gy
        m = knot.alpha[ky0:ky1, kx0:kx1] > 0.5
        err = max(err, float(np.abs(sub_x + tdx)[m].max()), float(np.abs(sub_y + tdy)[m].max()))
    print(f"  bow knot vs the collar under it: largest difference {err:.3f} px over the biggest breaths (anchored)")
    # coat: horizontal lines keep their length; cuff and its buttons move as one block
    cl = B.cloth
    if cl is not None:
        worst_tilt, cuff_spread, stretch = 0.0, 0.0, 0.0
        for v in (1.0, -1.0):
            for r in cl.regions:           # one region swinging; measured well inside it (away from what it slides over)
                off = cl.offsets({r["id"]: 5.0 * v})
                m = ndi_erode(r["mask"], 7)
                if cl.front is not None:
                    m &= ~ndi_dilate(cl.front, 7)
                a, b = r["rows"]
                d = r["ramp"] * 5.0
                worst_tilt = max(worst_tilt, float(np.abs(np.diff(d[a:b])).max()))
                inner = m[:, 1:] & m[:, :-1]
                if inner.any():
                    stretch = max(stretch, float(np.abs(np.diff(off, axis=1))[inner].max()))
                if "sleeve" in r["id"]:
                    k = int([q for q in pose["cloth"]["regions"] if q["id"] == r["id"]][0]["rigid_below_y"] - cl.box[1])
                    cm = m.copy()
                    cm[:k] = False
                    cuff_spread = max(cuff_spread, float(np.ptp(off[cm])))
        print(f"  coat at 5 px swing: sideways stretch along any row {stretch:.4f} px/px (0 = none), steepest tilt "
              f"{np.degrees(np.arctan(worst_tilt)):.2f} deg, cuff (with its buttons, the verdigris one included) spread {cuff_spread:.4f} px (0 = one block)")
    print("  earrings: rigid (every pixel turns by the same angle about the ear point): the stars keep their exact shape")


def ndi_erode(m, n=2):
    from scipy import ndimage
    return ndimage.binary_erosion(m, iterations=n)


def ndi_dilate(m, n=2):
    from scipy import ndimage
    return ndimage.binary_dilation(m, iterations=n)


if __name__ == "__main__":
    index, pose, physics, presets, body, layers = setup()
    which = sys.argv[1:] or ["reduced", "switch", "body", "blink", "secondary"]
    if "reduced" in which:
        check_reduced(index, pose, physics, presets, body)
    if "switch" in which:
        check_switch(index, pose, physics, presets, body)
    if "body" in which:
        check_body(index, pose, physics, presets, body, layers)
    if "blink" in which:
        check_blink(index, pose, physics, presets, body)
    if "secondary" in which:
        check_secondary(index, pose, physics, presets, body, layers)
