package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.ArrangementMode
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPage
import com.bjd.iriscraft.core.model.LayoutPlan
import com.bjd.iriscraft.core.model.LayoutStatistics
import com.bjd.iriscraft.core.model.LayoutUnitMode
import com.bjd.iriscraft.core.model.MultiColorOrderMode
import com.bjd.iriscraft.core.model.PlacedEyeItem
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Deterministic 2D millimeter layout engine supporting:
 * - Grid & Honeycomb staggered packing
 * - Single & Left/Right Pair grouping
 * - Single-asset sheet fill & Mixed-size multi-asset batch packing
 * - Optical glass/resin magnification compensation
 * - Auto multi-page spillover or overflow reporting
 * - Post-layout manual nudge / delete / replace
 */
class DefaultPrintLayoutEngine : PrintLayoutEngine {

    private data class UnitSpec(
        val asset: EyeAsset,
        val printedW: Float,
        val printedH: Float,
        val unitW: Float,
        val unitH: Float,
        val serialLabel: String
    )

    private data class GridGeometry(
        val isPair: Boolean,
        val unitW: Float,
        val stepX: Float,
        val cols: Int,
        val evenSpanW: Float,
        val isHoneycomb: Boolean,
        val stagger: Float,
        val oddCols: Int,
        val evenStartX: Float,
        val oddStartX: Float,
        val rowStepY: Float,
        val rowSpanH: Float
    )

    private fun computeGridGeometry(
        printedW: Float,
        printedH: Float,
        config: LayoutConfig,
        minX: Float,
        usableW: Float,
        labelExtraH: Float
    ): GridGeometry {
        val isPair = config.unitMode == LayoutUnitMode.PAIR
        val unitW = if (isPair) printedW * 2f + config.pairInnerGapMm else printedW
        val stepX = unitW + config.horizontalGapMm
        val cols = (((usableW + config.horizontalGapMm + 0.01f) / stepX).toInt()).coerceAtLeast(1)
        val evenSpanW = (cols - 1) * stepX + unitW

        val isHoneycomb = config.arrangementMode == ArrangementMode.HONEYCOMB
        val stagger = if (isHoneycomb) stepX * 0.5f else 0f
        val oddFitsAllCols = isHoneycomb && (evenSpanW + stagger <= usableW + 0.01f)
        val oddCols = when {
            !isHoneycomb -> cols
            oddFitsAllCols -> cols
            else -> (cols - 1).coerceAtLeast(1)
        }

        // Center columns symmetrically so neither left/right margin looks lopsided
        val evenStartX: Float
        val oddStartX: Float
        if (!isHoneycomb) {
            evenStartX = minX + (usableW - evenSpanW) * 0.5f
            oddStartX = evenStartX
        } else if (oddFitsAllCols) {
            val envelopeW = evenSpanW + stagger
            evenStartX = minX + (usableW - envelopeW) * 0.5f
            oddStartX = evenStartX + stagger
        } else {
            evenStartX = minX + (usableW - evenSpanW) * 0.5f
            oddStartX = if (oddCols < cols) evenStartX + stagger else evenStartX
        }

        val rowStepY = computeRowStepY(
            printedW = printedW,
            printedH = printedH,
            unitW = unitW,
            staggerX = stagger,
            isPair = isPair,
            config = config,
            labelExtraH = labelExtraH
        )
        val rowSpanH = printedH + labelExtraH
        return GridGeometry(
            isPair = isPair,
            unitW = unitW,
            stepX = stepX,
            cols = cols,
            evenSpanW = evenSpanW,
            isHoneycomb = isHoneycomb,
            stagger = stagger,
            oddCols = oddCols,
            evenStartX = evenStartX,
            oddStartX = oddStartX,
            rowStepY = rowStepY,
            rowSpanH = rowSpanH
        )
    }

    private fun estimateSinglePageUniformSlots(
        printedW: Float,
        printedH: Float,
        config: LayoutConfig,
        minX: Float,
        usableW: Float,
        usableH: Float,
        labelExtraH: Float
    ): Int {
        val g = computeGridGeometry(printedW, printedH, config, minX, usableW, labelExtraH)
        if (g.unitW > usableW + 0.01f || g.rowSpanH > usableH + 0.01f) return 0
        val rows = (1 + ((usableH - g.rowSpanH + 0.01f) / g.rowStepY).toInt().coerceAtLeast(0)).coerceAtLeast(1)
        return (0 until rows).sumOf { r -> if (g.isHoneycomb && r % 2 == 1) g.oddCols else g.cols }
    }

    override fun generatePlan(
        assets: List<EyeAsset>,
        config: LayoutConfig,
        primaryAssetId: String?
    ): LayoutPlan {
        val paperW = config.effectivePaperWidthMm.coerceAtLeast(20f)
        val paperH = config.effectivePaperHeightMm.coerceAtLeast(20f)

        if (assets.isEmpty()) {
            return LayoutPlan(
                pages = listOf(LayoutPage(0, paperW, paperH, emptyList())),
                statistics = LayoutStatistics()
            )
        }

        val scale = config.opticalCompensation.effectiveScale()
        val labelExtraH = if (config.guides.labelEnabled) 3.2f else 0f

        val minX = config.margins.left.coerceAtLeast(0f)
        val minY = config.margins.top.coerceAtLeast(0f)
        val maxX = (paperW - config.margins.right.coerceAtLeast(0f)).coerceAtLeast(minX + 5f)
        val maxY = (paperH - config.margins.bottom.coerceAtLeast(0f)).coerceAtLeast(minY + 5f)
        val usableW = maxX - minX
        val usableH = maxY - minY

        return when (config.fillStrategy) {
            FillStrategy.AUTO_FILL_SINGLE -> {
                if (assets.size <= 1) {
                    val primary = assets.firstOrNull { it.id == primaryAssetId } ?: assets.first()
                    layoutSingleFill(primary, config, scale, minX, minY, maxX, maxY, paperW, paperH, labelExtraH, usableW, usableH)
                } else {
                    layoutAutoFillMulti(assets, config, scale, minX, minY, maxX, maxY, paperW, paperH, labelExtraH, usableW, usableH)
                }
            }
            FillStrategy.MIXED_BATCH -> {
                layoutMixedBatch(assets, config, scale, minX, minY, maxX, maxY, paperW, paperH, labelExtraH, usableW, usableH)
            }
        }
    }

