/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.globe

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Level of the connected aurora scene for the Compose UI (neon card borders,
 * SECURE pill): 0 = hidden, 1 = fully revealed.  Written by the GL thread.
 */
object SceneSignal {
    @Volatile var level = 0f
}

/** small framebuffer object with a colour texture (and optional depth buffer) */
class Fbo(val w: Int, val h: Int, depth: Boolean) {
    val tex: Int
    val fb: Int
    private val rb: Int

    init {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        tex = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glGenFramebuffers(1, ids, 0)
        fb = ids[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fb)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        if (depth) {
            GLES20.glGenRenderbuffers(1, ids, 0)
            rb = ids[0]
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, rb)
            GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, w, h)
            GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, rb)
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)
        } else rb = 0
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            delete()
            throw IllegalStateException("framebuffer incomplete 0x${Integer.toHexString(status)}")
        }
    }

    fun delete() {
        GLES20.glDeleteFramebuffers(1, intArrayOf(fb), 0)
        GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
        if (rb != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(rb), 0)
    }
}

/**
 * The connected scene of demo v14, drawn with the globe renderer's GL
 * context: cosmic sky, moon, aurora curtains, snowy mountains, sun flare,
 * aurora ring walls around the globe and a lake reflecting the scene.
 * Low power: everything static, no rings, no reflection.
 *
 * Optimised pipeline (approved "Optimized" v14, demo4/v14_opt.html):
 *  - nebula + the three dense star layers are baked ONCE into a full
 *    resolution texture (re-baked only when the surface size / slot changes,
 *    freed on low memory); only the sparse sparkle stars animate
 *  - sky aurora curtains render at 1/4 resolution per axis, bilinear upscale
 *  - the lake's reflection source renders at 1/4 resolution per axis,
 *    scissored to the strip the lake actually reflects, every other frame
 *
 * 2D passes are laid out in the demo's units: the screen is 390 units wide,
 * y runs down, the top of the globe slot is at y = 84 and the waterline is
 * 22 units below the slot.
 */
class AuroraScene(private val assets: AssetManager, val lowPower: Boolean) {
    private val TAG = "RezAurora"

    private lateinit var pNeb: GlProgram
    private lateinit var pAur: GlProgram
    private lateinit var pSky: GlProgram
    private lateinit var pMtn: GlProgram
    private lateinit var pFlare: GlProgram
    private lateinit var pLake: GlProgram
    private var pRing: GlProgram? = null
    private lateinit var quad: Mesh
    private val ringMeshes = arrayOfNulls<Mesh>(3)

    private var texMoon = 0
    private var texMtn = 0
    /** baked static sky: nebula + dense stars (full resolution) */
    private var stat: Fbo? = null
    private var aur: Fbo? = null
    private var refl: Fbo? = null
    private var bakedKey = ""
    private var aurBaked = false
    /** reflection rendered at least once into the current target */
    private var reflValid = false
    private var reflFrame = 0

    /* layout (demo units) */
    private var sw = 1
    private var sh = 1
    /** px per demo unit */
    private var u = 1f
    /** demo y of the surface's top row */
    var yOff = 0f
        private set
    /** screen height in demo units */
    private var hs = 844f
    /** waterline */
    var yw = 462f
        private set
    private val fp = FloatArray(2)
    private val clip = FloatArray(4)
    private val world = floatArrayOf(-0.707f * 1.005f, 0.707f * 1.005f, 0f, 1f)

    /* reveal levels */
    var raw = GlobeClock.sceneRaw
        private set
    var sky = 0f
        private set
    var aurA = 0f
        private set
    var ring = 0f
        private set
    var land = 0f
        private set
    /** scene time (s), wrapped so float precision stays fine in the shaders */
    var time = 0.0
        private set

    /* aurora rings: radius, height, rx, rz, speed, gain, hue, seed */
    private val ringP = arrayOf(
        floatArrayOf(1.43f, 0.42f, 0.33f, 0.17f, 0.05f, 0.72f, 0f, 1.3f),
        floatArrayOf(1.57f, 0.34f, 0.27f, 0.11f, -0.035f, 0.55f, 0.18f, 4.1f),
        floatArrayOf(1.29f, 0.26f, 0.40f, 0.23f, 0.07f, 0.42f, 0.08f, 7.7f)
    )
    private val ringBase = Array(3) { FloatArray(16) }
    private val ringModel = FloatArray(16)
    private val mv = FloatArray(16)

