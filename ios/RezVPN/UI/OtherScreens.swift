/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import SwiftUI

/// Routes: subscriptions and profiles of this device (OtherScreens.kt
/// RoutesScreen).  The ImportActions callbacks are provided by the host.
struct RoutesScreen: View {
    @EnvironmentObject var vpn: VpnManager
    var actions: ImportActions

    @State private var subs: [SubscriptionEntry] = []
    @State private var busy: Set<String> = []
    @State private var confirmDelete: ProfileInfo? = nil
    @State private var confirmDeleteSub: SubscriptionEntry? = nil
    @State private var toast: String? = nil
    @State private var changeTick = 0

    var body: some View {
        let state = vpn.state
        let owned = Set(subs.flatMap { $0.profileIds })
        let byUuid = Dictionary(uniqueKeysWithValues: state.profiles.map { ($0.uuid, $0) })
        let standalone = state.profiles.filter { !owned.contains($0.uuid) }

        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ScreenTitle(title: "Routes", subtitle: "VPN profiles on this device. The selected profile is used on Home.")
                if state.profiles.isEmpty && subs.isEmpty {
                    Text("No profiles yet. Add a subscription link, import a .sswan profile from your provider or add one manually.")
                        .rez(12.5, .regular, RezColors.muted)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 8)
                }
                if !subs.isEmpty {
                    HStack(spacing: 0) {
                        SectionLabel(text: "Subscriptions").frame(maxWidth: .infinity, alignment: .leading)
                        SmallButton(text: busy.isEmpty ? "Update all" : "Updating\u{2026}",
                                    vector: RezVectors.Refresh,
                                    enabled: busy.isEmpty) {
                            updateAll()
                        }
                        .padding(.trailing, 16)
                    }
                    ForEach(subs, id: \.uuid) { sub in
                        SubscriptionHeader(sub: sub,
                                           busy: busy.contains(sub.uuid),
                                           count: sub.profileIds.filter { byUuid[$0] != nil }.count,
                                           onUpdate: { runUpdate(sub) },
                                           onDelete: { confirmDeleteSub = sub })
                            .padding(.horizontal, 16)
                            .padding(.vertical, 5)
                    }
                    if !standalone.isEmpty {
                        SectionLabel(text: "Profiles")
                    }
                }
                ForEach(standalone, id: \.uuid) { p in
                    ProfileRow(p: p, state: state)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 5)
                }
                SectionLabel(text: "Add profile")
                ActionRow(vector: RezVectors.Link, title: "Subscription link",
                          subtitle: "Add a link; its profiles are listed here and can be updated",
                          onClick: actions.enterLink)
                ActionRow(vector: RezVectors.File, title: "Import .sswan file",
                          subtitle: "Open a profile file from your device",
                          onClick: actions.openFile)
                ActionRow(vector: RezVectors.Qr, title: "Scan QR code",
                          subtitle: "QR code containing a profile or its link",
                          onClick: actions.scanQr)
                ActionRow(vector: RezVectors.Plus, title: "Add manually",
                          subtitle: "Enter the server and credentials yourself",
                          onClick: actions.addManual)
                Spacer().frame(height: 16)
            }
        }
        .id(changeTick)
        .background(RezColors.background)
        .onAppear {
            installBridges()
            reload()
        }
        .onReceive(NotificationCenter.default.publisher(for: .rezProfilesChanged)) { _ in
            reload()
        }
        // dialogs
        .background(dialogs(state: state, owned: owned))
    }

    /// ProfileRow actions (OtherScreens.kt): select / connect-toggle / delete.
    /// Edit opens VpnProfileDetailActivity on Android; iOS has no editor, the
    /// profile is removed and re-imported instead.
    private func installBridges() {
        RoutesScreenBridge.selectHandler = { vpn.select($0) }
        RoutesScreenBridge.toggleHandler = { uuid in
            let selected = vpn.state.profile?.uuid == uuid
            let activeHere = selected && (vpn.state.conn == .connected || vpn.state.conn == .connecting)
            vpn.select(uuid)
            if activeHere { vpn.disconnect() } else { vpn.connect(uuid) }
        }
        RoutesScreenBridge.deleteHandler = { uuid in
            if let p = vpn.state.profiles.first(where: { $0.uuid == uuid }) { confirmDelete = p }
        }
        RoutesScreenBridge.editHandler = { _ in
            toast = "Editing is not available on iOS; delete and re-import the profile"
        }
    }

    // MARK: state

    private func reload() {
        subs = ProfileStore.shared.subscriptions
        busy = Subscriptions.busy
        vpn.reloadProfiles()
    }

    private func runUpdate(_ sub: SubscriptionEntry) {
        busy.insert(sub.uuid)
        DispatchQueue.global(qos: .userInitiated).async {
            let result = Subscriptions.update(id: sub.uuid)
            DispatchQueue.main.async {
                busy.remove(sub.uuid)
                reload()
                switch result {
                case .ok(_, let added, let updated, let removed, let skipped):
                    toast = updateSummary(name: resultSubName(result), added: added, updated: updated, removed: removed, skipped: skipped)
                case .failed(let message):
                    toast = message
                case .needsImportScreen:
                    toast = "These profiles need a user certificate; import the .sswan file instead"
                }
            }
        }
    }

    private func resultSubName(_ r: Subscriptions.Result) -> String {
        if case .ok(let s, _, _, _, _) = r { return s.name }
        return "Subscription"
    }

    private func updateAll() {
        for s in subs { busy.insert(s.uuid) }
        DispatchQueue.global(qos: .userInitiated).async {
            let failed = Subscriptions.updateAll()
            DispatchQueue.main.async {
                busy.removeAll()
                reload()
                if failed.isEmpty {
                    toast = "All subscriptions updated"
                } else {
                    let subNames = ProfileStore.shared.subscriptions
                    let first = failed[0].1
                    toast = "\(failed.count) of \(subNames.count) failed: \(first)"
                }
            }
        }
    }

    @ViewBuilder
    private func dialogs(state: VpnUiState, owned: Set<String>) -> some View {
        ZStack {
            if let p = confirmDelete {
                RezDialog(title: "Delete profile?",
                          confirmText: "Delete",
                          onDismiss: { confirmDelete = nil },
                          onConfirm: {
                              vpn.deleteProfile(uuid: p.uuid)
                              confirmDelete = nil
                          }) {
                    let note = owned.contains(p.uuid) ? " It comes back with the next update of its subscription." : ""
                    Text("\"\(p.name)\" will be removed from this device.\(note)")
                        .rez(13.5, .regular, RezColors.muted2)
                }
            }
            if let sub = confirmDeleteSub {
                RezDialog(title: "Delete subscription?",
                          confirmText: "Delete",
                          onDismiss: { confirmDeleteSub = nil },
                          onConfirm: {
                              defer { confirmDeleteSub = nil }
                              let active = vpn.activeUuid
                              DispatchQueue.global(qos: .userInitiated).async {
                                  Subscriptions.remove(id: sub.uuid, activeUuid: active)
                                  DispatchQueue.main.async { reload() }
                              }
                          }) {
                    Text("\"\(sub.name)\" and its \(sub.profileIds.count) profile(s) will be removed from this device.")
                        .rez(13.5, .regular, RezColors.muted2)
                }
            }
            if let msg = toast {
                // lightweight toast
                VStack {
                    Spacer()
                    Text(msg)
                        .rez(12.5, .medium, RezColors.ink)
                        .multilineTextAlignment(.center)
                        .padding(EdgeInsets(top: 10, leading: 16, bottom: 10, trailing: 16))
                        .background(RezColors.surface3, in: RoundedRectangle(cornerRadius: 12))
                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(RezColors.line, lineWidth: 1))
                        .padding(.bottom, 24)
                }
                .transition(.opacity)
                .onAppear {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 2.5) {
                        withAnimation { if toast == msg { toast = nil } }
                    }
                }
                .id(msg)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: toast)
    }

    private func updateSummary(name: String, added: Int, updated: Int, removed: Int, skipped: Int) -> String {
        var parts: [String] = []
        if added > 0 { parts.append("\(added) added") }
        if updated > 0 { parts.append("\(updated) updated") }
        if removed > 0 { parts.append("\(removed) removed") }
        if skipped > 0 { parts.append("\(skipped) skipped") }
        return name + ": " + (parts.isEmpty ? "up to date" : parts.joined(separator: ", "))
    }
}