    private fun layoutSingleFill(
        asset: EyeAsset,
        config: LayoutConfig,
        scale: Float,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        paperW: Float,
        paperH: Float,
        labelExtraH: Float,
        usableW: Float,
        usableH: Float
    ): LayoutPlan {
        val printedW = (asset.targetWidthMm * scale).coerceAtLeast(2f)
        val printedH = (asset.targetHeightMm * scale).coerceAtLeast(2f)
        val items = layoutUniformSheet(
            assets = listOf(asset),
            printedW = printedW,
            printedH = printedH,
            config = config,
            minX = minX,
            minY = minY,
            usableW = usableW,
            usableH = usableH,
            labelExtraH = labelExtraH
        )
        val page = LayoutPage(0, paperW, paperH, items)
        return LayoutPlan(
            pages = listOf(page),
            statistics = computeStats(listOf(page), usableW, usableH, overflowCount = 0)
        )
    }

    private fun designGroupKey(asset: EyeAsset): String = when {
        !asset.psdGroupId.isNullOrBlank() -> "grp:${asset.psdGroupId}"
        !asset.psdSourcePath.isNullOrBlank() -> "psd:${asset.psdSourcePath}"
        else -> "manual"
    }

    /**
     * Shared centered, full-sheet Grid & Honeycomb packing routine used by both single-design
     * fill and uniform-size multi-colorway/multi-pair cycling so pages pack symmetrically edge-to-edge.
     * Distinct eye designs (e.g. 第1对 vs 第2对) NEVER intermix across blocks even when colors interleave.
     */
    private fun layoutUniformSheet(
        assets: List<EyeAsset>,
        printedW: Float,
        printedH: Float,
        config: LayoutConfig,
        minX: Float,
        minY: Float,
        usableW: Float,
        usableH: Float,
        labelExtraH: Float
    ): MutableList<PlacedEyeItem> {
        val geom = computeGridGeometry(printedW, printedH, config, minX, usableW, labelExtraH)
        val unitW = geom.unitW
        val stepX = geom.stepX
        val items = mutableListOf<PlacedEyeItem>()

        if (unitW > usableW + 0.01f || printedH + labelExtraH > usableH + 0.01f) {
            return items
        }

        val cols = geom.cols
        val evenSpanW = geom.evenSpanW
        val isHoneycomb = geom.isHoneycomb
        val oddCols = geom.oddCols
        val evenStartX = geom.evenStartX
        val oddStartX = geom.oddStartX
        val rowStepY = geom.rowStepY
        val rowSpanH = geom.rowSpanH

        // Group assets by underlying eye design so different eye styles never mix together!
        val designGroups: List<List<EyeAsset>> = run {
            val byKey = LinkedHashMap<String, MutableList<EyeAsset>>()
            for (a in assets) {
                byKey.getOrPut(designGroupKey(a)) { mutableListOf() }.add(a)
            }
            byKey.values.toList()
        }

        if (designGroups.size >= 2) {
            val gCount = designGroups.size
            val designCorridorGapY = maxOf(8.0f, config.verticalGapMm * 3.0f)
            var totalRows = 1 + ((usableH - rowSpanH + 0.01f) / rowStepY).toInt().coerceAtLeast(0)
            while (totalRows > gCount) {
                val neededH = (totalRows - 1) * rowStepY + rowSpanH + (gCount - 1) * designCorridorGapY
                if (neededH <= usableH + 0.01f) break
                totalRows--
            }
            val effectiveTotalRows = max(gCount, totalRows)
            val baseRowsPerDesign = effectiveTotalRows / gCount
            val remRows = effectiveTotalRows % gCount
            val groupRowCounts = IntArray(gCount) { idx ->
                baseRowsPerDesign + if (idx < remRows) 1 else 0
            }

            val totalUsedH = (effectiveTotalRows - 1) * rowStepY + rowSpanH + (gCount - 1) * designCorridorGapY
            var cursorY = minY + ((usableH - totalUsedH) * 0.5f).coerceAtLeast(0f)
            var serial = 1

            for (gIdx in 0 until gCount) {
                val bandRows = groupRowCounts[gIdx].coerceAtLeast(1)
                if (cursorY + rowSpanH > minY + usableH + 0.01f) break
                val bandMaxRows = (1 + ((minY + usableH - cursorY - rowSpanH + 0.01f) / rowStepY).toInt().coerceAtLeast(0))
                    .coerceAtMost(bandRows)
                if (bandMaxRows <= 0) break

                val placedHeight = fillDesignBandRows(
                    target = items,
                    groupAssets = designGroups[gIdx],
                    rows = bandMaxRows,
                    startY = cursorY,
                    cols = cols,
                    oddCols = oddCols,
                    evenSpanW = evenSpanW,
                    evenStartX = evenStartX,
                    oddStartX = oddStartX,
                    minX = minX,
                    usableW = usableW,
                    stepX = stepX,
                    rowStepY = rowStepY,
                    rowSpanH = rowSpanH,
                    printedW = printedW,
                    printedH = printedH,
                    isHoneycomb = isHoneycomb,
                    config = config,
                    startSerial = serial
                )
                serial += placedHeight.first
                cursorY += (bandMaxRows - 1) * rowStepY + rowSpanH + placedHeight.second + designCorridorGapY
            }
            return items
        }

        // Single design family (1+ colorways): use whole printable height edge-to-edge
        val n = assets.size
        val isInterleaved = n > 1 && config.multiColorOrderMode == MultiColorOrderMode.INTERLEAVED
        val minColAisleExtraMm = 2.2f
        val desiredColAisleExtraMm = maxOf(5.0f, config.horizontalGapMm * 2.0f)
        val rawSlackW = usableW - evenSpanW
        val useColumnBlocks = !isInterleaved && n > 1 && !isHoneycomb && cols >= n && (cols % n == 0) &&
            (rawSlackW >= (n - 1) * minColAisleExtraMm)
        val extraColGap = if (useColumnBlocks) {
            minOf(desiredColAisleExtraMm, rawSlackW / (n - 1))
        } else 0f
        val adjEvenStartX = if (useColumnBlocks) {
            val effectiveSpanW = evenSpanW + (n - 1) * extraColGap
            minX + ((usableW - effectiveSpanW) * 0.5f).coerceAtLeast(0f)
        } else evenStartX
        val adjOddStartX = if (useColumnBlocks) adjEvenStartX else oddStartX

        val extraBlockGapY = if (!isInterleaved && n > 1 && !useColumnBlocks) {
            maxOf(6.5f, config.verticalGapMm * 2.6f)
        } else 0f

        var rows = 1 + ((usableH - rowSpanH + 0.01f) / rowStepY).toInt().coerceAtLeast(0)
        if (!isInterleaved && n > 1 && !useColumnBlocks && extraBlockGapY > 0f) {
            while (rows > n) {
                val transitions = minOf(rows, n) - 1
                val neededH = (rows - 1) * rowStepY + rowSpanH + transitions * extraBlockGapY
                if (neededH <= usableH + 0.01f) break
                rows--
            }
        }

        val bandInfo = fillDesignBandRows(
            target = items,
            groupAssets = assets,
            rows = rows,
            startY = minY, // temporary; vertically centered below when single family
            cols = cols,
            oddCols = oddCols,
            evenSpanW = evenSpanW,
            evenStartX = adjEvenStartX,
            oddStartX = adjOddStartX,
            minX = minX,
            usableW = usableW,
            stepX = stepX,
            rowStepY = rowStepY,
            rowSpanH = rowSpanH,
            printedW = printedW,
            printedH = printedH,
            isHoneycomb = isHoneycomb,
            config = config,
            startSerial = 1,
            centerVerticallyWithinUsableH = usableH
        )
        return items
    }

