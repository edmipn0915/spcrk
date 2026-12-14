package com.spcrk.app.domain.note

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotePagerTest {

    private val zone = ZoneId.of("Asia/Taipei")
    private val t0 = 1_700_000_000_000L // 2023-11-15 06:13 (UTC+8)
    private val t1 = t0 + 86_400_000L

    @Test
    fun `first page on empty content`() {
        val content = NotePager.appendPage("", "今天的第一頁", t0, zone)
        assertTrue(content.startsWith("--- 第 1 頁 · "))
        assertTrue(content.endsWith("今天的第一頁"))
        assertEquals(1, NotePager.pageCount(content))
    }

    @Test
    fun `second page is appended with an incremented marker`() {
        val first = NotePager.appendPage("", "第一頁", t0, zone)
        val second = NotePager.appendPage(first, "第二頁", t1, zone)
        assertEquals(2, NotePager.pageCount(second))
        assertTrue(second.contains("--- 第 2 頁 · "))
        assertEquals(listOf("第一頁", "第二頁"), NotePager.pages(second))
    }

    @Test
    fun `blank page is ignored`() {
        val content = NotePager.appendPage("", "內容", t0, zone)
        assertEquals(content, NotePager.appendPage(content, "   \n ", t1, zone))
    }

    @Test
    fun `legacy plain text counts as one page`() {
        assertEquals(1, NotePager.pageCount("沒有標記的舊筆記"))
        assertEquals(0, NotePager.pageCount(""))
        assertEquals(0, NotePager.pageCount("   "))
    }

    @Test
    fun `merge sorts by updatedAt and keeps titles`() {
        val merged = NotePager.mergeNotes(
            listOf(
                NotePageSource("標題B", "B 內容", t1),
                NotePageSource("標題A", "A 內容", t0)
            ),
            zone
        )
        assertEquals(2, NotePager.pageCount(merged))
        val pages = NotePager.pages(merged)
        assertTrue(pages[0].startsWith("【標題A】"))
        assertTrue(pages[1].startsWith("【標題B】"))
    }

    @Test
    fun `merge drops empty notes`() {
        val merged = NotePager.mergeNotes(
            listOf(
                NotePageSource("空白", "   ", t0),
                NotePageSource("有內容", "內容", t1)
            ),
            zone
        )
        assertEquals(1, NotePager.pageCount(merged))
    }

    @Test
    fun `merge of nothing is empty`() {
        assertEquals("", NotePager.mergeNotes(emptyList(), zone))
    }

    @Test
    fun `page cap prevents unbounded growth`() {
        var content = ""
        repeat(3) { index ->
            content = NotePager.appendPage(content, "p$index", t0 + index, zone, maxPages = 3)
        }
        assertEquals(3, NotePager.pageCount(content))
        val capped = NotePager.appendPage(content, "overflow", t1, zone, maxPages = 3)
        assertEquals(content, capped)
        // 正式上限仍是 10,000 頁
        assertEquals(10_000, NotePager.MAX_PAGES)
    }

    private fun threePages(): String {
        var content = ""
        listOf("第一頁", "第二頁", "第三頁").forEach { text ->
            content = NotePager.appendPage(content, text, t0, zone)
        }
        return content
    }

    @Test
    fun `replace page edits only the target and renumbers nothing`() {
        val content = threePages()
        val edited = NotePager.replacePage(content, 2, "改過的內容", t1, zone)
        assertEquals(listOf("第一頁", "改過的內容", "第三頁"), NotePager.pages(edited))
        assertEquals(3, NotePager.pageCount(edited))
        assertTrue(edited.contains("--- 第 2 頁 · "))
    }

    @Test
    fun `replace page ignores blank text and out of range pages`() {
        val content = threePages()
        assertEquals(content, NotePager.replacePage(content, 1, "   ", t1, zone))
        assertEquals(content, NotePager.replacePage(content, 0, "x", t1, zone))
        assertEquals(content, NotePager.replacePage(content, 4, "x", t1, zone))
    }

    @Test
    fun `replace page converts a legacy unmarked note`() {
        val edited = NotePager.replacePage("舊筆記", 1, "新內容", t1, zone)
        assertEquals(1, NotePager.pageCount(edited))
        assertEquals(listOf("新內容"), NotePager.pages(edited))
        assertTrue(edited.startsWith("--- 第 1 頁 · "))
    }

    @Test
    fun `delete middle page renumbers the rest`() {
        val deleted = NotePager.deletePage(threePages(), 2)
        assertEquals(listOf("第一頁", "第三頁"), NotePager.pages(deleted))
        assertEquals(2, NotePager.pageCount(deleted))
        assertTrue(deleted.contains("--- 第 2 頁 · "))
        assertTrue(!deleted.contains("第二頁"))
    }

    @Test
    fun `delete first and last pages`() {
        assertEquals(listOf("第二頁", "第三頁"), NotePager.pages(NotePager.deletePage(threePages(), 1)))
        assertEquals(listOf("第一頁", "第二頁"), NotePager.pages(NotePager.deletePage(threePages(), 3)))
    }

    @Test
    fun `delete last remaining page yields empty content`() {
        val single = NotePager.appendPage("", "只有一頁", t0, zone)
        assertEquals("", NotePager.deletePage(single, 1))
        assertEquals("", NotePager.deletePage("沒有標記的舊筆記", 1))
    }

    @Test
    fun `delete ignores out of range pages and empty content`() {
        val content = threePages()
        assertEquals(content, NotePager.deletePage(content, 0))
        assertEquals(content, NotePager.deletePage(content, 4))
        assertEquals("", NotePager.deletePage("", 1))
    }
}
