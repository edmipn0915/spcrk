package com.spcrk.app.data

/**
 * 資料庫結構的純 Kotlin 描述（不依賴 Room / Android）。
 *
 * 目的：讓「遷移 SQL」與「實體欄位」可以被 JVM 單元測試直接比對，
 * 避免新增欄位卻忘記更新 migration（曾因 `fallbackToDestructiveMigration()` 掩蓋這類問題）。
 */
internal object ExpirySchema {

    const val TABLE_NAME = "expiry_items"

    /**
     * v6 凍結的建表 SQL（只含當時的 11 個欄位）。
     *
     * `MIGRATION_5_6` 必須永遠執行這份 SQL，而不是最新的 [CREATE_TABLE_SQL]：
     * 否則舊版 App（資料庫版本 5）升級時會直接建出 v8 的表，接著 `MIGRATION_7_8`
     * 的 `ALTER TABLE ADD COLUMN` 會因欄位已存在而失敗。新增欄位時請走新的 migration。
     */
    val CREATE_TABLE_SQL_V6: String = """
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
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL
        )
    """.trimIndent()

    /** 目前（v8）的完整建表 SQL；僅供新安裝／一致性測試比對，不用於 v5→v6 遷移。 */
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
