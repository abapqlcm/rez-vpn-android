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
import simd

/// Inputs of the globe renderer, written by the UI thread and read by the
/// render thread once per frame.  The renderer never initiates VPN
/// connections; it only visualizes the state it is given.
final class GlobeInputs {
    var mode: GlobeMode = .idle
    /// server location, NaN if unknown (manual profiles)
    var serverLat: Double = Double.nan
    var serverLon: Double = Double.nan
    var originLat: Double = 35.69
    var originLon: Double = 51.39
    /// globe slot in px, relative to the surface
    var slotLeft: Float = 0
    var slotTop: Float = 0
    var slotWidth: Float = 0
    var slotHeight: Float = 0
    var lowPower = false
    var layerMask: Int = Layers.all
    /// set by the renderer: the scene is settled, 30 fps are enough
    var halfRate = false
}

/// Independently switchable visual layers
enum Layers {
    static let particles = 1
    static let earth = 2
    static let cityLights = 4
    static let atmosphere = 8
    static let core = 16
    static let orbits = 32
    static let nodes = 64
    static let trails = 128
    static let hud = 256
    static let links = 512
    static let route = 1024
    static let all = 0x7ff
}

/// Animation state that survives the renderer and the UI (so state changes,
/// navigation and recomposition never restart the animation).  Only the
/// render thread writes it.
final class GlobeClock {
    static var started = false
    /// global animation time (s), only advances while rendering
    static var t: Double = 0
    static var intro: Double = 0
    static var spin: Double = 0
    static var nodePhase: [Double] = [0, 0, 0]
    static var hudPhase: Double = 0
    static var connRaw: Float = 0
    static var onRaw: Float = 0
    static var turnRaw: Float = 0
    static var arcRaw: Float = 0
    static var arcAlpha: Float = 0
    static var markerA: Float = 0
    static var headPhase: Double = 0
    static var ringAPhase: Double = 0
    static var ringBPhase: Double = 0
    /// seconds since the arc head reached the server (-1 = not arrived)
    static var arrivedT: Double = -1
    /// seconds since the connection was established (polar light lines)
    static var connectedT: Double = 0
    /// reveal progress of the connected aurora scene (0..1)
    static var sceneRaw: Float = 0
    static var lastFrameNanos: UInt64 = 0
}

/// bright cities used for network nodes and links (lat, lon)
enum CityNodes {
    static let list: [Float] = [
        40.7, -74, 34, -118, 51.5, -0.1, 48.9, 2.35, 52.5, 13.4, 59.33, 18.07, 55.75, 37.6,
        35.69, 51.39, 25.2, 55.3, 28.6, 77.2, 19.1, 72.9, 1.35, 103.8, 35.7, 139.7, 37.5, 127,
        22.3, 114.2, -23.5, -46.6, -33.9, 151.2, 30, 31.2, 41, 29, -26.2, 28, 6.5, 3.4,
        19.4, -99.1, 43.7, -79.4, 39.9, 116.4, 45.5, -73.6, 41.9, -87.6, 29.8, -95.4, 33.7, -84.4,
        25.8, -80.2, 47.6, -122.3, 37.8, -122.4, 39.7, -105, 4.7, -74.1, -12, -77, -34.6, -58.4,
        -22.9, -43.2, 10.5, -66.9, 40.4, -3.7, 41.4, 2.2, 45.5, 9.2, 41.9, 12.5, 50.1, 8.7,
        52.4, 4.9, 50.8, 4.4, 53.3, -6.3, 55.7, 12.6, 59.9, 10.8, 60.2, 24.9, 52.2, 21,
        50.1, 14.4, 48.2, 16.4, 47.5, 19, 44.4, 26.1, 37.98, 23.7, 50.45, 30.5, 59.9, 30.3,
        39.9, 32.9, 36.2, 37.2, 33.5, 36.3, 33.3, 44.4, 32.65, 51.67, 29.6, 52.5, 36.3, 59.6,
        38.1, 46.3, 31.3, 48.7, 24.7, 46.7, 21.5, 39.2, 41.3, 69.2, 34.5, 69.2, 24.9, 67,
        31.5, 74.3, 22.6, 88.4, 13, 80.3, 12.97, 77.6, 23.8, 90.4, 13.75, 100.5, 21, 105.8,
        3.1, 101.7, -6.2, 106.8, 14.6, 121, 31.2, 121.5, 23.1, 113.3, 30.6, 114.3, 34.7, 135.5,
        43.1, 141.3, -37.8, 145, -36.8, 174.8, -1.3, 36.8, 9, 38.7, 15.5, 32.5, 36.8, 3,
        33.6, -7.6, 14.7, -17.4, -4.3, 15.3, -33.9, 18.4, 64.1, -21.9, 55.9, -3.2, 53.5, -2.2,
        43.3, 5.4, 61.5, 23.8, 57.7, 12, 63.8, 20.3,
    ]
}

/// The Metal port of GlobeRenderer.kt: renders the globe and, once connected,
/// the aurora scene (AuroraScene.swift) exactly as the approved Android/web
/// demo does.  All draw order, blending and timings match the Kotlin code.
final class GlobeRenderer: NSObject, MTKViewDelegate {
    static let tag = "RezGlobe"

    private let inputs: GlobeInputs
    private let config: AnimationConfig
    private let onFailure: (String) -> Void

    private var failed = false
    private var surfaceW = 1
    private var surfaceH = 1
    private var maxPointSize: Float = 64
    private var builtLowPower = false

    private var device: MTLDevice!
    private var library: MTLLibrary!
    private var commandQueue: MTLCommandQueue!

    /* pipelines */
    private var pEarth: MTLRenderPipelineState!
    private var pAtmo: MTLRenderPipelineState!
    private var pLink: MTLRenderPipelineState!
    private var pAxis: MTLRenderPipelineState!
    private var pParticle: MTLRenderPipelineState!
    private var pOrbit: MTLRenderPipelineState!
    private var pPolar: MTLRenderPipelineState!
    private var pArc: MTLRenderPipelineState!
    private var pArcGlow: MTLRenderPipelineState!
    private var pHud: MTLRenderPipelineState!
    private var pColor: MTLRenderPipelineState!
    private var pSprite: MTLRenderPipelineState!
    private var pDots: MTLRenderPipelineState!
    private var pBillboard: MTLRenderPipelineState!
    private var pBg: MTLRenderPipelineState!

    /* depth states */
    private var depthLess: MTLDepthStencilState!        // GL_LESS test, no write
    private var depthWrite: MTLDepthStencilState!       // GL_LESS test + write
    private var depthOff: MTLDepthStencilState!         // always pass, no write

    /* meshes */
    private var earthMesh: Mesh!
    private var atmoMesh: Mesh!
    private var linkMesh: Mesh?
    private var axisMesh: Mesh!
    private var particleMesh: Mesh?
    private var orbitMeshes: [Mesh?] = [nil, nil, nil]
    private var polarMeshes: [Mesh?] = [nil, nil, nil, nil, nil]
    private var hudMeshes: [Mesh?] = [nil, nil, nil]
    private var coreRingMesh: Mesh!
    private var surfaceRingMesh: Mesh!
    private var tickMesh: Mesh!
    private var dotsMesh: Mesh!
    private var quadMesh: Mesh!
    private var arcMesh: Mesh?
    private var arcGlowMesh: Mesh?

    /// connected aurora scene of demo v14 (nil if it could not be set up)
    private var scene: AuroraScene?
    private var slotTopPx: Float = 0
    private var slotHPx: Float = 1

    /* textures */
    private var texDay: MTLTexture?
    private var texNight: MTLTexture?
    private var texMask: MTLTexture?
    private var texNormal: MTLTexture?
    private var reliefOn: Float = 0
    private var gradNode: MTLTexture?
    private var gradCore: MTLTexture?
    private var gradBloom: MTLTexture?
    private var samplerLinear: MTLSamplerState!
    private var samplerRepeat: MTLSamplerState!

    /* dynamic sprite batch: x, y, z, size, r, g, b, a */
    private let maxSprites = 160
    private var spriteData: [SpriteData] = []
    private var spriteBuffer: MTLBuffer!
    private var spriteCount = 0

    /* matrices and temporaries (preallocated, reused every frame) */
    private var proj = matrix_identity_float4x4
    private var projRaw = matrix_identity_float4x4
    private var rectM = matrix_identity_float4x4
    private var view = matrix_identity_float4x4
    private var viewProj = matrix_identity_float4x4
    private var earthModel = matrix_identity_float4x4
    private var orbitModel = [matrix_identity_float4x4, matrix_identity_float4x4, matrix_identity_float4x4]
    private var particleModel = matrix_identity_float4x4
    private var polarModel = matrix_identity_float4x4
    private var qTilt = simd_quatf(ix: 0, iy: 0, iz: 0, r: 1)
    private var qSpin = simd_quatf(ix: 0, iy: 0, iz: 0, r: 1)
    private var qTarget = simd_quatf(ix: 0, iy: 0, iz: 0, r: 1)
    private var qTargetW = simd_quatf(ix: 0, iy: 0, iz: 0, r: 1)
    private var qEarth = simd_quatf(ix: 0, iy: 0, iz: 0, r: 1)
    private var fwd = SIMD3<Float>(0, 0.12, 1)
    private var light = SIMD3<Float>(-0.55, 0.55, 0.62)
    private var spinOffset: Float = 0
    private var projScale: Float = 1
    private var dotScale: Float = 1
    private var camX: Float = 0
    private var camY: Float = 0
    private var camZ: Float = 5.45

