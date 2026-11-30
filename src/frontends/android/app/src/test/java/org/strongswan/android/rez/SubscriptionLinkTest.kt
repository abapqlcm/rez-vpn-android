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
}
