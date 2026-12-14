package com.spcrk.app.ui.novel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.spcrk.app.getAppContainer
import com.spcrk.app.data.Book
import com.spcrk.app.data.Chapter
import com.spcrk.app.domain.novel.BookStats
import com.spcrk.app.domain.novel.TextStats
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ─────────────────────────── 書櫃 ───────────────────────────

data class BookshelfUiState(
    val books: List<Book> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null
)

class BookshelfViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = getAppContainer(application).repository
    private val coversDir = File(application.filesDir, COVERS_DIR)

    private val _uiState = MutableStateFlow(BookshelfUiState())
    val uiState: StateFlow<BookshelfUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.getAllBooks().collect { books ->
                _uiState.update { it.copy(books = books, loading = false) }
            }
        }
    }

    fun saveBook(book: Book) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            runCatching {
                if (book.id == 0L) {
                    repository.addBook(book.copy(title = book.title.trim(), createdAt = now, updatedAt = now))
                } else {
                    repository.updateBook(book.copy(title = book.title.trim(), updatedAt = now))
                }
            }.onFailure { _uiState.update { s -> s.copy(error = it.message) } }
        }
    }

    fun deleteBook(book: Book) {
        viewModelScope.launch {
            runCatching { repository.deleteBook(book) }
                .onFailure { _uiState.update { s -> s.copy(error = it.message) } }
        }
    }

    /** 把選到的圖片複製到 `filesDir/novel_covers/`，回傳相對路徑。 */
    suspend fun importCover(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            coversDir.mkdirs()
            val name = "${UUID.randomUUID()}.jpg"
            val input = getApplication<Application>().contentResolver.openInputStream(uri)
                ?: return@runCatching null
            input.use { source ->
                FileOutputStream(File(coversDir, name)).use { target -> source.copyTo(target) }
            }
            "$COVERS_DIR/$name"
        }.getOrNull()
    }

    fun clearError() = _uiState.update { it.copy(error = null) }

    companion object {
        private const val COVERS_DIR = "novel_covers"
    }
}

// ─────────────────────────── 書本詳情 ───────────────────────────

data class BookDetailUiState(
    val book: Book? = null,
    val chapters: List<Chapter> = emptyList(),
    val stats: BookStats = BookStats(),
    val loading: Boolean = true
)

class BookDetailViewModel(
    application: Application,
    private val bookId: Long
) : AndroidViewModel(application) {

    private val repository = getAppContainer(application).repository

    private val _uiState = MutableStateFlow(BookDetailUiState())
    val uiState: StateFlow<BookDetailUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            _uiState.update { it.copy(book = repository.getBookById(bookId), stats = repository.getBookStats(bookId)) }
        }
        viewModelScope.launch {
            repository.getChapters(bookId).collect { chapters ->
                _uiState.update {
                    it.copy(chapters = chapters, loading = false, stats = repository.getBookStats(bookId))
                }
            }
        }
    }

    fun addChapter(onCreated: (Long) -> Unit) {
        viewModelScope.launch {
            val nextIndex = (_uiState.value.chapters.maxOfOrNull { it.orderIndex } ?: -1) + 1
            val now = System.currentTimeMillis()
            val id = runCatching {
                repository.addChapter(
                    Chapter(
                        bookId = bookId,
                        orderIndex = nextIndex,
                        title = "第 ${nextIndex + 1} 章",
                        content = "",
                        createdAt = now,
                        updatedAt = now
                    )
                )
            }.getOrNull()
            if (id != null && id > 0) onCreated(id)
        }
    }

    fun deleteChapter(chapter: Chapter) {
        viewModelScope.launch { runCatching { repository.deleteChapter(chapter) } }
    }

    fun deleteBook(onDeleted: () -> Unit) {
        viewModelScope.launch {
            _uiState.value.book?.let { book ->
                runCatching { repository.deleteBook(book) }.onSuccess { onDeleted() }
            }
        }
    }
}