    fun setup(quadMesh: Mesh) {
        quad = quadMesh
        pNeb = GlProgram(SceneShaders.FULL_VS, SceneShaders.NEBULA_FS, "nebula")
        pAur = GlProgram(SceneShaders.FULL_VS, SceneShaders.AURORA_FS, "aurora")
        pSky = GlProgram(SceneShaders.FULL_VS, SceneShaders.SKY_FS, "sky")
        pMtn = GlProgram(SceneShaders.RECT_VS, SceneShaders.MOUNTAINS_FS, "mountains")
        pFlare = GlProgram(SceneShaders.RECT_VS, SceneShaders.FLARE_FS, "flare")
        pLake = GlProgram(SceneShaders.RECT_VS, SceneShaders.LAKE_FS, "lake")
        if (!lowPower) {
            pRing = GlProgram(SceneShaders.RING_AUR_VS, SceneShaders.RING_AUR_FS, "aurora ring")
            for (i in 0 until 3) {
                ringMeshes[i] = cylinder(ringP[i][0], ringP[i][1], 900)
                GlMath.matFromEulerXYZ(ringBase[i], ringP[i][2], 0f, ringP[i][3])
            }
        }
        texMoon = loadRgb("scene/moon_512.jpg")
        texMtn = loadStraightRgba("scene/mountains_1024.webp")
        stat = null; aur = null; refl = null
        bakedKey = ""
        aurBaked = false
        reflValid = false
    }

    /**
     * Free the offscreen targets (baked sky, aurora, reflection); they are
     * re-created and re-baked on the next visible frame.  GL thread only.
     */
    fun releaseTargets() {
        stat?.delete(); aur?.delete(); refl?.delete()
        stat = null; aur = null; refl = null
        bakedKey = ""
        aurBaked = false
        reflValid = false
    }

    /* ------------------------------------------------------------------ */

    /**
     * Advance the reveal.  [target] = connected and the route arc has (about)
     * landed.  The whole reveal takes [revealSec].
     */
    fun update(dt: Float, target: Boolean, revealSec: Float, hideSec: Float) {
        raw = if (target) min(1f, raw + dt / revealSec) else max(0f, raw - dt / hideSec)
        GlobeClock.sceneRaw = raw
        val s = raw
        sky = ss(GlMath.lin(s, 0f, 0.70f))
        aurA = ss(GlMath.lin(s, 0.08f, 0.82f))
        ring = if (lowPower) 0f else ss(GlMath.lin(s, 0.15f, 0.92f))
        land = ss(GlMath.lin(s, 0.25f, 1f))
        time = if (raw > 0f) (time + dt) % 2400.0 else 0.0
        SceneSignal.level = s
        /* hidden again: give the offscreen memory back */
        if (raw <= 0f && stat != null) releaseTargets()
    }

    val visible: Boolean get() = raw > 0f

    private fun ss(x: Float) = x * x * (3f - 2f * x)

    private companion object {
        /** sky aurora target, per axis */
        const val AUR_SCALE = 0.25f
        /** lake reflection target, per axis */
        const val REFL_SCALE = 0.25f
        /** reflected strip around the waterline (demo units): the lake reads
            up to ~355 units above it (330 fade + ripple blur taps) */
        const val REFL_BAND_UP = 370f
        const val REFL_BAND_DOWN = 4f
    }

    /** layout of the 2D layers from the globe slot; flare from the projection */
    fun layout(surfaceW: Int, surfaceH: Int, slotTop: Float, slotH: Float, viewProj: FloatArray) {
        if (surfaceW != sw || surfaceH != sh) releaseTargets()
        sw = surfaceW; sh = surfaceH
        u = sw / 390f
        yOff = 84f - slotTop / u
        hs = sh / u
        yw = 84f + slotH / u + 22f
        Matrix.multiplyMV(clip, 0, viewProj, 0, world, 0)
        val w = if (abs(clip[3]) < 1e-5f) 1f else clip[3]
        val nx = clip[0] / w; val ny = clip[1] / w
        fp[0] = (nx * 0.5f + 0.5f) * 390f
        fp[1] = (1f - (ny * 0.5f + 0.5f)) * hs + yOff
    }

