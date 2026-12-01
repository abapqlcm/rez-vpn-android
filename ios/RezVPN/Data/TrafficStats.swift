/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation

/// Traffic counters from the kernel (TrafficStats of Android uses
/// NetworkStatsManager; iOS gives an app no per-VPN counters, so the totals
/// are read from getifaddrs() on the tunnel interfaces — utun*/ipsec*.
/// While connected, their byte deltas are the traffic through the VPN).
enum TrafficStats {
    /// cumulative bytes on the VPN interfaces; `available` is false when no
    /// utun*/ipsec* interface exists (rx/tx stay 0 then)
    struct Totals: Equatable {
        var available: Bool = false
        var rxBytes: Int64 = 0
        var txBytes: Int64 = 0
    }

    /// read rx/tx byte totals across all utun*/ipsec* interfaces
    static func totals() -> Totals {
        var out = Totals()
        var ifaddr: UnsafeMutablePointer<ifaddrs>? = nil
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return out }
        defer { freeifaddrs(ifaddr) }

        var rx: Int64 = 0
        var tx: Int64 = 0
        var found = false
        var current: UnsafeMutablePointer<ifaddrs>? = first
        while let cur = current {
            let ifa = cur.pointee
            if let nameBytes = ifa.ifa_name {
                let name = String(cString: nameBytes)
                if name.hasPrefix("utun") || name.hasPrefix("ipsec"), let raw = ifa.ifa_data {
                    let d = raw.assumingMemoryBound(to: if_data.self).pointee
                    found = true
                    rx += Int64(d.ifi_ibytes)
                    tx += Int64(d.ifi_obytes)
                }
            }
            current = ifa.ifa_next
        }
        if found {
            out.available = true
            out.rxBytes = rx
            out.txBytes = tx
        }
        return out
    }
}
