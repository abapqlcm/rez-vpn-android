/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Measures the round trip time to the VPN server with one ICMP echo request
 * using the system's ping binary (no root needed).  While connected, the
 * request travels through the tunnel.  Returns null if there was no reply.
 */
object Pinger {
    private val TIME = Regex("time[=<]([0-9.]+)\\s*ms")
    private val HOST = Regex("^[A-Za-z0-9.:\\-]+$")

    suspend fun ping(host: String): Double? = withContext(Dispatchers.IO) {
        if (!HOST.matches(host)) return@withContext null
        val binary = if (host.contains(':')) "/system/bin/ping6" else "/system/bin/ping"
        var process: Process? = null
        try {
            process = ProcessBuilder(binary, "-c", "1", "-W", "2", "-n", host)
                .redirectErrorStream(true)
                .start()
            val p = process
            val output = withTimeoutOrNull(3500) {
                runInterruptible { p.inputStream.bufferedReader().use { it.readText() } }
            }
            output?.let { TIME.find(it)?.groupValues?.get(1)?.toDoubleOrNull() }
        } catch (e: Exception) {
            null
        } finally {
            process?.destroy()
        }
    }
}
