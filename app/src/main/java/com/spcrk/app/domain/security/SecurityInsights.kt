package com.spcrk.app.domain.security

import java.util.Locale

/**
 * 使用時間統計的排名與格式化（純 Kotlin，可單元測試）。
 */
data class AppUsage(
    val packageName: String,
    val label: String,
    val totalTimeMs: Long,
    val receivedBytes: Long = 0L,
    val transmittedBytes: Long = 0L
)

object UsageRanking {

    /**
     * 合併同名套件、濾掉 0 用量、依時間降冪取前 [limit] 名。
     * `label` 為空時用套件名顯示。
     */
    fun rank(entries: List<AppUsage>, limit: Int = 10): List<AppUsage> {
        if (limit <= 0) return emptyList()
        val merged = LinkedHashMap<String, AppUsage>()
        entries.forEach { entry ->
            if (entry.totalTimeMs <= 0L && entry.receivedBytes <= 0L && entry.transmittedBytes <= 0L) return@forEach
            val existing = merged[entry.packageName]
            merged[entry.packageName] = if (existing == null) {
                entry.copy(label = entry.label.ifBlank { entry.packageName })
            } else {
                existing.copy(
                    totalTimeMs = existing.totalTimeMs + entry.totalTimeMs,
                    receivedBytes = existing.receivedBytes + entry.receivedBytes,
                    transmittedBytes = existing.transmittedBytes + entry.transmittedBytes
                )
            }
        }
        return merged.values
            .sortedWith(compareByDescending<AppUsage> { it.totalTimeMs }.thenBy { it.label })
            .take(limit)
    }

    /** 例如 `1 小時 23 分`、`5 分`、`< 1 分`。 */
    fun formatDuration(millis: Long): String = when {
        millis <= 0L -> "0 分"
        millis < 60_000L -> "< 1 分"
        else -> {
            val minutes = millis / 60_000L
            val hours = minutes / 60L
            val rest = minutes % 60L
            if (hours > 0L) "$hours 小時 $rest 分" else "$rest 分"
        }
    }

    fun formatBytes(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> String.format(Locale.US, "%.0f KB", bytes / (1L shl 10).toDouble())
        else -> "$bytes B"
    }
}

/**
 * 「危險權限」統計：哪些敏感權限被幾個 App 持有。
 *
 * 這只是**可觀測性**，不是攔截；真正的權限控制仍由系統負責。
 */
data class PermissionUsage(val permission: String, val appCount: Int)

object SensitivePermissions {

    /** Android 的 dangerous 權限（精選常見者；名稱即 Manifest 字串）。 */
    val DANGEROUS: List<String> = listOf(
        "android.permission.CAMERA",
        "android.permission.RECORD_AUDIO",
        "android.permission.ACCESS_FINE_LOCATION",
        "android.permission.ACCESS_COARSE_LOCATION",
        "android.permission.ACCESS_BACKGROUND_LOCATION",
        "android.permission.READ_CONTACTS",
        "android.permission.WRITE_CONTACTS",
        "android.permission.READ_SMS",
        "android.permission.SEND_SMS",
        "android.permission.READ_CALL_LOG",
        "android.permission.WRITE_CALL_LOG",
        "android.permission.CALL_PHONE",
        "android.permission.READ_PHONE_STATE",
        "android.permission.READ_EXTERNAL_STORAGE",
        "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_MEDIA_AUDIO",
        "android.permission.BODY_SENSORS",
        "android.permission.ACTIVITY_RECOGNITION",
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.PACKAGE_USAGE_STATS",
        "android.permission.QUERY_ALL_PACKAGES"
    )

    fun isDangerous(permission: String): Boolean = permission in DANGEROUS

    /** 簡短中文名稱（UI 用；找不到就回原字串去掉前綴）。 */
    fun shortName(permission: String): String = when (permission) {
        "android.permission.CAMERA" -> "相機"
        "android.permission.RECORD_AUDIO" -> "麥克風"
        "android.permission.ACCESS_FINE_LOCATION" -> "精確定位"
        "android.permission.ACCESS_COARSE_LOCATION" -> "粗略定位"
        "android.permission.ACCESS_BACKGROUND_LOCATION" -> "背景定位"
        "android.permission.READ_CONTACTS" -> "讀取聯絡人"
        "android.permission.WRITE_CONTACTS" -> "寫入聯絡人"
        "android.permission.READ_SMS" -> "讀取簡訊"
        "android.permission.SEND_SMS" -> "傳送簡訊"
        "android.permission.READ_CALL_LOG" -> "讀取通話紀錄"
        "android.permission.WRITE_CALL_LOG" -> "寫入通話紀錄"
        "android.permission.CALL_PHONE" -> "直接撥號"
        "android.permission.READ_PHONE_STATE" -> "電話狀態"
        "android.permission.READ_EXTERNAL_STORAGE" -> "讀取儲存空間"
        "android.permission.WRITE_EXTERNAL_STORAGE" -> "寫入儲存空間"
        "android.permission.READ_MEDIA_IMAGES" -> "讀取照片"
        "android.permission.READ_MEDIA_VIDEO" -> "讀取影片"
        "android.permission.READ_MEDIA_AUDIO" -> "讀取音訊"
        "android.permission.BODY_SENSORS" -> "身體感測器"
        "android.permission.ACTIVITY_RECOGNITION" -> "活動辨識"
        "android.permission.POST_NOTIFICATIONS" -> "通知"
        "android.permission.SYSTEM_ALERT_WINDOW" -> "懸浮視窗"
        "android.permission.PACKAGE_USAGE_STATS" -> "使用狀況存取"
        "android.permission.QUERY_ALL_PACKAGES" -> "查詢所有套件"
        else -> permission.substringAfterLast('.')
    }

    /** 依「持有 App 數」降冪排序，只留被至少一個 App 持有的權限。 */
    fun summarize(usage: Map<String, Int>, limit: Int = 10): List<PermissionUsage> =
        usage.entries
            .filter { it.value > 0 && isDangerous(it.key) }
            .map { PermissionUsage(it.key, it.value) }
            .sortedWith(compareByDescending<PermissionUsage> { it.appCount }.thenBy { it.permission })
            .take(limit)
}

/** 給使用者複製到電腦執行的 ADB 指令（App 本身無法執行）。 */
object AdbCommands {

    fun grantUsageAccess(packageName: String): String =
        "adb shell appops set $packageName GET_USAGE_STATS allow"

    fun revokeUsageAccess(packageName: String): String =
        "adb shell appops set $packageName GET_USAGE_STATS deny"

    fun dumpPermissions(packageName: String): String =
        "adb shell dumpsys package $packageName | grep -A 200 \"requested permissions\""

    fun listBootReceivers(): String =
        "adb shell cmd package query-receivers --brief -a android.intent.action.BOOT_COMPLETED"

    fun batteryStats(): String = "adb shell dumpsys batterystats --charged"
}
