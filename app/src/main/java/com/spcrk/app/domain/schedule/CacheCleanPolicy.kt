package com.spcrk.app.domain.schedule

import java.io.File

/**
 * 排程任務 `CLEAN_CACHE` 的快取清理白名單政策（純 Kotlin，可用暫存目錄單元測試）。
 *
 * 舊版會把整個 `cacheDir` 刪光，包含下載中的 `downloads/`、文字轉換、OCR 照片、
 * 保質期照片、MCP 暫存檔等其他功能正在使用的資料。這裡只允許刪除 **App 自己產生、
 * 可重建** 的暫存物（實際前綴已對照程式碼確認）：
 *
 *  - 目錄 `media_out/`（含子目錄）：`MediaConverter.outputDir` 的轉檔輸出（可重建）
 *  - 根目錄檔案前綴 `lan_out_`：`LanTransferService` 的區域網路傳輸暫存
 *  - 根目錄檔案前綴 `web_share_`：`WebTransferServer` 的網頁分享暫存
 *  - 根目錄檔案前綴 `compress_in_`：`MediaConverter` 的壓縮輸入暫存
 *
 * 其他一律不碰：`downloads/`、`convert/`、`convert_*`、`expiry_*`、`ocr_photo_*`、
 * `temp.*`、`media_out_*`（非目錄）等。
 */
object CacheCleanPolicy {

    const val MEDIA_OUT_DIR = "media_out"
    val OWNED_FILE_PREFIXES: List<String> = listOf("lan_out_", "web_share_", "compress_in_")

    data class CleanResult(
        val deletedFiles: Int,
        val freedBytes: Long
    )

    /**
     * 相對於 `cacheDir` 的路徑是否允許清除（只判斷檔案；目錄本身不可清除）。
     * 拒絕絕對路徑、空路徑與任何 `.` / `..` 片段，避免白名單被路徑穿越繞過。
     */
    fun isCleanable(relativePath: String): Boolean {
        val path = relativePath.replace('\\', '/')
        if (path.isEmpty() || path.startsWith("/")) return false
        val segments = path.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return false
        return if (segments.size == 1) {
            isOwnedFileName(segments[0])
        } else {
            segments[0] == MEDIA_OUT_DIR
        }
    }

    /** 列出 [cacheDir] 內符合白名單的檔案（不含目錄）；不會跟隨到不存在的路徑。 */
    fun collectCleanableFiles(cacheDir: File): List<File> {
        if (!cacheDir.isDirectory) return emptyList()
        val files = mutableListOf<File>()
        // 1) cacheDir 根目錄下以 App 專屬前綴命名的暫存檔（只限檔案，同前綴的目錄不碰）
        cacheDir.listFiles()
            ?.filter { it.isFile && isOwnedFileName(it.name) }
            ?.let { files += it }
        // 2) media_out/** 底下所有檔案（含子目錄）
        val mediaOut = File(cacheDir, MEDIA_OUT_DIR)
        if (mediaOut.isDirectory) {
            mediaOut.walkTopDown().filter { it.isFile }.forEach { file ->
                val relative = file.relativeTo(cacheDir).path.replace(File.separatorChar, '/')
                if (isCleanable(relative)) files += file
            }
        }
        return files
    }

    /** 刪除白名單內的檔案並回傳刪除數量與釋放的位元組數（以實際成功刪除者計）。 */
    fun clean(cacheDir: File): CleanResult {
        var deletedFiles = 0
        var freedBytes = 0L
        for (file in collectCleanableFiles(cacheDir)) {
            val size = runCatching { file.length() }.getOrDefault(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                deletedFiles += 1
                freedBytes += size
            }
        }
        if (deletedFiles > 0) pruneEmptyDirs(File(cacheDir, MEDIA_OUT_DIR))
        return CleanResult(deletedFiles = deletedFiles, freedBytes = freedBytes)
    }

    private fun isOwnedFileName(name: String): Boolean =
        OWNED_FILE_PREFIXES.any { prefix -> name.startsWith(prefix) && name.length > prefix.length }

    /** 只清掉 media_out 內部的空子目錄；media_out 本身保留（MediaConverter.outputDir 直接使用）。 */
    private fun pruneEmptyDirs(mediaOut: File) {
        if (!mediaOut.isDirectory) return
        mediaOut.walkBottomUp()
            .filter { it != mediaOut && it.isDirectory }
            .toList()
            .forEach { dir ->
                runCatching { if (dir.list()?.isEmpty() == true) dir.delete() }
            }
    }
}
