/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation
import Metal
import simd

/// A static mesh in GPU buffers.  Built once, never touched per frame.
/// Vertex layout matches the Kotlin Mesh: position(3) normal(3) uv(2), or
/// position-only meshes (stride 3 / 2).
final class Mesh {
    let vertexBuffer: MTLBuffer
    let indexBuffer: MTLBuffer?      // uint16
    let vertexCount: Int
    let indexCount: Int
    /// floats per vertex
    let stride: Int
    /// .triangle / .line / .point
    let primitive: MTLPrimitiveType
    /// true when the vertices were not given as a flat Float array (custom packed layout)
    let customLayout: Bool

    init(device: MTLDevice, vertices: [Float], stride: Int,
         indices: [UInt16]? = nil, primitive: MTLPrimitiveType = .triangle) {
        self.vertexBuffer = device.makeBuffer(bytes: vertices,
                                              length: vertices.count * MemoryLayout<Float>.size,
                                              options: .storageModeShared)!
        if let indices = indices {
            self.indexBuffer = device.makeBuffer(bytes: indices,
                                                 length: indices.count * MemoryLayout<UInt16>.size,
                                                 options: .storageModeShared)
            self.indexCount = indices.count
        } else {
            self.indexBuffer = nil
            self.indexCount = 0
        }
        self.vertexCount = vertices.count / stride
        self.stride = stride
        self.primitive = primitive
        self.customLayout = false
    }

    /// mesh with a pre-built vertex buffer (any vertex struct) and uint16 indices
    init(vertexBuffer: MTLBuffer, indexBuffer: MTLBuffer?, vertexCount: Int, indexCount: Int,
         primitive: MTLPrimitiveType = .triangle) {
        self.vertexBuffer = vertexBuffer
        self.indexBuffer = indexBuffer
        self.vertexCount = vertexCount
        self.indexCount = indexCount
        self.stride = 0
        self.primitive = primitive
        self.customLayout = true
    }

    /// index buffer as MTLBuffer (uint16)
    var indexType: MTLIndexType { .uint16 }
}

/// Geometry generators mirroring the three.js geometries of the approved demo
/// (Meshes.kt / Geometry object).
enum Geometry {
    struct VboIbo {
        var vertices: [Float]
        var indices: [UInt16]
    }

    /// Sphere as three.js SphereGeometry: position, normal, uv (8 floats).
    /// uv.y = 0 at the north pole (textures are uploaded top row first).
    static func sphere(radius: Float, widthSeg: Int, heightSeg: Int) -> VboIbo {
        var verts = [Float]()
        verts.reserveCapacity((widthSeg + 1) * (heightSeg + 1) * 8)
        for iy in 0...heightSeg {
            let v = Float(iy) / Float(heightSeg)
            for ix in 0...widthSeg {
                let u = Float(ix) / Float(widthSeg)
                let x = -radius * cos(u * GlMath.tau) * sin(v * GlMath.pi)
                let y = radius * cos(v * GlMath.pi)
                let z = radius * sin(u * GlMath.tau) * sin(v * GlMath.pi)
                let l = max(sqrt(x * x + y * y + z * z), 1e-6)
                verts.append(contentsOf: [x, y, z, x / l, y / l, z / l, u, v])
            }
        }
        var idx = [UInt16]()
        let row = widthSeg + 1
        for iy in 0..<heightSeg {
            for ix in 0..<widthSeg {
                let a = UInt16(iy * row + ix + 1)
                let b = UInt16(iy * row + ix)
                let c = UInt16((iy + 1) * row + ix)
                let d = UInt16((iy + 1) * row + ix + 1)
                if iy != 0 { idx.append(contentsOf: [a, b, d]) }
                if iy != heightSeg - 1 { idx.append(contentsOf: [b, c, d]) }
            }
        }
        return VboIbo(vertices: verts, indices: idx)
    }

    /// Tube around a closed circle of radius r in the XZ plane (orbit paths):
    /// position, normal, uv (uv.x runs along the orbit).
    static func orbitTube(r: Float, tubeRadius: Float, segments: Int, radial: Int) -> VboIbo {
        var verts = [Float]()
        verts.reserveCapacity((segments + 1) * (radial + 1) * 8)
        for i in 0...segments {
            let u = Float(i) / Float(segments)
            let a = u * GlMath.tau
            let cx = r * cos(a), cz = r * sin(a)
            // frame: N radial, B = up
            let nx = cos(a), nz = sin(a)
            for j in 0...radial {
                let p = Float(j) / Float(radial) * GlMath.tau
                let sn = sin(p), cs = -cos(p)
                let dx = cs * nx, dy = sn, dz = cs * nz
                verts.append(contentsOf: [
                    cx + tubeRadius * dx, tubeRadius * dy, cz + tubeRadius * dz,
                    dx, dy, dz,
                    u, Float(j) / Float(radial),
                ])
            }
        }
        return VboIbo(vertices: verts, indices: tubeIndices(segments: segments, radial: radial))
    }

