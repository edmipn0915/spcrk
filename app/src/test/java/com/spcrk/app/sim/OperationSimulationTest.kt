package com.spcrk.app.sim

import com.spcrk.app.data.Note
import com.spcrk.app.domain.note.NotePager
import com.spcrk.app.domain.note.NoteSync
import com.spcrk.app.domain.note.NotebookEngine
import com.spcrk.app.domain.note.NotebookStorage
import com.spcrk.app.domain.schedule.CronSchedule
import com.spcrk.app.media.GifEncoder
import com.spcrk.app.media.GifPalette
import com.spcrk.app.media.GifPlan
import com.spcrk.app.media.GifReader
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 操作模擬情境測試：用與 App 相同的純 Kotlin 邏輯，重播使用者操作並檢查狀態。
 * 不需模擬器/裝置（`gradlew simulate` 可互動重播相同操作）。
 */
class OperationSimulationTest {

    private class MemoryStorage(var content: String? = null) : NotebookStorage {
        var saves = 0
        var clears = 0
        override suspend fun loadContent(): String? = content
        override suspend fun saveContent(content: String, timestamp: Long) {
            this.content = content
            saves++
        }
        override suspend fun clear() {
            content = null
            clears++
        }
    }

    @Test
    fun `notebook simulation covers add edit delete and empty state`() = runBlocking {
        var clock = 1_000L
        val storage = MemoryStorage()
        val engine = NotebookEngine(storage) {
            clock += 1_000L
            clock
        }

        assertTrue(engine.appendPage("第一頁"))
        assertTrue(engine.appendPage("第二頁"))
        assertTrue(engine.appendPage("第三頁"))
        assertEquals(3, NotePager.pageCount(storage.content!!))

        assertTrue(engine.updatePage(2, "改過的第二頁"))
        assertEquals(listOf("第一頁", "改過的第二頁", "第三頁"), NotePager.pages(storage.content!!))

        assertTrue(engine.deletePage(1))
        assertEquals(listOf("改過的第二頁", "第三頁"), NotePager.pages(storage.content!!))
        assertTrue(storage.content!!.contains("--- 第 2 頁 · "))

        assertFalse(engine.updatePage(9, "越界"))
        assertFalse(engine.appendPage("   "))
        assertTrue(engine.deletePage(1))
        assertTrue(engine.deletePage(1))
        assertNull(storage.content)
        assertTrue(storage.clears >= 1)
    }

    @Test
    fun `legacy unmarked notebook can be edited in simulation`() = runBlocking {
        val storage = MemoryStorage(content = "舊筆記")
        val engine = NotebookEngine(storage) { 5_000L }
        assertTrue(engine.updatePage(1, "改好的內容"))
        assertEquals(listOf("改好的內容"), NotePager.pages(storage.content!!))
        assertEquals(1, NotePager.pageCount(storage.content!!))
    }

    @Test
    fun `gif simulation decodes every frame with correct options`() {
        val width = 64
        val height = 36
        val fps = 5
        val frameCount = 4
        val encoder = GifEncoder(width, height, GifPlan.delayCentiseconds(fps), loop = true)
        val expected = ArrayList<IntArray>()
        repeat(frameCount) { index ->
            val pixels = IntArray(width * height) { GifPalette.colorAt(0) }
            for (x in index * 4 until index * 4 + 8) {
                for (y in 0 until height) pixels[y * width + (x % width)] = GifPalette.colorAt(200)
            }
            encoder.addFrame(pixels)
            expected += pixels
        }

        val decoded = GifReader.decode(encoder.toByteArray())
        assertEquals(width, decoded.width)
        assertEquals(height, decoded.height)
        assertEquals(frameCount, decoded.frames.size)
        assertTrue(decoded.loop)
        assertTrue(decoded.delaysCs.all { it == GifPlan.delayCentiseconds(fps) })
        decoded.frames.forEachIndexed { index, pixels ->
            assertArrayEquals("frame $index", expected[index], pixels)
        }
    }

    @Test
    fun `gif without loop flag decodes as non looping`() {
        val encoder = GifEncoder(8, 8, 20, loop = false)
        encoder.addFrame(IntArray(64) { GifPalette.colorAt(42) })
        val decoded = GifReader.decode(encoder.toByteArray())
        assertFalse(decoded.loop)
        assertEquals(1, decoded.frames.size)
        assertTrue(decoded.frames.single().all { it == GifPalette.colorAt(42) })
    }

    @Test
    fun `broken gif min code size is rejected`() {
        val encoder = GifEncoder(4, 4, 8)
        encoder.addFrame(IntArray(16) { GifPalette.colorAt(7) })
        val bytes = encoder.toByteArray()
        // 找到 Image Descriptor 後的 LZW 最小碼長 byte 並破壞它
        val marker = byteArrayOf(0x2C, 0x00, 0x00, 0x00, 0x00, 0x04, 0x00, 0x04, 0x00, 0x00)
        var at = -1
        outer@ for (i in 0..bytes.size - marker.size) {
            for (j in marker.indices) if (bytes[i + j] != marker[j]) continue@outer
            at = i
            break
        }
        assertTrue("image descriptor not found", at >= 0)
        val minCodeSizeAt = at + marker.size
        assertEquals(8, bytes[minCodeSizeAt].toInt() and 0xFF)
        bytes[minCodeSizeAt] = 33
        val error = runCatching { GifReader.decode(bytes) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `sync simulation updates newer remote notes and inserts new ones`() {
        val local = listOf(
            Note(id = 1, title = "A", content = "local", createdAt = 1, updatedAt = 10),
            Note(id = 2, title = "B", content = "local", createdAt = 1, updatedAt = 10)
        )
        val remote = listOf(
            Note(title = "A", content = "remote", createdAt = 1, updatedAt = 20),
            Note(title = "C", content = "new", createdAt = 1, updatedAt = 5)
        )
        val plan = NoteSync.merge(local, remote)
        assertEquals(1, plan.toUpdate.size)
        assertEquals("remote", plan.toUpdate.single().content)
        assertEquals(1L, plan.toUpdate.single().id)
        assertEquals(1, plan.toInsert.size)
        assertEquals("C", plan.toInsert.single().title)
        assertEquals(1, plan.localKept)
    }

    @Test
    fun `scheduler simulation yields expected next runs`() {
        val base = LocalDateTime.of(2026, 12, 16, 21, 0)
        assertEquals(LocalDateTime.of(2026, 12, 16, 21, 1), CronSchedule.nextRun("* * * * *", base))
        assertEquals(LocalDateTime.of(2026, 12, 17, 9, 0), CronSchedule.nextRun("0 9 * * *", base))
    }

    @Test
    fun `legacy notebook simulation preserves text through append edit and delete`() = runBlocking {
        val storage = MemoryStorage(content = "舊筆記內容")
        var clock = 10_000L
        val engine = NotebookEngine(storage) {
            clock += 1_000L
            clock
        }

        assertTrue(engine.appendPage("新的一頁"))
        assertEquals(listOf("舊筆記內容", "新的一頁"), NotePager.pages(storage.content!!))
        assertEquals(2, NotePager.pageCount(storage.content!!))

        assertTrue(engine.updatePage(1, "改過的舊筆記"))
        assertEquals(listOf("改過的舊筆記", "新的一頁"), NotePager.pages(storage.content!!))

        assertTrue(engine.deletePage(2))
        assertEquals(listOf("改過的舊筆記"), NotePager.pages(storage.content!!))

        assertTrue(engine.deletePage(1))
        assertNull(storage.content)
    }
}
