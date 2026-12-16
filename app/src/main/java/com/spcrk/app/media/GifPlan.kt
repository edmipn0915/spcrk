package com.spcrk.app.media

/**
 * 影片→GIF 的取樣計畫（純 Kotlin，可單元測試）。
 *
 * 抽幀時間以微秒計：第 i 幀 = i * 1_000_000 / fps。
 */
object GifPlan {

    /**
     * 影片幀的幾何計畫。
     *
     * [scaledWidth]/[scaledHeight] 是依「未旋轉」的原始尺寸套用 [ImageScaling.fitSize]
     * 得到的目標解碼/縮放尺寸；[outputWidth]/[outputHeight] 是把每幀旋轉
     * [rotationDegrees] 後、實際寫入 GIF 的尺寸。[rotationDegrees] 已正規化為 0/90/180/270。
     */
    data class FrameGeometry(
        val scaledWidth: Int,
        val scaledHeight: Int,
        val outputWidth: Int,
        val outputHeight: Int,
        val rotationDegrees: Int
    ) {
        /** metadata 是否足以決定尺寸（RAW 寬高無效時為 false，呼叫端可退回用第一幀推斷）。 */
        val isUsable: Boolean
            get() = scaledWidth > 0 && scaledHeight > 0 && outputWidth > 0 && outputHeight > 0

        val isRotated: Boolean
            get() = rotationDegrees != 0

        /** 旋轉 90/270 度時輸出寬高會互換。 */
        val swapsAxes: Boolean
            get() = rotationDegrees == 90 || rotationDegrees == 270
    }

    /** 把任意角度正規化到 0/90/180/270（四捨五入到最接近的 90 度，負角度亦支援）。 */
    fun normalizeRotation(degrees: Int): Int {
        val normalized = ((degrees % 360) + 360) % 360
        return ((normalized + 45) / 90 * 90) % 360
    }

    /**
     * 計算影片→GIF 的尺寸計畫：
     * 1. 以「未旋轉」的原始寬高 [rawWidth]×[rawHeight] 依 [maxWidth] 做等比縮放；
     * 2. 旋轉 90/270 度時把縮放後的寬高互換，成為最終 GIF 尺寸；
     * 3. 回傳縮放後 RAW 尺寸、最終尺寸與正規化旋轉角度。
     *
     * 原始寬高無效（≤ 0）時 scaled/output 皆為 0，[FrameGeometry.isUsable] 為 false。
     */
    fun frameGeometry(
        rawWidth: Int,
        rawHeight: Int,
        rotationDegrees: Int,
        maxWidth: Int
    ): FrameGeometry {
        val rotation = normalizeRotation(rotationDegrees)
        if (rawWidth <= 0 || rawHeight <= 0 || maxWidth <= 0) {
            return FrameGeometry(0, 0, 0, 0, rotation)
        }
        val (scaledWidth, scaledHeight) = ImageScaling.fitSize(rawWidth, rawHeight, maxWidth)
        val swap = rotation == 90 || rotation == 270
        return FrameGeometry(
            scaledWidth = scaledWidth,
            scaledHeight = scaledHeight,
            outputWidth = if (swap) scaledHeight else scaledWidth,
            outputHeight = if (swap) scaledWidth else scaledHeight,
            rotationDegrees = rotation
        )
    }

    /** 要抽的影格數：依實際長度與上限秒數，至少 1 幀；fps 需 ≥1。 */
    fun frameCount(durationMs: Long, fps: Int, maxSeconds: Int): Int {
        if (durationMs <= 0L || fps <= 0 || maxSeconds <= 0) return 0
        val seconds = minOf(durationMs / 1000.0, maxSeconds.toDouble())
        return maxOf(1, (seconds * fps).toInt())
    }

    fun frameTimesUs(durationMs: Long, fps: Int, maxSeconds: Int): List<Long> {
        val count = frameCount(durationMs, fps, maxSeconds)
        if (count <= 0) return emptyList()
        val interval = 1_000_000L / fps
        return List(count) { index -> index * interval }
    }

    /** GIF 幀延遲（1/100 秒），下限 2（50fps）；fps 非正時回最低延遲。 */
    fun delayCentiseconds(fps: Int): Int = if (fps <= 0) 2 else maxOf(2, 100 / fps)
}
