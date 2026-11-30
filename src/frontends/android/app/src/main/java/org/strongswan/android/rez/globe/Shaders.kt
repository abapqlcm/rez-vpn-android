/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.globe

import android.opengl.GLES20
import android.util.Log

/** Compiled GLSL program with cached attribute/uniform locations */
class GlProgram(vertex: String, fragment: String, val name: String) {
    val id: Int
    private val attribs = HashMap<String, Int>()
    private val uniforms = HashMap<String, Int>()

    init {
        val vs = compile(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragment)
        id = GLES20.glCreateProgram()
        GLES20.glAttachShader(id, vs)
        GLES20.glAttachShader(id, fs)
        GLES20.glLinkProgram(id)
        val status = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(id)
            GLES20.glDeleteProgram(id)
            throw IllegalStateException("link $name: $log")
        }
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val status = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            Log.e("RezGlobe", "shader $name failed: $log")
            throw IllegalStateException("compile $name: $log")
        }
        return s
    }

    /** looked up once while setting up, cached afterwards (no per frame allocation) */
    fun a(n: String): Int = attribs.getOrPut(n) { GLES20.glGetAttribLocation(id, n) }
    fun u(n: String): Int = uniforms.getOrPut(n) { GLES20.glGetUniformLocation(id, n) }

    fun use() = GLES20.glUseProgram(id)
}

/**
 * GLSL ES 1.00 shaders, ported from the three.js materials of the approved
 * v12 demo (Earth, atmosphere, network links, orbits, HUD, core, route arc).
 */
