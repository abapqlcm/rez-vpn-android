/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import SwiftUI

// MARK: - neon border brush (Theme.kt)

/// cyan -> teal -> violet -> magenta, as the demo's 100deg gradient
func neonBrush(_ w: CGFloat, _ h: CGFloat, _ alpha: CGFloat) -> LinearGradient {
    LinearGradient(
        stops: [
            .init(color: Color(red: 63 / 255, green: 210 / 255, blue: 255 / 255).opacity(0.95 * alpha), location: 0),
            .init(color: Color(red: 47 / 255, green: 240 / 255, blue: 192 / 255).opacity(0.55 * alpha), location: 0.35),
            .init(color: Color(red: 150 / 255, green: 90 / 255, blue: 255 / 255).opacity(0.75 * alpha), location: 0.75),
            .init(color: Color(red: 220 / 255, green: 90 / 255, blue: 255 / 255).opacity(0.9 * alpha), location: 1),
        ],
        // Compose: start (0,0), end (w, h * 0.18) of the drawn area; UnitPoint is relative
        startPoint: UnitPoint(x: 0, y: 0), endPoint: UnitPoint(x: 1, y: 0.18)
    )
}

/// soft outer glow around a card: a few widening translucent strokes
/// approximate the demo's box-shadow (Theme.kt neonGlow)
struct NeonGlow: ViewModifier {
    let level: CGFloat
    let radius: CGFloat

    func body(content: Content) -> some View {
        content.background(
            GeometryReader { geo in
                if level <= 0.003 {
                    Color.clear
                } else {
                    let steps: [CGFloat] = [2, 5, 9, 14]
                    let alphas: [CGFloat] = [0.16, 0.09, 0.05, 0.025]
                    ForEach(0..<4, id: \.self) { i in
                        let g = steps[i]
                        RoundedRectangle(cornerRadius: radius + g / 2)
                            .stroke(neonBrush(geo.size.width, geo.size.height, level * alphas[i] / 0.9), lineWidth: g)
                            .frame(width: geo.size.width + g, height: geo.size.height + g)
                            .position(x: geo.size.width / 2, y: geo.size.height / 2)
                    }
                }
            }
        )
    }
}

extension View {
    func neonGlow(_ level: CGFloat, radius: CGFloat) -> some View {
        modifier(NeonGlow(level: level, radius: radius))
    }
}

/// the live gradient border itself (Theme.kt neonBorder)
struct NeonBorder: ViewModifier {
    let level: CGFloat
    let radius: CGFloat

    func body(content: Content) -> some View {
        content.overlay(
            GeometryReader { geo in
                if level <= 0.003 {
                    Color.clear
                } else {
                    RoundedRectangle(cornerRadius: radius)
                        .stroke(neonBrush(geo.size.width, geo.size.height, level), lineWidth: 1.2)
                        .padding(0.6)
                }
            }
        )
    }
}

extension View {
    func neonBorder(_ level: CGFloat, radius: CGFloat) -> some View {
        modifier(NeonBorder(level: level, radius: radius))
    }
}

// MARK: - card (Theme.kt RezCard)

struct RezCard<Content: View>: View {
    var radius: CGFloat = 16
    var neon: CGFloat = 0
    @ViewBuilder var content: () -> Content

    var body: some View {
        // Compose order: neonGlow (outside the clip) -> clip -> card -> border -> neonBorder
        content()
            .background(RezColors.card, in: RoundedRectangle(cornerRadius: radius))
            .overlay(
                RoundedRectangle(cornerRadius: radius)
                    .strokeBorder(RezColors.line, lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: radius))
            .neonBorder(neon, radius: radius)
            .neonGlow(neon, radius: radius)
    }
}

// MARK: - live traffic graph (Theme.kt TrafficGraph)

struct TrafficGraph: View {
    var live: Bool
    var showGrid: Bool = true
    @EnvironmentObject var vpn: VpnManager

    @State private var now: Double = 0
    private let timer = Timer.publish(every: 1.0 / 60.0, on: .main, in: .common).autoconnect()

