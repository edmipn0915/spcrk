package com.spcrk.app.ui.note

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.spcrk.app.data.Note
import com.spcrk.app.domain.note.NotePageSource
import com.spcrk.app.domain.note.NotePager
import com.spcrk.app.domain.note.NotebookEngine
import com.spcrk.app.domain.note.NotebookStorage
import com.spcrk.app.getAppContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NotebookPage(val index: Int, val content: String)

data class NotebookUiState(
    val pages: List<NotebookPage> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null
)

/**
 * 「只能一直加一頁」的筆記本。
 *
 * 舊版的「多筆筆記」會在第一次開啟時合併成一本（見 [NotePager.mergeNotes]），
 * 之後 UI 只提供「新增一頁」，不提供插入或刪除舊頁。
 */
class NotebookViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = getAppContainer(application).repository
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 畫面與 JVM 模擬器共用的操作邏輯；儲存由 Room 實作。
     *
     * 儲存端與 UI 必須是同一個「筆記本」目標：一律透過 `Repository.snapshotNotebook()`
     * （標題 = 筆記、id 最小者），不再用 `snapshotNotes().firstOrNull()`（那是另一種排序，
     * 可能指到不同筆記）。
     */
    private val engine = NotebookEngine(
        storage = object : NotebookStorage {
            override suspend fun loadContent(): String? = repository.snapshotNotebook()?.content

            override suspend fun saveContent(content: String, timestamp: Long) {
                val existing = repository.snapshotNotebook()
                if (existing == null) {
                    repository.addNote(
                        Note(
                            title = NotePager.NOTEBOOK_TITLE,
                            content = content,
                            createdAt = timestamp,
                            updatedAt = timestamp
                        )
                    )
                } else {
                    repository.updateNote(
                        existing.copy(title = NotePager.NOTEBOOK_TITLE, content = content, updatedAt = timestamp)
                    )
                }
            }

            override suspend fun clear() {
                repository.snapshotNotebook()?.let { repository.deleteNote(it) }
            }
        }
    )

    private val _uiState = MutableStateFlow(NotebookUiState())
    val uiState: StateFlow<NotebookUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            // 舊筆記合併要與引擎操作互斥；合併完成後才開始觀察同一個筆記本目標。
            runCatching { engine.exclusive { mergeLegacyNotesOnce() } }
                .onFailure { error -> _uiState.update { it.copy(error = error.message, loading = false) } }
            repository.observeNotebook().collect { note ->
                val pages = NotePager.pages(note?.content ?: "")
                    .mapIndexed { index, content -> NotebookPage(index + 1, content) }
                _uiState.update { it.copy(pages = pages, loading = false) }
            }
        }
    }

    /**
     * 舊版多筆筆記合併（只在第一次開啟時做一次）。
     *
     * 呼叫端必須已在 [NotebookEngine.exclusive] 內，避免與新增/編輯/刪除頁面交錯。
     * 合併時保留 id 最小的一筆作為存活者，標題改為 [NotePager.NOTEBOOK_TITLE]，
     * 其餘舊筆記內容都變成頁面後刪除。
     */
    private suspend fun mergeLegacyNotesOnce() {
        if (prefs.getBoolean(KEY_MERGED, false)) return
        val notes = repository.snapshotNotes()
        when {
            notes.size > 1 -> {
                val merged = NotePager.mergeNotes(
                    notes.map { NotePageSource(it.title, it.content, it.updatedAt) }
                )
                val keeper = notes.minByOrNull { it.id }
                if (keeper != null) {
                    repository.updateNote(
                        keeper.copy(
                            title = NotePager.NOTEBOOK_TITLE,
                            content = merged,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    notes.filter { it.id != keeper.id }.forEach { repository.deleteNote(it) }
                }
            }
            notes.size == 1 -> {
                val note = notes.first()
                val normalized = NotePager.ensureMarked(note.content, note.updatedAt)
                repository.updateNote(
                    note.copy(title = NotePager.NOTEBOOK_TITLE, content = normalized)
                )
            }
        }
        prefs.edit().putBoolean(KEY_MERGED, true).apply()
    }

    fun appendPage(text: String) = runEngine { engine.appendPage(text) }

    /** 編輯某一頁（頁碼 1 起始）；空白內容忽略。 */
    fun updatePage(pageNumber: Int, text: String) = runEngine { engine.updatePage(pageNumber, text) }

    /** 刪除某一頁；刪到沒有頁面時整本筆記刪除，UI 會回到空狀態。 */
    fun deletePage(pageNumber: Int) = runEngine { engine.deletePage(pageNumber) }

    private fun runEngine(block: suspend () -> Boolean) {
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { changed ->
                    // 操作成功（內容真的變更）→ 清掉先前殘留的錯誤訊息
                    if (changed) _uiState.update { it.copy(error = null) }
                }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }

    companion object {
        private const val PREFS_NAME = "notebook_prefs"
        private const val KEY_MERGED = "legacy_notes_merged"
    }
}

class NotebookViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(NotebookViewModel::class.java)) return NotebookViewModel(application) as T
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
