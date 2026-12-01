/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 *
 * Metal port of globe/Shaders.kt.  Same math, same colours, same blending.
 * Matrices are column-major as in GLSL (Metal float4x4 is column-major too),
 * textures are sampled with v = 0 at the top (KTX/JPG are not flipped).
 */

#include <metal_stdlib>
using namespace metal;

// MARK: - shared vertex layouts

struct PNU {               // position(3) normal(3) uv(2), interleaved (8 floats = 32 bytes)
    packed_float3 pos;
    packed_float3 normal;
    packed_float2 uv;
};

struct PS {                // position(3) scalar(1): lines and particles (4 floats = 16 bytes)
    packed_float3 pos;
    float s;
};

struct Sprite {            // x, y, z, size, r, g, b, a: float3 aligned to 16 -> 48 bytes (Swift SpriteData)
    float3 pos;
    float size;
    float4 color;
};

// MARK: - Earth

struct EarthVaryings {
    float4 position [[position]];
    float2 uv;
    float3 nW;
    float3 vW;
};

struct EarthUniforms {
    float4x4 model;
    float4x4 viewProj;
    float3 camPos;
    float lit;
    float cloud;
    float coreA;
    float lights;
    float dots;
    float relief;
    float3 l;
    float3 pole;
};

vertex EarthVaryings earthVertex(uint vid [[vertex_id]],
                                 const device PNU *verts [[buffer(0)]],
                                 constant EarthUniforms &u [[buffer(1)]]) {
    EarthVaryings out;
    PNU v = verts[vid];
    out.uv = v.uv;
    float4 w = u.model * float4(v.pos, 1.0);
    out.nW = normalize((u.model * float4(v.normal, 0.0)).xyz);
    out.vW = normalize(u.camPos - w.xyz);
    out.position = u.viewProj * w;
    return out;
}

static inline float3 toLin(float3 c) {
    return mix(c / 12.92, pow((c + 0.055) / 1.055, float3(2.4)), step(float3(0.04045), c));
}

static inline float3 toSrgb(float3 c) {
    c = max(c, 0.0);
    return mix(c * 12.92, 1.055 * pow(c, float3(1.0 / 2.4)) - 0.055, step(float3(0.0031308), c));
}

