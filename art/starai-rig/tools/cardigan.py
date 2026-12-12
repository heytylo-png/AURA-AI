"""Builds the cozy cardigan (winter) rig art from its approved master, base/base_cardigan.png. Version 1 (draft).

Nothing is regenerated: every piece is cut from the approved master, so the assembled rest pose reproduces it.
The owner's draft rig pack (starai_winter_rig_v1_draft: its own regenerated full-body base, provisional layers
and pivots) guided which pieces exist, their order, what they hang from and what passes in front of them; its
base and drawings are not used, because they are a different picture of her.

  body       (outfits/cardigan/under_accessories.png; tools/cardigan_face.py adds the hair work -> under.png)
             The master with the background removed (V2 standard: un-mixed edges; the figure's interior below
             the neck kept solid with its own colour) and every moving accessory removed, with what it hid
             rebuilt: the knit under the bow and pendant (ribs continued from the knit below), and the
             surroundings under the earrings, satchel and tassels (painted in, transparency included, so the
             background shows where the bag hung out past her). The strap, chain, belt and buckles stay in the
             body: they don't move on their own.
  pieces     Exact cut-outs: earrings, bow knot / loops / tails, pendant, satchel, red and cream tassels. Each
             moving piece continues a few pixels under whatever covers it at rest (bow parts under the knot,
             satchel and tassels under her arm), so nothing opens up when it moves.
  occluders  What sits in front of the moving pieces, copied from the master (static): her right forearm and
             hand (in front of the satchel and tassels) and the hair over the earring hooks; and the strap, in
             front of the satchel where it hooks on.

Usage (repo root):  python3 art/starai-rig/tools/cardigan.py [--preview] [--sheet | --sheet-only]
"""
import os
import sys

import cv2
import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage as ndi

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from rigutil import background_colour, eyes_keep, figure_alpha, interior_keep  # noqa: E402
from secondary import extend  # noqa: E402

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
MASTER = "base/base_cardigan.png"
OUT = "outfits/cardigan"
NECK_Y = 520            # below this, the figure's interior is solid

# ---- geometry read off the master (canvas pixels) ----
EAR_BOX = {"r": (408, 330, 456, 398), "l": (598, 318, 648, 388)}
BOW_BOX = (462, 468, 612, 578)
KNOT = (524, 480, 553, 505)
BOW_CENTER_X = 538.5
BOW_SPLIT = {"r": ((470, 516), (524, 500)), "l": ((553, 500), (608, 516))}
PENDANT_BOX = (503, 582, 588, 676)
BAG_POLY = [(100, 1000), (232, 990), (354, 985), (354, 1078), (343, 1092), (341, 1180), (339, 1272), (300, 1290), (262, 1305), (100, 1268)]
STRAP_POLY = [(668, 452), (712, 470), (334, 1050), (292, 1046)]          # the crossbody strap (stays put)
STRAP_IN_BAG = [(316, 975), (348, 975), (324, 1046), (296, 1046)]      # the strap's end above its ring: stays put
TASSEL_BOX = {"red": (120, 1140, 202, 1338), "cream": (274, 1084, 350, 1282)}
CREAM_POLY = [(306, 1084), (328, 1084), (329, 1140), (333, 1184), (346, 1282), (276, 1282), (296, 1140), (304, 1140)]
ARM_BOX = (150, 960, 335, 1345)
HAIR_OVER_EAR = {"r": (404, 318, 452, 346), "l": (596, 306, 646, 333)}


def hsv(rgb):
    return cv2.cvtColor(np.clip(rgb, 0, 255).astype(np.uint8), cv2.COLOR_RGB2HSV).astype(np.int32)


def box_mask(shape, b):
    m = np.zeros(shape, bool)
    x0, y0, x1, y1 = b
    m[y0:y1, x0:x1] = True
    return m


def poly_mask(shape, pts):
    im = Image.new("L", (shape[1], shape[0]), 0)
    ImageDraw.Draw(im).polygon(pts, fill=255)
    return np.array(im) > 0


