package com.spcrk.app.domain.note

import com.spcrk.app.data.Note
import org.json.JSONArray
import org.json.JSONObject

/** 筆記同步的合併計畫（純 Kotlin，可單元測試）。 */
data class NoteSyncPlan(
    val toInsert: List<Note>,
    val toUpdate: List<Note>,
    val localKept: Int
) {
    val changed: Boolean get() = toInsert.isNotEmpty() || toUpdate.isNotEmpty()
}

/**
 * 跨裝置筆記同步：以**標題**配對，`updatedAt` 較新者勝出。
 *
 * 規則：
 *  - 同標題：遠端較新 → 更新本機（保留本機 id）；本機較新或相同 → 保留本機。
 *  - 只在本機：保留（不上傳、不刪除）。
 *  - 只在遠端：插入新筆記。
 *  - 空標題以「（未命名）」視為同一組。
 */
object NoteSync {

    private const val UNTITLED = "（未命名）"

    fun merge(local: List<Note>, remote: List<Note>): NoteSyncPlan {
        val localByTitle = linkedMapOf<String, Note>()
        local.forEach { note -> localByTitle.putIfAbsent(key(note.title), note) }
        val inserts = mutableListOf<Note>()
        val updates = mutableListOf<Note>()

        for (remoteNote in remote) {
            val existing = localByTitle[key(remoteNote.title)]
            when {
                existing == null -> inserts += remoteNote.copy(id = 0)
                remoteNote.updatedAt > existing.updatedAt -> updates += existing.copy(
                    content = remoteNote.content,
                    updatedAt = remoteNote.updatedAt,
                    createdAt = if (existing.createdAt > 0) existing.createdAt else remoteNote.createdAt
                )
                else -> Unit
            }
        }
        return NoteSyncPlan(
            toInsert = inserts,
            toUpdate = updates,
            localKept = local.size - updates.size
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

    /** 解析遠端快照；格式錯誤回空清單（呼叫端視為沒有可同步內容）。 */
    fun fromJson(json: String): List<Note> = runCatching {
        val root = JSONObject(json)
        val array = root.optJSONArray("notes") ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val title = item.optString("title", "")
            val content = item.optString("content", "")
            Note(
                title = title.ifBlank { UNTITLED },
                content = content,
                createdAt = item.optLong("createdAt", 0L),
                updatedAt = item.optLong("updatedAt", 0L)
            )
        }
    }.getOrDefault(emptyList())

    private fun key(title: String): String = title.trim().ifBlank { UNTITLED }
}
