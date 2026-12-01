/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation

/// A subscription link that can't be imported, with a message for the user.
struct SubscriptionError: Error {
    let message: String
}

/// A fetched HTTP response (SubscriptionLink.Response of Android).
struct HttpResult {
    let code: Int
    let contentType: String?
    let body: String
    let retryAfter: String?
}

/// HTTP GET client (SubscriptionLink.DefaultHttp of Android): 15 s timeouts,
/// 2 MiB body limit, follows redirects (URLSession does this by default).
final class HttpGet {
    static let shared = HttpGet()
    static let maxBody = 2 * 1024 * 1024
    static let userAgent = "REZ-VPN-iOS"

    private var session: URLSession!

    private init() {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 15
        cfg.timeoutIntervalForResource = 30
        session = URLSession(configuration: cfg)
    }

    /// Synchronous GET.
    func get(_ url: String) throws -> HttpResult {
        let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let target = URL(string: trimmed) else {
            throw SubscriptionError(message: "Subscription link is invalid or was rotated")
        }
        var request = URLRequest(url: target)
        request.timeoutInterval = 15
        request.setValue(HttpGet.userAgent, forHTTPHeaderField: "User-Agent")
        request.setValue("application/vnd.strongswan.profile, application/json, text/html;q=0.8, */*;q=0.5",
                         forHTTPHeaderField: "Accept")
        let sem = DispatchSemaphore(value: 0)
        var result: HttpResult?
        var failure: Error?
        let task = session.dataTask(with: request) { data, resp, error in
            defer { sem.signal() }
            if let error = error {
                failure = error
                return
            }
            guard let http = resp as? HTTPURLResponse else {
                failure = SubscriptionError(message: "Could not download the subscription (network error)")
                return
            }
            if let data = data, data.count > HttpGet.maxBody {
                failure = SubscriptionError(message: "Could not download the subscription (Response too large)")
                return
            }
            let body = String(data: data ?? Data(), encoding: .utf8) ?? ""
            result = HttpResult(
                code: http.statusCode,
                contentType: http.value(forHTTPHeaderField: "Content-Type"),
                body: body,
                retryAfter: http.value(forHTTPHeaderField: "Retry-After")
            )
        }
        task.resume()
        sem.wait()
        if let failure = failure { throw failure }
        guard let result = result else {
            throw SubscriptionError(message: "Could not download the subscription (network error)")
        }
        return result
    }
}

/// Subscription / profile links — the port of SubscriptionLink.kt.
///
/// The REZ panel's subscription link (`https://host/s/<token>`) is an HTML
/// page; the profile itself is served at `/s/<token>/profile.sswan` (without
/// the password, which only the page shows in `#pwcp[data-v]`).  Other
/// providers may hand out a web page linking a `.sswan` file.  This turns
/// such links into profile JSON plus the page password.
enum SubscriptionLink {
    static let MSG_WEB_PAGE = "This link is a web page, not a VPN profile"
    static let MSG_INVALID = "Subscription link is invalid or was rotated"
    static let MSG_TOO_MANY = "Too many requests, try again in 30 s"
    static let MSG_EMPTY = "The subscription has no profiles"

    /// `/s/<token>` (panel subscription page) -> `/s/<token>/profile.sswan`
    static func profileUrlFor(_ url: String) -> String? {
        let s = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard var comps = URLComponents(string: s),
              let scheme = comps.scheme?.lowercased(),
              scheme == "http" || scheme == "https",
              let host = comps.host, !host.isEmpty else {
            return nil
        }
        // match the path against ^(.*/s/[A-Za-z0-9_\-\.~%]+)/?$
        let pattern = "^(.*/s/[A-Za-z0-9_\\-.~%]+)/?$"
        guard let re = try? NSRegularExpression(pattern: pattern) else { return nil }
        let nsPath = comps.path as NSString
        guard let m = re.firstMatch(in: comps.path, range: NSRange(location: 0, length: nsPath.length)) else {
            return nil
        }
        let group = nsPath.substring(with: m.range(at: 1))
        comps.path = group + "/profile.sswan"
        comps.query = nil
        comps.fragment = nil
        guard let full = comps.url, full.scheme?.lowercased() == scheme, full.host == host else {
            // rebuild explicitly to be safe
            var c2 = URLComponents()
            c2.scheme = scheme
            c2.host = host
            c2.port = comps.port
            c2.path = group + "/profile.sswan"
            return c2.url?.absoluteString
        }
        return full.absoluteString
    }

