package com.spcrk.app.worker

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.spcrk.app.data.ScheduledTask
import com.spcrk.app.domain.schedule.CronSchedule
import java.util.concurrent.TimeUnit

/**
 * 把排程任務掛到 WorkManager：**一次性**工作在 cron 算出的下一個時間點執行，
 * 執行完由 [ScheduledTaskWorker] 自己掛下一次（比固定週期更準、也更省電）。
 */
object SchedulePlanner {

    const val KEY_FORCE = "force"
    private const val SCHEDULED_PREFIX = "task_"
    private const val NOW_PREFIX = "task_now_"

    fun schedule(context: Context, task: ScheduledTask) {
        if (!task.isEnabled) {
            cancel(context, task.id)
            return
        }
        val now = System.currentTimeMillis()
        val next = CronSchedule.nextRunEpochMillis(task.cronExpression, now) ?: return
        val delay = (next - now).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("task_id" to task.id))
            .addTag("scheduled_task_${task.id}")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            SCHEDULED_PREFIX + task.id,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    /** 使用者按「立即執行」：忽略 nextRun 直接跑一次。 */
    fun runNow(context: Context, task: ScheduledTask) {
        val request = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
            .setInputData(workDataOf("task_id" to task.id, KEY_FORCE to true))
            .addTag("scheduled_task_${task.id}")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            NOW_PREFIX + task.id,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancel(context: Context, taskId: Long) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(SCHEDULED_PREFIX + taskId)
        manager.cancelUniqueWork(NOW_PREFIX + taskId)
    }
}
