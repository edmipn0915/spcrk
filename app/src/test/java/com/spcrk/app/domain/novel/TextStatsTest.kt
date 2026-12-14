package com.spcrk.app.domain.novel

import org.junit.Assert.assertEquals
import org.junit.Test

class TextStatsTest {

    @Test
    fun `counts characters without whitespace`() {
        val text = "第一段文字\n\n第二段 有空格\n"
        assertEquals(11, TextStats.charCount(text)) // 第一段文字(5) + 第二段(3) + 有空格(3)
    }

    @Test
    fun `measure reports paragraphs and words`() {
        val metrics = TextStats.measure("one two\n\n三 四\n")
        assertEquals(2, metrics.paragraphs)
        assertEquals(4, metrics.words)
        assertEquals(0, TextStats.measure("").charsNoSpaces)
    }

    @Test
    fun `reading minutes rounds up`() {
        assertEquals(0, TextStats.readingMinutes(0))
        assertEquals(1, TextStats.readingMinutes(1))
        assertEquals(1, TextStats.readingMinutes(400))
        assertEquals(2, TextStats.readingMinutes(401))
    }

    @Test
    fun `book stats derive average and reading time`() {
        val stats = BookStats.fromQuery(chapterCount = 3, totalChars = 3000, averageChars = 1000.0)
        assertEquals(3, stats.chapterCount)
        assertEquals(3000, stats.totalChars)
        assertEquals(1000, stats.averageChars)
        assertEquals(8, stats.readingMinutes) // 3000 / 400 = 7.5 → 8
    }

    @Test
    fun `empty book stats are zero`() {
        val stats = BookStats.fromQuery(0, 0, 0.0)
        assertEquals(0, stats.chapterCount)
        assertEquals(0, stats.averageChars)
        assertEquals(0, stats.readingMinutes)
    }
}
