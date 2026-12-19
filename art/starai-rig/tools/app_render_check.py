"""Checks the app's GPU drawing math against render_rig.py, and writes the reference frames the Android test
compares the real GPU against. Version 1.

The app draws each layer as a quad whose fragment shader (app/src/main/res/raw/rig_layer.frag) works out, per
output pixel, where in the layer's texture to sample: the same inverse maps render_rig.Layer.draw/body_maps use
(head turn, torso carry, hanging carry, bend field, breathing body, cloth shear). The cloth shear is done per
pixel in the shader (render_rig.Cloth.offsets does it per row with arrays), so this script re-implements the
shader's per-pixel logic in numpy, exactly as written there, and requires it to match render_rig's frames.

Frames: a few hard moments (strongest gust, a blink, speaking) per outfit. For each it writes, into
app/src/androidTest/assets/rig_golden/: <name>.json (the motion state: every angle, the body, the eye and mouth
states) and <name>.png (render_rig's frame over transparency, premultiplied alpha stored straight).

Run from the repo root:  python3 art/starai-rig/tools/app_render_check.py
"""
import json
import math
import os
import sys
import zlib

import cv2
import numpy as np
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render_rig as R  # noqa: E402

REPO = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..")
ASSETS = os.path.join(REPO, "app", "src", "main", "assets", "rig")
OUT = os.path.join(REPO, "app", "src", "androidTest", "assets", "rig_golden")
OUTFITS = {"painter_coat": "poses/painter_coat_front.json", "cardigan": "poses/cardigan_front.json"}
FPS = 30


def smooth(e0, e1, x):
    k = np.clip((x - e0) / (e1 - e0), 0.0, 1.0)
    return k * k * (3 - 2 * k)


def sample(tex, mx, my):
    """GL_LINEAR on a premultiplied RGBA texture, transparent outside (the shader returns 0 there)."""
    h, w = tex.shape[:2]
    out = cv2.remap(tex, mx.astype(np.float32), my.astype(np.float32), cv2.INTER_LINEAR,
                    borderMode=cv2.BORDER_CONSTANT, borderValue=0)
    outside = (mx < -0.5) | (my < -0.5) | (mx > w - 0.5) | (my > h - 0.5)
    out[outside] = 0
    return out


def head_inv(gx, gy, st, neck):
    tx, ty, phi = st["head"]
    nx, ny = neck
    c, s = math.cos(phi), math.sin(phi)
    dx, dy = gx - nx - tx, gy - ny - ty
    return nx + c * dx + s * dy, ny - s * dx + c * dy


def torso_shift(body, st, x, y):
    T = 1 - float(smooth(body["torso"]["full_above_y"], body["torso"]["still_below_y"], np.array(y)))
    S = 0.0
    r = body["shoulders"]["radius_px"]
    for sx, sy in body["shoulders"]["points"]:
        S += math.exp(-((x - sx) ** 2 + (y - sy) ** 2) / (2 * r * r))
    S = min(S, 1.0) * T
    hx, hy = body["torso"]["hip_pivot"]
    psi, lift, extra = st["roll"], st["lift"], st["extra"]
    c1, s1 = math.cos(psi) - 1.0, math.sin(psi)
    dx, dy = x - hx, y - hy
    return T * (c1 * dx - s1 * dy), T * (s1 * dx + c1 * dy) - T * lift - S * extra


