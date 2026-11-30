/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.strongswan.android.rez.data.TrafficHistory
import org.strongswan.android.rez.data.VpnRepository
import java.util.Locale
import kotlin.math.max

/* ------------------------------------------------------------------ */
/* formatting (real values only, "–" when unavailable)                 */

const val NA = "\u2013"

/** value + unit for a throughput in bits/s */
fun formatRate(bps: Double?): Pair<String, String> {
    if (bps == null || bps.isNaN()) return Pair(NA, "")
    return when {
        bps >= 1e9 -> Pair(String.format(Locale.US, "%.2f", bps / 1e9), "Gbps")
        bps >= 1e6 -> Pair(String.format(Locale.US, "%.1f", bps / 1e6), "Mbps")
        bps >= 1e3 -> Pair(String.format(Locale.US, "%.0f", bps / 1e3), "Kbps")
        else -> Pair(String.format(Locale.US, "%.0f", bps), "bps")
    }
}

/** value + unit for a byte count */
fun formatBytes(bytes: Long?): Pair<String, String> {
    if (bytes == null || bytes < 0) return Pair(NA, "")
    val b = bytes.toDouble()
    return when {
        b >= 1024.0 * 1024 * 1024 -> Pair(String.format(Locale.US, "%.2f", b / (1024.0 * 1024 * 1024)), "GB")
        b >= 1024.0 * 1024 -> Pair(String.format(Locale.US, "%.1f", b / (1024.0 * 1024)), "MB")
        b >= 1024.0 -> Pair(String.format(Locale.US, "%.0f", b / 1024.0), "KB")
        else -> Pair(String.format(Locale.US, "%.0f", b), "B")
    }
}

fun formatBytesText(bytes: Long?): String = formatBytes(bytes).let { if (it.second.isEmpty()) it.first else "${it.first} ${it.second}" }
fun formatRateText(bps: Double?): String = formatRate(bps).let { if (it.second.isEmpty()) it.first else "${it.first} ${it.second}" }

fun formatDuration(ms: Long): String {
    val s = max(0L, ms / 1000)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%02d:%02d", m, sec)
}

/* ------------------------------------------------------------------ */

/** translucent dark card with a thin cyan border (spec section 39) */
@Composable
fun RezCard(modifier: Modifier = Modifier, radius: Dp = 16.dp, neon: Float = 0f, content: @Composable BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(radius)
    Box(
        modifier
            .neonGlow(neon, radius)
            .clip(shape)
            .background(RezColors.Card, shape)
            .border(1.dp, RezColors.Line, shape)
            .neonBorder(neon, radius),
        content = content
    )
}

/* ------------------------------------------------------------------ */
/* neon borders of the connected aurora scene (demo v14)               */

/** cyan -> teal -> violet -> magenta, as the demo's 100deg gradient */
fun neonBrush(w: Float, h: Float, alpha: Float): Brush = Brush.linearGradient(
    0f to Color(63, 210, 255).copy(alpha = 0.95f * alpha),
    0.35f to Color(47, 240, 192).copy(alpha = 0.55f * alpha),
    0.75f to Color(150, 90, 255).copy(alpha = 0.75f * alpha),
    1f to Color(220, 90, 255).copy(alpha = 0.9f * alpha),
    start = Offset(0f, 0f), end = Offset(w, h * 0.18f)
)

/** gradient border drawn over the card's own border (alpha = scene level) */
fun Modifier.neonBorder(level: Float, radius: Dp): Modifier = if (level <= 0.003f) this else drawWithContent {
    drawContent()
    val sw = 1.2.dp.toPx()
    val r = radius.toPx()
    drawRoundRect(
        neonBrush(size.width, size.height, level),
        topLeft = Offset(sw / 2f, sw / 2f),
        size = Size(size.width - sw, size.height - sw),
        cornerRadius = CornerRadius(r - sw / 2f),
        style = Stroke(sw)
    )
}

