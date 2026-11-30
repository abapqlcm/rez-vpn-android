/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Test
import org.strongswan.android.rez.data.SubscriptionException
import org.strongswan.android.rez.data.SubscriptionLink
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * Subscription link handling against a local HTTP server (ServerSocket) that serves panel-like
 * fixtures (HTML subscription page, .sswan profile, 404, 429).
 */
class SubscriptionLinkTest {
    companion object {
        private lateinit var server: ServerSocket
        private lateinit var base: String
        val requests: MutableList<String> = Collections.synchronizedList(ArrayList())

        const val P1 = "{\"uuid\":\"11111111-1111-4111-8111-111111111111\",\"name\":\"REZ Stockholm\",\"type\":\"ikev2-eap\",\"remote\":{\"addr\":\"192.0.2.10\"},\"local\":{\"eap_id\":\"rez\"}}"
        const val P2 = "{\"uuid\":\"22222222-2222-4222-8222-222222222222\",\"name\":\"REZ Frankfurt\",\"type\":\"ikev2-eap\",\"remote\":{\"addr\":\"192.0.2.11\"},\"local\":{\"eap_id\":\"rez\"}}"
        const val MULTI_ARRAY = "[$P1,$P2]"
        const val MULTI_WRAPPED = "{\"name\":\"REZ Panel\",\"password\":\"list-pass\",\"profiles\":[$P1,$P2]}"

        private fun res(name: String): String =
            SubscriptionLinkTest::class.java.getResourceAsStream("/rez/$name")!!.readBytes().toString(Charsets.UTF_8)

        private fun route(path: String): Array<Any> = when (path) {
            "/s/AbC123_x", "/s/AbC123_x/" -> arrayOf(200, "text/html; charset=utf-8", res("subscription_page.html"))
            "/s/AbC123_x/profile.sswan" -> arrayOf(200, "application/vnd.strongswan.profile", res("profile.sswan"))
            "/s/OnlyProfile/profile.sswan" -> arrayOf(200, "application/vnd.strongswan.profile", res("profile.sswan"))
            "/s/OnlyProfile" -> arrayOf(500, "text/plain", "oops")
            "/s/limited", "/s/limited/profile.sswan" -> arrayOf(429, "text/plain", "Too Many Requests")
            "/p/a/page" -> arrayOf(200, "text/html", res("other_page.html"))
            "/p/files/my%20vpn.sswan" -> arrayOf(200, "application/octet-stream", res("profile.sswan"))
            "/plain" -> arrayOf(200, "text/html", res("no_link_page.html"))
            "/notype" -> arrayOf(200, "application/octet-stream", "  <html><body>no profile</body></html>")
            "/direct.sswan" -> arrayOf(200, "application/vnd.strongswan.profile", res("profile.sswan"))
            "/redirect" -> arrayOf(302, "text/plain", "")
            "/s/Multi", "/s/Multi/" -> arrayOf(200, "text/html", res("subscription_page.html"))
            "/s/Multi/profiles.json" -> arrayOf(200, "application/json", MULTI_ARRAY)
            "/s/Wrapped/profiles.json" -> arrayOf(200, "application/json", MULTI_WRAPPED)
            "/s/Empty/profiles.json" -> arrayOf(200, "application/json", "{\"profiles\":[]}")
            "/s/HtmlList/profiles.json" -> arrayOf(200, "text/html", "<!doctype html><p>page</p>")
            "/s/HtmlList", "/s/HtmlList/profile.sswan" -> arrayOf(200, "application/vnd.strongswan.profile", res("profile.sswan"))
            "/s/LimitedList/profiles.json" -> arrayOf(429, "text/plain", "Too Many Requests")
            "/list.json" -> arrayOf(200, "application/json", MULTI_WRAPPED)
            else -> arrayOf(404, "text/html", "<!doctype html><title>Not found</title>")
        }

        /** minimal HTTP/1.1 server on a ServerSocket (one request per connection) */
        private fun serve(sock: Socket) {
            sock.use { s ->
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                val line = reader.readLine() ?: return
                while (true) {
                    val h = reader.readLine() ?: break
                    if (h.isEmpty()) break
                }
                val target = line.split(" ")[1]
                requests.add(target)
                val path = target.substringBefore('?')
                val r = route(path)
                val code = r[0] as Int
                val body = (r[2] as String).toByteArray(Charsets.UTF_8)
                val reason = when (code) { 200 -> "OK"; 302 -> "Found"; 404 -> "Not Found"; 429 -> "Too Many Requests"; else -> "Error" }
                val head = StringBuilder("HTTP/1.1 $code $reason\r\n")
                head.append("Content-Type: ").append(r[1]).append("\r\n")
                head.append("Content-Length: ").append(body.size).append("\r\n")
                head.append("Connection: close\r\n")
                if (path == "/redirect") head.append("Location: /direct.sswan\r\n")
                if (code == 429) head.append("Retry-After: 30\r\n")
                head.append("\r\n")
                val out = s.getOutputStream()
                out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                out.write(body)
                out.flush()
            }
        }

        @BeforeClass
        @JvmStatic
        fun start() {
            server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val c = try { server.accept() } catch (e: Exception) { break }
                    thread(isDaemon = true) { try { serve(c) } catch (e: Exception) { } }
                }
            }
            base = "http://127.0.0.1:" + server.localPort
        }

        @AfterClass
        @JvmStatic
        fun stop() = server.close()
    }

    private fun expectError(url: String, message: String) {
        try {
            SubscriptionLink.load(url)
            fail("expected an error for $url")
        } catch (e: SubscriptionException) {
            assertEquals(message, e.message)
        }
    }

    @Test
    fun profileUrlForPanelLinks() {
        assertEquals("https://vpn.example.net/s/AbC123_x/profile.sswan", SubscriptionLink.profileUrlFor("https://vpn.example.net/s/AbC123_x"))
        assertEquals("https://vpn.example.net:8443/s/AbC123_x/profile.sswan", SubscriptionLink.profileUrlFor("https://vpn.example.net:8443/s/AbC123_x/?a=1#top"))
        assertNull(SubscriptionLink.profileUrlFor("https://vpn.example.net/s/AbC123_x/profile.sswan"))
        assertNull(SubscriptionLink.profileUrlFor("https://vpn.example.net/profile.sswan"))
        assertNull(SubscriptionLink.profileUrlFor("ftp://vpn.example.net/s/abc"))
    }

    @Test
    fun htmlDetection() {
        assertTrue(SubscriptionLink.isHtml("text/html; charset=utf-8", "{}"))
        assertTrue(SubscriptionLink.isHtml(null, "\n  <!doctype html>"))
        assertFalse(SubscriptionLink.isHtml("application/vnd.strongswan.profile", "{\"uuid\":1}"))
    }

    @Test
    fun parsesPage() {
        val html = res("subscription_page.html")
        assertEquals("p@ss&w0rd", SubscriptionLink.findPassword(html))
        assertEquals("https://h.example/s/AbC123_x/profile.sswan", SubscriptionLink.findSswanLink(html, "https://h.example/s/AbC123_x"))
        assertEquals("https://h.example/p/files/my%20vpn.sswan?x=1&y=2", SubscriptionLink.findSswanLink(res("other_page.html"), "https://h.example/p/a/page"))
        assertNull(SubscriptionLink.findSswanLink(res("no_link_page.html"), "https://h.example/plain"))
        assertNull(SubscriptionLink.findPassword(res("no_link_page.html")))
    }

    @Test
    fun panelSubscriptionLink() {
        val r = SubscriptionLink.load("$base/s/AbC123_x")
        assertTrue(r.profile.trim().startsWith("{"))
        assertTrue(r.profile.contains("\"eap_id\":\"rez\""))
        assertEquals("p@ss&w0rd", r.password)
        assertEquals("$base/s/AbC123_x/profile.sswan", r.profileUrl)
        /* trailing slash too */
        assertEquals("p@ss&w0rd", SubscriptionLink.load("$base/s/AbC123_x/").password)
    }

    @Test
    fun panelPageFailureStillImportsProfile() {
        val r = SubscriptionLink.load("$base/s/OnlyProfile")
        assertTrue(r.profile.contains("ikev2-eap"))
        assertNull(r.password)
    }

    @Test
    fun webPageWithRelativeSswanLink() {
        val r = SubscriptionLink.load("$base/p/a/page")
        assertTrue(r.profile.contains("ikev2-eap"))
        assertEquals("$base/p/files/my%20vpn.sswan?x=1&y=2", r.profileUrl)
    }

    @Test
    fun directProfileAndRedirect() {
        assertTrue(SubscriptionLink.load("$base/direct.sswan").profile.contains("ikev2-eap"))
        assertTrue(SubscriptionLink.load("$base/redirect").profile.contains("ikev2-eap"))
    }

    @Test
    fun friendlyErrors() {
        expectError("$base/plain", SubscriptionLink.MSG_WEB_PAGE)
        expectError("$base/notype", SubscriptionLink.MSG_WEB_PAGE)
        expectError("$base/s/doesNotExist", SubscriptionLink.MSG_INVALID)
        expectError("$base/missing.sswan", SubscriptionLink.MSG_INVALID)
        expectError("$base/s/limited", "Too many requests, try again in 30 s")
        assertEquals(SubscriptionLink.MSG_TOO_MANY, SubscriptionLink.errorForStatus(429))
    }

    @Test
    fun profilesUrl() {
        assertEquals("https://vpn.example.net/s/AbC123_x/profiles.json", SubscriptionLink.profilesUrlFor("https://vpn.example.net/s/AbC123_x/"))
        assertNull(SubscriptionLink.profilesUrlFor("https://vpn.example.net/profile.sswan"))
    }

    @Test
    fun parsesProfileLists() {
        assertEquals(2, SubscriptionLink.parseProfileList(MULTI_ARRAY)!!.profiles.size)
        val w = SubscriptionLink.parseProfileList(MULTI_WRAPPED)!!
        assertEquals(2, w.profiles.size)
        assertEquals("list-pass", w.password)
        assertEquals("REZ Panel", w.name)
        assertNull(SubscriptionLink.parseProfileList(P1))
        assertNull(SubscriptionLink.parseProfileList("<html>"))
    }

    @Test
    fun multiProfileSubscription() {
        val r = SubscriptionLink.loadAll("$base/s/Multi")
        assertEquals(2, r.profiles.size)
        assertTrue(r.profiles[1].contains("REZ Frankfurt"))
        /* no password in the list: taken from the subscription page */
        assertEquals("p@ss&w0rd", r.password)
        assertEquals("$base/s/Multi/profiles.json", r.sourceUrl)
        val w = SubscriptionLink.loadAll("$base/s/Wrapped")
        assertEquals("list-pass", w.password)
        assertEquals("REZ Panel", w.name)
        assertEquals(2, SubscriptionLink.loadAll("$base/list.json").profiles.size)
    }

    @Test
    fun fallsBackToSingleProfile() {
        val r = SubscriptionLink.loadAll("$base/s/AbC123_x")
        assertEquals(1, r.profiles.size)
        assertTrue(r.profiles[0].contains("\"eap_id\":\"rez\""))
        assertEquals("p@ss&w0rd", r.password)
        assertEquals("$base/s/AbC123_x/profile.sswan", r.sourceUrl)
        assertEquals(1, SubscriptionLink.loadAll("$base/s/HtmlList").profiles.size)
        assertEquals(1, SubscriptionLink.loadAll("$base/direct.sswan").profiles.size)
    }

    @Test
    fun multiProfileErrors() {
        try {
            SubscriptionLink.loadAll("$base/s/Empty"); fail()
        } catch (e: SubscriptionException) {
            assertEquals(SubscriptionLink.MSG_EMPTY, e.message)
        }
        try {
            SubscriptionLink.loadAll("$base/s/LimitedList"); fail()
        } catch (e: SubscriptionException) {
            assertEquals("Too many requests, try again in 30 s", e.message)
        }
        try {
            SubscriptionLink.loadAll("$base/s/doesNotExist"); fail()
        } catch (e: SubscriptionException) {
            assertEquals(SubscriptionLink.MSG_INVALID, e.message)
        }
    }
}