    /// Tube along a sampled path (route arc): points = 3 floats per sample.
    static func pathTube(points: [Float], tubeRadius: Float, radial: Int) -> VboIbo {
        let n = points.count / 3
        let segments = n - 1
        var verts = [Float]()
        verts.reserveCapacity(n * (radial + 1) * 8)
        var t = SIMD3<Float>(0, 0, 0)
        var nrm = SIMD3<Float>(0, 0, 0)
        var bin = SIMD3<Float>(0, 0, 0)
        for i in 0..<n {
            let i0 = max(0, i - 1), i1 = min(n - 1, i + 1)
            t = SIMD3<Float>(points[i1 * 3] - points[i0 * 3],
                             points[i1 * 3 + 1] - points[i0 * 3 + 1],
                             points[i1 * 3 + 2] - points[i0 * 3 + 2])
            t = simd_normalize(t)
            // normal: radial direction of the point (away from Earth center) made perpendicular to t
            nrm = SIMD3<Float>(points[i * 3], points[i * 3 + 1], points[i * 3 + 2])
            let d = simd_dot(nrm, t)
            nrm -= d * t
            nrm = simd_normalize(nrm)
            bin = simd_cross(t, nrm)
            for j in 0...radial {
                let p = Float(j) / Float(radial) * GlMath.tau
                let sn = sin(p), cs = -cos(p)
                let dx = cs * nrm.x + sn * bin.x
                let dy = cs * nrm.y + sn * bin.y
                let dz = cs * nrm.z + sn * bin.z
                verts.append(contentsOf: [
                    points[i * 3] + tubeRadius * dx,
                    points[i * 3 + 1] + tubeRadius * dy,
                    points[i * 3 + 2] + tubeRadius * dz,
                    dx, dy, dz,
                    Float(i) / Float(segments), Float(j) / Float(radial),
                ])
            }
        }
        return VboIbo(vertices: verts, indices: tubeIndices(segments: segments, radial: radial))
    }

    static func tubeIndices(segments: Int, radial: Int) -> [UInt16] {
        var idx = [UInt16]()
        idx.reserveCapacity(segments * radial * 6)
        for j in 1...segments {
            for i in 1...radial {
                let a = UInt16((radial + 1) * (j - 1) + (i - 1))
                let b = UInt16((radial + 1) * j + (i - 1))
                let c = UInt16((radial + 1) * j + i)
                let d = UInt16((radial + 1) * (j - 1) + i)
                idx.append(contentsOf: [a, b, d, b, c, d])
            }
        }
        return idx
    }

    /// Flat ring in the XY plane (three.js RingGeometry, 1 phi segment): position only
    static func ring(inner: Float, outer: Float, segments: Int) -> VboIbo {
        var verts = [Float]()
        verts.reserveCapacity((segments + 1) * 2 * 3)
        for i in 0...segments {
            let a = Float(i) / Float(segments) * GlMath.tau
            verts.append(contentsOf: [inner * cos(a), inner * sin(a), 0,
                                      outer * cos(a), outer * sin(a), 0])
        }
        var idx = [UInt16]()
        idx.reserveCapacity(segments * 6)
        for i in 0..<segments {
            let a = UInt16(i * 2), b = UInt16(i * 2 + 1), c = UInt16(i * 2 + 3), d = UInt16(i * 2 + 2)
            idx.append(contentsOf: [a, b, d, b, c, d])
        }
        return VboIbo(vertices: verts, indices: idx)
    }

    /// Axis aligned rectangle in the XY plane centered at origin (position only)
    static func rect(w: Float, h: Float) -> [Float] {
        [-w / 2, -h / 2, 0, w / 2, -h / 2, 0, -w / 2, h / 2, 0, w / 2, h / 2, 0]
    }

    /// Unit quad corners for billboards / full screen passes (x, y in -1..1)
    static let quad: [Float] = [-1, -1, 1, -1, -1, 1, 1, 1]
}