// MARK: - subscription header (SubscriptionHeader.kt)

private struct SubscriptionHeader: View {
    let sub: SubscriptionEntry
    let busy: Bool
    let count: Int
    let onUpdate: () -> Void
    let onDelete: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 12) {
                RezIcon(vector: RezVectors.Link, tint: RezColors.cyan, size: 20)
                VStack(alignment: .leading, spacing: 0) {
                    Text(sub.name).rez(14.5, .medium, RezColors.ink).lineLimit(1)
                    Text(sub.url).rez(10.5, .regular, RezColors.muted).lineLimit(1).padding(.top, 2)
                    Text("\(count) profile\(count == 1 ? "" : "s") \u{2022} Updated \(sub.updatedDisplay)")
                        .rez(10.5, .regular, RezColors.cyan).lineLimit(1).padding(.top, 3)
                    if let err = sub.lastError {
                        Text("Last update failed: \(err)").rez(10.5, .regular, RezColors.error).lineLimit(2).padding(.top, 3)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            HStack(spacing: 8) {
                Spacer()
                SmallButton(text: "Delete", vector: RezVectors.Trash, enabled: !busy, onClick: onDelete)
                SmallButton(text: busy ? "Updating\u{2026}" : "Update", vector: RezVectors.Refresh, primary: true, enabled: !busy, onClick: onUpdate)
            }
            .padding(.top, 10)
        }
        .padding(14)
        .background(RezColors.card2, in: RoundedRectangle(cornerRadius: 16))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(RezColors.cyanAlpha(0.35), lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 16))
    }
}

