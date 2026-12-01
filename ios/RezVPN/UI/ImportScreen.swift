/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import SwiftUI
import UniformTypeIdentifiers
import AVFoundation

/// Import flow of the Android ImportScreen.kt: read a .sswan file (document
/// picker, "Open in", QR or subscription link), show the parsed profile and
/// ask for the EAP credentials when needed.
struct ImportScreen: View {
    enum Source: Equatable {
        case file(URL)          // security scoped .sswan file
        case text(String, name: String?)  // already fetched (QR / link)
    }

    let source: Source
    var onClose: () -> Void

    @EnvironmentObject var vpn: VpnManager
    @State private var loading = true
    @State private var errorText: String? = nil
    @State private var exists = false
    @State private var sharedSecretNotice = false

    @State private var parsed: ParsedProfile? = nil
    @State private var name = ""
    @State private var server = ""
    @State private var type = ""
    @State private var json: [String: Any]? = nil
    @State private var location: ServerLocation? = nil
    @State private var locating = false

    @State private var showUserPass = false
    @State private var username = ""
    @State private var usernameLocked = false
    @State private var usernameError: String? = nil
    @State private var password = ""
    @State private var passwordLocked = false
    @State private var passwordFromPage = false

    @State private var needsUserCert = false
    @State private var showRemoteCert = false
    @State private var remoteCertTitle = ""
    @State private var remoteCertSubtitle = ""

    @State private var importing = false
    @State private var locationTick = 0

    var canImport: Bool {
        parsed != nil && !importing && (!showUserPass || (!username.isEmpty && (!password.isEmpty || passwordLocked)))
    }

