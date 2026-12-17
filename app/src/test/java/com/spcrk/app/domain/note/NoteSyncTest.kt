package com.spcrk.app.domain.note

import com.spcrk.app.data.Note
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

class NoteSyncTest {

    private val conflictTimestamp = 1_700_000_000_000L // 2023-11-14 22:13 UTC
    private val utc = ZoneOffset.UTC

    private fun note(
        title: String,
        content: String,
        updatedAt: Long,
        id: Long = 0,
        createdAt: Long = 1L
    ) = Note(id = id, title = title, content = content, createdAt = createdAt, updatedAt = updatedAt)

    private fun conflictBody(
        loserContent: String,
        source: String,
        time: String = "2023-11-14 22:13"
    ) = "【衝突副本 · $source · $time】\n$loserContent"

    @Test
    fun `remote newer wins and keeps local id`() {
        val local = listOf(note("A", "local", 10, id = 7))
        val remote = listOf(note("A", "remote", 20))
        val plan = NoteSync.merge(local, remote)
        assertEquals(1, plan.toUpdate.size)
        assertEquals(7L, plan.toUpdate.single().id)
        assertEquals("remote", plan.toUpdate.single().content)
        assertTrue(plan.toInsert.isEmpty())
    }

    @Test
    fun `local newer is kept`() {
        val plan = NoteSync.merge(listOf(note("A", "local", 30)), listOf(note("A", "remote", 20)))
        assertFalse(plan.changed)
        assertEquals(1, plan.localKept)
    }

    @Test
    fun `remote only notes are inserted with fresh id`() {
        val plan = NoteSync.merge(emptyList(), listOf(note("B", "new", 5, id = 99)))
        assertEquals(1, plan.toInsert.size)
        assertEquals(0L, plan.toInsert.single().id)
        assertEquals("B", plan.toInsert.single().title)
    }

    @Test
    fun `local only notes are untouched`() {
        val plan = NoteSync.merge(listOf(note("Local", "x", 1)), emptyList())
        assertFalse(plan.changed)
        assertEquals(1, plan.localKept)
    }

    @Test
    fun `titles are trimmed and blank maps to untitled`() {
        val plan = NoteSync.merge(
            listOf(note("  A  ", "local", 10)),
            listOf(note("A", "remote", 20))
        )
        assertEquals(1, plan.toUpdate.size)

        val blank = NoteSync.merge(listOf(note("", "local", 10)), listOf(note("", "remote", 20)))
        assertEquals(1, blank.toUpdate.size)
    }

    @Test
    fun `duplicate remote titles are deduped keeping newest content`() {
        val remote = listOf(
            note("A", "old", 10),
            note("A", "newest", 30),
            note("A", "middle", 20)
        )
        val insertPlan = NoteSync.merge(emptyList(), remote)
        assertEquals(1, insertPlan.toInsert.size)
        assertEquals("newest", insertPlan.toInsert.single().content)
        assertEquals(30L, insertPlan.toInsert.single().updatedAt)

        // 本機比其中一筆新、但比最新那筆舊：只能更新一次，且內容是最新的。
        val updatePlan = NoteSync.merge(listOf(note("A", "local", 15, id = 5)), remote)
        assertEquals(1, updatePlan.toUpdate.size)
        assertEquals(5L, updatePlan.toUpdate.single().id)
        assertEquals("newest", updatePlan.toUpdate.single().content)
        assertTrue(updatePlan.toInsert.isEmpty())

        // 最新那筆先出現、較舊的重複項目在後：不能被較舊的改回去，也不能重複更新。
        val regressPlan = NoteSync.merge(
            listOf(note("A", "local", 5, id = 5)),
            listOf(note("A", "newest", 30), note("A", "older", 10))
        )
        assertEquals(1, regressPlan.toUpdate.size)
        assertEquals("newest", regressPlan.toUpdate.single().content)
        assertEquals(30L, regressPlan.toUpdate.single().updatedAt)
    }

    @Test
    fun `duplicate remote titles of remote-only notes insert only once`() {
        val plan = NoteSync.merge(
            emptyList(),
            listOf(note("B", "first", 10, id = 9), note("B", "second", 20, id = 8), note("C", "c", 5))
        )
        assertEquals(2, plan.toInsert.size)
        assertEquals(setOf("B", "C"), plan.toInsert.map { it.title }.toSet())
        assertEquals("second", plan.toInsert.first { it.title == "B" }.content)
        assertTrue(plan.toInsert.all { it.id == 0L })
    }

