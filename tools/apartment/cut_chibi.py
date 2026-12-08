"""Cut out the 11 chibi Starai stickers: drop the white die-cut sticker outline (background is already
transparent), keep the shirt, socks, rain cloud, sparkles and stars. Trims and writes out/*.webp with alpha,
plus dark/light checks in check/. Run: python3 cut.py"""
import numpy as np, os, json, glob
from PIL import Image
from scipy import ndimage as ndi
D = os.path.dirname(os.path.abspath(__file__))
MAX = 512
NAMES = {
 '1_walking.png': 'apartment_chibi_walking',
 '2_painting_back.png': 'apartment_chibi_painting',
 '3_sitting.png': 'apartment_chibi_sitting',
 '4_standing_hands_behind.png': 'apartment_chibi_standing',
 '5_sad_raincloud_sitting.png': 'apartment_chibi_sad',
 '6_smug_sparkle_arms_crossed.png': 'apartment_chibi_done',
 '7_flustered_pout_arms_crossed.png': 'apartment_chibi_flustered',
 '8_fist_pump_stars.png': 'apartment_chibi_fist_pump',
 '9_listening_music.png': 'apartment_chibi_listening',
 '10_reading_book.png': 'apartment_chibi_reading',
 '11_pinning_note_corkboard.png': 'apartment_chibi_pinning',
 '12_sitting_back_bust.png': 'apartment_chibi_sitting_back',
}
# The small loop at the top of the ahoge is its own white piece; everything white at the very top
# within the sticker outline is outline too.
TOP_Y = 0.10

def reconstruct(seed, mask):
    return ndi.binary_propagation(seed & mask, mask=mask)

def fills(rgba):
    im = rgba.astype(np.float32)
    a = im[..., 3] / 255
    rgb = im[..., :3]
    solid = a > 0.5
    outside = ~solid
    light = solid & (rgb.min(-1) > 222) & (rgb.max(-1) - rgb.min(-1) < 22)
    near = ndi.binary_dilation(outside, iterations=2)
    lab, n = ndi.label(light)
    ids = set(np.unique(lab[near & light])) - {0}
    outline = np.isin(lab, list(ids))
    char = solid & ~outline
    # The dark ink line drawn just inside the sticker outline; effects (cloud, stars) have grey/gold edges instead.
    dark = char & (rgb.max(-1) < 105)
    od = ndi.distance_transform_edt(~dark)
    ink = outline & (od <= 5.5)
    return a, outline, ink

def white_pockets(arr):
    """Build 07: the back-view bust has thick white sticker-outline pieces left between hair strands. Remove
    light pieces that are enclosed by hair (not the shirt/collar): a piece whose surroundings are dark hair."""
    a = arr[..., 3] / 255.0
    solid = a > 0.5
    rgb = arr[..., :3].astype(np.float32)
    light = solid & (rgb.min(-1) > 200) & (rgb.max(-1) - rgb.min(-1) < 40)
    ys = np.where(solid.any(1))[0]
    top = ys[0]
    h = ys[-1] - top
    hair_zone = np.zeros_like(solid); hair_zone[: int(top + 0.62 * h)] = True
    lab, n = ndi.label(light & hair_zone)
    out = arr.copy()
    for i in range(1, n + 1):
        m = lab == i
        if m.sum() < 30: continue
        ring = ndi.binary_dilation(m, iterations=6) & ~ndi.binary_dilation(m, iterations=2) & solid & ~light
        if ring.sum() == 0: continue
        dark = (rgb.max(-1) < 110)
        if (ring & dark).sum() / ring.sum() > 0.6:
            out[ndi.binary_dilation(m, iterations=1) & solid, 3] = 0
    return out

CURVES = {}
def curve_for(rgba):
    a, outline, ink = fills(rgba)
    d = ndi.distance_transform_edt(~outline)
    din = ndi.distance_transform_edt(~ink)
    char = (a > 0.5) & ~outline
    sep = ndi.distance_transform_edt(char)
    inner = char & (sep <= 2.5)
    ts = list(range(0, 15))
    curve = []
    for t in ts:
        ring = inner & (d >= t) & (d < t + 1)
        curve.append((ring & (din <= t + 0.5)).sum() / max(1, ring.sum()))
    return curve

