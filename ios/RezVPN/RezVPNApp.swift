/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import SwiftUI
import CoreText
import UIKit

/// debug preview of the connected globe (RezActivity.previewConnected):
/// "-RezPreviewConnected YES" renders the globe in its connected look
private var previewConnected: Bool {
    CommandLine.arguments.contains("-RezPreviewConnected") && !CommandLine.arguments.contains("NO")
}

@main
struct RezVPNApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var vpn = VpnManager.shared

    init() {
        RezFonts.register()
        // -RezDemoState disconnected|connected: fake home screen for CI
        // screenshots (no real VPN), DEBUG and Release alike
        VpnManager.shared.applyDemoStateIfRequested()
    }

    var body: some Scene {
        WindowGroup {
            RezApp()
                .environmentObject(vpn)
                .preferredColorScheme(.dark)
                .onChange(of: scenePhase) { _ in
                    // Lifecycle ON_START / ON_STOP (RezActivity): only measure
                    // latency while the UI is visible
                    VpnManager.shared.setUiVisible(scenePhase == .active)
                    if scenePhase == .active { VpnManager.shared.reloadProfiles() }
                }
                // Import from Files / Telegram / Safari: a .sswan document
                // opened with REZ VPN (startImport of RezActivity.kt)
                .onOpenURL { url in RezAppSink.open(url: url) }
        }
    }
}

// MARK: - root (RezApp of RezActivity.kt)

/// Global entry points for .onOpenURL (the App struct has no access to the
/// view state); RezApp installs its handlers on appear.
enum RezAppSink {
    static var openURL: ((URL) -> Void)?
    static func open(url: URL) { openURL?(url) }
}

struct RezApp: View {
    @EnvironmentObject var vpn: VpnManager
    @State private var tab: RezTab = .home
    @State private var slot: CGRect = .zero
    @State private var showImport = false
    @State private var showLink = false
    @State private var openImport: ImportScreen.Source?
    @State private var openPicker = false
    @State private var showManual = false
    @State private var showScanner = false
    @State private var showLicenses = false
    @State private var toast: String? = nil
    /// VpnRepository.lowPowerAnimation (REZ_UI prefs, KEY_LOW_POWER)
    @State private var lowPower = VpnManager.shared.uiPrefs.bool("KEY_LOW_POWER", default: false)