// ─────────────────────────── 章節編輯器 ───────────────────────────

data class ChapterEditorUiState(
    val bookId: Long = 0,
    val chapterId: Long = 0,
    val title: String = "",
    val text: String = "",
    val fontSp: Int = 18,
    val charCount: Int = 0,
    val loading: Boolean = true,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false
)

class ChapterEditorViewModel(
    application: Application,
    private val bookId: Long,
    private val chapterId: Long
) : AndroidViewModel(application) {

    private val repository = getAppContainer(application).repository
    private val imagesDir = File(application.filesDir, "novel/$bookId/images")

    private val undoStack = ArrayList<String>()
    private val redoStack = ArrayList<String>()

    private val _uiState = MutableStateFlow(ChapterEditorUiState(bookId = bookId, chapterId = chapterId))
    val uiState: StateFlow<ChapterEditorUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val chapter = runCatching { repository.getChapterById(chapterId) }.getOrNull()
            if (chapter != null) {
                _uiState.update {
                    it.copy(
                        title = chapter.title,
                        text = chapter.content,
                        charCount = TextStats.charCount(chapter.content),
                        loading = false
                    )
                }
            } else {
                _uiState.update { it.copy(loading = false) }
            }
        }
    }

    fun onTitleChange(value: String) = _uiState.update { it.copy(title = value) }

    fun onTextChange(value: String) {
        val previous = _uiState.value.text
        if (previous != value) {
            undoStack.add(previous)
            if (undoStack.size > MAX_UNDO) undoStack.removeAt(0)
            redoStack.clear()
        }
        _uiState.update {
            it.copy(
                text = value,
                charCount = TextStats.charCount(value),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val previous = undoStack.removeAt(undoStack.lastIndex)
        redoStack.add(_uiState.value.text)
        applyText(previous)
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val next = redoStack.removeAt(redoStack.lastIndex)
        undoStack.add(_uiState.value.text)
        applyText(next)
    }

    private fun applyText(value: String) {
        _uiState.update {
            it.copy(
                text = value,
                charCount = TextStats.charCount(value),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun changeFontSize(delta: Int) {
        _uiState.update { it.copy(fontSp = (it.fontSp + delta).coerceIn(MIN_FONT, MAX_FONT)) }
    }

    /** 把圖片複製到 `filesDir/novel/<bookId>/images/`，並在文末插入引用 token。 */
    fun insertImage(uri: Uri) {
        viewModelScope.launch {
            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    imagesDir.mkdirs()
                    val name = "${UUID.randomUUID()}.jpg"
                    val input = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: return@runCatching null
                    input.use { source ->
                        FileOutputStream(File(imagesDir, name)).use { target -> source.copyTo(target) }
                    }
                    name
                }.getOrNull()
            } ?: return@launch

            onTextChange(_uiState.value.text + "\n[圖片: $copied]\n")
        }
    }

    suspend fun save() {
        val state = _uiState.value
        if (state.chapterId == 0L) return
        runCatching {
            val existing = repository.getChapterById(state.chapterId) ?: return@runCatching
            repository.updateChapter(
                existing.copy(
                    title = state.title.trim().ifEmpty { "未命名章節" },
                    content = state.text,
                    charCount = state.charCount,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    companion object {
        private const val MAX_UNDO = 100
        private const val MIN_FONT = 12
        private const val MAX_FONT = 32
    }
}

// ─────────────────────────── Factories ───────────────────────────

class BookshelfViewModelFactory(private val application: Application) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(BookshelfViewModel::class.java)) return BookshelfViewModel(application) as T
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

class BookDetailViewModelFactory(
    private val application: Application,
    private val bookId: Long
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(BookDetailViewModel::class.java)) {
            return BookDetailViewModel(application, bookId) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

class ChapterEditorViewModelFactory(
    private val application: Application,
    private val bookId: Long,
    private val chapterId: Long
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(ChapterEditorViewModel::class.java)) {
            return ChapterEditorViewModel(application, bookId, chapterId) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
