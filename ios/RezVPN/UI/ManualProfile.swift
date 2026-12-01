/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import SwiftUI

/// Manual profile entry (RezManualProfileActivity.kt ManualScreen): IKEv2 with
/// username and password, stored as an app-side profile.
struct ManualProfileScreen: View {
    var onClose: () -> Void

    @EnvironmentObject var vpn: VpnManager
    @State private var name = ""
    @State private var server = ""
    @State private var username = ""
    @State private var password = ""
    @State private var serverError: String? = nil
    @State private var userError: String? = nil
    @State private var saving = false

    var body: some View {
        VStack(spacing: 0) {
            FormTopBar(title: "Add profile", onClose: onClose)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(spacing: 14) {
                        RezLogo(size: 44)
                        VStack(alignment: .leading, spacing: 0) {
                            Text("Manual profile").rez(21, .medium, RezColors.ink)
                            Text("IKEv2 with username and password.")
                                .rez(12, .regular, RezColors.muted).padding(.top, 3)
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(EdgeInsets(top: 10, leading: 18, bottom: 16, trailing: 18))

                    GlassCard {
                        FieldLabel(text: "Server")
                        Spacer().frame(height: 12)
                        RezTextField(value: Binding(get: { server }, set: { server = $0.trimmingCharacters(in: .whitespaces); serverError = nil }),
                                     label: "Server address", placeholder: "vpn.example.com",
                                     vector: RezFormVectors.server, error: serverError, keyboard: .URL)
                        Spacer().frame(height: 14)
                        RezTextField(value: $name, label: "Profile name (optional)",
                                     placeholder: "Defaults to the server address", vector: RezVectors.Route)
                    }
                    Spacer().frame(height: 14)
                    GlassCard {
                        FieldLabel(text: "Sign in")
                        Spacer().frame(height: 12)
                        RezTextField(value: Binding(get: { username }, set: { username = $0; userError = nil }),
                                     label: "Username", placeholder: "Username",
                                     vector: RezFormVectors.user, error: userError)
                        Spacer().frame(height: 14)
                        RezTextField(value: $password, label: "Password (optional)",
                                     placeholder: "Password", vector: RezFormVectors.lock, password: true,
                                     helper: "Leave empty to enter it when connecting")
                    }
                    Spacer().frame(height: 16)
                }
                .padding(.horizontal, 18)
            }
            VStack(spacing: 0) {
                RezPrimaryButton(text: saving ? "Saving\u{2026}" : "Save profile",
                                 enabled: !saving,
                                 vector: RezFormVectors.formCheck, onClick: save)
            }
            .padding(EdgeInsets(top: 12, leading: 18, bottom: 12, trailing: 18))
        }
        .background(RezColors.background)
    }

    private func save() {
        var ok = true
        if server.trimmingCharacters(in: .whitespaces).isEmpty {
            serverError = "Enter the server address"
            ok = false
        }
        if username.trimmingCharacters(in: .whitespaces).isEmpty {
            userError = "Enter your username"
            ok = false
        }
        guard ok else { return }
        saving = true
        let n = name.trimmingCharacters(in: .whitespaces)
        let gateway = server.trimmingCharacters(in: .whitespaces)
        let user = username.trimmingCharacters(in: .whitespaces)
        let pw = password.trimmingCharacters(in: .whitespaces)
        DispatchQueue.global(qos: .userInitiated).async {
            var profile = VpnProfile(
                uuid: UUID().uuidString.lowercased(),
                name: n.isEmpty ? gateway : n,
                gateway: gateway,
                type: "ikev2-eap",
                username: user,
                localId: "",
                remoteId: gateway,
                caIssuerCN: nil,
                port: 500,
                passwordTag: nil,
                imported: false
            )
            if !pw.isEmpty {
                KeychainStore.savePassword(pw, tag: profile.uuid)
                profile.passwordTag = profile.uuid
            }
            ProfileStore.shared.saveProfile(profile)
            DispatchQueue.main.async {
                saving = false
                vpn.reloadProfiles()
                vpn.select(profile.uuid)
                onClose()
            }
        }
    }
}