    private fun ensureTargets() {
        if (stat == null) {
            stat = Fbo(sw, sh, false)
            aur = Fbo(max(1, (sw * AUR_SCALE).roundToInt()), max(1, (sh * AUR_SCALE).roundToInt()), false)
            if (!lowPower) refl = Fbo(max(1, (sw * REFL_SCALE).roundToInt()), max(1, (sh * REFL_SCALE).roundToInt()), true)
            reflValid = false
        }
    }

    /**
     * Offscreen passes before the main frame: static sky bake (when the
     * layout changes), aurora curtains (every frame; once in low power mode).
     * Leaves framebuffer 0 bound with the full viewport.
     */
    fun prepare() {
        if (!visible) return
        ensureTargets()
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDepthMask(false)
        val key = "$sw x $sh @ ${(yOff * 2f).roundToInt()}"
        if (key != bakedKey) {
            bakedKey = key
            aurBaked = false
            reflValid = false
            val f = stat!!
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f.fb)
            GLES20.glViewport(0, 0, f.w, f.h)
            pNeb.use()
            mapUniforms(pNeb, f.w, f.h)
            fullQuad(pNeb)
        }
        if (aurA > 0f && (!lowPower || !aurBaked)) {
            aurBaked = true
            val f = aur!!
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f.fb)
            GLES20.glViewport(0, 0, f.w, f.h)
            pAur.use()
            mapUniforms(pAur, f.w, f.h)
            GLES20.glUniform1f(pAur.u("uT"), if (lowPower) 20f else time.toFloat())
            fullQuad(pAur)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, sw, sh)
        GLES20.glDepthMask(true)
    }

    /**
     * Reflection source due this frame (lake ripples sample it): every
     * other frame, and whenever the target has no valid content yet.
     * Call once per frame, after [prepare].
     */
    fun reflectionDue(): Boolean {
        if (lowPower || !visible || land <= 0f || refl == null) return false
        reflFrame++
        return !reflValid || (reflFrame and 1) == 0
    }

    /**
     * Bind the reflection target, scissored to the reflected strip (demo y
     * from the waterline up to the farthest row the lake samples), cleared;
     * draw sky + mountains (opaque order).
     */
    fun beginReflection() {
        val f = refl ?: return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f.fb)
        GLES20.glViewport(0, 0, f.w, f.h)
        /* target rows: row 0 = bottom of the screen; demo y grows downwards */
        val pxPerUnit = f.h / hs
        val yTop = yw - REFL_BAND_UP
        val yBot = yw + REFL_BAND_DOWN
        val r0 = max(0, ((yOff + hs - yBot) * pxPerUnit).toInt() - 1)
        val r1 = min(f.h, kotlin.math.ceil((yOff + hs - yTop) * pxPerUnit).toInt() + 2)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        GLES20.glScissor(0, r0, f.w, max(1, r1 - r0))
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_BLEND)
        drawSky(f.w, f.h)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        drawMountains(f.w, f.h)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    fun endReflection() {
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        reflValid = true
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, sw, sh)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
    }

    /* ------------------------------------------------------------------ */
    /* main surface                                                        */

    /**
     * Mountains and sky composited UNDER what was drawn so far (destination
     * alpha = coverage), at depth 1 so the opaque Earth is skipped.
     */
    fun drawUnder() {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE_MINUS_DST_ALPHA, GLES20.GL_ONE)
        if (land > 0f) drawMountains(sw, sh)
        drawSky(sw, sh)
    }

    /** sky (opaque) then mountains over it, for surfaces without alpha */
    fun drawBehind() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        drawSky(sw, sh)
        if (land > 0f) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            drawMountains(sw, sh)
        }
    }

    /** sun flare (additive) and the lake (mixed over the frame), on top */
    fun drawOver() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glEnable(GLES20.GL_BLEND)
        if (sky > 0f) {
            GLES20.glBlendFuncSeparate(GLES20.GL_ONE, GLES20.GL_ONE, GLES20.GL_ZERO, GLES20.GL_ONE)
            pFlare.use()
            rectUniforms(pFlare, fp[0] - 260f, fp[1] - 160f, fp[0] + 260f, fp[1] + 160f)
            mapUniforms(pFlare, sw, sh)
            GLES20.glUniform1f(pFlare.u("uT"), time.toFloat())
            GLES20.glUniform1f(pFlare.u("uFlare"), sky)
            GLES20.glUniform2f(pFlare.u("uFp"), fp[0], fp[1])
            fullQuad(pFlare)
        }
        if (land > 0f) {
            GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ZERO, GLES20.GL_ONE)
            pLake.use()
            rectUniforms(pLake, 0f, yw, 390f, min(yw + 332f, yOff + hs + 1f))
            mapUniforms(pLake, sw, sh)
            GLES20.glUniform1f(pLake.u("uT"), time.toFloat())
            GLES20.glUniform1f(pLake.u("uLake"), land)
            GLES20.glUniform1f(pLake.u("uYW"), yw)
            GLES20.glUniform2f(pLake.u("uScr"), yOff, hs)
            val r = if (reflValid) refl else null
            GLES20.glUniform1f(pLake.u("uReflOn"), if (r != null) 1f else 0f)
            bind(0, r?.tex ?: texMoon, pLake.u("uRefl"))
            fullQuad(pLake)
        }
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    /**
     * Aurora ring walls (additive colour, destination alpha untouched),
     * depth tested against the Earth.  Call with depth test enabled.
     */
    fun drawRings(view: FloatArray, proj: FloatArray) {
        val p = pRing ?: return
        if (ring <= 0.002f) return
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glDepthMask(false)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFuncSeparate(GLES20.GL_ONE, GLES20.GL_ONE, GLES20.GL_ZERO, GLES20.GL_ONE)
        p.use()
        GLES20.glUniformMatrix4fv(p.u("uProj"), 1, false, proj, 0)
        val t = time.toFloat()
        GLES20.glUniform1f(p.u("uT"), t)
        GLES20.glUniform1f(p.u("uA"), ring)
        for (i in 0 until 3) {
            val m = ringMeshes[i] ?: continue
            val rp = ringP[i]
            System.arraycopy(ringBase[i], 0, ringModel, 0, 16)
            Matrix.rotateM(ringModel, 0, Math.toDegrees((t * rp[4]).toDouble()).toFloat(), 0f, 1f, 0f)
            Matrix.multiplyMM(mv, 0, view, 0, ringModel, 0)
            GLES20.glUniformMatrix4fv(p.u("uModelView"), 1, false, mv, 0)
            GLES20.glUniform1f(p.u("uSeed"), rp[7])
            GLES20.glUniform1f(p.u("uGain"), rp[5])
            GLES20.glUniform1f(p.u("uHue"), rp[6])
            GLES20.glUniform1f(p.u("uCirc"), rp[0] * GlMath.TAU * 129f)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, m.vbo)
            val aPos = p.a("aPos"); val aUv = p.a("aUv")
            attrib(aPos, 3, 5, 0)
            attrib(aUv, 2, 5, 3)
            m.draw()
            if (aPos >= 0) GLES20.glDisableVertexAttribArray(aPos)
            if (aUv >= 0) GLES20.glDisableVertexAttribArray(aUv)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
    }

    /* ------------------------------------------------------------------ */

    private fun drawSky(tw: Int, th: Int) {
        pSky.use()
        mapUniforms(pSky, tw, th)
        GLES20.glUniform1f(pSky.u("uT"), time.toFloat())
        GLES20.glUniform1f(pSky.u("uTw"), if (lowPower) 0f else 1f)
        GLES20.glUniform1f(pSky.u("uSky"), sky)
        GLES20.glUniform1f(pSky.u("uAur"), aurA)
        GLES20.glUniform1f(pSky.u("uMoonA"), sky)
        GLES20.glUniform2f(pSky.u("uMoonC"), 336f, 124f)
        bind(0, stat?.tex ?: texMoon, pSky.u("uStat"))
        bind(1, aur?.tex ?: texMoon, pSky.u("uAurT"))
        bind(2, texMoon, pSky.u("uMoon"))
        fullQuad(pSky)
    }

    private fun drawMountains(tw: Int, th: Int) {
        pMtn.use()
        rectUniforms(pMtn, -14f, yw - 418f * 434f / 1024f - 1f, 404f, yw + 1f)
        mapUniforms(pMtn, tw, th)
        GLES20.glUniform1f(pMtn.u("uT"), time.toFloat())
        GLES20.glUniform1f(pMtn.u("uLand"), land)
        GLES20.glUniform1f(pMtn.u("uYW"), yw)
        bind(0, texMtn, pMtn.u("uMtn"))
        fullQuad(pMtn)
    }

    /** uRes / uMap for a full screen target of tw x th pixels */
    private fun mapUniforms(p: GlProgram, tw: Int, th: Int) {
        GLES20.glUniform2f(p.u("uRes"), tw.toFloat(), th.toFloat())
        GLES20.glUniform2f(p.u("uMap"), 390f / tw, yOff)
    }

    private fun rectUniforms(p: GlProgram, x0: Float, y0: Float, x1: Float, y1: Float) {
        GLES20.glUniform4f(p.u("uRect"), x0, y0, x1, y1)
        GLES20.glUniform2f(p.u("uMapV"), yOff, hs)
    }

    private fun fullQuad(p: GlProgram) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quad.vbo)
        val a = p.a("aCorner")
        attrib(a, 2, 2, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        if (a >= 0) GLES20.glDisableVertexAttribArray(a)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun attrib(loc: Int, size: Int, strideFloats: Int, offsetFloats: Int) {
        if (loc < 0) return
        GLES20.glEnableVertexAttribArray(loc)
        GLES20.glVertexAttribPointer(loc, size, GLES20.GL_FLOAT, false, strideFloats * 4, offsetFloats * 4)
    }

    private fun bind(unit: Int, tex: Int, loc: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        if (loc >= 0) GLES20.glUniform1i(loc, unit)
    }

    /** open cylinder as three.js CylinderGeometry(r, r, h, seg, 1, true): position + uv */
    private fun cylinder(r: Float, h: Float, seg: Int): Mesh {
        val v = FloatArray((seg + 1) * 2 * 5)
        var o = 0
        for (iy in 0..1) {
            val y = -iy * h + h / 2f
            for (ix in 0..seg) {
                val uu = ix.toFloat() / seg
                val th = uu * GlMath.TAU
                v[o++] = r * sin(th); v[o++] = y; v[o++] = r * cos(th)
                v[o++] = uu; v[o++] = 1f - iy
            }
        }
        val idx = ShortArray(seg * 6)
        o = 0
        for (ix in 0 until seg) {
            val a = ix; val b = seg + 1 + ix; val c = seg + 1 + ix + 1; val d = ix + 1
            idx[o++] = a.toShort(); idx[o++] = b.toShort(); idx[o++] = d.toShort()
            idx[o++] = b.toShort(); idx[o++] = c.toShort(); idx[o++] = d.toShort()
        }
        return Mesh.upload(v, 5, idx, GLES20.GL_TRIANGLES)
    }

    private fun loadRgb(path: String): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        val b = try {
            assets.open(path).use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            Log.w(TAG, "texture $path missing", e); null
        } ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xff808080.toInt()) }
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        val pot = b.width > 1 && (b.width and (b.width - 1)) == 0 && (b.height and (b.height - 1)) == 0
        if (pot) GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, if (pot) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, if (pot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        b.recycle()
        return ids[0]
    }

    /** RGBA image uploaded with straight (non premultiplied) alpha */
    private fun loadStraightRgba(path: String): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        var b: Bitmap? = null
        try {
            val o = BitmapFactory.Options()
            o.inPreferredConfig = Bitmap.Config.ARGB_8888
            o.inPremultiplied = false
            o.inScaled = false
            assets.open(path).use { b = BitmapFactory.decodeStream(it, null, o) }
        } catch (e: Exception) {
            Log.w(TAG, "texture $path missing", e)
        }
        val bmp = b
        if (bmp == null) {
            val px = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
        } else {
            val w = bmp.width; val h = bmp.height
            val argb = IntArray(w * h)
            bmp.getPixels(argb, 0, w, 0, 0, w, h)
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            for (c in argb) {
                buf.put(((c shr 16) and 0xff).toByte()).put(((c shr 8) and 0xff).toByte())
                    .put((c and 0xff).toByte()).put(((c ushr 24) and 0xff).toByte())
            }
            buf.position(0)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            bmp.recycle()
        }
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }
}
