package com.spcrk.app.util

import android.os.StatFs
import java.io.File

object StorageCheck {

    private const val HEADROOM = 1.05

    fun availableBytes(dir: File): Long = try {
        StatFs(dir.absolutePath).availableBytes
    } catch (t: Throwable) {
        Long.MAX_VALUE
    }

    fun requiredWithHeadroom(bytes: Long): Long =
        if (bytes <= 0L) 0L else (bytes * HEADROOM).toLong()

    fun hasRoomFor(dir: File, requiredBytes: Long): Boolean =
        availableBytes(dir) >= requiredWithHeadroom(requiredBytes)
}
