/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.io.File

/**
 * Removes downloaded update APKs (cacheDir/updates/rez-vpn-<ver>.apk and
 * their .part files) once that version, or a newer one, is installed.
 * A downloaded APK of a newer, not yet installed version is kept.
 */
object UpdateCache {
    private const val PREFIX = "rez-vpn-"

    /** version in a cached update file name, null if the name is not ours */
    fun versionOf(name: String): String? {
        if (!name.startsWith(PREFIX)) return null
        val rest = name.removePrefix(PREFIX)
        val v = when {
            rest.endsWith(".apk.part") -> rest.removeSuffix(".apk.part")
            rest.endsWith(".apk") -> rest.removeSuffix(".apk")
            else -> return null
        }
        return v.takeIf { it.isNotEmpty() && it[0].isDigit() }
    }

    /**
     * true when the file can go: its version is not newer than [installed]
     * (unknown names in our private updates folder are stale too)
     */
    fun shouldDelete(name: String, installed: String): Boolean {
        val v = versionOf(name) ?: return true
        return !Updates.isNewer(v, installed)
    }

    /** deletes stale files in [dir]; returns how many were removed */
    fun cleanup(dir: File, installed: String): Int {
        var n = 0
        dir.listFiles()?.forEach { f ->
            if (f.isFile && shouldDelete(f.name, installed) && f.delete()) n++
        }
        return n
    }

    fun updatesDir(context: Context) = File(context.cacheDir, "updates")

    /** cheap, runs on a background thread */
    @JvmStatic
    fun cleanupAsync(context: Context) {
        val app = context.applicationContext
        Thread({
            try {
                val dir = updatesDir(app)
                if (dir.isDirectory) cleanup(dir, Updates.current)
            } catch (e: Exception) {
            }
        }, "rez-update-cleanup").start()
    }
}

/** runs right after the app was updated (also starts the app process) */
class UpdateCleanupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val app = context.applicationContext
        Thread({
            try {
                val dir = UpdateCache.updatesDir(app)
                if (dir.isDirectory) UpdateCache.cleanup(dir, Updates.current)
            } catch (e: Exception) {
            } finally {
                pending.finish()
            }
        }, "rez-update-cleanup").start()
    }
}
