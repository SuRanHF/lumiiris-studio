package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.ArrangementMode
import com.bjd.iriscraft.core.model.BjdEyePresets
import com.bjd.iriscraft.core.model.EyeBaseConfig
import com.bjd.iriscraft.core.model.EyeMetrics
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutUnitMode
import com.bjd.iriscraft.core.model.MarginAlignmentMode
import com.bjd.iriscraft.core.model.MarginsMm
import com.bjd.iriscraft.core.model.MultiColorOrderMode
import com.bjd.iriscraft.core.model.OpticalCompensationConfig
import com.bjd.iriscraft.core.model.OutputColorMode
import com.bjd.iriscraft.core.model.PaperPresets
import com.bjd.iriscraft.core.model.PrintGuidesConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultPrintLayoutEngineTest {

    private val engine = DefaultPrintLayoutEngine()

    private fun sampleAsset(
        id: String = "a1",
        diameterMm: Float = 14f,
        count: Int = 4
    ) = EyeAsset(
        id = id,
        name = "Blue Starry",
        code = "#01",
        localBitmapPath = "/tmp/sample.png",
        targetWidthMm = diameterMm,
        targetHeightMm = diameterMm,
        desiredCount = count
    )

    @Test
    fun `honeycomb single circle fill fits at least as many as grid`() {
        val asset = sampleAsset(diameterMm = 14f)
        val baseConfig = LayoutConfig(
            paperWidthMm = PaperPresets.A4.widthMm,
            paperHeightMm = PaperPresets.A4.heightMm,
            unitMode = LayoutUnitMode.SINGLE,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            horizontalGapMm = 2f,
            verticalGapMm = 2f
        )
        val gridPlan = engine.generatePlan(listOf(asset), baseConfig.copy(arrangementMode = ArrangementMode.GRID))
        val hexPlan = engine.generatePlan(listOf(asset), baseConfig.copy(arrangementMode = ArrangementMode.HONEYCOMB))

        assertTrue(hexPlan.statistics.totalActiveItems >= gridPlan.statistics.totalActiveItems)
        assertTrue(hexPlan.statistics.areaUtilizationPercent > 0f)
    }

    @Test
    fun `pair mode mirrors right eye when configured`() {
        val asset = sampleAsset(count = 2)
        val config = LayoutConfig(
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.MIXED_BATCH,
            pairRightEyeMirror = true,
            pairInnerGapMm = 2f
        )
        val plan = engine.generatePlan(listOf(asset), config)
        val items = plan.pages.first().items
        assertEquals(4, items.size)
        assertEquals(2, plan.statistics.totalPairs)
        val left = items[0]
        val right = items[1]
        assertEquals(false, left.mirrorHorizontal)
        assertEquals(true, right.mirrorHorizontal)
        assertEquals(16f, right.centerXMm - left.centerXMm, 0.05f)
    }

    @Test
    fun `optical compensation shrinks physical printed diameter`() {
        val asset = sampleAsset(diameterMm = 14f, count = 1)
        val config = LayoutConfig(
            unitMode = LayoutUnitMode.SINGLE,
            fillStrategy = FillStrategy.MIXED_BATCH,
            opticalCompensation = OpticalCompensationConfig(enabled = true, magnificationFactor = 1.08f)
        )
        val plan = engine.generatePlan(listOf(asset), config)
        val placed = plan.pages.first().items.single()
        assertEquals(14f / 1.08f, placed.printedWidthMm, 0.01f)
        assertEquals(14f, placed.targetWidthMm, 0.01f)
    }

    @Test
    fun `multi-page spillover creates multiple pages when enabled and reports overflow when disabled`() {
        val bigAsset = sampleAsset(diameterMm = 40f, count = 30)
        val baseConfig = LayoutConfig(
            paperWidthMm = 102f,
            paperHeightMm = 152f,
            unitMode = LayoutUnitMode.SINGLE,
            fillStrategy = FillStrategy.MIXED_BATCH
        )
        val multiPagePlan = engine.generatePlan(listOf(bigAsset), baseConfig.copy(autoMultiPage = true))
        assertTrue(multiPagePlan.pages.size > 1)
        assertEquals(30, multiPagePlan.statistics.totalActiveItems)
        assertEquals(0, multiPagePlan.statistics.overflowCount)

        val singlePagePlan = engine.generatePlan(listOf(bigAsset), baseConfig.copy(autoMultiPage = false))
        assertEquals(1, singlePagePlan.pages.size)
        assertTrue(singlePagePlan.statistics.overflowCount > 0)
    }

    @Test
    fun `auto fill with multiple pair assets fills whole A4 sheet alternating pairs`() {
        val pair1 = sampleAsset(id = "p1", diameterMm = 14f).copy(
            code = "#01",
            pairedRightBitmapPath = "/tmp/sample_p1_r.png"
        )
        val pair2 = sampleAsset(id = "p2", diameterMm = 14f).copy(
            code = "#02",
            pairedRightBitmapPath = "/tmp/sample_p2_r.png"
        )
        val config = LayoutConfig(
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            pairRightEyeMirror = true
        )
        val plan = engine.generatePlan(listOf(pair1, pair2), config)
        val items = plan.pages.single().items
        // Should fill full A4 sheet (far more than 8 items) cycling p1 and p2 pairs
        assertTrue(items.size > 40)
        assertTrue(items.any { it.assetId == "p1" })
        assertTrue(items.any { it.assetId == "p2" })
        // Paired L+R assets must not force synthetic mirroring over artist's right bitmap
        assertTrue(items.none { it.mirrorHorizontal })
    }

    @Test
    fun `grid and honeycomb pair fills center symmetrically and fill sheet height without wasted bottom gap`() {
        val asset = sampleAsset(id = "s1", diameterMm = 16f)
        for (mode in listOf(ArrangementMode.GRID, ArrangementMode.HONEYCOMB)) {
            val cfg = LayoutConfig(
                arrangementMode = mode,
                unitMode = LayoutUnitMode.PAIR,
                fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
                horizontalGapMm = 2.5f,
                verticalGapMm = 2.5f,
                pairInnerGapMm = 1.5f
            )
            val plan = engine.generatePlan(listOf(asset), cfg)
            val items = plan.pages.single().items
            assertTrue("Mode $mode should fill A4 with >= 100 items, got ${items.size}", items.size >= 100)
            val minLeft = items.minOf { it.centerXMm - it.printedWidthMm * 0.5f }
            val maxRight = items.maxOf { it.centerXMm + it.printedWidthMm * 0.5f }
            val rightMargin = cfg.effectivePaperWidthMm - maxRight
            assertEquals("Mode $mode left/right outer margins should match symmetrically", minLeft, rightMargin, 0.2f)
            val maxBottom = items.maxOf { it.centerYMm + it.printedHeightMm * 0.5f }
            assertTrue("Mode $mode should reach near bottom of A4 (>260mm), was $maxBottom", maxBottom > 260f)
        }
    }

    @Test
    fun `grid groups 16 columns by 4 colors into integer 4-col blocks and honeycomb groups by whole rows`() {
        val colors = (1..4).map { idx ->
            sampleAsset(id = "c$idx", diameterMm = 10f).copy(code = "#0$idx")
        }
        // 16 singles * (10 + 2) gap = 190mm across 198mm usable width -> exactly 16 columns
        val gridCfg = LayoutConfig(
            margins = com.bjd.iriscraft.core.model.MarginsMm(6f, 6f, 6f, 6f),
            arrangementMode = ArrangementMode.GRID,
            unitMode = LayoutUnitMode.SINGLE,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            horizontalGapMm = 2f,
            verticalGapMm = 2f
        )
        val gridPlan = engine.generatePlan(colors, gridCfg)
        val firstRow = gridPlan.pages.single().items.take(16)
        assertEquals(16, firstRow.size)
        for (col in 0 until 16) {
            val expectedColor = "c${(col / 4) + 1}"
            assertEquals(expectedColor, firstRow[col].assetId)
        }

        // Honeycomb groups cleanly into contiguous whole rows without diagonal color mixing
        val hexCfg = gridCfg.copy(arrangementMode = ArrangementMode.HONEYCOMB)
        val hexPlan = engine.generatePlan(colors, hexCfg)
        val distinctRowIds = hexPlan.pages.single().items
            .groupBy { (it.centerYMm * 10f).toInt() }
            .values
            .map { rowItems -> rowItems.map { it.assetId }.distinct() }
        assertTrue("Every row in honeycomb should contain only 1 colorway", distinctRowIds.all { it.size == 1 })
    }

    @Test
    fun `two pairs render as clearly separated visual blocks in both column-block and row-block layouts`() {
        val pair1 = sampleAsset(id = "p1", diameterMm = 14f).copy(pairedRightBitmapPath = "/tmp/p1_r.png")
        val pair2 = sampleAsset(id = "p2", diameterMm = 14f).copy(pairedRightBitmapPath = "/tmp/p2_r.png")

        // Grid 14mm PAIR -> 6 pair-cols = 3 left cols (p1) + wide vertical corridor + 3 right cols (p2)
        val gridCfg = LayoutConfig(
            arrangementMode = ArrangementMode.GRID,
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            horizontalGapMm = 2.5f,
            verticalGapMm = 2.5f,
            pairInnerGapMm = 1.5f
        )
        val gridItems = engine.generatePlan(listOf(pair1, pair2), gridCfg).pages.single().items
        val p1MaxX = gridItems.filter { it.assetId == "p1" }.maxOf { it.centerXMm + it.printedWidthMm * 0.5f }
        val p2MinX = gridItems.filter { it.assetId == "p2" }.minOf { it.centerXMm - it.printedWidthMm * 0.5f }
        val blockAisleX = p2MinX - p1MaxX
        assertTrue("Column block aisle ($blockAisleX mm) should be clearly wider than normal gap", blockAisleX >= 7.0f)

        // Grid 16mm PAIR -> 5 cols (odd), splits cleanly into top row block (p1) + wide horizontal corridor + bottom row block (p2)
        val p1Big = pair1.copy(targetWidthMm = 16f, targetHeightMm = 16f)
        val p2Big = pair2.copy(targetWidthMm = 16f, targetHeightMm = 16f)
        val rowItems = engine.generatePlan(listOf(p1Big, p2Big), gridCfg).pages.single().items
        val p1MaxY = rowItems.filter { it.assetId == "p1" }.maxOf { it.centerYMm + it.printedHeightMm * 0.5f }
        val p2MinY = rowItems.filter { it.assetId == "p2" }.minOf { it.centerYMm - it.printedHeightMm * 0.5f }
        val blockAisleY = p2MinY - p1MaxY
        assertTrue("Row block aisle ($blockAisleY mm) should be clearly wider than verticalGap", blockAisleY >= 8.0f)
    }

    @Test
    fun `interleaved multi-color order cycles colors row-by-row like red-blue-green then black-white-purple`() {
        val colorIds = listOf("red", "blue", "green", "black", "white", "purple")
        val colors = colorIds.map { id ->
            sampleAsset(id = id, diameterMm = 60f) // 60mm fits 3 columns across 198mm usable width
        }
        val cfg = LayoutConfig(
            arrangementMode = ArrangementMode.GRID,
            unitMode = LayoutUnitMode.SINGLE,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            multiColorOrderMode = MultiColorOrderMode.INTERLEAVED,
            horizontalGapMm = 2f,
            verticalGapMm = 2f
        )
        val items = engine.generatePlan(colors, cfg).pages.single().items
        // Expect at least 3 rows x 3 columns = 9 items cycling:
        // Row 0: red, blue, green
        // Row 1: black, white, purple
        // Row 2: red, blue, green
        assertTrue("Should fit >= 9 items, got ${items.size}", items.size >= 9)
        assertEquals(listOf("red", "blue", "green", "black", "white", "purple", "red", "blue", "green"), items.take(9).map { it.assetId })
    }

    @Test
    fun `two distinct eye designs with multiple colors in interleaved mode never mix designs`() {
        val design1 = listOf("d1_red", "d1_blue", "d1_green").map { id ->
            sampleAsset(id = id, diameterMm = 14f).copy(
                psdGroupId = "design_pair_0",
                pairedRightBitmapPath = "/tmp/${id}_r.png"
            )
        }
        val design2 = listOf("d2_red", "d2_blue", "d2_green").map { id ->
            sampleAsset(id = id, diameterMm = 14f).copy(
                psdGroupId = "design_pair_1",
                pairedRightBitmapPath = "/tmp/${id}_r.png"
            )
        }
        val cfg = LayoutConfig(
            arrangementMode = ArrangementMode.GRID,
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            multiColorOrderMode = MultiColorOrderMode.INTERLEAVED
        )
        val items = engine.generatePlan(design1 + design2, cfg).pages.single().items
        val d1Items = items.filter { it.assetId.startsWith("d1_") }
        val d2Items = items.filter { it.assetId.startsWith("d2_") }
        assertTrue(d1Items.isNotEmpty() && d2Items.isNotEmpty())

        val d1MaxY = d1Items.maxOf { it.centerYMm + it.printedHeightMm * 0.5f }
        val d2MinY = d2Items.minOf { it.centerYMm - it.printedHeightMm * 0.5f }
        assertTrue("Design 1 and Design 2 blocks must be cleanly separated vertically (${d2MinY - d1MaxY} mm)", d2MinY - d1MaxY >= 7.5f)
        // Within Design 1, colors cycle interleaved cleanly without Design 2 ever appearing in Design 1 band
        val d1Order = d1Items.filter { !it.isRightEyeInPair }.take(6).map { it.assetId }
        assertEquals(listOf("d1_red", "d1_blue", "d1_green", "d1_red", "d1_blue", "d1_green"), d1Order)
    }

    @Test
    fun `heterogeneous aspect ratios per eye design stay cleanly separated in interleaved mode`() {
        val design1 = listOf("d1_red", "d1_blue").map { id ->
            sampleAsset(id = id, diameterMm = 14f).copy(
                targetWidthMm = 17.5f,
                targetHeightMm = 14f,
                psdGroupId = "wide_design"
            )
        }
        val design2 = listOf("d2_red", "d2_blue").map { id ->
            sampleAsset(id = id, diameterMm = 14f).copy(
                targetWidthMm = 14f,
                targetHeightMm = 14f,
                psdGroupId = "round_design"
            )
        }
        val cfg = LayoutConfig(
            arrangementMode = ArrangementMode.GRID,
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            multiColorOrderMode = MultiColorOrderMode.INTERLEAVED
        )
        val items = engine.generatePlan(design1 + design2, cfg).pages.single().items
        val d1MaxY = items.filter { it.assetId.startsWith("d1_") }.maxOf { it.centerYMm + it.printedHeightMm * 0.5f }
        val d2MinY = items.filter { it.assetId.startsWith("d2_") }.minOf { it.centerYMm - it.printedHeightMm * 0.5f }
        assertTrue("Wide design vs round design must stay cleanly separated (${d2MinY - d1MaxY} mm)", d2MinY - d1MaxY >= 7.5f)
    }

    @Test
    fun `vertical calibration preserves non-square aspect ratio and compensates inner dot ratio`() {
        // Case 1: Trimmed wide sclera+iris eye artwork (800 x 600 px, verticalContentRatio = 1.0) calibrated to 14mm vertical
        val wideRaw = sampleAsset(id = "wide").copy(
            originalWidthPx = 800,
            originalHeightPx = 600,
            verticalContentRatio = 1.0f
        )
        val wideCal = EyeMetrics.applyCalibratedVerticalDiameter(wideRaw, 14f)
        assertEquals(14f, wideCal.nominalDiameterMm, 0.01f)
        assertEquals(14f, wideCal.targetHeightMm, 0.01f)
        assertEquals(18.6667f, wideCal.targetWidthMm, 0.02f)

        // Case 2: Opaque canvas where inner dot vertical height occupies only 75% of canvas height (verticalContentRatio = 0.75)
        // Outer canvas must scale to 14 / 0.75 = 18.67mm so the actual printed inner dot measures exact 14.0mm!
        val paddedRaw = sampleAsset(id = "padded").copy(
            originalWidthPx = 1000,
            originalHeightPx = 1000,
            verticalContentRatio = 0.75f
        )
        val paddedCal = EyeMetrics.applyCalibratedVerticalDiameter(paddedRaw, 14f)
        assertEquals(14f, paddedCal.nominalDiameterMm, 0.01f)
        assertEquals(18.6667f, paddedCal.targetHeightMm, 0.02f)
        assertEquals(18.6667f, paddedCal.targetWidthMm, 0.02f)
        assertEquals(14f, paddedCal.targetHeightMm * paddedCal.verticalContentRatio, 0.02f)

        val largeCal = EyeMetrics.applyCalibratedVerticalDiameter(wideRaw, 100f)
        assertEquals(100f, largeCal.nominalDiameterMm, 0.01f)
        assertEquals(100f, largeCal.targetHeightMm, 0.01f)
        assertEquals(133.3333f, largeCal.targetWidthMm, 0.05f)
    }

    @Test
    fun `bjd shank presets span 3mm to 18mm step 1 with base-size labels and config defaults optimize crisp output`() {
        val diameters = BjdEyePresets.all.map { it.diameterMm }
        assertEquals((3..18).map { it.toFloat() }, diameters)
        assertEquals("眼柄上下高度(眼底大小) 注意：仅供参考。", BjdEyePresets.SECTION_LABEL)

        val byMm = BjdEyePresets.all.associateBy { it.diameterMm.toInt() }
        assertEquals("3mm", byMm.getValue(3).label)
        assertEquals("4mm", byMm.getValue(4).label)
        assertEquals("5mm(8mm)", byMm.getValue(5).label)
        assertEquals("6mm(10mm)", byMm.getValue(6).label)
        assertEquals("7mm(12mm)", byMm.getValue(7).label)
        assertEquals("8mm(14mm)", byMm.getValue(8).label)
        assertEquals("9mm(16mm)", byMm.getValue(9).label)
        assertEquals("10mm", byMm.getValue(10).label)
        assertEquals("11mm", byMm.getValue(11).label)
        assertEquals("12mm(18mm)", byMm.getValue(12).label)
        assertEquals("13mm(20mm)", byMm.getValue(13).label)
        assertEquals("14mm", byMm.getValue(14).label)
        assertEquals("15mm(22mm)", byMm.getValue(15).label)
        assertEquals("16mm", byMm.getValue(16).label)
        assertEquals("17mm", byMm.getValue(17).label)
        assertEquals("18mm", byMm.getValue(18).label)

        val defaultCfg = LayoutConfig()
        assertEquals(900, defaultCfg.dpi)
        assertEquals(0f, defaultCfg.guides.bleedMm, 0.001f)
        assertEquals(OutputColorMode.RGB, defaultCfg.colorMode)
        assertEquals(3600, defaultCfg.showcaseConfig.exportWidthPx)
        assertEquals(1.0f, defaultCfg.showcaseConfig.watermarkDensity, 0.001f)
        // Default margins = 0.8cm (8mm) symmetrically on all 4 sides
        assertEquals(8f, defaultCfg.margins.top, 0.001f)
        assertEquals(8f, defaultCfg.margins.bottom, 0.001f)
        assertEquals(8f, defaultCfg.margins.left, 0.001f)
        assertEquals(8f, defaultCfg.margins.right, 0.001f)
        // Default shank spacing = 0.5cm (5mm)
        assertEquals(5f, defaultCfg.horizontalGapMm, 0.001f)
        assertEquals(5f, defaultCfg.verticalGapMm, 0.001f)
        assertEquals(5f, defaultCfg.pairInnerGapMm, 0.001f)
    }

    @Test
    fun `top and bottom page margins stay symmetrical even when set to 4mm with labels disabled`() {
        val asset = sampleAsset(diameterMm = 14f)
        val cfg = LayoutConfig(
            margins = com.bjd.iriscraft.core.model.MarginsMm(4f, 4f, 4f, 4f),
            arrangementMode = ArrangementMode.GRID,
            unitMode = LayoutUnitMode.SINGLE,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            guides = com.bjd.iriscraft.core.model.PrintGuidesConfig(labelEnabled = false, colorCalibrationBarEnabled = true)
        )
        val items = engine.generatePlan(listOf(asset), cfg).pages.single().items
        val topSpace = items.minOf { it.centerYMm - it.printedHeightMm * 0.5f }
        val bottomSpace = cfg.effectivePaperHeightMm - items.maxOf { it.centerYMm + it.printedHeightMm * 0.5f }
        assertEquals("Top and bottom page margins must match symmetrically", topSpace, bottomSpace, 0.25f)
    }

    @Test
    fun `auto fill with 394 slightly varied pair groups places all 788 eyes across multiple pages without zero-item failure`() {
        val assets = (0 until 394).map { i ->
            sampleAsset(id = "split_$i", diameterMm = 14f).copy(
                code = "#%02d".format(i + 1),
                psdGroupId = "split_pair_$i",
                pairedRightBitmapPath = "/tmp/r_$i.png",
                targetWidthMm = 12.1f + (i % 7) * 0.25f,
                targetHeightMm = 14f
            )
        }
        val cfgMulti = LayoutConfig(
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            autoMultiPage = true
        )
        val plan = engine.generatePlan(assets, cfgMulti)
        assertEquals(788, plan.statistics.totalActiveItems)
        assertEquals(394, plan.statistics.totalPairs)
        assertTrue("Expected multi-page spillover (>=5 pages), got ${plan.pages.size}", plan.pages.size >= 5)
        assertEquals(0, plan.statistics.overflowCount)
        assertTrue("Expected non-zero utilization, got ${plan.statistics.areaUtilizationPercent}", plan.statistics.areaUtilizationPercent > 20f)

        val singlePagePlan = engine.generatePlan(assets, cfgMulti.copy(autoMultiPage = false))
        assertEquals(1, singlePagePlan.pages.size)
        assertTrue("Expected page 0 packed (>=80 items), got ${singlePagePlan.statistics.totalActiveItems}", singlePagePlan.statistics.totalActiveItems >= 80)
        assertTrue("Expected overflow count > 0", singlePagePlan.statistics.overflowCount > 0)
    }

    @Test
    fun `auto fill with 12 distinct pair groups on one page fills entire sheet without dropping groups`() {
        val assets = (0 until 12).map { i ->
            sampleAsset(id = "g_$i", diameterMm = 14f).copy(
                code = "#%02d".format(i + 1),
                psdGroupId = "split_pair_$i",
                pairedRightBitmapPath = "/tmp/gr_$i.png",
                targetWidthMm = 12.4f + (i % 6) * 0.28f,
                targetHeightMm = 14f
            )
        }
        val cfg = LayoutConfig(
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE
        )
        val plan = engine.generatePlan(assets, cfg)
        assertEquals(1, plan.pages.size)
        assertTrue("Expected full A4 sheet (>=80 items), got ${plan.statistics.totalActiveItems}", plan.statistics.totalActiveItems >= 80)
        val placedIds = plan.pages.single().items.map { it.assetId }.toSet()
        assertEquals(assets.map { it.id }.toSet(), placedIds)
    }

    @Test
    fun `disabled assets are excluded from both print and showcase layout plans`() {
        val a1 = sampleAsset(id = "en", diameterMm = 14f).copy(enabled = true, code = "#01")
        val a2 = sampleAsset(id = "dis", diameterMm = 14f).copy(enabled = false, code = "#02")
        val cfg = LayoutConfig(unitMode = LayoutUnitMode.SINGLE, fillStrategy = FillStrategy.AUTO_FILL_SINGLE)

        val printPlan = engine.generatePlan(listOf(a1, a2), cfg)
        assertTrue(printPlan.pages.single().items.isNotEmpty())
        assertTrue(printPlan.pages.single().items.all { it.assetId == "en" })

        val showcasePlan = DefaultShowcaseLayoutEngine().generateShowcase(listOf(a1, a2), cfg)
        assertEquals(1, showcasePlan.cards.size)
        assertEquals("en", showcasePlan.cards.single().assetId)
    }

    @Test
    fun `concentric eye base expands outer collision footprint while keeping inner stem size and optical compensation`() {
        val stem = sampleAsset(id = "stem1", diameterMm = 10f).copy(
            eyeBaseEnabledOverride = null,
            eyeBaseDiameterMmOverride = null
        )
        val cfg = LayoutConfig(
            unitMode = LayoutUnitMode.SINGLE,
            fillStrategy = FillStrategy.MIXED_BATCH,
            eyeBase = EyeBaseConfig(enabled = true, defaultDiameterMm = 16f),
            opticalCompensation = OpticalCompensationConfig(enabled = true, magnificationFactor = 1.25f)
        )
        val plan = engine.generatePlan(listOf(stem.copy(desiredCount = 2)), cfg)
        val item = plan.pages.single().items.first()
        // Outer footprint = 16 / 1.25 = 12.8mm; inner stem = 10 / 1.25 = 8.0mm
        assertEquals(12.8f, item.printedWidthMm, 0.05f)
        assertEquals(12.8f, item.printedHeightMm, 0.05f)
        assertEquals(12.8f, item.printedBaseDiameterMm, 0.05f)
        assertEquals(8.0f, item.stemPrintedWidthMm, 0.05f)
        assertEquals(8.0f, item.stemPrintedHeightMm, 0.05f)
        assertTrue("Expected label mentioning base diameter, got ${item.label}", item.label.contains("底16mm"))

        // Verify replaceItemAsset updates concentric eye base metrics too
        val replacement = sampleAsset(id = "stem2", diameterMm = 8f).copy(eyeBaseDiameterMmOverride = 14f)
        val updated = engine.replaceItemAsset(plan, item.instanceId, replacement, cfg)
        val replaced = updated.pages.single().items.first { it.instanceId == item.instanceId }
        assertEquals(14f / 1.25f, replaced.printedBaseDiameterMm, 0.05f)
        assertEquals(8f / 1.25f, replaced.stemPrintedHeightMm, 0.05f)
    }

    @Test
    fun `margin alignment modes position grid differently for anchor top-left, center compact, and distribute`() {
        val asset = sampleAsset(id = "align1", diameterMm = 14f)
        val baseCfg = LayoutConfig(
            unitMode = LayoutUnitMode.SINGLE,
            fillStrategy = FillStrategy.MIXED_BATCH,
            margins = MarginsMm(8f, 8f, 8f, 8f),
            horizontalGapMm = 4f,
            verticalGapMm = 4f,
            guides = PrintGuidesConfig(labelEnabled = false, colorCalibrationBarEnabled = false)
        )
        val threeAssets = listOf(asset.copy(desiredCount = 3))

        val anchorItems = engine.generatePlan(
            threeAssets,
            baseCfg.copy(marginAlignment = MarginAlignmentMode.ANCHOR_TOP_LEFT)
        ).pages.single().items
        val anchorLeft = anchorItems.minOf { it.centerXMm - it.printedWidthMm * 0.5f }
        val anchorTop = anchorItems.minOf { it.centerYMm - it.printedHeightMm * 0.5f }
        assertEquals(8f, anchorLeft, 0.25f)
        assertEquals(8f, anchorTop, 0.25f)

        val centerItems = engine.generatePlan(
            threeAssets,
            baseCfg.copy(marginAlignment = MarginAlignmentMode.CENTER_COMPACT)
        ).pages.single().items
        val centerLeft = centerItems.minOf { it.centerXMm - it.printedWidthMm * 0.5f }
        val centerRight = baseCfg.effectivePaperWidthMm - centerItems.maxOf { it.centerXMm + it.printedWidthMm * 0.5f }
        assertEquals(centerLeft, centerRight, 0.25f)
        assertTrue("Center compact should indent beyond 8mm margin for 3 items, got $centerLeft", centerLeft > 40f)

        val autoFillDist = engine.generatePlan(
            listOf(asset),
            baseCfg.copy(
                fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
                marginAlignment = MarginAlignmentMode.DISTRIBUTE_TO_MARGINS
            )
        ).pages.single().items
        val distLeft = autoFillDist.minOf { it.centerXMm - it.printedWidthMm * 0.5f }
        val distRight = baseCfg.effectivePaperWidthMm - autoFillDist.maxOf { it.centerXMm + it.printedWidthMm * 0.5f }
        assertEquals(8f, distLeft, 0.3f)
        assertEquals(8f, distRight, 0.3f)
    }

    @Test
    fun `safe spacing guard protects zero margin and gap unless explicitly disabled`() {
        val asset = sampleAsset(id = "guard1", diameterMm = 14f)
        val rawZeroCfg = LayoutConfig(
            unitMode = LayoutUnitMode.SINGLE,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            margins = MarginsMm(0f, 0f, 0f, 0f),
            horizontalGapMm = 0f,
            verticalGapMm = 0f,
            guides = PrintGuidesConfig(labelEnabled = false, colorCalibrationBarEnabled = false)
        )
        val guardedPlan = engine.generatePlan(listOf(asset), rawZeroCfg.copy(safeSpacingGuardEnabled = true))
        val guardedItems = guardedPlan.pages.single().items
        val guardedMinLeft = guardedItems.minOf { it.centerXMm - it.printedWidthMm * 0.5f }
        assertTrue("Guarded margin must be >= 2.0mm, got $guardedMinLeft", guardedMinLeft >= 1.95f)

        val unguardedPlan = engine.generatePlan(listOf(asset), rawZeroCfg.copy(safeSpacingGuardEnabled = false))
        assertTrue(
            "Unguarded zero-gap sheet should fit strictly more eyes than guarded sheet",
            unguardedPlan.statistics.totalActiveItems > guardedPlan.statistics.totalActiveItems
        )
    }

    @Test
    fun `weighted auto fill allocates proportionally in grouped blocks and interleaved modes`() {
        val heavy = sampleAsset(id = "heavy", diameterMm = 14f).copy(
            code = "#01",
            importGroupId = "grp_same",
            importGroupName = "套装A",
            layoutWeight = 2.0f
        )
        val light = sampleAsset(id = "light", diameterMm = 14f).copy(
            code = "#02",
            importGroupId = "grp_same",
            importGroupName = "套装A",
            layoutWeight = 1.0f
        )

        val groupedCfg = LayoutConfig(
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            multiColorOrderMode = MultiColorOrderMode.GROUPED_BLOCKS
        )
        val groupedItems = engine.generatePlan(listOf(heavy, light), groupedCfg).pages.single().items
        val heavyGrouped = groupedItems.count { it.assetId == "heavy" }
        val lightGrouped = groupedItems.count { it.assetId == "light" }
        assertTrue("Light eye must keep >= 2 items (1 pair), got $lightGrouped", lightGrouped >= 2)
        assertTrue(
            "Heavy (2.0x) must get strictly more items than light (1.0x): heavy=$heavyGrouped light=$lightGrouped",
            heavyGrouped > lightGrouped
        )
        val ratioGrouped = heavyGrouped.toFloat() / lightGrouped.toFloat()
        assertTrue("Expected ratio close to 2.0, got $ratioGrouped", ratioGrouped in 1.6f..2.4f)

        val interleavedCfg = groupedCfg.copy(multiColorOrderMode = MultiColorOrderMode.INTERLEAVED)
        val interleavedItems = engine.generatePlan(listOf(heavy, light), interleavedCfg).pages.single().items
        val heavyInter = interleavedItems.count { it.assetId == "heavy" }
        val lightInter = interleavedItems.count { it.assetId == "light" }
        assertEquals(heavyGrouped, heavyInter)
        assertEquals(lightGrouped, lightInter)
    }

    @Test
    fun `weighted multi-group auto fill gives heavier import group more rows while keeping all groups`() {
        val groupA = sampleAsset(id = "ga", diameterMm = 14f).copy(
            code = "#01",
            importGroupId = "group_a",
            importGroupName = "高频组",
            layoutWeight = 3.0f
        )
        val groupB = sampleAsset(id = "gb", diameterMm = 14f).copy(
            code = "#02",
            importGroupId = "group_b",
            importGroupName = "常规组",
            layoutWeight = 1.0f
        )
        val cfg = LayoutConfig(
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE
        )
        val items = engine.generatePlan(listOf(groupA, groupB), cfg).pages.single().items
        val countA = items.count { it.assetId == "ga" }
        val countB = items.count { it.assetId == "gb" }
        assertTrue("Group B must still appear on the page, got $countB", countB >= 2)
        assertTrue("Group A (3.0x) must get strictly more items than Group B (1.0x): A=$countA, B=$countB", countA > countB * 2)
    }

    @Test
    fun `per-asset rightEyeMirrorOverride flips only right eye without flipping left eye on both single and paired assets`() {
        val singleForceMirror = sampleAsset(id = "s_on", diameterMm = 14f).copy(
            mirrorHorizontal = false,
            rightEyeMirrorOverride = true
        )
        val singleForceOff = sampleAsset(id = "s_off", diameterMm = 14f).copy(
            mirrorHorizontal = false,
            rightEyeMirrorOverride = false
        )
        val pairedForceMirror = sampleAsset(id = "p_on", diameterMm = 14f).copy(
            pairedRightBitmapPath = "/tmp/p_on_r.png",
            mirrorHorizontal = false,
            rightEyeMirrorOverride = true
        )
        val cfg = LayoutConfig(
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.MIXED_BATCH,
            pairRightEyeMirror = true
        )
        val items = engine.generatePlan(
            listOf(
                singleForceMirror.copy(desiredCount = 1),
                singleForceOff.copy(desiredCount = 1),
                pairedForceMirror.copy(desiredCount = 1)
            ),
            cfg
        ).pages.single().items

        val sOnL = items.first { it.assetId == "s_on" && !it.isRightEyeInPair }
        val sOnR = items.first { it.assetId == "s_on" && it.isRightEyeInPair }
        assertEquals(false, sOnL.mirrorHorizontal)
        assertEquals(true, sOnR.mirrorHorizontal)

        val sOffL = items.first { it.assetId == "s_off" && !it.isRightEyeInPair }
        val sOffR = items.first { it.assetId == "s_off" && it.isRightEyeInPair }
        assertEquals(false, sOffL.mirrorHorizontal)
        assertEquals(false, sOffR.mirrorHorizontal)

        val pOnL = items.first { it.assetId == "p_on" && !it.isRightEyeInPair }
        val pOnR = items.first { it.assetId == "p_on" && it.isRightEyeInPair }
        assertEquals(false, pOnL.mirrorHorizontal)
        assertEquals(true, pOnR.mirrorHorizontal)
    }

    @Test
    fun `toggleMirrorItem flips only target placed instance without affecting sibling eye`() {
        val asset = sampleAsset(id = "flip_eye", diameterMm = 14f).copy(desiredCount = 1)
        val cfg = LayoutConfig(
            unitMode = LayoutUnitMode.PAIR,
            fillStrategy = FillStrategy.MIXED_BATCH,
            pairRightEyeMirror = false
        )
        val plan = engine.generatePlan(listOf(asset), cfg)
        val items = plan.pages.single().items
        assertEquals(2, items.size)
        val target = items.first()
        val sibling = items.last()

        val flippedOnce = engine.toggleMirrorItem(plan, target.instanceId)
        val itemsAfterOnce = flippedOnce.pages.single().items
        assertEquals(!target.mirrorHorizontal, itemsAfterOnce.first { it.instanceId == target.instanceId }.mirrorHorizontal)
        assertEquals(sibling.mirrorHorizontal, itemsAfterOnce.first { it.instanceId == sibling.instanceId }.mirrorHorizontal)

        val flippedTwice = engine.toggleMirrorItem(flippedOnce, target.instanceId)
        assertEquals(target.mirrorHorizontal, flippedTwice.pages.single().items.first { it.instanceId == target.instanceId }.mirrorHorizontal)
    }
}
