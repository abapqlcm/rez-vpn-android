/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import org.strongswan.android.data.VpnProfile
import org.strongswan.android.data.VpnProfileSource
import org.strongswan.android.data.VpnType
import org.strongswan.android.rez.data.VpnRepository
import org.strongswan.android.rez.ui.FieldLabel
import org.strongswan.android.rez.ui.FormTopBar
import org.strongswan.android.rez.ui.GlassCard
import org.strongswan.android.rez.ui.Logo
import org.strongswan.android.rez.ui.RezColors
import org.strongswan.android.rez.ui.RezFormIcons
import org.strongswan.android.rez.ui.RezIcons
import org.strongswan.android.rez.ui.RezPrimaryButton
import org.strongswan.android.rez.ui.RezScreenBackground
import org.strongswan.android.rez.ui.RezTextButton
import org.strongswan.android.rez.ui.RezTextField
import org.strongswan.android.rez.ui.RezTheme
import org.strongswan.android.rez.ui.rezText
import org.strongswan.android.ui.VpnProfileDetailActivity
import org.strongswan.android.utils.Constants

/**
 * Manual profile entry in the REZ style: IKEv2 with username/password (EAP),
 * the common case.  Certificates and every other option of strongSwan stay
 * available in strongSwan's full profile editor ("Advanced settings").
 */
class RezManualProfileActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent { RezTheme { ManualScreen() } }
    }

    @Composable
    private fun ManualScreen() {
        var name by rememberSaveable { mutableStateOf("") }
        var server by rememberSaveable { mutableStateOf("") }
        var username by rememberSaveable { mutableStateOf("") }
        var password by rememberSaveable { mutableStateOf("") }
        var serverError by rememberSaveable { mutableStateOf<String?>(null) }
        var userError by rememberSaveable { mutableStateOf<String?>(null) }

        RezScreenBackground {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                FormTopBar("Add profile") { finish() }
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
                ) {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Logo(44f)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            BasicText("Manual profile", style = rezText(21f, FontWeight.Medium))
                            BasicText(
                                "IKEv2 with username and password.",
                                style = rezText(12f, color = RezColors.Muted), modifier = Modifier.padding(top = 3.dp)
                            )
                        }
                    }
                    GlassCard {
                        FieldLabel("Server")
                        Spacer(Modifier.height(12.dp))
                        RezTextField(
                            server, { server = it.trim(); serverError = null }, "Server address",
                            icon = RezFormIcons.Server, placeholder = "vpn.example.com", error = serverError,
                            keyboardType = KeyboardType.Uri
                        )
                        Spacer(Modifier.height(14.dp))
                        RezTextField(
                            name, { name = it }, "Profile name (optional)",
                            icon = RezIcons.Route, placeholder = "Defaults to the server address"
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    GlassCard {
                        FieldLabel("Sign in")
                        Spacer(Modifier.height(12.dp))
                        RezTextField(
                            username, { username = it; userError = null }, "Username",
                            icon = RezFormIcons.User, placeholder = "Username", error = userError
                        )
                        Spacer(Modifier.height(14.dp))
                        RezTextField(
                            password, { password = it }, "Password (optional)",
                            icon = RezFormIcons.Lock, password = true, placeholder = "Password",
                            helper = "Leave empty to enter it when connecting"
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        RezTextButton("Advanced settings & certificates", {
                            startActivity(Intent(this@RezManualProfileActivity, VpnProfileDetailActivity::class.java))
                            finish()
                        }, color = RezColors.Cyan)
                    }
                    Spacer(Modifier.height(16.dp))
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                    RezPrimaryButton("Save profile", {
                        var ok = true
                        if (server.isBlank()) {
                            serverError = "Enter the server address"
                            ok = false
                        }
                        if (username.isBlank()) {
                            userError = "Enter your username"
                            ok = false
                        }
                        if (ok) save(name.trim(), server.trim(), username.trim(), password.trim())
                    }, icon = RezFormIcons.Check)
                }
            }
        }
    }

    private fun save(name: String, server: String, username: String, password: String) {
        val profile = VpnProfile()
        profile.setName(name.ifEmpty { server })
        profile.setGateway(server)
        profile.setVpnType(VpnType.IKEV2_EAP)
        profile.setUsername(username)
        profile.setPassword(password.ifEmpty { null })
        profile.setFlags(0)
        profile.setSelectedAppsHandling(VpnProfile.SelectedAppsHandling.SELECTED_APPS_DISABLE)
        val source = VpnProfileSource(this)
        try {
            source.open()
            if (source.insertProfile(profile) == null) {
                Toast.makeText(this, "Could not save the profile", Toast.LENGTH_LONG).show()
                return
            }
        } finally {
            source.close()
        }
        val intent = Intent(Constants.VPN_PROFILES_CHANGED)
        intent.putExtra(Constants.VPN_PROFILES_SINGLE, profile.getUUID().toString())
        intent.putExtra(VpnRepository.EXTRA_SELECT, true)
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
        finish()
    }
}
