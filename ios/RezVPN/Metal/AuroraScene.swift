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
import MetalKit
import CoreGraphics
import ImageIO
import simd

/// Level of the connected aurora scene for the SwiftUI UI (neon card
/// borders, SECURE pill): 0 = hidden, 1 = fully revealed.  Written by the
/// render thread, read by the UI.
enum SceneSignal {
    private static let lock = NSLock()
    private static var _level: Float = 0
    static var level: Float {
        get { lock.lock(); defer { lock.unlock() }; return _level }
        set { lock.lock(); defer { lock.unlock() }; _level = newValue }
    }
}

/// small offscreen colour target (and optional depth buffer)
final class Fbo {
    let width: Int
    let height: Int
    let texture: MTLTexture
    let depth: MTLTexture?
    let pass: MTLRenderPassDescriptor

    init?(device: MTLDevice, width w: Int, height h: Int, depth makeDepth: Bool) {
        width = max(1, w)
        height = max(1, h)
        let desc = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .bgra8Unorm,
                                                            width: width, height: height,
                                                            mipmapped: false)
        desc.usage = [.renderTarget, .shaderRead]
        desc.storageMode = .private
        guard let tex = device.makeTexture(descriptor: desc) else { return nil }
        texture = tex
        if makeDepth {
            let dd = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .depth32Float,
                                                              width: width, height: height,
                                                              mipmapped: false)
            dd.usage = [.renderTarget]
            dd.storageMode = .private
            depth = device.makeTexture(descriptor: dd)
        } else {
            depth = nil
        }
        let p = MTLRenderPassDescriptor()
        p.colorAttachments[0].texture = tex
        p.colorAttachments[0].loadAction = .clear
        p.colorAttachments[0].storeAction = .store
        p.colorAttachments[0].clearColor = MTLClearColor(red: 0, green: 0, blue: 0, alpha: 1)
        if let d = depth {
            p.depthAttachment.texture = d
            p.depthAttachment.loadAction = .clear
            p.depthAttachment.clearDepth = 1
            p.depthAttachment.storeAction = .dontCare
        }
        pass = p
    }
}

/// The connected scene of demo v14, drawn with the globe renderer's Metal
/// device: cosmic sky, moon, aurora curtains, snowy mountains, sun flare,
/// aurora ring walls around the globe and a lake reflecting the scene.
/// Low power: everything static, no rings, no reflection.
///
/// Optimised pipeline (approved "Optimized" v14):
///  - nebula + the three dense star layers are baked ONCE into a full
///    resolution texture (re-baked only when the surface size / slot changes);
///    only the sparse sparkle stars animate
///  - sky aurora curtains render at 1/4 resolution per axis, bilinear upscale
///  - the lake's reflection source renders at 1/4 resolution per axis,
///    scissored to the strip the lake actually reflects, every other frame
///
/// 2D passes are laid out in the demo's units: the screen is 390 units wide,
/// y runs down, the top of the globe slot is at y = 84 and the waterline is
/// 22 units below the slot.
final class AuroraScene {
    let lowPower: Bool

    private var pNeb: MTLRenderPipelineState!
    private var pAur: MTLRenderPipelineState!
    private var pSky: MTLRenderPipelineState!
    private var pMtn: MTLRenderPipelineState!
    private var pMtnUnder: MTLRenderPipelineState!
    private var pSkyUnder: MTLRenderPipelineState!
    private var pFlare: MTLRenderPipelineState!
    private var pLake: MTLRenderPipelineState!
    private var pRing: MTLRenderPipelineState?
    private var dpthOff: MTLDepthStencilState!     // no depth test / write
    private var dpthOn: MTLDepthStencilState!      // depth test, no write
    private var dpthWrite: MTLDepthStencilState!   // depth test + write (reflection)
    private var sampler: MTLSamplerState!
    private var quadBuffer: MTLBuffer!
    private var ringMeshes: [Mesh?] = [nil, nil, nil]

