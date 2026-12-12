"""Renders preview videos of Starai's rig. Version 5.

The rig lives in separate files under art/starai-rig/rig/ (see index.json):
  poses/*.json     the art, draw order, attachments, pivots and bend shapes of one pose, and which
                   parts of the body art are head, torso and shoulders
  physics/*.json   each hair piece's own spring (same in every preset and pose), and how strongly the
                   hair feels the head moving
  presets/*.json   what pushes the hair (indoor idle, outdoor breeze), per piece gain and delay
  body/*.json      breathing and torso sway, and the soft spring the head rides on
  face/blink.json  when she blinks and how each blink goes (eye states drawn under the hair)

How the body moves: breathing lifts the torso a little (fading out to nothing at the waist) and the
shoulders a touch more; a very slow lean sways it from the hips. The head (face, crown, hair pieces,
earrings) is one rigid piece riding on the torso through a soft spring, so the face never distorts.

How a hair piece moves: it swings about its pivot (relative to the head) by an angle from its damped
spring, pushed by the active preset and by the head's own movement (the strand's weight lags when
its root moves). It bends rather than turning stiffly: a point's share of the swing grows with its
distance from the pivot, and a piece may also have a quicker "tip" spring for the outer part. A
rotation keeps the distance from the pivot, so each output pixel maps back to exactly one source
pixel: the warp leaves no holes.

Blinking: the open eyes are in the body art; half-closed and closed are patches drawn over them, under
the hair, while a blink is under way. Blinks come at irregular times on their own clock (independent of
breathing), each about 0.15-0.2 s, now and then doubled.

Switching presets blends what pushes the hair over index.json's transition_seconds; the springs keep
running, so nothing snaps or resets. Motion levels (full, reduced, off) scale it all.

Usage (repo root):
  python3 art/starai-rig/tools/render_rig.py OUT.mp4
      [--timeline indoor_idle@0,outdoor_breeze@8]   preset changes (name@seconds); default: the default preset
      [--motion full|reduced|off] [--live --seed N]  live = random gusts/shifts/breaths as the app would make them
      [--no-body]                                    hair only, body still, no blinking (the approved hair motion)
      [--view head|upper|full|face] [--bg light|dark|grey|both] [--seconds 10] [--fps 30] [--rest-check]
      [--blink-at 0.35,6.89]                         blinks at these times instead of the random schedule
      [--say "I'm fine. Your move." --say-at 1.0]    she speaks a line (mouth by syllable; blinks wait)
      [--mouth-track track.json]                     drive the mouth from [[seconds, state], ...]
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
SUBSTEPS = 8


def load_json(*parts):
    return json.load(open(os.path.join(*parts)))


def load_rig():
    index = load_json(RIG, "index.json")
    pose = load_json(RIG, index["pose"])
    physics = load_json(RIG, index["physics"])
    presets = {name: load_json(RIG, path) for name, path in index["presets"].items()}
    body = load_json(RIG, index["body"]) if "body" in index else None
    if body is not None and "face" in index:
        body = dict(body, blink=load_json(RIG, index["face"]))
    if body is not None and "talk" in index:
        body = dict(body, talk=load_json(RIG, index["talk"]))
    return index, pose, physics, presets, body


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
    """A slow sway: a few out-of-step waves, seeded by its key, averaging to zero."""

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
    """How much each preset pushes at time t: smooth blends at each change. Every blend factor is a
    continuous function of time, so a switch that interrupts an unfinished blend also starts from
    where things are."""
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


def schedules_for(presets, seconds, live, rng):
    out = {}
    for name, p in presets.items():
        d = p["driver"]
        key = "gusts" if d["type"] == "wind" else "shifts"
        spec = d[key]
        out[name] = {key: live_schedule(spec["live"], seconds, rng) if live else spec["preview_schedule"]}
    return out


def preset_target(presets, piece, part, level, schedules, timeline, transition, times):
    pushes = {n: Push(p, piece, part, level, schedules[n]) for n, p in presets.items()}
    names = list(pushes)
    out = np.empty(len(times))
    for i, t in enumerate(times):
        if len(timeline) == 1:
            out[i] = pushes[timeline[0][0]](t)
        else:
            w = weights(timeline, names, t, transition)
            out[i] = sum(w[n] * pushes[n](t) for n in names if w[n] > 0)
    return out


def damping(spring, level):
    return max(spring["damping"] * level.get("damping_scale", 1.0), level.get("min_damping", 0.0))


def run_spring(spring, target, dt, zeta, forcing=None):
    """Damped spring (degrees) following target, plus an optional extra push (degrees/s^2).
    Returns angle and speed at every substep; the state is never reset."""
    omega = 2 * math.pi * spring["freq"]
    theta = vel = 0.0
    th = np.empty(len(target))
    ve = np.empty(len(target))
    for i in range(len(target)):
        acc = omega * omega * (target[i] - theta) - 2 * zeta * omega * vel
        if forcing is not None:
            acc += forcing[i]
        vel += acc * dt
        theta += vel * dt
        th[i] = theta
        ve[i] = vel
    return th, ve


# ---------- the body ----------

def smoothstep(e0, e1, x):
    k = np.clip((x - e0) / (e1 - e0), 0.0, 1.0)
    return k * k * (3 - 2 * k)


def breath_curve(spec, times, rng):
    """0 = breathed out, about 1 = breathed in. Inhale, slower exhale, short rest; each breath varies."""
    b = np.zeros(len(times))
    t0 = 0.0
    starts = []
    while t0 < times[-1] + 1e-9:
        starts.append(t0)
        P = spec["period_seconds"] * (1 + rng.uniform(-1, 1) * spec["period_variation"])
        D = 1 + rng.uniform(-1, 1) * spec["depth_variation"]
        ti = P * spec["inhale_share"]
        te = P * (1 - spec["inhale_share"] - spec["rest_share"])
        tau = times - t0
        inh = (tau >= 0) & (tau < ti)
        exh = (tau >= ti) & (tau < ti + te)
        b[inh] = D * (0.5 - 0.5 * np.cos(np.pi * tau[inh] / ti))
        b[exh] = D * (0.5 + 0.5 * np.cos(np.pi * (tau[exh] - ti) / te))
        t0 += P
    breath_curve.starts = starts
    return b


class BodyMotion:
    """Breathing and sway over time, and the head riding on the torso through a soft spring.
    Everything at substep resolution: torso lift/extra (px), torso roll (rad), head offset (px),
    head roll (rad), and the head's accelerations (for the hair)."""

    def __init__(self, body, pose_body, level, times, dt, live, rng):
        br, sw = body["breathing"], body["sway"]
        b = breath_curve(br, times, rng if live else random.Random(br["preview_seed"]))
        self.breath_starts = list(breath_curve.starts)
        b *= level.get("breathing", 1.0)
        drift = Drift("body:sway", sw)
        roll = np.radians(sw["roll_degrees"]) * level.get("sway", 1.0) * np.array([drift(t) for t in times])
        self.lift = br["torso_lift_px"] * b
        self.extra = br["shoulder_extra_px"] * b
        self.roll = roll
        nx, ny = pose_body["head"]["neck_point"]
        hx, hy = pose_body["torso"]["hip_pivot"]
        self.neck = (nx, ny)
        dxn, dyn = nx - hx, ny - hy
        # where the torso carries the neck, and the head's own (more upright) roll: the head's target
        targets = [hx + np.cos(roll) * dxn - np.sin(roll) * dyn - nx,
                   hy + np.sin(roll) * dxn + np.cos(roll) * dyn - ny - br["head_lift_share"] * self.lift,
                   sw["head_roll_share"] * roll]
        hs = body["head"]["spring"]
        omega = 2 * math.pi * hs["freq"]
        zeta = hs["damping"]
        self.head = []   # (offset or roll, acceleration) for x, y, roll
        for tg in targets:
            x, v = tg[0], 0.0
            pos = np.empty(len(times))
            acc = np.empty(len(times))
            for i in range(len(times)):
                a = omega * omega * (tg[i] - x) - 2 * zeta * omega * v
                v += a * dt
                x += v * dt
                pos[i] = x
                acc[i] = a
            self.head.append((pos, acc))

    def head_at(self, i):
        return self.head[0][0][i], self.head[1][0][i], self.head[2][0][i]

    def forcing(self, pivot, lever, gain):
        """Extra push (degrees/s^2) on a hair spring whose moving weight sits at 'lever' from its
        pivot: how that weight would swing when the head (and so the root) accelerates."""
        (_, ax), (_, ay), (_, al) = self.head
        nx, ny = self.neck
        px, py = pivot
        # the root's acceleration: the head's, plus its turn about the neck
        rax = ax - al * (py - ny)
        ray = ay + al * (px - nx)
        cx, cy = lever
        ang = (cy * rax - cx * ray) / (cx * cx + cy * cy) - al
        return gain * np.degrees(ang)


