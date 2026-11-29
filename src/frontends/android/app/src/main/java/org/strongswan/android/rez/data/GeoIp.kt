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
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL
import java.util.Locale

/**
 * Server location lookup for profiles that don't carry a location.
 *
 * 1. the server host name is resolved to an IP address (DNS)
 * 2. the IP address is looked up with free HTTPS GeoIP services (no API key;
 *    several providers in turn so a blocked or rate limited one doesn't matter)
 * 3. offline fallbacks: cloud region codes in the host name or its reverse
 *    DNS name (e.g. "eu-north-1" -> Stockholm), a known city name, or the
 *    country code top level domain (country level location)
 *
 * Results are cached per host (successful lookups for 30 days, failures are
 * retried after 10 minutes, e.g. once the tunnel is up).  Only the server's
 * address is sent to the GeoIP service, never anything about the user.
 */
object GeoIp {
    private const val TAG = "RezGeoIp"
    private const val PREFS = "rez_geoip"
    private const val OK_TTL = 30L * 24 * 3600 * 1000
    private const val FAIL_RETRY = 10L * 60 * 1000
    private val mutex = Mutex()
    private val failedAt = HashMap<String, Long>()

    /** cached location of a host, null if unknown (never blocks) */
    fun cached(context: Context, host: String): ServerLocation? {
        val key = host.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return null
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return null
        return try {
            val o = JSONObject(raw)
            ServerLocation(
                o.getString("city"), o.optString("country").ifEmpty { null },
                o.getDouble("lat"), o.getDouble("lon"), o.optBoolean("countryOnly", false)
            )
        } catch (e: Exception) {
            null
        }
    }

    /** true if a lookup for this host may run now (not cached, no recent failure) */
    fun shouldLookup(context: Context, host: String): Boolean {
        val key = host.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val at = prefs.getLong("$key#at", 0L)
        val c = cached(context, key)
        if (c != null && !c.countryOnly && System.currentTimeMillis() - at < OK_TTL) return false
        val f = synchronized(failedAt) { failedAt[key] } ?: 0L
        return System.currentTimeMillis() - f > FAIL_RETRY
    }

    /** Look up the location of the given host (blocking network I/O on Dispatchers.IO) */
    suspend fun lookup(context: Context, host: String, force: Boolean = false): ServerLocation? = withContext(Dispatchers.IO) {
        val key = host.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return@withContext null
        mutex.withLock {
            if (!force && !shouldLookup(context, key)) return@withLock cached(context, key)
            val found = resolveAndLookup(key)
            if (found != null) {
                store(context, key, found)
                if (found.countryOnly) synchronized(failedAt) { failedAt[key] = System.currentTimeMillis() }
                found
            } else {
                synchronized(failedAt) { failedAt[key] = System.currentTimeMillis() }
                cached(context, key)
            }
        }
    }