    private var device: MTLDevice!
    private var texMoon: MTLTexture?
    private var texMtn: MTLTexture?
    /// baked static sky: nebula + dense stars (full resolution)
    private var stat: Fbo?
    private var aur: Fbo?
    private var refl: Fbo?
    private var bakedKey = ""
    private var aurBaked = false
    /// reflection rendered at least once into the current target
    private var reflValid = false
    private var reflFrame = 0

    // layout (demo units)
    private var sw = 1
    private var sh = 1
    /// px per demo unit
    private var u: Float = 1
    /// demo y of the surface's top row
    private(set) var yOff: Float = 0
    /// screen height in demo units
    private var hs: Float = 844
    /// waterline
    private(set) var yw: Float = 462
    private var fp = SIMD2<Float>(0, 0)
    private var clip = SIMD4<Float>(0, 0, 0, 1)
    private let world = SIMD4<Float>(-0.707 * 1.005, 0.707 * 1.005, 0, 1)

    // reveal levels
    private(set) var raw = GlobeClock.sceneRaw
    private(set) var sky: Float = 0
    private(set) var aurA: Float = 0
    private(set) var ring: Float = 0
    private(set) var land: Float = 0
    /// scene time (s), wrapped so float precision stays fine in the shaders
    private(set) var time: Double = 0

    // aurora rings: radius, height, rx, rz, speed, gain, hue, seed
    private let ringP: [[Float]] = [
        [1.43, 0.42, 0.33, 0.17, 0.05, 0.72, 0, 1.3],
        [1.57, 0.34, 0.27, 0.11, -0.035, 0.55, 0.18, 4.1],
        [1.29, 0.26, 0.40, 0.23, 0.07, 0.42, 0.08, 7.7],
    ]
    private var ringBase: [float4x4] = [matrix_identity_float4x4, matrix_identity_float4x4, matrix_identity_float4x4]
    private var ringModel = matrix_identity_float4x4
    private var mv = matrix_identity_float4x4

    private static let aurScale: Float = 0.25       // sky aurora target, per axis
    private static let reflScale: Float = 0.25      // lake reflection target, per axis
    /// reflected strip around the waterline (demo units): the lake reads
    /// up to ~355 units above it (330 fade + ripple blur taps)
    private static let reflBandUp: Float = 370
    private static let reflBandDown: Float = 4

    init(lowPower: Bool) {
        self.lowPower = lowPower
    }

