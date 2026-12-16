package com.spcrk.app.data

import com.spcrk.app.domain.note.NotePager
import com.spcrk.app.domain.note.NoteSync
import com.spcrk.app.domain.note.NoteSyncPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * WebDAV 筆記同步（重用 [WebDavClient] 與既有 WebDAV 設定）。
 *
 * 只同步「筆記本」那一則筆記（標題 == [NotePager.NOTEBOOK_TITLE]）：
 *  - 本機快照先過濾出筆記本筆記；遠端其他標題的筆記一律忽略（不合併、不插入本機）。
 *  - 遠端固定存 `sparck_notes.json`。
 *  - [sync] 與 [upload] 都是雙向流程：下載 → 以標題合併（`updatedAt` 較新者勝）→
 *    套用本機（新增/更新）→ 上傳「合併後」的結果。
 *  - 遠端不存在（HTTP 404）時視為空清單，直接建立同步檔；其他下載失敗或遠端 JSON
 *    損毀一律失敗，不覆寫遠端，也不把損毀內容當成空清單。
 */
class NoteSyncService(
    private val repository: Repository,
    private val webDav: WebDavClient = WebDavClient()
) {

    /**
     * 合併後上傳（不再直接把本機快照蓋掉遠端）：
     * 下載遠端（404 視為空）→ 合併 → 套用本機 → 上傳合併結果。
     * 回傳上傳的筆記數。
     */
    suspend fun upload(baseUrl: String, user: String, password: String): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching { reconcile(baseUrl, user, password).second.size }
        }

    /** 雙向同步：下載 → 合併 → 套用本機 → 上傳合併結果，回傳本機的合併計畫。 */
    suspend fun sync(baseUrl: String, user: String, password: String): Result<NoteSyncPlan> =
        withContext(Dispatchers.IO) {
            runCatching { reconcile(baseUrl, user, password).first }
        }

    /** @return Pair(本機合併計畫, 實際寫回遠端的合併後筆記清單) */
    private suspend fun reconcile(
        baseUrl: String,
        user: String,
        password: String
    ): Pair<NoteSyncPlan, List<Note>> {
        val localNotebook = repository.getAllNotes().first()
            .filter { it.title == NotePager.NOTEBOOK_TITLE }
        val remoteNotebook = downloadRemoteNotebook(baseUrl, user, password)

        val plan = NoteSync.merge(localNotebook, remoteNotebook)
        plan.toInsert.forEach { repository.addNote(it) }
        plan.toUpdate.forEach { repository.updateNote(it) }

        // 上傳合併後的結果（本機筆記本筆記套用遠端較新的內容，加上遠端獨有的筆記本筆記）。
        val merged = NoteSync.mergedSnapshot(localNotebook, plan)
        webDav.upload(
            baseUrl, user, password, REMOTE_FILE,
            NoteSync.toJson(merged).toByteArray(Charsets.UTF_8)
        ).getOrThrow()
        return plan to merged
    }

    /**
     * 下載遠端同步檔並只留下筆記本筆記。
     * 只有 HTTP 404 視為「遠端還沒有同步檔」（空清單，之後會建立）；
     * 網路錯誤、權限錯誤或其他 HTTP 狀態都直接失敗；JSON 損毀由 [NoteSync.fromJson] 丟出例外。
     */
    private suspend fun downloadRemoteNotebook(
        baseUrl: String,
        user: String,
        password: String
    ): List<Note> {
        val remoteBytes = try {
            webDav.download(baseUrl, user, password, REMOTE_FILE).getOrThrow()
        } catch (t: Throwable) {
            if ((t as? WebDavHttpException)?.isNotFound == true) return emptyList()
            throw t
        }
        return NoteSync.fromJson(String(remoteBytes, Charsets.UTF_8))
            .filter { it.title == NotePager.NOTEBOOK_TITLE }
    }

    companion object {
        const val REMOTE_FILE = "sparck_notes.json"
    }
}