    /**
     * Fills a rectangular band of [rows] rows belonging to ONE eye design family [groupAssets].
     * Respects [MultiColorOrderMode.INTERLEAVED] (红蓝绿 / 黑白紫) vs [MultiColorOrderMode.GROUPED_BLOCKS] (红红红 / 蓝蓝蓝).
     */
    private fun fillDesignBandRows(
        target: MutableList<PlacedEyeItem>,
        groupAssets: List<EyeAsset>,
        rows: Int,
        startY: Float,
        cols: Int,
        oddCols: Int,
        evenSpanW: Float,
        evenStartX: Float,
        oddStartX: Float,
        minX: Float,
        usableW: Float,
        stepX: Float,
        rowStepY: Float,
        rowSpanH: Float,
        printedW: Float,
        printedH: Float,
        isHoneycomb: Boolean,
        config: LayoutConfig,
        startSerial: Int,
        centerVerticallyWithinUsableH: Float? = null
    ): Pair<Int, Float> {
        val n = groupAssets.size
        if (n == 0 || rows <= 0) return 0 to 0f

        val isInterleaved = n > 1 && config.multiColorOrderMode == MultiColorOrderMode.INTERLEAVED
        val minColAisleExtraMm = 2.2f
        val desiredColAisleExtraMm = maxOf(5.0f, config.horizontalGapMm * 2.0f)
        val rawSlackW = usableW - evenSpanW
        val useColumnBlocks = !isInterleaved && n > 1 && !isHoneycomb && cols >= n && (cols % n == 0) &&
            (rawSlackW >= (n - 1) * minColAisleExtraMm)
        val extraColGap = if (useColumnBlocks) {
            minOf(desiredColAisleExtraMm, rawSlackW / (n - 1))
        } else 0f
        val bandEvenStartX = if (useColumnBlocks) {
            val effectiveSpanW = evenSpanW + (n - 1) * extraColGap
            minX + ((usableW - effectiveSpanW) * 0.5f).coerceAtLeast(0f)
        } else evenStartX
        val bandOddStartX = if (useColumnBlocks) bandEvenStartX else oddStartX

        val extraSubGapY = if (!isInterleaved && n > 1 && !useColumnBlocks && centerVerticallyWithinUsableH != null) {
            maxOf(6.5f, config.verticalGapMm * 2.6f)
        } else 0f

        val colGroupSize = if (useColumnBlocks) cols / n else 1
        val rowToAsset = if (!isInterleaved && n > 1 && !useColumnBlocks && rows >= n) {
            val map = IntArray(rows)
            val baseRows = rows / n
            val remRows = rows % n
            var rCursor = 0
            for (assetIdx in 0 until n) {
                val span = baseRows + if (assetIdx < remRows) 1 else 0
                for (k in 0 until span) {
                    if (rCursor < rows) map[rCursor++] = assetIdx
                }
            }
            map
        } else null

        var blockTransitionsY = 0
        if (rowToAsset != null && extraSubGapY > 0f) {
            for (r in 1 until rows) {
                if (rowToAsset[r] != rowToAsset[r - 1]) blockTransitionsY++
            }
        }
        val extraTotalSubY = blockTransitionsY * extraSubGapY
        val effectiveStartY = if (centerVerticallyWithinUsableH != null) {
            val usedTotalH = (rows - 1) * rowStepY + rowSpanH + extraTotalSubY
            startY + ((centerVerticallyWithinUsableH - usedTotalH) * 0.5f).coerceAtLeast(0f)
        } else startY
        val totalSlots = rows * cols

        var counter = 0
        var accumulatedExtraY = 0f
        for (rowIndex in 0 until rows) {
            if (rowIndex > 0 && rowToAsset != null && extraSubGapY > 0f &&
                rowToAsset[rowIndex] != rowToAsset[rowIndex - 1]
            ) {
                accumulatedExtraY += extraSubGapY
            }
            val y = effectiveStartY + rowIndex * rowStepY + accumulatedExtraY
            val isOddStaggered = isHoneycomb && rowIndex % 2 == 1
            val rowCols = if (isOddStaggered) oddCols else cols
            var x = if (isOddStaggered) bandOddStartX else bandEvenStartX
            for (c in 0 until rowCols) {
                if (useColumnBlocks && c > 0 && (c / colGroupSize) != ((c - 1) / colGroupSize)) {
                    x += extraColGap
                }
                val assetIdx = when {
                    n <= 1 -> 0
                    isInterleaved -> counter % n
                    useColumnBlocks -> (c / colGroupSize).coerceIn(0, n - 1)
                    rowToAsset != null -> rowToAsset[rowIndex]
                    else -> ((counter * n) / totalSlots.coerceAtLeast(1)).coerceIn(0, n - 1)
                }
                addUnitItems(
                    target = target,
                    asset = groupAssets[assetIdx],
                    pageIndex = 0,
                    x = x,
                    y = y,
                    printedW = printedW,
                    printedH = printedH,
                    config = config,
                    serial = startSerial + counter
                )
                counter++
                x += stepX
            }
        }
        return counter to extraTotalSubY
    }