    static func isHtml(contentType: String?, body: String) -> Bool {
        if let ct = contentType, ct.lowercased().contains("text/html") { return true }
        return body.trimStartBOM().hasPrefix("<")
    }

    /// first link to a .sswan file in the page, resolved relative to the page URL
    static func findSswanLink(html: String, pageUrl: String) -> String? {
        let attr = "(?:href|src|data-href|data-url|content)\\s*=\\s*([\"'])([^\"']*?\\.sswan(?:[?#][^\"']*)?)\\1"
        let any = "[\"']([^\"'\\s<>]*?\\.sswan(?:\\?[^\"'\\s<>]*)?)[\"']"
        var raw: String? = html.firstGroup(attr, 2)
        if raw == nil { raw = html.firstGroup(any, 1) }
        guard let raw = raw else { return nil }
        let cleaned = unescape(raw)
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: " ", with: "%20")
        let page = pageUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let base = URL(string: page), let target = URL(string: cleaned, relativeTo: base),
              let scheme = target.scheme?.lowercased() else {
            return nil
        }
        guard scheme == "http" || scheme == "https" else { return nil }
        return target.absoluteString
    }

    /// password of the panel page: `<button id="pwcp" data-v="...">`
    static func findPassword(html: String) -> String? {
        let tagPattern = "<[^>]*\\bid\\s*=\\s*([\"'])pwcp\\1[^>]*>"
        guard let tag = html.firstTag(matching: tagPattern) else { return nil }
        let dataV = "\\bdata-v\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')"
        let groups = tag.allGroups(dataV)
        guard groups.count >= 2 else { return nil }
        let v = groups[0].isEmpty ? groups[1] : groups[0]
        let s = unescape(v).trimmingCharacters(in: .whitespaces)
        return s.isEmpty ? nil : s
    }

    /// friendly message for an HTTP error status, nil for success
    static func errorForStatus(_ code: Int, retryAfter: String?) -> String? {
        if (200...299).contains(code) { return nil }
        if code == 404 || code == 410 { return MSG_INVALID }
        if code == 429 {
            if let s = retryAfter?.trimmingCharacters(in: .whitespaces), let n = Int(s), n > 0 {
                return "Too many requests, try again in \(n) s"
            }
            return MSG_TOO_MANY
        }
        if code >= 500 {
            return "The VPN provider's server has a problem (HTTP \(code)), try again later"
        }
        return "The link could not be opened (HTTP \(code))"
    }

    /// profile JSON (the .sswan file) and the password from the page, if any
    struct Loaded {
        let profile: String
        let password: String?
        let profileUrl: String
    }

    /// Download the profile behind a link: a panel subscription link, a web
    /// page linking to a .sswan file or the .sswan file itself.
    static func load(_ url: String) throws -> Loaded {
        let http = HttpGet.shared
        if let profileUrl = profileUrlFor(url) {
            // panel link: fetch the page only for the password (best effort)
            var password: String?
            if let page = try? http.get(url),
               (200...299).contains(page.code),
               isHtml(contentType: page.contentType, body: page.body) {
                password = findPassword(html: page.body)
            }
            return Loaded(profile: try fetchProfile(profileUrl), password: password, profileUrl: profileUrl)
        }
        let r = try http.get(url)
        if let msg = errorForStatus(r.code, retryAfter: r.retryAfter) {
            throw SubscriptionError(message: msg)
        }
        if !isHtml(contentType: r.contentType, body: r.body) {
            return Loaded(profile: r.body, password: nil, profileUrl: url)
        }
        guard let link = findSswanLink(html: r.body, pageUrl: url) else {
            throw SubscriptionError(message: MSG_WEB_PAGE)
        }
        return Loaded(profile: try fetchProfile(link), password: findPassword(html: r.body), profileUrl: link)
    }

    /// profiles of a subscription: JSON texts of .sswan profiles
    struct LoadedSet {
        let profiles: [String]
        let password: String?
        let sourceUrl: String
        let name: String?
    }

    /// a parsed multi-profile document
    struct ProfileList {
        let profiles: [String]
        let password: String?
        let name: String?
    }

    /// `/s/<token>` -> `/s/<token>/profiles.json`, else nil
    static func profilesUrlFor(_ url: String) -> String? {
        guard let base = profileUrlFor(url) else { return nil }
        return base.replacingOccurrences(of: "profile.sswan", with: "profiles.json")
    }

    /// A multi-profile document: a JSON array of .sswan objects, or an object
    /// `{"name": ..., "password": ..., "profiles": [...]}`.  nil otherwise.
    static func parseProfileList(_ body: String) -> ProfileList? {
        let text = body.trimStartBOM()
        guard text.hasPrefix("[") || text.hasPrefix("{") else { return nil }
        guard let data = text.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) else {
            return nil
        }
        if let arr = obj as? [Any] {
            return ProfileList(profiles: jsonObjects(arr), password: nil, name: nil)
        }
        guard let dict = obj as? [String: Any], let arr = dict["profiles"] as? [Any] else {
            return nil
        }
        return ProfileList(profiles: jsonObjects(arr),
                           password: optString(dict["password"]),
                           name: optString(dict["name"]))
    }

    private static func jsonObjects(_ arr: [Any]) -> [String] {
        var out: [String] = []
        for item in arr {
            guard let dict = item as? [String: Any],
                  let data = try? JSONSerialization.data(withJSONObject: dict),
                  let text = String(data: data, encoding: .utf8) else {
                continue
            }
            out.append(text)
        }
        return out
    }

    private static func optString(_ v: Any?) -> String? {
        guard let v = v, !(v is NSNull) else { return nil }
        let s: String?
        if let s2 = v as? String {
            s = s2
        } else if let n = v as? NSNumber {
            s = n.stringValue
        } else {
            s = nil
        }
        guard let s = s else { return nil }
        let t = s.trimmingCharacters(in: .whitespaces)
        return t.isEmpty ? nil : t
    }

    /// Download all profiles of a subscription (SubscriptionLink.loadAll).
    /// Panel links (`/s/<token>`) first try `/s/<token>/profiles.json`; when
    /// that does not exist the single `/s/<token>/profile.sswan` is used.
    static func loadAll(_ url: String) throws -> LoadedSet {
        let http = HttpGet.shared
        if let listUrl = profilesUrlFor(url) {
            let r = try? http.get(listUrl)
            if let r = r {
                if r.code == 429 {
                    throw SubscriptionError(message: errorForStatus(r.code, retryAfter: r.retryAfter) ?? MSG_TOO_MANY)
                }
                if (200...299).contains(r.code),
                   !isHtml(contentType: r.contentType, body: r.body),
                   let list = parseProfileList(r.body) {
                    if list.profiles.isEmpty {
                        throw SubscriptionError(message: MSG_EMPTY)
                    }
                    let password = list.password ?? ((try? pagePassword(url)) ?? nil)
                    return LoadedSet(profiles: list.profiles, password: password,
                                     sourceUrl: listUrl, name: list.name)
                }
            }
            let single = try load(url)
            return LoadedSet(profiles: [single.profile], password: single.password,
                             sourceUrl: single.profileUrl, name: nil)
        }
        let r = try http.get(url)
        if let msg = errorForStatus(r.code, retryAfter: r.retryAfter) {
            throw SubscriptionError(message: msg)
        }
        if !isHtml(contentType: r.contentType, body: r.body) {
            return try loadedSet(body: r.body, password: nil, url: url)
        }
        guard let link = findSswanLink(html: r.body, pageUrl: url) else {
            throw SubscriptionError(message: MSG_WEB_PAGE)
        }
        return try loadedSet(body: fetchProfile(link), password: findPassword(html: r.body), url: link)
    }

    private static func loadedSet(body: String, password: String?, url: String) throws -> LoadedSet {
        if let list = parseProfileList(body) {
            if list.profiles.isEmpty {
                throw SubscriptionError(message: MSG_EMPTY)
            }
            return LoadedSet(profiles: list.profiles, password: list.password ?? password,
                             sourceUrl: url, name: list.name)
        }
        return LoadedSet(profiles: [body], password: password, sourceUrl: url, name: nil)
    }

    private static func pagePassword(_ url: String) throws -> String? {
        let page = try HttpGet.shared.get(url)
        if (200...299).contains(page.code),
           isHtml(contentType: page.contentType, body: page.body) {
            return findPassword(html: page.body)
        }
        return nil
    }

    private static func fetchProfile(_ url: String) throws -> String {
        let r = try HttpGet.shared.get(url)
        if let msg = errorForStatus(r.code, retryAfter: r.retryAfter) {
            throw SubscriptionError(message: msg)
        }
        if isHtml(contentType: r.contentType, body: r.body) {
            throw SubscriptionError(message: MSG_WEB_PAGE)
        }
        return r.body
    }

    /// minimal HTML entity unescape (&amp; &lt; &gt; &quot; &apos; &#nnn; &#xNN;)
    static func unescape(_ s: String) -> String {
        guard s.contains("&") else { return s }
        var out = ""
        var i = s.startIndex
        while i < s.endIndex {
            let c = s[i]
            if c == "&" {
                // look for ';' within 10 characters
                var found: (Range<String.Index>.Element, String)? = nil
                var j = s.index(after: i)
                var steps = 0
                while j < s.endIndex && steps < 10 {
                    if s[j] == ";" {
                        let ent = String(s[s.index(after: i)..<j])
                        if let rep = entity(ent) {
                            found = (j, rep)
                        }
                        break
                    }
                    j = s.index(after: j)
                    steps += 1
                }
                if let (semi, rep) = found {
                    out += rep
                    i = s.index(after: semi)
                    continue
                }
            }
            out.append(c)
            i = s.index(after: i)
        }
        return out
    }

    private static func entity(_ ent: String) -> String? {
        switch ent {
        case "amp": return "&"
        case "lt": return "<"
        case "gt": return ">"
        case "quot": return "\""
        case "apos": return "'"
        default:
            if ent.hasPrefix("#x") || ent.hasPrefix("#X") {
                if let v = UInt32(ent.dropFirst(2), radix: 16), let u = Unicode.Scalar(v) {
                    return String(Character(u))
                }
            } else if ent.hasPrefix("#") {
                if let v = UInt32(ent.dropFirst()), let u = Unicode.Scalar(v) {
                    return String(Character(u))
                }
            }
            return nil
        }
    }
}

