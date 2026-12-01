/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation
import simd

/// Vector / quaternion helpers of GlMath.kt.  Quaternions are simd_quatf
/// (x, y, z, w), matrices are float4x4 (column-major, as Metal).
enum GlMath {
    static let pi = Float.pi
    static let tau = Float.pi * 2

    static func clamp(_ x: Float, _ a: Float = 0, _ b: Float = 1) -> Float { Swift.min(b, Swift.max(a, x)) }
    static func lin(_ t: Float, _ a: Float, _ b: Float) -> Float { clamp((t - a) / (b - a)) }
    /// ease in-out cubic
    static func eio(_ x: Float) -> Float { x < 0.5 ? 4 * x * x * x : 1 - pow(-2 * x + 2, 3) / 2 }
    /// ease in-out quad
    static func eioQuad(_ x: Float) -> Float { x < 0.5 ? 2 * x * x : 1 - pow(-2 * x + 2, 2) / 2 }
    /// ease out cubic
    static func eo(_ x: Float) -> Float { 1 - pow(1 - x, 3) }

    /// Position on the sphere for latitude/longitude (same mapping as the Earth mesh)
    static func latLon(_ lat: Double, _ lon: Double, _ r: Float = 1) -> SIMD3<Float> {
        let ph = (90.0 - lat) * .pi / 180.0
        let th = (lon + 180.0) * .pi / 180.0
        return SIMD3<Float>(
            -r * Float(sin(ph)) * Float(cos(th)),
            r * Float(cos(ph)),
            r * Float(sin(ph)) * Float(sin(th))
        )
    }

    static func qAxisAngle(_ axis: SIMD3<Float>, _ angle: Float) -> simd_quatf {
        simd_quatf(angle: angle, axis: axis)
    }

    /// Rotation that turns unit vector 'from' onto unit vector 'to'
    /// (three.js setFromUnitVectors)
    static func qFromUnitVectors(from: SIMD3<Float>, to: SIMD3<Float>) -> simd_quatf {
        var r = simd_dot(from, to) + 1
        if r < 1e-6 {
            r = 0
            if abs(from.x) > abs(from.z) {
                return simd_quatf(ix: -from.y, iy: from.x, iz: 0, r: r).normalized
            } else {
                return simd_quatf(ix: 0, iy: -from.z, iz: from.y, r: r).normalized
            }
        }
        let c = simd_cross(from, to)
        return simd_quatf(ix: c.x, iy: c.y, iz: c.z, r: r).normalized
    }

    /// angle between two orientations
    static func qAngleTo(_ a: simd_quatf, _ b: simd_quatf) -> Float {
        let d = abs(clamp(simd_dot(a.vector, b.vector), -1, 1))
        return 2 * acos(d)
    }

    /// Rotation matrix from quaternion (column-major)
    static func matFromQuat(_ q: simd_quatf) -> float4x4 {
        return float4x4(q)
    }

    /// Rotation matrix from Euler angles in three.js 'XYZ' order
    static func matFromEulerXYZ(_ x: Float, _ y: Float, _ z: Float) -> float4x4 {
        let a = cos(x), b = sin(x), c = cos(y), d = sin(y), e = cos(z), f = sin(z)
        let ae = a * e, af = a * f, be = b * e, bf = b * f
        var m = matrix_identity_float4x4
        m.columns.0 = SIMD4(c * e, af + be * d, bf - ae * d, 0)
        m.columns.1 = SIMD4(-c * f, ae - bf * d, be + af * d, 0)
        m.columns.2 = SIMD4(d, -b * c, a * c, 0)
        m.columns.3 = SIMD4(0, 0, 0, 1)
        return m
    }

    /// out = m * (x, y, z, 1)
    static func transformPoint(_ m: float4x4, _ x: Float, _ y: Float, _ z: Float) -> SIMD3<Float> {
        let v = m * SIMD4(x, y, z, 1)
        return SIMD3(v.x, v.y, v.z)
    }

    /// sin of t with the given period, -1..1 (GlMath.sinT)
    static func sinT(_ t: Float, _ period: Float) -> Float {
        sin(t * tau / period)
    }

    /// Deterministic pseudo random generator (Park-Miller, as in the demo)
    struct Lcg {
        private var s: Int64
        init(seed: Int64) { s = seed }

        mutating func next() -> Double {
            s = (s * 16807) % 2147483647
            return Double(s) / 2147483647.0
        }
    }
}
