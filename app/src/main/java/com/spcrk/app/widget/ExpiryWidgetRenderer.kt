package com.spcrk.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.spcrk.app.MainActivity
import com.spcrk.app.R
import com.spcrk.app.data.ExpiryItem
import com.spcrk.app.domain.expiry.ExpiryLinks
import com.spcrk.app.domain.expiry.ExpiryText

/**
 * 把保質期資料畫成桌面小工具的 [RemoteViews]。
 *
 * 內容選擇（最近到期、最多 3 件、文字）全部委派 `ExpiryText`，可在 JVM 單元測試；
 * 這裡只負責把結果塞進 RemoteViews 與設定點擊。
 */
object ExpiryWidgetRenderer {

    private const val HEADER_REQUEST_CODE = 900
    private const val ROW_REQUEST_CODE_BASE = 1000

    private val ROW_IDS = intArrayOf(R.id.widget_row_1, R.id.widget_row_2, R.id.widget_row_3)
    private val EMOJI_IDS = intArrayOf(R.id.widget_row_1_emoji, R.id.widget_row_2_emoji, R.id.widget_row_3_emoji)
    private val NAME_IDS = intArrayOf(R.id.widget_row_1_name, R.id.widget_row_2_name, R.id.widget_row_3_name)
    private val COUNTDOWN_IDS = intArrayOf(R.id.widget_row_1_countdown, R.id.widget_row_2_countdown, R.id.widget_row_3_countdown)

    fun render(context: Context, items: List<ExpiryItem>, todayEpochDay: Long): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.expiry_widget)
        val rows = ExpiryText.widgetEntries(
            items = items.map {
                ExpiryText.RowData(
                    id = it.id,
                    name = it.name,
                    expiryEpochDay = it.expiryEpochDay,
                    purchaseEpochDay = it.purchaseEpochDay,
                    category = it.category
                )
            },
            todayEpochDay = todayEpochDay,
            limit = ROW_IDS.size
        )

        views.setTextViewText(R.id.widget_title, "保固即將到")
        views.setTextViewText(R.id.widget_countdown, rows.firstOrNull()?.countdown ?: "—")
        // 有項目但全部已過期時，不把「已過期」當第一列；改在頁尾顯示明確的空狀態訊息。
        val footer = if (rows.isEmpty() && items.isNotEmpty()) {
            ExpiryText.widgetEmptyText(items.size)
        } else {
            ExpiryText.widgetFooter(items.size)
        }
        views.setTextViewText(R.id.widget_footer, footer)
        views.setOnClickPendingIntent(R.id.widget_header, openAppIntent(context, HEADER_REQUEST_CODE, null))

        for (index in ROW_IDS.indices) {
            val entry = rows.getOrNull(index)
            if (entry == null) {
                views.setViewVisibility(ROW_IDS[index], View.GONE)
                continue
            }
            views.setViewVisibility(ROW_IDS[index], View.VISIBLE)
            views.setTextViewText(EMOJI_IDS[index], entry.emoji)
            views.setTextViewText(NAME_IDS[index], entry.name)
            views.setTextViewText(COUNTDOWN_IDS[index], entry.countdown)
            views.setOnClickPendingIntent(
                ROW_IDS[index],
                openAppIntent(context, ROW_REQUEST_CODE_BASE + index, entry.id)
            )
        }
        return views
    }

    private fun openAppIntent(context: Context, requestCode: Int, itemId: Long?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // 每列／標頭各自帶不同的 data URI，避免只靠 extras 區分的 PendingIntent 被系統視為同一個
            data = Uri.parse(if (itemId != null) ExpiryLinks.itemUri(itemId) else ExpiryLinks.listUri())
            if (itemId != null) putExtra(MainActivity.EXTRA_EXPIRY_ITEM_ID, itemId)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