def cloth_offset(gx, gy, cloth, masks, runs, st):
    """The shader's clothOffset(), per pixel (vectorised)."""
    x0, y0, x1, y1 = cloth["box"]
    H, W = y1 - y0, x1 - x0
    ix = np.floor(gx + 0.5).astype(np.int64)
    iy = np.floor(gy + 0.5).astype(np.int64)
    lx, ly = ix - x0, iy - y0
    inside = (lx >= 0) & (ly >= 0) & (lx < W) & (ly < H)
    lxc, lyc = np.clip(lx, 0, W - 1), np.clip(ly, 0, H - 1)
    bits = masks[lyc, lxc].astype(np.int64)
    off = np.zeros(gx.shape, np.float64)
    done = ~inside | ((bits & 128) != 0)
    ds = []
    for i, r in enumerate(cloth["regions"]):
        v = st["angles"].get(r["id"], [0.0])[0] * r["sign"]
        row = iy.astype(np.float64)
        if "rigid_row" in r:
            row = np.minimum(row, r["rigid_row"])
        u = np.clip((row - r["from_y"]) / (r["to_y"] - r["from_y"]), 0, 1)
        soft = r["soft_start"]
        ramp = np.where(u < soft, u * u / (2 * soft), u - soft / 2) / (1 - soft / 2)
        d = v * ramp
        ds.append((v, d))
        mine = ((bits >> i) & 1) != 0
        if abs(v) < 1e-3:
            done |= mine
            continue
        src = np.rint(lx - d).astype(np.int64)
        ok = (src >= 0) & (src < W)
        hit = ok & (((masks[lyc, np.clip(src, 0, W - 1)].astype(np.int64) >> i) & 1) != 0) & ~done
        off[hit] = -d[hit]
        done |= hit
    for i, (v, d) in enumerate(ds):
        if abs(v) < 1e-3:
            continue
        mine = (((bits >> i) & 1) != 0) & ~done
        if not mine.any():
            continue
        run = runs[lyc + i * H, lxc].astype(np.int64)
        left = run[..., 0] + (run[..., 2] & 15) * 256
        right = run[..., 1] + (run[..., 2] >> 4) * 256
        off[mine] = np.where(d[mine] > 0, -left[mine], right[mine])
        done |= mine
    return off


def draw_app(pose, textures, cloth_tex, st):
    """All layers as the app's shaders draw them, composited over transparency (premultiplied)."""
    W, H = pose["canvas"]
    acc = np.zeros((H, W, 4), np.float32)
    body = pose["body"]
    neck = body["head"]["neck_point"]
    for L in pose["layers"]:
        if "state" in L:
            g, n = L["state"]
            if st["states"].get(g) != n:
                continue
        x0, y0, x1, y1 = L["box"]
        m = L["margin"]
        qx0, qy0, qx1, qy1 = max(0, x0 - m), max(0, y0 - m), min(W, x1 + m), min(H, y1 + m)
        gy, gx = np.mgrid[qy0:qy1, qx0:qx1].astype(np.float64)
        if L["id"] == "body":
            hb, tb, sb = body["head"], body["torso"], body["shoulders"]
            nx0, nx1 = hb["neck_x"]
            sbp = hb.get("side_blend_px", 40)
            side = 1 - smooth(nx0 - sbp, nx0, gx) * (1 - smooth(nx1, nx1 + sbp, gx))
            line = hb["chin_y"] + (hb["hair_end_y"] - hb["chin_y"]) * side
            Hw = 1 - smooth(line, line + hb["blend_px"], gy)
            T = 1 - smooth(tb["full_above_y"], tb["still_below_y"], gy)
            r = sb["radius_px"]
            S = sum(np.exp(-((gx - px) ** 2 + (gy - py) ** 2) / (2 * r * r)) for px, py in sb["points"])
            S = np.minimum(S, 1.0) * T
            hx, hy = tb["hip_pivot"]
            c1, s1 = math.cos(st["roll"]) - 1.0, math.sin(st["roll"])
            dx, dy = gx - hx, gy - hy
            sx = gx - T * (c1 * dx - s1 * dy)
            sy = gy - T * (s1 * dx + c1 * dy) + T * st["lift"] + S * st["extra"]
            hxs, hys = head_inv(gx, gy, st, neck)
            mx = Hw * hxs + (1 - Hw) * sx
            my = Hw * hys + (1 - Hw) * sy
            if cloth_tex is not None:
                mx = mx + cloth_offset(gx, gy, pose["cloth"], *cloth_tex, st)
        else:
            qx, qy = gx, gy
            if L.get("parent") == "head":
                qx, qy = head_inv(gx, gy, st, neck)
            elif L.get("parent") == "torso":
                ax, ay = L.get("anchor", L.get("pivot"))
                tdx, tdy = torso_shift(body, st, ax, ay)
                qx, qy = gx - tdx, gy - tdy
            if "hangs_from" in L:
                cpx, cpy = L["hangs_from_pivot"]
                ca = math.radians(st["angles"].get(L["hangs_from"], [0.0])[0])
                c0, s0 = math.cos(-ca), math.sin(-ca)
                ddx, ddy = qx - cpx, qy - cpy
                qx, qy = cpx + c0 * ddx - s0 * ddy, cpy + s0 * ddx + c0 * ddy
            if "pivot" in L:
                main, tip = (st["angles"].get(L.get("follows", L["id"]), [0.0, 0.0]) + [0.0])[:2]
                px, py = L["pivot"]
                dx, dy = qx - px, qy - py
                dist = np.sqrt(dx * dx + dy * dy)
                if L.get("rigid"):
                    sh = np.ones_like(dist)
                    sht = sh
                else:
                    b = L["bend"]
                    u = np.clip((dist - b["start"]) / b["length"], 0, 1)
                    sh = u ** b.get("curve", 1.5)
                    tb_ = L.get("tip_bend")
                    sht = (np.clip((u - tb_["from"]) / (1 - tb_["from"]), 0, 1) ** tb_.get("curve", 1.5)) if tb_ else 0
                field = math.radians(main) * sh + (math.radians(tip or 0.0) * sht if L.get("tip_bend") else 0)
                c, s = np.cos(-field), np.sin(-field)
                mx, my = px + c * dx - s * dy, py + s * dx + c * dy
            else:
                mx, my = qx, qy
        tex = textures[L["id"]]
        px_ = sample(tex, mx - x0, my - y0)
        a = px_[..., 3:4]
        sl = acc[qy0:qy1, qx0:qx1]
        sl[:] = px_ + sl * (1 - a)
    return acc


