package com.spcrk.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanSessionTest {

    @Test
    fun `port validation accepts only 1024 to 65535`() {
        assertFalse(LanPort.isValid(0))
        assertFalse(LanPort.isValid(80))
        assertFalse(LanPort.isValid(1023))
        assertTrue(LanPort.isValid(1024))
        assertTrue(LanPort.isValid(45900))
        assertTrue(LanPort.isValid(65535))
        assertFalse(LanPort.isValid(65536))
        assertFalse(LanPort.isValid(-1))
    }

    @Test
    fun `port parse allows intermediate digits but rejects invalid drafts`() {
        // 打字過程中的中間值不丟例外，只是尚無效。
        assertNull(LanPort.parse(""))
        assertNull(LanPort.parse("8"))
        assertNull(LanPort.parse("80"))
        assertNull(LanPort.parse("102"))
        assertNull(LanPort.parse("abc"))
        assertNull(LanPort.parse("99999"))
        assertEquals(8080, LanPort.parse("8080"))
        assertEquals(1024, LanPort.parse("1024"))
        assertEquals(65535, LanPort.parse("65535"))
        assertEquals(8080, LanPort.parse(" 8080 "))
        assertNull(LanPort.parse("8080a"))
    }

    @Test
    fun `session gate ignores callbacks from stale sessions`() {
        val gate = SessionGate()
        assertFalse(gate.isActive(0L))

        val first = gate.begin()
        assertTrue(gate.isActive(first))

        val second = gate.begin()
        // 新工作階段開始後，舊工作階段的代號立刻失效。
        assertFalse(gate.isActive(first))
        assertTrue(gate.isActive(second))

        gate.invalidate()
        assertFalse(gate.isActive(second))

        val third = gate.begin()
        assertTrue(gate.isActive(third))
        assertFalse(gate.isActive(first))
        assertFalse(gate.isActive(second))
    }
}
