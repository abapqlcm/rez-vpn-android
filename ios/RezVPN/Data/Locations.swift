/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation

/// Geographic location of a VPN server (`countryOnly`: only the country is
/// known, `city` is its name).
struct ServerLocation: Codable, Equatable {
    var city: String
    var country: String?
    var lat: Double
    var lon: Double
    var countryOnly: Bool = false
}

/// Preferences backed by a JSON file in Application Support (Android uses
/// SharedPreferences; iOS has no equivalent, so each pref file is a dict).
final class Prefs {
    private let url: URL
    private var dict: [String: Any] = [:]
    private let lock = NSLock()

    init(name: String) {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("RezVPN", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        url = dir.appendingPathComponent("\(name).json")
        if let data = try? Data(contentsOf: url),
           let d = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            dict = d
        }
    }

    func string(_ key: String) -> String? {
        lock.lock(); defer { lock.unlock() }
        return dict[key] as? String
    }

    func setString(_ key: String, _ value: String?) {
        lock.lock(); defer { lock.unlock() }
        if let value = value { dict[key] = value } else { dict.removeValue(forKey: key) }
        flush()
    }

    func double(_ key: String) -> Double? {
        lock.lock(); defer { lock.unlock() }
        return (dict[key] as? NSNumber)?.doubleValue
    }

    func setDouble(_ key: String, _ value: Double) {
        lock.lock(); defer { lock.unlock() }
        dict[key] = value
        flush()
    }

    func bool(_ key: String, default def: Bool = false) -> Bool {
        lock.lock(); defer { lock.unlock() }
        return (dict[key] as? NSNumber)?.boolValue ?? def
    }

    func setBool(_ key: String, _ value: Bool) {
        lock.lock(); defer { lock.unlock() }
        dict[key] = value
        flush()
    }

    func remove(_ key: String) {
        lock.lock(); defer { lock.unlock() }
        dict.removeValue(forKey: key)
        flush()
    }

    func contains(_ key: String) -> Bool {
        lock.lock(); defer { lock.unlock() }
        return dict[key] != nil
    }

    private func flush() {
        guard JSONSerialization.isValidJSONObject(dict),
              let data = try? JSONSerialization.data(withJSONObject: dict, options: [.sortedKeys]) else {
            return
        }
        try? data.write(to: url, options: .atomic)
    }
}