    /**
     * Fills printable sheet(s) across multiple active eye designs/pairs: uses clean corridor-separated bands
     * when a few distinct designs comfortably share page 1, or spills cleanly across grid/honeycomb pages
     * when importing dozens/hundreds of pairs so every asset is placed.
     */
    private fun layoutAutoFillMulti(
        assets: List<EyeAsset>,
        config: LayoutConfig,
        scale: Float,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        paperW: Float,
        paperH: Float,
        labelExtraH: Float,
        usableW: Float,
        usableH: Float
    ): LayoutPlan {
        val isPair = config.unitMode == LayoutUnitMode.PAIR
        val specs = assets.map { asset ->
            val pw = (asset.targetWidthMm * scale).coerceAtLeast(2f)
            val ph = (asset.targetHeightMm * scale).coerceAtLeast(2f)
            val uw = if (isPair) pw * 2f + config.pairInnerGapMm else pw
            Triple(asset, pw, ph) to uw
        }

        val firstW = specs[0].first.second
        val firstH = specs[0].first.third
        val uniformSize = specs.all {
            kotlin.math.abs(it.first.second - firstW) < 0.05f &&
                kotlin.math.abs(it.first.third - firstH) < 0.05f
        }

        val groupsByKey = LinkedHashMap<String, MutableList<Pair<Triple<EyeAsset, Float, Float>, Float>>>()
        for (spec in specs) {
            groupsByKey.getOrPut(designGroupKey(spec.first.first)) { mutableListOf() }.add(spec)
        }
        val groupEntries = groupsByKey.values.toList()
        val gCount = groupEntries.size
        val designCorridorGapY = maxOf(8.0f, config.verticalGapMm * 3.0f)
        val minBandsTotalH = groupEntries.sumOf { grp ->
            (grp.maxOf { it.first.third } + labelExtraH).toDouble()
        }.toFloat() + (gCount - 1).coerceAtLeast(0) * designCorridorGapY
        val canFitCorridorBandsOnSinglePage = gCount in 2..6 && minBandsTotalH <= usableH + 0.01f

        val singlePageSlots = estimateSinglePageUniformSlots(
            printedW = firstW,
            printedH = firstH,
            config = config,
            minX = minX,
            usableW = usableW,
            usableH = usableH,
            labelExtraH = labelExtraH
        )

        if (uniformSize && (canFitCorridorBandsOnSinglePage || (gCount == 1 && specs.size <= singlePageSlots))) {
            val items = layoutUniformSheet(
                assets = assets,
                printedW = firstW,
                printedH = firstH,
                config = config,
                minX = minX,
                minY = minY,
                usableW = usableW,
                usableH = usableH,
                labelExtraH = labelExtraH
            )
            val page = LayoutPage(0, paperW, paperH, items)
            return LayoutPlan(
                pages = listOf(page),
                statistics = computeStats(listOf(page), usableW, usableH, overflowCount = 0)
            )
        }

        if (!uniformSize && canFitCorridorBandsOnSinglePage) {
            val mixedItems = mutableListOf<PlacedEyeItem>()
            val extraSlackPerGroup = ((usableH - minBandsTotalH).coerceAtLeast(0f)) / gCount.toFloat()
            var cursorY = minY
            var serial = 1

            for ((gIdx, groupSpecs) in groupEntries.withIndex()) {
                val minGroupH = groupSpecs.maxOf { it.first.third } + labelExtraH
                val bandBudgetH = minGroupH + extraSlackPerGroup
                val availBandH = if (gIdx == gCount - 1) {
                    minY + usableH - cursorY
                } else {
                    minOf(bandBudgetH, minY + usableH - cursorY)
                }
                if (availBandH <= 0.5f) break

                val gw = groupSpecs[0].first.second
                val gh = groupSpecs[0].first.third
                val sameWithinGroup = groupSpecs.all {
                    kotlin.math.abs(it.first.second - gw) < 0.05f &&
                        kotlin.math.abs(it.first.third - gh) < 0.05f
                }

                if (sameWithinGroup) {
                    val geom = computeGridGeometry(gw, gh, config, minX, usableW, labelExtraH)
                    if (geom.unitW <= usableW + 0.01f && geom.rowSpanH <= availBandH + 0.01f) {
                        val bandRows = 1 + ((availBandH - geom.rowSpanH + 0.01f) / geom.rowStepY).toInt().coerceAtLeast(0)
                        val res = fillDesignBandRows(
                            target = mixedItems,
                            groupAssets = groupSpecs.map { it.first.first },
                            rows = bandRows,
                            startY = cursorY,
                            cols = geom.cols,
                            oddCols = geom.oddCols,
                            evenSpanW = geom.evenSpanW,
                            evenStartX = geom.evenStartX,
                            oddStartX = geom.oddStartX,
                            minX = minX,
                            usableW = usableW,
                            stepX = geom.stepX,
                            rowStepY = geom.rowStepY,
                            rowSpanH = geom.rowSpanH,
                            printedW = gw,
                            printedH = gh,
                            isHoneycomb = geom.isHoneycomb,
                            config = config,
                            startSerial = serial
                        )
                        serial += res.first
                        cursorY += (bandRows - 1) * geom.rowStepY + geom.rowSpanH + res.second + designCorridorGapY
                    }
                } else {
                    val blockMaxY = minOf(maxY, cursorY + availBandH)
                    var rowY = cursorY
                    var rowX = minX
                    var rowMaxH = 0f
                    var counter = 0
                    val isInterleavedGroup = config.multiColorOrderMode == MultiColorOrderMode.INTERLEAVED
                    val seqList = if (isInterleavedGroup) {
                        generateSequence(0) { it + 1 }.take(400).map { groupSpecs[it % groupSpecs.size] }.toList()
                    } else {
                        groupSpecs
                    }
                    for ((triple, unitW) in seqList) {
                        val (asset, pw, ph) = triple
                        if (unitW > usableW + 0.01f || ph + labelExtraH > availBandH + 0.01f) continue
                        if (rowX + unitW > maxX + 0.01f) {
                            rowY += rowMaxH + config.verticalGapMm + labelExtraH
                            rowMaxH = 0f
                            rowX = minX
                        }
                        if (rowY + ph + labelExtraH > blockMaxY + 0.01f) break
                        addUnitItems(mixedItems, asset, 0, rowX, rowY, pw, ph, config, serial++)
                        rowX += unitW + config.horizontalGapMm
                        rowMaxH = max(rowMaxH, ph)
                        counter++
                    }
                    if (counter > 0) {
                        cursorY = rowY + rowMaxH + labelExtraH + designCorridorGapY
                    }
                }
            }
            val page = LayoutPage(0, paperW, paperH, mixedItems)
            return LayoutPlan(
                pages = listOf(page),
                statistics = computeStats(listOf(page), usableW, usableH, overflowCount = 0)
            )
        }

        return layoutMultiAssetGridPages(
            specs = specs,
            config = config,
            minX = minX,
            minY = minY,
            maxX = maxX,
            maxY = maxY,
            paperW = paperW,
            paperH = paperH,
            labelExtraH = labelExtraH,
            usableW = usableW,
            usableH = usableH
        )
    }

