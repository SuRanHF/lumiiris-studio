package com.bjd.iriscraft.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun applyOriginalPhysicalSize_computesExactMmFromSourceDpiAndVerticalRatio() {
        val asset300 = EyeAsset(
            id = "dpi300",
            name = "Sample",
            code = "#01",
            localBitmapPath = "/tmp/s.png",
            originalWidthPx = 118,
            originalHeightPx = 118,
            sourceDpi = 300f,
            verticalContentRatio = 1f
        )
        val restored = EyeMetrics.applyOriginalPhysicalSize(asset300)
        // 118 / 300 * 25.4 = 9.990667 -> 10.0mm
        assertEquals(10.0f, restored.targetHeightMm, 0.05f)
        assertEquals(10.0f, restored.targetWidthMm, 0.05f)

        val asset600 = asset300.copy(
            originalWidthPx = 236,
            originalHeightPx = 236,
            sourceDpi = 600f,
            verticalContentRatio = 0.8f
        )
        val restored600 = EyeMetrics.applyOriginalPhysicalSize(asset600)
        // Full canvas = 236 / 600 * 25.4 = 9.99mm; nominal inner eye height = 9.99 * 0.8 = 8.0mm
        assertEquals(10.0f, restored600.targetHeightMm, 0.05f)
        assertEquals(10.0f, restored600.targetWidthMm, 0.05f)
        assertEquals(8.0f, restored600.nominalDiameterMm, 0.05f)
        assertEquals(8.0f, restored600.originalPhysicalHeightMm, 0.05f)
    }

    @Test
    fun eyeAsset_eyeBaseOverridesGlobalConfig() {
        val globalOff = EyeBaseConfig(enabled = false, defaultDiameterMm = 14f)
        val globalOn = EyeBaseConfig(enabled = true, defaultDiameterMm = 14f)

        val baseAsset = EyeAsset(
            id = "eb1",
            name = "Stem",
            code = "#01",
            localBitmapPath = "/tmp/s.png",
            targetWidthMm = 8f,
            targetHeightMm = 8f
        )
        assertFalse(baseAsset.isEyeBaseActive(globalOff))
        assertTrue(baseAsset.isEyeBaseActive(globalOn))
        assertEquals(14f, baseAsset.effectiveEyeBaseDiameterMm(globalOn), 0.001f)

        val forceOnCustom = baseAsset.copy(
            eyeBaseEnabledOverride = true,
            eyeBaseDiameterMmOverride = 18f
        )
        assertTrue(forceOnCustom.isEyeBaseActive(globalOff))
        assertEquals(18f, forceOnCustom.effectiveEyeBaseDiameterMm(globalOff), 0.001f)

        val forceOff = baseAsset.copy(eyeBaseEnabledOverride = false)
        assertFalse(forceOff.isEyeBaseActive(globalOn))

        // Base diameter preserves user's configured value independently of stem size
        val bigStem = baseAsset.copy(targetWidthMm = 16f, targetHeightMm = 16f)
        assertEquals(14f, bigStem.effectiveEyeBaseDiameterMm(globalOn), 0.001f)
    }

    @Test
    fun layoutConfig_safeSpacingGuardEnforcesFloorsAndBleedExpansion() {
        val guarded = LayoutConfig(
            safeSpacingGuardEnabled = true,
            guides = PrintGuidesConfig(bleedMm = 0.5f)
        )
        // floor gap = 1.5 + 2*0.5 = 2.5mm; floor margin = max(2.0, 0.5 + 0.5) = 2.0mm
        assertEquals(2.5f, guarded.effectiveGapMm(0f), 0.001f)
        assertEquals(5.0f, guarded.effectiveGapMm(5f), 0.001f)
        assertEquals(2.0f, guarded.effectiveMarginMm(0f), 0.001f)
        assertEquals(8.0f, guarded.effectiveMarginMm(8f), 0.001f)

        val unguarded = guarded.copy(safeSpacingGuardEnabled = false)
        assertEquals(0f, unguarded.effectiveGapMm(0f), 0.001f)
        assertEquals(0f, unguarded.effectiveMarginMm(0f), 0.001f)
    }
}
