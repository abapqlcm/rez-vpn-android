/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.strongswan.android.rez.data.SubUsage
import org.strongswan.android.rez.data.SubscriptionLink

class SubUsageTest {
    private val gb = 1024L * 1024 * 1024

    @Test fun limitedBoth() {
        val u = SubUsage.parse("upload=155414238; download=3719453382; total=53687091200; expire=1798489464", "days=30; start=1795897464")!!
        assertEquals(155414238L + 3719453382L, u.used)
        assertTrue(u.dataLimited)
        assertTrue(u.timeLimited)
        assertEquals(53687091200L, u.total)
        assertEquals(1798489464L, u.expire)
        assertEquals(30, u.periodDays)
        assertEquals(30L, u.periodLength())
        val now = 1798489464L - 23 * 86400
        assertEquals(23L, u.daysLeft(now))
        assertEquals(23f / 30f, u.timeFraction(now), 0.001f)
        assertEquals(u.used.toFloat() / u.total, u.dataFraction(), 0.0001f)
    }

    @Test fun unlimitedBoth() {
        val u = SubUsage.parse("upload=1; download=2; total=0; expire=0")!!
        assertFalse(u.dataLimited)
        assertFalse(u.timeLimited)
        assertEquals(3L, u.used)
        assertEquals(1f, u.dataFraction())
        assertEquals(1f, u.timeFraction(0))
    }

    @Test fun limitedDataUnlimitedTime() {
        val u = SubUsage.parse("upload=0;download=${10 * gb};total=${30 * gb};expire=0")!!
        assertTrue(u.dataLimited)
        assertFalse(u.timeLimited)
        assertEquals(20 * gb, u.dataLeft())
    }

    @Test fun overQuotaAndExpiredClamp() {
        val u = SubUsage.parse("upload=0; download=${40 * gb}; total=${30 * gb}; expire=100")!!
        assertEquals(1f, u.dataFraction())
        assertEquals(0L, u.dataLeft())
        assertEquals(0L, u.daysLeft(200))
        assertEquals(0f, u.timeFraction(200))
    }

    @Test fun toleratesCaseSpacesAndFloats() {
        val u = SubUsage.parse(" Upload = 10 ; DOWNLOAD=20.0 , total=30 ; expire=1.8e9; foo=bar")!!
        assertEquals(30L, u.used)
        assertEquals(30L, u.total)
        assertEquals(1800000000L, u.expire)
    }

    @Test fun missingOrGarbage() {
        assertNull(SubUsage.parse(null))
        assertNull(SubUsage.parse(""))
        assertNull(SubUsage.parse("hello world"))
    }

    @Test fun firstSeenFallbackAndMerge() {
        val fresh = SubUsage.parse("upload=0; download=0; total=0; expire=1000000")!!
        val merged = SubUsage.merge(null, fresh, 1000000 - 10 * 86400)!!
        assertEquals(10L, merged.periodLength())
        val again = SubUsage.merge(merged, fresh, 1000000 - 5 * 86400)!!
        assertEquals(merged.firstSeen, again.firstSeen)
        assertEquals(0.5f, again.timeFraction(1000000 - 5 * 86400), 0.001f)
        assertNull(SubUsage.merge(merged, null, 0))
    }

    @Test fun jsonRoundTrip() {
        val u = SubUsage(1, 2, 3, 4, 5, 6, 7)
        assertEquals(u, SubUsage.fromJson(u.toJson()))
    }

    @Test fun formatBytes() {
        assertEquals("18.6 GB", SubUsage.formatBytes((18.6 * gb).toLong()))
        assertEquals("200 GB", SubUsage.formatBytes(200 * gb))
        assertEquals("512 MB", SubUsage.formatBytes(512L * 1024 * 1024))
    }

    @Test fun panelLinkTakesHeaderFromProfile() {
        val page = "https://panel.example/s/tok"
        val http = SubscriptionLink.Http { url ->
            when {
                url.endsWith("profiles.json") -> SubscriptionLink.Response(404, "text/html", "<html>nf</html>")
                url.endsWith("profile.sswan") -> SubscriptionLink.Response(
                    200, "application/vnd.strongswan.profile", "{\"uuid\":\"x\"}", null,
                    "upload=1; download=2; total=${30 * gb}; expire=0", null
                )
                else -> SubscriptionLink.Response(200, "text/html", "<html><button id=\"pwcp\" data-v=\"pw\"></button></html>")
            }
        }
        val set = SubscriptionLink.loadAll(page, http)
        assertNotNull(set.usage)
        assertEquals(3L, set.usage!!.used)
        assertEquals(30 * gb, set.usage!!.total)
        assertEquals("pw", set.password)
    }

    @Test fun noHeaderNoUsage() {
        val http = SubscriptionLink.Http { url ->
            if (url.endsWith("profile.sswan")) SubscriptionLink.Response(200, "application/json", "{\"uuid\":\"x\"}")
            else SubscriptionLink.Response(404, "text/plain", "nf")
        }
        assertNull(SubscriptionLink.loadAll("https://panel.example/s/tok", http).usage)
    }
}
