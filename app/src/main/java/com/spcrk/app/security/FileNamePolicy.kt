package com.spcrk.app.security

import java.io.File

/**
 * 檔名與路徑政策。
 *
 * 背景：模型匯入時舊版直接把 `ContentResolver` 回報的 `DISPLAY_NAME`
 * 當成檔名（`File(modelsDir, fileName)`），惡意 DocumentsProvider 可回報
 * `../engine/arm64-v8a/libllamajni.so` 造成路徑穿越 → 覆寫引擎 → 原生執行（CWE-22）。
 *
 * 兩層防護：
 *  1. [sanitizeModelFileName]：只保留 basename，且必須是 `.gguf`；
 *  2. [resolveInside]：寫入前用 canonical path 確認目標真的在模型目錄內（防符號連結）。
 *
 * 純 JVM、無 Android 依賴 → 可直接單元測試。
 */
object FileNamePolicy {

    private const val MAX_LENGTH = 120

    /** C0/C1 控制字元：正常檔名不該出現，出現即視為惡意。 */
    private val CONTROL_CHARS = Regex("[\\u0000-\\u001F\\u007F]")

    /**
     * 把任意的顯示名稱收斂成安全的模型檔名；不可用時回 null。
     */
    fun sanitizeModelFileName(raw: String?): String? {
        val input = raw?.trim().orEmpty()
        if (input.isEmpty()) return null
        if (CONTROL_CHARS.containsMatchIn(input)) return null

        // 同時處理 Windows 與 POSIX 風格的分隔符，只留最後一段
        val baseName = input.replace('\\', '/').substringAfterLast('/').trim()
        if (baseName.isEmpty() || baseName == "." || baseName == "..") return null
        if (baseName.contains('/') || baseName.contains('\\')) return null
        if (!baseName.lowercase().endsWith(".gguf")) return null
        if (baseName.length > MAX_LENGTH) return null
        return baseName
    }

    /**
     * 解析 [baseDir] 內的子路徑；越界（含 `..`、絕對路徑、符號連結逃逸）回 null。
     */
    fun resolveInside(baseDir: File, fileName: String): File? {
        if (fileName.isEmpty()) return null
        val base = runCatching { baseDir.canonicalFile }.getOrNull() ?: return null
        val target = runCatching { File(base, fileName).canonicalFile }.getOrNull() ?: return null
        // 符號連結一律拒絕：Windows 的 canonicalFile 不一定解析最終連結，Android 上則可直接跳脫
        if (runCatching { java.nio.file.Files.isSymbolicLink(File(base, fileName).toPath()) }.getOrDefault(false)) {
            return null
        }
        val basePath = base.path
        val targetPath = target.path
        if (targetPath == basePath) return null
        val prefix = if (basePath.endsWith(File.separator)) basePath else basePath + File.separator
        return if (targetPath.startsWith(prefix)) target else null
    }
}
