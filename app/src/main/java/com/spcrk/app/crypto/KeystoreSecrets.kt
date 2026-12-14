package com.spcrk.app.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 以 Android Keystore 保護的 AES-256 金鑰，加密裝置上的敏感設定
 * （HuggingFace token、WebDAV 密碼、搜尋 API key、供應商 apiKey）。
 *
 * 金鑰由 TEE/StrongBox 保管、**不可匯出**；即使備份整個 App 資料目錄，
 * 換到別的裝置也解不開（備份流程因此會排除這些欄位）。
 *
 * 若 Keystore 不可用（極少數舊機/模擬器），[isProtected] 為 false，
 * 此時**退回明文存放**以維持 App 可用，並記錄警告——這是刻意的可用性取捨。
 */
class KeystoreSecrets(context: Context) {

    private val aead: AeadKey? = runCatching { KeystoreAeadKey(loadOrCreateKey()) }
        .onFailure { Log.w(TAG, "Keystore unavailable; secrets will be stored without at-rest encryption", it) }
        .getOrNull()

    val isProtected: Boolean get() = aead != null

    fun encrypt(plain: String): String = aead?.let { SecretCodec.encode(it, plain) } ?: plain

    fun decrypt(stored: String?): String = aead?.let { SecretCodec.decode(it, stored) } ?: (stored ?: "")

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    /** 與 [CryptoBox] 相同的信封格式，讓兩種金鑰可以共用 [SecretCodec]。 */
    private class KeystoreAeadKey(private val secretKey: SecretKey) : AeadKey {

        override fun seal(plaintext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            require(iv.size == IV_SIZE) { "unexpected GCM IV size ${iv.size}" }
            val ciphertext = cipher.doFinal(plaintext)

            val out = ByteArray(1 + IV_SIZE + ciphertext.size)
            out[0] = ENVELOPE_VERSION
            System.arraycopy(iv, 0, out, 1, IV_SIZE)
            System.arraycopy(ciphertext, 0, out, 1 + IV_SIZE, ciphertext.size)
            return out
        }

        override fun open(envelope: ByteArray): ByteArray {
            require(envelope.size > 1 + IV_SIZE) { "ciphertext too short" }
            require(envelope[0] == ENVELOPE_VERSION) { "unsupported envelope version" }
            val iv = envelope.copyOfRange(1, 1 + IV_SIZE)
            val ciphertext = envelope.copyOfRange(1 + IV_SIZE, envelope.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, iv))
            return cipher.doFinal(ciphertext)
        }

        companion object {
            private const val TRANSFORMATION = "AES/GCM/NoPadding"
            private const val IV_SIZE = 12
            private const val TAG_BITS = 128
            private const val ENVELOPE_VERSION: Byte = 1
        }
    }

    companion object {
        private const val TAG = "KeystoreSecrets"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "spcrk_secrets_v1"
    }
}