for src in sorted(NAMES):
    rgba = np.array(Image.open(os.path.join(D, 'src', src)).convert('RGBA'))
    CURVES[src] = curve_for(rgba)
    print(src, ' '.join(f'{v:.2f}' for v in CURVES[src]))

def cut(rgba):
    a, outline, ink = fills(rgba)
    d = ndi.distance_transform_edt(~outline)
    avg = np.mean([CURVES[k] for k in CURVES], axis=0)
    t = next(i for i in range(15) if avg[i] >= 0.6)
    a2 = a.copy()
    a2[ink] = 0
    stray = outline & ~ink & (d <= t)
    a2[stray] = 0
    keep = a2 > 0.5
    # Erode ~1 px to lose the light halo, then feather.
    keep = ndi.grey_erosion(keep.astype(np.uint8), (3, 3)) > 0
    soft = ndi.gaussian_filter(keep.astype(np.float32), 0.6)
    a2 = np.where(keep, a2, np.minimum(a2, soft))
    a2[a2 < 0.12] = 0
    out = rgba.copy(); out[..., 3] = (a2 * 255 + 0.5).astype(np.uint8)
    return out

# Build 06: the two newer stickers have small white sticker-outline crescents trapped between hair strands.
# Remove light specks that sit in the head area, touch the cut-out edge, and are small (eye whites and
# collar/shirt are far from the edge or large, so they stay).
CLEAN = {'9_listening_music.png', '10_reading_book.png', '11_pinning_note_corkboard.png', '12_sitting_back_bust.png'}
def clean_hair(arr, reach=5, head=0.40):
    a = arr[..., 3] / 255.0
    solid = a > 0.5
    rgb = arr[..., :3].astype(np.float32)
    light = solid & (rgb.min(-1) > 215) & (rgb.max(-1) - rgb.min(-1) < 30)
    ys = np.where(solid.any(1))[0]
    head_bottom = ys[0] + head * (ys[-1] - ys[0])
    near_edge = ndi.binary_dilation(~solid, iterations=reach)
    lab, n = ndi.label(light)
    out = arr.copy()
    for i in range(1, n + 1):
        m = lab == i
        yy = np.where(m.any(1))[0]
        if m.sum() < 2500 and yy[-1] < head_bottom and (m & near_edge).any():
            grow = ndi.binary_dilation(m, iterations=2) & solid
            out[grow, 3] = 0
    return out

meta = {}
for src, name in NAMES.items():
    rgba = np.array(Image.open(os.path.join(D, 'src', src)).convert('RGBA'))
    arr = cut(rgba)
    if src in CLEAN: arr = clean_hair(arr, *((16, 0.30) if src.startswith('11_') else ()))
    if src.startswith('12_'): arr = white_pockets(arr)
    im = Image.fromarray(arr, 'RGBA')
    im = im.crop(Image.fromarray((arr[..., 3] > 30).astype(np.uint8) * 255).getbbox())
    s = min(1.0, MAX / max(im.size))
    if s < 1: im = im.resize((round(im.width * s), round(im.height * s)), Image.LANCZOS)
    p = os.path.join(D, 'out', name + '.webp')
    im.save(p, 'WEBP', quality=92, method=6)
    back = Image.open(p).convert('RGBA')
    meta[name] = dict(src=src, size=list(back.size), kb=os.path.getsize(p) // 1024)
    for bgname, col in (('dark', (40, 32, 52)), ('light', (238, 238, 232))):
        bg = Image.new('RGBA', back.size, col + (255,)); bg.alpha_composite(back)
        bg.convert('RGB').save(os.path.join(D, 'check', f'{name}_{bgname}.png'))
json.dump(meta, open(os.path.join(D, 'out', 'meta.json'), 'w'), indent=1)
print(json.dumps(meta, indent=0))
