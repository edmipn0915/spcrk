package com.spcrk.app.domain.novel

/**
 * 文字統計（純 Kotlin，可單元測試）。
 *
 * 中文寫作的「字數」慣例是**不計空白與換行**；英文則通常計單詞。這裡兩種都提供，
 * UI 預設顯示字元數（不含空白），符合中文小說/筆記的直覺。
 */
data class TextMetrics(
    val charsWithSpaces: Int,
    val charsNoSpaces: Int,
    val paragraphs: Int,
    val words: Int
)

object TextStats {

    /** 中文速率約 400 字/分鐘；僅作粗略估計用。 */
    const val DEFAULT_CHARS_PER_MINUTE = 400

    fun measure(text: String): TextMetrics {
        if (text.isEmpty()) return TextMetrics(0, 0, 0, 0)
        val charsWithSpaces = text.length
        val charsNoSpaces = text.count { !it.isWhitespace() }
        val paragraphs = text.split('\n').count { it.isNotBlank() }
        val words = text.split(Regex("\\s+")).count { it.isNotBlank() }
        return TextMetrics(charsWithSpaces, charsNoSpaces, paragraphs, words)
    }

    /** 字數（不含空白）——資料庫 `charCount` 用這個值。 */
    fun charCount(text: String): Int = text.count { !it.isWhitespace() }

    fun readingMinutes(charCount: Int, charsPerMinute: Int = DEFAULT_CHARS_PER_MINUTE): Int {
        if (charCount <= 0 || charsPerMinute <= 0) return 0
        return (charCount + charsPerMinute - 1) / charsPerMinute
    }
}

/** 書本層級統計（由資料庫聚合查詢組出）。 */
data class BookStats(
    val chapterCount: Int = 0,
    val totalChars: Int = 0,
    val averageChars: Int = 0,
    val readingMinutes: Int = 0
) {
    companion object {
        fun fromQuery(chapterCount: Int, totalChars: Int, averageChars: Double): BookStats =
            BookStats(
                chapterCount = chapterCount,
                totalChars = totalChars,
                averageChars = averageChars.toInt(),
                readingMinutes = TextStats.readingMinutes(totalChars)
            )
    }
}
