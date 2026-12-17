package com.spcrk.app.domain.note

import com.spcrk.app.data.Note
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 筆記同步的合併計畫（純 Kotlin，可單元測試）。 */
data class NoteSyncPlan(
    val toInsert: List<Note>,
    val toUpdate: List<Note>,
    val localKept: Int
) {
    val changed: Boolean get() = toInsert.isNotEmpty() || toUpdate.isNotEmpty()
}

/** 遠端同步快照不是有效 JSON 或格式不符（不可當成空清單，否則會覆蓋遠端內容）。 */
class NoteSyncFormatException(message: String) : IllegalArgumentException(message)

/**
 * 筆記本（單一 [Note]）的合併結果。
 *
 * [merged] 為 null 表示本機與遠端都沒有筆記本；[conflictAdded] 表示這次是否真的
 * 追加了「衝突副本」頁面（把落敗一方的內容保留下來）。
 */
data class NotebookMerge(
    val merged: Note?,
    val conflictAdded: Boolean
)

/**
 * 跨裝置筆記同步。
 *
 * 一般筆記（[merge]）：以**標題**配對，`updatedAt` 較新者勝出。
 * 規則：
 *  - 遠端同一標題可能重複出現：先依標題去重，只留 `updatedAt` 最新的一筆。
 *  - 同標題：遠端較新 → 更新本機（保留本機 id）；本機較新或相同 → 保留本機。
 *  - 只在本機：保留（不刪除）。
 *  - 只在遠端：插入新筆記。
 *  - 空標題以「（未命名）」視為同一組。
 *
 * 筆記本（[mergeNotebook]）：單一則 Note、內容是 [NotePager] 頁面；兩邊內容不同時
 * 不會丟棄落敗一方，而是把它的完整內容追加成新的「衝突副本」頁面。
 */
object NoteSync {

    private const val UNTITLED = "（未命名）"

    fun merge(local: List<Note>, remote: List<Note>): NoteSyncPlan {
        // 本機快照（NoteDao.getAll 已依 updatedAt DESC 排序）同標題取第一筆。
        val lookup = linkedMapOf<String, Note>()
        local.forEach { note -> lookup.putIfAbsent(key(note.title), note) }

        // 遠端先去重：同標題只保留 updatedAt 最新的一筆（相同時保留先出現的）。
        val remoteByTitle = linkedMapOf<String, Note>()
        remote.forEach { note ->
            val titleKey = key(note.title)
            val existing = remoteByTitle[titleKey]
            if (existing == null || note.updatedAt > existing.updatedAt) {
                remoteByTitle[titleKey] = note
            }
        }

        val inserts = mutableListOf<Note>()
        val updates = mutableListOf<Note>()

        for ((titleKey, remoteNote) in remoteByTitle) {
            val existing = lookup[titleKey]
            when {
                existing == null -> {
                    val inserted = remoteNote.copy(id = 0)
                    inserts += inserted
                    // 更新查表：後續（若還有）同標題項目以剛規劃插入的內容為基準，不會重複插入。
                    lookup[titleKey] = inserted
                }
                remoteNote.updatedAt > existing.updatedAt -> {
                    val updated = existing.copy(
                        content = remoteNote.content,
                        updatedAt = remoteNote.updatedAt,
                        createdAt = if (existing.createdAt > 0) existing.createdAt else remoteNote.createdAt
                    )
                    updates += updated
                    // 更新查表：避免後續較舊的重複項目又把內容改回去或重複更新。
                    lookup[titleKey] = updated
                }
                else -> Unit
            }
        }
        return NoteSyncPlan(
            toInsert = inserts,
            toUpdate = updates,
            localKept = local.size - updates.size
        )
    }

    /**
     * 合併計畫套用到本機後的完整清單（供上傳合併結果用）：
     * 本機筆記套用更新（以 id 對應），再加上遠端新增的筆記。
     */
    fun mergedSnapshot(local: List<Note>, plan: NoteSyncPlan): List<Note> {
        val updatesById = plan.toUpdate.associateBy { it.id }
        return local.map { localNote -> updatesById[localNote.id] ?: localNote } + plan.toInsert
    }

    /** 衝突副本頁標題行前綴（後面接 `來自本機／來自遠端 · yyyy-MM-dd HH:mm】`）。 */
    private const val CONFLICT_LABEL_PREFIX = "【衝突副本 · 來自"
    private val CONFLICT_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** 要放進衝突副本頁的完整內容：標題行（含來源與時間）＋落敗一方的原始內容。 */
    private fun conflictPageText(
        loserContent: String,
        loserIsRemote: Boolean,
        timestamp: Long,
        zone: ZoneId
    ): String {
        val time = Instant.ofEpochMilli(timestamp).atZone(zone).format(CONFLICT_TIME_FORMAT)
        val source = if (loserIsRemote) "來自遠端" else "來自本機"
        return "【衝突副本 · $source · $time】\n$loserContent"
    }

    /** winner 是否已有一頁正是這個 loser 的衝突副本（頁首後的內容等於 loser.content）。 */
    private fun hasConflictCopyOf(winnerPages: Set<String>, loserContent: String): Boolean =
        winnerPages.any { page ->
            page.startsWith(CONFLICT_LABEL_PREFIX) &&
                // NotePager.appendPage 會 trim 頁面內容；比對時兩邊都 trim，
                // 否則 loser 結尾有換行/空白時每次重試都無法辨識、會重複追加衝突頁。
                page.substringAfter('\n', "").trim() == loserContent.trim()
        }

