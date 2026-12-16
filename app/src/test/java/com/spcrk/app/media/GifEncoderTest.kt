package com.spcrk.app.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GifEncoderTest {

    /**
     * 測試用的 LZW 解碼器（獨立於編碼器的實作）。
     *
     * 規則與 GIF 規格一致：讀完一個碼後加入字典，當 `dict.size == 1 shl codeSize`
     * 且 `codeSize < 12` 時，下一個碼改用更長的碼長（與編碼器的「先打包、後遞增」對稱）。
     */
    private fun decodeLzw(block: ByteArray, minCodeSize: Int, expectedPixels: Int): ByteArray {
        val data = ByteArray(block.size)
        var dataSize = 0
        var offset = 0
        while (offset < block.size) {
            val length = block[offset].toInt() and 0xFF
            offset++
            if (length == 0) break
            for (i in 0 until length) data[dataSize++] = block[offset + i]
            offset += length
        }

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
            while (bitCount < codeSize && position < dataSize) {
                bitBuffer = bitBuffer or ((data[position++].toLong() and 0xFF) shl bitCount)
                bitCount += 8
            }
            val code = (bitBuffer and ((1L shl codeSize) - 1)).toInt()
            bitBuffer = bitBuffer ushr codeSize
            bitCount -= codeSize
            return code
        }

        while (true) {
            if (guard++ > expectedPixels + 64) error("LZW decode did not terminate")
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

        assertEquals("decoded pixel count", expectedPixels, outSize)
        return output
    }

    private fun assertLzwRoundTrip(indices: ByteArray) {
        val encoded = GifLzw.encode(indices)
        assertArrayEquals(indices, decodeLzw(encoded, 8, indices.size))
    }

    @Test
    fun `palette is a reversible 3-3-2 mapping`() {
        for (index in 0 until GifPalette.SIZE) {
            assertEquals("palette round trip for index $index", index, GifPalette.indexOf(GifPalette.colorAt(index)))
        }
        assertEquals(0, GifPalette.indexOf(0xFF000000.toInt()))
        assertEquals(255, GifPalette.indexOf(0xFFFFFFFF.toInt()))
    }

    @Test
    fun `lzw round trips a small frame`() {
        assertLzwRoundTrip(ByteArray(64) { i -> (i * 7 % 256).toByte() })
    }

    @Test
    fun `lzw round trips a noisy frame that grows the dictionary`() {
        var seed = 98765L
        val indices = ByteArray(6000) {
            seed = (seed * 1103515245L + 12345L) and 0x7FFFFFFF
            ((seed ushr 9) and 0xFF).toByte()
        }
        assertLzwRoundTrip(indices)
    }

    @Test
    fun `lzw round trips a frame that forces dictionary resets`() {
        var seed = 424242L
        val indices = ByteArray(40_000) {
            seed = (seed * 1103515245L + 12345L) and 0x7FFFFFFF
            ((seed ushr 5) and 0xFF).toByte()
        }
        assertLzwRoundTrip(indices)
    }

    @Test
    fun `lzw round trips long runs`() {
        val indices = ByteArray(20_000) { i -> ((i / 37) % 256).toByte() }
        assertLzwRoundTrip(indices)
    }

    @Test
    fun `gif file has the expected structure`() {
        val encoder = GifEncoder(width = 2, height = 2, delayCentiseconds = 8)
        encoder.addFrame(intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), 0xFFFFFFFF.toInt()))
        val bytes = encoder.toByteArray()

        assertEquals("GIF89a", String(bytes.copyOfRange(0, 6), Charsets.US_ASCII))
        assertEquals(2, (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8))
        assertEquals(2, (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8))
        assertEquals(0xF7, bytes[10].toInt() and 0xFF)
        assertEquals(0x3B, bytes.last().toInt() and 0xFF)
        assertTrue(bytes.size > 6 + 7 + 256 * 3)
        assertTrue(String(bytes, Charsets.ISO_8859_1).contains("NETSCAPE2.0"))
    }

    @Test
    fun `frames produce different payloads`() {
        val a = GifEncoder(4, 4, 8)
        a.addFrame(IntArray(16) { 0xFF000000.toInt() })
        val b = GifEncoder(4, 4, 8)
        b.addFrame(IntArray(16) { 0xFFFFFFFF.toInt() })
        assertNotEquals(a.toByteArray().toList(), b.toByteArray().toList())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `wrong pixel count is rejected`() {
        GifEncoder(2, 2, 8).addFrame(IntArray(3))
    }

    @Test
    fun `loop extension can be disabled`() {
        val encoder = GifEncoder(1, 1, 8, loop = false)
        encoder.addFrame(IntArray(1) { 0xFF000000.toInt() })
        assertTrue(!String(encoder.toByteArray(), Charsets.ISO_8859_1).contains("NETSCAPE2.0"))
    }

    @Test
    fun `image descriptor is followed by the lzw minimum code size byte`() {
        val encoder = GifEncoder(2, 2, 8)
        encoder.addFrame(IntArray(4) { 0xFF00FF00.toInt() })
        val bytes = encoder.toByteArray()
        val gce = indexOf(bytes, byteArrayOf(0x21, 0xF9.toByte(), 0x04))
        assertTrue("GCE not found", gce >= 0)
        val descriptor = gce + 8 // 0x21 0xF9 0x04 + 4 payload + 0x00 terminator
        assertEquals(0x2C, bytes[descriptor].toInt() and 0xFF)
        // Image Descriptor 固定 10 bytes（2C + left/top/width/height + packed），
        // 之後緊接 1 byte 的 LZW 最小碼長；漏掉會讓 GIF 無效。
        assertEquals(8, bytes[descriptor + 10].toInt() and 0xFF)
    }

    @Test
    fun `rotated video geometry produces a portrait gif with swapped dimensions`() {
        // 1920x1080 且旋轉 90 度：縮放依未旋轉尺寸得到 480x270，GIF 最終為 270x480。
        val geometry = GifPlan.frameGeometry(1920, 1080, 90, 480)
        assertEquals(480, geometry.scaledWidth)
        assertEquals(270, geometry.scaledHeight)
        val encoder = GifEncoder(geometry.outputWidth, geometry.outputHeight, 20)
        encoder.addFrame(IntArray(geometry.outputWidth * geometry.outputHeight) { 0xFF112233.toInt() })
        val decoded = GifReader.decode(encoder.toByteArray())
        assertEquals(270, decoded.width)
        assertEquals(480, decoded.height)
        assertEquals(1, decoded.frames.size)
        assertEquals(270 * 480, decoded.frames[0].size)
    }

    @Test
    fun `rotation 180 geometry keeps the gif dimensions`() {
        val geometry = GifPlan.frameGeometry(1920, 1080, 180, 480)
        val encoder = GifEncoder(geometry.outputWidth, geometry.outputHeight, 20, loop = false)
        encoder.addFrame(IntArray(geometry.outputWidth * geometry.outputHeight) { 0xFF445566.toInt() })
        val decoded = GifReader.decode(encoder.toByteArray())
        assertEquals(480, decoded.width)
        assertEquals(270, decoded.height)
        assertEquals(false, decoded.loop)
    }

    private fun indexOf(bytes: ByteArray, pattern: ByteArray): Int {
        outer@ for (i in 0..bytes.size - pattern.size) {
            for (j in pattern.indices) {
                if (bytes[i + j] != pattern[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