    @Test
    fun `merged snapshot applies plan to local and adds inserts`() {
        val local = listOf(note("A", "local", 10, id = 7), note("Local", "only", 3, id = 8))
        val plan = NoteSync.merge(local, listOf(note("A", "remote", 20), note("B", "new", 5)))
        val merged = NoteSync.mergedSnapshot(local, plan)
        assertEquals(3, merged.size)
        assertEquals("remote", merged.first { it.id == 7L }.content)
        assertEquals("only", merged.first { it.id == 8L }.content)
        assertEquals("new", merged.first { it.title == "B" }.content)
    }

    @Test
    fun `json round trip keeps fields`() {
        val notes = listOf(note("標題", "內容\n第二行", 123))
        val decoded = NoteSync.fromJson(NoteSync.toJson(notes))
        assertEquals(1, decoded.size)
        assertEquals("標題", decoded.single().title)
        assertEquals("內容\n第二行", decoded.single().content)
        assertEquals(123L, decoded.single().updatedAt)
    }

    @Test
    fun `valid empty notes array decodes to empty list`() {
        assertTrue(NoteSync.fromJson("""{"version":1,"notes":[]}""").isEmpty())
    }

    @Test
    fun `malformed json throws instead of decoding to empty list`() {
        assertThrows(NoteSyncFormatException::class.java) { NoteSync.fromJson("not json") }
        assertThrows(NoteSyncFormatException::class.java) { NoteSync.fromJson("") }
        assertThrows(NoteSyncFormatException::class.java) { NoteSync.fromJson("<html>login</html>") }
        assertThrows(NoteSyncFormatException::class.java) { NoteSync.fromJson("[]") }
    }

    @Test
    fun `json with missing or wrong notes field throws`() {
        assertThrows(NoteSyncFormatException::class.java) { NoteSync.fromJson("{}") }
        assertThrows(NoteSyncFormatException::class.java) { NoteSync.fromJson("""{"version":1}""") }
        assertThrows(NoteSyncFormatException::class.java) { NoteSync.fromJson("""{"notes":"oops"}""") }
        assertThrows(NoteSyncFormatException::class.java) { NoteSync.fromJson("""{"notes":[1,2,3]}""") }
    }

    // ---- 筆記本合併（mergeNotebook）：衝突時保留落敗一方內容 ----

    @Test
    fun `mergeNotebook handles missing sides`() {
        val remote = Note(id = 99, title = "筆記", content = "遠端內容", createdAt = 20, updatedAt = 30)
        val remoteOnly = NoteSync.mergeNotebook(null, remote, conflictTimestamp, utc)
        assertFalse(remoteOnly.conflictAdded)
        assertEquals(remote.copy(id = 0), remoteOnly.merged)

        val local = Note(id = 7, title = "筆記", content = "本機內容", createdAt = 5, updatedAt = 10)
        val localOnly = NoteSync.mergeNotebook(local, null, conflictTimestamp, utc)
        assertFalse(localOnly.conflictAdded)
        assertEquals(local, localOnly.merged)

        val none = NoteSync.mergeNotebook(null, null, conflictTimestamp, utc)
        assertFalse(none.conflictAdded)
        assertNull(none.merged)
    }

    @Test
    fun `mergeNotebook local newer wins and preserves remote content as a conflict page`() {
        val localContent = NotePager.appendPage("", "本機頁面", 1_000L, utc)
        val local = Note(id = 7, title = "筆記", content = localContent, createdAt = 5, updatedAt = 2_000)
        val remoteContent = "遠端舊內容"
        val remote = Note(id = 0, title = "筆記", content = remoteContent, createdAt = 6, updatedAt = 1_000)

        val result = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)