    private fun store(context: Context, key: String, l: ServerLocation) {
        val o = JSONObject()
        o.put("city", l.city)
        o.put("country", l.country ?: "")
        o.put("lat", l.lat)
        o.put("lon", l.lon)
        o.put("countryOnly", l.countryOnly)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key, o.toString()).putLong("$key#at", System.currentTimeMillis()).apply()
    }

    private fun resolveAndLookup(host: String): ServerLocation? {
        val addr: InetAddress? = try {
            InetAddress.getAllByName(host).firstOrNull { it is Inet4Address } ?: InetAddress.getAllByName(host).firstOrNull()
        } catch (e: Exception) {
            Log.w(TAG, "can't resolve $host: ${e.message}")
            null
        }
        val ip = addr?.hostAddress
        if (addr != null && ip != null && isPublic(addr)) {
            for (p in PROVIDERS) {
                val l = try {
                    p(ip)
                } catch (e: Exception) {
                    Log.w(TAG, "GeoIP provider failed: ${e.message}")
                    null
                }
                if (l != null) return l
            }
        }
        /* offline fallbacks */
        val names = ArrayList<String>()
        names.add(host)
        if (addr != null) {
            try {
                val rdns = addr.canonicalHostName
                if (rdns != null && rdns != ip) names.add(rdns.lowercase(Locale.ROOT))
            } catch (e: Exception) {
            }
        }
        for (n in names) CloudRegions.find(n)?.let { return it }
        for (n in names) ProfileLocations.guess(null, n)?.let { return it }
        for (n in names) Countries.fromHost(n)?.let { return it }
        return null
    }

    private fun isPublic(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
        if (a is Inet4Address) {
            val b = a.address
            val b0 = b[0].toInt() and 0xff
            val b1 = b[1].toInt() and 0xff
            val b2 = b[2].toInt() and 0xff
            if (b0 == 100 && b1 in 64..127) return false          // CGNAT
            if (b0 == 192 && b1 == 0 && b2 == 2) return false     // TEST-NET-1
            if (b0 == 198 && b1 == 51 && b2 == 100) return false  // TEST-NET-2
            if (b0 == 203 && b1 == 0 && b2 == 113) return false   // TEST-NET-3
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return false // benchmarking
            if (b0 >= 224) return false
        }
        if (a is Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc) return false // ULA
        return true
    }

    private fun get(url: String): JSONObject? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000
        c.readTimeout = 6000
        c.setRequestProperty("User-Agent", "REZVPN-Android")
        c.setRequestProperty("Accept", "application/json")
        return try {
            if (c.responseCode != 200) null else JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    private fun make(city: String?, country: String?, lat: Double, lon: Double): ServerLocation? {
        if (lat.isNaN() || lon.isNaN() || (lat == 0.0 && lon == 0.0)) return null
        val c = city?.trim().orEmpty()
        val n = country?.trim().orEmpty()
        return if (c.isNotEmpty()) ServerLocation(c, n.ifEmpty { null }, lat, lon)
        else if (n.isNotEmpty()) ServerLocation(n, n, lat, lon, countryOnly = true)
        else null
    }

    private val PROVIDERS: List<(String) -> ServerLocation?> = listOf(
        { ip ->
            get("https://ipwho.is/$ip")?.takeIf { it.optBoolean("success", false) }?.let {
                make(it.optString("city"), it.optString("country"), it.optDouble("latitude"), it.optDouble("longitude"))
            }
        },
        { ip ->
            get("https://get.geojs.io/v1/ip/geo/$ip.json")?.let {
                make(it.optString("city"), it.optString("country"), it.optString("latitude").toDoubleOrNull() ?: Double.NaN,
                    it.optString("longitude").toDoubleOrNull() ?: Double.NaN)
            }
        },
        { ip ->
            get("https://api.ip.sb/geoip/$ip")?.let {
                make(it.optString("city"), it.optString("country"), it.optDouble("latitude"), it.optDouble("longitude"))
            }
        },
        { ip ->
            get("https://ipapi.co/$ip/json/")?.takeIf { !it.optBoolean("error", false) }?.let {
                make(it.optString("city"), it.optString("country_name"), it.optDouble("latitude"), it.optDouble("longitude"))
            }
        },
        { ip ->
            get("https://ipinfo.io/$ip/json")?.let {
                val loc = it.optString("loc").split(",")
                val lat = loc.getOrNull(0)?.toDoubleOrNull() ?: Double.NaN
                val lon = loc.getOrNull(1)?.toDoubleOrNull() ?: Double.NaN
                make(it.optString("city"), Countries.nameOf(it.optString("country")), lat, lon)
            }
        }
    )
}

