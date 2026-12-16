package com.spcrk.app.data

import android.content.Context
import com.spcrk.app.domain.note.NotePager
import com.spcrk.app.domain.novel.BookStats
import kotlinx.coroutines.flow.Flow

class Repository(context: Context) {
    private val db = AppDatabase.getInstance(context)
    private val historyDao = db.downloadHistoryDao()
    private val noteDao = db.noteDao()
    private val chatDao = db.chatMessageDao()
    private val mcpServerDao = db.mcpServerDao()
    private val skillDao = db.skillDao()
    private val scheduledTaskDao = db.scheduledTaskDao()
    private val usageRecordDao = db.usageRecordDao()
    private val assistantDao = db.assistantDao()
    private val knowledgeDocumentDao = db.knowledgeDocumentDao()
    private val knowledgeCategoryDao = db.knowledgeCategoryDao()
    private val expiryDao = db.expiryDao()
    private val bookDao = db.bookDao()
    private val chapterDao = db.chapterDao()

    fun getAllHistory(): Flow<List<DownloadHistory>> = historyDao.getAll()
    suspend fun addHistory(history: DownloadHistory) = historyDao.insert(history)
    suspend fun deleteHistory(history: DownloadHistory) = historyDao.delete(history)
    suspend fun deleteHistoryById(id: Long) = historyDao.deleteById(id)

    fun getAllNotes(): Flow<List<Note>> = noteDao.getAll()
    suspend fun addNote(note: Note) = noteDao.insert(note)
    suspend fun updateNote(note: Note) = noteDao.update(note)
    suspend fun deleteNote(note: Note) = noteDao.delete(note)
    suspend fun getNoteById(id: Long) = noteDao.getById(id)

    /** 筆記本的單一目標（標題 = 「筆記」、id 最小者）；UI 與儲存端都必須走這兩個入口。 */
    fun observeNotebook(): Flow<Note?> = noteDao.observeNotebook(NotePager.NOTEBOOK_TITLE)
    suspend fun snapshotNotebook(): Note? = noteDao.getNotebookOnce(NotePager.NOTEBOOK_TITLE)

    // ---- 保質期 ----
    fun getAllExpiryItems(): Flow<List<ExpiryItem>> = expiryDao.getAll()
    suspend fun addExpiryItem(item: ExpiryItem) = expiryDao.insert(item)
    suspend fun updateExpiryItem(item: ExpiryItem) = expiryDao.update(item)
    suspend fun deleteExpiryItem(item: ExpiryItem) = expiryDao.delete(item)
    suspend fun getExpiringBetween(fromEpochDay: Long, toEpochDay: Long) =
        expiryDao.getExpiringBetween(fromEpochDay, toEpochDay)

    // ---- 小說 ----
    fun getAllBooks(): Flow<List<Book>> = bookDao.getAll()
    suspend fun getBookById(id: Long) = bookDao.getById(id)
    suspend fun addBook(book: Book) = bookDao.insert(book)
    suspend fun updateBook(book: Book) = bookDao.update(book)
    suspend fun deleteBook(book: Book) = bookDao.delete(book)

    fun getChapters(bookId: Long): Flow<List<Chapter>> = chapterDao.getByBook(bookId)
    suspend fun getChaptersOnce(bookId: Long) = chapterDao.getByBookOnce(bookId)
    suspend fun getChapterById(id: Long) = chapterDao.getById(id)
    suspend fun addChapter(chapter: Chapter) = chapterDao.insert(chapter)
    suspend fun updateChapter(chapter: Chapter) = chapterDao.update(chapter)
    suspend fun deleteChapter(chapter: Chapter) = chapterDao.delete(chapter)

    suspend fun getBookStats(bookId: Long) = BookStats.fromQuery(
        chapterCount = chapterDao.countFor(bookId),
        totalChars = chapterDao.totalCharsFor(bookId),
        averageChars = chapterDao.averageCharsFor(bookId)
    )

