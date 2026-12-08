"""Magenta key + defringe for the Starai apartment furniture set (v0.1), outline removal on the sitting-back sticker, and the desk-chair cut.
Run from a folder holding src/ (the original art); writes out/*.webp and check/*.png. Needs Python with numpy, scipy and Pillow (not part of the app build)."""
import numpy as np
from PIL import Image, ImageFilter
from scipy import ndimage as ndi
import json, os
D = os.path.dirname(os.path.abspath(__file__))
MAX = 1024
# Where the sailor collar starts on the sitting-back sticker (fraction of its height).
COLLAR_Y = 0.73
NAMES = {
 '1_couch.jpg': 'apartment_furniture_couch',
 '2_bookshelf.jpg': 'apartment_furniture_bookshelf',
 '3_turntable.jpg': 'apartment_furniture_turntable',
 '4_cork_board.jpg': 'apartment_furniture_corkboard',
 '5_workstation.jpg': 'apartment_furniture_desk',
 '6_chair_back.jpg': 'apartment_furniture_chair_back',
 '7_art_easel.jpg': 'apartment_furniture_easel',
 '8_window_sill.jpg': 'apartment_furniture_window',
}

def key_magenta(rgb):
    f = rgb.astype(np.float32) / 255.0
    r, g, b = f[..., 0], f[..., 1], f[..., 2]
    k = np.minimum(r, b) - g            # magenta strength: 1 for #FF00FF, <=0 for navy, gold, wood
    # Hard background and a soft edge band.
    a = np.clip((0.62 - k) / (0.62 - 0.30), 0, 1)
    bg = a < 0.02
    # Only treat as background what's connected to the border or is a big magenta hole (gaps between legs).
    lab, n = ndi.label(bg)
    keep = np.zeros(n + 1, bool)
    border = np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))
    keep[border] = True
    sizes = ndi.sum(bg, lab, index=np.arange(n + 1))
    keep[sizes > 150] = True
    keep[0] = False
    bg = keep[lab]
    a[bg] = 0
    # Interior pixels that only looked a bit magenta (purple sky, red books) stay opaque unless near background.
    near = ndi.binary_dilation(bg, iterations=4)
    a[~near] = np.maximum(a[~near], (k[~near] < 0.45).astype(np.float32))
    # Un-mix the magenta from semi-transparent edge pixels: C = a*F + (1-a)*K.
    K = np.array([1.0, 0.0, 1.0], np.float32)
    aa = np.clip(a, 1e-3, 1)[..., None]
    F = np.clip((f - (1 - aa) * K) / aa, 0, 1)
    F = np.where(a[..., None] > 0.98, f, F)
    # Despill near the edge: pull red/blue down to green where magenta still shows.
    m = np.minimum(F[..., 0], F[..., 2])
    spill = np.clip(m - F[..., 1] - 0.08, 0, None) * near
    F[..., 0] -= spill; F[..., 2] -= spill
    # Erode the edge by 1 px, then feather it slightly; drop faint leftovers.
    a = ndi.grey_erosion(a, size=(3, 3))
    a = ndi.gaussian_filter(a, 0.6)
    a[a < 0.12] = 0
    out = np.dstack([np.clip(F, 0, 1), a])
    return (out * 255 + 0.5).astype(np.uint8)

def thin_outline(rgba):
    im = rgba.astype(np.float32)
    a = im[..., 3] / 255
    outside = a < 0.08
    dist = ndi.distance_transform_edt(~outside)
    rgb = im[..., :3]
    white = (rgb.min(-1) > 190) & (rgb.max(-1) - rgb.min(-1) < 30)
    # The sticker outline: white within ~16 px of the outside, grown inward while it stays white.
    H = a.shape[0]
    ys = np.arange(H)[:, None]
    # Above the sailor collar every white region that touches the outside (or sits near the edge between hair
    # strands) is outline; lower down, only a thin band, so the white shirt stays.
    collar = int(H * COLLAR_Y)
    near_out = ndi.binary_dilation(outside, iterations=2)
    lab, n = ndi.label(white)
    touching = np.unique(lab[near_out & white])
    comp = np.isin(lab, touching[touching > 0])
    sizes = ndi.sum(white, lab, index=np.arange(n + 1))
    small_edge = np.isin(lab, [i for i in range(1, n + 1) if sizes[i] < 4000]) & (dist <= 60)
    outline = ((comp | small_edge) & (ys < collar)) | (comp & (dist <= 16))
    a2 = a.copy(); a2[outline] = 0
    # Also the grey anti-alias ring outside the outline.
    a2[(dist <= 3) & (rgb.min(-1) > 150)] = 0
    a2 = ndi.grey_erosion(a2, size=(3, 3))
    a2 = ndi.gaussian_filter(a2, 0.6)
    a2[a2 < 0.12] = 0
    out = rgba.copy(); out[..., 3] = (a2 * 255 + 0.5).astype(np.uint8)
    return out

