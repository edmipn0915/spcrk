package com.spcrk.app.data

/**
 * 小說資料表的純 Kotlin 結構描述（不依賴 Room / Android）。
 *
 * 與 [ExpirySchema] 相同目的：讓「遷移 SQL ↔ 實體欄位」可以由 JVM 單元測試直接比對，
 * 避免新增欄位卻忘記補 migration。
 */
internal object NovelSchema {

    const val BOOKS_TABLE = "books"
    const val CHAPTERS_TABLE = "chapters"
    const val CHAPTERS_INDEX = "index_chapters_bookId"

    val CREATE_BOOKS_SQL: String = """
        CREATE TABLE IF NOT EXISTS `$BOOKS_TABLE` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `title` TEXT NOT NULL,
            `author` TEXT NOT NULL,
            `description` TEXT NOT NULL,
            `coverPath` TEXT,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL
        )
    """.trimIndent()

    val CREATE_CHAPTERS_SQL: String = """
        CREATE TABLE IF NOT EXISTS `$CHAPTERS_TABLE` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `bookId` INTEGER NOT NULL,
            `orderIndex` INTEGER NOT NULL,
            `title` TEXT NOT NULL,
            `content` TEXT NOT NULL,
            `charCount` INTEGER NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            FOREIGN KEY(`bookId`) REFERENCES `$BOOKS_TABLE`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
    """.trimIndent()

    val CREATE_CHAPTERS_INDEX_SQL: String =
        "CREATE INDEX IF NOT EXISTS `$CHAPTERS_INDEX` ON `$CHAPTERS_TABLE` (`bookId`)"
}
