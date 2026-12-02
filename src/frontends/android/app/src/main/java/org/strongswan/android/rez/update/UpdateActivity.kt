/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.update

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.strongswan.android.rez.ui.FormTopBar
import org.strongswan.android.rez.ui.Logo
import org.strongswan.android.rez.ui.RezColors
import org.strongswan.android.rez.ui.RezPrimaryButton
import org.strongswan.android.rez.ui.RezSecondaryButton
import org.strongswan.android.rez.ui.RezSpinner
import org.strongswan.android.rez.ui.RezTheme
import org.strongswan.android.rez.ui.rezText
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** check / download / install screen for app updates */
class UpdateActivity : ComponentActivity() {
    private sealed class St {
        object Checking : St()
        data class UpToDate(val latest: String) : St()
        data class Available(val info: ReleaseInfo) : St()
        data class Downloading(val info: ReleaseInfo, val done: Long, val total: Long, val speed: Double) : St()
        data class Ready(val info: ReleaseInfo, val file: File) : St()
        data class Failed(val message: String, val info: ReleaseInfo?) : St()
    }

    private var state by mutableStateOf<St>(St.Checking)
    private var job: Job? = null
    @Volatile private var cancel = false
    private var pendingInstall: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        val autoStart = intent.getBooleanExtra(EXTRA_START, false)
        setContent { RezTheme { Screen(autoStart) } }
    }

    override fun onResume() {
        super.onResume()
        /* back from the "install unknown apps" settings page */
        val f = pendingInstall
        if (f != null && canInstall()) {
            pendingInstall = null
            install(f)
        }
    }

    private fun canInstall() = Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()

    private fun install(file: File) {
        if (!canInstall()) {
            pendingInstall = file
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(i)
    }

    @Composable
    private fun Screen(autoStart: Boolean) {
        val scope = rememberCoroutineScope()
        fun startDownload(info: ReleaseInfo) {
            cancel = false
            val cached = Updates.apkFile(this, info.version)
            if (cached.exists() && (info.size <= 0 || cached.length() == info.size)) {
                state = St.Ready(info, cached); return
            }
            state = St.Downloading(info, 0, info.size, 0.0)
            job = scope.launch {
                state = try {
                    val f = Updates.download(this@UpdateActivity, info, { cancel }) { d, t, s ->
                        state = St.Downloading(info, d, t, s)
                    }
                    St.Ready(info, f)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    St.Available(info)
                } catch (e: Exception) {
                    St.Failed(e.message ?: "Download failed", info)
                }
            }
        }
        fun check() {
            state = St.Checking
            scope.launch {
                state = try {
                    val info = Updates.fetchLatest()
                    Updates.markAnnounced(this@UpdateActivity, info.version)
                    if (Updates.isNewer(info.version)) St.Available(info) else St.UpToDate(info.version)
                } catch (e: Exception) {
                    St.Failed(e.message ?: "Could not check for updates", null)
                }
                val s = state
                if (autoStart && s is St.Available) startDownload(s.info)
            }
        }
        LaunchedEffect(Unit) { check() }

        Box(Modifier.fillMaxSize().background(Color(0xFF02060F))) {
            StarrySky()
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                FormTopBar("Update") { cancel = true; finish() }
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(Modifier.height(18.dp))
                    val s = state
                    val progress = when (s) {
                        is St.Downloading -> if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else 0f
                        is St.Ready -> 1f
                        else -> 0f
                    }
                    WaveRing(progress, s is St.Downloading, s is St.Ready, s is St.Checking)
                    Spacer(Modifier.height(22.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Logo(26f)
                        Spacer(Modifier.width(10.dp))
                        val v = when (s) {
                            is St.Available -> s.info.version
                            is St.Downloading -> s.info.version
                            is St.Ready -> s.info.version
                            is St.Failed -> s.info?.version ?: Updates.current
                            else -> Updates.current
                        }
                        BasicText("REZ VPN \u00b7 v$v", style = rezText(17f, FontWeight.Medium))
                    }
                    Spacer(Modifier.height(8.dp))
                    AnimatedContent(s::class, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(200)) }, label = "st") { _ ->
                        BasicText(
                            when (s) {
                                St.Checking -> "Checking for updates\u2026"
                                is St.UpToDate -> "You have the latest version"
                                is St.Available -> "A new version is available \u2022 you have ${Updates.current}"
                                is St.Downloading -> "${mb(s.done)} of ${if (s.total > 0) mb(s.total) else "?"} \u2022 ${mb(s.speed.toLong())}/s"
                                is St.Ready -> "Downloaded \u2022 ready to install"
                                is St.Failed -> s.message
                            },
                            style = rezText(13f, color = if (s is St.Failed) RezColors.Error else RezColors.Muted2, ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    val notes = when (s) {
                        is St.Available -> s.info.notes
                        is St.Downloading -> s.info.notes
                        is St.Ready -> s.info.notes
                        else -> ""
                    }
                    if (notes.isNotBlank()) {
                        Spacer(Modifier.height(20.dp))
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                                .background(Color(0x660C2140)).padding(16.dp)
                        ) {
                            BasicText("WHAT'S NEW", style = rezText(10f, FontWeight.Medium, RezColors.Muted, 0.12f))
                            Spacer(Modifier.height(8.dp))
                            BasicText(cleanNotes(notes), style = rezText(13f, color = RezColors.Ink))
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp)) {
                    when (val s = state) {
                        St.Checking -> {}
                        is St.UpToDate -> RezSecondaryButton("Check again", { check() }, Modifier.fillMaxWidth())
                        is St.Available -> RezPrimaryButton("Download", { startDownload(s.info) })
                        is St.Downloading -> RezSecondaryButton("Cancel", { cancel = true; job?.cancel() }, Modifier.fillMaxWidth())
                        is St.Ready -> RezPrimaryButton("Install", { install(s.file) })
                        is St.Failed -> RezPrimaryButton("Try again", { if (s.info != null) startDownload(s.info) else check() })
                    }
                }
            }
        }
    }

    private fun cleanNotes(s: String): String = s.lines().joinToString("\n") { l ->
        l.trim().replace(Regex("^#+\\s*"), "").replace(Regex("^[-*]\\s+"), "\u2022 ").replace("**", "").replace("`", "")
    }.replace(Regex("\n{3,}"), "\n\n").trim()

    private fun mb(b: Long) = String.format(Locale.US, "%.1f MB", b / 1048576.0)

    companion object {
        const val EXTRA_START = "start_download"
    }
}

