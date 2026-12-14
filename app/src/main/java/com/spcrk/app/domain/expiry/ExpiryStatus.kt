package com.spcrk.app.domain.expiry

/**
 * 保質期狀態分類與剩餘天數計算。
 *
 * 純 Kotlin（不依賴 Android / 系統時鐘）：`todayEpochDay` 由呼叫端傳入，方便測試。
 */
enum class ExpiryBucket {
    /** 已過期 */
    EXPIRED,

    /** 今天到 7 天內 */
    WITHIN_7,

    /** 8 到 30 天 */
    WITHIN_30,

    /** 30 天以後 */
    LATER
}

object ExpiryStatus {

    const val WITHIN_7_DAYS = 7L
    const val WITHIN_30_DAYS = 30L

    /** 正數＝還剩幾天；0＝今天到期；負數＝已過期幾天。 */
    fun daysLeft(expiryEpochDay: Long, todayEpochDay: Long): Long = expiryEpochDay - todayEpochDay

    fun bucket(expiryEpochDay: Long, todayEpochDay: Long): ExpiryBucket {
        val left = daysLeft(expiryEpochDay, todayEpochDay)
        return when {
            left < 0L -> ExpiryBucket.EXPIRED
            left <= WITHIN_7_DAYS -> ExpiryBucket.WITHIN_7
            left <= WITHIN_30_DAYS -> ExpiryBucket.WITHIN_30
            else -> ExpiryBucket.LATER
        }
    }
}
