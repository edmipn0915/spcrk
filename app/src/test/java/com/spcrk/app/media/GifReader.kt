package com.spcrk.app.media

import java.io.ByteArrayOutputStream

/** 解碼後的 GIF（測試／模擬器用，獨立於 [GifEncoder]）。 */
data class DecodedGif(
    val width: Int,
    val height: Int,
    val loop: Boolean,
    val delaysCs: List<Int>,
    val frames: List<IntArray>
)

/**
 * 完整的 GIF89a 解析器＋LZW 解碼器（JVM 測試／操作模擬器用）。
 *
 * 會驗證：檔頭、全域色盤、GCE 延遲、Image Descriptor、**LZW 最小碼長 byte**、子區塊、
 * Trailer，並把每幀解回 ARGB 像素。用來在沒有模擬器的情況下確認編碼器輸出是「真的有效 GIF」。
 */
object GifReader {

    private const val MAX_FRAMES = 10_000

    fun decode(bytes: ByteArray): DecodedGif {
        var p = 0
        fun u8(): Int = bytes[p++].toInt() and 0xFF
        fun u16(): Int = u8() or (u8() shl 8)

        fun readSubBlocks(): ByteArray {
            val out = ByteArrayOutputStream()
            while (true) {
                val n = u8()
                if (n == 0) break
                require(p + n <= bytes.size) { "truncated sub-block" }
                out.write(bytes, p, n)
                p += n
            }
            return out.toByteArray()
        }

        fun skipSubBlocks() {
            while (true) {
                val n = u8()
                if (n == 0) break
                p += n
            }
        }

        require(bytes.size >= 13) { "GIF too small" }
        val magic = String(bytes, 0, 6, Charsets.US_ASCII)
        require(magic == "GIF89a" || magic == "GIF87a") { "bad GIF signature: $magic" }
        p = 6
        val width = u16()
        val height = u16()
        val packed = u8()
        p += 2 // background color index + pixel aspect ratio

        var palette = IntArray(0)
        if (packed and 0x80 != 0) {
            val count = 1 shl ((packed and 0x07) + 1)
            palette = IntArray(count) { rgb(u8(), u8(), u8()) }
        }

        val frames = ArrayList<IntArray>()
        val delays = ArrayList<Int>()
        var loop = false
        var pendingDelay = 0

        while (p < bytes.size) {
            when (val block = u8()) {
                0x21 -> { // extension
                    when (val label = u8()) {
                        0xF9 -> { // graphic control
                            val size = u8()
                            require(size == 4) { "bad GCE block size $size" }
                            u8() // packed fields (disposal/transparent flags)
                            pendingDelay = u16()
                            u8() // transparent color index
                            require(u8() == 0) { "GCE not terminated" }
                        }
                        0xFF -> { // application extension
                            val size = u8()
                            require(p + size <= bytes.size) { "truncated app id" }
                            val id = String(bytes, p, size, Charsets.US_ASCII)
                            p += size
                            val data = readSubBlocks()
                            if (id == "NETSCAPE2.0" && data.size >= 3) {
                                loop = true // loop count 0 = 無限循環
                            }
                        }
                        else -> skipSubBlocks()
                    }
                }
                0x2C -> { // image descriptor
                    require(frames.size < MAX_FRAMES) { "too many frames" }
                    p += 4 // left/top
                    val frameWidth = u16()
                    val frameHeight = u16()
                    val imagePacked = u8()
                    var framePalette = palette
                    if (imagePacked and 0x80 != 0) {
                        val count = 1 shl ((imagePacked and 0x07) + 1)
                        framePalette = IntArray(count) { rgb(u8(), u8(), u8()) }
                    }
                    require(frameWidth > 0 && frameHeight > 0) { "empty frame" }
                    require(framePalette.isNotEmpty()) { "missing color table" }

                    // GIF89a 規格：Image Descriptor 之後必須有 1 byte 的 LZW 最小碼長
                    val minCodeSize = u8()
                    require(minCodeSize in 2..8) { "bad LZW min code size $minCodeSize" }
                    val blocks = readSubBlocks()
                    val indices = decodeLzw(blocks, minCodeSize, frameWidth * frameHeight)
                    frames += IntArray(frameWidth * frameHeight) { i ->
                        framePalette.getOrElse(indices[i].toInt() and 0xFF) { 0xFF000000.toInt() }
                    }
                    delays += pendingDelay
                    pendingDelay = 0
                }
                0x3B -> break // trailer
                else -> error("unexpected GIF block 0x${block.toString(16)} at offset ${p - 1}")
            }
        }

        require(frames.isNotEmpty()) { "GIF has no frames" }
        return DecodedGif(width, height, loop, delays, frames)
    }

    private fun decodeLzw(block: ByteArray, minCodeSize: Int, expectedPixels: Int): ByteArray {
        val clear = 1 shl minCodeSize
        val eoi = clear + 1
        var codeSize = minCodeSize + 1
        val dict = ArrayList<IntArray>(4096)

        fun resetDict() {
            dict.clear()
            for (i in 0 until clear) dict.add(intArrayOf(i))
            dict.add(intArrayOf()) // clear 佔位
            dict.add(intArrayOf()) // eoi 佔位
            codeSize = minCodeSize + 1
        }
        resetDict()

        val output = ByteArray(expectedPixels)
        var outSize = 0
        var bitBuffer = 0L
        var bitCount = 0
        var position = 0
        var previous: IntArray? = null
        var guard = 0

        fun nextCode(): Int {
            while (bitCount < codeSize && position < block.size) {
                bitBuffer = bitBuffer or ((block[position++].toLong() and 0xFF) shl bitCount)
                bitCount += 8
            }
            val code = (bitBuffer and ((1L shl codeSize) - 1)).toInt()
            bitBuffer = bitBuffer ushr codeSize
            bitCount -= codeSize
            return code
        }

        while (true) {
            require(guard++ <= expectedPixels + 64) { "LZW decode did not terminate" }
            val code = nextCode()
            if (code == eoi) break
            if (code == clear) {
                resetDict()
                previous = null
                continue
            }
            val entry = when {
                code < dict.size && dict[code].isNotEmpty() -> dict[code]
                code == dict.size && previous != null -> previous + previous[0]
                else -> error("invalid LZW code $code (dict=${dict.size})")
            }
            for (value in entry) {
                if (outSize < output.size) output[outSize++] = value.toByte()
            }
            if (previous != null && dict.size < 4096) {
                dict.add(previous + entry[0])
                if (dict.size == (1 shl codeSize) && codeSize < 12) codeSize++
            }
            previous = entry
        }
        require(outSize == expectedPixels) { "LZW decoded $outSize pixels, expected $expectedPixels" }
        return output
    }

    private fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}
