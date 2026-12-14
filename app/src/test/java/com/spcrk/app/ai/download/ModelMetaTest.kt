package com.spcrk.app.ai.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ModelMetaTest {

    private val meta = ModelMeta(
        fileName = "qwen.gguf",
        modelId = "qwen",
        displayName = "Qwen 0.5B Instruct",
        type = "llm",
        sourceUrl = "https://huggingface.co/acme/repo/resolve/main/qwen.gguf",
        repoId = "acme/repo",
        sizeBytes = 491400032L,
        downloadedAt = 1700000000000L
    )

    @Test
    fun `round trips through json`() {
        assertEquals(meta, ModelMeta.fromJson(meta.toJson()))
    }

    @Test
    fun `returns null for malformed json`() {
        assertNull(ModelMeta.fromJson("{"))
        assertNull(ModelMeta.fromJson(""))
    }

    @Test
    fun `defaults missing optional fields`() {
        val parsed = ModelMeta.fromJson("""{"fileName":"m.gguf"}""")

        assertEquals("m.gguf", parsed?.fileName)
        assertEquals("m", parsed?.modelId)
        assertEquals("", parsed?.displayName)
        assertEquals(ModelMeta.TYPE_UNKNOWN, parsed?.type)
        assertEquals(0L, parsed?.sizeBytes)
    }

    @Test
    fun `builds the sidecar path next to the model file`() {
        assertEquals("m.gguf.meta.json", ModelMeta.metaFile(File("x"), "m.gguf").name)
    }
}
