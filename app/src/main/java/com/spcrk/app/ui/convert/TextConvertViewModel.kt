package com.spcrk.app.ui.convert

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.spcrk.app.domain.convert.MarkdownConverter
import com.spcrk.app.domain.convert.TextExtractors
import com.spcrk.app.getAppContainer
import com.spcrk.app.media.ImageScaling
import com.spcrk.app.media.MediaConverter
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TextConvertUiState(
    val busy: Boolean = false,
    val markdown: String = "",
    val sourceName: String = "",
    val error: String? = null
)

/**
 * 文字 → Markdown：
 *  - 圖片走 ML Kit OCR（與保質期共用 [com.spcrk.app.ai.OcrManager]）；
 *  - PDF / DOCX 走既有 PDFBox / POI（[TextExtractors]）；
 *  - 也可直接貼上文字。
 */
class TextConvertViewModel(application: Application) : AndroidViewModel(application) {

    private val ocrService = getAppContainer(application).ocrService

    private val _uiState = MutableStateFlow(TextConvertUiState())
    val uiState: StateFlow<TextConvertUiState> = _uiState.asStateFlow()

    fun convertImage(uri: Uri) {
        convert(nameProvider = { sourceName(uri) }) { name ->
            val bitmap = loadBitmap(uri) ?: error("無法讀取圖片")
            val blocks = ocrService.recognizeTextWithBlocks(bitmap, true)
            bitmap.recycle()
            val text = blocks.joinToString("\n") { it.text }
            if (text.isBlank()) error("沒有辨識到文字")
            MarkdownConverter.toDocument(name, MarkdownConverter.fromPlainText(text))
        }
    }

    fun convertFile(uri: Uri) {
        convert(nameProvider = { sourceName(uri) }) { name ->
            val extension = name.substringAfterLast('.', "").lowercase()
            if (extension !in setOf("pdf", "docx", "txt", "md")) {
                error("不支援的格式：$extension（支援 PDF / DOCX / TXT / MD）")
            }
            val file = copyToCache(uri, extension)
            try {
                val text = TextExtractors.extract(file)
                if (text.isBlank()) error("文件沒有可擷取的文字")
                MarkdownConverter.toDocument(name, MarkdownConverter.fromPlainText(text))
            } finally {
                runCatching { file.delete() }
            }
        }
    }

    fun convertText(text: String, name: String = "貼上的文字") {
        if (text.isBlank()) {
            _uiState.update { it.copy(error = "沒有內容") }
            return
        }
        _uiState.update {
            it.copy(
                busy = false,
                markdown = MarkdownConverter.toDocument(null, MarkdownConverter.fromPlainText(text)),
                sourceName = name,
                error = null
            )
        }
    }

    /** 寫入使用者用 SAF 選好的位置。 */
    fun saveMarkdown(uri: Uri) {
        val markdown = _uiState.value.markdown
        if (markdown.isBlank()) return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { stream ->
                        stream.write(markdown.toByteArray(Charsets.UTF_8))
                    } ?: error("無法寫入檔案")
                }
            }.onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }

    fun shareMarkdown() {
        val markdown = _uiState.value.markdown
        if (markdown.isBlank()) return
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                val dir = File(getApplication<Application>().cacheDir, "convert").apply { mkdirs() }
                File(dir, "converted.md").apply { writeText(markdown, Charsets.UTF_8) }
            }
            runCatching { MediaConverter.share(getApplication(), file, "text/markdown") }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }

    fun clear() = _uiState.update { TextConvertUiState() }

    private fun convert(nameProvider: suspend () -> String, block: suspend (String) -> String) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, error = null) }
            try {
                val name = withContext(Dispatchers.IO) { nameProvider() }
                val markdown = withContext(Dispatchers.IO) { block(name) }
                _uiState.update { it.copy(busy = false, markdown = markdown, sourceName = name) }
            } catch (t: Throwable) {
                _uiState.update { it.copy(busy = false, error = t.message ?: t.javaClass.simpleName) }
            }
        }
    }

    private suspend fun sourceName(uri: Uri): String = withContext(Dispatchers.IO) {
        runCatching {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: "文件"
    }

    private suspend fun loadBitmap(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val sample = ImageScaling.sampleSizeFor(bounds.outWidth, bounds.outHeight, 1600)
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private suspend fun copyToCache(uri: Uri, extension: String): File = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val file = File(getApplication<Application>().cacheDir, "convert_${System.currentTimeMillis()}.$extension")
        resolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        } ?: error("無法讀取檔案")
        file
    }

    private fun error(message: String): Nothing = throw IllegalStateException(message)
}

class TextConvertViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(TextConvertViewModel::class.java)) {
            return TextConvertViewModel(application) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
