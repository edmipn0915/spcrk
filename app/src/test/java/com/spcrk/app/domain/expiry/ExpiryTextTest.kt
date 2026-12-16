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
        // 已過期的洗衣機（05-30）被排除，只留即將到期的項目，最近的在最前
        assertEquals(listOf("冷氣", "電視", "冰箱"), entries.map { it.name })
        assertEquals("❄️", entries[0].emoji)
        assertEquals("剩 1 天", entries[0].countdown)
        assertEquals("剩 4 天", entries[1].countdown)
        assertEquals("剩 10 天", entries[2].countdown)
        assertTrue(entries.none { it.countdown.startsWith("已過期") })
    }

    @Test
    fun `widget entries exclude expired items but keep today and future`() {
        val rows = listOf(
            ExpiryText.RowData(1, "過期冰箱", day("2026-05-31"), null, "fridge"),
            ExpiryText.RowData(2, "過期電視", day("2026-01-01"), null, "tv"),
            ExpiryText.RowData(3, "今天到期", today, null, "other")
        )
        val entries = ExpiryText.widgetEntries(rows, today, limit = 3)
        assertEquals(listOf("今天到期"), entries.map { it.name })
        assertEquals("今天到期", entries[0].countdown)
    }

    @Test
    fun `widget with only expired items yields empty entries and empty text`() {
        val rows = listOf(
            ExpiryText.RowData(1, "過期冰箱", day("2026-05-30"), null, "fridge"),
            ExpiryText.RowData(2, "過期電視", day("2026-05-01"), null, "tv")
        )
        assertTrue(ExpiryText.widgetEntries(rows, today, limit = 3).isEmpty())
        assertEquals("目前沒有即將到期的項目", ExpiryText.widgetEmptyText(rows.size))
        assertEquals("還沒有項目，點一下新增", ExpiryText.widgetEmptyText(0))
        // 有可顯示項目時頁尾仍用原本的統計文案
        assertEquals("共 2 件 · 點擊查看", ExpiryText.widgetFooter(2))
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