    /// Build the pipelines (called once from the renderer after setup).
    func setup(device: MTLDevice, library: MTLLibrary, quadMesh: Mesh) {
        self.device = device
        func pipe(_ vs: String, _ fs: String, blend: (MTLRenderPipelineColorAttachmentDescriptor) -> Void,
                  depth: Bool = false) throws -> MTLRenderPipelineState {
            let d = MTLRenderPipelineDescriptor()
            d.vertexFunction = library.makeFunction(name: vs)
            d.fragmentFunction = library.makeFunction(name: fs)
            d.colorAttachments[0].pixelFormat = .bgra8Unorm   // same as the MTKView drawable
            if depth { d.depthAttachmentPixelFormat = .depth32Float }
            blend(d.colorAttachments[0]!)
            return try device.makeRenderPipelineState(descriptor: d)
        }
        // blending presets of the Kotlin draw order
        func additive(_ a: MTLRenderPipelineColorAttachmentDescriptor) {
            a.isBlendingEnabled = true
            a.sourceRGBBlendFactor = .sourceAlpha
            a.destinationRGBBlendFactor = .one          // (SRC_ALPHA, ONE)
            a.sourceAlphaBlendFactor = .zero
            a.destinationAlphaBlendFactor = .one
        }
        func premulOver(_ a: MTLRenderPipelineColorAttachmentDescriptor) {
            a.isBlendingEnabled = true
            a.sourceRGBBlendFactor = .one
            a.destinationRGBBlendFactor = .oneMinusSourceAlpha   // (ONE, ONE_MINUS_SRC_ALPHA)
            a.sourceAlphaBlendFactor = .zero
            a.destinationAlphaBlendFactor = .one
        }
        func dstAlphaUnder(_ a: MTLRenderPipelineColorAttachmentDescriptor) {
            a.isBlendingEnabled = true
            a.sourceRGBBlendFactor = .oneMinusDestinationAlpha
            a.destinationRGBBlendFactor = .one          // (ONE_MINUS_DST_ALPHA, ONE)
            a.sourceAlphaBlendFactor = .zero
            a.destinationAlphaBlendFactor = .one
        }
        func opaque(_ a: MTLRenderPipelineColorAttachmentDescriptor) {}
        func additiveRGBKeepA(_ a: MTLRenderPipelineColorAttachmentDescriptor) {
            a.isBlendingEnabled = true
            a.sourceRGBBlendFactor = .one
            a.destinationRGBBlendFactor = .one          // (ONE, ONE) rgb
            a.sourceAlphaBlendFactor = .zero
            a.destinationAlphaBlendFactor = .one        // dst alpha untouched
        }
        func srcAlphaOver(_ a: MTLRenderPipelineColorAttachmentDescriptor) {
            a.isBlendingEnabled = true
            a.sourceRGBBlendFactor = .sourceAlpha
            a.destinationRGBBlendFactor = .oneMinusSourceAlpha
            a.sourceAlphaBlendFactor = .zero
            a.destinationAlphaBlendFactor = .one
        }
        do {
            pNeb = try pipe("fullVertex", "nebulaFragment", blend: opaque)
            pAur = try pipe("fullVertex", "auroraFragment", blend: opaque)
            pSky = try pipe("fullVertex", "skyFragment", blend: opaque, depth: true)
            pMtn = try pipe("rectVertex", "mountainsFragment", blend: premulOver, depth: true)
            pMtnUnder = try pipe("rectVertex", "mountainsFragment", blend: dstAlphaUnder, depth: true)
            pSkyUnder = try pipe("fullVertex", "skyFragment", blend: dstAlphaUnder, depth: true)
            pFlare = try pipe("rectVertex", "flareFragment", blend: additiveRGBKeepA, depth: true)
            pLake = try pipe("rectVertex", "lakeFragment", blend: srcAlphaOver, depth: true)
            if !lowPower {
                pRing = try pipe("ringAurVertex", "ringAurFragment", blend: additiveRGBKeepA, depth: true)
            }
        } catch {
            NSLog("RezAurora pipeline setup failed: \(error)")
            return
        }
        let dsd = MTLDepthStencilDescriptor()
        dsd.depthCompareFunction = .always      // depth test off
        dsd.isDepthWriteEnabled = false
        dpthOff = device.makeDepthStencilState(descriptor: dsd)
        let dsd2 = MTLDepthStencilDescriptor()
        dsd2.depthCompareFunction = .less       // depth test, no write
        dsd2.isDepthWriteEnabled = false
        dpthOn = device.makeDepthStencilState(descriptor: dsd2)
        let dsd3 = MTLDepthStencilDescriptor()
        dsd3.depthCompareFunction = .less
        dsd3.isDepthWriteEnabled = true
        dpthWrite = device.makeDepthStencilState(descriptor: dsd3)
        let sd = MTLSamplerDescriptor()
        sd.minFilter = .linear
        sd.magFilter = .linear
        sd.sAddressMode = .clampToEdge
        sd.tAddressMode = .clampToEdge
        sampler = device.makeSamplerState(descriptor: sd)
        quadBuffer = quadMesh.vertexBuffer   // corners as 2-float pairs
        if !lowPower {
            for i in 0..<3 {
                ringMeshes[i] = Self.cylinderMesh(device: device, r: ringP[i][0], h: ringP[i][1], seg: 900)
                ringBase[i] = GlMath.matFromEulerXYZ(ringP[i][2], 0, ringP[i][3])
            }
        }
        NSLog("REZDBG scene pipes mtn=\(pMtn != nil) lake=\(pLake != nil) flare=\(pFlare != nil) sky=\(pSky != nil)")
        texMoon = Self.loadRgbTexture(device: device, name: "moon_512.jpg")
        texMtn = Self.loadStraightRgbaTexture(device: device, name: "mountains_1024.png")
    }

