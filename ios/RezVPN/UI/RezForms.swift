/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import SwiftUI

// MARK: - form icons (RezFormIcons.kt) — paths exactly as Android

enum RezFormVectors {
    static let eye = RezVector(paths: ["M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"], strokeWidth: 1.6)
    static let eyeOff = RezVector(paths: ["M3 3l18 18", "M10.6 6.1A10 10 0 0 1 12 6c6.4 0 10 6 10 6a17 17 0 0 1-3.2 3.8", "M6.6 6.6C3.9 8.3 2 12 2 12s3.6 6 10 6c1.7 0 3.2-.4 4.5-1", "M9.9 9.9a3 3 0 0 0 4.2 4.2"], strokeWidth: 1.6)
    static let lock = RezVector(paths: ["M6 11h12v9H6z", "M8.5 11V8a3.5 3.5 0 0 1 7 0v3"], strokeWidth: 1.6)
    static let user = RezVector(paths: ["M8 8a4 4 0 1 0 8 0a4 4 0 1 0 -8 0", "M4 21c0-4 3.6-6.5 8-6.5s8 2.5 8 6.5"], strokeWidth: 1.6)
    static let server = RezVector(paths: ["M4 4h16v6H4zM4 14h16v6H4z", "M8 7h.01M8 17h.01"], strokeWidth: 1.7)
    static let warn = RezVector(paths: ["M12 3l10 18H2z", "M12 10v5M12 18h.01"], strokeWidth: 1.7)
    static let cert = RezVector(paths: ["M4 4h16v12H4z", "M8 8h8M8 11h5", "M15 16l-1 5 3-1.5 3 1.5-1-5"], strokeWidth: 1.6)
    static let formCheck = RezVector(paths: ["M5 12.5l4.5 4.5L19 7.5"], strokeWidth: 2)
}

// MARK: - glass card (RezForms.kt GlassCard)

struct GlassCard<Content: View>: View {
    var radius: CGFloat = 20
    var borderColor: Color = RezColors.line
    @ViewBuilder var content: () -> Content

    var body: some View {
        content()
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                LinearGradient(colors: [RezColors.argb(0xB3, 0x0C, 0x21, 0x40), RezColors.argb(0x99, 0x07, 0x15, 0x28)],
                               startPoint: .top, endPoint: .bottom),
                in: RoundedRectangle(cornerRadius: radius)
            )
            .overlay(RoundedRectangle(cornerRadius: radius).stroke(borderColor, lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: radius))
    }
}

// MARK: - field label + info row

struct FieldLabel: View {
    let text: String

    var body: some View {
        Text(text.uppercased())
            .rez(10, .medium, RezColors.muted, 0.12)
    }
}

struct InfoRow: View {
    let vector: RezVector
    let label: String
    let value: String
    var valueColor: Color = RezColors.ink
    var trailing: AnyView? = nil

    var body: some View {
        HStack(spacing: 12) {
            ZStack {
                RoundedRectangle(cornerRadius: 10)
                    .fill(RezColors.argb(0x26, 0x00, 0xD9, 0xFF))
                RoundedRectangle(cornerRadius: 10)
                    .strokeBorder(RezColors.argb(0x33, 0x00, 0xD9, 0xFF), lineWidth: 1)
                RezIcon(vector: vector, tint: RezColors.cyan, size: 17)
            }
            .frame(width: 34, height: 34)
            VStack(alignment: .leading, spacing: 0) {
                FieldLabel(text: label)
                Spacer().frame(height: 3)
                Text(value).rez(14.5, .medium, valueColor).lineLimit(2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            trailing
        }
        .padding(.vertical, 8)
    }
}

// MARK: - notice (RezForms.kt RezNotice)

struct RezNotice: View {
    let text: String
    var error: Bool = false

    var body: some View {
        let c = error ? RezColors.error : RezColors.argb(0xFF, 0xFF, 0xB6, 0x48)
        HStack(alignment: .top, spacing: 10) {
            RezIcon(vector: RezFormVectors.warn, tint: c, size: 17)
            Text(text).rez(12.5, .regular, c.opacity(0.95))
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(c.opacity(0.10), in: RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(c.opacity(0.35), lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }
}

// MARK: - spinner (RezForms.kt RezSpinner)

struct RezSpinner: View {
    var size: CGFloat = 28

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0)) { context in
            let angle: Double = (context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.0)) * 360
            Canvas { (ctx: inout GraphicsContext, canvasSize: CGSize) in
                let r: CGFloat = canvasSize.minSide
                ctx.translateBy(x: r / 2, y: r / 2)
                ctx.rotate(by: .degrees(angle))
                ctx.translateBy(x: -r / 2, y: -r / 2)
                var path = Path()
                path.addArc(center: CGPoint(x: r / 2, y: r / 2), radius: r * 0.45,
                            startAngle: .degrees(0), endAngle: .degrees(300), clockwise: false)
                ctx.stroke(path, with: GraphicsContext.Shading.conicGradient(
                    Gradient(colors: [Color.clear, RezColors.cyan]),
                    center: CGPoint(x: r / 2, y: r / 2), angle: Angle.zero
                ), style: StrokeStyle(lineWidth: r * 0.1, lineCap: .round))
            }
            .frame(width: size, height: size)
        }
    }
}

// MARK: - secondary button (RezForms.kt RezSecondaryButton)

struct RezSecondaryButton: View {
    let text: String
    var enabled: Bool = true
    var vector: RezVector? = nil
    var onClick: () -> Void

