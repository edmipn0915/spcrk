package com.spcrk.app.security

import com.google.gson.JsonParser
import com.spcrk.app.data.McpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 對應審計發現 F-02：備份還原造成資料遺失與第二條指令執行路徑。
 * 這些是「先驗證後清空」「還原的 MCP 一律停用」「端點類設定不還原」的契約。
 */
class BackupRestorePolicyTest {

    private fun server(
        id: Long,
        type: String,
        command: String = "",
        url: String = ""
    ) = McpServer(
        id = id,
        name = "s$id",
        connectionType = type,
        command = command,
        url = url,
        createdAt = 0L
    )

    @Test
    fun `endpoint keys are never restored from a backup`() {
        listOf("hf_endpoint", "search_base_url", "ollama_url", "webdav_url").forEach {
            assertFalse("must not restore $it", BackupRestorePolicy.prefsAllowedForRestore(it))
        }
    }

    @Test
    fun `ordinary keys are restorable`() {
        listOf("theme_mode", "language", "font_size", "notification_enabled").forEach {
            assertTrue("should restore $it", BackupRestorePolicy.prefsAllowedForRestore(it))
        }
        assertFalse(BackupRestorePolicy.prefsAllowedForRestore(""))
    }

    @Test
    fun `backup without a database node fails before any wipe`() {
        val root = JsonParser.parseString("""{"version":1,"createdAt":1}""").asJsonObject
        try {
            BackupRestorePolicy.requireDatabase(root)
            throw AssertionError("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("database"))
        }
    }

    @Test
    fun `backup with a database node is accepted`() {
        val root = JsonParser.parseString("""{"version":1,"database":{}}""").asJsonObject
        assertEquals(0, BackupRestorePolicy.requireDatabase(root).size())
    }

    @Test
    fun `restored mcp servers are filtered and always disabled`() {
        val restored = listOf(
            server(1, "stdio", command = "npx; rm -rf /"),
            server(2, "stdio", command = "npx"),
            server(3, "sse", url = "https://example.com/sse"),
            server(4, "sse", url = "file:///data/local/tmp/x"),
            server(5, "streamablehttp", url = "javascript:alert(1)")
        )
        val sanitized = BackupRestorePolicy.sanitizeMcpServers(restored)

        assertEquals(listOf(2L, 3L), sanitized.map { it.id })
        assertTrue("restored servers must start disabled", sanitized.none { it.isEnabled })
    }

    @Test
    fun `url policy accepts only http and https with a plausible host`() {
        assertTrue(UrlPolicy.isHttpUrl("https://example.com/sse"))
        assertTrue(UrlPolicy.isHttpUrl("http://10.0.2.2:8787/mcp"))
        assertTrue(UrlPolicy.isHttpUrl("https://[::1]:8787/mcp"))

        assertFalse(UrlPolicy.isHttpUrl("file:///etc/passwd"))
        assertFalse(UrlPolicy.isHttpUrl("javascript:alert(1)"))
        assertFalse(UrlPolicy.isHttpUrl("https://"))
        assertFalse(UrlPolicy.isHttpUrl("https://.com/x"))
        assertFalse(UrlPolicy.isHttpUrl(""))
        assertFalse(UrlPolicy.isHttpUrl("https://example.com/" + "a".repeat(2048)))
    }

    @Test
    fun `restored expiry items get v8 defaults`() {
        val restored = listOf(
            com.spcrk.app.data.ExpiryItem(
                name = "冰箱",
                expiryEpochDay = 20_000,
                category = " ",
                warrantyMonths = -3
            ),
            com.spcrk.app.data.ExpiryItem(
                name = "冷氣",
                expiryEpochDay = 20_100,
                category = "AC",
                warrantyMonths = 24
            )
        )
        val sanitized = BackupRestorePolicy.sanitizeExpiryItems(restored)
        assertEquals("other", sanitized[0].category)
        assertEquals(0, sanitized[0].warrantyMonths)
        assertEquals("ac", sanitized[1].category)
        assertEquals(24, sanitized[1].warrantyMonths)
    }
}
