/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation

/// Locations of imported profiles (ProfileLocations.kt), kept in the
/// "rez_profile_locations" pref file, keyed by profile uuid.
enum ProfileLocations {
    private static let prefs = Prefs(name: "rez_profile_locations")

    /// Tehran, the origin of the route arc on the globe
    static let origin = ServerLocation(city: "Tehran", country: "Iran", lat: 35.69, lon: 51.39)

    /// store the location of an imported profile (from the .sswan JSON or a
    /// city name match); `resolved` is a GeoIP fallback result
    static func recordImport(uuid: String, name: String, gateway: String,
                             json: [String: Any]?, resolved: ServerLocation? = nil) {
        let location = fromJson(json) ?? guess(name: name, gateway: gateway) ?? resolved
        var value: [String: Any] = ["imported": true]
        if let l = location {
            value["city"] = l.city
            value["country"] = l.country ?? ""
            value["lat"] = l.lat
            value["lon"] = l.lon
            value["countryOnly"] = l.countryOnly
        }
        if JSONSerialization.isValidJSONObject(value),
           let data = try? JSONSerialization.data(withJSONObject: value),
           let text = String(data: data, encoding: .utf8) {
            prefs.setString(uuid, text)
        }
    }

    /// true once a profile was imported (any .sswan / subscription import)
    static func isImported(_ uuid: String) -> Bool {
        prefs.string(uuid) != nil
    }

    static func locationFor(_ uuid: String) -> ServerLocation? {
        guard let raw = prefs.string(uuid),
              let data = raw.data(using: .utf8),
              let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let city = o["city"] as? String else {
            return nil
        }
        let country = (o["country"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        let lat = (o["lat"] as? NSNumber)?.doubleValue ?? 0
        let lon = (o["lon"] as? NSNumber)?.doubleValue ?? 0
        let countryOnly = (o["countryOnly"] as? NSNumber)?.boolValue ?? false
        return ServerLocation(city: city, country: country, lat: lat, lon: lon, countryOnly: countryOnly)
    }

    /// "Stockholm • IKEv2" for the connection notification, nil if the profile
    /// has no known location (manual profiles show no location)
    static func notificationLine(uuid: String?, gateway: String?) -> String? {
        guard let uuid = uuid, isImported(uuid) else { return nil }
        guard let loc = locationFor(uuid) ?? GeoIp.cached(host: gateway ?? "") else { return nil }
        return loc.city + " \u{2022} IKEv2"
    }

    static func forget(_ uuid: String) {
        prefs.remove(uuid)
    }

    /// location object of the .sswan JSON ("location" or "rez.location")
    static func fromJson(_ json: [String: Any]?) -> ServerLocation? {
        guard let json = json else { return nil }
        let loc = (json["location"] as? [String: Any])
            ?? ((json["rez"] as? [String: Any])?["location"] as? [String: Any])
        guard let loc = loc else { return nil }
        guard let city = loc["city"] as? String else { return nil }
        if let lat = (loc["lat"] as? NSNumber)?.doubleValue,
           let lon = (loc["lon"] as? NSNumber)?.doubleValue {
            let country = (loc["country"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            return ServerLocation(city: city, country: country, lat: lat, lon: lon)
        }
        return Cities.find(city: city)
    }

    /// location stored with the profile itself (.sswan "location" or a city name)
    static func fromProfile(json: [String: Any]?, name: String?, gateway: String?) -> ServerLocation? {
        fromJson(json) ?? guess(name: name, gateway: gateway)
    }

    /// match a known city name in the profile name or server host name
    static func guess(name: String?, gateway: String?) -> ServerLocation? {
        let text = [name, gateway].compactMap { $0 }.joined(separator: " ").lowercased()
        if text.trimmingCharacters(in: .whitespaces).isEmpty { return nil }
        let tokens = Set(text.components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty })
        var best: ServerLocation? = nil
        var bestLen = 0
        for c in Cities.ALL {
            let key = c.city.lowercased()
            let match = key.contains(" ") ? text.contains(key) : tokens.contains(key)
            if match && key.count > bestLen {
                best = c
                bestLen = key.count
            }
        }
        return best
    }
}
