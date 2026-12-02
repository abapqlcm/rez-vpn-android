/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import SwiftUI

// MARK: - status texts (StatusTexts.kt)

struct StatusTexts {
    let title: String
    let subtitle: String
    let chip: String
    let dot: Color
    let chipColor: Color
}

func statusTexts(_ s: VpnUiState) -> StatusTexts {
    let p = s.profile
    switch s.conn {
    case .noProfile:
        return StatusTexts(title: "DISCONNECTED", subtitle: "No profile", chip: "No profile", dot: RezColors.idle, chipColor: RezColors.cyan)
    case .disconnected:
        return StatusTexts(title: "DISCONNECTED", subtitle: idleLine(p), chip: "VPN Ready", dot: RezColors.idle, chipColor: RezColors.cyan)
    case .connecting:
        return StatusTexts(title: "CONNECTING", subtitle: "Establishing secure tunnel...", chip: "Connecting...", dot: RezColors.blue, chipColor: RezColors.cyan)
    case .connected:
        return StatusTexts(title: "SECURE", subtitle: connectedLine(p), chip: "Connected", dot: RezColors.teal, chipColor: RezColors.teal)
    case .disconnecting:
        return StatusTexts(title: "DISCONNECTING", subtitle: "Closing secure tunnel...", chip: "Disconnecting...", dot: RezColors.idle, chipColor: RezColors.cyan)
    case .error:
        var sub = s.errorText ?? "Connection failed"
        if s.retryIn > 0 { sub += " \u{2022} retry in \(s.retryIn)s" }
        return StatusTexts(title: "CONNECTION ERROR", subtitle: sub, chip: "Error", dot: RezColors.error, chipColor: RezColors.error)
    }
}

/// "Stockholm • IKEv2" for imported profiles with a known location, otherwise name • IKEv2
private func idleLine(_ p: ProfileInfo?) -> String {
    guard let p = p else { return "No profile" }
    if let loc = p.location { return "\(loc.city) \u{2022} \(p.protocolLabel)" }
    return "\(p.name) \u{2022} \(p.protocolLabel)"
}

private func connectedLine(_ p: ProfileInfo?) -> String {
    guard let p = p else { return "IKEv2" }
    if let loc = p.location { return "\(loc.city) \u{2022} \(p.protocolLabel)" }
    return "\(p.gateway) \u{2022} \(p.protocolLabel)"
}

// MARK: - scene reveal level (SceneSignal of the Android app)

/// Reveal level of the connected aurora scene, written by the Metal renderer
/// every frame (0 = hidden, 1 = fully revealed; see AuroraScene.swift).  Read
/// by the UI.
/// Polls the scene level while it changes (every frame) and a few times a
/// second when settled (HomeScreen.kt rememberSceneLevel).
struct SceneLevelReader: View {
    @State private var level: Float = SceneSignal.level
    let onChange: (Float) -> Void

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 60.0)) { context in
            let v = SceneSignal.level
            let _ = DispatchQueue.main.async { if v != level { level = v; onChange(v) } }
            Color.clear
        }
    }
}

/// UI part of the reveal (neon borders, pill): the last three quarters, eased
func sceneUiLevel(_ level: Float) -> Float {
    let x = min(max((level - 0.25) / 0.75, 0), 1)
    return x * x * (3 - 2 * x)
}

// MARK: - home screen

struct HomeScreen: View {
    @EnvironmentObject var vpn: VpnManager
    @Binding var tab: RezTab
    var onGlobeSlot: (CGRect) -> Void
    var onOpenSettings: () -> Void
    var onImport: () -> Void

    @State private var scene: Float = 0
    @State private var lit: Int = 0
    @State private var trafficAmp: Double = 0.35

    var body: some View {
        let state = vpn.state
        let connected = state.conn == .connected
        let texts = statusTexts(state)
        VStack(spacing: 0) {
            Header(texts: texts, conn: state.conn, onOpenSettings: onOpenSettings)
            // globe slot: the Metal layer behind draws the Earth framed in this box
            GeometryReader { geo in
                let frame = geo.frame(in: .global)
                Color.clear
                    .contentShape(Rectangle())
                    .onTapGesture {
                        if state.conn == .noProfile { onImport() } else { vpn.toggle() }
                    }
                    .onAppear { onGlobeSlot(frame) }
                    .onChange(of: frame) { _ in onGlobeSlot(frame) }
            }
            .frame(maxHeight: .infinity)
            .accessibilityLabel(toggleLabel(state.conn))
            StatusBlock(texts: texts, conn: state.conn, pill: scene)
            Spacer().frame(height: 14)
            StatsRow(connected: connected, traffic: vpn.traffic, ping: state.ping)
            Spacer().frame(height: 14)
            RouteCard(state: state, neon: scene, onOpenRoutes: { tab = .routes }, onImport: onImport, lit: $lit)
            Spacer().frame(height: 12)
            TrafficCard(connected: connected, traffic: vpn.traffic, neon: scene, onOpenActivity: { tab = .activity })
            Spacer().frame(height: 12)
        }
        .onAppear {
            vpn.setUiVisible(true)
        }
        .onDisappear {
            vpn.setUiVisible(false)
        }
        .background(SceneLevelReader { scene = sceneUiLevel($0) })
        .onChange(of: state.conn) { _ in updateLit(vpn.state.conn) }
        .onAppear { updateLit(state.conn) }
        .onChange(of: connected) { _ in
            withAnimation(.easeInOut(duration: 0.8)) { trafficAmp = connected ? 1 : 0.35 }
        }
    }

