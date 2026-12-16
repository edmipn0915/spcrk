package com.spcrk.app.domain.note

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
 */
class NotebookEngine(
    private val storage: NotebookStorage,
    private val clock: () -> Long = System::currentTimeMillis
) {

    suspend fun appendPage(text: String): Boolean {
        val page = text.trim()
        if (page.isEmpty()) return false
        val now = clock()
        val existing = storage.loadContent()
        val merged = NotePager.appendPage(existing ?: "", page, now)
        if (merged == (existing ?: "")) return false
        storage.saveContent(merged, now)
        return true
    }

    suspend fun updatePage(pageNumber: Int, text: String): Boolean {
        val page = text.trim()
        if (page.isEmpty()) return false
        val existing = storage.loadContent() ?: return false
        val now = clock()
        val updated = NotePager.replacePage(existing, pageNumber, page, now)
        if (updated == existing) return false
        storage.saveContent(updated, now)
        return true
    }

    suspend fun deletePage(pageNumber: Int): Boolean {
        val existing = storage.loadContent() ?: return false
        val updated = NotePager.deletePage(existing, pageNumber)
        if (updated == existing) return false
        if (updated.isBlank()) {
            storage.clear()
        } else {
            storage.saveContent(updated, clock())
        }
        return true
    }
}