    /// Free the offscreen targets (baked sky, aurora, reflection); they are
    /// re-created and re-baked on the next visible frame.
    func releaseTargets() {
        stat = nil
        aur = nil
        refl = nil
        bakedKey = ""
        aurBaked = false
        reflValid = false
    }

    /// Advance the reveal.  target = connected and the route arc has (about)
    /// landed.  The whole reveal takes revealSec.
    func update(dt: Float, target: Bool, revealSec: Float, hideSec: Float) {
        raw = target ? min(1, raw + dt / revealSec) : max(0, raw - dt / hideSec)
        GlobeClock.sceneRaw = raw
        let s = raw
        sky = ss(GlMath.lin(s, 0, 0.70))
        aurA = ss(GlMath.lin(s, 0.08, 0.82))
        ring = lowPower ? 0 : ss(GlMath.lin(s, 0.15, 0.92))
        land = ss(GlMath.lin(s, 0.25, 1))
        time = raw > 0 ? (time + Double(dt)).truncatingRemainder(dividingBy: 2400) : 0
        SceneSignal.level = s
        // hidden again: give the offscreen memory back
        if raw <= 0 && stat != nil { releaseTargets() }
    }

    var visible: Bool { raw > 0 }

    private func ss(_ x: Float) -> Float { x * x * (3 - 2 * x) }

    /// layout of the 2D layers from the globe slot; flare from the projection
    private var dbgN = 0
    func layout(surfaceW: Int, surfaceH: Int, slotTop: Float, slotH: Float, viewProj: float4x4) {
        if surfaceW != sw || surfaceH != sh { releaseTargets() }
        sw = surfaceW
        sh = surfaceH
        u = Float(surfaceW) / 390
        yOff = 84 - slotTop / u
        hs = Float(surfaceH) / u
        yw = 84 + slotH / u + 22
        let c = viewProj * world
        let w = abs(c.w) < 1e-5 ? 1 : c.w
        let nx = c.x / w, ny = c.y / w
        fp = SIMD2<Float>((nx * 0.5 + 0.5) * 390, (1 - (ny * 0.5 + 0.5)) * hs + yOff)
        dbgN += 1
        if dbgN % 120 == 1 {
            NSLog("REZDBG scene sw=\(sw) sh=\(sh) u=\(u) yOff=\(yOff) hs=\(hs) yw=\(yw) fp=\(fp) sky=\(sky) land=\(land) ring=\(ring) slotTop=\(slotTop) slotH=\(slotH) mtn=\(texMtn != nil) moon=\(texMoon != nil)")
        }
    }

    private func ensureTargets() {
        if stat == nil {
            stat = Fbo(device: device, width: sw, height: sh, depth: false)
            aur = Fbo(device: device,
                      width: max(1, Int((Float(sw) * Self.aurScale).rounded())),
                      height: max(1, Int((Float(sh) * Self.aurScale).rounded())),
                      depth: false)
            if !lowPower {
                refl = Fbo(device: device,
                           width: max(1, Int((Float(sw) * Self.reflScale).rounded())),
                           height: max(1, Int((Float(sh) * Self.reflScale).rounded())),
                           depth: true)
            }
            reflValid = false
        }
    }

