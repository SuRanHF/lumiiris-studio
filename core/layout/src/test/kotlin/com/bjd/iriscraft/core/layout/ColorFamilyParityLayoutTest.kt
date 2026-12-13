package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.ArrangementMode
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutUnitMode
import com.bjd.iriscraft.core.model.MarginsMm
import com.bjd.iriscraft.core.model.MultiColorOrderMode
import com.bjd.iriscraft.core.model.PaperPresets
import com.bjd.iriscraft.core.model.PrintGuidesConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.round

/**
 * 1:1 port of PC `ColorFamilyGroupingTests.cs` verifying column-cluster aisles, row-cluster corridors,
 * cross-group color-family merging (same diameter only), 15-color x 2-style contiguity, and MIXED_BATCH grouping.
 */
class ColorFamilyParityLayoutTest {

    private val engine = DefaultPrintLayoutEngine()

    private fun makeBoundAsset(
        id: String,
        famId: String,
        famName: String,
        importGroupId: String = "grp_lian",
        diameterMm: Float = 11f,
        desiredCount: Int = 3
    ) = EyeAsset(
        id = id,
        name = id,
        code = id,
        localBitmapPath = "/tmp/$id.png",
        nominalDiameterMm = diameterMm,
        targetWidthMm = diameterMm,
        targetHeightMm = diameterMm,
        desiredCount = desiredCount,
        importGroupId = importGroupId,
        importGroupName = importGroupId,
        colorFamilyId = famId,
        colorFamilyName = famName,
        colorFamilyHex = "#883344"
    )

    private fun baseConfig(strategy: FillStrategy = FillStrategy.AUTO_FILL_SINGLE) = LayoutConfig(
        paperPresetId = PaperPresets.A4.id,
        paperWidthMm = PaperPresets.A4.widthMm,
        paperHeightMm = PaperPresets.A4.heightMm,
        fillStrategy = strategy,
        arrangementMode = ArrangementMode.GRID,
        unitMode = LayoutUnitMode.PAIR,
        multiColorOrderMode = MultiColorOrderMode.GROUPED_BLOCKS,
        horizontalGapMm = 2f,
        verticalGapMm = 2f,
        margins = MarginsMm(8f, 8f, 8f, 8f),
        guides = PrintGuidesConfig(labelEnabled = false)
    )

    @Test
    fun `autoFill column cluster binds cross-group same-color tightly and widens inter-color aisle`() {
        val assets = listOf(
            makeBoundAsset("red_plain", "cf_red", "色组 1", "grp_plain"),
            makeBoundAsset("yel_plain", "cf_yel", "色组 2", "grp_plain"),
            makeBoundAsset("blu_plain", "cf_blu", "色组 3", "grp_plain"),
            makeBoundAsset("red_heart", "cf_red", "色组 1", "grp_heart"),
            makeBoundAsset("yel_heart", "cf_yel", "色组 2", "grp_heart"),
            makeBoundAsset("blu_heart", "cf_blu", "色组 3", "grp_heart")
        )

        val plan = engine.generatePlan(assets, baseConfig())
        assertEquals(1, plan.pages.size)
        val firstRowLefts = plan.pages[0].items
            .filter { !it.isRightEyeInPair }
            .groupBy { round(it.effectiveCenterYMm * 100f) / 100f }
            .entries.minBy { it.key }.value
            .sortedBy { it.effectiveCenterXMm }

        assertEquals(
            listOf("red_plain", "red_heart", "yel_plain", "yel_heart", "blu_plain", "blu_heart"),
            firstRowLefts.map { it.assetId }
        )

        val intraDx = firstRowLefts[1].effectiveCenterXMm - firstRowLefts[0].effectiveCenterXMm
        val interDx = firstRowLefts[2].effectiveCenterXMm - firstRowLefts[1].effectiveCenterXMm
        assertTrue("Expected inter-color aisle ($interDx) > intra-color spacing ($intraDx)", interDx > intraDx + 1.5f)
    }

