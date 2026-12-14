package com.spcrk.app.media

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * 固定 3-3-2 色盤（8 級紅 × 8 級綠 × 4 級藍 = 256 色）。
 *
 * 不做量化/抖動，換取「零依賴、可預測、速度穩定」；對漫畫/動畫類 GIF 足夠，
 * 對照片會有輕微色階。
 */
object GifPalette {

    const val SIZE = 256

    fun indexOf(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return ((r shr 5) shl 5) or ((g shr 5) shl 2) or (b shr 6)
    }

    fun colorAt(index: Int): Int {
        val r = ((index shr 5) and 0x07) * 255 / 7
        val g = ((index shr 2) and 0x07) * 255 / 7
        val b = (index and 0x03) * 255 / 3
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/**
 * 最小 GIF89a 編碼器（純 Kotlin，可單元測試）。
 *
 * 用法：
 * ```
 * val encoder = GifEncoder(width, height, delayCentiseconds = 8)
 * frames.forEach { encoder.addFrame(argbPixels) }
 * encoder.writeTo(outputStream)
 * ```
 *
 * 檔案結構：Header → LSD + 全域色盤 → Netscape 循環擴充 → 每幀 (GCE + 影像描述 + LZW) → Trailer。
 */
class GifEncoder(
    private val width: Int,
    private val height: Int,
    delayCentiseconds: Int = 8,
    private val loop: Boolean = true
) {

    init {
        require(width in 1..0xFFFF) { "invalid gif width $width" }
        require(height in 1..0xFFFF) { "invalid gif height $height" }
    }

    private val delay = delayCentiseconds.coerceIn(2, 0xFFFF)
    private val out = ByteArrayOutputStream()
    private var headerWritten = false
    private var frames = 0

    fun addFrame(pixels: IntArray) {
        require(pixels.size == width * height) {
            "frame must contain ${width * height} pixels, got ${pixels.size}"
        }
        if (!headerWritten) writeHeader()
        val indices = ByteArray(pixels.size) { i -> GifPalette.indexOf(pixels[i]).toByte() }
        writeGraphicControl()
        writeImageDescriptor()
        // GIF89a 規定：Image Descriptor 之後、LZW 子區塊之前要有一個「LZW 最小碼長」byte。
        // 先前漏了這個 0x08，所有輸出的 GIF 都是無效檔（一般解碼器會報 Bad code size）。
        out.write(8)
        out.write(GifLzw.encode(indices))
        frames++
    }

    fun writeTo(stream: OutputStream) {
        if (!headerWritten) writeHeader()
        out.write(0x3B) // Trailer
        stream.write(out.toByteArray())
        stream.flush()
    }

    fun toByteArray(): ByteArray {
        val sink = ByteArrayOutputStream()
        writeTo(sink)
        return sink.toByteArray()
    }

    private fun writeHeader() {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(width)
        writeShort(height)
        out.write(0xF7) // GCT 存在、8-bit 色解析度、256 色
        out.write(0x00) // 背景色索引
        out.write(0x00) // 像素長寬比
        for (index in 0 until GifPalette.SIZE) {
            val color = GifPalette.colorAt(index)
            out.write((color shr 16) and 0xFF)
            out.write((color shr 8) and 0xFF)
            out.write(color and 0xFF)
        }
        if (loop) {
            out.write(0x21); out.write(0xFF); out.write(0x0B)
            out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
            out.write(0x03); out.write(0x01)
            writeShort(0) // 0 = 無限循環
            out.write(0x00)
        }
        headerWritten = true
    }

    private fun writeGraphicControl() {
        out.write(0x21); out.write(0xF9); out.write(0x04)
        out.write(0x04) // disposal = 1（保留畫面），無透明色
        writeShort(delay)
        out.write(0x00) // 透明色索引
        out.write(0x00) // 區塊結束
    }

    private fun writeImageDescriptor() {
        out.write(0x2C)
        writeShort(0); writeShort(0)
        writeShort(width); writeShort(height)
        out.write(0x00) // 無區域色盤、非交錯
    }

    private fun writeShort(value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
    }

    /** 供測試/除錯：目前累積的位元組（不含 Trailer）。 */
    internal fun payload(): ByteArray = out.toByteArray()

    internal fun frameCount(): Int = frames
}

/**
 * GIF 的 LZW 編碼（可變長度碼，LSB-first，255 bytes 一個子區塊）。
 *
 * 演算法與 GIF 規格一致：clear code = `1 shl minCodeSize`、EOI = clear+1，
 * 字典滿 4096 時重新送 clear code。
 */
internal object GifLzw {

    fun encode(indices: ByteArray, minCodeSize: Int = 8): ByteArray {
        require(indices.isNotEmpty()) { "cannot encode an empty frame" }

        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1
        var codeSize = minCodeSize + 1
        var nextCode = eoiCode + 1
        val dictionary = HashMap<Int, Int>()
        val body = ByteArrayOutputStream()

        var bitBuffer = 0L
        var bitCount = 0

        fun emit(code: Int) {
            bitBuffer = bitBuffer or ((code.toLong() and ((1L shl codeSize) - 1)) shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                body.write((bitBuffer and 0xFF).toInt())
                bitBuffer = bitBuffer ushr 8
                bitCount -= 8
            }
            // GIF LZW 的碼長遞增是「先打包、後遞增」：本次仍用舊碼長，
            // 下一個碼才用新碼長（解碼器在讀到下一個碼前同步遞增）。
            if (nextCode > (1 shl codeSize) - 1 && codeSize < 12) codeSize++
        }

        emit(clearCode)
        var current = indices[0].toInt() and 0xFF

        for (i in 1 until indices.size) {
            val next = indices[i].toInt() and 0xFF
            val key = (current shl 8) or next
            val existing = dictionary[key]
            if (existing != null) {
                current = existing
                continue
            }

            emit(current)
            if (nextCode < 4096) {
                dictionary[key] = nextCode
                nextCode++
            } else {
                emit(clearCode)
                dictionary.clear()
                nextCode = eoiCode + 1
                codeSize = minCodeSize + 1
            }
            current = next
        }

        emit(current)
        emit(eoiCode)
        if (bitCount > 0) body.write((bitBuffer and 0xFF).toInt())

        val raw = body.toByteArray()
        val block = ByteArrayOutputStream()
        var offset = 0
        while (offset < raw.size) {
            val length = minOf(255, raw.size - offset)
            block.write(length)
            block.write(raw, offset, length)
            offset += length
        }
        block.write(0x00) // 子區塊結束
        return block.toByteArray()
    }
}
