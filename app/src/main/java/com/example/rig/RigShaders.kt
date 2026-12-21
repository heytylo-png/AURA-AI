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

    const val LAYER_FRAG = """#version 300 es
precision highp float;
precision highp int;
in vec2 vCanvas;
out vec4 frag;

uniform sampler2D uTex;
uniform vec4 uBox;          // the texture's place on the canvas: x0, y0, width, height (px)
uniform float uAlpha;

uniform int uParent;        // 0 none, 1 head, 2 torso
#ifdef REPLY_FACE
uniform vec3 uTone;         // upper lid, mouth corner, inner brow offsets (px)
#endif
uniform vec3 uExpression;   // brow lift, iris drop (px), coat variant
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

uniform float uClothV[7];   // each region's swing x its sign (px)
uniform float uClothFrom[7];
uniform float uClothTo[7];
uniform float uClothSoft[7];
uniform float uClothRigid[7];   // rows below take this row's ramp (1e9: none)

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

// These are packed bytes, never interpolated colours. Read level zero explicitly
// because a fragment can enter this lookup on just one side of a moving seam.
ivec4 fetchCloth(highp sampler2D t, int x, int y, int h) {
    vec2 uv = (vec2(x, y) + 0.5) / vec2(uClothBox.z, h);
    return ivec4(textureLod(t, uv, 0.0) * 255.0 + 0.5);
}

int maskAt(int x, int y) { return fetchCloth(uClothMask, x, y, uClothBox.w).r; }

// numpy's rint: halves go to the even neighbour
float rintEven(float x) {
    float f = floor(x);
    float fr = x - f;
    if (fr > 0.5) return f + 1.0;
    if (fr < 0.5) return f;
    return mod(f, 2.0) == 0.0 ? f : f + 1.0;
}

float ramp(int r, float row) {
    row = min(row, uClothRigid[r]);
    float u = clamp((row - uClothFrom[r]) / (uClothTo[r] - uClothFrom[r]), 0.0, 1.0);
    float soft = uClothSoft[r];
    return (u < soft ? u * u / (2.0 * soft) : u - soft / 2.0) / (1.0 - soft / 2.0);
}

// render_rig.Cloth.offsets for one pixel: how far left (px) to look in the body art.
float clothOffset(vec2 g) {
    ivec2 p = ivec2(floor(g + 0.5));
    ivec2 l = p - uClothBox.xy;
    int W = uClothBox.z;
    int H = uClothBox.w;
    if (l.x < 0 || l.y < 0 || l.x >= W || l.y >= H) return 0.0;
    ivec4 cell = fetchCloth(uClothMask, l.x, l.y, H);
    int bits = cell.r;
    if ((bits & 128) != 0) return 0.0; // hands

    // Remember the first owner for a gap, but let any incoming region cover it.
    bool owned = false;
    float shift = 0.0;
    for (int r = 0; r < 7; r++) {
        if (r >= uClothN) break;
        int flag = 1 << r;
        bool mine = (bits & flag) != 0;
        float v = uClothV[r];
        if (abs(v) < 1e-3) {
            if (mine) return 0.0;
            continue;
        }
        float d = v * ramp(r, float(p.y));
        int src = int(rintEven(float(l.x) - d));
        if (src >= 0 && src < W && (maskAt(src, l.y) & flag) != 0) return -d;
        if (mine && !owned) {
            owned = true;
            shift = d;
        }
    }
    if (!owned) return 0.0;
    // The first owner’s packed distances are in the same texel as its mask.
    int left = cell.g + ((cell.a & 15) << 8);
    int right = cell.b + ((cell.a >> 4) << 8);
    return float(shift > 0.0 ? -left : right);
}

void main() {
    vec2 g = vCanvas - 0.5;                          // pixel index space (render_rig's grid)
    vec2 m;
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
#ifdef REPLY_FACE
        // The two painted faces have different landmarks. Work in head-local
        // coordinates and feather to zero before the lashes and edges of the eyes.
        if (m.y > 210.0 && m.y < 335.0 && m.x > 395.0 && m.x < 640.0 &&
                (uExpression.x > 0.001 || abs(uExpression.y) > 0.001 ||
                 abs(uTone.x) > 0.001 || uTone.z > 0.001)) {
#else
        if (m.y > 210.0 && m.y < 335.0 && m.x > 395.0 && m.x < 640.0 &&
                (uExpression.x > 0.001 || uExpression.y > 0.001)) {
#endif
            bool rightSide = m.x > 520.0;
            float coat = uExpression.z;
            vec2 iris = rightSide ? vec2(576.0 + 9.0*coat, 279.0 + 19.0*coat)
                                  : vec2(466.0 - 2.0*coat, 290.0 + 19.0*coat);
            float dx = m.x - iris.x;
            float slope = rightSide ? -0.30 : 0.14;
            float y = m.y - iris.y - dx * slope;
            float browMask = (1.0 - smoothstep(23.0, 48.0, abs(dx))) *
                             (1.0 - smoothstep(7.0, 21.0, abs(y + 36.0)));
            float irisMask = (1.0 - smoothstep(10.0, 21.0, abs(dx))) *
                             (1.0 - smoothstep(4.0, 14.0, abs(y)));
#ifdef REPLY_FACE
            float lid = (1.0 - smoothstep(20.0, 47.0, abs(dx))) *
                        (1.0 - smoothstep(4.0, 17.0, abs(y + 13.0)));
            float inner = smoothstep(-12.0, 24.0, rightSide ? -dx : dx);
            float asymmetry = rightSide ? 1.0 : (0.45 * smoothstep(-3.4, -1.6, uTone.x));
            m.y += (uExpression.x * asymmetry + uTone.z * inner) * browMask
                 + uTone.x * lid
#else
            m.y += uExpression.x * browMask * (rightSide ? 1.0 : 0.45)
#endif
                 - uExpression.y * irisMask;
        }
#ifdef REPLY_FACE
        if (uTone.y > 0.001 && m.y > 343.0 && m.y < 414.0) {
            vec2 lip = m - vec2(527.0 + 3.0*uExpression.z, 364.0 + 26.0*uExpression.z);
            float corner = smoothstep(-2.0, 14.0, lip.x) * (1.0 - smoothstep(16.0, 30.0, lip.x));
            m.y += uTone.y * corner * (1.0 - smoothstep(6.0, 16.0, abs(lip.y)));
        }
#endif
        if (uClothN > 0) m.x += clothOffset(g);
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
    }
    vec2 uv = (m + 0.5 - uBox.xy) / uBox.zw;
    if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) discard;
    frag = texture(uTex, uv) * uAlpha;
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
