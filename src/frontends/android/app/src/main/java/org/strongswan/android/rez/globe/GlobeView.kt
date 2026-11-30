/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.globe

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.view.Choreographer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import kotlin.math.max

/**
 * GLSurfaceView hosting the orbit globe.  Frames are requested from the
 * Choreographer (every vsync, every second one in low power mode) and only
 * while the view is resumed and visible.
 */
@SuppressLint("ViewConstructor")
class GlobeSurfaceView(
    context: Context,
    val inputs: GlobeInputs,
    onFailure: (String) -> Unit
) : GLSurfaceView(context), Choreographer.FrameCallback {
    private var running = false
    private var frameToggle = false
    var active = true
        set(value) {
            field = value
            updateLoop()
        }
    private var resumed = false
    private val renderer: GlobeRenderer

    /** low memory: drop the connected scene's offscreen targets (re-baked when needed) */
    private val memoryCallbacks = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) queueEvent { renderer.trimMemory() }
        }

        override fun onLowMemory() {
            queueEvent { renderer.trimMemory() }
        }

        override fun onConfigurationChanged(newConfig: Configuration) {}
    }

    init {
        /* OpenGL ES 3 when available (ETC2 compressed 8K Earth textures), else ES 2 */
        setEGLContextFactory(ContextFactory())
        setEGLConfigChooser(ConfigChooser())
        holder.setFormat(PixelFormat.RGBA_8888)
        preserveEGLContextOnPause = true
        val main = Handler(Looper.getMainLooper())
        renderer = GlobeRenderer(context.assets, inputs, resources.displayMetrics.density) { msg ->
            main.post { onFailure(msg) }
        }
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun resumeRendering() {
        if (!resumed) {
            resumed = true
            onResume()
        }
        updateLoop()
    }

    fun pauseRendering() {
        if (resumed) {
            resumed = false
            onPause()
        }
        updateLoop()
    }

    private fun updateLoop() {
        val want = resumed && active
        if (want && !running) {
            running = true
            Choreographer.getInstance().postFrameCallback(this)
        } else if (!want && running) {
            running = false
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        frameToggle = !frameToggle
        /* 30 fps in low power mode and once the connected scene has settled */
        if ((!inputs.lowPower && !inputs.halfRate) || frameToggle) requestRender()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        context.applicationContext.registerComponentCallbacks(memoryCallbacks)
    }

    override fun onDetachedFromWindow() {
        context.applicationContext.unregisterComponentCallbacks(memoryCallbacks)
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        super.onDetachedFromWindow()
    }

    /** ES 3 context, falling back to ES 2 (the shaders are GLSL ES 1.00) */
    private class ContextFactory : EGLContextFactory {
        override fun createContext(egl: EGL10, display: EGLDisplay, config: EGLConfig): javax.microedition.khronos.egl.EGLContext {
            val clientVersion = 0x3098 /* EGL_CONTEXT_CLIENT_VERSION */
            for (v in intArrayOf(3, 2)) {
                val ctx = egl.eglCreateContext(display, config, EGL10.EGL_NO_CONTEXT, intArrayOf(clientVersion, v, EGL10.EGL_NONE))
                if (ctx != null && ctx != EGL10.EGL_NO_CONTEXT) return ctx
            }
            return EGL10.EGL_NO_CONTEXT
        }

        override fun destroyContext(egl: EGL10, display: EGLDisplay, context: javax.microedition.khronos.egl.EGLContext) {
            egl.eglDestroyContext(display, context)
        }
    }

    /** RGBA8888 + depth, 4x MSAA when available */
    private class ConfigChooser : EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            /* EGL_OPENGL_ES3_BIT_KHR | EGL_OPENGL_ES2_BIT first, then ES2 only */
            for (renderable in intArrayOf(0x40 or 4, 4)) {
                chooseWith(egl, display, renderable)?.let { return it }
            }
            throw IllegalArgumentException("no usable EGL config")
        }

        private fun chooseWith(egl: EGL10, display: EGLDisplay, renderable: Int): EGLConfig? {
            val attempts = arrayOf(
                intArrayOf(
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, 16, EGL10.EGL_RENDERABLE_TYPE, renderable,
                    EGL10.EGL_SAMPLE_BUFFERS, 1, EGL10.EGL_SAMPLES, 4, EGL10.EGL_NONE
                ),
                intArrayOf(
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, 16, EGL10.EGL_RENDERABLE_TYPE, renderable, EGL10.EGL_NONE
                ),
                intArrayOf(
                    EGL10.EGL_RED_SIZE, 5, EGL10.EGL_GREEN_SIZE, 6, EGL10.EGL_BLUE_SIZE, 5,
                    EGL10.EGL_DEPTH_SIZE, 16, EGL10.EGL_RENDERABLE_TYPE, renderable, EGL10.EGL_NONE
                )
            )
            for (attr in attempts) {
                val num = IntArray(1)
                val configs = arrayOfNulls<EGLConfig>(1)
                if (egl.eglChooseConfig(display, attr, configs, 1, num) && num[0] > 0 && configs[0] != null) {
                    return configs[0]!!
                }
            }
            return null
        }
    }
}

