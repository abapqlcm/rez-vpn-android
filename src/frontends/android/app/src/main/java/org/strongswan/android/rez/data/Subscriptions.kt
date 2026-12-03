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
import android.content.Intent
import android.util.Log
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.strongswan.android.data.VpnProfileSource
import org.strongswan.android.utils.Constants
import java.io.IOException
import java.net.URI
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.net.ssl.SSLException

/** A saved subscription link and the profiles it provides */
data class Subscription(
    val id: String,
    val name: String,
    val url: String,
    /** last successful update, ISO 8601 with offset (null: never) */
    val updatedAt: String?,
    val profileUuids: List<String>,
    /** message of the last failed update, null after a success */
    val lastError: String?,
    /** data / time usage from the last update, null when the server sends none */
    val usage: SubUsage? = null
)

/**
 * Subscription groups, like V2rayNG / Vtrust: a link is saved, its profiles
 * are imported and listed under it, and "Update" fetches the link again and
 * replaces the group's profiles (same UUID = updated in place, so the user's
 * selection stays; profiles no longer listed are removed).
 */
object Subscriptions {
    private const val TAG = "RezSubscriptions"
    private const val PREFS = "rez_subscriptions"
    private const val KEY = "list"

    sealed class Result {
        class Ok(val subscription: Subscription, val added: Int, val updated: Int, val removed: Int, val skipped: Int) : Result()
        /** the profile needs the interactive import (user certificate) */
        class NeedsImportScreen(val url: String) : Result()
        class Failed(val message: String) : Result()
    }

    private val _list = MutableStateFlow<List<Subscription>>(emptyList())
    val list: StateFlow<List<Subscription>> = _list
    /** ids of the subscriptions being updated right now */
    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    val busy: StateFlow<Set<String>> = _busy

