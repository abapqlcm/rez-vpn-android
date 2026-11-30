/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.ui

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import org.strongswan.android.rez.data.GeoIp
import org.strongswan.android.rez.data.ProfileLocations
import org.strongswan.android.rez.data.ServerLocation

/**
 * State of the REZ profile import screen.  Written by strongSwan's
 * VpnProfileImportActivity (which keeps all parsing, validation, certificate
 * handling and saving), read by the Compose UI.
 */
class ImportUiModel {
    var loading by mutableStateOf(true)
    /** the profile can't be imported (parse error), shown instead of the form */
    var error by mutableStateOf<String?>(null)
    var exists by mutableStateOf(false)
    var sharedSecret by mutableStateOf(false)

    var name by mutableStateOf("")
    var server by mutableStateOf("")
    var type by mutableStateOf("")
    /** parsed .sswan JSON, for the optional "location" object */
    var json: JSONObject? = null
    /** server location (profile, city name or GeoIP), null while unknown */
    var location by mutableStateOf<ServerLocation?>(null)
    var locating by mutableStateOf(false)

    var showUserPass by mutableStateOf(false)
    var username by mutableStateOf("")
    var usernameLocked by mutableStateOf(false)
    var usernameError by mutableStateOf<String?>(null)
    var password by mutableStateOf("")
    var passwordLocked by mutableStateOf(false)
    /** the password was read from the subscription page */
    var passwordFromPage by mutableStateOf(false)

    var showUserCert by mutableStateOf(false)
    var userCertTitle by mutableStateOf("")
    var userCertSubtitle by mutableStateOf("")
    var userCertError by mutableStateOf(false)
    var showImportCert by mutableStateOf(false)
    var importCertEnabled by mutableStateOf(true)
    var showRemoteCert by mutableStateOf(false)
    var remoteCertTitle by mutableStateOf("")
    var remoteCertSubtitle by mutableStateOf("")

    var canImport by mutableStateOf(false)

    var onImport: Runnable = Runnable { }
    var onClose: Runnable = Runnable { }
    var onSelectUserCert: Runnable = Runnable { }
    var onImportUserCert: Runnable = Runnable { }

    fun locationLabel(): String? = location?.let { l ->
        if (l.countryOnly || l.country.isNullOrEmpty() || l.country == l.city) l.city else "${l.city}, ${l.country}"
    }
}

object RezImportUi {
    @JvmStatic
    fun show(activity: ComponentActivity, model: ImportUiModel) {
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        activity.setContent { RezTheme { ImportScreen(model) } }
    }
}

@Composable
fun ImportScreen(m: ImportUiModel) {
    val context = LocalContext.current
    BackHandler { m.onClose.run() }

    /* location: from the profile itself, otherwise GeoIP of the server */
    LaunchedEffect(m.server) {
        val server = m.server
        if (server.isBlank()) return@LaunchedEffect
        val own = ProfileLocations.fromProfile(m.json, m.name, server)
        if (own != null) {
            m.location = own
            return@LaunchedEffect
        }
        m.location = GeoIp.cached(context, server)
        if (m.location == null || m.location!!.countryOnly) {
            m.locating = true
            val found = try {
                GeoIp.lookup(context, server)
            } catch (e: Exception) {
                null
            }
            if (found != null) m.location = found
            m.locating = false
        }
    }

    RezScreenBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            FormTopBar("Import profile", { m.onClose.run() })
            when {
                m.loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        RezSpinner(34.dp)
                        Spacer(Modifier.height(14.dp))
                        BasicText("Reading profile\u2026", style = rezText(13f, color = RezColors.Muted))
                    }
                }
                m.error != null -> Column(Modifier.weight(1f).fillMaxWidth().padding(20.dp)) {
                    Spacer(Modifier.height(20.dp))
                    RezNotice(m.error ?: "", error = true)
                    Spacer(Modifier.weight(1f))
                    RezSecondaryButton("Close", { m.onClose.run() }, Modifier.fillMaxWidth())
                }
                else -> ImportForm(m, Modifier.weight(1f))
            }
        }
    }
}

private val SmallSpinner: @Composable () -> Unit = { RezSpinner(18.dp) }

