package com.spcrk.app.domain.expiry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpiryReminderPolicyTest {

    private val today = 20_600L

    private fun input(id: Long, offsetDays: Long, remindDays: Int = 7) = ReminderInput(
        id = id,
        name = "item-$id",
        expiryEpochDay = today + offsetDays,
        remindDaysBefore = remindDays
    )

    @Test
    fun `items inside the reminder window are due`() {
        val due = ExpiryReminderPolicy.due(
            listOf(input(1, 0), input(2, 3), input(3, 7)),
            today
        )
        assertEquals(listOf(1L, 2L, 3L), due.map { it.itemId })
        assertEquals(listOf(0L, 3L, 7L), due.map { it.daysLeft })
    }

    @Test
    fun `items outside the window are not due`() {
        val due = ExpiryReminderPolicy.due(
            listOf(input(1, 8), input(2, 30), input(3, 365)),
            today
        )
        assertTrue(due.isEmpty())
    }

    @Test
    fun `expired items are not reminded`() {
        val due = ExpiryReminderPolicy.due(listOf(input(1, -1), input(2, -30)), today)
        assertTrue(due.isEmpty())
    }

    @Test
    fun `zero remind days only fires on the expiry day`() {
        val due = ExpiryReminderPolicy.due(
            listOf(input(1, 0, remindDays = 0), input(2, 1, remindDays = 0)),
            today
        )
        assertEquals(listOf(1L), due.map { it.itemId })
    }

    @Test
    fun `negative remind days are clamped to zero`() {
        val due = ExpiryReminderPolicy.due(
            listOf(input(1, 0, remindDays = -5), input(2, 1, remindDays = -5)),
            today
        )
        assertEquals(listOf(1L), due.map { it.itemId })
    }

    @Test
    fun `results are sorted by urgency`() {
        val due = ExpiryReminderPolicy.due(
            listOf(input(1, 6), input(2, 1), input(3, 0)),
            today
        )
        assertEquals(listOf(3L, 2L, 1L), due.map { it.itemId })
    }

    @Test
    fun `empty input yields empty output`() {
        assertTrue(ExpiryReminderPolicy.due(emptyList(), today).isEmpty())
    }
}
