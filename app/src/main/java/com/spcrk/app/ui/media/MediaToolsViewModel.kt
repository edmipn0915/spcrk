package com.spcrk.app.ui.media

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.spcrk.app.media.MediaConverter
import com.spcrk.app.media.MediaExporter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MediaToolsUiState(
    val busy: Boolean = false,
    val progress: Float = 0f,
    val message: String? = null,
    val error: String? = null,
    val outputPath: String? = null,
    val outputMime: String = "",
    // 進階選項
    val imageMaxDimension: Int = 1600,
    val imageQuality: Int = 80,
    val gifWidth: Int = 480,
    val gifFps: Int = 5,
    val gifMaxSeconds: Int = 15,
    val gifLoop: Boolean = true,
    val imageFormat: String = "jpg",
    val savedMessage: String? = null,
    val saving: Boolean = false
)

class MediaToolsViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("media_tools_prefs", android.content.Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(
        MediaToolsUiState(
            imageMaxDimension = prefs.getInt("image_max_dim", 1600),
            imageQuality = prefs.getInt("image_quality", 80),
            gifWidth = prefs.getInt("gif_width", 480),
            gifFps = prefs.getInt("gif_fps", 5),
            gifMaxSeconds = prefs.getInt("gif_seconds", 15),
            gifLoop = prefs.getBoolean("gif_loop", true),
            imageFormat = prefs.getString("image_format", "jpg") ?: "jpg"
        )
    )
    val uiState: StateFlow<MediaToolsUiState> = _uiState.asStateFlow()

    fun extractAudio(uri: Uri) {
        run(mime = "audio/mp4", extension = "m4a") { output ->
            MediaConverter.extractAudioToM4a(getApplication(), uri, output) { value ->
                _uiState.update { it.copy(progress = value) }
            }
            "已輸出 M4A（${formatBytes(output.length())}）"
        }
    }

    fun videoToGif(uri: Uri) {
        val options = _uiState.value
        run(mime = "image/gif", extension = "gif") { output ->
            MediaConverter.videoToGif(
                context = getApplication(),
                input = uri,
                output = output,
                maxWidth = options.gifWidth,
                fps = options.gifFps,
                maxSeconds = options.gifMaxSeconds,
                loop = options.gifLoop
            ) { value ->
                _uiState.update { it.copy(progress = value) }
            }
            "已輸出 GIF（${formatBytes(output.length())}）"
        }
    }

    fun compressImage(uri: Uri) {
        val options = _uiState.value
        val isPng = options.imageFormat.equals("png", ignoreCase = true)
        run(
            mime = if (isPng) "image/png" else "image/jpeg",
            extension = if (isPng) "png" else "jpg"
        ) { output ->
            val outcome = MediaConverter.compressImage(
                context = getApplication(),
                input = uri,
                output = output,
                maxDimension = options.imageMaxDimension,
                quality = options.imageQuality,
                format = if (isPng) "png" else "jpg"
            ) { value ->
                _uiState.update { it.copy(progress = value) }
            }
            val ratio = if (outcome.originalBytes > 0) {
                "${outcome.compressedBytes * 100 / outcome.originalBytes}%"
            } else {
                "未知"
            }
            "已壓縮為 ${outcome.width}×${outcome.height}（${formatBytes(outcome.compressedBytes)}，原檔的 $ratio）"
        }
    }

    // ---- 選項（記住上次選擇） ----
    fun setImageMaxDimension(value: Int) {
        prefs.edit().putInt("image_max_dim", value).apply()
        _uiState.update { it.copy(imageMaxDimension = value) }
    }

    fun setImageQuality(value: Int) {
        prefs.edit().putInt("image_quality", value).apply()
        _uiState.update { it.copy(imageQuality = value) }
    }

    fun setImageFormat(value: String) {
        prefs.edit().putString("image_format", value).apply()
        _uiState.update { it.copy(imageFormat = value) }
    }

    fun setGifWidth(value: Int) {
        prefs.edit().putInt("gif_width", value).apply()
        _uiState.update { it.copy(gifWidth = value) }
    }

    fun setGifFps(value: Int) {
        prefs.edit().putInt("gif_fps", value).apply()
        _uiState.update { it.copy(gifFps = value) }
    }

    fun setGifMaxSeconds(value: Int) {
        prefs.edit().putInt("gif_seconds", value).apply()
        _uiState.update { it.copy(gifMaxSeconds = value) }
    }

    fun setGifLoop(value: Boolean) {
        prefs.edit().putBoolean("gif_loop", value).apply()
        _uiState.update { it.copy(gifLoop = value) }
    }

    private fun run(
        mime: String,
        extension: String,
        block: (File) -> String
    ) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    progress = 0f,
                    message = null,
                    error = null,
                    outputPath = null,
                    savedMessage = null
                )
            }
            try {
                val output = withContext(Dispatchers.IO) {
                    val dir = MediaConverter.outputDir(getApplication())
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
                    File(dir, "spcrk_${stamp}.$extension")
                }
                val message = withContext(Dispatchers.IO) { block(output) }
                _uiState.update {
                    it.copy(
                        busy = false,
                        progress = 1f,
                        message = message,
                        outputPath = output.absolutePath,
                        outputMime = mime
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        error = t.message?.takeIf { m -> m.isNotBlank() } ?: t.javaClass.simpleName
                    )
                }
            }
        }
    }

    /**
     * API 26–28 寫入公共 Pictures/Music 目錄需要 WRITE_EXTERNAL_STORAGE；
     * Android 10+ 走 MediaStore，不需要這個權限。
     */
    fun needsLegacyStoragePermission(): Boolean {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) return false
        return ContextCompat.checkSelfPermission(
            getApplication<Application>(),
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) != PackageManager.PERMISSION_GRANTED
    }

    /** 使用者在 API 26–28 拒絕（或未授予）儲存權限時，顯示明確原因而不是靜默失敗。 */
    fun reportSavePermissionDenied() {
        _uiState.update {
            it.copy(
                savedMessage = "缺少儲存空間權限，無法儲存到裝置。請允許「儲存空間」權限後，再按一次「儲存到裝置」。"
            )
        }
    }

    /** 把最後結果另存到相簿／音樂（Pictures/Sparck、Music/Sparck）。 */
    fun saveLast() {
        val state = _uiState.value
        val path = state.outputPath ?: return
        if (state.saving) return
        // 儲存前再檢查一次：即使 UI 沒擋到，沒有權限也不寫入（避免舊版 MediaExporter 靜默失敗）。
        if (needsLegacyStoragePermission()) {
            reportSavePermissionDenied()
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(saving = true, savedMessage = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(path)
                    if (!file.isFile) error("輸出檔案不存在")
                    MediaExporter.save(getApplication(), file, state.outputMime) ?: error("儲存失敗")
                }
            }
            _uiState.update {
                it.copy(
                    saving = false,
                    savedMessage = result.fold(
                        onSuccess = { "已儲存到裝置（${if (state.outputMime.startsWith("audio/")) "Music" else "Pictures"}/Sparck）" },
                        onFailure = { t -> "儲存失敗：${t.message ?: t.javaClass.simpleName}" }
                    )
                )
            }
        }
    }

    fun shareLast() {
        val path = _uiState.value.outputPath ?: return
        val file = File(path)
        if (!file.isFile) return
        runCatching { MediaConverter.share(getApplication(), file, _uiState.value.outputMime) }
            .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
    }

    fun clear() = _uiState.update { it.copy(message = null, outputPath = null, outputMime = "", error = null, progress = 0f, savedMessage = null) }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_048_576 -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
        bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

class MediaToolsViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MediaToolsViewModel::class.java)) {
            return MediaToolsViewModel(application) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
