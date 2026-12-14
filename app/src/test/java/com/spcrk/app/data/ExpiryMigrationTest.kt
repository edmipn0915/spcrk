package com.spcrk.app.data

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 遷移與實體一致性檢查。
 *
 * 這裡刻意不啟用 Room 的 instrumentation 測試（本專案沒有 androidTest 環境，且 P1 不新增依賴）：
 * 改為用「遷移 SQL ↔ 實體欄位」的結構比對，專門抓「新增欄位卻忘記補 migration」這種錯誤
 * ——這正是先前 `fallbackToDestructiveMigration()` 會靜默掩蓋的問題。
 */
class ExpiryMigrationTest {

    private val sql: String = ExpirySchema.CREATE_TABLE_SQL

    @Test
    fun `migration creates the expiry table`() {
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS `${ExpirySchema.TABLE_NAME}`"))
        assertTrue(sql.contains("PRIMARY KEY AUTOINCREMENT NOT NULL"))
    }

    @Test
    fun `migration columns match entity properties`() {
        val entityProperties = ExpiryItem::class.java.declaredFields
            .filter { field -> !field.isSynthetic && !Modifier.isStatic(field.modifiers) }
            .map { it.name }
            .toSet()

        val sqlColumns = Regex("`(\\w+)`\\s+(?:TEXT|INTEGER)")
            .findAll(sql)
            .map { it.groupValues[1] }
            .toSet()

        assertEquals(entityProperties, sqlColumns)
    }

    @Test
    fun `nullable photo column is declared without not null`() {
        val photoLine = sql.lines().first { it.contains("`photoPath`") }
        assertTrue(photoLine.contains("TEXT"))
        assertFalse(photoLine.contains("NOT NULL"))
    }

    @Test
    fun `not null columns are declared as such`() {
        listOf("name", "expiryEpochDay", "remindDaysBefore", "quantity", "note", "source", "ocrRaw", "createdAt", "updatedAt", "warrantyMonths", "category")
            .forEach { column ->
                val line = sql.lines().first { it.contains("`$column`") }
                assertTrue("$column should be NOT NULL", line.contains("NOT NULL"))
            }
    }

    @Test
    fun `v7 to v8 alters cover the new columns`() {
        assertEquals(3, ExpirySchema.ALTER_SQL.size)
        val joined = ExpirySchema.ALTER_SQL.joinToString("\n")
        assertTrue(joined.contains("`purchaseEpochDay`"))
        assertTrue(joined.contains("`warrantyMonths`"))
        assertTrue(joined.contains("`category`"))
        // NOT NULL 欄位必須帶 DEFAULT，否則既有資料列的 ADD COLUMN 會失敗
        assertTrue(joined.contains("DEFAULT 0"))
        assertTrue(joined.contains("DEFAULT 'other'"))
    }
}
