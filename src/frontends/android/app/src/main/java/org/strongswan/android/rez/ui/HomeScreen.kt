/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import org.strongswan.android.rez.globe.SceneSignal
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.strongswan.android.rez.data.ConnState
import org.strongswan.android.rez.data.ProfileInfo
import org.strongswan.android.rez.data.TrafficSnapshot
import org.strongswan.android.rez.data.VpnRepository
import org.strongswan.android.rez.data.VpnUiState

/** status texts derived from the real state only */
data class StatusTexts(val title: String, val subtitle: String, val chip: String, val dot: Color, val chipColor: Color)

fun statusTexts(s: VpnUiState): StatusTexts {
    val p = s.profile
    return when (s.conn) {
        ConnState.NO_PROFILE -> StatusTexts("DISCONNECTED", "No profile", "No profile", RezColors.Idle, RezColors.Cyan)
        ConnState.DISCONNECTED -> StatusTexts("DISCONNECTED", idleLine(p), "VPN Ready", RezColors.Idle, RezColors.Cyan)
        ConnState.CONNECTING -> StatusTexts("CONNECTING", "Establishing secure tunnel...", "Connecting...", RezColors.Blue, RezColors.Cyan)
        ConnState.CONNECTED -> StatusTexts("SECURE", connectedLine(p), "Connected", RezColors.Teal, RezColors.Teal)
        ConnState.DISCONNECTING -> StatusTexts("DISCONNECTING", "Closing secure tunnel...", "Disconnecting...", RezColors.Idle, RezColors.Cyan)
        ConnState.ERROR -> StatusTexts(
            "CONNECTION ERROR",
            (s.errorText ?: "Connection failed") + if (s.retryIn > 0) " \u2022 retry in ${s.retryIn}s" else "",
            "Error", RezColors.Error, RezColors.Error
        )
    }
}

/** "Stockholm • IKEv2" for imported profiles with a known location, otherwise name • IKEv2 */
private fun idleLine(p: ProfileInfo?): String {
    if (p == null) return "No profile"
    val loc = p.location
    return if (loc != null) "${loc.city} \u2022 ${p.protocol}" else "${p.name} \u2022 ${p.protocol}"
}

private fun connectedLine(p: ProfileInfo?): String {
    if (p == null) return "IKEv2"
    val loc = p.location
    return if (loc != null) "${loc.city} \u2022 ${p.protocol}" else "${p.gateway} \u2022 ${p.protocol}"
}

@Composable
fun HomeScreen(
    state: VpnUiState,
    onGlobeSlot: (Rect) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRoutes: () -> Unit,
    onImport: () -> Unit
) {
    val context = LocalContext.current
    val traffic by VpnRepository.traffic.collectAsState()
    val ping by VpnRepository.ping.collectAsState()
    val texts = statusTexts(state)
    val connected = state.conn == ConnState.CONNECTED
    /* neon borders + SECURE pill follow the GL scene reveal (demo v14) */
    val scene = sceneUiLevel(rememberSceneLevel())

    Column(Modifier.fillMaxSize()) {
        Header(texts, state.conn, onOpenSettings)
        var tapPulse by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        /* globe slot: the GL layer behind draws the Earth framed in this box */
        val toggleLabel = when (state.conn) {
            ConnState.CONNECTED, ConnState.CONNECTING -> "Disconnect"
            ConnState.NO_PROFILE -> "Import a VPN profile"
            ConnState.ERROR -> "Cancel connection"
            else -> "Connect"
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .onGloballyPositioned { onGlobeSlot(it.boundsInRoot()) }
                .semantics { contentDescription = toggleLabel }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    enabled = state.conn != ConnState.DISCONNECTING
                ) {
                    tapPulse++
                    if (state.conn == ConnState.NO_PROFILE) onImport() else VpnRepository.toggle(context)
                }
        ) {
            ConnectPulse(state.conn == ConnState.CONNECTING, tapPulse)
        }
        StatusBlock(texts, state.conn, scene)
        Spacer(Modifier.height(14.dp))
        StatsRow(connected, traffic, ping)
        Spacer(Modifier.height(14.dp))
        RouteCard(state, onOpenRoutes, onImport, scene)
        Spacer(Modifier.height(12.dp))
        TrafficCard(connected, traffic, scene)
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun Header(texts: StatusTexts, conn: ConnState, onOpenSettings: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Logo()
        Spacer(Modifier.width(11.dp))
        Column {
            BasicText("REZ", style = rezText(17f, FontWeight.Medium, spacing = 0.3f))
            BasicText("VPN", style = rezText(9f, color = RezColors.Cyan, spacing = 0.32f), modifier = Modifier.padding(top = 3.dp))
        }
        Spacer(Modifier.weight(1f))
        StatusChip(texts, conn)
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .semantics { contentDescription = "Settings" }
                .clickable(role = Role.Button) { onOpenSettings() },
            contentAlignment = Alignment.Center
        ) {
            RezIcon(RezIcons.Gear, RezColors.Cyan, 20.dp)
        }
    }
}