    private fun layoutMultiAssetGridPages(
        specs: List<Pair<Triple<EyeAsset, Float, Float>, Float>>,
        config: LayoutConfig,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        paperW: Float,
        paperH: Float,
        labelExtraH: Float,
        usableW: Float,
        usableH: Float
    ): LayoutPlan {
        val validSpecs = specs.filter { (t, uw) ->
            uw <= usableW + 0.01f && t.third + labelExtraH <= usableH + 0.01f
        }
        var overflowCount = specs.size - validSpecs.size
        if (validSpecs.isEmpty()) {
            val emptyPage = LayoutPage(0, paperW, paperH, emptyList())
            return LayoutPlan(
                pages = listOf(emptyPage),
                statistics = computeStats(listOf(emptyPage), usableW, usableH, overflowCount = specs.size)
            )
        }

        val minW = validSpecs.minOf { it.first.second }
        val maxW = validSpecs.maxOf { it.first.second }
        val minH = validSpecs.minOf { it.first.third }
        val maxH = validSpecs.maxOf { it.first.third }

        if (maxW <= minW * 1.35f && maxH <= minH * 1.35f) {
            val geom = computeGridGeometry(maxW, maxH, config, minX, usableW, labelExtraH)
            val rowsPerPage = (1 + ((usableH - geom.rowSpanH + 0.01f) / geom.rowStepY).toInt().coerceAtLeast(0))
                .coerceAtLeast(1)
            val usedTotalH = (rowsPerPage - 1) * geom.rowStepY + geom.rowSpanH
            val startY = minY + ((usableH - usedTotalH) * 0.5f).coerceAtLeast(0f)

            val pageSlots = ArrayList<Pair<Float, Float>>()
            for (rowIndex in 0 until rowsPerPage) {
                val y = startY + rowIndex * geom.rowStepY
                val isOddStaggered = geom.isHoneycomb && rowIndex % 2 == 1
                val rowCols = if (isOddStaggered) geom.oddCols else geom.cols
                var x = if (isOddStaggered) geom.oddStartX else geom.evenStartX
                for (c in 0 until rowCols) {
                    pageSlots.add(x to y)
                    x += geom.stepX
                }
            }
            val slotsPerPage = pageSlots.size.coerceAtLeast(1)
            val n = validSpecs.size
            val expandedSpecs = if (n <= slotsPerPage) {
                if (config.multiColorOrderMode == MultiColorOrderMode.INTERLEAVED) {
                    List(slotsPerPage) { idx -> validSpecs[idx % n] }
                } else {
                    List(slotsPerPage) { idx -> validSpecs[((idx * n) / slotsPerPage).coerceIn(0, n - 1)] }
                }
            } else {
                validSpecs
            }

            val itemsToPlace = if (!config.autoMultiPage && expandedSpecs.size > slotsPerPage) {
                overflowCount += (expandedSpecs.size - slotsPerPage)
                expandedSpecs.take(slotsPerPage)
            } else {
                expandedSpecs
            }

            val pages = ArrayList<LayoutPage>()
            var serial = 1
            var offset = 0
            var pageIdx = 0
            while (offset < itemsToPlace.size) {
                val end = minOf(offset + slotsPerPage, itemsToPlace.size)
                val pageItems = ArrayList<PlacedEyeItem>(end - offset)
                for (slotIdx in 0 until (end - offset)) {
                    val (slotX, slotY) = pageSlots[slotIdx]
                    val (triple, uw) = itemsToPlace[offset + slotIdx]
                    val (asset, pw, ph) = triple
                    val itemX = slotX + (geom.unitW - uw) * 0.5f
                    val itemY = slotY + (maxH - ph) * 0.5f
                    addUnitItems(pageItems, asset, pageIdx, itemX, itemY, pw, ph, config, serial++)
                }
                pages.add(LayoutPage(pageIdx, paperW, paperH, pageItems))
                pageIdx++
                offset = end
            }
            return LayoutPlan(
                pages = pages,
                statistics = computeStats(pages, usableW, usableH, overflowCount)
            )
        }

        // Heterogeneous sizes across assets: pack shelf-by-shelf across pages
        val pagesItems = mutableListOf<MutableList<PlacedEyeItem>>(mutableListOf())
        var pageIndex = 0
        var cursorY = minY
        var cursorX = minX
        var rowMaxH = 0f
        var serial = 1

        for ((idx, entry) in validSpecs.withIndex()) {
            val (triple, unitW) = entry
            val (asset, pw, ph) = triple
            if (cursorX > minX && cursorX + unitW > maxX + 0.01f) {
                cursorY += rowMaxH + config.verticalGapMm + labelExtraH
                rowMaxH = 0f
                cursorX = minX
            }
            if (cursorY + ph + labelExtraH > maxY + 0.01f) {
                if (!config.autoMultiPage) {
                    overflowCount += (validSpecs.size - idx)
                    break
                }
                pageIndex++
                pagesItems.add(mutableListOf())
                cursorY = minY
                cursorX = minX
                rowMaxH = 0f
            }
            addUnitItems(pagesItems[pageIndex], asset, pageIndex, cursorX, cursorY, pw, ph, config, serial++)
            cursorX += unitW + config.horizontalGapMm
            rowMaxH = max(rowMaxH, ph)
        }

        val pages = pagesItems.mapIndexed { idx, list ->
            LayoutPage(idx, paperW, paperH, list)
        }
        return LayoutPlan(
            pages = pages,
            statistics = computeStats(pages, usableW, usableH, overflowCount)
        )
    }