fragment float4 earthFragment(EarthVaryings in [[stage_in]],
                              constant EarthUniforms &u [[buffer(1)]],
                              texture2d<float> dayTex [[texture(0)]],
                              texture2d<float> nightTex [[texture(1)]],
                              texture2d<float> maskTex [[texture(2)]],
                              texture2d<float> normalTex [[texture(3)]]) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::repeat);
    constexpr sampler sClamp(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float3 n0 = normalize(in.nW);
    float3 v = normalize(in.vW);
    // relief: tangent space (east, north, up) normal map
    float3 n = n0;
    float3 e = cross(u.pole, n0);
    float el = length(e);
    if (el > 0.002) {
        e /= el;
        float3 no = cross(n0, e);
        float3 tn = normalTex.sample(s, in.uv).xyz * 2.0 - 1.0;
        n = normalize(e * (tn.x * u.relief) + no * (tn.y * u.relief) + n0 * max(tn.z, 0.15));
    }
    float3 dc = toLin(dayTex.sample(s, in.uv).xyz);
    float4 m = maskTex.sample(sClamp, in.uv);
    float water = smoothstep(0.35, 0.75, m.r);
    float land = 1.0 - water;
    float ndl0 = dot(n0, u.l);
    float ndl = dot(n, u.l);
    float day = smoothstep(-0.20, 0.30, ndl0);
    float mu = max(dot(n0, v), 0.0);
    float fr = 1.0 - mu;

    // sun light: relief shading on land and sea floor, soft terminator
    float diff = max(mix(ndl0, ndl, 0.85), 0.0);
    float wrap = smoothstep(-0.25, 0.6, ndl0);
    float sun = mix(wrap, diff, 0.75);
    float3 amb = float3(0.022, 0.035, 0.065);
    float3 col = dc * (amb + float3(1.0, 0.985, 0.96) * sun * (1.05 + 0.30 * u.lit));
    // reddening of the sunlight near the terminator
    col += dc * float3(0.30, 0.10, 0.0) * exp(-pow(ndl0 * 5.0, 2.0)) * 0.35;

    // sun glint on water (smooth sphere normal + a little of the sea floor relief)
    float3 nw = normalize(mix(n0, n, 0.08));
    float3 h = normalize(u.l + v);
    float nh = max(dot(nw, h), 0.0);
    float spec = pow(nh, 500.0) * 0.9 + pow(nh, 120.0) * 0.07;
    float fresW = 0.02 + 0.98 * pow(fr, 5.0);
    col += float3(1.0, 0.95, 0.86) * spec * water * day * (0.6 + 0.4 * fresW);
    // sky reflection on water towards the limb
    col += float3(0.05, 0.16, 0.38) * fresW * water * (0.25 + 0.75 * day) * 0.25;

    // city lights on the night side (faint on the day side)
    float night = 1.0 - day;
    float3 lights = toLin(nightTex.sample(s, in.uv).xyz) * (1.4 + 1.2 * u.lit) * u.lights;
    col += lights * mix(0.10, 1.0, night * night);
    float2 cu = in.uv * float2(900.0, 450.0);
    float2 ci = floor(cu);
    float hh = fract(sin(dot(ci, float2(127.1, 311.7))) * 43758.5);
    float dotm = step(0.985, hh) * (1.0 - smoothstep(0.04, 0.26, length(fract(cu) - 0.5))) * land;
    col += float3(0.35, 0.85, 1.0) * dotm * (0.25 + 0.45 * u.lit) * u.dots * mix(0.5, 1.0, night);

    // atmosphere: in-scattering towards the limb on the lit side
    float haze = pow(fr, 2.2);
    col = mix(col, float3(0.20, 0.48, 1.0) * (0.10 + 0.9 * day), haze * 0.55);
    // REZ rim glow
    float2 g = abs(fract(in.uv * float2(48.0, 24.0)) - 0.5);
    float grid = (1.0 - smoothstep(0.0, 0.035, min(g.x, g.y) * 2.0)) * 0.025 * (0.4 + u.lit);
    col += float3(0.15, 0.5, 1.0) * grid;
    col += float3(0.08, 0.38, 1.0) * pow(fr, 2.6) * (0.25 + 0.35 * u.lit);
    col += float3(0.55, 0.88, 1.0) * pow(fr, 7.0) * (0.6 + 0.7 * u.lit) * (0.45 + 0.55 * day);
    col += float3(0.04, 0.4, 1.0) * pow(mu, 10.0) * u.coreA * 0.3
         + float3(0.5, 0.9, 1.0) * pow(mu, 90.0) * u.coreA * 0.6;
    return float4(toSrgb(col), 1.0);
}


// MARK: - Atmosphere (back side shell, breathing)

struct AtmoUniforms {
    float4x4 view;
    float4x4 proj;
    float lit;
};

struct AtmoVaryings {
    float4 position [[position]];
    float3 n;
    float3 v;
};

vertex AtmoVaryings atmoVertex(uint vid [[vertex_id]],
                               const device PNU *verts [[buffer(0)]],
                               constant AtmoUniforms &u [[buffer(1)]]) {
    AtmoVaryings out;
    PNU v = verts[vid];
    out.n = normalize((u.view * float4(v.normal, 0.0)).xyz);
    float4 mv = u.view * float4(v.pos, 1.0);
    out.v = normalize(-mv.xyz);
    out.position = u.proj * mv;
    return out;
}

fragment float4 atmoFragment(AtmoVaryings in [[stage_in]],
                             constant AtmoUniforms &u [[buffer(1)]]) {
    float x = -dot(in.n, in.v);
    float i = pow(smoothstep(0.0, 0.42, x), 2.2) * (1.0 - smoothstep(0.40, 0.62, x));
    float core = pow(smoothstep(0.36, 0.44, x), 2.0) * (1.0 - smoothstep(0.44, 0.58, x));
    float3 c = float3(0.18, 0.55, 1.0) * i * (0.8 + 0.9 * u.lit)
             + float3(0.45, 0.85, 1.0) * core * (0.25 + 0.45 * u.lit);
    return float4(c, max(i, core));
}

// MARK: - lines (network links + HUD axis)

struct LineVaryings {
    float4 position [[position]];
    float s;
};

