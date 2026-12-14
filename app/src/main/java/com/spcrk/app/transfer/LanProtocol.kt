package com.spcrk.app.transfer

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.spcrk.app.crypto.CryptoBox
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 局域網傳輸協定（純 Kotlin，可單元測試）。
 *
 * 設計原則：
 *  - **配對碼對稱**：兩端輸入同一組 10 位數字，各自用 PBKDF2-HMAC-SHA256 派生同一把
 *    AES-256 金鑰；金鑰不經過網路。
 *  - 每個 frame 各自 AES-256-GCM 加密（隨機 IV），所以「碼不對」時第一個 frame 就解不開，
 *    不會傳出任何檔案內容。
 *  - frame 格式：`"SPTX" | 版本(1) | 類型(1) | 密封長度(4 BE) | 密封內容`
 *    密封內容 = `header JSON | 0x00 | payload`（header 帶檔案名稱、大小、SHA-256 等）。
 *
 * 已知限制：10 位碼有 100 億種組合，離線暴力破解的成本遠高於 6 位；但仍建議
 * 一次性使用、5 分鐘逾時、失敗即斷線。實作端必須遵守這些限制。
 */
object LanProtocol {

    val MAGIC: ByteArray = byteArrayOf('S'.code.toByte(), 'P'.code.toByte(), 'T'.code.toByte(), 'X'.code.toByte())
    const val VERSION: Byte = 1

    const val TYPE_HELLO: Byte = 1
    const val TYPE_CHUNK: Byte = 2
    const val TYPE_DONE: Byte = 3
    const val TYPE_ACK: Byte = 4
    const val TYPE_ERROR: Byte = 5
    /** 連線測試：不帶檔案，只確認 IP／連接埠／配對碼是否正確。 */
    const val TYPE_PING: Byte = 6
    const val TYPE_PONG: Byte = 7

    const val DEFAULT_PORT = 45900
    const val CHUNK_SIZE = 1 shl 20
    const val MAX_FRAME_SIZE = 9 shl 20

    /** 配對碼長度（純數字）。10 位 = 100 億種組合。 */
    const val CODE_LENGTH = 10

    private const val PREFIX_SIZE = 10
    private const val HEADER_SEPARATOR: Byte = 0
    private const val SESSION_SALT = "spcrk-lan-v1"
    private const val KDF_ITERATIONS = 120_000

    class CorruptedFrameException(message: String) : Exception(message)

    data class Frame(
        val type: Byte,
        val header: Map<String, String>,
        val payload: ByteArray
    )

    private val gson = Gson()
    private val headerType = object : TypeToken<Map<String, String>>() {}.type

    fun generateCode(random: SecureRandom = SecureRandom()): String =
        (0 until CODE_LENGTH).joinToString("") { random.nextInt(10).toString() }

    /** 允許 `12345 67890`、`12345-67890` 這類輸入；只留數字，長度必須為 [CODE_LENGTH]。 */
    fun normalizeCode(raw: String): String? {
        val digits = raw.filter { it.isDigit() }
        return digits.takeIf { it.length == CODE_LENGTH }
    }

    fun deriveKey(code: String): ByteArray {
        val spec = PBEKeySpec(
            code.toCharArray(),
            SESSION_SALT.toByteArray(Charsets.UTF_8),
            KDF_ITERATIONS,
            CryptoBox.KEY_SIZE_BYTES * 8
        )
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun sealFrame(
        key: ByteArray,
        type: Byte,
        header: Map<String, String>,
        payload: ByteArray = ByteArray(0)
    ): ByteArray {
        val headerBytes = gson.toJson(header).toByteArray(Charsets.UTF_8)
        val body = ByteArray(headerBytes.size + 1 + payload.size)
        System.arraycopy(headerBytes, 0, body, 0, headerBytes.size)
        body[headerBytes.size] = HEADER_SEPARATOR
        System.arraycopy(payload, 0, body, headerBytes.size + 1, payload.size)

        val sealed = CryptoBox.encrypt(key, body)
        val frame = ByteArray(PREFIX_SIZE + sealed.size)
        System.arraycopy(MAGIC, 0, frame, 0, MAGIC.size)
        frame[4] = VERSION
        frame[5] = type
        writeInt(frame, 6, sealed.size)
        System.arraycopy(sealed, 0, frame, PREFIX_SIZE, sealed.size)
        return frame
    }

    fun openFrame(key: ByteArray, raw: ByteArray): Frame {
        if (raw.size < PREFIX_SIZE) throw CorruptedFrameException("frame too short")
        for (index in MAGIC.indices) {
            if (raw[index] != MAGIC[index]) throw CorruptedFrameException("bad magic")
        }
        if (raw[4] != VERSION) throw CorruptedFrameException("unsupported version ${raw[4]}")
        val type = raw[5]
        val length = readInt(raw, 6)
        if (length <= 0 || length > MAX_FRAME_SIZE || raw.size != PREFIX_SIZE + length) {
            throw CorruptedFrameException("bad frame length $length")
        }
        val body = CryptoBox.decrypt(key, raw.copyOfRange(PREFIX_SIZE, raw.size))
        val separator = body.indexOf(HEADER_SEPARATOR)
        if (separator < 0) throw CorruptedFrameException("missing header separator")
        val headerJson = String(body, 0, separator, Charsets.UTF_8)
        val header: Map<String, String> = gson.fromJson(headerJson, headerType) ?: emptyMap()
        return Frame(type, header, body.copyOfRange(separator + 1, body.size))
    }

    /** 串流讀取一個 frame（先讀 10 bytes 前綴得知長度）。 */
    fun readFrame(stream: InputStream): ByteArray {
        val prefix = ByteArray(PREFIX_SIZE)
        readFully(stream, prefix)
        val length = readInt(prefix, 6)
        if (length <= 0 || length > MAX_FRAME_SIZE) throw CorruptedFrameException("bad frame length $length")
        val rest = ByteArray(length)
        readFully(stream, rest)
        val frame = ByteArray(PREFIX_SIZE + length)
        System.arraycopy(prefix, 0, frame, 0, PREFIX_SIZE)
        System.arraycopy(rest, 0, frame, PREFIX_SIZE, length)
        return frame
    }

    fun writeFrame(stream: OutputStream, frame: ByteArray) {
        stream.write(frame)
        stream.flush()
    }

    fun chunkCount(totalBytes: Long, chunkSize: Int = CHUNK_SIZE): Int {
        if (totalBytes <= 0L) return 0
        return ((totalBytes + chunkSize - 1) / chunkSize).toInt()
    }

    private fun readFully(stream: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = stream.read(buffer, offset, buffer.size - offset)
            if (read < 0) throw EOFException("stream ended early")
            offset += read
        }
    }

    private fun writeInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    private fun readInt(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xFF) shl 24) or
            ((source[offset + 1].toInt() and 0xFF) shl 16) or
            ((source[offset + 2].toInt() and 0xFF) shl 8) or
            (source[offset + 3].toInt() and 0xFF)
}