    var body: some View {
        let fg = RezColors.cyan.opacity(enabled ? 1 : 0.35)
        Button(action: onClick) {
            HStack(spacing: 8) {
                if let v = vector {
                    RezIcon(vector: v, tint: fg, size: 16)
                }
                Text(text).rez(14, .medium, fg).lineLimit(1)
            }
            .frame(maxWidth: .infinity, minHeight: 48)
            .background(RezColors.argb(0x14, 0x00, 0xD9, 0xFF), in: RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(RezColors.cyanAlpha(enabled ? 0.45 : 0.15), lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
    }
}

// MARK: - text field (RezForms.kt RezTextField)

struct RezTextField: View {
    var value: Binding<String>
    let label: String
    var placeholder: String = ""
    var vector: RezVector? = nil
    var password: Bool = false
    var locked: Bool = false
    var error: String? = nil
    var helper: String? = nil
    var keyboard: UIKeyboardType = .default

    @State private var visible = false
    @FocusState private var focused: Bool

    var body: some View {
        let borderColor = error != nil ? RezColors.error.opacity(0.8)
            : focused ? RezColors.cyanAlpha(0.85) : RezColors.line
        VStack(alignment: .leading, spacing: 0) {
            FieldLabel(text: label).padding(EdgeInsets(top: 0, leading: 2, bottom: 6, trailing: 0))
            HStack(spacing: 0) {
                if let v = vector {
                    RezIcon(vector: v, tint: focused ? RezColors.cyan : RezColors.muted2, size: 18)
                    Spacer().frame(width: 10)
                }
                Group {
                    if password && !visible {
                        SecureField(placeholder, text: value)
                            .textContentType(.password)
                    } else {
                        TextField(placeholder, text: value)
                            .textContentType(password ? .password : nil)
                            .autocorrectionDisabled()
                            .textInputAutocapitalization(.never)
                    }
                }
                .keyboardType(keyboard)
                .disabled(locked)
                .focused($focused)
                .rez(15, .regular, locked ? RezColors.muted2 : RezColors.ink)
                if locked {
                    RezIcon(vector: RezFormVectors.lock, tint: RezColors.secondary, size: 16)
                        .padding(.trailing, 10)
                } else if password {
                    Button(action: { visible.toggle() }) {
                        RezIcon(vector: visible ? RezFormVectors.eyeOff : RezFormVectors.eye, tint: RezColors.cyan, size: 19)
                            .frame(width: 40, height: 40)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(visible ? "Hide password" : "Show password")
                }
            }
            .padding(EdgeInsets(top: 0, leading: 14, bottom: 0, trailing: 6))
            .frame(height: 52)
            .background((locked ? RezColors.argb(0x33, 0x06, 0x14, 0x26) : RezColors.argb(0x80, 0x06, 0x14, 0x26)), in: RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(borderColor, lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 14))
            let below = error ?? helper
            if let below = below {
                Text(below)
                    .rez(11.5, .regular, error != nil ? RezColors.error : RezColors.muted)
                    .padding(EdgeInsets(top: 6, leading: 4, bottom: 0, trailing: 0))
            }
        }
    }
}

// MARK: - form top bar (RezForms.kt FormTopBar)

struct FormTopBar: View {
    let title: String
    let onClose: () -> Void

    var body: some View {
        ZStack {
            HStack {
                CircleIconButton(vector: RezVectors.Close, onClick: onClose)
                Spacer()
            }
            Text(title).rez(16, .medium, RezColors.ink).lineLimit(1)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }
}