/**
 * REZ shield logo (the panel's shield + keyhole, recoloured cyan -> teal) with
 * a very subtle breathing glow
 */
@Composable
fun Logo(size: Float = 30f) {
    val inf = rememberInfiniteTransition(label = "logo")
    val glow by inf.animateFloat(0.55f, 0.85f, infiniteRepeatable(tween(3200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glow")
    val sw = if (size >= 40f) 1.5f else 1.6f
    Canvas(Modifier.size(size.dp)) {
        val s = this.size.minDimension / 24f
        val ox = (this.size.width - 24f * s) / 2f
        val oy = (this.size.height - 24f * s) / 2f
        val grad = Brush.linearGradient(
            listOf(Color(0xFF8EEAFF), Color(0xFF2FF0C0)),
            start = Offset(ox + 4f * s, oy + 2f * s), end = Offset(ox + 20f * s, oy + 22f * s)
        )
        /* soft glow behind the mark */
        drawCircle(
            Brush.radialGradient(listOf(RezColors.Cyan.copy(alpha = 0.30f * glow), Color.Transparent), Offset(ox + 12f * s, oy + 11f * s), 13f * s),
            13f * s, Offset(ox + 12f * s, oy + 11f * s)
        )
        translate(ox, oy) {
            scale(s, s, pivot = Offset.Zero) {
                drawPath(ShieldPaths.shield, RezColors.Cyan.copy(alpha = 0.18f * glow), style = Stroke(sw * 2.6f, join = StrokeJoin.Round))
                drawPath(ShieldPaths.shield, grad, style = Stroke(sw, join = StrokeJoin.Round))
                drawCircle(grad, 2.2f, Offset(12f, 10f), style = Stroke(sw))
                drawPath(ShieldPaths.keyhole, Color(0xFF8EEAFF))
            }
        }
    }
}

/** shield logo paths in a 24 x 24 box (vpn-panel panel/templates/_logo.html) */
object ShieldPaths {
    val shield: Path = PathParser().parsePathString("M12 2l8 3v6c0 5-3.4 8.6-8 11C7.4 19.6 4 16 4 11V5z").toPath()
    val keyhole: Path = PathParser().parsePathString("M12 12l-1 3h2z").toPath()
}

@Composable
private fun StatusDot(color: Color, pulsing: Boolean, size: Float) {
    val animated by animateColorAsState(color, tween(600), label = "dot")
    val inf = rememberInfiniteTransition(label = "dot")
    val a by inf.animateFloat(0.55f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "dotA")
    Canvas(Modifier.size(size.dp)) {
        val alpha = if (pulsing) a else 1f
        drawCircle(Brush.radialGradient(listOf(animated.copy(alpha = 0.6f * alpha), Color.Transparent)), this.size.minDimension, center)
        drawCircle(animated.copy(alpha = alpha), this.size.minDimension / 2f, center)
    }
}

@Composable
private fun StatusChip(texts: StatusTexts, conn: ConnState) {
    val color by animateColorAsState(texts.chipColor, tween(500), label = "chip")
    Row(
        Modifier
            .clip(RoundedCornerShape(99.dp))
            .background(Color(0x8C0A2846))
            .border(1.dp, RezColors.Line, RoundedCornerShape(99.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StatusDot(color, conn == ConnState.CONNECTING, 6f)
        Spacer(Modifier.width(7.dp))
        BasicText(texts.chip, style = rezText(10.5f, color = color))
    }
}

/**
 * Reveal level of the connected aurora scene, polled from the GL thread
 * (every frame while it changes, a few times a second otherwise).
 */
@Composable
fun rememberSceneLevel(): Float {
    var level by remember { mutableFloatStateOf(SceneSignal.level) }
    LaunchedEffect(Unit) {
        while (true) {
            val v = SceneSignal.level
            if (v != level) level = v
            if (v <= 0f || v >= 1f) delay(200) else withFrameNanos { }
        }
    }
    return level
}

/** UI part of the reveal (neon borders, pill): the last three quarters, eased */
fun sceneUiLevel(level: Float): Float {
    val x = ((level - 0.25f) / 0.75f).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

@Composable
private fun StatusBlock(texts: StatusTexts, conn: ConnState, pill: Float = 0f) {
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                /* SECURE pill of the connected scene: semi-opaque (no GL blur) + neon border */
                if (pill > 0.003f) {
                    val w = 236.dp.toPx()
                    val h = 60.dp.toPx()
                    val tl = Offset((size.width - w) / 2f, (size.height - h) / 2f)
                    val r = 18.dp.toPx()
                    val steps = floatArrayOf(2f, 5f, 9f, 14f)
                    val alphas = floatArrayOf(0.16f, 0.09f, 0.05f, 0.025f)
                    for (i in steps.indices) {
                        val g = steps[i].dp.toPx()
                        drawRoundRect(
                            neonBrush(w, h, pill * alphas[i] / 0.9f), Offset(tl.x - g / 2f, tl.y - g / 2f),
                            Size(w + g, h + g), CornerRadius(r + g / 2f), style = Stroke(g)
                        )
                    }
                    drawRoundRect(Color(0xFF050E1E).copy(alpha = 0.62f * pill), tl, Size(w, h), CornerRadius(r))
                    val sw = 1.2.dp.toPx()
                    drawRoundRect(
                        neonBrush(w, h, pill), Offset(tl.x + sw / 2f, tl.y + sw / 2f), Size(w - sw, h - sw),
                        CornerRadius(r - sw / 2f), style = Stroke(sw)
                    )
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(texts.dot, conn == ConnState.CONNECTING, 10f)
            Spacer(Modifier.width(10.dp))
            BasicText(texts.title, style = rezText(15.5f, FontWeight.Medium, spacing = 0.24f))
        }
        BasicText(
            texts.subtitle,
            style = rezText(12f, color = if (conn == ConnState.ERROR) RezColors.Error else RezColors.Cyan).copy(textAlign = TextAlign.Center),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp, start = 24.dp, end = 24.dp)
        )
    }
}

@Composable
private fun StatsRow(connected: Boolean, traffic: TrafficSnapshot, ping: Int?) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .padding(horizontal = 16.dp)
    ) {
        Stat(RezIcons.Gauge, RezColors.Teal, "Latency", if (connected && ping != null) Pair(ping.toString(), "ms") else Pair(NA, ""), Modifier.weight(1f))
        Divider()
        Stat(RezIcons.Down, RezColors.Cyan, "Download", if (connected) formatRate(traffic.rxBps) else Pair(NA, ""), Modifier.weight(1f))
        Divider()
        Stat(RezIcons.Up, RezColors.Cyan, "Upload", if (connected) formatRate(traffic.txBps) else Pair(NA, ""), Modifier.weight(1f))
        Divider()
        val session = if (connected && traffic.available) formatBytes(traffic.rxBytes + traffic.txBytes) else Pair(NA, "")
        Stat(RezIcons.Database, RezColors.Cyan, "Session", session, Modifier.weight(1f))
    }
}

@Composable
private fun Divider() {
    Box(
        Modifier
            .padding(vertical = 6.dp)
            .width(1.dp)
            .fillMaxHeight()
            .background(RezColors.Line)
    )
}

@Composable
private fun Stat(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, label: String, value: Pair<String, String>, modifier: Modifier) {
    Column(
        modifier.semantics(mergeDescendants = true) { contentDescription = "$label ${value.first} ${value.second}".trim() },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RezIcon(icon, tint, 22.dp)
        Spacer(Modifier.height(6.dp))
        BasicText(
            buildAnnotatedString {
                append(value.first)
                if (value.second.isNotEmpty()) {
                    withStyle(SpanStyle(fontSize = 9.5.sp, color = RezColors.Muted, fontWeight = FontWeight.Normal)) {
                        append(" ")
                        append(value.second)
                    }
                }
            },
            style = rezText(15f, FontWeight.Medium),
            maxLines = 1
        )
        BasicText(label, style = rezText(10f, color = RezColors.Muted), modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
private fun RouteCard(state: VpnUiState, onOpenRoutes: () -> Unit, onImport: () -> Unit, neon: Float = 0f) {
    val p = state.profile
    RezCard(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(66.dp),
        neon = neon
    ) {
        if (p == null) {
            Row(
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "Import VPN profile" }
                    .clickable(role = Role.Button) { onImport() }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RezIcon(RezIcons.Import, RezColors.Teal, 22.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    BasicText("IMPORT PROFILE", style = rezText(13f, FontWeight.SemiBold, RezColors.Teal, 0.08f))
                    BasicText("Open a .sswan file, QR or link", style = rezText(10f, color = RezColors.Muted), modifier = Modifier.padding(top = 2.dp))
                }
                RezIcon(RezIcons.Chevron, RezColors.Cyan, 14.dp)
            }
        } else {
            var lit by remember { mutableIntStateOf(0) }
            LaunchedEffect(state.conn) {
                when (state.conn) {
                    ConnState.CONNECTING -> {
                        lit = 1; delay(900); lit = 2
                    }
                    ConnState.CONNECTED -> {
                        while (lit < 4) { lit++; delay(150) }
                    }
                    else -> lit = 0
                }
            }
            Row(
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = "Route profile ${p.name}, open routes" }
                    .clickable(role = Role.Button) { onOpenRoutes() }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier
                        .width(92.dp)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(RezColors.Teal.copy(alpha = 0.08f))
                        .border(1.dp, RezColors.Teal.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RezIcon(RezIcons.Route, RezColors.Teal, 18.dp)
                    Spacer(Modifier.width(7.dp))
                    Column {
                        BasicText(if (p.imported) "IMPORTED" else "MANUAL", style = rezText(9.5f, FontWeight.SemiBold, RezColors.Teal, 0.04f), maxLines = 1)
                        BasicText("Route Profile", style = rezText(8f, color = RezColors.Muted), maxLines = 1)
                    }
                }
                Spacer(Modifier.width(6.dp))
                val endpoint = p.location?.city ?: "Server"
                Box(Modifier.weight(1f)) {
                    Canvas(
                        Modifier
                            .fillMaxWidth()
                            .height(30.dp)
                            .padding(horizontal = 18.dp)
                    ) {
                        val y = 14.dp.toPx()
                        drawLine(
                            RezColors.Cyan.copy(alpha = 0.4f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx(),
                            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        ChainNode(RezIcons.Device, "Device", lit >= 1)
                        ChainNode(RezIcons.Diamond, "${p.protocol}\nTransport", lit >= 2)
                        ChainNode(RezIcons.Pin, "$endpoint\nEndpoint", lit >= 3)
                        ChainNode(RezIcons.Globe, "Internet\nExit", lit >= 4)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChainNode(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, lit: Boolean) {
    val border by animateColorAsState(if (lit) RezColors.Teal else RezColors.Cyan.copy(alpha = 0.5f), tween(400), label = "node")
    Column(Modifier.width(52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(28.dp)
                .drawBehind {
                    if (lit) drawCircle(Brush.radialGradient(listOf(RezColors.Teal.copy(alpha = 0.45f), Color.Transparent)), size.minDimension * 0.85f)
                }
                .clip(CircleShape)
                .background(Color(0xFF071A30))
                .border(1.dp, border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            RezIcon(icon, RezColors.Cyan, 12.dp)
        }
        BasicText(
            label,
            style = rezText(7.5f, color = RezColors.Muted).copy(textAlign = TextAlign.Center, lineHeight = 9.sp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun TrafficCard(connected: Boolean, traffic: TrafficSnapshot, neon: Float = 0f) {
    val amp by animateFloatAsState(if (connected) 1f else 0.35f, tween(800), label = "traffic")
    RezCard(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(108.dp)
            .semantics { contentDescription = "Live traffic" },
        neon = neon
    ) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RezIcon(RezIcons.Bars, RezColors.Teal, 18.dp, Modifier.alpha(0.6f + 0.4f * amp))
                Spacer(Modifier.width(8.dp))
                BasicText("Live Traffic", style = rezText(12f))
                Spacer(Modifier.width(8.dp))
                val rx = if (connected) formatRateText(traffic.rxBps ?: 0.0) else "0 bps"
                val tx = if (connected) formatRateText(traffic.txBps ?: 0.0) else "0 bps"
                BasicText("\u2193 $rx   \u2191 $tx", style = rezText(10f, color = RezColors.Muted), maxLines = 1, modifier = Modifier.weight(1f))
            }
            val totals = if (connected && traffic.available)
                "Received ${formatBytesText(traffic.rxBytes)} \u2022 Sent ${formatBytesText(traffic.txBytes)}"
            else if (connected) "Received $NA \u2022 Sent $NA" else ""
            BasicText(totals, style = rezText(9.5f, color = RezColors.Muted), maxLines = 1, modifier = Modifier.padding(top = 4.dp, start = 26.dp))
            TrafficGraph(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(top = 4.dp),
                live = connected
            )
        }
    }
}


/**
 * 1.4.1: pulsing rings around the Earth while the tunnel is being set up,
 * plus one soft ring on every tap of the globe.
 */
@Composable
private fun ConnectPulse(connecting: Boolean, taps: Int) {
    val level by animateFloatAsState(if (connecting) 1f else 0f, tween(if (connecting) 500 else 900), label = "pulseLevel")
    val inf = androidx.compose.animation.core.rememberInfiniteTransition(label = "pulse")
    val ph by inf.animateFloat(
        0f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(tween(1800, easing = androidx.compose.animation.core.LinearEasing)),
        label = "ph"
    )
    val tap = remember { androidx.compose.animation.core.Animatable(1f) }
    androidx.compose.runtime.LaunchedEffect(taps) {
        if (taps > 0) {
            tap.snapTo(0f)
            tap.animateTo(1f, tween(700, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        }
    }
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val c = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
        val r0 = minOf(size.height, size.width * 356f / 390f) * 0.36f
        if (level > 0.01f) {
            for (i in 0 until 3) {
                val u = (ph + i / 3f) % 1f
                val e = 1f - (1f - u) * (1f - u)
                val a = level * (1f - u) * (1f - u) * 0.55f
                drawCircle(
                    androidx.compose.ui.graphics.Brush.radialGradient(
                        0.86f to Color.Transparent, 0.97f to RezColors.Cyan.copy(alpha = a), 1f to Color.Transparent,
                        center = c, radius = r0 * (1.02f + 0.55f * e)
                    ),
                    radius = r0 * (1.02f + 0.55f * e), center = c
                )
            }
        }
        if (tap.value < 1f) {
            val u = tap.value
            drawCircle(
                RezColors.Teal.copy(alpha = 0.45f * (1f - u)), radius = r0 * (0.95f + 0.4f * u), center = c,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f * density * (1f - u) + 0.5f)
            )
        }
    }
}
