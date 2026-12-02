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
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.strongswan.android.BuildConfig
import org.strongswan.android.rez.ui.FormTopBar
import org.strongswan.android.rez.ui.GlassCard
import org.strongswan.android.rez.ui.Logo
import org.strongswan.android.rez.ui.RezColors
import org.strongswan.android.rez.ui.RezFormIcons
import org.strongswan.android.rez.ui.RezIcon
import org.strongswan.android.rez.ui.RezIcons
import org.strongswan.android.rez.ui.RezPrimaryButton
import org.strongswan.android.rez.ui.RezScreenBackground
import org.strongswan.android.rez.ui.RezTextButton
import org.strongswan.android.rez.ui.RezTheme
import org.strongswan.android.rez.ui.rezText

/** About app: what REZ VPN is, its features and its creator */
class RezAboutActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent {
            RezTheme {
                RezScreenBackground {
                    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                        FormTopBar("About app") { finish() }
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Spacer(Modifier.height(18.dp))
                            Logo(72f)
                            Spacer(Modifier.height(14.dp))
                            BasicText("REZ VPN", style = rezText(26f, FontWeight.Medium))
                            BasicText("Version ${BuildConfig.VERSION_NAME}", style = rezText(12.5f, color = RezColors.Cyan), modifier = Modifier.padding(top = 4.dp))
                            Spacer(Modifier.height(14.dp))
                            BasicText(
                                "A fast, private IKEv2 VPN with a living globe. Import your profile once, tap the Earth and your traffic travels through an encrypted tunnel to your server.",
                                style = rezText(13.5f, color = RezColors.Muted2).copy(textAlign = TextAlign.Center)
                            )
                            Spacer(Modifier.height(22.dp))
                            GlassCard {
                                BasicText("FEATURES", style = rezText(10f, FontWeight.Medium, RezColors.Muted, 0.12f))
                                Spacer(Modifier.height(10.dp))
                                Feature(RezIcons.Shield, "IKEv2 / IPsec", "Modern, battery friendly encryption built into Android")
                                Feature(RezIcons.Link, "Subscription links", "Add a link once and update its profiles with one tap")
                                Feature(RezIcons.Qr, "Import anywhere", "Profile files, QR codes, links or manual setup")
                                Feature(RezIcons.Globe, "Live globe", "Your route to the server drawn on a real NASA Earth")
                                Feature(RezIcons.Bars, "Live traffic", "Ping, speed and data used while you are connected")
                                Feature(RezIcons.Gear, "Full control", "Advanced settings for DNS, routes, apps and security")
                                Feature(RezIcons.Refresh, "Auto updates", "New versions are found and installed from inside the app")
                            }
                            Spacer(Modifier.height(14.dp))
                            GlassCard {
                                BasicText("CREATOR", style = rezText(10f, FontWeight.Medium, RezColors.Muted, 0.12f))
                                Spacer(Modifier.height(10.dp))
                                Feature(RezFormIcons.User, "Made by REZ", "Questions and feedback on Telegram: @iprez")
                                Spacer(Modifier.height(8.dp))
                                RezPrimaryButton("Message @iprez on Telegram", {
                                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/iprez"))) }
                                }, icon = RezIcons.Link)
                            }
                            Spacer(Modifier.height(10.dp))
                            RezTextButton("Source code on GitHub", {
                                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/abapqlcm/rez-vpn-android"))) }
                            }, color = RezColors.Muted2)
                            Spacer(Modifier.height(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun Feature(icon: ImageVector, title: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        RezIcon(icon, RezColors.Teal, 20.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(title, style = rezText(14f, FontWeight.Medium))
            BasicText(text, style = rezText(11.5f, color = RezColors.Muted), modifier = Modifier.padding(top = 2.dp))
        }
    }
}
