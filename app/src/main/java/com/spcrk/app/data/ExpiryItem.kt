package com.spcrk.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 保質期／保固項目。
 *
 * `expiryEpochDay` 存 `LocalDate.toEpochDay()`（以天為單位）而非 timestamp：
 * 到期日是「日曆日」概念，用 epoch day 可避免時區與夏令時間造成的位移。
 *
 * 新增欄位（v8）：
 *  - [purchaseEpochDay]：購買日期（可選），用於列表顯示與自動推算到期日；
 *  - [warrantyMonths]：保固月數（0 = 不自動推算）；
 *  - [category]：分類 key（見 `domain/expiry/ExpiryCategory`），預設 `other`。
 *
 * 兩個非空欄位都帶 `@ColumnInfo(defaultValue=...)`，讓 SQLite 的 `ADD COLUMN` 與
 * Room 的 schema 驗證一致（否則升級時 Room 會判定 migration 不完整）。
 */
@Entity(tableName = "expiry_items")
data class ExpiryItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val expiryEpochDay: Long,
    val remindDaysBefore: Int = 30,
    val quantity: String = "",
    val note: String = "",
    /** 相對路徑：filesDir/expiry_photos/<uuid>.jpg；可為 null（無照片）。 */
    val photoPath: String? = null,
    /** manual / ocr */
    val source: String = "manual",
    /** 產生此項目時的 OCR 原文，便於追溯與重新解析。 */
    val ocrRaw: String = "",
    /** 購買日期（可選）。 */
    val purchaseEpochDay: Long? = null,
    /** 保固月數；>0 且填了購買日時可自動推算到期日。 */
    @ColumnInfo(defaultValue = "0")
    val warrantyMonths: Int = 0,
    /** 分類 key（fridge / ac / tv / washer / phone / other）。 */
    @ColumnInfo(defaultValue = "'other'")
    val category: String = "other",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
