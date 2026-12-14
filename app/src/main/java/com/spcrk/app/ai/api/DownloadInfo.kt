package com.spcrk.app.ai.api

data class DownloadProgress(
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val fraction: Float,
    val bytesPerSecond: Long,
    val etaSeconds: Long
)

data class DownloadResult(
    val success: Boolean,
    val errorCode: String? = null,
    val cancelled: Boolean = false
)
