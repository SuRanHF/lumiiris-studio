package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.ArrangementMode
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.GroupSplitDirection
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPage
import com.bjd.iriscraft.core.model.LayoutPlan
import com.bjd.iriscraft.core.model.LayoutStatistics
import com.bjd.iriscraft.core.model.LayoutUnitMode
import com.bjd.iriscraft.core.model.MarginAlignmentMode
import com.bjd.iriscraft.core.model.MultiColorOrderMode
import com.bjd.iriscraft.core.model.PageZoneLabelItem
import com.bjd.iriscraft.core.model.PlacedEyeItem
import com.bjd.iriscraft.core.model.ZoneLabelPlacement
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/**
 * Deterministic 2D millimeter layout engine supporting:
 * - Grid & Honeycomb staggered packing
 * - Single & Left/Right Pair grouping
 * - Concentric eye base outer footprint & inner stem sizing (PC v1.2.6 parity)
 * - Margin alignment (DISTRIBUTE_TO_MARGINS / ANCHOR_TOP_LEFT / CENTER_COMPACT) & safe spacing guard
 * - Weighted proportional slot & row allocation (Hamilton largest-remainder + balanced interleaving)
 * - Single-asset sheet fill & Mixed-size multi-asset batch packing
 * - Optical glass/resin magnification compensation
 * - Auto multi-page spillover or overflow reporting
 * - Post-layout manual nudge / delete / replace
 */
class DefaultPrintLayoutEngine : PrintLayoutEngine {

    private data class PrintedFootprint(
        val outerW: Float,
        val outerH: Float,
        val stemW: Float,
        val stemH: Float,
        val baseD: Float
    )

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

    private fun computePrintedFootprint(
        asset: EyeAsset,
        config: LayoutConfig,
        scale: Float
    ): PrintedFootprint {
        val stemW = (asset.targetWidthMm * scale).coerceAtLeast(2f)
        val stemH = (asset.targetHeightMm * scale).coerceAtLeast(2f)
        if (!asset.isEyeBaseActive(config.eyeBase)) {
            return PrintedFootprint(stemW, stemH, stemW, stemH, 0f)
        }
        val baseD = (asset.effectiveEyeBaseDiameterMm(config.eyeBase) * scale).coerceAtLeast(2f)
        return PrintedFootprint(
            outerW = max(stemW, baseD),
            outerH = max(stemH, baseD),
            stemW = stemW,
            stemH = stemH,
            baseD = baseD
        )
    }

    internal companion object {
        /**
         * Hamilton largest-remainder proportional slot allocation with a guaranteed floor of 1
         * per enabled item whenever [totalSlots] >= [weights].size.
         */
        internal fun allocateWeightedCounts(totalSlots: Int, weights: List<Float>): IntArray {
            val n = weights.size
            if (n == 0 || totalSlots <= 0) return IntArray(n)
            val safeW = DoubleArray(n) { weights[it].coerceIn(0.2f, 5.0f).toDouble() }
            if (totalSlots <= n) {
                val out = IntArray(n)
                val order = (0 until n).sortedWith(compareByDescending<Int> { safeW[it] }.thenBy { it })
                for (k in 0 until totalSlots) {
                    out[order[k]] = 1
                }
                return out
            }

            val sumW = safeW.sum().coerceAtLeast(1e-6)
            val exact = DoubleArray(n) { totalSlots * safeW[it] / sumW }
            val counts = IntArray(n) { max(1, floor(exact[it]).toInt()) }
            var assigned = counts.sum()

            while (assigned > totalSlots) {
                var dropIdx = -1
                var minLoss = Double.POSITIVE_INFINITY
                for (i in 0 until n) {
                    if (counts[i] <= 1) continue
                    val loss = exact[i] - (counts[i] - 1)
                    if (loss < minLoss - 1e-9) {
                        minLoss = loss
                        dropIdx = i
                    }
                }
                if (dropIdx < 0) break
                counts[dropIdx]--
                assigned--
            }

            while (assigned < totalSlots) {
                var bestIdx = 0
                var bestRem = Double.NEGATIVE_INFINITY
                for (i in 0 until n) {
                    val rem = exact[i] - counts[i]
                    if (rem > bestRem + 1e-9 ||
                        (abs(rem - bestRem) <= 1e-9 && safeW[i] > safeW[bestIdx] + 1e-9)
                    ) {
                        bestRem = rem
                        bestIdx = i
                    }
                }
                counts[bestIdx]++
                assigned++
            }
            return counts
        }

        /**
         * Generates a smoothly interleaved sequence of asset indices matching exact [counts].
         * When all counts are equal, reproduces standard round-robin `0, 1, ..., n-1, 0, ...`.
         */
        internal fun buildWeightedInterleavedOrder(counts: IntArray): IntArray {
            val n = counts.size
            val total = counts.sum()
            if (n == 0 || total <= 0) return IntArray(0)
            val out = IntArray(total)
            val placed = IntArray(n)
            val deficit = DoubleArray(n)
            val totalD = total.toDouble()
            for (step in 0 until total) {
                var best = -1
                var bestScore = Double.NEGATIVE_INFINITY
                for (i in 0 until n) {
                    if (placed[i] >= counts[i]) continue
                    deficit[i] += counts[i].toDouble()
                    if (deficit[i] > bestScore + 1e-9) {
                        bestScore = deficit[i]
                        best = i
                    }
                }
                if (best < 0) break
                out[step] = best
                placed[best]++
                deficit[best] -= totalD
            }
            return out
        }

        internal fun buildContiguousBlockOrder(counts: IntArray): IntArray {
            val total = counts.sum()
            if (total <= 0) return IntArray(0)
            val out = IntArray(total)
            var idx = 0
            for (assetIdx in counts.indices) {
                repeat(counts[assetIdx]) {
                    if (idx < total) out[idx++] = assetIdx
                }
            }
            return out
        }
    }