    var body: some View {
        VStack(spacing: 0) {
            FormTopBar(title: "Import profile", onClose: onClose)
            if loading {
                VStack(spacing: 14) {
                    RezSpinner(size: 34)
                    Text("Reading profile\u{2026}").rez(13, .regular, RezColors.muted)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let err = errorText {
                VStack(spacing: 0) {
                    RezNotice(text: err, error: true).padding(20)
                    Spacer()
                    RezSecondaryButton(text: "Close", onClick: onClose)
                        .padding(20)
                }
            } else {
                form
            }
        }
        .background(RezColors.background)
        .onAppear(perform: load)
    }

    // MARK: form

    private var form: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    HStack(spacing: 14) {
                        RezLogo(size: 44)
                        VStack(alignment: .leading, spacing: 0) {
                            Text("New VPN profile").rez(21, .medium, RezColors.ink)
                            Text("Check the details from your VPN provider, then import.")
                                .rez(12, .regular, RezColors.muted).padding(.top, 3)
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(EdgeInsets(top: 10, leading: 18, bottom: 16, trailing: 18))

                    GlassCard {
                        HStack(alignment: .center, spacing: 0) {
                            VStack(alignment: .leading, spacing: 0) {
                                FieldLabel(text: "Profile")
                                Spacer().frame(height: 4)
                                Text(name).rez(20, .medium, RezColors.ink).lineLimit(2)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            Text("IKEv2")
                                .rez(11, .semibold, RezColors.teal, 0.06)
                                .padding(EdgeInsets(top: 5, leading: 10, bottom: 5, trailing: 10))
                                .background(RezColors.tealAlpha(0x1F), in: RoundedRectangle(cornerRadius: 10))
                                .overlay(RoundedRectangle(cornerRadius: 10).stroke(RezColors.tealAlpha(0x55), lineWidth: 1))
                        }
                        Spacer().frame(height: 10)
                        Rectangle().fill(RezColors.line).frame(height: 1)
                        Spacer().frame(height: 4)
                        InfoRow(vector: RezFormVectors.server, label: "Server", value: server)
                        InfoRow(vector: RezVectors.Pin, label: "Location",
                                value: locationLabel ?? (locating ? "Locating server\u{2026}" : "Unknown"),
                                valueColor: location != nil ? RezColors.ink : RezColors.muted2,
                                trailing: locating ? AnyView(RezSpinner(size: 18)) : nil)
                        InfoRow(vector: RezVectors.Shield, label: "Type", value: type)
                    }

                    if exists {
                        RezNotice(text: "A profile with this ID already exists. Importing will replace it.")
                            .padding(.top, 12)
                    }
                    if sharedSecretNotice {
                        RezNotice(text: "This profile contains a stored password. Only import profiles from providers you trust.")
                            .padding(.top, 12)
                    }

                    if showUserPass {
                        GlassCard {
                            Text("Sign in").rez(15, .medium, RezColors.ink)
                            Spacer().frame(height: 14)
                            RezTextField(value: $username, label: "Username",
                                         placeholder: "Username", vector: RezFormVectors.user,
                                         locked: usernameLocked, error: usernameError)
                            Spacer().frame(height: 14)
                            RezTextField(value: $password, label: "Password (optional)",
                                         placeholder: "Password", vector: RezFormVectors.lock,
                                         password: true, locked: passwordLocked,
                                         helper: passwordHelper)
                        }
                        .padding(.top, 14)
                    }

                    if needsUserCert {
                        RezNotice(text: "This profile needs a user certificate. iOS apps cannot install "
                            + "client certificates; import the PKCS#12 via Settings > General > VPN & Device "
                            + "Management, or use a username/password profile instead.", error: true)
                            .padding(.top, 14)
                    }

                    if showRemoteCert {
                        GlassCard {
                            Text("Certificates").rez(15, .medium, RezColors.ink)
                            Spacer().frame(height: 8)
                            InfoRow(vector: RezVectors.Shield, label: "Server certificate",
                                    value: remoteCertTitle + (remoteCertSubtitle.isEmpty ? "" : "\n\(remoteCertSubtitle)"))
                        }
                        .padding(.top, 14)
                    }

                    Spacer().frame(height: 20)
                }
                .padding(.horizontal, 18)
            }

            VStack(spacing: 0) {
                RezPrimaryButton(text: importing ? "Importing\u{2026}" : "Import",
                                 enabled: canImport, vector: RezVectors.Import, onClick: doImport)
                HStack {
                    RezTextButton(text: "Cancel", onClick: onClose)
                }
                .frame(maxWidth: .infinity)
            }
            .padding(EdgeInsets(top: 12, leading: 18, bottom: 12, trailing: 18))
        }
    }

    private var passwordHelper: String {
        if passwordLocked { return "Provided by the profile" }
        if passwordFromPage && !password.isEmpty { return "Filled in from your subscription page" }
        return "Leave empty to enter it when connecting"
    }

    private var locationLabel: String? {
        guard let l = location else { return nil }
        if l.countryOnly || (l.country ?? "").isEmpty || l.country == l.city { return l.city }
        return "\(l.city), \(l.country ?? "")"
    }

    // MARK: load

    private func load() {
        DispatchQueue.global(qos: .userInitiated).async {
            switch source {
            case .file(let url):
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                guard let text = try? String(contentsOf: url, encoding: .utf8) else {
                    DispatchQueue.main.async {
                        loading = false
                        errorText = "The file could not be read. Import a .sswan profile file."
                    }
                    return
                }
                apply(text: text, nameHint: url.deletingPathExtension().lastPathComponent)
            case .text(let text, let nameHint):
                apply(text: text, nameHint: nameHint)
            }
        }
    }

    private func apply(text: String, nameHint: String?) {
        var obj: [String: Any]
        do {
            guard let data = text.data(using: .utf8),
                  let o = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                throw RezMessage(text: "This is not a valid profile file. Import a .sswan profile file.")
            }
            obj = o
            let p = try SswanImporter.parse(obj)
            DispatchQueue.main.async {
                parsed = p
                name = p.profile.name.isEmpty ? (nameHint ?? "VPN profile") : p.profile.name
                server = p.profile.gateway
                type = p.profile.typeLabel
                json = obj
                exists = ProfileStore.shared.profile(uuid: p.profile.uuid) != nil
                sharedSecretNotice = (p.profile.passwordTag != nil && p.json["local"] != nil)
                needsUserCert = p.needsUserCert
                showUserPass = p.profile.usesUserPass
                passwordLocked = (p.profile.passwordTag != nil)
                passwordFromPage = false
                username = p.profile.username
                usernameLocked = !p.profile.username.isEmpty
                password = p.profile.passwordTag.flatMap { KeychainStore.loadPassword(tag: $0) } ?? ""
                if let cert = p.caCertDER {
                    showRemoteCert = true
                    remoteCertTitle = p.profile.caIssuerCN ?? "CA certificate"
                    remoteCertSubtitle = "\(cert.count) bytes"
                }
                loading = false
                locate()
            }
        } catch let e as RezMessage {
            DispatchQueue.main.async {
                loading = false
                errorText = e.text
            }
        } catch {
            DispatchQueue.main.async {
                loading = false
                errorText = "This is not a valid profile file. Import a .sswan profile file."
            }
        }
    }

