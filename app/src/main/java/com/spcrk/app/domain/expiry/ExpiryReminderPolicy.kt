package com.spcrk.app.domain.expiry

/**
 * 到期提醒政策：決定「今天該提醒哪些項目」。
 *
 * 純 Kotlin、不依賴 ExpiryItem（避免 Room 型別滲入領域層），由 worker 負責把
 * 資料庫實體映射成 [ReminderInput]。
 */
data class ReminderInput(
    val id: Long,
    val name: String,
    val expiryEpochDay: Long,
    val remindDaysBefore: Int
)

data class ReminderCandidate(
    val itemId: Long,
    val name: String,
    val daysLeft: Long
)

object ExpiryReminderPolicy {

    private const val MAX_REMIND_DAYS = 365

    /**
     * 條件：`daysLeft in 0..remindDaysBefore`（含今天到期）。
     *
     * 已過期（`daysLeft < 0`）**不提醒**：避免清單裡放很久的過期品天天吵；
     * 使用者可在 App 內看到「已過期」分組。
     *
     * 回傳依剩餘天數升冪（最急的在最前）。
     */
    fun due(items: List<ReminderInput>, todayEpochDay: Long): List<ReminderCandidate> {
        return items.mapNotNull { item ->
            val left = item.expiryEpochDay - todayEpochDay
            val window = item.remindDaysBefore.coerceIn(0, MAX_REMIND_DAYS)
            if (left in 0L..window.toLong()) {
                ReminderCandidate(itemId = item.id, name = item.name, daysLeft = left)
            } else {
                null
            }
        }.sortedWith(compareBy<ReminderCandidate> { it.daysLeft }.thenBy { it.itemId })
    }
}