    private fun layoutMixedBatch(
        assets: List<EyeAsset>,
        config: LayoutConfig,
        scale: Float,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        paperW: Float,
        paperH: Float,
        labelExtraH: Float,
        usableW: Float,
        usableH: Float
    ): LayoutPlan {
        val isPair = config.unitMode == LayoutUnitMode.PAIR
        val queue = mutableListOf<UnitSpec>()
        for (asset in assets) {
            val count = asset.desiredCount.coerceAtLeast(0)
            if (count == 0) continue
            val pw = (asset.targetWidthMm * scale).coerceAtLeast(2f)
            val ph = (asset.targetHeightMm * scale).coerceAtLeast(2f)
            val uw = if (isPair) pw * 2f + config.pairInnerGapMm else pw
            for (i in 1..count) {
                queue += UnitSpec(
                    asset = asset,
                    printedW = pw,
                    printedH = ph,
                    unitW = uw,
                    unitH = ph,
                    serialLabel = "${asset.code.ifBlank { asset.name }} #$i"
                )
            }
        }

        if (queue.isEmpty()) {
            val emptyPage = LayoutPage(0, paperW, paperH, emptyList())
            return LayoutPlan(listOf(emptyPage), LayoutStatistics())
        }

        // Sort largest height first while preserving original order for equal heights (shelf-packing efficiency)
        val sortedQueue = queue.sortedByDescending { it.unitH }

        val pagesItems = mutableListOf<MutableList<PlacedEyeItem>>(mutableListOf())
        var pageIndex = 0
        var rowIndex = 0
        var cursorY = minY
        var rowMaxH = 0f
        var rowStaggerOffset = 0f
        var cursorX = minX
        var overflowCount = 0
        var lastUnitInRow: UnitSpec? = null

        for ((idx, unit) in sortedQueue.withIndex()) {
            // Skip items physically larger than usable paper width/height
            if (unit.unitW > usableW + 0.01f || unit.unitH + labelExtraH > usableH + 0.01f) {
                overflowCount++
                continue
            }

            if (cursorX + unit.unitW > maxX + 0.01f) {
                // Advance to next row
                val prev = lastUnitInRow
                val rowAdvance = if (prev != null && prev.printedW == unit.printedW && prev.printedH == unit.printedH) {
                    computeRowStepY(prev.printedW, prev.printedH, prev.unitW, (prev.unitW + config.horizontalGapMm) * 0.5f, isPair, config, labelExtraH)
                } else {
                    rowMaxH + config.verticalGapMm + labelExtraH
                }
                cursorY += rowAdvance
                rowIndex++
                rowMaxH = 0f
                lastUnitInRow = null

                // Check vertical fit on current page
                if (cursorY + unit.unitH + labelExtraH > maxY + 0.01f) {
                    if (!config.autoMultiPage) {
                        overflowCount += (sortedQueue.size - idx)
                        break
                    }
                    pageIndex++
                    pagesItems.add(mutableListOf())
                    cursorY = minY
                    rowIndex = 0
                }

                rowStaggerOffset = if (config.arrangementMode == ArrangementMode.HONEYCOMB && rowIndex % 2 == 1) {
                    (unit.unitW + config.horizontalGapMm) * 0.5f
                } else {
                    0f
                }
                cursorX = minX + rowStaggerOffset
                // If staggered row leaves no room for even 1 unit, fall back to aligned left edge for this row
                if (cursorX + unit.unitW > maxX + 0.01f) {
                    cursorX = minX
                }
            }

            // Check first item vertical fit
            if (cursorY + unit.unitH + labelExtraH > maxY + 0.01f) {
                if (!config.autoMultiPage) {
                    overflowCount += (sortedQueue.size - idx)
                    break
                }
                pageIndex++
                pagesItems.add(mutableListOf())
                cursorY = minY
                cursorX = minX
                rowIndex = 0
                rowMaxH = 0f
            }

            addUnitItems(
                target = pagesItems[pageIndex],
                asset = unit.asset,
                pageIndex = pageIndex,
                x = cursorX,
                y = cursorY,
                printedW = unit.printedW,
                printedH = unit.printedH,
                config = config,
                serial = idx + 1,
                overrideLabel = "${"%.0f".format(unit.asset.targetWidthMm)}mm ${unit.asset.code}"
            )

            cursorX += unit.unitW + config.horizontalGapMm
            rowMaxH = max(rowMaxH, unit.unitH)
            lastUnitInRow = unit
        }

        val pages = pagesItems.mapIndexed { idx, list ->
            LayoutPage(idx, paperW, paperH, list)
        }
        return LayoutPlan(
            pages = pages,
            statistics = computeStats(pages, usableW, usableH, overflowCount)
        )
    }

