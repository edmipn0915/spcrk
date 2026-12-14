package com.spcrk.app.ui.note

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.spcrk.app.data.Note
import com.spcrk.app.domain.note.NotePageSource
import com.spcrk.app.domain.note.NotePager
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

    private val _uiState = MutableStateFlow(NotebookUiState())
    val uiState: StateFlow<NotebookUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { mergeLegacyNotesOnce() }
                .onFailure { error -> _uiState.update { it.copy(error = error.message, loading = false) } }
            repository.getAllNotes().collect { notes ->
                val pages = NotePager.pages(notes.firstOrNull()?.content ?: "")
                    .mapIndexed { index, content -> NotebookPage(index + 1, content) }
                _uiState.update { it.copy(pages = pages, loading = false) }
            }
        }
    }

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
            notes.size == 1 -> repository.updateNote(notes.first().copy(title = NotePager.NOTEBOOK_TITLE))
        }
        prefs.edit().putBoolean(KEY_MERGED, true).apply()
    }

    fun appendPage(text: String) {
        val page = text.trim()
        if (page.isEmpty()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = repository.snapshotNotes().firstOrNull()
            val merged = NotePager.appendPage(existing?.content ?: "", page, now)
            runCatching {
                if (existing == null) {
                    repository.addNote(Note(title = NotePager.NOTEBOOK_TITLE, content = merged, createdAt = now, updatedAt = now))
                } else {
                    repository.updateNote(existing.copy(content = merged, updatedAt = now))
                }
            }.onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }

    /** 編輯某一頁（頁碼 1 起始）；空白內容忽略。 */
    fun updatePage(pageNumber: Int, text: String) {
        val page = text.trim()
        if (page.isEmpty()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = repository.snapshotNotes().firstOrNull() ?: return@launch
            val updated = NotePager.replacePage(existing.content, pageNumber, page, now)
            runCatching {
                repository.updateNote(existing.copy(content = updated, updatedAt = now))
            }.onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }

    /** 刪除某一頁；刪到沒有頁面時整本筆記刪除，UI 會回到空狀態。 */
    fun deletePage(pageNumber: Int) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = repository.snapshotNotes().firstOrNull() ?: return@launch
            val updated = NotePager.deletePage(existing.content, pageNumber)
            runCatching {
                if (updated.isBlank()) {
                    repository.deleteNote(existing)
                } else {
                    repository.updateNote(existing.copy(content = updated, updatedAt = now))
                }
            }.onFailure { error -> _uiState.update { it.copy(error = error.message) } }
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
