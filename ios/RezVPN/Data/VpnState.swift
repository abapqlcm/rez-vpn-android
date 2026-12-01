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
import Combine

enum ConnState: Equatable {
    case noProfile
    case disconnected
    case connecting
    case connected
    case disconnecting
    case error
}

/// Profile as shown in the UI (ProfileInfo.kt)
struct ProfileInfo: Identifiable, Equatable {
    var uuid: String
    var name: String
    var gateway: String
    var typeLabel: String
    /// imported from a .sswan file/QR/link (false: created manually in the app)
    var imported: Bool
    /// server location, only known for imported profiles
    var location: ServerLocation?
    var managed: Bool
    var id: String { uuid }

    /// strongSwan only implements IKEv2 for this app
    var protocolLabel: String { "IKEv2" }
}

/// UI state of the VPN (VpnUiState.kt)
struct VpnUiState: Equatable {
    var conn: ConnState = .noProfile
    /// active profile while a connection exists, otherwise the selected one
    var profile: ProfileInfo? = nil
    var profiles: [ProfileInfo] = []
    var errorText: String? = nil
    /// seconds until the next automatic retry, 0 if none
    var retryIn: Int = 0
    /// monotonic time when the connection was established, 0 if not connected
    var connectedSince: Double = 0
    /// whether NEVPNManager has loaded its configuration yet
    var ready: Bool = false
    /// server location (nil for manual profiles without location)
    var ping: Int? = nil
}

/// Real traffic counters of the current connection (TrafficSnapshot.kt)
struct TrafficSnapshot: Equatable {
    var available: Bool
    var rxBytes: Int64
    var txBytes: Int64
    var rxPackets: Int64
    var txPackets: Int64
    /// smoothed throughput in bits per second, nil before two samples exist
    var rxBps: Double?
    var txBps: Double?

    static let none = TrafficSnapshot(available: false, rxBytes: 0, txBytes: 0, rxPackets: 0, txPackets: 0, rxBps: nil, txBps: nil)
}

/// Fixed size circular buffer of throughput samples (TrafficHistory.kt)
final class TrafficHistory {
    let capacity: Int
    private var rx: [Float]
    private var tx: [Float]
    private var head = 0
    private(set) var count = 0
    /// uptime in ms of the last sample, used to scroll the graph smoothly
    private(set) var lastSampleAt: Double = 0
    private(set) var version = 0

    init(capacity: Int) {
        self.capacity = capacity
        rx = [Float](repeating: 0, count: capacity)
        tx = [Float](repeating: 0, count: capacity)
    }

    func push(rxBps: Float, txBps: Float) {
        rx[head] = rxBps
        tx[head] = txBps
        head = (head + 1) % capacity
        if count < capacity { count += 1 }
        lastSampleAt = ProcessInfo.processInfo.systemUptime * 1000
        version += 1
    }

    func clear() {
        for i in 0..<capacity { rx[i] = 0; tx[i] = 0 }
        head = 0
        count = 0
        version += 1
    }

    /// i = 0 is the oldest sample, capacity - 1 the newest; missing samples are 0
    func rxAt(_ i: Int) -> Float { rx[(head + i) % capacity] }
    func txAt(_ i: Int) -> Float { tx[(head + i) % capacity] }
    var max: Float {
        var m: Float = 0
        for i in 0..<count { m = Swift.max(m, rxAt(i), txAt(i)) }
        return m
    }
}

/// Demo state for CI screenshots, selected by the launch argument
/// `-RezDemoState disconnected|connected` (any other value shows the home
/// screen disconnected).  Active in DEBUG and Release alike, but only when the
/// argument is present.  No real VPN.
enum RezDemo {
    static var state: String? = {
        let args = ProcessInfo.processInfo.arguments
        guard let i = args.firstIndex(of: "-RezDemoState"), i + 1 < args.count else { return nil }
        return args[i + 1]
    }()
    static var enabled: Bool { state != nil }
    static var connected: Bool { state == "connected" }
}
