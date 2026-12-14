package com.spcrk.app.media

/**
 * 影片→GIF 的取樣計畫（純 Kotlin，可單元測試）。
 *
 * 抽幀時間以微秒計：第 i 幀 = i * 1_000_000 / fps。
 */
object GifPlan {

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
