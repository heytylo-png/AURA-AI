package com.example.rig

/*
 * The rig's GPU drawing (OpenGL ES 3.0). Each layer is one quad; its fragment shader works out, for every pixel
 * it covers, where in the layer's art that pixel comes from: the same inverse maps art/starai-rig/tools/
 * render_rig.py uses (Layer.draw, body_maps, head_inverse, Cloth.offsets). art/starai-rig/tools/
 * app_render_check.py re-implements this shader in numpy, line by line, and requires it to match render_rig's
 * frames; the instrumented test (RigRenderTest) then requires the real GPU to match those frames.
 * Keep the three in step: a change here is a change there.
 */
internal object RigShaders {
    const val LAYER_VERT = """#version 300 es
layout(location = 0) in vec2 aPos;      // canvas px
uniform vec4 uView;                      // ndc = aPos * uView.xy + uView.zw
out vec2 vCanvas;
void main() {
    vCanvas = aPos;
    gl_Position = vec4(aPos * uView.xy + uView.zw, 0.0, 1.0);
}
"""

    /** Region [r]'s ramp at row p.y, with constant indices. */
    private fun drift(r: Int) =
        "uClothV[$r] * rampOf(uClothRigid[$r], uClothFrom[$r], uClothTo[$r], uClothSoft[$r], p.y)"

    /** clothOffset's first pass for every region: a still region keeps what it covers; a moving one is pulled over. */
    private val CLOTH_PULLS = (0 until 7).joinToString("\n") { r ->
        """    if (!done && $r < uClothN) {
        if (abs(uClothV[$r]) < 1e-3) {
            if (bit(bits, $r)) { done = true; gWhy = ${10 + r}.0; }    // still: it covers what it covered
        } else {
            float d = ${drift(r)};
            float src = rintEven(l.x - d);
            if (src >= 0.0 && src < W && bit(maskAt(src, l.y), $r)) {
                off = -d;
                done = true;
                gWhy = ${20 + r}.0;
                gSrc = src - l.x;
            }
        }
    }"""
    }

    /** clothOffset's second pass: a pixel the region left uncovered shows what lies beside it in the row. */
    private val CLOTH_RUNS = (0 until 7).joinToString("\n") { r ->
        """    if (!done && $r < uClothN && abs(uClothV[$r]) >= 1e-3 && bit(bits, $r)) {
        vec4 run = floor(fetchCloth(uClothRuns, l.x, l.y + ${r}.0 * H, H * float(uClothN)));
        float left = run.r + mod(run.b, 16.0) * 256.0;
        float right = run.g + floor(run.b / 16.0) * 256.0;
        off = ${drift(r)} > 0.0 ? -left : right;
        done = true;
        gWhy = ${30 + r}.0;
        gSrc = run.g - 128.0;                      // RigGpuTest: the run texel's green, as read
    }"""
    }

