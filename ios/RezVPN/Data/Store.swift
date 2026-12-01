/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation

/// Notification posted whenever profiles or subscriptions change (the
/// VPN_PROFILES_CHANGED broadcast of Android).
extension Notification.Name {
    static let rezProfilesChanged = Notification.Name("com.rez.vpn.PROFILES_CHANGED")
    /// userInfo["select"]: uuid of the profile to select (subscriptions add/update)
    static let rezProfilesSingle = "com.rez.vpn.PROFILES_SINGLE"
}

/// a saved subscription link (Subscriptions.kt Subscription)
struct SubscriptionEntry: Identifiable, Equatable {
    let uuid: String
    let url: String
    var name: String
    var profileIds: [String]
    /// epoch seconds of the last successful update, nil = never
    var updatedAt: Double?
    var lastError: String?

    var id: String { uuid }

    var updatedDisplay: String {
        guard let t = updatedAt else { return "never" }
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd HH:mm"
        return f.string(from: Date(timeIntervalSince1970: t))
    }
}

/// Profile + subscription storage (VpnProfileSource + Subscriptions of
/// Android).  Everything is persisted as JSON in Application Support.
final class ProfileStore {
    static let shared = ProfileStore()

    /// all profiles, subscriptions last update first (insert order)
    private(set) var profiles: [VpnProfile] = []
    private(set) var subscriptions: [SubscriptionEntry] = []

    private let prefs = Prefs(name: "rez_subscriptions")
    private let profilesURL: URL
    private let lock = NSLock()

    private init() {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("RezVPN", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        profilesURL = dir.appendingPathComponent("profiles.json")
        load()
    }

    // MARK: - profiles

    func profile(uuid: String) -> VpnProfile? {
        lock.lock(); defer { lock.unlock() }
        return profiles.first { $0.uuid == uuid }
    }

    func profilesOfSubscription(_ subId: String) -> [VpnProfile] {
        lock.lock(); defer { lock.unlock() }
        guard let sub = subscriptions.first(where: { $0.uuid == subId }) else { return [] }
        return sub.profileIds.compactMap { id in profiles.first { $0.uuid == id } }
    }

    func standaloneProfiles() -> [VpnProfile] {
        lock.lock(); defer { lock.unlock() }
        let owned = Set(subscriptions.flatMap { $0.profileIds })
        return profiles.filter { !owned.contains($0.uuid) }
    }

    /// insert or replace; posts rezProfilesChanged
    func saveProfile(_ profile: VpnProfile) {
        lock.lock()
        if let i = profiles.firstIndex(where: { $0.uuid == profile.uuid }) {
            profiles[i] = profile
        } else {
            profiles.append(profile)
        }
        flushProfilesLocked()
        lock.unlock()
        notify(select: nil)
    }

    func deleteProfile(uuid: String) {
        lock.lock()
        profiles.removeAll { $0.uuid == uuid }
        flushProfilesLocked()
        lock.unlock()
        KeychainStore.deletePassword(tag: uuid)
        ProfileLocations.forget(uuid)
        notify(select: nil)
    }

    // MARK: - subscriptions

    func subscription(uuid: String) -> SubscriptionEntry? {
        lock.lock(); defer { lock.unlock() }
        return subscriptions.first { $0.uuid == uuid }
    }

    /// subscription that owns a profile, if any
    func ownerOf(uuid: String) -> SubscriptionEntry? {
        lock.lock(); defer { lock.unlock() }
        return subscriptions.first { $0.profileIds.contains(uuid) }
    }

    func ownerCount(uuid: String) -> Int {
        lock.lock(); defer { lock.unlock() }
        return subscriptions.filter { $0.profileIds.contains(uuid) }.count
    }

    func saveSubscription(_ sub: SubscriptionEntry) {
        lock.lock()
        if let i = subscriptions.firstIndex(where: { $0.uuid == sub.uuid }) {
            subscriptions[i] = sub
        } else {
            subscriptions.append(sub)
        }
        flushSubsLocked()
        lock.unlock()
    }

    func deleteSubscription(uuid: String) {
        lock.lock()
        subscriptions.removeAll { $0.uuid == uuid }
        flushSubsLocked()
        lock.unlock()
    }

    // MARK: - persistence

    private func flushProfilesLocked() {
        let arr = profiles.map { p -> [String: Any] in
            var o: [String: Any] = [
                "uuid": p.uuid, "name": p.name, "gateway": p.gateway, "type": p.type,
                "username": p.username, "local.id": p.localId, "remote.id": p.remoteId,
                "port": p.port, "imported": p.imported,
            ]
            if let ca = p.caIssuerCN { o["ca.cn"] = ca }
            if let tag = p.passwordTag { o["password.tag"] = tag }
            return o
        }
        if JSONSerialization.isValidJSONObject(arr),
           let data = try? JSONSerialization.data(withJSONObject: arr, options: [.sortedKeys]) {
            try? data.write(to: profilesURL, options: .atomic)
        }
    }

    private func flushSubsLocked() {
        let arr = subscriptions.map { s -> [String: Any] in
            [
                "id": s.uuid, "name": s.name, "url": s.url,
                "updated": s.updatedAt ?? NSNull(),
                "profiles": s.profileIds,
                "error": s.lastError ?? NSNull(),
            ]
        }
        if JSONSerialization.isValidJSONObject(arr),
           let data = try? JSONSerialization.data(withJSONObject: arr, options: [.sortedKeys]),
           let text = String(data: data, encoding: .utf8) {
            prefs.setString("list", text)
        }
    }

    private func load() {
        if let data = try? Data(contentsOf: profilesURL),
           let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] {
            profiles = arr.compactMap { o in
                guard let uuid = o["uuid"] as? String,
                      let name = o["name"] as? String,
                      let gateway = o["gateway"] as? String,
                      let type = o["type"] as? String else {
                    return nil
                }
                return VpnProfile(
                    uuid: uuid, name: name, gateway: gateway, type: type,
                    username: o["username"] as? String ?? "",
                    localId: o["local.id"] as? String ?? "",
                    remoteId: o["remote.id"] as? String ?? "",
                    caIssuerCN: o["ca.cn"] as? String,
                    port: (o["port"] as? NSNumber)?.intValue ?? 500,
                    passwordTag: o["password.tag"] as? String,
                    imported: (o["imported"] as? NSNumber)?.boolValue ?? false
                )
            }
        }
        if let text = prefs.string("list"),
           let data = text.data(using: .utf8),
           let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] {
            subscriptions = arr.compactMap { o in
                guard let id = o["id"] as? String, let url = o["url"] as? String else { return nil }
                return SubscriptionEntry(
                    uuid: id,
                    url: url,
                    name: o["name"] as? String ?? "Subscription",
                    profileIds: o["profiles"] as? [String] ?? [],
                    updatedAt: (o["updated"] as? NSNumber)?.doubleValue,
                    lastError: o["error"] as? String
                )
            }
        }
    }

    private func notify(select: String?) {
        var info: [AnyHashable: Any] = [:]
        if let select = select { info[Notification.Name.rezProfilesSingle] = select }
        NotificationCenter.default.post(name: .rezProfilesChanged, object: nil, userInfo: info)
    }

    /// post the changed notification with a profile to select (subscriptions)
    func notifySelect(_ uuid: String?) {
        notify(select: uuid)
    }
}

