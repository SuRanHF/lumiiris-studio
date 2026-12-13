package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.GroupSplitDirection
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutUnitMode
import com.bjd.iriscraft.core.model.QuickBatchSplitOverride
import com.bjd.iriscraft.core.model.ZoneLabelConfig
import com.bjd.iriscraft.core.model.ZoneLabelOffsetMm
import com.bjd.iriscraft.core.model.ZoneLabelPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcParityLayoutAndBatchTest {

    private val engine = DefaultPrintLayoutEngine()

    private fun makeAsset(
        id: String,
        groupId: String,
        mm: Float,
        groupWeight: Float = 1f,
        colorFamilyId: String? = null
    ) = EyeAsset(
        id = id,
        name = id,
        localBitmapPath = "/tmp/$id.png",
        nominalDiameterMm = mm,
        targetWidthMm = mm,
        targetHeightMm = mm,
        importGroupId = groupId,
        importGroupName = groupId,
        groupLayoutWeight = groupWeight,
        colorFamilyId = colorFamilyId
    )

    @Test
    fun `quick batch shorthand parses single sizes, split sizes, and per-size weight deltas`() {
        val jobs = QuickBatchExportPlanner.parseSpecText("13, 12, 10, 7(+2)+8(-1), 4+5")
        assertEquals(5, jobs.size)
        assertEquals(listOf(13f), jobs[0].sizesMm)
        assertEquals(listOf(7f, 8f), jobs[3].sizesMm)
        assertEquals(2, jobs[3].effectiveSizeWeightDelta(0))
        assertEquals(-1, jobs[3].effectiveSizeWeightDelta(1))

        val src = listOf(makeAsset("e1", "星海", 14f), makeAsset("e2", "星海", 14f))
        val prepared = QuickBatchExportPlanner.buildJobWorkspace(
            sourceAssets = src,
            job = jobs[3].copy(splitDirectionOverride = QuickBatchSplitOverride.LEFT_RIGHT),
            baseConfig = LayoutConfig()
        )
        assertNotNull(prepared)
        assertEquals(4, prepared!!.assets.size)
        assertEquals(GroupSplitDirection.LEFT_RIGHT, prepared.config.groupSplitDirection)
        assertEquals(1.5f, prepared.assets[0].effectiveGroupLayoutWeight, 0.01f)
        assertEquals(0.8f, prepared.assets[2].effectiveGroupLayoutWeight, 0.01f)
    }

    @Test
    fun `left right group split separates groups horizontally without overlap`() {
        val assets = listOf(
            makeAsset("g1_a", "grp1", 10f, groupWeight = 2.0f),
            makeAsset("g2_a", "grp2", 10f, groupWeight = 1.0f)
        )
        val config = LayoutConfig(
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            unitMode = LayoutUnitMode.PAIR,
            groupSplitDirection = GroupSplitDirection.LEFT_RIGHT
        )
        val plan = engine.generatePlan(assets, config)
        val items = plan.pages.first().items
        val g1Items = items.filter { it.assetId == "g1_a" }
        val g2Items = items.filter { it.assetId == "g2_a" }
        assertTrue(g1Items.isNotEmpty() && g2Items.isNotEmpty())

        val g1MaxX = g1Items.maxOf { it.centerXMm + it.printedWidthMm * 0.5f }
        val g2MinX = g2Items.minOf { it.centerXMm - it.printedWidthMm * 0.5f }
        assertTrue("Expected grp1 strictly left of grp2 (g1MaxX=$g1MaxX, g2MinX=$g2MinX)", g1MaxX < g2MinX)
        assertTrue("Higher groupWeight should get more eyes (${g1Items.size} vs ${g2Items.size})", g1Items.size > g2Items.size)
    }

    @Test
    fun `zone labels reserve non-overlapping strip and honor manual offsets`() {
        val assets = listOf(
            makeAsset("a7", "g7", 7f),
            makeAsset("a8", "g8", 8f)
        )
        val config = LayoutConfig(
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            zoneLabel = ZoneLabelConfig(
                enabled = true,
                placement = ZoneLabelPlacement.RIGHT_STRIP,
                reserveBandMm = 16f,
                suffix = "mm",
                manualOffsetsByZoneKey = mapOf("size_7" to ZoneLabelOffsetMm(1.5f, -2.0f))
            )
        )
        val plan = engine.generatePlan(assets, config)
        val page = plan.pages.first()
        assertEquals(2, page.zoneLabels.size)
        val stripStart = page.zoneLabels.minOf { it.boxLeftMm }
        val eyeRightEdge = page.items.maxOf { it.centerXMm + it.printedWidthMm * 0.5f }
        assertTrue("Eyes ($eyeRightEdge) must not enter reserved label strip ($stripStart)", eyeRightEdge <= stripStart + 0.1f)
        val lbl7 = page.zoneLabels.first { it.zoneKey == "size_7" }
        assertEquals("7mm", lbl7.text)
        assertEquals(1.5f, lbl7.manualOffsetXMm, 0.01f)
        assertEquals(-2.0f, lbl7.manualOffsetYMm, 0.01f)
    }
}