object Shaders {
    private const val PREC = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
"""

    /* ---------------- Earth: shadow + surface + city lights ---------------- */
    const val EARTH_VS = """
attribute vec3 aPos;
attribute vec3 aNormal;
attribute vec2 aUv;
uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uCamPos;
varying vec2 vUv;
varying vec3 vNW;
varying vec3 vVW;
void main() {
  vUv = aUv;
  vec4 w = uModel * vec4(aPos, 1.0);
  vNW = normalize((uModel * vec4(aNormal, 0.0)).xyz);
  vVW = normalize(uCamPos - w.xyz);
  gl_Position = uViewProj * w;
}
"""

    /*
     * Earth: NASA Blue Marble NG (topography + bathymetry) day map, relief
     * normals from GEBCO/NASA elevation data (east, north, up), real sun
     * lighting with a soft terminator, specular sun glint on water, city
     * lights on the night side, atmospheric in-scattering at the limb and the
     * REZ cyan rim glow on top.
     */
    val EARTH_FS = PREC + """
uniform sampler2D uDay;
uniform sampler2D uNight;
uniform sampler2D uMask;
uniform sampler2D uNormal;
uniform vec3 uL;
uniform vec3 uPole;
uniform float uLit;
uniform float uCloud;
uniform float uCoreA;
uniform float uLights;
uniform float uDots;
uniform float uRelief;
varying vec2 vUv;
varying vec3 vNW;
varying vec3 vVW;
vec3 toLin(vec3 c) { return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), c)); }
vec3 toSrgb(vec3 c) { c = max(c, 0.0); return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), c)); }
void main() {
  vec3 n0 = normalize(vNW);
  vec3 v = normalize(vVW);
  /* relief: tangent space (east, north, up) normal map */
  vec3 n = n0;
  vec3 e = cross(uPole, n0);
  float el = length(e);
  if (el > 0.002) {
    e /= el;
    vec3 no = cross(n0, e);
    vec3 tn = texture2D(uNormal, vUv).xyz * 2.0 - 1.0;
    n = normalize(e * (tn.x * uRelief) + no * (tn.y * uRelief) + n0 * max(tn.z, 0.15));
  }
  vec3 dc = toLin(texture2D(uDay, vUv).rgb);
  vec4 m = texture2D(uMask, vUv);
  float water = smoothstep(0.35, 0.75, m.r);
  float land = 1.0 - water;
  float ndl0 = dot(n0, uL);
  float ndl = dot(n, uL);
  float day = smoothstep(-0.20, 0.30, ndl0);
  float mu = max(dot(n0, v), 0.0);
  float fr = 1.0 - mu;

  /* sun light: relief shading on land and sea floor, soft terminator */
  float diff = max(mix(ndl0, ndl, 0.85), 0.0);
  float wrap = smoothstep(-0.25, 0.6, ndl0);
  float sun = mix(wrap, diff, 0.75);
  vec3 amb = vec3(0.022, 0.035, 0.065);
  vec3 col = dc * (amb + vec3(1.0, 0.985, 0.96) * sun * (1.05 + 0.30 * uLit));
  /* reddening of the sunlight near the terminator */
  col += dc * vec3(0.30, 0.10, 0.0) * exp(-pow(ndl0 * 5.0, 2.0)) * 0.35;

  /* sun glint on water (smooth sphere normal + a little of the sea floor relief) */
  vec3 nw = normalize(mix(n0, n, 0.08));
  vec3 h = normalize(uL + v);
  float nh = max(dot(nw, h), 0.0);
  float spec = pow(nh, 500.0) * 0.9 + pow(nh, 120.0) * 0.07;
  float fresW = 0.02 + 0.98 * pow(fr, 5.0);
  col += vec3(1.0, 0.95, 0.86) * spec * water * day * (0.6 + 0.4 * fresW);
  /* sky reflection on water towards the limb */
  col += vec3(0.05, 0.16, 0.38) * fresW * water * (0.25 + 0.75 * day) * 0.25;

  /* city lights on the night side (faint on the day side) */
  float night = 1.0 - day;
  vec3 lights = toLin(texture2D(uNight, vUv).rgb) * (1.4 + 1.2 * uLit) * uLights;
  col += lights * mix(0.10, 1.0, night * night);
  vec2 cu = vUv * vec2(900.0, 450.0);
  vec2 ci = floor(cu);
  float hh = fract(sin(dot(ci, vec2(127.1, 311.7))) * 43758.5);
  float dotm = step(0.985, hh) * (1.0 - smoothstep(0.04, 0.26, length(fract(cu) - 0.5))) * land;
  col += vec3(0.35, 0.85, 1.0) * dotm * (0.25 + 0.45 * uLit) * uDots * mix(0.5, 1.0, night);

  /* atmosphere: in-scattering towards the limb on the lit side */
  float haze = pow(fr, 2.2);
  col = mix(col, vec3(0.20, 0.48, 1.0) * (0.10 + 0.9 * day), haze * 0.55);
  /* REZ rim glow */
  vec2 g = abs(fract(vUv * vec2(48.0, 24.0)) - 0.5);
  float grid = (1.0 - smoothstep(0.0, 0.035, min(g.x, g.y) * 2.0)) * 0.025 * (0.4 + uLit);
  col += vec3(0.15, 0.5, 1.0) * grid;
  col += vec3(0.08, 0.38, 1.0) * pow(fr, 2.6) * (0.25 + 0.35 * uLit);
  col += vec3(0.55, 0.88, 1.0) * pow(fr, 7.0) * (0.6 + 0.7 * uLit) * (0.45 + 0.55 * day);
  col += vec3(0.04, 0.4, 1.0) * pow(mu, 10.0) * uCoreA * 0.3 + vec3(0.5, 0.9, 1.0) * pow(mu, 90.0) * uCoreA * 0.6;
  gl_FragColor = vec4(toSrgb(col), 1.0);
}
"""

    /* ---------------- Atmosphere (back side shell, breathing) ---------------- */
    const val ATMO_VS = """
attribute vec3 aPos;
attribute vec3 aNormal;
uniform mat4 uView;
uniform mat4 uProj;
varying vec3 vN;
varying vec3 vV;
void main() {
  vN = normalize((uView * vec4(aNormal, 0.0)).xyz);
  vec4 mv = uView * vec4(aPos, 1.0);
  vV = normalize(-mv.xyz);
  gl_Position = uProj * mv;
}
"""

    val ATMO_FS = PREC + """
