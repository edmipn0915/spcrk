package com.spcrk.app.domain.expiry

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WarrantyMathTest {

    private fun day(text: String): Long = LocalDate.parse(text).toEpochDay()

    @Test
    fun `adds whole months`() {
        assertEquals(day("2027-04-15"), WarrantyMath.addMonths(day("2026-04-15"), 12))
        assertEquals(day("2026-05-15"), WarrantyMath.addMonths(day("2026-04-15"), 1))
        assertEquals(day("2026-04-15"), WarrantyMath.addMonths(day("2026-04-15"), 0))
    }

    @Test
    fun `clamps to end of month`() {
        assertEquals(day("2026-02-28"), WarrantyMath.addMonths(day("2026-01-31"), 1))
        assertEquals(day("2024-02-29"), WarrantyMath.addMonths(day("2024-01-31"), 1))
    }

    @Test
    fun `leap day rolls back to feb 28`() {
        assertEquals(day("2025-02-28"), WarrantyMath.addMonths(day("2024-02-29"), 12))
    }

    @Test
    fun `crosses year boundary`() {
        assertEquals(day("2027-01-15"), WarrantyMath.addMonths(day("2026-12-15"), 1))
        assertEquals(day("2031-12-15"), WarrantyMath.addMonths(day("2026-12-15"), 60))
    }

    @Test
    fun `negative months are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            WarrantyMath.addMonths(day("2026-04-15"), -1)
        }
    }

    @Test
    fun `expiry from purchase needs both inputs`() {
        assertNull(WarrantyMath.expiryFromPurchase(null, 12))
        assertNull(WarrantyMath.expiryFromPurchase(day("2026-04-15"), 0))
        assertNull(WarrantyMath.expiryFromPurchase(null, 0))
        assertEquals(day("2027-04-15"), WarrantyMath.expiryFromPurchase(day("2026-04-15"), 12))
    }
}
