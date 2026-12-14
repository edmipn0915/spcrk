package com.spcrk.app.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCipherTest {

    // 測試用低迭代次數，讓單元測試保持快速；正式預設為 BackupCipher.DEFAULT_ITERATIONS
    private val iterations = BackupCipher.MIN_ITERATIONS
    private val passphrase = "correct horse battery".toCharArray()

    private val json = """
        {"version":1,"exportedAt":123,"database":{"notes":[{"id":1,"title":"測試"}]}}
    """.trimIndent()

    @Test
    fun `round trips a backup payload`() {
        val bytes = BackupCipher.encrypt(json, passphrase, iterations)
        assertEquals(json, BackupCipher.decrypt(bytes, passphrase))
    }

    @Test
    fun `encrypted envelope has the documented header`() {
        val bytes = BackupCipher.encrypt(json, passphrase, iterations)
        assertTrue(BackupCipher.isEncrypted(bytes))
        assertEquals("SPBK", String(bytes.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals(BackupCipher.VERSION, bytes[4])
        val iterationsStored = java.nio.ByteBuffer.wrap(bytes, 5, 4).int
        assertEquals(iterations, iterationsStored)
        // header(25) + CryptoBox envelope(1 + 12 IV + ct + 16 tag)
        assertTrue(bytes.size > 4 + 1 + 4 + 16 + 1 + 12 + 16)
    }

    @Test
    fun `plain json is not detected as encrypted`() {
        assertFalse(BackupCipher.isEncrypted(json.toByteArray(Charsets.UTF_8)))
        assertFalse(BackupCipher.isEncrypted(ByteArray(0)))
    }

    @Test(expected = BackupCipher.WrongPassphraseException::class)
    fun `wrong passphrase is rejected`() {
        val bytes = BackupCipher.encrypt(json, passphrase, iterations)
        BackupCipher.decrypt(bytes, "wrong passphrase".toCharArray())
    }

    @Test(expected = BackupCipher.WrongPassphraseException::class)
    fun `tampered payload is rejected`() {
        val bytes = BackupCipher.encrypt(json, passphrase, iterations)
        val index = bytes.size - 1
        bytes[index] = (bytes[index].toInt() xor 0x01).toByte()
        BackupCipher.decrypt(bytes, passphrase)
    }

    @Test(expected = BackupCipher.CorruptedBackupException::class)
    fun `unsupported version is rejected`() {
        val bytes = BackupCipher.encrypt(json, passphrase, iterations)
        bytes[4] = 99
        BackupCipher.decrypt(bytes, passphrase)
    }

    @Test(expected = BackupCipher.CorruptedBackupException::class)
    fun `truncated file is rejected`() {
        val bytes = BackupCipher.encrypt(json, passphrase, iterations)
        BackupCipher.decrypt(bytes.copyOfRange(0, 10), passphrase)
    }

    @Test(expected = BackupCipher.CorruptedBackupException::class)
    fun `absurd kdf parameters are rejected`() {
        val bytes = BackupCipher.encrypt(json, passphrase, iterations)
        // 把迭代次數改成 1（低於 MIN_ITERATIONS）
        bytes[8] = 0
        bytes[9] = 0
        bytes[10] = 0
        bytes[11] = 1
        BackupCipher.decrypt(bytes, passphrase)
    }

    @Test
    fun `different passphrases produce different ciphertext`() {
        val a = BackupCipher.encrypt(json, passphrase, iterations)
        val b = BackupCipher.encrypt(json, "another passphrase".toCharArray(), iterations)
        assertNotNull(a)
        assertNotNull(b)
        assertFalse(a.toList() == b.toList())
    }

    @Test
    fun `default iteration count is documented and strong`() {
        assertTrue(BackupCipher.DEFAULT_ITERATIONS >= 100_000)
        assertEquals(150_000, BackupCipher.DEFAULT_ITERATIONS)
    }
}