// MARK: - profile row (ProfileRow.kt)

private struct ProfileRow: View {
    let p: ProfileInfo
    let state: VpnUiState

    var body: some View {
        let selected = state.profile?.uuid == p.uuid
        let active = selected && (state.conn == .connected || state.conn == .connecting)
        let border = selected ? RezColors.tealAlpha(0.65) : RezColors.line
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 12) {
                ZStack {
                    Circle().stroke(selected ? RezColors.teal : RezColors.muted, lineWidth: 1.5)
                    if selected {
                        Circle().fill(RezColors.teal).frame(width: 9, height: 9)
                    }
                }
                .frame(width: 18, height: 18)
                VStack(alignment: .leading, spacing: 0) {
                    Text(p.name).rez(14.5, .medium, RezColors.ink).lineLimit(1)
                    let whereText = p.location.map { "\($0.city)\($0.country.map { ", \($0)" } ?? "") \u{2022} " } ?? ""
                    Text("\(whereText)\(p.gateway)").rez(11.5, .regular, RezColors.cyan).lineLimit(1).padding(.top, 3)
                    Text("\(p.typeLabel) \u{2022} \(p.managed ? "Managed" : (p.imported ? "Imported" : "Manual"))")
                        .rez(10.5, .regular, RezColors.muted).lineLimit(1).padding(.top, 2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            HStack(spacing: 8) {
                Spacer()
                if !p.managed {
                    SmallButton(text: "Edit", vector: RezVectors.Edit, onClick: { RoutesScreenBridge.editProfile(uuid: p.uuid) })
                    SmallButton(text: "Delete", vector: RezVectors.Trash, enabled: !active, onClick: { RoutesScreenBridge.deleteProfile(uuid: p.uuid) })
                }
                SmallButton(text: active ? "Disconnect" : "Connect", vector: RezVectors.Bolt, primary: true,
                            enabled: active || state.conn == .disconnected || state.conn == .noProfile) {
                    RoutesScreenBridge.selectAndToggle(uuid: p.uuid)
                }
            }
            .padding(.top, 10)
        }
        .padding(14)
        .background(selected ? RezColors.tealAlpha(0.08) : RezColors.card, in: RoundedRectangle(cornerRadius: 16))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(border, lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .onTapGesture { RoutesScreenBridge.select(uuid: p.uuid) }
        .contentShape(Rectangle())
    }
}

/// indirection so ProfileRow can act without passing every callback down
enum RoutesScreenBridge {
    static var editHandler: ((String) -> Void)?
    static var deleteHandler: ((String) -> Void)?
    static var selectHandler: ((String) -> Void)?
    static var toggleHandler: ((String) -> Void)?

    static func editProfile(uuid: String) { editHandler?(uuid) }
    static func deleteProfile(uuid: String) { deleteHandler?(uuid) }
    static func select(uuid: String) { selectHandler?(uuid) }
    static func selectAndToggle(uuid: String) { toggleHandler?(uuid) }
}

// MARK: - Activity (OtherScreens.kt ActivityScreen)

struct ActivityScreen: View {
    @EnvironmentObject var vpn: VpnManager
    @State private var now: Double = ProcessInfo.processInfo.systemUptime * 1000
    private let clock = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    var body: some View {
        let state = vpn.state
        let connected = state.conn == .connected
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ScreenTitle(title: "Activity", subtitle: "Traffic of the current connection and recent sessions on this device.")
                RezCard(radius: 16) {
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: 8) {
                            RezIcon(vector: RezVectors.Bars, tint: RezColors.teal, size: 18)
                            Text("Current session").rez(13, .medium, RezColors.ink)
                            Spacer()
                            Text(connected && state.connectedSince > 0
                                 ? RezFormat.duration(Int64(now - state.connectedSince))
                                 : statusTexts(state).title.lowercased().prefix(1).uppercased() + statusTexts(state).title.dropFirst())
                                .rez(12, .regular, connected ? RezColors.teal : RezColors.muted)
                        }
                        TrafficGraph(live: connected)
                            .frame(height: 120)
                            .padding(.top, 12)
                        HStack(spacing: 0) {
                            KeyValue(key: "Download", value: connected ? RezFormat.rateText(vpn.traffic.rxBps) : RezFormat.NA)
                            KeyValue(key: "Upload", value: connected ? RezFormat.rateText(vpn.traffic.txBps) : RezFormat.NA)
                            KeyValue(key: "Latency", value: connected && state.ping != nil ? "\(state.ping!) ms" : RezFormat.NA)
                        }
                        .padding(.top, 12)
                        HStack(spacing: 0) {
                            KeyValue(key: "Received", value: connected && vpn.traffic.available ? RezFormat.bytesText(vpn.traffic.rxBytes) : RezFormat.NA)
                            KeyValue(key: "Sent", value: connected && vpn.traffic.available ? RezFormat.bytesText(vpn.traffic.txBytes) : RezFormat.NA)
                            KeyValue(key: "Packets", value: connected && vpn.traffic.available ? "\(vpn.traffic.rxPackets) / \(vpn.traffic.txPackets)" : RezFormat.NA)
                        }
                        .padding(.top, 10)
                    }
                    .padding(16)
                }
                .padding(.horizontal, 16)
                SectionLabel(text: "Recent sessions")
                if vpn.sessions.isEmpty {
                    Text("No finished sessions yet.").rez(12.5, .regular, RezColors.muted).padding(.horizontal, 20)
                }
                ForEach(vpn.sessions, id: \.id) { s in
                    SessionRow(s: s).padding(.horizontal, 16).padding(.vertical, 4)
                }
                SectionLabel(text: "Diagnostics")
                ActionRow(vector: RezVectors.Log, title: "strongSwan log", subtitle: "Detailed IKEv2 log of the VPN service") {
                    // iOS: the system IKEv2 log is not exposed to apps; show the in-app log
                    LogViewerBridge.open()
                }
                Spacer().frame(height: 16)
            }
        }
        .background(RezColors.background)
        .onReceive(clock) { _ in
            if connected { now = ProcessInfo.processInfo.systemUptime * 1000 }
        }
    }
}