/** Region codes of large cloud providers found in host / reverse DNS names */
object CloudRegions {
    private val REGIONS: List<Pair<String, String>> = listOf(
        "eu-north-1" to "Stockholm", "eu-west-1" to "Dublin", "eu-west-2" to "London", "eu-west-3" to "Paris",
        "eu-central-1" to "Frankfurt", "eu-central-2" to "Zurich", "eu-south-1" to "Milan", "eu-south-2" to "Madrid",
        "me-south-1" to "Bahrain", "me-central-1" to "Dubai", "il-central-1" to "Tel Aviv",
        "us-east-1" to "Ashburn", "us-east-2" to "Columbus", "us-west-1" to "San Francisco", "us-west-2" to "Portland",
        "ca-central-1" to "Montreal", "sa-east-1" to "Sao Paulo", "af-south-1" to "Cape Town",
        "ap-south-1" to "Mumbai", "ap-southeast-1" to "Singapore", "ap-southeast-2" to "Sydney",
        "ap-southeast-3" to "Jakarta", "ap-northeast-1" to "Tokyo", "ap-northeast-2" to "Seoul",
        "ap-northeast-3" to "Osaka", "ap-east-1" to "Hong Kong",
        "europe-north1" to "Helsinki", "europe-west1" to "Brussels", "europe-west2" to "London",
        "europe-west3" to "Frankfurt", "europe-west4" to "Amsterdam", "europe-west6" to "Zurich",
        "swedencentral" to "Stockholm", "northeurope" to "Dublin", "westeurope" to "Amsterdam",
        "uaenorth" to "Dubai", "germanywestcentral" to "Frankfurt", "uksouth" to "London",
        "fra1" to "Frankfurt", "ams3" to "Amsterdam", "lon1" to "London", "sgp1" to "Singapore",
        "nyc1" to "New York", "nyc3" to "New York", "sfo3" to "San Francisco", "tor1" to "Toronto", "blr1" to "Bangalore"
    )

    fun find(name: String): ServerLocation? {
        val n = name.lowercase(Locale.ROOT)
        for ((code, city) in REGIONS) {
            val i = n.indexOf(code)
            if (i < 0) continue
            val before = if (i == 0) '.' else n[i - 1]
            val after = if (i + code.length >= n.length) '.' else n[i + code.length]
            if (!before.isLetterOrDigit() && !after.isLetterOrDigit()) return Cities.find(city)
        }
        return null
    }
}