    fun getConversation(convId: String): Flow<List<ChatMessage>> = chatDao.getConversation(convId)
    suspend fun addMessage(message: ChatMessage) = chatDao.insert(message)
    suspend fun deleteMessage(message: ChatMessage) = chatDao.delete(message)
    suspend fun deleteConversationMessages(convId: String) = chatDao.deleteByConversationId(convId)
    fun getConversations(): Flow<List<String>> = chatDao.getConversations()

    fun getAllMcpServers(): Flow<List<McpServer>> = mcpServerDao.getAll()
    fun getEnabledMcpServers(): Flow<List<McpServer>> = mcpServerDao.getEnabled()
    suspend fun addMcpServer(server: McpServer) = mcpServerDao.insert(server)
    suspend fun updateMcpServer(server: McpServer) = mcpServerDao.update(server)
    suspend fun deleteMcpServer(server: McpServer) = mcpServerDao.delete(server)

    fun getAllSkills(): Flow<List<Skill>> = skillDao.getAll()
    fun getEnabledSkills(): Flow<List<Skill>> = skillDao.getEnabled()
    suspend fun findSkillByTrigger(trigger: String) = skillDao.findByTrigger(trigger)
    suspend fun addSkill(skill: Skill) = skillDao.insert(skill)
    suspend fun updateSkill(skill: Skill) = skillDao.update(skill)
    suspend fun deleteSkill(skill: Skill) = skillDao.delete(skill)

    fun getAllScheduledTasks(): Flow<List<ScheduledTask>> = scheduledTaskDao.getAll()
    fun getEnabledScheduledTasks(): Flow<List<ScheduledTask>> = scheduledTaskDao.getEnabled()
    suspend fun addScheduledTask(task: ScheduledTask) = scheduledTaskDao.insert(task)
    suspend fun updateScheduledTask(task: ScheduledTask) = scheduledTaskDao.update(task)
    suspend fun deleteScheduledTask(task: ScheduledTask) = scheduledTaskDao.delete(task)

    fun getRecentUsageRecords(): Flow<List<UsageRecord>> = usageRecordDao.getRecent()
    fun getUsageRecordsSince(startTime: Long): Flow<List<UsageRecord>> = usageRecordDao.getSince(startTime)
    suspend fun getTotalTokensSince(startTime: Int) = usageRecordDao.getTotalTokensSince(startTime)
    suspend fun addUsageRecord(record: UsageRecord) = usageRecordDao.insert(record)
    suspend fun clearUsageRecords() = usageRecordDao.clearAll()

    fun getAllAssistants(): Flow<List<Assistant>> = assistantDao.getAll()
    fun getActiveAssistant(): Flow<Assistant?> = assistantDao.getActive()
    fun getAssistantsByCategory(category: String): Flow<List<Assistant>> = assistantDao.getByCategory(category)
    suspend fun addAssistant(assistant: Assistant) = assistantDao.insert(assistant)
    suspend fun updateAssistant(assistant: Assistant) = assistantDao.update(assistant)
    suspend fun deleteAssistant(assistant: Assistant) = assistantDao.delete(assistant)
    suspend fun getAssistantById(id: Long) = assistantDao.getById(id)
    suspend fun clearActiveAssistant() = assistantDao.clearActive()
    suspend fun setActiveAssistant(id: Long) = assistantDao.setActive(id)

    fun getAllKnowledgeDocuments(): Flow<List<KnowledgeDocument>> = knowledgeDocumentDao.getAll()
    fun searchKnowledgeDocuments(query: String): Flow<List<KnowledgeDocument>> = knowledgeDocumentDao.search(query)
    fun getKnowledgeDocumentsByFileType(fileType: String): Flow<List<KnowledgeDocument>> = knowledgeDocumentDao.getByFileType(fileType)
    suspend fun addKnowledgeDocument(document: KnowledgeDocument) = knowledgeDocumentDao.insert(document)
    suspend fun updateKnowledgeDocument(document: KnowledgeDocument) = knowledgeDocumentDao.update(document)
    suspend fun deleteKnowledgeDocument(document: KnowledgeDocument) = knowledgeDocumentDao.delete(document)
    suspend fun getKnowledgeDocumentById(id: Long) = knowledgeDocumentDao.getById(id)
    suspend fun clearKnowledgeDocuments() = knowledgeDocumentDao.clearAll()
    fun getKnowledgeDocumentsByCategory(categoryId: Long) = knowledgeDocumentDao.getByCategoryId(categoryId)