    private func toggleLabel(_ conn: ConnState) -> String {
        switch conn {
        case .connected, .connecting: return "Disconnect"
        case .noProfile: return "Import a VPN profile"
        case .error: return "Cancel connection"
        default: return "Connect"
        }
    }

    /// lit sequence of the chain nodes: CONNECTING 1 then 2 after 900 ms,
    /// CONNECTED +1 every 150 ms up to 4, otherwise 0
    private func updateLit(_ conn: ConnState) {
        switch conn {
        case .connecting:
            lit = 1
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.9) { if vpn.state.conn == .connecting { lit = 2 } }
        case .connected:
            Task { @MainActor in
                while lit < 4 {
                    lit += 1
                    try? await Task.sleep(nanoseconds: 150_000_000)
                }
            }
        default:
            lit = 0
        }
    }
}

// MARK: - header

private struct Header: View {
    let texts: StatusTexts
    let conn: ConnState
    let onOpenSettings: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            RezLogo(size: 30)
            Spacer().frame(width: 11)
            VStack(alignment: .leading, spacing: 0) {
                Text("REZ").rez(17, .medium, RezColors.ink, 0.3)
                Text("VPN").rez(9, .regular, RezColors.cyan, 0.32).padding(.top, 3)
            }
            Spacer()
            StatusChip(texts: texts, conn: conn)
            Spacer().frame(width: 6)
            CircleIconButton(vector: RezVectors.Gear, tint: RezColors.cyan, onClick: onOpenSettings)
                .frame(width: 40, height: 40)
        }
        .padding(.horizontal, 20)
        .frame(height: 52)
    }
}

private struct StatusChip: View {
    let texts: StatusTexts
    let conn: ConnState

    var body: some View {
        HStack(spacing: 7) {
            StatusDot(color: texts.chipColor, pulsing: conn == .connecting, size: 6)
            Text(texts.chip).rez(10.5, .regular, texts.chipColor)
        }
        .padding(EdgeInsets(top: 6, leading: 12, bottom: 6, trailing: 12))
        .background(RezColors.chip, in: RoundedRectangle(cornerRadius: 99))
        .overlay(Capsule().stroke(RezColors.line, lineWidth: 1))
        .clipShape(Capsule())
    }
}

// MARK: - status block (SECURE pill)

private struct StatusBlock: View {
    let texts: StatusTexts
    let conn: ConnState
    let pill: Float

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                StatusDot(color: texts.dot, pulsing: conn == .connecting, size: 10)
                Text(texts.title).rez(15.5, .medium, RezColors.ink, 0.24)
            }
            Text(texts.subtitle)
                .rez(12, .regular, conn == .error ? RezColors.error : RezColors.cyan)
                .lineLimit(1)
                .truncationMode(.tail)
                .multilineTextAlignment(.center)
                .padding(EdgeInsets(top: 7, leading: 24, bottom: 0, trailing: 24))
        }
        .frame(maxWidth: .infinity)
        .background(
            ZStack {
                if pill > 0.003 {
                    let w: CGFloat = 236
                    let h: CGFloat = 60
                    let r: CGFloat = 18
                    let steps: [CGFloat] = [2, 5, 9, 14]
                    let alphas: [CGFloat] = [0.16, 0.09, 0.05, 0.025]
                    ForEach(0..<4, id: \.self) { i in
                        let g = steps[i]
                        RoundedRectangle(cornerRadius: r + g / 2)
                            .strokeBorder(neonBrush(w, h, CGFloat(pill) * alphas[i] / 0.9), lineWidth: g)
                            .frame(width: w + g, height: h + g)
                    }
                    RoundedRectangle(cornerRadius: r)
                        .fill(RezColors.argb(0xFF, 0x05, 0x0E, 0x1E).opacity(0.62 * CGFloat(pill)))
                        .frame(width: w, height: h)
                    RoundedRectangle(cornerRadius: r - 0.6)
                        .strokeBorder(neonBrush(w, h, CGFloat(pill)), lineWidth: 1.2)
                        .frame(width: w - 1.2, height: h - 1.2)
                }
            }
        )
    }
}

