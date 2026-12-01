/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation

/// Port of Android Components.kt formatters (Locale.US, real values only,
/// "–" (en dash) when a value is unavailable).
enum RezFormat {
    static let NA = "\u{2013}"

    /// (value, unit); NA/"" when unavailable (null or NaN on Android).
    static func rate(_ bps: Double?) -> (String, String) {
        guard let bps = bps, !bps.isNaN else { return (NA, "") }
        if bps >= 1e9 { return (String(format: "%.2f", bps / 1e9), "Gbps") }
        if bps >= 1e6 { return (String(format: "%.1f", bps / 1e6), "Mbps") }
        if bps >= 1e3 { return (String(format: "%.0f", bps / 1e3), "Kbps") }
        return (String(format: "%.0f", bps), "bps")
    }

    static func rateText(_ bps: Double?) -> String {
        let (v, u) = rate(bps)
        return u.isEmpty ? v : "\(v) \(u)"
    }

    static func bytes(_ bytes: Int64?) -> (String, String) {
        guard let b = bytes, b >= 0 else { return (NA, "") }
        let d = Double(b)
        if d >= 1024 * 1024 * 1024 { return (String(format: "%.2f", d / (1024 * 1024 * 1024)), "GB") }
        if d >= 1024 * 1024 { return (String(format: "%.1f", d / (1024 * 1024)), "MB") }
        if d >= 1024 { return (String(format: "%.0f", d / 1024), "KB") }
        return (String(format: "%.0f", d), "B")
    }

    static func bytesText(_ bytes: Int64?) -> String {
        let (v, u) = RezFormat.bytes(bytes)
        return u.isEmpty ? v : "\(v) \(u)"
    }

    /// Connected time; hours>0 -> "h:mm:ss", else "mm:ss".
    static func duration(_ ms: Int64) -> String {
        let s = max(0, ms / 1000)
        let h = s / 3600, m = (s % 3600) / 60, sec = s % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, sec) : String(format: "%02d:%02d", m, sec)
    }

    /// TrafficHistory sampling timestamps as "HH:mm".
    static func clock(_ ms: Int64) -> String {
        let d = Date(timeIntervalSince1970: Double(ms) / 1000)
        let f = DateFormatter()
        f.dateFormat = "HH:mm"
        return f.string(from: d)
    }

    /// SessionHistory rows: "2026-01-02 13:04" style timestamps.
    static func sessionDate(_ ms: Int64) -> String {
        let d = Date(timeIntervalSince1970: Double(ms) / 1000)
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd  HH:mm"
        return f.string(from: d)
    }
}
