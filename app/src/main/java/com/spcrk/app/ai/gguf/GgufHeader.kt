package com.spcrk.app.ai.gguf

import java.io.File

/** 從 GGUF 檔頭取得的中繼資訊。個別欄位取不到時為 null，不影響其他欄位。 */
data class GgufInfo(
    val name: String?,
    val architecture: String?,
    val tensorCount: Long,
    val metadataCount: Long,
    val version: Int
)

/**
 * GGUF 檔頭解析。
 *
 * 只讀開頭的中繼資料（metadata KV），不碰 tensor 資料，所以讀一小段前綴即可。
 * 目的是讓「使用者自己放到手機上的 GGUF」也能顯示正確名稱與型別，
 * 不必再維護一份硬編碼的模型清單。
 */
object GgufHeader {

    private const val MAGIC = "GGUF"
    private const val KEY_NAME = "general.name"
    private const val KEY_ARCHITECTURE = "general.architecture"

    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12

    /** 一般模型的中繼資料都在前幾百 KB 內；放大只是保險，讀取成本仍可忽略。 */
    const val DEFAULT_PREFIX_BYTES = 4 * 1024 * 1024

    private val EMBEDDING_ARCHITECTURES =
        setOf("bert", "nomic-bert", "jina-bert-v2", "jina-bert-v3")

    /** 依 architecture 推測是否為嵌入模型（純啟發式：bert 系列目前涵蓋 bge / text2vec）。 */
    fun isEmbeddingArchitecture(architecture: String?): Boolean =
        architecture != null && EMBEDDING_ARCHITECTURES.contains(architecture.lowercase())

    fun read(file: File, maxBytes: Int = DEFAULT_PREFIX_BYTES): GgufInfo? {
        if (!file.isFile || file.length() <= 0L) return null
        return try {
            file.inputStream().use { input ->
                val limit = minOf(file.length(), maxBytes.toLong()).toInt()
                val buffer = ByteArray(limit)
                var read = 0
                while (read < limit) {
                    val n = input.read(buffer, read, limit - read)
                    if (n <= 0) break
                    read += n
                }
                if (read <= 0) null else parse(if (read == limit) buffer else buffer.copyOf(read))
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 解析一段（可能被截斷的）GGUF 開頭。
     * 只有在連 magic 或版本都讀不到時回 null；資料中途不夠用時回傳已解出的部分。
     */
    fun parse(bytes: ByteArray): GgufInfo? {
        val reader = Reader(bytes)
        if (reader.readAscii(MAGIC.length) != MAGIC) return null
        val version = reader.readU32() ?: return null
        val tensorCount = reader.readU64() ?: return null
        val metadataCount = reader.readU64() ?: return null

        var name: String? = null
        var architecture: String? = null
        var index = 0L
        while (index < metadataCount) {
            val key = reader.readString() ?: break
            val type = reader.readU32() ?: break
            if ((key == KEY_NAME || key == KEY_ARCHITECTURE) && type == TYPE_STRING) {
                val value = reader.readString() ?: break
                if (key == KEY_NAME) name = value else architecture = value
            } else if (!reader.skipValue(type)) {
                break
            }
            index++
        }
        return GgufInfo(name, architecture, tensorCount, metadataCount, version)
    }

    private class Reader(private val bytes: ByteArray) {

        private var pos = 0

        private fun has(n: Long): Boolean = n >= 0L && pos.toLong() + n <= bytes.size.toLong()

        fun readAscii(length: Int): String? {
            if (!has(length.toLong())) return null
            val value = String(bytes, pos, length, Charsets.US_ASCII)
            pos += length
            return value
        }

        fun readU32(): Int? {
            if (!has(4L)) return null
            var value = 0
            for (i in 0 until 4) {
                value = value or ((bytes[pos + i].toInt() and 0xFF) shl (8 * i))
            }
            pos += 4
            return value
        }

        fun readU64(): Long? {
            if (!has(8L)) return null
            var value = 0L
            for (i in 0 until 8) {
                value = value or ((bytes[pos + i].toLong() and 0xFFL) shl (8 * i))
            }
            pos += 8
            return value
        }

        fun readString(): String? {
            val length = readU64() ?: return null
            if (length < 0L || length > Int.MAX_VALUE || !has(length)) return null
            val value = String(bytes, pos, length.toInt(), Charsets.UTF_8)
            pos += length.toInt()
            return value
        }

        private fun skip(n: Long): Boolean {
            if (!has(n)) return false
            pos += n.toInt()
            return true
        }

        fun skipValue(type: Int): Boolean = when (type) {
            TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> skip(1L)
            TYPE_UINT16, TYPE_INT16 -> skip(2L)
            TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> skip(4L)
            TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> skip(8L)
            TYPE_STRING -> readString() != null
            TYPE_ARRAY -> skipArray()
            else -> false
        }

        private fun skipArray(): Boolean {
            val elementType = readU32() ?: return false
            var remaining = readU64() ?: return false
            if (remaining < 0L) return false
            while (remaining > 0L) {
                if (!skipValue(elementType)) return false
                remaining--
            }
            return true
        }
    }
}
