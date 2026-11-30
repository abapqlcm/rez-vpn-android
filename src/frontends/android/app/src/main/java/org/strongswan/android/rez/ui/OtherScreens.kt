/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.ui

import android.content.Intent
import android.os.SystemClock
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import android.widget.Toast
import kotlinx.coroutines.launch
import org.strongswan.android.rez.data.Subscription
import org.strongswan.android.rez.data.Subscriptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.strongswan.android.BuildConfig
import org.strongswan.android.data.VpnProfileDataSource
import org.strongswan.android.rez.ImportActions
import org.strongswan.android.rez.RezLicensesActivity
import org.strongswan.android.rez.data.ConnState
import org.strongswan.android.rez.data.ProfileInfo
import org.strongswan.android.rez.data.SessionRecord
import org.strongswan.android.rez.data.VpnRepository
import org.strongswan.android.rez.data.VpnUiState
import org.strongswan.android.ui.LogActivity
import org.strongswan.android.ui.MainActivity
import org.strongswan.android.ui.SettingsActivity
import org.strongswan.android.ui.TrustedCertificatesActivity
import org.strongswan.android.ui.VpnProfileDetailActivity
import java.text.DateFormat
import java.util.Date

@Composable
fun ScreenTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp)) {
        BasicText(title, style = rezText(22f, FontWeight.Medium))
        if (subtitle != null) {
            BasicText(subtitle, style = rezText(12f, color = RezColors.Muted), modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
fun SectionLabel(text: String) {
    BasicText(
        text.uppercase(),
        style = rezText(10.5f, FontWeight.Medium, RezColors.Muted, 0.12f),
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp)
    )
}

@Composable
fun ActionRow(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x590A2846))
            .border(1.dp, RezColors.Line, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button) { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RezIcon(icon, RezColors.Cyan, 20.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            BasicText(title, style = rezText(13.5f))
            if (subtitle != null) {
                BasicText(subtitle, style = rezText(10.5f, color = RezColors.Muted), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (trailing != null) trailing() else RezIcon(RezIcons.Chevron, RezColors.Cyan, 14.dp)
    }
}

/* ------------------------------------------------------------------ */
/* Routes: the real profiles of strongSwan's database                  */

@Composable
fun RoutesScreen(state: VpnUiState, actions: ImportActions) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val subs by Subscriptions.list.collectAsState()
    val busy by Subscriptions.busy.collectAsState()
    var confirmDelete by remember { mutableStateOf<ProfileInfo?>(null) }
    var confirmDeleteSub by remember { mutableStateOf<Subscription?>(null) }
    val byUuid = state.profiles.associateBy { it.uuid }
    val owned = subs.flatMap { it.profileUuids }.toSet()
    val standalone = state.profiles.filter { it.uuid !in owned }

    @Composable
    fun ProfileItem(p: ProfileInfo) {
        val selected = state.profile?.uuid == p.uuid
        val activeHere = selected && (state.conn == ConnState.CONNECTED || state.conn == ConnState.CONNECTING)
        ProfileRow(
            p, selected, activeHere,
            onSelect = { VpnRepository.select(p.uuid) },
            onConnect = {
                VpnRepository.select(p.uuid)
                if (activeHere) VpnRepository.disconnect() else VpnRepository.connect(context, p.uuid)
            },
            canConnect = activeHere || state.conn == ConnState.DISCONNECTED || state.conn == ConnState.NO_PROFILE,
            onEdit = {
                context.startActivity(
                    Intent(context, VpnProfileDetailActivity::class.java).putExtra(VpnProfileDataSource.KEY_UUID, p.uuid)
                )
            },
            onDelete = { confirmDelete = p }
        )
    }

    fun runUpdate(sub: Subscription) {
        scope.launch {
            when (val r = Subscriptions.update(sub.id)) {
                is Subscriptions.Result.Ok -> Toast.makeText(context, updateSummary(r), Toast.LENGTH_SHORT).show()
                is Subscriptions.Result.Failed -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                else -> {}
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item { ScreenTitle("Routes", "VPN profiles on this device. The selected profile is used on Home.") }
        if (state.profiles.isEmpty() && subs.isEmpty()) {
            item {
                BasicText(
                    "No profiles yet. Add a subscription link, import a .sswan profile from your provider or add one manually.",
                    style = rezText(12.5f, color = RezColors.Muted),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
        }
        if (subs.isNotEmpty()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f)) { SectionLabel("Subscriptions") }
                    val anyBusy = busy.isNotEmpty()
                    SmallButton(if (anyBusy) "Updating\u2026" else "Update all", RezIcons.Refresh, {
                        scope.launch {
                            val failed = Subscriptions.updateAll()
                            val msg = if (failed.isEmpty()) "All subscriptions updated"
                            else "${failed.size} of ${subs.size} failed: ${failed.first().second}"
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }, enabled = !anyBusy)
                }
            }
            for (sub in subs) {
                item(key = "sub-" + sub.id) {
                    SubscriptionHeader(
                        sub, sub.id in busy,
                        count = sub.profileUuids.count { it in byUuid },
                        onUpdate = { runUpdate(sub) },
                        onDelete = { confirmDeleteSub = sub }
                    )
                }
                val list = sub.profileUuids.mapNotNull { byUuid[it] }
                items(list, key = { sub.id + "/" + it.uuid }) { p ->
                    Box(Modifier.padding(start = 12.dp)) { ProfileItem(p) }
                }
            }
            if (standalone.isNotEmpty()) item { SectionLabel("Profiles") }
        }
        items(standalone, key = { it.uuid }) { p -> ProfileItem(p) }
        item { SectionLabel("Add profile") }
        item { ActionRow(RezIcons.Link, "Subscription link", "Add a link; its profiles are listed here and can be updated", actions.enterLink) }
        item { ActionRow(RezIcons.File, "Import .sswan file", "Open a profile file from your device", actions.openFile) }
        item { ActionRow(RezIcons.Qr, "Scan QR code", "QR code containing a profile or its link", actions.scanQr) }
        item { ActionRow(RezIcons.Plus, "Add manually", "Enter the server and credentials yourself", actions.addManual) }
    }
    confirmDelete?.let { p ->
        RezDialog(
            title = "Delete profile?",
            onDismiss = { confirmDelete = null },
            confirmText = "Delete",
            onConfirm = {
                VpnRepository.deleteProfile(p.uuid)
                confirmDelete = null
            }
        ) {
            val note = if (p.uuid in owned) " It comes back with the next update of its subscription." else ""
            BasicText("\"${p.name}\" will be removed from this device.$note", style = rezText(13.5f, color = RezColors.Muted2))
        }
    }
    confirmDeleteSub?.let { sub ->
        RezDialog(
            title = "Delete subscription?",
            onDismiss = { confirmDeleteSub = null },
            confirmText = "Delete",
            onConfirm = {
                confirmDeleteSub = null
                val active = state.profile?.uuid?.takeIf { state.conn == ConnState.CONNECTED || state.conn == ConnState.CONNECTING }
                scope.launch { Subscriptions.remove(sub.id, active) }
            }
        ) {
            BasicText(
                "\"${sub.name}\" and its ${sub.profileUuids.size} profile(s) will be removed from this device.",
                style = rezText(13.5f, color = RezColors.Muted2)
            )
        }
    }
}

fun updateSummary(r: Subscriptions.Result.Ok): String {
    val parts = ArrayList<String>()
    if (r.added > 0) parts.add("${r.added} added")
    if (r.updated > 0) parts.add("${r.updated} updated")
    if (r.removed > 0) parts.add("${r.removed} removed")
    if (r.skipped > 0) parts.add("${r.skipped} skipped")
    return "${r.subscription.name}: " + (if (parts.isEmpty()) "up to date" else parts.joinToString(", "))
}

@Composable
private fun SubscriptionHeader(sub: Subscription, busy: Boolean, count: Int, onUpdate: () -> Unit, onDelete: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x590A2846))
            .border(1.dp, RezColors.Cyan.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RezIcon(RezIcons.Link, RezColors.Cyan, 20.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                BasicText(sub.name, style = rezText(14.5f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(sub.url, style = rezText(10.5f, color = RezColors.Muted), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                BasicText(
                    "$count profile${if (count == 1) "" else "s"} \u2022 Updated ${sub.updatedAt ?: "never"}",
                    style = rezText(10.5f, color = RezColors.Cyan), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp)
                )
                if (sub.lastError != null) {
                    BasicText(
                        "Last update failed: ${sub.lastError}", style = rezText(10.5f, color = RezColors.Error),
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp)
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            SmallButton("Delete", RezIcons.Trash, onDelete, enabled = !busy)
            Spacer(Modifier.width(8.dp))
            SmallButton(if (busy) "Updating\u2026" else "Update", RezIcons.Refresh, onUpdate, primary = true, enabled = !busy)
        }
    }
}

@Composable
private fun ProfileRow(
    p: ProfileInfo,
    selected: Boolean,
    active: Boolean,
    onSelect: () -> Unit,
    onConnect: () -> Unit,
    canConnect: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val border = if (selected) RezColors.Teal.copy(alpha = 0.65f) else RezColors.Line
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) RezColors.Teal.copy(alpha = 0.08f) else RezColors.Card)
            .border(1.dp, border, RoundedCornerShape(16.dp))
            .clickable(role = Role.RadioButton) { onSelect() }
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, if (selected) RezColors.Teal else RezColors.Muted, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (selected) Box(Modifier.size(9.dp).clip(CircleShape).background(RezColors.Teal))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                BasicText(p.name, style = rezText(14.5f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val where = p.location?.let { "${it.city}${it.country?.let { c -> ", $c" } ?: ""} \u2022 " } ?: ""
                BasicText("$where${p.gateway}", style = rezText(11.5f, color = RezColors.Cyan), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                BasicText(
                    "${p.typeLabel} \u2022 ${if (p.managed) "Managed" else if (p.imported) "Imported" else "Manual"}",
                    style = rezText(10.5f, color = RezColors.Muted), maxLines = 1, modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (!p.managed) {
                SmallButton("Edit", RezIcons.Edit, onEdit)
                Spacer(Modifier.width(8.dp))
                SmallButton("Delete", RezIcons.Trash, onDelete, enabled = !active)
                Spacer(Modifier.width(8.dp))
            }
            SmallButton(if (active) "Disconnect" else "Connect", RezIcons.Bolt, onConnect, primary = true, enabled = canConnect)
        }
    }
}

@Composable
fun SmallButton(text: String, icon: ImageVector, onClick: () -> Unit, primary: Boolean = false, enabled: Boolean = true) {
    val color = if (primary) RezColors.Teal else RezColors.Cyan
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, color.copy(alpha = if (enabled) 0.5f else 0.15f), RoundedCornerShape(10.dp))
            .background(color.copy(alpha = if (primary && enabled) 0.10f else 0f))
            .clickable(enabled = enabled, role = Role.Button) { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RezIcon(icon, color.copy(alpha = if (enabled) 1f else 0.35f), 14.dp)
        Spacer(Modifier.width(6.dp))
        BasicText(text, style = rezText(12f, FontWeight.Medium, color.copy(alpha = if (enabled) 1f else 0.35f)))
    }
}

/* ------------------------------------------------------------------ */
/* Activity: current session + local session history                   */

@Composable
fun ActivityScreen(state: VpnUiState) {
    val context = LocalContext.current
    val traffic by VpnRepository.traffic.collectAsState()
    val ping by VpnRepository.ping.collectAsState()
    val sessions by VpnRepository.sessions.collectAsState()
    val connected = state.conn == ConnState.CONNECTED
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(connected) {
        while (connected) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item { ScreenTitle("Activity", "Traffic of the current connection and recent sessions on this device.") }
        item {
            RezCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RezIcon(RezIcons.Bars, RezColors.Teal, 18.dp)
                        Spacer(Modifier.width(8.dp))
                        BasicText("Current session", style = rezText(13f, FontWeight.Medium), modifier = Modifier.weight(1f))
                        BasicText(
                            if (connected && state.connectedSince > 0) formatDuration(now - state.connectedSince) else statusTexts(state).title.lowercase().replaceFirstChar { it.uppercase() },
                            style = rezText(12f, color = if (connected) RezColors.Teal else RezColors.Muted)
                        )
                    }
                    TrafficGraph(Modifier.fillMaxWidth().height(120.dp).padding(top = 12.dp), live = connected)
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        KeyValue("Download", if (connected) formatRateText(traffic.rxBps) else NA, Modifier.weight(1f))
                        KeyValue("Upload", if (connected) formatRateText(traffic.txBps) else NA, Modifier.weight(1f))
                        KeyValue("Latency", if (connected && ping != null) "$ping ms" else NA, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                        KeyValue("Received", if (connected && traffic.available) formatBytesText(traffic.rxBytes) else NA, Modifier.weight(1f))
                        KeyValue("Sent", if (connected && traffic.available) formatBytesText(traffic.txBytes) else NA, Modifier.weight(1f))
                        KeyValue("Packets", if (connected && traffic.available) "${traffic.rxPackets} / ${traffic.txPackets}" else NA, Modifier.weight(1f))
                    }
                }
            }
        }
        item { SectionLabel("Recent sessions") }
        if (sessions.isEmpty()) {
            item {
                BasicText("No finished sessions yet.", style = rezText(12.5f, color = RezColors.Muted), modifier = Modifier.padding(horizontal = 20.dp))
            }
        }
        items(sessions) { s -> SessionRow(s) }
        item { SectionLabel("Diagnostics") }
        item {
            ActionRow(RezIcons.Log, "strongSwan log", "Detailed IKEv2 log of the VPN service", {
                context.startActivity(Intent(context, LogActivity::class.java))
            })
        }
    }
}

