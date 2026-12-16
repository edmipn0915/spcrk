package com.spcrk.app.domain.schedule

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CronScheduleTest {

    private val zone: ZoneId = ZoneId.of("Asia/Taipei")
    private val base = LocalDateTime.of(2026, 12, 13, 10, 0)

    private fun next(expr: String) = CronSchedule.nextRun(expr, base, zone)

    @Test
    fun `every minute advances one minute`() {
        assertEquals(base.plusMinutes(1), next("* * * * *"))
    }

    @Test
    fun `every 15 minutes lands on quarter`() {
        assertEquals(LocalDateTime.of(2026, 12, 13, 10, 15), next("*/15 * * * *"))
    }

    @Test
    fun `hourly job runs at the top of the hour`() {
        assertEquals(LocalDateTime.of(2026, 12, 13, 11, 0), next("0 * * * *"))
    }

    @Test
    fun `daily 9am rolls to next day when passed`() {
        assertEquals(LocalDateTime.of(2026, 12, 14, 9, 0), next("0 9 * * *"))
    }

    @Test
    fun `monthly first day`() {
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 0), next("0 0 1 * *"))
    }

    @Test
    fun `weekday field uses monday as one`() {
        // 2026-12-13 is Sunday; next Monday 09:00
        assertEquals(LocalDateTime.of(2026, 12, 14, 9, 0), next("0 9 * * 1"))
    }

    @Test
    fun `sunday accepts zero and seven`() {
        assertEquals(LocalDateTime.of(2026, 12, 20, 9, 0), next("0 9 * * 0"))
        assertEquals(LocalDateTime.of(2026, 12, 20, 9, 0), next("0 9 * * 7"))
    }

    @Test
    fun `ranges and lists are supported`() {
        assertEquals(LocalDateTime.of(2026, 12, 13, 10, 30), next("30 * * * *"))
        assertEquals(LocalDateTime.of(2026, 12, 13, 11, 0), next("0 11-13 * * *"))
        assertEquals(LocalDateTime.of(2026, 12, 13, 10, 15), next("15,45 * * * *"))
    }

    @Test
    fun `invalid expressions are rejected`() {
        assertNull(CronSchedule.parse("0 9 * *"))
        assertNull(CronSchedule.parse("60 * * * *"))
        assertNull(CronSchedule.parse("0 24 * * *"))
        assertNull(CronSchedule.parse("* * 0 * *"))
        assertNull(CronSchedule.parse("* * * 13 *"))
        assertNull(CronSchedule.parse("* * * * 8"))
        assertNull(CronSchedule.parse("*/0 * * * *"))
        assertFalse(CronSchedule.isValid("not a cron"))
        assertTrue(CronSchedule.isValid("0 9 * * 1-5"))
    }

    @Test
    fun `epoch millis helper agrees with local time`() {
        val expected = LocalDateTime.of(2026, 12, 14, 9, 0).atZone(zone).toInstant().toEpochMilli()
        val from = base.atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, CronSchedule.nextRunEpochMillis("0 9 * * *", from, zone))
    }

    @Test
    fun `step starting from a value runs to the end of the field`() {
        // 標準 cron：a/n = 從 a 到欄位上限、步長 n（不是只有 {a}）
        assertEquals(setOf(5, 20, 35, 50), CronSchedule.parse("5/15 * * * *")!!.minutes)
        assertEquals(setOf(0, 10, 20, 30, 40, 50), CronSchedule.parse("0/10 * * * *")!!.minutes)
        assertEquals(setOf(1, 7, 13, 19), CronSchedule.parse("0 1/6 * * *")!!.hours)
        assertEquals(setOf(3, 6, 9, 12), CronSchedule.parse("0 0 1 3/3 *")!!.months)
        // 無步長的單一數值仍只有自己
        assertEquals(setOf(30), CronSchedule.parse("30 * * * *")!!.minutes)

        // 10:00 起「5/15」下一個是 10:05；過了 10:05 之後是 10:20（不是隔天）
        assertEquals(LocalDateTime.of(2026, 12, 13, 10, 5), next("5/15 * * * *"))
        val from1005 = LocalDateTime.of(2026, 12, 13, 10, 5)
        assertEquals(
            LocalDateTime.of(2026, 12, 13, 10, 20),
            CronSchedule.nextRun("5/15 * * * *", from1005, zone)
        )
    }

    @Test
    fun `step syntax edge cases are validated`() {
        assertNull(CronSchedule.parse("5/0 * * * *"))
        assertNull(CronSchedule.parse("5/ * * * *"))
        assertNull(CronSchedule.parse("60/5 * * * *"))
        assertNull(CronSchedule.parse("0 24/2 * * *"))
        assertTrue(CronSchedule.isValid("*/5 * * * *"))
        assertTrue(CronSchedule.isValid("10-20/5 * * * *"))
        assertTrue(CronSchedule.isValid("5/15 * * * *"))
    }

    @Test
    fun `yearly february 29 is found within the extended horizon`() {
        val from = LocalDateTime.of(2025, 3, 1, 0, 0)
        val expected = LocalDateTime.of(2028, 2, 29, 0, 0)
        assertEquals(expected, CronSchedule.nextRun("0 0 29 2 *", from, zone))
        assertEquals(
            expected.atZone(zone).toInstant().toEpochMilli(),
            CronSchedule.nextRunEpochMillis(
                "0 0 29 2 *",
                from.atZone(zone).toInstant().toEpochMilli(),
                zone
            )
        )
        // 錯過 2028-02-29 之後的下一次是 2032-02-29
        val afterLeap = LocalDateTime.of(2028, 3, 1, 0, 0)
        assertEquals(LocalDateTime.of(2032, 2, 29, 0, 0), CronSchedule.nextRun("0 0 29 2 *", afterLeap, zone))
        // 日曆上不存在的日期（2 月 31 日）在搜尋範圍內找不到
        assertNull(CronSchedule.nextRun("0 0 31 2 *", from, zone))
    }

    @Test
    fun `dst fall back never returns an epoch at or before from`() {
        val newYork = ZoneId.of("America/New_York")
        // 2026-11-01 02:00 EDT 回撥到 01:00 EST：01:00–01:59 本地時間出現兩次
        val first0130 = LocalDateTime.of(2026, 11, 1, 1, 30)
            .atZone(newYork).withEarlierOffsetAtOverlap().toInstant().toEpochMilli()
        val second0130 = LocalDateTime.of(2026, 11, 1, 1, 30)
            .atZone(newYork).withLaterOffsetAtOverlap().toInstant().toEpochMilli()
        val second0105 = LocalDateTime.of(2026, 11, 1, 1, 5)
            .atZone(newYork).withLaterOffsetAtOverlap().toInstant().toEpochMilli()
        val first0105 = LocalDateTime.of(2026, 11, 1, 1, 5)
            .atZone(newYork).withEarlierOffsetAtOverlap().toInstant().toEpochMilli()
        assertTrue(second0130 > first0130)
        assertEquals(3_600_000L, second0130 - first0130)

        // from = 第二輪 01:30：本地候選 01:30 換算回第一輪（05:30 UTC）會 <= from，須往後推到隔天 01:30 EST
        val expectedNextDay = LocalDateTime.of(2026, 11, 2, 1, 30)
            .atZone(newYork).toInstant().toEpochMilli()

        val fromSecond0130 = CronSchedule.nextRunEpochMillis("30 1 * * *", second0130, newYork)
        assertEquals(expectedNextDay, fromSecond0130)
        assertTrue(fromSecond0130!! > second0130)

        // from = 第二輪 01:05：本地下一候選 01:30 換算回第一輪（05:30 UTC <= 06:05 UTC），
        // 但同一本地時間還有第二輪（EST 06:30 UTC > 06:05 UTC）→ 應回傳第二輪 01:30，不跳過
        val fromSecond0105 = CronSchedule.nextRunEpochMillis("30 1 * * *", second0105, newYork)
        assertEquals(second0130, fromSecond0105)
        assertTrue(fromSecond0105!! > second0105)

        // from = 第一輪 01:05 EDT：當天第一輪 01:30 EDT 仍是未來，應回傳第一輪
        val fromFirst0105 = CronSchedule.nextRunEpochMillis("30 1 * * *", first0105, newYork)
        assertEquals(first0130, fromFirst0105)
        assertTrue(fromFirst0105!! > first0105)

        // 任意 from（包含重複小時內每一分鐘）都必須嚴格大於 from
        var cursor = first0105
        while (cursor <= second0130) {
            val next = CronSchedule.nextRunEpochMillis("*/15 * * * *", cursor, newYork)
            assertTrue("next=$next must be > from=$cursor", next != null && next > cursor)
            cursor += 5 * 60_000L
        }
    }

    @Test
    fun `task action ids are stable`() {
        assertEquals(TaskAction.NOTIFY, TaskAction.fromId("notify"))
        assertEquals(TaskAction.CLEAN_CACHE, TaskAction.fromId("clean_cache"))
        assertEquals(TaskAction.NOTIFY, TaskAction.fromId("legacy-download"))
        assertEquals(TaskAction.NOTIFY, TaskAction.fromId(null))
    }
}
