package com.spcrk.app.worker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.spcrk.app.data.SettingsStore
import com.spcrk.app.getAppContainer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 自動備份的純邏輯（不依賴 Android，可在 JVM 單元測試）：
 *  - [shouldSchedule]：開關開啟且已選了備份資料夾才需要排程；
 *  - [fileName]：自動備份檔名，依指定時區產生 `spcrk_auto_yyyyMMdd_HHmmss.json`（ASCII、每秒唯一）。
 */
object AutoBackupPolicy {

    private val FILE_TIME_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)

    fun shouldSchedule(autoBackup: Boolean, backupPath: String): Boolean =
        autoBackup && backupPath.isNotBlank()

    fun fileName(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val stamp = FILE_TIME_FORMAT.withZone(zone).format(Instant.ofEpochMilli(nowMillis))
        return "spcrk_auto_$stamp.json"
    }
}

/** 目前的自動備份設定（開關 + 備份資料夾 tree Uri 字串）。 */
internal data class AutoBackupSettings(
    val enabled: Boolean,
    val backupPath: String
)

/**
 * 自動備份的 WorkManager 排程器。
 *
 * `auto_backup_daily` 是唯一的 unique work 名稱：設定開啟且資料夾非空白時以 UPDATE 掛上
 * 24 小時週期的 [AutoBackupWorker]；否則取消。只操作這一個名稱的工作，不碰下載、
 * 排程任務（`task_*`）或保質期提醒（`expiry_reminder_daily`）等其他 WorkManager 工作。
 *
 * 背景 Worker 可能在新行程中先於 Activity 啟動，讀設定前先 [SettingsStore.initInstance]
 * 確保已從 SharedPreferences 載入（與 NotificationPermissions.settings 相同做法）。
 */
object AutoBackupPlanner {

    /** unique periodic work 名稱（同時作為診斷用 tag）。 */
    const val UNIQUE_WORK_NAME = "auto_backup_daily"

    private const val REPEAT_HOURS = 24L
    private const val INITIAL_DELAY_MINUTES = 10L

    /**
     * 依目前設定重新同步 `auto_backup_daily`：該排程就排程（UPDATE），不該排程就取消。
     * 任何失敗（設定讀取、WorkManager 未初始化等）都吞掉，不影響呼叫端流程。
     */
    fun sync(context: Context) {
        runCatching {
            val app = context.applicationContext
            val settings = readSettings(app)
            val workManager = WorkManager.getInstance(app)
            if (AutoBackupPolicy.shouldSchedule(settings.enabled, settings.backupPath) &&
                hasPersistedWritePermission(app, settings.backupPath)
            ) {
                val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(REPEAT_HOURS, TimeUnit.HOURS)
                    .setInitialDelay(INITIAL_DELAY_MINUTES, TimeUnit.MINUTES)
                    .addTag(UNIQUE_WORK_NAME)
                    .build()
                workManager.enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request
                )
            } else {
                // 關掉開關、還沒選資料夾，或已無持久化寫入權限：不留下自動備份的殭屍工作
                workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            }
        }
    }

    /**
     * backupPath 對應的 SAF tree Uri 是否仍持有「持久化寫入權限」。
     * 還原自其他裝置的設定不會帶著授權，或被系統收回時，背景 Worker 不可能寫入，
     * 因此 [sync] 不應排程、UI 也用它顯示警告。
     */
    fun hasPersistedWritePermission(context: Context, backupPath: String): Boolean {
        if (backupPath.isBlank()) return false
        return runCatching {
            val uri = android.net.Uri.parse(backupPath)
            context.applicationContext.contentResolver.persistedUriPermissions
                .any { it.uri == uri && it.isWritePermission }
        }.getOrDefault(false)
    }

    /**
     * 讀取目前的自動備份設定（[sync] 與 [AutoBackupWorker] 執行前都會呼叫，確保排程後
     * 改動設定能即時反映）。讀取失敗時丟出例外，由呼叫端決定回退行為。
     */
    internal fun readSettings(context: Context): AutoBackupSettings {
        val app = context.applicationContext
        SettingsStore.initInstance(app)
        val store = getAppContainer(app).settingsStore
        return AutoBackupSettings(
            enabled = store.autoBackupFlow.value,
            backupPath = store.backupPathFlow.value
        )
    }
}
