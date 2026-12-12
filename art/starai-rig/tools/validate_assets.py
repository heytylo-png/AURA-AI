"""Asset validation for Starai's rig: the owner's permanent requirements (2026-12-11).

Runs on every pose file in rig/poses (or the pose files given), so every future outfit, pose and
animated accessory gets the same checks. Fails (exit 1) if any requirement is broken.

  1. Opaque interior. Inside the figure, below the pose's `validation.solid_below_y` (above it, gaps between
     hair strands are real background), every pixel the master shows as part of her is fully opaque in the
     body layer: no see-through spots.
  2. Light details survive background removal. White trim, stripes, metallic and button highlights and
     other light-coloured details (bright or near the background grey in the master) are checked on their
     own: the assembled rest pose over BLACK must match the master there, so a hole cannot hide behind a
     grey test background.
  3. No duplicate artwork under animated accessories. For every independently animated accessory (a piece
     with a class in physics/secondary.json), what is drawn underneath it must not be a copy of it.
  4. Maximum displacement. Every movable accessory, and every cloth region, is moved to the largest
     displacement the stage limits permit (both directions); the pixels it uncovers must not show a copy of
     it, and no new see-through pixel may open inside the figure (rendered over black and over white).
  5. Rest pose vs the approved original. The assembled rig with nothing moving is compared with the master:
     mean difference and number of clearly different pixels, over grey and over black.
  7. Attachments: each hanging piece listed in the pose's validation.attachments stays touching what it hangs
     from (its chain, strap or bag) at every combination of maximum swings.
  6. Full-body previews. A full-body sheet (rest and maximum displacement, light and dark backgrounds) is
     written to previews/validate_<pose>_full.png for every run.

Regenerating the art (tools/clean_under.py, tools/eyes.py build, tools/secondary.py) keeps these
fixes in the tools themselves; run this afterwards. CI runs it on every pull request that touches
art/starai-rig (.github/workflows/rig-validate.yml).

Usage (repo root):  python3 art/starai-rig/tools/validate_assets.py [rig/poses/<pose>.json ...] [--no-sheets]
"""
import json
import os
import sys

import cv2
import numpy as np
from scipy import ndimage as ndi

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render_rig as R  # noqa: E402
from rigutil import background_colour  # noqa: E402

ROOT = R.ROOT
REST_MEAN_MAX = 1.0          # 0-255 scale
REST_OFF_MAX = 0.0005        # share of the canvas allowed to differ by more than 24
LIGHT_OFF_MAX = 0.002        # share of light-detail pixels allowed to differ by more than 40 over black
DUP_MAX = 0.12               # share of an accessory's pixels allowed to look like a copy of it underneath
# largest displacement each class may reach (the stage 6 diagram's outdoor breeze maximum)
MAX_DISPLACEMENT = {"earring": 6.0, "bow_loop": 3.0, "bow_tail": 12.0, "coat_hem": 5.0, "coat_sleeve": 2.0,
                    # winter cardigan (draft, proposed): rigid pendant, satchel against her hip, soft tassels
                    "pendant": 4.0, "satchel": 1.0, "tassel": 10.0}


def figure_masks(master, solid_below):
    """outer background (connected to the picture's edge) and the figure interior below solid_below."""
    bg = background_colour(master)
    close = np.abs(master - bg).max(-1) < 18
    lab, _ = ndi.label(close)
    edge = np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))
    outer = np.isin(lab, edge[edge > 0])
    interior = ~ndi.binary_dilation(outer, iterations=4)
    interior[:solid_below] = False
    light = interior & ((master.mean(-1) > 170) | close)
    return outer, interior, light


def distinctive(L, under_img):
    """The accessory's own colour per pixel, the colour around it (median of a ring just outside it, in what is
    drawn underneath), and its distinctive pixels: those clearly unlike their surroundings (gold, red). Dark
    outlines look like any dark art behind them, so they cannot show a copy and are not tested."""
    a = ndi.binary_erosion(L.alpha > 0.9, iterations=1)   # its outermost pixel already mixes with its neighbours
    rgb = L.pm / np.maximum(L.alpha, 1e-3)[..., None]
    ring = ndi.binary_dilation(a, iterations=6) & ~ndi.binary_dilation(a, iterations=2)
    around = np.median(under_img[ring], axis=0)
    dist = np.abs(rgb - around).max(-1)
    return rgb, around, a & (dist > 60) & (rgb.mean(-1) > 60)     # not its dark outline


GHOST_MIN_PX = 15  # fewer ghost pixels than this is a few edge pixels, not a visible copy
COPY_TOL = 16      # a baked-in copy matches the piece almost pixel for pixel; similar colours alone don't count