    /// Offscreen passes before the main frame: static sky bake (when the
    /// layout changes), aurora curtains (every frame; once in low power mode).
    /// Leaves the encoder to the caller (creates its own ones).
    func prepare(commandBuffer: MTLCommandBuffer) {
        guard visible, device != nil else { return }
        ensureTargets()
        let key = "\(sw) x \(sh) @ \(Int((yOff * 2).rounded()))"
        if key != bakedKey {
            bakedKey = key
            aurBaked = false
            reflValid = false
            if let f = stat, let enc = commandBuffer.makeRenderCommandEncoder(descriptor: f.pass) {
                enc.setDepthStencilState(dpthOff)
                enc.setRenderPipelineState(pNeb)
                var map = MapUniforms(res: SIMD2<Float>(Float(f.width), Float(f.height)),
                                      map: SIMD2<Float>(390 / Float(f.width), yOff),
                                      t: Float(time), tw: 0)
                enc.setVertexBuffer(quadBuffer, offset: 0, index: 0)
                enc.setFragmentBytes(&map, length: MemoryLayout<MapUniforms>.stride, index: 0)
                enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
                enc.endEncoding()
            }
        }
        if aurA > 0 && (!lowPower || !aurBaked), let f = aur,
           let enc = commandBuffer.makeRenderCommandEncoder(descriptor: f.pass) {
            aurBaked = true
            enc.setDepthStencilState(dpthOff)
            enc.setRenderPipelineState(pAur)
            var map = MapUniforms(res: SIMD2<Float>(Float(f.width), Float(f.height)),
                                  map: SIMD2<Float>(390 / Float(f.width), yOff),
                                  t: lowPower ? 20 : Float(time), tw: 0)
            enc.setVertexBuffer(quadBuffer, offset: 0, index: 0)
            enc.setFragmentBytes(&map, length: MemoryLayout<MapUniforms>.stride, index: 0)
            enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
            enc.endEncoding()
        }
    }

    /// Reflection source due this frame (lake ripples sample it): every
    /// other frame, and whenever the target has no valid content yet.
    func reflectionDue() -> Bool {
        if lowPower || !visible || land <= 0 || refl == nil { return false }
        reflFrame += 1
        return !reflValid || (reflFrame & 1) == 0
    }

    /// Bind the reflection target, scissored to the reflected strip (demo y
    /// from the waterline up to the farthest row the lake samples), cleared;
    /// draw sky + mountains (opaque order).
    func beginReflection(commandBuffer: MTLCommandBuffer, earthDraw: (MTLRenderCommandEncoder) -> Void,
                         atmoDraw: (MTLRenderCommandEncoder) -> Void, ringsDraw: (MTLRenderCommandEncoder) -> Void) {
        guard let f = refl else { return }
        f.pass.colorAttachments[0].loadAction = .clear
        f.pass.colorAttachments[0].clearColor = MTLClearColor(red: 0, green: 0, blue: 0, alpha: 1)
        if let enc = commandBuffer.makeRenderCommandEncoder(descriptor: f.pass) {
            // same GL -> Metal winding flip as the main renderer
            enc.setFrontFacing(.counterClockwise)
            // target rows: row 0 = bottom of the screen; demo y grows downwards
            let pxPerUnit = Float(f.height) / hs
            let yTop = yw - Self.reflBandUp
            let yBot = yw + Self.reflBandDown
            // GL scissor rows are bottom-up; Metal's are top-down, so flip
            let r0 = max(0, Int((yOff + hs - yBot) * pxPerUnit) - 1)
            let r1 = min(f.height, Int(((yOff + hs - yTop) * pxPerUnit).rounded(.up)) + 2)
            let rows = max(1, r1 - r0)
            enc.setScissorRect(MTLScissorRect(x: 0, y: f.height - r0 - rows, width: f.width, height: rows))
            // sky (opaque) + mountains (premultiplied over), then the caller
            // draws earth / atmosphere / rings on top
            drawSky(encoder: enc, width: f.width, height: f.height)
            drawMountains(encoder: enc, width: f.width, height: f.height)
            earthDraw(enc)
            atmoDraw(enc)
            ringsDraw(enc)
            enc.endEncoding()
        }
        reflValid = true
    }

    func endReflection() {
        // scissor is per-encoder on Metal; nothing to reset here
        reflValid = true
    }

    // MARK: main surface

    /// Mountains and sky composited UNDER what was drawn so far (destination
    /// alpha = coverage), at depth 1 so the opaque Earth is skipped.
    func drawUnder(encoder: MTLRenderCommandEncoder, width: Int, height: Int) {
        encoder.setDepthStencilState(dpthOn)
        if land > 0 { drawMountains(encoder: encoder, width: width, height: height, under: true) }
        drawSky(encoder: encoder, width: width, height: height, under: true)
    }

