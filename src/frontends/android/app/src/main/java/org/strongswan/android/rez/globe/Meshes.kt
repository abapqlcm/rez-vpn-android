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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A static mesh in GPU buffers.  Built once, never touched per frame. */
class Mesh(
    val vbo: Int,
    val ibo: Int,
    val vertexCount: Int,
    val indexCount: Int,
    /** floats per vertex */
    val stride: Int,
    val mode: Int
) {
    fun draw() {
        if (ibo != 0) {
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ibo)
            GLES20.glDrawElements(mode, indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        } else {
            GLES20.glDrawArrays(mode, 0, vertexCount)
        }
    }

    fun delete() {
        val ids = intArrayOf(vbo, ibo)
        GLES20.glDeleteBuffers(if (ibo != 0) 2 else 1, ids, 0)
    }

    companion object {
        fun upload(vertices: FloatArray, stride: Int, indices: ShortArray?, mode: Int): Mesh {
            val ids = IntArray(2)
            GLES20.glGenBuffers(if (indices != null) 2 else 1, ids, 0)
            val vb = floatBuffer(vertices)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vertices.size * 4, vb, GLES20.GL_STATIC_DRAW)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            if (indices != null) {
                val ib = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
                ib.put(indices).position(0)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[1])
                GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, indices.size * 2, ib, GLES20.GL_STATIC_DRAW)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
            }
            return Mesh(ids[0], if (indices != null) ids[1] else 0, vertices.size / stride, indices?.size ?: 0, stride, mode)
        }

        fun floatBuffer(data: FloatArray): FloatBuffer {
            val b = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            b.put(data).position(0)
            return b
        }

        @Suppress("unused")
        fun shortBuffer(data: ShortArray): ShortBuffer {
            val b = ByteBuffer.allocateDirect(data.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
            b.put(data).position(0)
            return b
        }
    }
}

/** Geometry generators mirroring the three.js geometries of the approved demo */
object Geometry {
    /**
     * Sphere as three.js SphereGeometry: position, normal, uv (8 floats).
     * uv.y = 0 at the north pole (textures are uploaded top row first).
     */
    fun sphere(radius: Float, widthSeg: Int, heightSeg: Int): Pair<FloatArray, ShortArray> {
        val verts = FloatArray((widthSeg + 1) * (heightSeg + 1) * 8)
        var o = 0
        for (iy in 0..heightSeg) {
            val v = iy.toFloat() / heightSeg
            for (ix in 0..widthSeg) {
                val u = ix.toFloat() / widthSeg
                val x = -radius * cos(u * GlMath.TAU) * sin(v * GlMath.PI)
                val y = radius * cos(v * GlMath.PI)
                val z = radius * sin(u * GlMath.TAU) * sin(v * GlMath.PI)
                val l = sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
                verts[o++] = x; verts[o++] = y; verts[o++] = z
                verts[o++] = x / l; verts[o++] = y / l; verts[o++] = z / l
                verts[o++] = u; verts[o++] = v
            }
        }
        val idx = ArrayList<Short>()
        val row = widthSeg + 1
        for (iy in 0 until heightSeg) {
            for (ix in 0 until widthSeg) {
                val a = iy * row + ix + 1
                val b = iy * row + ix
                val c = (iy + 1) * row + ix
                val d = (iy + 1) * row + ix + 1
                if (iy != 0) { idx.add(a.toShort()); idx.add(b.toShort()); idx.add(d.toShort()) }
                if (iy != heightSeg - 1) { idx.add(b.toShort()); idx.add(c.toShort()); idx.add(d.toShort()) }
            }
        }
        return Pair(verts, idx.toShortArray())
    }

    /**
     * Tube around a closed circle of radius r in the XZ plane (orbit paths):
     * position, normal, uv (uv.x runs along the orbit).
     */
    fun orbitTube(r: Float, tubeRadius: Float, segments: Int, radial: Int): Pair<FloatArray, ShortArray> {
        val verts = FloatArray((segments + 1) * (radial + 1) * 8)
        var o = 0
        for (i in 0..segments) {
            val u = i.toFloat() / segments
            val a = u * GlMath.TAU
            val cx = r * cos(a); val cz = r * sin(a)
            /* frame: N radial, B = up */
            val nx = cos(a); val nz = sin(a)
            for (j in 0..radial) {
                val p = j.toFloat() / radial * GlMath.TAU
                val sn = sin(p); val cs = -cos(p)
                val dx = cs * nx
                val dy = sn
                val dz = cs * nz
                verts[o++] = cx + tubeRadius * dx; verts[o++] = tubeRadius * dy; verts[o++] = cz + tubeRadius * dz
                verts[o++] = dx; verts[o++] = dy; verts[o++] = dz
                verts[o++] = u; verts[o++] = j.toFloat() / radial
            }
        }
        return Pair(verts, tubeIndices(segments, radial))
    }

