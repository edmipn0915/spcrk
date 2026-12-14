package com.spcrk.app.ai.download

import org.json.JSONObject
import java.io.File

/**
 * 未完成下載的續傳資訊。
 *
 * `.part` 檔本身只知道「已經下載多少 bytes」，不足以在 App 重啟後續傳：
 * 還需要原始 URL（才能重新發 Range 請求）與總大小（才能顯示進度）。
 * 因此在下載開始時額外寫一份 sidecar（`<檔名>.part.json`）。
 */
data class PartialMeta(
    val modelId: String,
    val fileName: String,
    val url: String,
    val totalBytes: Long
) {

    fun toJson(): String = JSONObject()
        .put(KEY_MODEL_ID, modelId)
        .put(KEY_FILE_NAME, fileName)
        .put(KEY_URL, url)
        .put(KEY_TOTAL_BYTES, totalBytes)
        .toString()

    companion object {
        private const val KEY_MODEL_ID = "modelId"
        private const val KEY_FILE_NAME = "fileName"
        private const val KEY_URL = "url"
        private const val KEY_TOTAL_BYTES = "totalBytes"

        fun fromJson(raw: String): PartialMeta? = try {
            val json = JSONObject(raw)
            PartialMeta(
                modelId = json.getString(KEY_MODEL_ID),
                fileName = json.getString(KEY_FILE_NAME),
                url = json.getString(KEY_URL),
                totalBytes = json.optLong(KEY_TOTAL_BYTES, -1L)
            )
        } catch (e: Exception) {
            null
        }
    }
}

/** 可續傳但尚未完成的檔案。 */
data class PartialDownload(
    val meta: PartialMeta,
    val bytesDownloaded: Long
) {
    val fraction: Float
        get() = if (meta.totalBytes > 0L) {
            (bytesDownloaded.toDouble() / meta.totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
}

/** `.part` / `.part.json` 的命名規則集中在這裡，避免各處自行拼字串。 */
object PartialFiles {
    const val PART_SUFFIX = ".part"
    const val META_SUFFIX = ".part.json"

    fun partFile(dir: File, fileName: String): File = File(dir, fileName + PART_SUFFIX)

    fun metaFile(dir: File, fileName: String): File = File(dir, fileName + META_SUFFIX)
}
