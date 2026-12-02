/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.security.KeyChain
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.strongswan.android.data.VpnProfile
import org.strongswan.android.data.VpnProfileDataSource
import org.strongswan.android.data.VpnProfileSource
import org.strongswan.android.data.VpnType
import org.strongswan.android.logic.TrustedCertificateManager
import org.strongswan.android.rez.data.VpnRepository
import org.strongswan.android.rez.ui.ChoiceChips
import org.strongswan.android.rez.ui.FieldLabel
import org.strongswan.android.rez.ui.FormTopBar
import org.strongswan.android.rez.ui.GlassCard
import org.strongswan.android.rez.ui.Logo
import org.strongswan.android.rez.ui.PickerRow
import org.strongswan.android.rez.ui.RezColors
import org.strongswan.android.rez.ui.RezFormIcons
import org.strongswan.android.rez.ui.RezIcon
import org.strongswan.android.rez.ui.RezIcons
import org.strongswan.android.rez.ui.RezPrimaryButton
import org.strongswan.android.rez.ui.RezScreenBackground
import org.strongswan.android.rez.ui.RezSheet
import org.strongswan.android.rez.ui.RezSnackbar
import org.strongswan.android.rez.ui.RezSpinner
import org.strongswan.android.rez.ui.RezTextField
import org.strongswan.android.rez.ui.RezTheme
import org.strongswan.android.rez.ui.SwitchRow
import org.strongswan.android.rez.ui.rezText
import org.strongswan.android.security.TrustedCertificateEntry
import org.strongswan.android.utils.Constants
import java.util.UUID

/**
 * One REZ screen to add or edit a VPN profile.  The basic fields cover the
 * common case; "Advanced settings" expands every other profile option in
 * place (no other editor is ever opened).  Edit: pass KEY_UUID.
 */
class RezManualProfileActivity : ComponentActivity() {
    private var userCertCallback: ((String?) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        val uuid = intent.getStringExtra(VpnProfileDataSource.KEY_UUID)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val existing = uuid?.let { id ->
            val src = VpnProfileSource(this)
            try {
                src.open(); src.getVpnProfile(id)
            } finally {
                src.close()
            }
        }
        if (uuid != null && existing == null) {
            finish()
            return
        }
        setContent { RezTheme { ProfileScreen(existing) } }
    }

    private class Form(p: VpnProfile?) {
        var name by mutableStateOf(p?.name ?: "")
        var server by mutableStateOf(p?.gateway ?: "")
        var type by mutableStateOf(p?.vpnType ?: VpnType.IKEV2_EAP)
        var username by mutableStateOf(p?.username ?: "")
        var password by mutableStateOf(p?.password ?: "")
        var userCert by mutableStateOf(p?.userCertificateAlias)
        var caAuto by mutableStateOf(p?.certificateAlias == null)
        var caAlias by mutableStateOf(p?.certificateAlias)
        var remoteId by mutableStateOf(p?.remoteId ?: "")
        var localId by mutableStateOf(p?.localId ?: "")
        var port by mutableStateOf(p?.port?.toString() ?: "")
        var mtu by mutableStateOf(p?.mtu?.toString() ?: "")
        var keepalive by mutableStateOf(p?.natKeepAlive?.toString() ?: "")
        var dns by mutableStateOf(p?.dnsServers ?: "")
        var included by mutableStateOf(p?.includedSubnets ?: "")
        var excluded by mutableStateOf(p?.excludedSubnets ?: "")
        private val st = p?.splitTunneling ?: 0
        var blockV4 by mutableStateOf(st and VpnProfile.SPLIT_TUNNELING_BLOCK_IPV4 != 0)
        var blockV6 by mutableStateOf(st and VpnProfile.SPLIT_TUNNELING_BLOCK_IPV6 != 0)
        var appsMode by mutableStateOf(p?.selectedAppsHandling ?: VpnProfile.SelectedAppsHandling.SELECTED_APPS_DISABLE)
        val apps = mutableStateListOf<String>().apply { p?.selectedAppsSet?.let { addAll(it) } }
        var proxyHost by mutableStateOf(p?.proxyHost ?: "")
        var proxyPort by mutableStateOf(p?.proxyPort?.toString() ?: "")
        var proxyExcl by mutableStateOf(p?.proxyExclusions ?: "")
        var ike by mutableStateOf(p?.ikeProposal ?: "")
        var esp by mutableStateOf(p?.espProposal ?: "")
        private val fl = p?.flags ?: 0
        var certReq by mutableStateOf(fl and VpnProfile.FLAGS_SUPPRESS_CERT_REQS == 0)
        var useCrl by mutableStateOf(fl and VpnProfile.FLAGS_DISABLE_CRL == 0)
        var useOcsp by mutableStateOf(fl and VpnProfile.FLAGS_DISABLE_OCSP == 0)
        var strict by mutableStateOf(fl and VpnProfile.FLAGS_STRICT_REVOCATION != 0)
        var rsaPss by mutableStateOf(fl and VpnProfile.FLAGS_RSA_PSS != 0)
        var ipv6Transport by mutableStateOf(fl and VpnProfile.FLAGS_IPv6_TRANSPORT != 0)

