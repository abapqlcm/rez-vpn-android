/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One finished VPN session, recorded on this device */
data class SessionRecord(
    val profile: String,
    /** wall clock ms */
    val start: Long,
    val end: Long,
    /** -1 if the counters were unavailable */
    val rxBytes: Long,
    val txBytes: Long,
    val endReason: String
)

/** Small local history of the last sessions (kept in SharedPreferences) */
object SessionHistory {
    private const val PREFS = "rez_sessions"
    private const val KEY = "sessions"
    private const val MAX = 30

    fun load(context: Context): List<SessionRecord> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                SessionRecord(
                    o.optString("profile"), o.optLong("start"), o.optLong("end"),
                    o.optLong("rx", -1), o.optLong("tx", -1), o.optString("reason")
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun append(context: Context, record: SessionRecord): List<SessionRecord> {
        val list = (listOf(record) + load(context)).take(MAX)
        val arr = JSONArray()
        for (r in list) {
            arr.put(
                JSONObject().put("profile", r.profile).put("start", r.start).put("end", r.end)
                    .put("rx", r.rxBytes).put("tx", r.txBytes).put("reason", r.endReason)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
        return list
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
