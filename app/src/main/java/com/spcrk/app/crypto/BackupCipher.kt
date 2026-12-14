package com.spcrk.app.crypto

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 加密備份檔的封裝（純 JVM，可單元測試）。
 *
 * 格式（全部 big-endian）：
 * ```
 *  magic   : 4 bytes  "SPBK"
 *  version : 1 byte   2
 *  iters   : 4 bytes  PBKDF2-HMAC-SHA256 迭代次數
 *  salt    : 16 bytes
 *  payload : CryptoBox envelope（[ver][12B IV][ciphertext + tag]）
 * ```
 *
 * 設計理由：
 *  - 密碼**不儲存**：每次備份/還原由使用者輸入，經 PBKDF2 派生 256-bit 金鑰；
 *  - 純二進位格式，副檔名 `.spbk`，避免使用者誤把密文當 JSON 編輯；
 *  - 解密失敗一律視為「密碼錯誤或檔案損毀」，不區分（避免 oracle）。
 */
object BackupCipher {

    val MAGIC: ByteArray = byteArrayOf(
        'S'.code.toByte(), 'P'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte()
    )

    const val VERSION: Byte = 2
    const val DEFAULT_ITERATIONS = 150_000
    const val SALT_SIZE = 16
    const val MIN_ITERATIONS = 10_000
    const val MAX_ITERATIONS = 10_000_000

    private const val HEADER_SIZE = 4 + 1 + 4 + SALT_SIZE

    private val random = SecureRandom()

    class WrongPassphraseException(message: String) : Exception(message)
    class CorruptedBackupException(message: String) : Exception(message)

    /** 用 magic 判斷是否為本 App 的加密備份（舊版明文 JSON 會回 false）。 */
    fun isEncrypted(bytes: ByteArray): Boolean {
        if (bytes.size <= MAGIC.size) return false
        return MAGIC.indices.all { bytes[it] == MAGIC[it] }
    }

    fun encrypt(
        json: String,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "passphrase must not be empty" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "invalid iteration count" }

        val salt = ByteArray(SALT_SIZE).also { random.nextBytes(it) }
        val key = deriveKey(passphrase, salt, iterations)
        val payload = CryptoBox.encrypt(key, json.toByteArray(Charsets.UTF_8))

        val header = ByteBuffer.allocate(HEADER_SIZE).apply {
            put(MAGIC)
            put(VERSION)
            putInt(iterations)
            put(salt)
        }.array()

        return header + payload
    }

    fun decrypt(bytes: ByteArray, passphrase: CharArray): String {
        if (!isEncrypted(bytes)) throw CorruptedBackupException("not a Sparck encrypted backup")
        if (bytes.size <= HEADER_SIZE) throw CorruptedBackupException("truncated backup header")

        val buffer = ByteBuffer.wrap(bytes)
        buffer.position(MAGIC.size)
        val version = buffer.get()
        if (version != VERSION) throw CorruptedBackupException("unsupported backup version $version")
        val iterations = buffer.int
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw CorruptedBackupException("invalid KDF parameters")
        }
        val salt = ByteArray(SALT_SIZE).also { buffer.get(it) }
        val payload = ByteArray(bytes.size - HEADER_SIZE).also { buffer.get(it) }

        val key = deriveKey(passphrase, salt, iterations)
        return try {
            String(CryptoBox.decrypt(key, payload), Charsets.UTF_8)
        } catch (e: AEADBadTagException) {
            throw WrongPassphraseException("wrong passphrase or corrupted payload")
        } catch (e: Exception) {
            throw WrongPassphraseException("wrong passphrase or corrupted payload")
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, CryptoBox.KEY_SIZE_BYTES * 8)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }
}
