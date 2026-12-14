package com.spcrk.app.domain.expiry

import java.time.LocalDate
import java.time.YearMonth

/**
 * 保固期推算（純 Kotlin，可單元測試）。
 *
 * 規則：以「購買日 + N 個月」計算到期日；若目標月份沒有對應日期就夾到月底
 * （1/31 + 1 個月 → 2/28 或 2/29；2/29 + 12 個月 → 2/28）。
 */
object WarrantyMath {

    fun addMonths(epochDay: Long, months: Int): Long {
        require(months >= 0) { "months must not be negative" }
        if (months == 0) return epochDay
        val purchase = LocalDate.ofEpochDay(epochDay)
        val target = YearMonth.from(purchase).plusMonths(months.toLong())
        val day = minOf(purchase.dayOfMonth, target.lengthOfMonth())
        return target.atDay(day).toEpochDay()
    }

    /** 購買日或保固月數缺一就回 null（不強迫使用者填）。 */
    fun expiryFromPurchase(purchaseEpochDay: Long?, warrantyMonths: Int): Long? {
        if (purchaseEpochDay == null || warrantyMonths <= 0) return null
        return addMonths(purchaseEpochDay, warrantyMonths)
    }
}
