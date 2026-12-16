package com.spcrk.app.domain.note

import com.spcrk.app.data.Note
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteSyncTest {

    private fun note(title: String, content: String, updatedAt: Long, id: Long = 0) =
        Note(id = id, title = title, content = content, createdAt = 1L, updatedAt = updatedAt)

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
}