# ---------- blinking ----------

def blink_schedule(spec, seconds, level, rng):
    """[(start, [(state, duration), ...]), ...]: irregular blinks, sometimes doubled."""
    if level.get("blink", 1.0) <= 0:
        return []
    iv, dbl = spec["interval"], spec["double"]
    out = []
    t = rng.uniform(*iv["first_seconds"])
    while t < seconds + 1:
        steps = [(st, rng.uniform(*rng_range)) for st, rng_range in spec["blink"]["steps"]]
        out.append((t, steps))
        length = sum(d for _, d in steps)
        if level.get("double_blinks", 1.0) > 0 and rng.random() < dbl["chance"]:
            t2 = t + length + rng.uniform(*dbl["gap_seconds"])
            out.append((t2, [(st, rng.uniform(*r)) for st, r in spec["blink"]["steps"]]))
        gap = math.exp(math.log(iv["median_seconds"]) + iv["spread"] * rng.gauss(0, 1))
        t += min(max(gap, iv["min_seconds"]), iv["max_seconds"])
    return out


def state_at(schedule, t, rest="open"):
    for start, steps in schedule:
        if t < start:
            break
        u = t - start
        for st, d in steps:
            if u < d:
                return st
            u -= d
    return rest


# ---------- talking ----------

def is_hype(text):
    import re
    bangs = text.count("!")
    return bangs >= 2 or (bangs == 1 and re.search(r"\b[A-Z]{3,}\b", text) is not None)