    private fun computeGridGeometry(
        printedW: Float,
        printedH: Float,
        config: LayoutConfig,
        minX: Float,
        usableW: Float,
        labelExtraH: Float,
        allowDistributeX: Boolean = true
    ): GridGeometry {
        val effHGap = config.effectiveGapMm(config.horizontalGapMm)
        val effPairGap = config.effectiveGapMm(config.pairInnerGapMm)
        val isPair = config.unitMode == LayoutUnitMode.PAIR
        val unitW = if (isPair) printedW * 2f + effPairGap else printedW
        val baseStepX = unitW + effHGap
        val cols = (((usableW + effHGap + 0.01f) / baseStepX).toInt()).coerceAtLeast(1)
        val baseEvenSpanW = (cols - 1) * baseStepX + unitW

        val isHoneycomb = config.arrangementMode == ArrangementMode.HONEYCOMB
        val distributeX = allowDistributeX && !isHoneycomb &&
            config.marginAlignment == MarginAlignmentMode.DISTRIBUTE_TO_MARGINS &&
            cols >= 2 && (usableW - baseEvenSpanW) > 0.05f
        val stepX = if (distributeX) {
            (usableW - unitW) / (cols - 1).toFloat()
        } else baseStepX
        val evenSpanW = (cols - 1) * stepX + unitW

        val stagger = if (isHoneycomb) stepX * 0.5f else 0f
        val oddFitsAllCols = isHoneycomb && (evenSpanW + stagger <= usableW + 0.01f)
        val oddCols = when {
            !isHoneycomb -> cols
            oddFitsAllCols -> cols
            else -> (cols - 1).coerceAtLeast(1)
        }

        val evenStartX: Float
        val oddStartX: Float
        if (config.marginAlignment == MarginAlignmentMode.ANCHOR_TOP_LEFT) {
            evenStartX = minX
            oddStartX = if (isHoneycomb && (oddFitsAllCols || oddCols < cols)) minX + stagger else minX
        } else if (!isHoneycomb) {
            evenStartX = minX + ((usableW - evenSpanW) * 0.5f).coerceAtLeast(0f)
            oddStartX = evenStartX
        } else if (oddFitsAllCols) {
            val envelopeW = evenSpanW + stagger
            evenStartX = minX + ((usableW - envelopeW) * 0.5f).coerceAtLeast(0f)
            oddStartX = evenStartX + stagger
        } else {
            evenStartX = minX + ((usableW - evenSpanW) * 0.5f).coerceAtLeast(0f)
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
        val activeAssets = assets.filter { it.enabled }
        val paperW = config.effectivePaperWidthMm.coerceAtLeast(20f)
        val paperH = config.effectivePaperHeightMm.coerceAtLeast(20f)

        if (activeAssets.isEmpty()) {
            return LayoutPlan(
                pages = listOf(LayoutPage(0, paperW, paperH, emptyList())),
                statistics = LayoutStatistics()
            )
        }

        val scale = config.opticalCompensation.effectiveScale()
        val labelExtraH = if (config.guides.labelEnabled) 3.2f else 0f

        val rawMinX = config.effectiveMarginMm(config.margins.left)
        val rawMinY = config.effectiveMarginMm(config.margins.top)
        val rawMaxX = (paperW - config.effectiveMarginMm(config.margins.right)).coerceAtLeast(rawMinX + 5f)
        val rawMaxY = (paperH - config.effectiveMarginMm(config.margins.bottom)).coerceAtLeast(rawMinY + 5f)
        val rawUsableW = rawMaxX - rawMinX
        val rawUsableH = rawMaxY - rawMinY

        val bleedPad = config.guides.bleedMm.coerceAtLeast(0f)
        val applyBleedInset = bleedPad > 0f && rawUsableW > bleedPad * 2f + 5f && rawUsableH > bleedPad * 2f + 5f
        var minX = rawMinX + if (applyBleedInset) bleedPad else 0f
        var minY = rawMinY + if (applyBleedInset) bleedPad else 0f
        var maxX = rawMaxX - if (applyBleedInset) bleedPad else 0f
        var maxY = rawMaxY - if (applyBleedInset) bleedPad else 0f
        var usableW = (maxX - minX).coerceAtLeast(5f)
        var usableH = (maxY - minY).coerceAtLeast(5f)

        // Optional reserved blank strip for per-zone size labels (guaranteed non-overlapping with eyes)
        val zoneCfg = config.zoneLabel
        var stripLeft = 0f
        var stripTop = 0f
        var stripW = 0f
        var stripH = 0f
        if (zoneCfg.enabled) {
            val maxBand = min(40f, min(usableW, usableH) * 0.35f)
            val bandMm = zoneCfg.reserveBandMm.coerceIn(6f, max(6f, maxBand))
            when (zoneCfg.placement) {
                ZoneLabelPlacement.RIGHT_STRIP -> {
                    stripLeft = maxX - bandMm
                    stripTop = minY
                    stripW = bandMm
                    stripH = usableH
                    maxX -= bandMm
                }
                ZoneLabelPlacement.LEFT_STRIP -> {
                    stripLeft = minX
                    stripTop = minY
                    stripW = bandMm
                    stripH = usableH
                    minX += bandMm
                }
                ZoneLabelPlacement.TOP_STRIP, ZoneLabelPlacement.CORNER_TOP_LEFT -> {
                    stripLeft = minX
                    stripTop = minY
                    stripW = usableW
                    stripH = bandMm
                    minY += bandMm
                }
                ZoneLabelPlacement.BOTTOM_STRIP, ZoneLabelPlacement.CORNER_BOTTOM_RIGHT -> {
                    stripLeft = minX
                    stripTop = maxY - bandMm
                    stripW = usableW
                    stripH = bandMm
                    maxY -= bandMm
                }
            }
            usableW = (maxX - minX).coerceAtLeast(5f)
            usableH = (maxY - minY).coerceAtLeast(5f)
        }

        val rawPlan = when (config.fillStrategy) {
            FillStrategy.AUTO_FILL_SINGLE -> {
                if (activeAssets.size <= 1) {
                    val primary = activeAssets.firstOrNull { it.id == primaryAssetId } ?: activeAssets.first()
                    layoutSingleFill(primary, config, scale, minX, minY, maxX, maxY, paperW, paperH, labelExtraH, usableW, usableH)
                } else {
                    layoutAutoFillMulti(activeAssets, config, scale, minX, minY, maxX, maxY, paperW, paperH, labelExtraH, usableW, usableH)
                }
            }
            FillStrategy.MIXED_BATCH -> {
                layoutMixedBatch(activeAssets, config, scale, minX, minY, maxX, maxY, paperW, paperH, labelExtraH, usableW, usableH)
            }
        }
        return if (zoneCfg.enabled) {
            attachZoneLabelsToPlan(rawPlan, activeAssets, config, stripLeft, stripTop, stripW, stripH)
        } else {
            rawPlan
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
        val fp = computePrintedFootprint(asset, config, scale)
        val items = layoutUniformSheet(
            assets = listOf(asset),
            printedW = fp.outerW,
            printedH = fp.outerH,
            config = config,
            minX = minX,
            minY = minY,
            maxX = maxX,
            maxY = maxY,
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

    private fun designGroupKey(asset: EyeAsset): String = AssetReorderPlanner.designGroupKey(asset)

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
        maxX: Float,
        maxY: Float,
        usableW: Float,
        usableH: Float,
        labelExtraH: Float,
        forceSingleDesignFamily: Boolean = false
    ): MutableList<PlacedEyeItem> {
        val effHGap = config.effectiveGapMm(config.horizontalGapMm)
        val effVGap = config.effectiveGapMm(config.verticalGapMm)

        // Probe compact grid geometry first so column-block aisle calculation sees true slack
        val compactGeom = computeGridGeometry(
            printedW = printedW,
            printedH = printedH,
            config = config,
            minX = minX,
            usableW = usableW,
            labelExtraH = labelExtraH,
            allowDistributeX = false
        )
        val items = mutableListOf<PlacedEyeItem>()
        if (compactGeom.unitW > usableW + 0.01f || printedH + labelExtraH > usableH + 0.01f) {
            return items
        }

        // Group assets by underlying eye design so different eye styles never mix together!
        val designGroups: List<List<EyeAsset>> = if (forceSingleDesignFamily) {
            listOf(assets)
        } else {
            val byKey = LinkedHashMap<String, MutableList<EyeAsset>>()
            for (a in assets) {
                byKey.getOrPut(designGroupKey(a)) { mutableListOf() }.add(a)
            }
            byKey.values.toList()
        }

        if (designGroups.size >= 2) {
            val gCount = designGroups.size
            val designCorridorGapY = maxOf(8.0f, effVGap * 3.0f)
            var totalRows = 1 + ((usableH - compactGeom.rowSpanH + 0.01f) / compactGeom.rowStepY).toInt().coerceAtLeast(0)
            while (totalRows > gCount) {
                val neededH = (totalRows - 1) * compactGeom.rowStepY + compactGeom.rowSpanH + (gCount - 1) * designCorridorGapY
                if (neededH <= usableH + 0.01f) break
                totalRows--
            }
            val effectiveTotalRows = max(gCount, totalRows)
            val groupWeights = designGroups.map { grp ->
                (grp.sumOf { it.effectiveLayoutWeight.toDouble() } * computeGroupWeightMultiplier(grp)).toFloat()
            }
            val groupRowCounts = allocateWeightedCounts(effectiveTotalRows, groupWeights)

            val totalUsedH = (effectiveTotalRows - 1) * compactGeom.rowStepY + compactGeom.rowSpanH + (gCount - 1) * designCorridorGapY
            var cursorY = when (config.marginAlignment) {
                MarginAlignmentMode.ANCHOR_TOP_LEFT -> minY
                else -> minY + ((usableH - totalUsedH) * 0.5f).coerceAtLeast(0f)
            }
            var serial = 1

            for (gIdx in 0 until gCount) {
                val bandRows = groupRowCounts[gIdx].coerceAtLeast(1)
                if (cursorY + compactGeom.rowSpanH > minY + usableH + 0.01f) break
                val bandMaxRows = (1 + ((minY + usableH - cursorY - compactGeom.rowSpanH + 0.01f) / compactGeom.rowStepY).toInt().coerceAtLeast(0))
                    .coerceAtMost(bandRows)
                if (bandMaxRows <= 0) break

                val placedHeight = fillDesignBandRows(
                    target = items,
                    groupAssets = designGroups[gIdx],
                    rows = bandMaxRows,
                    startY = cursorY,
                    cols = compactGeom.cols,
                    oddCols = compactGeom.oddCols,
                    evenSpanW = compactGeom.evenSpanW,
                    evenStartX = compactGeom.evenStartX,
                    oddStartX = compactGeom.oddStartX,
                    minX = minX,
                    usableW = usableW,
                    stepX = compactGeom.stepX,
                    rowStepY = compactGeom.rowStepY,
                    rowSpanH = compactGeom.rowSpanH,
                    printedW = printedW,
                    printedH = printedH,
                    isHoneycomb = compactGeom.isHoneycomb,
                    config = config,
                    startSerial = serial
                )
                serial += placedHeight.first
                cursorY += (bandMaxRows - 1) * compactGeom.rowStepY + compactGeom.rowSpanH + placedHeight.second + designCorridorGapY
            }
            finalizePageAlignment(items, minX, maxX, minY, maxY, labelExtraH, config.marginAlignment)
            return items
        }

        // Single design family (1+ colorways): use whole printable height edge-to-edge
        val n = assets.size
        val isInterleaved = n > 1 && config.multiColorOrderMode == MultiColorOrderMode.INTERLEAVED
        val (colorClusters, hasMultiMemberFamily) = if (!isInterleaved && n > 1) {
            buildAssetColorFamilyClusters(assets)
        } else {
            assets.map { listOf(it) } to false
        }
        val orderedAssets = if (hasMultiMemberFamily) colorClusters.flatten() else assets
        val weights = orderedAssets.map { it.effectiveLayoutWeight }
        val hasCustomWeights = weights.any { abs(it - weights[0]) > 0.01f }
        val minColAisleExtraMm = 2.2f
        val desiredColAisleExtraMm = maxOf(5.0f, effHGap * 2.0f)
        val rawSlackW = usableW - compactGeom.evenSpanW

        // PC v1.3.6 parity: Color-family column-block clustering in GRID mode
        // Keeps styles of the SAME color tightly adjacent while adding vertical aisles ONLY between DIFFERENT color groups.
        if (!hasCustomWeights && !compactGeom.isHoneycomb && !isInterleaved && hasMultiMemberFamily &&
            colorClusters.size > 1 && compactGeom.cols >= colorClusters.size && (compactGeom.cols % colorClusters.size == 0)
        ) {
            val colsPerCluster = compactGeom.cols / colorClusters.size
            if (colorClusters.all { cl -> cl.size <= colsPerCluster && colsPerCluster % cl.size == 0 } &&
                rawSlackW >= (colorClusters.size - 1) * minColAisleExtraMm
            ) {
                val extraColGap = if (config.marginAlignment == MarginAlignmentMode.DISTRIBUTE_TO_MARGINS) {
                    rawSlackW / (colorClusters.size - 1).toFloat()
                } else {
                    minOf(desiredColAisleExtraMm, rawSlackW / (colorClusters.size - 1).toFloat())
                }
                val compactStepX = compactGeom.unitW + effHGap
                val blockTotalW = compactGeom.evenSpanW + (colorClusters.size - 1) * extraColGap
                val startX = when (config.marginAlignment) {
                    MarginAlignmentMode.ANCHOR_TOP_LEFT, MarginAlignmentMode.DISTRIBUTE_TO_MARGINS -> minX
                    else -> minX + max(0f, (usableW - blockTotalW) * 0.5f)
                }
                val rows = (1 + ((usableH - compactGeom.rowSpanH + 0.01f) / compactGeom.rowStepY).toInt().coerceAtLeast(0))
                    .coerceAtLeast(1)
                val distributeY = config.marginAlignment == MarginAlignmentMode.DISTRIBUTE_TO_MARGINS && rows >= 2
                val stepY = if (distributeY) {
                    max(compactGeom.rowStepY, (usableH - compactGeom.rowSpanH) / (rows - 1).toFloat())
                } else compactGeom.rowStepY
                var serial = 1
                for (r in 0 until rows) {
                    val y = minY + r * stepY
                    var x = startX
                    for (c in 0 until compactGeom.cols) {
                        val clIdx = (c / colsPerCluster).coerceIn(0, colorClusters.lastIndex)
                        if (c > 0 && clIdx != ((c - 1) / colsPerCluster)) {
                            x += extraColGap
                        }
                        val cl = colorClusters[clIdx]
                        val inClCol = c % colsPerCluster
                        val colsPerStyle = max(1, colsPerCluster / cl.size)
                        val asset = cl[(inClCol / colsPerStyle).coerceIn(0, cl.lastIndex)]
                        addUnitItems(items, asset, 0, x, y, printedW, printedH, config, serial++)
                        x += compactStepX
                    }
                }
                finalizePageAlignment(items, minX, maxX, minY, maxY, labelExtraH, config.marginAlignment)
                return items
            }
        }

        // PC v1.3.6 parity: Color-family row-block grouping (GRID & HONEYCOMB)
        // Binds same-color styles tightly in consecutive rows/slots as one color subgroup,
        // and concentrates available vertical breathing room between DIFFERENT color subgroups.
        if (!isInterleaved && hasMultiMemberFamily && colorClusters.size >= 2) {
            val rowGeom = computeGridGeometry(printedW, printedH, config, minX, usableW, labelExtraH, allowDistributeX = true)
            val totalRows = (1 + ((usableH - rowGeom.rowSpanH + 0.01f) / rowGeom.rowStepY).toInt().coerceAtLeast(0))
                .coerceAtLeast(1)
            if (rowGeom.cols > 0 && totalRows >= colorClusters.size) {
                val clusterWeights = colorClusters.map { cl -> cl.sumOf { it.effectiveLayoutWeight.toDouble() }.toFloat() }
                val clusterRowSpans = allocateWeightedCounts(totalRows, clusterWeights)
                val minClRows = clusterRowSpans.minOrNull() ?: 0
                val maxClRows = clusterRowSpans.maxOrNull() ?: 0
                val everyClusterFits = colorClusters.indices.all { ci ->
                    clusterRowSpans[ci] * rowGeom.cols >= colorClusters[ci].size
                }
                val balancedEnough = hasCustomWeights || minClRows >= 2 || maxClRows == minClRows
                if (everyClusterFits && balancedEnough) {
                    val rowItems = buildClusterRowGroupedItems(
                        clusters = colorClusters,
                        geom = rowGeom,
                        clusterRowSpans = clusterRowSpans,
                        printedW = printedW,
                        printedH = printedH,
                        effVGap = effVGap,
                        config = config,
                        minX = minX,
                        maxX = maxX,
                        minY = minY,
                        maxY = maxY,
                        usableH = usableH,
                        labelExtraH = labelExtraH
                    )
                    items.addAll(rowItems)
                    return items
                }
            }
        }

        val wouldUseColBlocks = !isInterleaved && !hasMultiMemberFamily && n > 1 && !compactGeom.isHoneycomb &&
            compactGeom.cols >= n &&
            (!hasCustomWeights && compactGeom.cols % n == 0) &&
            (rawSlackW >= (n - 1) * minColAisleExtraMm)

        val geom = if (wouldUseColBlocks) compactGeom else computeGridGeometry(
            printedW = printedW,
            printedH = printedH,
            config = config,
            minX = minX,
            usableW = usableW,
            labelExtraH = labelExtraH,
            allowDistributeX = true
        )

        val extraBlockGapY = if (!isInterleaved && n > 1 && !wouldUseColBlocks) {
            maxOf(6.5f, effVGap * 2.6f)
        } else 0f

        var rows = 1 + ((usableH - geom.rowSpanH + 0.01f) / geom.rowStepY).toInt().coerceAtLeast(0)
        if (!isInterleaved && n > 1 && !wouldUseColBlocks && extraBlockGapY > 0f) {
            while (rows > n) {
                val transitions = minOf(rows, n) - 1
                val neededH = (rows - 1) * geom.rowStepY + geom.rowSpanH + transitions * extraBlockGapY
                if (neededH <= usableH + 0.01f) break
                rows--
            }
        }

        val distributeY = !geom.isHoneycomb &&
            (n <= 1 || isInterleaved || wouldUseColBlocks) &&
            config.marginAlignment == MarginAlignmentMode.DISTRIBUTE_TO_MARGINS &&
            rows >= 2
        val effectiveRowStepY = if (distributeY) {
            max(geom.rowStepY, (usableH - geom.rowSpanH) / (rows - 1).toFloat())
        } else geom.rowStepY

        fillDesignBandRows(
            target = items,
            groupAssets = orderedAssets,
            rows = rows,
            startY = minY,
            cols = geom.cols,
            oddCols = geom.oddCols,
            evenSpanW = geom.evenSpanW,
            evenStartX = geom.evenStartX,
            oddStartX = geom.oddStartX,
            minX = minX,
            usableW = usableW,
            stepX = geom.stepX,
            rowStepY = effectiveRowStepY,
            rowSpanH = geom.rowSpanH,
            printedW = printedW,
            printedH = printedH,
            isHoneycomb = geom.isHoneycomb,
            config = config,
            startSerial = 1,
            centerVerticallyWithinUsableH = usableH
        )
        finalizePageAlignment(items, minX, maxX, minY, maxY, labelExtraH, config.marginAlignment)
        return items
    }

    /**
     * Fills a rectangular band of [rows] rows belonging to ONE eye design family [groupAssets].
     * Respects [MultiColorOrderMode.INTERLEAVED] (红蓝绿 / 黑白紫) vs [MultiColorOrderMode.GROUPED_BLOCKS] (红红红 / 蓝蓝蓝),
     * plus proportional per-asset [EyeAsset.layoutWeight] allocation.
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

        val effHGap = config.effectiveGapMm(config.horizontalGapMm)
        val effVGap = config.effectiveGapMm(config.verticalGapMm)
        val isInterleaved = n > 1 && config.multiColorOrderMode == MultiColorOrderMode.INTERLEAVED
        val weights = groupAssets.map { it.effectiveLayoutWeight }
        val hasCustomWeights = weights.any { abs(it - weights[0]) > 0.01f }

        val totalSlots = (0 until rows).sumOf { r -> if (isHoneycomb && r % 2 == 1) oddCols else cols }.coerceAtLeast(1)

        // Check whether weighted row allocation actually differentiates weights vs equal weights
        val weightedRowCounts = if (rows >= n) allocateWeightedCounts(rows, weights) else null
        val equalRowCounts = if (rows >= n) allocateWeightedCounts(rows, List(n) { 1f }) else null
        val rowWeightsReflectChange = weightedRowCounts != null && equalRowCounts != null &&
            !weightedRowCounts.contentEquals(equalRowCounts)

        val minColAisleExtraMm = 2.2f
        val desiredColAisleExtraMm = maxOf(5.0f, effHGap * 2.0f)
        val rawSlackW = usableW - evenSpanW
        val weightedColCounts = if (cols >= n) allocateWeightedCounts(cols, weights) else null
        val equalColCounts = if (cols >= n) allocateWeightedCounts(cols, List(n) { 1f }) else null
        val colWeightsReflectChange = weightedColCounts != null && equalColCounts != null &&
            !weightedColCounts.contentEquals(equalColCounts)

        val useColumnBlocks = !isInterleaved && n > 1 && !isHoneycomb && cols >= n &&
            (rawSlackW >= (n - 1) * minColAisleExtraMm) &&
            if (!hasCustomWeights) {
                (cols % n == 0)
            } else {
                !rowWeightsReflectChange && colWeightsReflectChange
            }

        val colToAsset: IntArray? = if (useColumnBlocks) {
            val cCounts = if (hasCustomWeights) weightedColCounts!! else IntArray(n) { cols / n }
            buildContiguousBlockOrder(cCounts)
        } else null

        val extraColGap = if (useColumnBlocks) {
            minOf(desiredColAisleExtraMm, rawSlackW / (n - 1))
        } else 0f
        val bandEvenStartX = if (useColumnBlocks) {
            val effectiveSpanW = evenSpanW + (n - 1) * extraColGap
            if (config.marginAlignment == MarginAlignmentMode.ANCHOR_TOP_LEFT) minX
            else minX + ((usableW - effectiveSpanW) * 0.5f).coerceAtLeast(0f)
        } else evenStartX
        val bandOddStartX = if (useColumnBlocks) bandEvenStartX else oddStartX

        val useRowBlocks = !isInterleaved && n > 1 && !useColumnBlocks && rows >= n &&
            (!hasCustomWeights || rowWeightsReflectChange)
        val rowToAsset = if (useRowBlocks) {
            buildContiguousBlockOrder(weightedRowCounts!!)
        } else null

        val extraSubGapY = if (rowToAsset != null && centerVerticallyWithinUsableH != null) {
            maxOf(6.5f, effVGap * 2.6f)
        } else 0f

        var blockTransitionsY = 0
        if (rowToAsset != null && extraSubGapY > 0f) {
            for (r in 1 until rows) {
                if (rowToAsset[r] != rowToAsset[r - 1]) blockTransitionsY++
            }
        }
        val extraTotalSubY = blockTransitionsY * extraSubGapY
        val effectiveStartY = if (centerVerticallyWithinUsableH != null) {
            if (config.marginAlignment == MarginAlignmentMode.ANCHOR_TOP_LEFT) {
                startY
            } else {
                val usedTotalH = (rows - 1) * rowStepY + rowSpanH + extraTotalSubY
                startY + ((centerVerticallyWithinUsableH - usedTotalH) * 0.5f).coerceAtLeast(0f)
            }
        } else startY

        // Precompute exact slot-level order for interleaved OR fine-grained weighted fallback
        val slotOrder: IntArray? = when {
            n <= 1 -> null
            isInterleaved -> buildWeightedInterleavedOrder(allocateWeightedCounts(totalSlots, weights))
            colToAsset != null || rowToAsset != null -> null
            else -> buildContiguousBlockOrder(allocateWeightedCounts(totalSlots, weights))
        }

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
                if (colToAsset != null && c > 0 && colToAsset[c] != colToAsset[c - 1]) {
                    x += extraColGap
                }
                val assetIdx = when {
                    n <= 1 -> 0
                    colToAsset != null -> colToAsset[c.coerceIn(0, colToAsset.lastIndex)]
                    rowToAsset != null -> rowToAsset[rowIndex]
                    slotOrder != null -> slotOrder[counter.coerceIn(0, slotOrder.lastIndex)]
                    else -> ((counter * n) / totalSlots).coerceIn(0, n - 1)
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
        val effHGap = config.effectiveGapMm(config.horizontalGapMm)
        val effVGap = config.effectiveGapMm(config.verticalGapMm)
        val effPairGap = config.effectiveGapMm(config.pairInnerGapMm)
        val isPair = config.unitMode == LayoutUnitMode.PAIR
        val specs = assets.map { asset ->
            val fp = computePrintedFootprint(asset, config, scale)
            val uw = if (isPair) fp.outerW * 2f + effPairGap else fp.outerW
            Triple(asset, fp.outerW, fp.outerH) to uw
        }

        val firstW = specs[0].first.second
        val firstH = specs[0].first.third
        val uniformSize = specs.all {
            abs(it.first.second - firstW) < 0.05f &&
                abs(it.first.third - firstH) < 0.05f
        }

        val groupsByKey = LinkedHashMap<String, MutableList<Pair<Triple<EyeAsset, Float, Float>, Float>>>()
        for (spec in specs) {
            groupsByKey.getOrPut(designGroupKey(spec.first.first)) { mutableListOf() }.add(spec)
        }
        val isGroupedBlocks = config.multiColorOrderMode != MultiColorOrderMode.INTERLEAVED
        var rawGroupEntries: List<List<Pair<Triple<EyeAsset, Float, Float>, Float>>> = groupsByKey.values.toList()
        // PC v1.3.6 parity: merge separate same-diameter import groups linked by a shared ColorFamilyId in TOP_BOTTOM GROUPED_BLOCKS
        if (isGroupedBlocks && config.groupSplitDirection == GroupSplitDirection.TOP_BOTTOM && rawGroupEntries.size > 1) {
            rawGroupEntries = mergeGroupsLinkedByColorFamily(rawGroupEntries)
        }
        val groupEntries = rawGroupEntries.map { rawGrp ->
            if (isGroupedBlocks) {
                orderGroupSpecsByColorFamily(rawGrp)
            } else rawGrp
        }
        val mergedOrderedSpecs = groupEntries.flatten()
        val mergedOrderedAssets = mergedOrderedSpecs.map { it.first.first }
        val gCount = groupEntries.size

        // PC v1.3.6 LEFT_RIGHT horizontal multi-group split (e.g. 7mm + 8mm side-by-side)
        if (gCount >= 2 && config.groupSplitDirection == GroupSplitDirection.LEFT_RIGHT) {
            val lrPlan = tryLayoutAutoFillMultiLeftRight(
                groupEntries = groupEntries,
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
            if (lrPlan != null) return lrPlan
        }

        val designCorridorGapY = maxOf(8.0f, effVGap * 3.0f)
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

        if (uniformSize && (canFitCorridorBandsOnSinglePage || (gCount == 1 && mergedOrderedSpecs.size <= singlePageSlots))) {
            val items = layoutUniformSheet(
                assets = mergedOrderedAssets,
                printedW = firstW,
                printedH = firstH,
                config = config,
                minX = minX,
                minY = minY,
                maxX = maxX,
                maxY = maxY,
                usableW = usableW,
                usableH = usableH,
                labelExtraH = labelExtraH,
                forceSingleDesignFamily = (gCount == 1)
            )
            val page = LayoutPage(0, paperW, paperH, items)
            return LayoutPlan(
                pages = listOf(page),
                statistics = computeStats(listOf(page), usableW, usableH, overflowCount = 0)
            )
        }

        if (!uniformSize && canFitCorridorBandsOnSinglePage) {
            val mixedItems = mutableListOf<PlacedEyeItem>()
            val groupWeights = groupEntries.map { grp ->
                val itemSum = grp.sumOf { it.first.first.effectiveLayoutWeight.toDouble() }
                val grpMult = computeGroupWeightMultiplier(grp.map { it.first.first })
                (itemSum * grpMult).toFloat()
            }
            val totalWeight = groupWeights.sum().coerceAtLeast(0.01f)
            val totalExtraSlack = (usableH - minBandsTotalH).coerceAtLeast(0f)
            var cursorY = minY
            var serial = 1

            for ((gIdx, groupSpecs) in groupEntries.withIndex()) {
                val minGroupH = groupSpecs.maxOf { it.first.third } + labelExtraH
                val bandBudgetH = minGroupH + totalExtraSlack * (groupWeights[gIdx] / totalWeight)
                val availBandH = if (gIdx == gCount - 1) {
                    minY + usableH - cursorY
                } else {
                    minOf(bandBudgetH, minY + usableH - cursorY)
                }
                if (availBandH <= 0.5f) break

                val gw = groupSpecs[0].first.second
                val gh = groupSpecs[0].first.third
                val sameWithinGroup = groupSpecs.all {
                    abs(it.first.second - gw) < 0.05f &&
                        abs(it.first.third - gh) < 0.05f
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
                        val wList = groupSpecs.map { it.first.first.effectiveLayoutWeight }
                        val order = buildWeightedInterleavedOrder(allocateWeightedCounts(400, wList))
                        order.map { groupSpecs[it] }
                    } else {
                        groupSpecs
                    }
                    for ((triple, unitW) in seqList) {
                        val (asset, pw, ph) = triple
                        if (unitW > usableW + 0.01f || ph + labelExtraH > availBandH + 0.01f) continue
                        if (rowX + unitW > maxX + 0.01f) {
                            rowY += rowMaxH + effVGap + labelExtraH
                            rowMaxH = 0f
                            rowX = minX
                        }
                        if (rowY + ph + labelExtraH > blockMaxY + 0.01f) break
                        addUnitItems(mixedItems, asset, 0, rowX, rowY, pw, ph, config, serial++)
                        rowX += unitW + effHGap
                        rowMaxH = max(rowMaxH, ph)
                        counter++
                    }
                    if (counter > 0) {
                        cursorY = rowY + rowMaxH + labelExtraH + designCorridorGapY
                    }
                }
            }
            finalizePageAlignment(mixedItems, minX, maxX, minY, maxY, labelExtraH, config.marginAlignment)
            val page = LayoutPage(0, paperW, paperH, mixedItems)
            return LayoutPlan(
                pages = listOf(page),
                statistics = computeStats(listOf(page), usableW, usableH, overflowCount = 0)
            )
        }

        return layoutMultiAssetGridPages(
            specs = mergedOrderedSpecs,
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
        val effHGap = config.effectiveGapMm(config.horizontalGapMm)
        val effVGap = config.effectiveGapMm(config.verticalGapMm)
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
            val effectiveRowStepY = if (!geom.isHoneycomb &&
                config.marginAlignment == MarginAlignmentMode.DISTRIBUTE_TO_MARGINS &&
                rowsPerPage >= 2
            ) {
                max(geom.rowStepY, (usableH - geom.rowSpanH) / (rowsPerPage - 1).toFloat())
            } else geom.rowStepY
            val usedTotalH = (rowsPerPage - 1) * effectiveRowStepY + geom.rowSpanH
            val startY = if (config.marginAlignment == MarginAlignmentMode.ANCHOR_TOP_LEFT) {
                minY
            } else {
                minY + ((usableH - usedTotalH) * 0.5f).coerceAtLeast(0f)
            }

            val pageSlots = ArrayList<Pair<Float, Float>>()
            for (rowIndex in 0 until rowsPerPage) {
                val y = startY + rowIndex * effectiveRowStepY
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
                val weights = validSpecs.map { it.first.first.effectiveLayoutWeight }
                val counts = allocateWeightedCounts(slotsPerPage, weights)
                val order = if (config.multiColorOrderMode == MultiColorOrderMode.INTERLEAVED) {
                    buildWeightedInterleavedOrder(counts)
                } else {
                    buildContiguousBlockOrder(counts)
                }
                order.map { validSpecs[it] }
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
                finalizePageAlignment(pageItems, minX, maxX, minY, maxY, labelExtraH, config.marginAlignment)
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
                cursorY += rowMaxH + effVGap + labelExtraH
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
            cursorX += unitW + effHGap
            rowMaxH = max(rowMaxH, ph)
        }

        val pages = pagesItems.mapIndexed { idx, list ->
            finalizePageAlignment(list, minX, maxX, minY, maxY, labelExtraH, config.marginAlignment)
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
        val effHGap = config.effectiveGapMm(config.horizontalGapMm)
        val effVGap = config.effectiveGapMm(config.verticalGapMm)
        val effPairGap = config.effectiveGapMm(config.pairInnerGapMm)
        val isPair = config.unitMode == LayoutUnitMode.PAIR
        val perAsset = ArrayList<List<UnitSpec>>()
        for (asset in assets) {
            val count = asset.desiredCount.coerceAtLeast(0)
            if (count == 0) continue
            val fp = computePrintedFootprint(asset, config, scale)
            val uw = if (isPair) fp.outerW * 2f + effPairGap else fp.outerW
            val list = ArrayList<UnitSpec>(count)
            for (i in 1..count) {
                list += UnitSpec(
                    asset = asset,
                    printedW = fp.outerW,
                    printedH = fp.outerH,
                    unitW = uw,
                    unitH = fp.outerH,
                    serialLabel = "${asset.code.ifBlank { asset.name }} #$i"
                )
            }
            perAsset.add(list)
        }

        // PC v1.3.6 parity: aggregate same-color variants of the same diameter together in GROUPED_BLOCKS MIXED_BATCH
        val isGroupedMixed = config.multiColorOrderMode != MultiColorOrderMode.INTERLEAVED
        val queue = mutableListOf<UnitSpec>()
        if (!isGroupedMixed && perAsset.size > 1) {
            val maxCnt = perAsset.maxOf { it.size }
            for (c in 0 until maxCnt) {
                for (list in perAsset) {
                    if (c < list.size) queue += list[c]
                }
            }
        } else if (isGroupedMixed) {
            val famToGroup = LinkedHashMap<String, MutableList<UnitSpec>>()
            val mixedGroups = ArrayList<MutableList<UnitSpec>>()
            for (list in perAsset) {
                val a0 = list.first().asset
                val fid = a0.colorFamilyId?.takeIf { it.isNotBlank() }
                if (fid != null) {
                    val scopedKey = "$fid@${String.format(Locale.US, "%.1f", round(a0.nominalDiameterMm * 10f) / 10f)}"
                    val merged = famToGroup.getOrPut(scopedKey) {
                        mutableListOf<UnitSpec>().also { mixedGroups.add(it) }
                    }
                    merged.addAll(list)
                } else {
                    mixedGroups.add(list.toMutableList())
                }
            }
            for (grp in mixedGroups) {
                queue.addAll(grp)
            }
        } else {
            for (list in perAsset) {
                queue.addAll(list)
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
            if (unit.unitW > usableW + 0.01f || unit.unitH + labelExtraH > usableH + 0.01f) {
                overflowCount++
                continue
            }

            if (cursorX + unit.unitW > maxX + 0.01f) {
                val prev = lastUnitInRow
                val rowAdvance = if (prev != null && prev.printedW == unit.printedW && prev.printedH == unit.printedH) {
                    computeRowStepY(prev.printedW, prev.printedH, prev.unitW, (prev.unitW + effHGap) * 0.5f, isPair, config, labelExtraH)
                } else {
                    rowMaxH + effVGap + labelExtraH
                }
                cursorY += rowAdvance
                rowIndex++
                rowMaxH = 0f
                lastUnitInRow = null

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
                    (unit.unitW + effHGap) * 0.5f
                } else {
                    0f
                }
                cursorX = minX + rowStaggerOffset
                if (cursorX + unit.unitW > maxX + 0.01f) {
                    cursorX = minX
                }
            }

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
                overrideLabel = formatNominalItemLabel(unit.asset, config)
            )

            cursorX += unit.unitW + effHGap
            rowMaxH = max(rowMaxH, unit.unitH)
            lastUnitInRow = unit
        }

        val pages = pagesItems.mapIndexed { idx, list ->
            if (config.marginAlignment != MarginAlignmentMode.ANCHOR_TOP_LEFT) {
                finalizePageAlignment(list, minX, maxX, minY, maxY, labelExtraH, config.marginAlignment)
            }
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
        val effHGap = config.effectiveGapMm(config.horizontalGapMm)
        val effVGap = config.effectiveGapMm(config.verticalGapMm)
        val effPairGap = config.effectiveGapMm(config.pairInnerGapMm)
        if (config.arrangementMode != ArrangementMode.HONEYCOMB) {
            return printedH + effVGap + labelExtraH
        }
        if (!isPair && abs(printedW - printedH) < 0.2f) {
            val d = max(printedW, printedH)
            val minGap = min(effHGap, effVGap)
            val minCenterDist = d + minGap
            val halfStepX = (unitW + effHGap) * 0.5f
            val dyHex = sqrt(max(0f, minCenterDist * minCenterDist - halfStepX * halfStepX))
            return max(printedH * 0.72f + minGap, dyHex) + labelExtraH
        }
        val period = unitW + effHGap
        val p = printedW + effPairGap
        fun distMod(a: Float, b: Float): Float {
            val raw = abs(a - b) % period
            return min(raw, period - raw)
        }
        val dxMin = min(
            min(distMod(staggerX, 0f), distMod(staggerX, p)),
            min(distMod(staggerX + p, 0f), distMod(staggerX + p, p))
        )
        val minGap = min(effHGap, effVGap)
        val reqDist = max(printedW, printedH) + minGap
        val dySafe = if (dxMin < reqDist) sqrt(reqDist * reqDist - dxMin * dxMin) else 0f
        return max(dySafe, printedH * 0.85f + minGap) + labelExtraH
    }

    private fun finalizePageAlignment(
        items: MutableList<PlacedEyeItem>,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float,
        labelExtraH: Float,
        alignment: MarginAlignmentMode
    ) {
        if (items.isEmpty()) return
        var leftMin = Float.MAX_VALUE
        var rightMax = -Float.MAX_VALUE
        var topMin = Float.MAX_VALUE
        var bottomVisualMax = -Float.MAX_VALUE
        for (it in items) {
            leftMin = min(leftMin, it.centerXMm - it.printedWidthMm * 0.5f)
            rightMax = max(rightMax, it.centerXMm + it.printedWidthMm * 0.5f)
            topMin = min(topMin, it.centerYMm - it.printedHeightMm * 0.5f)
            bottomVisualMax = max(bottomVisualMax, it.centerYMm + it.printedHeightMm * 0.5f + labelExtraH)
        }

        var dx: Float
        var dy: Float
        if (alignment == MarginAlignmentMode.ANCHOR_TOP_LEFT) {
            dx = minX - leftMin
            dy = minY - topMin
        } else {
            val usableCenterX = (minX + maxX) * 0.5f
            val usableCenterY = (minY + maxY) * 0.5f
            val contentCenterX = (leftMin + rightMax) * 0.5f
            val contentCenterY = (topMin + bottomVisualMax) * 0.5f
            dx = usableCenterX - contentCenterX
            dy = usableCenterY - contentCenterY
        }

        if (leftMin + dx < minX) dx = minX - leftMin
        if (rightMax + dx > maxX) dx = maxX - rightMax
        if (topMin + dy < minY) dy = minY - topMin
        if (bottomVisualMax + dy > maxY) dy = maxY - bottomVisualMax

        if (abs(dx) <= 0.005f && abs(dy) <= 0.005f) return
        for (i in items.indices) {
            val it = items[i]
            items[i] = it.copy(centerXMm = it.centerXMm + dx, centerYMm = it.centerYMm + dy)
        }
    }

    private fun formatShortMm(mm: Float): String {
        val r = round(mm)
        return if (abs(mm - r) < 0.05f) "${r.toInt()}" else "%.1f".format(mm)
    }

    private fun formatNominalItemLabel(asset: EyeAsset, config: LayoutConfig): String {
        val dStr = formatShortMm(asset.nominalDiameterMm)
        var sizePart = "${dStr}mm"
        if (asset.isEyeBaseActive(config.eyeBase)) {
            val baseMm = asset.effectiveEyeBaseDiameterMm(config.eyeBase)
            if (abs(baseMm - asset.nominalDiameterMm) >= 0.05f) {
                sizePart = "${dStr}/底${formatShortMm(baseMm)}mm"
            }
        }
        return if (asset.code.isBlank()) sizePart else "$sizePart ${asset.code}"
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
        val label = overrideLabel ?: formatNominalItemLabel(asset, config)
        val effPairGap = config.effectiveGapMm(config.pairInnerGapMm)
        val scale = config.opticalCompensation.effectiveScale()
        val fp = computePrintedFootprint(asset, config, scale)
        val outerTargetW = if (fp.baseD > 0f) max(asset.targetWidthMm, asset.effectiveEyeBaseDiameterMm(config.eyeBase)) else asset.targetWidthMm
        val outerTargetH = if (fp.baseD > 0f) max(asset.targetHeightMm, asset.effectiveEyeBaseDiameterMm(config.eyeBase)) else asset.targetHeightMm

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
                targetWidthMm = outerTargetW,
                targetHeightMm = outerTargetH,
                rotationDeg = asset.rotationDeg,
                mirrorHorizontal = asset.mirrorHorizontal,
                irisRatio = asset.irisRatio,
                label = label,
                stemPrintedWidthMm = fp.stemW,
                stemPrintedHeightMm = fp.stemH,
                printedBaseDiameterMm = fp.baseD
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
                targetWidthMm = outerTargetW,
                targetHeightMm = outerTargetH,
                rotationDeg = asset.rotationDeg,
                mirrorHorizontal = asset.mirrorHorizontal,
                irisRatio = asset.irisRatio,
                label = label,
                stemPrintedWidthMm = fp.stemW,
                stemPrintedHeightMm = fp.stemH,
                printedBaseDiameterMm = fp.baseD
            )
            target += PlacedEyeItem(
                instanceId = "${pairId}_R",
                assetId = asset.id,
                pairGroupId = pairId,
                isRightEyeInPair = true,
                pageIndex = pageIndex,
                centerXMm = x + printedW + effPairGap + printedW * 0.5f,
                centerYMm = y + printedH * 0.5f,
                printedWidthMm = printedW,
                printedHeightMm = printedH,
                targetWidthMm = outerTargetW,
                targetHeightMm = outerTargetH,
                rotationDeg = asset.rotationDeg,
                mirrorHorizontal = asset.resolveRightEyeMirrorHorizontal(config.pairRightEyeMirror),
                irisRatio = asset.irisRatio,
                label = "",
                stemPrintedWidthMm = fp.stemW,
                stemPrintedHeightMm = fp.stemH,
                printedBaseDiameterMm = fp.baseD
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
        val fp = computePrintedFootprint(newAsset, config, scale)
        val outerTargetW = if (fp.baseD > 0f) max(newAsset.targetWidthMm, newAsset.effectiveEyeBaseDiameterMm(config.eyeBase)) else newAsset.targetWidthMm
        val outerTargetH = if (fp.baseD > 0f) max(newAsset.targetHeightMm, newAsset.effectiveEyeBaseDiameterMm(config.eyeBase)) else newAsset.targetHeightMm
        val newPages = plan.pages.map { page ->
            page.copy(
                items = page.items.map { item ->
                    if (item.instanceId == instanceId) {
                        item.copy(
                            assetId = newAsset.id,
                            printedWidthMm = fp.outerW,
                            printedHeightMm = fp.outerH,
                            targetWidthMm = outerTargetW,
                            targetHeightMm = outerTargetH,
                            rotationDeg = newAsset.rotationDeg,
                            mirrorHorizontal = if (item.isRightEyeInPair) {
                                newAsset.resolveRightEyeMirrorHorizontal(config.pairRightEyeMirror)
                            } else {
                                newAsset.mirrorHorizontal
                            },
                            irisRatio = newAsset.irisRatio,
                            label = if (item.label.isNotBlank()) formatNominalItemLabel(newAsset, config) else "",
                            stemPrintedWidthMm = fp.stemW,
                            stemPrintedHeightMm = fp.stemH,
                            printedBaseDiameterMm = fp.baseD
                        )
                    } else {
                        item
                    }
                }
            )
        }
        return plan.copy(pages = newPages)
    }

    override fun toggleMirrorItem(plan: LayoutPlan, instanceId: String): LayoutPlan {
        val newPages = plan.pages.map { page ->
            page.copy(
                items = page.items.map { item ->
                    if (item.instanceId == instanceId) {
                        item.copy(mirrorHorizontal = !item.mirrorHorizontal)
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

    private fun computeGroupWeightMultiplier(groupAssets: List<EyeAsset>): Double {
        if (groupAssets.isEmpty()) return 1.0
        val avg = groupAssets.sumOf { it.effectiveGroupLayoutWeight.toDouble() } / groupAssets.size
        return avg.coerceAtLeast(0.1)
    }

    private fun orderGroupSpecsByColorFamily(
        groupSpecs: List<Pair<Triple<EyeAsset, Float, Float>, Float>>
    ): List<Pair<Triple<EyeAsset, Float, Float>, Float>> {
        if (groupSpecs.size <= 2 || groupSpecs.none { it.first.first.hasColorFamily }) return groupSpecs
        val buckets = LinkedHashMap<String, MutableList<Pair<Triple<EyeAsset, Float, Float>, Float>>>()
        for ((idx, sp) in groupSpecs.withIndex()) {
            val fid = sp.first.first.colorFamilyId?.takeIf { it.isNotBlank() } ?: "_solo_$idx"
            buckets.getOrPut(fid) { mutableListOf() }.add(sp)
        }
        return buckets.values.flatten()
    }

    private fun buildAssetColorFamilyClusters(assets: List<EyeAsset>): Pair<List<List<EyeAsset>>, Boolean> {
        val clusters = ArrayList<MutableList<EyeAsset>>()
        val byFamily = HashMap<String, MutableList<EyeAsset>>()
        for (a in assets) {
            val fid = a.colorFamilyId?.takeIf { it.isNotBlank() }
            if (fid != null) {
                val cl = byFamily.getOrPut(fid) {
                    mutableListOf<EyeAsset>().also { clusters.add(it) }
                }
                cl.add(a)
            } else {
                clusters.add(mutableListOf(a))
            }
        }
        return clusters to clusters.any { it.size >= 2 }
    }

    private fun isCompatibleCellGroup(
        specs: List<Pair<Triple<EyeAsset, Float, Float>, Float>>
    ): Boolean {
        if (specs.size <= 1) return true
        val minPw = specs.minOf { it.first.second }
        val maxPw = specs.maxOf { it.first.second }
        val minPh = specs.minOf { it.first.third }
        val maxPh = specs.maxOf { it.first.third }
        return (maxPw - minPw) <= max(1.8f, maxPw * 0.16f) &&
            (maxPh - minPh) <= max(1.8f, maxPh * 0.16f)
    }

    /**
     * 1:1 port of PC `PrintLayoutEngine.MergeGroupsLinkedByColorFamily`:
     * Merges separate import groups sharing a ColorFamilyId ONLY when their nominal diameters match
     * (within 0.25mm) and they bridge singletons/variants across groups (e.g. "无爱心" + "有爱心").
     */
    private fun mergeGroupsLinkedByColorFamily(
        groupEntries: List<List<Pair<Triple<EyeAsset, Float, Float>, Float>>>
    ): List<List<Pair<Triple<EyeAsset, Float, Float>, Float>>> {
        val gCount = groupEntries.size
        if (gCount <= 1) return groupEntries
        val parent = IntArray(gCount) { it }
        fun find(x0: Int): Int {
            var x = x0
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) {
                if (ra < rb) parent[rb] = ra else parent[ra] = rb
            }
        }

        val familyToGroup = HashMap<String, Int>()
        val groupAvgDiam = FloatArray(gCount) { g ->
            val grp = groupEntries[g]
            if (grp.isEmpty()) 0f else grp.map { it.first.first.nominalDiameterMm }.average().toFloat()
        }
        val perGroupFamCounts = Array(gCount) { g ->
            val map = HashMap<String, Int>()
            for (sp in groupEntries[g]) {
                val fid = sp.first.first.colorFamilyId?.takeIf { it.isNotBlank() } ?: continue
                map[fid] = (map[fid] ?: 0) + 1
            }
            map
        }

        for (g in 0 until gCount) {
            for (sp in groupEntries[g]) {
                val fid = sp.first.first.colorFamilyId?.takeIf { it.isNotBlank() } ?: continue
                val prevG = familyToGroup[fid]
                if (prevG != null) {
                    val ra = find(prevG)
                    val rb = find(g)
                    if (ra != rb) {
                        if (abs(groupAvgDiam[prevG] - groupAvgDiam[g]) > 0.25f) continue
                        val cntPrev = perGroupFamCounts[prevG][fid] ?: 0
                        val cntCur = perGroupFamCounts[g][fid] ?: 0
                        if (cntPrev >= 2 && cntCur >= 2) continue
                        val combined = ArrayList<Pair<Triple<EyeAsset, Float, Float>, Float>>()
                        for (k in 0 until gCount) {
                            val rk = find(k)
                            if (rk == ra || rk == rb) combined.addAll(groupEntries[k])
                        }
                        if (isCompatibleCellGroup(combined)) union(ra, rb)
                    }
                } else {
                    familyToGroup[fid] = g
                }
            }
        }

        val mergedByRoot = LinkedHashMap<Int, MutableList<Pair<Triple<EyeAsset, Float, Float>, Float>>>()
        for (g in 0 until gCount) {
            val r = find(g)
            mergedByRoot.getOrPut(r) { mutableListOf() }.addAll(groupEntries[g])
        }
        return mergedByRoot.entries.sortedBy { it.key }.map { it.value }
    }

    /**
     * 1:1 port of PC `PrintLayoutEngine.BuildClusterRowGroupedItems`:
     * Packs each color family tightly in consecutive rows with minimal intra-color stepY,
     * concentrating extra vertical breathing room between DIFFERENT color families.
     */
    private fun buildClusterRowGroupedItems(
        clusters: List<List<EyeAsset>>,
        geom: GridGeometry,
        clusterRowSpans: IntArray,
        printedW: Float,
        printedH: Float,
        effVGap: Float,
        config: LayoutConfig,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float,
        usableH: Float,
        labelExtraH: Float
    ): List<PlacedEyeItem> {
        val totalRows = clusterRowSpans.sum().coerceAtLeast(1)
        val rowToCluster = IntArray(totalRows)
        val rowAssets = arrayOfNulls<List<EyeAsset>>(totalRows)

        var curR = 0
        for (ci in clusters.indices) {
            if (curR >= totalRows) break
            val cl = clusters[ci]
            val span = min(clusterRowSpans[ci], totalRows - curR)
            if (span <= 0) continue

            val clHasCustomW = cl.any { abs(it.effectiveLayoutWeight - cl[0].effectiveLayoutWeight) > 0.01f }
            val canWholeRows = !clHasCustomW && span >= cl.size && (cl.size == 1 || span % cl.size == 0)
            if (canWholeRows) {
                val styleRows = span / cl.size
                for (si in cl.indices) {
                    val asset = cl[si]
                    repeat(styleRows) {
                        if (curR < totalRows) {
                            rowToCluster[curR] = ci
                            val rowCols = if (geom.isHoneycomb && curR % 2 == 1) geom.oddCols else geom.cols
                            rowAssets[curR] = List(rowCols) { asset }
                            curR++
                        }
                    }
                }
            } else {
                val totalClusterSlots = (0 until span).sumOf { rOff ->
                    val rIdx = curR + rOff
                    if (geom.isHoneycomb && rIdx % 2 == 1) geom.oddCols else geom.cols
                }.coerceAtLeast(1)
                val styleCounts = allocateWeightedCounts(totalClusterSlots, cl.map { it.effectiveLayoutWeight })
                val flat = ArrayList<EyeAsset>(totalClusterSlots)
                for (si in cl.indices) {
                    repeat(styleCounts[si]) { flat.add(cl[si]) }
                }
                var idx = 0
                for (rOff in 0 until span) {
                    if (curR >= totalRows) break
                    rowToCluster[curR] = ci
                    val rowCols = if (geom.isHoneycomb && curR % 2 == 1) geom.oddCols else geom.cols
                    val line = ArrayList<EyeAsset>(rowCols)
                    for (c in 0 until rowCols) {
                        if (idx < flat.size) line.add(flat[idx++])
                    }
                    rowAssets[curR] = line
                    curR++
                }
            }
        }

        var boundaries = 0
        for (r in 1 until curR) {
            if (rowToCluster[r] != rowToCluster[r - 1]) boundaries++
        }
        val intraSteps = max(0, (curR - 1) - boundaries)
        val minRowStepY = geom.rowStepY
        val compactUsedH = if (curR > 0) (curR - 1) * minRowStepY + geom.rowSpanH else 0f
        val slackY = max(0f, usableH - compactUsedH)
        var intraStepY = minRowStepY
        var interExtraY = 0f

        if (boundaries > 0 && slackY > 0.25f) {
            if (config.marginAlignment == MarginAlignmentMode.DISTRIBUTE_TO_MARGINS) {
                val maxReasonableAisle = max(6.5f, effVGap * 2.5f)
                interExtraY = min(maxReasonableAisle, slackY / boundaries.toFloat())
                val leftover = max(0f, slackY - interExtraY * boundaries)
                if (leftover > 0.05f) {
                    if (intraSteps > 0) intraStepY += leftover / intraSteps.toFloat()
                    else interExtraY += leftover / boundaries.toFloat()
                }
            } else {
                val desiredAisle = max(2.5f, effVGap * 1.15f)
                interExtraY = min(desiredAisle, slackY / boundaries.toFloat())
            }
        } else if (boundaries == 0 && intraSteps > 0 &&
            config.marginAlignment == MarginAlignmentMode.DISTRIBUTE_TO_MARGINS && slackY > 0.05f
        ) {
            intraStepY += slackY / intraSteps.toFloat()
        }

        val items = mutableListOf<PlacedEyeItem>()
        var serial = 1
        var y = minY
        for (r in 0 until curR) {
            if (r > 0) {
                y += if (rowToCluster[r] != rowToCluster[r - 1]) (minRowStepY + interExtraY) else intraStepY
            }
            val isOdd = geom.isHoneycomb && r % 2 == 1
            var x = if (isOdd) geom.oddStartX else geom.evenStartX
            val line = rowAssets[r].orEmpty()
            for (asset in line) {
                addUnitItems(items, asset, 0, x, y, printedW, printedH, config, serial++)
                x += geom.stepX
            }
        }
        finalizePageAlignment(items, minX, maxX, minY, maxY, labelExtraH, config.marginAlignment)
        return items
    }

    /**
     * PC v1.3.6 parity: horizontal side-by-side multi-group partition ([GroupSplitDirection.LEFT_RIGHT]).
     * Allocates printable width proportionally by independent group weight + item weights + sqrt(avgUnitW).
     */
    private fun tryLayoutAutoFillMultiLeftRight(
        groupEntries: List<List<Pair<Triple<EyeAsset, Float, Float>, Float>>>,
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
    ): LayoutPlan? {
        val gCount = groupEntries.size
        if (gCount < 2) return null

        val effHGap = config.effectiveGapMm(config.horizontalGapMm)
        val effVGap = config.effectiveGapMm(config.verticalGapMm)
        val desiredCorridorGapX = maxOf(6.0f, effHGap * 2.5f)
        val minGroupWidths = FloatArray(gCount) { idx ->
            val grp = groupEntries[idx]
            val gw = grp[0].first.second
            val gh = grp[0].first.third
            val same = grp.all { abs(it.first.second - gw) < 0.05f && abs(it.first.third - gh) < 0.05f }
            if (same) grp.maxOf { it.second } else grp.minOf { it.second }
        }
        val minWidthSum = minGroupWidths.sum()
        if (minWidthSum > usableW + 0.01f) return null

        val corridorGapX = minOf(desiredCorridorGapX, ((usableW - minWidthSum).coerceAtLeast(0f)) / (gCount - 1))
        val shareWeights = DoubleArray(gCount) { idx ->
            val grp = groupEntries[idx]
            val wSum = (grp.sumOf { it.first.first.effectiveLayoutWeight.toDouble() } *
                computeGroupWeightMultiplier(grp.map { it.first.first })).coerceAtLeast(0.05)
            val avgUw = (grp.sumOf { it.second.toDouble() } / grp.size).coerceAtLeast(4.0)
            wSum * sqrt(avgUw)
        }

        val items = mutableListOf<PlacedEyeItem>()
        var cursorX = minX
        var runningSerial = 1

        for (gIdx in 0 until gCount) {
            val groupSpecs = groupEntries[gIdx]
            var remainingMinW = 0f
            var remainingWeightSum = 0.0
            for (k in gIdx until gCount) {
                remainingWeightSum += shareWeights[k]
                if (k > gIdx) remainingMinW += minGroupWidths[k] + corridorGapX
            }
            if (remainingWeightSum <= 1e-6) remainingWeightSum = 1.0

            val maxAllowedW = max(minGroupWidths[gIdx], (minX + usableW - cursorX) - remainingMinW)
            val remainingSlackW = (maxAllowedW - minGroupWidths[gIdx]).coerceAtLeast(0f)
            val targetZoneW = minGroupWidths[gIdx] + (remainingSlackW * (shareWeights[gIdx] / remainingWeightSum)).toFloat()
            val availZoneW = if (gIdx == gCount - 1) {
                max(minGroupWidths[gIdx], minX + usableW - cursorX)
            } else {
                min(max(minGroupWidths[gIdx], targetZoneW), maxAllowedW)
            }
            if (availZoneW <= 0.5f) break

            val zoneMaxX = min(maxX, cursorX + availZoneW)
            val gw = groupSpecs[0].first.second
            val gh = groupSpecs[0].first.third
            val sameWithinGroup = groupSpecs.all {
                abs(it.first.second - gw) < 0.05f && abs(it.first.third - gh) < 0.05f
            }

            if (sameWithinGroup) {
                val geom = computeGridGeometry(gw, gh, config, cursorX, availZoneW, labelExtraH)
                if (geom.unitW <= availZoneW + 0.01f && geom.rowSpanH <= usableH + 0.01f) {
                    val zoneRows = 1 + ((usableH - geom.rowSpanH + 0.01f) / geom.rowStepY).toInt().coerceAtLeast(0)
                    val beforeCount = items.size
                    val res = fillDesignBandRows(
                        target = items,
                        groupAssets = groupSpecs.map { it.first.first },
                        rows = zoneRows,
                        startY = minY,
                        cols = geom.cols,
                        oddCols = geom.oddCols,
                        evenSpanW = geom.evenSpanW,
                        evenStartX = geom.evenStartX,
                        oddStartX = geom.oddStartX,
                        minX = cursorX,
                        usableW = availZoneW,
                        stepX = geom.stepX,
                        rowStepY = geom.rowStepY,
                        rowSpanH = geom.rowSpanH,
                        printedW = gw,
                        printedH = gh,
                        isHoneycomb = geom.isHoneycomb,
                        config = config,
                        startSerial = runningSerial,
                        centerVerticallyWithinUsableH = usableH
                    )
                    runningSerial += res.first
                    if (items.size > beforeCount) {
                        val actualMaxX = items.subList(beforeCount, items.size).maxOf { it.centerXMm + it.printedWidthMm * 0.5f }
                        cursorX = actualMaxX + corridorGapX
                        continue
                    }
                }
            }

            // Heterogeneous group fallback inside horizontal slice [cursorX .. zoneMaxX]
            val fitSpecs = groupSpecs.filter { it.second <= availZoneW + 0.01f && it.first.third + labelExtraH <= usableH + 0.01f }
            if (fitSpecs.isEmpty()) {
                cursorX = zoneMaxX + corridorGapX
                continue
            }
            val minArea = fitSpecs.minOf { (it.second + effHGap) * (it.first.third + labelExtraH + effVGap) }.coerceAtLeast(4f)
            val estTotal = floor(availZoneW * usableH / minArea).toInt().coerceIn(fitSpecs.size, 400)
            val counts = allocateWeightedCounts(estTotal, fitSpecs.map { it.first.first.effectiveLayoutWeight })
            val order = if (config.multiColorOrderMode == MultiColorOrderMode.INTERLEAVED) {
                buildWeightedInterleavedOrder(counts)
            } else {
                buildContiguousBlockOrder(counts)
            }
            var rowY = minY
            var rowX = cursorX
            var rowMaxH = 0f
            val beforeCount = items.size
            for (idx in order) {
                val (triple, uw) = fitSpecs[idx]
                val (asset, pw, ph) = triple
                if (rowX > cursorX + 0.01f && rowX + uw > zoneMaxX + 0.01f) {
                    rowY += rowMaxH + effVGap + labelExtraH
                    rowMaxH = 0f
                    rowX = cursorX
                }
                if (rowY + ph + labelExtraH > maxY + 0.01f) break
                addUnitItems(items, asset, 0, rowX, rowY, pw, ph, config, runningSerial++)
                rowX += uw + effHGap
                rowMaxH = max(rowMaxH, ph)
            }
            cursorX = if (items.size > beforeCount) {
                items.subList(beforeCount, items.size).maxOf { it.centerXMm + it.printedWidthMm * 0.5f } + corridorGapX
            } else {
                zoneMaxX + corridorGapX
            }
        }

        if (items.isEmpty()) return null
        finalizePageAlignment(items, minX, maxX, minY, maxY, labelExtraH, config.marginAlignment)
        val page = LayoutPage(0, paperW, paperH, items)
        return LayoutPlan(
            pages = listOf(page),
            statistics = computeStats(listOf(page), usableW, usableH, overflowCount = 0)
        )
    }

    /**
     * 1:1 port of PC v1.3.6 AttachZoneLabelsToPlan: groups active items per page into spatial
     * size zones (importGroupId, nominalDiameterMm) and lays out non-overlapping labels inside
     * the reserved blank strip with custom text and manual drag offsets.
     */
    private fun attachZoneLabelsToPlan(
        plan: LayoutPlan,
        assets: List<EyeAsset>,
        config: LayoutConfig,
        stripLeft: Float,
        stripTop: Float,
        stripW: Float,
        stripH: Float
    ): LayoutPlan {
        val zoneCfg = config.zoneLabel
        if (!zoneCfg.enabled || stripW <= 0.5f || stripH <= 0.5f) return plan

        val assetsById = assets.associateBy { it.id }
        val fontHeightMm = zoneCfg.fontSizePt.coerceIn(8f, 72f) * (25.4f / 72f)
        val prefix = zoneCfg.prefix
        val suffix = zoneCfg.suffix
        val isVerticalStrip = zoneCfg.placement == ZoneLabelPlacement.RIGHT_STRIP ||
            zoneCfg.placement == ZoneLabelPlacement.LEFT_STRIP

        data class Bucket(var sizeMm: Float, var minX: Float, var maxX: Float, var minY: Float, var maxY: Float)
        data class KeyedZone(
            val zoneKey: String,
            val text: String,
            val minX: Float,
            val maxX: Float,
            val minY: Float,
            val maxY: Float,
            val centerX: Float,
            val centerY: Float
        )

        val updatedPages = plan.pages.map { page ->
            val activeItems = page.items.filter { !it.deleted }
            if (activeItems.isEmpty()) {
                return@map page.copy(zoneLabels = emptyList())
            }

            val bucketMap = LinkedHashMap<String, Bucket>()
            for (it in activeItems) {
                val a = assetsById[it.assetId]
                val sizeMm = round((a?.nominalDiameterMm ?: it.targetHeightMm) * 10f) / 10f
                val grpId = a?.effectiveImportGroupId ?: "default"
                val key = "$grpId|${QuickBatchExportPlanner.formatCleanSize(sizeMm)}"
                val x0 = it.effectiveCenterXMm - it.printedWidthMm * 0.5f
                val x1 = it.effectiveCenterXMm + it.printedWidthMm * 0.5f
                val y0 = it.effectiveCenterYMm - it.printedHeightMm * 0.5f
                val y1 = it.effectiveCenterYMm + it.printedHeightMm * 0.5f
                val cur = bucketMap[key]
                if (cur != null) {
                    cur.minX = min(cur.minX, x0)
                    cur.maxX = max(cur.maxX, x1)
                    cur.minY = min(cur.minY, y0)
                    cur.maxY = max(cur.maxY, y1)
                } else {
                    bucketMap[key] = Bucket(sizeMm, x0, x1, y0, y1)
                }
            }

            val rawZones = bucketMap.values.sortedWith(
                if (isVerticalStrip) {
                    compareBy<Bucket> { (it.minY + it.maxY) * 0.5f }.thenBy { (it.minX + it.maxX) * 0.5f }
                } else {
                    compareBy<Bucket> { (it.minX + it.maxX) * 0.5f }.thenBy { (it.minY + it.maxY) * 0.5f }
                }
            )

            val sizeCounts = HashMap<String, Int>()
            val keyedZones = rawZones.map { z ->
                val sizeStr = QuickBatchExportPlanner.formatCleanSize(z.sizeMm)
                val seen = (sizeCounts[sizeStr] ?: 0) + 1
                sizeCounts[sizeStr] = seen
                val zoneKey = if (seen == 1) "size_$sizeStr" else "size_${sizeStr}_$seen"
                val defaultText = "$prefix$sizeStr$suffix"
                val text = zoneCfg.customTextByZoneKey[zoneKey]?.trim()?.takeIf { it.isNotEmpty() } ?: defaultText
                KeyedZone(
                    zoneKey = zoneKey,
                    text = text,
                    minX = z.minX,
                    maxX = z.maxX,
                    minY = z.minY,
                    maxY = z.maxY,
                    centerX = (z.minX + z.maxX) * 0.5f,
                    centerY = (z.minY + z.maxY) * 0.5f
                )
            }

            var stackedVertically = false
            var sideBySideHorizontally = false
            if (keyedZones.size >= 2) {
                val ySpread = keyedZones.maxOf { it.centerY } - keyedZones.minOf { it.centerY }
                val xSpread = keyedZones.maxOf { it.centerX } - keyedZones.minOf { it.centerX }
                stackedVertically = ySpread >= xSpread && ySpread >= 12f
                sideBySideHorizontally = xSpread > ySpread && xSpread >= 12f
            }

            val n = keyedZones.size
            val centersX = FloatArray(n)
            val centersY = FloatArray(n)
            val boxLs = FloatArray(n)
            val boxTs = FloatArray(n)
            val boxWs = FloatArray(n)
            val boxHs = FloatArray(n)

            when (zoneCfg.placement) {
                ZoneLabelPlacement.RIGHT_STRIP, ZoneLabelPlacement.LEFT_STRIP -> {
                    val cx = stripLeft + stripW * 0.5f
                    for (i in 0 until n) {
                        val z = keyedZones[i]
                        centersX[i] = cx
                        if (n == 1) {
                            centersY[i] = stripTop + stripH * 0.5f
                            boxLs[i] = stripLeft; boxTs[i] = stripTop; boxWs[i] = stripW; boxHs[i] = stripH
                        } else if (stackedVertically) {
                            val topClamp = z.minY.coerceIn(stripTop, stripTop + stripH)
                            val botClamp = z.maxY.coerceIn((topClamp + 1f).coerceAtMost(stripTop + stripH), stripTop + stripH)
                            centersY[i] = (topClamp + botClamp) * 0.5f
                            boxLs[i] = stripLeft; boxTs[i] = topClamp; boxWs[i] = stripW; boxHs[i] = max(4f, botClamp - topClamp)
                        } else {
                            val sliceH = stripH / n
                            centersY[i] = stripTop + sliceH * (i + 0.5f)
                            boxLs[i] = stripLeft; boxTs[i] = stripTop + sliceH * i; boxWs[i] = stripW; boxHs[i] = sliceH
                        }
                    }
                    val minGapY = max(8f, fontHeightMm * 1.4f)
                    for (i in 1 until n) {
                        if (centersY[i] - centersY[i - 1] < minGapY) {
                            centersY[i] = min(stripTop + stripH - fontHeightMm * 0.6f, centersY[i - 1] + minGapY)
                        }
                    }
                }

                ZoneLabelPlacement.TOP_STRIP, ZoneLabelPlacement.BOTTOM_STRIP -> {
                    val cy = stripTop + stripH * 0.5f
                    for (i in 0 until n) {
                        val z = keyedZones[i]
                        centersY[i] = cy
                        if (n == 1) {
                            centersX[i] = stripLeft + stripW * 0.5f
                            boxLs[i] = stripLeft; boxTs[i] = stripTop; boxWs[i] = stripW; boxHs[i] = stripH
                        } else if (sideBySideHorizontally) {
                            val leftClamp = z.minX.coerceIn(stripLeft, stripLeft + stripW)
                            val rightClamp = z.maxX.coerceIn((leftClamp + 1f).coerceAtMost(stripLeft + stripW), stripLeft + stripW)
                            centersX[i] = (leftClamp + rightClamp) * 0.5f
                            boxLs[i] = leftClamp; boxTs[i] = stripTop; boxWs[i] = max(6f, rightClamp - leftClamp); boxHs[i] = stripH
                        } else {
                            val sliceW = stripW / n
                            centersX[i] = stripLeft + sliceW * (i + 0.5f)
                            boxLs[i] = stripLeft + sliceW * i; boxTs[i] = stripTop; boxWs[i] = sliceW; boxHs[i] = stripH
                        }
                    }
                    val minGapX = max(12f, fontHeightMm * 1.6f)
                    for (i in 1 until n) {
                        if (centersX[i] - centersX[i - 1] < minGapX) {
                            centersX[i] = min(stripLeft + stripW - fontHeightMm * 0.8f, centersX[i - 1] + minGapX)
                        }
                    }
                }

                ZoneLabelPlacement.CORNER_TOP_LEFT -> {
                    val cy = stripTop + stripH * 0.5f
                    val slotW = (fontHeightMm * 2.2f).coerceIn(12f, (stripW / max(1, n)).coerceAtLeast(12f))
                    for (i in 0 until n) {
                        val left = stripLeft + i * slotW
                        centersX[i] = left + slotW * 0.5f
                        centersY[i] = cy
                        boxLs[i] = left; boxTs[i] = stripTop; boxWs[i] = slotW; boxHs[i] = stripH
                    }
                }

                ZoneLabelPlacement.CORNER_BOTTOM_RIGHT -> {
                    val cy = stripTop + stripH * 0.5f
                    val slotW = (fontHeightMm * 2.2f).coerceIn(12f, (stripW / max(1, n)).coerceAtLeast(12f))
                    val totalBlockW = slotW * n
                    val startLeft = max(stripLeft, stripLeft + stripW - totalBlockW)
                    for (i in 0 until n) {
                        val left = startLeft + i * slotW
                        centersX[i] = left + slotW * 0.5f
                        centersY[i] = cy
                        boxLs[i] = left; boxTs[i] = stripTop; boxWs[i] = slotW; boxHs[i] = stripH
                    }
                }
            }

            val pageLabels = (0 until n).map { i ->
                val z = keyedZones[i]
                val off = zoneCfg.manualOffsetsByZoneKey[z.zoneKey]
                PageZoneLabelItem(
                    zoneKey = z.zoneKey,
                    text = z.text,
                    centerXMm = centersX[i],
                    centerYMm = centersY[i],
                    boxLeftMm = boxLs[i],
                    boxTopMm = boxTs[i],
                    boxWidthMm = boxWs[i],
                    boxHeightMm = boxHs[i],
                    manualOffsetXMm = off?.deltaXMm ?: 0f,
                    manualOffsetYMm = off?.deltaYMm ?: 0f
                )
            }
            page.copy(zoneLabels = pageLabels)
        }
        return plan.copy(pages = updatedPages)
    }
}