    /**
     * 合併「筆記本」這一則筆記（內容為 [NotePager] 頁面），且**不丟棄任何一方的內容**：
     *  - 只有一邊 → 直接取那一邊（只有遠端時 id 設為 0，交給資料庫新增）。
     *  - 兩邊都有且內容（trim 後）相同 → 沒有衝突，採 winner（`updatedAt` 較新者；
     *    相同時本機勝）。
     *  - 兩邊內容不同 → 保留 winner 的內容，把 loser 的完整內容用 [NotePager.appendPage]
     *    追加成新的一頁「衝突副本」（頁面內容中像頁碼標記的行由 NotePager 負責轉義）。
     *  - 重複避免：loser 是空白、loser 的每一頁都已出現在 winner 的頁面中，或 winner 已有
     *    一頁正是這個 loser 的衝突副本（頁首後內容等於 loser.content）時，不再追加衝突頁
     *    （避免上傳失敗／部分同步後下一次合併又重複追加）。
     *
     * 回傳的 Note：本機存在時沿用本機的 id 與 createdAt（讓 `repository.updateNote`
     * 能對到同一筆）；標題／內容／updatedAt 取 winner。有追加衝突頁時 updatedAt 設為
     * `max(timestamp, winner.updatedAt)`（裝置時鐘落後於 winner 時仍讓合併結果更新，
     * 避免上傳失敗重試時又由遠端勝出、重複追加衝突頁），否則維持 winner.updatedAt。
     *
     * @param timestamp 衝突頁的時間戳（頁碼標記、衝突標題時間與 updatedAt 都用它）
     */
    fun mergeNotebook(
        local: Note?,
        remote: Note?,
        timestamp: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): NotebookMerge {
        if (local == null) {
            val onlyRemote = remote
                ?: return NotebookMerge(merged = null, conflictAdded = false)
            // 遠端筆記的 id 是別的裝置的資料庫 id，插入本機時必須清除。
            return NotebookMerge(merged = onlyRemote.copy(id = 0), conflictAdded = false)
        }
        if (remote == null) {
            return NotebookMerge(merged = local, conflictAdded = false)
        }

        // 只有遠端嚴格較新才由遠端勝出；相同時間本機勝。
        val remoteWins = remote.updatedAt > local.updatedAt
        val winner = if (remoteWins) remote else local
        val loser = if (remoteWins) local else remote

        // 本機存在時一律沿用本機的 id 與 createdAt；標題、內容、更新時間跟隨 winner。
        val resolved = local.copy(
            title = winner.title,
            content = winner.content,
            updatedAt = winner.updatedAt
        )
        if (winner.content.trim() == loser.content.trim()) {
            return NotebookMerge(merged = resolved, conflictAdded = false)
        }

        val winnerPages = NotePager.pages(winner.content).toSet()
        val loserPages = NotePager.pages(loser.content)
        // loser 空白（沒有任何頁面）→ 沒有值得保留的內容；loser 的每一頁都已存在於
        // winner 的頁面中，或 winner 已有一頁是這個 loser 的衝突副本（本機勝出、追加衝突頁後
        // 上傳失敗，下一次合併又看到遠端舊內容）→ 不重複追加。
        if (loserPages.isEmpty() ||
            loserPages.all { page -> page in winnerPages } ||
            hasConflictCopyOf(winnerPages, loser.content)
        ) {
            return NotebookMerge(merged = resolved, conflictAdded = false)
        }

        val mergedContent = NotePager.appendPage(
            content = winner.content,
            pageText = conflictPageText(
                loserContent = loser.content,
                loserIsRemote = !remoteWins,
                timestamp = timestamp,
                zone = zone
            ),
            timestamp = timestamp,
            zone = zone
        )
        // appendPage 在頁數已達上限時會拒絕追加：只有真的多出頁面才算保留了衝突內容。
        if (mergedContent == winner.content) {
            return NotebookMerge(merged = resolved, conflictAdded = false)
        }
        return NotebookMerge(
            merged = resolved.copy(content = mergedContent, updatedAt = maxOf(timestamp, winner.updatedAt)),
            conflictAdded = true
        )
    }

    fun toJson(notes: List<Note>): String {
        val array = JSONArray()
        notes.forEach { note ->
            array.put(
                JSONObject()
                    .put("title", note.title)
                    .put("content", note.content)
                    .put("createdAt", note.createdAt)
                    .put("updatedAt", note.updatedAt)
            )
        }
        return JSONObject()
            .put("version", 1)
            .put("notes", array)
            .toString()
    }

    /**
     * 嚴格解析遠端快照：JSON 無效、缺少 `notes` 陣列、或陣列元素不是物件時丟出
     * [NoteSyncFormatException]。呼叫端必須把它當成錯誤回報（不可視為空清單而覆寫遠端）。
     */
    fun fromJson(json: String): List<Note> {
        val root = try {
            JSONObject(json)
        } catch (t: Throwable) {
            throw NoteSyncFormatException("筆記同步檔不是有效的 JSON（可能已損毀）")
        }
        if (!root.has("notes")) {
            throw NoteSyncFormatException("筆記同步檔格式錯誤：缺少 notes 陣列")
        }
        val array = root.optJSONArray("notes")
            ?: throw NoteSyncFormatException("筆記同步檔格式錯誤：notes 不是陣列")
        val result = ArrayList<Note>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)
                ?: throw NoteSyncFormatException("筆記同步檔格式錯誤：第 ${index + 1} 筆不是物件")
            val title = item.optString("title", "")
            val content = item.optString("content", "")
            result += Note(
                title = title.ifBlank { UNTITLED },
                content = content,
                createdAt = item.optLong("createdAt", 0L),
                updatedAt = item.optLong("updatedAt", 0L)
            )
        }
        return result
    }

    private fun key(title: String): String = title.trim().ifBlank { UNTITLED }
}