def syllables(word):
    import re
    groups = re.findall(r"[aeiouy]+", word.lower())
    n = len(groups)
    if word.lower().endswith("e") and n > 1 and not word.lower().endswith(("le", "ee")):
        n -= 1
    return max(1, n)


def talk_schedule(spec, line, start, rng, level):
    """[(t0, t1, state)] for one spoken line without a voice level: a syllable flap per syllable,
    punctuation pauses with the mouth closed (as the other Star app does without TTS amplitude)."""
    import re
    if level.get("talk", 1.0) <= 0:
        return [], (start, start)
    out, t = [], start
    hype = is_hype(line)
    step = lambda: rng.uniform(*spec["step_seconds"])
    for tok in re.findall(r"[A-Za-z']+|[,;:]|[.!?]+", line):
        if tok in (",", ";", ":"):
            t += rng.uniform(*spec["pauses"]["comma"])
            continue
        if re.fullmatch(r"[.!?]+", tok):
            t += rng.uniform(*spec["pauses"]["stop"])
            continue
        for _ in range(syllables(tok)):
            peak = spec["peak"]
            roll = rng.random()
            if hype and rng.random() < spec["wide_hype_chance"]:
                peak = "wide"
            elif roll < spec["oo_chance"]:
                peak = "oo"
            for st in spec["syllable"]:
                d = step()
                st = peak if st == "PEAK" else st
                if st != "closed":
                    out.append((t, t + d, st))
                t += d
    return out, (start, t)


def mouth_states(segments, n_frames, fps):
    st = ["closed"] * n_frames
    for t0, t1, name in segments:
        for k in range(max(0, int(np.ceil(t0 * fps))), min(n_frames, int(np.ceil(t1 * fps)))):
            st[k] = name
    return st


# ---------- drawing ----------

