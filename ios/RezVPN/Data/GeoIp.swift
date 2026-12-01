/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Server location lookup for profiles that don't carry a location
/// (GeoIp.kt):
///
/// 1. the server host name is resolved to an IP address (DNS)
/// 2. the IP is looked up with free HTTPS GeoIP services (no API key;
///    several providers in turn so a blocked one doesn't matter)
/// 3. offline fallbacks: cloud region codes in the host name or its reverse
///    DNS name, a known city name, or the country code top level domain
///
/// Results are cached per host (30 days for successes, failures retried
/// after 10 minutes).  Only the server's address is sent to the service.
enum GeoIp {
    static let prefs = Prefs(name: "rez_geoip")
    private static let okTTL: TimeInterval = 30 * 24 * 3600
    private static let failRetry: TimeInterval = 10 * 60
    private static let lock = NSLock()
    private static var failedAt: [String: Date] = [:]

    /// cached location of a host, nil if unknown (never blocks)
    static func cached(host: String) -> ServerLocation? {
        let key = host.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if key.isEmpty { return nil }
        guard let raw = prefs.string(key),
              let data = raw.data(using: .utf8),
              let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let city = o["city"] as? String else {
            return nil
        }
        let lat = (o["lat"] as? NSNumber)?.doubleValue ?? 0
        let lon = (o["lon"] as? NSNumber)?.doubleValue ?? 0
        let country = (o["country"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        let countryOnly = (o["countryOnly"] as? NSNumber)?.boolValue ?? false
        return ServerLocation(city: city, country: country, lat: lat, lon: lon, countryOnly: countryOnly)
    }

    /// public wrapper acquiring the lock (used by VpnRepository)
    static func shouldLookup(host: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return shouldLookupLocked(host: host)
    }

    /// true if a lookup for this host may run now (not cached, no recent
    /// failure).  Assumes the caller holds `lock` (NSLock is not recursive).
    static func shouldLookupLocked(host: String) -> Bool {
        let key = key(host)
        if key.isEmpty { return false }
        let at = prefs.double(key + "#at") ?? 0
        let c = cached(host: key)
        if let c = c, !c.countryOnly, Date().timeIntervalSince1970 - at < okTTL {
            return false
        }
        let f = failedAt[key] ?? Date.distantPast
        return Date().timeIntervalSince(f) > failRetry
    }

    /// Look up the location of the given host (blocking network I/O — call
    /// from a background queue).
    static func lookup(host: String, force: Bool = false) -> ServerLocation? {
        let key = key(host)
        if key.isEmpty { return nil }
        lock.lock()
        defer { lock.unlock() }
        if !force && !shouldLookupLocked(host: key) {
            return cached(host: key)
        }
        let found = resolveAndLookup(key)
        if let found = found {
            store(key: key, location: found)
            if found.countryOnly {
                failedAt[key] = Date()
            }
            return found
        }
        failedAt[key] = Date()
        return cached(host: key)
    }

    private static func key(_ host: String) -> String {
        host.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    private static func store(key: String, location: ServerLocation) {
        let o: [String: Any] = [
            "city": location.city,
            "country": location.country ?? "",
            "lat": location.lat,
            "lon": location.lon,
            "countryOnly": location.countryOnly,
        ]
        if let data = try? JSONSerialization.data(withJSONObject: o),
           let text = String(data: data, encoding: .utf8) {
            prefs.setString(key, text)
            prefs.setDouble(key + "#at", Date().timeIntervalSince1970)
        }
    }

    private static func resolveAndLookup(_ host: String) -> ServerLocation? {
        var addr: (ip: String, publicIP: Bool, canonical: String?)? = nil
        // DNS resolution (host may itself be an IP literal)
        if let ip = IPAddress.parse(host) {
            addr = (ip, IPAddress.isPublic(ip), nil)
        } else {
            let hostent = gethostbyname2Bridge(host)
            if let ip = hostent {
                addr = (ip, IPAddress.isPublic(ip), nil)
            }
        }
        guard let addr = addr else { return nil }

        if addr.publicIP {
            for p in providers {
                if let l = p(addr.ip) {
                    return l
                }
            }
        }
        // offline fallbacks
        var names: [String] = [host]
        if let canonical = addr.canonical, canonical != addr.ip {
            names.append(canonical.lowercased())
        }
        for n in names {
            if let l = CloudRegions.find(n) { return l }
        }
        for n in names {
            if let l = ProfileLocations.guess(name: nil, gateway: n) { return l }
        }
        for n in names {
            if let l = Countries.fromHost(n) { return l }
        }
        return nil
    }

    /// minimal getaddrinfo bridge returning the first IPv4 address string
    private static func gethostbyname2Bridge(_ host: String) -> String? {
        var hints = addrinfo(ai_flags: 0, ai_family: AF_INET, ai_socktype: SOCK_STREAM,
                             ai_protocol: 0, ai_addrlen: 0, ai_canonname: nil,
                             ai_addr: nil, ai_next: nil)
        var res: UnsafeMutablePointer<addrinfo>? = nil
        guard getaddrinfo(host, nil, &hints, &res) == 0, let first = res else { return nil }
        defer { freeaddrinfo(res) }
        var current: UnsafeMutablePointer<addrinfo>? = first
        while let cur = current {
            if cur.pointee.ai_family == AF_INET, let sa = cur.pointee.ai_addr {
                var buf = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
                var sin = sa.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee }
                if inet_ntop(AF_INET, &sin.sin_addr, &buf, socklen_t(INET_ADDRSTRLEN)) != nil {
                    return String(cString: buf)
                }
            }
            current = cur.pointee.ai_next
        }
        return nil
    }

    private static func get(_ url: String) -> [String: Any]? {
        guard let u = URL(string: url) else { return nil }
        var request = URLRequest(url: u)
        request.timeoutInterval = 6
        request.setValue("REZVPN-iOS", forHTTPHeaderField: "User-Agent")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        let sem = DispatchSemaphore(value: 0)
        var out: [String: Any]?
        let task = URLSession.shared.dataTask(with: request) { data, resp, _ in
            defer { sem.signal() }
            if let http = resp as? HTTPURLResponse, http.statusCode == 200,
               let data = data,
               let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                out = obj
            }
        }
        task.resume()
        sem.wait()
        return out
    }

    private static func make(city: String?, country: String?, lat: Double, lon: Double) -> ServerLocation? {
        if lat.isNaN || lon.isNaN || (lat == 0 && lon == 0) { return nil }
        let c = city?.trimmingCharacters(in: .whitespaces) ?? ""
        let n = country?.trimmingCharacters(in: .whitespaces) ?? ""
        if !c.isEmpty {
            return ServerLocation(city: c, country: n.isEmpty ? nil : n, lat: lat, lon: lon)
        }
        if !n.isEmpty {
            return ServerLocation(city: n, country: n, lat: lat, lon: lon, countryOnly: true)
        }
        return nil
    }

    private static let providers: [(String) -> ServerLocation?] = [
        { ip in
            guard let o = get("https://ipwho.is/\(ip)"), (o["success"] as? NSNumber)?.boolValue == true else { return nil }
            return make(city: o["city"] as? String, country: o["country"] as? String,
                        lat: (o["latitude"] as? NSNumber)?.doubleValue ?? .nan,
                        lon: (o["longitude"] as? NSNumber)?.doubleValue ?? .nan)
        },
        { ip in
            guard let o = get("https://get.geojs.io/v1/ip/geo/\(ip).json") else { return nil }
            return make(city: o["city"] as? String, country: o["country"] as? String,
                        lat: Double(o["latitude"] as? String ?? "") ?? .nan,
                        lon: Double(o["longitude"] as? String ?? "") ?? .nan)
        },
        { ip in
            guard let o = get("https://api.ip.sb/geoip/\(ip)") else { return nil }
            return make(city: o["city"] as? String, country: o["country"] as? String,
                        lat: (o["latitude"] as? NSNumber)?.doubleValue ?? .nan,
                        lon: (o["longitude"] as? NSNumber)?.doubleValue ?? .nan)
        },
        { ip in
            guard let o = get("https://ipapi.co/\(ip)/json/"), (o["error"] as? NSNumber)?.boolValue != true else { return nil }
            return make(city: o["city"] as? String, country: o["country_name"] as? String,
                        lat: (o["latitude"] as? NSNumber)?.doubleValue ?? .nan,
                        lon: (o["longitude"] as? NSNumber)?.doubleValue ?? .nan)
        },
        { ip in
            guard let o = get("https://ipinfo.io/\(ip)/json") else { return nil }
            let loc = (o["loc"] as? String ?? "").split(separator: ",").map(String.init)
            let lat = loc.count > 0 ? Double(loc[0]) ?? .nan : .nan
            let lon = loc.count > 1 ? Double(loc[1]) ?? .nan : .nan
            return make(city: o["city"] as? String, country: Countries.nameOf(code: o["country"] as? String),
                        lat: lat, lon: lon)
        },
    ]
}

/// IP address helpers (isPublic of GeoIp.kt)
enum IPAddress {
    /// parse an IPv4 or IPv6 literal
    static func parse(_ s: String) -> String? {
        var buf = [CChar](repeating: 0, count: Int(INET6_ADDRSTRLEN))
        var v4 = in_addr()
        if s.withCString({ inet_pton(AF_INET, $0, &v4) }) == 1 {
            if inet_ntop(AF_INET, &v4, &buf, socklen_t(INET_ADDRSTRLEN)) != nil {
                return String(cString: buf)
            }
        }
        var v6 = in6_addr()
        if s.withCString({ inet_pton(AF_INET6, $0, &v6) }) == 1 {
            if inet_ntop(AF_INET6, &v6, &buf, socklen_t(INET6_ADDRSTRLEN)) != nil {
                return String(cString: buf)
            }
        }
        return nil
    }

