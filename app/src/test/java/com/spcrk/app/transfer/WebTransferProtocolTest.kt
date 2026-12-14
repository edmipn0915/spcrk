package com.spcrk.app.transfer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebTransferProtocolTest {

    private val code = "1234567890"
    private val salt = ByteArray(16) { it.toByte() }

    @Test
    fun `key derivation is deterministic for the same salt`() {
        assertArrayEquals(
            WebTransferProtocol.deriveKey(code, salt),
            WebTransferProtocol.deriveKey(code, salt)
        )
        assertEquals(32, WebTransferProtocol.deriveKey(code, salt).size)
    }

    @Test
    fun `different salt or code yields a different key`() {
        val base = WebTransferProtocol.deriveKey(code, salt).toList()
        assertNotEquals(base, WebTransferProtocol.deriveKey(code, ByteArray(16) { 1 }).toList())
        assertNotEquals(base, WebTransferProtocol.deriveKey("1234567891", salt).toList())
    }

    @Test
    fun `salt validation rejects weak parameters`() {
        try {
            WebTransferProtocol.deriveKey(code, ByteArray(8))
            throw AssertionError("should reject short salt")
        } catch (expected: IllegalArgumentException) {
            // ok
        }
        try {
            WebTransferProtocol.deriveKey(code, salt, iterations = 1_000)
            throw AssertionError("should reject low iterations")
        } catch (expected: IllegalArgumentException) {
            // ok
        }
    }

    @Test
    fun `chunk count math`() {
        assertEquals(0, WebTransferProtocol.chunkCount(0))
        assertEquals(1, WebTransferProtocol.chunkCount(1))
        assertEquals(1, WebTransferProtocol.chunkCount(1L shl 20))
        assertEquals(2, WebTransferProtocol.chunkCount((1L shl 20) + 1))
        assertEquals(3, WebTransferProtocol.chunkCount(3L shl 20))
    }

    @Test
    fun `manifest json carries everything the browser needs`() {
        val manifest = WebTransferProtocol.Manifest(
            name = "報告.pdf",
            size = 1234,
            chunkSize = 1024,
            chunks = 2,
            iterations = WebTransferProtocol.KDF_ITERATIONS,
            saltBase64 = WebTransferProtocol.encodeSalt(salt),
            sha256 = "deadbeef"
        )
        val json = manifest.toJson()
        assertTrue(json.contains("\"name\":\"報告.pdf\""))
        assertTrue(json.contains("\"size\":1234"))
        assertTrue(json.contains("\"chunks\":2"))
        assertTrue(json.contains("\"iterations\":120000"))
        assertTrue(json.contains("\"sha256\":\"deadbeef\""))
        assertTrue(json.contains("\"salt\":\"" + WebTransferProtocol.encodeSalt(salt) + "\""))
    }

    @Test
    fun `chunks are sealed with the same envelope the app uses`() {
        val key = WebTransferProtocol.deriveKey(code, salt)
        val plain = "hello web download".toByteArray()
        val sealed = WebTransferProtocol.sealChunk(key, plain)
        assertEquals(1, sealed[0].toInt())
        assertArrayEquals(plain, com.spcrk.app.crypto.CryptoBox.decrypt(key, sealed))
    }

    @Test
    fun `html page contains the web crypto download flow`() {
        val html = WebTransferProtocol.htmlPage()
        assertTrue(html.contains("crypto.subtle"))
        assertTrue(html.contains("PBKDF2"))
        assertTrue(html.contains("AES-GCM"))
        // 迭代次數由 manifest 動態帶入（不在頁面寫死）
        assertTrue(html.contains("manifest.iterations"))
        assertTrue(html.contains("chunk?i="))
        assertTrue(html.contains("manifest"))
        assertTrue(html.contains("download"))
        assertTrue(html.contains("配對碼"))
        // 整檔完整性：瀏覽器解密後自己算 SHA-256 再比對
        assertTrue(html.contains("crypto.subtle.digest"))
        assertTrue(html.contains("manifest.sha256"))
        assertTrue(html.contains("SHA-256 校驗失敗"))
    }

    @Test
    fun `html page has no kotlin template leaks`() {
        val html = WebTransferProtocol.htmlPage()
        assertTrue(!html.contains("${'$'}{"))
    }
}