def solid(colour, box, lum, outline_dark=70, grow=2):
    """A piece = its colour inside the box, plus the dark outline hugging it, holes filled."""
    out = (lum < outline_dark) & ndi.binary_dilation(colour, iterations=grow) & box
    m = ndi.binary_fill_holes(colour | out) & box
    lab, n = ndi.label(m)
    if n:
        sizes = ndi.sum(m, lab, range(1, n + 1))
        m = np.isin(lab, 1 + np.flatnonzero(sizes >= max(30, 0.05 * sizes.max())))
    return m


def masks(master):
    H, W = master.shape[:2]
    h = hsv(master)
    Hh, S, V = h[..., 0], h[..., 1], h[..., 2]
    lum = master.mean(-1)
    gold = (Hh >= 8) & (Hh <= 32) & (S > 150) & (V > 90)          # metal, not skin (skin saturation stays below ~130)
    red = ((Hh <= 9) | (Hh >= 170)) & (S > 140) & (V > 110)        # ribbon and tassel red, not dark leather
    skin = (Hh >= 3) & (Hh <= 22) & (S > 70) & (S < 150) & (V > 195)
    P = {}
    for side, b in EAR_BOX.items():
        # metal only: gold plus its thin brown outline (not the dark hair around it)
        g = ndi.binary_closing(gold & box_mask((H, W), b), iterations=1)
        rim = ndi.binary_dilation(g, iterations=1) & (lum < 120) & (S > 60) & box_mask((H, W), b)
        m = ndi.binary_fill_holes(g | rim)
        lab, n = ndi.label(m)
        sizes = ndi.sum(m, lab, range(1, n + 1))
        P["acc_earring_" + side] = np.isin(lab, 1 + np.flatnonzero(sizes >= 0.05 * sizes.max()))
    # bow: knot, her right / left loops (above each split line) and tails (below)
    bow = solid(red, box_mask((H, W), BOW_BOX), lum, 50, 2)
    gy, gx = np.mgrid[0:H, 0:W]
    knot = bow & box_mask((H, W), KNOT)
    P["acc_bow_knot"] = knot
    for side in ("r", "l"):
        (ax, ay), (bx, by) = BOW_SPLIT[side]
        below = (gy - ay) * (bx - ax) - (gx - ax) * (by - ay) > 0
        if bx < ax:
            below = ~below
        half = (gx < BOW_CENTER_X) if side == "r" else (gx >= BOW_CENTER_X)
        rest = bow & half & ~knot
        P["acc_bow_loop_" + side] = rest & ~below
        P["acc_bow_tail_" + side] = rest & below
    P["acc_pendant"] = solid(gold, box_mask((H, W), PENDANT_BOX), lum, 80, 2)
    # satchel: everything inside its outline that is not her arm or a tassel (leather, buckle, outline)
    arm = ndi.binary_fill_holes(ndi.binary_closing(skin & box_mask((H, W), ARM_BOX), iterations=3))
    lab, n = ndi.label(arm)
    sizes = ndi.sum(arm, lab, range(1, n + 1))
    arm = lab == 1 + int(np.argmax(sizes))                         # her forearm and hand: one piece
    shade = (Hh >= 3) & (Hh <= 16) & (S > 55) & (S < 150) & (V > 115)   # her skin in shadow (not the gold ring)
    for _ in range(10):                                            # grow into the shaded side of the arm
        arm |= ndi.binary_dilation(arm, iterations=1) & shade & box_mask((H, W), ARM_BOX)
    arm = ndi.binary_dilation(arm, iterations=2) & ((lum < 80) | skin | shade | ndi.binary_dilation(arm, iterations=1))
    for c, b in TASSEL_BOX.items():
        col = ((((Hh <= 9) | (Hh >= 170)) & (S > 150) & (V > 55)) if c == "red"     # all its strands, shaded too
               else ((S < 95) & (V > 105) & (Hh <= 25)))
        region = box_mask((H, W), b) if c == "red" else poly_mask((H, W), CREAM_POLY)
        body = solid(col | gold, region, lum, 60, 2) & ~arm
        P["acc_tassel_" + c] = body
    # satchel: everything inside its outline that is not background, cardigan, arm, tassel or strap
    bgc = background_colour(master)
    background = np.abs(master - bgc).max(-1) < 22
    cream = (S < 70) & (V > 185)                                  # cardigan knit (gold ring is more saturated)
    bag = (poly_mask((H, W), BAG_POLY) & ~poly_mask((H, W), STRAP_IN_BAG) & ~arm & ~background & ~cream
           & ~P["acc_tassel_red"] & ~P["acc_tassel_cream"])
    bag = ndi.binary_opening(bag, iterations=1)
    lab, n = ndi.label(bag)
    sizes = ndi.sum(bag, lab, range(1, n + 1))
    bag = np.isin(lab, 1 + np.flatnonzero(sizes > 300))
    P["acc_satchel"] = ndi.binary_fill_holes(bag | P["acc_tassel_red"] | P["acc_tassel_cream"]) & ~arm \
        & ~P["acc_tassel_red"] & ~P["acc_tassel_cream"] & ~background
    # each moving piece takes the outline's soft outer edge (2 px), so no ghost outline stays in the body
    names = [k for k in P]
    lab = np.zeros((H, W), np.int32)
    for i, k in enumerate(names, 1):
        lab[P[k]] = i
    ring = ndi.binary_dilation(lab > 0, iterations=2) & (lab == 0) & ~arm
    _, (iy, ix) = ndi.distance_transform_edt(lab == 0, return_indices=True)
    near = lab[iy, ix]
    reddish = ((Hh <= 10) | (Hh >= 168)) & (S > 70) & (V > 45)
    red_rim = ndi.binary_dilation(lab > 0, iterations=4) & (lab == 0) & reddish & box_mask((H, W), BOW_BOX)
    for i, k in enumerate(names, 1):
        P[k] = P[k] | (ring & (near == i))                        # every moving piece takes its outline rim
        if k.startswith("acc_bow"):
            P[k] = P[k] | (red_rim & (near == i))
    occ = {"occ_arm_r": arm & box_mask((H, W), ARM_BOX)}
    occ["occ_strap_end"] = poly_mask((H, W), STRAP_IN_BAG) & ~background & ~cream_all(master)
    hair = (lum < 70) & (S < 120)
    for side, b in HAIR_OVER_EAR.items():
        occ["occ_hair_over_earring_" + side] = hair & box_mask((H, W), b) & ~P["acc_earring_" + side]
    return P, occ, arm


