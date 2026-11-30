/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.globe

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Small allocation-free vector/quaternion helpers working on FloatArrays.
 * Quaternions are [x, y, z, w]; matrices are column-major 4x4 (as OpenGL and
 * three.js, whose conventions the approved demo was built with).
 */
object GlMath {
    const val PI = Math.PI.toFloat()
    const val TAU = (Math.PI * 2).toFloat()

    fun clamp(x: Float, a: Float = 0f, b: Float = 1f) = min(b, max(a, x))
    fun lin(t: Float, a: Float, b: Float) = clamp((t - a) / (b - a))
    /** ease in-out cubic */
    fun eio(x: Float): Float = if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
    /** ease in-out quad */
    fun eioQuad(x: Float): Float = if (x < 0.5f) 2f * x * x else 1f - (-2f * x + 2f).pow(2) / 2f
    /** ease out cubic */
    fun eo(x: Float): Float = 1f - (1f - x).pow(3)

    /** Position on the sphere for latitude/longitude (same mapping as the Earth mesh) */
    fun latLon(out: FloatArray, lat: Double, lon: Double, r: Float = 1f) {
        val ph = Math.toRadians(90.0 - lat)
        val th = Math.toRadians(lon + 180.0)
        out[0] = (-r * sin(ph) * cos(th)).toFloat()
        out[1] = (r * cos(ph)).toFloat()
        out[2] = (r * sin(ph) * sin(th)).toFloat()
    }

    fun vNormalize(v: FloatArray) {
        val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (l > 1e-8f) {
            v[0] /= l; v[1] /= l; v[2] /= l
        }
    }

    fun vDot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    fun qSet(q: FloatArray, x: Float, y: Float, z: Float, w: Float) {
        q[0] = x; q[1] = y; q[2] = z; q[3] = w
    }

    fun qCopy(dst: FloatArray, src: FloatArray) {
        dst[0] = src[0]; dst[1] = src[1]; dst[2] = src[2]; dst[3] = src[3]
    }

    fun qAxisAngle(q: FloatArray, ax: Float, ay: Float, az: Float, angle: Float) {
        val h = angle / 2f
        val s = sin(h)
        q[0] = ax * s; q[1] = ay * s; q[2] = az * s; q[3] = cos(h)
    }

    /** out = a * b (out may alias a or b) */
    fun qMul(out: FloatArray, a: FloatArray, b: FloatArray) {
        val qax = a[0]; val qay = a[1]; val qaz = a[2]; val qaw = a[3]
        val qbx = b[0]; val qby = b[1]; val qbz = b[2]; val qbw = b[3]
        out[0] = qax * qbw + qaw * qbx + qay * qbz - qaz * qby
        out[1] = qay * qbw + qaw * qby + qaz * qbx - qax * qbz
        out[2] = qaz * qbw + qaw * qbz + qax * qby - qay * qbx
        out[3] = qaw * qbw - qax * qbx - qay * qby - qaz * qbz
    }

    fun qNormalize(q: FloatArray) {
        var l = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
        if (l == 0f) {
            qSet(q, 0f, 0f, 0f, 1f)
        } else {
            l = 1f / l
            q[0] *= l; q[1] *= l; q[2] *= l; q[3] *= l
        }
    }

    /** out = slerp(a, b, t) as three.js Quaternion.slerp (out may alias a, not b) */
    fun qSlerp(out: FloatArray, a: FloatArray, b: FloatArray, t: Float) {
        val x = a[0]; val y = a[1]; val z = a[2]; val w = a[3]
        if (t <= 0f) { qSet(out, x, y, z, w); return }
        if (t >= 1f) { qCopy(out, b); return }
        var bx = b[0]; var by = b[1]; var bz = b[2]; var bw = b[3]
        var cosHalf = w * bw + x * bx + y * by + z * bz
        if (cosHalf < 0f) {
            bx = -bx; by = -by; bz = -bz; bw = -bw
            cosHalf = -cosHalf
        }
        if (cosHalf >= 1f) { qSet(out, x, y, z, w); return }
        val sqrSin = 1f - cosHalf * cosHalf
        if (sqrSin <= 1e-6f) {
            val s = 1f - t
            qSet(out, s * x + t * bx, s * y + t * by, s * z + t * bz, s * w + t * bw)
            qNormalize(out)
            return
        }
        val sinHalf = sqrt(sqrSin)
        val halfTheta = atan2(sinHalf, cosHalf)
        val ra = sin((1f - t) * halfTheta) / sinHalf
        val rb = sin(t * halfTheta) / sinHalf
        qSet(out, x * ra + bx * rb, y * ra + by * rb, z * ra + bz * rb, w * ra + bw * rb)
    }

