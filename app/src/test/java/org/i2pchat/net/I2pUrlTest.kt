package org.i2pchat.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class I2pUrlTest {
    @Test
    fun normalizesI2pHostsAndAllowsOnlyWebSchemes() {
        assertEquals("http://forum.i2p/topics", normalizeI2pUrl("FORUM.I2P/topics"))
        assertEquals("https://forum.i2p/", normalizeI2pUrl("https://forum.i2p/"))
        assertNull(normalizeI2pUrl("https://forum.i2p.example/"))
        assertNull(normalizeI2pUrl("https://user@forum.i2p/"))
        assertNull(normalizeI2pUrl("file:///etc/passwd"))
        assertNull(normalizeI2pUrl("ftp://forum.i2p/"))
    }
}
