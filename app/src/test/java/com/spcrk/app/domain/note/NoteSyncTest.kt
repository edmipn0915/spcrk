package com.spcrk.app.domain.note

import com.spcrk.app.data.Note
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `json round trip keeps fields`() {
        val notes = listOf(note("標題", "內容\n第二行", 123))
        val decoded = NoteSync.fromJson(NoteSync.toJson(notes))
        assertEquals(1, decoded.size)
        assertEquals("標題", decoded.single().title)
        assertEquals("內容\n第二行", decoded.single().content)
        assertEquals(123L, decoded.single().updatedAt)
    }

    @Test
    fun `broken json decodes to empty list`() {
        assertTrue(NoteSync.fromJson("not json").isEmpty())
        assertTrue(NoteSync.fromJson("{}").isEmpty())
    }
}