        /** advanced opens by itself when the profile already uses any advanced option */
        val usesAdvanced = p != null && (p.vpnType != VpnType.IKEV2_EAP || p.certificateAlias != null || !p.remoteId.isNullOrEmpty() ||
            !p.localId.isNullOrEmpty() || p.port != null || p.mtu != null || p.natKeepAlive != null || !p.dnsServers.isNullOrEmpty() ||
            !p.includedSubnets.isNullOrEmpty() || !p.excludedSubnets.isNullOrEmpty() || st != 0 || fl != 0 ||
            p.selectedAppsHandling != VpnProfile.SelectedAppsHandling.SELECTED_APPS_DISABLE || !p.proxyHost.isNullOrEmpty() ||
            !p.ikeProposal.isNullOrEmpty() || !p.espProposal.isNullOrEmpty())
    }

    @Composable
    private fun ProfileScreen(existing: VpnProfile?) {
        val f = remember { Form(existing) }
        var advanced by rememberSaveable { mutableStateOf(f.usesAdvanced) }
        val errors = remember { mutableStateOf(mapOf<String, String>()) }
        var showCa by remember { mutableStateOf(false) }
        var showApps by remember { mutableStateOf(false) }
        var snack by remember { mutableStateOf<String?>(null) }
        fun err(k: String) = errors.value[k]
        fun clear(k: String) { if (k in errors.value) errors.value = errors.value - k }

        RezScreenBackground {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                FormTopBar(if (existing == null) "Add profile" else "Edit profile") { finish() }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Logo(44f)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            BasicText(if (existing == null) "Manual profile" else existing.name ?: "Profile", style = rezText(21f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicText(typeLabel(f.type), style = rezText(12f, color = RezColors.Muted), modifier = Modifier.padding(top = 3.dp))
                        }
                    }
                    GlassCard {
                        FieldLabel("Server")
                        Spacer(Modifier.height(12.dp))
                        RezTextField(f.server, { f.server = it.trim(); clear("server") }, "Server address",
                            icon = RezFormIcons.Server, placeholder = "vpn.example.com", error = err("server"), keyboardType = KeyboardType.Uri)
                        Spacer(Modifier.height(14.dp))
                        RezTextField(f.name, { f.name = it }, "Profile name (optional)", icon = RezIcons.Route, placeholder = "Defaults to the server address")
                    }
                    Spacer(Modifier.height(14.dp))
                    if (f.type.has(VpnType.VpnTypeFeature.USER_PASS)) {
                        GlassCard {
                            FieldLabel("Sign in")
                            Spacer(Modifier.height(12.dp))
                            RezTextField(f.username, { f.username = it; clear("user") }, "Username", icon = RezFormIcons.User, placeholder = "Username", error = err("user"))
                            Spacer(Modifier.height(14.dp))
                            RezTextField(f.password, { f.password = it }, "Password (optional)", icon = RezFormIcons.Lock, password = true,
                                placeholder = "Password", helper = "Leave empty to enter it when connecting")
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                    if (f.type.has(VpnType.VpnTypeFeature.CERTIFICATE)) {
                        GlassCard {
                            FieldLabel("Client certificate")
                            Spacer(Modifier.height(12.dp))
                            PickerRow(RezFormIcons.Cert, "Certificate", f.userCert ?: "Choose a certificate", {
                                chooseUserCert(f.userCert) { alias -> if (alias != null) { f.userCert = alias; clear("ucert") } }
                            }, error = err("ucert"))
                        }
                        Spacer(Modifier.height(14.dp))
                    }

                    /* advanced: one switch expands everything in place */
                    GlassCard(borderColor = if (advanced) RezColors.Teal.copy(alpha = 0.55f) else RezColors.Line) {
                        SwitchRow("Advanced settings", "VPN type, certificates, identities, network, apps and security", advanced, { advanced = it }, RezIcons.Gear)
                    }
                    AnimatedVisibility(advanced, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                        Column {
                            Spacer(Modifier.height(14.dp))
                            AdvancedCards(f, ::err, ::clear, onPickCa = { showCa = true }, onPickApps = { showApps = true })
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                    RezPrimaryButton(if (existing == null) "Save profile" else "Save changes", {
                        val e = validate(f)
                        errors.value = e
                        if (e.isEmpty()) {
                            if (!save(f, existing)) snack = "Could not save the profile"
                        } else {
                            if (e.keys.any { it !in setOf("server", "user", "ucert") }) advanced = true
                            snack = e.values.first()
                        }
                    }, icon = RezFormIcons.Check)
                }
            }
            RezSnackbar(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 84.dp)) { snack = null }
        }
        if (showCa) CaSheet(f.caAlias, { showCa = false }) { alias -> f.caAlias = alias; clear("ca"); showCa = false }
        if (showApps) AppsSheet(f.apps) { showApps = false }
    }

    @Composable
    private fun AdvancedCards(f: Form, err: (String) -> String?, clear: (String) -> Unit, onPickCa: () -> Unit, onPickApps: () -> Unit) {
        GlassCard {
            FieldLabel("VPN type")
            Spacer(Modifier.height(12.dp))
            ChoiceChips(
                listOf(
                    VpnType.IKEV2_EAP to "Username & password",
                    VpnType.IKEV2_CERT to "Certificate",
                    VpnType.IKEV2_CERT_EAP to "Certificate + password",
                    VpnType.IKEV2_EAP_TLS to "EAP-TLS",
                    VpnType.IKEV2_BYOD_EAP to "EAP-TNC"
                ), f.type
            ) { f.type = it }
        }
        Spacer(Modifier.height(14.dp))
        GlassCard {
            FieldLabel("Server authentication")
            Spacer(Modifier.height(6.dp))
            SwitchRow("Select CA automatically", "Use the certificate that came with the profile or a trusted system CA", f.caAuto, { f.caAuto = it; clear("ca") }, RezIcons.Shield)
            AnimatedVisibility(!f.caAuto) {
                Column(Modifier.padding(top = 8.dp)) {
                    PickerRow(RezFormIcons.Cert, "CA certificate", f.caAlias?.let { caName(it) } ?: "Choose a CA certificate", onPickCa, error = err("ca"))
                }
            }
            Spacer(Modifier.height(12.dp))
            RezTextField(f.remoteId, { f.remoteId = it }, "Server identity", icon = RezIcons.Globe, placeholder = "Defaults to the server address")
            Spacer(Modifier.height(12.dp))
            RezTextField(f.localId, { f.localId = it }, "Client identity", icon = RezFormIcons.User, placeholder = "Defaults to username or certificate")
        }
        Spacer(Modifier.height(14.dp))
        GlassCard {
            FieldLabel("Connection")
            Spacer(Modifier.height(12.dp))
            Row {
                RezTextField(f.port, { f.port = it.filter(Char::isDigit); clear("port") }, "Server port", Modifier.weight(1f), placeholder = "500", error = err("port"), keyboardType = KeyboardType.Number)
                Spacer(Modifier.width(10.dp))
                RezTextField(f.mtu, { f.mtu = it.filter(Char::isDigit); clear("mtu") }, "MTU", Modifier.weight(1f), placeholder = "1400", error = err("mtu"), keyboardType = KeyboardType.Number)
            }
            Spacer(Modifier.height(12.dp))
            RezTextField(f.keepalive, { f.keepalive = it.filter(Char::isDigit); clear("ka") }, "NAT-T keepalive (seconds)", placeholder = "20", error = err("ka"), keyboardType = KeyboardType.Number)
            Spacer(Modifier.height(6.dp))
            SwitchRow("Use IPv6 transport", "Connect to the server over IPv6 when it has an address", f.ipv6Transport, { f.ipv6Transport = it })
        }
        Spacer(Modifier.height(14.dp))
        GlassCard {
            FieldLabel("DNS & routing")
            Spacer(Modifier.height(12.dp))
            RezTextField(f.dns, { f.dns = it }, "DNS servers", icon = RezIcons.Globe, placeholder = "Server assigned (e.g. 1.1.1.1 8.8.8.8)")
            Spacer(Modifier.height(12.dp))
            RezTextField(f.included, { f.included = it }, "Only route these subnets", placeholder = "All traffic (e.g. 10.0.0.0/8)")
            Spacer(Modifier.height(12.dp))
            RezTextField(f.excluded, { f.excluded = it }, "Exclude these subnets", placeholder = "None (e.g. 192.168.0.0/16)")
            Spacer(Modifier.height(6.dp))
            SwitchRow("Block IPv4 outside the VPN", null, f.blockV4, { f.blockV4 = it })
            SwitchRow("Block IPv6 outside the VPN", null, f.blockV6, { f.blockV6 = it })
        }
        Spacer(Modifier.height(14.dp))
        GlassCard {
            FieldLabel("Apps")
            Spacer(Modifier.height(12.dp))
            ChoiceChips(
                listOf(
                    VpnProfile.SelectedAppsHandling.SELECTED_APPS_DISABLE to "All apps",
                    VpnProfile.SelectedAppsHandling.SELECTED_APPS_ONLY to "Only selected",
                    VpnProfile.SelectedAppsHandling.SELECTED_APPS_EXCLUDE to "All except selected"
                ), f.appsMode
            ) { f.appsMode = it }
            AnimatedVisibility(f.appsMode != VpnProfile.SelectedAppsHandling.SELECTED_APPS_DISABLE) {
                Column(Modifier.padding(top = 12.dp)) {
                    PickerRow(RezIcons.ListIcon, "Selected apps", if (f.apps.isEmpty()) "Choose apps" else "${f.apps.size} app${if (f.apps.size == 1) "" else "s"} selected", onPickApps)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        GlassCard {
            FieldLabel("HTTP proxy")
            Spacer(Modifier.height(12.dp))
            Row {
                RezTextField(f.proxyHost, { f.proxyHost = it.trim() }, "Host", Modifier.weight(1.6f), placeholder = "None")
                Spacer(Modifier.width(10.dp))
                RezTextField(f.proxyPort, { f.proxyPort = it.filter(Char::isDigit); clear("pport") }, "Port", Modifier.weight(1f), placeholder = "8080", error = err("pport"), keyboardType = KeyboardType.Number)
            }
            Spacer(Modifier.height(12.dp))
            RezTextField(f.proxyExcl, { f.proxyExcl = it }, "Exclusions", placeholder = "e.g. *.local example.com")
        }
        Spacer(Modifier.height(14.dp))
        GlassCard {
            FieldLabel("Security")
            Spacer(Modifier.height(12.dp))
            RezTextField(f.ike, { f.ike = it.trim() }, "IKE proposals", placeholder = "Default (e.g. aes256-sha256-modp2048)")
            Spacer(Modifier.height(12.dp))
            RezTextField(f.esp, { f.esp = it.trim() }, "ESP proposals", placeholder = "Default (e.g. aes256gcm16)")
            Spacer(Modifier.height(6.dp))
            SwitchRow("Send certificate requests", null, f.certReq, { f.certReq = it })
            SwitchRow("Check revocation with OCSP", null, f.useOcsp, { f.useOcsp = it })
            SwitchRow("Check revocation with CRLs", null, f.useCrl, { f.useCrl = it })
            SwitchRow("Strict revocation checks", "Fail when the status can't be confirmed", f.strict, { f.strict = it })
            SwitchRow("Use RSA-PSS signatures", null, f.rsaPss, { f.rsaPss = it })
        }
    }

    private fun typeLabel(t: VpnType) = when (t) {
        VpnType.IKEV2_EAP -> "IKEv2 \u2022 Username and password"
        VpnType.IKEV2_CERT -> "IKEv2 \u2022 Certificate"
        VpnType.IKEV2_CERT_EAP -> "IKEv2 \u2022 Certificate and password"
        VpnType.IKEV2_EAP_TLS -> "IKEv2 \u2022 EAP-TLS"
        VpnType.IKEV2_BYOD_EAP -> "IKEv2 \u2022 EAP-TNC"
    }

    private fun caName(alias: String): String = try {
        TrustedCertificateManager.getInstance().load().getCACertificateFromAlias(alias)
            ?.let { TrustedCertificateEntry(alias, it).subjectPrimary } ?: alias
    } catch (e: Exception) {
        alias
    }

    private fun chooseUserCert(current: String?, done: (String?) -> Unit) {
        userCertCallback = done
        KeyChain.choosePrivateKeyAlias(this, { alias -> runOnUiThread { userCertCallback?.invoke(alias) } }, null, null, null, -1, current)
    }

    private fun validate(f: Form): Map<String, String> {
        val e = LinkedHashMap<String, String>()
        if (f.server.isBlank()) e["server"] = "Enter the server address"
        if (f.type.has(VpnType.VpnTypeFeature.USER_PASS) && f.username.isBlank()) e["user"] = "Enter your username"
        if (f.type.has(VpnType.VpnTypeFeature.CERTIFICATE) && f.userCert == null) e["ucert"] = "Choose a client certificate"
        if (!f.caAuto && f.caAlias == null) e["ca"] = "Choose a CA certificate"
        fun range(k: String, v: String, lo: Int, hi: Int, msg: String) {
            if (v.isNotEmpty() && (v.toIntOrNull() ?: -1) !in lo..hi) e[k] = msg
        }
        range("port", f.port, 1, 65535, "Port must be 1 to 65535")
        range("mtu", f.mtu, Constants.MTU_MIN, Constants.MTU_MAX, "MTU must be ${Constants.MTU_MIN} to ${Constants.MTU_MAX}")
        range("ka", f.keepalive, Constants.NAT_KEEPALIVE_MIN, Constants.NAT_KEEPALIVE_MAX, "Keepalive must be ${Constants.NAT_KEEPALIVE_MIN} to ${Constants.NAT_KEEPALIVE_MAX} s")
        range("pport", f.proxyPort, 1, 65535, "Port must be 1 to 65535")
        return e
    }

    private fun save(f: Form, existing: VpnProfile?): Boolean {
        val p = existing ?: VpnProfile()
        fun s(v: String) = v.trim().ifEmpty { null }
        fun i(v: String) = v.trim().toIntOrNull()
        p.name = s(f.name) ?: f.server.trim()
        p.gateway = f.server.trim()
        p.vpnType = f.type
        if (f.type.has(VpnType.VpnTypeFeature.USER_PASS)) {
            p.username = s(f.username)
            p.password = s(f.password)
        } else {
            p.username = null; p.password = null
        }
        p.userCertificateAlias = if (f.type.has(VpnType.VpnTypeFeature.CERTIFICATE)) f.userCert else null
        p.certificateAlias = if (f.caAuto) null else f.caAlias
        p.remoteId = s(f.remoteId)
        p.localId = s(f.localId)
        p.mtu = i(f.mtu)
        p.port = i(f.port)
        p.natKeepAlive = i(f.keepalive)
        var flags = 0
        if (!f.certReq) flags = flags or VpnProfile.FLAGS_SUPPRESS_CERT_REQS
        if (!f.useCrl) flags = flags or VpnProfile.FLAGS_DISABLE_CRL
        if (!f.useOcsp) flags = flags or VpnProfile.FLAGS_DISABLE_OCSP
        if (f.strict) flags = flags or VpnProfile.FLAGS_STRICT_REVOCATION
        if (f.rsaPss) flags = flags or VpnProfile.FLAGS_RSA_PSS
        if (f.ipv6Transport) flags = flags or VpnProfile.FLAGS_IPv6_TRANSPORT
        p.flags = flags
        p.includedSubnets = s(f.included)
        p.excludedSubnets = s(f.excluded)
        var st = 0
        if (f.blockV4) st = st or VpnProfile.SPLIT_TUNNELING_BLOCK_IPV4
        if (f.blockV6) st = st or VpnProfile.SPLIT_TUNNELING_BLOCK_IPV6
        p.splitTunneling = if (st == 0) null else st
        p.setSelectedAppsHandling(f.appsMode)
        p.setSelectedApps(java.util.TreeSet(f.apps))
        p.ikeProposal = s(f.ike)
        p.espProposal = s(f.esp)
        p.dnsServers = s(f.dns)
        p.proxyHost = s(f.proxyHost)
        p.proxyPort = i(f.proxyPort)
        p.proxyExclusions = s(f.proxyExcl)
        val source = VpnProfileSource(this)
        try {
            source.open()
            val ok = if (existing != null) source.updateVpnProfile(p) else source.insertProfile(p) != null
            if (!ok) return false
        } finally {
            source.close()
        }
        val intent = Intent(Constants.VPN_PROFILES_CHANGED)
        intent.putExtra(Constants.VPN_PROFILES_SINGLE, p.uuid.toString())
        if (existing == null) intent.putExtra(VpnRepository.EXTRA_SELECT, true)
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
        finish()
        return true
    }

    /* ---------------- CA certificate sheet ---------------- */

    @Composable
    private fun CaSheet(current: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
        var list by remember { mutableStateOf<List<TrustedCertificateEntry>?>(null) }
        var query by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            list = withContext(Dispatchers.IO) {
                TrustedCertificateManager.getInstance().load().allCACertificates.map { (a, c) -> TrustedCertificateEntry(a, c) }.sorted()
            }
        }
        RezSheet("CA certificate", onDismiss) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                RezTextField(query, { query = it }, "Search", icon = RezIcons.Globe, placeholder = "Name or organisation")
            }
            val l = list
            if (l == null) {
                Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { RezSpinner() }
            } else {
                val q = query.trim().lowercase()
                val shown = if (q.isEmpty()) l else l.filter { it.subjectPrimary.lowercase().contains(q) || (it.subjectSecondary ?: "").lowercase().contains(q) }
                LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(shown, key = { it.alias }) { c ->
                        val on = c.alias == current
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (on) RezColors.Teal.copy(alpha = 0.10f) else RezColors.Card)
                                .border(1.dp, if (on) RezColors.Teal.copy(alpha = 0.6f) else RezColors.Line, RoundedCornerShape(14.dp))
                                .clickable(role = Role.RadioButton) { onPick(c.alias) }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RezIcon(RezFormIcons.Cert, if (c.alias.startsWith("local:")) RezColors.Teal else RezColors.Cyan, 18.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                BasicText(c.subjectPrimary, style = rezText(13.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                BasicText(
                                    (if (c.alias.startsWith("local:")) "Imported \u2022 " else if (c.alias.startsWith("user:")) "User \u2022 " else "System \u2022 ") + (c.subjectSecondary ?: ""),
                                    style = rezText(10.5f, color = RezColors.Muted), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                            if (on) RezIcon(RezIcons.Check, RezColors.Teal, 16.dp)
                        }
                    }
                }
            }
        }
    }

    /* ---------------- app picker sheet ---------------- */

    private class AppItem(val pkg: String, val label: String, val icon: androidx.compose.ui.graphics.ImageBitmap?)

    @Composable
    private fun AppsSheet(selected: MutableList<String>, onDismiss: () -> Unit) {
        var list by remember { mutableStateOf<List<AppItem>?>(null) }
        var query by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            list = withContext(Dispatchers.IO) {
                val pm = packageManager
                pm.getInstalledApplications(PackageManager.GET_META_DATA)
                    .filter { it.packageName != packageName && pm.checkPermission(Manifest.permission.INTERNET, it.packageName) == PackageManager.PERMISSION_GRANTED }
                    .map { info: ApplicationInfo ->
                        val icon = runCatching { info.loadIcon(pm).toBitmap(72, 72).asImageBitmap() }.getOrNull()
                        AppItem(info.packageName, info.loadLabel(pm).toString(), icon)
                    }
                    .sortedWith(compareBy({ it.pkg !in selected }, { it.label.lowercase() }))
            }
        }
        RezSheet("Selected apps", onDismiss) {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                RezTextField(query, { query = it }, "Search", icon = RezIcons.Globe, placeholder = "App name")
            }
            val l = list
            if (l == null) {
                Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { RezSpinner() }
            } else {
                val q = query.trim().lowercase()
                val shown = if (q.isEmpty()) l else l.filter { it.label.lowercase().contains(q) || it.pkg.contains(q) }
                LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(shown, key = { it.pkg }) { a ->
                        val on = a.pkg in selected
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 3.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (on) RezColors.Teal.copy(alpha = 0.08f) else Color.Transparent)
                                .clickable(role = Role.Checkbox) { if (on) selected.remove(a.pkg) else selected.add(a.pkg) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (a.icon != null) Image(a.icon, null, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
                            else Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(RezColors.Card))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                BasicText(a.label, style = rezText(13.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                BasicText(a.pkg, style = rezText(10.5f, color = RezColors.Muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Box(
                                Modifier.size(22.dp).clip(RoundedCornerShape(7.dp))
                                    .background(if (on) RezColors.Teal else Color.Transparent)
                                    .border(1.5.dp, if (on) RezColors.Teal else RezColors.Muted, RoundedCornerShape(7.dp)),
                                contentAlignment = Alignment.Center
                            ) { if (on) RezIcon(RezIcons.Check, Color(0xFF02141C), 14.dp) }
                        }
                    }
                }
            }
        }
    }
}
