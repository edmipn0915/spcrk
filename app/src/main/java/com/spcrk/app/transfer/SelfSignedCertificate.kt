package com.spcrk.app.transfer

import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * 執行期產生「自簽 X.509 憑證 + RSA 金鑰」，供局域網網頁下載的 HTTPS 伺服器使用。
 *
 * 為什麼需要 TLS：瀏覽器的 `crypto.subtle`（WebCrypto）**只在安全環境**（https / localhost）
 * 可用。走 `http://192.168.x.x` 會完全沒有 WebCrypto，就無法在瀏覽器端用配對碼派生金鑰、
 * 解密 AES-GCM 分塊。因此這裡用純 JDK 手工組 DER 產生自簽憑證（不引入 BouncyCastle）。
 *
 * 取捨：憑證是自簽的，瀏覽器會跳「不安全」警告，使用者需按「進階 → 繼續」；
 * 但連線仍是 TLS 加密，且真正保護檔案內容的是配對碼派生的 AES-256-GCM（應用層），
 * 所以就算憑證被中間人替換，沒有配對碼也解不開內容。
 */
object SelfSignedCertificate {

    private const val ALIAS = "spcrk-web"
    private const val KEYSTORE_PASSWORD = "spcrk-local"

    class Material(val sslContext: SSLContext, val certificate: X509Certificate)

    fun create(commonName: String): Material {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }
            .generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 60 * 60 * 1000)
        val notAfter = Date(now + 3650L * 24 * 60 * 60 * 1000)
        val serial = BigInteger(63, SecureRandom()).abs().add(BigInteger.ONE)

        val tbs = derSequence(
            derExplicit(0, derInteger(BigInteger.valueOf(2))), // v3
            derInteger(serial),
            SHA256_WITH_RSA,
            derName(commonName),
            derSequence(derUtcTime(notBefore), derUtcTime(notAfter)),
            derName(commonName),
            keyPair.public.encoded
        )

        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(keyPair.private)
            update(tbs)
            sign()
        }
        val certificateDer = derSequence(tbs, SHA256_WITH_RSA, derBitString(signature))
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certificateDer)) as X509Certificate
        certificate.verify(keyPair.public)

        val keyStore = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        keyStore.setKeyEntry(ALIAS, keyPair.private, KEYSTORE_PASSWORD.toCharArray(), arrayOf(certificate))

        val keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keyManagerFactory.init(keyStore, KEYSTORE_PASSWORD.toCharArray())
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(keyManagerFactory.keyManagers, null, SecureRandom())
        }
        return Material(sslContext, certificate)
    }

    // ---- 最小 DER 編碼器 ----

    private fun derLength(length: Int): ByteArray = when {
        length < 0x80 -> byteArrayOf(length.toByte())
        length <= 0xFF -> byteArrayOf(0x81.toByte(), length.toByte())
        length <= 0xFFFF -> byteArrayOf(0x82.toByte(), (length shr 8).toByte(), length.toByte())
        else -> byteArrayOf(
            0x83.toByte(),
            (length shr 16).toByte(),
            (length shr 8).toByte(),
            length.toByte()
        )
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray =
        byteArrayOf(tag.toByte()) + derLength(content.size) + content

    private fun derSequence(vararg parts: ByteArray): ByteArray =
        derTlv(0x30, parts.fold(ByteArray(0)) { acc, part -> acc + part })

    private fun derSet(vararg parts: ByteArray): ByteArray =
        derTlv(0x31, parts.fold(ByteArray(0)) { acc, part -> acc + part })

    private fun derExplicit(tag: Int, content: ByteArray): ByteArray =
        derTlv(0xA0 or tag, content)

    private fun derInteger(value: BigInteger): ByteArray = derTlv(0x02, value.toByteArray())

    private fun derOid(encoded: ByteArray): ByteArray = derTlv(0x06, encoded)

    private fun derPrintable(value: String): ByteArray =
        derTlv(0x13, value.toByteArray(Charsets.ISO_8859_1))

    private fun derUtcTime(date: Date): ByteArray {
        val format = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTlv(0x17, format.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun derBitString(bytes: ByteArray): ByteArray =
        derTlv(0x03, byteArrayOf(0x00) + bytes)

    /** Name ::= SEQUENCE { SET { SEQUENCE { OID 2.5.4.3, PrintableString CN } } } */
    private fun derName(commonName: String): ByteArray =
        derSequence(derSet(derSequence(derOid(CN_OID), derPrintable(commonName))))

    private val CN_OID = byteArrayOf(0x55, 0x04, 0x03)
    private val SHA256_RSA_OID = byteArrayOf(
        0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(),
        0x0D, 0x01, 0x01, 0x0B
    )
    private val SHA256_WITH_RSA = derSequence(derOid(SHA256_RSA_OID), byteArrayOf(0x05, 0x00))
}
