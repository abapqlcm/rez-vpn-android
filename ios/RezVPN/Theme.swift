/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import SwiftUI

/// Colours (master spec section 3.1 + approved v12 demo).
/// Values are the ARGB constants of the Android RezColors object.
enum RezColors {
    static let background      = Color(red: 0x03/255.0, green: 0x0A/255.0, blue: 0x16/255.0)              // 0xFF030A16
    static let surface         = Color(red: 0x07/255.0, green: 0x14/255.0, blue: 0x21/255.0)              // 0xFF071421
    static let surface2        = Color(red: 0x09/255.0, green: 0x18/255.0, blue: 0x27/255.0)              // 0xFF091827
    static let surface3        = Color(red: 0x0A/255.0, green: 0x1D/255.0, blue: 0x2D/255.0)              // 0xFF0A1D2D
    static let card            = Color(.sRGB, red: 0x08/255.0, green: 0x16/255.0, blue: 0x28/255.0, opacity: 0.6)  // 0x99081628
    static let cyan            = Color(red: 0x3F/255.0, green: 0xD2/255.0, blue: 0xFF/255.0)              // 0xFF3FD2FF
    static let primaryCyan     = Color(red: 0x00/255.0, green: 0xD9/255.0, blue: 0xFF/255.0)              // 0xFF00D9FF
    static let secondaryCyan   = Color(red: 0x00/255.0, green: 0xAF/255.0, blue: 0xCF/255.0)              // 0xFF00AFCF
    static let teal            = Color(red: 0x2F/255.0, green: 0xF0/255.0, blue: 0xC0/255.0)              // 0xFF2FF0C0
    static let turquoise       = Color(red: 0x00/255.0, green: 0xE5/255.0, blue: 0xC5/255.0)              // 0xFF00E5C5
    static let blue            = Color(red: 0x2A/255.0, green: 0x7B/255.0, blue: 0xFF/255.0)              // 0xFF2A7BFF
    static let ink             = Color(red: 0xE6/255.0, green: 0xF3/255.0, blue: 0xFF/255.0)              // 0xFFE6F3FF
    static let textPrimary     = Color(red: 0xEA/255.0, green: 0xF6/255.0, blue: 0xFF/255.0)              // 0xFFEAF6FF
    static let muted           = Color(.sRGB, red: 0xAA/255.0, green: 0xCD/255.0, blue: 0xF0/255.0, opacity: 0.6)  // 0x99AACDF0
    static let muted2          = Color(red: 0x8D/255.0, green: 0xA8/255.0, blue: 0xBF/255.0)              // 0xFF8DA8BF
    static let secondary       = Color(red: 0x53/255.0, green: 0x75/255.0, blue: 0x8D/255.0)              // 0xFF53758D
    static let line            = Color(.sRGB, red: 0x50/255.0, green: 0xAA/255.0, blue: 0xFF/255.0, opacity: 0.22) // 0x3850AAFF
    static let idle            = Color(red: 0x5B/255.0, green: 0x6B/255.0, blue: 0x82/255.0)              // 0xFF5B6B82
    static let error           = Color(red: 0xFF/255.0, green: 0x6B/255.0, blue: 0x7A/255.0)              // 0xFFFF6B7A

    // colours used by individual widgets (literal ARGB of the Kotlin sources)
    /// ActionRow / ActionRow-like backgrounds (0x590A2846)
    static let card2           = Color(.sRGB, red: 0x0A/255.0, green: 0x28/255.0, blue: 0x46/255.0, opacity: 0.35)
    /// StatusChip background (0x8C0A2846)
    static let chip            = Color(.sRGB, red: 0x0A/255.0, green: 0x28/255.0, blue: 0x46/255.0, opacity: 0.55)
    /// dialog gradient (0xFF0C2140 -> 0xFF071528) and its border (0x5550AAFF)
    static let dialogTop       = Color(red: 0x0C/255.0, green: 0x21/255.0, blue: 0x40/255.0)
    static let dialogBottom    = Color(red: 0x07/255.0, green: 0x15/255.0, blue: 0x28/255.0)
    static let lineStrong      = Color(.sRGB, red: 0x50/255.0, green: 0xAA/255.0, blue: 0xFF/255.0, opacity: 0.33)
    /// bottom navigation background (0xD9030A16)
    static let navBackground   = Color(.sRGB, red: 0x03/255.0, green: 0x0A/255.0, blue: 0x16/255.0, opacity: 0.85)
    /// logo gradient (0xFF8EEAFF -> 0xFF2FF0C0)
    static let logoA           = Color(red: 0x8E/255.0, green: 0xEA/255.0, blue: 0xFF/255.0)
    static let logoB           = teal
    /// primary button gradient (0xFF00E5C5 -> 0xFF00C2FF), text 0xFF02141C
    static let buttonA         = Color(red: 0x00/255.0, green: 0xE5/255.0, blue: 0xC5/255.0)
    static let buttonB         = Color(red: 0x00/255.0, green: 0xC2/255.0, blue: 0xFF/255.0)
    static let buttonText      = Color(red: 0x02/255.0, green: 0x14/255.0, blue: 0x1C/255.0)
    /// CircleIconButton background (0x400A2846)
    static let circleButton    = Color(.sRGB, red: 0x0A/255.0, green: 0x28/255.0, blue: 0x46/255.0, opacity: 0.25)

