package com.spcrk.app.worker

import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBackupPolicyTest {

    private val folder = "content://com.android.externalstorage.documents/tree/primary%3ASPCRK"

    // ---- shouldSchedule ----

    @Test
    fun `schedules when enabled and folder selected`() {
        assertTrue(AutoBackupPolicy.shouldSchedule(autoBackup = true, backupPath = folder))
    }

    @Test
    fun `does not schedule when disabled even if folder selected`() {
        assertFalse(AutoBackupPolicy.shouldSchedule(autoBackup = false, backupPath = folder))
    }

    @Test
    fun `does not schedule when enabled but folder missing or blank`() {
        assertFalse(AutoBackupPolicy.shouldSchedule(autoBackup = true, backupPath = ""))
        assertFalse(AutoBackupPolicy.shouldSchedule(autoBackup = true, backupPath = "   "))
        assertFalse(AutoBackupPolicy.shouldSchedule(autoBackup = true, backupPath = "\t\n"))
        assertFalse(AutoBackupPolicy.shouldSchedule(autoBackup = false, backupPath = ""))
    }

    // ---- fileName ----

    @Test
    fun `filename is ascii and matches spcrk_auto pattern`() {
        val name = AutoBackupPolicy.fileName(1_735_787_045_000L, ZoneId.of("UTC"))
        assertTrue("unexpected name: $name", Regex("^spcrk_auto_\\d{8}_\\d{6}\\.json$").matches(name))
        assertTrue("filename must be ASCII: $name", name.all { it.code in 32..126 })
        assertEquals("spcrk_auto_20250102_030405.json", name)
    }

    @Test
    fun `filename formats instant in the given zone`() {
        val instant = Instant.parse("2025-01-02T03:04:05Z").toEpochMilli()
        assertEquals("spcrk_auto_20250102_030405.json", AutoBackupPolicy.fileName(instant, ZoneId.of("UTC")))
        // 台北 +08:00 → 同日 11:04:05
        assertEquals("spcrk_auto_20250102_110405.json", AutoBackupPolicy.fileName(instant, ZoneId.of("Asia/Taipei")))
        // 洛杉磯（1 月為 PST, -08:00）→ 前一日 19:04:05
        assertEquals("spcrk_auto_20250101_190405.json", AutoBackupPolicy.fileName(instant, ZoneId.of("America/Los_Angeles")))
    }

    @Test
    fun `filename zero pads month day hour minute and second`() {
        val instant = Instant.parse("2025-03-04T05:06:07Z").toEpochMilli()
        assertEquals("spcrk_auto_20250304_050607.json", AutoBackupPolicy.fileName(instant, ZoneId.of("UTC")))
    }

    @Test
    fun `filename uses the zone date across year boundary`() {
        // UTC 跨年前一刻；台北已是新年、洛杉磯仍是舊年
        val instant = Instant.parse("2024-12-31T23:30:00Z").toEpochMilli()
        assertEquals("spcrk_auto_20250101_073000.json", AutoBackupPolicy.fileName(instant, ZoneId.of("Asia/Taipei")))
        assertEquals("spcrk_auto_20241231_153000.json", AutoBackupPolicy.fileName(instant, ZoneId.of("America/Los_Angeles")))
        assertEquals("spcrk_auto_20241231_233000.json", AutoBackupPolicy.fileName(instant, ZoneId.of("UTC")))
    }

    @Test
    fun `filename is unique per second and stable within the same second`() {
        val zone = ZoneId.of("UTC")
        val base = Instant.parse("2025-03-04T05:06:07Z").toEpochMilli()
        val first = AutoBackupPolicy.fileName(base, zone)
        assertEquals("spcrk_auto_20250304_050607.json", first)
        // 同一秒內（+999ms）檔名不變
        assertEquals(first, AutoBackupPolicy.fileName(base + 999L, zone))
        // 下一秒即不同檔名
        val next = AutoBackupPolicy.fileName(base + 1_000L, zone)
        assertEquals("spcrk_auto_20250304_050608.json", next)
        assertNotEquals(first, next)
    }

    @Test
    fun `filename defaults to system default zone`() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Taipei"))
            val instant = Instant.parse("2025-06-15T18:07:08Z").toEpochMilli()
            assertEquals("spcrk_auto_20250616_020708.json", AutoBackupPolicy.fileName(instant))
            assertEquals(
                AutoBackupPolicy.fileName(instant, ZoneId.systemDefault()),
                AutoBackupPolicy.fileName(instant)
            )
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
