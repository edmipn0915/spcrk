package com.spcrk.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 保固/保質桌面小工具：顯示最近到期的 3 件商品與倒數。
 *
 * 更新策略：
 *  - 系統 `onUpdate`（加到桌面、重開機等）→ 背景讀 DB 重畫；
 *  - App 內新增/修改/刪除 → [ExpiryWidgetUpdater.requestUpdate] 廣播；
 *  - 每日提醒 worker 發通知後也會廣播一次；
 *  - `updatePeriodMillis = 0`，不靠系統輪詢（省電）。
 */
class ExpiryWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val items = runCatching {
                    com.spcrk.app.data.AppDatabase.getInstance(context).expiryDao().getAllOnce()
                }.getOrDefault(emptyList())
                val views = ExpiryWidgetRenderer.render(
                    context,
                    items,
                    java.time.LocalDate.now().toEpochDay()
                )
                appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, views) }
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ExpiryWidgetUpdater.ACTION_REFRESH) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    ExpiryWidgetUpdater.refreshFromDatabase(context)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
