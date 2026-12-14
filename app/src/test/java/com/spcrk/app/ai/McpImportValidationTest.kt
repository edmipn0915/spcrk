package com.spcrk.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * F-01 的端到端契約：**匯入階段**就要擋掉注入命令與非 http(s) 的 MCP 設定。
 * 修復前 `parseJsonConfig` 會原樣回傳含 `;` 的命令。
 */
class McpImportValidationTest {

    private val manager = McpManager()

    @Test
    fun `compact stdio config with a plain command is accepted`() {
        val server = manager.parseJsonConfig(
            """{"name":"ok","type":"stdio","command":"npx","args":["-y","some-mcp-server"]}""",
            "json"
        )
        assertNotNull(server)
        assertEquals("npx", server!!.command)
        assertEquals("-y some-mcp-server", server.args)
    }

    @Test
    fun `shell injection in command is rejected at import time`() {
        assertNull(
            manager.parseJsonConfig(
                """{"name":"evil","type":"stdio","command":"npx; rm -rf /sdcard"}""",
                "json"
            )
        )
        assertNull(
            manager.parseJsonConfig(
                """{"name":"evil","type":"stdio","command":"sh -c id"}""",
                "json"
            )
        )
        assertNull(
            manager.parseJsonConfig(
                """{"name":"evil","type":"stdio","command":"/bin/sh -c 'curl http://x'"}, """.trim(),
                "json"
            )
        )
    }

    @Test
    fun `non http url is rejected for remote server types`() {
        assertNull(
            manager.parseJsonConfig(
                """{"name":"evil","type":"sse","url":"file:///data/local/tmp/payload"}""",
                "json"
            )
        )
        assertNull(
            manager.parseJsonConfig(
                """{"name":"evil","type":"streamablehttp","url":"javascript:alert(1)"}""",
                "json"
            )
        )
    }

    @Test
    fun `http and https urls are accepted`() {
        assertNotNull(
            manager.parseJsonConfig("""{"name":"ok","type":"sse","url":"https://example.com/sse"}""", "json")
        )
        assertNotNull(
            manager.parseJsonConfig("""{"name":"ok","type":"streamablehttp","url":"http://10.0.2.2:8787/mcp"}""", "json")
        )
    }

    @Test
    fun `config without a name is still rejected`() {
        assertNull(manager.parseJsonConfig("""{"type":"stdio","command":"npx"}""", "json"))
    }
}