class Layer:
    def __init__(self, spec, canvas, view):
        self.spec = spec
        img = cv2.imread(os.path.join(ROOT, spec["file"]), cv2.IMREAD_UNCHANGED)
        if img.shape[2] == 3:
            img = cv2.cvtColor(img, cv2.COLOR_BGR2BGRA)
        a = img[..., 3].astype(np.float32) / 255.0
        self.pm = img[..., :3].astype(np.float32) * a[..., None]
        self.alpha = a
        ys, xs = np.where(a > 0.003)
        W, H = canvas
        vx0, vy0, vx1, vy1 = view
        m = 40 if "pivot" in spec else 8
        x0, y0 = max(vx0, xs.min() - m), max(vy0, ys.min() - m)
        x1, y1 = min(vx1, xs.max() + m + 1), min(vy1, ys.max() + m + 1)
        self.empty = x1 <= x0 or y1 <= y0          # nothing of this layer inside the view
        if self.empty:
            x0, y0, x1, y1 = vx0, vy0, vx0 + 1, vy0 + 1
        self.box = (x0, y0, x1, y1)
        gy, gx = np.mgrid[y0:y1, x0:x1].astype(np.float32)
        self.gx, self.gy = gx, gy
        self.moves = "pivot" in spec
        self.on_head = spec.get("parent") == "head"
        self.tip_bend = spec.get("tip_bend")
        self.state = tuple(spec["state"]) if "state" in spec else None
        if self.moves:
            self.pivot = spec["pivot"]
            self.lever = self._lever(a, spec["bend"], None)
            self.tip_lever = self._lever(a, spec["bend"], self.tip_bend) if self.tip_bend else None

    def _share(self, dx, dy, tip=None):
        b = self.spec["bend"]
        u = np.clip((np.sqrt(dx * dx + dy * dy) - b["start"]) / b["length"], 0.0, 1.0)
        if tip is None:
            return u ** b.get("curve", 1.5)
        v = np.clip((u - tip["from"]) / (1.0 - tip["from"]), 0.0, 1.0)
        return v ** tip.get("curve", 1.5)

    def _lever(self, a, bend, tip):
        """Where the part's moving weight sits relative to its pivot (alpha weighted by its swing share)."""
        ys, xs = np.where(a > 0.003)
        px, py = self.spec["pivot"]
        dx, dy = xs - px, ys - py
        w = a[ys, xs] * self._share(dx.astype(np.float32), dy.astype(np.float32), tip)
        return float((w * dx).sum() / w.sum()), float((w * dy).sum() / w.sum())

    def body_maps(self, rig_body, motion, i):
        """Inverse map for the body art: head rigid, torso lifted/leaned with fading weight."""
        x0, y0, x1, y1 = self.box
        if not hasattr(self, "_w"):
            hb, tb, sb = rig_body["head"], rig_body["torso"], rig_body["shoulders"]
            gx, gy = self.gx, self.gy
            nx0, nx1 = hb["neck_x"]
            # head line: chin height over the neck, hair-end height at the sides (smooth in x)
            sb_px = hb.get("side_blend_px", 40)
            side = 1 - smoothstep(nx0 - sb_px, nx0, gx) * (1 - smoothstep(nx1, nx1 + sb_px, gx))
            line = hb["chin_y"] + (hb["hair_end_y"] - hb["chin_y"]) * side
            Hw = 1 - smoothstep(line, line + hb["blend_px"], gy)
            T = 1 - smoothstep(tb["full_above_y"], tb["still_below_y"], gy)
            S = np.zeros_like(gx)
            r = sb["radius_px"]
            for sx, sy in sb["points"]:
                S += np.exp(-((gx - sx) ** 2 + (gy - sy) ** 2) / (2 * r * r))
            S = np.minimum(S, 1.0) * T
            hx, hy = tb["hip_pivot"]
            self._w = (Hw.astype(np.float32), T.astype(np.float32), S.astype(np.float32),
                       (gx - hx).astype(np.float32), (gy - hy).astype(np.float32))
        Hw, T, S, dx, dy = self._w
        psi, lift, extra = motion.roll[i], motion.lift[i], motion.extra[i]
        c1, s1 = math.cos(psi) - 1.0, math.sin(psi)
        sx = self.gx - T * (c1 * dx - s1 * dy)
        sy = self.gy - T * (s1 * dx + c1 * dy) + T * lift + S * extra
        hxs, hys = head_inverse(self.gx, self.gy, motion, i)
        return (Hw * hxs + (1 - Hw) * sx).astype(np.float32), (Hw * hys + (1 - Hw) * sy).astype(np.float32)

    def draw(self, angle, tip_angle, motion, i, rig_body):
        x0, y0, x1, y1 = self.box
        head_moves = motion is not None and self.on_head
        swings = self.moves and (abs(angle) > 1e-4 or abs(tip_angle) > 1e-4)
        if self.spec["id"] == "body" and motion is not None:
            mx, my = self.body_maps(rig_body, motion, i)
        elif head_moves or swings:
            qx, qy = head_inverse(self.gx, self.gy, motion, i) if head_moves else (self.gx, self.gy)
            if swings:
                px, py = self.pivot
                dx, dy = qx - px, qy - py
                field = np.radians(angle) * self._share(dx, dy)
                if self.tip_bend is not None:
                    field = field + np.radians(tip_angle) * self._share(dx, dy, self.tip_bend)
                c, s = np.cos(-field), np.sin(-field)
                mx = (px + c * dx - s * dy).astype(np.float32)
                my = (py + s * dx + c * dy).astype(np.float32)
            else:
                mx, my = qx.astype(np.float32), qy.astype(np.float32)
        else:
            return self.pm[y0:y1, x0:x1], self.alpha[y0:y1, x0:x1]
        pm = cv2.remap(self.pm, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        al = cv2.remap(self.alpha, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
        return pm, al


def head_inverse(gx, gy, motion, i):
    """Where each output pixel was before the head moved (the head is rigid: offset plus a turn about the neck)."""
    tx, ty, phi = motion.head_at(i)
    nx, ny = motion.neck
    c, s = math.cos(phi), math.sin(phi)
    dx, dy = gx - nx - tx, gy - ny - ty
    return nx + c * dx + s * dy, ny - s * dx + c * dy


def render_layers(layers, angles, motion, i, rig_body, states=None):
    out = []
    for L in layers:
        if L.empty:
            continue
        if L.state is not None:
            group, name = L.state
            if states is None or states.get(group, [None])[i] != name:
                continue
        main, tip = angles.get(L.spec["id"], (None, None))
        out.append((L.box,) + L.draw(main[i] if main is not None else 0.0, tip[i] if tip is not None else 0.0,
                                     motion, i, rig_body))
    return out


def composite(drawn, bg, view):
    vx0, vy0, vx1, vy1 = view
    out = np.empty((vy1 - vy0, vx1 - vx0, 3), np.float32)
    out[:] = bg
    for (x0, y0, x1, y1), pm, al in drawn:
        sl = out[y0 - vy0:y1 - vy0, x0 - vx0:x1 - vx0]
        sl[:] = pm + sl * (1.0 - al[..., None])
    return out


# ---------- putting it together ----------

def simulate_all(index, pose, physics, presets, body, timeline, motion, seconds, fps, live=False, seed=1,
                 with_body=True, record=False, blink_at=None, say=None, mouth_track=None):
    """Hair angles per frame (and, with record, every substep's target/angle/speed), plus the body motion."""
    level = index["motion_levels"][motion]
    rng = random.Random(seed)
    schedules = schedules_for(presets, seconds, live, rng)
    n = int(seconds * fps) * SUBSTEPS
    dt = 1.0 / (fps * SUBSTEPS)
    times = np.arange(n) * dt
    bm = None
    if with_body and body is not None and "body" in pose:
        bm = BodyMotion(body, pose["body"], level, times, dt, live, rng)
    pieces = physics["pieces"]
    gain = physics.get("body_coupling", {}).get("gain", 0.0)
    angles, detail = {}, {}
    for L in pose["layers"]:
        if "pivot" not in L or pieces.get(L["id"], {}).get("static"):
            continue
        ph = pieces[L["id"]]
        parts = [("main", ph["spring"])] + ([("tip", ph["tip_spring"])] if "tip_spring" in ph and "tip_bend" in L else [])
        res = []
        for part, spring in parts:
            target = preset_target(presets, L["id"], part, level, schedules, timeline, index["transition_seconds"], times)
            forcing = None
            if bm is not None and gain:
                lever = L["_lever"] if part == "main" else L["_tip_lever"]
                forcing = bm.forcing(L["pivot"], lever, gain * ph.get("inertia", 1.0))
            th, ve = run_spring(spring, target, dt, damping(spring, level), forcing)
            res.append(th[::SUBSTEPS])
            if record:
                detail[(L["id"], part)] = {"target": target, "theta": th, "vel": ve, "forcing": forcing,
                                          "zeta": damping(spring, level), "freq": spring["freq"]}
        angles[L["id"]] = (res[0], res[1] if len(res) > 1 else None)
    if bm is not None:
        frames = BodyFrames(bm, SUBSTEPS)
        spec = body.get("blink")
        if spec is not None:
            brng = random.Random(seed * 7919 + 13) if live else random.Random(spec["preview_seed"])
            frames.blinks = blink_schedule(spec, seconds, level, brng)
            if blink_at is not None:      # blinks at given times (e.g. to line up with a reference video)
                frames.blinks = [(t, [(st, brng.uniform(*r)) for st, r in spec["blink"]["steps"]]) for t in blink_at]
            talk = body.get("talk")
            if talk is not None and (say or mouth_track):
                nf = int(seconds * fps)
                if mouth_track:
                    segs = [(t0, t1, s) for (t0, s), (t1, _) in zip(mouth_track, mouth_track[1:] + [(seconds, "closed")])
                            if s != "closed"]
                    speaking = (mouth_track[0][0], mouth_track[-1][0])
                else:
                    segs, speaking = talk_schedule(talk, say[0], say[1], random.Random(talk["preview_seed"]), level)
                if not talk.get("blink_while_speaking", False):     # blinks wait until she has finished
                    a, b = speaking
                    held = [bl for bl in frames.blinks if a - 0.3 <= bl[0] <= b]
                    kept = [bl for bl in frames.blinks if not (a - 0.3 <= bl[0] <= b + 1.6)]
                    if held:                           # one blink soon after she finishes, then the usual rhythm
                        kept.append((b + 0.4, held[0][1]))
                    frames.blinks = sorted(kept)
                frames.speaking = speaking
                frames.mouth = mouth_states(segs, nf, fps)
            frames.states = {spec["group"]: [state_at(frames.blinks, k / fps) for k in range(int(seconds * fps))]}
            if getattr(frames, "mouth", None) is not None:
                frames.states[talk["group"]] = frames.mouth
    else:
        frames = None
    return angles, frames, detail, times


class BodyFrames:
    """The body motion sampled per frame (what the drawing needs), and the eye states."""

    def __init__(self, bm, step):
        self.blinks, self.states, self.mouth, self.speaking = [], None, None, None
        self.breath_starts = bm.breath_starts
        self.neck = bm.neck
        self.roll = bm.roll[::step]
        self.lift = bm.lift[::step]
        self.extra = bm.extra[::step]
        self._head = [(p[::step], a[::step]) for p, a in bm.head]
        self.full = bm

    def head_at(self, i):
        return self._head[0][0][i], self._head[1][0][i], self._head[2][0][i]


def attach_levers(pose, layers):
    by_id = {L.spec["id"]: L for L in layers}
    for spec in pose["layers"]:
        L = by_id.get(spec["id"])
        if L is not None and L.moves:
            spec["_lever"] = L.lever
            spec["_tip_lever"] = L.tip_lever


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out")
    ap.add_argument("--timeline", default=None)
    ap.add_argument("--motion", default="full", choices=["full", "reduced", "off"])
    ap.add_argument("--live", action="store_true")
    ap.add_argument("--seed", type=int, default=1)
    ap.add_argument("--no-body", action="store_true")
    ap.add_argument("--view", default="head")
    ap.add_argument("--bg", default="both", choices=["light", "dark", "grey", "both"])
    ap.add_argument("--seconds", type=float, default=10)
    ap.add_argument("--fps", type=int, default=30)
    ap.add_argument("--rest-check", action="store_true")
    ap.add_argument("--blink-at", default=None, help="blink start times in seconds, e.g. 0.35,6.89")
    ap.add_argument("--say", default=None, help="a line she speaks (mouth flaps by syllable), e.g. \"I'm fine. Your move.\"")
    ap.add_argument("--say-at", type=float, default=1.0, help="when she starts speaking (seconds)")
    ap.add_argument("--mouth-track", default=None, help="JSON [[seconds, state], ...] to drive the mouth directly")
    args = ap.parse_args()

    index, pose, physics, presets, body = load_rig()
    if args.timeline:
        timeline = [(s.split("@")[0], float(s.split("@")[1])) for s in args.timeline.split(",")]
    else:
        timeline = [(index["default_preset"], 0.0)]
    view = pose.get("views", {}).get(args.view, pose["view"])
    vx0, vy0, vx1, vy1 = view
    view = (vx0, vy0, vx0 + (vx1 - vx0) // 2 * 2, vy0 + (vy1 - vy0) // 2 * 2)
    layers = [Layer(s, pose["canvas"], view) for s in pose["layers"]]
    attach_levers(pose, layers)
    blink_at = [float(v) for v in args.blink_at.split(",")] if args.blink_at else None
    angles, frames, _, _ = simulate_all(index, pose, physics, presets, body, timeline, args.motion, args.seconds,
                                        args.fps, args.live, args.seed, with_body=not args.no_body, blink_at=blink_at,
                                        say=(args.say, args.say_at) if args.say else None,
                                        mouth_track=json.load(open(args.mouth_track)) if args.mouth_track else None)
    bgs = index["backgrounds"]

    if args.rest_check:
        full = (0, 0) + tuple(pose["canvas"])
        rest_layers = [Layer(s, pose["canvas"], full) for s in pose["layers"]]
        rest = composite(render_layers(rest_layers, {}, None, 0, None), np.array(bgs["master_grey"][::-1], np.float32), full)
        master = cv2.imread(os.path.join(ROOT, "base", "base_painter_coat.png")).astype(np.float32)
        diff = np.abs(rest - master).max(-1)
        print(f"rest pose vs original: mean difference {diff.mean():.3f} (0-255 scale); "
              f"pixels off by more than 24: {(diff > 24).sum()} of {diff.size}")
    for k, (m, t) in angles.items():
        extra = f", tip {t.min():+.2f}..{t.max():+.2f}" if t is not None else ""
        print(f"  {k}: {m.min():+.2f}..{m.max():+.2f} degrees{extra}")
    if frames is not None:
        hx, hy, hr = frames._head[0][0], frames._head[1][0], frames._head[2][0]
        print(f"  body: torso lift {frames.lift.min():.2f}..{frames.lift.max():.2f} px, lean "
              f"{np.degrees(frames.roll).min():+.3f}..{np.degrees(frames.roll).max():+.3f} deg; head x {hx.min():+.2f}..{hx.max():+.2f} px, "
              f"y {hy.min():+.2f}..{hy.max():+.2f} px, turn {np.degrees(hr).min():+.3f}..{np.degrees(hr).max():+.3f} deg")

    which = ["light", "dark"] if args.bg == "both" else [args.bg if args.bg != "grey" else "master_grey"]
    vw, vh = view[2] - view[0], view[3] - view[1]
    ff = subprocess.Popen(
        ["ffmpeg", "-loglevel", "error", "-y", "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", f"{vw * len(which)}x{vh}",
         "-r", str(args.fps), "-i", "-", "-c:v", "libx264", "-preset", "veryfast", "-crf", "18",
         "-pix_fmt", "yuv420p", "-movflags", "+faststart", args.out], stdin=subprocess.PIPE)
    rig_body = pose.get("body")
    states = frames.states if frames is not None else None
    if frames is not None and frames.speaking:
        print(f"  speaking {frames.speaking[0]:.2f}-{frames.speaking[1]:.2f} s")
    if frames is not None and frames.blinks:
        starts = [b[0] for b in frames.blinks if b[0] < args.seconds]
        print(f"  blinks: {len(starts)} at " + ", ".join(f"{t:.2f}" for t in starts) + " s")
    for i in range(int(args.seconds * args.fps)):
        drawn = render_layers(layers, angles, frames, i, rig_body, states)
        tiles = [np.clip(composite(drawn, np.array(bgs[name][::-1], np.float32), view), 0, 255).astype(np.uint8)
                 for name in which]
        ff.stdin.write(np.hstack(tiles).tobytes())
    ff.stdin.close()
    ff.wait()
    print(f"wrote {args.out} ({' -> '.join(f'{n}@{s:g}s' for n, s in timeline)}, motion {args.motion}, "
          f"body {'off' if args.no_body else 'on'}, {' | '.join(which)})")


if __name__ == "__main__":
    main()
