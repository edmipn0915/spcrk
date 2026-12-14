package com.spcrk.app.domain.convert

/**
 * 把「純文字／OCR 文字」轉成 Markdown（純 Kotlin，可單元測試）。
 *
 * 這是**啟發式**轉換，不保證版面保真；目標是「貼進筆記/小說編輯器後可讀」：
 *  - 短行且沒有句末標點 → `## 標題`
 *  - `•`／`·`／`-`／`*` 開頭 → `- 清單`
 *  - `1.`／`1、`／`1)` 開頭 → `1. 編號清單`
 *  - 連續多行且每行有 2 欄以上（以 2 個以上空白分隔）→ Markdown 表格；欄數不一致則降級為純文字
 *  - 其餘 → 段落（以空行分隔）
 */
object MarkdownConverter {

    private val BULLET = Regex("""^[•·▪◦*\-–—]\s*""")
    private val NUMBERED = Regex("""^(\d{1,3})\s*[.、)]\s*""")
    private val MD_HEADING = Regex("""^#{1,6}\s+""")
    private val CHAPTER_HEADING = Regex("""^第\s*[0-9一二三四五六七八九十百零〇]+\s*[章節篇部卷]""")
    private val CJK_ENUM = Regex("""^[一二三四五六七八九十]+\s*、""")
    private val MULTI_SPACE = Regex("""\s{2,}""")
    private val TERMINAL_PUNCTUATION = "。．.，,！!？?：:；;…"
    private const val HEADING_MAX_LENGTH = 20
    private const val TABLE_MIN_ROWS = 2

    /** 入口：一般文字／OCR 文字。 */
    fun fromPlainText(text: String): String {
        val lines = normalizeLines(text)
        if (lines.isEmpty()) return ""

        val out = StringBuilder()
        var index = 0
        while (index < lines.size) {
            val line = lines[index]

            // 表格：連續 2 行以上、每行至少 2 欄
            val tableRows = collectTable(lines, index)
            if (tableRows != null) {
                appendBlock(out, renderTable(tableRows))
                index += tableRows.size
                continue
            }

            when {
                line.isBlank() -> { /* 段落間空行 */ }
                BULLET.containsMatchIn(line) -> appendBlock(out, "- " + line.replaceFirst(BULLET, "").trim())
                NUMBERED.containsMatchIn(line) -> {
                    val match = NUMBERED.find(line)!!
                    val number = match.groupValues[1]
                    appendBlock(out, "$number. " + line.substring(match.range.last + 1).trim())
                }
                isHeading(line, previousBlank = index == 0 || lines[index - 1].isBlank(),
                    nextBlank = index == lines.size - 1 || lines[index + 1].isBlank()) ->
                    appendBlock(out, "## " + line.trim())
                else -> {
                    // 連續的普通行合併成同一段（Markdown 的單換行會渲染成空格）
                    val paragraph = StringBuilder(line.trim())
                    var next = index + 1
                    while (next < lines.size && isParagraphLine(lines[next])) {
                        paragraph.append('\n').append(lines[next].trim())
                        next++
                    }
                    appendBlock(out, paragraph.toString())
                    index = next - 1
                }
            }
            index++
        }
        return out.toString().trim()
    }

    /** 文件標題（若原始檔名可用）＋內文。 */
    fun toDocument(fileName: String?, body: String): String {
        val title = fileName?.substringBeforeLast('.')?.trim().orEmpty()
        val content = body.trim()
        return if (title.isBlank()) content else "# $title\n\n$content"
    }

    private fun normalizeLines(text: String): List<String> =
        text.replace("\r\n", "\n").replace('\r', '\n')
            .split('\n')
            .map { it.trimEnd() }
            .dropWhile { it.isBlank() }
            .dropLastWhile { it.isBlank() }

    /**
     * 標題判定（寧可保守，避免把 OCR 的短句誤判成標題）：
     *  - 明確樣式：`# `、`第X章/節/篇/部/卷`、`一、`；
     *  - 或「獨立短行」：前後都是空行、長度 4–20、無句末標點/逗號/多欄空白。
     */
    private fun isHeading(line: String, previousBlank: Boolean, nextBlank: Boolean): Boolean {
        val trimmed = line.trim()
        if (isPatternHeading(trimmed)) return true
        if (trimmed.length !in 4..HEADING_MAX_LENGTH) return false
        if (!previousBlank || !nextBlank) return false
        if (trimmed.last() in TERMINAL_PUNCTUATION) return false
        if (trimmed.contains('，') || trimmed.contains(',')) return false
        return !MULTI_SPACE.containsMatchIn(trimmed)
    }

    private fun isPatternHeading(line: String): Boolean =
        MD_HEADING.containsMatchIn(line) ||
            CHAPTER_HEADING.containsMatchIn(line) ||
            CJK_ENUM.containsMatchIn(line)

    private fun isParagraphLine(line: String): Boolean {
        if (line.isBlank()) return false
        if (BULLET.containsMatchIn(line) || NUMBERED.containsMatchIn(line)) return false
        return !isPatternHeading(line)
    }

    /** 回傳表格列（每列一個欄位清單）；不是表格則 null。 */
    private fun collectTable(lines: List<String>, start: Int): List<List<String>>? {
        val rows = ArrayList<List<String>>()
        var index = start
        var expectedColumns = -1
        while (index < lines.size) {
            val line = lines[index]
            if (line.isBlank()) break
            val cells = splitCells(line)
            if (cells.size < 2) break
            if (expectedColumns == -1) expectedColumns = cells.size
            if (cells.size != expectedColumns) return null
            rows.add(cells)
            index++
        }
        return if (rows.size >= TABLE_MIN_ROWS) rows else null
    }

    private fun splitCells(line: String): List<String> =
        line.split(Regex("""\s{2,}""")).map { it.trim() }.filter { it.isNotEmpty() }

    private fun renderTable(rows: List<List<String>>): String {
        val columns = rows.first().size
        val builder = StringBuilder()
        builder.append('|').append(rows.first().joinToString("|") { " $it " }).append("|\n")
        builder.append('|').append(List(columns) { " --- " }.joinToString("|")).append("|\n")
        rows.drop(1).forEach { row ->
            builder.append('|').append(row.joinToString("|") { " $it " }).append("|\n")
        }
        return builder.toString().trimEnd()
    }

    private fun appendBlock(out: StringBuilder, block: String) {
        if (block.isBlank()) return
        if (out.isNotEmpty()) out.append("\n\n")
        out.append(block.trimEnd())
    }
}
