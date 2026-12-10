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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.strongswan.android.rez.update.UpdateCache
import java.nio.file.Files

class UpdateCacheTest {
    @Test fun parsesApk() = assertEquals("1.4.4", UpdateCache.versionOf("rez-vpn-1.4.4.apk"))
    @Test fun parsesPart() = assertEquals("1.4.10", UpdateCache.versionOf("rez-vpn-1.4.10.apk.part"))
    @Test fun foreignName() = assertNull(UpdateCache.versionOf("other.apk"))

    @Test fun olderDeleted() = assertTrue(UpdateCache.shouldDelete("rez-vpn-1.4.4.apk", "1.4.5"))
    @Test fun sameDeleted() = assertTrue(UpdateCache.shouldDelete("rez-vpn-1.4.5.apk", "1.4.5"))
    @Test fun samePartDeleted() = assertTrue(UpdateCache.shouldDelete("rez-vpn-1.4.5.apk.part", "1.4.5"))
    @Test fun newerKept() = assertFalse(UpdateCache.shouldDelete("rez-vpn-1.4.6.apk", "1.4.5"))
    @Test fun newerPartKept() = assertFalse(UpdateCache.shouldDelete("rez-vpn-1.5.0.apk.part", "1.4.5"))
    @Test fun numericNotLexical() = assertFalse(UpdateCache.shouldDelete("rez-vpn-1.4.10.apk", "1.4.9"))
    @Test fun testSuffixInstalled() = assertTrue(UpdateCache.shouldDelete("rez-vpn-1.4.5.apk", "1.4.5-test"))
    @Test fun unknownFileDeleted() = assertTrue(UpdateCache.shouldDelete("junk.tmp", "1.4.5"))

    @Test fun cleanupKeepsOnlyNewer() {
        val dir = Files.createTempDirectory("updates").toFile()
        listOf("rez-vpn-1.4.3.apk", "rez-vpn-1.4.4.apk", "rez-vpn-1.4.5.apk.part", "rez-vpn-1.4.6.apk", "rez-vpn-1.4.7.apk.part")
            .forEach { java.io.File(dir, it).writeText("x") }
        assertEquals(3, UpdateCache.cleanup(dir, "1.4.5"))
        assertEquals(setOf("rez-vpn-1.4.6.apk", "rez-vpn-1.4.7.apk.part"), dir.list()!!.toSet())
        dir.deleteRecursively()
    }
}
