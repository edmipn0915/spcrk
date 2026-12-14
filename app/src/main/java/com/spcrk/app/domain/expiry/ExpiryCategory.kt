package com.spcrk.app.domain.expiry

/**
 * 商品分類（純 Kotlin）。
 *
 * 用 emoji 呈現，不新增圖示資源；`key` 是資料庫存的字串，未知 key 一律回 OTHER
 * （舊資料或備份缺少欄位時不會崩）。
 */
enum class ExpiryCategory(val key: String, val label: String, val emoji: String) {
    FRIDGE("fridge", "冰箱", "🧊"),
    AC("ac", "冷氣", "❄️"),
    TV("tv", "電視", "📺"),
    WASHER("washer", "洗衣機", "🧺"),
    PHONE("phone", "手機", "📱"),
    OTHER("other", "其他", "📦");

    companion object {
        fun fromKey(key: String?): ExpiryCategory =
            values().firstOrNull { it.key == key?.trim()?.lowercase() } ?: OTHER

        /** UI 顯示用：emoji + 文字。 */
        fun display(key: String?): String = fromKey(key).let { "${it.emoji} ${it.label}" }
    }
}
