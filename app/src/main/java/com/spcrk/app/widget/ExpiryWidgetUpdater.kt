package com.spcrk.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.spcrk.app.data.AppDatabase
import com.spcrk.app.data.ExpiryItem
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 小工具更新入口。
 *
 * - [requestUpdate]：App 內資料異動後發一個 explicit broadcast，由 provider 在背景重畫；
 * - [updateAll]：拿到資料後直接更新所有小工具實例；
 * - [refreshFromDatabase]：provider 用（背景讀 DAO 再更新）。
 */
object ExpiryWidgetUpdater {

    const val ACTION_REFRESH = "com.spcrk.app.widget.REFRESH_EXPIRY"

    fun requestUpdate(context: Context) {
        runCatching {
            val intent = Intent(context, ExpiryWidgetProvider::class.java).apply { action = ACTION_REFRESH }
            context.sendBroadcast(intent)
        }
    }

    fun updateAll(context: Context, items: List<ExpiryItem>) {
        runCatching {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ExpiryWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = ExpiryWidgetRenderer.render(context, items, LocalDate.now().toEpochDay())
            ids.forEach { manager.updateAppWidget(it, views) }
        }
    }

    suspend fun refreshFromDatabase(context: Context) = withContext(Dispatchers.IO) {
        val items = runCatching {
            AppDatabase.getInstance(context).expiryDao().getAllOnce()
        }.getOrDefault(emptyList())
        updateAll(context, items)
    }
}
