package com.spcrk.app.domain.note

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NotebookEngine 的併發安全測試：append/update/delete 與 exclusive 共用同一把鎖，
 * 多個協程同時操作時不能有「讀到舊內容 → 覆蓋別人」的 lost update。
 *
 * [YieldingStorage] 在讀寫時主動讓出執行緒，讓沒有鎖的實作更容易交錯而漏頁。
 */
class NotebookEngineTest {

    private class YieldingStorage(var content: String? = null) : NotebookStorage {
        var saves = 0
        var clears = 0

        override suspend fun loadContent(): String? {
            yield()
            return content
        }

        override suspend fun saveContent(content: String, timestamp: Long) {
            yield()
            this.content = content
            saves++
        }

        override suspend fun clear() {
            content = null
            clears++
        }
    }

    private fun clock(start: Long = 1_700_000_000_000L): () -> Long {
        val now = AtomicLong(start)
        return { now.addAndGet(60_000L) }
    }

    @Test
    fun `N concurrent appends do not lose pages`() = runTest {
        val storage = YieldingStorage()
        val engine = NotebookEngine(storage, clock())
        val count = 64

        coroutineScope {
            (1..count).map { i ->
                async(Dispatchers.Default) { engine.appendPage("page-$i") }
            }.awaitAll()
        }

        val content = storage.content ?: error("content missing")
        assertEquals(count, storage.saves)
        assertEquals(count, NotePager.pageCount(content))
        assertEquals(
            (1..count).map { "page-$it" }.toSet(),
            NotePager.pages(content).toSet()
        )
    }

    @Test
    fun `concurrent edits of different pages do not lose updates`() = runTest {
        val storage = YieldingStorage()
        val engine = NotebookEngine(storage, clock())
        repeat(5) { i -> assertTrue(engine.appendPage("p$i")) }

        coroutineScope {
            (1..5).map { page ->
                async(Dispatchers.Default) { engine.updatePage(page, "edited-$page") }
            }.awaitAll()
        }

        val pages = NotePager.pages(storage.content ?: error("content missing"))
        assertEquals(5, pages.size)
        assertEquals((1..5).map { "edited-$it" }.toSet(), pages.toSet())
    }

    @Test
    fun `exclusive serializes with appendPage`() = runTest {
        val storage = YieldingStorage()
        val engine = NotebookEngine(storage, clock())
        val total = 32

        coroutineScope {
            val appends = (1..total).map { i ->
                async(Dispatchers.Default) { engine.appendPage("page-$i") }
            }
            val exclusive = async(Dispatchers.Default) {
                engine.exclusive {
                    // 以引擎外的直接讀改寫模擬 ViewModel 的舊筆記合併；
                    // 必須和 appendPage 互斥，否則這裡會覆蓋掉同時進行的追加。
                    val existing = storage.loadContent() ?: ""
                    val merged = NotePager.appendPage(existing, "exclusive-page", 42L)
                    yield()
                    storage.saveContent(merged, 42L)
                    true
                }
            }
            appends.awaitAll()
            assertTrue(exclusive.await())
        }

        val pages = NotePager.pages(storage.content ?: error("content missing"))
        assertEquals(total + 1, pages.size)
        assertEquals(pages.size, pages.toSet().size)
        assertTrue("exclusive-page" in pages)
        (1..total).forEach { i -> assertTrue("page-$i" in pages) }
    }

    @Test
    fun `ignored operations return false and do not write`() = runBlocking {
        val storage = YieldingStorage()
        val engine = NotebookEngine(storage, clock())

        assertFalse(engine.appendPage("   "))
        assertFalse(engine.updatePage(1, "x"))
        assertFalse(engine.deletePage(1))
        assertEquals(0, storage.saves)
        assertNull(storage.content)

        assertTrue(engine.appendPage("第一頁"))
        assertTrue(engine.updatePage(1, "改過"))
        assertEquals(listOf("改過"), NotePager.pages(storage.content!!))
        // 越界、空白都不寫入
        val savesBefore = storage.saves
        assertFalse(engine.updatePage(2, "越界"))
        assertFalse(engine.updatePage(1, "  "))
        assertEquals(savesBefore, storage.saves)

        assertTrue(engine.deletePage(1))
        assertNull(storage.content)
        assertEquals(1, storage.clears)
    }

    @Test
    fun `exclusive returns the block result`() = runBlocking {
        val storage = YieldingStorage(content = "舊筆記")
        val engine = NotebookEngine(storage, clock())
        val value = engine.exclusive { "ok" }
        assertEquals("ok", value)
    }
}
