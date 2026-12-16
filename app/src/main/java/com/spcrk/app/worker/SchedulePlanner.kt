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
 *
 * 只會操作 `task_<id>` / `task_now_<id>` 這兩種與排程任務相關的 unique work 名稱，
 * 不會碰下載或其他功能的背景工作。
 *
 * 另外在 SharedPreferences 記住「曾經掛過工作的任務 id」：資料庫被還原/清空後，
 * [WorkResync] 才能據此取消已不存在任務留下的過期工作。
 */
object SchedulePlanner {

    const val KEY_FORCE = "force"
    const val SCHEDULED_PREFIX = "task_"
    const val NOW_PREFIX = "task_now_"

    private const val TRACKING_PREFS = "schedule_planner_tracking"
    private const val KEY_TRACKED_IDS = "tracked_task_ids"

    fun schedule(context: Context, task: ScheduledTask) {
        if (!task.isEnabled) {
            cancel(context, task.id)
            return
        }
        val now = System.currentTimeMillis()
        val next = CronSchedule.nextRunEpochMillis(task.cronExpression, now)
        if (next == null) {
            // 無效或永遠不會成立的 cron（例如 2 月 31 日）：取消舊的一次性工作，不留下沿用舊排程的殭屍工作
            cancel(context, task.id)
            return
        }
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
        rememberTaskId(context, task.id)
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
        rememberTaskId(context, task.id)
    }

    fun cancel(context: Context, taskId: Long) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(SCHEDULED_PREFIX + taskId)
        manager.cancelUniqueWork(NOW_PREFIX + taskId)
        forgetTaskId(context, taskId)
    }

    /** 曾經掛過排程工作的任務 id（含已停用、但尚未被重同步取消的）。 */
    fun trackedTaskIds(context: Context): Set<Long> =
        trackingPrefs(context)
            .getStringSet(KEY_TRACKED_IDS, emptySet())
            .orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    private fun trackingPrefs(context: Context) =
        context.applicationContext.getSharedPreferences(TRACKING_PREFS, Context.MODE_PRIVATE)

    private fun rememberTaskId(context: Context, taskId: Long) {
        val prefs = trackingPrefs(context)
        val ids = (prefs.getStringSet(KEY_TRACKED_IDS, emptySet()) ?: emptySet()).toMutableSet()
        if (ids.add(taskId.toString())) {
            prefs.edit().putStringSet(KEY_TRACKED_IDS, ids).apply()
        }
    }

    private fun forgetTaskId(context: Context, taskId: Long) {
        val prefs = trackingPrefs(context)
        val ids = (prefs.getStringSet(KEY_TRACKED_IDS, emptySet()) ?: emptySet()).toMutableSet()
        if (ids.remove(taskId.toString())) {
            prefs.edit().putStringSet(KEY_TRACKED_IDS, ids).apply()
        }
    }
}
