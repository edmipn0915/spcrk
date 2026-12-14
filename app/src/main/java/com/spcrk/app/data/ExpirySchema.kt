package com.spcrk.app.data

/**
 * 資料庫結構的純 Kotlin 描述（不依賴 Room / Android）。
 *
 * 目的：讓「遷移 SQL」與「實體欄位」可以被 JVM 單元測試直接比對，
 * 避免新增欄位卻忘記更新 migration（曾因 `fallbackToDestructiveMigration()` 掩蓋這類問題）。
 */
internal object ExpirySchema {

    const val TABLE_NAME = "expiry_items"

    val CREATE_TABLE_SQL: String = """
        CREATE TABLE IF NOT EXISTS `$TABLE_NAME` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `name` TEXT NOT NULL,
            `expiryEpochDay` INTEGER NOT NULL,
            `remindDaysBefore` INTEGER NOT NULL,
            `quantity` TEXT NOT NULL,
            `note` TEXT NOT NULL,
            `photoPath` TEXT,
            `source` TEXT NOT NULL,
            `ocrRaw` TEXT NOT NULL,
            `purchaseEpochDay` INTEGER,
            `warrantyMonths` INTEGER NOT NULL DEFAULT 0,
            `category` TEXT NOT NULL DEFAULT 'other',
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL
        )
    """.trimIndent()

    /**
     * v7 → v8 的 `ALTER TABLE` 語句。
     *
     * 兩個 NOT NULL 欄位必須帶 DEFAULT，否則既有資料列會讓 SQLite 拒絕 `ADD COLUMN`；
     * `purchaseEpochDay` 可空，不需要 DEFAULT。
     */
    val ALTER_SQL: List<String> = listOf(
        "ALTER TABLE `$TABLE_NAME` ADD COLUMN `purchaseEpochDay` INTEGER",
        "ALTER TABLE `$TABLE_NAME` ADD COLUMN `warrantyMonths` INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE `$TABLE_NAME` ADD COLUMN `category` TEXT NOT NULL DEFAULT 'other'"
    )
}
