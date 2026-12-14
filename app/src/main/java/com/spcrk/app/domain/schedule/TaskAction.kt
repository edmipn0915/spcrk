package com.spcrk.app.domain.schedule

/** 排程任務真正會執行的動作（不再是自由文字）。 */
enum class TaskAction(val id: String, val label: String, val paramsHint: String) {
    NOTIFY("notify", "提醒通知", "通知內容（空白時用任務名稱）"),
    CLEAN_CACHE("clean_cache", "清理快取", "不需參數：計算並刪除 App 快取");

    companion object {
        fun fromId(raw: String?): TaskAction =
            values().firstOrNull { it.id == raw?.trim()?.lowercase() } ?: NOTIFY
    }
}
