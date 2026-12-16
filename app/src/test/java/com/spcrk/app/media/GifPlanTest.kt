package com.spcrk.app.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GifPlanTest {

    @Test
    fun `rotation 0 keeps scaled raw dimensions`() {
        val g = GifPlan.frameGeometry(1920, 1080, 0, 480)
        assertEquals(480, g.scaledWidth)
        assertEquals(270, g.scaledHeight)
        assertEquals(480, g.outputWidth)
        assertEquals(270, g.outputHeight)
        assertEquals(0, g.rotationDegrees)
        assertTrue(g.isUsable)
        assertFalse(g.isRotated)
        assertFalse(g.swapsAxes)
    }

    @Test
    fun `rotation 90 computes scaled dimensions from raw metadata then swaps output`() {
        val g = GifPlan.frameGeometry(1920, 1080, 90, 480)
        // 縮放依未旋轉的 1920x1080；最終 GIF 尺寸是旋轉後的 270x480。
        assertEquals(480, g.scaledWidth)
        assertEquals(270, g.scaledHeight)
        assertEquals(270, g.outputWidth)
        assertEquals(480, g.outputHeight)
        assertEquals(90, g.rotationDegrees)
        assertTrue(g.isRotated)
        assertTrue(g.swapsAxes)
    }

    @Test
    fun `rotation 180 keeps dimensions and marks frame rotated`() {
        val g = GifPlan.frameGeometry(1920, 1080, 180, 480)
        assertEquals(480, g.scaledWidth)
        assertEquals(270, g.scaledHeight)
        assertEquals(480, g.outputWidth)
        assertEquals(270, g.outputHeight)
        assertEquals(180, g.rotationDegrees)
        assertTrue(g.isRotated)
        assertFalse(g.swapsAxes)
    }

    @Test
    fun `rotation 270 swaps output dimensions`() {
        val g = GifPlan.frameGeometry(1920, 1080, 270, 480)
        assertEquals(480, g.scaledWidth)
        assertEquals(270, g.scaledHeight)
        assertEquals(270, g.outputWidth)
        assertEquals(480, g.outputHeight)
        assertEquals(270, g.rotationDegrees)
        assertTrue(g.isRotated)
        assertTrue(g.swapsAxes)
    }

    @Test
    fun `portrait raw video rotated 90 becomes landscape output`() {
        val g = GifPlan.frameGeometry(1080, 1920, 90, 480)
        assertEquals(270, g.scaledWidth)
        assertEquals(480, g.scaledHeight)
        assertEquals(480, g.outputWidth)
        assertEquals(270, g.outputHeight)
        assertEquals(90, g.rotationDegrees)
    }

    @Test
    fun `rotation is normalized to quarter turns`() {
        assertEquals(0, GifPlan.normalizeRotation(0))
        assertEquals(0, GifPlan.normalizeRotation(360))
        assertEquals(90, GifPlan.normalizeRotation(450))
        assertEquals(270, GifPlan.normalizeRotation(-90))
        assertEquals(180, GifPlan.normalizeRotation(-180))
        assertEquals(90, GifPlan.normalizeRotation(100))
        val g = GifPlan.frameGeometry(1920, 1080, -90, 480)
        assertEquals(270, g.rotationDegrees)
        assertEquals(270, g.outputWidth)
        assertEquals(480, g.outputHeight)
    }

    @Test
    fun `invalid raw metadata yields unusable geometry`() {
        val g = GifPlan.frameGeometry(0, 1080, 90, 480)
        assertFalse(g.isUsable)
        assertEquals(0, g.outputWidth)
        assertEquals(90, g.rotationDegrees)
    }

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
