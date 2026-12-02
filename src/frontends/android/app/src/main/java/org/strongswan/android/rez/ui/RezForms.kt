/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/* Shared REZ form components: screens and dialogs outside the home screen
 * (profile import, manual profile, subscription link) in the v12 look:
 * dark navy, glass cards with a thin cyan line, cyan/teal accents, Inter Tight */

object RezFormIcons {
    val Eye = rezIcon("eye", listOf("M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"), 1.6f)
    val EyeOff = rezIcon("eyeoff", listOf("M3 3l18 18", "M10.6 6.1A10 10 0 0 1 12 6c6.4 0 10 6 10 6a17 17 0 0 1-3.2 3.8", "M6.6 6.6C3.9 8.3 2 12 2 12s3.6 6 10 6c1.7 0 3.2-.4 4.5-1", "M9.9 9.9a3 3 0 0 0 4.2 4.2"), 1.6f)
    val Lock = rezIcon("lock", listOf("M6 11h12v9H6z", "M8.5 11V8a3.5 3.5 0 0 1 7 0v3"), 1.6f)
    val User = rezIcon("user", listOf("M8 8a4 4 0 1 0 8 0a4 4 0 1 0 -8 0", "M4 21c0-4 3.6-6.5 8-6.5s8 2.5 8 6.5"), 1.6f)
    val Server = rezIcon("server", listOf("M4 4h16v6H4zM4 14h16v6H4z", "M8 7h.01M8 17h.01"), 1.7f)
    val Warn = rezIcon("warn", listOf("M12 3l10 18H2z", "M12 10v5M12 18h.01"), 1.7f)
    val Cert = rezIcon("cert", listOf("M4 4h16v12H4z", "M8 8h8M8 11h5", "M15 16l-1 5 3-1.5 3 1.5-1-5"), 1.6f)
    val Check = rezIcon("check", listOf("M5 12.5l4.5 4.5L19 7.5"), 2f)
}

/** full screen background: navy gradient with a soft cyan glow at the top */
@Composable
fun RezScreenBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF061427), Color(0xFF030A16), Color(0xFF02060F))))
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                Brush.radialGradient(
                    listOf(Color(0x332A7BFF), Color(0x1400D9FF), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.08f), radius = size.width * 0.95f
                ),
                radius = size.width * 0.95f, center = Offset(size.width * 0.5f, size.height * 0.08f)
            )
        }
        content()
    }
}

/** glass card: translucent navy, thin cyan border, top highlight */
@Composable
fun GlassCard(modifier: Modifier = Modifier, radius: Dp = 20.dp, borderColor: Color = RezColors.Line, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xB30C2140), Color(0x99071528))), shape)
            .border(1.dp, borderColor, shape)
            .padding(16.dp),
        content = content
    )
}

@Composable
fun CircleIconButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(Color(0x400A2846))
            .border(1.dp, RezColors.Line, CircleShape)
            .semantics { contentDescription = description }
            .clickable(role = Role.Button) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        RezIcon(icon, RezColors.Ink, 18.dp)
    }
}

/** small label above a value / field */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    BasicText(text.uppercase(), style = rezText(10f, FontWeight.Medium, RezColors.Muted, 0.12f), modifier = modifier)
}

/** row of the profile card: icon, label, value */
@Composable
fun InfoRow(icon: ImageVector, label: String, value: String, valueColor: Color = RezColors.Ink, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x2600D9FF)).border(1.dp, Color(0x3300D9FF), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) { RezIcon(icon, RezColors.Cyan, 17.dp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            FieldLabel(label)
            Spacer(Modifier.height(3.dp))
            BasicText(value, style = rezText(14.5f, FontWeight.Medium, valueColor), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) trailing()
    }
}

/**
 * Text field in the REZ style.  [locked] shows a read-only value (from the
 * profile), [password] adds the show/hide toggle.
 */