    var body: some View {
        Canvas { context, size in
            let w = size.width
            let h = size.height
            let history = vpn.history

            if showGrid {
                let grid = RezColors.lineAlpha(0x1A, 0x50, 0xAA, 0xFF)
                var path = Path()
                for i in 1...3 {
                    let y = h * CGFloat(i) / 4
                    path.move(to: CGPoint(x: 0, y: y))
                    path.addLine(to: CGPoint(x: w, y: y))
                }
                for i in 1...5 {
                    let x = w * CGFloat(i) / 6
                    path.move(to: CGPoint(x: x, y: 0))
                    path.addLine(to: CGPoint(x: x, y: h))
                }
                context.stroke(path, with: .color(grid), lineWidth: 0.6)
            }

            let n = history.capacity
            let maxV = max(history.max, 64_000) * 1.15
            let dx = w / CGFloat(n - 2)
            let scroll: Double = live
                ? min(max((now - history.lastSampleAt) / 1000, 0), 1)
                : 1
            let base = h - 2

            func build(_ rx: Bool) -> Path {
                var path = Path()
                var px: CGFloat = 0
                var py: CGFloat = 0
                for i in 0..<n {
                    let v = rx ? history.rxAt(i) : history.txAt(i)
                    let x = (CGFloat(i) - CGFloat(scroll)) * dx
                    let yy = base - (CGFloat(v) / CGFloat(maxV)) * (h - 6)
                    if i == 0 {
                        path.move(to: CGPoint(x: x, y: yy))
                    } else {
                        let mx = (px + x) / 2
                        path.addQuadCurve(to: CGPoint(x: mx, y: (py + yy) / 2), control: CGPoint(x: px, y: py))
                    }
                    px = x
                    py = yy
                }
                path.addLine(to: CGPoint(x: px, y: py))
                return path
            }

            let rxPath = build(true)
            let txPath = build(false)
            var fill = rxPath
            fill.addLine(to: CGPoint(x: w + dx, y: h))
            fill.addLine(to: CGPoint(x: -dx, y: h))
            fill.closeSubpath()

            context.fill(fill, with: .linearGradient(
                Gradient(colors: [RezColors.cyanAlpha(0.28), .clear]),
                startPoint: CGPoint(x: 0, y: 0), endPoint: CGPoint(x: 0, y: h)
            ))
            context.stroke(txPath, with: .color(RezColors.blueAlpha(0.8)), style: StrokeStyle(lineWidth: 1.4, lineCap: .round))
            context.stroke(rxPath, with: .linearGradient(
                Gradient(colors: [RezColors.teal, RezColors.cyan]),
                startPoint: CGPoint(x: 0, y: 0), endPoint: CGPoint(x: w, y: 0)
            ), style: StrokeStyle(lineWidth: 1.6, lineCap: .round))
        }
        .onAppear { now = ProcessInfo.processInfo.systemUptime * 1000 }
        .onReceive(timer) { _ in
            if live { now = ProcessInfo.processInfo.systemUptime * 1000 }
        }
    }
}

// MARK: - screen chrome (OtherScreens.kt)

struct ScreenTitle: View {
    let title: String
    var subtitle: String? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(title).rez(22, .medium, RezColors.ink)
            if let subtitle = subtitle {
                Text(subtitle).rez(12, .regular, RezColors.muted).padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(EdgeInsets(top: 14, leading: 20, bottom: 10, trailing: 20))
    }
}

struct SectionLabel: View {
    let text: String

    var body: some View {
        Text(text.uppercased())
            .rez(10.5, .medium, RezColors.muted, 0.12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(EdgeInsets(top: 18, leading: 20, bottom: 8, trailing: 20))
    }
}

/// rounded list row: icon, title, optional subtitle, trailing content
/// (ActionRow of OtherScreens.kt; the default trailing is a chevron)
struct ActionRow<Trailing: View>: View {
    let vector: RezVector
    let title: String
    var subtitle: String? = nil
    var onClick: () -> Void
    @ViewBuilder var trailing: () -> Trailing

    init(vector: RezVector, title: String, subtitle: String? = nil,
         onClick: @escaping () -> Void, @ViewBuilder trailing: @escaping () -> Trailing) {
        self.vector = vector
        self.title = title
        self.subtitle = subtitle
        self.onClick = onClick
        self.trailing = trailing
    }

