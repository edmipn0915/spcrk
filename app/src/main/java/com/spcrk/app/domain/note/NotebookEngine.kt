package com.spcrk.app.domain.note

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 筆記本持久化埠：ViewModel 用 Room 實作，JVM 模擬器用記憶體實作。
 */
interface NotebookStorage {
    /** 目前筆記內容；尚未建立筆記時回傳 null。 */
    suspend fun loadContent(): String?

    /** 儲存筆記內容（沒有就建立），並以 [timestamp] 更新 updatedAt。 */
    suspend fun saveContent(content: String, timestamp: Long)

    /** 刪除整本筆記（最後一頁被刪掉時）。 */
    suspend fun clear()
}

/**
 * 筆記本操作邏輯（純 Kotlin＋可注入時鐘）：新增頁、編輯頁、刪除頁。
 *
 * ViewModel 與 JVM 操作模擬器共用同一份實作，確保「模擬出來的行為」與 App 一致。
 * 回傳 `true` 表示狀態有變更（越界、空白、內容沒變 → `false`）。
 *
 * 併發：所有「讀取 → 修改 → 寫回」都在同一把 [Mutex] 內執行，避免兩個操作同時讀到
 * 舊內容而互相覆蓋（例如快速連按新增頁、或合併舊筆記時同時追加頁面）。
 * 外部需要原子地執行「非本引擎方法」的讀改寫（例如 ViewModel 的舊筆記合併）時，
 * 使用 [exclusive] 取得同一把鎖。
 */
class NotebookEngine(
    private val storage: NotebookStorage,
    private val clock: () -> Long = System::currentTimeMillis
) {

    private val mutex = Mutex()

    /**
     * 以引擎的同一把鎖執行 [block]（讀改寫原子化）。
     *
     * 注意：`Mutex` 不可重入，[block] 內不可再呼叫 [appendPage] / [updatePage] /
     * [deletePage] 或 [exclusive]（會死鎖）。
     */
    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { block() }

    suspend fun appendPage(text: String): Boolean = mutex.withLock {
        val page = text.trim()
        if (page.isEmpty()) return@withLock false
        val now = clock()
        val existing = storage.loadContent()
        val merged = NotePager.appendPage(existing ?: "", page, now)
        if (merged == (existing ?: "")) return@withLock false
        storage.saveContent(merged, now)
        true
    }

    suspend fun updatePage(pageNumber: Int, text: String): Boolean = mutex.withLock {
        val page = text.trim()
        if (page.isEmpty()) return@withLock false
        val existing = storage.loadContent() ?: return@withLock false
        val now = clock()
        val updated = NotePager.replacePage(existing, pageNumber, page, now)
        if (updated == existing) return@withLock false
        storage.saveContent(updated, now)
        true
    }

    suspend fun deletePage(pageNumber: Int): Boolean = mutex.withLock {
        val existing = storage.loadContent() ?: return@withLock false
        val updated = NotePager.deletePage(existing, pageNumber)
        if (updated == existing) return@withLock false
        if (updated.isBlank()) {
            storage.clear()
        } else {
            storage.saveContent(updated, clock())
        }
        true
    }
}
