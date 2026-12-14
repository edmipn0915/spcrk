package com.spcrk.app.worker

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.spcrk.app.SCHEDULE_CHANNEL_ID
import com.spcrk.app.data.AppDatabase
import com.spcrk.app.data.ScheduledTask
import com.spcrk.app.domain.schedule.CronSchedule
import com.spcrk.app.domain.schedule.TaskAction
import java.io.File
import java.util.Locale

/**
 * 真正執行排程任務：
 *  - `notify`：發一則提醒通知（內容可自訂）；
 *  - `clean_cache`：計算並刪除 App 快取，回報釋放空間；
 *  - 執行後把 `lastRun` / `nextRun` 寫回資料庫，並掛上下一次一次性工作。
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

        val next = CronSchedule.nextRunEpochMillis(task.cronExpression, now)
            ?: (now + 60 * 60_000L)
        val updated = task.copy(lastRun = now, nextRun = next)
        runCatching { dao.update(updated) }
        notify(updated, summary)
        if (force) {
            // 「立即執行」不影響原本排程，但仍把它掛回去
            SchedulePlanner.schedule(applicationContext, updated)
        } else {
            SchedulePlanner.schedule(applicationContext, updated)
        }
        return Result.success()
    }

    private fun execute(task: ScheduledTask): String = when (TaskAction.fromId(task.action)) {
        TaskAction.NOTIFY -> task.actionParams.trim().ifBlank { task.name }
        TaskAction.CLEAN_CACHE -> {
            val freed = cleanCache(applicationContext)
            "已清理快取，釋放 ${formatBytes(freed)}"
        }
    }

    private fun notify(task: ScheduledTask, summary: String) {
        runCatching {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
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
            val notification = NotificationCompat.Builder(applicationContext, SCHEDULE_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("定時任務：${task.name}")
                .setContentText(summary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .build()
            manager.notify(task.id.toInt(), notification)
        }
    }

    private fun cleanCache(context: Context): Long {
        val root = context.cacheDir
        val files = root.walkBottomUp().filter { it.isFile }
        val size = files.sumOf { it.length() }
        root.walkBottomUp().filter { it != root }.forEach { runCatching { it.delete() } }
        return size
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1L shl 20 -> String.format(Locale.TAIWAN, "%.1f MB", bytes / 1048576.0)
        bytes >= 1L shl 10 -> String.format(Locale.TAIWAN, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
