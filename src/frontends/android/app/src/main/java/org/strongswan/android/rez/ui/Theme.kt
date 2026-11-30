/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.strongswan.android.R

/** REZ palette (master spec section 3.1 + approved v12 demo) */
object RezColors {
    val Background = Color(0xFF030A16)
    val Surface = Color(0xFF071421)
    val Surface2 = Color(0xFF091827)
    val Surface3 = Color(0xFF0A1D2D)
    val Card = Color(0x99081628)          // rgba(8,22,42,.6)
    val Cyan = Color(0xFF3FD2FF)
    val PrimaryCyan = Color(0xFF00D9FF)
    val SecondaryCyan = Color(0xFF00AFCF)
    val Teal = Color(0xFF2FF0C0)
    val Turquoise = Color(0xFF00E5C5)
    val Blue = Color(0xFF2A7BFF)
    val Ink = Color(0xFFE6F3FF)
    val TextPrimary = Color(0xFFEAF6FF)
    val Muted = Color(0x99AACDF0)         // rgba(170,205,240,.6)
    val Muted2 = Color(0xFF8DA8BF)
    val Secondary = Color(0xFF53758D)
    val Line = Color(0x3850AAFF)          // rgba(80,170,255,.22)
    val Idle = Color(0xFF5B6B82)
    val Error = Color(0xFFFF6B7A)
}

val InterTight = FontFamily(
    Font(R.font.inter_tight_300, FontWeight.Light),
    Font(R.font.inter_tight_400, FontWeight.Normal),
    Font(R.font.inter_tight_500, FontWeight.Medium),
    Font(R.font.inter_tight_600, FontWeight.SemiBold)
)

fun rezText(size: Float, weight: FontWeight = FontWeight.Normal, color: Color = RezColors.Ink, spacing: Float = 0f) =
    TextStyle(fontFamily = InterTight, fontSize = size.sp, fontWeight = weight, color = color, letterSpacing = (spacing * size).sp)

@Composable
fun RezTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = RezColors.Teal,
            secondary = RezColors.Cyan,
            background = RezColors.Background,
            surface = RezColors.Surface2,
            onPrimary = Color(0xFF021A14),
            onSurface = RezColors.Ink,
            onBackground = RezColors.Ink,
            surfaceVariant = RezColors.Surface3,
            onSurfaceVariant = RezColors.Muted2,
            error = RezColors.Error
        ),
        content = content
    )
}

/* ------------------------------------------------------------------ */
/* icons: the SVG paths of the approved demo (24x24 viewport)          */

private fun circle(cx: Float, cy: Float, r: Float) =
    "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float) =
    "M${cx - rx} ${cy}a$rx $ry 0 1 0 ${2 * rx} 0a$rx $ry 0 1 0 ${-2 * rx} 0"

private fun icon(name: String, paths: List<String>, strokeWidth: Float = 1.5f, filled: Boolean = false): ImageVector {
    val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    for (p in paths) {
        if (filled) {
            b.addPath(pathData = addPathNodes(p), fill = SolidColor(Color.White))
        } else {
            b.addPath(
                pathData = addPathNodes(p), stroke = SolidColor(Color.White), strokeLineWidth = strokeWidth,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round
            )
        }
    }
    return b.build()
}

/** icon from SVG path data (24x24 viewport), stroked */
fun rezIcon(name: String, paths: List<String>, strokeWidth: Float = 1.5f): ImageVector = icon(name, paths, strokeWidth)

