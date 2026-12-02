/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import SwiftUI
import MetalKit
import UIKit

/// MTKView hosting the orbit globe (GlobeSurfaceView of GlobeView.kt).
/// Frames are driven from a CADisplayLink (every vsync, every second one in
/// low power mode / once the connected scene has settled) and only while the
/// view is resumed and active.
final class GlobeSurfaceView: MTKView {
    private let inputs: GlobeInputs
    private let renderer: GlobeRenderer
    private var displayLink: CADisplayLink?
    private var running = false
    private var resumed = false
    private var frameToggle = false

    /// false while another tab is in front of the globe (no frames requested)
    var active = true {
        didSet { updateLoop() }
    }

    /// true if Metal could not be set up; GlobeLayer then shows the fallback
    private(set) var failed = false

    /// - Parameters:
    ///   - inputs: shared with the SwiftUI layer (slot, mode, server, lowPower)
    ///   - onFailure: called on the main thread when the renderer fails
    init(inputs: GlobeInputs, onFailure: @escaping (String) -> Void) {
        self.inputs = inputs
        let device = MTLCreateSystemDefaultDevice()
        self.renderer = GlobeRenderer(inputs: inputs) { msg in
            DispatchQueue.main.async { onFailure(msg) }
        }
        super.init(frame: .zero, device: device)
        // RGBA8888 + depth, like the Android ConfigChooser (4x MSAA is left to
        // the system: MTKView's sampleCount stays 1, the HUD is thin lines)
        colorPixelFormat = .bgra8Unorm
        depthStencilPixelFormat = .depth32Float
        clearColor = MTLClearColor(red: 0, green: 0, blue: 0, alpha: 0)
        isOpaque = false
        // RENDERMODE_WHEN_DIRTY: frames are only drawn on request
        enableSetNeedsDisplay = false
        isPaused = true
        preferredFramesPerSecond = 60
        delegate = renderer
        if device != nil {
            do {
                try renderer.setup(view: self)
            } catch {
                NSLog("\(GlobeRenderer.tag) setup failed: \(error)")
                failed = true
                DispatchQueue.main.async { onFailure((error as NSError).localizedDescription) }
            }
        } else {
            failed = true
            DispatchQueue.main.async { onFailure("Metal is not available on this device") }
        }
        NotificationCenter.default.addObserver(
            self, selector: #selector(memoryWarning),
            name: UIApplication.didReceiveMemoryWarningNotification, object: nil)
    }

    @available(*, unavailable)
    required init(coder: NSCoder) {
        fatalError("init(coder:) is not supported")
    }

    deinit {
        displayLink?.invalidate()
        NotificationCenter.default.removeObserver(self)
    }

    /// Lifecycle.Event.ON_RESUME
    func resumeRendering() {
        resumed = true
        updateLoop()
    }

    /// Lifecycle.Event.ON_PAUSE
    func pauseRendering() {
        resumed = false
        updateLoop()
    }

    private func updateLoop() {
        let want = resumed && active
        if want && !running {
            running = true
            startDisplayLink()
        } else if !want && running {
            running = false
            displayLink?.invalidate()
            displayLink = nil
        }
    }

    /// Choreographer.doFrame: request a frame every vsync; every second one
    /// (30 fps) in low power mode and once the connected scene has settled.
    @objc private func stepFrame(_ link: CADisplayLink) {
        guard running, !failed else { return }
        frameToggle.toggle()
        if (!inputs.lowPower && !inputs.halfRate) || frameToggle {
            draw()
        }
    }

    private func startDisplayLink() {
        displayLink?.invalidate()
        let link = CADisplayLink(target: self, selector: #selector(stepFrame(_:)))
        link.add(to: .main, forMode: .common)
        displayLink = link
    }

    /// ComponentCallbacks2.onTrimMemory(TRIM_MEMORY_RUNNING_LOW): drop the
    /// connected scene's offscreen targets (re-baked when needed)
    @objc private func memoryWarning() {
        renderer.trimMemory()
    }
}

/**
 * The globe layer.  Fills its parent (usually the whole screen behind the UI);
 * the Earth is framed inside `slot` (px, relative to this layer).
 * Mirrors GlobeLayer() of GlobeView.kt: lifecycle aware, low power switches
 * rebuild the view (key(lowPower)), Metal failure shows FallbackGlobe.
 */
struct GlobeLayer: View {
    let mode: GlobeMode
    let serverLat: Double
    let serverLon: Double
    let slot: CGRect
    let active: Bool
    let lowPower: Bool

    @State private var failed = false
    @State private var inputs = GlobeInputs()