struct SimpleUniforms {
    float4x4 mvp;
    float a;
    float t;
    float dash;
    float4 color;
};

vertex LineVaryings lineVertex(uint vid [[vertex_id]],
                               const device PS *verts [[buffer(0)]],
                               constant SimpleUniforms &u [[buffer(1)]]) {
    LineVaryings out;
    PS v = verts[vid];
    out.s = v.s;
    out.position = u.mvp * float4(v.pos, 1.0);
    return out;
}

fragment float4 linkFragment(LineVaryings in [[stage_in]],
                             constant SimpleUniforms &u [[buffer(1)]]) {
    float p = 0.6 + 0.9 * pow(fract(in.s - u.t), 8.0);
    return float4(float3(0.35, 0.85, 1.0) * p * u.a * 1.4, p * u.a);
}

fragment float4 axisFragment(LineVaryings in [[stage_in]],
                             constant SimpleUniforms &u [[buffer(1)]]) {
    float f = 1.0 - in.s;
    return float4(float3(0.3, 0.85, 1.0) * f * u.a, f * u.a);
}

// MARK: - ambient particles (point sprites)

struct ParticleUniforms {
    float4x4 mvp;
    float dpr;
    float a;
};

struct ParticleVaryings {
    float4 position [[position]];
    float a;
    float pointSize [[point_size]];
};

vertex ParticleVaryings particleVertex(uint vid [[vertex_id]],
                                       const device PS *verts [[buffer(0)]],
                                       constant ParticleUniforms &u [[buffer(1)]]) {
    ParticleVaryings out;
    PS v = verts[vid];
    out.a = v.s;
    out.pointSize = (0.6 + v.s * 1.6) * u.dpr;
    out.position = u.mvp * float4(v.pos, 1.0);
    return out;
}

fragment float4 particleFragment(ParticleVaryings in [[stage_in]],
                                 float2 pointCoord [[point_coord]],
                                 constant ParticleUniforms &u [[buffer(1)]]) {
    float d = length(pointCoord - 0.5);
    if (d > 0.5) discard_fragment();
    return float4(0.5, 0.8, 1.0, (0.06 + in.a * 0.35) * (1.0 - d * 2.0) * u.a);
}

// MARK: - tubes: orbit paths, polar lines, route arc

struct TubeVaryings {
    float4 position [[position]];
    float2 uv;
    float3 n;
    float3 v;
};

struct TubeUniforms {
    float4x4 modelView;
    float4x4 proj;
    float t;
    float a;
    float d;
    float dr;
    float3 color;
};

vertex TubeVaryings tubeVertex(uint vid [[vertex_id]],
                               const device PNU *verts [[buffer(0)]],
                               constant TubeUniforms &u [[buffer(1)]]) {
    TubeVaryings out;
    PNU v = verts[vid];
    out.uv = v.uv;
    out.n = normalize((u.modelView * float4(v.normal, 0.0)).xyz);
    float4 mv = u.modelView * float4(v.pos, 1.0);
    out.v = normalize(-mv.xyz);
    out.position = u.proj * mv;
    return out;
}

fragment float4 orbitFragment(TubeVaryings in [[stage_in]],
                              constant TubeUniforms &u [[buffer(1)]]) {
    if (in.uv.x > u.d) discard_fragment();
    float g = 0.45 + 0.55 * pow(fract(in.uv.x - u.t), 5.0)
            + 0.25 * pow(fract(in.uv.x * 3.0 - u.t * 2.0), 12.0);
    float edge = pow(max(dot(in.n, in.v), 0.0), 0.8);
    return float4(float3(0.3, 0.82, 1.0) * g * u.a * 1.6 * edge, g * u.a * edge);
}

fragment float4 polarFragment(TubeVaryings in [[stage_in]],
                              constant TubeUniforms &u [[buffer(1)]]) {
    float d1 = fract(u.dr * (u.t - in.uv.x));
    float d2 = fract(u.dr * (u.t + 0.5 - in.uv.x));
    float tail = exp(-d1 * 5.5) + 0.55 * exp(-d2 * 7.0);
    float e1 = d1 * 90.0; float e2 = d2 * 90.0;
    float hd = exp(-e1 * e1) * 1.6 + exp(-e2 * e2) * 0.9;
    float g = 0.16 + tail * 0.95 + hd;
    float edge = pow(max(dot(in.n, in.v), 0.0), 0.7);
    float3 col = mix(u.color, float3(0.92, 1.0, 1.0), clamp(hd * 0.7, 0.0, 1.0));
    return float4(col * g * u.a * 1.7 * edge, g * u.a * edge);
}

