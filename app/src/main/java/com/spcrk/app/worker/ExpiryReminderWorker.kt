package com.spcrk.app.worker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.spcrk.app.EXPIRY_CHANNEL_ID
import com.spcrk.app.MainActivity
import com.spcrk.app.data.AppDatabase
import com.spcrk.app.domain.expiry.ExpiryReminderPolicy
import com.spcrk.app.domain.expiry.ExpiryText
import com.spcrk.app.domain.expiry.ReminderCandidate
import com.spcrk.app.domain.expiry.ReminderInput
import com.spcrk.app.widget.ExpiryWidgetUpdater
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * 每日檢查即將到期的保質期項目並發一則彙總通知。
 *
 * 設計取捨：
 *  - 同一天只提醒一次（prefs 記 `last_notified_epoch_day`）；
 *  - 已過期項目不提醒（避免清單積壓後天天吵）；
 *  - 通知權限被拒 / 通知不可用時**吞掉例外並回 success**，不讓 WorkManager 無限重試。
 */
class ExpiryReminderWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val today = LocalDate.now().toEpochDay()

        val items = AppDatabase.getInstance(context).expiryDao().getAllOnce()
        val due = ExpiryReminderPolicy.due(
            items.map { ReminderInput(it.id, it.name, it.expiryEpochDay, it.remindDaysBefore) },
            today
        )
        if (due.isEmpty()) return Result.success()

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_LAST_NOTIFIED_DAY, Long.MIN_VALUE) == today) return Result.success()

        return try {
            postNotification(context, due)
            prefs.edit().putLong(KEY_LAST_NOTIFIED_DAY, today).apply()
            Result.success()
        } catch (t: Throwable) {
            // 權限被拒（SecurityException）或通知服務不可用 → 不重試
            Result.success()
        }
    }

    private fun postNotification(context: Context, due: List<ReminderCandidate>) {
        val nearest = due.minByOrNull { it.daysLeft }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            nearest?.let { putExtra(MainActivity.EXTRA_EXPIRY_ITEM_ID, it.itemId) }
        }
        // requestCode 用 itemId 區分，避免多則通知互相覆蓋
        val requestCode = ((nearest?.itemId ?: 0L).toInt() and 0xFFFF)
            .let { if (it == 0) NOTIFICATION_ID else it }
        val pendingIntent = PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = ExpiryText.notificationBody(due)
        val notification = NotificationCompat.Builder(context, EXPIRY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(ExpiryText.notificationTitle(due.size))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        // 通知發完順便刷新桌面小工具（倒數跨日）
        ExpiryWidgetUpdater.requestUpdate(context)
    }

    companion object {
        private const val UNIQUE_NAME = "expiry_reminder_daily"
        private const val PREFS_NAME = "expiry_reminder"
        private const val KEY_LAST_NOTIFIED_DAY = "last_notified_epoch_day"
        private const val NOTIFICATION_ID = 3001
        private const val REMIND_HOUR = 9

        /** 排入每日檢查；對齊下一個 09:00，已存在則保留（不重置排程）。 */
        fun schedule(context: Context) {
            runCatching {
                val now = LocalDateTime.now()
                var next = now.toLocalDate().atTime(REMIND_HOUR, 0)
                if (!next.isAfter(now)) next = next.plusDays(1)
                val delayMs = Duration.between(now, next).toMillis().coerceAtLeast(0L)

                val request = PeriodicWorkRequestBuilder<ExpiryReminderWorker>(1, TimeUnit.DAYS)
                    .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                    .build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    UNIQUE_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            }
        }
    }
}
