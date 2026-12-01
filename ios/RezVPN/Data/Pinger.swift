/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation
import Network

/// Measures the round trip time to the VPN server (Pinger.kt).
///
/// Android runs `/system/bin/ping` (ICMP echo, no root needed).  iOS has no
/// ping binary and raw ICMP sockets need the root, so the round trip is
/// measured as a TCP handshake to the gateway's IKE port (500, falling back
/// to 4500): the SYN travels through the tunnel while connected, exactly like
/// the ICMP echo would, so the latency shown is comparable.
enum Pinger {
    private static let hostOk = try! NSRegularExpression(pattern: "^[A-Za-z0-9.:\\-]+$")

    /// ICMP-free round trip time in ms, nil if there was no reply (3.5 s max).
    static func ping(host: String) -> Double? {
        let ns = host as NSString
        guard hostOk.firstMatch(in: host, range: NSRange(location: 0, length: ns.length)) != nil else {
            return nil
        }
        let port: UInt16 = host.contains(":") ? 4500 : 500
        return connectTime(host: host, port: port) ?? connectTime(host: host, port: 4500)
    }

    private static func connectTime(host: String, port: UInt16) -> Double? {
        let sem = DispatchSemaphore(value: 0)
        var result: Double?
        let start = Date()
        let conn = NWConnection(host: NWEndpoint.Host(host), port: NWEndpoint.Port(rawValue: port)!, using: .tcp)
        conn.stateUpdateHandler = { state in
            switch state {
            case .ready:
                result = Date().timeIntervalSince(start) * 1000
                conn.cancel()
                sem.signal()
            case .failed, .cancelled:
                conn.cancel()
                sem.signal()
            default:
                break
            }
        }
        conn.start(queue: .global(qos: .utility))
        if sem.wait(timeout: .now() + 3.5) == .timedOut {
            conn.cancel()
            return nil
        }
        return result
    }
}
