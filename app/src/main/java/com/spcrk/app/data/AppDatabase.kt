package com.spcrk.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DownloadHistory::class, Note::class, ChatMessage::class, McpServer::class, Skill::class, ScheduledTask::class, UsageRecord::class, Assistant::class, KnowledgeDocument::class, KnowledgeCategory::class, ExpiryItem::class, Book::class, Chapter::class],
    version = 8,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadHistoryDao(): DownloadHistoryDao
    abstract fun noteDao(): NoteDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun mcpServerDao(): McpServerDao
    abstract fun skillDao(): SkillDao
    abstract fun scheduledTaskDao(): ScheduledTaskDao
    abstract fun usageRecordDao(): UsageRecordDao
    abstract fun assistantDao(): AssistantDao
    abstract fun knowledgeDocumentDao(): KnowledgeDocumentDao
    abstract fun knowledgeCategoryDao(): KnowledgeCategoryDao
    abstract fun expiryDao(): ExpiryDao
    abstract fun bookDao(): BookDao
    abstract fun chapterDao(): ChapterDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * v5 → v6：新增「保質期」資料表。
         *
         * 注意：原本使用 `fallbackToDestructiveMigration()`，升級時遇到沒有遷移的版本
         * 會直接清空使用者資料。這裡改為明確遷移：寧可拋錯也不能靜默刪資料。
         * 之後每次新增/修改實體都必須補一個 `MIGRATION_n_n+1`。
         *
         * 這裡只能執行 v6 當時的凍結結構（[ExpirySchema.CREATE_TABLE_SQL_V6]）；
         * v7/v8 新增的欄位由後續 migration 的 `ALTER TABLE` 補上。
         */
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(ExpirySchema.CREATE_TABLE_SQL_V6)
            }
        }

        /** v6 → v7：新增小說（books / chapters + bookId 索引）。 */
        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(NovelSchema.CREATE_BOOKS_SQL)
                database.execSQL(NovelSchema.CREATE_CHAPTERS_SQL)
                database.execSQL(NovelSchema.CREATE_CHAPTERS_INDEX_SQL)
            }
        }

        /** v7 → v8：保質期新增購買日、保固月數與分類（見 [ExpirySchema.ALTER_SQL]）。 */
        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                ExpirySchema.ALTER_SQL.forEach { database.execSQL(it) }
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "spcrk_database"
                ).addMigrations(MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8).build()
                INSTANCE = instance
                instance
            }
        }
    }
}
