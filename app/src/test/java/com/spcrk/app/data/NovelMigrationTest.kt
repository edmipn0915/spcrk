package com.spcrk.app.data

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 小說資料表的遷移一致性檢查（與 [ExpiryMigrationTest] 相同的理由與手法）：
 * 用「遷移 SQL ↔ 實體欄位」的結構比對，抓「新增欄位卻忘記補 migration」。
 */
class NovelMigrationTest {

    private fun columnsOf(sql: String): Set<String> =
        Regex("`(\\w+)`\\s+(?:TEXT|INTEGER)").findAll(sql).map { it.groupValues[1] }.toSet()

    private fun propertiesOf(clazz: Class<*>): Set<String> =
        clazz.declaredFields
            .filter { field -> !field.isSynthetic && !Modifier.isStatic(field.modifiers) }
            .map { it.name }
            .toSet()

    @Test
    fun `books migration columns match the entity`() {
        assertEquals(propertiesOf(Book::class.java), columnsOf(NovelSchema.CREATE_BOOKS_SQL))
        assertTrue(NovelSchema.CREATE_BOOKS_SQL.contains("CREATE TABLE IF NOT EXISTS `books`"))
    }

    @Test
    fun `chapters migration columns match the entity`() {
        assertEquals(propertiesOf(Chapter::class.java), columnsOf(NovelSchema.CREATE_CHAPTERS_SQL))
        assertTrue(NovelSchema.CREATE_CHAPTERS_SQL.contains("CREATE TABLE IF NOT EXISTS `chapters`"))
    }

    @Test
    fun `chapters declare the cascade foreign key and index`() {
        assertTrue(NovelSchema.CREATE_CHAPTERS_SQL.contains("FOREIGN KEY(`bookId`) REFERENCES `books`(`id`)"))
        assertTrue(NovelSchema.CREATE_CHAPTERS_SQL.contains("ON DELETE CASCADE"))
        assertTrue(NovelSchema.CREATE_CHAPTERS_INDEX_SQL.contains("`index_chapters_bookId`"))
        assertTrue(NovelSchema.CREATE_CHAPTERS_INDEX_SQL.contains("(`bookId`)"))
    }

    @Test
    fun `cover path is nullable and ids are autoincrement`() {
        val coverLine = NovelSchema.CREATE_BOOKS_SQL.lines().first { it.contains("`coverPath`") }
        assertTrue(coverLine.contains("TEXT"))
        assertFalse(coverLine.contains("NOT NULL"))
        assertTrue(NovelSchema.CREATE_BOOKS_SQL.contains("PRIMARY KEY AUTOINCREMENT NOT NULL"))
        assertTrue(NovelSchema.CREATE_CHAPTERS_SQL.contains("PRIMARY KEY AUTOINCREMENT NOT NULL"))
    }
}