def load_textures(outfit, pose):
    d = os.path.join(ASSETS, "outfits", outfit)
    tex = {}
    for L in pose["layers"]:
        im = np.array(Image.open(os.path.join(d, L["file"])).convert("RGBA")).astype(np.float32) / 255.0
        im[..., :3] *= im[..., 3:4]
        tex[L["id"]] = im
    cloth = None
    if pose.get("cloth"):
        x0, y0, x1, y1 = pose["cloth"]["box"]
        w, h = x1 - x0, y1 - y0
        raw = lambda f: np.frombuffer(zlib.decompress(open(os.path.join(d, f), "rb").read()), np.uint8)
        masks = raw(pose["cloth"]["masks"]).reshape(h, w, 4)[..., 0]
        runs = raw(pose["cloth"]["runs"]).reshape(-1, w, 4)
        cloth = (masks, runs)
    return tex, cloth


def reference(src_pose, layers, angles, frames, i, body):
    W, H = src_pose["canvas"]
    drawn = R.render_layers(layers, angles, frames, i, body, frames.states)
    acc = np.zeros((H, W, 4), np.float32)
    for (x0, y0, x1, y1), pm, al in drawn:
        sl = acc[y0:y1, x0:x1]
        a = al[..., None]
        sl[..., :3] = pm[..., ::-1] / 255.0 + sl[..., :3] * (1 - a)      # render_rig works in BGR
        sl[..., 3:] = a + sl[..., 3:] * (1 - a)
    return acc