// MARK: - stats row

private struct StatsRow: View {
    let connected: Bool
    let traffic: TrafficSnapshot
    let ping: Int?

    var body: some View {
        HStack(spacing: 0) {
            Stat(vector: RezVectors.Gauge, tint: RezColors.teal, label: "Latency",
                 value: connected && ping != nil ? "\(ping!)" : RezFormat.NA, unit: connected && ping != nil ? "ms" : "")
            StatDivider()
            Stat(vector: RezVectors.Down, tint: RezColors.cyan, label: "Download",
                 value: connected ? RezFormat.rate(traffic.rxBps).0 : RezFormat.NA,
                 unit: connected ? RezFormat.rate(traffic.rxBps).1 : "")
            StatDivider()
            Stat(vector: RezVectors.Up, tint: RezColors.cyan, label: "Upload",
                 value: connected ? RezFormat.rate(traffic.txBps).0 : RezFormat.NA,
                 unit: connected ? RezFormat.rate(traffic.txBps).1 : "")
            StatDivider()
            let session = connected && traffic.available ? RezFormat.bytes(traffic.rxBytes + traffic.txBytes) : (RezFormat.NA, "")
            Stat(vector: RezVectors.Database, tint: RezColors.cyan, label: "Session", value: session.0, unit: session.1)
        }
        .padding(.horizontal, 16)
        .frame(height: 64)
    }
}

private struct StatDivider: View {
    var body: some View {
        Rectangle().fill(RezColors.line).frame(width: 1).padding(.vertical, 6)
    }
}

private struct Stat: View {
    let vector: RezVector
    let tint: Color
    let label: String
    let value: String
    let unit: String

    var body: some View {
        VStack(spacing: 0) {
            RezIcon(vector: vector, tint: tint, size: 22)
            Spacer().frame(height: 6)
            HStack(alignment: .firstTextBaseline, spacing: 0) {
                Text(value).rez(15, .medium, RezColors.ink)
                if !unit.isEmpty {
                    Text(" \(unit)").rez(9.5, .regular, RezColors.muted)
                }
            }
            .lineLimit(1)
            Text(label).rez(10, .regular, RezColors.muted).padding(.top, 3)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(label) \(value) \(unit)".trimmingCharacters(in: .whitespaces))
    }
}

// MARK: - route card

private struct RouteCard: View {
    let state: VpnUiState
    let neon: Float
    let onOpenRoutes: () -> Void
    let onImport: () -> Void
    @Binding var lit: Int

