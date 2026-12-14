package com.spcrk.app.crypto

/** 對稱金鑰的抽象：讓「純 JVM 測試金鑰」與「Android Keystore 金鑰」可以互換。 */
interface AeadKey {
    fun seal(plaintext: ByteArray): ByteArray
    fun open(envelope: ByteArray): ByteArray
}

/** 以原始 32-byte 金鑰實作的 AES-256-GCM（測試與非 Keystore 場景用）。 */
class AesGcmKey(private val keyBytes: ByteArray) : AeadKey {

    init {
        require(keyBytes.size == CryptoBox.KEY_SIZE_BYTES) {
            "AES-256 key must be ${CryptoBox.KEY_SIZE_BYTES} bytes"
        }
    }

    override fun seal(plaintext: ByteArray): ByteArray = CryptoBox.encrypt(keyBytes, plaintext)

    override fun open(envelope: ByteArray): ByteArray = CryptoBox.decrypt(keyBytes, envelope)
}