    @Test
    fun `autoFill row cluster binds same-color rows tightly and adds vertical corridor between colors`() {
        val assets = mutableListOf<EyeAsset>()
        for (c in 1..5) assets += makeBoundAsset("c${c}_plain", "cf_$c", "色组 $c", "grp_lian")
        for (c in 1..5) assets += makeBoundAsset("c${c}_heart", "cf_$c", "色组 $c", "grp_lian")

        val plan = engine.generatePlan(assets, baseConfig())
        assertEquals(1, plan.pages.size)
        val rows = plan.pages[0].items
            .filter { !it.isRightEyeInPair }
            .groupBy { round(it.effectiveCenterYMm * 100f) / 100f }
            .entries.sortedBy { it.key }
            .map { (y, list) -> y to list.map { it.assetId.substringBefore('_') }.distinct() }

        assertTrue(rows.all { it.second.size == 1 })
        val famSeq = rows.map { it.second[0] }
        var transitions = 0
        for (i in 1 until famSeq.size) {
            if (famSeq[i] != famSeq[i - 1]) transitions++
        }
        assertEquals(4, transitions)

        val intraSteps = mutableListOf<Float>()
        val interSteps = mutableListOf<Float>()
        for (i in 1 until rows.size) {
            val dy = rows[i].first - rows[i - 1].first
            if (famSeq[i] == famSeq[i - 1]) intraSteps += dy else interSteps += dy
        }
        assertTrue(
            "Expected inter-color gap (${interSteps.minOrNull()}) > intra-color gap (${intraSteps.maxOrNull()})",
            interSteps.min() > intraSteps.max() + 0.5f
        )
    }

    @Test
    fun `15 colors x 2 styles (30 pairs) keeps every color subgroup contiguous`() {
        val assets = mutableListOf<EyeAsset>()
        for (c in 1..15) assets += makeBoundAsset("c%02d_plain".format(c), "cf_$c", "色组 $c", "grp_lian")
        for (c in 1..15) assets += makeBoundAsset("c%02d_heart".format(c), "cf_$c", "色组 $c", "grp_lian")

        val plan = engine.generatePlan(assets, baseConfig())
        assertEquals(1, plan.pages.size)
        val readingOrder = plan.pages[0].items
            .filter { !it.isRightEyeInPair }
            .sortedWith(compareBy({ round(it.effectiveCenterYMm * 10f) }, { it.effectiveCenterXMm }))
            .map { it.assetId }

        assertEquals(30, readingOrder.distinct().size)
        val runs = mutableListOf<String>()
        for (id in readingOrder) {
            if (runs.isEmpty() || runs.last() != id) runs += id
        }
        assertEquals(30, runs.size)
        for (c in 0 until 15) {
            assertEquals("c%02d_plain".format(c + 1), runs[c * 2])
            assertEquals("c%02d_heart".format(c + 1), runs[c * 2 + 1])
        }
    }

    @Test
    fun `mixedBatch grouped blocks aggregates same-color variants while never merging different diameters`() {
        val assets = listOf(
            makeBoundAsset("red_plain_11", "cf_red", "色组 1", "grp_a", diameterMm = 11f, desiredCount = 2),
            makeBoundAsset("blu_plain_11", "cf_blu", "色组 2", "grp_a", diameterMm = 11f, desiredCount = 2),
            makeBoundAsset("red_heart_11", "cf_red", "色组 1", "grp_b", diameterMm = 11f, desiredCount = 2),
            makeBoundAsset("red_small_9", "cf_red", "色组 1", "grp_c", diameterMm = 9f, desiredCount = 2)
        )
        val plan = engine.generatePlan(assets, baseConfig(FillStrategy.MIXED_BATCH))
        val order = plan.pages[0].items
            .filter { !it.isRightEyeInPair }
            .map { it.assetId }
        val runs = mutableListOf<String>()
        for (id in order) if (runs.isEmpty() || runs.last() != id) runs += id
        // red_plain_11 immediately followed by red_heart_11, then blu_plain_11, then 9mm red_small_9 separate!
        assertEquals(listOf("red_plain_11", "red_heart_11", "blu_plain_11", "red_small_9"), runs)
    }

    @Test
    fun `designGroupKey prioritizes importGroupId over psdGroupId matching PC EXE`() {
        val a1 = EyeAsset(
            id = "a1", name = "对1", localBitmapPath = "/tmp/1.png",
            importGroupId = "igrp_batch", psdGroupId = "psd_pair_0"
        )
        val a2 = EyeAsset(
            id = "a2", name = "对2", localBitmapPath = "/tmp/2.png",
            importGroupId = "igrp_batch", psdGroupId = "psd_pair_1"
        )
        assertEquals(AssetReorderPlanner.designGroupKey(a1), AssetReorderPlanner.designGroupKey(a2))
        assertEquals("imp:igrp_batch", AssetReorderPlanner.designGroupKey(a1))
    }
}
