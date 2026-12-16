package com.spcrk.app.worker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import com.spcrk.app.domain.expiry.ExpiryLinks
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
 *  - 通知開關關閉、系統通知關閉或（API 33+）沒有 POST_NOTIFICATIONS 權限時**不發通知、
 *    也不記錄今天已提醒**（使用者當天稍後開權限仍收得到）；
 *  - 通知權限被拒 / 通知不可用時**吞掉例外並回 success**，不讓 WorkManager 無限重試；
 *  - 不論成功、due 為空、同日去重或跳過通知，最後都刷新桌面小工具的倒數。
 */
class ExpiryReminderWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        return try {
            checkAndNotify(context)
            Result.success()
        } catch (t: Throwable) {
            // 權限被拒（SecurityException）或通知服務不可用 → 不重試
            Result.success()
        } finally {
            // 小工具倒數跨日要刷新：due 為空、同日已提醒、通知被關閉或失敗的路徑也要跑
            ExpiryWidgetUpdater.requestUpdate(context)
        }
    }

    private suspend fun checkAndNotify(context: Context) {
        val today = LocalDate.now().toEpochDay()

        val items = AppDatabase.getInstance(context).expiryDao().getAllOnce()
        val due = ExpiryReminderPolicy.due(
            items.map { ReminderInput(it.id, it.name, it.expiryEpochDay, it.remindDaysBefore) },
            today
        )
        if (due.isEmpty()) return

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_LAST_NOTIFIED_DAY, Long.MIN_VALUE) == today) return

        val settings = NotificationPermissions.settings(context)
        if (!NotificationPermissions.shouldNotify(context, settings)) return

        postNotification(context, due, settings)
        prefs.edit().putLong(KEY_LAST_NOTIFIED_DAY, today).apply()
    }

    private fun postNotification(
        context: Context,
        due: List<ReminderCandidate>,
        settings: NotificationPermissions.Settings
    ) {
        val nearest = due.minByOrNull { it.daysLeft }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // data URI 讓這則通知的 PendingIntent 與小工具／其他通知區分開來（extras 不參與 filterEquals）
            data = Uri.parse(
                nearest?.let { ExpiryLinks.itemUri(it.itemId) } ?: ExpiryLinks.listUri()
            )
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
            .applyTonePreferences(settings.sound, settings.vibration)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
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
