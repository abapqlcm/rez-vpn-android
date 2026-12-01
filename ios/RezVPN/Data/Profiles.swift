/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation
import Security

/// A VPN profile (the fields the iOS app needs) — the counterpart of the
/// Android VpnProfile for native IKEv2.
struct VpnProfile: Codable, Identifiable, Equatable {
    var uuid: String
    var name: String
    var gateway: String
    /// VPN type identifier, e.g. "ikev2-eap" (see VpnType identifier strings)
    var type: String
    var username: String
    var localId: String
    var remoteId: String
    /// issuer common name extracted from the imported CA certificate (for
    /// NEVPNProtocolIKEv2.serverCertificateIssuerCommonName); iOS cannot
    /// install a custom CA programmatically — the CA must be trusted via the
    /// panel's mobileconfig profile (documented in the profile detail).
    var caIssuerCN: String?
    var port: Int
    /// password stored in the Keychain; only the tag is persisted
    var passwordTag: String?
    var imported: Bool

    var id: String { uuid }

    /// canonical type label shown in the UI (VpnProfile.typeLabel of Android)
    var typeLabel: String {
        switch type {
        case "ikev2-eap": return "IKEv2 EAP (Username/Password)"
        case "ikev2-cert": return "IKEv2 Certificate"
        case "ikev2-cert-eap": return "IKEv2 Certificate + EAP"
        case "ikev2-eap-tls": return "IKEv2 EAP-TLS"
        case "ikev2-byod-eap": return "IKEv2 EAP (BYOD)"
        default: return "IKEv2"
        }
    }

    /// VPN types that authenticate with username + password
    var usesUserPass: Bool {
        switch type {
        case "ikev2-eap", "ikev2-cert-eap", "ikev2-byod-eap": return true
        default: return false
        }
    }
}

/// Errors reported by the importers, carrying the same texts as Android.
struct RezMessage: Error, LocalizedError, Equatable {
    let text: String
    var errorDescription: String? { text }
}

/// A parsed .sswan document (SswanImporter.Parsed of Android).
struct ParsedProfile {
    let profile: VpnProfile
    let json: [String: Any]
    /// DER bytes of the CA certificate embedded via remote.cert (may be nil)
    let caCertDER: Data?
    let needsUserCert: Bool
}

/// Parses strongSwan .sswan profiles (same parsing rules as
/// SswanImporter.kt).  Profiles that need a user certificate (PKCS#12 /
/// keychain) can't be imported this way.
enum SswanImporter {

    static func parse(_ obj: [String: Any]) throws -> ParsedProfile {
        guard let uuid = obj["uuid"] as? String, !uuid.isEmpty else {
            throw RezMessage(text: "Invalid value for uuid")
        }
        guard let name = obj["name"] as? String, !name.isEmpty else {
            throw RezMessage(text: "Missing value for name")
        }
        let typeId = obj["type"] as? String ?? ""
        guard VpnTypes.isValid(typeId) else {
            throw RezMessage(text: "Invalid value for type")
        }
        guard let remote = obj["remote"] as? [String: Any],
              let addr = remote["addr"] as? String, !addr.isEmpty else {
            throw RezMessage(text: "Missing value for remote.addr")
        }

        var profile = VpnProfile(
            uuid: uuid.lowercased(), name: name, gateway: addr, type: typeId,
            username: "", localId: "", remoteId: "",
            caIssuerCN: nil, port: 500, passwordTag: nil, imported: true
        )
        if let p = intValue(remote["port"], min: 1, max: 65535) { profile.port = p }
        profile.remoteId = str(remote["id"]) ?? addr

        let caCertDER = decode(str(remote["cert"]))

        var localId = ""
        var username = ""
        var password: String?
        if let local = obj["local"] as? [String: Any] {
            localId = str(local["id"]) ?? ""
            if VpnTypes.hasUserPass(typeId) {
                username = str(local["eap_id"]) ?? ""
                password = str(local["shared_secret"])
            }
        }
        profile.localId = localId
        profile.username = username
        profile.passwordTag = nil

        if let pw = password, !pw.isEmpty {
            KeychainStore.savePassword(pw, tag: profile.uuid)
            profile.passwordTag = profile.uuid
        }
        return ParsedProfile(
            profile: profile, json: obj, caCertDER: caCertDER,
            needsUserCert: VpnTypes.hasCertificate(typeId)
        )
    }