@Composable
fun RezTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    icon: ImageVector? = null,
    password: Boolean = false,
    locked: Boolean = false,
    error: String? = null,
    helper: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    var visible by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val borderColor = when {
        error != null -> RezColors.Error.copy(alpha = 0.8f)
        focused -> RezColors.Cyan.copy(alpha = 0.85f)
        else -> RezColors.Line
    }
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.fillMaxWidth()) {
        FieldLabel(label, Modifier.padding(start = 2.dp, bottom = 6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(shape)
                .background(if (locked) Color(0x33061426) else Color(0x80061426), shape)
                .border(1.dp, borderColor, shape)
                .padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                RezIcon(icon, if (focused) RezColors.Cyan else RezColors.Muted2, 18.dp)
                Spacer(Modifier.width(10.dp))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = !locked,
                    singleLine = true,
                    textStyle = rezText(15f, color = if (locked) RezColors.Muted2 else RezColors.Ink),
                    cursorBrush = SolidColor(RezColors.Cyan),
                    visualTransformation = if (password && !visible) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = label }
                        .onFocusChanged { focused = it.isFocused }
                )
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    BasicText(placeholder, style = rezText(15f, color = RezColors.Secondary))
                }
            }
            if (locked) {
                RezIcon(RezFormIcons.Lock, RezColors.Secondary, 16.dp, Modifier.padding(end = 10.dp))
            } else if (password) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .semantics { contentDescription = if (visible) "Hide password" else "Show password" }
                        .clickable(role = Role.Button) { visible = !visible },
                    contentAlignment = Alignment.Center
                ) {
                    RezIcon(if (visible) RezFormIcons.EyeOff else RezFormIcons.Eye, RezColors.Cyan, 19.dp)
                }
            }
        }
        val below = error ?: helper
        if (below != null) {
            BasicText(
                below,
                style = rezText(11.5f, color = if (error != null) RezColors.Error else RezColors.Muted),
                modifier = Modifier.padding(start = 4.dp, top = 6.dp)
            )
        }
    }
}

/** primary action: teal -> cyan gradient pill */
@Composable
fun RezPrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(shape)
            .background(
                if (enabled) Brush.horizontalGradient(listOf(Color(0xFF00E5C5), Color(0xFF00C2FF)))
                else Brush.horizontalGradient(listOf(Color(0x3300E5C5), Color(0x3300C2FF))),
                shape
            )
            .semantics { contentDescription = text }
            .clickable(enabled = enabled, role = Role.Button) { onClick() },
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val fg = if (enabled) Color(0xFF02141C) else Color(0x80E6F3FF)
        if (icon != null) {
            RezIcon(icon, fg, 18.dp)
            Spacer(Modifier.width(8.dp))
        }
        BasicText(text, style = rezText(15.5f, FontWeight.SemiBold, fg, 0.01f))
    }
}

/** secondary action: outlined cyan */
@Composable
fun RezSecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .height(48.dp)
            .clip(shape)
            .border(1.dp, RezColors.Cyan.copy(alpha = if (enabled) 0.45f else 0.15f), shape)
            .background(Color(0x1400D9FF), shape)
            .semantics { contentDescription = text }
            .clickable(enabled = enabled, role = Role.Button) { onClick() }
            .padding(horizontal = 16.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val fg = RezColors.Cyan.copy(alpha = if (enabled) 1f else 0.35f)
        if (icon != null) {
            RezIcon(icon, fg, 16.dp)
            Spacer(Modifier.width(8.dp))
        }
        BasicText(text, style = rezText(14f, FontWeight.Medium, fg))
    }
}

/** plain text action */
@Composable
fun RezTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = RezColors.Muted2) {
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .semantics { contentDescription = text }
            .clickable(role = Role.Button) { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        BasicText(text, style = rezText(14f, FontWeight.Medium, color), maxLines = 1)
    }
}

/** amber/red notice inside a screen */
@Composable
fun RezNotice(text: String, error: Boolean = false) {
    val c = if (error) RezColors.Error else Color(0xFFFFB648)
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.copy(alpha = 0.10f), shape)
            .border(1.dp, c.copy(alpha = 0.35f), shape)
            .padding(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        RezIcon(RezFormIcons.Warn, c, 17.dp)
        Spacer(Modifier.width(10.dp))
        BasicText(text, style = rezText(12.5f, color = c.copy(alpha = 0.95f)))
    }
}

/** spinning cyan arc */
@Composable
fun RezSpinner(size: Dp = 28.dp) {
    val inf = rememberInfiniteTransition(label = "spin")
    val a by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Restart), label = "a")
    Canvas(Modifier.size(size).rotate(a)) {
        drawArc(
            Brush.sweepGradient(listOf(Color.Transparent, RezColors.Cyan)), 0f, 300f, false,
            style = Stroke(width = size.toPx() * 0.1f, cap = StrokeCap.Round)
        )
    }
}

/** dialog in the REZ style (title, body, actions) */
@Composable
fun RezDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmText: String,
    onConfirm: () -> Unit,
    dismissText: String? = "Cancel",
    confirmEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier
                .padding(horizontal = 22.dp)
                .fillMaxWidth()
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xFF0C2140), Color(0xFF071528))), shape)
                .border(1.dp, Color(0x5550AAFF), shape)
                .padding(20.dp)
        ) {
            BasicText(title, style = rezText(18f, FontWeight.Medium))
            Spacer(Modifier.height(12.dp))
            content()
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (dismissText != null) {
                    RezTextButton(dismissText, onDismiss)
                }
                Spacer(Modifier.weight(1f))
                RezPrimaryButton(confirmText, onConfirm, Modifier.width(150.dp), enabled = confirmEnabled)
            }
        }
    }
}

