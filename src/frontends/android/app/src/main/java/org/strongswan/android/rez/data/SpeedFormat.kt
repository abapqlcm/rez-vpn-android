/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.data

import java.util.Locale

/** Live speed text for the connected notification (pure JVM, unit tested) */
object SpeedFormat {
    private const val KB = 1024.0
    private const val MB = 1024.0 * 1024.0

    /** "512 KB/s" up to 999 KB/s (no decimals); from 1000 KB/s on "1.0 MB/s" (one decimal, never "1000 KB/s") */
    @JvmStatic
    fun rate(bytesPerSec: Double): String {
        val b = if (bytesPerSec.isNaN() || bytesPerSec < 0) 0.0 else bytesPerSec
        val kb = Math.round(b / KB)
        if (kb < 1000) return "$kb KB/s"
        return String.format(Locale.US, "%.1f MB/s", b / MB)
    }

    /** "↓ 512 KB/s   ↑ 1.4 MB/s" */
    @JvmStatic
    fun both(rxBytesPerSec: Double, txBytesPerSec: Double): String =
        "\u2193 " + rate(rxBytesPerSec) + "   \u2191 " + rate(txBytesPerSec)
}