    /// CA issuer common name via Security (best effort; nil on failure).
    static func issuerCN(ofCertDER der: Data?) -> String? {
        guard let der = der else { return nil }
        guard let cert = SecCertificateCreateWithData(nil, der as CFData) else { return nil }
        let summary = SecCertificateCopySubjectSummary(cert) as String?
        // The subject summary is the full subject; take the CN= part if present.
        if let s = summary {
            for part in s.split(separator: ",") {
                let t = part.trimmingCharacters(in: .whitespaces)
                if t.hasPrefix("CN=") { return String(t.dropFirst(3)) }
            }
            return s
        }
        return nil
    }

    /// Insert or update a parsed profile in the store.  The password comes
    /// from the profile itself, else `pagePassword` (subscription page), else
    /// the password already saved for this profile.  Returns the profile's UUID.
    static func save(_ parsed: ParsedProfile, pagePassword: String?, existing: VpnProfile?) throws -> VpnProfile {
        var p = parsed.profile
        if p.usesUserPass {
            if p.username.isEmpty { p.username = existing?.username ?? "" }
            if p.username.isEmpty {
                throw RezMessage(text: "missing username (local.eap_id)")
            }
            if p.passwordTag == nil {
                let pw = (pagePassword?.isEmpty == false ? pagePassword : nil)
                    ?? (existing.flatMap { $0.passwordTag }.flatMap { KeychainStore.loadPassword(tag: $0) })
                if let pw = pw {
                    KeychainStore.savePassword(pw, tag: p.uuid)
                    p.passwordTag = p.uuid
                }
            }
        }
        if let der = parsed.caCertDER {
            p.caIssuerCN = issuerCN(ofCertDER: der)
        }
        return p
    }

    private static func str(_ v: Any?) -> String? {
        if let s = v as? String { return s.isEmpty ? nil : s }
        if let n = v as? NSNumber { return n.stringValue }
        return nil
    }

    private static func intValue(_ v: Any?, min: Int, max: Int) -> Int? {
        let i: Int?
        if let n = v as? NSNumber { i = n.intValue }
        else if let s = v as? String { i = Int(s) }
        else { i = nil }
        guard let i = i, i >= min, i <= max else { return nil }
        return i
    }

    private static func decode(_ s: String?) -> Data? {
        guard let s = s, !s.isEmpty else { return nil }
        return Data(base64Encoded: s, options: [.ignoreUnknownCharacters])
    }
}

/// VPN type identifiers of strongSwan and their features.
enum VpnTypes {
    static func isValid(_ id: String) -> Bool {
        ["ikev2-eap", "ikev2-cert", "ikev2-cert-eap", "ikev2-eap-tls", "ikev2-byod-eap"].contains(id)
    }

    static func hasUserPass(_ id: String) -> Bool {
        ["ikev2-eap", "ikev2-cert-eap", "ikev2-byod-eap"].contains(id)
    }

    static func hasCertificate(_ id: String) -> Bool {
        ["ikev2-cert", "ikev2-cert-eap", "ikev2-eap-tls", "ikev2-byod-eap"].contains(id)
    }
}

/// Keychain helpers for the profile password (persistent reference for
/// NEVPNProtocolIKEv2.passwordReference).
enum KeychainStore {

    static func savePassword(_ password: String, tag: String) -> Data? {
        let data = password.data(using: .utf8)!
        let base: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "com.rez.vpn.password",
            kSecAttrAccount as String: tag,
        ]
        SecItemDelete(base as CFDictionary)
        var attrs = base
        attrs[kSecValueData as String] = data
        attrs[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        guard SecItemAdd(attrs as CFDictionary, nil) == errSecSuccess else { return nil }
        var q = base
        q[kSecReturnPersistentRef as String] = true
        var ref: CFTypeRef?
        if SecItemCopyMatching(q as CFDictionary, &ref) == errSecSuccess, let r = ref {
            return r as? Data
        }
        return nil
    }

    static func loadPassword(tag: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "com.rez.vpn.password",
            kSecAttrAccount as String: tag,
            kSecReturnData as String: true,
        ]
        var ref: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &ref) == errSecSuccess,
              let d = ref as? Data else { return nil }
        return String(data: d, encoding: .utf8)
    }

    static func deletePassword(tag: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "com.rez.vpn.password",
            kSecAttrAccount as String: tag,
        ]
        SecItemDelete(query as CFDictionary)
    }
}
