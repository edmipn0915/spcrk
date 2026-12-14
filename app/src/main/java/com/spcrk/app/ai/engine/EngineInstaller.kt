package com.spcrk.app.ai.engine

import android.content.Context
import android.util.Log
import com.spcrk.app.util.DeviceCapability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

class EngineInstaller(private val context: Context) {

    companion object {
        private const val TAG = "EngineInstaller"
        private const val ASSET_ROOT = "engine"
        private const val LIB_NAME = "libllamajni.so"
        private const val VERSION = 1
        private const val VERSION_MARKER = "engine_version"
    }

    val abi: String? get() = DeviceCapability.engineAbi()

    fun targetDir(): File? {
        val abi = abi ?: return null
        return File(context.filesDir, "$ASSET_ROOT/$abi")
    }

    fun libFile(): File? = targetDir()?.let { File(it, LIB_NAME) }

    fun isInstalled(): Boolean {
        val dir = targetDir() ?: return false
        val lib = File(dir, LIB_NAME)
        if (!lib.isFile || lib.length() <= 0L) return false
        // 內容摘要必須與安裝時記錄的一致：引擎目錄被替換時直接視為未安裝（會重新解壓）
        if (!EngineIntegrity.verify(lib)) return false
        val marker = File(dir, VERSION_MARKER)
        if (!marker.isFile) return false
        val parts = marker.readText().trim().split(":")
        val version = parts.getOrNull(0)?.toIntOrNull()
        val stampedAssetLength = parts.getOrNull(1)?.toLongOrNull()
        val currentAssetLength = currentAssetLength()
        return version == VERSION &&
            stampedAssetLength != null &&
            stampedAssetLength == currentAssetLength
    }

    private fun currentAssetLength(): Long {
        val abi = abi ?: return -1L
        return assetSize("$ASSET_ROOT/$abi/$LIB_NAME.xz")
    }

    suspend fun install(onProgress: (Float) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val abi = abi ?: return@withContext false
        val dir = File(context.filesDir, "$ASSET_ROOT/$abi")
        val tmp = File(dir, "$LIB_NAME.tmp")
        try {
            dir.mkdirs()
            val assetPath = "$ASSET_ROOT/$abi/$LIB_NAME.xz"
            val total = assetSize(assetPath)
            val counting = CountingInputStream(BufferedInputStream(context.assets.open(assetPath)))
            counting.use { raw ->
                XZInputStream(raw).use { xz ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var n: Int
                        while (xz.read(buf).also { n = it } > 0) {
                            out.write(buf, 0, n)
                            if (total > 0L) {
                                onProgress((counting.count.toDouble() / total).toFloat().coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
            if (!tmp.isFile || tmp.length() <= 0L) {
                tmp.delete()
                return@withContext false
            }
            val lib = File(dir, LIB_NAME)
            if (lib.exists()) lib.delete()
            if (!tmp.renameTo(lib)) {
                tmp.delete()
                return@withContext false
            }
            if (!EngineIntegrity.record(lib)) {
                Log.w(TAG, "engine digest record failed")
                return@withContext false
            }
            File(dir, VERSION_MARKER).writeText("$VERSION:$total")
            Log.i(TAG, "engine installed: ${lib.absolutePath} (${lib.length()} bytes)")
            onProgress(1f)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "engine install failed: ${t.message}")
            if (tmp.exists()) tmp.delete()
            false
        }
    }

    private fun assetSize(path: String): Long = try {
        context.assets.openFd(path).use { it.length }
    } catch (t: Throwable) {
        -1L
    }

    private class CountingInputStream(private val delegate: InputStream) : InputStream() {
        var count: Long = 0L
            private set

        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0) count++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = delegate.read(b, off, len)
            if (n > 0) count += n
            return n
        }

        override fun close() = delegate.close()
    }
}
