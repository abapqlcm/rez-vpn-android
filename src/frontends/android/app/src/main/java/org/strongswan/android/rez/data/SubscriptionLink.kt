/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

/** A subscription link that can't be imported, with a message for the user */
class SubscriptionException(message: String) : IOException(message)

/**
 * Subscription / profile links.
 *
 * The REZ panel's subscription link (`https://host/s/<token>`) is an HTML page;
 * the strongSwan profile itself is served at `/s/<token>/profile.sswan` (without
 * the password, which only the page shows in `#pwcp[data-v]`).  Other providers
 * may also hand out a web page that links to a `.sswan` file.  This class turns
 * such links into the profile JSON (plus the password, if the page has one).
 * Pure JVM code (no Android APIs), so it is unit tested on the JVM.
 */
object SubscriptionLink {
    const val MSG_WEB_PAGE = "This link is a web page, not a VPN profile"
    const val MSG_INVALID = "Subscription link is invalid or was rotated"
    const val MSG_TOO_MANY = "Too many requests, try again in 30 s"
    private const val MAX_BODY = 2 * 1024 * 1024

    class Response(
        val code: Int, val contentType: String?, val body: String, val retryAfter: String? = null,
        /** `Subscription-Userinfo` and `X-Subscription-Period` header values */
        val userinfo: String? = null, val period: String? = null
    ) {
        fun usage(): SubUsage? = SubUsage.parse(userinfo, period)
    }

    fun interface Http {
        @Throws(IOException::class)
        fun get(url: String): Response
    }

    /** profile JSON (the .sswan file) and the password from the page, if any */
    class Loaded(val profile: String, val password: String?, val profileUrl: String, val usage: SubUsage? = null)

    private val SUB_PATH = Regex("^(.*/s/[A-Za-z0-9_\\-.~%]+)/?$")

    /** `/s/<token>` (panel subscription page) -> `/s/<token>/profile.sswan`, else null */
    @JvmStatic
    fun profileUrlFor(url: String): String? {
        val u = try {
            URI(url.trim())
        } catch (e: Exception) {
            return null
        }
        val scheme = u.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https" || u.rawAuthority.isNullOrEmpty()) return null
        val path = u.rawPath ?: return null
        val m = SUB_PATH.find(path) ?: return null
        return scheme + "://" + u.rawAuthority + m.groupValues[1] + "/profile.sswan"
    }

    @JvmStatic
    fun isHtml(contentType: String?, body: String): Boolean {
        if (contentType != null && contentType.lowercase(Locale.ROOT).contains("text/html")) return true
        return body.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("<")
    }

    private val SSWAN_ATTR = Regex(
        "(?:href|src|data-href|data-url|content)\\s*=\\s*([\"'])([^\"']*?\\.sswan(?:[?#][^\"']*)?)\\1",
        RegexOption.IGNORE_CASE
    )
    private val SSWAN_ANY = Regex("[\"']([^\"'\\s<>]*?\\.sswan(?:\\?[^\"'\\s<>]*)?)[\"']", RegexOption.IGNORE_CASE)

    /** first link to a .sswan file in the page, resolved relative to the page URL */
    @JvmStatic
    fun findSswanLink(html: String, pageUrl: String): String? {
        val raw = SSWAN_ATTR.find(html)?.groupValues?.get(2) ?: SSWAN_ANY.find(html)?.groupValues?.get(1) ?: return null
        return try {
            val resolved = URI(pageUrl.trim()).resolve(URI(unescape(raw).trim().replace(" ", "%20")))
            val scheme = resolved.scheme?.lowercase(Locale.ROOT)
            if (scheme == "http" || scheme == "https") resolved.toString() else null
        } catch (e: Exception) {
            null
        }
    }

