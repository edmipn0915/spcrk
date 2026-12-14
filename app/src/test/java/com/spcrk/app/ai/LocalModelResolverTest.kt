package com.spcrk.app.ai

import com.spcrk.app.ai.download.ModelMeta
import com.spcrk.app.ai.gguf.GgufInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalModelResolverTest {

    private fun resolve(
        fileName: String = "model.gguf",
        sizeBytes: Long = 2L * 1024 * 1024,
        meta: ModelMeta? = null,
        gguf: GgufInfo? = null
    ) = LocalModelResolver.resolve(
        fileName = fileName,
        filePath = "/data/local_models/$fileName",
        sizeBytes = sizeBytes,
        lastModified = 42L,
        meta = meta,
        gguf = gguf
    )

    private fun meta(displayName: String, type: String = "llm") = ModelMeta(
        fileName = "model.gguf",
        modelId = "model",
        displayName = displayName,
        type = type,
        sourceUrl = "",
        repoId = "",
        sizeBytes = 0L,
        downloadedAt = 0L
    )

    @Test
    fun `prefers the sidecar display name over the gguf name`() {
        val info = resolve(
            meta = meta("Qwen 0.5B Instruct"),
            gguf = GgufInfo("internal-name", "qwen2", 0L, 0L, 3)
        )

        assertEquals("Qwen 0.5B Instruct", info.name)
        assertEquals("llm", info.type)
        assertEquals("model", info.id)
        assertEquals("ready", info.status)
    }

    @Test
    fun `falls back to the gguf general name`() {
        val info = resolve(gguf = GgufInfo("Qwen2.5 0.5B Instruct", "qwen2", 0L, 0L, 3))

        assertEquals("Qwen2.5 0.5B Instruct", info.name)
        assertEquals("llm", info.type)
    }

    @Test
    fun `falls back to the file name when nothing else is known`() {
        val info = resolve()

        assertEquals("model.gguf", info.name)
        assertEquals("llm", info.type)
    }

    @Test
    fun `marks bert family architectures as embedding`() {
        val info = resolve(gguf = GgufInfo("bge-small-zh", "bert", 0L, 0L, 3))

        assertEquals("embedding", info.type)
    }

    @Test
    fun `falls back to the architecture when the sidecar does not know the type`() {
        val info = resolve(
            meta = meta("bge-small-zh", type = ModelMeta.TYPE_UNKNOWN),
            gguf = GgufInfo("bge-small-zh", "bert", 0L, 0L, 3)
        )

        assertEquals("embedding", info.type)
    }

    @Test
    fun `keeps the custom slot identity no matter what`() {
        val info = resolve(fileName = CustomModelSlot.FILE_NAME)

        assertEquals(CustomModelSlot.ID, info.id)
        assertEquals(CustomModelSlot.DISPLAY_NAME, info.name)
        assertEquals(CustomModelSlot.TYPE, info.type)
        assertEquals(CustomModelSlot.STATUS_READY, info.status)
    }

    @Test
    fun `reports the real size in whole megabytes with a floor of one`() {
        assertEquals(2, resolve(sizeBytes = 2L * 1024 * 1024).sizeMB)
        assertEquals(1, resolve(sizeBytes = 100L).sizeMB)
        assertEquals(0, resolve(sizeBytes = 0L).sizeMB)
    }

    @Test
    fun `strips only the gguf extension so loadAndUse can rebuild the file name`() {
        val info = resolve(fileName = "Meta-Llama-3-8B-Instruct.Q4_K_M.gguf")

        assertEquals("Meta-Llama-3-8B-Instruct.Q4_K_M", info.id)
        assertEquals("Meta-Llama-3-8B-Instruct.Q4_K_M.gguf", info.id + ".gguf")
    }
}
