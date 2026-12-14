package com.spcrk.app.ai.gguf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class GgufHeaderTest {

    /** 依 GGUF 規格手寫位元組，避免測試依賴任何 gguf 工具或真實模型檔。 */
    private class Val(val type: Int, val payload: ByteArray)

    private fun le(size: Int, value: Long): ByteArray {
        val out = ByteArray(size)
        for (i in 0 until size) {
            out[i] = ((value shr (8 * i)) and 0xFF).toByte()
        }
        return out
    }

    private fun str(v: String): Val {
        val raw = v.toByteArray(Charsets.UTF_8)
        return Val(8, le(8, raw.size.toLong()) + raw)
    }

    private fun u8(v: Int) = Val(0, le(1, v.toLong()))
    private fun i8(v: Int) = Val(1, le(1, v.toLong()))
    private fun u16(v: Int) = Val(2, le(2, v.toLong()))
    private fun i16(v: Int) = Val(3, le(2, v.toLong()))
    private fun u32(v: Long) = Val(4, le(4, v))
    private fun i32(v: Long) = Val(5, le(4, v))
    private fun f32(v: Float) = Val(6, le(4, v.toRawBits().toLong()))
    private fun bool(v: Boolean) = Val(7, le(1, if (v) 1L else 0L))
    private fun u64(v: Long) = Val(10, le(8, v))
    private fun i64(v: Long) = Val(11, le(8, v))
    private fun f64(v: Double) = Val(12, le(8, v.toRawBits()))

    private fun arr(elemType: Int, vararg items: Val): Val {
        var payload = le(4, elemType.toLong()) + le(8, items.size.toLong())
        items.forEach { payload += it.payload }
        return Val(9, payload)
    }

    private fun gguf(
        vararg entries: Pair<String, Val>,
        version: Int = 3,
        tensorCount: Long = 0L
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        out.write(le(4, version.toLong()))
        out.write(le(8, tensorCount))
        out.write(le(8, entries.size.toLong()))
        entries.forEach { (key, value) ->
            out.write(str(key).payload)
            out.write(le(4, value.type.toLong()))
            out.write(value.payload)
        }
        return out.toByteArray()
    }

    @Test
    fun `reads general name and architecture`() {
        val info = GgufHeader.parse(
            gguf(
                "general.architecture" to str("qwen2"),
                "general.name" to str("Qwen2.5 0.5B Instruct")
            )
        )

        assertEquals("Qwen2.5 0.5B Instruct", info?.name)
        assertEquals("qwen2", info?.architecture)
        assertEquals(3, info?.version)
        assertEquals(2L, info?.metadataCount)
    }

    @Test
    fun `skips arrays and scalars without losing alignment`() {
        val info = GgufHeader.parse(
            gguf(
                "tokenizer.ggml.tokens" to arr(8, str("a"), str("b"), str("c")),
                "tokenizer.ggml.scores" to arr(6, f32(1f), f32(0f)),
                "general.alignment" to u32(32),
                "general.architecture" to str("llama"),
                "general.name" to str("Tiny Llama")
            )
        )

        assertEquals("Tiny Llama", info?.name)
        assertEquals("llama", info?.architecture)
    }

    @Test
    fun `walks every scalar width`() {
        val info = GgufHeader.parse(
            gguf(
                "a.u8" to u8(1),
                "a.i8" to i8(-1),
                "a.u16" to u16(2),
                "a.i16" to i16(-2),
                "a.u32" to u32(3),
                "a.i32" to i32(-3),
                "a.f32" to f32(1.5f),
                "a.bool" to bool(true),
                "a.u64" to u64(4),
                "a.i64" to i64(-4),
                "a.f64" to f64(0.5),
                "general.name" to str("Widths")
            )
        )

        assertEquals("Widths", info?.name)
    }

    @Test
    fun `rejects a buffer without the gguf magic`() {
        assertNull(GgufHeader.parse("NOPE".toByteArray()))
        assertNull(GgufHeader.parse(ByteArray(0)))
    }

    @Test
    fun `keeps what it already decoded when the buffer ends early`() {
        val full = gguf(
            "general.name" to str("Half"),
            "general.architecture" to str("llama")
        )
        val truncated = full.copyOf(full.size - 6)

        val info = GgufHeader.parse(truncated)

        assertEquals("Half", info?.name)
        assertNull(info?.architecture)
    }

    @Test
    fun `ignores a general name that is not a string`() {
        val info = GgufHeader.parse(
            gguf(
                "general.name" to u32(7),
                "general.architecture" to str("llama")
            )
        )

        assertNull(info?.name)
        assertEquals("llama", info?.architecture)
    }

    @Test
    fun `flags embedding architectures case insensitively`() {
        assertTrue(GgufHeader.isEmbeddingArchitecture("bert"))
        assertTrue(GgufHeader.isEmbeddingArchitecture("BERT"))
        assertFalse(GgufHeader.isEmbeddingArchitecture("qwen2"))
        assertFalse(GgufHeader.isEmbeddingArchitecture(null))
    }
}