    /* route */
    private var routeLat0 = Double.greatestFiniteMagnitude
    private var routeLon0 = Double.greatestFiniteMagnitude
    private var routeLat1 = Double.greatestFiniteMagnitude
    private var routeLon1 = Double.greatestFiniteMagnitude
    private var routeBuilt = false
    private var underBackground = true
    /// earth textures loaded (background queue), see setup()
    private var texturesReady = false
    private var hasServer = false
    private var arcPoints: [Float] = []
    private var tehranLocal = SIMD3<Float>(0, 0, 0)
    private var serverLocal = SIMD3<Float>(0, 0, 0)

    /* orbits (radius, euler xyz, flow speed rev/s, nodes, tube radius, node period s) */
    private let orbitR: [Float] = [1.50, 1.40, 1.30]
    private let orbitRot: [[Float]] = [[0.30, 0, 0.24], [-0.22, 0, -0.20], [0.52, 0, -0.06]]
    private let orbitNodes: [Int] = [4, 3, 3]
    private let orbitW: [Float] = [0.0065, 0.0055, 0.0045]
    private let orbitPer: [Float] = [15, -12, 8]
    /// flow animation speed of the orbit paths (rev/s), Kotlin orbitSpd
    private var orbitSpd: [Float] { [1 / config.outerOrbitSec, -1 / config.middleOrbitSec, 1 / config.innerOrbitSec] }

    /* polar + inclined orbit light lines, shown while connected (demo v13) */
    private let polarR: [Float] = [1.20, 1.26, 1.16, 1.29, 1.23]
    private let polarIncl: [Float] = [1.50, 1.36, 1.05, 0.78, 1.62]
    private let polarNode: [Float] = [0.55, -0.75, 1.55, -1.9, 2.6]
    private let polarSpd: [Float] = [1.0 / 6.5, -1.0 / 7.5, 1.0 / 5.5, -1.0 / 9, 1.0 / 8]
    private let polarPeriod: [Float] = [7.5, 8.5, 6.8, 9.0, 7.9]
    private let polarOff: [Float] = [0.0, 1.4, 2.9, 4.3, 5.8]
    private let polarW: [Float] = [0.0042, 0.0038, 0.0036, 0.0034, 0.0032]
    private let polarCol: [SIMD3<Float>] = [
        SIMD3(0.498, 0.902, 1), SIMD3(0.373, 0.847, 1), SIMD3(0.561, 0.961, 0.863),
        SIMD3(0.435, 0.784, 1), SIMD3(0.627, 0.933, 1),
    ]
    private var polarCount = 5

    /* HUD rings (r, w, dash, speed factor, alpha, dots) */
    private let hudR: [Float] = [1.52, 1.58, 1.64]
    private let hudW: [Float] = [0.004, 0.0025, 0.010]
    private let hudDash: [Float] = [120, 1, 220]
    private let hudA: [Float] = [0.5, 0.3, 0.22]
    private let hudDots: [Int] = [2, 1, 0]

    init(inputs: GlobeInputs, config: AnimationConfig = AnimationConfig(),
         onFailure: @escaping (String) -> Void) {
        self.inputs = inputs
        self.config = config
        self.onFailure = onFailure
        super.init()
    }

    // MARK: - MTKViewDelegate

    func mtkView(_ view: MTKView, drawableSizeWillChange size: CGSize) {
        surfaceW = max(1, Int(size.width))
        surfaceH = max(1, Int(size.height))
    }

    func draw(in view: MTKView) {
        guard !failed else {
            if let cb = commandQueue?.makeCommandBuffer(), let d = view.currentDrawable,
               let rp = view.currentRenderPassDescriptor {
                rp.colorAttachments[0].clearColor = MTLClearColor(red: 0, green: 0, blue: 0, alpha: 0)
                if let enc = cb.makeRenderCommandEncoder(descriptor: rp) { enc.endEncoding() }
                cb.present(d)
                cb.commit()
            }
            return
        }
        if view.device == nil { view.device = device }
        do {
            try frame(view)
        } catch {
            NSLog("\(Self.tag) frame failed: \(error)")
            failed = true
            onFailure((error as NSError).localizedDescription)
        }
    }

    /// true if the surface was set up for a different quality level
    func needsRebuild() -> Bool { builtLowPower != inputs.lowPower }

    /// free the connected scene's offscreen targets (low memory); render thread
    func trimMemory() {
        if !failed { scene?.releaseTargets() }
    }

    // MARK: - setup

