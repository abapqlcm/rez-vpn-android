/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 *
 * Metal port of globe/SceneShaders.kt: the connected "aurora" scene
 * (approved demo v14) - cosmic sky with nebula, stars, moon and aurora
 * curtains, snowy mountains, warm sun flare at the globe limb, aurora ring
 * walls around the globe and a lake reflecting it all.  The 2D passes work
 * in the demo's CSS units (a 390 units wide screen, y down, the globe slot
 * top at y = 84); see AuroraScene.swift for the mapping.
 */

#include <metal_stdlib>
using namespace metal;

// value noise, fbm and the aurora curtain of the demo (verbatim)
static inline float h21(float2 p) {
    float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
    p3 += dot(p3, float3(p3.y, p3.z, p3.x) + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

static inline float2 h22(float2 p) {
    float3 p3 = fract(float3(p.x, p.y, p.x) * float3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, float3(p3.y, p3.z, p3.x) + 33.33);
    return fract(float2(p3.x, p3.y) + p3.z * float2(p3.y, p3.z));
}

static inline float vn(float2 p) {
    float2 i = floor(p), f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(h21(i), h21(i + float2(1.0, 0.0)), u.x),
               mix(h21(i + float2(0.0, 1.0)), h21(i + float2(1.0, 1.0)), u.x), u.y);
}

static inline float fbm(float2 p) {
    float s = 0.0, a = 0.5;
    for (int i = 0; i < 5; i++) {
        s += a * vn(p);
        p = p * 2.03 + float2(17.1, 9.7);
        a *= 0.5;
    }
    return s;
}

static inline float3 aurCol(float q) {
    float3 g = float3(0.16, 1.0, 0.52), tl = float3(0.10, 0.86, 0.78);
    float3 vi = float3(0.46, 0.28, 1.0), mg = float3(0.86, 0.22, 0.95);
    return q < 0.28 ? mix(g, tl, q / 0.28)
         : (q < 0.62 ? mix(tl, vi, (q - 0.28) / 0.34)
                     : mix(vi, mg, clamp((q - 0.62) / 0.38, 0.0, 1.0)));
}

static inline float3 curtain(float x, float q, float t, float hue) {
    float xs = x + q * 22.0;
    float r1 = vn(float2(xs / 16.0 + t * 0.32, t * 0.11));
    float r2 = vn(float2(xs / 4.3 - t * 0.75, 3.7 + t * 0.05));
    float r3 = vn(float2(xs / 1.7 + t * 0.4, 9.1));
    float ray = 0.07 + 0.9 * pow(r1, 2.0) + 0.7 * pow(r2, 3.0) + 0.3 * pow(r3, 4.0);
    float len = 0.45 + 1.05 * r1 * r1 + 0.25 * r2;
    float on = smoothstep(-0.015, 0.05, q);
    float I = on * exp(-max(q, 0.0) / len * 2.6) * ray;
    I += exp(min(q, 0.0) * 28.0) * (1.0 - on) * 0.35 * ray;
    float qc = clamp(q / len * 0.95 + hue, 0.0, 1.0);
    return aurCol(qc) * I;
}

// dense star layer (cell grid); twinkle scaled by tw (0 = mean brightness)
static inline float starL(float2 p, float cell, float thr, float sz, float t, float tw, thread float3 &tint) {
    float2 g = p / cell, i = floor(g);
    float h = h21(i + cell * 7.31);
    tint = float3(1.0);
    if (h < thr) return 0.0;
    float2 o = h22(i + 3.7) * 0.7 + 0.15;
    float2 d = (g - i - o) * cell;
    float b = pow(h21(i + 11.3), 5.0) * 0.85 + 0.15;
    float tws = 0.65 + 0.35 * sin(t * (1.3 + 3.0 * h21(i + 5.1)) + h * 40.0) * tw;
    float hc = h21(i + 21.7);
    tint = hc < 0.2 ? float3(0.75, 0.62, 1.0) : (hc < 0.32 ? float3(1.0, 0.86, 0.7) : float3(0.82, 0.9, 1.0));
    float r = sz * (0.6 + 0.8 * b);
    return b * tws * exp(-dot(d, d) / (r * r));
}

#define REZ_DEBUG_QUADS true

// MARK: - shared mapping of a fragment to demo units

struct MapUniforms {
    float2 res;     // render target size (px)
    float2 map;     // x = demo units per target pixel, y = demo y of the target's top row
    float t;
    float tw;
};

// demoP(): uMap.x = demo units per target pixel, uMap.y = demo y of the target's top row
static inline float2 demoP(float2 fragCoord, constant MapUniforms &u) {
    // Metal fragment coordinates are top-down (GL's were bottom-up)
    return float2(fragCoord.x * u.map.x, fragCoord.y * u.map.x + u.map.y);
}

// full screen pass at depth 1 (behind everything drawn so far)
struct FullVaryings {
    float4 position [[position]];
    float2 uv;
};

vertex FullVaryings fullVertex(uint vid [[vertex_id]],
                               const device packed_float2 *quad [[buffer(0)]]) {
    FullVaryings out;
    float2 c = quad[vid];
    out.uv = c * 0.5 + 0.5;
    out.position = float4(c, 1.0, 1.0);
    return out;
}

// MARK: - nebula + dense stars, baked ONCE into a full resolution texture

fragment float4 nebulaFragment(FullVaryings in [[stage_in]],
                               constant MapUniforms &u [[buffer(0)]]) {
    float2 p = demoP(in.position.xy, u);
    float2 bd = float2(0.86, -0.5);
    float dl = dot(p - float2(40.0, 360.0), float2(-bd.y, bd.x)) / 120.0;
    float band = exp(-dl * dl * 1.4);
    float neb = fbm(p / 90.0 + float2(3.0, 1.0)) * fbm(p / 38.0 + float2(0.0, 7.0));
    float neb2 = fbm(p / 160.0 + float2(9.0, 4.0));
    float3 csm = float3(0.006, 0.008, 0.03) + float3(0.01, 0.02, 0.06) * (1.0 - clamp(p.y / 844.0, 0.0, 1.0));
    csm += float3(0.16, 0.07, 0.30) * band * pow(neb, 1.8) * 1.1 + float3(0.05, 0.10, 0.26) * pow(neb2, 2.5) * 0.6;
    csm += float3(0.12, 0.05, 0.22) * pow(fbm(p / 70.0 + float2(1.0, 5.0)), 3.5) * smoothstep(400.0, 40.0, p.y) * 0.6;
    if (p.y < 700.0) {
        float3 tn; float s;
        float3 st = float3(0.0);
        s = starL(p, 3.2, 0.80 - 0.25 * band, 0.32, u.t, 0.0, tn); st += tn * s * (0.35 + 0.6 * band);
        s = starL(p + float2(31.0, 7.0), 7.0, 0.86, 0.45, u.t, 0.0, tn); st += tn * s * 0.8;
        s = starL(p + float2(5.0, 53.0), 17.0, 0.88, 0.62, u.t, 0.0, tn); st += tn * s * 1.1;
        csm += st * (1.0 - smoothstep(560.0, 700.0, p.y));
    }
    return float4(csm, 1.0);
}

// aurora curtains in the sky (1/4 resolution per axis, bilinear upscale; every frame)
fragment float4 auroraFragment(FullVaryings in [[stage_in]],
                               constant MapUniforms &u [[buffer(0)]]) {
    float2 p = demoP(in.position.xy, u);
    float x = p.x;
    float t = u.t;
    float3 a = float3(0.0);
    if (p.y < 520.0) {
        float y1 = 10.0 + 150.0 * smoothstep(60.0, 420.0, x) + 13.0 * sin(x * 0.017 + t * 0.23)
                 + 16.0 * (vn(float2(x / 70.0 + t * 0.05, 1.0)) - 0.5);
        a += curtain(x, (y1 - p.y) / 150.0, t, 0.0) * 1.05 * smoothstep(20.0, 120.0, x);
        float y2 = 128.0 - 80.0 * smoothstep(0.0, 330.0, x) + 10.0 * sin(x * 0.023 - t * 0.19 + 1.0)
                 + 14.0 * (vn(float2(x / 60.0 - t * 0.04, 5.0)) - 0.5);
        a += curtain(x * 1.13 + 300.0, (y2 - p.y) / 105.0, t * 0.9, 0.22) * 0.55 * (0.6 + 0.4 * smoothstep(0.0, 200.0, x));
        float y3 = 248.0 - 40.0 * smoothstep(0.0, 180.0, x) + 9.0 * sin(x * 0.03 + t * 0.27 + 2.0)
                 + 12.0 * (vn(float2(x / 50.0 + t * 0.06, 9.0)) - 0.5);
        a += curtain(x * 0.9 + 120.0, (y3 - p.y) / 115.0, t * 1.1, 0.05) * 0.85 * (1.0 - smoothstep(110.0, 200.0, x));
        float y4 = 232.0 - 20.0 * smoothstep(260.0, 390.0, x) + 8.0 * sin(x * 0.028 - t * 0.21);
        a += curtain(x * 1.2 + 800.0, (y4 - p.y) / 100.0, t * 1.05, 0.12) * 0.7 * smoothstep(250.0, 330.0, x);
        a *= 0.85 + 0.15 * sin(t * 0.6 + x * 0.01);
    }
    return float4(1.0 - exp(-a * 1.25), 1.0);
}

// MARK: - sky composite (full resolution)

struct SkyUniforms {
    MapUniforms map;
    float sky;
    float aur;
    float moonA;
    float2 moonC;
};

fragment float4 skyFragment(FullVaryings in [[stage_in]],
                            constant SkyUniforms &u [[buffer(0)]],
                            texture2d<float> statTex [[texture(0)]],
                            texture2d<float> aurTex [[texture(1)]],
                            texture2d<float> moonTex [[texture(2)]]) {
    constexpr sampler sClamp(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    constexpr sampler sRepeat(mag_filter::linear, min_filter::linear, address::repeat);
    constant MapUniforms &m = u.map;
    float2 uv = in.position.xy / m.res;
    float2 q = uv; // already top-down in Metal
    float tt = length(float2((q.x - 0.5) / 0.6, (q.y - 0.3) / 0.3));
    float3 c0 = float3(0.031, 0.165, 0.345), c1 = float3(0.020, 0.102, 0.227);
    float3 c2 = float3(0.012, 0.051, 0.125), c3 = float3(0.004, 0.024, 0.059);
    float3 base = tt < 0.35 ? mix(c0, c1, tt / 0.35)
                : (tt < 0.65 ? mix(c1, c2, (tt - 0.35) / 0.3)
                             : mix(c2, c3, clamp((tt - 0.65) / 0.35, 0.0, 1.0)));
    float3 col = base;
    if (u.sky > 0.0) {
        float2 p = demoP(in.position.xy, m);
        float3 csm = statTex.sample(sClamp, uv).xyz + base * 0.38;
        col = mix(base, csm, u.sky);
        if (p.y < 700.0) {
            // sparse sparkle stars: the only animated stars (the rest is baked)
            float3 st = float3(0.0);
            {
                float2 g = p / 46.0, i = floor(g);
                float h = h21(i + 0.77);
                if (h > 0.83) {
                    float2 d = (g - i - (h22(i + 1.3) * 0.6 + 0.2)) * 46.0;
                    float twv = 0.55 + 0.45 * sin(m.t * (0.9 + h21(i + 2.0) * 2.0) + h * 30.0) * m.tw
                              + 0.45 * (1.0 - m.tw) * 0.5;
                    float b = twv * (0.5 + 0.5 * h21(i + 9.0));
                    float3 tc = h21(i + 4.0) < 0.45 ? float3(0.8, 0.55, 1.0) : float3(0.75, 0.92, 1.0);
                    float core = exp(-dot(d, d) / 1.1);
                    float sp = exp(-abs(d.x) * 1.3) * exp(-d.y * d.y * 3.0)
                             + exp(-abs(d.y) * 1.3) * exp(-d.x * d.x * 3.0);
                    st += tc * b * (core * 1.3 + sp * 0.45 * smoothstep(8.0, 0.0, length(d)));
                }
            }
            col += st * u.sky * (1.0 - smoothstep(560.0, 700.0, p.y));
        }
        // moon (NASA CGI Moon Kit texture), lit from the left like the globe
        float mr = 23.0;
        float2 md = (p - u.moonC) / mr;
        float mrr = dot(md, md);
        float px = m.map.x / mr;
        if (u.moonA > 0.0 && mrr < 4.0) {
            col += float3(0.35, 0.45, 0.65) * exp(-max(sqrt(mrr) - 1.0, 0.0) * 5.0) * 0.10 * u.moonA * step(1.0, mrr);
            if (mrr < 1.0 + 3.0 * px) {
                float z = sqrt(max(1.0 - mrr, 0.0));
                float3 n = float3(md.x, -md.y, z);
                float3 nr = float3(n.x * cos(0.25) + n.z * sin(0.25), n.y,
                                   -n.x * sin(0.25) + n.z * cos(0.25));
                float2 muv = float2(0.5 + atan2(nr.x, nr.z) / 6.2832,
                                    0.5 - asin(clamp(nr.y, -1.0, 1.0)) / 3.1416);
                float3 alb = moonTex.sample(sRepeat, muv).xyz;
                float3 Ls = normalize(float3(-0.6, 0.28, 0.75));
                float mu0 = max(dot(n, Ls), 0.0);
                float mu = max(z, 0.05);
                float ls = mu0 / (mu0 + mu) * 1.8;
                float lam = mu0;
                float litv = mix(lam, ls, 0.6);
                float3 mcol = alb * alb * 2.3 * litv * float3(1.0, 0.98, 0.95) + alb * 0.035 * float3(0.5, 0.6, 0.9);
                mcol = 1.0 - exp(-mcol * 1.3);
                float edge = 1.0 - smoothstep(1.0 - 2.0 * px, 1.0 + px, sqrt(mrr));
                col = mix(col, mcol, edge * u.moonA);
            }
        }
    }
    if (u.aur > 0.0) col += aurTex.sample(sClamp, uv).xyz * u.aur;
    return float4(col, 1.0);
}

// MARK: - quads given in demo units (mountains, flare, lake)

struct RectUniforms {
    MapUniforms map;
    float4 rect;    // x0, y0, x1, y1 in demo units
    float2 mapV;    // yTop, screen height in demo units
};

struct RectVaryings {
    float4 position [[position]];
};

vertex RectVaryings rectVertex(uint vid [[vertex_id]],
                               const device packed_float2 *quad [[buffer(0)]],
                               constant RectUniforms &u [[buffer(1)]]) {
    RectVaryings out;
    float2 c = quad[vid] * 0.5 + 0.5;
    float2 p = float2(mix(u.rect.x, u.rect.z, c.x), mix(u.rect.y, u.rect.w, c.y));
    out.position = float4(p.x / 390.0 * 2.0 - 1.0, 1.0 - 2.0 * (p.y - u.mapV.x) / u.mapV.y, 1.0, 1.0);
    return out;
}

// Snowy mountains + pines layer (generated image, straight alpha), night
// graded and lit by the aurora and the moon.  Premultiplied output.
struct MtnUniforms {
    RectUniforms rect;
    float land;
    float yw;
};

fragment float4 mountainsFragment(RectVaryings in [[stage_in]],
                                  constant MtnUniforms &u [[buffer(1)]],
                                  texture2d<float> mtnTex [[texture(0)]]) {
    if (REZ_DEBUG_QUADS) { float2 dp = demoP(in.position.xy, u.rect.map); return float4(fract(dp.x / 100.0), fract(dp.y / 100.0), u.rect.map.map.x, 1.0); }
    constexpr sampler sClamp(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float2 p = demoP(in.position.xy, u.rect.map);
    float mw = 418.0, mh = mw * 434.0 / 1024.0;
    float vy = 1.0 - (u.yw - p.y) / mh;
    if (vy < 0.0 || vy > 1.0 || p.y > u.yw + 1.0) return float4(0.0);
    float4 m = mtnTex.sample(sClamp, float2((p.x + 14.0) / mw, vy));
    float3 c = m.xyz;
    c.g = min(c.g, max(c.r, c.b) * 1.08 + 0.02);
    float l = dot(c, float3(0.3, 0.55, 0.15));
    float3 night = pow(mix(float3(l), c, 0.38), float3(1.55)) * float3(0.66, 0.70, 0.98) * 1.05;
    float hi = smoothstep(0.45, 0.95, l);
    float side = smoothstep(130.0, 20.0, p.x) + smoothstep(260.0, 370.0, p.x);
    float3 aurTint = mix(float3(0.10, 0.95, 0.62), float3(0.55, 0.30, 1.0),
                         smoothstep(0.0, 1.0, vy * 1.4 + 0.15 * sin(p.x * 0.02 + u.rect.map.t * 0.2)));
    night += aurTint * hi * 0.30 * (0.6 + 0.4 * side) * (1.0 - vy * 0.8);
    night += float3(0.55, 0.68, 1.0) * hi * hi * 0.10;
    float fogY = smoothstep(0.55, 1.0, vy);
    night = mix(night, float3(0.03, 0.05, 0.12), fogY * 0.45 * (1.0 - 0.5 * side));
    float a = m.a * u.land;
    return float4(night * a, a);
}

// warm sun flare on the globe limb (additive)
struct FlareUniforms {
    RectUniforms rect;
    float flare;
    float2 fp;
};

fragment float4 flareFragment(RectVaryings in [[stage_in]],
                              constant FlareUniforms &u [[buffer(1)]]) {
    float2 p = demoP(in.position.xy, u.rect.map);
    float2 d = p - u.fp;
    float r = length(d);
    float3 f = float3(1.0, 0.96, 0.86) * exp(-r * r / 18.0) * 1.4
             + float3(1.0, 0.62, 0.25) * exp(-r / 14.0) * 0.55
             + float3(1.0, 0.45, 0.15) * exp(-r / 48.0) * 0.22;
    f += float3(1.0, 0.7, 0.4) * exp(-abs(d.y) * 0.9) * exp(-abs(d.x) / 80.0) * 0.5;
    float an = atan2(d.y, d.x);
    float rays = pow(abs(sin(an * 4.0 + 0.3)), 24.0) + 0.6 * pow(abs(sin(an * 7.0 + 1.1)), 40.0);
    f += float3(1.0, 0.78, 0.5) * rays * exp(-r / 30.0) * 0.55 * (0.85 + 0.15 * sin(u.rect.map.t * 1.7));
    return float4(f * u.flare, 0.0);
}

// Lake below the waterline: blurred, rippled reflection of the scene above it
struct LakeUniforms {
    RectUniforms rect;
    float lake;
    float yw;
    float reflOn;
    float2 scr;     // yOff, hs
};

fragment float4 lakeFragment(RectVaryings in [[stage_in]],
                             constant LakeUniforms &u [[buffer(1)]],
                             texture2d<float> reflTex [[texture(0)]]) {
    if (REZ_DEBUG_QUADS) return float4(u.yw / 1000.0, u.lake, u.rect.map.map.x, 1.0);
    constexpr sampler sClamp(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float2 p = demoP(in.position.xy, u.rect.map);
    float t = u.rect.map.t;
    float d = p.y - u.yw;
    if (d < 0.0) return float4(0.0);
    float k = clamp(d / 120.0, 0.0, 1.0);
    float3 water = float3(0.006, 0.014, 0.034);
    float3 lc = water;
    if (u.reflOn > 0.0) {
        float wv = sin(p.y * 0.55 + t * 1.3 + 2.0 * sin(p.x * 0.021 + t * 0.3)) * 0.6
                 + sin(p.y * 1.3 - t * 1.9 + p.x * 0.013) * 0.4;
        float2 rp = float2(p.x + wv * (0.25 + 1.6 * k), u.yw - d - 0.6 + wv * 0.35 * k);
        float3 r = float3(0.0); float ws = 0.0;
        for (int i = 0; i < 6; i++) {
            float fi = float(i);
            float w = exp(-fi * 0.45);
            float2 sp = rp - float2(0.0, fi * (0.35 + d * 0.012));
            r += reflTex.sample(sClamp, float2(sp.x / 390.0, (sp.y - u.scr.x) / u.scr.y)).xyz * w;
            ws += w;
        }
        r /= ws;
        float rough = vn(float2(p.x * 0.03, p.y * 0.12 - t * 0.25));
        float refl = mix(0.78, 0.42, smoothstep(0.0, 160.0, d)) * (0.85 + 0.3 * rough);
        lc += r * refl * float3(0.86, 0.96, 1.05);
        float gl = pow(vn(float2(p.x * 0.05 + t * 0.15, p.y * 0.5 - t * 0.4)), 10.0)
                 * smoothstep(0.0, 30.0, d) * (1.0 - k * 0.5);
        lc += r * gl * 0.7;
    }
    lc += float3(0.5, 0.7, 1.0) * exp(-d * 1.6) * 0.06;
    float fade = 1.0 - smoothstep(150.0, 330.0, d);
    lc += (h21(in.position.xy + fract(t) * 91.0) - 0.5) / 255.0 * 1.5;
    return float4(lc, fade * u.lake);
}

// MARK: - aurora ring walls around the globe (open cylinders, depth tested)

struct RingAurVaryings {
    float4 position [[position]];
    float2 uv;
    float3 n;
    float3 v;
};

struct RingAurUniforms {
    float4x4 modelView;
    float4x4 proj;
    float t;
    float seed;
    float a;
    float gain;
    float hue;
    float circ;
};

// position(3) uv(2): float3 is 16-byte aligned in MSL, so this is 32 bytes
// per vertex (matches the Swift PU mirror)
struct PU {
    float3 pos;
    float2 uv;
};

vertex RingAurVaryings ringAurVertex(uint vid [[vertex_id]],
                                     const device PU *verts [[buffer(0)]],
                                     constant RingAurUniforms &u [[buffer(1)]]) {
    RingAurVaryings out;
    PU vtx = verts[vid];
    float2 auv = vtx.uv;
    out.uv = auv;
    float3 p = vtx.pos;
    float a = auv.x * 6.2832;
    float t = u.t;
    float seed = u.seed;
    float w = 1.0 + 0.035 * sin(a * 3.0 + t * 0.31 + seed) + 0.02 * sin(a * 7.0 - t * 0.52 + seed * 2.0)
            + 0.012 * sin(a * 13.0 + t * 0.8);
    p.xz *= w;
    p.y += 0.035 * sin(a * 2.0 + t * 0.23 + seed);
    if (auv.y > 0.5) p.y += 0.05 * sin(a * 5.0 + t * 0.4 + seed * 3.0);
    out.n = normalize((u.modelView * float4(p.x, 0.0, p.z, 0.0)).xyz);
    float4 mv = u.modelView * float4(p, 1.0);
    out.v = normalize(-mv.xyz);
    out.position = u.proj * mv;
    return out;
}

fragment float4 ringAurFragment(RingAurVaryings in [[stage_in]],
                                constant RingAurUniforms &u [[buffer(1)]]) {
    float q = in.uv.y * 1.25 - 0.1;
    float3 c = curtain(in.uv.x * u.circ + u.seed * 500.0, q, u.t, u.hue);
    c *= 1.0 - smoothstep(0.72, 1.0, in.uv.y);
    float gap = 0.25 + 0.75 * smoothstep(0.18, 0.62, vn(float2(in.uv.x * 9.0 + u.seed, u.t * 0.04 + u.seed)));
    float graze = mix(0.95, 1.8, 1.0 - abs(dot(normalize(in.n), normalize(in.v))));
    c *= gap * graze * u.gain;
    return float4((1.0 - exp(-c * 1.05)) * u.a, 1.0);
}
