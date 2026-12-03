/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.strongswan.android.rez.data.SubUsage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private val RingTrack = Color(0xFF163A57)
private val DataColors = listOf(Color(0xFF8EEAFF), Color(0xFF2FF0C0))
private val TimeColors = listOf(Color(0xFFB9A6FF), Color(0xFF5FC8EE))
private val RingLabel = Color(0xFF7FA7C4)
private val RingSmall = Color(0xFF6FD9F0)
private val RingCaption = Color(0xFF9DB4C8)

/**
 * Data (left) and time (right) rings of a subscription, from the server's
 * Subscription-Userinfo header.  Both rings fill up when the card appears and
 * again after every update ([animKey]).
 */
@Composable
fun UsageRings(usage: SubUsage, animKey: Any?) {
    val now = System.currentTimeMillis() / 1000
    val progress = remember(animKey) { Animatable(0f) }
    LaunchedEffect(animKey) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(1100, easing = FastOutSlowInEasing))
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (usage.dataLimited) {
            UsageRing(
                "DATA", usage.dataFraction() * progress.value, DataColors, false,
                SubUsage.formatBytes(usage.used), "of ${SubUsage.formatBytes(usage.total)}",
                "${SubUsage.formatBytes(usage.dataLeft())} left"
            )
        } else {
            UsageRing("DATA", progress.value, DataColors, true, "", "Unlimited", "${SubUsage.formatBytes(usage.used)} used")
        }
        Box(Modifier.width(1.dp).height(96.dp).background(Color(0xFF1E4563)))
        if (usage.timeLimited) {
            val days = usage.daysLeft(now)
            val period = usage.periodLength()
            val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(usage.expire * 1000))
            UsageRing(
                "TIME", usage.timeFraction(now) * progress.value, TimeColors, false,
                "$days day${if (days == 1L) "" else "s"}",
                if (period > 0) "of $period days" else "left",
                (if (usage.expire <= now) "Expired " else "Expires ") + date
            )
        } else {
            UsageRing("TIME", progress.value, TimeColors, true, "", "Unlimited", "No expiry")
        }
    }
}

@Composable
private fun UsageRing(
    label: String, fraction: Float, colors: List<Color>, unlimited: Boolean,
    big: String, small: String, caption: String, size: Dp = 112.dp
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(size)) {
                val stroke = this.size.minDimension * 0.073f
                val glow = stroke * 1.8f
                val inset = glow / 2
                val arcSize = Size(this.size.width - 2 * inset, this.size.height - 2 * inset)
                val topLeft = Offset(inset, inset)
                val brush = Brush.linearGradient(colors, Offset.Zero, Offset(this.size.width, this.size.height))
                drawArc(RingTrack, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
                val sweep = 360f * fraction.coerceIn(0f, 1f)
                if (sweep > 0.5f) {
                    drawArc(brush, -90f, sweep, false, topLeft, arcSize, alpha = 0.22f, style = Stroke(glow, cap = StrokeCap.Round))
                    drawArc(brush, -90f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    if (!unlimited || fraction < 0.999f) {
                        val r = arcSize.width / 2
                        val a = Math.toRadians((-90f + sweep).toDouble())
                        val c = Offset(this.size.width / 2 + r * cos(a).toFloat(), this.size.height / 2 + r * sin(a).toFloat())
                        drawCircle(Color(0xFFE8FCFF).copy(alpha = 0.35f), stroke * 0.68f, c)
                        drawCircle(Color(0xFFF2FEFF), stroke * 0.36f, c)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(label, style = rezText(8.5f, color = RingLabel, spacing = 0.18f))
                if (unlimited) {
                    BasicText("\u221E", style = rezText(30f, color = DataColors[0]))
                } else {
                    BasicText(big, style = rezText(16f, FontWeight.Bold, color = Color.White), modifier = Modifier.padding(top = 2.dp))
                }
                BasicText(small, style = rezText(9f, color = RingSmall))
            }
        }
        BasicText(
            caption, style = rezText(10f, color = RingCaption).copy(textAlign = TextAlign.Center),
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}
