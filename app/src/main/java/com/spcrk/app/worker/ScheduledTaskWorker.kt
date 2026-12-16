package com.spcrk.app.worker

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.spcrk.app.SCHEDULE_CHANNEL_ID
import com.spcrk.app.data.AppDatabase
import com.spcrk.app.data.ScheduledTask
import com.spcrk.app.domain.schedule.CacheCleanPolicy
import com.spcrk.app.domain.schedule.CronSchedule
import com.spcrk.app.domain.schedule.TaskAction
import java.util.Locale

/**
 * 真正執行排程任務：
 *  - `notify`：發一則提醒通知（內容可自訂）；
 *  - `clean_cache`：依 [CacheCleanPolicy] 白名單清除 App 自己可重建的快取，回報釋放空間；
 *  - 執行後把 `lastRun` / `nextRun` 寫回資料庫，並掛上下一次一次性工作。
 *
 * 通知開關關閉、系統通知關閉或缺少 POST_NOTIFICATIONS 權限時：**動作照常執行、DB 照常
 * 寫回、下一次排程照常掛**，只是不發通知。
 *
 * 若 WorkManager 提前喚醒（nextRun 還沒到）就不執行，只重新掛排程。
 */
class ScheduledTaskWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getLong("task_id", 0L)
        if (taskId <= 0L) return Result.success()
        val force = inputData.getBoolean(SchedulePlanner.KEY_FORCE, false)

        val dao = AppDatabase.getInstance(applicationContext).scheduledTaskDao()
        val task = dao.getByIdOnce(taskId) ?: return Result.success()
        if (!task.isEnabled && !force) return Result.success()

        val now = System.currentTimeMillis()
        if (!force && task.nextRun > now) {
            SchedulePlanner.schedule(applicationContext, task)
            return Result.success()
        }

        val summary = runCatching { execute(task) }
            .getOrElse { "執行失敗：${it.message ?: it.javaClass.simpleName}" }

        // cron 無效或永不成立（例如 2 月 31 日）時不排下一次；SchedulePlanner 會取消既有工作
        val next = CronSchedule.nextRunEpochMillis(task.cronExpression, now) ?: 0L
        val updated = task.copy(lastRun = now, nextRun = next)
        runCatching { dao.update(updated) }
        notify(updated, summary)
        // 立即執行（force）不影響原本排程，但同樣把下一次工作掛回去
        SchedulePlanner.schedule(applicationContext, updated)
        return Result.success()
    }

    private fun execute(task: ScheduledTask): String = when (TaskAction.fromId(task.action)) {
        TaskAction.NOTIFY -> task.actionParams.trim().ifBlank { task.name }
        TaskAction.CLEAN_CACHE -> {
            val freed = CacheCleanPolicy.clean(applicationContext.cacheDir).freedBytes
            "已清理快取，釋放 ${formatBytes(freed)}"
        }
    }

    private fun notify(task: ScheduledTask, summary: String) {
        val context = applicationContext
        val settings = NotificationPermissions.settings(context)
        // 通知被關閉／權限不足：只跳過通知，不影響上面已完成的動作與 DB 更新
        if (!NotificationPermissions.shouldNotify(context, settings)) return
        runCatching {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            // 確保通道存在：使用者可能從未開過排程頁，沒有通道會讓通知被系統靜默丟棄
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    android.app.NotificationChannel(
                        SCHEDULE_CHANNEL_ID,
                        "定時任務",
                        NotificationManager.IMPORTANCE_DEFAULT
                    )
                )
            }
            val notification = NotificationCompat.Builder(context, SCHEDULE_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("定時任務：${task.name}")
                .setContentText(summary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .applyTonePreferences(settings.sound, settings.vibration)
                .build()
            manager.notify(task.id.toInt(), notification)
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1L shl 20 -> String.format(Locale.TAIWAN, "%.1f MB", bytes / 1048576.0)
        bytes >= 1L shl 10 -> String.format(Locale.TAIWAN, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
