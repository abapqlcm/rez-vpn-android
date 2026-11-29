/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.strongswan.android.rez.ui.RezColors
import org.strongswan.android.rez.ui.RezTheme
import org.strongswan.android.rez.ui.rezText

/** Licenses and credits (GPLv2 source, NASA imagery credit, fonts, libraries) */
class RezLicensesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        val ofl = try {
            assets.open("licenses/InterTight-OFL.txt").bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            ""
        }
        setContent {
            RezTheme {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(RezColors.Background)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp)
                ) {
                    BasicText("Open source licenses", style = rezText(22f, FontWeight.Medium))
                    for ((title, body) in ENTRIES) {
                        BasicText(title, style = rezText(14f, FontWeight.Medium, RezColors.Teal), modifier = Modifier.padding(top = 20.dp))
                        BasicText(body, style = rezText(12f, color = RezColors.Muted2), modifier = Modifier.padding(top = 6.dp))
                    }
                    if (ofl.isNotEmpty()) {
                        BasicText("Inter Tight \u2014 SIL Open Font License 1.1", style = rezText(14f, FontWeight.Medium, RezColors.Teal), modifier = Modifier.padding(top = 20.dp))
                        BasicText(ofl, style = rezText(10.5f, color = RezColors.Muted2), modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
    }

    companion object {
        val ENTRIES = listOf(
            "REZ VPN" to "REZ VPN is free software released under the GNU General Public License version 2 " +
                "or (at your option) any later version. Source code: https://github.com/abapqlcm/rez-vpn-android",
            "strongSwan" to "Based on the strongSwan VPN client for Android and the strongSwan IKEv2 daemon " +
                "(charon), Copyright (C) Tobias Brunner, Andreas Steffen, Martin Willi and the strongSwan " +
                "contributors, secunet Security Networks AG. GNU General Public License v2 or later. " +
                "REZ VPN is not affiliated with or endorsed by the strongSwan project.",
            "OpenSSL" to "This product includes cryptographic software from the OpenSSL Project (libcrypto), " +
                "Apache License 2.0.",
            "Earth imagery" to "Day map: NASA Earth Observatory, Blue Marble: Next Generation with " +
                "Topography and Bathymetry (Reto Stockli, NASA Earth Observatory). City lights: NASA Earth " +
                "Observatory, Black Marble / Earth at Night 2016. Relief, ocean depth and water mask derived " +
                "from the NASA Earth Observatory topography and bathymetry maps (Jesse Allen, NASA Earth " +
                "Observatory, using data from the GEBCO_08 Grid, General Bathymetric Chart of the Oceans). " +
                "NASA imagery is public domain; NASA does not endorse this app. Cloud mask generated " +
                "procedurally for this app.",
            "Server location" to "When a profile has no location, the server address is looked up with " +
                "public GeoIP services (ipwho.is, GeoJS, IP.SB, ipapi.co, ipinfo.io). Only the server address " +
                "is sent.",
            "AndroidX, Jetpack Compose, Material Components" to "Copyright The Android Open Source Project. " +
                "Apache License 2.0.",
            "Kotlin, kotlinx.coroutines" to "Copyright JetBrains s.r.o. and contributors. Apache License 2.0.",
            "ZXing / zxing-android-embedded" to "Copyright ZXing authors, JourneyApps. Apache License 2.0."
        )
    }
}