    var body: some View {
        Button(action: onClick) {
            HStack(spacing: 0) {
                RezIcon(vector: vector, tint: RezColors.cyan, size: 20)
                Spacer().frame(width: 12)
                VStack(alignment: .leading, spacing: 0) {
                    Text(title).rez(13.5, .regular, RezColors.ink)
                    if let subtitle = subtitle {
                        Text(subtitle)
                            .rez(10.5, .regular, RezColors.muted)
                            .lineLimit(2)
                            .padding(.top, 2)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Spacer().frame(width: 8)
                trailing()
            }
            .padding(EdgeInsets(top: 12, leading: 14, bottom: 12, trailing: 14))
            .background(RezColors.card2, in: RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(RezColors.line, lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
    }
}

extension ActionRow where Trailing == ChevronTrailing {
    /// default look: cyan chevron
    init(vector: RezVector, title: String, subtitle: String? = nil, onClick: @escaping () -> Void) {
        self.init(vector: vector, title: title, subtitle: subtitle, onClick: onClick) {
            ChevronTrailing()
        }
    }
}

/// the default trailing chevron of ActionRow
struct ChevronTrailing: View {
    var body: some View {
        RezIcon(vector: RezVectors.Chevron, tint: RezColors.cyan, size: 14)
    }
}

// MARK: - small pill button (OtherScreens.kt SmallButton)

struct SmallButton: View {
    let text: String
    let vector: RezVector
    var primary: Bool = false
    var enabled: Bool = true
    var onClick: () -> Void

    var body: some View {
        let color = primary ? RezColors.teal : RezColors.cyan
        Button(action: onClick) {
            HStack(spacing: 6) {
                RezIcon(vector: vector, tint: color.opacity(enabled ? 1 : 0.35), size: 14)
                Text(text).rez(12, .medium, color.opacity(enabled ? 1 : 0.35))
            }
            .padding(EdgeInsets(top: 8, leading: 12, bottom: 8, trailing: 12))
            .background(primary && enabled ? color.opacity(0.10) : Color.clear, in: RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(color.opacity(enabled ? 0.5 : 0.15), lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 10))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
    }
}

// MARK: - dialogs (RezForms.kt RezDialog)

struct RezDialog<Content: View>: View {
    let title: String
    var dismissText: String? = "Cancel"
    var confirmText: String
    var confirmEnabled: Bool = true
    var onDismiss: () -> Void
    var onConfirm: () -> Void
    @ViewBuilder var content: () -> Content

    var body: some View {
        ZStack {
            Color.black.opacity(0.55).onTapGesture(perform: onDismiss)
            VStack(alignment: .leading, spacing: 0) {
                Text(title).rez(18, .medium, RezColors.ink)
                content().padding(.top, 12)
                HStack(spacing: 0) {
                    if let dismissText = dismissText {
                        RezTextButton(text: dismissText, enabled: true, onClick: onDismiss)
                    }
                    Spacer()
                    RezPrimaryButton(text: confirmText, enabled: confirmEnabled, onClick: onConfirm)
                        .frame(width: 150)
                }
                .padding(.top, 18)
            }
            .padding(20)
            .background(
                LinearGradient(colors: [RezColors.dialogTop, RezColors.dialogBottom], startPoint: .top, endPoint: .bottom),
                in: RoundedRectangle(cornerRadius: 24)
            )
            .overlay(RoundedRectangle(cornerRadius: 24).stroke(RezColors.lineStrong, lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 24))
            .padding(.horizontal, 22)
        }
    }
}

// MARK: - logo + status dot (HomeScreen.kt)

struct RezLogo: View {
    var size: CGFloat = 30
    @State private var glow: CGFloat = 0.55
    private let timer = Timer.publish(every: 1.0 / 30.0, on: .main, in: .common).autoconnect()

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0)) { context in
            Canvas { ctx, canvasSize in
                // 0.55 -> 0.85 -> 0.55 over 3.2 s
                let t = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3.2) / 1.6
                let glow = 0.55 + 0.30 * (1 - abs(t - 1))
                let s = canvasSize.minSide / 24
                let ox = (canvasSize.width - 24 * s) / 2
                let oy = (canvasSize.height - 24 * s) / 2
                let gStart = CGPoint(x: ox + 4 * s, y: oy + 2 * s)
                let gEnd = CGPoint(x: ox + 20 * s, y: oy + 22 * s)
                let grad = Gradient(colors: [RezColors.logoA, RezColors.logoB])
                // soft glow behind the mark
                let cx = ox + 12 * s
                let cy = oy + 11 * s
                let r = 13 * s
                ctx.fill(
                    Path(ellipseIn: CGRect(x: cx - r, y: cy - r, width: 2 * r, height: 2 * r)),
                    with: .radialGradient(Gradient(colors: [RezColors.cyanAlpha(0.30 * glow), .clear]),
                                          center: CGPoint(x: cx, y: cy), startRadius: 0, endRadius: r)
                )
                let sw: CGFloat = size >= 40 ? 1.5 : 1.6
                let xform = CGAffineTransform(scaleX: s, y: s).translatedBy(x: ox, y: oy)
                let shield = RezPath.parse(RezColors.logoShield).applying(xform)
                let keyhole = RezPath.parse(RezColors.logoKeyhole).applying(xform)
                ctx.stroke(shield, with: .color(RezColors.cyanAlpha(0.18 * glow)), style: StrokeStyle(lineWidth: sw * 2.6, lineJoin: .round))
                ctx.stroke(shield, with: .linearGradient(grad, startPoint: gStart, endPoint: gEnd), style: StrokeStyle(lineWidth: sw, lineJoin: .round))
                // the ring around the keyhole
                let ringR = 2.2 * s
                let ringC = CGPoint(x: ox + 12 * s, y: oy + 10 * s)
                ctx.stroke(Path(ellipseIn: CGRect(x: ringC.x - ringR, y: ringC.y - ringR, width: 2 * ringR, height: 2 * ringR)),
                           with: .linearGradient(grad, startPoint: gStart, endPoint: gEnd), lineWidth: sw)
                ctx.fill(keyhole, with: .color(RezColors.logoA))
            }
        }
        .frame(width: size, height: size)
    }
}

/// status dot with a radial halo; pulses 0.55 -> 1.0 over 900 ms when
/// `pulsing` (HomeScreen.kt StatusDot).  The colour itself animates over 600 ms.
struct StatusDot: View {
    let color: Color
    let pulsing: Bool
    var size: CGFloat = 6

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0)) { context in
            let t = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 0.9) / 0.45
            let a: Double = pulsing ? 0.55 + 0.45 * (1 - abs(t - 1)) : 1
            Canvas { ctx, canvasSize in
                let c = CGPoint(x: canvasSize.width / 2, y: canvasSize.height / 2)
                let r = canvasSize.minSide
                ctx.fill(
                    Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: 2 * r, height: 2 * r)),
                    with: .radialGradient(Gradient(colors: [color.opacity(0.6 * a), .clear]),
                                          center: c, startRadius: 0, endRadius: r)
                )
                ctx.fill(Path(ellipseIn: CGRect(x: c.x - r / 2, y: c.y - r / 2, width: r, height: r)),
                        with: .color(color.opacity(a)))
            }
        }
        .frame(width: size, height: size)
        .animation(.easeInOut(duration: 0.6), value: color)
    }
}

