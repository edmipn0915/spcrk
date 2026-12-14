package com.spcrk.app.ai

import com.spcrk.app.ai.api.LocalModelInfo
import com.spcrk.app.ai.download.ModelMeta
import com.spcrk.app.ai.gguf.GgufHeader
import com.spcrk.app.ai.gguf.GgufInfo

/**
 * 把磁碟上的事實（檔名、大小、sidecar、GGUF 檔頭）組成 UI 要的 [LocalModelInfo]。
 *
 * 抽成純函式的理由：這些判斷只會越來越多，而帶 Context 的 LocalModelManager
 * 在單元測試裡不好用（專案沒有 Robolectric）。規則集中在這裡就能直接測。
 */
object LocalModelResolver {

    private const val MB = 1024L * 1024L
    private const val STATUS_READY = "ready"

    fun resolve(
        fileName: String,
        filePath: String,
        sizeBytes: Long,
        lastModified: Long,
        meta: ModelMeta?,
        gguf: GgufInfo?
    ): LocalModelInfo {
        if (fileName == CustomModelSlot.FILE_NAME) {
            return LocalModelInfo(
                id = CustomModelSlot.ID,
                name = CustomModelSlot.DISPLAY_NAME,
                type = CustomModelSlot.TYPE,
                sizeMB = sizeMB(sizeBytes),
                filePath = filePath,
                status = CustomModelSlot.STATUS_READY,
                createdAt = lastModified
            )
        }

        val name = meta?.displayName?.takeIf { it.isNotBlank() }
            ?: gguf?.name?.takeIf { it.isNotBlank() }
            ?: fileName

        val type = meta?.type?.takeIf { it.isNotBlank() }
            ?: if (GgufHeader.isEmbeddingArchitecture(gguf?.architecture)) {
                ModelMeta.TYPE_EMBEDDING
            } else {
                ModelMeta.TYPE_LLM
            }

        return LocalModelInfo(
            // id 必須是「去掉 .gguf 的檔名」：loadAndUse() 用 "id + .gguf" 還原實際檔名。
            id = fileName.substringBeforeLast('.'),
            name = name,
            type = type,
            sizeMB = sizeMB(sizeBytes),
            filePath = filePath,
            status = STATUS_READY,
            createdAt = lastModified
        )
    }

    private fun sizeMB(bytes: Long): Int =
        if (bytes <= 0L) 0 else maxOf(1, (bytes / MB).toInt())
}
