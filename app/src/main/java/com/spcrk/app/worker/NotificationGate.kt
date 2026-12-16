package com.spcrk.app.worker

/**
 * 通知發送閘門（純 Kotlin、不碰 Android API，可在 JVM 單元測試）。
 *
 * 三個條件都成立才發通知：
 *  1. App 內設定「通知開關」開啟（`SettingsStore.notificationEnabledFlow`）；
 *  2. 系統層級通知未被關閉（`NotificationManagerCompat.areNotificationsEnabled`）；
 *  3. Android 13（API 33）以上已取得 `POST_NOTIFICATIONS` 執行期權限
 *     （API 32 以下安裝時即授予，不需檢查）。
 *
 * 呼叫端行為：閘門沒過時**不可**寫下「今日已提醒」（否則使用者當天稍後開啟權限
 * 或打開通知開關就永遠收不到當天的提醒）；排程任務仍要照常執行與寫回 DB。
 */
object NotificationGate {

    /** 需要 `POST_NOTIFICATIONS` 執行期權限的起始 API（Android 13 / Tiramisu）。 */
    const val POST_NOTIFICATIONS_SDK = 33

    fun shouldNotify(
        settingEnabled: Boolean,
        systemNotificationsEnabled: Boolean,
        permissionGranted: Boolean,
        sdkInt: Int
    ): Boolean {
        if (!settingEnabled) return false
        if (!systemNotificationsEnabled) return false
        if (sdkInt >= POST_NOTIFICATIONS_SDK && !permissionGranted) return false
        return true
    }
}