    var body: some View {
        Group {
            if failed {
                FallbackGlobe(mode: mode, slot: slot)
            } else {
                // key(lowPower): the view is recreated so the renderer builds
                // the meshes/textures for the new quality level
                GlobeHost(inputs: inputs, active: active, hostedView: $hostedView) { msg in failed = true }
                    .id(lowPower)
            }
        }
        // iOS 16: onChange(of:perform:) takes no value parameter; a 1-arg
        // closure selects it over the iOS 17-only onChange(of:initial:_:)
        .onAppear { pushInputs() }
        .onChange(of: mode) { _ in pushInputs() }
        .onChange(of: serverLat) { _ in pushInputs() }
        .onChange(of: serverLon) { _ in pushInputs() }
        .onChange(of: slot) { _ in pushInputs() }
        .onChange(of: lowPower) { _ in pushInputs() }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
            hostedView?.resumeRendering()
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willResignActiveNotification)) { _ in
            hostedView?.pauseRendering()
        }
        .onDisappear { hostedView?.pauseRendering() }
    }

    /// reference to the hosted view, kept across recompositions (remember { view })
    @State private var hostedView: GlobeSurfaceView?

    /// GlobeInputs are plain fields set on every recomposition (GlobeLayer.kt)
    private func pushInputs() {
        inputs.mode = mode
        inputs.serverLat = serverLat
        inputs.serverLon = serverLon
        // the slot arrives in points; the renderer works in drawable pixels (Android px)
        let k = Float(UIScreen.main.scale)
        inputs.slotLeft = Float(slot.minX) * k
        inputs.slotTop = Float(slot.minY) * k
        inputs.slotWidth = Float(slot.width) * k
        inputs.slotHeight = Float(slot.height) * k
        inputs.lowPower = lowPower
    }
}

/// The MTKView wrapper (AndroidView factory).  The view is kept alive across
/// recompositions; `active` and the app lifecycle only gate the frame loop.
private struct GlobeHost: UIViewRepresentable {
    let inputs: GlobeInputs
    let active: Bool
    @Binding var hostedView: GlobeSurfaceView?
    let onFailure: (String) -> Void

    func makeUIView(context: Context) -> GlobeSurfaceView {
        let v = GlobeSurfaceView(inputs: inputs, onFailure: onFailure)
        context.coordinator.view = v
        DispatchQueue.main.async { hostedView = v }
        // the app is usually already active when the view is created
        // (lifecycle.currentState.isAtLeast(RESUMED) -> resumeRendering())
        DispatchQueue.main.async { v.resumeRendering() }
        return v
    }

    func updateUIView(_ uiView: GlobeSurfaceView, context: Context) {
        uiView.active = active
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator {
        var view: GlobeSurfaceView?
    }
}

/**
 * Graceful fallback when Metal can't be used: a simple shaded sphere with
 * rings drawn with SwiftUI (still state dependent, much less detailed).
 */
struct FallbackGlobe: View {
    let mode: GlobeMode
    let slot: CGRect

    var body: some View {
        TimelineView(.animation) { context in
            Canvas { ctx, size in
                let time = context.date.timeIntervalSinceReferenceDate
                let active = mode == .connecting || mode == .connected
                let s = slot.width > 8 ? slot : CGRect(x: 0, y: size.height * 0.1,
                                                       width: size.width, height: size.height * 0.52)
                let c = CGPoint(x: s.midX, y: s.midY)
                let r = max(10, min(s.width, s.height) * 0.34)
                let halo = Path(ellipseIn: CGRect(x: c.x - r * 1.5, y: c.y - r * 1.5, width: r * 3, height: r * 3))
                ctx.fill(halo, with: .radialGradient(
                    Gradient(colors: [Color(red: 0x46 / 255, green: 0xAF / 255, blue: 0xFF / 255).opacity(0x55 / 255.0), .clear]),
                    center: c, startRadius: 0, endRadius: r * 1.5))
                let sphere = Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: r * 2, height: r * 2))
                ctx.fill(sphere, with: .radialGradient(
                    Gradient(colors: [Color(red: 0x2B / 255, green: 0x6F / 255, blue: 0xB8 / 255),
                                      Color(red: 0x0B / 255, green: 0x2A / 255, blue: 0x5A / 255),
                                      Color(red: 0x04 / 255, green: 0x12 / 255, blue: 0x26 / 255)]),
                    center: CGPoint(x: c.x - r * 0.35, y: c.y - r * 0.35),
                    startRadius: 0, endRadius: r * 1.6))
                let a: Double = active ? 0.6 : 0.3
                for i in 0..<3 {
                    let dir: Double = i == 1 ? -1 : 1
                    let ang = time * (8.0 + Double(i) * 5.0) * dir
                    let rx = r * (1.5 - Double(i) * 0.1)
                    let ry = r * 0.35
                    let ring = Path(ellipseIn: CGRect(x: c.x - rx, y: c.y - ry, width: rx * 2, height: ry * 2))
                        .applying(CGAffineTransform(translationX: c.x, y: c.y)
                            .rotated(by: ang)
                            .translatedBy(x: -c.x, y: -c.y))
                    ctx.stroke(ring, with: .color(Color(red: 0x3F / 255, green: 0xD2 / 255, blue: 0xFF / 255)
                        .opacity(a * (1 - Double(i) * 0.2))), lineWidth: 1.5)
                }
            }
        }
    }
}
