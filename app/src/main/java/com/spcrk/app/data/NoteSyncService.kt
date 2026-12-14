package com.spcrk.app.data

import com.spcrk.app.domain.note.NoteSync
import com.spcrk.app.domain.note.NoteSyncPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * WebDAV 筆記同步（重用 [WebDavClient] 與既有 WebDAV 設定）。
 *
 * 遠端固定存 `sparck_notes.json`；同步 = 下載 → 以標題合併（較新者勝）→ 寫回本機。
 */
class NoteSyncService(
    private val repository: Repository,
    private val webDav: WebDavClient = WebDavClient()
) {

    suspend fun upload(baseUrl: String, user: String, password: String): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val notes = repository.getAllNotes().first()
                webDav.upload(
                    baseUrl, user, password, REMOTE_FILE,
                    NoteSync.toJson(notes).toByteArray(Charsets.UTF_8)
                ).getOrThrow()
                notes.size
            }
        }

    suspend fun sync(baseUrl: String, user: String, password: String): Result<NoteSyncPlan> =
        withContext(Dispatchers.IO) {
            runCatching {
                val local = repository.getAllNotes().first()
                val remoteBytes = webDav.download(baseUrl, user, password, REMOTE_FILE).getOrThrow()
                val remote = NoteSync.fromJson(String(remoteBytes, Charsets.UTF_8))
                val plan = NoteSync.merge(local, remote)
                plan.toInsert.forEach { repository.addNote(it) }
                plan.toUpdate.forEach { repository.updateNote(it) }
                plan
            }
        }

    companion object {
        const val REMOTE_FILE = "sparck_notes.json"
    }
}
