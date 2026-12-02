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
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Inputs of the globe renderer, written by the UI thread and read by the GL
 * thread once per frame.  The renderer never initiates VPN connections; it
 * only visualizes the state it is given.
 */
class GlobeInputs {
    @Volatile var mode: GlobeMode = GlobeMode.IDLE
    /** server location, NaN if unknown (manual profiles) */
    @Volatile var serverLat: Double = Double.NaN
    @Volatile var serverLon: Double = Double.NaN
    @Volatile var originLat: Double = 35.69
    @Volatile var originLon: Double = 51.39
    /** globe slot in px, relative to the surface */
    @Volatile var slotLeft = 0f
    @Volatile var slotTop = 0f
    @Volatile var slotWidth = 0f
    @Volatile var slotHeight = 0f
    @Volatile var lowPower = false
    @Volatile var layerMask: Int = Layers.ALL
    /** set by the renderer: the scene is settled, 30 fps are enough */
    @Volatile var halfRate = false
}

/** Independently switchable visual layers */
object Layers {
    const val PARTICLES = 1
    const val EARTH = 2
    const val CITY_LIGHTS = 4
    const val ATMOSPHERE = 8
    const val CORE = 16
    const val ORBITS = 32
    const val NODES = 64
    const val TRAILS = 128
    const val HUD = 256
    const val LINKS = 512
    const val ROUTE = 1024
    const val ALL = 0x7ff
}

/**
 * Animation state that must survive the renderer and the activity (so state
 * changes, recomposition and navigation never restart the animation).  Only
 * the GL thread writes it.
 */
object GlobeClock {
    var started = false
    /** global animation time (s), only advances while rendering */
    var t = 0.0
    var intro = 0.0
    var spin = 0.0
    val nodePhase = DoubleArray(3)
    var hudPhase = 0.0
    var connRaw = 0f
    var onRaw = 0f
    var turnRaw = 0f
    var arcRaw = 0f
    var arcAlpha = 0f
    var markerA = 0f
    var headPhase = 0.0
    var ringAPhase = 0.0
    var ringBPhase = 0.0
    /** seconds since the arc head reached the server (-1 = not arrived) */
    var arrivedT = -1.0
    /** seconds since the connection was established (polar light lines) */
    var connectedT = 0.0
    /** reveal progress of the connected aurora scene (0..1) */
    var sceneRaw = 0f
    /** 1.4.1 server zoom: raw ramps (eased when used) and the smoothed camera distance */
    var zoomIn = 0f
    var zoomOut = 0f
    var camZ = Float.NaN
    var lastFrameNanos = 0L
}

