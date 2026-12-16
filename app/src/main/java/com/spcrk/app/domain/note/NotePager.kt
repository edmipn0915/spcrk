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
 * 筆記本頁面模型（純 Kotlin，可單元測試）。
 *
 * 整本筆記就是一段純文字，頁與頁之間用固定標記分隔（好處：內容可被既有搜尋、備份、
 * 加密機制直接處理，不需要額外的頁資料表）。支援：
 *  - 追加頁（[appendPage]）、**編輯頁**（[replacePage]）、**刪除頁並重排頁碼**（[deletePage]）；
 *  - 舊版「無標記」單頁筆記與「前綴文字 + 標記」的混合格式：前綴會被視為第 1 頁，
 *    並在寫入時正規化為標記格式，避免舊資料在追加/編輯/刪除後遺失（見 [ensureMarked]）。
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
    /**
     * 頁面內容中「看起來像頁碼標記」的行（含已經被轉義、前面帶一或多個 `\` 的行）。
     * 輸出時在行首加一個 `\`，解析時再脫掉一層，內容就能原樣保留且不會被誤切成新頁。
     */
    private val ESCAPABLE_MARKER_LINE = Regex(
        """^\\*--- 第 \d+ 頁 · \d{4}-\d{2}-\d{2} \d{2}:\d{2} ---$""",
        RegexOption.MULTILINE
    )
    /** 解析頁面內容時要脫殼的行：前面帶一或多個 `\` 的標記行。 */
    private val ESCAPED_MARKER_LINE = Regex(
        """^\\+--- 第 \d+ 頁 · \d{4}-\d{2}-\d{2} \d{2}:\d{2} ---$""",
        RegexOption.MULTILINE
    )
    private val TIMESTAMP_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** 輸出頁面內容前：把像頁碼標記的行轉義（行首加 `\`）。 */
    private fun escapeMarkerLines(body: String): String =
        ESCAPABLE_MARKER_LINE.replace(body) { match -> "\\" + match.value }

    /** 解析頁面內容後：把轉義過的標記行還原（脫掉一層 `\`）。 */
    private fun unescapeMarkerLines(body: String): String =
        ESCAPED_MARKER_LINE.replace(body) { match -> match.value.substring(1) }

    /** 解析後的頁面：`number`/`timestamp` 為 null 代表舊版沒有標記的前綴頁。 */
    private data class Block(val number: Int?, val timestamp: String?, val body: String)

    fun pageMarker(pageNumber: Int, timestamp: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val time = Instant.ofEpochMilli(timestamp).atZone(zone).format(TIMESTAMP_FORMAT)
        return "--- 第 $pageNumber 頁 · $time ---"
    }

    private fun formatTime(timestamp: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(timestamp).atZone(zone).format(TIMESTAMP_FORMAT)

    /**
     * 把內容切成頁面：
     *  - 空白 → 0 頁；
     *  - 無任何標記且非空 → 1 個 legacy 頁；
     *  - 有標記：第一個標記之前的非空文字視為 legacy 第 1 頁，之後每個標記一頁。
     *
     * 標記區塊的內容會先脫殼（[unescapeMarkerLines]），所以頁面內容裡原本像標記的行
     * 不會被誤認為新頁；legacy 原文（無標記 / 前綴）沒有經過轉義，原樣保留。
     */
    private fun blocks(content: String): List<Block> {
        if (content.isBlank()) return emptyList()
        val matches = MARKER.findAll(content).toList()
        if (matches.isEmpty()) return listOf(Block(null, null, content.trim()))
        val result = ArrayList<Block>(matches.size + 1)
        val prefix = content.substring(0, matches.first().range.first).trim()
        if (prefix.isNotEmpty()) result += Block(null, null, prefix)
        matches.forEachIndexed { index, match ->
            val start = match.range.last + 1
            val end = if (index + 1 < matches.size) matches[index + 1].range.first else content.length
            result += Block(
                number = match.groupValues[1].toIntOrNull(),
                timestamp = match.groupValues[2],
                body = unescapeMarkerLines(content.substring(start, end)).trim()
            )
        }
        return result
    }

    /**
     * 重新輸出成標準標記格式（頁碼 1..N；沒有時間戳的 legacy 頁使用 [fallbackTimestamp]）。
     * 頁面內容中像標記的行會先轉義（[escapeMarkerLines]）。
     */
    private fun render(blocks: List<Block>, fallbackTimestamp: String): String =
        blocks.mapIndexed { index, block ->
            "--- 第 ${index + 1} 頁 · ${block.timestamp ?: fallbackTimestamp} ---\n\n${escapeMarkerLines(block.body)}"
        }.joinToString("\n\n")

    /**
     * 正規化：把 legacy 頁（無標記前綴）與不連續的頁碼轉成標準標記格式。
     * 已是標準格式（頁碼 1..N、每頁都有時間戳、沒有前綴）時原樣回傳（idempotent）；
     * 空白內容回傳空字串。legacy 頁使用 [timestamp] 作為時間戳。
     */
    fun ensureMarked(content: String, timestamp: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val list = blocks(content)
        if (list.isEmpty()) return ""
        val canonical = list.withIndex().all { (index, block) ->
            block.number == index + 1 && block.timestamp != null
        }
        if (canonical) return content
        return render(list, formatTime(timestamp, zone))
    }

    /** 目前頁數：頁面區塊數（空白＝0、legacy 單頁＝1、前綴頁也計算在內）。 */
    fun pageCount(content: String): Int = blocks(content).size

    /**
     * 追加一頁。`pageText` 會先 trim；空內容不允許追加（回傳原內容）。
     * 追加前會先 [ensureMarked]（legacy 頁使用 [legacyTimestamp]，預設等於本次時間），
     * 所以對舊版無標記筆記追加時，舊內容會保留為第 1 頁。
     * 追加後頁數上限 [maxPages]，超過就不再接受（避免無限膨脹）。
     */
    fun appendPage(
        content: String,
        pageText: String,
        timestamp: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        maxPages: Int = MAX_PAGES,
        legacyTimestamp: Long = timestamp
    ): String {
        val page = pageText.trim()
        if (page.isEmpty()) return content
        if (pageCount(content) >= maxPages) return content

        val base = ensureMarked(content, legacyTimestamp, zone)
        val nextPage = pageCount(base) + 1
        val marker = pageMarker(nextPage, timestamp, zone)
        // 新頁內容也套用與 render 相同的轉義，確保像標記的行不會被拆成新頁。
        val escapedPage = escapeMarkerLines(page)
        return if (base.isBlank()) {
            "$marker\n\n$escapedPage"
        } else {
            "${base.trimEnd()}\n\n$marker\n\n$escapedPage"
        }
    }

    /**
     * 編輯第 [pageNumber] 頁（1 起始）。空白內容、越界 → 原內容不變。
     *
     * 被編輯的頁更新時間戳，其他頁的時間戳不變；整體會正規化為標準標記格式
     * （legacy 前綴頁在編輯其他頁時會保留並補上時間戳）。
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
        val list = blocks(content)
        if (pageNumber > list.size) return content
        val nowText = formatTime(timestamp, zone)
        val updated = list.mapIndexed { index, block ->
            if (index == pageNumber - 1) Block(index + 1, nowText, text) else block
        }
        return render(updated, nowText)
    }

    /**
     * 刪除第 [pageNumber] 頁並把剩下的頁碼重新編為 1..N（原有時間戳保留）。
     * 越界 → 原內容不變；刪到沒有頁面 → 空字串；舊版單頁內容刪除 → 空字串。
     * legacy 前綴頁若未被刪除且需要重建，使用 [timestamp] 作為其時間戳。
     */
    fun deletePage(
        content: String,
        pageNumber: Int,
        timestamp: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        if (pageNumber < 1) return content
        val list = blocks(content)
        if (pageNumber > list.size) return content
        val remaining = list.filterIndexed { index, _ -> index != pageNumber - 1 }
        if (remaining.isEmpty()) return ""
        return render(remaining, formatTime(timestamp, zone))
    }

    /** 取出一頁一頁的內容（不含標記本身），主要用於預覽與測試。 */
    fun pages(content: String): List<String> = blocks(content).map { it.body }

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
