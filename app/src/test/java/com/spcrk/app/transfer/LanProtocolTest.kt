package com.spcrk.app.transfer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.crypto.AEADBadTagException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LanProtocolTest {

    private val code = "1234567890"
    private val key = LanProtocol.deriveKey(code)

    @Test
    fun `pairing code is generated with ten digits`() {
        repeat(20) {
            val generated = LanProtocol.generateCode()
            assertEquals(10, generated.length)
            assertEquals(LanProtocol.CODE_LENGTH, generated.length)
            assertTrue(generated.all { it.isDigit() })
        }
    }

    @Test
    fun `normalize accepts spaced or dashed codes`() {
        assertEquals("1234567890", LanProtocol.normalizeCode("1234567890"))
        assertEquals("1234567890", LanProtocol.normalizeCode(" 12345 67890 "))
        assertEquals("1234567890", LanProtocol.normalizeCode("12345-67890"))
        assertNull(LanProtocol.normalizeCode("123456789"))
        assertNull(LanProtocol.normalizeCode("12345678901"))
        assertNull(LanProtocol.normalizeCode("abcdefghij"))
    }

    @Test
    fun `key derivation is deterministic and code dependent`() {
        assertArrayEquals(key, LanProtocol.deriveKey("1234567890"))
        assertNotEquals(key.toList(), LanProtocol.deriveKey("1234567891").toList())
        assertEquals(32, key.size)
    }

    @Test
    fun `frames round trip with header and payload`() {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val raw = LanProtocol.sealFrame(key, LanProtocol.TYPE_HELLO, mapOf("name" to "a.txt", "size" to "5"), payload)
        val frame = LanProtocol.openFrame(key, raw)
        assertEquals(LanProtocol.TYPE_HELLO, frame.type)
        assertEquals("a.txt", frame.header["name"])
        assertEquals("5", frame.header["size"])
        assertArrayEquals(payload, frame.payload)
    }

    @Test
    fun `unicode file names survive the header`() {
        val raw = LanProtocol.sealFrame(key, LanProtocol.TYPE_HELLO, mapOf("name" to "報告 2026.docx"))
        assertEquals("報告 2026.docx", LanProtocol.openFrame(key, raw).header["name"])
    }

    @Test(expected = AEADBadTagException::class)
    fun `wrong pairing code cannot open the frame`() {
        val raw = LanProtocol.sealFrame(key, LanProtocol.TYPE_HELLO, mapOf("name" to "a"), ByteArray(0))
        LanProtocol.openFrame(LanProtocol.deriveKey("654321"), raw)
    }

    @Test(expected = AEADBadTagException::class)
    fun `tampered payload is rejected`() {
        val raw = LanProtocol.sealFrame(key, LanProtocol.TYPE_CHUNK, mapOf("index" to "0"), byteArrayOf(9, 9, 9))
        raw[raw.size - 1] = (raw[raw.size - 1].toInt() xor 0x01).toByte()
        LanProtocol.openFrame(key, raw)
    }

    @Test
    fun `bad magic version and length are rejected`() {
        val raw = LanProtocol.sealFrame(key, LanProtocol.TYPE_HELLO, mapOf("name" to "a"))
        assertThrows(LanProtocol.CorruptedFrameException::class.java) { LanProtocol.openFrame(key, raw.copyOfRange(0, 5)) }

        val badMagic = raw.copyOf()
        badMagic[0] = 'X'.code.toByte()
        assertThrows(LanProtocol.CorruptedFrameException::class.java) { LanProtocol.openFrame(key, badMagic) }

        val badVersion = raw.copyOf()
        badVersion[4] = 99
        assertThrows(LanProtocol.CorruptedFrameException::class.java) { LanProtocol.openFrame(key, badVersion) }

        val truncated = raw.copyOfRange(0, raw.size - 1)
        assertThrows(LanProtocol.CorruptedFrameException::class.java) { LanProtocol.openFrame(key, truncated) }
    }

    @Test
    fun `stream read and write round trip`() {
        val frames = listOf(
            LanProtocol.sealFrame(key, LanProtocol.TYPE_HELLO, mapOf("name" to "a.bin")),
            LanProtocol.sealFrame(key, LanProtocol.TYPE_CHUNK, mapOf("index" to "0"), ByteArray(1024) { 7 }),
            LanProtocol.sealFrame(key, LanProtocol.TYPE_DONE, mapOf("sha256" to "deadbeef"))
        )
        val sink = ByteArrayOutputStream()
        frames.forEach { LanProtocol.writeFrame(sink, it) }

        val source = ByteArrayInputStream(sink.toByteArray())
        val read = List(3) { LanProtocol.readFrame(source) }
        assertEquals(LanProtocol.TYPE_HELLO, LanProtocol.openFrame(key, read[0]).type)
        assertEquals(1024, LanProtocol.openFrame(key, read[1]).payload.size)
        assertEquals(LanProtocol.TYPE_DONE, LanProtocol.openFrame(key, read[2]).type)
    }

    @Test
    fun `truncated stream throws eof`() {
        val sink = ByteArrayOutputStream()
        LanProtocol.writeFrame(sink, LanProtocol.sealFrame(key, LanProtocol.TYPE_HELLO, emptyMap()))
        val truncated = sink.toByteArray().copyOfRange(0, 6)
        assertThrows(java.io.EOFException::class.java) {
            LanProtocol.readFrame(ByteArrayInputStream(truncated))
        }
    }

    @Test
    fun `chunk count math`() {
        assertEquals(0, LanProtocol.chunkCount(0))
        assertEquals(1, LanProtocol.chunkCount(1))
        assertEquals(1, LanProtocol.chunkCount((1 shl 20).toLong()))
        assertEquals(2, LanProtocol.chunkCount((1 shl 20).toLong() + 1))
        assertEquals(10, LanProtocol.chunkCount(10L * (1 shl 20)))
    }
}
