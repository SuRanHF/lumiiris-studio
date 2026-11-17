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
        // Avoid double-subtracting margins.bottom and calibrationReserve so bottom rows pack right above the bar
        val effectiveBottomMargin = max(
            config.margins.bottom.coerceAtLeast(0f),
            if (config.guides.colorCalibrationBarEnabled) 8.5f else 0f
        )

        val minX = config.margins.left.coerceAtLeast(0f)
        val minY = config.margins.top.coerceAtLeast(0f)
        val maxX = (paperW - config.margins.right).coerceAtLeast(minX + 5f)
        val maxY = (paperH - effectiveBottomMargin).coerceAtLeast(minY + 5f)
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

    /**
     * Shared centered, full-sheet Grid & Honeycomb packing routine used by both single-design
     * fill and uniform-size multi-colorway/multi-pair cycling so pages pack symmetrically edge-to-edge.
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
        val isPair = config.unitMode == LayoutUnitMode.PAIR
        val unitW = if (isPair) printedW * 2f + config.pairInnerGapMm else printedW
        val stepX = unitW + config.horizontalGapMm
        val items = mutableListOf<PlacedEyeItem>()

        if (unitW > usableW + 0.01f || printedH + labelExtraH > usableH + 0.01f) {
            return items
        }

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

        val n = assets.size
        val isInterleaved = n > 1 && config.multiColorOrderMode == MultiColorOrderMode.INTERLEAVED
        // Partition multiple designs into clearly separated visual blocks (GROUPED_BLOCKS),
        // or cycle sequentially per slot across rows (INTERLEAVED: 红蓝绿 / 黑白紫 / 红蓝绿).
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
        if (rowToAsset != null && extraBlockGapY > 0f) {
            for (r in 1 until rows) {
                if (rowToAsset[r] != rowToAsset[r - 1]) blockTransitionsY++
            }
        }
        val usedTotalH = (rows - 1) * rowStepY + rowSpanH + blockTransitionsY * extraBlockGapY
        val startY = minY + ((usableH - usedTotalH) * 0.5f).coerceAtLeast(0f)
        val totalSlots = rows * cols

        var counter = 0
        var accumulatedExtraY = 0f
        for (rowIndex in 0 until rows) {
            if (rowIndex > 0 && rowToAsset != null && extraBlockGapY > 0f &&
                rowToAsset[rowIndex] != rowToAsset[rowIndex - 1]
            ) {
                accumulatedExtraY += extraBlockGapY
            }
            val y = startY + rowIndex * rowStepY + accumulatedExtraY
            val isOddStaggered = isHoneycomb && rowIndex % 2 == 1
            val rowCols = if (isOddStaggered) oddCols else cols
            var x = if (isOddStaggered) adjOddStartX else adjEvenStartX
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
                val asset = assets[assetIdx]
                addUnitItems(
                    target = items,
                    asset = asset,
                    pageIndex = 0,
                    x = x,
                    y = y,
                    printedW = printedW,
                    printedH = printedH,
                    config = config,
                    serial = counter + 1
                )
                counter++
                x += stepX
            }
        }
        return items
    }

    /**
     * Fills an entire printable page cycling round-robin across multiple active eye designs/pairs.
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

        val items = if (uniformSize) {
            layoutUniformSheet(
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
        } else if (config.multiColorOrderMode == MultiColorOrderMode.INTERLEAVED) {
            val mixedItems = mutableListOf<PlacedEyeItem>()
            var cursorX = minX
            var cursorY = minY
            var rowMaxH = 0f
            var rowIndex = 0
            var counter = 0
            while (counter < 600) {
                val (triple, unitW) = specs[counter % specs.size]
                val (asset, pw, ph) = triple
                if (unitW > usableW + 0.01f || ph + labelExtraH > usableH + 0.01f) {
                    counter++
                    if (counter >= assets.size && mixedItems.isEmpty()) break
                    continue
                }
                if (cursorX + unitW > maxX + 0.01f) {
                    cursorY += rowMaxH + config.verticalGapMm + labelExtraH
                    rowIndex++
                    rowMaxH = 0f
                    val stagger = if (config.arrangementMode == ArrangementMode.HONEYCOMB && rowIndex % 2 == 1) {
                        (unitW + config.horizontalGapMm) * 0.5f
                    } else 0f
                    cursorX = if (minX + stagger + unitW <= maxX + 0.01f) minX + stagger else minX
                }
                if (cursorY + ph + labelExtraH > maxY + 0.01f) break
                addUnitItems(mixedItems, asset, 0, cursorX, cursorY, pw, ph, config, counter + 1)
                cursorX += unitW + config.horizontalGapMm
                rowMaxH = max(rowMaxH, ph)
                counter++
            }
            mixedItems
        } else {
            // Mixed sizes still partition into separated horizontal asset blocks with a wide cutting corridor
            val mixedItems = mutableListOf<PlacedEyeItem>()
            val extraBlockGapY = maxOf(6.5f, config.verticalGapMm * 2.6f)
            val blockBudgetH = ((usableH - extraBlockGapY * (specs.size - 1)).coerceAtLeast(10f)) / specs.size.toFloat()
            var cursorY = minY
            var counter = 0
            for ((idx, pair) in specs.withIndex()) {
                val (triple, unitW) = pair
                val (asset, pw, ph) = triple
                if (unitW > usableW + 0.01f || ph + labelExtraH > usableH + 0.01f) continue
                val blockMaxY = if (idx == specs.lastIndex) maxY else minOf(maxY, cursorY + blockBudgetH)
                val stepX = unitW + config.horizontalGapMm
                val cols = (((usableW + config.horizontalGapMm + 0.01f) / stepX).toInt()).coerceAtLeast(1)
                val spanW = (cols - 1) * stepX + unitW
                val startX = minX + ((usableW - spanW) * 0.5f).coerceAtLeast(0f)
                val rowStepY = computeRowStepY(pw, ph, unitW, stepX * 0.5f, isPair, config, labelExtraH)
                var rowY = cursorY
                var placedInBlock = 0
                while (rowY + ph + labelExtraH <= blockMaxY + 0.01f && counter < 600) {
                    var x = startX
                    for (c in 0 until cols) {
                        addUnitItems(mixedItems, asset, 0, x, rowY, pw, ph, config, counter + 1)
                        counter++
                        placedInBlock++
                        x += stepX
                    }
                    rowY += rowStepY
                }
                if (placedInBlock > 0) {
                    cursorY = rowY - rowStepY + ph + labelExtraH + extraBlockGapY
                }
            }
            mixedItems
        }

        val page = LayoutPage(0, paperW, paperH, items)
        return LayoutPlan(
            pages = listOf(page),
            statistics = computeStats(listOf(page), usableW, usableH, overflowCount = 0)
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
        val label = overrideLabel ?: "${"%.0f".format(asset.targetWidthMm)}mm ${asset.code}"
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
