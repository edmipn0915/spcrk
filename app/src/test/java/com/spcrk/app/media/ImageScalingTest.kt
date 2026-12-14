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