    var body: some View {
        ZStack {
            // layer 1-15: the globe (Metal), kept alive across tabs so it never
            // restarts; only the home tab keeps it visible behind the UI
            let loc = vpn.state.profile?.location
            GlobeLayer(
                mode: globeMode,
                serverLat: loc?.lat ?? Double.nan,
                serverLon: loc?.lon ?? Double.nan,
                slot: slot,
                active: tab == .home,
                lowPower: lowPower
            )
            .ignoresSafeArea()

            VStack(spacing: 0) {
                Group {
                    if tab == .home {
                        HomeScreen(tab: $tab,
                                   onGlobeSlot: { slot = $0 },
                                   onOpenSettings: { tab = .settings },
                                   onImport: { showImport = true })
                    } else {
                        tabContent
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            .background(RezColors.background)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                BottomNav(tab: $tab)
            }
            // statusBarsPadding() of the Android Column: the home indicator
            // area is left to the system (safe area), keyboard never shrinks it
            .ignoresSafeArea(.keyboard, edges: .bottom)

            // import sheet dim + sheet (AnimatedVisibility fadeIn / slideInVertically)
            if showImport {
                Color(red: 0, green: 0x04 / 255, blue: 0x10 / 255).opacity(0x9 / 15.0)
                    .ignoresSafeArea()
                    .onTapGesture { showImport = false }
                    .transition(.opacity)
            }
        }
        .overlay(alignment: .bottom) {
            if showImport {
                ImportSheet(actions: importActions(closingSheet: true))
                    .transition(.move(edge: .bottom))
            }
        }
        .overlay {
            // full screens (Android activities): import, manual profile, QR
            // scanner, licenses, and the subscription link dialog
            ZStack {
                if let src = openImport {
                    ImportScreen(source: src, onClose: { openImport = nil })
                        .background(RezColors.background.ignoresSafeArea())
                        .transition(.move(edge: .bottom))
                } else if showManual {
                    ManualProfileScreen(onClose: { showManual = false })
                        .background(RezColors.background.ignoresSafeArea())
                        .transition(.move(edge: .bottom))
                } else if showScanner {
                    QrScanner { text in
                        showScanner = false
                        handleQr(text.trimmingCharacters(in: .whitespacesAndNewlines))
                    } onError: { msg in
                        showScanner = false
                        toast = msg
                    }
                    .ignoresSafeArea()
                    .transition(.opacity)
                } else if showLicenses {
                    LicensesScreen(onClose: { showLicenses = false })
                        .background(RezColors.background.ignoresSafeArea())
                        .transition(.move(edge: .trailing))
                }
            }
            .animation(.easeInOut(duration: 0.2), value: openImport)
            .animation(.easeInOut(duration: 0.2), value: showManual)
            .animation(.easeInOut(duration: 0.2), value: showScanner)
            .animation(.easeInOut(duration: 0.2), value: showLicenses)
        }
        .overlay {
            if showLink {
                LinkDialog(onDismiss: { showLink = false }) { msg in
                    // certificate subscriptions open the interactive import
                    if msg.hasPrefix("PROFILE_LINK::") {
                        showLink = false
                        startImport(link: String(msg.dropFirst("PROFILE_LINK::".count)))
                    } else {
                        showLink = false
                        tab = .routes
                        toast = msg
                    }
                }
                .padding(.horizontal, 24)
                .transition(.opacity)
            }
        }
        .overlay(alignment: .bottom) {
            if let msg = toast {
                RezToast(text: msg) { if toast == msg { toast = nil } }
                    .padding(.bottom, 96)
                    .transition(.opacity)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: showLink)
        .animation(.easeInOut(duration: 0.2), value: toast)
        .animation(.easeInOut(duration: 0.2), value: showImport)
        // "Open .sswan file" (ActivityResultContracts.OpenDocument)
        .sheet(isPresented: $openPicker) {
            SswanFilePicker { text, name in
                openImport = .text(text, name: name)
            } onError: { msg in
                toast = msg
            }
        }
        .onAppear {
            // .onOpenURL (App) -> view state
            RezAppSink.openURL = { url in handleIncoming(url) }
            // LogActivity of the strongSwan library: iOS does not expose the
            // system IKEv2 log to apps, so there is nothing to show
            LogViewerBridge.openHandler = { toast = "iOS does not expose the system VPN log" }
        }
        // Lifecycle.ON_START / ON_STOP
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willResignActiveNotification)) { _ in
            VpnManager.shared.setUiVisible(false)
        }
    }

    // MARK: tabs

    @ViewBuilder
    private var tabContent: some View {
        switch tab {
        case .routes:
            RoutesScreen(actions: importActions(closingSheet: false))
        case .activity:
            ActivityScreen()
        case .settings:
            SettingsScreen(lowPower: Binding(
                get: { lowPower },
                set: { v in
                    lowPower = v
                    VpnManager.shared.uiPrefs.setBool("KEY_LOW_POWER", v)
                }
            ), onOpenLicenses: { showLicenses = true })
        case .home:
            EmptyView()
        }
    }

    private func importActions(closingSheet: Bool) -> ImportActions {
        ImportActions(
            openFile: { if closingSheet { showImport = false }; openPicker = true },
            scanQr: { if closingSheet { showImport = false }; showScanner = true },
            enterLink: { if closingSheet { showImport = false }; showLink = true },
            addManual: { if closingSheet { showImport = false }; showManual = true }
        )
    }

    /// ConnState -> GlobeMode mapping of RezApp()
    private var globeMode: GlobeMode {
        if previewConnected { return .connected }
        switch vpn.state.conn {
        case .connecting: return .connecting
        case .connected: return .connected
        case .disconnecting: return .disconnecting
        case .error: return .error
        default: return .idle
        }
    }

    // MARK: incoming profiles

    /// ACTION_VIEW / onNewIntent with a .sswan document or an http(s) link
    /// (VpnProfileImportActivity of strongSwan)
    private func handleIncoming(_ url: URL) {
        if url.isFileURL {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            if let text = try? String(contentsOf: url, encoding: .utf8) {
                openImport = .text(text, name: url.deletingPathExtension().lastPathComponent)
            } else {
                toast = "The file could not be read. Import a .sswan profile file."
            }
        } else if url.scheme == "https" || url.scheme == "http" {
            startImport(link: url.absoluteString)
        } else {
            toast = "This file is not a VPN profile"
        }
    }

    /// QR content: a link to a profile, or the .sswan JSON itself (handleQr)
    private func handleQr(_ text: String) {
        if text.hasPrefix("{") {
            openImport = .text(text, name: nil)
        } else if let u = URL(string: text), u.scheme == "https" || u.scheme == "http" {
            startImport(link: text)
        } else {
            toast = "This QR code is not a VPN profile"
        }
    }

    /// a profile link is resolved by SubscriptionLink: a direct .sswan URL is
    /// fetched and imported, an HTML page is searched for the .sswan link
    /// (Subscriptions.Result.NeedsImportScreen of the Kotlin app)
    private func startImport(link: String) {
        toast = nil
        DispatchQueue.global(qos: .userInitiated).async {
            let result: Result<SubscriptionLink.Loaded, Error>
            do { result = .success(try SubscriptionLink.load(link)) }
            catch { result = .failure(error) }
            DispatchQueue.main.async {
                switch result {
                case .success(let r): openImport = .text(r.profile, name: nil)
                case .failure(let error):
                    toast = (error as? SubscriptionError)?.message ?? "Could not load the profile"
                }
            }
        }
    }
}

// MARK: - import sheet (ImportSheet of RezActivity.kt)

struct ImportSheet: View {
    let actions: ImportActions

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Capsule()
                .fill(Color.white.opacity(0x40 / 255.0))
                .frame(width: 40, height: 4)
                .frame(maxWidth: .infinity)
                .padding(.top, 12)
            Text("Import VPN profile").rez(17, .medium, RezColors.ink)
                .padding(.leading, 20).padding(.top, 16)
            Text("Profiles come from your VPN provider as a .sswan file, QR code or link.")
                .rez(11.5, .regular, RezColors.muted)
                .padding(.leading, 20).padding(.trailing, 20).padding(.top, 4).padding(.bottom, 8)
            ActionRow(vector: RezVectors.File, title: "Open .sswan file", onClick: actions.openFile, trailing: { EmptyView() })
            ActionRow(vector: RezVectors.Qr, title: "Scan QR code", onClick: actions.scanQr, trailing: { EmptyView() })
            ActionRow(vector: RezVectors.Link, title: "Subscription link", onClick: actions.enterLink, trailing: { EmptyView() })
            ActionRow(vector: RezVectors.Plus, title: "Add manually", onClick: actions.addManual, trailing: { EmptyView() })
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.bottom, 16)
        .background(
            LinearGradient(colors: [Color(red: 0x0B / 255, green: 0x1E / 255, blue: 0x38 / 255),
                                    Color(red: 0x06 / 255, green: 0x14 / 255, blue: 0x26 / 255)],
                           startPoint: .top, endPoint: .bottom)
        )
        .clipShape(TopRoundedShape(radius: 26))
        .overlay(
            TopRoundedShape(radius: 26)
                .stroke(Color(red: 0x50 / 255, green: 0xAA / 255, blue: 0xFF / 255).opacity(0x40 / 255.0), lineWidth: 1)
                .allowsHitTesting(false)
        )
    }
}

/// RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp) — iOS 16.0 compatible
/// (UnevenRoundedRectangle needs 16.4)
struct TopRoundedShape: Shape {
    var radius: CGFloat

    func path(in rect: CGRect) -> Path {
        var p = Path()
        let r = min(radius, min(rect.width, rect.height) / 2)
        p.move(to: CGPoint(x: rect.minX, y: rect.maxY))
        p.addLine(to: CGPoint(x: rect.minX, y: rect.minY + r))
        p.addQuadCurve(to: CGPoint(x: rect.minX + r, y: rect.minY), control: CGPoint(x: rect.minX, y: rect.minY))
        p.addLine(to: CGPoint(x: rect.maxX - r, y: rect.minY))
        p.addQuadCurve(to: CGPoint(x: rect.maxX, y: rect.minY + r), control: CGPoint(x: rect.maxX, y: rect.minY))
        p.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        p.closeSubpath()
        return p
    }
}

// MARK: - toast (Toast.makeText of the Kotlin app)

struct RezToast: View {
    let text: String
    var onDone: () -> Void

    var body: some View {
        Text(text)
            .rez(12.5, .regular, RezColors.ink)
            .lineLimit(2)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 16).padding(.vertical, 10)
            .background(Capsule().fill(Color(red: 0x03 / 255, green: 0x0A / 255, blue: 0x16 / 255).opacity(0.92)))
            .overlay(Capsule().stroke(RezColors.line, lineWidth: 1))
            .onAppear {
                DispatchQueue.main.asyncAfter(deadline: .now() + 3.5) { onDone() }
            }
            .transition(.opacity)
    }
}


/// Registers the bundled Inter Tight faces (Android res/font) at launch, in
/// addition to UIAppFonts, so the custom font is always available.
enum RezFonts {
    static func register() {
        let urls = (Bundle.main.urls(forResourcesWithExtension: "ttf", subdirectory: nil) ?? [])
            + (Bundle.main.urls(forResourcesWithExtension: "ttf", subdirectory: "Fonts") ?? [])
        for u in urls {
            var err: Unmanaged<CFError>?
            CTFontManagerRegisterFontsForURL(u as CFURL, .process, &err)
        }
        let names = UIFont.fontNames(forFamilyName: "Inter Tight")
        NSLog("REZDBG fonts: files=\(urls.map { $0.lastPathComponent }) faces=\(names)")
    }
}
