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
import org.strongswan.android.rez.data.ConnState
import org.strongswan.android.rez.data.ProfileInfo
import org.strongswan.android.rez.data.VpnRepository
import org.strongswan.android.rez.data.VpnUiState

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
            onEdit = {
                context.startActivity(
                    Intent(context, org.strongswan.android.rez.RezManualProfileActivity::class.java).putExtra(VpnProfileDataSource.KEY_UUID, p.uuid)
                )
            },
            onDelete = { confirmDelete = p }
        )
    }

    fun runUpdate(sub: Subscription) {
        scope.launch {
            when (val r = Subscriptions.update(sub.id)) {
                is Subscriptions.Result.Ok -> RezSnack.show(updateSummary(r))
                is Subscriptions.Result.Failed -> RezSnack.show(r.message, error = true)
                else -> {}
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item { ScreenTitle("Routes", "VPN profiles on this device. The selected profile is used on Home.") }
        if (state.profiles.isEmpty() && subs.isEmpty()) {
            item {
                BasicText(
                    "No profiles yet. Add a subscription link, import a profile file from your provider or add one manually.",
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
                            RezSnack.show(msg, error = failed.isNotEmpty())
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
        item { ActionRow(RezIcons.File, "Import file", "Open a profile file from your device", actions.openFile) }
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
        sub.usage?.let { UsageRings(it, sub.updatedAt) }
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
        if (!p.managed) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                SmallButton("Edit", RezIcons.Edit, onEdit)
                Spacer(Modifier.width(8.dp))
                SmallButton("Delete", RezIcons.Trash, onDelete, enabled = !active)
            }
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
/* Settings (1.4.1 look): grouped glass cards                          */

@Composable
fun SettingsScreen(lowPower: Boolean, onLowPower: (Boolean) -> Unit) {
    val context = LocalContext.current
    val latest by org.strongswan.android.rez.update.Updates.latest.collectAsState()
    var batteryIgnored by remember { mutableStateOf(isIgnoringBattery(context)) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) batteryIgnored = isIgnoringBattery(context)
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val update = latest?.takeIf { org.strongswan.android.rez.update.Updates.isNewer(it.version) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp)) {
        item { ScreenTitle("Settings") }
        item {
            SettingsGroup("Connection") {
                SettingsRow(RezIcons.Bolt, "Ignore battery optimization", if (batteryIgnored) "On \u2022 the VPN keeps running in the background" else "Off \u2022 Android may stop the VPN to save battery", {
                    toggleBattery(context, batteryIgnored)
                }) {
                    RezSwitch(batteryIgnored, { toggleBattery(context, batteryIgnored) }, "Ignore battery optimization")
                }
            }
        }
        item {
            SettingsGroup("Appearance") {
                SettingsRow(RezIcons.Globe, "Low power animation", "30 fps, fewer layers and smaller textures for the globe", { onLowPower(!lowPower) }) {
                    RezSwitch(lowPower, onLowPower, "Low power animation")
                }
            }
        }
        item {
            SettingsGroup("App") {
                SettingsRow(RezIcons.Refresh, "Check update", when {
                    !BuildConfig.REZ_UPDATES -> "Test build \u2022 updates disabled"
                    checking -> "Checking\u2026"
                    update != null -> "Version ${update.version} is available"
                    else -> "Look for a new version"
                }, {
                    /* 1.4.1 fix: only open the update screen when there is a newer version */
                    if (!BuildConfig.REZ_UPDATES) {
                        /* rezTest build: the release APK is another package, never offer it */
                        RezSnack.show("Test build \u2022 updates disabled")
                    } else if (!checking) {
                        checking = true
                        scope.launch {
                            try {
                                val info = org.strongswan.android.rez.update.Updates.fetchLatest()
                                if (org.strongswan.android.rez.update.Updates.isNewer(info.version)) {
                                    context.startActivity(Intent(context, org.strongswan.android.rez.update.UpdateActivity::class.java))
                                } else {
                                    RezSnack.show("You're up to date \u2022 REZ VPN ${org.strongswan.android.rez.update.Updates.current}")
                                }
                            } catch (e: Throwable) {
                                if (e is kotlinx.coroutines.CancellationException) throw e
                                RezSnack.show(e.message?.takeIf { it.isNotBlank() } ?: "Couldn't check for updates", error = true)
                            } finally {
                                checking = false
                            }
                        }
                    }
                }) {
                    if (update != null) {
                        Box(
                            Modifier.clip(RoundedCornerShape(8.dp)).background(RezColors.Teal.copy(alpha = 0.16f))
                                .border(1.dp, RezColors.Teal.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) { BasicText("NEW", style = rezText(10f, FontWeight.SemiBold, RezColors.Teal, 0.08f)) }
                        Spacer(Modifier.width(8.dp))
                    }
                    RezIcon(RezIcons.Chevron, RezColors.Cyan, 14.dp)
                }
                GroupDivider()
                SettingsRow(RezIcons.Log, "Log", null, {
                    context.startActivity(Intent(context, org.strongswan.android.rez.RezLogActivity::class.java))
                })
                GroupDivider()
                SettingsRow(RezIcons.Info, "About app", null, {
                    context.startActivity(Intent(context, org.strongswan.android.rez.RezAboutActivity::class.java))
                })
            }
        }
        item {
            BasicText(
                "REZ VPN ${BuildConfig.VERSION_NAME}",
                style = rezText(11.5f, color = RezColors.Muted).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center),
                modifier = Modifier.fillMaxWidth().padding(top = 26.dp)
            )
        }
    }
}

private fun isIgnoringBattery(context: android.content.Context): Boolean =
    (context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(context.packageName)

private fun toggleBattery(context: android.content.Context, ignored: Boolean) {
    try {
        if (!ignored) {
            context.startActivity(
                Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + context.packageName))
            )
        } else {
            /* Android only lets the user turn it back on in the system list */
            context.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            RezSnack.show("Find REZ VPN in the list and choose Optimize")
        }
    } catch (e: Exception) {
        RezSnack.show("Battery settings are not available on this device", error = true)
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    SectionLabel(title)
    GlassCard(Modifier.padding(horizontal = 16.dp), radius = 18.dp) {
        content()
    }
}

@Composable
private fun GroupDivider() {
    Box(Modifier.fillMaxWidth().padding(start = 50.dp).height(1.dp).background(RezColors.Line.copy(alpha = 0.6f)))
}

@Composable
private fun SettingsRow(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button) { onClick() }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0x3300E5C5), Color(0x2600C2FF))))
                .border(1.dp, Color(0x3300D9FF), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center
        ) { RezIcon(icon, RezColors.Cyan, 18.dp) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            BasicText(title, style = rezText(14.5f))
            if (subtitle != null) BasicText(subtitle, style = rezText(11.5f, color = RezColors.Muted), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        if (trailing != null) Row(verticalAlignment = Alignment.CenterVertically) { trailing() } else RezIcon(RezIcons.Chevron, RezColors.Cyan, 14.dp)
    }
}