/// Subscription groups, like V2rayNG / Vtrust: a link is saved, its profiles
/// are imported and listed under it, and "Update" fetches the link again and
/// replaces the group's profiles (same UUID = updated in place, so the user's
/// selection stays; profiles no longer listed are removed).  (Subscriptions.kt)
enum Subscriptions {
    enum Result {
        case ok(subscription: SubscriptionEntry, added: Int, updated: Int, removed: Int, skipped: Int)
        /// the profile needs the interactive import (user certificate)
        case needsImportScreen(url: String)
        case failed(message: String)
    }

    static var busy: Set<String> = []
    private static let busyLock = NSLock()

    static func isoNow() -> String {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd'T'HH:mm:ssXXX"
        f.locale = Locale(identifier: "en_US_POSIX")
        return f.string(from: Date())
    }

    /// add a new subscription link (or refresh it if the same link exists) —
    /// blocking; run from a background task.
    static func add(url: String) -> Result {
        let clean = url.trimmingCharacters(in: .whitespacesAndNewlines)
        if let existing = ProfileStore.shared.subscriptions.first(where: { $0.url == clean }) {
            return update(id: existing.uuid)
        }
        let name = URL(string: clean)?.host ?? "Subscription"
        let sub = SubscriptionEntry(uuid: UUID().uuidString, url: clean, name: name.isEmpty ? "Subscription" : name,
                                    profileIds: [], updatedAt: nil, lastError: nil)
        return run(sub, isNew: true)
    }

    static func update(id: String) -> Result {
        guard let sub = ProfileStore.shared.subscription(uuid: id) else {
            return .failed(message: "Subscription not found")
        }
        return run(sub, isNew: false)
    }

    /// update every subscription one after another, returns the failures
    static func updateAll() -> [(SubscriptionEntry, String)] {
        var failed: [(SubscriptionEntry, String)] = []
        for s in ProfileStore.shared.subscriptions {
            if case .failed(let message) = update(id: s.uuid) {
                failed.append((s, message))
            }
        }
        return failed
    }