    // helpers for one-off ARGB literals of the Kotlin sources
    static func argb(_ a: Int, _ r: Int, _ g: Int, _ b: Int) -> Color {
        Color(.sRGB, red: Double(r) / 255, green: Double(g) / 255, blue: Double(b) / 255, opacity: Double(a) / 255)
    }
    static func lineAlpha(_ a: Int, _ r: Int, _ g: Int, _ b: Int) -> Color { argb(a, r, g, b) }
    static func cyanAlpha(_ a: CGFloat) -> Color { cyan.opacity(a) }
    static func blueAlpha(_ a: CGFloat) -> Color { blue.opacity(a) }
    static func tealAlpha(_ a: CGFloat) -> Color { teal.opacity(a) }

    /// logo shield + keyhole paths (24x24, HomeScreen.kt ShieldPaths)
    static let logoShield  = "M12 2l8 3v6c0 5-3.4 8.6-8 11C7.4 19.6 4 16 4 11V5z"
    static let logoKeyhole = "M12 12l-1 3h2z"
}

/// Inter Tight type scale (weights 300/400/500/600 registered via UIAppFonts).
/// rezText(size, weight, color, spacing) -> letterSpacing = spacing * size.
struct RezText: ViewModifier {
    let size: CGFloat
    let weight: Font.Weight
    let color: Color
    let spacing: CGFloat

    func body(content: Content) -> some View {
        content
            .font(.custom("InterTight-\(weightName)", size: size))
            .foregroundColor(color)
            .kerning(spacing * size)
    }

    private var weightName: String {
        switch weight {
        case .light: return "Light"
        case .regular: return "Regular"
        case .medium: return "Medium"
        case .semibold: return "SemiBold"
        case .bold: return "SemiBold" /* closest registered weight */
        default: return "Regular"
        }
    }
}

extension View {
    /// Port of Android `rezText(size, weight, color, spacing)`.
    func rez(_ size: CGFloat, _ weight: Font.Weight = .regular, _ color: Color = RezColors.ink, _ spacing: CGFloat = 0) -> some View {
        modifier(RezText(size: size, weight: weight, color: color, spacing: spacing))
    }
}

/// Root dark environment matching the Android RezTheme darkColorScheme.
struct RezTheme: ViewModifier {
    func body(content: Content) -> some View {
        content
            .preferredColorScheme(.dark)
            .tint(RezColors.teal)
            .foregroundStyle(RezColors.ink)
    }
}

extension View {
    func rezTheme() -> some View { modifier(RezTheme()) }
}

/// SwiftUI port of Android `RezIcon` (vector painter + tint).
struct RezIcon: View {
    let vector: RezVector
    var tint: Color = RezColors.ink
    var size: CGFloat = 22

    var body: some View {
        let shape = RezIconShape(paths: vector.paths)
        Group {
            if vector.filled {
                shape.fill(tint)
            } else {
                shape.stroke(tint, style: StrokeStyle(lineWidth: vector.strokeWidth, lineCap: .round, lineJoin: .round))
            }
        }
        .frame(width: size, height: size)
    }
}

/// Renders the 24x24 viewport icon paths (Path Proportionally scaled).
struct RezIconShape: Shape {
    let paths: [String]

    func path(in rect: CGRect) -> Path {
        var p = Path()
        let scale = min(rect.width, rect.height) / 24.0
        for d in paths {
            p.addPath(RezPath.parse(d, scale: scale, offsetX: rect.minX, offsetY: rect.minY))
        }
        return p
    }
}