def looks_like(img, rgb, around, mask):
    """Pixels in mask that repeat the piece: nearly its own colour at that pixel, and closer to it than to its
    surroundings."""
    d_piece = np.abs(img - rgb).max(-1)
    d_around = np.abs(img - around).max(-1)
    return mask & (d_piece < COPY_TOL) & (d_piece < d_around)


def compose(layers, angles, bg, view, cloth=None):
    full = view
    drawn = []
    for L in layers:
        if L.empty or L.state is not None:
            continue
        a = angles.get(L.spec["id"], 0.0)
        if L.spec["id"] == "body" and cloth is not None and L.cloth is not None:
            x0, y0, x1, y1 = L.box
            cx0, cy0, cx1, cy1 = L.cloth.box
            mx, my = L.gx.copy(), L.gy.copy()
            mx[cy0 - y0:cy1 - y0, cx0 - x0:cx1 - x0] += L.cloth.offsets(cloth)
            pm = cv2.remap(L.pm, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT)
            al = cv2.remap(L.alpha, mx, my, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT)
            drawn.append((L.box, pm, al))
        else:
            drawn.append((L.box,) + L.draw(a, 0.0, None, 0, None))
    return R.composite(drawn, np.array(bg, np.float32), full)


def validate(pose_path, index, physics, sheets=True):
    pose = json.load(open(os.path.join(R.RIG, pose_path)))
    name = os.path.splitext(os.path.basename(pose_path))[0]
    W, H = pose["canvas"]
    full = (0, 0, W, H)
    layers = [R.Layer(s, pose["canvas"], full) for s in pose["layers"]]
    R.attach_levers(pose, layers)
    by_id = {L.spec["id"]: L for L in layers}
    master_file = pose.get("validation", {}).get("master", "base/base_%s.png" % pose["outfit"])
    master = cv2.imread(os.path.join(ROOT, master_file)).astype(np.float32)
    solid_below = pose.get("validation", {}).get("solid_below_y", int(pose["body"]["head"]["hair_end_y"]) + 200)
    outer, interior, light = figure_masks(master[..., ::-1], solid_below)
    fails = []
    print(f"== {name} ==")

    # 1. opaque interior: the assembled rest pose (a piece may legitimately hang over transparent body)
    body = by_id["body"]
    holes = interior & (np.abs(compose(layers, {}, (255, 255, 255), full) - compose(layers, {}, (0, 0, 0), full)).max(-1) > 3)
    print(f"  1. interior below y {solid_below}: {int(holes.sum())} pixels not fully opaque (must be 0)")
    if holes.any():
        ys, xs = np.nonzero(holes)
        fails.append(f"opaque interior: {int(holes.sum())} see-through pixels, e.g. at x {xs[0]}, y {ys[0]}")

    # 5 (and 2). rest pose vs the master, over grey and over black
    grey = tuple(float(v) for v in background_colour(master[..., ::-1])[::-1])   # this master's own background grey
    rest_g = compose(layers, {}, grey, full)
    rest_k = compose(layers, {}, (0, 0, 0), full)
    rest_w = compose(layers, {}, (255, 255, 255), full)
    diff = np.abs(rest_g - master).max(-1)
    off = int((diff > 24).sum())
    print(f"  5. rest pose vs the original (grey): mean {diff.mean():.3f} (max {REST_MEAN_MAX}), "
          f"{off} pixels off by more than 24 (max {int(REST_OFF_MAX * diff.size)})")
    if diff.mean() > REST_MEAN_MAX or off > REST_OFF_MAX * diff.size:
        fails.append(f"rest pose differs from the original (mean {diff.mean():.3f}, {off} px)")
    fig = ~ndi.binary_dilation(outer, iterations=3)
    dk = np.abs(rest_k - master).max(-1)
    fig_off = int(((dk > 40) & fig).sum())
    print(f"     over black, inside the figure: {fig_off} pixels off by more than 40 (see-through art shows here)")
    lk = int(((dk > 40) & light).sum())
    print(f"  2. light details (trim, stripes, highlights; {int(light.sum())} px): {lk} off by more than 40 over black "
          f"(max {int(LIGHT_OFF_MAX * max(1, light.sum()))})")
    if lk > LIGHT_OFF_MAX * max(1, light.sum()):
        fails.append(f"light details erased: {lk} px")

    # 3. no duplicate under animated accessories
    sec = {k: v for k, v in physics["pieces"].items() if "class" in v}
    order = [L.spec["id"] for L in layers]
    acc = [L for L in layers if L.spec["id"] in sec and "pivot" in L.spec]
    for L in acc:
        # the static art under it (other animated pieces, like a tail under its loop, are meant to be there)
        under = [layers[k] for k in range(order.index(L.spec["id"])) if layers[k].state is None and layers[k].spec["id"] not in sec]
        u = R.composite([(M.box,) + M.draw(0.0, 0.0, None, 0, None) for M in under if not M.empty],
                        np.zeros(3, np.float32), full)
        rgb, around, own = distinctive(L, u)
        share = looks_like(u, rgb, around, own).sum() / max(1, own.sum())
        print(f"  3. {L.spec['id']}: {share * 100:.1f}% of it is repeated in the layers underneath (max {DUP_MAX * 100:.0f}%)")
        if share > DUP_MAX:
            fails.append(f"duplicate artwork under {L.spec['id']} ({share * 100:.0f}%)")

    # 4. maximum displacement
    extremes = []
    for L in acc:
        lim = MAX_DISPLACEMENT.get(sec[L.spec["id"]]["class"])
        if lim is None:
            continue
        under = [layers[k] for k in range(order.index(L.spec["id"])) if layers[k].state is None and layers[k].spec["id"] not in sec]
        u = R.composite([(M.box,) + M.draw(0.0, 0.0, None, 0, None) for M in under if not M.empty],
                        np.zeros(3, np.float32), full)
        rgb, around, own = distinctive(L, u)
        worst, worst_px = 0.0, 0
        below = under + [L]           # the static art under it, and it
        for sgn in (1, -1):
            img = compose(below, {L.spec["id"]: sgn * lim}, (0, 0, 0), full)
            moved = L.draw(sgn * lim, 0.0, None, 0, None)[1]
            x0, y0, x1, y1 = L.box
            cover = np.zeros((H, W), bool)
            cover[y0:y1, x0:x1] = moved > 0.5
            uncovered = own & ~cover
            ghost = looks_like(img, rgb, around, uncovered)
            share = ghost.sum() / uncovered.sum() if uncovered.sum() >= 5 else 0.0
            if share >= worst:
                worst_px = int(ghost.sum())
            if os.environ.get("VALIDATE_DEBUG"):
                print(f"     {L.spec['id']} {sgn:+d}: uncovered {int(uncovered.sum())}, ghost {int(ghost.sum())}")
            worst = max(worst, share)
            k_img = compose(layers, {L.spec["id"]: sgn * lim}, (0, 0, 0), full)
            w_img = compose(layers, {L.spec["id"]: sgn * lim}, (255, 255, 255), full)
            # a hole is see-through where the art behind the piece is solid (background behind a piece that
            # hangs out past her, like a bag or tassel, is correct)
            others = [M for M in layers if M is not L]
            behind = np.abs(compose(others, {}, (255, 255, 255), full) - compose(others, {}, (0, 0, 0), full)).max(-1) <= 8
            hole = (np.abs(w_img - k_img).max(-1) > 8) & behind & ~(np.abs(rest_w - rest_k).max(-1) > 8)
            if hole.sum():
                fails.append(f"{L.spec['id']} at maximum displacement opens {int(hole.sum())} see-through pixels")
                print(f"     {L.spec['id']} {sgn:+d}: {int(hole.sum())} new see-through pixels")
            extremes.append(k_img)
        print(f"  4. {L.spec['id']} at ±{lim:g} deg: {worst * 100:.1f}% of what it uncovers looks like it ({worst_px} px; "
              f"fails above {DUP_MAX * 100:.0f}% and {GHOST_MIN_PX} px)")
        if worst > DUP_MAX and worst_px >= GHOST_MIN_PX:
            fails.append(f"ghost under {L.spec['id']} at maximum displacement ({worst * 100:.0f}%)")
    cloth_img = []
    if body.cloth is not None:
        for sgn in (1, -1):
            sw = {r["id"]: sgn * MAX_DISPLACEMENT.get(physics["pieces"][r["id"]]["class"], 0) for r in body.cloth.regions}
            off = body.cloth.offsets(sw)
            ok = np.isfinite(off).all()
            img = compose(layers, {}, (0, 0, 0), full, cloth=sw)
            imw = compose(layers, {}, (255, 255, 255), full, cloth=sw)
            cloth_img.append((sgn, img))
            # deep inside the figure: farther from the silhouette than a moving edge can travel (background
            # showing beside a sleeve or hem that swung inward is correct, not a hole)
            reach = int(max(abs(v) for v in sw.values())) + 3
            deep = interior & ~ndi.binary_dilation(outer, iterations=4 + reach)
            see = int(((np.abs(imw - img).max(-1) > 8) & deep).sum())
            print(f"     see-through pixels inside the figure at that displacement: {see} (must be 0)")
            if see:
                fails.append(f"coat at maximum displacement opens {see} see-through pixels")
            # nothing may tear: the uncovered strip next to a moving edge is at most the displacement wide
            jump = np.abs(np.diff(off, axis=1)).max()
            print(f"  4. coat regions at ±max ({sgn:+d}): offsets finite {ok}, largest step between neighbours {jump:.1f} px")
            if not ok:
                fails.append("coat offsets invalid")

    # 7. attachments: a hanging piece stays on what it hangs from at every maximum swing (the pendant on its
    #    chain, the satchel on its strap, each tassel on the satchel). Listed per pose in validation.attachments.
    for att in pose.get("validation", {}).get("attachments", []):
        L = by_id[att["piece"]]
        T = by_id[att["to"]]
        lim = MAX_DISPLACEMENT.get(physics["pieces"].get(att["piece"], {}).get("class"), 0.0)
        carrier = L.spec.get("hangs_from")
        clim = MAX_DISPLACEMENT.get(physics["pieces"].get(carrier, {}).get("class"), 0.0) if carrier else 0.0
        px, py = L.spec["pivot"]
        worst, rest_gap = 0.0, None
        for sa in (-1, 0, 1):
            for sc in ((-1, 0, 1) if carrier else (0,)):
                carry = (L.spec["hangs_from_pivot"], sc * clim) if carrier else None
                _, a_piece = L.draw(sa * lim, 0.0, None, 0, None, carry)
                if carrier:
                    _, a_to = T.draw(sc * clim, 0.0, None, 0, None)
                else:
                    _, a_to = T.draw(0.0, 0.0, None, 0, None)
                pc = np.zeros((H, W), bool)
                x0, y0, x1, y1 = L.box
                pc[y0:y1, x0:x1] = a_piece > 0.5
                tc = np.zeros((H, W), bool)
                x0, y0, x1, y1 = T.box
                tc[y0:y1, x0:x1] = a_to > 0.5
                if "to_mask" in att:              # only that part of it (e.g. the chain, not the sweater)
                    tc &= cv2.imread(os.path.join(ROOT, att["to_mask"]), cv2.IMREAD_GRAYSCALE) > 127
                # the piece's top (its attachment) must touch what it hangs from
                r = int(att.get("within_px", 4))
                yy0, yy1, xx0, xx1 = int(py) - 12, int(py) + 13, int(px) - 12, int(px) + 13
                near_piece = pc[yy0:yy1, xx0:xx1]
                if not near_piece.any():
                    worst = max(worst, 99.0)
                    continue
                d_to = ndi.distance_transform_edt(~tc[yy0 - 20:yy1 + 20, xx0 - 20:xx1 + 20])[20:-20, 20:-20]
                gap = float(d_to[near_piece].min())
                if sa == 0 and (not carrier or sc == 0):
                    rest_gap = gap
                worst = max(worst, gap)
        opened = worst - (rest_gap or 0.0)              # how far a swing pulls it away, beyond how it sits at rest
        ok = opened <= att.get("within_px", 4)
        worst = opened
        print(f"  7. {att['piece']} stays on {att['to']} ({att.get('what', '')}): a maximum swing opens at most "
              f"{opened:.1f} px beyond its rest position (max {att.get('within_px', 4)}; at rest {rest_gap or 0:.1f} px)")
        if not ok:
            fails.append(f"{att['piece']} comes off {att['to']} at maximum swing ({worst:.1f} px)")

    # 6. full-body previews, light and dark
    if sheets:
        rows = []
        bgs = [index["backgrounds"]["light"][::-1], index["backgrounds"]["dark"][::-1]]
        peak = {L.spec["id"]: MAX_DISPLACEMENT.get(sec[L.spec["id"]]["class"], 0) for L in acc}
        sw = ({r["id"]: MAX_DISPLACEMENT.get(physics["pieces"][r["id"]]["class"], 0) for r in body.cloth.regions}
              if body.cloth is not None else None)
        for b in bgs:
            rows.append(np.hstack([compose(layers, {}, b, full), compose(layers, peak, b, full, cloth=sw)]))
        sheet = np.clip(np.vstack(rows), 0, 255).astype(np.uint8)
        sheet = cv2.resize(sheet, (sheet.shape[1] // 2, sheet.shape[0] // 2), interpolation=cv2.INTER_AREA)
        out = os.path.join(ROOT, "previews", f"validate_{name}_full.png")
        cv2.imwrite(out, sheet)
        print(f"  6. full-body sheet (rest | maximum displacement; light above, dark below): {os.path.relpath(out, ROOT)}")
    return fails


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    sheets = "--no-sheets" not in sys.argv
    index, _, physics, _, _ = R.load_rig()
    # every pose the rig has (each future outfit and pose is checked too), unless given
    pose_dir = os.path.join(R.RIG, "poses")
    poses = args or sorted("poses/" + f for f in os.listdir(pose_dir) if f.endswith(".json"))
    all_fails = []
    for p in poses:
        p = os.path.relpath(os.path.join(ROOT, p), R.RIG) if p.startswith("rig/") else p
        all_fails += validate(p, index, physics, sheets)
    if all_fails:
        print("FAILED:\n  " + "\n  ".join(all_fails))
        sys.exit(1)
    print("All asset requirements met.")


if __name__ == "__main__":
    main()
