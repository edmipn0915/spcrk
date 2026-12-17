package com.spcrk.app.worker

import android.content.Context
import com.spcrk.app.data.AppDatabase
import com.spcrk.app.widget.ExpiryWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 還原/啟動後重新掛上背景工作（啟用中的排程任務、保質期每日提醒、自動備份、小工具刷新）。
 *
 * 呼叫點：
 *  - `MainActivity` 啟動時（[onAppStart]）
 *  - 備份還原成功後（`DataSettingsScreen.doRestore` → [afterRestore]）
 *
 * 實作冪等（全部用 REPLACE／KEEP／UPDATE 的 unique work），且**只**操作
 * `task_<id>` / `task_now_<id>`、保質期提醒的 `expiry_reminder_daily` 與自動備份的
 * `auto_backup_daily`，絕不取消下載或其他功能的 WorkManager 工作。
 */
object WorkResync {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun afterRestore(context: Context) = resync(context)

    fun onAppStart(context: Context) = resync(context)

    private fun resync(context: Context) {
        val app = context.applicationContext
        // 非 suspend：背景執行，不阻塞 Activity onCreate / 還原流程
        scope.launch {
            runCatching { resyncBlocking(app) }
        }
    }

    private suspend fun resyncBlocking(context: Context) {
        val app = context.applicationContext

        // 1) 排程任務：讀 DB。讀不到就不動既有工作（避免誤取消）。
        //    啟用中的重掛（REPLACE 冪等）；停用的取消（SchedulePlanner.schedule 內部處理）。
        //    追蹤清單裡已不在 DB 的 id（還原/清空後遺留的舊工作）也一併取消。
        val tasks = runCatching {
            AppDatabase.getInstance(app).scheduledTaskDao().getAllOnce()
        }.getOrNull()
        if (tasks != null) {
            val knownIds = tasks.mapTo(mutableSetOf()) { it.id }
            SchedulePlanner.trackedTaskIds(app)
                .filter { it !in knownIds }
                .forEach { SchedulePlanner.cancel(app, it) }
            tasks.forEach { SchedulePlanner.schedule(app, it) }
        }

        // 2) 保質期每日提醒（ExistingPeriodicWorkPolicy.KEEP：已存在就保留，不重置排程）
        ExpiryReminderWorker.schedule(app)

        // 3) 桌面小工具立即重畫（還原/清空後資料已變；倒數也依今天重算）
        ExpiryWidgetUpdater.requestUpdate(app)

        // 4) 自動備份：依還原/啟動後的設定重掛（UPDATE）或取消 auto_backup_daily
        AutoBackupPlanner.sync(app)
    }
}