/** dark sky with stars and slow aurora light */
@Composable
private fun StarrySky() {
    val stars = remember {
        val r = Random(7)
        List(140) { Triple(Offset(r.nextFloat(), r.nextFloat() * 0.8f), r.nextFloat() * 1.6f + 0.4f, r.nextFloat() * 6.28f) }
    }
    val inf = rememberInfiniteTransition(label = "sky")
    val t by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(16000, easing = LinearEasing)), label = "t")
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xFF041026), Color(0xFF030915), Color(0xFF02060F))))
        val a = t * 2f * PI.toFloat()
        drawCircle(
            Brush.radialGradient(listOf(Color(0x5500E5C5), Color(0x2200C2FF), Color.Transparent),
                center = Offset(w * (0.3f + 0.08f * sin(a)), h * 0.22f), radius = w * 0.9f),
            radius = w * 0.9f, center = Offset(w * (0.3f + 0.08f * sin(a)), h * 0.22f)
        )
        drawCircle(
            Brush.radialGradient(listOf(Color(0x447A5CFF), Color(0x182A7BFF), Color.Transparent),
                center = Offset(w * (0.78f + 0.06f * cos(a)), h * 0.12f), radius = w * 0.7f),
            radius = w * 0.7f, center = Offset(w * (0.78f + 0.06f * cos(a)), h * 0.12f)
        )
        for ((p, s, ph) in stars) {
            val tw = 0.45f + 0.55f * (0.5f + 0.5f * sin(a * 3f + ph))
            drawCircle(Color.White.copy(alpha = 0.75f * tw), radius = s, center = Offset(p.x * w, p.y * h))
        }
    }
}

/** circular progress with a wavy teal -> cyan glowing edge */
@Composable
private fun WaveRing(progress: Float, active: Boolean, done: Boolean, busy: Boolean) {
    val p by animateFloatAsState(progress, tween(350), label = "p")
    val inf = rememberInfiniteTransition(label = "wave")
    val phase by inf.animateFloat(0f, 2f * PI.toFloat(), infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "ph")
    val amp by animateFloatAsState(if (active) 1f else if (busy) 0.6f else 0.25f, tween(600), label = "amp")
    Box(Modifier.size(230.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height / 2)
            val r = size.minDimension * 0.38f
            val waveA = size.minDimension * 0.012f * amp
            drawCircle(Color(0x1F3FD2FF), r, c, style = Stroke(size.minDimension * 0.035f))
            val sweep = if (busy) 0.28f else p
            if (sweep > 0.001f) {
                val path = Path()
                val n = 220
                val start = if (busy) phase else 0f
                for (i in 0..n) {
                    val u = i / n.toFloat() * sweep
                    val th = -PI.toFloat() / 2 + u * 2f * PI.toFloat() + start
                    val rr = r + waveA * sin(u * 2f * PI.toFloat() * 9f - phase * 2f)
                    val x = c.x + rr * cos(th); val y = c.y + rr * sin(th)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                val brush = Brush.sweepGradient(listOf(Color(0xFF00E5C5), Color(0xFF00C2FF), Color(0xFF7FE9FF), Color(0xFF00E5C5)), c)
                rotate(0f, c) {
                    drawPath(path, brush, alpha = 0.18f, style = Stroke(size.minDimension * 0.11f, cap = StrokeCap.Round))
                    drawPath(path, brush, alpha = 0.35f, style = Stroke(size.minDimension * 0.06f, cap = StrokeCap.Round))
                    drawPath(path, brush, style = Stroke(size.minDimension * 0.028f, cap = StrokeCap.Round))
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (busy) RezSpinner(34.dp)
            else {
                BasicText("${(p * 100).toInt()}%", style = rezText(44f, FontWeight.Light, RezColors.Ink))
                BasicText(if (done) "complete" else if (active) "downloading" else "ready", style = rezText(11f, FontWeight.Medium, RezColors.Muted, 0.14f))
            }
        }
    }
}