    /// location from the profile, otherwise GeoIP of the server
    private func locate() {
        guard let server = server.isEmpty ? nil : server, let json = json else { return }
        if let own = ProfileLocations.fromProfile(json: json, name: name, gateway: server) {
            location = own
            return
        }
        location = GeoIp.cached(host: server)
        if location == nil || location?.countryOnly == true {
            locating = true
            DispatchQueue.global(qos: .userInitiated).async {
                let found = GeoIp.lookup(host: server, force: true)
                DispatchQueue.main.async {
                    if let f = found { location = f }
                    locating = false
                }
            }
        }
    }

    // MARK: import

    private func doImport() {
        guard let p = parsed else { return }
        importing = true
        let pagePassword = password.isEmpty ? nil : password
        DispatchQueue.global(qos: .userInitiated).async {
            do {
                var profile = try SswanImporter.save(p, pagePassword: pagePassword, existing: nil)
                // keep the manually edited username/password if the user changed them
                if p.profile.usesUserPass {
                    profile.username = username
                    if !password.isEmpty {
                        KeychainStore.savePassword(password, tag: profile.uuid)
                        profile.passwordTag = profile.uuid
                    }
                }
                profile.name = name
                ProfileStore.shared.saveProfile(profile)
                ProfileLocations.recordImport(uuid: profile.uuid, name: profile.name,
                                              gateway: profile.gateway, json: p.json)
                DispatchQueue.main.async {
                    importing = false
                    vpn.reloadProfiles()
                    vpn.select(profile.uuid)
                    onClose()
                }
            } catch let e as RezMessage {
                DispatchQueue.main.async {
                    importing = false
                    errorText = e.text
                }
            } catch {
                DispatchQueue.main.async {
                    importing = false
                    errorText = "The profile could not be imported"
                }
            }
        }
    }
}

// MARK: - import actions (ImportActions of RezActivity.kt)

struct ImportActions {
    var openFile: () -> Void
    var scanQr: () -> Void
    var enterLink: () -> Void
    var addManual: () -> Void
}

/// Hosts the document picker (.sswan files) and the link dialog content.
struct SswanFilePicker: UIViewControllerRepresentable {
    var onText: (String, String) -> Void
    var onError: (String) -> Void

    static var sswanType: UTType {
        UTType(filenameExtension: "sswan") ?? UTType.data
    }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [Self.sswanType], asCopy: true)
        picker.allowsMultipleSelection = false
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(onText: onText, onError: onError) }

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onText: (String, String) -> Void
        let onError: (String) -> Void
        init(onText: @escaping (String, String) -> Void, onError: @escaping (String) -> Void) {
            self.onText = onText
            self.onError = onError
        }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            guard let url = urls.first else { return }
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            if let text = try? String(contentsOf: url, encoding: .utf8) {
                onText(text, url.deletingPathExtension().lastPathComponent)
            } else {
                onError("The file could not be read. Import a .sswan profile file.")
            }
        }
    }
}

// MARK: - link dialog (ImportActions.enterLink)