    /// remove the subscription and its profiles (except the one in use)
    static func remove(id: String, activeUuid: String?) {
        guard let sub = ProfileStore.shared.subscription(uuid: id) else { return }
        for uuid in sub.profileIds where uuid != activeUuid {
            ProfileStore.shared.deleteProfile(uuid: uuid)
        }
        ProfileStore.shared.deleteSubscription(uuid: id)
    }

    // MARK: - internals

    private static func run(_ sub: SubscriptionEntry, isNew: Bool) -> Result {
        busyLock.lock()
        busy.insert(sub.uuid)
        busyLock.unlock()
        defer {
            busyLock.lock()
            busy.remove(sub.uuid)
            busyLock.unlock()
        }
        let result = fetchAndImport(sub, isNew: isNew)
        if case .ok(let done, _, _, _, _) = result {
            ProfileStore.shared.saveSubscription(done)
            let select = isNew ? done.profileIds.first : nil
            ProfileStore.shared.notifySelect(select)
        }
        return result
    }

    private static func fetchAndImport(_ sub: SubscriptionEntry, isNew: Bool) -> Result {
        let set: SubscriptionLink.LoadedSet
        do {
            set = try SubscriptionLink.loadAll(sub.url)
        } catch let e as SubscriptionError {
            return failed(sub, isNew: isNew, message: e.message)
        } catch {
            return failed(sub, isNew: isNew, message: "Could not download the subscription (network error)")
        }

        var parsed: [ParsedProfile] = []
        var skipped = 0
        var needsCert = false
        var firstError: String?
        for text in set.profiles {
            guard let data = text.data(using: .utf8),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                skipped += 1
                continue
            }
            do {
                let p = try SswanImporter.parse(obj)
                if p.needsUserCert {
                    needsCert = true
                    skipped += 1
                    continue
                }
                parsed.append(p)
            } catch let e as RezMessage {
                skipped += 1
                if firstError == nil { firstError = e.text }
            } catch {
                skipped += 1
            }
        }
        if parsed.isEmpty {
            if needsCert && isNew && set.profiles.count == 1 {
                return .needsImportScreen(url: sub.url)
            }
            let msg: String
            if needsCert {
                msg = "These profiles need a user certificate; import the .sswan file instead"
            } else if set.profiles.isEmpty {
                msg = "The subscription has no profiles"
            } else {
                msg = "The subscription contains no valid profile" + (firstError.map { " (\($0))" } ?? "")
            }
            return failed(sub, isNew: isNew, message: msg)
        }

        let store = ProfileStore.shared
        var uuids: [String] = []
        var added = 0
        var updated = 0
        for p in parsed {
            let before = store.profile(uuid: p.profile.uuid) != nil
            guard let existing = store.profile(uuid: p.profile.uuid) else {
                if let saved = try? SswanImporter.save(p, pagePassword: set.password, existing: nil) {
                    store.saveProfile(saved)
                    recordImport(saved, json: p.json)
                    uuids.append(saved.uuid)
                    added += 1
                } else {
                    skipped += 1
                }
                continue
            }
            if let saved = try? SswanImporter.save(p, pagePassword: set.password, existing: existing) {
                store.saveProfile(saved)
                recordImport(saved, json: p.json)
                if !uuids.contains(saved.uuid) { uuids.append(saved.uuid) }
                updated += 1
            } else {
                skipped += 1
            }
        }
        if uuids.isEmpty {
            return failed(sub, isNew: isNew, message: "The subscription contains no valid profile")
        }

        // profiles that disappeared from the link are removed (never the one in use)
        let gone = sub.profileIds.filter { !uuids.contains($0) && store.ownerCount(uuid: $0) <= 1 }
        let active = VpnManager.shared.activeUuid
        let removable = gone.filter { $0 != active }
        for uuid in removable {
            store.deleteProfile(uuid: uuid)
        }
        let kept = gone.filter { $0 == active }
        let name = set.name?.trimmingCharacters(in: .whitespaces).isEmpty == false ? set.name! : sub.name
        let done = SubscriptionEntry(uuid: sub.uuid, url: sub.url, name: name,
                                     profileIds: uuids + kept, updatedAt: Date().timeIntervalSince1970,
                                     lastError: nil)
        return .ok(subscription: done, added: added, updated: updated, removed: removable.count, skipped: skipped)
    }

    private static func recordImport(_ profile: VpnProfile, json: [String: Any]) {
        ProfileLocations.recordImport(uuid: profile.uuid, name: profile.name,
                                      gateway: profile.gateway, json: json)
    }

    private static func failed(_ sub: SubscriptionEntry, isNew: Bool, message: String) -> Result {
        if !isNew {
            ProfileStore.shared.saveSubscription(
                SubscriptionEntry(uuid: sub.uuid, url: sub.url, name: sub.name,
                                  profileIds: sub.profileIds, updatedAt: sub.updatedAt,
                                  lastError: message)
            )
        }
        return .failed(message: message)
    }
}