def finish(arr, name, meta):
    im = Image.fromarray(arr, 'RGBA')
    bbox = Image.fromarray((arr[..., 3] > 30).astype(np.uint8) * 255).getbbox()
    im = im.crop(bbox)
    s = min(1.0, MAX / max(im.size))
    if s < 1: im = im.resize((round(im.width * s), round(im.height * s)), Image.LANCZOS)
    p = os.path.join(D, 'out', name + '.webp')
    im.save(p, 'WEBP', quality=90, method=6, exact=False)
    back = Image.open(p).convert('RGBA')
    meta[name] = dict(size=list(back.size), kb=os.path.getsize(p) // 1024)
    # Checks: on dark, light and magenta-free grey, plus a 4x zoom of the left edge at mid height.
    for bgname, col in (('dark', (24, 24, 28)), ('light', (238, 238, 232))):
        bg = Image.new('RGBA', back.size, col + (255,)); bg.alpha_composite(back)
        bg.convert('RGB').save(os.path.join(D, 'check', f'{name}_{bgname}.png'))
    return back

meta = {}
for src, name in NAMES.items():
    rgb = np.array(Image.open(os.path.join(D, 'src', src)).convert('RGB'))
    finish(key_magenta(rgb), name, meta)
st = np.array(Image.open(os.path.join(D, 'src', '9_starai_sitting_back.png')).convert('RGBA'))
finish(thin_outline(st), 'apartment_starai_sitting_back', meta)
json.dump(meta, open(os.path.join(D, 'out', 'meta.json'), 'w'), indent=1)
print(json.dumps(meta))

# ---- Desk: take the front-facing chair out (the "chair back" piece is drawn in front of the desk instead).
# Fractions of the keyed, trimmed desk image.
CHAIR_X = (0.322, 0.628)     # the chair's width
APRON_Y = (0.412, 0.520)     # desk top edge and the centre apron behind the chair top: rebuilt
SOURCE_X = (0.285, 0.315)    # plain apron columns left of the chair, tiled across
def remove_desk_chair():
    p = os.path.join(D, 'out', 'apartment_furniture_desk.webp')
    a = np.array(Image.open(p).convert('RGBA'))
    H, W = a.shape[:2]
    x0, x1 = int(CHAIR_X[0] * W), int(CHAIR_X[1] * W)
    y0, y1 = int(APRON_Y[0] * H), int(APRON_Y[1] * H)
    s0, s1 = int(SOURCE_X[0] * W), int(SOURCE_X[1] * W)
    src = a[y0:y1, s0:s1]
    for x in range(x0, x1):
        a[y0:y1, x] = src[:, (x - x0) % (s1 - s0)]
    a[y1:, x0:x1, 3] = 0             # knee space under the desk: nothing behind the chair
    # Soften the cut at the bottom of the apron.
    a[y1 - 1:y1 + 1, x0:x1, 3] = (a[y1 - 1:y1 + 1, x0:x1, 3] * 0.6).astype(np.uint8)
    im = Image.fromarray(a, 'RGBA')
    im = im.crop(Image.fromarray((a[..., 3] > 30).astype(np.uint8) * 255).getbbox())
    im.save(p, 'WEBP', quality=90, method=6)
    meta['apartment_furniture_desk'] = dict(size=list(im.size), kb=os.path.getsize(p) // 1024,
                                            chair_removed=dict(x=CHAIR_X, apron_y=APRON_Y, height_before=H))
    for bgname, col in (('dark', (24, 24, 28)), ('light', (238, 238, 232))):
        bg = Image.new('RGBA', im.size, col + (255,)); bg.alpha_composite(im)
        bg.convert('RGB').save(os.path.join(D, 'check', f'apartment_furniture_desk_{bgname}.png'))
remove_desk_chair()
json.dump(meta, open(os.path.join(D, 'out', 'meta.json'), 'w'), indent=1)
print(meta['apartment_furniture_desk'])
