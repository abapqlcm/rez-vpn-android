/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.data

import org.json.JSONObject
import java.util.Locale

/**
 * Data / time usage of a subscription, from the standard response header
 * `Subscription-Userinfo: upload=..; download=..; total=..; expire=..`
 * (bytes; expire in unix seconds; total=0 / expire=0 mean unlimited), plus
 * the optional `X-Subscription-Period: days=..; start=..` of the REZ panel
 * (length of the current period, for the time ring).  Pure JVM code.
 */
data class SubUsage(
    val upload: Long,
    val download: Long,
    /** quota in bytes, 0 = unlimited */
    val total: Long,
    /** unix seconds, 0 = no expiry */
    val expire: Long,
    /** period length in days, 0 = unknown */
    val periodDays: Int = 0,
    /** period start, unix seconds, 0 = unknown */
    val periodStart: Long = 0,
    /** when the app first saw this expiry, unix seconds (fallback period start) */
    val firstSeen: Long = 0
) {
    val used: Long get() = upload + download
    val dataLimited: Boolean get() = total > 0
    val timeLimited: Boolean get() = expire > 0

    /** used / total in 0..1 (1 when unlimited) */
    fun dataFraction(): Float = if (!dataLimited) 1f else (used.toDouble() / total).coerceIn(0.0, 1.0).toFloat()

    fun dataLeft(): Long = if (!dataLimited) 0 else (total - used).coerceAtLeast(0)

    /** whole days left (rounded up, never negative) */
    fun daysLeft(nowSec: Long): Long = if (!timeLimited || expire <= nowSec) 0 else (expire - nowSec + 86399) / 86400

    /** length of the period in days, 0 when unknown */
    fun periodLength(): Long = when {
        periodDays > 0 -> periodDays.toLong()
        periodStart in 1 until expire -> (expire - periodStart + 86399) / 86400
        firstSeen in 1 until expire -> (expire - firstSeen + 86399) / 86400
        else -> 0
    }

    /** time left / period in 0..1 (1 when unlimited or the period is unknown) */
    fun timeFraction(nowSec: Long): Float {
        if (!timeLimited) return 1f
        if (expire <= nowSec) return 0f
        val start = when {
            periodDays > 0 -> expire - periodDays * 86400L
            periodStart in 1 until expire -> periodStart
            firstSeen in 1 until expire -> firstSeen
            else -> return 1f
        }
        val span = (expire - start).coerceAtLeast(1)
        return ((expire - nowSec).toDouble() / span).coerceIn(0.0, 1.0).toFloat()
    }

    fun toJson(): JSONObject = JSONObject()
        .put("up", upload).put("down", download).put("total", total).put("expire", expire)
        .put("periodDays", periodDays).put("periodStart", periodStart).put("firstSeen", firstSeen)

    companion object {
        @JvmStatic
        fun fromJson(o: JSONObject?): SubUsage? = o?.let {
            SubUsage(
                it.optLong("up"), it.optLong("down"), it.optLong("total"), it.optLong("expire"),
                it.optInt("periodDays"), it.optLong("periodStart"), it.optLong("firstSeen")
            )
        }

        private fun fields(value: String): Map<String, Long> {
            val out = HashMap<String, Long>()
            for (part in value.split(';', ',')) {
                val i = part.indexOf('=')
                if (i <= 0) continue
                val key = part.substring(0, i).trim().lowercase(Locale.ROOT)
                val num = part.substring(i + 1).trim().toDoubleOrNull() ?: continue
                if (num.isNaN() || num.isInfinite()) continue
                out[key] = num.toLong().coerceAtLeast(0)
            }
            return out
        }

        /**
         * Parse the header values; null when `userinfo` is missing or has none
         * of the known fields.
         */
        @JvmStatic
        @JvmOverloads
        fun parse(userinfo: String?, period: String? = null): SubUsage? {
            if (userinfo.isNullOrBlank()) return null
            val f = fields(userinfo)
            if (listOf("upload", "download", "total", "expire").none { it in f }) return null
            val p = if (period.isNullOrBlank()) emptyMap() else fields(period)
            return SubUsage(
                f["upload"] ?: 0, f["download"] ?: 0, f["total"] ?: 0, f["expire"] ?: 0,
                (p["days"] ?: 0).coerceAtMost(36500).toInt(), p["start"] ?: 0
            )
        }

        /** keep the first-seen time while the expiry stays the same */
        @JvmStatic
        fun merge(old: SubUsage?, fresh: SubUsage?, nowSec: Long): SubUsage? {
            if (fresh == null) return null
            if (!fresh.timeLimited) return fresh
            val seen = if (old != null && old.expire == fresh.expire && old.firstSeen > 0) old.firstSeen else nowSec
            return fresh.copy(firstSeen = seen)
        }

        /** "18.6 GB", "640 MB" (1 GB = 1024^3 bytes, like the panel) */
        @JvmStatic
        fun formatBytes(bytes: Long): String {
            val b = bytes.coerceAtLeast(0).toDouble()
            val gb = b / (1024.0 * 1024 * 1024)
            return when {
                gb >= 100 -> String.format(Locale.US, "%.0f GB", gb)
                gb >= 1 -> String.format(Locale.US, "%.1f GB", gb)
                else -> String.format(Locale.US, "%.0f MB", b / (1024.0 * 1024))
            }
        }
    }
}