/**
 * soft outer glow around a card (Compose can't blur cheaply on older
 * Android versions, so a few widening translucent strokes approximate the
 * demo's box-shadow)
 */
fun Modifier.neonGlow(level: Float, radius: Dp): Modifier = if (level <= 0.003f) this else drawBehind {
    val r = radius.toPx()
    val steps = floatArrayOf(2f, 5f, 9f, 14f)
    val alphas = floatArrayOf(0.16f, 0.09f, 0.05f, 0.025f)
    for (i in steps.indices) {
        val g = steps[i].dp.toPx()
        drawRoundRect(
            neonBrush(size.width, size.height, level * alphas[i] / 0.9f),
            topLeft = Offset(-g / 2f, -g / 2f),
            size = Size(size.width + g, size.height + g),
            cornerRadius = CornerRadius(r + g / 2f),
            style = Stroke(g)
        )
    }
}

/**
 * Live traffic graph: two series (download cyan->teal with a soft fill,
 * upload blue) from the real sample buffer.  Scrolls smoothly between the
 * 1 s samples while connected; flat line otherwise.  Paths are reused.
 */
@Composable
fun TrafficGraph(modifier: Modifier, live: Boolean, showGrid: Boolean = true) {
    val version by VpnRepository.historyVersion.collectAsState()
    val history: TrafficHistory = VpnRepository.history
    var now by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    if (live) {
        LaunchedEffect(Unit) {
            while (true) {
                withFrameNanos { now = SystemClock.uptimeMillis() }
            }
        }
    }
    val rxPath = remember { Path() }
    val txPath = remember { Path() }
    val fillPath = remember { Path() }
    val gridColor = remember { Color(0x1A50AAFF) }
    val lineBrush = remember { Brush.horizontalGradient(listOf(RezColors.Teal, RezColors.Cyan)) }
    val fillBrush = remember { Brush.verticalGradient(listOf(RezColors.Cyan.copy(alpha = 0.28f), Color.Transparent)) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val txStroke = remember(density) { with(density) { Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round) } }
    val rxStroke = remember(density) { with(density) { Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round) } }
    val txColor = remember { RezColors.Blue.copy(alpha = 0.8f) }

    Canvas(modifier) {
        if (version < 0L) return@Canvas
        val w = size.width
        val h = size.height
        if (showGrid) {
            for (i in 1..3) {
                val y = h * i / 4f
                drawLine(gridColor, Offset(0f, y), Offset(w, y), 0.6f)
            }
            for (i in 1..5) {
                val x = w * i / 6f
                drawLine(gridColor, Offset(x, 0f), Offset(x, h), 0.6f)
            }
        }
        val n = history.capacity
        val maxV = max(history.max(), 64_000f) * 1.15f
        val dx = w / (n - 2)
        val scroll = if (live) ((now - history.lastSampleAt) / 1000f).coerceIn(0f, 1f) else 1f
        val base = h - 2f
        fun y(v: Float) = base - (v / maxV) * (h - 6f)
        fun build(path: Path, rx: Boolean) {
            path.reset()
            var px = 0f
            var py = 0f
            for (i in 0 until n) {
                val v = if (rx) history.rxAt(i) else history.txAt(i)
                val x = (i - scroll) * dx
                val yy = y(v)
                if (i == 0) {
                    path.moveTo(x, yy)
                } else {
                    val mx = (px + x) / 2f
                    path.quadraticTo(px, py, mx, (py + yy) / 2f)
                }
                px = x; py = yy
            }
            path.lineTo(px, py)
        }
        build(rxPath, true)
        build(txPath, false)
        fillPath.reset()
        fillPath.addPath(rxPath)
        fillPath.lineTo(w + dx, h)
        fillPath.lineTo(-dx, h)
        fillPath.close()
        drawPath(fillPath, fillBrush)
        drawPath(txPath, txColor, style = txStroke)
        drawPath(rxPath, lineBrush, style = rxStroke)
    }
}