@Composable
private fun KeyValue(key: String, value: String, modifier: Modifier) {
    Column(modifier) {
        BasicText(key, style = rezText(10f, color = RezColors.Muted))
        BasicText(value, style = rezText(13.5f, FontWeight.Medium), maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun SessionRow(s: SessionRecord) {
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(RezColors.Card)
            .border(1.dp, RezColors.Line, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(s.profile.ifEmpty { "VPN" }, style = rezText(13f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(
                "${fmt.format(Date(s.start))} \u2022 ${formatDuration(s.end - s.start)}${if (s.endReason == "error") " \u2022 ended with error" else ""}",
                style = rezText(10.5f, color = RezColors.Muted), maxLines = 1, modifier = Modifier.padding(top = 2.dp)
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            BasicText("\u2193 ${formatBytesText(if (s.rxBytes >= 0) s.rxBytes else null)}", style = rezText(11f, color = RezColors.Cyan))
            BasicText("\u2191 ${formatBytesText(if (s.txBytes >= 0) s.txBytes else null)}", style = rezText(11f, color = RezColors.Muted))
        }
    }
}

/* ------------------------------------------------------------------ */
/* Settings                                                            */

@Composable
fun SettingsScreen(lowPower: Boolean, onLowPower: (Boolean) -> Unit) {
    val context = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item { ScreenTitle("Settings") }
        item { SectionLabel("VPN") }
        item {
            ActionRow(RezIcons.Settings, "VPN settings", "Default profile, IPv6 transport, battery and log options", {
                context.startActivity(Intent(context, SettingsActivity::class.java))
            })
        }
        item {
            ActionRow(RezIcons.Shield, "CA certificates", "Trusted certificates used to verify servers", {
                context.startActivity(Intent(context, TrustedCertificatesActivity::class.java))
            })
        }
        item {
            ActionRow(RezIcons.ListIcon, "Profile manager", "The full strongSwan profile list", {
                context.startActivity(Intent(context, MainActivity::class.java))
            })
        }
        item {
            ActionRow(RezIcons.Log, "Log", "strongSwan service log", {
                context.startActivity(Intent(context, LogActivity::class.java))
            })
        }
        item { SectionLabel("Appearance") }
        item {
            ActionRow(RezIcons.Bolt, "Low power animation", "30 fps, fewer layers and smaller textures for the globe", { onLowPower(!lowPower) }) {
                Switch(
                    checked = lowPower,
                    onCheckedChange = { onLowPower(it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = RezColors.Teal, checkedThumbColor = Color(0xFF021A14)),
                    modifier = Modifier.semantics { contentDescription = "Low power animation" }
                )
            }
        }
        item { SectionLabel("About") }
        item {
            ActionRow(RezIcons.Info, "Open source licenses", "strongSwan (GPLv2), imagery credits, fonts and libraries", {
                context.startActivity(Intent(context, RezLicensesActivity::class.java))
            })
        }
        item {
            BasicText(
                "REZ VPN ${BuildConfig.VERSION_NAME} \u2022 based on strongSwan \u2022 IKEv2",
                style = rezText(11f, color = RezColors.Muted),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
            )
        }
    }
}
