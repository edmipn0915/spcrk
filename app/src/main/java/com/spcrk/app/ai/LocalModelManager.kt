package com.spcrk.app.ai

import com.spcrk.app.ai.api.DownloadProgress
import com.spcrk.app.ai.api.DownloadResult
import com.spcrk.app.ai.api.LocalModelInfo
import com.spcrk.app.ai.api.LocalModelService
import com.spcrk.app.ai.download.HuggingFaceTokenStore
import com.spcrk.app.ai.download.ModelMeta
import com.spcrk.app.ai.download.PartialDownload
import com.spcrk.app.ai.download.PartialFiles
import com.spcrk.app.ai.download.PartialMeta
import com.spcrk.app.ai.gguf.GgufHeader
import com.spcrk.app.ai.hf.HfAuth
import com.spcrk.app.security.FileNamePolicy
import com.spcrk.app.util.StorageCheck
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class LocalModelManager(
    private val context: Context,
    private val hfTokenStore: HuggingFaceTokenStore = HuggingFaceTokenStore(context)
) : LocalModelService {

    companion object {
        const val ERROR_INSUFFICIENT_STORAGE = "insufficient_storage"
        const val ERROR_HTTP = "http_error"
        const val ERROR_WRITE = "write_failed"
        const val ERROR_UNKNOWN = "unknown_error"
        const val ERROR_INCOMPLETE = "incomplete_download"
        private const val PROGRESS_INTERVAL_MS = 400L
        private const val BUFFER_SIZE = 64 * 1024
        private const val HTTP_PARTIAL_CONTENT = 206
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
    }

    val modelsDir: File get() = File(context.filesDir, "local_models")

    @Volatile
    override var lastError: String? = null
        private set

    private val activeCalls = ConcurrentHashMap<String, Call>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    init {
        if (!modelsDir.exists()) {
            modelsDir.mkdirs()
        }
    }

    override fun getDownloadedModels(): List<LocalModelInfo> {
        if (!modelsDir.exists()) return emptyList()

        return modelsDir.listFiles()?.mapNotNull { file ->
            if (!file.isFile || !file.name.endsWith(".gguf", ignoreCase = true)) {
                return@mapNotNull null
            }
            LocalModelResolver.resolve(
                fileName = file.name,
                filePath = file.absolutePath,
                sizeBytes = file.length(),
                lastModified = file.lastModified(),
                meta = getModelMeta(file.name),
                gguf = GgufHeader.read(file)
            )
        } ?: emptyList()
    }

    override fun getModelMeta(fileName: String): ModelMeta? {
        val safe = FileNamePolicy.sanitizeModelFileName(fileName) ?: return null
        val sidecar = ModelMeta.metaFile(modelsDir, safe)
        if (!sidecar.isFile) return null
        return runCatching { ModelMeta.fromJson(sidecar.readText()) }.getOrNull()
    }

    override fun saveModelMeta(meta: ModelMeta): Boolean {
        val safe = FileNamePolicy.sanitizeModelFileName(meta.fileName) ?: return false
        val target = FileNamePolicy.resolveInside(modelsDir, safe) ?: return false
        if (!target.isFile) return false
        return runCatching {
            ModelMeta.metaFile(modelsDir, safe).writeText(
                meta.copy(sizeBytes = target.length()).toJson()
            )
            true
        }.getOrDefault(false)
    }

    override suspend fun downloadModel(
        modelId: String,
        url: String,
        fileName: String,
        onProgress: (DownloadProgress) -> Unit
    ): DownloadResult = withContext(Dispatchers.IO) {
        lastError = null
        // 檔名來自 HF 檔案清單／呼叫端；一律先淨化並鎖定在 modelsDir 內（防路徑穿越）
        val safeName = FileNamePolicy.sanitizeModelFileName(fileName)
            ?: return@withContext DownloadResult(false, ERROR_WRITE)
        val targetFile = FileNamePolicy.resolveInside(modelsDir, safeName)
            ?: return@withContext DownloadResult(false, ERROR_WRITE)
        val partFile = PartialFiles.partFile(modelsDir, safeName)
        val metaFile = PartialFiles.metaFile(modelsDir, safeName)
        var call: Call? = null
        try {
            var existing = if (partFile.exists()) partFile.length() else 0L

            fun buildCall(resumeFrom: Long): Call {
                val builder = Request.Builder().url(url)
                if (resumeFrom > 0L) {
                    builder.header("Range", "bytes=$resumeFrom-")
                }
                authorizationHeader(url)?.let { builder.header("Authorization", it) }
                return client.newCall(builder.build())
            }

            var response = buildCall(existing).also {
                call = it
                activeCalls[modelId] = it
            }.execute()

            if (response.code == HTTP_RANGE_NOT_SATISFIABLE && existing > 0L) {
                // .part 已不下於遠端檔案大小（多半是舊殘檔），丟掉重來
                response.close()
                partFile.delete()
                existing = 0L
                response = buildCall(0L).also {
                    call = it
                    activeCalls[modelId] = it
                }.execute()
            }

            if (!response.isSuccessful) {
                lastError = ERROR_HTTP
                response.close()
                return@withContext DownloadResult(false, ERROR_HTTP)
            }

            val body = response.body
            if (body == null) {
                lastError = ERROR_HTTP
                response.close()
                return@withContext DownloadResult(false, ERROR_HTTP)
            }

            val resumed = response.code == HTTP_PARTIAL_CONTENT
            if (!resumed && existing > 0L) {
                // 伺服器忽略 Range 而回了完整檔案：只能從頭寫，否則會串接出損壞的檔案
                partFile.delete()
                existing = 0L
            }

            val totalBytes = if (resumed) {
                contentRangeTotal(response) ?: (existing + body.contentLength())
            } else {
                body.contentLength()
            }

            // 空間只需為「還沒下載的那一段」預留
            val remaining = if (totalBytes > 0L) totalBytes - existing else body.contentLength()
            if (remaining > 0L && !StorageCheck.hasRoomFor(modelsDir, remaining)) {
                lastError = ERROR_INSUFFICIENT_STORAGE
                body.close()
                return@withContext DownloadResult(false, ERROR_INSUFFICIENT_STORAGE)
            }

            writePartialMeta(metaFile, modelId, safeName, url, totalBytes)

            var bytesRead = existing
            var windowBytes = 0L
            var windowStart = System.currentTimeMillis()
            var speed = 0L
            val buffer = ByteArray(BUFFER_SIZE)
            var read: Int

            body.byteStream().use { input ->
                FileOutputStream(partFile, resumed).use { output ->
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        bytesRead += read
                        windowBytes += read
                        val now = System.currentTimeMillis()
                        val elapsed = now - windowStart
                        if (elapsed >= PROGRESS_INTERVAL_MS) {
                            speed = if (elapsed > 0L) windowBytes * 1000L / elapsed else 0L
                            windowBytes = 0L
                            windowStart = now
                            onProgress(progressOf(bytesRead, totalBytes, speed))
                        }
                    }
                }
            }

            if (totalBytes > 0L && bytesRead < totalBytes) {
                // 連線提早中斷：保留 .part 供續傳，不可 rename 成完成檔
                lastError = ERROR_INCOMPLETE
                return@withContext DownloadResult(false, ERROR_INCOMPLETE)
            }

            onProgress(progressOf(bytesRead, totalBytes, speed))

            if (targetFile.exists()) targetFile.delete()
            if (partFile.renameTo(targetFile)) {
                metaFile.delete()
                DownloadResult(true)
            } else {
                lastError = ERROR_WRITE
                DownloadResult(false, ERROR_WRITE)
            }
        } catch (e: Exception) {
            if (call?.isCanceled() == true) {
                // 使用者主動取消：保留 .part 與 sidecar，之後可續傳
                DownloadResult(false, cancelled = true)
            } else {
                lastError = ERROR_UNKNOWN
                DownloadResult(false, ERROR_UNKNOWN)
            }
        } finally {
            activeCalls.remove(modelId)
        }
    }

    override fun getPartialDownloads(): List<PartialDownload> {
        if (!modelsDir.exists()) return emptyList()
        return modelsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(PartialFiles.META_SUFFIX) }
            ?.mapNotNull { metaFile ->
                val meta = runCatching { PartialMeta.fromJson(metaFile.readText()) }.getOrNull()
                    ?: return@mapNotNull null
                val safeName = FileNamePolicy.sanitizeModelFileName(meta.fileName)
                    ?: return@mapNotNull null
                val partFile = PartialFiles.partFile(modelsDir, safeName)
                val length = if (partFile.exists()) partFile.length() else 0L
                if (length <= 0L) return@mapNotNull null
                PartialDownload(meta = meta, bytesDownloaded = length)
            }
            ?.sortedByDescending { it.bytesDownloaded }
            ?: emptyList()
    }

    override fun deletePartial(fileName: String): Boolean {
        val safe = FileNamePolicy.sanitizeModelFileName(fileName) ?: return false
        val partFile = PartialFiles.partFile(modelsDir, safe)
        PartialFiles.metaFile(modelsDir, safe).delete()
        return if (partFile.exists()) partFile.delete() else true
    }

    private fun writePartialMeta(
        metaFile: File,
        modelId: String,
        fileName: String,
        url: String,
        totalBytes: Long
    ) {
        runCatching {
            metaFile.writeText(PartialMeta(modelId, fileName, url, totalBytes).toJson())
        }
    }

    /** 解析 `Content-Range: bytes 1024-2047/2048` 的總大小，取不到時回 null。 */
    private fun contentRangeTotal(response: Response): Long? {
        val header = response.header("Content-Range") ?: return null
        return header.substringAfterLast('/', "").trim().toLongOrNull()?.takeIf { it > 0L }
    }

    /**
     * 只有目標 host 是 huggingface.co 才附上 token，判斷集中在 [HfAuth]。
     * 轉址到 CDN 時不會外洩：OkHttp 在跨網域轉址會自動剝除 Authorization 標頭。
     */
    private fun authorizationHeader(url: String): String? =
        HfAuth.authorizationHeader(url, hfTokenStore.token)

    override fun cancelDownload(modelId: String) {
        activeCalls.remove(modelId)?.cancel()
    }

    private fun progressOf(bytesRead: Long, contentLength: Long, speed: Long): DownloadProgress {
        val fraction = if (contentLength > 0L) (bytesRead.toDouble() / contentLength.toDouble()).toFloat() else 0f
        val eta = if (speed > 0L && contentLength > bytesRead) (contentLength - bytesRead) / speed else -1L
        return DownloadProgress(
            bytesDownloaded = bytesRead,
            totalBytes = contentLength,
            fraction = fraction.coerceIn(0f, 1f),
            bytesPerSecond = speed,
            etaSeconds = eta
        )
    }

    override fun importLocalFile(uri: Uri): Boolean {
        return try {
            val inputStream = context.contentResolver.openInputStream(uri) ?: return false
            // 只取 basename、強制 .gguf，並確認 canonical 路徑仍在 modelsDir 內（防路徑穿越）
            val rawName = getFileNameFromUri(uri) ?: "imported_model.gguf"
            val fileName = FileNamePolicy.sanitizeModelFileName(rawName) ?: return false
            val targetFile = FileNamePolicy.resolveInside(modelsDir, fileName) ?: return false

            val outputStream = FileOutputStream(targetFile)
            inputStream.copyTo(outputStream)
            outputStream.close()
            inputStream.close()

            true
        } catch (e: Exception) {
            false
        }
    }

    override fun importCustomSlot(uri: Uri): Boolean {
        val targetFile = FileNamePolicy.resolveInside(modelsDir, CustomModelSlot.FILE_NAME) ?: return false
        val stagingFile = FileNamePolicy.resolveInside(modelsDir, "${CustomModelSlot.FILE_NAME}.importing") ?: return false
        return try {
            val inputStream = context.contentResolver.openInputStream(uri) ?: return false
            stagingFile.delete()
            FileOutputStream(stagingFile).use { output ->
                inputStream.copyTo(output)
            }
            inputStream.close()
            if (targetFile.exists() && !targetFile.delete()) {
                stagingFile.delete()
                return false
            }
            val renamed = stagingFile.renameTo(targetFile)
            if (!renamed) stagingFile.delete()
            renamed
        } catch (e: Exception) {
            stagingFile.delete()
            false
        }
    }

    private fun getFileNameFromUri(uri: Uri): String? {
        var fileName: String? = null
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) {
                fileName = cursor.getString(nameIndex)
            }
        }
        if (fileName == null) {
            fileName = uri.lastPathSegment
        }
        return fileName
    }

    override fun deleteModel(fileName: String): Boolean {
        return try {
            val file = FileNamePolicy.resolveInside(modelsDir, fileName) ?: return false
            ModelMeta.metaFile(modelsDir, file.name).delete()
            if (file.exists()) {
                file.delete()
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    fun getModelPath(fileName: String): String {
        val safe = FileNamePolicy.sanitizeModelFileName(fileName) ?: return ""
        return FileNamePolicy.resolveInside(modelsDir, safe)?.absolutePath ?: ""
    }

    override fun isModelDownloaded(fileName: String): Boolean {
        val safe = FileNamePolicy.sanitizeModelFileName(fileName) ?: return false
        return FileNamePolicy.resolveInside(modelsDir, safe)?.isFile == true
    }
}