// route arc Tehran -> server
fragment float4 arcFragment(TubeVaryings in [[stage_in]],
                            constant TubeUniforms &u [[buffer(1)]]) {
    float x = in.uv.x;
    if (x > u.d) discard_fragment();                       // u.d = arc progress uP
    float base = 0.9 * smoothstep(0.0, 0.06, x);
    float head = exp(-pow((x - u.d) * 26.0, 2.0)) * 2.0;
    float flow = 0.9 * pow(0.5 + 0.5 * sin((x * 6.0 - u.t) * 6.283), 10.0)
               * smoothstep(0.0, 0.15, u.d - x);
    float3 c = mix(float3(0.25, 0.85, 1.0), float3(0.85, 1.0, 1.0),
                   clamp(head + flow * 0.6, 0.0, 1.0)) * 1.4;
    return float4(c, (base * 0.9 + head + flow) * u.a);
}

// soft glow tube around the route arc (wider, faded towards its silhouette)
fragment float4 arcGlowFragment(TubeVaryings in [[stage_in]],
                                constant TubeUniforms &u [[buffer(1)]]) {
    float x = in.uv.x;
    if (x > u.d) discard_fragment();                       // u.d = arc progress uP
    float e = abs(dot(normalize(in.n), normalize(in.v)));
    float g = e * e * e;
    float fade = smoothstep(0.0, 0.05, x) * smoothstep(0.0, 0.04, 1.0 - x + 0.04);
    float head = exp(-pow((x - u.d) * 12.0, 2.0));
    float flow = pow(0.5 + 0.5 * sin((x * 6.0 - u.t) * 6.283), 6.0)
               * smoothstep(0.0, 0.15, u.d - x);
    float i = (0.30 + 0.55 * flow + 1.1 * head) * g * fade * u.a;
    return float4(float3(0.18, 0.66, 1.0), i);
}

// MARK: - flat rings: HUD rings (angular pattern), plain colour

struct RingVaryings {
    float4 position [[position]];
    float2 p;
};

vertex RingVaryings ringVertex(uint vid [[vertex_id]],
                               const device packed_float3 *verts [[buffer(0)]],
                               constant SimpleUniforms &u [[buffer(1)]]) {
    RingVaryings out;
    float3 v = verts[vid];
    out.p = v.xy;
    out.position = u.mvp * float4(v, 1.0);
    return out;
}

fragment float4 hudFragment(RingVaryings in [[stage_in]],
                            constant SimpleUniforms &u [[buffer(1)]]) {
    float ang = atan2(in.p.y, in.p.x) / 6.2831 + 0.5 + u.t;
    float d = u.dash > 1.0 ? step(0.5, fract(ang * u.dash)) : 1.0;
    float arc = 0.25 + 0.75 * smoothstep(0.0, 0.3, abs(fract(ang) - 0.5) * 2.0);
    return float4(float3(0.3, 0.78, 1.0) * d * arc * u.a, d * arc * u.a);
}

// plain colored geometry (core rings, surface pulse rings, HUD ticks)
fragment float4 colorFragment(RingVaryings in [[stage_in]],
                              constant SimpleUniforms &u [[buffer(1)]]) {
    return u.color;
}

// MARK: - sprites (nodes, markers) as point sprites + city dots

struct SpriteVaryings {
    float4 position [[position]];
    float4 color;
    float pointSize [[point_size]];
};

struct SpriteUniforms {
    float4x4 view;
    float4x4 proj;
    float projScale;
    float maxPoint;
};

vertex SpriteVaryings spriteVertex(uint vid [[vertex_id]],
                                   const device Sprite *verts [[buffer(0)]],
                                   constant SpriteUniforms &u [[buffer(1)]]) {
    SpriteVaryings out;
    Sprite v = verts[vid];
    float4 vp = u.view * float4(v.pos, 1.0);
    out.color = v.color;
    out.pointSize = min(v.size * u.projScale / max(-vp.z, 0.01), u.maxPoint);
    out.position = u.proj * vp;
    return out;
}