def cream_all(master):
    h = hsv(master)
    return (h[..., 1] < 70) & (h[..., 2] > 185)


def top_point(m, rows=3):
    """Where a hanging piece is attached: the middle of its top few rows."""
    ys, xs = np.nonzero(m)
    y0 = ys.min()
    sel = ys < y0 + rows
    return [round(float(xs[sel].mean()), 1), float(y0 + 1)]


def write_pose(P, occ):
    """The static stage's pose (rig stage 7, #160). Kept for reference: the pose is now written by
    tools/cardigan_face.py pose (hair, face states, body regions added), which reads the current pose file."""
    import json
    piv = {k: top_point(P[k]) for k in ("acc_earring_r", "acc_earring_l", "acc_pendant", "acc_tassel_red", "acc_tassel_cream")}
    ring = P["acc_satchel"] & box_mask(P["acc_satchel"].shape, (292, 1030, 340, 1080))
    piv["acc_satchel"] = top_point(ring) if ring.any() else [316.0, 1042.0]
    L = lambda i, f, lab, **kw: dict(id=i, file=f"{OUT}/{f}.png", label=lab, **kw)
    layers = [
        L("body", "under", "The cardigan master without her moving accessories, background removed (V2), what they hid rebuilt. Head, hair, strap, chain, belt and buckles are part of it for now."),
        L("acc_bow_tail_r", "acc_bow_tail_r", "Bow, her right tail: soft, swings about the knot.", parent="torso", pivot=[530, 503], bend={"start": 3, "length": 64, "curve": 1.25}),
        L("acc_bow_tail_l", "acc_bow_tail_l", "Bow, her left tail: soft, swings about the knot.", parent="torso", pivot=[547, 503], bend={"start": 3, "length": 64, "curve": 1.25}),
        L("acc_bow_loop_r", "acc_bow_loop_r", "Bow, her right loop: stiffer than the tails.", parent="torso", pivot=[525, 492], bend={"start": 3, "length": 54, "curve": 1.2}),
        L("acc_bow_loop_l", "acc_bow_loop_l", "Bow, her left loop: stiffer than the tails.", parent="torso", pivot=[552, 492], bend={"start": 3, "length": 54, "curve": 1.2}),
        L("acc_bow_knot", "acc_bow_knot", "Bow knot: anchored to the collar.", parent="torso", anchor=[538.5, 492]),
        L("acc_pendant", "acc_pendant", "Eight-point star pendant: rigid, hangs from its bail on the chain.", parent="torso", pivot=piv["acc_pendant"], rigid=True),
        L("acc_satchel", "acc_satchel", "Satchel: rigid, hangs from the ring where the strap hooks on; behind her right arm.", parent="torso", pivot=piv["acc_satchel"], rigid=True),
        L("acc_tassel_red", "acc_tassel_red", "Red tassel: rigid cap, soft strands; hangs from the satchel's buckle.", parent="torso", pivot=piv["acc_tassel_red"], bend={"start": 40, "length": 150, "curve": 1.3}),
        L("acc_tassel_cream", "acc_tassel_cream", "Cream tassel: rigid clasp and cap, soft strands; hangs from the satchel.", parent="torso", pivot=piv["acc_tassel_cream"], bend={"start": 80, "length": 110, "curve": 1.3}),
        L("occ_strap_end", "occ_strap_end", "Occluder: the strap's end, in front of the satchel where it hooks on (static, from the master)."),
        L("occ_arm_r", "occ_arm_r", "Occluder: her right forearm and hand, in front of the satchel and tassels (static, from the master)."),
        L("acc_earring_r", "acc_earring_r", "Her right earring: rigid, hangs from the earlobe.", parent="head", pivot=piv["acc_earring_r"], rigid=True),
        L("acc_earring_l", "acc_earring_l", "Her left earring: rigid, hangs from the earlobe.", parent="head", pivot=piv["acc_earring_l"], rigid=True),
        L("occ_hair_over_earring_r", "occ_hair_over_earring_r", "Occluder: hair over her right earring's hook (static for now; moves with the hair once it is cut).", parent="head"),
        L("occ_hair_over_earring_l", "occ_hair_over_earring_l", "Occluder: hair over her left earring's hook.", parent="head"),
    ]
    pose = {
        "about": "DRAFT (rig stage 7, winter): the cozy cardigan, front pose, from its approved master. Static: no preset pushes these pieces yet, and hair, eyes and mouth are still part of the body (the cardigan's face is drawn differently from the painter coat's, so the shared face pieces don't fit; owner to decide). Pivots measured from the cut pieces (tools/cardigan.py), refined from the draft rig pack's starter values.",
        "outfit": "cardigan", "canvas": [1024, 1536], "layers": layers,
        "body": {"about": "Provisional regions, from the painter coat pose shifted to this master; to be measured before breathing is enabled.",
                 "head": {"neck_point": [532, 470], "chin_y": 462, "hair_end_y": 470, "neck_x": [462, 605], "blend_px": 70, "side_blend_px": 60},
                 "torso": {"full_above_y": 520, "still_below_y": 1060, "hip_pivot": [512, 1100]},
                 "shoulders": {"points": [[340, 600], [720, 600]], "radius_px": 85}},
        "views": {"head": [180, 0, 844, 760], "upper": [112, 0, 912, 1120], "full": [64, 0, 960, 1536]},
        "validation": {"about": "tools/validate_assets.py", "master": MASTER, "solid_below_y": NECK_Y},
        "status": "draft",
    }
    path = os.path.join(ROOT, "rig/poses/cardigan_front.json")
    with open(path, "w") as f:
        json.dump(pose, f, indent=2)
        f.write("\n")
    print("pose written:", os.path.relpath(path, ROOT), {k: v for k, v in piv.items()})


