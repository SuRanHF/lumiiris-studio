package com.bjd.iriscraft.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class EyeMetricsTest {

    @Test
    fun fitProportionalBox_keepsExactBoxWhenAspectWithinTolerance() {
        val (w, h) = EyeMetrics.fitProportionalBox(
            bmpW = 101,
            bmpH = 100,
            boxW = 140f,
            boxH = 140f,
            lockAspectRatio = true
        )
        assertEquals(140f, w, 0.01f)
        assertEquals(140f, h, 0.01f)
    }

    @Test
    fun fitProportionalBox_fitsWidthAndReducesHeightForWiderBitmap() {
        val (w, h) = EyeMetrics.fitProportionalBox(
            bmpW = 400,
            bmpH = 200,
            boxW = 100f,
            boxH = 100f,
            lockAspectRatio = true
        )
        assertEquals(100f, w, 0.01f)
        assertEquals(50f, h, 0.01f)
    }

    @Test
    fun fitProportionalBox_fitsHeightAndReducesWidthForTallerBitmap() {
        val (w, h) = EyeMetrics.fitProportionalBox(
            bmpW = 200,
            bmpH = 400,
            boxW = 100f,
            boxH = 100f,
            lockAspectRatio = true
        )
        assertEquals(50f, w, 0.01f)
        assertEquals(100f, h, 0.01f)
    }

    @Test
    fun fitProportionalBox_preservesStretchedBoxWhenAspectUnlocked() {
        val (w, h) = EyeMetrics.fitProportionalBox(
            bmpW = 400,
            bmpH = 200,
            boxW = 100f,
            boxH = 120f,
            lockAspectRatio = false
        )
        assertEquals(100f, w, 0.01f)
        assertEquals(120f, h, 0.01f)
    }
}