    /**
     * Tube along a sampled path (route arc): points = 3 floats per sample.
     */
    fun pathTube(points: FloatArray, tubeRadius: Float, radial: Int): Pair<FloatArray, ShortArray> {
        val n = points.size / 3
        val segments = n - 1
        val verts = FloatArray(n * (radial + 1) * 8)
        var o = 0
        val t = FloatArray(3); val nrm = FloatArray(3); val bin = FloatArray(3)
        for (i in 0 until n) {
            val i0 = maxOf(0, i - 1); val i1 = minOf(n - 1, i + 1)
            t[0] = points[i1 * 3] - points[i0 * 3]
            t[1] = points[i1 * 3 + 1] - points[i0 * 3 + 1]
            t[2] = points[i1 * 3 + 2] - points[i0 * 3 + 2]
            GlMath.vNormalize(t)
            /* normal: radial direction of the point (away from Earth center) made perpendicular to t */
            nrm[0] = points[i * 3]; nrm[1] = points[i * 3 + 1]; nrm[2] = points[i * 3 + 2]
            val d = GlMath.vDot(nrm, t)
            nrm[0] -= d * t[0]; nrm[1] -= d * t[1]; nrm[2] -= d * t[2]
            GlMath.vNormalize(nrm)
            bin[0] = t[1] * nrm[2] - t[2] * nrm[1]
            bin[1] = t[2] * nrm[0] - t[0] * nrm[2]
            bin[2] = t[0] * nrm[1] - t[1] * nrm[0]
            for (j in 0..radial) {
                val p = j.toFloat() / radial * GlMath.TAU
                val sn = sin(p); val cs = -cos(p)
                val dx = cs * nrm[0] + sn * bin[0]
                val dy = cs * nrm[1] + sn * bin[1]
                val dz = cs * nrm[2] + sn * bin[2]
                verts[o++] = points[i * 3] + tubeRadius * dx
                verts[o++] = points[i * 3 + 1] + tubeRadius * dy
                verts[o++] = points[i * 3 + 2] + tubeRadius * dz
                verts[o++] = dx; verts[o++] = dy; verts[o++] = dz
                verts[o++] = i.toFloat() / segments; verts[o++] = j.toFloat() / radial
            }
        }
        return Pair(verts, tubeIndices(segments, radial))
    }

    private fun tubeIndices(segments: Int, radial: Int): ShortArray {
        val idx = ShortArray(segments * radial * 6)
        var o = 0
        for (j in 1..segments) {
            for (i in 1..radial) {
                val a = (radial + 1) * (j - 1) + (i - 1)
                val b = (radial + 1) * j + (i - 1)
                val c = (radial + 1) * j + i
                val d = (radial + 1) * (j - 1) + i
                idx[o++] = a.toShort(); idx[o++] = b.toShort(); idx[o++] = d.toShort()
                idx[o++] = b.toShort(); idx[o++] = c.toShort(); idx[o++] = d.toShort()
            }
        }
        return idx
    }

    /** Flat ring in the XY plane (three.js RingGeometry, 1 phi segment): position only */
    fun ring(inner: Float, outer: Float, segments: Int): Pair<FloatArray, ShortArray> {
        val verts = FloatArray((segments + 1) * 2 * 3)
        var o = 0
        for (i in 0..segments) {
            val a = i.toFloat() / segments * GlMath.TAU
            verts[o++] = inner * cos(a); verts[o++] = inner * sin(a); verts[o++] = 0f
            verts[o++] = outer * cos(a); verts[o++] = outer * sin(a); verts[o++] = 0f
        }
        val idx = ShortArray(segments * 6)
        o = 0
        for (i in 0 until segments) {
            val a = i * 2; val b = i * 2 + 1; val c = i * 2 + 3; val d = i * 2 + 2
            idx[o++] = a.toShort(); idx[o++] = b.toShort(); idx[o++] = d.toShort()
            idx[o++] = b.toShort(); idx[o++] = c.toShort(); idx[o++] = d.toShort()
        }
        return Pair(verts, idx)
    }

    /** Axis aligned rectangle in the XY plane centered at origin (position only) */
    fun rect(w: Float, h: Float): FloatArray = floatArrayOf(
        -w / 2, -h / 2, 0f, w / 2, -h / 2, 0f, -w / 2, h / 2, 0f, w / 2, h / 2, 0f
    )

    /** Unit quad corners for billboards / full screen passes (x, y in -1..1) */
    val QUAD = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
}