    /// Create device, pipelines, meshes and textures.  Throws when Metal is
    /// unavailable or a pipeline cannot be built.
    func setup(view: MTKView) throws {
        guard let dev = MTLCreateSystemDefaultDevice() else {
            throw NSError(domain: Self.tag, code: 1,
                          userInfo: [NSLocalizedDescriptionKey: "Metal is not available on this device"])
        }
        device = dev
        view.device = dev
        view.colorPixelFormat = .bgra8Unorm
        view.depthStencilPixelFormat = .depth32Float
        view.clearColor = MTLClearColor(red: 0, green: 0, blue: 0, alpha: 0)
        view.clearStencil = 0
        commandQueue = dev.makeCommandQueue()
        library = try dev.makeDefaultLibrary()
        // the drawable is opaque (BGRA8 without alpha channel on iOS): draw
        // the background first, as the Android renderer does for non-alpha
        // EGL configs (underBackground = false)
        underBackground = false

        let low = inputs.lowPower
        builtLowPower = low
        maxPointSize = 511

        func makePipeline(_ vs: String, _ fs: String, _ blend: MTLBlendPresets,
                          depth: Bool = true) throws -> MTLRenderPipelineState {
            let d = MTLRenderPipelineDescriptor()
            d.label = "\(vs)/\(fs)"
            d.vertexFunction = library.makeFunction(name: vs)
            d.fragmentFunction = library.makeFunction(name: fs)
            d.colorAttachments[0].pixelFormat = view.colorPixelFormat
            if depth { d.depthAttachmentPixelFormat = .depth32Float }
            d.rasterSampleCount = 1
            // the projection is the GL one (NDC y up, Metal's framebuffer y is
            // down), so a GL counter-clockwise triangle is clockwise here;
            // winding is set per encoder (setFrontFacing) when drawing
            let a = d.colorAttachments[0]!
            a.isBlendingEnabled = blend != .none
            switch blend {
            case .none: break
            case .additive:            // (SRC_ALPHA, ONE)
                a.sourceRGBBlendFactor = .sourceAlpha
                a.destinationRGBBlendFactor = .one
                a.sourceAlphaBlendFactor = .zero
                a.destinationAlphaBlendFactor = .one
            case .premultiplied:       // (ONE, ONE_MINUS_SRC_ALPHA)
                a.sourceRGBBlendFactor = .one
                a.destinationRGBBlendFactor = .oneMinusSourceAlpha
                a.sourceAlphaBlendFactor = .one
                a.destinationAlphaBlendFactor = .oneMinusSourceAlpha
            case .alphaOver:           // (SRC_ALPHA, ONE_MINUS_SRC_ALPHA)
                a.sourceRGBBlendFactor = .sourceAlpha
                a.destinationRGBBlendFactor = .oneMinusSourceAlpha
                a.sourceAlphaBlendFactor = .zero
                a.destinationAlphaBlendFactor = .one
            }
            return try dev.makeRenderPipelineState(descriptor: d)
        }

        pEarth = try makePipeline("earthVertex", "earthFragment", .none)
        pAtmo = try makePipeline("atmoVertex", "atmoFragment", .additive)
        pLink = try makePipeline("lineVertex", "linkFragment", .additive)
        pAxis = try makePipeline("lineVertex", "axisFragment", .additive)
        pParticle = try makePipeline("particleVertex", "particleFragment", .additive)
        pOrbit = try makePipeline("tubeVertex", "orbitFragment", .additive)
        pPolar = try makePipeline("tubeVertex", "polarFragment", .additive)
        pArc = try makePipeline("tubeVertex", "arcFragment", .additive)
        pArcGlow = try makePipeline("tubeVertex", "arcGlowFragment", .additive)
        pHud = try makePipeline("ringVertex", "hudFragment", .additive)
        pColor = try makePipeline("ringVertex", "colorFragment", .additive)
        pSprite = try makePipeline("spriteVertex", "spriteFragment", .additive)
        pDots = try makePipeline("dotsVertex", "spriteFragment", .additive)
        pBillboard = try makePipeline("billboardVertex", "billboardFragment", .additive)
        pBg = try makePipeline("bgVertex", "bgFragment", .none)

        let dsLess = MTLDepthStencilDescriptor()
        dsLess.depthCompareFunction = .less
        dsLess.isDepthWriteEnabled = false
        depthLess = dev.makeDepthStencilState(descriptor: dsLess)
        let dsWrite = MTLDepthStencilDescriptor()
        dsWrite.depthCompareFunction = .less
        dsWrite.isDepthWriteEnabled = true
        depthWrite = dev.makeDepthStencilState(descriptor: dsWrite)
        let dsOff = MTLDepthStencilDescriptor()
        dsOff.depthCompareFunction = .always
        dsOff.isDepthWriteEnabled = false
        depthOff = dev.makeDepthStencilState(descriptor: dsOff)

        // Cull back faces for the Earth, front faces for the atmosphere shell
        let earthGeo = Geometry.sphere(radius: 1,
                                       widthSeg: low ? config.lowPowerSphereSegments : config.sphereSegments,
                                       heightSeg: low ? config.lowPowerSphereSegments : config.sphereSegments)
        earthMesh = Mesh(device: dev, vertices: earthGeo.vertices, stride: 8, indices: earthGeo.indices)
        let atmoGeo = Geometry.sphere(radius: 1.07, widthSeg: 64, heightSeg: 64)
        atmoMesh = Mesh(device: dev, vertices: atmoGeo.vertices, stride: 8, indices: atmoGeo.indices)
        for i in 0..<3 {
            let g = Geometry.orbitTube(r: orbitR[i], tubeRadius: orbitW[i], segments: low ? 240 : 500, radial: 6)
            orbitMeshes[i] = Mesh(device: dev, vertices: g.vertices, stride: 8, indices: g.indices)
            let hg = Geometry.ring(inner: hudR[i], outer: hudR[i] + hudW[i], segments: 360)
            hudMeshes[i] = Mesh(device: dev, vertices: hg.vertices, stride: 3, indices: hg.indices)
            orbitModel[i] = GlMath.matFromEulerXYZ(orbitRot[i][0], orbitRot[i][1], orbitRot[i][2])
        }
        polarCount = low ? 3 : 5
        for i in 0..<5 {
            if i < polarCount {
                let g = Geometry.orbitTube(r: polarR[i], tubeRadius: polarW[i], segments: low ? 300 : 600, radial: 6)
                polarMeshes[i] = Mesh(device: dev, vertices: g.vertices, stride: 8, indices: g.indices)
            } else {
                polarMeshes[i] = nil
            }
        }
        let coreRingGeo = Geometry.ring(inner: 0.2, outer: 0.207, segments: 96)
        coreRingMesh = Mesh(device: dev, vertices: coreRingGeo.vertices, stride: 3, indices: coreRingGeo.indices)
        let surfaceRingGeo = Geometry.ring(inner: 0.036, outer: 0.042, segments: 64)
        surfaceRingMesh = Mesh(device: dev, vertices: surfaceRingGeo.vertices, stride: 3, indices: surfaceRingGeo.indices)
        tickMesh = Mesh(device: dev, vertices: Geometry.rect(w: 0.007, h: 0.16), stride: 3, primitive: .triangleStrip)
        quadMesh = Mesh(device: dev, vertices: Geometry.quad, stride: 2, primitive: .triangleStrip)
        axisMesh = Mesh(device: dev, vertices: [0, 1.12, 0, 0, 0, 1.95, 0, 1,
                                                0, -1.95, 0, 0, 0, -1.12, 0, 1],
                        stride: 4, primitive: .line)
        dotsMesh = Mesh(device: dev, vertices: buildCityDots(), stride: 3, primitive: .point)
        linkMesh = low ? nil : Mesh(device: dev, vertices: buildLinks(), stride: 4, primitive: .line)
        particleMesh = low ? nil : Mesh(device: dev, vertices: buildParticles(count: config.particleCount), stride: 4, primitive: .point)

        spriteData = Array(repeating: SpriteData(pos: SIMD3(0, 0, 0), size: 0, color: SIMD4(0, 0, 0, 0)), count: maxSprites)
        spriteBuffer = dev.makeBuffer(length: maxSprites * MemoryLayout<SpriteData>.stride, options: .storageModeShared)

        /* textures: NASA Blue Marble NG (topography + bathymetry), relief
           normals from NASA/GEBCO elevation data, NASA Black Marble city
           lights.  ETC2 compressed KTX (8K day map) when the GPU takes it,
           4K JPEG / PNG otherwise (iOS Simulator has no ETC2 support). */
        texDay = solidTexture(SIMD4(0, 0, 0, 1))
        texNight = texDay
        texNormal = solidTexture(SIMD4(0.5, 0.5, 1, 1))
        texMask = texDay
        texturesReady = false
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            guard let self = self else { return }
            var day: MTLTexture?, night: MTLTexture?, normal: MTLTexture?, mask: MTLTexture?
            let extraSkip = low ? 1 : 0
            day = Ktx.load(name: "rez_day_8k", device: dev, skipLevels: extraSkip)
            NSLog("REZDBG device=\(dev.name) ktxDay=\(day != nil)")
            if day == nil {
                day = self.loadTexture(name: "rez_day_4k", fallback: SIMD4(0x5a / 255, 0x2a / 255, 0x0b / 255, 1))
            }
            night = Ktx.load(name: "rez_lights_4k", device: dev, skipLevels: extraSkip)
            if night == nil {
                night = self.loadTexture(name: "rez_lights_4k", fallback: SIMD4(0, 0, 0, 1))
            }
            normal = Ktx.load(name: "rez_normal_4k", device: dev, skipLevels: extraSkip)
            if normal == nil {
                normal = self.loadTexture(name: "rez_normal_4k", fallback: SIMD4(0.5, 0.5, 1, 1))
            }
            let relief: Float = normal != nil ? 1 : 0
            if normal == nil { normal = self.solidTexture(SIMD4(0.5, 0.5, 1, 1)) }
            mask = self.loadTexture(name: "rez_mask_2k", fallback: SIMD4(0, 0, 0, 1))
            DispatchQueue.main.async {
                self.texDay = day; self.texNight = night; self.texNormal = normal; self.texMask = mask
                self.reliefOn = relief
                self.texturesReady = true
            }
        }
        gradNode = gradientTexture(stops: [0, 0.12, 0.35, 1],
                                   colors: [[240, 252, 255, 255], [140, 230, 255, 255], [60, 180, 255, 89], [40, 140, 255, 0]])
        gradCore = gradientTexture(stops: [0, 0.06, 0.2, 0.5, 1],
                                   colors: [[245, 253, 255, 255], [160, 235, 255, 242], [60, 170, 255, 115], [40, 120, 255, 26], [40, 120, 255, 0]])
        gradBloom = gradientTexture(stops: [0, 0.33, 0.36, 0.44, 0.6, 0.85, 1],
                                    colors: [[30, 120, 255, 0], [30, 120, 255, 0], [70, 175, 255, 153],
                                             [40, 130, 255, 64], [25, 90, 230, 20], [20, 70, 200, 8], [20, 70, 200, 0]])

        fwd = simd_normalize(fwd)
        light = simd_normalize(light)
        /* tilt of the idle globe, and spin offset so the Americas face the viewer first (as v12) */
        var qz = simd_quatf(angle: -0.30, axis: SIMD3(0, 0, 1))
        let qx = simd_quatf(angle: 0.22, axis: SIMD3(1, 0, 0))
        qz = qz * qx
        qTilt = qz
        var best: Float = -9
        var ba: Float = 0
        let p = GlMath.latLon(12.0, -78.0)
        var a: Float = 0
        while a < GlMath.tau {
            let q = spinQuat(angle: a)
            let vT = q.act(p)
            let d = simd_dot(vT, fwd)
            if d > best { best = d; ba = a }
            a += 0.004
        }
        spinOffset = ba
        routeBuilt = false