    /// sky (opaque) then mountains over it, for surfaces without alpha
    func drawBehind(encoder: MTLRenderCommandEncoder, width: Int, height: Int) {
        encoder.setDepthStencilState(dpthOff)
        drawSky(encoder: encoder, width: width, height: height)
        if land > 0 { drawMountains(encoder: encoder, width: width, height: height) }
    }

    /// sun flare (additive) and the lake (mixed over the frame), on top
    func drawOver(encoder: MTLRenderCommandEncoder, width: Int, height: Int) {
        // the demo-unit quads run clockwise (y down): never cull them
        encoder.setCullMode(.none)
        encoder.setDepthStencilState(dpthOff)
        if sky > 0 {
            var fu = FlareUniforms(rect: rectUniforms(x0: fp.x - 260, y0: fp.y - 160,
                                                      x1: fp.x + 260, y1: fp.y + 160,
                                                      tw: width, th: height),
                                   flare: sky, fp: fp)
            encoder.setRenderPipelineState(pFlare)
            encoder.setDepthStencilState(dpthOff)
            encoder.setVertexBuffer(quadBuffer, offset: 0, index: 0)
            encoder.setVertexBytes(&fu, length: MemoryLayout<FlareUniforms>.stride, index: 1)
            encoder.setFragmentBytes(&fu, length: MemoryLayout<FlareUniforms>.stride, index: 1)
            encoder.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
        }
        if land > 0 {
            var lu = LakeUniforms(
                rect: rectUniforms(x0: 0, y0: yw, x1: 390, y1: min(yw + 332, yOff + hs + 1),
                                   tw: width, th: height),
                lake: land, yw: yw, reflOn: reflValid && refl != nil ? 1 : 0,
                scr: SIMD2<Float>(yOff, hs))
            encoder.setRenderPipelineState(pLake)
            encoder.setDepthStencilState(dpthOff)
            encoder.setVertexBuffer(quadBuffer, offset: 0, index: 0)
            encoder.setVertexBytes(&lu, length: MemoryLayout<LakeUniforms>.stride, index: 1)
            encoder.setFragmentBytes(&lu, length: MemoryLayout<LakeUniforms>.stride, index: 1)
            if reflValid, let r = refl?.texture {
                encoder.setFragmentTexture(r, index: 0)
            } else if let m = texMoon {
                encoder.setFragmentTexture(m, index: 0)
            }
            encoder.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
        }
    }

    /// Aurora ring walls (additive colour, destination alpha untouched),
    /// depth tested against the Earth.  Call with depth test enabled.
    func drawRings(encoder: MTLRenderCommandEncoder, view: float4x4, proj: float4x4) {
        guard let p = pRing, ring > 0.002 else { return }
        encoder.setRenderPipelineState(p)
        encoder.setDepthStencilState(dpthOn)
        let t = Float(time)
        for i in 0..<3 {
            guard let m = ringMeshes[i] else { continue }
            let rp = ringP[i]
            var model = ringBase[i]
                * GlMath.matFromQuat(simd_quatf(angle: Float(t * rp[4]), axis: SIMD3<Float>(0, 1, 0)))
            var u = RingAurUniforms(modelView: view * model, proj: proj,
                                    t: t, seed: rp[7], a: ring, gain: rp[5], hue: rp[6],
                                    circ: rp[0] * GlMath.tau * 129)
            encoder.setRenderPipelineState(p)
            encoder.setVertexBuffer(m.vertexBuffer, offset: 0, index: 0)
            encoder.setFragmentBytes(&u, length: MemoryLayout<RingAurUniforms>.stride, index: 1)
            encoder.setVertexBytes(&u, length: MemoryLayout<RingAurUniforms>.stride, index: 1)
            if let ib = m.indexBuffer {
                encoder.drawIndexedPrimitives(type: m.primitive, indexCount: m.indexCount,
                                              indexType: m.indexType, indexBuffer: ib,
                                              indexBufferOffset: 0)
            } else {
                encoder.drawPrimitives(type: m.primitive, vertexStart: 0, vertexCount: m.vertexCount)
            }
        }
    }