/**
 * The globe layer.  Fills its parent (usually the whole screen behind the UI);
 * the Earth is framed inside [slot] (px, relative to this layer).
 */
@Composable
fun GlobeLayer(
    modifier: Modifier,
    mode: GlobeMode,
    serverLat: Double,
    serverLon: Double,
    slot: Rect,
    active: Boolean,
    lowPower: Boolean
) {
    var failed by remember { mutableStateOf(false) }
    if (failed) {
        FallbackGlobe(modifier, mode, slot)
        return
    }
    val inputs = remember { GlobeInputs() }
    inputs.mode = mode
    inputs.serverLat = serverLat
    inputs.serverLon = serverLon
    inputs.slotLeft = slot.left
    inputs.slotTop = slot.top
    inputs.slotWidth = slot.width
    inputs.slotHeight = slot.height
    inputs.lowPower = lowPower

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var view by remember { mutableStateOf<GlobeSurfaceView?>(null) }

    androidx.compose.runtime.key(lowPower) {
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                try {
                    GlobeSurfaceView(ctx, inputs) { failed = true }.also { view = it }
                } catch (e: Throwable) {
                    failed = true
                    android.view.View(ctx)
                }
            },
            update = { v -> (v as? GlobeSurfaceView)?.active = active }
        )
    }

    DisposableEffect(lifecycle, view) {
        val v = view
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> v?.resumeRendering()
                Lifecycle.Event.ON_PAUSE -> v?.pauseRendering()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) v?.resumeRendering()
        onDispose {
            lifecycle.removeObserver(observer)
            v?.pauseRendering()
        }
    }
}

/**
 * Graceful fallback when OpenGL ES can't be used: a simple shaded sphere with
 * rings drawn with Compose (still state dependent, much less detailed).
 */
@Composable
fun FallbackGlobe(modifier: Modifier, mode: GlobeMode, slot: Rect) {
    var time by remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { time = (it - start) / 1e9f }
        }
    }
    val active = mode == GlobeMode.CONNECTING || mode == GlobeMode.CONNECTED
    Canvas(modifier.fillMaxSize()) {
        val s = if (slot.width > 8f) slot else Rect(0f, size.height * 0.1f, size.width, size.height * 0.52f)
        val c = Offset(s.center.x, s.center.y)
        val r = max(10f, minOf(s.width, s.height) * 0.34f)
        drawCircle(
            Brush.radialGradient(listOf(Color(0x5546AFFF), Color.Transparent), c, r * 1.5f), r * 1.5f, c
        )
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFF2B6FB8), Color(0xFF0B2A5A), Color(0xFF041226)),
                Offset(c.x - r * 0.35f, c.y - r * 0.35f), r * 1.6f
            ), r, c
        )
        val a = if (active) 0.6f else 0.3f
        for (i in 0 until 3) {
            rotate(time * (8f + i * 5f) * (if (i == 1) -1 else 1), c) {
                drawOval(
                    Color(0xFF3FD2FF).copy(alpha = a * (1f - i * 0.2f)),
                    topLeft = Offset(c.x - r * (1.5f - i * 0.1f), c.y - r * 0.35f),
                    size = androidx.compose.ui.geometry.Size(r * (3f - i * 0.2f), r * 0.7f),
                    style = Stroke(width = 1.5f)
                )
            }
        }
    }
}
