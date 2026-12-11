"""Cleans the layer under Starai's moving hair (outfits/<outfit>/under_hair.png).

The image edit repaints only the masked strands, so the faint grey anti-aliased edges just outside
them stay behind on the background. They're hidden at rest but would show as ghost strands when the
hair swings. Here, near the moving pieces, any light greyish pixel next to the background is set
back to the plain background colour.

Run after the hair_jobs edit:  python3 art/starai-rig/tools/clean_under.py
"""
import os

import numpy as np
from PIL import Image
from scipy import ndimage as ndi

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
UNDER = "outfits/painter_coat/under_hair.png"
MASTER = "base/base_painter_coat.png"


def main():
    under = np.array(Image.open(os.path.join(ROOT, UNDER)).convert("RGBA")).astype(int)
    master = np.array(Image.open(os.path.join(ROOT, MASTER)).convert("RGBA")).astype(int)
    moving = np.array(Image.open(os.path.join(ROOT, "tools", "masks", "hair_moving.png"))) > 127

    # The background: the most common colour in the top corners.
    corners = np.concatenate([master[:40, :40, :3].reshape(-1, 3), master[:40, -40:, :3].reshape(-1, 3)])
    bg = np.median(corners, axis=0)

    # 1. Outside the moving strands (plus a 1 px edge), the master is kept exactly: the edit's
    #    feathered border slightly repaints earrings, ears and nearby hair, which should not change.
    keep_master = ~ndi.binary_dilation(moving, iterations=1)
    under[keep_master] = master[keep_master]

    rgb = under[..., :3]
    lum = rgb.mean(-1)
    sat = rgb.max(-1) - rgb.min(-1)
    greyish = (sat < 28) & (lum > 95) & (lum < bg.mean() - 3)
    is_bg_master = np.abs(master[..., :3] - bg).max(-1) <= 6
    is_bg_under = np.abs(rgb - bg).max(-1) <= 6
    # 2. The strands' anti-aliased grey edges, just outside them, on the background.
    ring = ndi.binary_dilation(moving, iterations=3) & ~moving
    ghost_edge = ring & greyish & ndi.binary_dilation(is_bg_master, iterations=3)
    # 3. Faint strands the edit redrew inside the mask, next to background it painted.
    ghost_inside = moving & greyish & ndi.binary_dilation(is_bg_under, iterations=6)
    ghost = ghost_edge | ghost_inside
    under[ghost, :3] = bg.astype(int)
    # 4. Where a moving piece is cut from the crown (its root), the layer underneath stays the
    #    original hair: roots barely move, and a repainted gap there shows as a light seam.
    crown = np.array(Image.open(os.path.join(ROOT, "parts", "hair_crown_back.png")))[..., 3] > 127
    seam = moving & ndi.binary_dilation(crown, iterations=6)
    under[seam] = master[seam]
    Image.fromarray(under.astype(np.uint8), "RGBA").save(os.path.join(ROOT, UNDER))
    print(f"background colour {bg.astype(int).tolist()}; kept {int(keep_master.sum())} master pixels; cleaned {int(ghost.sum())} ghost pixels")


if __name__ == "__main__":
    main()