    private lateinit var app: Context
    private var initialized = false
    private val mutex = Mutex()

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        app = context.applicationContext
        _list.value = load()
    }

    /** ISO 8601 local time with offset, e.g. 2026-12-01T02:12:05+03:30 */
    fun isoNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())

    /** subscription that owns a profile, if any */
    fun ownerOf(uuid: String): Subscription? = _list.value.firstOrNull { uuid in it.profileUuids }

    /** add a new subscription link (or refresh it if the same link exists) */
    suspend fun add(url: String): Result {
        val clean = url.trim()
        val existing = _list.value.firstOrNull { it.url == clean }
        if (existing != null) return update(existing.id)
        val sub = Subscription(UUID.randomUUID().toString(), defaultName(clean), clean, null, emptyList(), null)
        return run(sub, isNew = true)
    }

    suspend fun update(id: String): Result {
        val sub = _list.value.firstOrNull { it.id == id } ?: return Result.Failed("Subscription not found")
        return run(sub, isNew = false)
    }

    /** update every subscription one after another, returns the failures */
    suspend fun updateAll(): List<Pair<Subscription, String>> {
        val failed = ArrayList<Pair<Subscription, String>>()
        for (s in _list.value) {
            val r = update(s.id)
            if (r is Result.Failed) failed.add(Pair(s, r.message))
        }
        return failed
    }

    /** remove the subscription and its profiles (except the one in use) */
    suspend fun remove(id: String, activeUuid: String?) {
        mutex.withLock {
            val sub = _list.value.firstOrNull { it.id == id } ?: return
            withContext(Dispatchers.IO) {
                deleteProfiles(sub.profileUuids.filter { it != activeUuid })
                save(_list.value.filter { it.id != id })
            }
        }
        notifyChanged(null)
    }

    /* ------------------------------------------------------------------ */

    private suspend fun run(sub: Subscription, isNew: Boolean): Result {
        _busy.value = _busy.value + sub.id
        try {
            val result = mutex.withLock { withContext(Dispatchers.IO) { fetchAndImport(sub, isNew) } }
            if (result is Result.Ok) notifyChanged(if (isNew) result.subscription.profileUuids.firstOrNull() else null)
            return result
        } finally {
            _busy.value = _busy.value - sub.id
        }
    }

    private fun fetchAndImport(sub: Subscription, isNew: Boolean): Result {
        val set = try {
            SubscriptionLink.loadAll(sub.url)
        } catch (e: SubscriptionException) {
            return failed(sub, isNew, e.message ?: "Update failed")
        } catch (e: UnknownHostException) {
            return failed(sub, isNew, "Server not found, check the link and your connection")
        } catch (e: SSLException) {
            return failed(sub, isNew, "Secure connection to the server failed")
        } catch (e: IOException) {
            return failed(sub, isNew, "Could not download the subscription (${e.message ?: "network error"})")
        }

        val parsed = ArrayList<SswanImporter.Parsed>()
        var skipped = 0
        var needsCert = false
        var firstError: String? = null
        for (text in set.profiles) {
            try {
                val p = SswanImporter.parse(JSONObject(text))
                if (p.needsUserCert) {
                    needsCert = true
                    skipped++
                    continue
                }
                parsed.add(p)
            } catch (e: JSONException) {
                skipped++
                if (firstError == null) firstError = e.message
            }
        }
        if (parsed.isEmpty()) {
            if (needsCert && isNew && set.profiles.size == 1) return Result.NeedsImportScreen(sub.url)
            val msg = when {
                needsCert -> "These profiles need a user certificate; import the .sswan file instead"
                set.profiles.isEmpty() -> "The subscription has no profiles"
                else -> "The subscription contains no valid profile" + (firstError?.let { " ($it)" } ?: "")
            }
            return failed(sub, isNew, msg)
        }

        val source = VpnProfileSource(app)
        val uuids = ArrayList<String>()
        var added = 0
        var updated = 0
        try {
            source.open()
            for (p in parsed) {
                val before = source.getVpnProfile(p.profile.getUUID()) != null
                try {
                    val u = SswanImporter.save(app, source, p, set.password)
                    if (u !in uuids) uuids.add(u)
                    if (before) updated++ else added++
                } catch (e: Exception) {
                    Log.w(TAG, "profile ${p.profile.getName()} not imported", e)
                    skipped++
                }
            }
        } finally {
            source.close()
        }
        if (uuids.isEmpty()) return failed(sub, isNew, "The subscription contains no valid profile")

        /* profiles that disappeared from the link are removed (never the one in use) */
        val active = VpnRepository.state.value.let {
            if (it.conn == ConnState.CONNECTED || it.conn == ConnState.CONNECTING || it.conn == ConnState.DISCONNECTING) it.profile?.uuid else null
        }
        val gone = sub.profileUuids.filter { it !in uuids && ownerCount(it) <= 1 }
        val removable = gone.filter { it != active }
        deleteProfiles(removable)
        val kept = gone.filter { it == active }
        val name = set.name?.takeIf { it.isNotBlank() } ?: sub.name
        val usage = SubUsage.merge(sub.usage, set.usage, System.currentTimeMillis() / 1000)
        val done = sub.copy(name = name, updatedAt = isoNow(), profileUuids = uuids + kept, lastError = null, usage = usage)
        save(replace(done))
        return Result.Ok(done, added, updated, removable.size, skipped)
    }

    private fun ownerCount(uuid: String) = _list.value.count { uuid in it.profileUuids }

    private fun failed(sub: Subscription, isNew: Boolean, message: String): Result {
        if (!isNew) save(replace(sub.copy(lastError = message)))
        return Result.Failed(message)
    }

    private fun replace(s: Subscription): List<Subscription> {
        val l = _list.value.toMutableList()
        val i = l.indexOfFirst { it.id == s.id }
        if (i >= 0) l[i] = s else l.add(s)
        return l
    }

    private fun deleteProfiles(uuids: List<String>) {
        if (uuids.isEmpty()) return
        val source = VpnProfileSource(app)
        try {
            source.open()
            for (u in uuids) {
                try {
                    val p = source.getVpnProfile(UUID.fromString(u))
                    if (p != null) source.deleteVpnProfile(p)
                    ProfileLocations.forget(app, u)
                } catch (e: Exception) {
                    Log.w(TAG, "could not delete $u", e)
                }
            }
        } finally {
            source.close()
        }
    }

    private fun notifyChanged(select: String?) {
        val intent = Intent(Constants.VPN_PROFILES_CHANGED)
        if (select != null) {
            intent.putExtra(Constants.VPN_PROFILES_SINGLE, select)
            intent.putExtra(VpnRepository.EXTRA_SELECT, true)
        }
        LocalBroadcastManager.getInstance(app).sendBroadcast(intent)
    }

    private fun defaultName(url: String): String = try {
        URI(url).host ?: "Subscription"
    } catch (e: Exception) {
        "Subscription"
    }

    /* ------------------------------------------------------------------ */
    /* storage (SharedPreferences, JSON)                                   */

    private fun load(): List<Subscription> {
        val text = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(text)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val ids = o.optJSONArray("profiles") ?: JSONArray()
                Subscription(
                    o.getString("id"), o.optString("name", "Subscription"), o.getString("url"),
                    if (o.isNull("updated")) null else o.optString("updated").ifEmpty { null },
                    (0 until ids.length()).map { ids.getString(it) },
                    if (o.isNull("error")) null else o.optString("error").ifEmpty { null },
                    SubUsage.fromJson(o.optJSONObject("usage"))
                )
            }
        } catch (e: JSONException) {
            Log.e(TAG, "corrupt subscription list", e)
            emptyList()
        }
    }

    @Synchronized
    private fun save(list: List<Subscription>) {
        val arr = JSONArray()
        for (s in list) {
            arr.put(
                JSONObject()
                    .put("id", s.id).put("name", s.name).put("url", s.url)
                    .put("updated", s.updatedAt ?: JSONObject.NULL)
                    .put("profiles", JSONArray(s.profileUuids))
                    .put("error", s.lastError ?: JSONObject.NULL)
                    .put("usage", s.usage?.toJson() ?: JSONObject.NULL)
            )
        }
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
        _list.value = list
    }
}