// city dots: three.js PointsMaterial size attenuation (size * height/2 / depth)
struct DotsUniforms {
    float4x4 modelView;
    float4x4 proj;
    float scale;
    float size;
    float maxPoint;
};

vertex SpriteVaryings dotsVertex(uint vid [[vertex_id]],
                                 const device packed_float3 *verts [[buffer(0)]],
                                 constant DotsUniforms &u [[buffer(1)]]) {
    SpriteVaryings out;
    float3 p = verts[vid];
    out.color = float4(0.624, 0.910, 1.0, 1.0);
    float4 vp = u.modelView * float4(p, 1.0);
    out.pointSize = min(u.size * u.scale / max(-vp.z, 0.01), u.maxPoint);
    out.position = u.proj * vp;
    return out;
}

fragment float4 spriteFragment(SpriteVaryings in [[stage_in]],
                               float2 pointCoord [[point_coord]],
                               texture2d<float> gradTex [[texture(0)]]) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float d = length(pointCoord - 0.5) * 2.0;
    if (d > 1.0) discard_fragment();
    float4 g = gradTex.sample(s, float2(d, 0.5));
    return float4(g.rgb * in.color.rgb, g.a * in.color.a);
}

// MARK: - billboard quads (bloom halo, core glow)

struct BillboardUniforms {
    float4x4 view;
    float4x4 proj;
    float3 center;
    float size;
    float a;
};

struct BillboardVaryings {
    float4 position [[position]];
    float2 c;
};

vertex BillboardVaryings billboardVertex(uint vid [[vertex_id]],
                                         const device packed_float2 *quad [[buffer(0)]],
                                         constant BillboardUniforms &u [[buffer(1)]]) {
    BillboardVaryings out;
    out.c = quad[vid];
    float4 vp = u.view * float4(u.center, 1.0);
    vp.xy += quad[vid] * u.size * 0.5;
    out.position = u.proj * vp;
    return out;
}

fragment float4 billboardFragment(BillboardVaryings in [[stage_in]],
                                  texture2d<float> gradTex [[texture(0)]],
                                  constant BillboardUniforms &u [[buffer(1)]]) {
    constexpr sampler s(mag_filter::linear, min_filter::linear, address::clamp_to_edge);
    float d = length(in.c);
    if (d > 1.0) discard_fragment();
    float4 g = gradTex.sample(s, float2(d, 0.5));
    return float4(g.rgb, g.a * u.a);
}

// MARK: - background (CSS radial gradient of the demo)

struct BgVaryings {
    float4 position [[position]];
    float2 uv;
};

vertex BgVaryings bgVertex(uint vid [[vertex_id]],
                           const device packed_float2 *quad [[buffer(0)]]) {
    BgVaryings out;
    float2 c = quad[vid];
    out.uv = c * 0.5 + 0.5;
    out.position = float4(c, 0.0, 1.0);
    return out;
}

/*
 * radial-gradient(60% 30% at 50% 30%, #082a58 0%, #051a3a 35%, #030d20 65%, #01060f 100%)
 * uSize = screen size in px; y measured from the top.
 */
fragment float4 bgFragment(BgVaryings in [[stage_in]],
                           constant float2 &uSize [[buffer(0)]]) {
    float2 p = float2(in.uv.x, 1.0 - in.uv.y) * uSize;
    float2 c = float2(0.5, 0.3) * uSize;
    float2 r = float2(0.6 * uSize.x, 0.3 * uSize.y);
    float t = length((p - c) / r);
    float3 c0 = float3(0.031, 0.165, 0.345);
    float3 c1 = float3(0.020, 0.102, 0.227);
    float3 c2 = float3(0.012, 0.051, 0.125);
    float3 c3 = float3(0.004, 0.024, 0.059);
    float3 col = t < 0.35 ? mix(c0, c1, t / 0.35)
               : (t < 0.65 ? mix(c1, c2, (t - 0.35) / 0.3)
                           : mix(c2, c3, clamp((t - 0.65) / 0.35, 0.0, 1.0)));
    return float4(col, 1.0);
}
