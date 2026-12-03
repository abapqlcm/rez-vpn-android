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
import org.junit.Test
import org.strongswan.android.rez.data.SpeedFormat

class SpeedFormatTest {
    private val kb = 1024.0
    private val mb = 1024.0 * 1024.0

    @Test fun zero() = assertEquals("0 KB/s", SpeedFormat.rate(0.0))
    @Test fun negativeIsZero() = assertEquals("0 KB/s", SpeedFormat.rate(-5.0))
    @Test fun kilobytes() = assertEquals("512 KB/s", SpeedFormat.rate(512 * kb))
    @Test fun kb999() = assertEquals("999 KB/s", SpeedFormat.rate(999 * kb))
    @Test fun kb1000SwitchesToMb() = assertEquals("1.0 MB/s", SpeedFormat.rate(1000 * kb))
    @Test fun almost1000RoundsToMb() = assertEquals("1.0 MB/s", SpeedFormat.rate(999.6 * kb))
    @Test fun kb1023NeverShown() = assertEquals("1.0 MB/s", SpeedFormat.rate(1023 * kb))
    @Test fun exactlyOneMb() = assertEquals("1.0 MB/s", SpeedFormat.rate(mb))
    @Test fun mb12dot3() = assertEquals("12.3 MB/s", SpeedFormat.rate(12.3 * mb))
    @Test fun both() = assertEquals("\u2193 512 KB/s   \u2191 1.4 MB/s", SpeedFormat.both(512 * kb, 1.4 * mb))
}
