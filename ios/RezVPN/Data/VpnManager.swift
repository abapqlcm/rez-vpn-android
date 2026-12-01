/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation
import NetworkExtension
import Security
import Combine

/// The VPN backend (VpnRepository.kt + VpnStateService of Android, mapped to
/// NEVPNManager/NEVPNProtocolIKEv2).  Publishes VpnUiState, traffic samples,
/// the latency and the session history to the SwiftUI views.
final class VpnManager: ObservableObject {
    static let shared = VpnManager()

    @Published private(set) var state = VpnUiState()
    @Published private(set) var traffic = TrafficSnapshot.none
    @Published private(set) var sessions: [SessionRecord] = []
    let history = TrafficHistory(capacity: 120)
    /// bumped on every history change so Canvas redraws
    @Published private(set) var historyVersion = 0

    /// uuid of the profile of the current connection (for Subscriptions.remove)
    var activeUuid: String? {
        let conn = state.conn
        if conn == .connecting || conn == .connected || conn == .disconnecting {
            return state.profile?.uuid
        }
        return nil
    }

    let uiPrefs = Prefs(name: "rez_ui")
    private let keySelected = "KEY_SELECTED"

    private var manager: NEVPNManager {
        NEVPNManager.shared()
    }
    private var statusObserver: NSObjectProtocol?
    private var samplerTask: Task<Void, Never>?
    private var pingTask: Task<Void, Never>?
    private var uiVisible = false
    private var lastConn: ConnState = .noProfile
    private var sessionStartWall: Double = 0
    private var sessionProfileName: String?
    private var geoPending = Set<String>()
    /// status set while a connect() call is in flight (NEVPNStatusDidChange
    /// only fires after saveToPreferences completes)
    private var pendingConnectUuid: String?

    private init() {
        sessions = SessionHistory.load()
        reloadProfiles()
        loadAndObserve()
    }

    deinit {
        if let o = statusObserver { NotificationCenter.default.removeObserver(o) }
    }

    // MARK: - NEVPNManager setup

    private func loadAndObserve() {
        if let o = statusObserver { NotificationCenter.default.removeObserver(o) }
        statusObserver = NotificationCenter.default.addObserver(
            forName: .NEVPNStatusDidChange, object: nil, queue: .main
        ) { [weak self] _ in
            self?.update()
        }
        manager.loadFromPreferences { [weak self] error in
            guard let self = self else { return }
            if let error = error {
                NSLog("RezVPN loadFromPreferences failed: %@", error.localizedDescription)
            }
            self.update()
        }
    }

    private var status: NEVPNStatus {
        manager.connection.status
    }

    // MARK: - profiles

    /// REZ_UI prefs (selected profile + low power mode)
    func select(_ uuid: String) {
        uiPrefs.setString(keySelected, uuid)
        update()
    }

    func selectedUuid() -> String? {
        uiPrefs.string(keySelected)
    }

    func selectedProfile() -> ProfileInfo? {
        let list = state.profiles
        if list.isEmpty { return nil }
        guard let sel = selectedUuid() else { return list.first }
        return list.first { $0.uuid == sel } ?? list.first
    }

    func reloadProfiles() {
        // demo (CI screenshots): the fake profile list is the state
        if RezDemo.enabled { return }
        let store = ProfileStore.shared
        let list = store.profiles
            .map { toInfo($0) }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
        state.profiles = list
        update()
        resolveLocations(list, force: false)
    }

    private func toInfo(_ p: VpnProfile) -> ProfileInfo {
        let imported = ProfileLocations.isImported(p.uuid)
        return ProfileInfo(
            uuid: p.uuid,
            name: p.name,
            gateway: p.gateway,
            typeLabel: p.typeLabel,
            imported: imported,
            location: imported
                ? ProfileLocations.locationFor(p.uuid) ?? GeoIp.cached(host: p.gateway)
                : nil,
            managed: ProfileStore.shared.ownerOf(uuid: p.uuid) != nil
        )
    }

