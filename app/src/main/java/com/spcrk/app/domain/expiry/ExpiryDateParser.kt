package com.spcrk.app.domain.expiry

import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth

/**
 * 從 OCR 文字中找出「到期日」候選。
 *
 * 純 Kotlin（不依賴 Android、不讀系統時鐘）：`today` 由呼叫端傳入。
 *
 * 支援格式：
 *  - `2026-12-31` / `2026/12/31` / `2026.12.31` / `2026年12月31日`
 *  - `20261231`（8 位數字，前後不得緊鄰其他數字）
 *  - `2026-12` / `2026年12月`（缺日 → 取當月最後一天，低信心）
 *  - `12/31`、`12-31`（缺年 → 補當年；若已過則視為明年，最低信心）
 *
 * 全形數字（`２０２６`）會先正規化；命中關鍵字（有效日期/保存期限/EXP…）會加信心。
 */
data class ParsedExpiry(
    val epochDay: Long,
    val confidence: Int,
    val matchedText: String
)

data class ExpiryParseResult(
    val candidates: List<ParsedExpiry>,
    val rawText: String
)

object ExpiryDateParser {

    private const val MAX_CONFIDENCE = 5
    private const val KEYWORD_BONUS = 2
    private const val KEYWORD_WINDOW = 40

    private val KEYWORDS = listOf(
        "有效日期", "有效期", "有效期限", "保质期", "保質期", "保存期限", "保存期",
        "到期日", "到期", "期限", "賞味期限", "最佳食用", "best before", "expiry", "exp", "expire"
    )

    /** 2026-12-31 / 2026/12/31 / 2026.12.31 / 2026年12月31日 */
    private val FULL_DATE = Regex("""(\d{4})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})\s*日?""")

    /** 20261231（避免吃到更長數字的一部分） */
    private val COMPACT_DATE = Regex("""(?<!\d)(\d{4})(\d{2})(\d{2})(?!\d)""")

    /** 2026-12 / 2026年12月 */
    private val YEAR_MONTH = Regex("""(\d{4})\s*[-/.年]\s*(\d{1,2})\s*月?""")

    /** 12/31、12-31、12.31（缺年） */
    private val MONTH_DAY = Regex("""(?<!\d)(\d{1,2})\s*[/.\-]\s*(\d{1,2})(?!\d)""")

    private val FULL_WIDTH = '０'..'９'

    fun parse(rawText: String, today: LocalDate = LocalDate.now()): ExpiryParseResult {
        val text = normalize(rawText)
        if (text.isBlank()) return ExpiryParseResult(emptyList(), rawText)

        val found = LinkedHashMap<Long, ParsedExpiry>()
        val claimedRanges = ArrayList<IntRange>()

        fun add(epochDay: Long, baseConfidence: Int, matched: String, range: IntRange) {
            val confidence = minOf(MAX_CONFIDENCE, baseConfidence + keywordBonus(text, range))
            val existing = found[epochDay]
            if (existing == null || confidence > existing.confidence) {
                found[epochDay] = ParsedExpiry(epochDay, confidence, matched.trim())
            }
        }

        for (m in FULL_DATE.findAll(text)) {
            // 先佔住範圍：即使日期無效（如 2026-02-30），也不能讓後面的 M/D 規則
            // 把其中的「02-30」再解釋成缺年日期
            claimedRanges.add(m.range)
            val (y, mo, d) = m.destructured
            val date = safeDate(y.toIntOrNull(), mo.toIntOrNull(), d.toIntOrNull()) ?: continue
            add(date.toEpochDay(), 3, m.value, m.range)
        }

        for (m in COMPACT_DATE.findAll(text)) {
            claimedRanges.add(m.range)
            val (y, mo, d) = m.destructured
            val date = safeDate(y.toIntOrNull(), mo.toIntOrNull(), d.toIntOrNull()) ?: continue
            add(date.toEpochDay(), 2, m.value, m.range)
        }

        for (m in YEAR_MONTH.findAll(text)) {
            if (overlaps(m.range, claimedRanges)) continue
            claimedRanges.add(m.range)
            val (y, mo) = m.destructured
            val year = y.toIntOrNull() ?: continue
            val month = mo.toIntOrNull() ?: continue
            if (year !in 2000..2100 || month !in 1..12) continue
            val lastDay = YearMonth.of(year, month).atEndOfMonth()
            add(lastDay.toEpochDay(), 1, m.value, m.range)
        }

        for (m in MONTH_DAY.findAll(text)) {
            if (overlaps(m.range, claimedRanges)) continue
            val (mo, d) = m.destructured
            val month = mo.toIntOrNull() ?: continue
            val day = d.toIntOrNull() ?: continue
            if (month !in 1..12 || day !in 1..31) continue
            var date = try {
                LocalDate.of(today.year, month, day)
            } catch (e: DateTimeException) {
                continue
            }
            if (date.isBefore(today)) {
                date = try {
                    LocalDate.of(today.year + 1, month, day)
                } catch (e: DateTimeException) {
                    continue
                }
            }
            add(date.toEpochDay(), 0, m.value, m.range)
        }

        val candidates = found.values.sortedWith(
            compareByDescending<ParsedExpiry> { it.confidence }.thenBy { it.epochDay }
        )
        return ExpiryParseResult(candidates, rawText)
    }

    private fun keywordBonus(text: String, range: IntRange): Int {
        val from = (range.first - KEYWORD_WINDOW).coerceAtLeast(0)
        val to = (range.last + KEYWORD_WINDOW).coerceAtMost(text.length - 1)
        if (to <= from) return 0
        val window = text.substring(from, to + 1).lowercase()
        return if (KEYWORDS.any { window.contains(it) }) KEYWORD_BONUS else 0
    }

    private fun overlaps(range: IntRange, claimed: List<IntRange>): Boolean =
        claimed.any { it.first <= range.last && range.first <= it.last }

    private fun safeDate(year: Int?, month: Int?, day: Int?): LocalDate? {
        if (year == null || month == null || day == null) return null
        if (year !in 2000..2100) return null
        return try {
            LocalDate.of(year, month, day)
        } catch (e: DateTimeException) {
            null
        }
    }

    /** 全形數字 → 半形，換行統一，避免 OCR 全形字元造成漏配。 */
    private fun normalize(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            sb.append(
                when {
                    ch in FULL_WIDTH -> ('0' + (ch - '０'))
                    ch == '\r' -> '\n'
                    else -> ch
                }
            )
        }
        return sb.toString()
    }
}