// MARK: - SVG path parsing (subset used by the Android icon set)

/// Minimal SVG path parser covering the commands of the icon set
/// (M, L, H, V, C, S, Q, T, A, Z + lowercase relatives).
enum RezPath {
    static func parse(_ d: String) -> Path { parse(d, scale: 1, offsetX: 0, offsetY: 0) }

    static func parse(_ d: String, scale: CGFloat, offsetX: CGFloat, offsetY: CGFloat) -> Path {
        var p = Path()
        var scanner = Scanner(string: d)
        scanner.charactersToBeSkipped = CharacterSet(charactersIn: " ,\t\n\r")
        var cur = CGPoint.zero
        var sub: CGPoint? = nil
        var lastCtrl: CGPoint? = nil
        var lastCmd: Character = " "

        func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: x * scale + offsetX, y: y * scale + offsetY)
        }

        while let token = nextToken(&scanner) {
            let cmd = token.first ?? "M"
            let isRel = cmd.isLowercase
            let up = Character(cmd.uppercased())
            func num() -> CGFloat { scanner.scanDouble().map { CGFloat($0) } ?? 0 }

            switch up {
            case "M":
                var first = true
                while RezPath.peekDouble(&scanner) {
                    let x = num(), y = num()
                    let q = pt(isRel ? cur.x + x : x, isRel ? cur.y + y : y)
                    if first { p.move(to: q); first = false; sub = q } else { p.addLine(to: q) }
                    cur = q
                }
                lastCmd = up
            case "L":
                while RezPath.peekDouble(&scanner) {
                    let x = num(), y = num()
                    cur = pt(isRel ? cur.x + x : x, isRel ? cur.y + y : y)
                    p.addLine(to: cur)
                }
                lastCmd = up
            case "H":
                while RezPath.peekDouble(&scanner) {
                    let x = num()
                    cur = pt(isRel ? cur.x + x : x, cur.y)
                    p.addLine(to: cur)
                }
                lastCmd = up
            case "V":
                while RezPath.peekDouble(&scanner) {
                    let y = num()
                    cur = pt(cur.x, isRel ? cur.y + y : y)
                    p.addLine(to: cur)
                }
                lastCmd = up
            case "C":
                while RezPath.peekDouble(&scanner) {
                    let x1 = num(), y1 = num(), x2 = num(), y2 = num(), x = num(), y = num()
                    let c1 = pt(isRel ? cur.x + x1 : x1, isRel ? cur.y + y1 : y1)
                    let c2 = pt(isRel ? cur.x + x2 : x2, isRel ? cur.y + y2 : y2)
                    cur = pt(isRel ? cur.x + x : x, isRel ? cur.y + y : y)
                    p.addCurve(to: cur, control1: c1, control2: c2)
                    lastCtrl = c2
                }
                lastCmd = up
            case "S":
                while RezPath.peekDouble(&scanner) {
                    let x2 = num(), y2 = num(), x = num(), y = num()
                    let c1 = lastCmd == "C" || lastCmd == "S" ? CGPoint(x: 2*cur.x - (lastCtrl?.x ?? cur.x), y: 2*cur.y - (lastCtrl?.y ?? cur.y)) : cur
                    let c2 = pt(isRel ? cur.x + x2 : x2, isRel ? cur.y + y2 : y2)
                    cur = pt(isRel ? cur.x + x : x, isRel ? cur.y + y : y)
                    p.addCurve(to: cur, control1: c1, control2: c2)
                    lastCtrl = c2
                }
                lastCmd = up
            case "Q":
                while RezPath.peekDouble(&scanner) {
                    let x1 = num(), y1 = num(), x = num(), y = num()
                    let c1 = pt(isRel ? cur.x + x1 : x1, isRel ? cur.y + y1 : y1)
                    cur = pt(isRel ? cur.x + x : x, isRel ? cur.y + y : y)
                    p.addQuadCurve(to: cur, control: c1)
                    lastCtrl = c1
                }
                lastCmd = up
            case "T":
                while RezPath.peekDouble(&scanner) {
                    let x = num(), y = num()
                    let c1 = lastCmd == "Q" || lastCmd == "T" ? CGPoint(x: 2*cur.x - (lastCtrl?.x ?? cur.x), y: 2*cur.y - (lastCtrl?.y ?? cur.y)) : cur
                    cur = pt(isRel ? cur.x + x : x, isRel ? cur.y + y : y)
                    p.addQuadCurve(to: cur, control: c1)
                    lastCtrl = c1
                }
                lastCmd = up
            case "A":
                while RezPath.peekDouble(&scanner) {
                    let rx = num(), ry = num(), rot = num(), laf = num(), sf = num(), x = num(), y = num()
                    let end = pt(isRel ? cur.x + x : x, isRel ? cur.y + y : y)
                    appendArc(to: &p, from: cur, to: end, rx: rx * scale, ry: ry * scale,
                              rotation: rot, largeArc: laf != 0, sweep: sf != 0)
                    cur = end
                }
                lastCmd = up
            case "Z":
                if let s = sub { p.addLine(to: s); cur = s }
                lastCmd = up
            default: break
            }
        }
        return p
    }

    private static func nextToken(_ scanner: inout Scanner) -> String? {
        guard let ws = scanner.scanCharacters(from: .init(charactersIn: "MmLlHhVvCcSsQqTtAaZz")) , !ws.isEmpty else { return nil }
        return ws
    }

    /// true if a number follows at the scanner position (without consuming it)
    private static func peekDouble(_ scanner: inout Scanner) -> Bool {
        let pos = scanner.scanLocation
        defer { scanner.scanLocation = pos }
        return scanner.scanDouble() != nil
    }

    /// Elliptical arc -> cubic Bezier approximation (SVG semantics).
    private static func appendArc(to p: inout Path, from start: CGPoint, to end: CGPoint,
                                  rx: CGFloat, ry: CGFloat, rotation: CGFloat,
                                  largeArc: Bool, sweep: Bool) {
        guard rx > 0, ry > 0 else { return }
        let phi = rotation * .pi / 180
        let cosP = cos(phi), sinP = sin(phi)
        let dx = (start.x - end.x) / 2, dy = (start.y - end.y) / 2
        let x1 = cosP * dx + sinP * dy
        let y1 = -sinP * dx + cosP * dy
        var rxA = abs(rx), ryA = abs(ry)
        let lambda = x1*x1/(rxA*rxA) + y1*y1/(ryA*ryA)
        if lambda > 1 {
            let s = sqrt(lambda)
            rxA *= s; ryA *= s
        }
        let sign: CGFloat = (largeArc != sweep) ? 1 : -1
        let num = rxA*rxA*ryA*ryA - rxA*rxA*y1*y1 - ryA*ryA*x1*x1
        let den = rxA*rxA*y1*y1 + ryA*ryA*x1*x1
        let co = den == 0 ? 0 : sign * sqrt(max(0, num / den))
        let cxp = co * rxA * y1 / ryA
        let cyp = -co * ryA * x1 / rxA
        let cx = cosP * cxp - sinP * cyp + (start.x + end.x) / 2
        let cy = sinP * cxp + cosP * cyp + (start.y + end.y) / 2

        func angle(_ ux: CGFloat, _ uy: CGFloat, _ vx: CGFloat, _ vy: CGFloat) -> CGFloat {
            let dot = ux*vx + uy*vy
            let len = sqrt(ux*ux + uy*uy) * sqrt(vx*vx + vy*vy)
            var a = len == 0 ? 0 : acos(min(1, max(-1, dot / len)))
            if ux*vy - uy*vx < 0 { a = -a }
            return a
        }
        let theta1 = angle(1, 0, (x1 - cxp)/rxA, (y1 - cyp)/ryA)
        var dtheta = angle((x1 - cxp)/rxA, (y1 - cyp)/ryA, (-x1 - cxp)/rxA, (-y1 - cyp)/ryA)
        if !sweep && dtheta > 0 { dtheta -= 2 * .pi }
        else if sweep && dtheta < 0 { dtheta += 2 * .pi }

        let segments = max(1, Int(ceil(abs(dtheta) / (.pi / 2))))
        let delta = dtheta / CGFloat(segments)
        let t = (4.0 / 3.0) * tan(delta / 4)
        var th = theta1
        var px = start.x, py = start.y
        for _ in 0..<segments {
            let th2 = th + delta
            let cosT1 = cos(th), sinT1 = sin(th), cosT2 = cos(th2), sinT2 = sin(th2)
            let e1x = cosP * rxA * cosT2 - sinP * ryA * sinT2 + cx
            let e1y = sinP * rxA * cosT2 + cosP * ryA * sinT2 + cy
            let d1x = -t * (cosP * rxA * sinT1 + sinP * ryA * cosT1)
            let d1y = -t * (-sinP * rxA * sinT1 + cosP * ryA * cosT1)
            let d2x = t * (cosP * rxA * sinT2 + sinP * ryA * cosT2)
            let d2y = t * (-sinP * rxA * sinT2 + cosP * ryA * cosT2)
            p.addCurve(to: CGPoint(x: e1x, y: e1y),
                       control1: CGPoint(x: px + d1x, y: py + d1y),
                       control2: CGPoint(x: e1x + d2x, y: e1y + d2y))
            px = e1x; py = e1y
            th = th2
        }
    }
}