    private fun computeRowStepY(
        printedW: Float,
        printedH: Float,
        unitW: Float,
        staggerX: Float,
        isPair: Boolean,
        config: LayoutConfig,
        labelExtraH: Float
    ): Float {
        if (config.arrangementMode != ArrangementMode.HONEYCOMB) {
            return printedH + config.verticalGapMm + labelExtraH
        }
        if (!isPair && kotlin.math.abs(printedW - printedH) < 0.2f) {
            val d = max(printedW, printedH)
            val minGap = min(config.horizontalGapMm, config.verticalGapMm)
            val minCenterDist = d + minGap
            val halfStepX = (unitW + config.horizontalGapMm) * 0.5f
            val dyHex = sqrt(max(0f, minCenterDist * minCenterDist - halfStepX * halfStepX))
            return max(printedH * 0.72f + minGap, dyHex) + labelExtraH
        }
        // Check safe diagonal circle clearance for staggered pair rows
        val period = unitW + config.horizontalGapMm
        val p = printedW + config.pairInnerGapMm
        fun distMod(a: Float, b: Float): Float {
            val raw = kotlin.math.abs(a - b) % period
            return min(raw, period - raw)
        }
        val dxMin = min(
            min(distMod(staggerX, 0f), distMod(staggerX, p)),
            min(distMod(staggerX + p, 0f), distMod(staggerX + p, p))
        )
        val minGap = min(config.horizontalGapMm, config.verticalGapMm)
        val reqDist = max(printedW, printedH) + minGap
        val dySafe = if (dxMin < reqDist) sqrt(reqDist * reqDist - dxMin * dxMin) else 0f
        return max(dySafe, printedH * 0.85f + minGap) + labelExtraH
    }

