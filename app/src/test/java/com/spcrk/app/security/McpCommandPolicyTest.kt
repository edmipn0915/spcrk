package com.spcrk.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 對應審計發現 F-01：MCP 匯入可造成任意指令執行（CWE-78）。
 * 這些測試是「修復前會失敗」的行為契約。
 */
class McpCommandPolicyTest {

    @Test
    fun `normal command names are accepted`() {
        assertEquals("npx", McpCommandPolicy.normalizeCommand("npx"))
        assertEquals("uvx", McpCommandPolicy.normalizeCommand("  uvx  "))
        assertEquals("/data/local/tmp/runner", McpCommandPolicy.normalizeCommand("/data/local/tmp/runner"))
        assertEquals("python3.11", McpCommandPolicy.normalizeCommand("python3.11"))
    }

    @Test
    fun `shell interpreters are rejected even with a clean name`() {
        // `sh -c "<payload>"` 是繞過「只檢查命令字串」的經典手法
        listOf(
            "sh", "/system/bin/sh", "bash", "/bin/bash", "dash", "zsh", "ash",
            "busybox", "/system/xbin/busybox", "toybox", "env", "xargs", "sudo"
        ).forEach { assertNull("should reject interpreter: $it", McpCommandPolicy.normalizeCommand(it)) }
    }

    @Test
    fun `shell metacharacters are rejected`() {
        val injected = listOf(
            "npx; rm -rf /",
            "sh -c id",
            "npx | tee /sdcard/x",
            "cmd && whoami",
            "cmd `id`",
            "cmd \$(id)",
            "a\\b",
            "x\nid",
            "x\rid",
            "x\u0000id"
        )
        injected.forEach { assertNull("should reject: $it", McpCommandPolicy.normalizeCommand(it)) }
    }

    @Test
    fun `empty and oversized commands are rejected`() {
        assertNull(McpCommandPolicy.normalizeCommand(""))
        assertNull(McpCommandPolicy.normalizeCommand(null))
        assertNull(McpCommandPolicy.normalizeCommand("   "))
        assertNull(McpCommandPolicy.normalizeCommand("a".repeat(201)))
    }

    @Test
    fun `tokenizer keeps spaces inside quotes`() {
        assertEquals(
            listOf("--model", "a b.gguf", "c d"),
            McpCommandPolicy.tokenizeArgs("--model \"a b.gguf\" 'c d'")
        )
    }

    @Test
    fun `tokenizer performs no shell expansion`() {
        assertEquals(
            listOf("\$HOME", "*", "~", "`id`"),
            McpCommandPolicy.tokenizeArgs("\$HOME * ~ `id`")
        )
    }

    @Test
    fun `tokenizer handles escaped quotes`() {
        assertEquals(listOf("a\"b"), McpCommandPolicy.tokenizeArgs("\"a\\\"b\""))
    }

    @Test
    fun `tokenizer returns empty list for blank input`() {
        assertTrue(McpCommandPolicy.tokenizeArgs("").isEmpty())
        assertTrue(McpCommandPolicy.tokenizeArgs("   ").isEmpty())
        assertTrue(McpCommandPolicy.tokenizeArgs(null).isEmpty())
    }

    @Test
    fun `tokenizer rejects unterminated quotes`() {
        try {
            McpCommandPolicy.tokenizeArgs("--x \"unterminated")
            throw AssertionError("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("引號"))
        }
    }

    @Test
    fun `start refuses an injected command before launching a process`() {
        try {
            McpCommandPolicy.start("npx; id", "")
            throw AssertionError("expected SecurityException")
        } catch (expected: SecurityException) {
            assertTrue(expected.message.orEmpty().contains("安全政策"))
        }
    }

    @Test
    fun `start passes argv directly without a shell`() {
        val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
        val process = if (isWindows) {
            McpCommandPolicy.start("where", "cmd")
        } else {
            McpCommandPolicy.start("/bin/echo", "hello world")
        }
        val output = process.inputStream.bufferedReader().readText().trim()
        val exit = process.waitFor()
        assertEquals("command should succeed, output=$output", 0, exit)
        assertTrue("expected some output, got empty", output.isNotEmpty())
    }
}
