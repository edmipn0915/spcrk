package com.spcrk.app.ai.download

/** 單一模型下載的狀態。 */
data class ModelDownloadState(
    val modelId: String,
    val fileName: String,
    val displayName: String,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val bytesPerSecond: Long = 0L,
    val etaSeconds: Long = -1L,
    val status: DownloadStatus = DownloadStatus.DOWNLOADING
) {
    val fraction: Float
        get() = if (totalBytes > 0L) {
            (bytesDownloaded.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }

    val percent: Int get() = (fraction * 100f).toInt()
}

enum class DownloadStatus { DOWNLOADING, COMPLETED, CANCELLED, FAILED }

/**
 * 一次性事件。狀態（ModelDownloadState）適合 UI 持續顯示，
 * 但「完成／失敗／取消」需要觸發 snackbar 與清單刷新，用事件才不會重複觸發。
 */
sealed interface DownloadEvent {
    data class Finished(val modelId: String, val displayName: String) : DownloadEvent
    data class Failed(val modelId: String, val errorCode: String?) : DownloadEvent
    data class Cancelled(val modelId: String) : DownloadEvent
}
