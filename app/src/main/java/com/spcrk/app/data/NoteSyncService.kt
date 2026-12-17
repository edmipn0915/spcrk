package com.spcrk.app.data

import com.spcrk.app.domain.note.NotePager
import com.spcrk.app.domain.note.NoteSync
import com.spcrk.app.domain.note.NoteSyncPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * WebDAV 筆記同步（重用 [WebDavClient] 與既有 WebDAV 設定）。
 *
 * 只同步「筆記本」那一則筆記（標題 == [NotePager.NOTEBOOK_TITLE]）：
 *  - 本機取 [Repository.snapshotNotebook]（筆記本的單一目標）；遠端其他標題的筆記
 *    一律忽略（不合併、不插入本機）。
 *  - 遠端固定存 `sparck_notes.json`。
 *  - [sync] 與 [upload] 都是雙向流程：下載 → 以 [NoteSync.mergeNotebook] 合併 →
 *    套用本機（新增/更新）→ 上傳「合併後」的結果。
 *  - 合併時 `updatedAt` 較新者勝，但**另一方（落敗方）的內容不會被丟棄**：會被追加成
 *    新的「衝突副本」頁面（見 [NoteSync.mergeNotebook]），再一起上傳，下一次同步兩邊
 *    內容相同就不再產生新衝突。
 *  - 遠端不存在（HTTP 404）時視為沒有筆記本，直接建立同步檔；其他下載失敗或遠端 JSON
 *    損毀一律失敗，不覆寫遠端，也不把損毀內容當成空清單。
 */
class NoteSyncService(
    private val repository: Repository,
    private val webDav: WebDavClient = WebDavClient()
) {

    /**
     * 合併後上傳（不再直接把本機快照蓋掉遠端）：
     * 下載遠端（404 視為沒有筆記本）→ 以 [NoteSync.mergeNotebook] 合併 → 套用本機 →
     * 上傳合併結果（含衝突副本頁）。回傳上傳的筆記數。
     */
    suspend fun upload(baseUrl: String, user: String, password: String): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching { reconcile(baseUrl, user, password).second.size }
        }

    /**
     * 雙向同步：下載 → 以 [NoteSync.mergeNotebook] 合併 → 套用本機 → 上傳合併結果，
     * 回傳本機的合併計畫。
     */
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
        val localNotebook = repository.snapshotNotebook()
        val remoteNotebook = downloadRemoteNotebook(baseUrl, user, password)

        val merge = NoteSync.mergeNotebook(
            local = localNotebook,
            remote = remoteNotebook,
            timestamp = System.currentTimeMillis()
        )
        // 本機存在時更新同一筆（沿用本機 id）；只有遠端時使用 mergeNotebook 給的 id = 0（新增）。
        val merged = merge.merged?.copy(id = localNotebook?.id ?: 0L)

        val plan = when {
            merged == null -> NoteSyncPlan(
                toInsert = emptyList(),
                toUpdate = emptyList(),
                localKept = 0
            )
            localNotebook == null -> NoteSyncPlan(
                toInsert = listOf(merged),
                toUpdate = emptyList(),
                localKept = 0
            )
            merged == localNotebook -> NoteSyncPlan(
                toInsert = emptyList(),
                toUpdate = emptyList(),
                localKept = 1
            )
            else -> NoteSyncPlan(
                toInsert = emptyList(),
                toUpdate = listOf(merged),
                localKept = 0
            )
        }
        // 先套用合併結果到本機（含追加的衝突副本頁），再上傳同一份合併結果。
        plan.toInsert.forEach { repository.addNote(it) }
        plan.toUpdate.forEach { repository.updateNote(it) }

        // 上傳合併後的完整內容（winner 內容 + 追加的衝突副本頁；沒有任何筆記本時為空清單）。
        val mergedSnapshot = listOfNotNull(merged)
        webDav.upload(
            baseUrl, user, password, REMOTE_FILE,
            NoteSync.toJson(mergedSnapshot).toByteArray(Charsets.UTF_8)
        ).getOrThrow()
        return plan to mergedSnapshot
    }

    /**
     * 下載遠端同步檔並只留下筆記本筆記（同標題重複時取 `updatedAt` 最新者，相同時取先出現的）。
     * 只有 HTTP 404 視為「遠端還沒有同步檔」（沒有筆記本，之後會建立）；
     * 網路錯誤、權限錯誤或其他 HTTP 狀態都直接失敗；JSON 損毀由 [NoteSync.fromJson] 丟出例外。
     */
    private suspend fun downloadRemoteNotebook(
        baseUrl: String,
        user: String,
        password: String
    ): Note? {
        val remoteBytes = try {
            webDav.download(baseUrl, user, password, REMOTE_FILE).getOrThrow()
        } catch (t: Throwable) {
            if ((t as? WebDavHttpException)?.isNotFound == true) return null
            throw t
        }
        return NoteSync.fromJson(String(remoteBytes, Charsets.UTF_8))
            .filter { it.title == NotePager.NOTEBOOK_TITLE }
            .maxByOrNull { it.updatedAt }
    }

    companion object {
        const val REMOTE_FILE = "sparck_notes.json"
    }
}
