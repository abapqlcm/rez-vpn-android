/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.globe

/** Visual state the globe renderer is driven with (mapped from the real VPN state) */
enum class GlobeMode { IDLE, CONNECTING, CONNECTED, DISCONNECTING, ERROR }

/**
 * Per-state visual preset.  The renderer blends between the presets with two
 * smoothed levels (connecting activity and connected), so no state dependent
 * value is scattered through the renderer.
 */
data class VisualPreset(
    /** Earth spin speed multiplier (1 = one turn per [AnimationConfig.earthRotationSec]) */
    val earthSpin: Float,
    /** lighting level fed to the Earth/atmosphere shaders */
    val lit: Float,
    val bloom: Float,
    val orbitAlpha: Float,
    /** node movement speed multiplier along the orbits */
    val nodeSpeed: Float,
    val nodeAlpha: Float,
    val trail: Float,
    val linkAlpha: Float,
    val axisAlpha: Float,
    val hudAlpha: Float,
    val hudSpeed: Float,
    val particleAlpha: Float,
    /** breathing amplitude of atmosphere and core */
    val breath: Float
)

/** Timings and quality settings (defaults match the approved v12 demo) */
data class AnimationConfig(
    val earthRotationSec: Float = 60f,
    val innerOrbitSec: Float = 20f,
    val middleOrbitSec: Float = 30f,
    val outerOrbitSec: Float = 45f,
    val hudRotationSec: Float = 40f,
    val idleBreathSec: Float = 4f,
    val activeBreathSec: Float = 2.5f,
    val connectingPulseSec: Float = 1.5f,
    val connectedPulseSec: Float = 3f,
    /** activation ramp of the "connecting" level */
    val activateSec: Float = 0.6f,
    /** ramp of the "connected" level */
    val connectedRampSec: Float = 0.8f,
    /** calm-down ramp when disconnecting / on errors */
    val deactivateSec: Float = 1.6f,
    /** turning the globe towards Iran (v14: quicker, was 2.5 s) */
    val turnSec: Float = 1.8f,
    /** drawing the route arc Tehran -> server (v14: quicker, was 1.8 s) */
    val arcDrawSec: Float = 1.3f,
    /** reveal of the connected aurora scene (sky, aurora, rings, landscape) */
    val sceneRevealSec: Float = 1.3f,
    /** fade out of the scene after disconnecting */
    val sceneHideSec: Float = 0.9f,
    val trailLength: Int = 4,
    val particleCount: Int = 900,
    val sphereSegments: Int = 160,
    val lowPowerSphereSegments: Int = 96
)

object GlobePresets {
    val DISCONNECTED = VisualPreset(
        earthSpin = 1f, lit = 0.25f, bloom = 0.55f, orbitAlpha = 0.6f, nodeSpeed = 0.35f,
        nodeAlpha = 0.35f, trail = 0.08f, linkAlpha = 0.08f, axisAlpha = 0.35f, hudAlpha = 0.8f,
        hudSpeed = 0.6f, particleAlpha = 1f, breath = 0.05f
    )
    val CONNECTING = VisualPreset(
        earthSpin = 1f, lit = 0.5f, bloom = 0.75f, orbitAlpha = 0.95f, nodeSpeed = 1f,
        nodeAlpha = 0.75f, trail = 0.9f, linkAlpha = 0.2f, axisAlpha = 0.6f, hudAlpha = 1.05f,
        hudSpeed = 1f, particleAlpha = 1f, breath = 0.12f
    )
    val CONNECTED = VisualPreset(
        earthSpin = 1f, lit = 1f, bloom = 1f, orbitAlpha = 1.25f, nodeSpeed = 1f,
        nodeAlpha = 1f, trail = 0.5f, linkAlpha = 0.32f, axisAlpha = 0.8f, hudAlpha = 1.2f,
        hudSpeed = 1f, particleAlpha = 1f, breath = 0.12f
    )

    /** value = D + (C - D) * conn + (X - C) * on  (conn, on in 0..1) */
    fun blend(d: Float, c: Float, x: Float, conn: Float, on: Float) = d + (c - d) * conn + (x - c) * on
}