def inpaint_rgba(rgba, hole):
    """Paints in colour and transparency inside hole from the pixels around it."""
    out = rgba.astype(np.float32).copy()
    rgb = np.ascontiguousarray(np.clip(rgba[..., :3], 0, 255).astype(np.uint8))
    a = np.ascontiguousarray(np.clip(rgba[..., 3], 0, 255).astype(np.uint8))
    h = hole.astype(np.uint8) * 255
    out[..., :3] = np.where(hole[..., None], cv2.inpaint(rgb, h, 5, cv2.INPAINT_NS), out[..., :3])
    out[..., 3] = np.where(hole, cv2.inpaint(a, h, 5, cv2.INPAINT_NS), out[..., 3])
    return out


def rib_fill(rgb, hole, forbid):
    """Rebuilds ribbed knit inside 'hole'. The ribs run vertically, so each column is continued from the knit
    below the hole (mirrored), skipping anything that is not plain knit ('forbid': pendant, bow, strap, chain);
    its shading is interpolated between the plain knit just above and just below."""
    H, W = hole.shape
    ok = ~hole & ~forbid
    known = ok.astype(np.float32)
    kb = cv2.GaussianBlur(rgb * known[..., None], (0, 0), 2.0) / np.maximum(cv2.GaussianBlur(known, (0, 0), 2.0), 1e-3)[..., None]
    tex, target = rgb.copy(), rgb.copy()
    ys, xs = np.nonzero(hole)
    for x in range(xs.min(), xs.max() + 1):
        rows = np.flatnonzero(hole[:, x])
        if not len(rows):
            continue
        a, b = rows.min(), rows.max()
        below = [y for y in range(b + 1, min(H, b + 400)) if ok[y, x]][:len(rows) + 4]
        above = [y for y in range(a - 1, max(0, a - 200), -1) if ok[y, x]]
        if len(below) >= len(rows):
            for k, y in enumerate(rows[::-1]):
                tex[y, x] = rgb[below[k], x]
        elif above:
            for k, y in enumerate(rows):
                tex[y, x] = rgb[above[min(k, len(above) - 1)], x]
        top = kb[above[0], x] if above else kb[b + 1, x]
        bot = kb[below[0], x] if below else top
        u = (rows - a + 1) / float(b - a + 2)
        target[rows, x] = top[None] * (1 - u[:, None]) + bot[None] * u[:, None]
    m = hole.astype(np.float32)
    tl = cv2.GaussianBlur(tex * m[..., None], (0, 0), 4.0) / np.maximum(cv2.GaussianBlur(m, (0, 0), 4.0), 1e-3)[..., None]
    tg = cv2.GaussianBlur(target * m[..., None], (0, 0), 3.0) / np.maximum(cv2.GaussianBlur(m, (0, 0), 3.0), 1e-3)[..., None]
    out = rgb.copy()
    out[hole] = (tex - tl + tg)[hole]
    return out