    private fun addUnitItems(
        target: MutableList<PlacedEyeItem>,
        asset: EyeAsset,
        pageIndex: Int,
        x: Float,
        y: Float,
        printedW: Float,
        printedH: Float,
        config: LayoutConfig,
        serial: Int,
        overrideLabel: String? = null
    ) {
        val dShown = if (kotlin.math.abs(asset.nominalDiameterMm - kotlin.math.round(asset.nominalDiameterMm)) < 0.05f) {
            "${kotlin.math.round(asset.nominalDiameterMm).toInt()}mm"
        } else {
            "${"%.1f".format(asset.nominalDiameterMm)}mm"
        }
        val label = overrideLabel ?: "$dShown ${asset.code}"
        if (config.unitMode == LayoutUnitMode.SINGLE) {
            target += PlacedEyeItem(
                instanceId = "p${pageIndex}_${asset.id}_$serial",
                assetId = asset.id,
                pairGroupId = null,
                isRightEyeInPair = false,
                pageIndex = pageIndex,
                centerXMm = x + printedW * 0.5f,
                centerYMm = y + printedH * 0.5f,
                printedWidthMm = printedW,
                printedHeightMm = printedH,
                targetWidthMm = asset.targetWidthMm,
                targetHeightMm = asset.targetHeightMm,
                rotationDeg = asset.rotationDeg,
                mirrorHorizontal = asset.mirrorHorizontal,
                irisRatio = asset.irisRatio,
                label = label
            )
        } else {
            val pairId = "pair_${pageIndex}_${asset.id}_$serial"
            target += PlacedEyeItem(
                instanceId = "${pairId}_L",
                assetId = asset.id,
                pairGroupId = pairId,
                isRightEyeInPair = false,
                pageIndex = pageIndex,
                centerXMm = x + printedW * 0.5f,
                centerYMm = y + printedH * 0.5f,
                printedWidthMm = printedW,
                printedHeightMm = printedH,
                targetWidthMm = asset.targetWidthMm,
                targetHeightMm = asset.targetHeightMm,
                rotationDeg = asset.rotationDeg,
                mirrorHorizontal = asset.mirrorHorizontal,
                irisRatio = asset.irisRatio,
                label = label
            )
            target += PlacedEyeItem(
                instanceId = "${pairId}_R",
                assetId = asset.id,
                pairGroupId = pairId,
                isRightEyeInPair = true,
                pageIndex = pageIndex,
                centerXMm = x + printedW + config.pairInnerGapMm + printedW * 0.5f,
                centerYMm = y + printedH * 0.5f,
                printedWidthMm = printedW,
                printedHeightMm = printedH,
                targetWidthMm = asset.targetWidthMm,
                targetHeightMm = asset.targetHeightMm,
                rotationDeg = asset.rotationDeg,
                mirrorHorizontal = if (asset.isPairedAsset) asset.mirrorHorizontal else (asset.mirrorHorizontal xor config.pairRightEyeMirror),
                irisRatio = asset.irisRatio,
                label = ""
            )
        }
    }

    override fun nudgeItem(
        plan: LayoutPlan,
        instanceId: String,
        deltaXMm: Float,
        deltaYMm: Float
    ): LayoutPlan {
        val newPages = plan.pages.map { page ->
            page.copy(
                items = page.items.map { item ->
                    if (item.instanceId == instanceId) {
                        item.copy(
                            manualOffsetXMm = item.manualOffsetXMm + deltaXMm,
                            manualOffsetYMm = item.manualOffsetYMm + deltaYMm
                        )
                    } else {
                        item
                    }
                }
            )
        }
        return plan.copy(pages = newPages)
    }

    override fun deleteItem(plan: LayoutPlan, instanceId: String): LayoutPlan {
        val newPages = plan.pages.map { page ->
            page.copy(
                items = page.items.map { item ->
                    if (item.instanceId == instanceId) item.copy(deleted = true) else item
                }
            )
        }
        val first = newPages.firstOrNull()
        val usableArea = if (first != null) (first.widthMm * first.heightMm) else 1f
        return plan.copy(
            pages = newPages,
            statistics = computeStatsFromArea(newPages, usableArea, plan.statistics.overflowCount)
        )
    }

    override fun replaceItemAsset(
        plan: LayoutPlan,
        instanceId: String,
        newAsset: EyeAsset,
        config: LayoutConfig
    ): LayoutPlan {
        val scale = config.opticalCompensation.effectiveScale()
        val newPages = plan.pages.map { page ->
            page.copy(
                items = page.items.map { item ->
                    if (item.instanceId == instanceId) {
                        item.copy(
                            assetId = newAsset.id,
                            printedWidthMm = newAsset.targetWidthMm * scale,
                            printedHeightMm = newAsset.targetHeightMm * scale,
                            targetWidthMm = newAsset.targetWidthMm,
                            targetHeightMm = newAsset.targetHeightMm,
                            rotationDeg = newAsset.rotationDeg,
                            mirrorHorizontal = if (item.isRightEyeInPair) {
                                newAsset.mirrorHorizontal xor config.pairRightEyeMirror
                            } else {
                                newAsset.mirrorHorizontal
                            },
                            irisRatio = newAsset.irisRatio,
                            label = if (item.label.isNotBlank()) "${"%.0f".format(newAsset.targetWidthMm)}mm ${newAsset.code}" else ""
                        )
                    } else {
                        item
                    }
                }
            )
        }
        return plan.copy(pages = newPages)
    }

    private fun computeStats(
        pages: List<LayoutPage>,
        usableW: Float,
        usableH: Float,
        overflowCount: Int
    ): LayoutStatistics = computeStatsFromArea(pages, (usableW * usableH).coerceAtLeast(1f), overflowCount)

    private fun computeStatsFromArea(
        pages: List<LayoutPage>,
        singlePageUsableArea: Float,
        overflowCount: Int
    ): LayoutStatistics {
        val activeItems = pages.flatMap { it.items }.filter { !it.deleted }
        val totalItems = activeItems.size
        val pairCount = activeItems.mapNotNull { it.pairGroupId }.distinct().size
        val eyeAreaSum = activeItems.sumOf {
            PI * (it.printedWidthMm * 0.5) * (it.printedHeightMm * 0.5)
        }.toFloat()
        val totalArea = singlePageUsableArea * pages.size.coerceAtLeast(1)
        val utilPct = ((eyeAreaSum / totalArea) * 100f).coerceIn(0f, 100f)
        return LayoutStatistics(
            totalActiveItems = totalItems,
            totalPairs = pairCount,
            pageCount = pages.size.coerceAtLeast(1),
            areaUtilizationPercent = utilPct,
            overflowCount = overflowCount
        )
    }
}
