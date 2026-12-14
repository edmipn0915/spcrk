package com.spcrk.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanAddressSelectorTest {

    private fun address(name: String, ip: String) = LanAddress(name, ip)

    @Test
    fun `wifi private address is preferred over cellular and vpn`() {
        val sorted = LanAddressSelector.sort(
            listOf(
                address("rmnet_data0", "10.20.30.40"),
                address("tun0", "10.8.0.2"),
                address("wlan0", "192.168.1.23")
            )
        )
        assertEquals("192.168.1.23", sorted.first().ip)
        assertEquals(address("rmnet_data0", "10.20.30.40"), sorted[1])
        assertEquals(address("tun0", "10.8.0.2"), sorted[2])
    }

    @Test
    fun `wifi without private range beats non wifi private`() {
        val sorted = LanAddressSelector.sort(
            listOf(
                address("rmnet_data0", "10.20.30.40"),
                address("wlan0", "203.0.113.9")
            )
        )
        assertEquals("wlan0", sorted.first().interfaceName)
    }

    @Test
    fun `public non wifi sorts last and duplicates are removed`() {
        val sorted = LanAddressSelector.sort(
            listOf(
                address("wlan0", "192.168.0.7"),
                address("wlan0", "192.168.0.7"),
                address("dummy0", "203.0.113.9")
            )
        )
        assertEquals(2, sorted.size)
        assertEquals("192.168.0.7", sorted.first().ip)
        assertEquals("dummy0", sorted.last().interfaceName)
    }

    @Test
    fun `preferred returns null for empty list`() {
        assertNull(LanAddressSelector.preferred(emptyList()))
    }

    @Test
    fun `interface and range detection`() {
        assertTrue(LanAddressSelector.isWifiLike("wlan0"))
        assertTrue(LanAddressSelector.isWifiLike("ap0"))
        assertTrue(LanAddressSelector.isWifiLike("p2p0"))
        assertFalse(LanAddressSelector.isWifiLike("rmnet_data0"))
        assertFalse(LanAddressSelector.isWifiLike("tun0"))

        assertTrue(LanAddressSelector.isPrivateIpv4("192.168.1.1"))
        assertTrue(LanAddressSelector.isPrivateIpv4("10.0.0.1"))
        assertTrue(LanAddressSelector.isPrivateIpv4("172.16.0.1"))
        assertTrue(LanAddressSelector.isPrivateIpv4("172.31.255.254"))
        assertFalse(LanAddressSelector.isPrivateIpv4("172.32.0.1"))
        assertFalse(LanAddressSelector.isPrivateIpv4("8.8.8.8"))
        assertFalse(LanAddressSelector.isPrivateIpv4("not-an-ip"))
    }
}