    /// Imported profiles without a location (e.g. the server is an IP
    /// address): look the server up with GeoIP in the background.  Retried
    /// through the tunnel once connected.
    private func resolveLocations(_ list: [ProfileInfo], force: Bool) {
        for p in list {
            if !p.imported || p.gateway.isEmpty { continue }
            if let loc = p.location, !loc.countryOnly { continue }
            if !force && !GeoIp.shouldLookup(host: p.gateway) { continue }
            if !geoPending.insert(p.gateway).inserted { continue }
            let before = p.location
            DispatchQueue.global(qos: .utility).async { [weak self] in
                let found = GeoIp.lookup(host: p.gateway, force: force)
                guard let self = self else { return }
                self.geoPending.remove(p.gateway)
                if let found = found, found != before {
                    DispatchQueue.main.async {
                        self.reloadProfiles()
                    }
                }
            }
        }
    }

    func deleteProfile(uuid: String) {
        ProfileStore.shared.deleteProfile(uuid: uuid)
        reloadProfiles()
    }

    // MARK: - connect / disconnect

    func connect(_ uuid: String) {
        let c = state.conn
        if c == .connecting || c == .connected || c == .disconnecting { return }
        guard let profile = ProfileStore.shared.profile(uuid: uuid) else { return }
        pendingConnectUuid = uuid
        manager.loadFromPreferences { [weak self] error in
            guard let self = self else { return }
            if error != nil {
                self.pendingConnectUuid = nil
                self.state.errorText = "VPN configuration could not be loaded"
                self.state.conn = .error
                return
            }
            let protocolConfiguration = NEVPNProtocolIKEv2()
            protocolConfiguration.serverAddress = profile.gateway
            protocolConfiguration.remoteIdentifier = profile.remoteId.isEmpty ? profile.gateway : profile.remoteId
            protocolConfiguration.localIdentifier = profile.localId
            protocolConfiguration.username = profile.username.isEmpty ? nil : profile.username
            // persistent Keychain reference to the password
            if let tag = profile.passwordTag, let ref = Self.passwordReference(tag: tag) {
                protocolConfiguration.passwordReference = ref
            }
            // The CA cannot be installed programmatically on iOS; the CA of
            // the panel must be trusted via the panel's mobileconfig profile.
            // Pinning by issuer CN is best effort:
            protocolConfiguration.serverCertificateIssuerCommonName = profile.caIssuerCN
            protocolConfiguration.useExtendedAuthentication = profile.usesUserPass
            // EAP (username/password via useExtendedAuthentication) unless the
            // profile uses a client certificate: IKEv2 only offers .none,
            // .certificate and .sharedSecret (no .usernamePassword member).
            protocolConfiguration.authenticationMethod = profile.usesUserPass ? .none : .certificate
            protocolConfiguration.disconnectOnSleep = false
            self.manager.protocolConfiguration = protocolConfiguration
            self.manager.isEnabled = true
            self.manager.saveToPreferences { saveError in
                guard let self = self else { return }
                if let saveError = saveError {
                    self.pendingConnectUuid = nil
                    self.state.errorText = "VPN configuration could not be saved: \(saveError.localizedDescription)"
                    self.state.conn = .error
                    return
                }
                self.manager.loadFromPreferences { reloadError in
                    if reloadError != nil {
                        self.pendingConnectUuid = nil
                        self.state.conn = .error
                        return
                    }
                    do {
                        try self.manager.connection.startVPNTunnel()
                    } catch {
                        self.pendingConnectUuid = nil
                        self.state.errorText = "The VPN tunnel could not be started: \(error.localizedDescription)"
                        self.state.conn = .error
                    }
                    self.update()
                }
            }
        }
    }

