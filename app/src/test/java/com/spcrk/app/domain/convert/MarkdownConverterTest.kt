package com.spcrk.app.domain.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownConverterTest {

    @Test
    fun `chapter and section patterns become headings`() {
        val markdown = MarkdownConverter.fromPlainText("第一章 開始\n這是內容。")
        assertTrue(markdown.startsWith("## 第一章 開始"))
        assertTrue(markdown.contains("這是內容。"))
    }

    @Test
    fun `standalone short line becomes a heading`() {
        val markdown = MarkdownConverter.fromPlainText("前言說明\n\n這是正文內容。")
        assertTrue(markdown.startsWith("## 前言說明"))
    }

    @Test
    fun `long sentences stay paragraphs`() {
        val sentence = "這是一段比較長的句子，用來確認它不會被當成標題，而且應該保持原樣。"
        val markdown = MarkdownConverter.fromPlainText(sentence)
        assertFalse(markdown.startsWith("## "))
        assertTrue(markdown.contains(sentence))
    }

    @Test
    fun `bullets are normalised`() {
        val markdown = MarkdownConverter.fromPlainText("• 第一項\n· 第二項\n- 第三項")
        assertTrue(markdown.contains("- 第一項"))
        assertTrue(markdown.contains("- 第二項"))
        assertTrue(markdown.contains("- 第三項"))
    }

    @Test
    fun `numbered lists keep their numbers`() {
        val markdown = MarkdownConverter.fromPlainText("1. 先做這個\n2. 再做那個")
        assertTrue(markdown.contains("1. 先做這個"))
        assertTrue(markdown.contains("2. 再做那個"))
    }

    @Test
    fun `aligned columns become a markdown table`() {
        val markdown = MarkdownConverter.fromPlainText("名稱    數量\n蘋果    3\n香蕉    5")
        assertTrue(markdown.contains("| 名稱 | 數量 |"))
        assertTrue(markdown.contains("| --- | --- |"))
        assertTrue(markdown.contains("| 蘋果 | 3 |"))
        assertTrue(markdown.contains("| 香蕉 | 5 |"))
    }

    @Test
    fun `inconsistent columns fall back to plain text`() {
        val markdown = MarkdownConverter.fromPlainText("A    B\nC    D    E")
        assertFalse(markdown.contains("| --- |"))
        assertTrue(markdown.contains("A"))
        assertTrue(markdown.contains("E"))
    }

    @Test
    fun `consecutive plain lines join into one paragraph`() {
        val markdown = MarkdownConverter.fromPlainText("第一行的內容\n第二行的內容")
        assertEquals("第一行的內容\n第二行的內容", markdown)
    }

    @Test
    fun `blank lines separate paragraphs`() {
        val markdown = MarkdownConverter.fromPlainText("甲段落\n\n乙段落")
        assertEquals("甲段落\n\n乙段落", markdown)
    }

    @Test
    fun `empty and whitespace input produce empty output`() {
        assertEquals("", MarkdownConverter.fromPlainText(""))
        assertEquals("", MarkdownConverter.fromPlainText("   \n\n  \n"))
    }

    @Test
    fun `carriage returns are normalised`() {
        val markdown = MarkdownConverter.fromPlainText("第一章 開始\r\n內容")
        assertTrue(markdown.startsWith("## 第一章 開始"))
    }

    @Test
    fun `document prepends a title heading`() {
        val document = MarkdownConverter.toDocument("報告.docx", "內容")
        assertEquals("# 報告\n\n內容", document)
        assertEquals("內容", MarkdownConverter.toDocument(null, "內容"))
        assertEquals("內容", MarkdownConverter.toDocument("  ", "內容"))
    }

    @Test
    fun `ocr style noisy text still converts`() {
        val ocr = "保存期限 2026-12-31\n注意事項\n請置於陰涼處。"
        val markdown = MarkdownConverter.fromPlainText(ocr)
        assertTrue(markdown.contains("保存期限 2026-12-31"))
        assertTrue(markdown.contains("注意事項"))
        assertTrue(markdown.contains("請置於陰涼處。"))
        assertFalse(markdown.contains("| --- |"))
    }
}
