package com.spcrk.app.domain.expiry

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpiryDateParserTest {

    private fun parse(text: String, today: String = "2026-06-01"): ExpiryParseResult =
        ExpiryDateParser.parse(text, LocalDate.parse(today))

    @Test
    fun `parses ISO with hyphens`() {
        val result = parse("有效日期 2026-12-31")
        assertEquals(LocalDate.of(2026, 12, 31).toEpochDay(), result.candidates.first().epochDay)
    }

    @Test
    fun `parses slashes and dots`() {
        assertEquals(
            LocalDate.of(2026, 12, 31).toEpochDay(),
            parse("EXP 2026/12/31").candidates.first().epochDay
        )
        assertEquals(
            LocalDate.of(2026, 12, 31).toEpochDay(),
            parse("2026.12.31").candidates.first().epochDay
        )
    }

    @Test
    fun `parses chinese year month day`() {
        assertEquals(
            LocalDate.of(2027, 1, 5).toEpochDay(),
            parse("保存期限 2027年1月5日").candidates.first().epochDay
        )
    }

    @Test
    fun `parses compact eight digits`() {
        assertEquals(
            LocalDate.of(2026, 8, 1).toEpochDay(),
            parse("批號 9988 20260801").candidates.first().epochDay
        )
    }

    @Test
    fun `year month falls back to the last day of that month`() {
        assertEquals(
            LocalDate.of(2026, 2, 28).toEpochDay(),
            parse("2026-02").candidates.first().epochDay
        )
        assertEquals(
            LocalDate.of(2028, 2, 29).toEpochDay(),
            parse("2028年2月").candidates.first().epochDay
        )
    }

    @Test
    fun `month day without a year uses the next occurrence`() {
        // today = 2026-06-01 → 12/31 是今年
        assertEquals(LocalDate.of(2026, 12, 31).toEpochDay(), parse("12/31").candidates.first().epochDay)
        // today = 2026-12-31 → 01/05 視為明年
        assertEquals(
            LocalDate.of(2027, 1, 5).toEpochDay(),
            parse("01/05", today = "2026-12-31").candidates.first().epochDay
        )
    }

    @Test
    fun `normalizes full width digits`() {
        assertEquals(
            LocalDate.of(2026, 12, 31).toEpochDay(),
            parse("有效日期 ２０２６-１２-３１").candidates.first().epochDay
        )
    }

    @Test
    fun `keyword proximity raises confidence`() {
        val withKeyword = parse("有效日期 2026-12-31").candidates.first()
        val withoutKeyword = parse("產品編號 2026-12-31").candidates.first()
        assertTrue(
            "keyword candidate should have higher confidence: ${withKeyword.confidence} vs ${withoutKeyword.confidence}",
            withKeyword.confidence > withoutKeyword.confidence
        )
    }

    @Test
    fun `rejects impossible dates`() {
        assertTrue(parse("2026-02-30").candidates.isEmpty())
        assertTrue(parse("2026-13-01").candidates.isEmpty())
        assertTrue(parse("2026-00-10").candidates.isEmpty())
        assertTrue(parse("1899-01-01").candidates.isEmpty())
        assertTrue(parse("2101-01-01").candidates.isEmpty())
    }

    @Test
    fun `deduplicates the same day and keeps the strongest match`() {
        val result = parse("有效日期 2026-12-31（2026/12/31）")
        assertEquals(1, result.candidates.count { it.epochDay == LocalDate.of(2026, 12, 31).toEpochDay() })
    }

    @Test
    fun `returns empty for blank text`() {
        assertTrue(parse("").candidates.isEmpty())
        assertTrue(parse("   \n  ").candidates.isEmpty())
    }

    @Test
    fun `orders by confidence then date`() {
        val result = parse("2026-12-31 有效日期 2026-06-15")
        val candidates = result.candidates
        assertTrue(candidates.size >= 2)
        // 兩個都命中關鍵字 → 同信心，依日期升冪
        assertEquals(LocalDate.of(2026, 6, 15).toEpochDay(), candidates.first().epochDay)
    }

    @Test
    fun `keeps the original raw text for auditing`() {
        val raw = "有效日期 2026-12-31"
        assertEquals(raw, parse(raw).rawText)
    }
}