    val LAYER_FRAG = """#version 300 es
precision highp float;
precision highp int;
in vec2 vCanvas;
out vec4 frag;

uniform sampler2D uTex;
uniform vec4 uBox;          // the texture's place on the canvas: x0, y0, width, height (px)
uniform float uAlpha;

uniform int uParent;        // 0 none, 1 head, 2 torso
uniform vec3 uHead;         // head offset x, y (px), turn (rad)
uniform vec2 uNeck;
uniform vec2 uTorso;        // how far the torso carries this layer's anchor (px)
uniform vec4 uCarry;        // hangs from: pivot x, y, angle (rad), on (1/0)
uniform int uSwing;         // 0 none, 1 bends, 2 rigid
uniform vec2 uPivot;
uniform vec2 uAngle;        // main, tip (rad)
uniform vec3 uBend;         // start, length, curve
uniform vec3 uTip;          // from, curve, on (1/0)

uniform int uBody;          // 1: the body layer (breathing, sway, head on its neck)
uniform vec4 uHeadLine;     // neck x0, neck x1, chin y, hair-end y
uniform vec2 uBlend;        // blend px, side blend px
uniform vec2 uTorsoY;       // full above y, still below y
uniform vec2 uHip;
uniform vec4 uShoulders;    // two points
uniform float uShoulderR;
uniform vec3 uBreath;       // lean (rad), lift (px), shoulder extra (px)

uniform int uClothN;        // cloth regions in the body (0: none)
uniform ivec4 uClothBox;    // x0, y0, width, height
uniform highp sampler2D uClothMask;
uniform highp sampler2D uClothRuns;
uniform float uClothV[7];   // each region's swing x its sign (px)
uniform float uClothFrom[7];
uniform float uClothTo[7];
uniform float uClothSoft[7];
uniform float uClothRigid[7];   // rows below take this row's ramp (1e9: none)

uniform int uDebug;         // 1 (tests only): the body writes its cloth shift instead of colour (see main)

vec2 headInv(vec2 g) {
    float c = cos(uHead.z), s = sin(uHead.z);
    vec2 d = g - uNeck - uHead.xy;
    return vec2(uNeck.x + c * d.x + s * d.y, uNeck.y - s * d.x + c * d.y);
}

float share(vec2 d, bool tip) {
    if (uSwing == 2) return 1.0;
    float u = clamp((length(d) - uBend.x) / uBend.y, 0.0, 1.0);
    if (!tip) return pow(u, uBend.z);
    float v = clamp((u - uTip.x) / (1.0 - uTip.x), 0.0, 1.0);
    return pow(v, uTip.y);
}

// The cloth data is read at texel centres (nearest filtering) and decoded with float arithmetic: the most portable
// form (the emulator's GL translation returned wrong texels for texelFetch). textureLod at level 0, not texture():
// the runs are read inside a branch, where implicit derivatives are undefined.
vec4 fetchCloth(sampler2D t, float x, float y, float h) {
    return textureLod(t, vec2((x + 0.5) / float(uClothBox.z), (y + 0.5) / h), 0.0) * 255.0 + 0.5;
}

float maskAt(float x, float y) { return floor(fetchCloth(uClothMask, x, y, float(uClothBox.w)).r); }

bool bit(float bits, int r) { return mod(floor(bits / exp2(float(r))), 2.0) >= 1.0; }

// numpy's rint: halves go to the even neighbour
float rintEven(float x) {
    float f = floor(x);
    float fr = x - f;
    if (fr > 0.5) return f + 1.0;
    if (fr < 0.5) return f;
    return mod(f, 2.0) == 0.0 ? f : f + 1.0;
}

float rampOf(float rigid, float top, float bottom, float soft, float row) {
    row = min(row, rigid);
    float u = clamp((row - top) / (bottom - top), 0.0, 1.0);
    return (u < soft ? u * u / (2.0 * soft) : u - soft / 2.0) / (1.0 - soft / 2.0);
}

// For RigGpuTest only (uDebug == 1): which step of clothOffset() gave the shift, and where it looked.
// gWhy: 0 nothing covers the pixel, 1 outside the box, 2 her hands, 10 + r a still region r, 20 + r a pull from
// region r, 30 + r a run lookup of region r. gSrc: the column the pull read, as an offset from the pixel's own column,
// or for a run lookup the green of the run texel it read, less 128.
float gWhy;
float gSrc;

// render_rig.Cloth.offsets for one pixel: how far left (px) to look in the body art.
// Written out once per region (CLOTH_PULLS, CLOTH_RUNS: no loops, every uniform array read with a constant index)
// and with one exit, on purpose. The emulator's GL translation mishandled the earlier loop form (a return inside
// each loop and the shifts kept in float d[7]): a pixel that reached the final "return 0.0" came back with another
// region's shift, and a pull read d[] of the wrong region; a second loop form crashed the emulator.
// RigGpuTest.theCoatShiftsLikeTheReference caught it pixel by pixel.
float clothOffset(vec2 g) {
    gWhy = 0.0;
    gSrc = 0.0;
    vec2 p = floor(g + 0.5);
    vec2 l = p - vec2(uClothBox.xy);
    float W = float(uClothBox.z);
    float H = float(uClothBox.w);
    bool inside = l.x >= 0.0 && l.y >= 0.0 && l.x < W && l.y < H;
    float bits = inside ? maskAt(l.x, l.y) : 0.0;
    float off = 0.0;
    bool done = false;
    if (!inside) { done = true; gWhy = 1.0; }
    else if (bits >= 128.0) { done = true; gWhy = 2.0; }   // her hands: never covered
$CLOTH_PULLS
    // uncovered: show what lies beside it in the row
$CLOTH_RUNS
    return off;
}

void main() {
    gWhy = 0.0;
    gSrc = 0.0;
    vec2 g = vCanvas - 0.5;                          // pixel index space (render_rig's grid)
    vec2 m;
    vec2 smoothM;                                    // m without the cloth shift
    float cloth = 0.0;
    if (uBody == 1) {
        float side = 1.0 - smoothstep(uHeadLine.x - uBlend.y, uHeadLine.x, g.x)
                         * (1.0 - smoothstep(uHeadLine.y, uHeadLine.y + uBlend.y, g.x));
        float line = uHeadLine.z + (uHeadLine.w - uHeadLine.z) * side;
        float hw = 1.0 - smoothstep(line, line + uBlend.x, g.y);
        float t = 1.0 - smoothstep(uTorsoY.x, uTorsoY.y, g.y);
        vec2 d1 = g - uShoulders.xy;
        vec2 d2 = g - uShoulders.zw;
        float r2 = 2.0 * uShoulderR * uShoulderR;
        float s = min(exp(-dot(d1, d1) / r2) + exp(-dot(d2, d2) / r2), 1.0) * t;
        vec2 dh = g - uHip;
        float c1 = cos(uBreath.x) - 1.0, s1 = sin(uBreath.x);
        float sx = g.x - t * (c1 * dh.x - s1 * dh.y);
        float sy = g.y - t * (s1 * dh.x + c1 * dh.y) + t * uBreath.y + s * uBreath.z;
        vec2 h = headInv(g);
        m = vec2(hw * h.x + (1.0 - hw) * sx, hw * h.y + (1.0 - hw) * sy);
        smoothM = m;
        if (uClothN > 0) cloth = clothOffset(g);
        m.x += cloth;
    } else {
        vec2 q = g;
        if (uParent == 1) q = headInv(g);
        else if (uParent == 2) q = g - uTorso;
        if (uCarry.w > 0.5) {
            float c0 = cos(-uCarry.z), s0 = sin(-uCarry.z);
            vec2 dd = q - uCarry.xy;
            q = uCarry.xy + vec2(c0 * dd.x - s0 * dd.y, s0 * dd.x + c0 * dd.y);
        }
        if (uSwing > 0) {
            vec2 d = q - uPivot;
            float field = uAngle.x * share(d, false);
            if (uTip.z > 0.5) field += uAngle.y * share(d, true);
            float c = cos(-field), s = sin(-field);
            m = uPivot + vec2(c * d.x - s * d.y, s * d.x + c * d.y);
        } else {
            m = q;
        }
        smoothM = m;
    }
    vec2 uv = (m + 0.5 - uBox.xy) / uBox.zw;
    // The texture level comes from the smooth map only. The cloth shift jumps between neighbouring pixels (an
    // edge of the coat pulled over by tens of px, or a run lookup hundreds of px away), and implicit derivatives
    // taken across that jump pick a blurred mip level along every seam of the coat. Taken here, before any
    // discard, so every pixel of the 2x2 block has them.
    vec2 uvSmooth = (smoothM + 0.5 - uBox.xy) / uBox.zw;
    vec2 ddx = dFdx(uvSmooth);
    vec2 ddy = dFdy(uvSmooth);
    if (uDebug == 1) {
        // RigGpuTest.theCoatShiftsLikeTheReference: the shift in 1/16 px, offset by 32768, red high byte, green low
        if (uBody != 1) discard;
        // blue: which return gave it (gWhy); alpha: the column a pull read, +128
        float v = clamp(floor(cloth * 16.0 + 0.5) + 32768.0, 0.0, 65535.0);
        frag = vec4(floor(v / 256.0), mod(v, 256.0), gWhy, clamp(gSrc + 128.0, 0.0, 255.0)) / 255.0;
        return;
    }
    if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) discard;
    frag = textureGrad(uTex, uv, ddx, ddy) * uAlpha;
}
"""

    /** Two outfits cross-fading: each drawn to its own texture first, then mixed (premultiplied). */
    const val BLIT_VERT = """#version 300 es
layout(location = 0) in vec2 aPos;
out vec2 vUv;
void main() {
    vUv = aPos * 0.5 + 0.5;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    const val BLIT_FRAG = """#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 frag;
uniform sampler2D uFrom;
uniform sampler2D uTo;
uniform float uK;
void main() {
    frag = texture(uFrom, vUv) * (1.0 - uK) + texture(uTo, vUv) * uK;
}
"""
}
