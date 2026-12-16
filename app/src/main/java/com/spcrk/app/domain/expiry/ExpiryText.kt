package com.spcrk.app.domain.expiry

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 保質期/保固的顯示文字（純 Kotlin，通知、列表、桌面小工具共用，可單元測試）。
 */
object ExpiryText {

    private val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** 列表/小工具需要的欄位（避免領域層直接依賴 Room 實體）。 */
    data class RowData(
        val id: Long,
        val name: String,
        val expiryEpochDay: Long,
        val purchaseEpochDay: Long?,
        val category: String
    )

    data class WidgetEntry(
        val id: Long,
        val name: String,
        val emoji: String,
        val countdown: String
    )

    fun formatDate(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).format(DATE_FORMATTER)

    fun daysLeft(expiryEpochDay: Long, todayEpochDay: Long): Long = expiryEpochDay - todayEpochDay

    fun countdown(daysLeft: Long): String = when {
        daysLeft < 0L -> "已過期 ${-daysLeft} 天"
        daysLeft == 0L -> "今天到期"
        else -> "剩 $daysLeft 天"
    }

    /** 列表副標：有購買日就顯示「購買日期 · 保固至」；沒有只顯示保固期限。 */
    fun rowSubtitle(expiryEpochDay: Long, purchaseEpochDay: Long?): String =
        if (purchaseEpochDay == null) {
            "保固至 ${formatDate(expiryEpochDay)}"
        } else {
            "購買 ${formatDate(purchaseEpochDay)} · 保固至 ${formatDate(expiryEpochDay)}"
        }

    fun notificationTitle(count: Int): String =
        if (count == 1) "保固即將到" else "有 $count 件商品即將到期"

    /** 通知內文：單件含品名與倒數；多件逐行列點。 */
    fun notificationBody(items: List<ReminderCandidate>, maxLines: Int = 5): String {
        if (items.isEmpty()) return ""
        if (items.size == 1) {
            val item = items.first()
            return "「${item.name}」${countdown(item.daysLeft)}"
        }
        val detail = items.take(maxLines).joinToString("\n") { "· ${it.name}：${countdown(it.daysLeft)}" }
        return "${items.size} 件商品即將到期\n$detail"
    }

    /**
     * 桌面小工具：即將到期（`daysLeft >= 0`）的最近 [limit] 件（依剩餘天數升冪）。
     *
     * 已過期項目只留在 App 內的「已過期」分組，不放進小工具：
     * 小工具是「接下來要留意什麼」的提醒，不是過期清單。
     */
    fun widgetEntries(items: List<RowData>, todayEpochDay: Long, limit: Int = 3): List<WidgetEntry> {
        if (limit <= 0) return emptyList()
        return items
            .filter { daysLeft(it.expiryEpochDay, todayEpochDay) >= 0L }
            .sortedWith(
                compareBy<RowData> { daysLeft(it.expiryEpochDay, todayEpochDay) }
                    .thenBy { it.name }
            )
            .take(limit)
            .map { item ->
                WidgetEntry(
                    id = item.id,
                    name = item.name,
                    emoji = ExpiryCategory.fromKey(item.category).emoji,
                    countdown = countdown(daysLeft(item.expiryEpochDay, todayEpochDay))
                )
            }
    }

    /** 小工具沒有可顯示的「即將到期」項目時的提示（與 [widgetFooter] 的零筆文案一致）。 */
    fun widgetEmptyText(totalCount: Int): String =
        if (totalCount <= 0) "還沒有項目，點一下新增" else "目前沒有即將到期的項目"

    fun widgetFooter(total: Int): String =
        if (total <= 0) widgetEmptyText(0) else "共 $total 件 · 點擊查看"
}