        scene = AuroraScene(lowPower: low)
        scene?.setup(device: dev, library: library, quadMesh: quadMesh)
        arcMesh = nil
        arcGlowMesh = nil
    }

    private func spinQuat(angle: Float) -> simd_quatf {
        // qTilt * qSpin (as GlMath.qMul(qSpin, qTilt, out) in Kotlin: qTilt * q)
        return qTilt * simd_quatf(angle: angle, axis: SIMD3(0, 1, 0))
    }

    enum MTLBlendPresets { case none, additive, premultiplied, alphaOver }

    // MARK: - per frame

    private func advanceClock() -> Float {
        let c = GlobeClock.self
        let now = DispatchTime.now().uptimeNanoseconds
        var dt: Float = c.lastFrameNanos == 0 ? 1.0 / 60 : Float(now - c.lastFrameNanos) / 1e9
        c.lastFrameNanos = now
        if dt > 0.25 || dt <= 0 { dt = 1.0 / 60 }
        dt = min(dt, 1.0 / 20)
        c.t += Double(dt)
        c.intro += Double(dt)
        return dt
    }

    private func step(_ cur: Float, _ target: Float, _ dt: Float, _ upSec: Float, _ downSec: Float) -> Float {
        target > cur ? min(target, cur + dt / upSec) : max(target, cur - dt / downSec)
    }

    private func sinT(_ t: Double, _ period: Float) -> Float {
        Float(sin((t.truncatingRemainder(dividingBy: Double(period))) / Double(period) * Double.pi * 2))
    }

    private func pulse(_ t: Double) -> Float { 0.5 + 0.5 * sinT(t, config.connectingPulseSec) }
    private func frac(_ x: Double) -> Float { Float(x - floor(x)) }
    private func frac(_ x: Float) -> Float { x - floor(x) }

    /// fade envelope of polar line i, lt = seconds since connected (demo v13)
    private func polarEnv(_ i: Int, _ connectedT: Float) -> Float {
        let lt = connectedT - (0.25 + Float(i) * 0.35)
        if lt <= 0 { return 0 }
        let fadeIn = min(1, lt / 1.0)
        if i < 2 { return fadeIn }
        let x = frac(lt / polarPeriod[i] + polarOff[i] / 9)
        return fadeIn * (0.25 + 0.75 * pow(max(sin(Float.pi * x), 0), 0.6))
    }

    private func frame(_ mtkView: MTKView) throws {
        guard let commandBuffer = commandQueue.makeCommandBuffer(),
              let drawable = mtkView.currentDrawable,
              let rp = mtkView.currentRenderPassDescriptor else { return }
        // earth maps still decoding off the main thread: clear frame, UI already shows
        if !texturesReady {
            rp.colorAttachments[0].loadAction = .clear
            rp.colorAttachments[0].clearColor = MTLClearColor(red: 0, green: 0, blue: 0, alpha: 0)
            if let enc = commandBuffer.makeRenderCommandEncoder(descriptor: rp) { enc.endEncoding() }
            commandBuffer.present(drawable)
            commandBuffer.commit()
            return
        }
        let c = GlobeClock.self
        let dt = advanceClock()
        let t = c.t
        let tf = Float(t)
        let mode = inputs.mode
        let mask = inputs.layerMask
        updateRoute()

        /* ---- smoothed state levels (never reset, only ramp) ---- */
        let active = mode == .connecting || mode == .connected
        c.connRaw = step(c.connRaw, active ? 1 : 0, dt, config.activateSec, config.deactivateSec)
        c.onRaw = step(c.onRaw, mode == .connected ? 1 : 0, dt, config.connectedRampSec, config.deactivateSec)
        c.turnRaw = step(c.turnRaw, active ? 1 : 0, dt, config.turnSec, config.turnSec)
        let conn = c.connRaw
        let on = GlMath.eo(c.onRaw)
        let act = max(conn, on)
        let connecting = conn * (1 - on)
        let k = GlMath.eio(c.turnRaw)

        let atmI = GlMath.eo(GlMath.lin(Float(c.intro), 0, 1))
        let orbI = GlMath.eio(GlMath.lin(Float(c.intro), 0.35, 1.5))
        let nodeI = GlMath.lin(Float(c.intro), 1.1, 1.6)

        let pD = GlobePresets.disconnected
        let pC = GlobePresets.connecting
        let pX = GlobePresets.connected
        func bl(_ d: Float, _ cc: Float, _ x: Float) -> Float {
            GlobePresets.blend(d, cc, x, conn, on)
        }

        let breath = (1 - act) * (0.5 + 0.5 * sinT(t, config.idleBreathSec)) + act * (0.5 + 0.5 * sinT(t, config.activeBreathSec))
        let breathAmp = pD.breath + (pC.breath - pD.breath) * act
        let lit = bl(pD.lit, pC.lit, pX.lit) + breathAmp * breath
        let bloomA = (bl(pD.bloom, pC.bloom, pX.bloom) + (0.06 + 0.08 * act) * breath) * atmI

        /* ---- phases (integrated so speed changes never jump) ---- */
        let spinMul = bl(pD.earthSpin, pC.earthSpin, pX.earthSpin)
        c.spin = (c.spin + Double(dt) * Double(GlMath.tau) / Double(config.earthRotationSec) * Double(spinMul)).truncatingRemainder(dividingBy: Double.pi * 2)
        let nodeSpeed = 0.35 + 0.65 * act
        for i in 0..<3 {
            c.nodePhase[i] = (c.nodePhase[i] + Double(dt) / Double(orbitPer[i]) * Double(nodeSpeed)).truncatingRemainder(dividingBy: 1)
        }
        c.hudPhase = (c.hudPhase + Double(dt) * Double(bl(pD.hudSpeed, pC.hudSpeed, pX.hudSpeed))).truncatingRemainder(dividingBy: 3600)

        /* ---- route arc / markers ---- */
        let routeActive = active && c.turnRaw >= 0.9
        let arcBefore = c.arcRaw
        if routeActive && hasServer { c.arcRaw = min(1, c.arcRaw + dt / config.arcDrawSec) }
        c.arcAlpha = active ? min(1, c.arcAlpha + dt / 0.4) : max(0, c.arcAlpha - dt / 1.0)
        if c.arcAlpha <= 0 { c.arcRaw = 0; c.arrivedT = -1 }
        c.markerA = (active && c.turnRaw > 0.55) ? min(1, c.markerA + dt / 0.8) : max(0, c.markerA - dt / 0.8)
        let ap = GlMath.eioQuad(c.arcRaw)
        if mode == .connected && c.arcRaw >= 1 { c.headPhase = (c.headPhase + Double(dt) * 0.45).truncatingRemainder(dividingBy: 1) } else { c.headPhase = 0 }
        c.ringAPhase = (c.ringAPhase + Double(dt) / 1.2).truncatingRemainder(dividingBy: 1)
        if c.arcRaw >= 1 && arcBefore < 1 {
            c.arrivedT = 0
            c.ringBPhase = 0
        } else {
            if c.arrivedT >= 0 { c.arrivedT += Double(dt) }
            c.ringBPhase = (c.ringBPhase + Double(dt) / 1.6).truncatingRemainder(dividingBy: 1)
        }
        if mode == .connected { c.connectedT += Double(dt) } else if c.onRaw <= 0 { c.connectedT = 0 }

        /* ---- earth orientation: idle spin, turning to Iran when connecting ---- */
        qSpin = spinQuat(angle: spinOffset + Float(c.spin))
        let qTmp = simd_quatf(angle: sin(tf * 0.3) * 0.03, axis: SIMD3(0, 1, 0))
        qTargetW = qTarget * qTmp
        qEarth = simd_slerp(qSpin, qTargetW, k)
        earthModel = float4x4(qEarth)

        /* ---- camera ---- */
        camX = sin(tf * 0.4) * 0.04
        camY = cos(tf * 0.33) * 0.03
        camZ = 5.45 - 0.3 * k
        setupCamera()

        let coreAEarth = (mask & Layers.core) != 0
            ? connecting * (0.6 + 0.6 * pulse(t)) + on * (0.28 + 0.06 * sinT(t, config.connectedPulseSec)) : 0

        /* ---- connected aurora scene (v14): reveal starts when the arc lands ---- */
        let sc = scene
        if let sc = sc {
            let target = mode == .connected && (hasServer ? c.arcRaw >= 0.85 : c.turnRaw >= 0.95)
            sc.update(dt: dt, target: target, revealSec: config.sceneRevealSec, hideSec: config.sceneHideSec)
            if sc.visible {
                sc.layout(surfaceW: surfaceW, surfaceH: surfaceH, slotTop: slotTopPx, slotH: slotHPx, viewProj: viewProj)
                sc.prepare(commandBuffer: commandBuffer)
                if sc.reflectionDue() {
                    /* 1/4 resolution copy of the strip the lake reflects (every other frame) */
                    sc.beginReflection(commandBuffer: commandBuffer, earthDraw: { enc in
                        if (mask & Layers.earth) != 0 { self.drawEarth(enc, lit: lit, coreA: coreAEarth, t: t, cityLights: (mask & Layers.cityLights) != 0) }
                    }, atmoDraw: { enc in
                        enc.setDepthStencilState(depthLess)
                        if (mask & Layers.atmosphere) != 0 { self.drawAtmosphere(enc, lit: lit, atmI: atmI, bloomA: bloomA) }
                    }, ringsDraw: { enc in
                        self.scene?.drawRings(encoder: enc, view: self.view, proj: self.proj)
                    })
                    sc.endReflection()
                }
            }
        } else {
            SceneSignal.level = 0
        }
        inputs.halfRate = scene != nil && scene!.raw >= 1 && c.onRaw >= 1 && (c.arrivedT < 0 || c.arrivedT > 2)
        let sceneOn = scene != nil && scene!.visible

        /* ================= draw ================= */
        rp.colorAttachments[0].clearColor = MTLClearColor(red: 0, green: 0, blue: 0, alpha: 0)
        rp.colorAttachments[0].loadAction = .clear
        if let da = rp.depthAttachment {
            da.loadAction = .clear
            da.clearDepth = 1
        }
        guard let enc = commandBuffer.makeRenderCommandEncoder(descriptor: rp) else { return }
        // GL front faces are CCW; same NDC conventions in Metal (no y flip)
        enc.setFrontFacing(.counterClockwise)
        enc.setDepthStencilState(depthWrite)
        enc.setCullMode(.none)
        if !underBackground {
            enc.setDepthStencilState(depthOff)
            enc.setCullMode(.none)
            if sceneOn { scene!.drawBehind(encoder: enc, width: surfaceW, height: surfaceH) } else { drawBackground(enc) }
        }
        enc.setDepthStencilState(depthLess)

        /* Earth: base, lighting, shadow, city lights (opaque, writes depth) */
        if (mask & Layers.earth) != 0 { drawEarth(enc, lit: lit, coreA: coreAEarth, t: t, cityLights: (mask & Layers.cityLights) != 0) }

        /* everything else: additive, depth tested, no depth writes */
        enc.setDepthStencilState(depthLess)
        enc.setCullMode(.none)

        /* ambient particles */
        if let pm = particleMesh, (mask & Layers.particles) != 0 {
            particleModel = GlMath.matFromQuat(simd_quatf(angle: sin(tf * 0.05) * 0.02, axis: SIMD3(1, 0, 0)))
                * GlMath.matFromQuat(simd_quatf(angle: tf * 0.006, axis: SIMD3(0, 1, 0)))
            let mvp = viewProj * particleModel
            var u = ParticleUniforms(mvp: mvp, dpr: Float(min(mtkView.contentScaleFactor, CGFloat(3))), a: bl(pD.particleAlpha, pC.particleAlpha, pX.particleAlpha))
            enc.setRenderPipelineState(pParticle)
            enc.setVertexBuffer(pm.vertexBuffer, offset: 0, index: 0)
            enc.setVertexBytes(&u, length: MemoryLayout<ParticleUniforms>.stride, index: 1)
            enc.setFragmentBytes(&u, length: MemoryLayout<ParticleUniforms>.stride, index: 1)
            enc.drawPrimitives(type: .point, vertexStart: 0, vertexCount: pm.vertexCount)
        }

        /* network links + city nodes on the surface */
        var mvp = viewProj * earthModel
        if let lm = linkMesh, (mask & Layers.links) != 0 {
            var u = SimpleUniforms(mvp: mvp, a: bl(pD.linkAlpha, pC.linkAlpha, pX.linkAlpha), t: frac(t * 0.25), dash: 0, color: SIMD4(0, 0, 0, 1))
            enc.setRenderPipelineState(pLink)
            enc.setVertexBuffer(lm.vertexBuffer, offset: 0, index: 0)
            enc.setVertexBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
            enc.setFragmentBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
            enc.drawPrimitives(type: .line, vertexStart: 0, vertexCount: lm.vertexCount)
        }
        if (mask & Layers.cityLights) != 0 {
            let mvE = view * earthModel
            var u = DotsUniforms(modelView: mvE, proj: proj, scale: dotScale, size: 0.045, maxPoint: maxPointSize)
            enc.setRenderPipelineState(pDots)
            enc.setVertexBuffer(dotsMesh.vertexBuffer, offset: 0, index: 0)
            enc.setVertexBytes(&u, length: MemoryLayout<DotsUniforms>.stride, index: 1)
            enc.setFragmentBytes(&u, length: MemoryLayout<DotsUniforms>.stride, index: 1)
            enc.setFragmentTexture(gradNode, index: 0)
            enc.drawPrimitives(type: .point, vertexStart: 0, vertexCount: dotsMesh.vertexCount)
        }

        /* atmosphere: back side shell + bloom halo (breathing) */
        if (mask & Layers.atmosphere) != 0 { drawAtmosphere(enc, lit: lit, atmI: atmI, bloomA: bloomA) }

        /* aurora ring walls around the globe (connected scene, behind/in front of the Earth by depth) */
        if sceneOn { scene!.drawRings(encoder: enc, view: view, proj: proj) }

        /* HUD axis */
        if (mask & Layers.hud) != 0 {
            var u = SimpleUniforms(mvp: viewProj, a: bl(pD.axisAlpha, pC.axisAlpha, pX.axisAlpha) * orbI, t: 0, dash: 0, color: SIMD4(0, 0, 0, 1))
            enc.setRenderPipelineState(pAxis)
            enc.setVertexBuffer(axisMesh.vertexBuffer, offset: 0, index: 0)
            enc.setVertexBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
            enc.setFragmentBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
            enc.drawPrimitives(type: .line, vertexStart: 0, vertexCount: axisMesh.vertexCount)
        }

        /* orbit paths */
        if (mask & Layers.orbits) != 0 {
            let oa = bl(pD.orbitAlpha, pC.orbitAlpha, pX.orbitAlpha) * orbI
            enc.setRenderPipelineState(pOrbit)
            for i in 0..<3 {
                guard let m = orbitMeshes[i] else { continue }
                var u = TubeUniforms(modelView: view * orbitModel[i], proj: proj, t: frac(t * Double(orbitSpd[i])),
                                      a: oa, d: orbI, dr: 0, color: SIMD3(0, 0, 0))
                enc.setVertexBuffer(m.vertexBuffer, offset: 0, index: 0)
                enc.setVertexBytes(&u, length: MemoryLayout<TubeUniforms>.stride, index: 1)
                enc.setFragmentBytes(&u, length: MemoryLayout<TubeUniforms>.stride, index: 1)
                if let ib = m.indexBuffer {
                    enc.drawIndexedPrimitives(type: .triangle, indexCount: m.indexCount, indexType: .uint16, indexBuffer: ib, indexBufferOffset: 0)
                }
            }
        }

        /* polar / inclined light lines with comet heads (connected) */
        let polarOn = on
        if (mask & Layers.orbits) != 0 && polarOn > 0.001 && c.connectedT > 0 {
            enc.setRenderPipelineState(pPolar)
            for i in 0..<polarCount {
                let env = polarEnv(i, Float(c.connectedT)) * polarOn
                if env <= 0.002 { continue }
                polarMatrix(i, tf: tf)
                var u = TubeUniforms(modelView: view * polarModel, proj: proj,
                                      t: frac(t * Double(polarSpd[i]) + Double(polarOff[i]) * 0.13),
                                      a: env * 0.85, d: 1, dr: polarSpd[i] > 0 ? 1 : -1, color: polarCol[i])
                guard let m = polarMeshes[i] else { continue }
                enc.setVertexBuffer(m.vertexBuffer, offset: 0, index: 0)
                enc.setVertexBytes(&u, length: MemoryLayout<TubeUniforms>.stride, index: 1)
                enc.setFragmentBytes(&u, length: MemoryLayout<TubeUniforms>.stride, index: 1)
                if let ib = m.indexBuffer {
                    enc.drawIndexedPrimitives(type: .triangle, indexCount: m.indexCount, indexType: .uint16, indexBuffer: ib, indexBufferOffset: 0)
                }
            }
        }

        /* HUD rings + ticks */
        if (mask & Layers.hud) != 0 {
            let ha = bl(pD.hudAlpha, pC.hudAlpha, pX.hudAlpha)
            enc.setRenderPipelineState(pHud)
            let hudSpd: [Float] = [1 / config.hudRotationSec, -1 / config.hudRotationSec, 1 / (config.hudRotationSec * 2)]
            for i in 0..<3 {
                guard let m = hudMeshes[i] else { continue }
                var tr = matrix_identity_float4x4
                tr.columns.3 = SIMD4(0, 0, -0.4, 1)
                var u = SimpleUniforms(mvp: viewProj * tr, a: hudA[i] * ha, t: frac(c.hudPhase * Double(hudSpd[i])), dash: hudDash[i], color: SIMD4(0, 0, 0, 1))
                enc.setVertexBuffer(m.vertexBuffer, offset: 0, index: 0)
                enc.setVertexBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
                enc.setFragmentBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
                if let ib = m.indexBuffer {
                    enc.drawIndexedPrimitives(type: .triangle, indexCount: m.indexCount, indexType: .uint16, indexBuffer: ib, indexBufferOffset: 0)
                }
            }
            enc.setRenderPipelineState(pColor)
            for side in 0...1 {
                let sy: Float = side == 0 ? 1 : -1
                var tr = matrix_identity_float4x4
                tr.columns.3 = SIMD4(0, sy * 1.66, -0.4, 1)
                var u = SimpleUniforms(mvp: viewProj * tr, a: 1, t: 0, dash: 0,
                                       color: SIMD4(0.247, 0.824, 1, 0.6 * min(1, ha)))
                enc.setVertexBuffer(tickMesh.vertexBuffer, offset: 0, index: 0)
                enc.setVertexBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
                enc.setFragmentBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
                enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: tickMesh.vertexCount)
            }
        }

        /* route arc Tehran -> server */
        let am = arcMesh
        if let am = am, (mask & Layers.route) != 0, c.arcAlpha > 0, ap > 0 {
            let mvE = view * earthModel
            if let gm = arcGlowMesh {
                enc.setRenderPipelineState(pArcGlow)
                var u = TubeUniforms(modelView: mvE, proj: proj, t: frac(t), a: c.arcAlpha * (0.8 + 0.2 * sinT(t, 2.5)),
                                      d: ap, dr: 0, color: SIMD3(0, 0, 0))
                enc.setVertexBuffer(gm.vertexBuffer, offset: 0, index: 0)
                enc.setVertexBytes(&u, length: MemoryLayout<TubeUniforms>.stride, index: 1)
                enc.setFragmentBytes(&u, length: MemoryLayout<TubeUniforms>.stride, index: 1)
                if let ib = gm.indexBuffer {
                    enc.drawIndexedPrimitives(type: .triangle, indexCount: gm.indexCount, indexType: .uint16, indexBuffer: ib, indexBufferOffset: 0)
                }
            }
            enc.setRenderPipelineState(pArc)
            var u = TubeUniforms(modelView: mvE, proj: proj, t: frac(t), a: c.arcAlpha, d: ap, dr: 0, color: SIMD3(0, 0, 0))
            enc.setVertexBuffer(am.vertexBuffer, offset: 0, index: 0)
            enc.setVertexBytes(&u, length: MemoryLayout<TubeUniforms>.stride, index: 1)
            enc.setFragmentBytes(&u, length: MemoryLayout<TubeUniforms>.stride, index: 1)
            if let ib = am.indexBuffer {
                enc.drawIndexedPrimitives(type: .triangle, indexCount: am.indexCount, indexType: .uint16, indexBuffer: ib, indexBufferOffset: 0)
            }
        }

        /* pulse rings at Tehran / server */
        if (mask & Layers.route) != 0 {
            if c.markerA > 0 && c.arcRaw < 1 {
                let pa = Float(c.ringAPhase)
                surfaceRing(enc, p: tehranLocal, scale: 1 + pa * 1.2, alpha: 0.7 * (1 - pa) * c.markerA, flash: false)
            }
            if hasServer && c.arcRaw >= 1 && c.arrivedT >= 0 {
                let pb = Float(c.ringBPhase)
                surfaceRing(enc, p: serverLocal, scale: 1 + pb * 1.4, alpha: 0.85 * (1 - pb) * c.arcAlpha, flash: false)
                /* one-time arrival flash ring */
                let sa = Float(c.arrivedT)
                if sa < 0.9 {
                    let fb = sa / 0.9
                    surfaceRing(enc, p: serverLocal, scale: 1 + GlMath.eo(fb) * 4.2,
                                alpha: 0.95 * (1 - fb) * (1 - fb) * c.arcAlpha, flash: true)
                }
            }
        }

        /* sprites: nodes (+ trails), HUD dots, markers */
        spriteCount = 0
        if (mask & Layers.nodes) != 0 {
            let na = bl(pD.nodeAlpha, pC.nodeAlpha, pX.nodeAlpha) * nodeI
            let tr = (mask & Layers.trails) != 0 ? bl(pD.trail, pC.trail, pX.trail) : 0
            for i in 0..<3 {
                let n = orbitNodes[i]
                let dir: Float = orbitPer[i] > 0 ? 1 : -1
                for j in 0..<n {
                    let o = Float(j) / Float(n) + 0.07 * Float(j)
                    let u = frac(o + Float(c.nodePhase[i]))
                    let om = orbitPoint(i, u)
                    addSprite(om, 0.13, 1, 1, 1, na)
                    if tr > 0.01 {
                        for s in 1...config.trailLength {
                            let uu = frac(u - dir * Float(s) * 0.007)
                            let om2 = orbitPoint(i, uu)
                            let f = 1 - Float(s) / Float(config.trailLength + 1)
                            addSprite(om2, 0.13 * (0.55 + 0.4 * f), 0.75, 0.92, 1, na * tr * f * 0.55)
                        }
                    }
                }
            }
        }
        if (mask & Layers.hud) != 0 {
            let hudSpd: [Float] = [1 / config.hudRotationSec, -1 / config.hudRotationSec, 1 / (config.hudRotationSec * 2)]
            for i in 0..<3 {
                for d in 0..<hudDots[i] {
                    let a = (Float(d) / Float(hudDots[i]) - frac(c.hudPhase * Double(hudSpd[i]))) * GlMath.tau
                    let r = hudR[i] + hudW[i] / 2
                    addSprite(SIMD3(cos(a) * r, sin(a) * r, -0.4), 0.07, 1, 1, 1, 0.8)
                }
            }
            let ax = bl(pD.axisAlpha, pC.axisAlpha, pX.axisAlpha) / pD.axisAlpha
            let markerAlpha = min(1, 0.6 * ax) * orbI
            addSprite(SIMD3(0, 1.2, 0), 0.1, 0.68, 0.94, 1, markerAlpha)
            addSprite(SIMD3(0, 1.55, 0), 0.06, 0.68, 0.94, 1, markerAlpha)
            addSprite(SIMD3(0, -1.2, 0), 0.1, 0.68, 0.94, 1, markerAlpha)
            addSprite(SIMD3(0, -1.55, 0), 0.06, 0.68, 0.94, 1, markerAlpha)
            addSprite(SIMD3(0, 1.52, -0.4), 0.06, 1, 1, 1, 0.9)
            addSprite(SIMD3(0, -1.52, -0.4), 0.06, 1, 1, 1, 0.9)
        }
        if (mask & Layers.orbits) != 0 && polarOn > 0.001 && c.connectedT > 0 {
            for i in 0..<polarCount {
                let env = polarEnv(i, Float(c.connectedT)) * polarOn
                if env <= 0.002 { continue }
                polarMatrix(i, tf: tf)
                let head = frac(t * Double(polarSpd[i]) + Double(polarOff[i]) * 0.13)
                for k in 0...1 {
                    let u = frac(head + Float(k) * 0.5)
                    let a = u * GlMath.tau
                    let pt = GlMath.transformPoint(polarModel, polarR[i] * cos(a), 0, polarR[i] * sin(a))
                    addSprite(pt, k == 0 ? 0.13 : 0.09, 1, 1, 1, env * (k == 0 ? 0.95 : 0.6))
                }
            }
        }
        if (mask & Layers.route) != 0 {
            if c.markerA > 0 {
                addSprite(qEarth.act(tehranLocal * 1.01), 0.16, 1, 1, 1, c.markerA)
            }
            if hasServer {
                let sa = Float(c.arrivedT)
                if sa >= 0 && c.arcAlpha > 0 {
                    /* marker appears on arrival with a short pop, plus a flash glow */
                    let mb = GlMath.clamp(sa / 0.08) * c.arcAlpha
                    let pop = 1 + 1.6 * exp(-sa * 5)
                    addSprite(qEarth.act(serverLocal * 1.01), 0.2 * pop, 1, 1, 1, mb)
                    let fl = exp(-sa * 4) * 0.9 * c.arcAlpha
                    if fl > 0.003 {
                        addSprite(qEarth.act(serverLocal * 1.012), 0.55, 0.85, 0.98, 1, fl)
                    }
                }
                if am != nil && c.arcAlpha > 0 {
                    let drawing = ap > 0 && ap < 1
                    let looping = mode == .connected && c.arcRaw >= 1
                    if drawing || looping {
                        let head = drawing ? ap : Float(c.headPhase)
                        let pt = arcPoint(head)
                        addSprite(pt, 0.30, 0.45, 0.85, 1, 0.55 * c.arcAlpha)
                        addSprite(pt, 0.14, 1, 1, 1, (drawing ? 1 : 0.95) * c.arcAlpha)
                    }
                }
            }
        }
        flushSprites(enc)

        /* core glow + rings (light from inside, drawn on top) */
        if (mask & Layers.core) != 0 {
            enc.setDepthStencilState(depthOff)
            let p = pulse(t)
            let coreA = (1 - act) * (0.03 + 0.03 * breath) + connecting * (0.45 + 0.35 * p) + on * (0.30 + 0.08 * sinT(t, config.connectedPulseSec))
            let cs = 0.55 + connecting * (0.35 + 0.25 * p) + on * 0.2
            billboard(enc, tex: gradCore, x: 0, y: 0, z: 1.0, size: cs, alpha: coreA, depthTest: false)
            enc.setRenderPipelineState(pColor)
            for i in 0..<2 {
                let pp = frac(t * 0.7 + Double(i) * 0.5)
                let a = connecting * (1 - pp) * 0.45
                if a <= 0.001 { continue }
                let s = 0.6 + pp * 1.4
                var tr = matrix_identity_float4x4
                tr.columns.3 = SIMD4(0, 0, 1.0, 1)
                var sc = matrix_identity_float4x4
                sc.columns.0 = SIMD4(s, 0, 0, 0); sc.columns.1 = SIMD4(0, s, 0, 0); sc.columns.2 = SIMD4(0, 0, s, 0)
                let mvpLocal = viewProj * tr * sc
                var u = SimpleUniforms(mvp: mvpLocal, a: 1, t: 0, dash: 0, color: SIMD4(0.498, 0.878, 1, a))
                enc.setVertexBuffer(coreRingMesh.vertexBuffer, offset: 0, index: 0)
                enc.setVertexBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
                enc.setFragmentBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
                if let ib = coreRingMesh.indexBuffer {
                    enc.drawIndexedPrimitives(type: .triangle, indexCount: coreRingMesh.indexCount, indexType: .uint16, indexBuffer: ib, indexBufferOffset: 0)
                }
            }
            enc.setDepthStencilState(depthLess)
        }

        /* background space gradient, composited under everything drawn so far
           (equivalent to the transparent WebGL canvas over the CSS background) */
        if underBackground {
            if sceneOn {
                /* mountains + cosmic sky under the globe */
                scene!.drawUnder(encoder: enc, width: surfaceW, height: surfaceH)
            } else {
                enc.setDepthStencilState(depthOff)
                drawBackground(enc)
            }
        }
        /* sun flare and the lake on top */
        if sceneOn {
            scene!.drawOver(encoder: enc, width: surfaceW, height: surfaceH)
        }
        enc.endEncoding()
        commandBuffer.present(drawable)
        commandBuffer.commit()
    }

    // MARK: - draw helpers

    private func drawEarth(_ enc: MTLRenderCommandEncoder, lit: Float, coreA: Float, t: Double, cityLights: Bool) {
        enc.setDepthStencilState(depthWrite)
        enc.setCullMode(.back)
        enc.setRenderPipelineState(pEarth)
        var u = EarthUniforms(model: earthModel, viewProj: viewProj,
                              camPos: SIMD3(camX, camY, camZ),
                              lit: lit, cloud: frac(t * 0.003), coreA: coreA,
                              lights: cityLights ? 1 : 0, dots: cityLights ? 1 : 0, relief: reliefOn, l: light,
                              pole: SIMD3(earthModel.columns.1.x, earthModel.columns.1.y, earthModel.columns.1.z))
        enc.setVertexBuffer(earthMesh.vertexBuffer, offset: 0, index: 0)
        enc.setVertexBytes(&u, length: MemoryLayout<EarthUniforms>.stride, index: 1)
        enc.setFragmentBytes(&u, length: MemoryLayout<EarthUniforms>.stride, index: 1)
        enc.setFragmentTexture(texDay, index: 0)
        enc.setFragmentTexture(texNight, index: 1)
        enc.setFragmentTexture(texMask, index: 2)
        enc.setFragmentTexture(texNormal, index: 3)
        if let ib = earthMesh.indexBuffer {
            enc.drawIndexedPrimitives(type: .triangle, indexCount: earthMesh.indexCount, indexType: .uint16, indexBuffer: ib, indexBufferOffset: 0)
        }
        enc.setCullMode(.none)
    }

    private func drawAtmosphere(_ enc: MTLRenderCommandEncoder, lit: Float, atmI: Float, bloomA: Float) {
        enc.setDepthStencilState(depthLess)
        enc.setCullMode(.front)
        enc.setRenderPipelineState(pAtmo)
        var u = AtmoUniforms(view: view, proj: proj, lit: lit * (0.3 + 0.7 * atmI))
        enc.setVertexBuffer(atmoMesh.vertexBuffer, offset: 0, index: 0)
        enc.setVertexBytes(&u, length: MemoryLayout<AtmoUniforms>.stride, index: 1)
        enc.setFragmentBytes(&u, length: MemoryLayout<AtmoUniforms>.stride, index: 1)
        if let ib = atmoMesh.indexBuffer {
            enc.drawIndexedPrimitives(type: .triangle, indexCount: atmoMesh.indexCount, indexType: .uint16, indexBuffer: ib, indexBufferOffset: 0)
        }
        enc.setCullMode(.none)
        billboard(enc, tex: gradBloom, x: 0, y: 0, z: -0.3, size: 5.6, alpha: bloomA, depthTest: true)
    }

    private func setupCamera() {
        let sw = Float(surfaceW), sh = Float(surfaceH)
        var rw = inputs.slotWidth, rh = inputs.slotHeight
        var rl = inputs.slotLeft, rt = inputs.slotTop
        if rw < 8 || rh < 8 {
            rw = sw; rh = sh * 0.42; rl = 0; rt = sh * 0.1
        }
        /* keep the orbit system (about +-1.75 units wide) inside narrow slots */
        let refAspect: Float = 390.0 / 356.0
        let aspect = rw / rh
        var fovY: Float = 30
        if aspect < refAspect {
            let tanH = tan(15.0 * .pi / 180) * refAspect / aspect
            fovY = atan2(tanH, 1) * 2 * 180 / .pi
        }
        slotTopPx = rt
        slotHPx = rh
        projRaw = perspective(fovYDegrees: fovY, aspect: aspect, nearZ: 0.1, farZ: 100)
        /* map the slot's NDC to the full surface so glows may extend beyond the slot */
        rectM = matrix_identity_float4x4
        rectM.columns.0 = SIMD4(rw / sw, 0, 0, 0)
        rectM.columns.1 = SIMD4(0, rh / sh, 0, 0)
        rectM.columns.3 = SIMD4((rl + rw / 2) / sw * 2 - 1, 1 - (rt + rh / 2) / sh * 2, 0, 1)
        proj = rectM * projRaw
        view = lookAt(eye: SIMD3(camX, camY, camZ), center: SIMD3(0, 0, 0), up: SIMD3(0, 1, 0))
        viewProj = proj * view
        let tanHalf = tan(fovY * 0.5 * .pi / 180)
        projScale = rh * 0.5 / tanHalf
        dotScale = rh * 0.5 * (tan(15.0 * .pi / 180) / tanHalf)
    }

    /// OpenGL style perspective matrix (column-major), with the clip-space z
    /// range mapped from GL's -1..1 into Metal's 0..1 (w row halved + shifted
    /// by half w) so depth testing behaves exactly as on Android.
    private func perspective(fovYDegrees: Float, aspect: Float, nearZ: Float, farZ: Float) -> float4x4 {
        let f = 1 / tan(fovYDegrees * 0.5 * .pi / 180)
        var m = matrix_identity_float4x4
        let c2 = SIMD4(0, 0, (farZ + nearZ) / (nearZ - farZ), -1)          // GL z column
        let c3 = SIMD4(0, 0, 2 * farZ * nearZ / (nearZ - farZ), 0)         // GL w column
        m.columns.0 = SIMD4(f / aspect, 0, 0, 0)
        m.columns.1 = SIMD4(0, f, 0, 0)
        // Metal clip z = 0.5 * z_gl + 0.5 * w_gl  (w_gl = -z_eye)
        m.columns.2 = SIMD4(0, 0, 0.5 * c2.z - 0.5, -1)
        m.columns.3 = SIMD4(0, 0, 0.5 * c3.z, 0)
        return m
    }

    /// OpenGL style look-at (column-major)
    private func lookAt(eye: SIMD3<Float>, center: SIMD3<Float>, up: SIMD3<Float>) -> float4x4 {
        let z = simd_normalize(eye - center)
        let x = simd_normalize(simd_cross(up, z))
        let y = simd_cross(z, x)
        var m = matrix_identity_float4x4
        m.columns.0 = SIMD4(x.x, y.x, z.x, 0)
        m.columns.1 = SIMD4(x.y, y.y, z.y, 0)
        m.columns.2 = SIMD4(x.z, y.z, z.z, 0)
        m.columns.3 = SIMD4(-simd_dot(x, eye), -simd_dot(y, eye), -simd_dot(z, eye), 1)
        return m
    }

    private func drawBackground(_ enc: MTLRenderCommandEncoder) {
        enc.setRenderPipelineState(pBg)
        var size = SIMD2<Float>(Float(surfaceW), Float(surfaceH))
        enc.setVertexBuffer(quadMesh.vertexBuffer, offset: 0, index: 0)
        enc.setFragmentBytes(&size, length: MemoryLayout<SIMD2<Float>>.stride, index: 0)
        enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
    }

    private func flushSprites(_ enc: MTLRenderCommandEncoder) {
        if spriteCount == 0 { return }
        spriteData.withUnsafeMutableBytes { ptr in
            spriteBuffer.contents().copyMemory(from: ptr.baseAddress!, byteCount: spriteCount * MemoryLayout<SpriteData>.stride)
        }
        enc.setDepthStencilState(depthLess)
        enc.setRenderPipelineState(pSprite)
        var u = SpriteUniforms(view: view, proj: proj, projScale: projScale, maxPoint: maxPointSize)
        enc.setVertexBuffer(spriteBuffer, offset: 0, index: 0)
        enc.setVertexBytes(&u, length: MemoryLayout<SpriteUniforms>.stride, index: 1)
        enc.setFragmentBytes(&u, length: MemoryLayout<SpriteUniforms>.stride, index: 1)
        enc.setFragmentTexture(gradNode, index: 0)
        enc.drawPrimitives(type: .point, vertexStart: 0, vertexCount: spriteCount)
    }

    private func billboard(_ enc: MTLRenderCommandEncoder, tex: MTLTexture?, x: Float, y: Float, z: Float,
                           size: Float, alpha: Float, depthTest: Bool) {
        if alpha <= 0.002 { return }
        enc.setDepthStencilState(depthTest ? depthLess : depthOff)
        enc.setRenderPipelineState(pBillboard)
        var u = BillboardUniforms(view: view, proj: proj, center: SIMD3(x, y, z), size: size, a: alpha)
        enc.setVertexBuffer(quadMesh.vertexBuffer, offset: 0, index: 0)
        enc.setVertexBytes(&u, length: MemoryLayout<BillboardUniforms>.stride, index: 1)
        enc.setFragmentBytes(&u, length: MemoryLayout<BillboardUniforms>.stride, index: 1)
        enc.setFragmentTexture(tex, index: 0)
        enc.drawPrimitives(type: .triangleStrip, vertexStart: 0, vertexCount: 4)
    }

    /// ring lying on the surface at p (earth local, unit), facing outwards
    private func surfaceRing(_ enc: MTLRenderCommandEncoder, p: SIMD3<Float>, scale: Float, alpha: Float, flash: Bool) {
        if alpha <= 0.002 { return }
        /* basis: z = p, x = up x z, y = z x x */
        let z = p
        var x = SIMD3<Float>(z.z, 0, -z.x)          // (0,1,0) x z
        var l = simd_length(x)
        if l < 1e-4 { x = SIMD3(1, 0, 0); l = 1 }
        x = x / l
        let y = simd_cross(z, x)
        var m = matrix_identity_float4x4
        m.columns.0 = SIMD4(x * scale, 0)
        m.columns.1 = SIMD4(y * scale, 0)
        m.columns.2 = SIMD4(z * scale, 0)
        m.columns.3 = SIMD4(z * 1.005, 1)
        let mvp = viewProj * earthModel * m
        enc.setRenderPipelineState(pColor)
        var u = SimpleUniforms(mvp: mvp, a: 1, t: 0, dash: 0,
                               color: flash ? SIMD4(0.847, 0.984, 1, alpha) : SIMD4(0.561, 0.910, 1, alpha))
        enc.setVertexBuffer(surfaceRingMesh.vertexBuffer, offset: 0, index: 0)
        enc.setVertexBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
        enc.setFragmentBytes(&u, length: MemoryLayout<SimpleUniforms>.stride, index: 1)
        if let ib = surfaceRingMesh.indexBuffer {
            enc.drawIndexedPrimitives(type: .triangle, indexCount: surfaceRingMesh.indexCount, indexType: .uint16, indexBuffer: ib, indexBufferOffset: 0)
        }
    }

    private func addSprite(_ p: SIMD3<Float>, _ size: Float, _ r: Float, _ g: Float, _ b: Float, _ a: Float) {
        guard spriteCount < maxSprites, a > 0.002 else { return }
        spriteData[spriteCount] = SpriteData(pos: p, size: size, color: SIMD4(r, g, b, a))
        spriteCount += 1
    }

    // MARK: - route / orbits

    private func same(_ a: Double, _ b: Double) -> Bool { a == b || (a.isNaN && b.isNaN) }

    private func updateRoute() {
        let sLat = inputs.serverLat, sLon = inputs.serverLon
        let oLat = inputs.originLat, oLon = inputs.originLon
        if routeBuilt && same(oLat, routeLat0) && same(oLon, routeLon0) && same(sLat, routeLat1) && same(sLon, routeLon1) { return }
        routeBuilt = true
        routeLat0 = oLat; routeLon0 = oLon; routeLat1 = sLat; routeLon1 = sLon
        tehranLocal = GlMath.latLon(oLat, oLon)
        hasServer = !sLat.isNaN && !sLon.isNaN
        arcMesh = nil
        arcGlowMesh = nil
        /* target orientation: midpoint of the route (or Tehran alone) faces the viewer, north up */
        var vT: SIMD3<Float>
        if hasServer {
            serverLocal = GlMath.latLon(sLat, sLon)
            vT = tehranLocal + serverLocal
        } else {
            vT = tehranLocal
        }
        vT = simd_normalize(vT)
        qTarget = GlMath.qFromUnitVectors(from: vT, to: fwd)
        var north = qTarget.act(SIMD3(0, 1, 0))              // north after rotation
        let nd = simd_dot(north, fwd)
        north -= fwd * nd
        north = simd_normalize(north)                        // proj
        var up = SIMD3(-fwd.x * fwd.y, 1 - fwd.y * fwd.y, -fwd.z * fwd.y)
        up = simd_normalize(up)
        let cx = north.y * up.z - north.z * up.y
        let cy = north.z * up.x - north.x * up.z
        let cz = north.x * up.y - north.y * up.x
        let roll = atan2(cx * fwd.x + cy * fwd.y + cz * fwd.z, simd_dot(north, up))
        let qRoll = simd_quatf(angle: roll, axis: fwd)
        qTarget = qRoll * qTarget

        if hasServer {
            /* quadratic bezier lifted to 1.3 R at the midpoint, 200 segments */
            let mid = tehranLocal + serverLocal
            let ml = max(simd_length(mid), 1e-4)
            let midP = mid / ml * 1.3
            let n = 201
            arcPoints = [Float](repeating: 0, count: n * 3)
            for i in 0..<n {
                let tt = Float(i) / Float(n - 1)
                let a = (1 - tt) * (1 - tt), b = 2 * (1 - tt) * tt, cc = tt * tt
                let p = tehranLocal * 1.004 * a + midP * b + serverLocal * 1.004 * cc
                arcPoints[i * 3] = p.x
                arcPoints[i * 3 + 1] = p.y
                arcPoints[i * 3 + 2] = p.z
            }
            let g1 = Geometry.pathTube(points: arcPoints, tubeRadius: 0.0075, radial: 10)
            arcMesh = Mesh(device: device, vertices: g1.vertices, stride: 8, indices: g1.indices)
            let g2 = Geometry.pathTube(points: arcPoints, tubeRadius: 0.03, radial: 12)
            arcGlowMesh = Mesh(device: device, vertices: g2.vertices, stride: 8, indices: g2.indices)
        }
    }

    private func orbitPoint(_ i: Int, _ u: Float) -> SIMD3<Float> {
        let a = u * GlMath.tau
        return GlMath.transformPoint(orbitModel[i], orbitR[i] * cos(a), 0, orbitR[i] * sin(a))
    }

    private func arcPoint(_ u: Float) -> SIMD3<Float> {
        let n = arcPoints.count / 3
        if n < 2 { return SIMD3(0, 0, 0) }
        let f = GlMath.clamp(u) * Float(n - 1)
        let i = min(n - 2, Int(floor(f)))
        let r = f - Float(i)
        let p = SIMD3(arcPoints[i * 3] + (arcPoints[i * 3 + 3] - arcPoints[i * 3]) * r,
                      arcPoints[i * 3 + 1] + (arcPoints[i * 3 + 4] - arcPoints[i * 3 + 1]) * r,
                      arcPoints[i * 3 + 2] + (arcPoints[i * 3 + 5] - arcPoints[i * 3 + 2]) * r)
        return qEarth.act(p)
    }

    private func polarMatrix(_ i: Int, tf: Float) {
        let ry = polarNode[i] + tf * 0.035 * (i % 2 == 1 ? -1 : 1)
        polarModel = GlMath.matFromQuat(simd_quatf(angle: ry, axis: SIMD3(0, 1, 0)))
            * GlMath.matFromQuat(simd_quatf(angle: polarIncl[i], axis: SIMD3(1, 0, 0)))
    }

    // MARK: - geometry builders

    private func buildCityDots() -> [Float] {
        var out = [Float]()
        out.reserveCapacity(CityNodes.list.count / 2 * 3)
        for i in 0..<(CityNodes.list.count / 2) {
            let p = GlMath.latLon(Double(CityNodes.list[i * 2]), Double(CityNodes.list[i * 2 + 1]), 1.006)
            out.append(contentsOf: [p.x, p.y, p.z])
        }
        return out
    }

    private func buildLinks() -> [Float] {
        var rnd = GlMath.Lcg(seed: 7)
        let n = CityNodes.list.count / 2
        var list = [Float]()
        list.reserveCapacity(60000)
        for _ in 0..<1400 {
            let ia = Int(floor(rnd.next() * Double(n)))
            let ic = Int(floor(rnd.next() * Double(n)))
            if ia == ic { continue }
            let a = GlMath.latLon(Double(CityNodes.list[ia * 2]), Double(CityNodes.list[ia * 2 + 1]))
            let c = GlMath.latLon(Double(CityNodes.list[ic * 2]), Double(CityNodes.list[ic * 2 + 1]))
            let ang = acos(GlMath.clamp(simd_dot(a, c), -1, 1))
            if ang > 0.42 { continue }
            let h = 1.004 + ang * 0.025
            let off = Float(rnd.next())
            for k in 0..<48 {
                for u in [Float(k) / 48, Float(k + 1) / 48] {
                    var p = a + (c - a) * u
                    p = simd_normalize(p)
                    let r = 1.004 + sin(u * .pi) * (h - 1.004)
                    list.append(contentsOf: [p.x * r, p.y * r, p.z * r, u + off])
                }
            }
        }
        return list
    }

    private func buildParticles(count: Int) -> [Float] {
        var rnd = GlMath.Lcg(seed: 1234567)
        var out = [Float](repeating: 0, count: count * 4)
        for i in 0..<count {
            let r = 6 + rnd.next() * 24
            let th = rnd.next() * Double.pi * 2
            let u = acos(2 * rnd.next() - 1)
            out[i * 4] = Float(r * sin(u) * cos(th))
            out[i * 4 + 1] = Float(r * sin(u) * sin(th))
            out[i * 4 + 2] = Float(-abs(r * cos(u)) - 2)
            out[i * 4 + 3] = Float(rnd.next())
        }
        return out
    }

    // MARK: - textures

    /// RGBA8 texture from a bundled JPG/PNG (mipmapped, linear sampling, no
    /// sRGB conversion so the shaders see the same values as the GL build);
    /// a 1x1 fallback of `fallback` colour when the resource is missing.
    private func loadTexture(name: String, fallback: SIMD4<Float>) -> MTLTexture? {
        let loader = MTKTextureLoader(device: device)
        let opts: [MTKTextureLoader.Option: Any] = [
            .SRGB: false,
            .generateMipmaps: true,
            .textureUsage: MTLTextureUsage.shaderRead.rawValue,
            .textureStorageMode: MTLStorageMode.private.rawValue,
        ]
        // bundled loose files (not an asset catalog): look the file up by URL
        for ext in ["jpg", "png", "jpeg"] {
            guard let url = Bundle.main.url(forResource: name, withExtension: ext)
                ?? Bundle.main.url(forResource: name, withExtension: ext, subdirectory: "Earth") else { continue }
            do {
                let tex = try loader.newTexture(URL: url, options: opts)
                NSLog("REZDBG texture \(name).\(ext) ok \(tex.width)x\(tex.height)")
                return tex
            } catch {
                NSLog("REZDBG texture \(name).\(ext) failed: \(error)")
            }
        }
        NSLog("REZDBG texture \(name) missing, using fallback")
        return solidTexture(fallback)
    }

    /// 1x1 solid colour texture
    private func solidTexture(_ color: SIMD4<Float>) -> MTLTexture {
        let desc = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .rgba8Unorm, width: 1, height: 1, mipmapped: false)
        desc.usage = [.shaderRead]
        let tex = device.makeTexture(descriptor: desc)!
        var px: [UInt8] = [
            UInt8(color.x * 255), UInt8(color.y * 255), UInt8(color.z * 255), UInt8(color.w * 255),
        ]
        tex.replace(region: MTLRegionMake2D(0, 0, 1, 1), mipmapLevel: 0, withBytes: &px, bytesPerRow: 4)
        return tex
    }

    /// horizontal gradient (256x1 RGBA8), stops are x positions 0..1,
    /// colors are RGBA byte tuples
    private func gradientTexture(stops: [Float], colors: [[Int]]) -> MTLTexture {
        let w = 256
        var px = [UInt8](repeating: 0, count: w * 4)
        for i in 0..<w {
            let t = Float(i) / Float(w - 1)
            var k = 0
            while k < stops.count - 2 && t > stops[k + 1] { k += 1 }
            let f = GlMath.clamp((t - stops[k]) / max(1e-6, stops[k + 1] - stops[k]))
            let c0 = colors[k], c1 = colors[k + 1]
            px[i * 4] = UInt8(GlMath.clamp(Float(c0[0]) + (Float(c1[0]) - Float(c0[0])) * f, 0, 255))
            px[i * 4 + 1] = UInt8(GlMath.clamp(Float(c0[1]) + (Float(c1[1]) - Float(c0[1])) * f, 0, 255))
            px[i * 4 + 2] = UInt8(GlMath.clamp(Float(c0[2]) + (Float(c1[2]) - Float(c0[2])) * f, 0, 255))
            px[i * 4 + 3] = UInt8(GlMath.clamp(Float(c0[3]) + (Float(c1[3]) - Float(c0[3])) * f, 0, 255))
        }
        let desc = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .rgba8Unorm, width: w, height: 1, mipmapped: false)
        desc.usage = [.shaderRead]
        let tex = device.makeTexture(descriptor: desc)!
        tex.replace(region: MTLRegionMake2D(0, 0, w, 1), mipmapLevel: 0, withBytes: &px, bytesPerRow: w * 4)
        return tex
    }
}
