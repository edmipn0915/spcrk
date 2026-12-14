package com.spcrk.app.ai.engine

import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.io.RandomAccessFile

object MemoryEstimator {

    private const val MAX_KV_SCAN = 2048L
    private const val SAFETY_FACTOR = 0.85
    private const val OVERHEAD_BYTES = 128L * 1024 * 1024
    private const val FALLBACK_MULTIPLIER = 1.3
    private const val FALLBACK_OVERHEAD = 256L * 1024 * 1024

    data class GgufMeta(
        val architecture: String? = null,
        val blockCount: Int? = null,
        val embeddingLength: Int? = null,
        val headCount: Int? = null,
        val headCountKv: Int? = null
    )

    data class Estimate(
        val requiredBytes: Long,
        val availableBytes: Long,
        val fromHeader: Boolean
    ) {
        val fits: Boolean get() = requiredBytes <= (availableBytes * SAFETY_FACTOR).toLong()
    }

    fun availableMemoryBytes(context: Context): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return Long.MAX_VALUE
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return if (info.availMem > 0) info.availMem else info.totalMem
    }

    fun estimate(context: Context, file: File, nCtx: Int): Estimate {
        val meta = readMeta(file)
        return Estimate(
            requiredBytes = requiredBytes(file, nCtx, meta),
            availableBytes = availableMemoryBytes(context),
            fromHeader = meta != null
        )
    }

    fun requiredBytes(file: File, nCtx: Int): Long = requiredBytes(file, nCtx, readMeta(file))

    private fun requiredBytes(file: File, nCtx: Int, meta: GgufMeta?): Long {
        val fileSize = file.length().coerceAtLeast(0L)
        val kvBytes = if (meta != null) kvCacheBytes(meta, nCtx) else 0L
        return if (kvBytes > 0L) {
            fileSize + kvBytes + OVERHEAD_BYTES
        } else {
            (fileSize * FALLBACK_MULTIPLIER).toLong() + FALLBACK_OVERHEAD
        }
    }

    private fun kvCacheBytes(meta: GgufMeta, nCtx: Int): Long {
        val layers = meta.blockCount ?: return 0L
        val embd = meta.embeddingLength ?: return 0L
        val heads = meta.headCount ?: return 0L
        val headsKv = meta.headCountKv ?: heads
        if (layers <= 0 || embd <= 0 || heads <= 0 || headsKv <= 0) return 0L
        val headDim = embd / heads
        if (headDim <= 0) return 0L
        val perToken = layers.toLong() * headsKv.toLong() * headDim.toLong() * 2L * 2L
        return perToken * nCtx.coerceAtLeast(1).toLong()
    }

    fun readMeta(file: File): GgufMeta? {
        if (!file.exists() || file.length() < 32L) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val magic = ByteArray(4)
                raf.readFully(magic)
                if (String(magic, Charsets.US_ASCII) != "GGUF") return null
                readU32(raf)
                readU64(raf)
                val kvCount = readU64(raf)

                var arch: String? = null
                var blocks: Int? = null
                var embd: Int? = null
                var heads: Int? = null
                var headsKv: Int? = null

                val limit = minOf(kvCount, MAX_KV_SCAN)
                var i = 0L
                while (i < limit) {
                    val key = readString(raf)
                    val type = readU32(raf).toInt()
                    when {
                        key == "general.architecture" -> arch = readString(raf)
                        key.endsWith(".block_count") -> blocks = readIntValue(raf, type)
                        key.endsWith(".embedding_length") -> embd = readIntValue(raf, type)
                        key.endsWith(".head_count_kv") -> headsKv = readIntValue(raf, type)
                        key.endsWith(".head_count") -> heads = readIntValue(raf, type)
                        else -> skipValue(raf, type)
                    }
                    i++
                    if (arch != null && blocks != null && embd != null && heads != null && headsKv != null) break
                }
                GgufMeta(arch, blocks, embd, heads, headsKv)
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun readIntValue(raf: RandomAccessFile, type: Int): Int? = when (type) {
        0 -> raf.readUnsignedByte()
        1 -> raf.readByte().toInt()
        2 -> readU16(raf)
        3 -> readU16(raf).toShort().toInt()
        4, 5 -> readU32(raf).toInt()
        10, 11 -> readU64(raf).toInt()
        else -> {
            skipValue(raf, type)
            null
        }
    }

    private fun skipValue(raf: RandomAccessFile, type: Int) {
        when (type) {
            0, 1, 7 -> skipFully(raf, 1L)
            2, 3 -> skipFully(raf, 2L)
            4, 5, 6 -> skipFully(raf, 4L)
            10, 11, 12 -> skipFully(raf, 8L)
            8 -> {
                val len = readU64(raf)
                skipFully(raf, len)
            }
            9 -> {
                val elemType = readU32(raf).toInt()
                val count = readU64(raf)
                when (elemType) {
                    0, 1, 7 -> skipFully(raf, count)
                    2, 3 -> skipFully(raf, count * 2L)
                    4, 5, 6 -> skipFully(raf, count * 4L)
                    10, 11, 12 -> skipFully(raf, count * 8L)
                    8 -> {
                        val bounded = minOf(count, MAX_KV_SCAN)
                        var j = 0L
                        while (j < bounded) {
                            val len = readU64(raf)
                            skipFully(raf, len)
                            j++
                        }
                    }
                    else -> Unit
                }
            }
            else -> Unit
        }
    }

    private fun skipFully(raf: RandomAccessFile, count: Long) {
        if (count <= 0L) return
        raf.seek(raf.filePointer + count)
    }

    private fun readString(raf: RandomAccessFile): String {
        val len = readU64(raf)
        if (len <= 0L) return ""
        if (len > 1 shl 20) {
            skipFully(raf, len)
            return ""
        }
        val bytes = ByteArray(len.toInt())
        raf.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun readU16(raf: RandomAccessFile): Int {
        val b0 = raf.readUnsignedByte()
        val b1 = raf.readUnsignedByte()
        return b0 or (b1 shl 8)
    }

    private fun readU32(raf: RandomAccessFile): Long {
        val b0 = raf.readUnsignedByte().toLong()
        val b1 = raf.readUnsignedByte().toLong()
        val b2 = raf.readUnsignedByte().toLong()
        val b3 = raf.readUnsignedByte().toLong()
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    private fun readU64(raf: RandomAccessFile): Long {
        var result = 0L
        var shift = 0
        for (i in 0 until 8) {
            val b = raf.readUnsignedByte().toLong()
            result = result or (b shl shift)
            shift += 8
        }
        return result
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes.toDouble() / (1024 * 1024)
        return if (mb >= 1024) String.format("%.1f GB", mb / 1024) else String.format("%.0f MB", mb)
    }
}