def main():
    index, _, physics, presets, body = R.load_rig()
    os.makedirs(OUT, exist_ok=True)
    for f in os.listdir(OUT):
        os.remove(os.path.join(OUT, f))
    worst_all = 0.0
    for outfit, pf in OUTFITS.items():
        src_pose = R.load_json(R.RIG, pf)
        full = (0, 0) + tuple(src_pose["canvas"])
        layers = [R.Layer(s, src_pose["canvas"], full) for s in src_pose["layers"]]
        R.attach_levers(src_pose, layers)
        app_pose = json.load(open(os.path.join(ASSETS, "outfits", outfit, "pose.json")))
        textures, cloth_tex = load_textures(outfit, app_pose)
        cases = [("breeze_gust", [("outdoor_breeze", 0.0)], None, None),
                 ("talk_blink", [("indoor_idle", 0.0)], ("Hello! I painted the whole wall blue today.", 0.4), [3.0])]
        for name, timeline, say, blink_at in cases:
            seconds = 4.0
            angles, frames, _, _ = R.simulate_all(index, src_pose, physics, presets, body, timeline, "full", seconds, FPS,
                                                  live=False, seed=1, say=say, blink_at=blink_at)
            n = int(seconds * FPS)
            # the frame where the pieces swing furthest (and, for talk_blink, a fully closed blink and a mouth)
            score = [sum(abs(m[i]) for m, _ in angles.values()) for i in range(n)]
            picks = {"max_swing": int(np.argmax(score))}
            if frames.states:
                eyes = frames.states.get("eyes", [])
                closed = [i for i in range(n) if i < len(eyes) and eyes[i] == "closed"]
                if closed:
                    picks["closed_blink"] = closed[0]
                mouth = frames.states.get("mouth") or []
                talking = [i for i in range(n) if i < len(mouth) and mouth[i] in ("open", "wide", "oo")]
                if talking:
                    picks["mouth_open"] = talking[len(talking) // 2]
            for tag, i in picks.items():
                st = {"angles": {k: [float(m[i]), float(t[i]) if t is not None else 0.0] for k, (m, t) in angles.items()},
                      "lift": float(frames.lift[i]), "extra": float(frames.extra[i]), "roll": float(frames.roll[i]),
                      "head": [float(v) for v in frames.head_at(i)],
                      "states": {g: seq[i] for g, seq in (frames.states or {}).items() if seq is not None and i < len(seq)}}
                if frames.cloth:
                    for k, v in frames.cloth.items():
                        st["angles"][k] = [float(v[i]), 0.0]
                ref = reference(src_pose, layers, angles, frames, i, src_pose["body"])
                app = draw_app(app_pose, textures, cloth_tex, st)
                d = np.abs(ref - app).max(-1) * 255
                worst = float(d.max())
                bad = int((d > 2).sum())
                worst_all = max(worst_all, float(np.percentile(d, 99.99)))
                print(f"{outfit} {name} {tag} (frame {i}): app math vs render_rig: max {worst:.2f}, mean {d.mean():.4f}, "
                      f"{bad} px off by more than 2/255")
                if bad > 50 or d.mean() > 0.05:
                    cv2.imwrite(f"/tmp/appcheck_{outfit}_{name}_{tag}.png", np.clip(d * 20, 0, 255).astype(np.uint8))
                    sys.exit(f"app drawing math differs from render_rig ({outfit} {name} {tag})")
                key = f"{outfit}_{name}_{tag}"
                with open(os.path.join(OUT, key + ".json"), "w") as f:
                    json.dump(dict(st, outfit=outfit), f)
                Image.fromarray(np.clip(np.rint(ref * 255), 0, 255).astype(np.uint8), "RGBA").save(os.path.join(OUT, key + ".png"))
                if cloth_tex is not None:
                    # the shader's cloth shift for every pixel of the cloth box, in 1/16 px (int32, little-endian,
                    # deflated): RigGpuTest.theCoatShiftsLikeTheReference compares the GPU's shift with it
                    cx0, cy0, cx1, cy1 = app_pose["cloth"]["box"]
                    cgy, cgx = np.mgrid[cy0:cy1, cx0:cx1].astype(np.float64)
                    shift = cloth_offset(cgx, cgy, app_pose["cloth"], *cloth_tex, st)
                    q = np.floor(shift * 16 + 0.5).astype("<i4")
                    with open(os.path.join(OUT, key + "_cloth.z"), "wb") as f:
                        f.write(zlib.compress(q.tobytes(), 9))
    print(f"reference frames written to {os.path.relpath(OUT, REPO)}")


if __name__ == "__main__":
    main()