private struct KeyValue: View {
    let key: String
    let value: String

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(key).rez(10, .regular, RezColors.muted)
            Text(value).rez(13.5, .medium, RezColors.ink).lineLimit(1).padding(.top, 2)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct SessionRow: View {
    let s: SessionRecord

    var body: some View {
        HStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 0) {
                Text(s.profile.isEmpty ? "VPN" : s.profile).rez(13, .medium, RezColors.ink).lineLimit(1)
                Text("\(RezFormat.sessionDate(Int64(s.start))) \u{2022} \(RezFormat.duration(Int64(s.end - s.start)))\(s.endReason == "error" ? " \u{2022} ended with error" : "")")
                    .rez(10.5, .regular, RezColors.muted).lineLimit(1).padding(.top, 2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            VStack(alignment: .trailing, spacing: 0) {
                Text("\u{2193} \(RezFormat.bytesText(s.rxBytes >= 0 ? s.rxBytes : nil))").rez(11, .regular, RezColors.cyan)
                Text("\u{2191} \(RezFormat.bytesText(s.txBytes >= 0 ? s.txBytes : nil))").rez(11, .regular, RezColors.muted)
            }
        }
        .padding(EdgeInsets(top: 10, leading: 14, bottom: 10, trailing: 14))
        .background(RezColors.card, in: RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(RezColors.line, lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }
}

enum LogViewerBridge {
    static var openHandler: (() -> Void)?
    static func open() { openHandler?() }
}

// MARK: - Settings (OtherScreens.kt SettingsScreen)

struct SettingsScreen: View {
    @Binding var lowPower: Bool
    var onOpenLicenses: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ScreenTitle(title: "Settings")
                SectionLabel(text: "VPN")
                ActionRow(vector: RezVectors.Settings, title: "VPN settings",
                          subtitle: "Default profile, IPv6 transport and log options") {
                    if let url = URL(string: UIApplication.openSettingsURLString) {
                        UIApplication.shared.open(url)
                    }
                }
                ActionRow(vector: RezVectors.Shield, title: "CA certificates",
                          subtitle: "Trusted certificates used to verify servers") {
                    if let url = URL(string: UIApplication.openSettingsURLString) {
                        UIApplication.shared.open(url)
                    }
                }
                ActionRow(vector: RezVectors.ListIcon, title: "VPN configurations",
                          subtitle: "The iOS VPN configurations (REZ VPN and others)") {
                    if let url = URL(string: UIApplication.openSettingsURLString) {
                        UIApplication.shared.open(url)
                    }
                }
                ActionRow(vector: RezVectors.Log, title: "Log", subtitle: "Connection log of this app") {
                    LogViewerBridge.open()
                }
                SectionLabel(text: "Appearance")
                ActionRow(vector: RezVectors.Bolt, title: "Low power animation",
                          subtitle: "30 fps, fewer layers and smaller textures for the globe",
                          onClick: { lowPower.toggle() }) {
                    Toggle("", isOn: Binding(get: { lowPower }, set: { lowPower = $0 }))
                        .labelsHidden()
                        .tint(RezColors.teal)
                }
                SectionLabel(text: "About")
                ActionRow(vector: RezVectors.Info, title: "Open source licenses",
                          subtitle: "IKEv2 (Apple NetworkExtension), imagery credits, fonts and libraries",
                          onClick: onOpenLicenses)
                Text("REZ VPN \(RezAppInfo.version) \u{2022} IKEv2 \u{2022} iOS")
                    .rez(11, .regular, RezColors.muted)
                    .padding(.horizontal, 20)
                    .padding(.vertical, 14)
                Spacer().frame(height: 16)
            }
        }
        .background(RezColors.background)
    }
}