    private val PWCP_TAG = Regex("<[^>]*\\bid\\s*=\\s*([\"'])pwcp\\1[^>]*>", RegexOption.IGNORE_CASE)
    private val DATA_V = Regex("\\bdata-v\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE)

    /** password of the panel page: `<button id="pwcp" data-v="...">` */
    @JvmStatic
    fun findPassword(html: String): String? {
        val tag = PWCP_TAG.find(html)?.value ?: return null
        val m = DATA_V.find(tag) ?: return null
        val v = unescape(m.groupValues[1].ifEmpty { m.groupValues[2] })
        return v.ifEmpty { null }
    }

    /** friendly message for an HTTP error status, null for success */
    @JvmStatic
    @JvmOverloads
    fun errorForStatus(code: Int, retryAfter: String? = null): String? = when {
        code in 200..299 -> null
        code == 404 || code == 410 -> MSG_INVALID
        code == 429 -> {
            val s = retryAfter?.trim()?.toIntOrNull()
            if (s != null && s > 0) "Too many requests, try again in $s s" else MSG_TOO_MANY
        }
        code >= 500 -> "The VPN provider's server has a problem (HTTP $code), try again later"
        else -> "The link could not be opened (HTTP $code)"
    }

    /**
     * Download the profile behind a link: a panel subscription link, a web page
     * linking to a .sswan file or the .sswan file itself.
     */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun load(url: String, http: Http = DefaultHttp): Loaded {
        val profileUrl = profileUrlFor(url)
        if (profileUrl != null) {
            /* panel link: the page only for the password (best effort) */
            var password: String? = null
            var pageUsage: SubUsage? = null
            try {
                val page = http.get(url)
                if (page.code in 200..299 && isHtml(page.contentType, page.body)) {
                    password = findPassword(page.body)
                    pageUsage = page.usage()
                }
            } catch (e: IOException) {
                /* the profile below decides */
            }
            val profile = fetchProfileResponse(profileUrl, http)
            return Loaded(profile.body, password, profileUrl, profile.usage() ?: pageUsage)
        }
        val r = http.get(url)
        errorForStatus(r.code, r.retryAfter)?.let { throw SubscriptionException(it) }
        if (!isHtml(r.contentType, r.body)) return Loaded(r.body, null, url, r.usage())
        val link = findSswanLink(r.body, url) ?: throw SubscriptionException(MSG_WEB_PAGE)
        val profile = fetchProfileResponse(link, http)
        return Loaded(profile.body, findPassword(r.body), link, profile.usage() ?: r.usage())
    }

    /* ------------------------------------------------------------------ */
    /* subscriptions with several profiles                                 */

    const val MSG_EMPTY = "The subscription has no profiles"

    /** profiles of a subscription: JSON texts of .sswan profiles */
    class LoadedSet(val profiles: List<String>, val password: String?, val sourceUrl: String, val name: String?, val usage: SubUsage? = null)

    /** a parsed multi-profile document */
    class ProfileList(val profiles: List<String>, val password: String?, val name: String?)

    /** `/s/<token>` -> `/s/<token>/profiles.json` (multi-profile list), else null */
    @JvmStatic
    fun profilesUrlFor(url: String): String? = profileUrlFor(url)?.let { it.removeSuffix("profile.sswan") + "profiles.json" }

    /**
     * A multi-profile document: a JSON array of .sswan profile objects, or an
     * object `{"name": "...", "password": "...", "profiles": [ ... ]}` (name
     * and password optional).  null if the text is anything else (e.g. a
     * single .sswan profile).
     */
    @JvmStatic
    fun parseProfileList(body: String): ProfileList? {
        val text = body.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return try {
            when {
                text.startsWith("[") -> ProfileList(objects(JSONArray(text)), null, null)
                text.startsWith("{") -> {
                    val o = JSONObject(text)
                    val arr = o.optJSONArray("profiles") ?: return null
                    ProfileList(objects(arr), opt(o, "password"), opt(o, "name"))
                }
                else -> null
            }
        } catch (e: JSONException) {
            null
        }
    }

    private fun opt(o: JSONObject, key: String): String? =
        if (!o.has(key) || o.isNull(key)) null else o.optString(key).trim().ifEmpty { null }

    private fun objects(arr: JSONArray): List<String> {
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(o.toString())
        }
        return out
    }