@Composable
private fun ImportForm(m: ImportUiModel, modifier: Modifier) {
    Column(modifier.fillMaxWidth()) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
        ) {
            /* header */
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Logo(44f)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    BasicText("New VPN profile", style = rezText(21f, FontWeight.Medium))
                    BasicText(
                        "Check the details from your VPN provider, then import.",
                        style = rezText(12f, color = RezColors.Muted), modifier = Modifier.padding(top = 3.dp)
                    )
                }
            }

            /* profile card */
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        FieldLabel("Profile")
                        Spacer(Modifier.height(4.dp))
                        BasicText(m.name, style = rezText(20f, FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x1F2FF0C0))
                            .border(1.dp, Color(0x552FF0C0), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        BasicText("IKEv2", style = rezText(11f, FontWeight.SemiBold, RezColors.Teal, 0.06f))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(RezColors.Line))
                Spacer(Modifier.height(4.dp))
                InfoRow(RezFormIcons.Server, "Server", m.server)
                val spinner: (@Composable () -> Unit)? = if (m.locating) SmallSpinner else null
                InfoRow(
                    RezIcons.Pin, "Location",
                    m.locationLabel() ?: if (m.locating) "Locating server\u2026" else "Unknown",
                    valueColor = if (m.location != null) RezColors.Ink else RezColors.Muted2,
                    trailing = spinner
                )
                InfoRow(RezIcons.Shield, "Type", m.type)
            }

            if (m.exists) {
                Spacer(Modifier.height(12.dp))
                RezNotice("A profile with this ID already exists. Importing will replace it.")
            }
            if (m.sharedSecret) {
                Spacer(Modifier.height(12.dp))
                RezNotice("This profile contains a stored password. Only import profiles from providers you trust.")
            }

            if (m.showUserPass) {
                Spacer(Modifier.height(14.dp))
                GlassCard {
                    BasicText("Sign in", style = rezText(15f, FontWeight.Medium))
                    Spacer(Modifier.height(14.dp))
                    RezTextField(
                        value = m.username,
                        onValueChange = { m.username = it; m.usernameError = null },
                        label = "Username",
                        icon = RezFormIcons.User,
                        locked = m.usernameLocked,
                        error = m.usernameError,
                        placeholder = "Username"
                    )
                    Spacer(Modifier.height(14.dp))
                    RezTextField(
                        value = m.password,
                        onValueChange = { m.password = it },
                        label = "Password (optional)",
                        icon = RezFormIcons.Lock,
                        password = true,
                        locked = m.passwordLocked,
                        placeholder = "Password",
                        helper = when {
                            m.passwordLocked -> "Provided by the profile"
                            m.passwordFromPage && m.password.isNotEmpty() -> "Filled in from your subscription page"
                            else -> "Leave empty to enter it when connecting"
                        }
                    )
                }
            }

            if (m.showUserCert || m.showRemoteCert) {
                Spacer(Modifier.height(14.dp))
                GlassCard {
                    BasicText("Certificates", style = rezText(15f, FontWeight.Medium))
                    Spacer(Modifier.height(8.dp))
                    if (m.showUserCert) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .semantics { contentDescription = "Select user certificate" }
                                .clickable(role = Role.Button) { m.onSelectUserCert.run() }
                        ) {
                            InfoRow(
                                RezFormIcons.Cert, "User certificate",
                                m.userCertTitle + if (m.userCertSubtitle.isNotEmpty()) "\n" + m.userCertSubtitle else "",
                                valueColor = if (m.userCertError) RezColors.Error else RezColors.Ink,
                                trailing = { RezIcon(RezIcons.Chevron, RezColors.Cyan, 14.dp) }
                            )
                        }
                        if (m.userCertError) {
                            BasicText("Select a certificate to import this profile", style = rezText(11.5f, color = RezColors.Error), modifier = Modifier.padding(start = 46.dp))
                        }
                        if (m.showImportCert) {
                            Spacer(Modifier.height(8.dp))
                            RezSecondaryButton(
                                if (m.importCertEnabled) "Install certificate from profile" else "Certificate installed",
                                { m.onImportUserCert.run() }, Modifier.fillMaxWidth(), enabled = m.importCertEnabled,
                                icon = if (m.importCertEnabled) RezIcons.Import else RezFormIcons.Check
                            )
                        }
                    }
                    if (m.showRemoteCert) {
                        InfoRow(
                            RezIcons.Shield, "Server certificate",
                            m.remoteCertTitle + if (m.remoteCertSubtitle.isNotEmpty()) "\n" + m.remoteCertSubtitle else ""
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }

        /* actions */
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
            RezPrimaryButton("Import", { m.onImport.run() }, enabled = m.canImport, icon = RezIcons.Import)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                RezTextButton("Cancel", { m.onClose.run() })
            }
        }
    }
}
