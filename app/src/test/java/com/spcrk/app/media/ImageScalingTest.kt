package com.spcrk.app.media

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageScalingTest {

    @Test
    fun `sample size halves until within budget`() {
        assertEquals(1, ImageScaling.sampleSizeFor(800, 600, 1600))
        assertEquals(2, ImageScaling.sampleSizeFor(4000, 3000, 1600))
        assertEquals(4, ImageScaling.sampleSizeFor(8000, 6000, 1600))
        assertEquals(1, ImageScaling.sampleSizeFor(0, 100, 1600))
        assertEquals(1, ImageScaling.sampleSizeFor(100, 100, 0))
    }

    @Test
    fun `default pixel budget raises sample size for oversized images`() {
        // 8000x6000 = 48MP > 24MP budget：即使長邊規則允許 sample=1，也必須降到 sample=2（12MP）。
        assertEquals(2, ImageScaling.sampleSizeFor(8000, 6000, 4096))
        assertEquals(2, ImageScaling.sampleSizeFor(8000, 6000, 8000))
        // 既有行為不變：4000x3000@1600 → sample 2（長邊規則）。
        assertEquals(2, ImageScaling.sampleSizeFor(4000, 3000, 1600))
    }

    @Test
    fun `pixel budget can be overridden or disabled`() {
        // 放寬預算到 50MP 時，8000x6000@4096 回到長邊規則的 sample=1。
        assertEquals(1, ImageScaling.sampleSizeFor(8000, 6000, 4096, 50_000_000L))
        // Int 預算重載也必須可用（舊呼叫端與新呼叫端都以 Int 傳像素數）。
        assertEquals(1, ImageScaling.sampleSizeFor(8000, 6000, 4096, 50_000_000))
        // 收緊預算到 1MP：4000x3000@1600 需再降到 sample=4（1000x750 = 750k）。
        assertEquals(4, ImageScaling.sampleSizeFor(4000, 3000, 1600, 1_000_000L))
        // 非正預算視為不設限，只套用長邊規則。
        assertEquals(1, ImageScaling.sampleSizeFor(8000, 6000, 4096, 0L))
        assertEquals(2, ImageScaling.sampleSizeFor(4000, 3000, 1600, -1L))
    }

    @Test
    fun `pixel budget never shrinks a sample below one pixel`() {
        // 超小預算下仍會停止在至少 1x1 的取樣，不會無限迴圈或回傳 0。
        val sample = ImageScaling.sampleSizeFor(4000, 3000, 1600, 1L)
        assertEquals(2048, sample)
    }

    @Test
    fun `pixel budget handles extreme dimensions`() {
        // 50000x50000@4096：長邊規則為 8（6250x6250 = 39MP），再因 24MP 預算降到 16（3125x3125）。
        assertEquals(16, ImageScaling.sampleSizeFor(50_000, 50_000, 4096))
    }

    @Test
    fun `fit size preserves aspect ratio`() {
        assertEquals(1600 to 1200, ImageScaling.fitSize(4000, 3000, 1600))
        assertEquals(1200 to 1600, ImageScaling.fitSize(3000, 4000, 1600))
    }

    @Test
    fun `fit size never upscales`() {
        assertEquals(800 to 600, ImageScaling.fitSize(800, 600, 1600))
        assertEquals(1 to 1, ImageScaling.fitSize(1, 1, 1600))
    }

    @Test
    fun `fit size keeps at least one pixel`() {
        val (width, height) = ImageScaling.fitSize(10_000, 3, 100)
        assertEquals(100, width)
        assertEquals(1, height)
    }

    @Test
    fun `degenerate dimensions fall back to one pixel`() {
        assertEquals(1 to 1, ImageScaling.fitSize(0, 0, 100))
    }
}