    /** Rotation that turns unit vector 'from' onto unit vector 'to' (three.js setFromUnitVectors) */
    fun qFromUnitVectors(q: FloatArray, from: FloatArray, to: FloatArray) {
        var r = vDot(from, to) + 1f
        if (r < 1e-6f) {
            r = 0f
            if (abs(from[0]) > abs(from[2])) qSet(q, -from[1], from[0], 0f, r)
            else qSet(q, 0f, -from[2], from[1], r)
        } else {
            qSet(
                q,
                from[1] * to[2] - from[2] * to[1],
                from[2] * to[0] - from[0] * to[2],
                from[0] * to[1] - from[1] * to[0],
                r
            )
        }
        qNormalize(q)
    }

    fun qAngleTo(a: FloatArray, b: FloatArray): Float {
        val d = abs(clamp(a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3], -1f, 1f))
        return 2f * acos(d)
    }

    /** out = q * v (rotate vector), out may alias v */
    fun vApplyQuat(out: FloatArray, v: FloatArray, q: FloatArray) {
        val vx = v[0]; val vy = v[1]; val vz = v[2]
        val qx = q[0]; val qy = q[1]; val qz = q[2]; val qw = q[3]
        val tx = 2f * (qy * vz - qz * vy)
        val ty = 2f * (qz * vx - qx * vz)
        val tz = 2f * (qx * vy - qy * vx)
        out[0] = vx + qw * tx + qy * tz - qz * ty
        out[1] = vy + qw * ty + qz * tx - qx * tz
        out[2] = vz + qw * tz + qx * ty - qy * tx
    }

    /** Rotation matrix from quaternion (column-major) */
    fun matFromQuat(m: FloatArray, q: FloatArray) {
        val x = q[0]; val y = q[1]; val z = q[2]; val w = q[3]
        val x2 = x + x; val y2 = y + y; val z2 = z + z
        val xx = x * x2; val xy = x * y2; val xz = x * z2
        val yy = y * y2; val yz = y * z2; val zz = z * z2
        val wx = w * x2; val wy = w * y2; val wz = w * z2
        m[0] = 1f - (yy + zz); m[4] = xy - wz; m[8] = xz + wy; m[12] = 0f
        m[1] = xy + wz; m[5] = 1f - (xx + zz); m[9] = yz - wx; m[13] = 0f
        m[2] = xz - wy; m[6] = yz + wx; m[10] = 1f - (xx + yy); m[14] = 0f
        m[3] = 0f; m[7] = 0f; m[11] = 0f; m[15] = 1f
    }

    /** Rotation matrix from Euler angles in three.js 'XYZ' order */
    fun matFromEulerXYZ(m: FloatArray, x: Float, y: Float, z: Float) {
        val a = cos(x); val b = sin(x); val c = cos(y); val d = sin(y); val e = cos(z); val f = sin(z)
        val ae = a * e; val af = a * f; val be = b * e; val bf = b * f
        m[0] = c * e; m[4] = -c * f; m[8] = d; m[12] = 0f
        m[1] = af + be * d; m[5] = ae - bf * d; m[9] = -b * c; m[13] = 0f
        m[2] = bf - ae * d; m[6] = be + af * d; m[10] = a * c; m[14] = 0f
        m[3] = 0f; m[7] = 0f; m[11] = 0f; m[15] = 1f
    }

    /** out = m * (x, y, z, 1) */
    fun transformPoint(out: FloatArray, m: FloatArray, x: Float, y: Float, z: Float) {
        out[0] = m[0] * x + m[4] * y + m[8] * z + m[12]
        out[1] = m[1] * x + m[5] * y + m[9] * z + m[13]
        out[2] = m[2] * x + m[6] * y + m[10] * z + m[14]
    }

    /** Deterministic pseudo random generator (Park-Miller, as in the demo) */
    class Lcg(seed: Long) {
        private var s = seed
        fun next(): Double {
            s = (s * 16807L) % 2147483647L
            return s / 2147483647.0
        }
    }
}
