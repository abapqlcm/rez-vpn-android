/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.strongswan.android.logic.CharonVpnService
import org.strongswan.android.rez.ui.ChoiceChips
import org.strongswan.android.rez.ui.FormTopBar
import org.strongswan.android.rez.ui.RezColors
import org.strongswan.android.rez.ui.RezDialog
import org.strongswan.android.rez.ui.RezIcons
import org.strongswan.android.rez.ui.RezScreenBackground
import org.strongswan.android.rez.ui.RezSnackbar
import org.strongswan.android.rez.ui.RezTextField
import org.strongswan.android.rez.ui.RezTheme
import org.strongswan.android.rez.ui.SmallButton
import org.strongswan.android.rez.ui.rezText
import java.io.File
import java.io.RandomAccessFile

/** the VPN service log in the REZ look: live, filterable, copy / share / clear */
class RezLogActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent { RezTheme { LogScreen() } }
    }

    private val file get() = File(filesDir, CharonVpnService.LOG_FILE)

    /** last ~400 KB of the log */
    private fun readTail(): List<String> {
        val f = file
        if (!f.exists()) return emptyList()
        RandomAccessFile(f, "r").use { r ->
            val len = r.length()
            val start = maxOf(0L, len - 400_000)
            r.seek(start)
            val b = ByteArray((len - start).toInt())
            r.readFully(b)
            val lines = String(b, Charsets.UTF_8).split('\n').filter { it.isNotBlank() }
            return if (start > 0) lines.drop(1) else lines
        }
    }

    private enum class Filter(val label: String) { ALL("All"), IKE("IKE"), NET("Network"), CFG("Config"), ERR("Problems") }

    @Composable
    private fun LogScreen() {
        var lines by remember { mutableStateOf<List<String>>(emptyList()) }
        var filter by remember { mutableStateOf(Filter.ALL) }
        var query by remember { mutableStateOf("") }
        var snack by remember { mutableStateOf<String?>(null) }
        var confirmClear by remember { mutableStateOf(false) }
        var follow by remember { mutableStateOf(true) }
        val list = rememberLazyListState()
        LaunchedEffect(Unit) {
            while (true) {
                val l = withContext(Dispatchers.IO) { runCatching { readTail() }.getOrDefault(emptyList()) }
                if (l.size != lines.size || l.lastOrNull() != lines.lastOrNull()) lines = l
                delay(1000)
            }
        }
        val q = query.trim().lowercase()
        val shown = lines.filter { l ->
            val tagOk = when (filter) {
                Filter.ALL -> true
                Filter.IKE -> l.contains("[IKE]") || l.contains("[ENC]")
                Filter.NET -> l.contains("[NET]") || l.contains("[KNL]")
                Filter.CFG -> l.contains("[CFG]") || l.contains("[LIB]") || l.contains("[DMN]")
                Filter.ERR -> isProblem(l)
            }
            tagOk && (q.isEmpty() || l.lowercase().contains(q))
        }
        LaunchedEffect(shown.size, follow) { if (follow && shown.isNotEmpty()) list.scrollToItem(shown.size - 1) }

        RezScreenBackground {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                FormTopBar("Log") { finish() }
                Column(Modifier.padding(horizontal = 16.dp)) {
                    RezTextField(query, { query = it }, "Search", icon = RezIcons.Globe, placeholder = "Filter lines")
                    Spacer(Modifier.padding(top = 10.dp))
                    ChoiceChips(Filter.values().map { it to it.label }, filter) { filter = it }
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xCC020A14))
                ) {
                    if (shown.isEmpty()) {
                        BasicText(
                            if (lines.isEmpty()) "The log is empty. It fills while the VPN connects." else "No lines match.",
                            style = rezText(12.5f, color = RezColors.Muted),
                            modifier = Modifier.align(Alignment.Center).padding(24.dp)
                        )
                    } else {
                        LazyColumn(state = list, contentPadding = PaddingValues(12.dp)) {
                            itemsIndexed(shown) { _, l -> LogLine(l) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton(if (follow) "Following" else "Follow", RezIcons.Down, { follow = !follow }, primary = follow)
                    Spacer(Modifier.weight(1f))
                    SmallButton("Copy", RezIcons.ListIcon, {
                        val cm = getSystemService(ClipboardManager::class.java)
                        cm.setPrimaryClip(ClipData.newPlainText("REZ VPN log", shown.takeLast(2000).joinToString("\n")))
                        snack = "Log copied"
                    })
                    SmallButton("Share", RezIcons.Up, {
                        val text = shown.takeLast(3000).joinToString("\n")
                        startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, "REZ VPN log")
                                .putExtra(Intent.EXTRA_TEXT, text), "Share log"))
                    })
                    SmallButton("Clear", RezIcons.Trash, { confirmClear = true })
                }
            }
            RezSnackbar(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 60.dp)) { snack = null }
        }
        if (confirmClear) {
            RezDialog("Clear log?", { confirmClear = false }, "Clear", {
                runCatching { RandomAccessFile(file, "rw").use { it.setLength(0) } }
                lines = emptyList()
                confirmClear = false
                snack = "Log cleared"
            }) {
                BasicText("All lines of the VPN log are removed from this device.", style = rezText(13.5f, color = RezColors.Muted2))
            }
        }
    }

    private fun isProblem(l: String): Boolean {
        val s = l.lowercase()
        return s.contains("fail") || s.contains("error") || s.contains("no proposal") || s.contains("timeout") ||
            s.contains("retransmit") || s.contains("unable") || s.contains("denied") || s.contains("invalid")
    }

    @Composable
    private fun LogLine(l: String) {
        /* "Dec  2 07:01:02 05[IKE] message" -> time, tag, message */
        val m = Regex("^(.*?\\d{2}:\\d{2}:\\d{2})\\s+(\\d+)?\\[(\\w+)]\\s?(.*)$").find(l)
        val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
        val text = buildAnnotatedString {
            if (m != null) {
                val (time, _, tag, msg) = m.destructured
                withStyle(SpanStyle(color = Color(0xFF53758D))) { append(time.trim().takeLast(8)); append(" ") }
                withStyle(SpanStyle(color = tagColor(tag))) { append(tag.padEnd(3)); append(" ") }
                withStyle(SpanStyle(color = if (isProblem(msg)) RezColors.Error else Color(0xFFCFE3F5))) { append(msg) }
            } else {
                withStyle(SpanStyle(color = Color(0xFFCFE3F5))) { append(l) }
            }
        }
        BasicText(text, style = style, modifier = Modifier.padding(vertical = 1.5.dp))
    }

    private fun tagColor(tag: String) = when (tag) {
        "IKE", "ENC" -> RezColors.Cyan
        "NET", "KNL" -> RezColors.Teal
        "CFG" -> Color(0xFFFFB648)
        "DMN", "LIB" -> Color(0xFF9C8CFF)
        else -> RezColors.Muted2
    }
}
