package com.spcrk.app.ui.expiry

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.spcrk.app.getAppContainer
import com.spcrk.app.data.ExpiryItem
import com.spcrk.app.domain.expiry.ExpiryDateParser
import com.spcrk.app.domain.expiry.ParsedExpiry
import com.spcrk.app.widget.ExpiryWidgetUpdater
import com.spcrk.app.worker.ExpiryReminderWorker
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ExpiryUiState(
    val items: List<ExpiryItem> = emptyList(),
    val todayEpochDay: Long = LocalDate.now().toEpochDay(),
    val loaded: Boolean = false,
    val ocrRunning: Boolean = false,
    val candidates: List<ParsedExpiry> = emptyList(),
    val editorItem: ExpiryItem? = null,
    val showEditor: Boolean = false,
    val error: String? = null
)

/**
 * 保質期畫面狀態。
 *
 * 拍照/選圖 → 降採樣 → ML Kit OCR（含 block）→ [ExpiryDateParser] 取候選 →
 * 直接開編輯對話框（預填最佳候選），使用者確認或修正後存檔。
 */
class ExpiryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = getAppContainer(application).repository
    private val ocrService = getAppContainer(application).ocrService
    private val photosDir = File(application.filesDir, PHOTO_DIR)

    private val _uiState = MutableStateFlow(ExpiryUiState())
    val uiState: StateFlow<ExpiryUiState> = _uiState.asStateFlow()

    fun observe() {
        viewModelScope.launch {
            repository.getAllExpiryItems().collect { items ->
                _uiState.value = _uiState.value.copy(
                    items = items,
                    todayEpochDay = LocalDate.now().toEpochDay(),
                    loaded = true
                )
            }
        }
    }

    fun ensureReminderScheduled() {
        ExpiryReminderWorker.schedule(getApplication())
    }

    fun startManualEntry() {
        _uiState.value = _uiState.value.copy(
            editorItem = ExpiryItem(
                name = "",
                expiryEpochDay = LocalDate.now().plusDays(30).toEpochDay(),
                source = "manual"
            ),
            candidates = emptyList(),
            showEditor = true,
            error = null
        )
    }

    fun openEditor(item: ExpiryItem) {
        _uiState.value = _uiState.value.copy(editorItem = item, candidates = emptyList(), showEditor = true, error = null)
    }

    fun dismissEditor() {
        _uiState.value = _uiState.value.copy(showEditor = false, editorItem = null, candidates = emptyList())
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    /** 拍照或選圖後：存照片 → OCR → 解析候選 → 開編輯框。 */
    fun capture(uri: Uri) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(ocrRunning = true, error = null)
            try {
                val bitmap = loadDownsampled(uri) ?: run {
                    _uiState.value = _uiState.value.copy(ocrRunning = false, error = "無法讀取圖片")
                    return@launch
                }
                val photoPath = savePhoto(bitmap)
                val blocks = ocrService.recognizeTextWithBlocks(bitmap, true)
                val rawText = blocks.joinToString("\n") { it.text }
                val parsed = ExpiryDateParser.parse(rawText)

                val base = ExpiryItem(
                    name = firstMeaningfulLine(rawText),
                    expiryEpochDay = parsed.candidates.firstOrNull()?.epochDay
                        ?: LocalDate.now().plusDays(30).toEpochDay(),
                    photoPath = photoPath,
                    source = "ocr",
                    ocrRaw = rawText
                )
                _uiState.value = _uiState.value.copy(
                    ocrRunning = false,
                    candidates = parsed.candidates,
                    editorItem = base,
                    showEditor = true,
                    error = if (parsed.candidates.isEmpty()) "未辨識到日期，請手動確認" else null
                )
            } catch (t: Throwable) {
                _uiState.value = _uiState.value.copy(ocrRunning = false, error = "辨識失敗：${t.message}")
            }
        }
    }

    /** 套用某個 OCR 候選（編輯框已開著時）。 */
    fun applyCandidate(candidate: ParsedExpiry) {
        val current = _uiState.value.editorItem ?: return
        _uiState.value = _uiState.value.copy(editorItem = current.copy(expiryEpochDay = candidate.epochDay))
    }

    fun save(item: ExpiryItem) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val safeName = item.name.trim().ifEmpty { "未命名項目" }
            val toSave = item.copy(
                name = safeName,
                remindDaysBefore = item.remindDaysBefore.coerceIn(0, 365),
                warrantyMonths = item.warrantyMonths.coerceIn(0, 240),
                category = item.category.trim().ifBlank { "other" },
                updatedAt = now,
                createdAt = if (item.id == 0L) now else item.createdAt
            )
            runCatching {
                if (toSave.id == 0L) repository.addExpiryItem(toSave) else repository.updateExpiryItem(toSave)
            }.onFailure {
                _uiState.value = _uiState.value.copy(error = "儲存失敗：${it.message}")
                return@launch
            }
            ExpiryWidgetUpdater.requestUpdate(getApplication())
            _uiState.value = _uiState.value.copy(showEditor = false, editorItem = null, candidates = emptyList())
        }
    }

    fun delete(item: ExpiryItem) {
        viewModelScope.launch {
            runCatching { repository.deleteExpiryItem(item) }
            item.photoPath?.let { path -> runCatching { File(getApplication<Application>().filesDir, path).delete() } }
            ExpiryWidgetUpdater.requestUpdate(getApplication())
        }
    }

    // ---- helpers ----

    private suspend fun loadDownsampled(uri: Uri, maxSize: Int = 1600): Bitmap? = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
        val sample = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxSize)
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        runCatching { resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } }.getOrNull()
    }

    private fun sampleSizeFor(width: Int, height: Int, maxSize: Int): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= maxSize) {
            sample *= 2
            longest /= 2
        }
        return sample
    }

    private suspend fun savePhoto(bitmap: Bitmap): String? = withContext(Dispatchers.IO) {
        runCatching {
            photosDir.mkdirs()
            val name = "${UUID.randomUUID()}.jpg"
            val file = File(photosDir, name)
            FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out) }
            "$PHOTO_DIR/$name"
        }.getOrNull()
    }

    private fun firstMeaningfulLine(rawText: String): String =
        rawText.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.length in 2..40 && it.any { ch -> ch.isLetter() } }
            ?: ""

    companion object {
        private const val PHOTO_DIR = "expiry_photos"
    }
}

class ExpiryViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(ExpiryViewModel::class.java)) {
            return ExpiryViewModel(application) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
