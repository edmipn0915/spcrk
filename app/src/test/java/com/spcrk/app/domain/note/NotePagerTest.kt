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

    @Test
    fun `appending to a legacy unmarked note keeps the old text as page one`() {
        val content = NotePager.appendPage("舊筆記內容", "新的一頁", t1, zone)
        assertEquals(2, NotePager.pageCount(content))
        assertEquals(listOf("舊筆記內容", "新的一頁"), NotePager.pages(content))
        assertTrue(content.startsWith("--- 第 1 頁 · "))
        assertTrue(content.contains("--- 第 2 頁 · "))
    }

    @Test
    fun `mixed prefix and markers are normalized without losing text`() {
        // 舊版 bug 可能留下的格式：前綴文字 + 從第 2 頁開始的標記
        val mixed = "舊內容前綴\n\n--- 第 2 頁 · 2023-11-15 06:13 ---\n\n第二頁內容"
        assertEquals(2, NotePager.pageCount(mixed))
        assertEquals(listOf("舊內容前綴", "第二頁內容"), NotePager.pages(mixed))

        val appended = NotePager.appendPage(mixed, "第三頁", t1, zone)
        assertEquals(listOf("舊內容前綴", "第二頁內容", "第三頁"), NotePager.pages(appended))
        assertEquals(3, NotePager.pageCount(appended))
        assertTrue(appended.contains("--- 第 1 頁 · "))
        assertTrue(appended.contains("--- 第 3 頁 · "))
    }

    @Test
    fun `editing and deleting legacy pages preserves untouched text`() {
        val content = NotePager.appendPage("舊筆記", "新的一頁", t1, zone)
        assertEquals(2, NotePager.pageCount(content))

        val edited = NotePager.replacePage(content, 1, "改過的舊筆記", t1, zone)
        assertEquals(listOf("改過的舊筆記", "新的一頁"), NotePager.pages(edited))

        assertEquals(listOf("舊筆記"), NotePager.pages(NotePager.deletePage(content, 2)))
        assertEquals(listOf("新的一頁"), NotePager.pages(NotePager.deletePage(content, 1)))
    }

    @Test
    fun `ensureMarked is idempotent and converts legacy`() {
        val marked = NotePager.appendPage("", "第一頁", t0, zone)
        assertEquals(marked, NotePager.ensureMarked(marked, t1, zone))

        val converted = NotePager.ensureMarked("沒有標記", t0, zone)
        assertEquals(1, NotePager.pageCount(converted))
        assertEquals(listOf("沒有標記"), NotePager.pages(converted))
        assertTrue(converted.startsWith("--- 第 1 頁 · "))

        assertEquals("", NotePager.ensureMarked("  ", t0, zone))
    }

    @Test
    fun `append respects page cap for legacy notes`() {
        assertEquals("舊筆記", NotePager.appendPage("舊筆記", "新頁", t1, zone, maxPages = 1))
    }

    // ───────── 頁面內容含「像頁碼標記」的行：必須轉義，不能被拆成新頁 ─────────

    private val markerLike = "--- 第 1 頁 · 2023-11-15 06:13 ---"

    @Test
    fun `page text containing a marker line stays one page`() {
        val body = "第一行\n$markerLike\n最後一行"
        val content = NotePager.appendPage("", body, t0, zone)

        assertEquals(1, NotePager.pageCount(content))
        assertEquals(listOf(body), NotePager.pages(content))
        // 儲存內容中該行被轉義（行首多一個反斜線）
        assertTrue(content.contains("\\$markerLike"))
        // 已是標準格式 → ensureMarked 原樣保留（idempotent）
        assertEquals(content, NotePager.ensureMarked(content, t1, zone))
    }

    @Test
    fun `marker-like lines survive append edit and delete`() {
        val body = "前\n$markerLike\n後"
        val another = "a\n--- 第 2 頁 · 2024-01-02 03:04 ---\nb\n--- 第 3 頁 · 2025-05-06 07:08 ---\nc"

        val first = NotePager.appendPage("", "第一頁", t0, zone)
        val appended = NotePager.appendPage(first, body, t1, zone)
        assertEquals(2, NotePager.pageCount(appended))
        assertEquals(listOf("第一頁", body), NotePager.pages(appended))

        // 編輯第 1 頁放入含多個標記行的內容：仍是 2 頁
        val edited = NotePager.replacePage(appended, 1, another, t1, zone)
        assertEquals(2, NotePager.pageCount(edited))
        assertEquals(listOf(another, body), NotePager.pages(edited))

        // 刪除第 1 頁後，剩下的頁內容原樣保留、頁碼重排為 1
        val deleted = NotePager.deletePage(edited, 1)
        assertEquals(1, NotePager.pageCount(deleted))
        assertEquals(listOf(body), NotePager.pages(deleted))
        assertTrue(deleted.startsWith("--- 第 1 頁 · "))
        assertTrue(deleted.contains("\\$markerLike"))

        // 刪除後再追加：新頁是第 2 頁，舊頁內容不變
        val reAppended = NotePager.appendPage(deleted, "再一頁", t1, zone)
        assertEquals(2, NotePager.pageCount(reAppended))
        assertEquals(listOf(body, "再一頁"), NotePager.pages(reAppended))
    }

    @Test
    fun `marker-like line in legacy text is preserved when normalized`() {
        // 舊格式裡已經帶反斜線原文的行，轉成標準格式（再轉義一層）後仍可原樣還原。
        val escapedLegacy = "舊筆記\n\\$markerLike\n尾巴"
        val normalized = NotePager.ensureMarked(escapedLegacy, t0, zone)
        assertEquals(1, NotePager.pageCount(normalized))
        assertEquals(listOf(escapedLegacy), NotePager.pages(normalized))
        assertEquals(normalized, NotePager.ensureMarked(normalized, t1, zone))
    }

    @Test
    fun `backslash-prefixed marker line round-trips through append`() {
        val body = "\\$markerLike"
        val content = NotePager.appendPage("", body, t0, zone)
        assertEquals(1, NotePager.pageCount(content))
        assertEquals(listOf(body), NotePager.pages(content))
        assertEquals(content, NotePager.ensureMarked(content, t1, zone))

        // 再多一層反斜線也原樣保留
        val body2 = "\\\\$markerLike"
        val content2 = NotePager.appendPage("", body2, t0, zone)
        assertEquals(1, NotePager.pageCount(content2))
        assertEquals(listOf(body2), NotePager.pages(content2))
    }
}
