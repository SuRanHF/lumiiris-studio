package com.bjd.iriscraft.core.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetExporterUtilsTest {

    @Test
    fun resolveInitialExportDpiKeepsRequestedWhenWithinMemoryBudget() {
        val plan = SheetExporter.resolveInitialExportDpi(
            widthMm = 210f,
            heightMm = 297f,
            requestedDpi = 1200,
            maxPixels = 145_000_000.0
        )
        assertEquals(1200, plan.requestedDpi)
        assertEquals(1200, plan.effectiveDpi)
        assertNull(plan.downgradeReason)
    }

    @Test
    fun resolveInitialExportDpiDowngradesAndReportsExactDpiUnderTightMemory() {
        val plan = SheetExporter.resolveInitialExportDpi(
            widthMm = 210f,
            heightMm = 297f,
            requestedDpi = 1200,
            maxPixels = 45_000_000.0
        )
        assertEquals(1200, plan.requestedDpi)
        assertTrue(plan.effectiveDpi in 600..750)
        assertNotNull(plan.downgradeReason)
        assertTrue(plan.widthPx.toDouble() * plan.heightPx.toDouble() <= 46_000_000.0)
    }

    @Test
    fun nextStepDownDpiStrictlyDecreasesThroughReadableSteps() {
        val s1 = SheetExporter.nextStepDownDpi(1200)
        val s2 = SheetExporter.nextStepDownDpi(s1)
        val s3 = SheetExporter.nextStepDownDpi(s2)
        val s4 = SheetExporter.nextStepDownDpi(s3)
        assertTrue(s1 < 1200)
        assertTrue(s2 < s1)
        assertTrue(s3 < s2)
        assertTrue(s4 <= 300)
        assertTrue(s4 >= 150)
    }

    @Test
    fun nextStepDownDpiSupportsExtremeLowFloorDownTo72() {
        var dpi = 1200
        repeat(8) {
            dpi = SheetExporter.nextStepDownDpi(dpi)
        }
        assertEquals(72, dpi)
    }

    @Test
    fun nextStepDownDpiStepsDownPdfRangeGracefullyTo150Floor() {
        var pdfDpi = 600
        val steps = mutableListOf(pdfDpi)
        repeat(4) {
            pdfDpi = SheetExporter.nextStepDownDpi(pdfDpi).coerceAtLeast(150)
            steps += pdfDpi
        }
        assertEquals(listOf(600, 432, 300, 200, 150), steps)
    }

    @Test
    fun memoryFailureDetectionMatchesOomAndBitmapAllocationErrors() {
        assertTrue(SheetExporter.isMemoryOrBitmapAllocFailure(OutOfMemoryError()))
        assertTrue(
            SheetExporter.isMemoryOrBitmapAllocFailure(
                IllegalStateException("Failed to allocate a 556920012 byte allocation")
            )
        )
        assertFalse(
            SheetExporter.isMemoryOrBitmapAllocFailure(
                IllegalArgumentException("文件不存在")
            )
        )
    }

    @Test
    fun computeInSampleSizeDownsamplesHugeInputsSafelyWhileKeepingSupersampling() {
        assertEquals(1, SheetExporter.computeInSampleSize(1024, 1024, 400))
        assertEquals(4, SheetExporter.computeInSampleSize(6000, 6000, 500))
        assertEquals(8, SheetExporter.computeInSampleSize(6000, 6000, 350))
    }
}
