/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.strongswan.android.BuildConfig
import org.strongswan.android.R
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** latest release of the app on GitHub */
data class ReleaseInfo(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val size: Long,
    val pageUrl: String
)

/**
 * In-app updates from the GitHub releases of the app: check, download inside
 * the app, hand the APK to the system installer (the user confirms there).
 */
object Updates {
    const val REPO = "abapqlcm/rez-vpn-android"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val PREFS = "rez_updates"
    const val CHANNEL = "rez_updates"
    private const val WORK = "rez_update_check"
    private const val NOTIFICATION_ID = 4711

    val current: String get() = BuildConfig.VERSION_NAME

    /** last release seen by any check in this process (Settings shows it) */
    val latest = kotlinx.coroutines.flow.MutableStateFlow<ReleaseInfo?>(null)

    /** numeric compare of "1.4.10" style versions (leading "v" ignored) */
    fun isNewer(remote: String, local: String = current): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V").split('.', '-', '+')
            .map { p -> p.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** throws on network / parse errors */
    suspend fun fetchLatest(): ReleaseInfo = withContext(Dispatchers.IO) {
        val c = URL(API).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 12000
            c.readTimeout = 15000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "REZ-VPN/" + current)
            if (c.responseCode == 404) throw IllegalStateException("No release published yet")
            if (c.responseCode == 403 || c.responseCode == 429) throw IllegalStateException("GitHub is busy, try again in a few minutes")
            if (c.responseCode !in 200..299) throw IllegalStateException("Update server error (${c.responseCode})")
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val tag = j.optString("tag_name").ifEmpty { j.optString("name") }
            val assets = j.optJSONArray("assets")
            var url = ""
            var size = 0L
            if (assets != null) {
                /* prefer the stable name, otherwise any .apk */
                for (pass in 0..1) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val n = a.optString("name")
                        if ((pass == 0 && n == "rez-vpn.apk") || (pass == 1 && n.endsWith(".apk"))) {
                            url = a.optString("browser_download_url"); size = a.optLong("size"); break
                        }
                    }
                    if (url.isNotEmpty()) break
                }
            }
            if (url.isEmpty()) throw IllegalStateException("The latest release has no APK")
            ReleaseInfo(tag.removePrefix("v"), j.optString("body").trim(), url, size, j.optString("html_url")).also { latest.value = it }
        } finally {
            c.disconnect()
        }
    }

    fun apkFile(context: Context, version: String): File =
        File(File(context.cacheDir, "updates").apply { mkdirs() }, "rez-vpn-$version.apk")

    /**
     * download with progress (bytes done, total, bytes/s); returns the file.
     * Throws on errors; checks [cancelled] between chunks.
     */
    suspend fun download(
        context: Context,
        info: ReleaseInfo,
        cancelled: () -> Boolean,
        progress: (Long, Long, Double) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val out = apkFile(context, info.version)
        val part = File(out.path + ".part")
        out.parentFile?.listFiles()?.forEach { if (it.name != out.name && it.name != part.name) it.delete() }
        var url = URL(info.apkUrl)
        var conn: HttpURLConnection
        var hops = 0
        while (true) {
            conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", "REZ-VPN/" + current)
            val code = conn.responseCode
            if (code in 300..399 && hops < 6) {
                val loc = conn.getHeaderField("Location") ?: break
                conn.disconnect()
                url = URL(url, loc)
                hops++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("Download failed ($code)")
            }
            break
        }
        try {
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.size
            var done = 0L
            var lastT = System.nanoTime()
            var lastB = 0L
            var speed = 0.0
            conn.inputStream.use { input ->
                FileOutputStream(part).use { fo ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled()) throw kotlinx.coroutines.CancellationException("cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        fo.write(buf, 0, n)
                        done += n
                        val now = System.nanoTime()
                        val el = (now - lastT) / 1e9
                        if (el >= 0.25) {
                            val inst = (done - lastB) / el
                            speed = if (speed == 0.0) inst else speed * 0.6 + inst * 0.4
                            lastT = now; lastB = done
                            progress(done, total, speed)
                        }
                    }
                }
            }
            if (total > 0 && done < total) throw IllegalStateException("Download was interrupted")
            progress(done, if (total > 0) total else done, speed)
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
        }
        /* only ever hand our own package to the installer */
        val pi = context.packageManager.getPackageArchiveInfo(part.path, 0)
        if (pi == null || pi.packageName != context.packageName) {
            part.delete()
            throw IllegalStateException("The downloaded file is not a REZ VPN update")
        }
        out.delete()
        if (!part.renameTo(out)) throw IllegalStateException("Could not save the update")
        out
    }

    /* ---------------- periodic background check ---------------- */

    fun schedule(context: Context) {
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(6, TimeUnit.HOURS, 1, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(2, TimeUnit.HOURS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** version the user already heard about (dialog or notification) */
    fun lastAnnounced(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("announced", null)

    fun markAnnounced(context: Context, version: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("announced", version).apply()
    }

    fun askedNotifications(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("asked_notif", false)

    fun markAskedNotifications(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("asked_notif", true).apply()
    }

    fun notifyAvailable(context: Context, info: ReleaseInfo) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, UpdateActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF3FD2FF.toInt())
            .setContentTitle("New version available")
            .setContentText("REZ VPN ${info.version} is ready to download")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, n)
        } catch (e: SecurityException) {
        }
    }
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!BuildConfig.REZ_UPDATES) return Result.success()
        return try {
            val info = Updates.fetchLatest()
            if (Updates.isNewer(info.version) && Updates.lastAnnounced(applicationContext) != info.version) {
                Updates.notifyAvailable(applicationContext, info)
                Updates.markAnnounced(applicationContext, info.version)
            }
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
