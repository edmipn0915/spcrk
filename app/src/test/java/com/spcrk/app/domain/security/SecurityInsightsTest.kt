package com.spcrk.app.domain.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityInsightsTest {

    @Test
    fun `ranking merges duplicates and sorts by time`() {
        val entries = listOf(
            AppUsage("a", "App A", 5_000),
            AppUsage("b", "App B", 30_000),
            AppUsage("a", "App A", 10_000),
            AppUsage("c", "", 0)
        )
        val ranked = UsageRanking.rank(entries)
        // 合併後：b = 30s、a = 15s（c 的 0 用量被濾掉）
        assertEquals(listOf("b", "a"), ranked.map { it.packageName })
        assertEquals(30_000L, ranked[0].totalTimeMs)
        assertEquals(15_000L, ranked[1].totalTimeMs)
        assertEquals(2, ranked.size)
    }

    @Test
    fun `ranking respects the limit`() {
        val entries = (1..20).map { AppUsage("p$it", "App $it", it * 1000L) }
        assertEquals(5, UsageRanking.rank(entries, limit = 5).size)
        assertTrue(UsageRanking.rank(entries, limit = 0).isEmpty())
    }

    @Test
    fun `label falls back to package name`() {
        val ranked = UsageRanking.rank(listOf(AppUsage("com.x", "", 1000)))
        assertEquals("com.x", ranked[0].label)
    }

    @Test
    fun `duration formatting`() {
        assertEquals("0 分", UsageRanking.formatDuration(0))
        assertEquals("< 1 分", UsageRanking.formatDuration(59_000))
        assertEquals("5 分", UsageRanking.formatDuration(5 * 60_000L))
        assertEquals("1 小時 23 分", UsageRanking.formatDuration(83 * 60_000L))
    }

    @Test
    fun `bytes formatting`() {
        assertEquals("0 B", UsageRanking.formatBytes(0))
        assertEquals("512 B", UsageRanking.formatBytes(512))
        assertEquals("1 KB", UsageRanking.formatBytes(1024))
        assertEquals("1.0 MB", UsageRanking.formatBytes(1024L * 1024))
    }

    @Test
    fun `dangerous permission classification`() {
        assertTrue(SensitivePermissions.isDangerous("android.permission.CAMERA"))
        assertTrue(SensitivePermissions.isDangerous("android.permission.READ_SMS"))
        assertFalse(SensitivePermissions.isDangerous("android.permission.INTERNET"))
        assertEquals("相機", SensitivePermissions.shortName("android.permission.CAMERA"))
        assertEquals("SOME_THING", SensitivePermissions.shortName("x.y.SOME_THING"))
    }

    @Test
    fun `permission summary sorts and filters`() {
        val summary = SensitivePermissions.summarize(
            mapOf(
                "android.permission.CAMERA" to 12,
                "android.permission.INTERNET" to 99,
                "android.permission.READ_SMS" to 3,
                "android.permission.RECORD_AUDIO" to 0
            )
        )
        assertEquals(listOf("android.permission.CAMERA", "android.permission.READ_SMS"), summary.map { it.permission })
        assertEquals(12, summary[0].appCount)
    }

    @Test
    fun `adb commands include the package`() {
        val grant = AdbCommands.grantUsageAccess("com.spcrk.app")
        assertTrue(grant.startsWith("adb shell appops set com.spcrk.app"))
        assertTrue(grant.endsWith("allow"))
        assertTrue(AdbCommands.revokeUsageAccess("com.spcrk.app").endsWith("deny"))
        assertTrue(AdbCommands.dumpPermissions("com.spcrk.app").contains("com.spcrk.app"))
    }
}
