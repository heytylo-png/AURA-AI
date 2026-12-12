"""Shared helpers for Starai's rig tools."""
import numpy as np
from scipy import ndimage as ndi


def background_colour(rgb):
    """The flat background: median of the top corners."""
    c = np.concatenate([rgb[:40, :40].reshape(-1, 3), rgb[:40, -40:].reshape(-1, 3)])
    return np.median(c, axis=0)


def figure_alpha(rgb, bg, near=18, band=3, keep_solid=None, keep_outline=False):
    """Separates the figure from the flat background.

    Background = pixels close to the background colour: those connected to the picture's edge, and
    also enclosed gaps between strands where the background shows through. keep_solid (a mask) marks
    places that must never turn transparent, such as the whites of her eyes. Along her outline (a thin band), each
    pixel is treated as a mix of the background and the solid colour just inside the outline:
    alpha is how far along that line it sits, and the colour is un-mixed from the background.
    Edges then stay clean on light and dark backgrounds alike (no grey rim).
    Returns (alpha 0..1 float32, un-mixed rgb float32).
    """
    rgb = rgb.astype(np.float32)
    d = np.abs(rgb - bg).max(-1)
    close = d < near
    bgm = close if keep_solid is None else close & ~keep_solid
    ring = ndi.binary_dilation(bgm, iterations=band) & ~bgm
    inside = ~bgm & ~ring
    alpha = np.ones(d.shape, np.float32)
    alpha[bgm] = 0.0
    _, (iy, ix) = ndi.distance_transform_edt(~inside, return_indices=True)
    F = rgb[iy[ring], ix[ring]]  # the solid colour just inside, for each ring pixel
    c = rgb[ring]
    fb = F - bg
    alpha[ring] = np.clip(((c - bg) * fb).sum(-1) / np.maximum((fb * fb).sum(-1), 1.0), 0.0, 1.0)
    if keep_outline:
        # a light figure (cream knit) has a thin dark outline between it and the background: those edge pixels
        # are a mix of the background and the OUTLINE, not of the light colour inside, so they are un-mixed
        # against the darkest outline pixel near them (the outline stays solid, its soft edge stays soft)
        lum = rgb.mean(-1)
        k = 2 * band + 1
        dark_lum = ndi.minimum_filter(np.where(ring | inside, lum, 255.0), size=k)
        ry, rx = np.nonzero(ring)
        is_line = lum[ring] < np.minimum(F.mean(-1), bg.mean()) - 25
        is_line |= dark_lum[ring] < np.minimum(F.mean(-1), bg.mean()) - 60
        if is_line.any():
            # the outline colour: the darkest pixel within the band around each ring pixel
            pad = band
            O = np.empty((len(ry), 3), np.float32)
            for i, (y, x) in enumerate(zip(ry, rx)):
                if not is_line[i]:
                    continue
                y0, y1, x0, x1 = max(0, y - pad), y + pad + 1, max(0, x - pad), x + pad + 1
                win = lum[y0:y1, x0:x1]
                j = np.unravel_index(np.argmin(win), win.shape)
                O[i] = rgb[y0 + j[0], x0 + j[1]]
            ob = O[is_line] - bg
            cl = c[is_line]
            al = np.clip(((cl - bg) * ob).sum(-1) / np.maximum((ob * ob).sum(-1), 1.0), 0.0, 1.0)
            sel = alpha[ring]
            sel[is_line] = np.maximum(sel[is_line], al)
            alpha[ring] = sel
    unmixed = rgb.copy()
    a = np.maximum(alpha[ring], 0.08)[:, None]
    unmixed[ring] = np.clip(bg + (c - bg) / a, 0, 255)
    return alpha, unmixed


def soften(mask, grow=0, blur=0.8):
    """A 0..1 alpha from a boolean mask: optionally grown, then slightly blurred."""
    m = ndi.binary_dilation(mask, iterations=grow) if grow else mask
    return np.clip(ndi.gaussian_filter(m.astype(np.float32), blur), 0, 1) if blur else m.astype(np.float32)


def eyes_keep(shape):
    """Her eyes (whites included) never turn transparent: the box around both eyes on the canvas."""
    m = np.zeros(shape, bool)
    m[236:342, 392:650] = True
    return m


def interior_keep(rgb, bg, below_y, near=18):
    """The figure's interior below the neck: everything not within 4 px of background connected to the picture's
    edge. Light parts in it that look like the background (the skirt's pale stripes, button highlights, metal
    shine) are art: they stay fully opaque with their own colour, never un-mixed against the grey. (Above the
    neck, enclosed gaps between hair strands are real background, so this stops at below_y.)"""
    close = np.abs(rgb.astype(np.float32) - bg).max(-1) < near
    lab, _ = ndi.label(close)
    edge = np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))
    outer = np.isin(lab, edge[edge > 0])
    keep = ~ndi.binary_dilation(outer, iterations=4)
    keep[:below_y] = False
    return keep
