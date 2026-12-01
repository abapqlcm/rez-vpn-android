/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation

/// One finished VPN session, recorded on this device (SessionRecord.kt)
struct SessionRecord: Codable, Equatable, Identifiable {
    var profile: String
    /// wall clock ms
    var start: Double
    var end: Double
    /// -1 if the counters were unavailable
    var rxBytes: Int64
    var txBytes: Int64
    var endReason: String

    var id: String { "\(profile)#\(Int(start))" }

    func toJson() -> [String: Any] {
        [
            "profile": profile,
            "start": start,
            "end": end,
            "rx": rxBytes,
            "tx": txBytes,
            "reason": endReason,
        ]
    }

    static func from(_ o: [String: Any]) -> SessionRecord? {
        guard let profile = o["profile"] as? String else { return nil }
        return SessionRecord(
            profile: profile,
            start: (o["start"] as? NSNumber)?.doubleValue ?? 0,
            end: (o["end"] as? NSNumber)?.doubleValue ?? 0,
            rxBytes: (o["rx"] as? NSNumber)?.int64Value ?? -1,
            txBytes: (o["tx"] as? NSNumber)?.int64Value ?? -1,
            endReason: o["reason"] as? String ?? ""
        )
    }
}

/// Small local history of the last sessions (SessionHistory.kt), kept in the
/// "rez_sessions" pref file under the "sessions" key.
enum SessionHistory {
    static let prefs = Prefs(name: "rez_sessions")
    static let maxRecords = 30

    static func load() -> [SessionRecord] {
        guard let raw = prefs.string("sessions"),
              let data = raw.data(using: .utf8),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return []
        }
        return arr.compactMap { SessionRecord.from($0) }
    }

    @discardableResult
    static func append(_ record: SessionRecord) -> [SessionRecord] {
        let list = Array(([record] + load()).prefix(maxRecords))
        let arr = list.map { $0.toJson() }
        if JSONSerialization.isValidJSONObject(arr),
           let data = try? JSONSerialization.data(withJSONObject: arr),
           let text = String(data: data, encoding: .utf8) {
            prefs.setString("sessions", text)
        }
        return list
    }

    static func clear() {
        prefs.remove("sessions")
    }
}
