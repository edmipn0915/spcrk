package com.spcrk.app.media

/**
 * 圖片縮放的純計算（不依賴 Android，可單元測試）。
 *
 * 兩段式縮放：
 * 1. 先用 [sampleSizeFor] 決定 `BitmapFactory.inSampleSize`（2 的冪），避免整張大圖進記憶體；
 * 2. 解碼後若長邊仍超過上限，再用 [fitSize] 做精確縮放。
 */
object ImageScaling {

    /** 解碼後點陣圖的預設像素上限（ARGB_8888 約 96 MB）；超過時再降一半取樣。 */
    const val DEFAULT_MAX_PIXELS: Long = 24_000_000L

    /**
     * 選出最小的 2 的冪取樣倍率，同時滿足：
     *  - 既有長邊規則：繼續對半取樣直到取樣後長邊 < 2 × [maxDimension]（亦即維持在
     *    原規則「長邊最多略高於上限、再精確縮放」的區間，不會無故縮到上限以下）；
     *  - 記憶體預算：取樣後 decoded 寬 × 高 ≤ [maxPixels]（先以目前樣本檢查，超過就再對半）。
     *
     * [maxPixels] ≤ 0 視為不設像素預算（只套用長邊規則）。
     */
    fun sampleSizeFor(
        width: Int,
        height: Int,
        maxDimension: Int,
        maxPixels: Long = DEFAULT_MAX_PIXELS
    ): Int {
        if (width <= 0 || height <= 0 || maxDimension <= 0) return 1
        val budget = if (maxPixels > 0L) maxPixels else Long.MAX_VALUE
        var sample = 1
        var sampledWidth = width
        var sampledHeight = height
        while (true) {
            val nextWidth = sampledWidth / 2
            val nextHeight = sampledHeight / 2
            if (nextWidth < 1 || nextHeight < 1) break
            // 長邊規則：對半後長邊仍 ≥ maxDimension 才需要再降取樣。
            val longestNeedsHalf = maxOf(nextWidth, nextHeight) >= maxDimension
            // 像素預算：目前樣本解碼後仍超過預算，就必須再降一半。
            val pixelsOverBudget = sampledWidth.toLong() * sampledHeight.toLong() > budget
            if (!longestNeedsHalf && !pixelsOverBudget) break
            sample *= 2
            sampledWidth = nextWidth
            sampledHeight = nextHeight
        }
        return sample
    }

    /** Int 便利重載（既有尺寸參數都是 Int；內部仍以 Long 計算乘積避免溢位）。 */
    fun sampleSizeFor(width: Int, height: Int, maxDimension: Int, maxPixels: Int): Int =
        sampleSizeFor(width, height, maxDimension, maxPixels.toLong())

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