/** centered title used by full screen forms */
@Composable
fun FormTopBar(title: String, onClose: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        CircleIconButton(RezIcons.Close, "Close", onClose, Modifier.align(Alignment.CenterStart))
        BasicText(title, style = rezText(16f, FontWeight.Medium), modifier = Modifier.align(Alignment.Center), maxLines = 1)
    }
}

/* ------------------------------------------------------------------ */
/* 1.4.1: switches, choice chips and sheets used by the profile editor */

/** REZ switch: teal track with a glowing thumb */
@Composable
fun RezSwitch(checked: Boolean, onChange: (Boolean) -> Unit, description: String) {
    val pos by animateFloatAsState(if (checked) 1f else 0f, tween(220), label = "sw")
    val track = lerp(Color(0x33AACDF0), RezColors.Teal, pos)
    Box(
        Modifier
            .size(width = 46.dp, height = 28.dp)
            .clip(CircleShape)
            .background(if (checked) Brush.horizontalGradient(listOf(Color(0xFF00E5C5), Color(0xFF00C2FF))) else SolidColor(track))
            .border(1.dp, if (checked) Color.Transparent else RezColors.Line, CircleShape)
            .semantics { contentDescription = description }
            .clickable(role = Role.Switch) { onChange(!checked) }
            .padding(3.dp)
    ) {
        Box(
            Modifier
                .padding(start = (18f * pos).dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(if (checked) Color(0xFF02141C) else Color(0xFFCFE3F5))
        )
    }
}

/** row with a title, optional subtitle and a switch */
@Composable
fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit, icon: ImageVector? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Switch) { onChange(!checked) }
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            RezIcon(icon, RezColors.Cyan, 19.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            BasicText(title, style = rezText(14f))
            if (subtitle != null) BasicText(subtitle, style = rezText(11.5f, color = RezColors.Muted), modifier = Modifier.padding(top = 2.dp))
        }
        RezSwitch(checked, onChange, title)
    }
}

/** segmented choice: one of several pills */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
    ) {
        for ((value, label) in options) {
            val on = value == selected
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier
                    .clip(shape)
                    .background(if (on) RezColors.Teal.copy(alpha = 0.14f) else Color(0x40061426), shape)
                    .border(1.dp, if (on) RezColors.Teal.copy(alpha = 0.75f) else RezColors.Line, shape)
                    .semantics { contentDescription = label }
                    .clickable(role = Role.RadioButton) { onSelect(value) }
                    .padding(horizontal = 13.dp, vertical = 9.dp)
            ) {
                BasicText(label, style = rezText(12.5f, if (on) FontWeight.Medium else FontWeight.Normal, if (on) RezColors.Teal else RezColors.Muted2))
            }
        }
    }
}

/** tappable value row inside a card (e.g. a certificate picker) */
@Composable
fun PickerRow(icon: ImageVector, label: String, value: String, onClick: () -> Unit, error: String? = null) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth()) {
        FieldLabel(label, Modifier.padding(start = 2.dp, bottom = 6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(shape)
                .background(Color(0x80061426), shape)
                .border(1.dp, if (error != null) RezColors.Error.copy(alpha = 0.8f) else RezColors.Line, shape)
                .clickable(role = Role.Button) { onClick() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RezIcon(icon, RezColors.Cyan, 18.dp)
            Spacer(Modifier.width(10.dp))
            BasicText(value, style = rezText(14.5f), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            RezIcon(RezIcons.Chevron, RezColors.Cyan, 14.dp)
        }
        if (error != null) BasicText(error, style = rezText(11.5f, color = RezColors.Error), modifier = Modifier.padding(start = 4.dp, top = 6.dp))
    }
}


/** full height sheet in the REZ style, opened over a screen */
@Composable
fun RezSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() }) {
            val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.86f)
                    .clip(shape)
                    .background(Brush.verticalGradient(listOf(Color(0xFF0B1E38), Color(0xFF061426))), shape)
                    .border(1.dp, Color(0x4050AAFF), shape)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                    .navigationBarsPadding()
                    .padding(top = 12.dp)
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(width = 40.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x40FFFFFF)))
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(title, style = rezText(17f, FontWeight.Medium), modifier = Modifier.weight(1f))
                    CircleIconButton(RezIcons.Close, "Close", onDismiss)
                }
                content()
            }
        }
    }
}