uniform float uLit;
varying vec3 vN;
varying vec3 vV;
void main() {
  float x = -dot(vN, vV);
  float i = pow(smoothstep(0.0, 0.42, x), 2.2) * (1.0 - smoothstep(0.40, 0.62, x));
  float core = pow(smoothstep(0.36, 0.44, x), 2.0) * (1.0 - smoothstep(0.44, 0.58, x));
  vec3 c = vec3(0.18, 0.55, 1.0) * i * (0.8 + 0.9 * uLit) + vec3(0.45, 0.85, 1.0) * core * (0.25 + 0.45 * uLit);
  gl_FragColor = vec4(c, max(i, core));
}
"""

    /* ---------------- network links on the surface + HUD axis ---------------- */
    const val LINE_VS = """
attribute vec3 aPos;
attribute float aS;
uniform mat4 uMvp;
varying float vS;
void main() {
  vS = aS;
  gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    val LINK_FS = PREC + """
uniform float uA;
uniform float uT;
varying float vS;
void main() {
  float p = 0.6 + 0.9 * pow(fract(vS - uT), 8.0);
  gl_FragColor = vec4(vec3(0.35, 0.85, 1.0) * p * uA * 1.4, p * uA);
}
"""

    val AXIS_FS = PREC + """
uniform float uA;
varying float vS;
void main() {
  float f = 1.0 - vS;
  gl_FragColor = vec4(vec3(0.3, 0.85, 1.0) * f * uA, f * uA);
}
"""

    /* ---------------- ambient particles ---------------- */
    const val PARTICLE_VS = """
attribute vec3 aPos;
attribute float aS;
uniform mat4 uMvp;
uniform float uDpr;
varying float vA;
void main() {
  vA = aS;
  gl_PointSize = (0.6 + aS * 1.6) * uDpr;
  gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    val PARTICLE_FS = PREC + """
uniform float uA;
varying float vA;
void main() {
  float d = length(gl_PointCoord - 0.5);
  if (d > 0.5) discard;
  gl_FragColor = vec4(0.5, 0.8, 1.0, (0.06 + vA * 0.35) * (1.0 - d * 2.0) * uA);
}
"""

    /* ---------------- tubes: orbit paths ---------------- */
    const val TUBE_VS = """
attribute vec3 aPos;
attribute vec3 aNormal;
attribute vec2 aUv;
uniform mat4 uModelView;
uniform mat4 uProj;
varying vec2 vUv;
varying vec3 vN;
varying vec3 vV;
void main() {
  vUv = aUv;
  vN = normalize((uModelView * vec4(aNormal, 0.0)).xyz);
  vec4 mv = uModelView * vec4(aPos, 1.0);
  vV = normalize(-mv.xyz);
  gl_Position = uProj * mv;
}
"""

    val ORBIT_FS = PREC + """
uniform float uT;
uniform float uA;
uniform float uD;
varying vec2 vUv;
varying vec3 vN;
varying vec3 vV;
void main() {
  if (vUv.x > uD) discard;
  float g = 0.45 + 0.55 * pow(fract(vUv.x - uT), 5.0) + 0.25 * pow(fract(vUv.x * 3.0 - uT * 2.0), 12.0);
  float edge = pow(max(dot(vN, vV), 0.0), 0.8);
  gl_FragColor = vec4(vec3(0.3, 0.82, 1.0) * g * uA * 1.6 * edge, g * uA * edge);
}
"""

    /* polar / inclined orbit light lines with comet heads (connected only) */
    val POLAR_FS = PREC + """
uniform float uT;
uniform float uA;
uniform float uDr;
uniform vec3 uColor;
varying vec2 vUv;
varying vec3 vN;
varying vec3 vV;
void main() {
  float d1 = fract(uDr * (uT - vUv.x));
  float d2 = fract(uDr * (uT + 0.5 - vUv.x));
  float tail = exp(-d1 * 5.5) + 0.55 * exp(-d2 * 7.0);
  float e1 = d1 * 90.0; float e2 = d2 * 90.0;
  float hd = exp(-e1 * e1) * 1.6 + exp(-e2 * e2) * 0.9;
  float g = 0.16 + tail * 0.95 + hd;
  float edge = pow(max(dot(vN, vV), 0.0), 0.7);
  vec3 col = mix(uColor, vec3(0.92, 1.0, 1.0), clamp(hd * 0.7, 0.0, 1.0));
  gl_FragColor = vec4(col * g * uA * 1.7 * edge, g * uA * edge);
}
"""

    /* ---------------- route arc Tehran -> server ---------------- */
    val ARC_FS = PREC + """
uniform float uP;
uniform float uT;
uniform float uA;
varying vec2 vUv;
varying vec3 vN;
varying vec3 vV;
void main() {
  float x = vUv.x;
  if (x > uP) discard;
  float base = 0.9 * smoothstep(0.0, 0.06, x);
  float head = exp(-pow((x - uP) * 26.0, 2.0)) * 2.0;
  float flow = 0.9 * pow(0.5 + 0.5 * sin((x * 6.0 - uT * 1.0) * 6.283), 10.0) * smoothstep(0.0, 0.15, uP - x);
  vec3 c = mix(vec3(0.25, 0.85, 1.0), vec3(0.85, 1.0, 1.0), clamp(head + flow * 0.6, 0.0, 1.0)) * 1.4;
  gl_FragColor = vec4(c, (base * 0.9 + head + flow) * uA);
}
"""

    /* soft glow tube around the route arc (wider, faded towards its silhouette) */
    val ARC_GLOW_FS = PREC + """
uniform float uP;
uniform float uT;
uniform float uA;
varying vec2 vUv;
varying vec3 vN;
varying vec3 vV;
void main() {
  float x = vUv.x;
  if (x > uP) discard;
  float e = abs(dot(normalize(vN), normalize(vV)));
  float g = e * e * e;
  float fade = smoothstep(0.0, 0.05, x) * smoothstep(0.0, 0.04, 1.0 - x + 0.04);
  float head = exp(-pow((x - uP) * 12.0, 2.0));
  float flow = pow(0.5 + 0.5 * sin((x * 6.0 - uT * 1.0) * 6.283), 6.0) * smoothstep(0.0, 0.15, uP - x);
  float i = (0.30 + 0.55 * flow + 1.1 * head) * g * fade * uA;
  gl_FragColor = vec4(vec3(0.18, 0.66, 1.0), i);
}
"""

    /* ---------------- flat rings: HUD rings (angular pattern) ---------------- */
    const val RING_VS = """
attribute vec3 aPos;
uniform mat4 uMvp;
varying vec2 vP;
void main() {
  vP = aPos.xy;
  gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    val HUD_FS = PREC + """
uniform float uT;
uniform float uA;
uniform float uDash;
varying vec2 vP;
void main() {
  float ang = atan(vP.y, vP.x) / 6.2831 + 0.5 + uT;
  float d = uDash > 1.0 ? step(0.5, fract(ang * uDash)) : 1.0;
  float arc = 0.25 + 0.75 * smoothstep(0.0, 0.3, abs(fract(ang) - 0.5) * 2.0);
  gl_FragColor = vec4(vec3(0.3, 0.78, 1.0) * d * arc * uA, d * arc * uA);
}
"""

    /** plain colored geometry (core rings, surface pulse rings, HUD ticks) */
    val COLOR_FS = PREC + """
uniform vec4 uColor;
varying vec2 vP;
void main() {
  gl_FragColor = uColor;
}
"""

    /* ---------------- sprites (nodes, markers) as point sprites ---------------- */
    const val SPRITE_VS = """
attribute vec3 aPos;
attribute float aSize;
attribute vec4 aColor;
uniform mat4 uView;
uniform mat4 uProj;
uniform float uProjScale;
uniform float uMaxPoint;
varying vec4 vColor;
void main() {
  vec4 vp = uView * vec4(aPos, 1.0);
  vColor = aColor;
  gl_PointSize = min(aSize * uProjScale / max(-vp.z, 0.01), uMaxPoint);
  gl_Position = uProj * vp;
}
"""

    /** city dots: three.js PointsMaterial size attenuation (size * height/2 / depth) */
    const val DOTS_VS = """
attribute vec3 aPos;
uniform mat4 uModelView;
uniform mat4 uProj;
uniform float uScale;
uniform float uSize;
uniform float uMaxPoint;
varying vec4 vColor;
void main() {
  vec4 vp = uModelView * vec4(aPos, 1.0);
  vColor = vec4(0.624, 0.910, 1.0, 1.0);
  gl_PointSize = min(uSize * uScale / max(-vp.z, 0.01), uMaxPoint);
  gl_Position = uProj * vp;
}
"""

    val SPRITE_FS = PREC + """
uniform sampler2D uGrad;
varying vec4 vColor;
void main() {
  float d = length(gl_PointCoord - 0.5) * 2.0;
  if (d > 1.0) discard;
  vec4 g = texture2D(uGrad, vec2(d, 0.5));
  gl_FragColor = vec4(g.rgb * vColor.rgb, g.a * vColor.a);
}
"""

    /* ---------------- billboard quads (bloom halo, core glow) ---------------- */
    const val BILLBOARD_VS = """
attribute vec2 aCorner;
uniform mat4 uView;
uniform mat4 uProj;
uniform vec3 uCenter;
uniform float uSize;
varying vec2 vC;
void main() {
  vC = aCorner;
  vec4 vp = uView * vec4(uCenter, 1.0);
  vp.xy += aCorner * uSize * 0.5;
  gl_Position = uProj * vp;
}
"""

    val BILLBOARD_FS = PREC + """
uniform sampler2D uGrad;
uniform float uA;
varying vec2 vC;
void main() {
  float d = length(vC);
  if (d > 1.0) discard;
  vec4 g = texture2D(uGrad, vec2(d, 0.5));
  gl_FragColor = vec4(g.rgb, g.a * uA);
}
"""

    /* ---------------- background (CSS radial gradient of the demo) ---------------- */
    const val BG_VS = """
attribute vec2 aCorner;
varying vec2 vUv;
void main() {
  vUv = aCorner * 0.5 + 0.5;
  gl_Position = vec4(aCorner, 0.0, 1.0);
}
"""

    /**
     * radial-gradient(60% 30% at 50% 30%, #082a58 0%, #051a3a 35%, #030d20 65%, #01060f 100%)
     * uSize = screen size in px; y measured from the top.
     */
    val BG_FS = PREC + """
uniform vec2 uSize;
varying vec2 vUv;
void main() {
  vec2 p = vec2(vUv.x, 1.0 - vUv.y) * uSize;
  vec2 c = vec2(0.5, 0.3) * uSize;
  vec2 r = vec2(0.6 * uSize.x, 0.3 * uSize.y);
  float t = length((p - c) / r);
  vec3 c0 = vec3(0.031, 0.165, 0.345);
  vec3 c1 = vec3(0.020, 0.102, 0.227);
  vec3 c2 = vec3(0.012, 0.051, 0.125);
  vec3 c3 = vec3(0.004, 0.024, 0.059);
  vec3 col = t < 0.35 ? mix(c0, c1, t / 0.35) : (t < 0.65 ? mix(c1, c2, (t - 0.35) / 0.3) : mix(c2, c3, clamp((t - 0.65) / 0.35, 0.0, 1.0)));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