/// Icon definitions (24x24 viewport, stroke SVG paths) — the SVG paths of the
/// approved demo, ported 1:1 from Theme.kt.
enum RezVectors {
    static let Gauge = RezVector(paths: ["M4 16a8 8 0 1 1 16 0", "M12 16l4-5"], strokeWidth: 1.5, filled: false)
    static let Down = RezVector(paths: ["M12 4v15M6 13l6 6 6-6"], strokeWidth: 1.5, filled: false)
    static let Up = RezVector(paths: ["M12 20V5M6 11l6-6 6 6"], strokeWidth: 1.5, filled: false)
    static let Database = RezVector(paths: ["M12 6m-7 0a7 7 0 1 0 14 0a7 7 0 1 0 -14 0", "M5 6v12c0 1.4 3.1 2.5 7 2.5s7-1.1 7-2.5V6M5 12c0 1.4 3.1 2.5 7 2.5s7-1.1 7-2.5"], strokeWidth: 1.5, filled: false)
    static let Gear = RezVector(paths: ["M12 12m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z"], strokeWidth: 1.4, filled: false)
    static let Route = RezVector(paths: ["M6 18m-2.5 0a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0", "M18 18m-2.5 0a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0", "M12 6m-2.5 0a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0", "M7.5 16l3.5-7.5M16.5 16L13 8.5M8.5 18h7"], strokeWidth: 1.5, filled: false)
    static let Device = RezVector(paths: ["M9 2h6a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z"], strokeWidth: 1.7, filled: false)
    static let Diamond = RezVector(paths: ["M12 2l10 10-10 10L2 12z"], strokeWidth: 1.5, filled: true)
    static let Pin = RezVector(paths: ["M12 22s7-6.5 7-12a7 7 0 0 0-14 0c0 5.5 7 12 7 12z", "M12 10m-2.5 0a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0"], strokeWidth: 1.7, filled: false)
    static let Globe = RezVector(paths: ["M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0", "M3 12h18M12 3c3 3.5 3 14.5 0 18M12 3c-3 3.5-3 14.5 0 18"], strokeWidth: 1.7, filled: false)
    static let Import = RezVector(paths: ["M12 4v11M7 10l5 5 5-5M5 20h14"], strokeWidth: 1.6, filled: false)
    static let Chevron = RezVector(paths: ["M9 6l6 6-6 6"], strokeWidth: 1.8, filled: false)
    static let Bars = RezVector(paths: ["M4 10v4M8 7v10M12 4v16M16 8v8M20 11v2"], strokeWidth: 1.8, filled: false)
    static let Home = RezVector(paths: ["M3 11l9-7 9 7v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z"], strokeWidth: 1.5, filled: true)
    static let Routes = RezVector(paths: ["M3 6l6-2 6 2 6-2v14l-6 2-6-2-6 2zM9 4v14M15 6v14"], strokeWidth: 1.5, filled: false)
    static let Activity = RezVector(paths: ["M5 20V12M10 20V6M15 20v-9M20 20V9"], strokeWidth: 1.5, filled: false)
    static let Settings = RezVector(paths: ["M12 12m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0", "M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1L7 17M17 7l2.1-2.1"], strokeWidth: 1.5, filled: false)
    static let File = RezVector(paths: ["M14 3H6a1 1 0 0 0-1 1v16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1V8z", "M14 3v5h5"], strokeWidth: 1.7, filled: false)
    static let Qr = RezVector(paths: ["M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4z", "M14 14h2v2h-2zM18 14h2M14 18v2M18 18h2v2"], strokeWidth: 1.6, filled: false)
    static let Link = RezVector(paths: ["M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1", "M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1"], strokeWidth: 1.7, filled: false)
    static let Plus = RezVector(paths: ["M12 5v14M5 12h14"], strokeWidth: 1.8, filled: false)
    static let Refresh = RezVector(paths: ["M20 11a8 8 0 0 0-14.9-3.5", "M4 4v4h4", "M4 13a8 8 0 0 0 14.9 3.5", "M20 20v-4h-4"], strokeWidth: 1.7, filled: false)
    static let Edit = RezVector(paths: ["M4 20h4l10-10-4-4L4 16z", "M13.5 6.5l4 4"], strokeWidth: 1.6, filled: false)
    static let Trash = RezVector(paths: ["M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"], strokeWidth: 1.6, filled: false)
    static let Close = RezVector(paths: ["M18 6L6 18M6 6l12 12"], strokeWidth: 2.0, filled: false)
    static let Check = RezVector(paths: ["M5 12l5 5 9-10"], strokeWidth: 2.2, filled: false)
    static let Shield = RezVector(paths: ["M12 3l7 3v5c0 5-3.5 8.5-7 10-3.5-1.5-7-5-7-10V6z"], strokeWidth: 1.7, filled: false)
    static let Log = RezVector(paths: ["M5 4h14v16H5z", "M8 9h8M8 13h8M8 17h5"], strokeWidth: 1.6, filled: false)
    static let Info = RezVector(paths: ["M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0", "M12 11v6M12 7.5v.5"], strokeWidth: 1.7, filled: false)
    static let Bolt = RezVector(paths: ["M13 2L4 14h7l-1 8 9-12h-7z"], strokeWidth: 1.6, filled: false)
    static let ListIcon = RezVector(paths: ["M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01"], strokeWidth: 1.8, filled: false)
}

