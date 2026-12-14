package com.spcrk.app.domain.note

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 合併舊筆記時的中間表示（標題＋內容＋最後更新時間）。 */
data class NotePageSource(
    val title: String,
    val content: String,
    val updatedAt: Long
)

/**
 * 「單頁追加」筆記模型（純 Kotlin，可單元測試）。
 *
 * 需求是「筆記只能一直加一頁」：整本筆記就是一段文字，頁與頁之間用固定標記分隔，
 * 只能往**最後面**追加，不能插入中間、不能刪除舊頁。這樣做的好處：
 *  - 內容就是純文字 → 可直接被既有搜尋、備份、加密欄位機制處理；
 *  - 不需要額外的「頁」資料表，也不必處理頁碼重排。
 *
 * 頁面標記格式（固定、可被正則辨識）：
 * ```
 * --- 第 3 頁 · 2026-12-13 17:30 ---
 * ```
 */
object NotePager {

    const val NOTEBOOK_TITLE = "筆記"
    const val MAX_PAGES = 10_000

    private val MARKER = Regex("""^--- 第 (\d+) 頁 · (\d{4}-\d{2}-\d{2} \d{2}:\d{2}) ---$""", RegexOption.MULTILINE)
    private val TIMESTAMP_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun pageMarker(pageNumber: Int, timestamp: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val time = Instant.ofEpochMilli(timestamp).atZone(zone).format(TIMESTAMP_FORMAT)
        return "--- 第 $pageNumber 頁 · $time ---"
    }

    /** 目前頁數：有標記就數標記；沒有標記但有內容視為 1 頁；空白＝0 頁。 */
    fun pageCount(content: String): Int {
        val markers = MARKER.findAll(content).count()
        if (markers > 0) return markers
        return if (content.isBlank()) 0 else 1
    }

    /**
     * 追加一頁。`pageText` 會先 trim；空內容不允許追加（回傳原內容）。
     * 追加後頁數上限 [MAX_PAGES]，超過就不再接受（避免無限膨脹）。
     */
    fun appendPage(
        content: String,
        pageText: String,
        timestamp: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        maxPages: Int = MAX_PAGES
    ): String {
        val page = pageText.trim()
        if (page.isEmpty()) return content
        if (pageCount(content) >= maxPages) return content

        val nextPage = pageCount(content) + 1
        val marker = pageMarker(nextPage, timestamp, zone)
        return if (content.isBlank()) {
            "$marker\n\n$page"
        } else {
            "${content.trimEnd()}\n\n$marker\n\n$page"
        }
    }

    /**
     * 編輯第 [pageNumber] 頁（1 起始）。空白內容、越界 → 原內容不變。
     *
     * 被編輯的頁更新時間戳，其他頁的時間戳與頁碼不變；舊版無標記的單頁內容
     * 會被轉成有標記的一頁。
     */
    fun replacePage(
        content: String,
        pageNumber: Int,
        pageText: String,
        timestamp: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        val text = pageText.trim()
        if (text.isEmpty() || pageNumber < 1) return content
        val matches = MARKER.findAll(content).toList()
        if (matches.isEmpty()) {
            if (pageNumber != 1) return content
            return "${pageMarker(1, timestamp, zone)}\n\n$text"
        }
        if (pageNumber > matches.size) return content
        val bodies = pages(content).toMutableList()
        bodies[pageNumber - 1] = text
        val stamps = matches.mapIndexed { index, match ->
            if (index == pageNumber - 1) {
                Instant.ofEpochMilli(timestamp).atZone(zone).format(TIMESTAMP_FORMAT)
            } else {
                match.groupValues[2]
            }
        }
        return renderMarked(bodies, stamps)
    }

    /**
     * 刪除第 [pageNumber] 頁並把剩下的頁碼重新編為 1..N（時間戳保留）。
     * 越界 → 原內容不變；刪到沒有頁面 → 空字串；舊版單頁內容刪除 → 空字串。
     */
    fun deletePage(content: String, pageNumber: Int): String {
        if (pageNumber < 1) return content
        val matches = MARKER.findAll(content).toList()
        if (matches.isEmpty()) return if (pageNumber == 1) "" else content
        if (pageNumber > matches.size) return content
        val bodies = pages(content).filterIndexed { index, _ -> index != pageNumber - 1 }
        val stamps = matches.map { it.groupValues[2] }.filterIndexed { index, _ -> index != pageNumber - 1 }
        if (bodies.isEmpty()) return ""
        return renderMarked(bodies, stamps)
    }

    private fun renderMarked(bodies: List<String>, timestamps: List<String>): String =
        bodies.indices.joinToString("\n\n") { index ->
            "--- 第 ${index + 1} 頁 · ${timestamps[index]} ---\n\n${bodies[index]}"
        }

    /** 取出一頁一頁的內容（不含標記本身），主要用於預覽與測試。 */
    fun pages(content: String): List<String> {
        if (content.isBlank()) return emptyList()
        val matches = MARKER.findAll(content).toList()
        if (matches.isEmpty()) return listOf(content)
        return matches.mapIndexed { index, match ->
            val start = match.range.last + 1
            val end = if (index + 1 < matches.size) matches[index + 1].range.first else content.length
            content.substring(start, end).trim()
        }
    }

    /**
     * 把舊版「多筆筆記」合併成一本單頁追加的筆記。
     *
     * 依 `updatedAt` 升冪（最舊的先），每筆成為一頁；若標題非空且不在內容開頭，
     * 會以 `【標題】` 形式放在該頁最前面，避免資料遺失。
     */
    fun mergeNotes(
        notes: List<NotePageSource>,
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        if (notes.isEmpty()) return ""
        val ordered = notes.sortedWith(compareBy({ it.updatedAt }, { it.title }))
        var content = ""
        ordered.forEach { note ->
            // 空白筆記整筆丟棄（標題單獨存在不算內容）
            val body = note.content.trim()
            if (body.isEmpty()) return@forEach

            val heading = if (note.title.isNotBlank() && !body.startsWith(note.title)) {
                "【${note.title.trim()}】\n"
            } else {
                ""
            }
            content = appendPage(content, heading + body, note.updatedAt, zone)
        }
        return content
    }
}
