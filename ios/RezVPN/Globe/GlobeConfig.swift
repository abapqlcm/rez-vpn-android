/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation

/// Visual state the globe renderer is driven with (mapped from the real VPN state)
enum GlobeMode {
    case idle, connecting, connected, disconnecting, error
}

/// Per-state visual preset.  The renderer blends between the presets with two
/// smoothed levels (connecting activity and connected), so no state dependent
/// value is scattered through the renderer.
struct VisualPreset {
    /// Earth spin speed multiplier (1 = one turn per AnimationConfig.earthRotationSec)
    var earthSpin: Float
    /// lighting level fed to the Earth/atmosphere shaders
    var lit: Float
    var bloom: Float
    var orbitAlpha: Float
    /// node movement speed multiplier along the orbits
    var nodeSpeed: Float
    var nodeAlpha: Float
    var trail: Float
    var linkAlpha: Float
    var axisAlpha: Float
    var hudAlpha: Float
    var hudSpeed: Float
    var particleAlpha: Float
    /// breathing amplitude of atmosphere and core
    var breath: Float
}

/// Timings and quality settings (defaults match the approved v12 demo)
struct AnimationConfig {
    var earthRotationSec: Float = 60
    var innerOrbitSec: Float = 20
    var middleOrbitSec: Float = 30
    var outerOrbitSec: Float = 45
    var hudRotationSec: Float = 40
    var idleBreathSec: Float = 4
    var activeBreathSec: Float = 2.5
    var connectingPulseSec: Float = 1.5
    var connectedPulseSec: Float = 3
    /// activation ramp of the "connecting" level
    var activateSec: Float = 0.6
    /// ramp of the "connected" level
    var connectedRampSec: Float = 0.8
    /// calm-down ramp when disconnecting / on errors
    var deactivateSec: Float = 1.6
    /// turning the globe towards Iran (v14: quicker, was 2.5 s)
    var turnSec: Float = 1.8
    /// drawing the route arc Tehran -> server (v14: quicker, was 1.8 s)
    var arcDrawSec: Float = 1.3
    /// reveal of the connected aurora scene (sky, aurora, rings, landscape)
    var sceneRevealSec: Float = 1.3
    /// fade out of the scene after disconnecting
    var sceneHideSec: Float = 0.9
    var trailLength: Int = 4
    var particleCount: Int = 900
    var sphereSegments: Int = 160
    var lowPowerSphereSegments: Int = 96
}

enum GlobePresets {
    static let disconnected = VisualPreset(
        earthSpin: 1, lit: 0.25, bloom: 0.55, orbitAlpha: 0.6, nodeSpeed: 0.35,
        nodeAlpha: 0.35, trail: 0.08, linkAlpha: 0.08, axisAlpha: 0.35, hudAlpha: 0.8,
        hudSpeed: 0.6, particleAlpha: 1, breath: 0.05
    )
    static let connecting = VisualPreset(
        earthSpin: 1, lit: 0.5, bloom: 0.75, orbitAlpha: 0.95, nodeSpeed: 1,
        nodeAlpha: 0.75, trail: 0.9, linkAlpha: 0.2, axisAlpha: 0.6, hudAlpha: 1.05,
        hudSpeed: 1, particleAlpha: 1, breath: 0.12
    )
    static let connected = VisualPreset(
        earthSpin: 1, lit: 1, bloom: 1, orbitAlpha:1.25, nodeSpeed: 1,
        nodeAlpha: 1, trail: 0.5, linkAlpha: 0.32, axisAlpha: 0.8, hudAlpha: 1.2,
        hudSpeed: 1, particleAlpha: 1, breath: 0.12
    )

    /// value = D + (C - D) * conn + (X - C) * on  (conn, on in 0..1)
    static func blend(_ d: Float, _ c: Float, _ x: Float, _ conn: Float, _ on: Float) -> Float {
        d + (c - d) * conn + (x - c) * on
    }
}