    /// resolve the persistent Keychain password reference for a tag
    static func passwordReference(tag: String) -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "com.rez.vpn.password",
            kSecAttrAccount as String: tag,
            kSecReturnPersistentRef as String: true,
        ]
        var ref: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &ref) == errSecSuccess, let r = ref else { return nil }
        return r as? Data
    }

    func disconnect() {
        manager.connection.stopVPNTunnel()
        update()
    }

    /// Toggle the connection of the profile shown on the home screen
    func toggle() {
        let s = state
        switch s.conn {
        case .connected, .connecting, .error:
            disconnect()
        case .disconnected:
            if let p = s.profile { connect(p.uuid) }
        default:
            break
        }
    }

    // MARK: - state mapping (VpnRepository.update)

    private func update() {
        // demo (CI screenshots): keep the fake state, no real VPN is involved
        if RezDemo.enabled { return }
        var conn: ConnState
        var profile: ProfileInfo?
        var errorText: String?
        var retryIn = 0

        let st = status
        let ready = st != .invalid
        switch st {
        case .connecting:
            conn = .connecting
        case .connected, .reasserting:
            conn = .connected
        case .disconnecting:
            conn = .disconnecting
        case .disconnected:
            conn = .disconnected
        case .invalid:
            conn = .disconnected
        @unknown default:
            conn = .disconnected
        }
        profile = selectedProfile()
        if conn == .disconnected && profile == nil {
            conn = .noProfile
        }
        if pendingConnectUuid != nil && conn == .disconnected {
            // startVPNTunnel accepted: show CONNECTING until the status changes
            conn = .connecting
        }
        if conn == .error {
            errorText = state.errorText
            retryIn = 0
        }

        let prev = state
        var since = prev.connectedSince
        if conn == .connected && prev.conn != .connected {
            since = ProcessInfo.processInfo.systemUptime * 1000
        } else if conn != .connected {
            since = 0
        }
        let next = VpnUiState(conn: conn, profile: profile, profiles: prev.profiles,
                              errorText: errorText, retryIn: retryIn, connectedSince: since,
                              ready: ready, ping: prev.ping)
        onTransition(from: lastConn, to: conn, profile: profile)
        lastConn = conn
        state = next
    }

    // MARK: - transitions (VpnRepository.onTransition)

    private func onTransition(from: ConnState, to: ConnState, profile: ProfileInfo?) {
        guard from != to else { return }
        let tunnel = to == .connecting || to == .connected || to == .disconnecting
        if to == .connecting && from != .connected {
            history.clear()
            historyVersion += 1
            traffic = .none
        }
        if tunnel && samplerTask == nil {
            startSampler()
        }
        if !tunnel {
            stopSampler()
        }
        if to == .connected {
            sessionStartWall = Date().timeIntervalSince1970 * 1000
            sessionProfileName = profile?.name
            // the GeoIP services may only be reachable through the tunnel
            if let p = profile, p.location == nil || p.location?.countryOnly == true {
                resolveLocations([p], force: true)
            }
        }
        if from == .connected && to != .connected {
            let counters = TrafficStats.totals()
            let record = SessionRecord(
                profile: sessionProfileName ?? "",
                start: sessionStartWall,
                end: Date().timeIntervalSince1970 * 1000,
                rxBytes: counters.available ? counters.rxBytes : -1,
                txBytes: counters.available ? counters.txBytes : -1,
                endReason: to == .error ? "error" : "disconnected"
            )
            sessions = SessionHistory.append(record)
        }
        updatePingJob(to)
    }

    // MARK: - traffic sampler (VpnRepository.startSampler)

    private func startSampler() {
        samplerTask = Task { [weak self] in
            var lastRx: Int64 = -1
            var lastTx: Int64 = -1
            var lastAt: Double = 0
            var rxRate: Double?
            var txRate: Double?
            while !Task.isCancelled {
                guard let self = self else { return }
                let c = TrafficStats.totals()
                let now = ProcessInfo.processInfo.systemUptime * 1000
                if !c.available {
                    await MainActor.run { self.traffic = .none }
                } else {
                    if lastRx >= 0 && now > lastAt && c.rxBytes >= lastRx && c.txBytes >= lastTx {
                        let dt = (now - lastAt) / 1000.0
                        let r = Double(c.rxBytes - lastRx) * 8 / dt
                        let t = Double(c.txBytes - lastTx) * 8 / dt
                        // exponential moving average against jitter
                        rxRate = rxRate.map { $0 + (r - $0) * 0.5 } ?? r
                        txRate = txRate.map { $0 + (t - $0) * 0.5 } ?? t
                        if self.state.conn == .connected {
                            self.history.push(rxBps: Float(rxRate ?? 0), txBps: Float(txRate ?? 0))
                        }
                    }
                    lastRx = c.rxBytes
                    lastTx = c.txBytes
                    lastAt = now
                    let snap = TrafficSnapshot(available: true, rxBytes: c.rxBytes, txBytes: c.txBytes,
                                               rxPackets: 0, txPackets: 0, rxBps: rxRate, txBps: txRate)
                    await MainActor.run {
                        self.traffic = snap
                        self.historyVersion += 1
                    }
                }
                try? await Task.sleep(nanoseconds: 1_000_000_000)
            }
        }
    }

    private func stopSampler() {
        samplerTask?.cancel()
        samplerTask = nil
        traffic = .none
    }

    // MARK: - latency (VpnRepository.updatePingJob)

    /// Called by the UI so the latency is only measured while it is visible
    func setUiVisible(_ visible: Bool) {
        uiVisible = visible
        updatePingJob(state.conn)
    }

    private func updatePingJob(_ conn: ConnState) {
        let want = uiVisible && conn == .connected
        if want && pingTask == nil {
            pingTask = Task { [weak self] in
                var smoothed: Double?
                var failures = 0
                while !Task.isCancelled {
                    guard let self = self else { return }
                    let host = self.state.profile?.gateway
                    let ms = (host?.isEmpty ?? true) ? nil : Pinger.ping(host: host!)
                    if let ms = ms {
                        failures = 0
                        smoothed = smoothed.map { $0 + (ms - $0) * 0.4 } ?? ms
                        let v = Int(smoothed!.rounded())
                        await MainActor.run { self.state.ping = v }
                    } else {
                        failures += 1
                        if failures >= 2 {
                            // the server doesn't answer echo requests
                            smoothed = nil
                            await MainActor.run { self.state.ping = nil }
                        }
                    }
                    try? await Task.sleep(nanoseconds: 4_000_000_000)
                }
            }
        } else if !want {
            pingTask?.cancel()
            pingTask = nil
            if conn != .connected {
                state.ping = nil
            }
        }
    }

    // MARK: - demo (CI screenshots only, no real VPN)

    /// Apply the -RezDemoState launch argument: shows a fake connected home
    /// screen with fake stats.  DEBUG/demo only, no real VPN.
    func applyDemoStateIfRequested() {
        guard RezDemo.enabled else { return }
        let profile = ProfileInfo(
            uuid: "demo", name: "Stockholm", gateway: "sth-01.rez.example", typeLabel: "IKEv2 EAP (Username/Password)",
            imported: true,
            location: ServerLocation(city: "Stockholm", country: "Sweden", lat: 59.33, lon: 18.07),
            managed: false
        )
        state.profile = profile
        state.profiles = [profile]
        state.errorText = nil
        state.ready = true
        state.connectedSince = Date().timeIntervalSince1970 * 1000 - 412_000
        if RezDemo.connected {
            state.conn = .connected
            state.ping = 42
            traffic = TrafficSnapshot(available: true, rxBytes: 3_412_884_224, txBytes: 812_334_080,
                                      rxPackets: 0, txPackets: 0, rxBps: 18_400_000, txBps: 2_100_000)
            // fill the history with a plausible curve
            var base: Float = 14_000_000
            for _ in 0..<history.capacity {
                base = max(4_000_000, min(30_000_000, base + Float.random(in: -3_000_000...3_200_000)))
                history.push(rxBps: base, txBps: base * 0.18)
            }
        } else {
            state.conn = .disconnected
        }
        lastConn = state.conn
    }
}
