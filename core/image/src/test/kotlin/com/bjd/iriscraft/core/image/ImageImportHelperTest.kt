package com.bjd.iriscraft.core.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageImportHelperTest {

    @Test
    fun computeAlphaContentBounds_ignoresIsolatedFaintCornerSpeck() {
        val w = 300
        val h = 300
        val pixels = IntArray(w * h)
        // Main eye circle in [60..239, 60..239]
        for (y in 60 until 240) {
            for (x in 60 until 240) {
                pixels[y * w + x] = (0xFF shl 24) or 0x336699
            }
        }
        // Single faint anti-alias/dust speck far away in corner
        pixels[10 * w + 10] = (20 shl 24) or 0xFFFFFF

        val bounds = ImageImportHelper.computeAlphaContentBounds(pixels, w, h)
        assertNotNull(bounds)
        assertEquals(60, bounds!!.minX)
        assertEquals(60, bounds.minY)
        assertEquals(239, bounds.maxX)
        assertEquals(239, bounds.maxY)
    }

    @Test
    fun computeUniformOpaqueContentBounds_trimsAsymmetricWhiteMarginsWithoutCroppingContent() {
        val w = 320
        val h = 300
        val white = (0xFF shl 24) or 0xFFFFFF
        val iris = (0xFF shl 24) or 0x2255AA
        val pixels = IntArray(w * h) { white }
        for (y in 50 until 250) {
            for (x in 40 until 240) {
                pixels[y * w + x] = iris
            }
        }
        val res = ImageImportHelper.computeUniformOpaqueContentBounds(pixels, w, h)
        assertNotNull(res)
        val b = res!!.first
        assertEquals(40, b.minX)
        assertEquals(50, b.minY)
        assertEquals(239, b.maxX)
        assertEquals(249, b.maxY)
        assertEquals(white, res.second)
    }

    @Test
    fun computeUniformOpaqueContentBounds_returnsNullWhenBorderIsNotUniform() {
        val w = 100
        val h = 100
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x < w / 2) {
                (0xFF shl 24) or 0x101010
            } else {
                (0xFF shl 24) or 0xF0F0F0 or (y and 0xFF)
            }
        }
        assertNull(ImageImportHelper.computeUniformOpaqueContentBounds(pixels, w, h))
    }

    @Test
    fun computePairHarmonizationPlan_skipsRewriteWhenDimensionsMatch() {
        val plan = ImageImportHelper.computePairHarmonizationPlan(
            wL = 400, hL = 400, ratioL = 1f,
            wR = 400, hR = 400, ratioR = 1f
        )
        assertFalse(plan.needsRewrite)
        assertEquals(400, plan.canonW)
        assertEquals(400, plan.canonH)
        assertEquals(1f, plan.effectiveVerticalRatio, 0.001f)
    }

    @Test
    fun computePairHarmonizationPlan_padsComparablePairOntoSharedCanvasWithoutStretch() {
        val plan = ImageImportHelper.computePairHarmonizationPlan(
            wL = 400, hL = 400, ratioL = 1f,
            wR = 440, hR = 400, ratioR = 1f
        )
        assertTrue(plan.needsRewrite)
        assertEquals(440, plan.canonW)
        assertEquals(400, plan.canonH)
        assertEquals(400, plan.leftDrawW)
        assertEquals(400, plan.leftDrawH)
        assertEquals(440, plan.rightDrawW)
        assertEquals(400, plan.rightDrawH)
        assertEquals(1f, plan.effectiveVerticalRatio, 0.001f)
    }

    @Test
    fun computePairHarmonizationPlan_scalesLargeMismatchUniformlyToMatchHeight() {
        val plan = ImageImportHelper.computePairHarmonizationPlan(
            wL = 200, hL = 200, ratioL = 1f,
            wR = 440, hR = 400, ratioR = 1f
        )
        assertTrue(plan.needsRewrite)
        assertEquals(440, plan.canonW)
        assertEquals(400, plan.canonH)
        assertEquals(400, plan.leftDrawW)
        assertEquals(400, plan.leftDrawH)
        assertEquals(440, plan.rightDrawW)
        assertEquals(400, plan.rightDrawH)
    }
}