def extend_nearest(master, own, into, px):
    """The piece continued under what covers it at rest: nearest own colour, softened (hidden leather)."""
    grow = ndi.binary_dilation(own, iterations=px) & into & ~own
    _, (iy, ix) = ndi.distance_transform_edt(~own, return_indices=True)
    near = master[iy, ix]
    soft = cv2.GaussianBlur(near, (0, 0), 2.0)
    out = master.copy()
    out[grow] = soft[grow]
    return out, own | grow


def fill_nearest(rgba, hole, never):
    """Each hidden pixel copies its nearest visible neighbour (colour and transparency), never from 'never'
    (her arm). Only the few pixels next to the edge can ever show when the piece moves."""
    a = rgba[..., 3]
    src = ~hole & ~never & ((a <= 5) | (a >= 250))                 # not the half-transparent silhouette edge
    _, (iy, ix) = ndi.distance_transform_edt(~src, return_indices=True)
    out = rgba.copy()
    out[hole] = rgba[iy[hole], ix[hole]]
    out[hole & (out[..., 3] < 128)] = 0                             # beside her: plain background (transparent)
    out[hole & (out[..., 3] >= 128), 3] = 255
    return out


def chain_through(rgb, master, hole, pendant):
    """Continues the necklace chain's two strands through the rebuilt knit (it runs behind the bow)."""
    h = hsv(master)
    chain = (h[..., 0] >= 8) & (h[..., 0] <= 32) & (h[..., 1] > 80) & (h[..., 2] > 90)
    chain &= box_mask(hole.shape, (440, 482, 640, 600)) & ~ndi.binary_dilation(pendant, iterations=2) & ~hole
    col = np.median(master[chain], axis=0) if chain.any() else np.array([200, 150, 60.0])
    out = rgb.copy()
    canvas = np.zeros(hole.shape, np.uint8)
    for side in ("r", "l"):
        ys, xs = np.nonzero(chain & ((np.mgrid[0:hole.shape[0], 0:hole.shape[1]][1] < BOW_CENTER_X) if side == "r"
                                     else (np.mgrid[0:hole.shape[0], 0:hole.shape[1]][1] >= BOW_CENTER_X)))
        if len(ys) < 20:
            continue
        f = np.polyfit(ys, xs, 2)
        yy = np.arange(ys.min(), ys.max() + 1)
        pts = np.stack([np.polyval(f, yy), yy], 1).round().astype(np.int32)
        cv2.polylines(canvas, [pts], False, 255, 2, cv2.LINE_AA)
    a = (canvas.astype(np.float32) / 255.0) * hole
    out = out * (1 - a[..., None]) + col * a[..., None]
    return out, int((a > 0.5).sum())


