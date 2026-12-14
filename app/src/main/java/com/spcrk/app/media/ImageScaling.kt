package com.spcrk.app.media

/**
 * 圖片縮放的純計算（不依賴 Android，可單元測試）。
 *
 * 兩段式縮放：
 * 1. 先用 [sampleSizeFor] 決定 `BitmapFactory.inSampleSize`（2 的冪），避免整張大圖進記憶體；
 * 2. 解碼後若長邊仍超過上限，再用 [fitSize] 做精確縮放。
 */
object ImageScaling {

    fun sampleSizeFor(width: Int, height: Int, maxDimension: Int): Int {
        if (width <= 0 || height <= 0 || maxDimension <= 0) return 1
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= maxDimension) {
            sample *= 2
            longest /= 2
        }
        return sample
    }

    /** 等比例縮到長邊 ≤ [maxDimension]；不放大。 */
    fun fitSize(width: Int, height: Int, maxDimension: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        if (maxDimension <= 0) return width to height
        val longest = maxOf(width, height)
        if (longest <= maxDimension) return width to height
        val scale = maxDimension.toDouble() / longest
        val outWidth = (width * scale).toInt().coerceAtLeast(1)
        val outHeight = (height * scale).toInt().coerceAtLeast(1)
        return outWidth to outHeight
    }
}