// MARK: - bottom navigation (RezActivity.kt)

enum RezTab: Int, CaseIterable {
    case home, routes, activity, settings

    var label: String {
        switch self {
        case .home: return "Home"
        case .routes: return "Routes"
        case .activity: return "Activity"
        case .settings: return "Settings"
        }
    }

    var vector: RezVector {
        switch self {
        case .home: return RezVectors.Home
        case .routes: return RezVectors.Routes
        case .activity: return RezVectors.Activity
        case .settings: return RezVectors.Settings
        }
    }
}

struct BottomNav: View {
    @Binding var tab: RezTab

    var body: some View {
        VStack(spacing: 0) {
            Rectangle().fill(RezColors.line).frame(height: 1)
            HStack(spacing: 0) {
                ForEach(RezTab.allCases, id: \.self) { t in
                    NavItem(tab: t, current: tab, onSelect: { tab = t })
                        .frame(maxWidth: .infinity)
                }
            }
            // Compose: navigationBarsPadding().height(72.dp).padding(top = 10.dp)
            .padding(.top, 10)
            .frame(height: 72, alignment: .top)
        }
        // the translucent bar continues under the home indicator (navigationBarsPadding)
        .background(RezColors.navBackground.ignoresSafeArea(edges: .bottom))
    }
}

private struct NavItem: View {
    let tab: RezTab
    let current: RezTab
    let onSelect: () -> Void

    var body: some View {
        let on = current == tab
        let color = on ? RezColors.teal : RezColors.muted
        Button(action: onSelect) {
            VStack(spacing: 0) {
                RezIcon(vector: tab.vector, tint: color, size: 22)
                Spacer().frame(height: 4)
                Text(tab.label).rez(10.5, .regular, color)
                Spacer().frame(height: 5)
                RoundedRectangle(cornerRadius: 2)
                    .fill(on ? RezColors.teal : .clear)
                    .frame(width: 30, height: 2)
            }
        }
        .buttonStyle(.plain)
    }
}
