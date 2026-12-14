package com.spcrk.app.crypto

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM 加解密原語（純 JVM，可在單元測試中直接驗證）。
 *
 * 密文格式：`[1 byte 版本=1][12 byte IV][ciphertext + 16 byte GCM tag]`
 *  - 每次加密都使用新的隨機 IV（GCM 重用 IV 會致命）；
 *  - 金鑰長度固定 32 bytes（AES-256）；
 *  - 任何篡改都會在解密時拋出 `AEADBadTagException`（由呼叫端轉成使用者可讀錯誤）。
 */
object CryptoBox {

    const val KEY_SIZE_BYTES = 32
    const val IV_SIZE = 12
    private const val TAG_BITS = 128
    private const val VERSION: Byte = 1

    private val random = SecureRandom()

    fun encrypt(key: ByteArray, plaintext: ByteArray): ByteArray {
        require(key.size == KEY_SIZE_BYTES) { "AES-256 key must be $KEY_SIZE_BYTES bytes" }
        val iv = ByteArray(IV_SIZE).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext)

        val out = ByteArray(1 + IV_SIZE + ciphertext.size)
        out[0] = VERSION
        System.arraycopy(iv, 0, out, 1, IV_SIZE)
        System.arraycopy(ciphertext, 0, out, 1 + IV_SIZE, ciphertext.size)
        return out
    }

    /** 解密；金鑰錯誤或內容被篡改時拋出例外（GCM tag 驗證失敗）。 */
    fun decrypt(key: ByteArray, envelope: ByteArray): ByteArray {
        require(key.size == KEY_SIZE_BYTES) { "AES-256 key must be $KEY_SIZE_BYTES bytes" }
        require(envelope.size > 1 + IV_SIZE) { "ciphertext too short" }
        require(envelope[0] == VERSION) { "unsupported envelope version" }

        val iv = envelope.copyOfRange(1, 1 + IV_SIZE)
        val ciphertext = envelope.copyOfRange(1 + IV_SIZE, envelope.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }
}
