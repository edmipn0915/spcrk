package com.spcrk.app.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GifPlanTest {

    @Test
    fun `frame count honors duration and cap`() {
        assertEquals(10, GifPlan.frameCount(2_000L, 5, 15))
        assertEquals(50, GifPlan.frameCount(20_000L, 5, 10))
        assertEquals(1, GifPlan.frameCount(300L, 5, 15))
    }

    @Test
    fun `frame count rejects invalid input`() {
        assertEquals(0, GifPlan.frameCount(0L, 5, 15))
        assertEquals(0, GifPlan.frameCount(-1L, 5, 15))
        assertEquals(0, GifPlan.frameCount(5_000L, 0, 15))
        assertEquals(0, GifPlan.frameCount(5_000L, 5, 0))
    }

    @Test
    fun `frame times are sequential microseconds`() {
        val times = GifPlan.frameTimesUs(1_000L, 5, 15)
        assertEquals(listOf(0L, 200_000L, 400_000L, 600_000L, 800_000L), times)
        assertTrue(GifPlan.frameTimesUs(0L, 5, 15).isEmpty())
    }

    @Test
    fun `delay is in centiseconds with floor`() {
        assertEquals(20, GifPlan.delayCentiseconds(5))
        assertEquals(10, GifPlan.delayCentiseconds(10))
        assertEquals(2, GifPlan.delayCentiseconds(60))
        assertEquals(2, GifPlan.delayCentiseconds(0))
    }
}
