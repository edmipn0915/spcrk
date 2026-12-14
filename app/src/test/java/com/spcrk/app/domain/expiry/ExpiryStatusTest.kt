package com.spcrk.app.domain.expiry

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ExpiryStatusTest {

    private val today: Long = LocalDate.of(2026, 6, 1).toEpochDay()

    private fun bucket(offsetDays: Long): ExpiryBucket =
        ExpiryStatus.bucket(today + offsetDays, today)

    @Test
    fun `expired items are bucketed as expired`() {
        assertEquals(ExpiryBucket.EXPIRED, bucket(-1))
        assertEquals(ExpiryBucket.EXPIRED, bucket(-30))
    }

    @Test
    fun `today and seven days are within seven`() {
        assertEquals(ExpiryBucket.WITHIN_7, bucket(0))
        assertEquals(ExpiryBucket.WITHIN_7, bucket(1))
        assertEquals(ExpiryBucket.WITHIN_7, bucket(7))
    }

    @Test
    fun `eight to thirty days are within thirty`() {
        assertEquals(ExpiryBucket.WITHIN_30, bucket(8))
        assertEquals(ExpiryBucket.WITHIN_30, bucket(30))
    }

    @Test
    fun `thirty one days and later are later`() {
        assertEquals(ExpiryBucket.LATER, bucket(31))
        assertEquals(ExpiryBucket.LATER, bucket(365))
    }

    @Test
    fun `daysLeft arithmetic`() {
        assertEquals(0L, ExpiryStatus.daysLeft(today, today))
        assertEquals(-2L, ExpiryStatus.daysLeft(today - 2, today))
        assertEquals(5L, ExpiryStatus.daysLeft(today + 5, today))
    }
}