def build(preview):
    master = np.array(Image.open(os.path.join(ROOT, MASTER)).convert("RGB")).astype(np.float32)
    H, W = master.shape[:2]
    bg = background_colour(master)
    interior = interior_keep(master, bg, NECK_Y)
    alpha, unmixed = figure_alpha(master, bg, keep_solid=eyes_keep((H, W)) | interior, keep_outline=True)
    alpha[interior] = 1.0
    unmixed[interior] = master[interior]
    body = np.dstack([unmixed, alpha * 255])
    P, occ, arm = masks(master)
    for k, m in P.items():
        print(f"{k}: {int(m.sum())} px")
    os.makedirs(os.path.join(ROOT, OUT), exist_ok=True)

    def save(arr_rgb, m, rel):
        """A piece: its pixels, with the V2 edge where it meets the background (un-mixed colour, soft alpha)."""
        a = m.astype(np.float32) * alpha
        rgb = np.where((alpha < 0.999)[..., None], unmixed, arr_rgb)
        Image.fromarray(np.dstack([np.clip(rgb, 0, 255), a * 255]).astype(np.uint8), "RGBA").save(os.path.join(ROOT, rel))

    loops = P["acc_bow_loop_r"] | P["acc_bow_loop_l"]
    # bow pieces: loops continue under the knot, tails under the knot and their loop
    for side in ("r", "l"):
        rgb, m = extend(master, P["acc_bow_loop_" + side], P["acc_bow_knot"], 8)
        save(rgb, m, f"{OUT}/acc_bow_loop_{side}.png")
        rgb, m = extend(master, P["acc_bow_tail_" + side], P["acc_bow_knot"] | loops, 7)
        save(rgb, m, f"{OUT}/acc_bow_tail_{side}.png")
    save(master, P["acc_bow_knot"], f"{OUT}/acc_bow_knot.png")
    # satchel and tassels continue under her arm; tassels also under the satchel where they hang from it
    # the satchel continues under her arm and behind the tassels that hang in front of it
    tassels = P["acc_tassel_red"] | P["acc_tassel_cream"]
    rgb, m = extend_nearest(master, P["acc_satchel"], arm | (tassels & poly_mask((H, W), BAG_POLY)), 40)
    save(rgb, m, f"{OUT}/acc_satchel.png")
    for c in ("red", "cream"):
        rgb, m = extend(master, P["acc_tassel_" + c], arm, 5)      # in front of the satchel: only the arm covers it
        save(rgb, m, f"{OUT}/acc_tassel_{c}.png")
    for k in ("acc_earring_r", "acc_earring_l", "acc_pendant"):
        save(master, P[k], f"{OUT}/{k}.png")
    for k, m in occ.items():
        save(master, m, f"{OUT}/{k}.png")

    # body: moving accessories removed, what they hid rebuilt
    knit_hole = (loops | P["acc_bow_tail_r"] | P["acc_bow_tail_l"])
    bow_all = knit_hole | P["acc_bow_knot"]
    pend = P["acc_pendant"]
    h = hsv(master)
    chain = (h[..., 0] >= 8) & (h[..., 0] <= 32) & (h[..., 1] > 80) & (h[..., 2] > 90) & box_mask((H, W), (440, 482, 640, 600))
    hv = hsv(master)
    strap = poly_mask((H, W), STRAP_POLY)
    strap = ndi.binary_dilation(strap, iterations=30) & (((hv[..., 0] <= 22) | (hv[..., 0] >= 168)) & (hv[..., 1] > 55)
                                                          & (hv[..., 2] > 50) & (hv[..., 2] < 180))
    forbid = ndi.binary_dilation(strap | chain | bow_all | pend, iterations=2) \
        | (master.mean(-1) > 120)                                     # cardigan, buttons' shine: not knit
    body[..., :3] = rib_fill(body[..., :3], pend, forbid & ~pend)
    body[..., :3] = rib_fill(body[..., :3], knit_hole, forbid & ~knit_hole)
    body[..., :3], chain_px = chain_through(body[..., :3], master, knit_hole, pend)
    ears = P["acc_earring_r"] | P["acc_earring_l"]
    body = inpaint_rgba(body, ears)
    hang = P["acc_satchel"] | P["acc_tassel_red"] | P["acc_tassel_cream"]
    strap_px = poly_mask((H, W), STRAP_POLY) | poly_mask((H, W), STRAP_IN_BAG)
    body = fill_nearest(body, hang, arm | ndi.binary_dilation(strap_px, iterations=3))
    small = ears | hang
    Image.fromarray(np.clip(body, 0, 255).astype(np.uint8), "RGBA").save(os.path.join(ROOT, f"{OUT}/under_accessories.png"))
    print("next: tools/cardigan_face.py build (hair, writes the body layer under.png)")
    print("body written; rebuilt under the bow/pendant:", int((knit_hole | pend).sum()), "px; chain continued:", chain_px,
          "px; under earrings, satchel, tassels:", int(small.sum()), "px")

    if preview:
        os.makedirs("/tmp/winter", exist_ok=True)
        v = master.copy() * 0.5
        cols = {"acc_earring_r": (255, 220, 0), "acc_earring_l": (255, 220, 0), "acc_bow_knot": (255, 255, 0),
                "acc_bow_loop_r": (0, 160, 255), "acc_bow_loop_l": (0, 255, 120), "acc_bow_tail_r": (255, 0, 200),
                "acc_bow_tail_l": (255, 120, 0), "acc_pendant": (255, 255, 255), "acc_satchel": (0, 200, 255),
                "acc_tassel_red": (255, 0, 0), "acc_tassel_cream": (120, 255, 0)}
        for k, c in cols.items():
            v[P[k]] = v[P[k]] * 0.3 + np.array(c) * 0.7
        for k, m in occ.items():
            v[m] = v[m] * 0.4 + np.array((255, 0, 255)) * 0.6
        Image.fromarray(np.clip(v, 0, 255).astype(np.uint8)).save("/tmp/winter/masks.png")
        b = np.clip(body, 0, 255).astype(np.uint8)
        Image.fromarray(b).save("/tmp/winter/under.png")




