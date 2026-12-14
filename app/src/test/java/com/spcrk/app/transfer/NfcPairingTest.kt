package com.spcrk.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NfcPairingTest {

    private val info = PairingInfo("192.168.1.23", 45900, "1234567890")

    @Test
    fun `uri round trip`() {
        val parsed = PairingInfo.parse(info.toUriString())
        assertEquals(info, parsed)
    }

    @Test
    fun `lowercase scheme is accepted`() {
        assertEquals(info, PairingInfo.parse("SPCRK://LAN?host=192.168.1.23&port=45900&code=1234567890"))
    }

    @Test
    fun `parameter order does not matter`() {
        val parsed = PairingInfo.parse("spcrk://lan?code=1234567890&port=45900&host=192.168.1.23")
        assertEquals(info, parsed)
    }

    @Test
    fun `incomplete parameters are rejected`() {
        assertNull(PairingInfo.parse("spcrk://lan?host=192.168.1.23&port=45900"))
        assertNull(PairingInfo.parse("spcrk://lan?host=192.168.1.23&code=1234567890"))
        assertNull(PairingInfo.parse("spcrk://lan?port=45900&code=1234567890"))
    }

    @Test
    fun `invalid values are rejected`() {
        assertNull(PairingInfo.parse("spcrk://lan?host=..&port=45900&code=1234567890"))
        assertNull(PairingInfo.parse("spcrk://lan?host=192.168.1.23&port=0&code=1234567890"))
        assertNull(PairingInfo.parse("spcrk://lan?host=192.168.1.23&port=70000&code=1234567890"))
        // 9 位與 11 位都不合法（現在要求 10 位）
        assertNull(PairingInfo.parse("spcrk://lan?host=192.168.1.23&port=45900&code=123456789"))
        assertNull(PairingInfo.parse("spcrk://lan?host=192.168.1.23&port=45900&code=12345678901"))
    }

    @Test
    fun `unrelated text is rejected`() {
        assertNull(PairingInfo.parse("https://example.com/?host=1&port=2&code=1234567890"))
        assertNull(PairingInfo.parse(""))
    }

    @Test
    fun `payload encode and decode round trip`() {
        val payload = NfcPairing.encodePayload(info)
        assertEquals(info, NfcPairing.decodePayload(payload))
        assertNull(NfcPairing.decodePayload("garbage".toByteArray()))
    }
}
