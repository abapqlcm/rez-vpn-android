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
import org.json.JSONObject
import org.strongswan.android.data.VpnProfile
import java.util.Locale

/** Geographic location of a VPN server ([countryOnly]: only the country is known, [city] is its name) */
data class ServerLocation(
    val city: String,
    val country: String?,
    val lat: Double,
    val lon: Double,
    val countryOnly: Boolean = false
)

/**
 * Remembers which profiles were imported (.sswan file, QR code or link) and
 * where their server is located.  Profiles created manually in the app are
 * never recorded here, so the UI shows no location for them.
 *
 * The location comes from the imported profile itself: either an optional
 * "location" object in the .sswan JSON ({"city": .., "country": .., "lat": ..,
 * "lon": ..}) or a well known city name contained in the profile name or the
 * server host name (e.g. "REZ Stockholm").  Nothing is looked up online.
 */
object ProfileLocations {
    private const val PREFS = "rez_profile_locations"

    /** Tehran, the origin of the route arc on the globe */
    val ORIGIN = ServerLocation("Tehran", "Iran", 35.69, 51.39)

    @JvmStatic
    @JvmOverloads
    fun recordImport(context: Context, profile: VpnProfile, json: JSONObject?, resolved: ServerLocation? = null) {
        val uuid = profile.getUUID()?.toString() ?: return
        val location = fromJson(json) ?: guess(profile.getName(), profile.getGateway()) ?: resolved
        val value = JSONObject()
        value.put("imported", true)
        if (location != null) {
            value.put("city", location.city)
            value.put("country", location.country ?: "")
            value.put("lat", location.lat)
            value.put("lon", location.lon)
            value.put("countryOnly", location.countryOnly)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(uuid, value.toString()).apply()
    }

    fun isImported(context: Context, uuid: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(uuid)

    fun locationFor(context: Context, uuid: String): ServerLocation? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(uuid, null) ?: return null
        return try {
            val o = JSONObject(raw)
            if (!o.has("city")) null else ServerLocation(
                o.getString("city"), o.optString("country").ifEmpty { null },
                o.getDouble("lat"), o.getDouble("lon"), o.optBoolean("countryOnly", false)
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * "Stockholm \u2022 IKEv2" line for the notification, null if the profile
     * has no known location (manual profiles show no location)
     */
    @JvmStatic
    fun notificationLine(context: Context, uuid: String?, gateway: String?): String? {
        if (uuid == null || !isImported(context, uuid)) return null
        val loc = locationFor(context, uuid) ?: GeoIp.cached(context, gateway ?: "") ?: return null
        return loc.city + " \u2022 IKEv2"
    }

    fun forget(context: Context, uuid: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(uuid).apply()
    }

    private fun fromJson(json: JSONObject?): ServerLocation? {
        val loc = json?.optJSONObject("location") ?: json?.optJSONObject("rez")?.optJSONObject("location") ?: return null
        return try {
            val city = loc.getString("city")
            if (loc.has("lat") && loc.has("lon")) {
                ServerLocation(city, loc.optString("country").ifEmpty { null }, loc.getDouble("lat"), loc.getDouble("lon"))
            } else {
                Cities.find(city)
            }
        } catch (e: Exception) {
            null
        }
    }

    /** location stored with the profile itself (.sswan "location" or a city name) */
    @JvmStatic
    fun fromProfile(json: JSONObject?, name: String?, gateway: String?): ServerLocation? =
        fromJson(json) ?: guess(name, gateway)

    /** Match a known city name in the profile name or server host name */
    fun guess(name: String?, gateway: String?): ServerLocation? {
        val text = listOfNotNull(name, gateway).joinToString(" ").lowercase(Locale.ROOT)
        if (text.isBlank()) return null
        val tokens = text.split(Regex("[^a-z]+")).filter { it.isNotEmpty() }.toSet()
        var best: ServerLocation? = null
        var bestLen = 0
        for (c in Cities.ALL) {
            val key = c.city.lowercase(Locale.ROOT)
            val match = if (key.contains(' ')) text.contains(key) else tokens.contains(key)
            if (match && key.length > bestLen) {
                best = c
                bestLen = key.length
            }
        }
        return best
    }
}

/** Major cities commonly used for VPN servers */
object Cities {
    fun find(city: String): ServerLocation? =
        ALL.firstOrNull { it.city.equals(city.trim(), ignoreCase = true) }

    val ALL: List<ServerLocation> = listOf(
        ServerLocation("Stockholm", "Sweden", 59.33, 18.07),
        ServerLocation("Gothenburg", "Sweden", 57.71, 11.97),
        ServerLocation("Oslo", "Norway", 59.91, 10.75),
        ServerLocation("Copenhagen", "Denmark", 55.68, 12.57),
        ServerLocation("Helsinki", "Finland", 60.17, 24.94),
        ServerLocation("Reykjavik", "Iceland", 64.15, -21.94),
        ServerLocation("London", "United Kingdom", 51.51, -0.13),
        ServerLocation("Manchester", "United Kingdom", 53.48, -2.24),
        ServerLocation("Dublin", "Ireland", 53.35, -6.26),
        ServerLocation("Paris", "France", 48.86, 2.35),
        ServerLocation("Marseille", "France", 43.30, 5.37),
        ServerLocation("Amsterdam", "Netherlands", 52.37, 4.90),
        ServerLocation("Rotterdam", "Netherlands", 51.92, 4.48),
        ServerLocation("Brussels", "Belgium", 50.85, 4.35),
        ServerLocation("Luxembourg", "Luxembourg", 49.61, 6.13),
        ServerLocation("Frankfurt", "Germany", 50.11, 8.68),
        ServerLocation("Berlin", "Germany", 52.52, 13.40),
        ServerLocation("Munich", "Germany", 48.14, 11.58),
        ServerLocation("Hamburg", "Germany", 53.55, 9.99),
        ServerLocation("Dusseldorf", "Germany", 51.23, 6.77),
        ServerLocation("Nuremberg", "Germany", 49.45, 11.08),
        ServerLocation("Falkenstein", "Germany", 50.48, 12.37),
        ServerLocation("Zurich", "Switzerland", 47.38, 8.54),
        ServerLocation("Geneva", "Switzerland", 46.20, 6.14),
        ServerLocation("Vienna", "Austria", 48.21, 16.37),
        ServerLocation("Prague", "Czechia", 50.08, 14.44),
        ServerLocation("Warsaw", "Poland", 52.23, 21.01),
        ServerLocation("Budapest", "Hungary", 47.50, 19.04),
        ServerLocation("Bucharest", "Romania", 44.43, 26.10),
        ServerLocation("Sofia", "Bulgaria", 42.70, 23.32),
        ServerLocation("Belgrade", "Serbia", 44.79, 20.45),
        ServerLocation("Athens", "Greece", 37.98, 23.73),
        ServerLocation("Milan", "Italy", 45.46, 9.19),
        ServerLocation("Rome", "Italy", 41.90, 12.50),
        ServerLocation("Madrid", "Spain", 40.42, -3.70),
        ServerLocation("Barcelona", "Spain", 41.39, 2.17),
        ServerLocation("Lisbon", "Portugal", 38.72, -9.14),
        ServerLocation("Kyiv", "Ukraine", 50.45, 30.52),
        ServerLocation("Riga", "Latvia", 56.95, 24.11),
        ServerLocation("Tallinn", "Estonia", 59.44, 24.75),
        ServerLocation("Vilnius", "Lithuania", 54.69, 25.28),
        ServerLocation("Moscow", "Russia", 55.76, 37.62),
        ServerLocation("Istanbul", "Turkey", 41.01, 28.98),
        ServerLocation("Ankara", "Turkey", 39.93, 32.86),
        ServerLocation("Yerevan", "Armenia", 40.18, 44.51),
        ServerLocation("Tbilisi", "Georgia", 41.72, 44.79),
        ServerLocation("Baku", "Azerbaijan", 40.41, 49.87),
        ServerLocation("Tehran", "Iran", 35.69, 51.39),
        ServerLocation("Dubai", "United Arab Emirates", 25.20, 55.27),
        ServerLocation("Abu Dhabi", "United Arab Emirates", 24.45, 54.38),
        ServerLocation("Doha", "Qatar", 25.29, 51.53),
        ServerLocation("Bahrain", "Bahrain", 26.23, 50.59),
        ServerLocation("Riyadh", "Saudi Arabia", 24.71, 46.68),
        ServerLocation("Jeddah", "Saudi Arabia", 21.49, 39.19),
        ServerLocation("Muscat", "Oman", 23.59, 58.41),
        ServerLocation("Tel Aviv", "Israel", 32.09, 34.78),
        ServerLocation("Cairo", "Egypt", 30.04, 31.24),
        ServerLocation("Karachi", "Pakistan", 24.86, 67.01),
        ServerLocation("Mumbai", "India", 19.08, 72.88),
        ServerLocation("Delhi", "India", 28.61, 77.21),
        ServerLocation("Bangalore", "India", 12.97, 77.59),
        ServerLocation("Chennai", "India", 13.08, 80.27),
        ServerLocation("Singapore", "Singapore", 1.35, 103.82),
        ServerLocation("Kuala Lumpur", "Malaysia", 3.14, 101.69),
        ServerLocation("Jakarta", "Indonesia", -6.21, 106.85),
        ServerLocation("Bangkok", "Thailand", 13.76, 100.50),
        ServerLocation("Hanoi", "Vietnam", 21.03, 105.85),
        ServerLocation("Manila", "Philippines", 14.60, 120.98),
        ServerLocation("Hong Kong", "Hong Kong", 22.32, 114.17),
        ServerLocation("Taipei", "Taiwan", 25.03, 121.57),
        ServerLocation("Seoul", "South Korea", 37.57, 126.98),
        ServerLocation("Tokyo", "Japan", 35.68, 139.69),
        ServerLocation("Osaka", "Japan", 34.69, 135.50),
        ServerLocation("Sydney", "Australia", -33.87, 151.21),
        ServerLocation("Melbourne", "Australia", -37.81, 144.96),
        ServerLocation("Perth", "Australia", -31.95, 115.86),
        ServerLocation("Auckland", "New Zealand", -36.85, 174.76),
        ServerLocation("Johannesburg", "South Africa", -26.20, 28.05),
        ServerLocation("Cape Town", "South Africa", -33.92, 18.42),
        ServerLocation("Lagos", "Nigeria", 6.52, 3.38),
        ServerLocation("Nairobi", "Kenya", -1.29, 36.82),
        ServerLocation("New York", "United States", 40.71, -74.01),
        ServerLocation("Newark", "United States", 40.74, -74.17),
        ServerLocation("Ashburn", "United States", 39.04, -77.49),
        ServerLocation("Washington", "United States", 38.91, -77.04),
        ServerLocation("Boston", "United States", 42.36, -71.06),
        ServerLocation("Atlanta", "United States", 33.75, -84.39),
        ServerLocation("Miami", "United States", 25.76, -80.19),
        ServerLocation("Chicago", "United States", 41.88, -87.63),
        ServerLocation("Columbus", "United States", 39.96, -83.00),
        ServerLocation("Ohio", "United States", 39.96, -83.00),
        ServerLocation("Dallas", "United States", 32.78, -96.80),
        ServerLocation("Houston", "United States", 29.76, -95.37),
        ServerLocation("Denver", "United States", 39.74, -104.99),
        ServerLocation("Phoenix", "United States", 33.45, -112.07),
        ServerLocation("Las Vegas", "United States", 36.17, -115.14),
        ServerLocation("Los Angeles", "United States", 34.05, -118.24),
        ServerLocation("San Jose", "United States", 37.34, -121.89),
        ServerLocation("San Francisco", "United States", 37.77, -122.42),
        ServerLocation("Seattle", "United States", 47.61, -122.33),
        ServerLocation("Portland", "United States", 45.52, -122.68),
        ServerLocation("Oregon", "United States", 45.52, -122.68),
        ServerLocation("Toronto", "Canada", 43.65, -79.38),
        ServerLocation("Montreal", "Canada", 45.50, -73.57),
        ServerLocation("Vancouver", "Canada", 49.28, -123.12),
        ServerLocation("Mexico City", "Mexico", 19.43, -99.13),
        ServerLocation("Bogota", "Colombia", 4.71, -74.07),
        ServerLocation("Lima", "Peru", -12.05, -77.04),
        ServerLocation("Santiago", "Chile", -33.45, -70.67),
        ServerLocation("Buenos Aires", "Argentina", -34.60, -58.38),
        ServerLocation("Sao Paulo", "Brazil", -23.55, -46.63),
        ServerLocation("Rio de Janeiro", "Brazil", -22.91, -43.17)
    )
}
