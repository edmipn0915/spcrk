package com.spcrk.app.worker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.spcrk.app.data.SettingsStore
import com.spcrk.app.getAppContainer

/**
 * 通知設定與系統權限的 Android 端檢查；「該不該發」的純邏輯在 [NotificationGate]。
 *
 * 背景 Worker 可能在新行程中先於 Activity 啟動，此時 [SettingsStore] 尚未 `init`，
 * 所以讀設定前先確保它已從 SharedPreferences 載入（重複 init 會重新讀取同一份 prefs，無害）。
 */
object NotificationPermissions {

    data class Settings(
        val enabled: Boolean,
        val sound: Boolean,
        val vibration: Boolean
    )

    private val DEFAULTS = Settings(enabled = true, sound = true, vibration = true)

    fun systemNotificationsEnabled(context: Context): Boolean =
        runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)

    fun postNotificationsPermissionGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < NotificationGate.POST_NOTIFICATIONS_SDK ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** 讀取目前通知設定（通知開關／音效／震動）。 */
    fun settings(context: Context): Settings = runCatching {
        val app = context.applicationContext
        SettingsStore.initInstance(app)
        val store = getAppContainer(app).settingsStore
        Settings(
            enabled = store.notificationEnabledFlow.value,
            sound = store.notificationSoundFlow.value,
            vibration = store.notificationVibrationFlow.value
        )
    }.getOrDefault(DEFAULTS)

    /** 依 [NotificationGate] 判斷現在是否允許發通知。 */
    fun shouldNotify(context: Context, settings: Settings = settings(context)): Boolean =
        NotificationGate.shouldNotify(
            settingEnabled = settings.enabled,
            systemNotificationsEnabled = systemNotificationsEnabled(context),
            permissionGranted = postNotificationsPermissionGranted(context),
            sdkInt = Build.VERSION.SDK_INT
        )
}

/**
 * 音效／震動偏好套用到通知 Builder 的盡力而為實作。
 *
 * Android 8+ 的通知音效與震動主要由 NotificationChannel 決定，Builder 端只能設定
 * legacy 欄位；這裡在使用者把兩者都關掉時呼叫 `setSilent(true)`，其他組合盡量關閉
 * 對應欄位（實際仍以系統通道設定為準）。
 */
@Suppress("DEPRECATION")
fun NotificationCompat.Builder.applyTonePreferences(sound: Boolean, vibration: Boolean): NotificationCompat.Builder =
    apply {
        if (!sound) setSound(null)
        if (!vibration) setVibrate(null)
        if (!sound && !vibration) setSilent(true)
    }