    var body: some View {
        RezCard(radius: 16, neon: CGFloat(neon)) {
            if let p = state.profile {
                Button(action: onOpenRoutes) {
                    HStack(spacing: 6) {
                        HStack(spacing: 7) {
                            RezIcon(vector: RezVectors.Route, tint: RezColors.teal, size: 18)
                            VStack(alignment: .leading, spacing: 0) {
                                Text(p.imported ? "IMPORTED" : "MANUAL").rez(9.5, .semibold, RezColors.teal, 0.04).lineLimit(1)
                                Text("Route Profile").rez(8, .regular, RezColors.muted).lineLimit(1)
                            }
                        }
                        .padding(.horizontal, 8)
                        .frame(width: 92, height: 44)
                        .background(RezColors.tealAlpha(0.08), in: RoundedRectangle(cornerRadius: 12))
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(RezColors.tealAlpha(0.55), lineWidth: 1))
                        .clipShape(RoundedRectangle(cornerRadius: 12))

                        // Box(weight 1): dashed Canvas (height 30, padding 18) under a SpaceBetween Row
                        ZStack(alignment: .top) {
                            GeometryReader { geo in
                                Path { path in
                                    path.move(to: CGPoint(x: 18, y: 14))
                                    path.addLine(to: CGPoint(x: geo.size.width - 18, y: 14))
                                }
                                .stroke(RezColors.cyanAlpha(0.4), style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
                            }
                            .frame(height: 30)
                            HStack(alignment: .top, spacing: 0) {
                                ChainNode(vector: RezVectors.Device, label: "Device", lit: lit >= 1)
                                Spacer(minLength: 0)
                                ChainNode(vector: RezVectors.Diamond, label: "\(p.protocolLabel)\nTransport", lit: lit >= 2)
                                Spacer(minLength: 0)
                                ChainNode(vector: RezVectors.Pin, label: "\(p.location?.city ?? "Server")\nEndpoint", lit: lit >= 3)
                                Spacer(minLength: 0)
                                ChainNode(vector: RezVectors.Globe, label: "Internet\nExit", lit: lit >= 4)
                            }
                        }
                        .frame(maxWidth: .infinity)
                    }
                    .padding(.horizontal, 10)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                .buttonStyle(.plain)
            } else {
                Button(action: onImport) {
                    HStack(spacing: 12) {
                        RezIcon(vector: RezVectors.Import, tint: RezColors.teal, size: 22)
                        VStack(alignment: .leading, spacing: 0) {
                            Text("IMPORT PROFILE").rez(13, .semibold, RezColors.teal, 0.08)
                            Text("Open a .sswan file, QR or link").rez(10, .regular, RezColors.muted).padding(.top, 2)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        RezIcon(vector: RezVectors.Chevron, tint: RezColors.cyan, size: 14)
                    }
                    .padding(.horizontal, 14)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 16)
        .frame(height: 66)
    }
}

private struct ChainNode: View {
    let vector: RezVector
    let label: String
    let lit: Bool

    var body: some View {
        VStack(spacing: 0) {
            ZStack {
                if lit {
                    // drawBehind before clip(): the glow (r = 0.85 * 28) spills outside the node
                    Circle()
                        .fill(RadialGradient(colors: [RezColors.tealAlpha(0.45), .clear], center: .center, startRadius: 0, endRadius: 23.8))
                        .frame(width: 47.6, height: 47.6)
                        .allowsHitTesting(false)
                }
                Circle()
                    .fill(RezColors.argb(0xFF, 0x07, 0x1A, 0x30))
                    .frame(width: 28, height: 28)
                Circle().stroke(lit ? RezColors.teal : RezColors.cyanAlpha(0.5), lineWidth: 1)
                RezIcon(vector: vector, tint: RezColors.cyan, size: 12)
            }
            .frame(width: 28, height: 28)
            Text(label)
                .rez(7.5, .regular, RezColors.muted)
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .lineSpacing(0)
                .fixedSize(horizontal: false, vertical: true)
                .frame(width: 52)
                .padding(.top, 4)
        }
    }
}

// MARK: - traffic card

private struct TrafficCard: View {
    let connected: Bool
    let traffic: TrafficSnapshot
    let neon: Float
    let onOpenActivity: () -> Void

    @State private var amp: Double = 0.35

    var body: some View {
        RezCard(radius: 16, neon: CGFloat(neon)) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 0) {
                    RezIcon(vector: RezVectors.Bars, tint: RezColors.teal.opacity(0.6 + 0.4 * amp), size: 18)
                    Spacer().frame(width: 8)
                    Text("Live Traffic").rez(12, .regular, RezColors.ink)
                    Spacer().frame(width: 8)
                    let rx = connected ? RezFormat.rateText(traffic.rxBps ?? 0) : "0 bps"
                    let tx = connected ? RezFormat.rateText(traffic.txBps ?? 0) : "0 bps"
                    Text("\u{2193} \(rx)   \u{2191} \(tx)").rez(10, .regular, RezColors.muted).lineLimit(1)
                    Spacer()
                    RezIcon(vector: RezVectors.Chevron, tint: RezColors.cyan, size: 14)
                }
                let totals = trafficTotalText(connected, traffic)
                Text(totals).rez(9.5, .regular, RezColors.muted).lineLimit(1)
                    .padding(EdgeInsets(top: 4, leading: 26, bottom: 0, trailing: 0))
                    .frame(height: 12, alignment: .leading)
                TrafficGraph(live: connected)
                    .padding(.top, 4)
            }
            .padding(EdgeInsets(top: 12, leading: 14, bottom: 8, trailing: 14))
        }
        .padding(.horizontal, 16)
        .frame(height: 108)
        .onTapGesture { onOpenActivity() }
        .onChange(of: connected) { _ in
            withAnimation(.easeInOut(duration: 0.8)) { amp = connected ? 1 : 0.35 }
        }
        .onAppear { amp = connected ? 1 : 0.35 }
    }

    /// "Received x • Sent y" line under the graph (HomeScreen.kt); the
    /// ViewBuilder cannot assign a `let` from branches, so it is a function
    private func trafficTotalText(_ connected: Bool, _ traffic: TrafficSnapshot) -> String {
        if connected && traffic.available {
            return "Received \(RezFormat.bytesText(traffic.rxBytes)) \u{2022} Sent \(RezFormat.bytesText(traffic.txBytes))"
        }
        if connected {
            return "Received \(RezFormat.NA) \u{2022} Sent \(RezFormat.NA)"
        }
        return ""
    }
}