/** Country level fallback: capital city per country code top level domain */
object Countries {
    private val BY_CODE: Map<String, ServerLocation> = mapOf(
        "se" to ServerLocation("Sweden", "Sweden", 59.33, 18.07, true),
        "no" to ServerLocation("Norway", "Norway", 59.91, 10.75, true),
        "dk" to ServerLocation("Denmark", "Denmark", 55.68, 12.57, true),
        "fi" to ServerLocation("Finland", "Finland", 60.17, 24.94, true),
        "is" to ServerLocation("Iceland", "Iceland", 64.15, -21.94, true),
        "uk" to ServerLocation("United Kingdom", "United Kingdom", 51.51, -0.13, true),
        "gb" to ServerLocation("United Kingdom", "United Kingdom", 51.51, -0.13, true),
        "ie" to ServerLocation("Ireland", "Ireland", 53.35, -6.26, true),
        "fr" to ServerLocation("France", "France", 48.86, 2.35, true),
        "nl" to ServerLocation("Netherlands", "Netherlands", 52.37, 4.90, true),
        "be" to ServerLocation("Belgium", "Belgium", 50.85, 4.35, true),
        "lu" to ServerLocation("Luxembourg", "Luxembourg", 49.61, 6.13, true),
        "de" to ServerLocation("Germany", "Germany", 50.11, 8.68, true),
        "ch" to ServerLocation("Switzerland", "Switzerland", 47.38, 8.54, true),
        "at" to ServerLocation("Austria", "Austria", 48.21, 16.37, true),
        "cz" to ServerLocation("Czechia", "Czechia", 50.08, 14.44, true),
        "pl" to ServerLocation("Poland", "Poland", 52.23, 21.01, true),
        "hu" to ServerLocation("Hungary", "Hungary", 47.50, 19.04, true),
        "ro" to ServerLocation("Romania", "Romania", 44.43, 26.10, true),
        "bg" to ServerLocation("Bulgaria", "Bulgaria", 42.70, 23.32, true),
        "rs" to ServerLocation("Serbia", "Serbia", 44.79, 20.45, true),
        "gr" to ServerLocation("Greece", "Greece", 37.98, 23.73, true),
        "it" to ServerLocation("Italy", "Italy", 41.90, 12.50, true),
        "es" to ServerLocation("Spain", "Spain", 40.42, -3.70, true),
        "pt" to ServerLocation("Portugal", "Portugal", 38.72, -9.14, true),
        "ua" to ServerLocation("Ukraine", "Ukraine", 50.45, 30.52, true),
        "lv" to ServerLocation("Latvia", "Latvia", 56.95, 24.11, true),
        "ee" to ServerLocation("Estonia", "Estonia", 59.44, 24.75, true),
        "lt" to ServerLocation("Lithuania", "Lithuania", 54.69, 25.28, true),
        "ru" to ServerLocation("Russia", "Russia", 55.76, 37.62, true),
        "tr" to ServerLocation("Turkey", "Turkey", 41.01, 28.98, true),
        "am" to ServerLocation("Armenia", "Armenia", 40.18, 44.51, true),
        "ge" to ServerLocation("Georgia", "Georgia", 41.72, 44.79, true),
        "az" to ServerLocation("Azerbaijan", "Azerbaijan", 40.41, 49.87, true),
        "ae" to ServerLocation("United Arab Emirates", "United Arab Emirates", 25.20, 55.27, true),
        "qa" to ServerLocation("Qatar", "Qatar", 25.29, 51.53, true),
        "bh" to ServerLocation("Bahrain", "Bahrain", 26.23, 50.59, true),
        "sa" to ServerLocation("Saudi Arabia", "Saudi Arabia", 24.71, 46.68, true),
        "om" to ServerLocation("Oman", "Oman", 23.59, 58.41, true),
        "il" to ServerLocation("Israel", "Israel", 32.09, 34.78, true),
        "eg" to ServerLocation("Egypt", "Egypt", 30.04, 31.24, true),
        "pk" to ServerLocation("Pakistan", "Pakistan", 24.86, 67.01, true),
        "in" to ServerLocation("India", "India", 19.08, 72.88, true),
        "sg" to ServerLocation("Singapore", "Singapore", 1.35, 103.82, true),
        "my" to ServerLocation("Malaysia", "Malaysia", 3.14, 101.69, true),
        "id" to ServerLocation("Indonesia", "Indonesia", -6.21, 106.85, true),
        "th" to ServerLocation("Thailand", "Thailand", 13.76, 100.50, true),
        "vn" to ServerLocation("Vietnam", "Vietnam", 21.03, 105.85, true),
        "ph" to ServerLocation("Philippines", "Philippines", 14.60, 120.98, true),
        "hk" to ServerLocation("Hong Kong", "Hong Kong", 22.32, 114.17, true),
        "tw" to ServerLocation("Taiwan", "Taiwan", 25.03, 121.57, true),
        "kr" to ServerLocation("South Korea", "South Korea", 37.57, 126.98, true),
        "jp" to ServerLocation("Japan", "Japan", 35.68, 139.69, true),
        "au" to ServerLocation("Australia", "Australia", -33.87, 151.21, true),
        "nz" to ServerLocation("New Zealand", "New Zealand", -36.85, 174.76, true),
        "za" to ServerLocation("South Africa", "South Africa", -26.20, 28.05, true),
        "ca" to ServerLocation("Canada", "Canada", 43.65, -79.38, true),
        "us" to ServerLocation("United States", "United States", 39.04, -77.49, true),
        "mx" to ServerLocation("Mexico", "Mexico", 19.43, -99.13, true),
        "br" to ServerLocation("Brazil", "Brazil", -23.55, -46.63, true),
        "ar" to ServerLocation("Argentina", "Argentina", -34.60, -58.38, true),
        "cl" to ServerLocation("Chile", "Chile", -33.45, -70.67, true),
        "co" to ServerLocation("Colombia", "Colombia", 4.71, -74.07, true),
        "ir" to ServerLocation("Iran", "Iran", 35.69, 51.39, true)
    )

    fun nameOf(code: String?): String? = code?.lowercase(Locale.ROOT)?.let { BY_CODE[it]?.country } ?: code

    /** country of a host name's country code TLD ("vpn.example.se" -> Sweden) */
    fun fromHost(host: String): ServerLocation? {
        val h = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (h.isEmpty() || h.all { it.isDigit() || it == '.' || it == ':' }) return null
        val tld = h.substringAfterLast('.', "")
        return if (tld.length == 2) BY_CODE[tld] else null
    }
}