private extension String {
    func trimStartBOM() -> String {
        var s = self[...]
        let skip: Set<Character> = ["\u{FEFF}", " ", "\t", "\r", "\n"]
        while let f = s.first, skip.contains(f) {
            s = s.dropFirst()
        }
        return String(s)
    }

    /// first capture group `n` of the first regex match, or nil
    func firstGroup(_ pattern: String, _ n: Int) -> String? {
        guard let re = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]) else { return nil }
        let ns = self as NSString
        guard let m = re.firstMatch(in: self, range: NSRange(location: 0, length: ns.length)) else { return nil }
        let r = m.range(at: n)
        guard r.location != NSNotFound else { return nil }
        return ns.substring(with: r)
    }

    /// all capture groups (1...) of the first regex match
    func allGroups(_ pattern: String) -> [String] {
        guard let re = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]) else { return [] }
        let ns = self as NSString
        guard let m = re.firstMatch(in: self, range: NSRange(location: 0, length: ns.length)) else { return [] }
        var out: [String] = []
        for i in 1..<m.numberOfRanges {
            let r = m.range(at: i)
            out.append(r.location != NSNotFound ? ns.substring(with: r) : "")
        }
        return out
    }

    /// first substring matching the regex
    func firstTag(matching pattern: String) -> String? {
        guard let re = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]) else { return nil }
        let ns = self as NSString
        guard let m = re.firstMatch(in: self, range: NSRange(location: 0, length: ns.length)) else { return nil }
        return ns.substring(with: m.range)
    }
}
