package com.spcrk.app.ai.engine

import java.io.File
import java.security.MessageDigest

/**
 * 引擎 `.so` 的完整性檢查。
 *
 * 背景（CWE-22 → CWE-94）：
 * 模型匯入的檔名穿越曾可寫入 `files/engine/<abi>/libllamajni.so`，
 * 而 [LlamaNative] 直接 `System.load()` 該檔案、`EngineInstaller` 只比對版本標記。
 *
 * 對策：安裝時把**解壓後**的 SHA-256 寫進 `<lib>.sha256`；載入前重新計算並比對。
 * 這不能取代「修掉檔案寫入原語」，但能讓引擎目錄即使被寫入也無法無聲替換。
 */
object EngineIntegrity {

    const val SUFFIX = ".sha256"

    private const val BUFFER = 64 * 1024
    private val HEX64 = Regex("^[a-f0-9]{64}$")

    fun sha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }.getOrNull()

    fun sidecarFor(lib: File): File = File(lib.parentFile, lib.name + SUFFIX)

    /** 安裝完成後記錄摘要；成功回 true。 */
    fun record(lib: File): Boolean {
        val hash = sha256(lib) ?: return false
        return runCatching {
            sidecarFor(lib).writeText(hash)
            true
        }.getOrDefault(false)
    }

    /** 載入前驗證：內容存在、摘要檔存在且格式正確、兩者相符。 */
    fun verify(lib: File): Boolean {
        if (!lib.isFile || lib.length() <= 0L) return false
        val sidecar = sidecarFor(lib)
        if (!sidecar.isFile) return false
        val expected = runCatching { sidecar.readText().trim() }.getOrNull() ?: return false
        if (!HEX64.matches(expected)) return false
        return sha256(lib) == expected
    }
}
