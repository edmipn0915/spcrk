package com.spcrk.app.ai.api

import android.net.Uri
import com.spcrk.app.ai.download.ModelMeta
import com.spcrk.app.ai.download.PartialDownload

interface LocalModelService {
    val lastError: String?
    fun getDownloadedModels(): List<LocalModelInfo>
    suspend fun downloadModel(
        modelId: String,
        url: String,
        fileName: String,
        onProgress: (DownloadProgress) -> Unit
    ): DownloadResult
    fun cancelDownload(modelId: String)

    /** 尚未完成、可續傳的下載（來自磁碟上的 .part 與其 sidecar）。 */
    fun getPartialDownloads(): List<PartialDownload>

    /** 連同 .part 與 sidecar 一併刪除，放棄續傳。 */
    fun deletePartial(fileName: String): Boolean
    fun deleteModel(fileName: String): Boolean
    fun importLocalFile(uri: Uri): Boolean
    fun isModelDownloaded(fileName: String): Boolean

    /**
     * 已完成模型的中繼資訊（`<檔名>.meta.json`）。
     * 沒有 sidecar 時回 null，呼叫端必須能接受（例如使用者自己把 GGUF 丟進資料夾）。
     */
    fun getModelMeta(fileName: String): ModelMeta?

    /** 下載成功後寫入中繼資訊，讓清單能顯示原始標題與來源。 */
    fun saveModelMeta(meta: ModelMeta): Boolean

    /**
     * 將使用者挑選的 GGUF 匯入「專屬模型」預留位。
     * 與 importLocalFile 的差別是會強制改名為 CustomModelSlot.FILE_NAME，
     * 讓預留位能以固定身分被辨識與載入。
     */
    fun importCustomSlot(uri: Uri): Boolean
}
