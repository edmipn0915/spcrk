package com.spcrk.app.domain.expiry

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpiryTextTest {

    private fun day(text: String): Long = LocalDate.parse(text).toEpochDay()
    private val today = day("2026-06-01")

    @Test
    fun `countdown text`() {
        assertEquals("剩 5 天", ExpiryText.countdown(5))
        assertEquals("今天到期", ExpiryText.countdown(0))
        assertEquals("已過期 3 天", ExpiryText.countdown(-3))
    }

    @Test
    fun `row subtitle includes purchase date when present`() {
        assertEquals(
            "購買 2022-04-15 · 保固至 2026-04-14",
            ExpiryText.rowSubtitle(day("2026-04-14"), day("2022-04-15"))
        )
        assertEquals("保固至 2026-04-14", ExpiryText.rowSubtitle(day("2026-04-14"), null))
    }

    @Test
    fun `notification title depends on item count`() {
        assertEquals("保固即將到", ExpiryText.notificationTitle(1))
        assertEquals("有 3 件商品即將到期", ExpiryText.notificationTitle(3))
    }

    @Test
    fun `notification body for one and many items`() {
        val single = listOf(ReminderCandidate(1, "冰箱", 30))
        assertEquals("「冰箱」剩 30 天", ExpiryText.notificationBody(single))

        val many = listOf(
            ReminderCandidate(1, "冰箱", 30),
            ReminderCandidate(2, "冷氣", 7),
            ReminderCandidate(3, "電視", 0)
        )
        val body = ExpiryText.notificationBody(many)
        assertTrue(body.startsWith("3 件商品即將到期"))
        assertTrue(body.contains("· 冰箱：剩 30 天"))
        assertTrue(body.contains("· 電視：今天到期"))
        assertEquals("", ExpiryText.notificationBody(emptyList()))
    }

    @Test
    fun `widget entries are nearest first and limited`() {
        val rows = listOf(
            ExpiryText.RowData(1, "冰箱", day("2026-06-11"), day("2022-04-15"), "fridge"),
            ExpiryText.RowData(2, "冷氣", day("2026-06-02"), null, "ac"),
            ExpiryText.RowData(3, "電視", day("2026-06-05"), null, "tv"),
            ExpiryText.RowData(4, "洗衣機", day("2026-05-30"), null, "washer")
        )
        val entries = ExpiryText.widgetEntries(rows, today, limit = 3)
        assertEquals(3, entries.size)
        assertEquals(listOf("洗衣機", "冷氣", "電視"), entries.map { it.name })
        assertEquals("🧺", entries[0].emoji)
        assertEquals("已過期 2 天", entries[0].countdown)
        assertEquals("剩 1 天", entries[1].countdown)
    }

    @Test
    fun `widget entries handle empty and zero limit`() {
        assertTrue(ExpiryText.widgetEntries(emptyList(), today).isEmpty())
        assertTrue(ExpiryText.widgetEntries(listOf(ExpiryText.RowData(1, "a", today, null, "other")), today, 0).isEmpty())
    }

    @Test
    fun `widget footer text`() {
        assertEquals("共 4 件 · 點擊查看", ExpiryText.widgetFooter(4))
        assertEquals("還沒有項目，點一下新增", ExpiryText.widgetFooter(0))
    }

    @Test
    fun `date formatting is stable`() {
        assertEquals("2026-04-14", ExpiryText.formatDate(day("2026-04-14")))
    }
}