enum RezAppInfo {
    static var version: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0"
    }
}

// MARK: - Licenses (RezLicensesActivity.kt) — texts exactly as Android

struct LicensesScreen: View {
    var onClose: () -> Void

    private static let ENTRIES: [(String, String)] = [
        ("REZ VPN", "REZ VPN is free software released under the GNU General Public License version 2 or (at your option) any later version. Source code: https://github.com/abapqlcm/rez-vpn-android"),
        ("strongSwan", "Based on the strongSwan VPN client for Android and the strongSwan IKEv2 daemon (charon), Copyright (C) Tobias Brunner, Andreas Steffen, Martin Willi and the strongSwan contributors, secunet Security Networks AG. GNU General Public License v2 or later. REZ VPN is not affiliated with or endorsed by the strongSwan project."),
        ("OpenSSL", "This product includes cryptographic software from the OpenSSL Project (libcrypto), Apache License 2.0."),
        ("Earth imagery", "Day map: NASA Earth Observatory, Blue Marble: Next Generation with Topography and Bathymetry (Reto Stockli, NASA Earth Observatory). City lights: NASA Earth Observatory, Black Marble / Earth at Night 2016. Relief, ocean depth and water mask derived from the NASA Earth Observatory topography and bathymetry maps (Jesse Allen, NASA Earth Observatory, using data from the GEBCO_08 Grid, General Bathymetric Chart of the Oceans). NASA imagery is public domain; NASA does not endorse this app."),
        ("Server location", "When a profile has no location, the server address is looked up with public GeoIP services (ipwho.is, GeoJS, IP.SB, ipapi.co, ipinfo.io). Only the server address is sent."),
        ("AndroidX, Jetpack Compose, Material Components", "Copyright The Android Open Source Project. Apache License 2.0."),
        ("Kotlin, kotlinx.coroutines", "Copyright JetBrains s.r.o. and contributors. Apache License 2.0."),
        ("ZXing / zxing-android-embedded", "Copyright ZXing authors, JourneyApps. Apache License 2.0."),
    ]

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                CircleIconButton(vector: RezVectors.Close, onClick: onClose)
                Spacer()
                Text("Open source licenses").rez(16, .medium, RezColors.ink)
                Spacer()
                Color.clear.frame(width: 40, height: 40)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(LicensesScreen.ENTRIES.enumerated()), id: \.offset) { _, entry in
                        Text(entry.0).rez(14, .medium, RezColors.teal).padding(.top, 20)
                        Text(entry.1).rez(12, .regular, RezColors.muted2).padding(.top, 6)
                    }
                    if let ofl = LicensesScreen.interTightOFL, !ofl.isEmpty {
                        Text("Inter Tight \u{2014} SIL Open Font License 1.1").rez(14, .medium, RezColors.teal).padding(.top, 20)
                        Text(ofl).rez(10.5, .regular, RezColors.muted2).padding(.top, 6)
                    }
                    Spacer().frame(height: 24)
                }
                .padding(20)
            }
        }
        .background(RezColors.background)
    }

    /// the OFL text is bundled as InterTight-OFL.txt (optional)
    static var interTightOFL: String? {
        guard let url = Bundle.main.url(forResource: "InterTight-OFL", withExtension: "txt"),
              let text = try? String(contentsOf: url) else { return nil }
        return text
    }
}