        assertTrue(result.conflictAdded)
        val merged = result.merged!!
        assertEquals(7L, merged.id)
        assertEquals(5L, merged.createdAt)
        assertEquals("筆記", merged.title)
        assertEquals(conflictTimestamp, merged.updatedAt)
        assertTrue(merged.content.startsWith(localContent))
        assertEquals(listOf("本機頁面", conflictBody(remoteContent, "來自遠端")), NotePager.pages(merged.content))
    }

    @Test
    fun `mergeNotebook remote newer wins and preserves local content as a conflict page`() {
        val local = Note(id = 7, title = "筆記", content = "本機內容", createdAt = 5, updatedAt = 1_000)
        val remoteContent = NotePager.appendPage("", "遠端新頁面", 2_000L, utc)
        val remote = Note(id = 0, title = "筆記", content = remoteContent, createdAt = 6, updatedAt = 2_000)

        val result = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)

        assertTrue(result.conflictAdded)
        val merged = result.merged!!
        assertEquals(7L, merged.id)
        assertEquals(5L, merged.createdAt)
        assertEquals(conflictTimestamp, merged.updatedAt)
        assertTrue(merged.content.startsWith(remoteContent))
        assertEquals(listOf("遠端新頁面", conflictBody("本機內容", "來自本機")), NotePager.pages(merged.content))
    }

    @Test
    fun `mergeNotebook equal content produces no conflict page`() {
        val content = NotePager.appendPage("", "相同頁面", 1_000L, utc)
        val localNewer = Note(id = 7, title = "筆記", content = content, createdAt = 5, updatedAt = 3_000)
        val remoteOlder = Note(id = 0, title = "筆記", content = content, createdAt = 6, updatedAt = 2_000)

        val localWins = NoteSync.mergeNotebook(localNewer, remoteOlder, conflictTimestamp, utc)
        assertFalse(localWins.conflictAdded)
        assertEquals(localNewer, localWins.merged)
        assertEquals(listOf("相同頁面"), NotePager.pages(localWins.merged!!.content))

        val remoteNewer = remoteOlder.copy(content = content, updatedAt = 4_000)
        val remoteWins = NoteSync.mergeNotebook(localNewer, remoteNewer, conflictTimestamp, utc)
        assertFalse(remoteWins.conflictAdded)
        val merged = remoteWins.merged!!
        assertEquals(7L, merged.id)
        assertEquals(5L, merged.createdAt)
        assertEquals(content, merged.content)
        assertEquals(4_000L, merged.updatedAt)
        assertEquals(listOf("相同頁面"), NotePager.pages(merged.content))
    }

    @Test
    fun `mergeNotebook trimmed-equal content produces no conflict page and keeps winner content`() {
        val local = Note(id = 7, title = "筆記", content = "相同內容  \n", createdAt = 5, updatedAt = 3_000)
        val remoteOlder = Note(id = 0, title = "筆記", content = "相同內容", createdAt = 6, updatedAt = 2_000)

        val localWins = NoteSync.mergeNotebook(local, remoteOlder, conflictTimestamp, utc)
        assertFalse(localWins.conflictAdded)
        assertEquals(local, localWins.merged)

        val remoteNewer = Note(id = 0, title = "筆記", content = "  相同內容\n", createdAt = 6, updatedAt = 4_000)
        val remoteWins = NoteSync.mergeNotebook(local, remoteNewer, conflictTimestamp, utc)
        assertFalse(remoteWins.conflictAdded)
        val merged = remoteWins.merged!!
        assertEquals(7L, merged.id)
        assertEquals(5L, merged.createdAt)
        assertEquals("  相同內容\n", merged.content)
        assertEquals(4_000L, merged.updatedAt)
        assertEquals(listOf("相同內容"), NotePager.pages(merged.content))
    }

    @Test
    fun `mergeNotebook tie keeps local as winner and preserves remote`() {
        val local = Note(id = 7, title = "筆記", content = "本機內容", createdAt = 5, updatedAt = 2_000)
        val remote = Note(id = 0, title = "筆記", content = "遠端內容", createdAt = 6, updatedAt = 2_000)

        val result = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)

        assertTrue(result.conflictAdded)
        val merged = result.merged!!
        assertEquals(7L, merged.id)
        // winner 是舊版無標記內容，追加衝突頁時 NotePager 會先把它正規化為第 1 頁。
        assertEquals(listOf("本機內容", conflictBody("遠端內容", "來自遠端")), NotePager.pages(merged.content))
    }

    @Test
    fun `mergeNotebook does not append a conflict page when all loser pages already exist in winner`() {
        val winnerContent = NotePager.appendPage(
            NotePager.appendPage(
                NotePager.appendPage("", "甲", 1_000L, utc),
                "乙",
                1_001L,
                utc
            ),
            "丙",
            1_002L,
            utc
        )
        val loserContent = NotePager.appendPage(
            NotePager.appendPage("", "甲", 900L, utc),
            "乙",
            901L,
            utc
        )
        val local = Note(id = 7, title = "筆記", content = winnerContent, createdAt = 5, updatedAt = 5_000)
        val remote = Note(id = 0, title = "筆記", content = loserContent, createdAt = 6, updatedAt = 4_000)

        val result = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)

        assertFalse(result.conflictAdded)
        assertEquals(local, result.merged)
        assertEquals(3, NotePager.pageCount(result.merged!!.content))
    }

    @Test
    fun `mergeNotebook does not duplicate conflict page after merged result becomes local winner`() {
        val originalLocal = Note(
            id = 7,
            title = "筆記",
            content = NotePager.appendPage("", "本機舊頁", 1_000L, utc),
            createdAt = 5,
            updatedAt = 1_000
        )
        val remote = Note(
            id = 0,
            title = "筆記",
            content = NotePager.appendPage("", "遠端新頁", 2_000L, utc),
            createdAt = 6,
            updatedAt = 2_000
        )

        val first = NoteSync.mergeNotebook(originalLocal, remote, conflictTimestamp, utc)
        assertTrue(first.conflictAdded)
        val merged = first.merged!!
        assertEquals(2, NotePager.pageCount(merged.content))

        // 模擬上傳失敗／部分同步：遠端仍是合併前的內容，本機已套用合併結果（updatedAt 較新）。
        val second = NoteSync.mergeNotebook(merged, remote, conflictTimestamp + 60_000L, utc)
        assertFalse(second.conflictAdded)
        assertEquals(merged, second.merged)
        // 衝突副本保存的是 loser 的完整原始內容（含頁碼標記），不是只有單頁 body。
        assertEquals(
            listOf("遠端新頁", conflictBody(originalLocal.content, "來自本機")),
            NotePager.pages(second.merged!!.content)
        )
    }

    @Test
    fun `mergeNotebook after merged result is uploaded the next sync adds no new conflict`() {
        val local = Note(
            id = 7,
            title = "筆記",
            content = NotePager.appendPage("", "本機頁面", 1_000L, utc),
            createdAt = 5,
            updatedAt = 1_000
        )
        val remote = Note(
            id = 0,
            title = "筆記",
            content = NotePager.appendPage("", "遠端頁面", 2_000L, utc),
            createdAt = 6,
            updatedAt = 2_000
        )

        val first = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)
        assertTrue(first.conflictAdded)
        val merged = first.merged!!
        val uploadedRemote = Note(
            id = 0,
            title = merged.title,
            content = merged.content,
            createdAt = 6,
            updatedAt = merged.updatedAt
        )

        val second = NoteSync.mergeNotebook(merged, uploadedRemote, conflictTimestamp + 60_000L, utc)

        assertFalse(second.conflictAdded)
        assertEquals(merged, second.merged)
        assertEquals(2, NotePager.pageCount(second.merged!!.content))
    }

    @Test
    fun `mergeNotebook conflict page with marker-like lines survives page round-trip`() {
        val local = Note(
            id = 7,
            title = "筆記",
            content = NotePager.appendPage("", "本機頁面", 1_000L, utc),
            createdAt = 5,
            updatedAt = 3_000
        )
        val markerLike = "--- 第 9 頁 · 2026-01-01 00:00 ---"
        val escapedMarkerLike = "\\--- 第 9 頁 · 2026-01-01 00:00 ---"
        val loserContent = "前一行\n$markerLike\n$escapedMarkerLike\n後一行"
        val remote = Note(id = 0, title = "筆記", content = loserContent, createdAt = 6, updatedAt = 1_000)

        val result = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)

        assertTrue(result.conflictAdded)
        val merged = result.merged!!
        assertEquals(2, NotePager.pageCount(merged.content))
        assertEquals(listOf("本機頁面", conflictBody(loserContent, "來自遠端")), NotePager.pages(merged.content))
    }

    @Test
    fun `mergeNotebook blank loser adds no conflict page`() {
        val local = Note(
            id = 7,
            title = "筆記",
            content = NotePager.appendPage("", "本機頁面", 1_000L, utc),
            createdAt = 5,
            updatedAt = 3_000
        )
        for (blank in listOf("", "   ", " \n ")) {
            val remote = Note(id = 0, title = "筆記", content = blank, createdAt = 6, updatedAt = 1_000)
            val result = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)
            assertFalse("blank remote must not create a conflict page: '$blank'", result.conflictAdded)
            assertEquals(local, result.merged)
            assertEquals(1, NotePager.pageCount(result.merged!!.content))
        }
    }

    @Test
    fun `mergeNotebook blank winner still preserves non-blank loser`() {
        val local = Note(id = 7, title = "筆記", content = "本機內容", createdAt = 5, updatedAt = 1_000)
        val remote = Note(id = 0, title = "筆記", content = "   ", createdAt = 6, updatedAt = 2_000)

        val result = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)

        assertTrue(result.conflictAdded)
        val merged = result.merged!!
        assertEquals(7L, merged.id)
        assertEquals(conflictTimestamp, merged.updatedAt)
        assertEquals(listOf(conflictBody("本機內容", "來自本機")), NotePager.pages(merged.content))
    }

    @Test
    fun `mergeNotebook formats conflict time in the given zone`() {
        val local = Note(id = 7, title = "筆記", content = "本機內容", createdAt = 5, updatedAt = 3_000)
        val remote = Note(id = 0, title = "筆記", content = "遠端內容", createdAt = 6, updatedAt = 1_000)

        val result = NoteSync.mergeNotebook(local, remote, conflictTimestamp, ZoneId.of("Asia/Taipei"))

        assertTrue(result.conflictAdded)
        assertEquals(
            listOf("本機內容", "【衝突副本 · 來自遠端 · 2023-11-15 06:13】\n遠端內容"),
            NotePager.pages(result.merged!!.content)
        )
    }

    @Test
    fun `mergeNotebook local winner does not duplicate conflict page after failed upload retry`() {
        val local = Note(id = 7, title = "筆記", content = "本機新內容", createdAt = 5, updatedAt = 3_000)
        val remote = Note(id = 0, title = "筆記", content = "遠端舊內容", createdAt = 6, updatedAt = 1_000)

        val first = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)
        assertTrue(first.conflictAdded)
        val merged = first.merged!!
        assertEquals(
            listOf("本機新內容", conflictBody("遠端舊內容", "來自遠端")),
            NotePager.pages(merged.content)
        )

        // 模擬上傳失敗：遠端仍是舊內容；本機已含衝突頁且較新 → 重試不得再追加一次
        val retry = NoteSync.mergeNotebook(merged, remote, conflictTimestamp + 60_000L, utc)
        assertFalse(retry.conflictAdded)
        assertEquals(merged, retry.merged)
        assertEquals(2, NotePager.pageCount(retry.merged!!.content))
    }

    @Test
    fun `mergeNotebook retry sees conflict copy even when loser had trailing whitespace`() {
        val local = Note(id = 7, title = "筆記", content = "本機新內容", createdAt = 5, updatedAt = 3_000)
        val remote = Note(id = 0, title = "筆記", content = "遠端舊內容\n", createdAt = 6, updatedAt = 1_000)

        val first = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)
        assertTrue(first.conflictAdded)
        val merged = first.merged!!

        val retry = NoteSync.mergeNotebook(merged, remote, conflictTimestamp + 60_000L, utc)
        assertFalse(retry.conflictAdded)
        assertEquals(2, NotePager.pageCount(retry.merged!!.content))
    }

    @Test
    fun `mergeNotebook clock skew keeps merged note newer than winner`() {
        val local = Note(
            id = 7,
            title = "筆記",
            content = "本機內容",
            createdAt = 5,
            updatedAt = conflictTimestamp + 5_000L
        )
        val remote = Note(id = 0, title = "筆記", content = "遠端內容", createdAt = 6, updatedAt = 1_000)

        val result = NoteSync.mergeNotebook(local, remote, conflictTimestamp, utc)

        assertTrue(result.conflictAdded)
        assertEquals(conflictTimestamp + 5_000L, result.merged!!.updatedAt)
    }
}
