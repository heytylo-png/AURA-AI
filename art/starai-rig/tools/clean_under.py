"""Builds the layer under Starai's moving hair (outfits/painter_coat/under_hair.png) from the
image edit's result (under_hair_raw.png). Version 2.

1. The master is kept everywhere except under the moving strands, blended over a few soft pixels
   so the join between original and painted-in art has no hard or jagged edge.
2. Under every seam (where two pieces meet, or a piece meets the crown) and under each piece's
   root, the original hair is kept in a wider band: if pieces part slightly, hair shows, not a gap.
3. Under the earrings the original is kept (the earrings are their own layer on top). Since the
   earrings swing (rig stage 6), tools/secondary.py earrings paints that copy out afterwards: run it
   after this tool.
4. Faint grey ghost strands the edit left next to the background are removed.
5. The grey background is made transparent with clean, un-mixed edges, so the figure works on
   light and dark backgrounds. Below the neck, light parts enclosed by the figure (the skirt's pale
   stripes, button highlights) stay solid (fixed 2026-12-11: they had turned partly transparent).

Run after cut_hair.py and the hair_jobs edit:  python3 art/starai-rig/tools/clean_under.py
"""
import os
import sys

import numpy as np
from PIL import Image
from scipy import ndimage as ndi

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from rigutil import background_colour, eyes_keep, figure_alpha, interior_keep  # noqa: E402

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
RAW = "outfits/painter_coat/under_hair_raw.png"
OUT = "outfits/painter_coat/under_hair.png"
MASTER = "base/base_painter_coat.png"
NECK_Y = 700          # below this, light parts enclosed by the figure stay solid (skirt stripes, button highlights)


def load_mask(name):
    return np.array(Image.open(os.path.join(ROOT, "tools", "masks", name))) > 127


def main():
    raw = np.array(Image.open(os.path.join(ROOT, RAW)).convert("RGB")).astype(np.float32)
    master = np.array(Image.open(os.path.join(ROOT, MASTER)).convert("RGB")).astype(np.float32)
    moving = load_mask("hair_moving_exact.png")
    seams = load_mask("hair_seams.png")
    earrings = load_mask("earrings.png")
    crown = np.array(Image.open(os.path.join(ROOT, "parts", "hair_crown_back.png")))[..., 3] > 127
    bg = background_colour(master.astype(np.uint8))

    # 1 + 2 + 3: where the painted-in art is used (w = 1) and where the original stays (w = 0).
    use_paint = moving.copy()
    keep = ndi.binary_dilation(seams, iterations=5) | (moving & ndi.binary_dilation(crown, iterations=7))
    keep |= ndi.binary_dilation(earrings, iterations=1)
    use_paint &= ~keep
    w = np.clip(ndi.gaussian_filter(use_paint.astype(np.float32), 1.6) * 1.15, 0, 1)
    w[ndi.binary_erosion(use_paint, iterations=2)] = 1.0
    under = raw * w[..., None] + master * (1 - w[..., None])

    # 4: ghost strands next to the background, inside the repainted area or its border.
    lum = under.mean(-1)
    sat = under.max(-1) - under.min(-1)
    greyish = (sat < 28) & (lum > 95) & (lum < bg.mean() - 3)
    near_bg = ndi.binary_dilation(np.abs(under - bg).max(-1) <= 6, iterations=5)
    ghost = greyish & near_bg & ndi.binary_dilation(moving, iterations=3)
    under[ghost] = bg

    # 5: transparent background.
    interior = interior_keep(under, bg, NECK_Y)
    alpha, unmixed = figure_alpha(under, bg, keep_solid=eyes_keep(under.shape[:2]) | interior)
    # enclosed light parts below the neck are art, not background: fully opaque, their own colour (no
    # un-mixing against the grey, which darkened them)
    alpha[interior] = 1.0 if alpha.dtype.kind == "f" else 255
    unmixed[interior] = under[interior]
    a8 = (alpha * 255).astype(np.uint8)
    Image.fromarray(np.dstack([np.clip(unmixed, 0, 255).astype(np.uint8), a8]), "RGBA").save(os.path.join(ROOT, OUT))
    print(f"painted-in pixels used: {int((w > 0.5).sum())}; ghost pixels removed: {int(ghost.sum())}")


if __name__ == "__main__":
    main()