    static func isPublic(_ ip: String) -> Bool {
        var v4 = in_addr()
        if ip.withCString({ inet_pton(AF_INET, $0, &v4) }) == 1 {
            let b = withUnsafeBytes(of: &v4) { Array($0) }
            let b0 = Int(b[0]), b1 = Int(b[1]), b2 = Int(b[2])
            if b0 == 10 || b0 == 127 || b0 == 0 { return false }
            if b0 == 169 && b1 == 254 { return false }          // link local
            if b0 == 172 && (16...31).contains(b1) { return false }
            if b0 == 192 && b1 == 168 { return false }
            if b0 == 100 && (64...127).contains(b1) { return false }        // CGNAT
            if b0 == 192 && b1 == 0 && b2 == 2 { return false }             // TEST-NET-1
            if b0 == 198 && b1 == 51 && b2 == 100 { return false }          // TEST-NET-2
            if b0 == 203 && b1 == 0 && b2 == 113 { return false }           // TEST-NET-3
            if b0 == 198 && (b1 == 18 || b1 == 19) { return false }         // benchmarking
            if b0 >= 224 { return false }                                    // multicast/reserved
            return true
        }
        var v6 = in6_addr()
        if ip.withCString({ inet_pton(AF_INET6, $0, &v6) }) == 1 {
            let b = withUnsafeBytes(of: &v6) { Array($0) }
            if b[0] == 0xfe && (b[1] & 0xc0) == 0x80 { return false }       // link local
            if (b[0] & 0xfe) == 0xfc { return false }                        // ULA
            if b[0] == 0xff { return false }                                 // multicast
            return true
        }
        return false
    }
}
