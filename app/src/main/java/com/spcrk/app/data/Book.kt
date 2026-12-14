package com.spcrk.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 小說（書）。
 *
 * 封面與插圖都存在 App 私有目錄（`filesDir/novel_covers`、`filesDir/novel/<bookId>`），
 * 資料庫只存相對路徑，避免 SAF 授權失效後圖片不見。
 */
@Entity(tableName = "books")
data class Book(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val author: String = "",
    val description: String = "",
    val coverPath: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
