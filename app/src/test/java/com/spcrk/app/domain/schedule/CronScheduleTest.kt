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
    fun `task action ids are stable`() {
        assertEquals(TaskAction.NOTIFY, TaskAction.fromId("notify"))
        assertEquals(TaskAction.CLEAN_CACHE, TaskAction.fromId("clean_cache"))
        assertEquals(TaskAction.NOTIFY, TaskAction.fromId("legacy-download"))
        assertEquals(TaskAction.NOTIFY, TaskAction.fromId(null))
    }
}