struct RezVector {
    let paths: [String]
    let strokeWidth: CGFloat
    /// true: filled shape (Home / Diamond), false: stroked outline
    var filled: Bool = false
}

// MARK: - buttons (RezForms.kt)

/// flat text button (dialog dismiss)
struct RezTextButton: View {
    let text: String
    var enabled: Bool = true
    var onClick: () -> Void

    var body: some View {
        Button(action: onClick) {
            Text(text)
                .rez(14, .medium, enabled ? RezColors.muted2 : RezColors.muted2.opacity(0.4))
                .lineLimit(1)
                .padding(EdgeInsets(top: 12, leading: 14, bottom: 12, trailing: 14))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
    }
}

/// the big gradient call-to-action
struct RezPrimaryButton: View {
    let text: String
    var enabled: Bool = true
    var vector: RezVector? = nil
    var onClick: () -> Void

    var body: some View {
        let fg = enabled ? RezColors.buttonText : RezColors.inkAlpha(0.5)
        Button(action: onClick) {
            HStack(spacing: 8) {
                if let v = vector {
                    RezIcon(vector: v, tint: fg, size: 18)
                }
                Text(text).rez(15.5, .semibold, fg, 0.01).lineLimit(1)
            }
            .frame(maxWidth: .infinity, minHeight: 54)
            .background(
                LinearGradient(colors: enabled ? [RezColors.buttonA, RezColors.buttonB] : [RezColors.buttonAAlpha(0x33), RezColors.buttonBAlpha(0x33)],
                               startPoint: .leading, endPoint: .trailing),
                in: RoundedRectangle(cornerRadius: 16)
            )
            .clipShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
    }
}

extension RezColors {
    static func inkAlpha(_ a: CGFloat) -> Color { ink.opacity(a) }
    static func buttonAAlpha(_ a: Int) -> Color { buttonA.opacity(CGFloat(a) / 255) }
    static func buttonBAlpha(_ a: Int) -> Color { buttonB.opacity(CGFloat(a) / 255) }
}

extension CGSize {
    /// min(w, h) of a Canvas size (Compose's Size.minDimension)
    var minSide: CGFloat { min(width, height) }
}

/// 40 pt circular icon button (header gear, close buttons)
struct CircleIconButton: View {
    let vector: RezVector
    var tint: Color = RezColors.ink
    var onClick: () -> Void

    var body: some View {
        Button(action: onClick) {
            RezIcon(vector: vector, tint: tint, size: 18)
                .frame(width: 40, height: 40)
                .background(RezColors.circleButton, in: RoundedRectangle(cornerRadius: 20))
                .overlay(Circle().stroke(RezColors.line, lineWidth: 1))
                .clipShape(Circle())
        }
        .buttonStyle(.plain)
    }
}
