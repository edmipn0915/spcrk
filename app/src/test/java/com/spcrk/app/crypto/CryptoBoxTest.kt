package com.spcrk.app.crypto

import javax.crypto.AEADBadTagException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CryptoBoxTest {

    private val key = ByteArray(32) { (it * 7 + 3).toByte() }

    @Test
    fun `round trips utf8 content`() {
        val plaintext = "有效日期 2026-12-31 · 中文內容".toByteArray(Charsets.UTF_8)
        val envelope = CryptoBox.encrypt(key, plaintext)
        assertArrayEquals(plaintext, CryptoBox.decrypt(key, envelope))
    }

    @Test
    fun `uses a fresh iv for every encryption`() {
        val plaintext = "same input".toByteArray()
        val first = CryptoBox.encrypt(key, plaintext)
        val second = CryptoBox.encrypt(key, plaintext)
        assertNotEquals(first.toList(), second.toList())
        assertArrayEquals(plaintext, CryptoBox.decrypt(key, first))
        assertArrayEquals(plaintext, CryptoBox.decrypt(key, second))
    }

    @Test(expected = AEADBadTagException::class)
    fun `wrong key cannot decrypt`() {
        val envelope = CryptoBox.encrypt(key, "secret".toByteArray())
        val wrongKey = ByteArray(32) { 0x42 }
        CryptoBox.decrypt(wrongKey, envelope)
    }

    @Test(expected = AEADBadTagException::class)
    fun `tampered ciphertext is rejected`() {
        val envelope = CryptoBox.encrypt(key, "secret".toByteArray())
        envelope[envelope.size - 1] = (envelope[envelope.size - 1].toInt() xor 0x01).toByte()
        CryptoBox.decrypt(key, envelope)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects keys that are not aes 256`() {
        CryptoBox.encrypt(ByteArray(16), "secret".toByteArray())
    }

    @Test
    fun `envelope starts with the version byte`() {
        val envelope = CryptoBox.encrypt(key, "x".toByteArray())
        assertEquals(1.toByte(), envelope[0])
        assertEquals(1 + CryptoBox.IV_SIZE + 1 + 16, envelope.size)
    }

    @Test
    fun `empty plaintext round trips`() {
        val envelope = CryptoBox.encrypt(key, ByteArray(0))
        assertFalse(envelope.isEmpty())
        assertEquals(0, CryptoBox.decrypt(key, envelope).size)
    }
}