    private func rectUniforms(x0: Float, y0: Float, x1: Float, y1: Float,
                          tw: Int, th: Int) -> RectUniforms {
        RectUniforms(map: MapUniforms(res: SIMD2<Float>(Float(tw), Float(th)),
                                      map: SIMD2<Float>(390 / Float(tw), yOff), t: Float(time), tw: 1),
                     rect: SIMD4<Float>(x0, y0, x1, y1),
                     mapV: SIMD2<Float>(yOff, hs))
    }

    private func drawSky(encoder: MTLRenderCommandEncoder, width: Int, height: Int, under: Bool = false) {
        // the demo-unit quads run clockwise (y down): never cull them
        encoder.setCullMode(.none)
        guard let statTex = stat?.texture, let aurTex = aur?.texture else { return }
        encoder.setRenderPipelineState(under ? pSkyUnder : pSky)
        encoder.setDepthStencilState(dpthOff)
        encoder.setVertexBuffer(quadBuffer, offset: 0, index: 0)
        var su = SkyUniforms(map: MapUniforms(res: SIMD2<Float>(Float(width), Float(height)),
                                              map: SIMD2<Float>(390 / Float(width), yOff),
                                              t: Float(time), tw: lowPower ? 0 : 1),
                             sky: sky, aur: aurA,
                             moonA: sky,
                             moonC: SIMD2<Float>(336, 124))
        encoder.setFragmentBytes(&su, length: MemoryLayout<SkyUniforms>.stride, index: 0)
        encoder.setFragmentTexture(statTex, index: 0)
        encoder.setFragmentTexture(aurTex, index: 1)
        encoder.setFragmentTexture(texMoon, index: 2)
        encoder.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
    }

    private func drawMountains(encoder: MTLRenderCommandEncoder, width: Int, height: Int, under: Bool = false) {
        // the demo-unit quads run clockwise (y down): never cull them
        encoder.setCullMode(.none)
        guard let tex = texMtn else { return }
        encoder.setRenderPipelineState(under ? pMtnUnder : pMtn)
        encoder.setDepthStencilState(dpthOff)
        encoder.setVertexBuffer(quadBuffer, offset: 0, index: 0)
        var mu = MtnUniforms(rect: rectUniforms(x0: -14, y0: yw - 418.0 * 434.0 / 1024.0 - 1, x1: 404,
                                                y1: yw + 1, tw: width, th: height),
                              land: land, yw: yw)
        encoder.setVertexBytes(&mu, length: MemoryLayout<MtnUniforms>.stride, index: 1)
        encoder.setFragmentBytes(&mu, length: MemoryLayout<MtnUniforms>.stride, index: 1)
        encoder.setFragmentTexture(tex, index:0)
        encoder.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
    }

    static func cylinderMesh(device: MTLDevice, r: Float, h: Float, seg: Int) -> Mesh? {
        var verts: [PU] = []
        verts.reserveCapacity((seg + 1) * 2)
        for iy in 0...1 {
            let y = -Float(iy) * h + h / 2
            for i in 0...seg {
                let uu = Float(i) / Float(seg)
                let th = uu * GlMath.tau
                verts.append(PU(pos: SIMD3<Float>(r * sin(th), y, r * cos(th)),
                                uv: SIMD2<Float>(uu, 1 - Float(iy))))
            }
        }
        var idx: [UInt16] = []
        idx.reserveCapacity(seg * 6)
        for i in 0..<seg {
            let a = UInt16(i), b = UInt16(seg + 1 + i), c = UInt16(seg + 2 + i), d = UInt16(i + 1)
            idx.append(contentsOf: [a, b, d, b, c, d])
        }
        let vb = device.makeBuffer(bytes: verts, length: verts.count * MemoryLayout<PU>.stride, options: [])!
        let ib = device.makeBuffer(bytes: idx, length: idx.count * MemoryLayout<UInt16>.stride, options: [])
        return Mesh(vertexBuffer: vb, indexBuffer: ib, vertexCount: verts.count, indexCount: idx.count)
    }