class GlobeRenderer(
    private val assets: AssetManager,
    private val inputs: GlobeInputs,
    private val density: Float,
    private val config: AnimationConfig = AnimationConfig(),
    private val onFailure: (String) -> Unit
) : GLSurfaceView.Renderer {

    private val TAG = "RezGlobe"

    private var failed = false
    private var surfaceW = 1
    private var surfaceH = 1
    private var maxPointSize = 64f
    private var builtLowPower = false

    /* programs */
    private lateinit var pEarth: GlProgram
    private lateinit var pAtmo: GlProgram
    private lateinit var pLink: GlProgram
    private lateinit var pAxis: GlProgram
    private lateinit var pParticle: GlProgram
    private lateinit var pOrbit: GlProgram
    private lateinit var pPolar: GlProgram
    private lateinit var pArc: GlProgram
    private lateinit var pArcGlow: GlProgram
    private lateinit var pHud: GlProgram
    private lateinit var pColor: GlProgram
    private lateinit var pSprite: GlProgram
    private lateinit var pDots: GlProgram
    private lateinit var pBillboard: GlProgram
    private lateinit var pBg: GlProgram

    /* meshes */
    private lateinit var earthMesh: Mesh
    private lateinit var atmoMesh: Mesh
    private var linkMesh: Mesh? = null
    private lateinit var axisMesh: Mesh
    private var particleMesh: Mesh? = null
    private val orbitMeshes = arrayOfNulls<Mesh>(3)
    private val polarMeshes = arrayOfNulls<Mesh>(5)
    private val hudMeshes = arrayOfNulls<Mesh>(3)
    private lateinit var coreRingMesh: Mesh
    private lateinit var surfaceRingMesh: Mesh
    private lateinit var tickMesh: Mesh
    private lateinit var dotsMesh: Mesh
    private lateinit var quadMesh: Mesh
    private var arcMesh: Mesh? = null
    private var arcGlowMesh: Mesh? = null

    /** connected aurora scene of demo v14 (null if it could not be set up) */
    private var scene: AuroraScene? = null
    private var slotTopPx = 0f
    private var slotHPx = 1f

    /* textures */
    private var texDay = 0
    private var texNight = 0
    private var texMask = 0
    private var texNormal = 0
    private var reliefOn = 0f
    /** largest compressed level read so far, reused for all uploads */
    private var ktxBuf: ByteBuffer? = null
    private var gradNode = 0
    private var gradCore = 0
    private var gradBloom = 0

    /* dynamic sprite batch: x, y, z, size, r, g, b, a */
    private val maxSprites = 160
    private val spriteData = FloatArray(maxSprites * 8)
    private lateinit var spriteBuffer: FloatBuffer
    private var spriteVbo = 0
    private var spriteCount = 0

    /* matrices and temporaries (preallocated, reused every frame) */
    private val proj = FloatArray(16)
    private val projRaw = FloatArray(16)
    private val rectM = FloatArray(16)
    private val view = FloatArray(16)
    private val viewProj = FloatArray(16)
    private val earthModel = FloatArray(16)
    private val tmpM = FloatArray(16)
    private val tmpM2 = FloatArray(16)
    private val mvp = FloatArray(16)
    private val orbitModel = Array(3) { FloatArray(16) }
    private val particleModel = FloatArray(16)
    private val qTilt = FloatArray(4)
    private val qSpin = FloatArray(4)
    private val qTmp = FloatArray(4)
    private val qTarget = FloatArray(4)
    private val qTargetW = FloatArray(4)
    private val qEarth = FloatArray(4)
    private val vA = FloatArray(3)
    private val vB = FloatArray(3)
    private val vT = FloatArray(3)
    private val vT2 = FloatArray(3)
    private val fwd = floatArrayOf(0f, 0.12f, 1f)
    private val light = floatArrayOf(-0.55f, 0.55f, 0.62f)
    private var spinOffset = 0f
    private var projScale = 1f
    private var dotScale = 1f
    private var camX = 0f
    private var camY = 0f
    private var camZ = 5.45f

    /* route */
    private var routeLat0 = Double.MAX_VALUE
    private var routeLon0 = Double.MAX_VALUE
    private var routeLat1 = Double.MAX_VALUE
    private var routeLon1 = Double.MAX_VALUE
    private var routeBuilt = false
    private var underBackground = true
    private var hasServer = false
    private var arcPoints = FloatArray(0)
    private val tehranLocal = FloatArray(3)
    private val serverLocal = FloatArray(3)

    /* orbits (radius, euler xyz, flow speed rev/s, nodes, tube radius, node period s) */
    private val orbitR = floatArrayOf(1.50f, 1.40f, 1.30f)
    private val orbitRot = arrayOf(floatArrayOf(0.30f, 0f, 0.24f), floatArrayOf(-0.22f, 0f, -0.20f), floatArrayOf(0.52f, 0f, -0.06f))
    private val orbitSpd by lazy {
        floatArrayOf(1f / config.outerOrbitSec, -1f / config.middleOrbitSec, 1f / config.innerOrbitSec)
    }
    private val orbitNodes = intArrayOf(4, 3, 3)
    private val orbitW = floatArrayOf(0.0065f, 0.0055f, 0.0045f)
    private val orbitPer = floatArrayOf(15f, -12f, 8f)

    /* polar + inclined orbit light lines, shown while connected (demo v13):
       radius, inclination about X, node angle about Y, flow speed (rev/s),
       visibility period (s), offset, tube radius, colour */
    private val polarR = floatArrayOf(1.20f, 1.26f, 1.16f, 1.29f, 1.23f)
    private val polarIncl = floatArrayOf(1.50f, 1.36f, 1.05f, 0.78f, 1.62f)
    private val polarNode = floatArrayOf(0.55f, -0.75f, 1.55f, -1.9f, 2.6f)
    private val polarSpd = floatArrayOf(1f / 6.5f, -1f / 7.5f, 1f / 5.5f, -1f / 9f, 1f / 8f)
    private val polarPeriod = floatArrayOf(7.5f, 8.5f, 6.8f, 9.0f, 7.9f)
    private val polarOff = floatArrayOf(0.0f, 1.4f, 2.9f, 4.3f, 5.8f)
    private val polarW = floatArrayOf(0.0042f, 0.0038f, 0.0036f, 0.0034f, 0.0032f)
    private val polarCol = arrayOf(
        floatArrayOf(0.498f, 0.902f, 1f), floatArrayOf(0.373f, 0.847f, 1f), floatArrayOf(0.561f, 0.961f, 0.863f),
        floatArrayOf(0.435f, 0.784f, 1f), floatArrayOf(0.627f, 0.933f, 1f)
    )
    private val polarModel = FloatArray(16)
    /** number of polar lines drawn (fewer in low power mode) */
    private var polarCount = 5

    /* HUD rings (r, w, dash, speed factor, alpha, dots) */
    private val hudR = floatArrayOf(1.52f, 1.58f, 1.64f)
    private val hudW = floatArrayOf(0.004f, 0.0025f, 0.010f)
    private val hudDash = floatArrayOf(120f, 1f, 220f)
    private val hudSpd by lazy {
        floatArrayOf(1f / config.hudRotationSec, -1f / config.hudRotationSec, 1f / (config.hudRotationSec * 2f))
    }
    private val hudA = floatArrayOf(0.5f, 0.3f, 0.22f)
    private val hudDots = intArrayOf(2, 1, 0)

    override fun onSurfaceCreated(gl: GL10?, cfg: EGLConfig?) {
        failed = false
        try {
            setup()
        } catch (e: Throwable) {
            Log.e(TAG, "globe setup failed", e)
            failed = true
            onFailure(e.message ?: "setup failed")
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceW = max(1, width)
        surfaceH = max(1, height)
        GLES20.glViewport(0, 0, surfaceW, surfaceH)
    }

    private fun setup() {
        /* a new EGL context: buffers of an old context are gone, never delete them by id */
        arcMesh = null
        arcGlowMesh = null
        routeBuilt = false
        val range = FloatArray(2)
        GLES20.glGetFloatv(GLES20.GL_ALIASED_POINT_SIZE_RANGE, range, 0)
        maxPointSize = max(16f, range[1])
        val maxTex = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTex, 0)
        val low = inputs.lowPower
        builtLowPower = low

        pEarth = GlProgram(Shaders.EARTH_VS, Shaders.EARTH_FS, "earth")
        pAtmo = GlProgram(Shaders.ATMO_VS, Shaders.ATMO_FS, "atmosphere")
        pLink = GlProgram(Shaders.LINE_VS, Shaders.LINK_FS, "links")
        pAxis = GlProgram(Shaders.LINE_VS, Shaders.AXIS_FS, "axis")
        pParticle = GlProgram(Shaders.PARTICLE_VS, Shaders.PARTICLE_FS, "particles")
        pOrbit = GlProgram(Shaders.TUBE_VS, Shaders.ORBIT_FS, "orbit")
        pPolar = GlProgram(Shaders.TUBE_VS, Shaders.POLAR_FS, "polar")
        pArc = GlProgram(Shaders.TUBE_VS, Shaders.ARC_FS, "arc")
        pArcGlow = GlProgram(Shaders.TUBE_VS, Shaders.ARC_GLOW_FS, "arc glow")
        pHud = GlProgram(Shaders.RING_VS, Shaders.HUD_FS, "hud")
        pColor = GlProgram(Shaders.RING_VS, Shaders.COLOR_FS, "color")
        pSprite = GlProgram(Shaders.SPRITE_VS, Shaders.SPRITE_FS, "sprite")
        pDots = GlProgram(Shaders.DOTS_VS, Shaders.SPRITE_FS, "dots")
        pBillboard = GlProgram(Shaders.BILLBOARD_VS, Shaders.BILLBOARD_FS, "billboard")
        pBg = GlProgram(Shaders.BG_VS, Shaders.BG_FS, "background")

        val seg = if (low) config.lowPowerSphereSegments else config.sphereSegments
        Geometry.sphere(1f, seg, seg).let { earthMesh = Mesh.upload(it.first, 8, it.second, GLES20.GL_TRIANGLES) }
        Geometry.sphere(1.07f, 64, 64).let { atmoMesh = Mesh.upload(it.first, 8, it.second, GLES20.GL_TRIANGLES) }
        for (i in 0 until 3) {
            Geometry.orbitTube(orbitR[i], orbitW[i], if (low) 240 else 500, 6).let {
                orbitMeshes[i] = Mesh.upload(it.first, 8, it.second, GLES20.GL_TRIANGLES)
            }
            Geometry.ring(hudR[i], hudR[i] + hudW[i], 360).let {
                hudMeshes[i] = Mesh.upload(it.first, 3, it.second, GLES20.GL_TRIANGLES)
            }
            GlMath.matFromEulerXYZ(orbitModel[i], orbitRot[i][0], orbitRot[i][1], orbitRot[i][2])
        }
        polarCount = if (low) 3 else 5
        for (i in 0 until 5) {
            polarMeshes[i] = if (i < polarCount) {
                Geometry.orbitTube(polarR[i], polarW[i], if (low) 300 else 600, 6).let {
                    Mesh.upload(it.first, 8, it.second, GLES20.GL_TRIANGLES)
                }
            } else null
        }
        Geometry.ring(0.2f, 0.207f, 96).let { coreRingMesh = Mesh.upload(it.first, 3, it.second, GLES20.GL_TRIANGLES) }
        Geometry.ring(0.036f, 0.042f, 64).let { surfaceRingMesh = Mesh.upload(it.first, 3, it.second, GLES20.GL_TRIANGLES) }
        tickMesh = Mesh.upload(Geometry.rect(0.007f, 0.16f), 3, null, GLES20.GL_TRIANGLE_STRIP)
        quadMesh = Mesh.upload(Geometry.QUAD, 2, null, GLES20.GL_TRIANGLE_STRIP)
        axisMesh = Mesh.upload(
            floatArrayOf(0f, 1.12f, 0f, 0f, 0f, 1.95f, 0f, 1f, 0f, -1.95f, 0f, 0f, 0f, -1.12f, 0f, 1f),
            4, null, GLES20.GL_LINES
        )
        dotsMesh = Mesh.upload(buildCityDots(), 3, null, GLES20.GL_POINTS)
        linkMesh = if (low) null else Mesh.upload(buildLinks(), 4, null, GLES20.GL_LINES)
        particleMesh = if (low) null else Mesh.upload(buildParticles(config.particleCount), 4, null, GLES20.GL_POINTS)

        spriteBuffer = ByteBuffer.allocateDirect(spriteData.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        spriteVbo = ids[0]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, spriteVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, spriteData.size * 4, null, GLES20.GL_DYNAMIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)

        /* textures: NASA Blue Marble NG (topography + bathymetry), relief normals
           from NASA/GEBCO elevation data, NASA Black Marble city lights.  ETC2
           compressed (8K day map) on OpenGL ES 3 devices, 4K JPEG otherwise */
        val glVersion = GLES20.glGetString(GLES20.GL_VERSION) ?: ""
        val es3 = glVersion.contains("OpenGL ES 3") || glVersion.contains("OpenGL ES 4")
        val maxSize = maxTex[0]
        val extraSkip = if (low) 1 else 0
        texDay = if (es3) loadKtx("earth/rez_day_8k.ktx", maxSize, extraSkip) else 0
        if (texDay == 0) {
            val sample = if (low || maxSize < 4096) 2 else 1
            texDay = loadTexture("earth/rez_day_4k.jpg", sample, Bitmap.Config.ARGB_8888, 0xff0b2a5a.toInt())
        }
        texNight = if (es3) loadKtx("earth/rez_lights_4k.ktx", maxSize, extraSkip) else 0
        if (texNight == 0) {
            val sample = if (low || maxSize < 4096) 2 else 1
            texNight = loadTexture("earth/rez_lights_4k.jpg", sample, Bitmap.Config.RGB_565, 0xff000000.toInt())
        }
        texNormal = if (es3) loadKtx("earth/rez_normal_4k.ktx", maxSize, extraSkip) else 0
        reliefOn = if (texNormal != 0) 1f else 0f
        if (texNormal == 0) texNormal = solidTexture(0xff8080ff.toInt())
        ktxBuf = null
        texMask = loadTexture("earth/rez_mask_2k.png", 1, Bitmap.Config.ARGB_8888, 0xff000000.toInt())
        Log.i(TAG, "GL: $glVersion, max texture $maxSize, ETC2 ${if (es3) "yes" else "no"}, relief ${reliefOn > 0f}")
        gradNode = gradientTexture(
            floatArrayOf(0f, 0.12f, 0.35f, 1f),
            arrayOf(intArrayOf(240, 252, 255, 255), intArrayOf(140, 230, 255, 255), intArrayOf(60, 180, 255, 89), intArrayOf(40, 140, 255, 0))
        )
        gradCore = gradientTexture(
            floatArrayOf(0f, 0.06f, 0.2f, 0.5f, 1f),
            arrayOf(intArrayOf(245, 253, 255, 255), intArrayOf(160, 235, 255, 242), intArrayOf(60, 170, 255, 115), intArrayOf(40, 120, 255, 26), intArrayOf(40, 120, 255, 0))
        )
        gradBloom = gradientTexture(
            floatArrayOf(0f, 0.33f, 0.36f, 0.44f, 0.6f, 0.85f, 1f),
            arrayOf(
                intArrayOf(30, 120, 255, 0), intArrayOf(30, 120, 255, 0), intArrayOf(70, 175, 255, 153),
                intArrayOf(40, 130, 255, 64), intArrayOf(25, 90, 230, 20), intArrayOf(20, 70, 200, 8), intArrayOf(20, 70, 200, 0)
            )
        )

        GlMath.vNormalize(fwd)
        GlMath.vNormalize(light)
        /* tilt of the idle globe, and spin offset so the Americas face the viewer first (as v12) */
        val qx = FloatArray(4)
        GlMath.qAxisAngle(qTilt, 0f, 0f, 1f, -0.30f)
        GlMath.qAxisAngle(qx, 1f, 0f, 0f, 0.22f)
        GlMath.qMul(qTilt, qTilt, qx)
        var best = -9f
        var ba = 0f
        val p = FloatArray(3)
        GlMath.latLon(p, 12.0, -78.0)
        var a = 0f
        while (a < GlMath.TAU) {
            spinQuat(qTmp, a)
            GlMath.vApplyQuat(vT, p, qTmp)
            val d = GlMath.vDot(vT, fwd)
            if (d > best) { best = d; ba = a }
            a += 0.004f
        }
        spinOffset = ba
        routeBuilt = false
        val alphaBits = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_ALPHA_BITS, alphaBits, 0)
        /* composite the background under the globe (as the transparent canvas of the demo)
           when the surface has an alpha channel, otherwise draw it first */
        underBackground = alphaBits[0] >= 8

        scene = try {
            AuroraScene(assets, low).also { it.setup(quadMesh) }
        } catch (e: Throwable) {
            Log.w(TAG, "aurora scene unavailable", e)
            null
        }

        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
    }

    private fun spinQuat(out: FloatArray, angle: Float) {
        GlMath.qAxisAngle(out, 0f, 1f, 0f, angle)
        GlMath.qMul(out, qTilt, out)
    }

    /* ------------------------------------------------------------------ */

    private fun loadTexture(path: String, sample: Int, cfg: Bitmap.Config, fallback: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        var bmp: Bitmap? = null
        try {
            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            opts.inPreferredConfig = cfg
            opts.inScaled = false
            assets.open(path).use { bmp = BitmapFactory.decodeStream(it, null, opts) }
        } catch (e: Exception) {
            Log.w(TAG, "texture $path missing, using fallback", e)
        }
        val b = bmp ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).also { it.eraseColor(fallback) }
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        val pot = isPow2(b.width) && isPow2(b.height)
        if (pot) GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER,
            if (pot) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S,
            if (pot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS) ?: ""
        if (pot && ext.contains("GL_EXT_texture_filter_anisotropic")) {
            GLES20.glTexParameterf(GLES20.GL_TEXTURE_2D, 0x84FE /* MAX_ANISOTROPY */, 8f)
        }
        b.recycle()
        return ids[0]
    }

    private fun isPow2(x: Int) = x > 0 && (x and (x - 1)) == 0

    /** 1x1 texture of a single ARGB color */
    private fun solidTexture(argb: Int): Int {
        val b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        b.eraseColor(argb)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        b.recycle()
        return ids[0]
    }

    /**
     * Upload an ETC2 compressed KTX 1.1 texture with its mip chain.  Levels
     * larger than the GPU supports are skipped (an 8K map becomes 4K on such
     * devices), [extraSkip] drops more levels (low power mode).  Returns 0 if
     * the file is missing or the GPU refuses the format.
     */
    private fun loadKtx(path: String, maxSize: Int, extraSkip: Int): Int {
        val ids = IntArray(1)
        try {
            assets.open(path).use { raw ->
                val input = java.io.BufferedInputStream(raw, 1 shl 16)
                val header = ByteArray(64)
                readFully(input, header, 64)
                val hb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                if (header[1] != 'K'.code.toByte() || header[2] != 'T'.code.toByte() || hb.getInt(12) != 0x04030201) {
                    throw IllegalStateException("not a KTX file")
                }
                val internalFormat = hb.getInt(28)
                val width = hb.getInt(36)
                val height = hb.getInt(40)
                val levels = max(1, hb.getInt(56))
                val kvBytes = hb.getInt(60)
                input.skip(kvBytes.toLong())
                var skip = extraSkip
                while ((width shr skip) > maxSize || (height shr skip) > maxSize) skip++
                skip = min(skip, levels - 1)
                GLES20.glGenTextures(1, ids, 0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
                while (GLES20.glGetError() != GLES20.GL_NO_ERROR) { /* clear */ }
                val sizeBytes = ByteArray(4)
                val chunk = ByteArray(1 shl 16)
                for (level in 0 until levels) {
                    readFully(input, sizeBytes, 4)
                    val size = ByteBuffer.wrap(sizeBytes).order(ByteOrder.LITTLE_ENDIAN).int
                    if (level < skip) {
                        var left = size.toLong()
                        while (left > 0) {
                            val n = input.skip(left)
                            if (n <= 0) { if (input.read() < 0) throw java.io.EOFException(); left-- } else left -= n
                        }
                        continue
                    }
                    var buf = ktxBuf
                    if (buf == null || buf.capacity() < size) {
                        buf = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
                        ktxBuf = buf
                    }
                    buf!!.clear()
                    var left = size
                    while (left > 0) {
                        val n = input.read(chunk, 0, min(chunk.size, left))
                        if (n < 0) throw java.io.EOFException()
                        buf.put(chunk, 0, n)
                        left -= n
                    }
                    buf.flip()
                    val w = max(1, width shr level)
                    val h = max(1, height shr level)
                    GLES20.glCompressedTexImage2D(GLES20.GL_TEXTURE_2D, level - skip, internalFormat, w, h, 0, size, buf)
                    val err = GLES20.glGetError()
                    if (err != GLES20.GL_NO_ERROR) throw IllegalStateException("glCompressedTexImage2D error 0x${Integer.toHexString(err)}")
                    /* round padding of KTX levels to 4 bytes (ETC2 sizes are multiples of 8) */
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "compressed texture $path unavailable: ${e.message}")
            if (ids[0] != 0) GLES20.glDeleteTextures(1, ids, 0)
            return 0
        }
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS) ?: ""
        if (ext.contains("GL_EXT_texture_filter_anisotropic")) {
            GLES20.glTexParameterf(GLES20.GL_TEXTURE_2D, 0x84FE /* MAX_ANISOTROPY */, 8f)
        }
        return ids[0]
    }

    private fun readFully(input: java.io.InputStream, b: ByteArray, len: Int) {
        var off = 0
        while (off < len) {
            val n = input.read(b, off, len - off)
            if (n < 0) throw java.io.EOFException()
            off += n
        }
    }

    private fun gradientTexture(stops: FloatArray, colors: Array<IntArray>): Int {
        val w = 256
        val px = IntArray(w)
        for (i in 0 until w) {
            val t = i / (w - 1f)
            var k = 0
            while (k < stops.size - 2 && t > stops[k + 1]) k++
            val f = GlMath.clamp((t - stops[k]) / max(1e-6f, stops[k + 1] - stops[k]))
            val c0 = colors[k]; val c1 = colors[k + 1]
            val r = (c0[0] + (c1[0] - c0[0]) * f).toInt()
            val g = (c0[1] + (c1[1] - c0[1]) * f).toInt()
            val b = (c0[2] + (c1[2] - c0[2]) * f).toInt()
            val a = (c0[3] + (c1[3] - c0[3]) * f).toInt()
            px[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        /* upload straight (non-premultiplied) RGBA so the shader gets the stop alpha */
        val buf = ByteBuffer.allocateDirect(w * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until w) {
            val c = px[i]
            buf.put(((c shr 16) and 0xff).toByte()).put(((c shr 8) and 0xff).toByte())
                .put((c and 0xff).toByte()).put(((c ushr 24) and 0xff).toByte())
        }
        buf.position(0)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun buildCityDots(): FloatArray {
        val out = FloatArray(CITY_NODES.size / 2 * 3)
        val p = FloatArray(3)
        for (i in 0 until CITY_NODES.size / 2) {
            GlMath.latLon(p, CITY_NODES[i * 2].toDouble(), CITY_NODES[i * 2 + 1].toDouble(), 1.006f)
            out[i * 3] = p[0]; out[i * 3 + 1] = p[1]; out[i * 3 + 2] = p[2]
        }
        return out
    }

    /** network links between nearby cities, deterministic (seed 7 as the demo) */
    private fun buildLinks(): FloatArray {
        val rnd = GlMath.Lcg(7)
        val n = CITY_NODES.size / 2
        val list = ArrayList<Float>(60000)
        val a = FloatArray(3); val c = FloatArray(3); val p = FloatArray(3)
        for (i in 0 until 1400) {
            val ia = floor(rnd.next() * n).toInt()
            val ic = floor(rnd.next() * n).toInt()
            if (ia == ic) continue
            GlMath.latLon(a, CITY_NODES[ia * 2].toDouble(), CITY_NODES[ia * 2 + 1].toDouble())
            GlMath.latLon(c, CITY_NODES[ic * 2].toDouble(), CITY_NODES[ic * 2 + 1].toDouble())
            val ang = acos(GlMath.clamp(GlMath.vDot(a, c), -1f, 1f))
            if (ang > 0.42f) continue
            val h = 1.004f + ang * 0.025f
            val off = rnd.next().toFloat()
            for (k in 0 until 48) {
                for (u in floatArrayOf(k / 48f, (k + 1) / 48f)) {
                    p[0] = a[0] + (c[0] - a[0]) * u
                    p[1] = a[1] + (c[1] - a[1]) * u
                    p[2] = a[2] + (c[2] - a[2]) * u
                    GlMath.vNormalize(p)
                    val r = 1.004f + sin(u * GlMath.PI) * (h - 1.004f)
                    list.add(p[0] * r); list.add(p[1] * r); list.add(p[2] * r); list.add(u + off)
                }
            }
        }
        return list.toFloatArray()
    }

    /** deterministic ambient particles behind the globe */
    private fun buildParticles(count: Int): FloatArray {
        val rnd = GlMath.Lcg(1234567)
        val out = FloatArray(count * 4)
        for (i in 0 until count) {
            val r = 6 + rnd.next() * 24
            val t = rnd.next() * Math.PI * 2
            val u = Math.acos(2 * rnd.next() - 1)
            out[i * 4] = (r * Math.sin(u) * Math.cos(t)).toFloat()
            out[i * 4 + 1] = (r * Math.sin(u) * Math.sin(t)).toFloat()
            out[i * 4 + 2] = (-abs(r * Math.cos(u)) - 2).toFloat()
            out[i * 4 + 3] = rnd.next().toFloat()
        }
        return out
    }

    /* ------------------------------------------------------------------ */
    /* route (rebuilt only when the server location changes)               */

    private fun updateRoute() {
        val sLat = inputs.serverLat
        val sLon = inputs.serverLon
        val oLat = inputs.originLat
        val oLon = inputs.originLon
        if (routeBuilt && same(oLat, routeLat0) && same(oLon, routeLon0) && same(sLat, routeLat1) && same(sLon, routeLon1)) return
        routeBuilt = true
        routeLat0 = oLat; routeLon0 = oLon; routeLat1 = sLat; routeLon1 = sLon
        GlMath.latLon(tehranLocal, oLat, oLon)
        hasServer = !sLat.isNaN() && !sLon.isNaN()
        arcMesh?.delete()
        arcMesh = null
        arcGlowMesh?.delete()
        arcGlowMesh = null
        /* target orientation (1.4.1): the server faces the viewer, slightly below
           centre so the arc from Tehran stays in view, north up (or Tehran alone) */
        if (hasServer) {
            GlMath.latLon(serverLocal, sLat, sLon)
            vT[0] = serverLocal[0] * 0.82f + tehranLocal[0] * 0.18f
            vT[1] = serverLocal[1] * 0.82f + tehranLocal[1] * 0.18f
            vT[2] = serverLocal[2] * 0.82f + tehranLocal[2] * 0.18f
        } else {
            vT[0] = tehranLocal[0]; vT[1] = tehranLocal[1]; vT[2] = tehranLocal[2]
        }
        GlMath.vNormalize(vT)
        GlMath.qFromUnitVectors(qTarget, vT, fwd)
        vT2[0] = 0f; vT2[1] = 1f; vT2[2] = 0f
        GlMath.vApplyQuat(vT, vT2, qTarget)                 // north after rotation
        val nd = GlMath.vDot(vT, fwd)
        vT[0] -= fwd[0] * nd; vT[1] -= fwd[1] * nd; vT[2] -= fwd[2] * nd
        GlMath.vNormalize(vT)                               // proj
        vA[0] = -fwd[0] * fwd[1]; vA[1] = 1f - fwd[1] * fwd[1]; vA[2] = -fwd[2] * fwd[1]
        GlMath.vNormalize(vA)                               // up
        val cx = vT[1] * vA[2] - vT[2] * vA[1]
        val cy = vT[2] * vA[0] - vT[0] * vA[2]
        val cz = vT[0] * vA[1] - vT[1] * vA[0]
        val roll = atan2(cx * fwd[0] + cy * fwd[1] + cz * fwd[2], GlMath.vDot(vT, vA))
        GlMath.qAxisAngle(qTmp, fwd[0], fwd[1], fwd[2], roll)
        GlMath.qMul(qTarget, qTmp, qTarget)

        if (hasServer) {
            /* quadratic bezier lifted to 1.3 R at the midpoint, 200 segments */
            val mx = tehranLocal[0] + serverLocal[0]
            val my = tehranLocal[1] + serverLocal[1]
            val mz = tehranLocal[2] + serverLocal[2]
            val ml = sqrt(mx * mx + my * my + mz * mz).coerceAtLeast(1e-4f)
            val midx = mx / ml * 1.3f; val midy = my / ml * 1.3f; val midz = mz / ml * 1.3f
            val n = 201
            arcPoints = FloatArray(n * 3)
            for (i in 0 until n) {
                val t = i / (n - 1f)
                val a = (1 - t) * (1 - t); val b = 2 * (1 - t) * t; val c = t * t
                arcPoints[i * 3] = a * tehranLocal[0] * 1.004f + b * midx + c * serverLocal[0] * 1.004f
                arcPoints[i * 3 + 1] = a * tehranLocal[1] * 1.004f + b * midy + c * serverLocal[1] * 1.004f
                arcPoints[i * 3 + 2] = a * tehranLocal[2] * 1.004f + b * midz + c * serverLocal[2] * 1.004f
            }
            Geometry.pathTube(arcPoints, 0.0075f, 10).let { arcMesh = Mesh.upload(it.first, 8, it.second, GLES20.GL_TRIANGLES) }
            Geometry.pathTube(arcPoints, 0.03f, 12).let { arcGlowMesh = Mesh.upload(it.first, 8, it.second, GLES20.GL_TRIANGLES) }
        }
    }

    /* ------------------------------------------------------------------ */
    /* per frame                                                           */

    override fun onDrawFrame(gl: GL10?) {
        if (failed) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            return
        }
        try {
            frame()
        } catch (e: Throwable) {
            Log.e(TAG, "globe frame failed", e)
            failed = true
            onFailure(e.message ?: "frame failed")
        }
    }

    private fun advanceClock(): Float {
        val c = GlobeClock
        val now = SystemClock.elapsedRealtimeNanos()
        var dt = if (c.lastFrameNanos == 0L) 1f / 60f else (now - c.lastFrameNanos) / 1e9f
        c.lastFrameNanos = now
        /* after a pause continue smoothly instead of jumping */
        if (dt > 0.25f || dt <= 0f) dt = 1f / 60f
        dt = min(dt, 1f / 20f)
        c.t += dt
        c.intro += dt
        return dt
    }

    private fun frame() {
        val c = GlobeClock
        val dt = advanceClock()
        val t = c.t
        val tf = t.toFloat()
        val mode = inputs.mode
        val mask = inputs.layerMask
        updateRoute()

        /* ---- smoothed state levels (never reset, only ramp) ---- */
        val active = mode == GlobeMode.CONNECTING || mode == GlobeMode.CONNECTED
        c.connRaw = step(c.connRaw, if (active) 1f else 0f, dt, config.activateSec, config.deactivateSec)
        c.onRaw = step(c.onRaw, if (mode == GlobeMode.CONNECTED) 1f else 0f, dt, config.connectedRampSec, config.deactivateSec)
        c.turnRaw = step(c.turnRaw, if (active) 1f else 0f, dt, config.turnSec, config.turnSec)
        val conn = c.connRaw
        val on = GlMath.eo(c.onRaw)
        val act = max(conn, on)
        val connecting = conn * (1f - on)
        val k = GlMath.eio(c.turnRaw)

        val atmI = GlMath.eo(GlMath.lin(c.intro.toFloat(), 0f, 1f))
        val orbI = GlMath.eio(GlMath.lin(c.intro.toFloat(), 0.35f, 1.5f))
        val nodeI = GlMath.lin(c.intro.toFloat(), 1.1f, 1.6f)

        val pD = GlobePresets.DISCONNECTED; val pC = GlobePresets.CONNECTING; val pX = GlobePresets.CONNECTED
        fun bl(d: Float, cc: Float, x: Float) = GlobePresets.blend(d, cc, x, conn, on)

        val breath = (1 - act) * (0.5f + 0.5f * sinT(t, config.idleBreathSec)) + act * (0.5f + 0.5f * sinT(t, config.activeBreathSec))
        val breathAmp = pD.breath + (pC.breath - pD.breath) * act
        val lit = bl(pD.lit, pC.lit, pX.lit) + breathAmp * breath
        val bloomA = (bl(pD.bloom, pC.bloom, pX.bloom) + (0.06f + 0.08f * act) * breath) * atmI

        /* ---- phases (integrated so speed changes never jump) ---- */
        val spinMul = bl(pD.earthSpin, pC.earthSpin, pX.earthSpin)
        c.spin = (c.spin + dt * GlMath.TAU / config.earthRotationSec * spinMul) % (Math.PI * 2)
        val nodeSpeed = 0.35f + 0.65f * act
        for (i in 0 until 3) c.nodePhase[i] = (c.nodePhase[i] + dt / orbitPer[i] * nodeSpeed) % 1.0
        c.hudPhase = (c.hudPhase + dt * bl(pD.hudSpeed, pC.hudSpeed, pX.hudSpeed)) % 3600.0

        /* ---- route arc / markers ---- */
        /* the arc starts while the turn settles (v14: quicker sequence) */
        val routeActive = active && c.turnRaw >= 0.9f
        val arcBefore = c.arcRaw
        if (routeActive && hasServer) c.arcRaw = min(1f, c.arcRaw + dt / config.arcDrawSec)
        c.arcAlpha = if (active) min(1f, c.arcAlpha + dt / 0.4f) else max(0f, c.arcAlpha - dt / 1.0f)
        if (c.arcAlpha <= 0f) { c.arcRaw = 0f; c.arrivedT = -1.0 }
        c.markerA = if (active && c.turnRaw > 0.55f) min(1f, c.markerA + dt / 0.8f) else max(0f, c.markerA - dt / 0.8f)
        /* arc progress: ease-in-out quad */
        val ap = GlMath.eioQuad(c.arcRaw)
        if (mode == GlobeMode.CONNECTED && c.arcRaw >= 1f) c.headPhase = (c.headPhase + dt * 0.45) % 1.0 else c.headPhase = 0.0
        c.ringAPhase = (c.ringAPhase + dt / 1.2) % 1.0
        /* server ring + marker bloom start exactly on the frame the arc head
           arrives (arcRaw reaches 1): ring phase restarts at 0, one-time flash */
        if (c.arcRaw >= 1f && arcBefore < 1f) {
            c.arrivedT = 0.0
            c.ringBPhase = 0.0
        } else {
            if (c.arrivedT >= 0.0) c.arrivedT += dt
            c.ringBPhase = (c.ringBPhase + dt / 1.6) % 1.0
        }
        /* polar light lines: time since connected, fade out with the "on" level */
        if (mode == GlobeMode.CONNECTED) c.connectedT += dt else if (c.onRaw <= 0f) c.connectedT = 0.0

        /* ---- earth orientation: idle spin, turning to Iran when connecting ---- */
        spinQuat(qSpin, spinOffset + c.spin.toFloat())
        GlMath.qAxisAngle(qTmp, 0f, 1f, 0f, sin(tf * 0.3f) * 0.03f)
        GlMath.qMul(qTargetW, qTarget, qTmp)
        GlMath.qSlerp(qEarth, qSpin, qTargetW, k)
        GlMath.matFromQuat(earthModel, qEarth)

        /* ---- camera ---- */
        camX = sin(tf * 0.4f) * 0.04f
        camY = cos(tf * 0.33f) * 0.03f
        /* 1.4.1 server zoom: dolly in while the globe turns to the server, then
           ease half way back once connected.  Raw ramps advance with frame time
           and are eased (cubic in-out); the distance is low-pass filtered on top
           so a reversal mid-way (cancel, quick reconnect) never jerks. */
        c.zoomIn = step(c.zoomIn, if (active) 1f else 0f, dt, config.turnSec + 0.6f, config.turnSec + 0.4f)
        val settled = mode == GlobeMode.CONNECTED && (if (hasServer) c.arcRaw >= 1f else c.turnRaw >= 1f)
        c.zoomOut = step(c.zoomOut, if (settled) 1f else 0f, dt, 3.2f, config.turnSec + 0.4f)
        val zTarget = 5.45f - 0.72f * GlMath.eio(c.zoomIn) + 0.26f * GlMath.eio(c.zoomOut) * GlMath.eio(c.zoomIn)
        c.camZ = if (c.camZ.isNaN()) zTarget else c.camZ + (zTarget - c.camZ) * (1f - exp(-dt / 0.18f))
        camZ = c.camZ
        setupCamera()

        val coreAEarth = if (mask and Layers.CORE != 0) connecting * (0.6f + 0.6f * pulse(t)) + on * (0.28f + 0.06f * sinT(t, config.connectedPulseSec)) else 0f

        /* ---- connected aurora scene (v14): reveal starts when the arc lands ---- */
        val sc = scene
        if (sc != null) {
            val target = mode == GlobeMode.CONNECTED && (if (hasServer) c.arcRaw >= 0.85f else c.turnRaw >= 0.95f)
            sc.update(dt, target, config.sceneRevealSec, config.sceneHideSec)
            if (sc.visible) {
                sc.layout(surfaceW, surfaceH, slotTopPx, slotHPx, viewProj)
                sc.prepare()
                if (sc.reflectionDue()) {
                    /* 1/4 resolution copy of the strip the lake reflects (every other frame) */
                    sc.beginReflection()
                    if (mask and Layers.EARTH != 0) drawEarth(mask, lit, coreAEarth, t)
                    GLES20.glEnable(GLES20.GL_BLEND)
                    GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
                    GLES20.glDepthMask(false)
                    if (mask and Layers.ATMOSPHERE != 0) drawAtmosphere(lit, atmI, bloomA)
                    sc.drawRings(view, proj)
                    sc.endReflection()
                }
            }
        } else {
            SceneSignal.level = 0f
        }
        inputs.halfRate = sc != null && sc.raw >= 1f && c.onRaw >= 1f && (c.arrivedT < 0.0 || c.arrivedT > 2.0) &&
            (c.zoomOut >= 1f || c.zoomIn <= 0f) && abs(c.camZ - zTarget) < 2e-3f
        val sceneOn = sc != null && sc.visible

        /* ================= draw ================= */
        GLES20.glDepthMask(true)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_BLEND)
        if (!underBackground) {
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            if (sceneOn) sc!!.drawBehind() else drawBackground()
            GLES20.glDisable(GLES20.GL_BLEND)
        }
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)

        /* Earth: base, lighting, shadow, city lights (opaque, writes depth) */
        if (mask and Layers.EARTH != 0) drawEarth(mask, lit, coreAEarth, t)

        /* everything else: additive, depth tested, no depth writes */
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        GLES20.glDepthMask(false)

        /* ambient particles */
        val pm = particleMesh
        if (pm != null && mask and Layers.PARTICLES != 0) {
            Matrix.setRotateM(particleModel, 0, Math.toDegrees(sin(t * 0.05) * 0.02).toFloat(), 1f, 0f, 0f)
            Matrix.rotateM(particleModel, 0, Math.toDegrees(t * 0.006 % (Math.PI * 2)).toFloat(), 0f, 1f, 0f)
            Matrix.multiplyMM(mvp, 0, viewProj, 0, particleModel, 0)
            pParticle.use()
            GLES20.glUniformMatrix4fv(pParticle.u("uMvp"), 1, false, mvp, 0)
            GLES20.glUniform1f(pParticle.u("uDpr"), min(density, 3f))
            GLES20.glUniform1f(pParticle.u("uA"), bl(pD.particleAlpha, pC.particleAlpha, pX.particleAlpha))
            drawLines(pParticle, pm)
        }

        /* network links + city nodes on the surface */
        Matrix.multiplyMM(mvp, 0, viewProj, 0, earthModel, 0)
        val lm = linkMesh
        if (lm != null && mask and Layers.LINKS != 0) {
            pLink.use()
            GLES20.glUniformMatrix4fv(pLink.u("uMvp"), 1, false, mvp, 0)
            GLES20.glUniform1f(pLink.u("uA"), bl(pD.linkAlpha, pC.linkAlpha, pX.linkAlpha))
            GLES20.glUniform1f(pLink.u("uT"), ((t * 0.25) % 1.0).toFloat())
            drawLines(pLink, lm)
        }
        if (mask and Layers.CITY_LIGHTS != 0) {
            Matrix.multiplyMM(tmpM, 0, view, 0, earthModel, 0)
            pDots.use()
            GLES20.glUniformMatrix4fv(pDots.u("uModelView"), 1, false, tmpM, 0)
            GLES20.glUniformMatrix4fv(pDots.u("uProj"), 1, false, proj, 0)
            GLES20.glUniform1f(pDots.u("uScale"), dotScale)
            GLES20.glUniform1f(pDots.u("uSize"), 0.045f)
            GLES20.glUniform1f(pDots.u("uMaxPoint"), maxPointSize)
            bindTex(0, gradNode, pDots.u("uGrad"))
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, dotsMesh.vbo)
            attrib(pDots.a("aPos"), 3, 3, 0)
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, dotsMesh.vertexCount)
            disable(pDots.a("aPos"))
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }

        /* atmosphere: back side shell + bloom halo (breathing) */
        if (mask and Layers.ATMOSPHERE != 0) drawAtmosphere(lit, atmI, bloomA)

        /* aurora ring walls around the globe (connected scene, behind/in front of the Earth by depth) */
        if (sceneOn) sc!!.drawRings(view, proj)

        /* HUD axis */
        if (mask and Layers.HUD != 0) {
            pAxis.use()
            GLES20.glUniformMatrix4fv(pAxis.u("uMvp"), 1, false, viewProj, 0)
            GLES20.glUniform1f(pAxis.u("uA"), bl(pD.axisAlpha, pC.axisAlpha, pX.axisAlpha) * orbI)
            drawLines(pAxis, axisMesh)
        }

        /* orbit paths */
        if (mask and Layers.ORBITS != 0) {
            pOrbit.use()
            GLES20.glUniformMatrix4fv(pOrbit.u("uProj"), 1, false, proj, 0)
            val oa = bl(pD.orbitAlpha, pC.orbitAlpha, pX.orbitAlpha) * orbI
            for (i in 0 until 3) {
                Matrix.multiplyMM(tmpM, 0, view, 0, orbitModel[i], 0)
                GLES20.glUniformMatrix4fv(pOrbit.u("uModelView"), 1, false, tmpM, 0)
                GLES20.glUniform1f(pOrbit.u("uT"), frac(t * orbitSpd[i]))
                GLES20.glUniform1f(pOrbit.u("uA"), oa)
                GLES20.glUniform1f(pOrbit.u("uD"), orbI)
                drawMesh(pOrbit, orbitMeshes[i]!!)
            }
        }

        /* polar / inclined light lines with comet heads (connected) */
        val polarOn = on
        if (mask and Layers.ORBITS != 0 && polarOn > 0.001f && c.connectedT > 0.0) {
            pPolar.use()
            GLES20.glUniformMatrix4fv(pPolar.u("uProj"), 1, false, proj, 0)
            for (i in 0 until polarCount) {
                val env = polarEnv(i, c.connectedT.toFloat()) * polarOn
                if (env <= 0.002f) continue
                polarMatrix(i, tf)
                Matrix.multiplyMM(tmpM, 0, view, 0, polarModel, 0)
                GLES20.glUniformMatrix4fv(pPolar.u("uModelView"), 1, false, tmpM, 0)
                GLES20.glUniform1f(pPolar.u("uT"), frac(t * polarSpd[i] + polarOff[i] * 0.13))
                GLES20.glUniform1f(pPolar.u("uA"), env * 0.85f)
                GLES20.glUniform1f(pPolar.u("uDr"), if (polarSpd[i] > 0) 1f else -1f)
                GLES20.glUniform3f(pPolar.u("uColor"), polarCol[i][0], polarCol[i][1], polarCol[i][2])
                drawMesh(pPolar, polarMeshes[i]!!)
            }
        }

        /* HUD rings + ticks */
        if (mask and Layers.HUD != 0) {
            val ha = bl(pD.hudAlpha, pC.hudAlpha, pX.hudAlpha)
            pHud.use()
            for (i in 0 until 3) {
                Matrix.setIdentityM(tmpM2, 0)
                Matrix.translateM(tmpM2, 0, 0f, 0f, -0.4f)
                Matrix.multiplyMM(mvp, 0, viewProj, 0, tmpM2, 0)
                GLES20.glUniformMatrix4fv(pHud.u("uMvp"), 1, false, mvp, 0)
                GLES20.glUniform1f(pHud.u("uT"), frac(c.hudPhase * hudSpd[i]))
                GLES20.glUniform1f(pHud.u("uA"), hudA[i] * ha)
                GLES20.glUniform1f(pHud.u("uDash"), hudDash[i])
                drawPos(pHud, hudMeshes[i]!!)
            }
            pColor.use()
            for (side in 0..1) {
                val sy = if (side == 0) 1f else -1f
                Matrix.setIdentityM(tmpM2, 0)
                Matrix.translateM(tmpM2, 0, 0f, sy * 1.66f, -0.4f)
                Matrix.multiplyMM(mvp, 0, viewProj, 0, tmpM2, 0)
                GLES20.glUniformMatrix4fv(pColor.u("uMvp"), 1, false, mvp, 0)
                GLES20.glUniform4f(pColor.u("uColor"), 0.247f, 0.824f, 1f, 0.6f * min(1f, ha))
                drawPos(pColor, tickMesh)
            }
        }

        /* route arc Tehran -> server */
        val am = arcMesh
        if (am != null && mask and Layers.ROUTE != 0 && c.arcAlpha > 0f && ap > 0f) {
            Matrix.multiplyMM(tmpM, 0, view, 0, earthModel, 0)
            val gm = arcGlowMesh
            if (gm != null) {
                pArcGlow.use()
                GLES20.glUniformMatrix4fv(pArcGlow.u("uModelView"), 1, false, tmpM, 0)
                GLES20.glUniformMatrix4fv(pArcGlow.u("uProj"), 1, false, proj, 0)
                GLES20.glUniform1f(pArcGlow.u("uP"), ap)
                GLES20.glUniform1f(pArcGlow.u("uT"), frac(t))
                GLES20.glUniform1f(pArcGlow.u("uA"), c.arcAlpha * (0.8f + 0.2f * sinT(t, 2.5f)))
                drawMesh(pArcGlow, gm)
            }
            pArc.use()
            GLES20.glUniformMatrix4fv(pArc.u("uModelView"), 1, false, tmpM, 0)
            GLES20.glUniformMatrix4fv(pArc.u("uProj"), 1, false, proj, 0)
            GLES20.glUniform1f(pArc.u("uP"), ap)
            GLES20.glUniform1f(pArc.u("uT"), frac(t))
            GLES20.glUniform1f(pArc.u("uA"), c.arcAlpha)
            drawMesh(pArc, am)
        }
        /* pulse rings at Tehran / server */
        if (mask and Layers.ROUTE != 0) {
            if (c.markerA > 0f && c.arcRaw < 1f) {
                val pa = c.ringAPhase.toFloat()
                surfaceRing(tehranLocal, 1f + pa * 1.2f, 0.7f * (1f - pa) * c.markerA)
            }
            if (hasServer && c.arcRaw >= 1f && c.arrivedT >= 0.0) {
                val pb = c.ringBPhase.toFloat()
                surfaceRing(serverLocal, 1f + pb * 1.4f, 0.85f * (1f - pb) * c.arcAlpha)
                /* one-time arrival flash ring */
                val sa = c.arrivedT.toFloat()
                if (sa < 0.9f) {
                    val fb = sa / 0.9f
                    surfaceRing(serverLocal, 1f + GlMath.eo(fb) * 4.2f, 0.95f * (1f - fb) * (1f - fb) * c.arcAlpha, true)
                }
            }
        }

        /* sprites: nodes (+ trails), HUD dots, markers */
        spriteCount = 0
        if (mask and Layers.NODES != 0) {
            val na = bl(pD.nodeAlpha, pC.nodeAlpha, pX.nodeAlpha) * nodeI
            val tr = if (mask and Layers.TRAILS != 0) bl(pD.trail, pC.trail, pX.trail) else 0f
            for (i in 0 until 3) {
                val n = orbitNodes[i]
                val dir = if (orbitPer[i] > 0) 1f else -1f
                for (j in 0 until n) {
                    val o = j.toFloat() / n + 0.07f * j
                    val u = frac(o + c.nodePhase[i])
                    orbitPoint(i, u)
                    addSprite(vB[0], vB[1], vB[2], 0.13f, 1f, 1f, 1f, na)
                    if (tr > 0.01f) {
                        for (s in 1..config.trailLength) {
                            val uu = frac((u - dir * s * 0.007f).toDouble())
                            orbitPoint(i, uu)
                            val f = 1f - s / (config.trailLength + 1f)
                            addSprite(vB[0], vB[1], vB[2], 0.13f * (0.55f + 0.4f * f), 0.75f, 0.92f, 1f, na * tr * f * 0.55f)
                        }
                    }
                }
            }
        }
        if (mask and Layers.HUD != 0) {
            for (i in 0 until 3) {
                for (d in 0 until hudDots[i]) {
                    val a = ((d.toFloat() / hudDots[i]) - frac(c.hudPhase * hudSpd[i])) * GlMath.TAU
                    val r = hudR[i] + hudW[i] / 2f
                    addSprite(cos(a) * r, sin(a) * r, -0.4f, 0.07f, 1f, 1f, 1f, 0.8f)
                }
            }
            val ax = bl(pD.axisAlpha, pC.axisAlpha, pX.axisAlpha) / pD.axisAlpha
            val markerAlpha = min(1f, 0.6f * ax) * orbI
            addSprite(0f, 1.2f, 0f, 0.1f, 0.68f, 0.94f, 1f, markerAlpha)
            addSprite(0f, 1.55f, 0f, 0.06f, 0.68f, 0.94f, 1f, markerAlpha)
            addSprite(0f, -1.2f, 0f, 0.1f, 0.68f, 0.94f, 1f, markerAlpha)
            addSprite(0f, -1.55f, 0f, 0.06f, 0.68f, 0.94f, 1f, markerAlpha)
            addSprite(0f, 1.52f, -0.4f, 0.06f, 1f, 1f, 1f, 0.9f)
            addSprite(0f, -1.52f, -0.4f, 0.06f, 1f, 1f, 1f, 0.9f)
        }
        if (mask and Layers.ORBITS != 0 && polarOn > 0.001f && c.connectedT > 0.0) {
            for (i in 0 until polarCount) {
                val env = polarEnv(i, c.connectedT.toFloat()) * polarOn
                if (env <= 0.002f) continue
                polarMatrix(i, tf)
                val head = frac(t * polarSpd[i] + polarOff[i] * 0.13)
                for (k in 0..1) {
                    val u = frac(head + k * 0.5f)
                    val a = u * GlMath.TAU
                    GlMath.transformPoint(vB, polarModel, polarR[i] * cos(a), 0f, polarR[i] * sin(a))
                    addSprite(vB[0], vB[1], vB[2], if (k == 0) 0.13f else 0.09f, 1f, 1f, 1f, env * (if (k == 0) 0.95f else 0.6f))
                }
            }
        }
        if (mask and Layers.ROUTE != 0) {
            if (c.markerA > 0f) {
                localToWorld(tehranLocal, 1.01f)
                addSprite(vB[0], vB[1], vB[2], 0.16f, 1f, 1f, 1f, c.markerA)
            }
            if (hasServer) {
                val sa = c.arrivedT.toFloat()
                if (sa >= 0f && c.arcAlpha > 0f) {
                    /* marker appears on arrival with a short pop, plus a flash glow */
                    val mb = GlMath.clamp(sa / 0.08f) * c.arcAlpha
                    val pop = 1f + 1.6f * exp(-sa * 5f)
                    localToWorld(serverLocal, 1.01f)
                    addSprite(vB[0], vB[1], vB[2], 0.2f * pop, 1f, 1f, 1f, mb)
                    val fl = exp(-sa * 4f) * 0.9f * c.arcAlpha
                    if (fl > 0.003f) {
                        localToWorld(serverLocal, 1.012f)
                        addSprite(vB[0], vB[1], vB[2], 0.55f, 0.85f, 0.98f, 1f, fl)
                    }
                }
                if (am != null && c.arcAlpha > 0f) {
                    val drawing = ap > 0f && ap < 1f
                    val looping = mode == GlobeMode.CONNECTED && c.arcRaw >= 1f
                    if (drawing || looping) {
                        arcPoint(if (drawing) ap else c.headPhase.toFloat())
                        addSprite(vB[0], vB[1], vB[2], 0.30f, 0.45f, 0.85f, 1f, 0.55f * c.arcAlpha)
                        addSprite(vB[0], vB[1], vB[2], 0.14f, 1f, 1f, 1f, (if (drawing) 1f else 0.95f) * c.arcAlpha)
                    }
                }
            }
        }
        flushSprites()

        /* core glow + rings (light from inside, drawn on top) */
        if (mask and Layers.CORE != 0) {
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            val p = pulse(t)
            val coreA = (1 - act) * (0.03f + 0.03f * breath) + connecting * (0.45f + 0.35f * p) +
                on * (0.30f + 0.08f * sinT(t, config.connectedPulseSec))
            val cs = 0.55f + connecting * (0.35f + 0.25f * p) + on * 0.2f
            billboard(gradCore, 0f, 0f, 1.0f, cs, coreA, false)
            pColor.use()
            for (i in 0 until 2) {
                val pp = frac(t * 0.7 + i * 0.5)
                val a = connecting * (1 - pp) * 0.45f
                if (a <= 0.001f) continue
                val s = 0.6f + pp * 1.4f
                Matrix.setIdentityM(tmpM2, 0)
                Matrix.translateM(tmpM2, 0, 0f, 0f, 1.0f)
                Matrix.scaleM(tmpM2, 0, s, s, s)
                Matrix.multiplyMM(mvp, 0, viewProj, 0, tmpM2, 0)
                GLES20.glUniformMatrix4fv(pColor.u("uMvp"), 1, false, mvp, 0)
                GLES20.glUniform4f(pColor.u("uColor"), 0.498f, 0.878f, 1f, a)
                drawPos(pColor, coreRingMesh)
            }
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        }

        /* background space gradient, composited under everything drawn so far
           (equivalent to the transparent WebGL canvas over the CSS background) */
        if (underBackground) {
            if (sceneOn) {
                /* mountains + cosmic sky under the globe */
                sc!!.drawUnder()
            } else {
                GLES20.glDisable(GLES20.GL_DEPTH_TEST)
                GLES20.glBlendFunc(GLES20.GL_ONE_MINUS_DST_ALPHA, GLES20.GL_ONE)
                drawBackground()
            }
        }
        /* sun flare and the lake on top */
        if (sceneOn) sc!!.drawOver()
        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    /* ------------------------------------------------------------------ */

    private fun drawEarth(mask: Int, lit: Float, coreA: Float, t: Double) {
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)
        pEarth.use()
        GLES20.glUniformMatrix4fv(pEarth.u("uModel"), 1, false, earthModel, 0)
        GLES20.glUniformMatrix4fv(pEarth.u("uViewProj"), 1, false, viewProj, 0)
        GLES20.glUniform3f(pEarth.u("uCamPos"), camX, camY, camZ)
        GLES20.glUniform3f(pEarth.u("uL"), light[0], light[1], light[2])
        GLES20.glUniform3f(pEarth.u("uPole"), earthModel[4], earthModel[5], earthModel[6])
        GLES20.glUniform1f(pEarth.u("uRelief"), reliefOn)
        GLES20.glUniform1f(pEarth.u("uLit"), lit)
        GLES20.glUniform1f(pEarth.u("uCloud"), ((t * 0.003) % 1.0).toFloat())
        GLES20.glUniform1f(pEarth.u("uCoreA"), coreA)
        GLES20.glUniform1f(pEarth.u("uLights"), if (mask and Layers.CITY_LIGHTS != 0) 1f else 0f)
        GLES20.glUniform1f(pEarth.u("uDots"), if (mask and Layers.CITY_LIGHTS != 0) 1f else 0f)
        bindTex(0, texDay, pEarth.u("uDay"))
        bindTex(1, texNight, pEarth.u("uNight"))
        bindTex(2, texMask, pEarth.u("uMask"))
        bindTex(3, texNormal, pEarth.u("uNormal"))
        drawMesh(pEarth, earthMesh)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
    }

    private fun drawAtmosphere(lit: Float, atmI: Float, bloomA: Float) {
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_FRONT)
        pAtmo.use()
        GLES20.glUniformMatrix4fv(pAtmo.u("uView"), 1, false, view, 0)
        GLES20.glUniformMatrix4fv(pAtmo.u("uProj"), 1, false, proj, 0)
        GLES20.glUniform1f(pAtmo.u("uLit"), lit * (0.3f + 0.7f * atmI))
        drawMesh(pAtmo, atmoMesh)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        billboard(gradBloom, 0f, 0f, -0.3f, 5.6f, bloomA, true)
    }

    private fun setupCamera() {
        val sw = surfaceW.toFloat(); val sh = surfaceH.toFloat()
        var rw = inputs.slotWidth; var rh = inputs.slotHeight
        var rl = inputs.slotLeft; var rt = inputs.slotTop
        if (rw < 8f || rh < 8f) {
            rw = sw; rh = sh * 0.42f; rl = 0f; rt = sh * 0.1f
        }
        /* keep the orbit system (about +-1.75 units wide) inside narrow slots */
        val refAspect = 390f / 356f
        val aspect = rw / rh
        var fovY = 30f
        if (aspect < refAspect) {
            val tanH = tan(Math.toRadians(15.0)).toFloat() * refAspect / aspect
            fovY = Math.toDegrees(atan2(tanH.toDouble(), 1.0)).toFloat() * 2f
        }
        slotTopPx = rt
        slotHPx = rh
        Matrix.perspectiveM(projRaw, 0, fovY, aspect, 0.1f, 100f)
        /* map the slot's NDC to the full surface so glows may extend beyond the slot */
        Matrix.setIdentityM(rectM, 0)
        rectM[0] = rw / sw
        rectM[5] = rh / sh
        rectM[12] = (rl + rw / 2f) / sw * 2f - 1f
        rectM[13] = 1f - (rt + rh / 2f) / sh * 2f
        Matrix.multiplyMM(proj, 0, rectM, 0, projRaw, 0)
        Matrix.setLookAtM(view, 0, camX, camY, camZ, 0f, 0f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(viewProj, 0, proj, 0, view, 0)
        val tanHalf = tan(Math.toRadians(fovY / 2.0)).toFloat()
        projScale = rh * 0.5f / tanHalf
        dotScale = rh * 0.5f * (tan(Math.toRadians(15.0)).toFloat() / tanHalf)
    }

    private fun same(a: Double, b: Double) = a == b || (a.isNaN() && b.isNaN())

    private fun drawBackground() {
        pBg.use()
        GLES20.glUniform2f(pBg.u("uSize"), surfaceW.toFloat(), surfaceH.toFloat())
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadMesh.vbo)
        attrib(pBg.a("aCorner"), 2, 2, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        disable(pBg.a("aCorner"))
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun step(cur: Float, target: Float, dt: Float, upSec: Float, downSec: Float): Float =
        if (target > cur) min(target, cur + dt / upSec) else max(target, cur - dt / downSec)

    private fun sinT(t: Double, period: Float): Float = sin((t % period) / period * Math.PI * 2).toFloat()
    private fun pulse(t: Double): Float = 0.5f + 0.5f * sinT(t, config.connectingPulseSec)
    private fun frac(x: Double): Float = (x - floor(x)).toFloat()
    private fun frac(x: Float): Float = x - floor(x)

    /** fade envelope of polar line i, lt = seconds since connected (demo v13) */
    private fun polarEnv(i: Int, connectedT: Float): Float {
        val lt = connectedT - (0.25f + i * 0.35f)
        if (lt <= 0f) return 0f
        val fadeIn = min(1f, lt / 1.0f)
        if (i < 2) return fadeIn
        val x = frac(lt / polarPeriod[i] + polarOff[i] / 9f)
        return fadeIn * (0.25f + 0.75f * sin(Math.PI.toFloat() * x).coerceAtLeast(0f).pow(0.6f))
    }

    /** model matrix of polar line i: Ry(node + drift) * Rx(inclination) */
    private fun polarMatrix(i: Int, tf: Float) {
        val ry = polarNode[i] + tf * 0.035f * (if (i % 2 == 1) -1f else 1f)
        Matrix.setRotateM(polarModel, 0, Math.toDegrees(ry.toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.rotateM(polarModel, 0, Math.toDegrees(polarIncl[i].toDouble()).toFloat(), 1f, 0f, 0f)
    }

    private fun orbitPoint(i: Int, u: Float) {
        val a = u * GlMath.TAU
        GlMath.transformPoint(vB, orbitModel[i], orbitR[i] * cos(a), 0f, orbitR[i] * sin(a))
    }

    private fun arcPoint(u: Float) {
        val n = arcPoints.size / 3
        if (n < 2) return
        val f = GlMath.clamp(u) * (n - 1)
        val i = min(n - 2, floor(f).toInt())
        val r = f - i
        vT[0] = arcPoints[i * 3] + (arcPoints[i * 3 + 3] - arcPoints[i * 3]) * r
        vT[1] = arcPoints[i * 3 + 1] + (arcPoints[i * 3 + 4] - arcPoints[i * 3 + 1]) * r
        vT[2] = arcPoints[i * 3 + 2] + (arcPoints[i * 3 + 5] - arcPoints[i * 3 + 2]) * r
        GlMath.vApplyQuat(vB, vT, qEarth)
    }

    private fun localToWorld(p: FloatArray, scale: Float) {
        vT[0] = p[0] * scale; vT[1] = p[1] * scale; vT[2] = p[2] * scale
        GlMath.vApplyQuat(vB, vT, qEarth)
    }

    private fun addSprite(x: Float, y: Float, z: Float, size: Float, r: Float, g: Float, b: Float, a: Float) {
        if (spriteCount >= maxSprites || a <= 0.002f) return
        val o = spriteCount * 8
        spriteData[o] = x; spriteData[o + 1] = y; spriteData[o + 2] = z; spriteData[o + 3] = size
        spriteData[o + 4] = r; spriteData[o + 5] = g; spriteData[o + 6] = b; spriteData[o + 7] = a
        spriteCount++
    }

    private fun flushSprites() {
        if (spriteCount == 0) return
        spriteBuffer.position(0)
        spriteBuffer.put(spriteData, 0, spriteCount * 8)
        spriteBuffer.position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, spriteVbo)
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, spriteCount * 8 * 4, spriteBuffer)
        pSprite.use()
        GLES20.glUniformMatrix4fv(pSprite.u("uView"), 1, false, view, 0)
        GLES20.glUniformMatrix4fv(pSprite.u("uProj"), 1, false, proj, 0)
        GLES20.glUniform1f(pSprite.u("uProjScale"), projScale)
        GLES20.glUniform1f(pSprite.u("uMaxPoint"), maxPointSize)
        bindTex(0, gradNode, pSprite.u("uGrad"))
        attrib(pSprite.a("aPos"), 3, 8, 0)
        attrib(pSprite.a("aSize"), 1, 8, 3)
        attrib(pSprite.a("aColor"), 4, 8, 4)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, spriteCount)
        disable(pSprite.a("aPos")); disable(pSprite.a("aSize")); disable(pSprite.a("aColor"))
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun billboard(tex: Int, x: Float, y: Float, z: Float, size: Float, alpha: Float, depthTest: Boolean) {
        if (alpha <= 0.002f) return
        if (depthTest) GLES20.glEnable(GLES20.GL_DEPTH_TEST) else GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        pBillboard.use()
        GLES20.glUniformMatrix4fv(pBillboard.u("uView"), 1, false, view, 0)
        GLES20.glUniformMatrix4fv(pBillboard.u("uProj"), 1, false, proj, 0)
        GLES20.glUniform3f(pBillboard.u("uCenter"), x, y, z)
        GLES20.glUniform1f(pBillboard.u("uSize"), size)
        GLES20.glUniform1f(pBillboard.u("uA"), alpha)
        bindTex(0, tex, pBillboard.u("uGrad"))
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadMesh.vbo)
        attrib(pBillboard.a("aCorner"), 2, 2, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        disable(pBillboard.a("aCorner"))
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    /** ring lying on the surface at p (earth local, unit), facing outwards */
    private fun surfaceRing(p: FloatArray, scale: Float, alpha: Float, flash: Boolean = false) {
        if (alpha <= 0.002f) return
        /* basis: z = p, x = up x z, y = z x x */
        val zx = p[0]; val zy = p[1]; val zz = p[2]
        var xx = zz; var xy = 0f; var xz = -zx           // (0,1,0) x z
        var l = sqrt(xx * xx + xy * xy + xz * xz)
        if (l < 1e-4f) { xx = 1f; xy = 0f; xz = 0f; l = 1f }
        xx /= l; xy /= l; xz /= l
        val yx = zy * xz - zz * xy; val yy = zz * xx - zx * xz; val yz = zx * xy - zy * xx
        val m = tmpM2
        m[0] = xx * scale; m[1] = xy * scale; m[2] = xz * scale; m[3] = 0f
        m[4] = yx * scale; m[5] = yy * scale; m[6] = yz * scale; m[7] = 0f
        m[8] = zx * scale; m[9] = zy * scale; m[10] = zz * scale; m[11] = 0f
        m[12] = zx * 1.005f; m[13] = zy * 1.005f; m[14] = zz * 1.005f; m[15] = 1f
        Matrix.multiplyMM(tmpM, 0, earthModel, 0, m, 0)
        Matrix.multiplyMM(mvp, 0, viewProj, 0, tmpM, 0)
        pColor.use()
        GLES20.glUniformMatrix4fv(pColor.u("uMvp"), 1, false, mvp, 0)
        if (flash) GLES20.glUniform4f(pColor.u("uColor"), 0.847f, 0.984f, 1f, alpha)
        else GLES20.glUniform4f(pColor.u("uColor"), 0.561f, 0.910f, 1f, alpha)
        drawPos(pColor, surfaceRingMesh)
    }

    private fun bindTex(unit: Int, tex: Int, loc: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glUniform1i(loc, unit)
    }

    private fun attrib(loc: Int, size: Int, strideFloats: Int, offsetFloats: Int) {
        if (loc < 0) return
        GLES20.glEnableVertexAttribArray(loc)
        GLES20.glVertexAttribPointer(loc, size, GLES20.GL_FLOAT, false, strideFloats * 4, offsetFloats * 4)
    }

    private fun disable(loc: Int) {
        if (loc >= 0) GLES20.glDisableVertexAttribArray(loc)
    }

    /** position(3) normal(3) uv(2) meshes */
    private fun drawMesh(p: GlProgram, m: Mesh) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, m.vbo)
        val aPos = p.a("aPos"); val aN = p.a("aNormal"); val aUv = p.a("aUv")
        attrib(aPos, 3, 8, 0)
        attrib(aN, 3, 8, 3)
        attrib(aUv, 2, 8, 6)
        m.draw()
        disable(aPos); disable(aN); disable(aUv)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    /** position(3) + scalar(1) meshes: lines and particles */
    private fun drawLines(p: GlProgram, m: Mesh) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, m.vbo)
        val aPos = p.a("aPos"); val aS = p.a("aS")
        attrib(aPos, 3, 4, 0)
        attrib(aS, 1, 4, 3)
        m.draw()
        disable(aPos); disable(aS)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    /** position-only meshes */
    private fun drawPos(p: GlProgram, m: Mesh) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, m.vbo)
        val aPos = p.a("aPos")
        attrib(aPos, 3, 3, 0)
        m.draw()
        disable(aPos)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    /** true if the surface was set up for a different quality level */
    /** free the connected scene's offscreen targets (low memory); GL thread */
    fun trimMemory() {
        if (!failed) scene?.releaseTargets()
    }

    fun needsRebuild(): Boolean = builtLowPower != inputs.lowPower

    companion object {
        /** bright cities used for network nodes and links (lat, lon) */
        val CITY_NODES = floatArrayOf(
            40.7f, -74f, 34f, -118f, 51.5f, -0.1f, 48.9f, 2.35f, 52.5f, 13.4f, 59.33f, 18.07f, 55.75f, 37.6f,
            35.69f, 51.39f, 25.2f, 55.3f, 28.6f, 77.2f, 19.1f, 72.9f, 1.35f, 103.8f, 35.7f, 139.7f, 37.5f, 127f,
            22.3f, 114.2f, -23.5f, -46.6f, -33.9f, 151.2f, 30f, 31.2f, 41f, 29f, -26.2f, 28f, 6.5f, 3.4f,
            19.4f, -99.1f, 43.7f, -79.4f, 39.9f, 116.4f, 45.5f, -73.6f, 41.9f, -87.6f, 29.8f, -95.4f, 33.7f, -84.4f,
            25.8f, -80.2f, 47.6f, -122.3f, 37.8f, -122.4f, 39.7f, -105f, 4.7f, -74.1f, -12f, -77f, -34.6f, -58.4f,
            -22.9f, -43.2f, 10.5f, -66.9f, 40.4f, -3.7f, 41.4f, 2.2f, 45.5f, 9.2f, 41.9f, 12.5f, 50.1f, 8.7f,
            52.4f, 4.9f, 50.8f, 4.4f, 53.3f, -6.3f, 55.7f, 12.6f, 59.9f, 10.8f, 60.2f, 24.9f, 52.2f, 21f,
            50.1f, 14.4f, 48.2f, 16.4f, 47.5f, 19f, 44.4f, 26.1f, 37.98f, 23.7f, 50.45f, 30.5f, 59.9f, 30.3f,
            39.9f, 32.9f, 36.2f, 37.2f, 33.5f, 36.3f, 33.3f, 44.4f, 32.65f, 51.67f, 29.6f, 52.5f, 36.3f, 59.6f,
            38.1f, 46.3f, 31.3f, 48.7f, 24.7f, 46.7f, 21.5f, 39.2f, 41.3f, 69.2f, 34.5f, 69.2f, 24.9f, 67f,
            31.5f, 74.3f, 22.6f, 88.4f, 13f, 80.3f, 12.97f, 77.6f, 23.8f, 90.4f, 13.75f, 100.5f, 21f, 105.8f,
            3.1f, 101.7f, -6.2f, 106.8f, 14.6f, 121f, 31.2f, 121.5f, 23.1f, 113.3f, 30.6f, 114.3f, 34.7f, 135.5f,
            43.1f, 141.3f, -37.8f, 145f, -36.8f, 174.8f, -1.3f, 36.8f, 9f, 38.7f, 15.5f, 32.5f, 36.8f, 3f,
            33.6f, -7.6f, 14.7f, -17.4f, -4.3f, 15.3f, -33.9f, 18.4f, 64.1f, -21.9f, 55.9f, -3.2f, 53.5f, -2.2f,
            43.3f, 5.4f, 61.5f, 23.8f, 57.7f, 12f, 63.8f, 20.3f
        )
    }
}
