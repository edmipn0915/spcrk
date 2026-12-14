package com.spcrk.app.ai.download

import org.json.JSONObject
import java.io.File

/**
 * 已完成模型的中繼資訊。
 *
 * 下載成功時把「顯示名稱／型別／來源」寫成 sidecar（`<檔名>.meta.json`），
 * 之後列舉已下載模型就不必依賴硬編碼清單，也能保留 HuggingFace 上的原始標題。
 */
data class ModelMeta(
    val fileName: String,
    val modelId: String,
    val displayName: String,
    val type: String,
    val sourceUrl: String,
    val repoId: String,
    val sizeBytes: Long,
    val downloadedAt: Long
) {

    fun toJson(): String = JSONObject()
        .put(KEY_FILE_NAME, fileName)
        .put(KEY_MODEL_ID, modelId)
        .put(KEY_DISPLAY_NAME, displayName)
        .put(KEY_TYPE, type)
        .put(KEY_SOURCE_URL, sourceUrl)
        .put(KEY_REPO_ID, repoId)
        .put(KEY_SIZE_BYTES, sizeBytes)
        .put(KEY_DOWNLOADED_AT, downloadedAt)
        .toString()

    companion object {
        const val SUFFIX = ".meta.json"
        const val TYPE_LLM = "llm"
        const val TYPE_EMBEDDING = "embedding"

        /** 呼叫端不確定型別時用這個值，讓 LocalModelResolver 改由 GGUF 檔頭推斷。 */
        const val TYPE_UNKNOWN = ""

        private const val KEY_FILE_NAME = "fileName"
        private const val KEY_MODEL_ID = "modelId"
        private const val KEY_DISPLAY_NAME = "displayName"
        private const val KEY_TYPE = "type"
        private const val KEY_SOURCE_URL = "sourceUrl"
        private const val KEY_REPO_ID = "repoId"
        private const val KEY_SIZE_BYTES = "sizeBytes"
        private const val KEY_DOWNLOADED_AT = "downloadedAt"

        fun metaFile(dir: File, fileName: String): File = File(dir, fileName + SUFFIX)

        fun fromJson(raw: String): ModelMeta? = try {
            val json = JSONObject(raw)
            val fileName = json.optString(KEY_FILE_NAME, "")
            ModelMeta(
                fileName = fileName,
                modelId = json.optString(KEY_MODEL_ID, "").ifBlank {
                    fileName.substringBeforeLast('.')
                },
                displayName = json.optString(KEY_DISPLAY_NAME, ""),
                type = json.optString(KEY_TYPE, "").ifBlank { TYPE_UNKNOWN },
                sourceUrl = json.optString(KEY_SOURCE_URL, ""),
                repoId = json.optString(KEY_REPO_ID, ""),
                sizeBytes = json.optLong(KEY_SIZE_BYTES, 0L),
                downloadedAt = json.optLong(KEY_DOWNLOADED_AT, 0L)
            )
        } catch (e: Exception) {
            null
        }
    }
}