struct LinkDialog: View {
    var onDismiss: () -> Void
    var onDone: (String) -> Void   // called with the toast/result message

    @State private var url = ""
    @State private var busy = false
    @State private var error: String? = nil

    var body: some View {
        RezDialog(title: "Subscription link",
                  dismissText: busy ? nil : "Cancel",
                  confirmText: busy ? "Adding\u{2026}" : "Add",
                  confirmEnabled: !busy && !url.trimmingCharacters(in: .whitespaces).isEmpty,
                  onDismiss: onDismiss,
                  onConfirm: submit) {
            RezTextField(value: $url, label: "Link", placeholder: "https://host/s/token",
                         error: error, keyboard: .URL)
        }
    }

    private func submit() {
        let clean = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let u = URL(string: clean), let scheme = u.scheme?.lowercased(),
              scheme == "http" || scheme == "https", u.host != nil else {
            error = "Enter a valid http(s) link"
            return
        }
        busy = true
        DispatchQueue.global(qos: .userInitiated).async {
            let result = Subscriptions.add(url: clean)
            DispatchQueue.main.async {
                busy = false
                switch result {
                case .ok(let sub, let added, let updated, let removed, let skipped):
                    onDismiss()
                    onDone(SubscriptionsBridge.summary(name: sub.name, added: added, updated: updated, removed: removed, skipped: skipped))
                case .needsImportScreen(let link):
                    onDismiss()
                    onDone("PROFILE_LINK::\(link)")
                case .failed(let message):
                    error = message
                }
            }
        }
    }
}

enum SubscriptionsBridge {
    static func summary(name: String, added: Int, updated: Int, removed: Int, skipped: Int) -> String {
        var parts: [String] = []
        if added > 0 { parts.append("\(added) added") }
        if updated > 0 { parts.append("\(updated) updated") }
        if removed > 0 { parts.append("\(removed) removed") }
        if skipped > 0 { parts.append("\(skipped) skipped") }
        return name + ": " + (parts.isEmpty ? "up to date" : parts.joined(separator: ", "))
    }
}

// MARK: - QR scanning (AVFoundation), like ScanQrActivity of Android

struct QrScanner: UIViewControllerRepresentable {
    var onText: (String) -> Void
    var onError: (String) -> Void

    func makeUIViewController(context: Context) -> QrScannerController {
        let c = QrScannerController()
        c.onText = onText
        c.onError = onError
        return c
    }

    func updateUIViewController(_ uiViewController: QrScannerController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject {
        var parent: QrScanner
        init(_ parent: QrScanner) { self.parent = parent }
    }
}

final class QrScannerController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onText: ((String) -> Void)?
    var onError: ((String) -> Void)?
    private var session: AVCaptureSession?
    private var previewLayer: AVCaptureVideoPreviewLayer?

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        let session = AVCaptureSession()
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            onError?("Camera is not available on this device")
            return
        }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else {
            onError?("Camera is not available on this device")
            return
        }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]
        previewLayer = AVCaptureVideoPreviewLayer(session: session)
        previewLayer?.frame = view.bounds
        previewLayer?.videoGravity = .resizeAspectFill
        view.layer.addSublayer(previewLayer!)
        self.session = session
        DispatchQueue.global(qos: .userInitiated).async { session.startRunning() }
        // cancel button
        let cancel = UIButton(type: .system)
        cancel.setTitle("Cancel", for: .normal)
        cancel.setTitleColor(.white, for: .normal)
        cancel.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        cancel.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(cancel)
        NSLayoutConstraint.activate([
            cancel.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -16),
            cancel.centerXAnchor.constraint(equalTo: view.centerXAnchor),
        ])
    }

    @objc private func cancelTapped() {
        onText?("")   // empty string = cancelled
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        session?.stopRunning()
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput,
                        didOutput metadataObjects: [AVMetadataObject],
                        from connection: AVCaptureConnection) {
        if let obj = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
           obj.type == .qr, let value = obj.stringValue, !value.isEmpty {
            session?.stopRunning()
            onText?(value)
        }
    }
}