    /**
     * Download all profiles of a subscription.  Panel links (`/s/<token>`)
     * first try `/s/<token>/profiles.json`; when that does not exist (or is not
     * a profile list) the single `/s/<token>/profile.sswan` is used, exactly as
     * [load].  Other links may point to a profile list, a .sswan file or a web
     * page linking to one.
     */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun loadAll(url: String, http: Http = DefaultHttp): LoadedSet {
        val listUrl = profilesUrlFor(url)
        if (listUrl != null) {
            val r = try {
                http.get(listUrl)
            } catch (e: IOException) {
                null
            }
            if (r != null) {
                if (r.code == 429) throw SubscriptionException(errorForStatus(r.code, r.retryAfter)!!)
                if (r.code in 200..299 && !isHtml(r.contentType, r.body)) {
                    val list = parseProfileList(r.body)
                    if (list != null) {
                        if (list.profiles.isEmpty()) throw SubscriptionException(MSG_EMPTY)
                        val password = list.password ?: pagePassword(url, http)
                        return LoadedSet(list.profiles, password, listUrl, list.name, r.usage())
                    }
                }
            }
            val single = load(url, http)
            return LoadedSet(listOf(single.profile), single.password, single.profileUrl, null, single.usage)
        }
        val r = http.get(url)
        errorForStatus(r.code, r.retryAfter)?.let { throw SubscriptionException(it) }
        if (!isHtml(r.contentType, r.body)) return loadedSet(r.body, null, url, r.usage())
        val link = findSswanLink(r.body, url) ?: throw SubscriptionException(MSG_WEB_PAGE)
        val profile = fetchProfileResponse(link, http)
        return loadedSet(profile.body, findPassword(r.body), link, profile.usage() ?: r.usage())
    }

    private fun loadedSet(body: String, password: String?, url: String, usage: SubUsage? = null): LoadedSet {
        val list = parseProfileList(body)
        if (list != null) {
            if (list.profiles.isEmpty()) throw SubscriptionException(MSG_EMPTY)
            return LoadedSet(list.profiles, list.password ?: password, url, list.name, usage)
        }
        return LoadedSet(listOf(body), password, url, null, usage)
    }

    private fun pagePassword(url: String, http: Http): String? = try {
        val page = http.get(url)
        if (page.code in 200..299 && isHtml(page.contentType, page.body)) findPassword(page.body) else null
    } catch (e: IOException) {
        null
    }

    private fun fetchProfileResponse(url: String, http: Http): Response {
        val r = http.get(url)
        errorForStatus(r.code, r.retryAfter)?.let { throw SubscriptionException(it) }
        if (isHtml(r.contentType, r.body)) throw SubscriptionException(MSG_WEB_PAGE)
        return r
    }

    private fun unescape(s: String): String {
        if (!s.contains('&')) return s
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val end = s.indexOf(';', i)
                if (end > i && end - i <= 10) {
                    val ent = s.substring(i + 1, end)
                    val rep: String? = when {
                        ent == "amp" -> "&"
                        ent == "lt" -> "<"
                        ent == "gt" -> ">"
                        ent == "quot" -> "\""
                        ent == "apos" -> "'"
                        ent.startsWith("#x") || ent.startsWith("#X") -> ent.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                        ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                        else -> null
                    }
                    if (rep != null) {
                        out.append(rep)
                        i = end + 1
                        continue
                    }
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    /** HttpURLConnection based client (follows redirects, 15 s timeouts) */
    object DefaultHttp : Http {
        override fun get(url: String): Response {
            var current = URL(url)
            for (hop in 0 until 5) {
                val c = current.openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 15000
                    c.readTimeout = 15000
                    c.instanceFollowRedirects = false
                    c.setRequestProperty("User-Agent", "REZ-VPN-Android")
                    c.setRequestProperty("Accept", "application/vnd.strongswan.profile, application/json, text/html;q=0.8, */*;q=0.5")
                    val code = c.responseCode
                    if (code in 301..308 && code != 304) {
                        val loc = c.getHeaderField("Location") ?: return Response(code, c.contentType, "")
                        current = URL(current, loc)
                        continue
                    }
                    val stream: InputStream? = if (code >= 400) c.errorStream else c.inputStream
                    val body = stream?.use { read(it) } ?: ""
                    return Response(
                        code, c.contentType, body, c.getHeaderField("Retry-After"),
                        c.getHeaderField("Subscription-Userinfo"), c.getHeaderField("X-Subscription-Period")
                    )
                } finally {
                    c.disconnect()
                }
            }
            throw IOException("Too many redirects")
        }

        private fun read(input: InputStream): String {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_BODY) throw IOException("Response too large")
            }
            return out.toString("UTF-8")
        }
    }
}