def sheet():
    """previews/cardigan_static_assembly.png: the approval sheet for the static rig (no animation)."""
    import json
    import render_rig as R
    import validate_assets as V
    pose = json.load(open(os.path.join(ROOT, "rig/poses/cardigan_front.json")))
    W, H = pose["canvas"]
    full = (0, 0, W, H)
    layers = [R.Layer(s, pose["canvas"], full) for s in pose["layers"]]
    R.attach_levers(pose, layers)
    _, _, physics, _, _ = R.load_rig()
    light, dark = (245, 244, 243), (22, 20, 18)            # BGR
    master = cv2.imread(os.path.join(ROOT, MASTER)).astype(np.float32)
    rest_l = V.compose(layers, {}, light, full)
    rest_d = V.compose(layers, {}, dark, full)
    body = [L for L in layers if L.spec["id"] == "body"]
    acc = [L for L in layers if L.spec["id"].startswith("acc_")]
    body_d = V.compose(body, {}, dark, full)
    acc_d = V.compose(acc, {}, (60, 60, 64), full)
    for L in acc:                                           # attachment points
        if "pivot" in L.spec:
            x, y = (int(round(v)) for v in L.spec["pivot"])
            cv2.circle(acc_d, (x, y), 7, (255, 255, 0), 2, cv2.LINE_AA)
            cv2.line(acc_d, (x - 11, y), (x + 11, y), (255, 255, 0), 1, cv2.LINE_AA)
            cv2.line(acc_d, (x, y - 11), (x, y + 11), (255, 255, 0), 1, cv2.LINE_AA)
    peak = {L.spec["id"]: V.MAX_DISPLACEMENT.get(physics["pieces"][L.spec["id"]]["class"], 0)
            for L in acc if L.spec["id"] in physics["pieces"] and "pivot" in L.spec}
    neg = {k: -v for k, v in peak.items()}
    mx_p = V.compose(layers, peak, dark, full)
    mx_n = V.compose(layers, neg, dark, full)

    def crop(img, b, w):
        x0, y0, x1, y1 = b
        c = img[y0:y1, x0:x1]
        return cv2.resize(c, (w, int(round(c.shape[0] * w / c.shape[1]))), interpolation=cv2.INTER_AREA)

    def label(img, text):
        img = np.clip(img, 0, 255).astype(np.uint8).copy()
        cv2.rectangle(img, (0, 0), (img.shape[1], 34), (0, 0, 0), -1)
        cv2.putText(img, text, (10, 24), cv2.FONT_HERSHEY_SIMPLEX, 0.62, (255, 255, 255), 1, cv2.LINE_AA)
        return img

    figure = (64, 0, 960, 1536)
    w = 448
    row1 = [label(crop(master, figure, w), "Approved master"), label(crop(rest_l, figure, w), "Assembled rig at rest (light)"),
            label(crop(rest_d, figure, w), "Assembled rig at rest (dark)")]
    row2 = [label(crop(body_d, figure, w), "Body: accessories removed, hidden areas rebuilt"),
            label(crop(acc_d, figure, w), "Accessories + attachment points (incl. hidden extensions)"),
            label(crop(mx_p, figure, w), "Every piece at its maximum swing (+)")]
    zw = 448
    closes = [("Bow + pendant, max swing (+ | -)", (440, 450, 640, 700)), ("Earrings, max swing (+ | -)", (390, 300, 680, 420)),
              ("Satchel + tassels, max swing (+ | -)", (90, 960, 370, 1345))]
    row3 = []
    for t, b in closes:
        if t.startswith("Earrings"):
            er, el = (404, 326, 462, 404), (594, 310, 652, 388)
            top = np.hstack([crop(mx_p, er, zw // 4), crop(mx_n, er, zw // 4), crop(mx_p, el, zw // 4), crop(mx_n, el, zw // 4)])
            row3.append(label(np.vstack([np.full((34, top.shape[1], 3), 30, np.float32), top]), "Earrings, max swing (her R +|-, her L +|-)"))
            continue
        pair = np.hstack([crop(mx_p, b, zw // 2), crop(mx_n, b, zw // 2)])
        row3.append(label(pair, t))
    h3 = max(r.shape[0] for r in row3)
    row3 = [np.vstack([r, np.full((h3 - r.shape[0], r.shape[1], 3), 30, np.uint8)]) for r in row3]
    gap = lambda h: np.full((h, 8, 3), 30, np.uint8)
    rows = []
    for r in (row1, row2, row3):
        hh = r[0].shape[0]
        rows.append(np.hstack([r[0], gap(hh), r[1], gap(hh), r[2]]))
    out = np.vstack([rows[0], np.full((8, rows[0].shape[1], 3), 30, np.uint8), rows[1],
                     np.full((8, rows[0].shape[1], 3), 30, np.uint8), rows[2]])
    path = os.path.join(ROOT, "previews/cardigan_static_assembly.png")
    cv2.imwrite(path, out)
    print("sheet:", os.path.relpath(path, ROOT), out.shape[1], "x", out.shape[0])


if __name__ == "__main__":
    if "--sheet-only" not in sys.argv:
        build("--preview" in sys.argv)
    if "--sheet" in sys.argv or "--sheet-only" in sys.argv:
        sheet()