    // MARK: textures

    /// RGB texture from a bundled JPG (moon).  Mipmaps + linear filtering,
    /// repeat on x (the moon texture is a 512x256 equirectangular map).
    static func loadRgbTexture(device: MTLDevice, name: String) -> MTLTexture? {
        guard let url = Bundle.main.url(forResource: name, withExtension: nil) else { return nil }
        let loader = MTKTextureLoader(device: device)
        do {
            return try loader.newTexture(URL: url, options: [
                .SRGB: false,
                .generateMipmaps: true,
                .textureUsage: MTLTextureUsage.shaderRead.rawValue,
                .textureStorageMode: MTLStorageMode.private.rawValue,
            ])
        } catch {
            NSLog("RezAurora texture \(name) failed: \(error)")
            return nil
        }
    }

    /// Straight (not premultiplied) RGBA texture from a bundled PNG
    /// (mountains layer).  CoreGraphics decodes premultiplied, so the
    /// colour is divided by alpha again on the CPU.
    static func loadStraightRgbaTexture(device: MTLDevice, name: String) -> MTLTexture? {
        guard let url = Bundle.main.url(forResource: name, withExtension: nil),
              let src = CGImageSourceCreateWithURL(url as CFURL, nil),
              let img = CGImageSourceCreateImageAtIndex(src, 0, nil) else { return nil }
        let w = img.width, h = img.height
        var px = [UInt8](repeating: 0, count: w * h * 4)
        let cs = CGColorSpaceCreateDeviceRGB()
        px.withUnsafeMutableBytes { buf in
            let ctx = CGContext(data: buf.baseAddress, width: w, height: h, bitsPerComponent: 8,
                                bytesPerRow: w * 4, space: cs,
                                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue)
            ctx?.interpolationQuality = .none
            ctx?.draw(img, in: CGRect(x: 0, y: 0, width: w, height: h))
        }
        // un-premultiply
        for i in 0..<(w * h) {
            let a = Int(px[i * 4 + 3])
            if a > 0 && a < 255 {
                px[i * 4] = UInt8(min(255, Int(px[i * 4]) * 255 / a))
                px[i * 4 + 1] = UInt8(min(255, Int(px[i * 4 + 1]) * 255 / a))
                px[i * 4 + 2] = UInt8(min(255, Int(px[i * 4 + 2]) * 255 / a))
            }
        }
        // a CGBitmapContext's memory starts with the image's top row, like
        // GLUtils.texImage2D (v = 0 is the top): no flip
        let flipped = px
        let desc = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .rgba8Unorm, width: w, height: h, mipmapped: true)
        desc.usage = [.shaderRead]
        desc.storageMode = .private
        guard let tex = device.makeTexture(descriptor: desc) else { return nil }
        guard let q = device.makeCommandQueue(),
              let cb = q.makeCommandBuffer(),
              let blit = cb.makeBlitCommandEncoder() else { return nil }
        let tmpDesc = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .rgba8Unorm, width: w, height: h, mipmapped: false)
        tmpDesc.usage = [.shaderRead]
        tmpDesc.storageMode = .shared
        guard let tmp = device.makeTexture(descriptor: tmpDesc) else { return nil }
        tmp.replace(region: MTLRegionMake2D(0, 0, w, h), mipmapLevel: 0, withBytes: flipped, bytesPerRow: w * 4)
        blit.copy(from: tmp, sourceSlice: 0, sourceLevel: 0, sourceOrigin: MTLOrigin(x: 0, y: 0, z: 0),
                  sourceSize: MTLSize(width: w, height: h, depth: 1),
                  to: tex, destinationSlice: 0, destinationLevel: 0, destinationOrigin: MTLOrigin(x: 0, y: 0, z: 0))
        blit.generateMipmaps(for: tex)
        blit.endEncoding()
        cb.commit()
        return tex
    }
}
