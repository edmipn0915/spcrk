package com.spcrk.app.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretCodecTest {

    private val key = AesGcmKey(ByteArray(32) { (it * 11 + 5).toByte() })
    private val otherKey = AesGcmKey(ByteArray(32) { 0x7F })
    private val passphrase = "hf_abcdef123456"

    @Test
    fun `round trips a secret`() {
        val stored = SecretCodec.encode(key, passphrase)
        assertTrue(SecretCodec.isEncrypted(stored))
        assertEquals(passphrase, SecretCodec.decode(key, stored))
    }

    @Test
    fun `encoded value uses the enc prefix and is not the plaintext`() {
        val stored = SecretCodec.encode(key, passphrase)
        assertTrue(stored.startsWith(SecretCodec.PREFIX))
        assertFalse(stored.contains(passphrase))
        assertFalse(stored == passphrase)
    }

    @Test
    fun `legacy plaintext passes through for migration`() {
        assertEquals(passphrase, SecretCodec.decode(key, passphrase))
        assertFalse(SecretCodec.isEncrypted(passphrase))
    }

    @Test
    fun `empty values stay empty`() {
        assertEquals("", SecretCodec.encode(key, ""))
        assertEquals("", SecretCodec.decode(key, ""))
        assertEquals("", SecretCodec.decode(key, null))
    }

    @Test
    fun `a different key yields an empty string instead of throwing`() {
        val stored = SecretCodec.encode(key, passphrase)
        assertEquals("", SecretCodec.decode(otherKey, stored))
    }

    @Test
    fun `corrupted base64 yields an empty string`() {
        assertEquals("", SecretCodec.decode(key, SecretCodec.PREFIX + "!!!not-base64!!!"))
        assertEquals("", SecretCodec.decode(key, SecretCodec.PREFIX + "AAAA"))
    }

    @Test
    fun `unicode secrets survive the round trip`() {
        val secret = "密碼🔐 with spaces and 中文"
        assertEquals(secret, SecretCodec.decode(key, SecretCodec.encode(key, secret)))
    }

    @Test
    fun `prefix detection is strict`() {
        assertFalse(SecretCodec.isEncrypted(null))
        assertFalse(SecretCodec.isEncrypted(""))
        assertFalse(SecretCodec.isEncrypted("ENC:V1:abc"))
        assertTrue(SecretCodec.isEncrypted(SecretCodec.PREFIX + "abc"))
    }
}