    fun getAllCategories(): Flow<List<KnowledgeCategory>> = knowledgeCategoryDao.getAll()
    suspend fun addCategory(category: KnowledgeCategory) = knowledgeCategoryDao.insert(category)
    suspend fun updateCategory(category: KnowledgeCategory) = knowledgeCategoryDao.update(category)
    suspend fun deleteCategory(category: KnowledgeCategory) = knowledgeCategoryDao.delete(category)
    suspend fun getCategoryById(id: Long) = knowledgeCategoryDao.getById(id)
    suspend fun clearCategories() = knowledgeCategoryDao.clearAll()

    // ---- 一次性快照（備份用） ----

    suspend fun snapshotHistory(): List<DownloadHistory> = historyDao.getAllOnce()
    suspend fun snapshotNotes(): List<Note> = noteDao.getAllOnce()
    suspend fun snapshotMessages(): List<ChatMessage> = chatDao.getAllOnce()
    suspend fun snapshotMcpServers(): List<McpServer> = mcpServerDao.getAllOnce()
    suspend fun snapshotSkills(): List<Skill> = skillDao.getAllOnce()
    suspend fun snapshotScheduledTasks(): List<ScheduledTask> = scheduledTaskDao.getAllOnce()
    suspend fun snapshotUsageRecords(): List<UsageRecord> = usageRecordDao.getAllOnce()
    suspend fun snapshotAssistants(): List<Assistant> = assistantDao.getAllOnce()
    suspend fun snapshotKnowledgeDocuments(): List<KnowledgeDocument> = knowledgeDocumentDao.getAllOnce()
    suspend fun snapshotCategories(): List<KnowledgeCategory> = knowledgeCategoryDao.getAllOnce()
    suspend fun snapshotExpiryItems(): List<ExpiryItem> = expiryDao.getAllOnce()
    suspend fun snapshotBooks(): List<Book> = bookDao.getAllOnce()
    suspend fun snapshotChapters(): List<Chapter> = chapterDao.getAllOnce()

    // ---- 清空（還原前 / 重置） ----

    suspend fun wipeAllData() {
        historyDao.clearAll()
        noteDao.clearAll()
        chatDao.clearAll()
        mcpServerDao.clearAll()
        skillDao.clearAll()
        scheduledTaskDao.clearAll()
        usageRecordDao.clearAll()
        assistantDao.clearAll()
        knowledgeDocumentDao.clearAll()
        knowledgeCategoryDao.clearAll()
        expiryDao.clearAll()
        chapterDao.clearAll()
        bookDao.clearAll()
    }

    // ---- 重建（還原） ----

    suspend fun restoreAll(
        history: List<DownloadHistory>,
        notes: List<Note>,
        messages: List<ChatMessage>,
        mcpServers: List<McpServer>,
        skills: List<Skill>,
        tasks: List<ScheduledTask>,
        usageRecords: List<UsageRecord>,
        assistants: List<Assistant>,
        documents: List<KnowledgeDocument>,
        categories: List<KnowledgeCategory>,
        expiryItems: List<ExpiryItem> = emptyList(),
        books: List<Book> = emptyList(),
        chapters: List<Chapter> = emptyList()
    ) {
        history.forEach { historyDao.insert(it) }
        notes.forEach { noteDao.insert(it) }
        messages.forEach { chatDao.insert(it) }
        mcpServers.forEach { mcpServerDao.insert(it) }
        skills.forEach { skillDao.insert(it) }
        tasks.forEach { scheduledTaskDao.insert(it) }
        usageRecords.forEach { usageRecordDao.insert(it) }
        assistants.forEach { assistantDao.insert(it) }
        documents.forEach { knowledgeDocumentDao.insert(it) }
        categories.forEach { knowledgeCategoryDao.insert(it) }
        expiryItems.forEach { expiryDao.insert(it) }
        // 順序很重要：先書、後章節（chapters.bookId 有外鍵）
        books.forEach { bookDao.insert(it) }
        chapters.forEach { chapterDao.insert(it) }
    }
}
