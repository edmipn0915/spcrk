package com.spcrk.app.data

import androidx.sqlite.db.SupportSQLiteDatabase
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify

/**
 * 遷移與實體一致性檢查。
 *
 * 這裡刻意不啟用 Room 的 instrumentation 測試（本專案沒有 androidTest 環境，且 P1 不新增依賴）：
 * 改為用「遷移 SQL ↔ 實體欄位」的結構比對，專門抓「新增欄位卻忘記補 migration」這種錯誤
 * ——這正是先前 `fallbackToDestructiveMigration()` 會靜默掩蓋的問題。
 */
class ExpiryMigrationTest {

    private val sql: String = ExpirySchema.CREATE_TABLE_SQL
    private val v6Sql: String = ExpirySchema.CREATE_TABLE_SQL_V6

    /** v7/v8 才新增的三個欄位。 */
    private val v8Columns = setOf("purchaseEpochDay", "warrantyMonths", "category")

    private fun entityProperties(): Set<String> =
        ExpiryItem::class.java.declaredFields
            .filter { field -> !field.isSynthetic && !Modifier.isStatic(field.modifiers) }
            .map { it.name }
            .toSet()

    private fun sqlColumns(sqlText: String): Set<String> =
        Regex("`(\\w+)`\\s+(?:TEXT|INTEGER)")
            .findAll(sqlText)
            .map { it.groupValues[1] }
            .toSet()

    private fun alterColumns(): Set<String> =
        Regex("ADD COLUMN `(\\w+)`")
            .findAll(ExpirySchema.ALTER_SQL.joinToString("\n"))
            .map { it.groupValues[1] }
            .toSet()

    @Test
    fun `migration creates the expiry table`() {
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS `${ExpirySchema.TABLE_NAME}`"))
        assertTrue(sql.contains("PRIMARY KEY AUTOINCREMENT NOT NULL"))
    }

    @Test
    fun `migration columns match entity properties`() {
        assertEquals(entityProperties(), sqlColumns(sql))
    }

    @Test
    fun `v6 table has exactly the entity fields minus the three new ones`() {
        assertTrue(v6Sql.contains("CREATE TABLE IF NOT EXISTS `${ExpirySchema.TABLE_NAME}`"))
        assertEquals(entityProperties() - v8Columns, sqlColumns(v6Sql))
        v8Columns.forEach { column ->
            assertFalse("v6 must not contain v8 column $column", v6Sql.contains("`$column`"))
        }
    }

    @Test
    fun `v6 table plus alters covers the current entity`() {
        assertEquals(v8Columns, alterColumns())
        assertEquals(entityProperties(), sqlColumns(v6Sql) + alterColumns())
        // 目前（v8）的完整建表 SQL 仍與實體一致
        assertEquals(entityProperties(), sqlColumns(sql))
    }

    @Test
    fun `migration 5 to 6 creates the frozen v6 schema`() {
        val db = mock(SupportSQLiteDatabase::class.java)
        AppDatabase.MIGRATION_5_6.migrate(db)
        verify(db).execSQL(ExpirySchema.CREATE_TABLE_SQL_V6)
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
