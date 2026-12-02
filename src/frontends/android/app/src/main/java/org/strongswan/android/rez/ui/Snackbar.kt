/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** app wide short messages (replaces Toasts) */
object RezSnack {
    data class Msg(val text: String, val error: Boolean, val id: Long = System.nanoTime())

    private val _msg = MutableStateFlow<Msg?>(null)
    val msg: StateFlow<Msg?> = _msg

    fun show(text: String, error: Boolean = false) {
        _msg.value = Msg(text, error)
    }

    fun clear(m: Msg) {
        if (_msg.value?.id == m.id) _msg.value = null
    }
}

/** host for [RezSnack] messages; place at the bottom of a screen */
@Composable
fun RezSnackHost(modifier: Modifier = Modifier) {
    val m by RezSnack.msg.collectAsState()
    var shown by remember { mutableStateOf<RezSnack.Msg?>(null) }
    if (m != null) shown = m
    LaunchedEffect(m?.id) {
        val cur = m ?: return@LaunchedEffect
        delay(if (cur.text.length > 60) 4200 else 2800)
        RezSnack.clear(cur)
    }
    SnackBox(m != null, shown?.text ?: "", shown?.error == true, modifier) { m?.let { RezSnack.clear(it) } }
}

/** local snackbar: shows [message] until it times out, then calls [onDone] */
@Composable
fun RezSnackbar(message: String?, modifier: Modifier = Modifier, onDone: () -> Unit) {
    var last by remember { mutableStateOf("") }
    if (message != null) last = message
    LaunchedEffect(message) {
        if (message != null) {
            delay(2800)
            onDone()
        }
    }
    SnackBox(message != null, last, message?.let { it.startsWith("Could not") || it.contains("must") || it.startsWith("Enter") || it.startsWith("Choose") } == true, modifier, onDone)
}

@Composable
private fun SnackBox(visible: Boolean, text: String, error: Boolean, modifier: Modifier, onTap: () -> Unit) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible,
            enter = slideInVertically(spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)) { it } +
                fadeIn(tween(180)) + scaleIn(initialScale = 0.94f),
            exit = slideOutVertically(tween(220)) { it / 2 } + fadeOut(tween(200))
        ) {
            val accent = if (error) RezColors.Error else RezColors.Teal
            val shape = RoundedCornerShape(16.dp)
            Row(
                Modifier
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Brush.horizontalGradient(listOf(Color(0xF20C2140), Color(0xF2081A30))), shape)
                    .border(1.dp, accent.copy(alpha = 0.45f), shape)
                    .clickable { onTap() }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                Spacer(Modifier.width(12.dp))
                BasicText(text, style = rezText(13.5f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
