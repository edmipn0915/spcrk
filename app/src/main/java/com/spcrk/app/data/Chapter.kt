package com.spcrk.app.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 小說的章節。
 *
 * - `orderIndex` 決定章節順序（0 起算），重新排序時整批改寫；
 * - `charCount` 是**儲存時算好的**字數（不含空白），避免列表頁每次重算全文；
 * - 書被刪除時章節連帶 CASCADE 刪除。
 */
@Entity(
    tableName = "chapters",
    foreignKeys = [
        ForeignKey(
            entity = Book::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("bookId")]
)
data class Chapter(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val orderIndex: Int = 0,
    val title: String = "",
    val content: String = "",
    val charCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
