package com.synclyric.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingUriParserTest {

    @Test
    fun `parses standard synclyric pairing uri`() {
        val parsed = PairingUriParser.parse("  synclyric://192.168.1.20:18421?token=549851  ")
        assertEquals(PairingInfo("192.168.1.20", 18421, "549851"), parsed)
    }

    @Test
    fun `supports default port, trailing slash, and pin alias`() {
        val parsed = PairingUriParser.parse("SYNCLYRIC://my-pc.local/?foo=1&pin=889900")
        assertEquals(PairingInfo("my-pc.local", 18421, "889900"), parsed)
    }

    @Test
    fun `rejects invalid schemes, blank hosts, and out of range ports`() {
        assertNull(PairingUriParser.parse("https://192.168.1.20:18421?token=123456"))
        assertNull(PairingUriParser.parse("synclyric://:18421?token=123456"))
        assertNull(PairingUriParser.parse("synclyric://192.168.1.20:99999?token=123456"))
        assertNull(PairingUriParser.parse("synclyric://192.168.1.20:0?token=123456"))
        assertNull(PairingUriParser.parse("synclyric://192.168.1.20:abc?token=123456"))
    }
}