object RezIcons {
    val Gauge = icon("gauge", listOf("M4 16a8 8 0 1 1 16 0", "M12 16l4-5"))
    val Down = icon("down", listOf("M12 4v15M6 13l6 6 6-6"))
    val Up = icon("up", listOf("M12 20V5M6 11l6-6 6 6"))
    val Database = icon("db", listOf(ellipse(12f, 6f, 7f, 2.5f), "M5 6v12c0 1.4 3.1 2.5 7 2.5s7-1.1 7-2.5V6M5 12c0 1.4 3.1 2.5 7 2.5s7-1.1 7-2.5"))
    val Gear = icon("gear", listOf(circle(12f, 12f, 3f), "M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z"), 1.4f)
    val Route = icon("route", listOf(circle(6f, 18f, 2.5f), circle(18f, 18f, 2.5f), circle(12f, 6f, 2.5f), "M7.5 16l3.5-7.5M16.5 16L13 8.5M8.5 18h7"))
    val Device = icon("device", listOf("M9 2h6a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z"), 1.7f)
    val Diamond = icon("diamond", listOf("M12 2l10 10-10 10L2 12z"), filled = true)
    val Pin = icon("pin", listOf("M12 22s7-6.5 7-12a7 7 0 0 0-14 0c0 5.5 7 12 7 12z", circle(12f, 10f, 2.5f)), 1.7f)
    val Globe = icon("globe", listOf(circle(12f, 12f, 9f), "M3 12h18M12 3c3 3.5 3 14.5 0 18M12 3c-3 3.5-3 14.5 0 18"), 1.7f)
    val Import = icon("import", listOf("M12 4v11M7 10l5 5 5-5M5 20h14"), 1.6f)
    val Chevron = icon("chevron", listOf("M9 6l6 6-6 6"), 1.8f)
    val Bars = icon("bars", listOf("M4 10v4M8 7v10M12 4v16M16 8v8M20 11v2"), 1.8f)
    val Home = icon("home", listOf("M3 11l9-7 9 7v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z"), filled = true)
    val Routes = icon("routes", listOf("M3 6l6-2 6 2 6-2v14l-6 2-6-2-6 2zM9 4v14M15 6v14"))
    val Activity = icon("activity", listOf("M5 20V12M10 20V6M15 20v-9M20 20V9"))
    val Settings = icon("settings", listOf(circle(12f, 12f, 3f), "M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M4.9 19.1L7 17M17 7l2.1-2.1"))
    val File = icon("file", listOf("M14 3H6a1 1 0 0 0-1 1v16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1V8z", "M14 3v5h5"), 1.7f)
    val Qr = icon("qr", listOf("M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4z", "M14 14h2v2h-2zM18 14h2M14 18v2M18 18h2v2"), 1.6f)
    val Link = icon("link", listOf("M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1", "M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1"), 1.7f)
    val Plus = icon("plus", listOf("M12 5v14M5 12h14"), 1.8f)
    val Refresh = icon("refresh", listOf("M20 11a8 8 0 0 0-14.9-3.5", "M4 4v4h4", "M4 13a8 8 0 0 0 14.9 3.5", "M20 20v-4h-4"), 1.7f)
    val Edit = icon("edit", listOf("M4 20h4l10-10-4-4L4 16z", "M13.5 6.5l4 4"), 1.6f)
    val Trash = icon("trash", listOf("M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"), 1.6f)
    val Close = icon("close", listOf("M18 6L6 18M6 6l12 12"), 2f)
    val Check = icon("check", listOf("M5 12l5 5 9-10"), 2.2f)
    val Shield = icon("shield", listOf("M12 3l7 3v5c0 5-3.5 8.5-7 10-3.5-1.5-7-5-7-10V6z"), 1.7f)
    val Log = icon("log", listOf("M5 4h14v16H5z", "M8 9h8M8 13h8M8 17h5"), 1.6f)
    val Info = icon("info", listOf(circle(12f, 12f, 9f), "M12 11v6M12 7.5v.5"), 1.7f)
    val Bolt = icon("bolt", listOf("M13 2L4 14h7l-1 8 9-12h-7z"), 1.6f)
    val ListIcon = icon("list", listOf("M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01"), 1.8f)
}

@Composable
fun RezIcon(vector: ImageVector, tint: Color, size: Dp = 22.dp, modifier: Modifier = Modifier) {
    Image(
        painter = rememberVectorPainter(vector),
        contentDescription = null,
        colorFilter = ColorFilter.tint(tint),
        modifier = modifier.size(size)
    )
}
