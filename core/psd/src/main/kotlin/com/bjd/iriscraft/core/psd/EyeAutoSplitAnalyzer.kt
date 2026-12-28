package com.bjd.iriscraft.core.psd

import com.bjd.iriscraft.core.model.OuterIrisColorCore
import com.bjd.iriscraft.core.model.OuterIrisFingerprint
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class EyeSheetTopology {
    SINGLE_OR_EMPTY,
    ONE_PAIR_SYMMETRIC,
    ONE_PAIR_ASYMMETRIC,
    TWO_PAIRS_IDENTICAL,
    TWO_PAIRS_DISTINCT,
    MULTI_EYE_GRID
}

data class DetectedEyeRegion(
    val index: Int,
    val boundsLeft: Int,
    val boundsTop: Int,
    val boundsRight: Int,
    val boundsBottom: Int,
    val cropLeft: Int,
    val cropTop: Int,
    val cropSize: Int,
    val centerX: Float,
    val centerY: Float,
    val areaPixels: Int,
    val rowIndex: Int,
    val colIndex: Int,
    val cropWidth: Int = cropSize,
    val cropHeight: Int = cropSize
)

data class EyeAutoSplitPlan(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val topology: EyeSheetTopology,
    val regions: List<DetectedEyeRegion>,
    val recommendedIndices: List<Int>,
    val pairRepresentativeIndices: List<Int>,
    val allIndices: List<Int>,
    val pairGroups: List<Pair<Int, Int>> = emptyList(),
    val dedupedPairGroups: List<Pair<Int, Int>> = emptyList(),
    val summaryTitle: String,
    val summaryDetail: String,
    val pairColorFamilyIndices: List<Int>? = null,
    val pairSwatchArgbs: List<Int>? = null,
    val suggestSingleImportByDefault: Boolean = false
)

/**
 * Pure-Kotlin computer vision analyzer that detects multiple BJD eyes on a single composite sheet
 * (e.g. 1 pair = 2 eyes, or 2 pairs = 4 eyes in 2x2 / 1x4 grid), crops them cleanly with
 * neighbor-safe padding, and deduplicates mirrored/identical pairs into clean representative eye(s).
 */
class EyeAutoSplitAnalyzer {

    private data class ProxyComponent(
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val area: Int
    ) {
        val width: Int get() = (maxX - minX + 1).coerceAtLeast(1)
        val height: Int get() = (maxY - minY + 1).coerceAtLeast(1)
        val centerX: Float get() = (minX + maxX + 1) * 0.5f
        val centerY: Float get() = (minY + maxY + 1) * 0.5f
    }

    private data class RegionFingerprint(
        val patchPremulRgb: IntArray, // size = PATCH_SIZE * PATCH_SIZE * 3
        val bgR: Int,
        val bgG: Int,
        val bgB: Int,
        val meanR: Int,
        val meanG: Int,
        val meanB: Int
    )

    private data class SplitPassResult(
        val components: List<ProxyComponent>,
        val weldedOutlierCount: Int,
        val rawRejectedLargeCount: Int,
        val fg: BooleanArray = BooleanArray(0)
    )

    fun analyze(raster: DecodedRaster): EyeAutoSplitPlan {
        val srcW = raster.width
        val srcH = raster.height
        val pixels = raster.argbPixels
        if (srcW <= 1 || srcH <= 1 || pixels.size < srcW * srcH) {
            return singleOrEmptyPlan(srcW, srcH, emptyList())
        }

        // Preserve 1:1 native pixels up to 1800px so tightly spaced 200~500 pair collage sheets never blur shut
        val longest = max(srcW, srcH)
        val scale = min(1f, PROXY_MAX_DIM / longest.toFloat())
        val pw = (srcW * scale).roundToInt().coerceAtLeast(1)
        val ph = (srcH * scale).roundToInt().coerceAtLeast(1)
        val proxyPixels = IntArray(pw * ph)
        var transparentCells = 0

        if (pw == srcW && ph == srcH) {
            System.arraycopy(pixels, 0, proxyPixels, 0, pw * ph)
            for (i in 0 until pw * ph) {
                if (((proxyPixels[i] ushr 24) and 0xFF) < 20) transparentCells++
            }
        } else {
            // Sharp subpixel center sampling avoids inflating faint shadows into narrow 2px gaps
            for (py in 0 until ph) {
                val sy = (((py + 0.5f) * srcH) / ph).toInt().coerceIn(0, srcH - 1)
                val srcRow = sy * srcW
                val outOff = py * pw
                for (px in 0 until pw) {
                    val sx = (((px + 0.5f) * srcW) / pw).toInt().coerceIn(0, srcW - 1)
                    val argb = pixels[srcRow + sx]
                    proxyPixels[outOff + px] = argb
                    if (((argb ushr 24) and 0xFF) < 20) transparentCells++
                }
            }
        }

        val usesAlphaMask = transparentCells.toFloat() / (pw * ph).toFloat() > 0.12f
        val (bgR, bgG, bgB) = if (usesAlphaMask) Triple(255, 255, 255) else estimateBorderBgColor(proxyPixels, pw, ph)

        fun runPass(alphaThreshold: Int, diffThreshold: Int): SplitPassResult {
            val fg = buildForegroundMask(proxyPixels, pw, ph, usesAlphaMask, bgR, bgG, bgB, alphaThreshold, diffThreshold)
            return detectAndSplitComponents(fg, pw, ph)
        }

        val bestPass = if (usesAlphaMask) {
            val cleanAlpha = runPass(alphaThreshold = 18, diffThreshold = 0)
            when {
                cleanAlpha.components.isEmpty() -> runPass(alphaThreshold = 4, diffThreshold = 0)
                cleanAlpha.components.size <= 1 || cleanAlpha.weldedOutlierCount > 0 || cleanAlpha.rawRejectedLargeCount > 0 -> {
                    val tightAlpha = runPass(alphaThreshold = 48, diffThreshold = 0)
                    pickBetterSplitPass(cleanAlpha, tightAlpha)
                }
                else -> cleanAlpha
            }
        } else {
            val soft = runPass(alphaThreshold = 0, diffThreshold = 14)
            val needsEscalation = soft.components.size <= 1 ||
                soft.weldedOutlierCount > 0 ||
                soft.rawRejectedLargeCount > 0
            if (!needsEscalation) {
                soft
            } else {
                val mid = runPass(alphaThreshold = 0, diffThreshold = 20)
                var best = pickBetterSplitPass(soft, mid)
                if (best.components.size <= 1 || best.weldedOutlierCount > 0 || best.rawRejectedLargeCount > 0) {
                    val strict = runPass(alphaThreshold = 0, diffThreshold = 28)
                    best = pickBetterSplitPass(best, strict)
                }
                best
            }
        }

        val filtered = bestPass.components
        if (filtered.size <= 1) {
            val singleList = filtered.firstOrNull()?.let { comp ->
                buildRegions(listOf(comp to (0 to 0)), srcW, srcH, pw, ph, bestPass.fg)
            } ?: emptyList()
            return singleOrEmptyPlan(srcW, srcH, singleList)
        }

        // Sort components in row-major reading order (top-to-bottom rows, left-to-right columns)
        val sorted = sortReadingOrder(filtered)
        val regions = buildRegions(sorted, srcW, srcH, pw, ph, bestPass.fg)

        // Compute normalized visual fingerprints on original high-res raster for similarity matching
        val fingerprints = regions.map { buildFingerprint(raster, it, usesAlphaMask, bgR, bgG, bgB) }
        val outerFps = regions.map {
            OuterIrisColorCore.extractFromArgb(
                raster.argbPixels,
                raster.width,
                raster.height,
                it.boundsLeft,
                it.boundsTop,
                it.boundsRight,
                it.boundsBottom
            )
        }
        return buildSplitPlan(srcW, srcH, regions, fingerprints, outerFps)
    }

    private fun pickBetterSplitPass(base: SplitPassResult, tighter: SplitPassResult): SplitPassResult {
        if (tighter.components.isEmpty()) return base
        if (base.components.isEmpty()) return tighter
        val baseScore = base.components.size - base.weldedOutlierCount * 4 - base.rawRejectedLargeCount * 6
        val tightScore = tighter.components.size - tighter.weldedOutlierCount * 4 - tighter.rawRejectedLargeCount * 6
        return when {
            base.components.size <= 1 && tighter.components.size >= 2 -> tighter
            tightScore > baseScore -> tighter
            else -> base
        }
    }

    fun extractCropRaster(source: DecodedRaster, region: DetectedEyeRegion): DecodedRaster {
        val srcLeft = region.cropLeft.coerceIn(0, (source.width - 1).coerceAtLeast(0))
        val srcTop = region.cropTop.coerceIn(0, (source.height - 1).coerceAtLeast(0))
        val cw = region.cropWidth.coerceIn(1, (source.width - srcLeft).coerceAtLeast(1))
        val ch = region.cropHeight.coerceIn(1, (source.height - srcTop).coerceAtLeast(1))
        val side = max(cw, ch).coerceAtLeast(1)
        val out = IntArray(side * side) // 0x00000000 transparent square canvas preserves non-circular eye handles
        val dstX = (side - cw) / 2
        val dstY = (side - ch) / 2
        for (y in 0 until ch) {
            val sy = (srcTop + y).coerceIn(0, source.height - 1)
            val srcOff = sy * source.width + srcLeft
            val copyCount = min(cw, source.width - srcLeft)
            System.arraycopy(source.argbPixels, srcOff, out, (dstY + y) * side + dstX, copyCount)
        }
        return DecodedRaster(width = side, height = side, argbPixels = out)
    }

    /**
     * Analyzes already-separated layer bitmaps (from Mode C batch split) in reading order
     * so 2 or 4 individual PSD layers are still grouped two-by-two (两两成对) and deduplicated.
     */
    fun analyzePreSegmentedRasters(rasters: List<DecodedRaster>): EyeAutoSplitPlan {
        if (rasters.isEmpty()) return singleOrEmptyPlan(1, 1, emptyList())
        val regions = rasters.mapIndexed { idx, r ->
            val side = max(r.width, r.height).coerceAtLeast(1)
            DetectedEyeRegion(
                index = idx,
                boundsLeft = 0,
                boundsTop = 0,
                boundsRight = r.width,
                boundsBottom = r.height,
                cropLeft = 0,
                cropTop = 0,
                cropSize = side,
                centerX = r.width * 0.5f,
                centerY = r.height * 0.5f,
                areaPixels = r.width * r.height,
                rowIndex = idx / 2,
                colIndex = idx % 2,
                cropWidth = r.width,
                cropHeight = r.height
            )
        }
        val tightBounds = rasters.map { raster ->
            OuterIrisColorCore.findTightVisibleBounds(raster.argbPixels, raster.width, raster.height)
        }
        val fps = rasters.mapIndexed { idx, raster ->
            val b = tightBounds[idx]
            val hasAlpha = raster.argbPixels.any { ((it ushr 24) and 0xFF) < 32 }
            val (bgR, bgG, bgB) = if (hasAlpha) {
                Triple(255, 255, 255)
            } else {
                estimateBorderBgColor(raster.argbPixels, raster.width, raster.height)
            }
            val bw = (b[2] - b[0]).coerceAtLeast(1)
            val bh = (b[3] - b[1]).coerceAtLeast(1)
            val reg = DetectedEyeRegion(
                index = 0,
                boundsLeft = b[0],
                boundsTop = b[1],
                boundsRight = b[2],
                boundsBottom = b[3],
                cropLeft = b[0],
                cropTop = b[1],
                cropSize = min(bw, bh),
                centerX = (b[0] + b[2]) * 0.5f,
                centerY = (b[1] + b[3]) * 0.5f,
                areaPixels = bw * bh,
                rowIndex = 0,
                colIndex = 0
            )
            buildFingerprint(raster, reg, hasAlpha, bgR, bgG, bgB)
        }
        val outerFps = rasters.mapIndexed { idx, raster ->
            val b = tightBounds[idx]
            OuterIrisColorCore.extractFromArgb(raster.argbPixels, raster.width, raster.height, b[0], b[1], b[2], b[3])
        }
        return buildSplitPlan(rasters[0].width, rasters[0].height, regions, fps, outerFps)
    }

    private fun buildForegroundMask(
        proxyPixels: IntArray,
        pw: Int,
        ph: Int,
        usesAlphaMask: Boolean,
        bgR: Int,
        bgG: Int,
        bgB: Int,
        alphaThreshold: Int,
        diffThreshold: Int
    ): BooleanArray {
        val total = pw * ph
        val fg = BooleanArray(total)
        if (usesAlphaMask) {
            for (i in 0 until total) {
                fg[i] = ((proxyPixels[i] ushr 24) and 0xFF) >= alphaThreshold
            }
            return fg
        }

        fun isBgPixel(idx: Int): Boolean {
            val argb = proxyPixels[idx]
            val a = (argb ushr 24) and 0xFF
            if (a < 4) return true
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            val maxDiff = max(abs(r - bgR), max(abs(g - bgG), abs(b - bgB)))
            return maxDiff <= diffThreshold
        }

        // Exterior 4-connected BFS from outer perimeter so enclosed white bones/bows inside eyeballs stay solid
        val isBg = BooleanArray(total)
        val queue = IntArray(total)
        var head = 0
        var tail = 0
        fun enqueueIfBg(idx: Int) {
            if (!isBg[idx] && isBgPixel(idx)) {
                isBg[idx] = true
                queue[tail++] = idx
            }
        }
        for (x in 0 until pw) {
            enqueueIfBg(x)
            enqueueIfBg((ph - 1) * pw + x)
        }
        for (y in 1 until ph - 1) {
            enqueueIfBg(y * pw)
            enqueueIfBg(y * pw + pw - 1)
        }
        while (head < tail) {
            val idx = queue[head++]
            val x = idx % pw
            val y = idx / pw
            if (x > 0) enqueueIfBg(idx - 1)
            if (x + 1 < pw) enqueueIfBg(idx + 1)
            if (y > 0) enqueueIfBg(idx - pw)
            if (y + 1 < ph) enqueueIfBg(idx + pw)
        }

        if (tail >= (total * 0.05f).toInt()) {
            for (i in 0 until total) {
                fg[i] = !isBg[i]
            }
        } else {
            // Fallback for framed catalogs whose perimeter pixels are opaque frame borders
            for (i in 0 until total) {
                fg[i] = !isBgPixel(i)
            }
        }
        return fg
    }

    private fun detectAndSplitComponents(
        fg: BooleanArray,
        pw: Int,
        ph: Int
    ): SplitPassResult {
        // Direct 8-connected components keep crisp tight 2px gaps between pairs intact without outward dilation bloat
        val rawComponents = extractConnectedComponents(fg, pw, ph)
        if (rawComponents.isEmpty()) return SplitPassResult(emptyList(), 0, 0)

        val nonFrameOrLine = rawComponents.filterNot { comp ->
            val w = comp.width
            val h = comp.height
            val fillRatio = comp.area.toFloat() / (w * h).toFloat()
            val isOuterFrame = w > pw * 0.88f && h > ph * 0.88f && fillRatio < 0.16f
            val isThinDividerLine = (w <= 3 && h > w * 4) || (h <= 3 && w > h * 4)
            isOuterFrame || isThinDividerLine
        }
        if (nonFrameOrLine.isEmpty()) return SplitPassResult(emptyList(), 0, 0)

        // Dynamic minimum dim from actual body distribution so ultra-dense 200~500 pair sheets are never deleted as noise
        val roughAreas = nonFrameOrLine.filter { it.area >= 24 && it.width >= 5 && it.height >= 5 }.map { it.area }.sorted()
        val roughMedDim = if (roughAreas.isNotEmpty()) {
            val dims = nonFrameOrLine.filter { it.area >= 24 && it.width >= 5 && it.height >= 5 }
                .map { min(it.width, it.height) }.sorted()
            dims[dims.size / 2]
        } else 8
        val minSplitDim = max(5, (roughMedDim * 0.55f).roundToInt()).coerceAtMost(12)

        // Recursively split touching chains & 2D grid clumps along projection valleys
        val splitAdjusted = ArrayList<ProxyComponent>(nonFrameOrLine.size * 2)
        for (comp in nonFrameOrLine) {
            splitAdjusted.addAll(splitJoinedComponentsRecursively(comp, fg, pw, minSplitDim, depth = 0))
        }

        val plausibleCircular = splitAdjusted.filter { comp ->
            val w = comp.width.toFloat()
            val h = comp.height.toFloat()
            val aspect = max(w, h) / min(w, h).coerceAtLeast(1f)
            val fill = comp.area.toFloat() / (w * h)
            comp.width >= 6 && comp.height >= 6 && comp.area >= 24 && aspect <= 3.5f && fill >= 0.22f
        }
        val rawRejectedLargeCount = splitAdjusted.count { comp ->
            val aspect = max(comp.width, comp.height).toFloat() / min(comp.width, comp.height).coerceAtLeast(1).toFloat()
            comp.area >= 200 && aspect > 3.5f
        }
        if (plausibleCircular.isEmpty()) return SplitPassResult(emptyList(), 0, rawRejectedLargeCount)

        val sortedAreas = plausibleCircular.map { it.area }.sorted()
        val sortedDims = plausibleCircular.map { max(it.width, it.height) }.sorted()
        val refPct = if (plausibleCircular.size >= 6) {
            val medA = sortedAreas[sortedAreas.size / 2]
            val p90A = sortedAreas[(sortedAreas.size * 0.90f).toInt().coerceIn(0, sortedAreas.lastIndex)]
            // If extreme giant merged clusters still pull p90 far above median, anchor ref at p60 instead of p72
            if (p90A > medA * 3) 0.60f else 0.72f
        } else 0.72f
        val refArea = if (plausibleCircular.size >= 4) {
            sortedAreas[(sortedAreas.size * refPct).toInt().coerceIn(0, sortedAreas.lastIndex)]
        } else {
            plausibleCircular.maxOf { it.area }
        }
        val refDim = if (plausibleCircular.size >= 4) {
            sortedDims[(sortedDims.size * refPct).toInt().coerceIn(0, sortedDims.lastIndex)]
        } else {
            plausibleCircular.maxOf { max(it.width, it.height) }
        }

        val primaries = plausibleCircular.filter {
            it.area >= max(24, (refArea * 0.25f).roundToInt()) &&
                max(it.width, it.height) >= max(6, (refDim * 0.45f).roundToInt())
        }.ifEmpty {
            listOf(plausibleCircular.maxBy { it.area })
        }

        val weldedOutlierCount = if (primaries.size >= 4) {
            val pMedArea = primaries.map { it.area }.sorted()[primaries.size / 2]
            primaries.count { it.area > pMedArea * 2.8f }
        } else 0

        // Strictly gate satellite attachments so disconnected row fragments or edge caps are never swallowed
        val mergedPrimaries = primaries.toMutableList()
        val primarySet = primaries.toSet()
        val primaryMedW = if (primaries.size >= 4) {
            primaries.map { it.width }.sorted()[primaries.size / 2]
        } else 0
        val primaryMedH = if (primaries.size >= 4) {
            primaries.map { it.height }.sorted()[primaries.size / 2]
        } else 0

        for (part in splitAdjusted) {
            if (part in primarySet || part.area < 2) continue
            var bestIdx = -1
            var bestEdgeDist = Float.MAX_VALUE
            var bestCenterDist = Float.MAX_VALUE
            for (i in mergedPrimaries.indices) {
                val p = mergedPrimaries[i]
                val dx = max(0, max(p.minX - part.maxX, part.minX - p.maxX)).toFloat()
                val dy = max(0, max(p.minY - part.maxY, part.minY - p.maxY)).toFloat()
                val edgeDist = hypot(dx, dy)
                val centerDist = hypot(part.centerX - p.centerX, part.centerY - p.centerY)
                if (edgeDist < bestEdgeDist - 0.5f ||
                    (abs(edgeDist - bestEdgeDist) <= 0.5f && centerDist < bestCenterDist)
                ) {
                    bestEdgeDist = edgeDist
                    bestCenterDist = centerDist
                    bestIdx = i
                }
            }
            if (bestIdx < 0) continue
            val p = mergedPrimaries[bestIdx]
            val touchesBorder = part.minX <= 1 || part.maxX >= pw - 2 || part.minY <= 1 || part.maxY >= ph - 2
            val insideXorYSpan = (part.minX >= p.minX && part.maxX <= p.maxX) ||
                (part.minY >= p.minY && part.maxY <= p.maxY)
            if (primaries.size >= 2 && touchesBorder && !(bestEdgeDist <= 2f && insideXorYSpan)) {
                continue
            }
            if (bestEdgeDist > max(4f, refDim * 0.14f) || bestCenterDist > refDim * 1.15f) {
                continue
            }
            val isTinySparkle = part.area <= max(12, (refArea * 0.05f).roundToInt()) &&
                max(part.width, part.height) <= max(6, (refDim * 0.28f).roundToInt())
            val horizOverlap = min(p.maxX, part.maxX) - max(p.minX, part.minX) + 1
            val vertOverlap = min(p.maxY, part.maxY) - max(p.minY, part.minY) + 1
            if (!isTinySparkle) {
                val hasStrongOverlap = horizOverlap >= min(part.width, p.width) * 0.35f ||
                    vertOverlap >= min(part.height, p.height) * 0.35f
                if (bestEdgeDist > max(3f, refDim * 0.06f) || !hasStrongOverlap) {
                    continue
                }
            }
            val nMinX = min(p.minX, part.minX)
            val nMaxX = max(p.maxX, part.maxX)
            val nMinY = min(p.minY, part.minY)
            val nMaxY = max(p.maxY, part.maxY)
            val nW = nMaxX - nMinX + 1
            val nH = nMaxY - nMinY + 1
            if (primaries.size >= 4 &&
                (nW > max(p.width, primaryMedW) * 1.18f || nH > max(p.height, primaryMedH) * 1.18f)
            ) {
                continue
            }
            val pAspect = max(p.width, p.height).toFloat() / min(p.width, p.height).coerceAtLeast(1)
            val nAspect = max(nW, nH).toFloat() / min(nW, nH).coerceAtLeast(1)
            if (!isTinySparkle && nAspect > max(1.25f, pAspect * 1.18f)) {
                continue
            }
            mergedPrimaries[bestIdx] = ProxyComponent(
                minX = nMinX,
                maxX = nMaxX,
                minY = nMinY,
                maxY = nMaxY,
                area = p.area + part.area
            )
        }

        val cleaned = cleanMultiEyeOutliers(mergedPrimaries, fg, pw)
        val finalWeldedOutlierCount = if (cleaned.size >= 4) {
            val cMedArea = cleaned.map { it.area }.sorted()[cleaned.size / 2]
            cleaned.count { it.area > cMedArea * 2.8f }
        } else weldedOutlierCount
        return SplitPassResult(cleaned, finalWeldedOutlierCount, rawRejectedLargeCount, fg)
    }

    private fun cleanMultiEyeOutliers(
        components: List<ProxyComponent>,
        fg: BooleanArray,
        pw: Int
    ): List<ProxyComponent> {
        if (components.size < 4) return components
        val medW = components.map { it.width }.sorted()[components.size / 2]
        val medH = components.map { it.height }.sorted()[components.size / 2]
        val medArea = components.map { it.area }.sorted()[components.size / 2]

        fun isCanonicalEye(c: ProxyComponent): Boolean =
            c.width in (medW * 0.65f).toInt()..(medW * 1.32f).toInt() &&
                c.height in (medH * 0.65f).toInt()..(medH * 1.32f).toInt()

        val result = ArrayList<ProxyComponent>(components.size)
        for (c in components) {
            val tallBloated = c.height > medH * 1.24f
            val wideBloated = c.width > medW * 1.24f
            if (!tallBloated && !wideBloated) {
                result.add(c)
                continue
            }

            var splitA: ProxyComponent? = null
            var splitB: ProxyComponent? = null
            if (tallBloated && c.height >= 12) {
                val h = c.height
                val rowCounts = IntArray(h)
                var peak = 0
                for (dy in 0 until h) {
                    var cnt = 0
                    val y = c.minY + dy
                    for (x in c.minX..c.maxX) if (fg[y * pw + x]) cnt++
                    rowCounts[dy] = cnt
                    if (cnt > peak) peak = cnt
                }
                val startDy = max(1, (h * 0.10f).roundToInt())
                val endDy = min(h - 2, (h * 0.90f).roundToInt())
                val thresh = max(1, (peak * 0.12f).roundToInt())
                var bestDy = -1
                var bestCnt = Int.MAX_VALUE
                for (dy in startDy..endDy) {
                    if (rowCounts[dy] <= thresh && rowCounts[dy] < bestCnt) {
                        bestCnt = rowCounts[dy]
                        bestDy = dy
                    }
                }
                if (bestDy in 1 until h - 1) {
                    val splitY = c.minY + bestDy
                    splitA = tighterSubBounds(fg, pw, c.minX, c.maxX, c.minY, splitY - 1)
                    splitB = tighterSubBounds(fg, pw, c.minX, c.maxX, splitY + 1, c.maxY)
                }
            } else if (wideBloated && c.width >= 12) {
                val w = c.width
                val colCounts = IntArray(w)
                var peak = 0
                for (dx in 0 until w) {
                    var cnt = 0
                    val x = c.minX + dx
                    for (y in c.minY..c.maxY) if (fg[y * pw + x]) cnt++
                    colCounts[dx] = cnt
                    if (cnt > peak) peak = cnt
                }
                val startDx = max(1, (w * 0.10f).roundToInt())
                val endDx = min(w - 2, (w * 0.90f).roundToInt())
                val thresh = max(1, (peak * 0.12f).roundToInt())
                var bestDx = -1
                var bestCnt = Int.MAX_VALUE
                for (dx in startDx..endDx) {
                    if (colCounts[dx] <= thresh && colCounts[dx] < bestCnt) {
                        bestCnt = colCounts[dx]
                        bestDx = dx
                    }
                }
                if (bestDx in 1 until w - 1) {
                    val splitX = c.minX + bestDx
                    splitA = tighterSubBounds(fg, pw, c.minX, splitX - 1, c.minY, c.maxY)
                    splitB = tighterSubBounds(fg, pw, splitX + 1, c.maxX, c.minY, c.maxY)
                }
            }

            if (splitA != null && splitB != null) {
                val okA = isCanonicalEye(splitA)
                val okB = isCanonicalEye(splitB)
                when {
                    okA && okB -> {
                        result.add(splitA)
                        result.add(splitB)
                    }
                    okA && splitB.area < medArea * 0.45f -> result.add(splitA)
                    okB && splitA.area < medArea * 0.45f -> result.add(splitB)
                    else -> result.add(c)
                }
            } else {
                result.add(c)
            }
        }
        return result
    }

    private fun splitJoinedComponentsRecursively(
        comp: ProxyComponent,
        fg: BooleanArray,
        pw: Int,
        minProxyDim: Int,
        depth: Int
    ): List<ProxyComponent> {
        if (depth >= 5) return listOf(comp)
        val w = comp.width
        val h = comp.height

        fun trySplitX(valleyRatio: Float): List<ProxyComponent>? {
            if (w < minProxyDim * 2 + 2) return null
            val colCounts = IntArray(w)
            var peak = 0
            for (dx in 0 until w) {
                var c = 0
                val x = comp.minX + dx
                for (y in comp.minY..comp.maxY) {
                    if (fg[y * pw + x]) c++
                }
                colCounts[dx] = c
                if (c > peak) peak = c
            }
            val margin = max(minProxyDim / 2, (w * 0.14f).roundToInt()).coerceIn(2, w / 3)
            var bestDx = -1
            var bestScore = Float.MAX_VALUE
            val valleyThreshold = max(1, (peak * valleyRatio).roundToInt())
            for (dx in margin until (w - margin)) {
                val cnt = colCounts[dx]
                if (cnt <= valleyThreshold) {
                    val distCenter = abs(dx - w * 0.5f) / w.toFloat()
                    val score = cnt.toFloat() + distCenter * 2f
                    if (score < bestScore) {
                        bestScore = score
                        bestDx = dx
                    }
                }
            }
            if (bestDx !in 1 until (w - 1)) return null
            val splitX = comp.minX + bestDx
            val left = tighterSubBounds(fg, pw, comp.minX, splitX - 1, comp.minY, comp.maxY)
            val right = tighterSubBounds(fg, pw, splitX + 1, comp.maxX, comp.minY, comp.maxY)
            if (left == null || right == null || !isValidSplitHalves(left, right, horizontalSplit = true, minProxyDim = minProxyDim)) {
                return null
            }
            return splitJoinedComponentsRecursively(left, fg, pw, minProxyDim, depth + 1) +
                splitJoinedComponentsRecursively(right, fg, pw, minProxyDim, depth + 1)
        }

        fun trySplitY(valleyRatio: Float): List<ProxyComponent>? {
            if (h < minProxyDim * 2 + 2) return null
            val rowCounts = IntArray(h)
            var peak = 0
            for (dy in 0 until h) {
                var c = 0
                val y = comp.minY + dy
                for (x in comp.minX..comp.maxX) {
                    if (fg[y * pw + x]) c++
                }
                rowCounts[dy] = c
                if (c > peak) peak = c
            }
            val margin = max(minProxyDim / 2, (h * 0.14f).roundToInt()).coerceIn(2, h / 3)
            var bestDy = -1
            var bestScore = Float.MAX_VALUE
            val valleyThreshold = max(1, (peak * valleyRatio).roundToInt())
            for (dy in margin until (h - margin)) {
                val cnt = rowCounts[dy]
                if (cnt <= valleyThreshold) {
                    val distCenter = abs(dy - h * 0.5f) / h.toFloat()
                    val score = cnt.toFloat() + distCenter * 2f
                    if (score < bestScore) {
                        bestScore = score
                        bestDy = dy
                    }
                }
            }
            if (bestDy !in 1 until (h - 1)) return null
            val splitY = comp.minY + bestDy
            val top = tighterSubBounds(fg, pw, comp.minX, comp.maxX, comp.minY, splitY - 1)
            val bottom = tighterSubBounds(fg, pw, comp.minX, comp.maxX, splitY + 1, comp.maxY)
            if (top == null || bottom == null || !isValidSplitHalves(top, bottom, horizontalSplit = false, minProxyDim = minProxyDim)) {
                return null
            }
            return splitJoinedComponentsRecursively(top, fg, pw, minProxyDim, depth + 1) +
                splitJoinedComponentsRecursively(bottom, fg, pw, minProxyDim, depth + 1)
        }

        if (w > h * 1.62f) {
            trySplitX(0.24f)?.let { return it }
        } else if (h > w * 1.62f) {
            trySplitY(0.24f)?.let { return it }
        } else if (w >= minProxyDim * 2 + 6 && h >= minProxyDim * 2 + 6) {
            // Also split 2x2 or 3x2 grid clumps that fused horizontally+vertically when deep zero/near-zero valleys exist
            trySplitX(0.12f)?.let { return it }
            trySplitY(0.12f)?.let { return it }
        }
        return listOf(comp)
    }

    /**
     * Prevents slicing a thin eye handle (眼柄) off a single eyeball while still allowing multi-eye
     * row/column chains (e.g. 2+2, 3+3, or 1+2 chains) to split recursively cleanly.
     */
    private fun isValidSplitHalves(
        a: ProxyComponent,
        b: ProxyComponent,
        horizontalSplit: Boolean,
        minProxyDim: Int
    ): Boolean {
        if (a.width < minProxyDim || a.height < minProxyDim || b.width < minProxyDim || b.height < minProxyDim) {
            return false
        }
        val aspA = max(a.width, a.height).toFloat() / min(a.width, a.height).coerceAtLeast(1).toFloat()
        val aspB = max(b.width, b.height).toFloat() / min(b.width, b.height).coerceAtLeast(1).toFloat()
        val areaRatio = min(a.area, b.area).toFloat() / max(a.area, b.area).coerceAtLeast(1).toFloat()
        val wRatio = min(a.width, b.width).toFloat() / max(a.width, b.width).coerceAtLeast(1).toFloat()
        val hRatio = min(a.height, b.height).toFloat() / max(a.height, b.height).coerceAtLeast(1).toFloat()
        if (aspA <= 1.55f && aspB <= 1.55f) {
            return areaRatio >= 0.56f && wRatio >= 0.65f && hRatio >= 0.65f
        }
        // For multi-eye chains (e.g. 3+3 or 1+2), both halves share nearly uniform orthogonal thickness
        // and each side is at least ~1 circular eyeball wide along the split axis.
        val orthoRatio = if (horizontalSplit) hRatio else wRatio
        val minAlongSplit = if (horizontalSplit) min(a.width, b.width) else min(a.height, b.height)
        val maxOrtho = if (horizontalSplit) max(a.height, b.height) else max(a.width, b.width)
        val splitAxisRatio = if (horizontalSplit) wRatio else hRatio
        return orthoRatio >= 0.72f &&
            minAlongSplit >= maxOrtho * 0.65f &&
            splitAxisRatio >= 0.18f &&
            areaRatio >= 0.18f
    }

    private fun estimateBorderBgColor(proxyPixels: IntArray, pw: Int, ph: Int): Triple<Int, Int, Int> {
        val coords = listOf(
            0 to 0, (pw - 1) to 0, 0 to (ph - 1), (pw - 1) to (ph - 1),
            (pw / 2) to 0, (pw / 2) to (ph - 1), 0 to (ph / 2), (pw - 1) to (ph / 2)
        )
        val rs = IntArray(coords.size)
        val gs = IntArray(coords.size)
        val bs = IntArray(coords.size)
        for (i in coords.indices) {
            val (x, y) = coords[i]
            val p = proxyPixels[y * pw + x]
            rs[i] = (p ushr 16) and 0xFF
            gs[i] = (p ushr 8) and 0xFF
            bs[i] = p and 0xFF
        }
        rs.sort(); gs.sort(); bs.sort()
        val mid = coords.size / 2
        return Triple(rs[mid], gs[mid], bs[mid])
    }

    private fun extractConnectedComponents(
        fg: BooleanArray,
        pw: Int,
        ph: Int
    ): List<ProxyComponent> {
        val visited = BooleanArray(pw * ph)
        val queue = IntArray(pw * ph)
        val result = ArrayList<ProxyComponent>()

        for (start in fg.indices) {
            if (!fg[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true

            var minX = pw
            var maxX = -1
            var minY = ph
            var maxY = -1
            var fgArea = 0

            while (head < tail) {
                val idx = queue[head++]
                val x = idx % pw
                val y = idx / pw

                fgArea++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                val yStart = if (y > 0) y - 1 else 0
                val yEnd = if (y + 1 < ph) y + 1 else ph - 1
                val xStart = if (x > 0) x - 1 else 0
                val xEnd = if (x + 1 < pw) x + 1 else pw - 1
                for (ny in yStart..yEnd) {
                    val rowOff = ny * pw
                    for (nx in xStart..xEnd) {
                        val n = rowOff + nx
                        if (fg[n] && !visited[n]) {
                            visited[n] = true
                            queue[tail++] = n
                        }
                    }
                }
            }

            if (fgArea > 0 && maxX >= minX && maxY >= minY) {
                result.add(ProxyComponent(minX, maxX, minY, maxY, fgArea))
            }
        }
        return result
    }

    private fun tighterSubBounds(
        fg: BooleanArray,
        pw: Int,
        x0: Int,
        x1: Int,
        y0: Int,
        y1: Int
    ): ProxyComponent? {
        val w = (x1 - x0 + 1).coerceAtLeast(1)
        val h = (y1 - y0 + 1).coerceAtLeast(1)
        val colCounts = IntArray(w)
        val rowCounts = IntArray(h)
        var peakCol = 0
        var peakRow = 0
        var area = 0
        for (y in y0..y1) {
            val off = y * pw
            for (x in x0..x1) {
                if (fg[off + x]) {
                    area++
                    colCounts[x - x0]++
                    rowCounts[y - y0]++
                }
            }
        }
        if (area <= 0) return null
        for (c in colCounts) if (c > peakCol) peakCol = c
        for (r in rowCounts) if (r > peakRow) peakRow = r

        // Trim thin connecting shadow stubs near cut boundaries (<18% of main body thickness)
        val minCol = (peakCol * 0.18f).roundToInt().coerceAtLeast(1)
        val minRow = (peakRow * 0.18f).roundToInt().coerceAtLeast(1)
        var minX = x0
        while (minX < x1 && colCounts[minX - x0] < minCol) minX++
        var maxX = x1
        while (maxX > minX && colCounts[maxX - x0] < minCol) maxX--
        var minY = y0
        while (minY < y1 && rowCounts[minY - y0] < minRow) minY++
        var maxY = y1
        while (maxY > minY && rowCounts[maxY - y0] < minRow) maxY--

        var trimmedArea = 0
        for (y in minY..maxY) {
            val off = y * pw
            for (x in minX..maxX) {
                if (fg[off + x]) trimmedArea++
            }
        }
        return if (trimmedArea > 0 && maxX >= minX && maxY >= minY) {
            ProxyComponent(minX, maxX, minY, maxY, trimmedArea)
        } else {
            null
        }
    }

    private fun sortReadingOrder(items: List<ProxyComponent>): List<Pair<ProxyComponent, Pair<Int, Int>>> {
        val avgH = items.map { it.height }.average().toFloat().coerceAtLeast(1f)
        val rowTol = avgH * 0.55f
        val byY = items.sortedBy { it.centerY }

        val rows = ArrayList<MutableList<ProxyComponent>>()
        for (comp in byY) {
            val targetRow = rows.lastOrNull()
            if (targetRow == null) {
                rows.add(mutableListOf(comp))
            } else {
                val rowMeanY = targetRow.map { it.centerY }.average().toFloat()
                if (abs(comp.centerY - rowMeanY) <= rowTol) {
                    targetRow.add(comp)
                } else {
                    rows.add(mutableListOf(comp))
                }
            }
        }

        val ordered = ArrayList<Pair<ProxyComponent, Pair<Int, Int>>>(items.size)
        rows.forEachIndexed { rowIdx, row ->
            row.sortBy { it.centerX }
            row.forEachIndexed { colIdx, comp ->
                ordered.add(comp to (rowIdx to colIdx))
            }
        }
        return ordered
    }

    private fun buildRegions(
        ordered: List<Pair<ProxyComponent, Pair<Int, Int>>>,
        srcW: Int,
        srcH: Int,
        pw: Int,
        ph: Int,
        proxyFg: BooleanArray? = null
    ): List<DetectedEyeRegion> {
        val sxScale = srcW.toFloat() / pw.toFloat()
        val syScale = srcH.toFloat() / ph.toFloat()
        val areaScale = sxScale * syScale

        fun clampProxyOutwardX(comp: ProxyComponent, desiredMinX: Int, desiredMaxX: Int): Pair<Int, Int> {
            val fg = proxyFg ?: return desiredMinX to desiredMaxX
            if (fg.size < pw * ph) return desiredMinX to desiredMaxX
            var safeL = comp.minX
            var sawGap = false
            for (x in (comp.minX - 1) downTo desiredMinX.coerceAtLeast(0)) {
                var hasFg = false
                for (y in comp.minY..comp.maxY) {
                    if (fg[y * pw + x]) { hasFg = true; break }
                }
                if (!hasFg) {
                    sawGap = true
                    safeL = x
                } else if (sawGap) {
                    break
                } else {
                    safeL = x
                }
            }
            var safeR = comp.maxX
            sawGap = false
            for (x in (comp.maxX + 1)..desiredMaxX.coerceAtMost(pw - 1)) {
                var hasFg = false
                for (y in comp.minY..comp.maxY) {
                    if (fg[y * pw + x]) { hasFg = true; break }
                }
                if (!hasFg) {
                    sawGap = true
                    safeR = x
                } else if (sawGap) {
                    break
                } else {
                    safeR = x
                }
            }
            return safeL to safeR
        }

        fun clampProxyOutwardY(comp: ProxyComponent, desiredMinY: Int, desiredMaxY: Int): Pair<Int, Int> {
            val fg = proxyFg ?: return desiredMinY to desiredMaxY
            if (fg.size < pw * ph) return desiredMinY to desiredMaxY
            var safeT = comp.minY
            var sawGap = false
            for (y in (comp.minY - 1) downTo desiredMinY.coerceAtLeast(0)) {
                var hasFg = false
                for (x in comp.minX..comp.maxX) {
                    if (fg[y * pw + x]) { hasFg = true; break }
                }
                if (!hasFg) {
                    sawGap = true
                    safeT = y
                } else if (sawGap) {
                    break
                } else {
                    safeT = y
                }
            }
            var safeB = comp.maxY
            sawGap = false
            for (y in (comp.maxY + 1)..desiredMaxY.coerceAtMost(ph - 1)) {
                var hasFg = false
                for (x in comp.minX..comp.maxX) {
                    if (fg[y * pw + x]) { hasFg = true; break }
                }
                if (!hasFg) {
                    sawGap = true
                    safeB = y
                } else if (sawGap) {
                    break
                } else {
                    safeB = y
                }
            }
            return safeT to safeB
        }

        val srcBoxes = ordered.mapIndexed { idx, (c, rowCol) ->
            val l = (c.minX * sxScale).roundToInt().coerceIn(0, srcW - 1)
            val t = (c.minY * syScale).roundToInt().coerceIn(0, srcH - 1)
            val r = ((c.maxX + 1) * sxScale).roundToInt().coerceIn(l + 1, srcW)
            val b = ((c.maxY + 1) * syScale).roundToInt().coerceIn(t + 1, srcH)
            val cx = (l + r) * 0.5f
            val cy = (t + b) * 0.5f
            Triple(intArrayOf(idx, l, t, r, b, rowCol.first, rowCol.second, c.minX, c.maxX, c.minY, c.maxY), cx to cy, (c.area * areaScale).roundToInt())
        }

        return srcBoxes.mapIndexed { idx, (ints, center, area) ->
            val l = ints[1]
            val t = ints[2]
            val r = ints[3]
            val b = ints[4]
            val bw = r - l
            val bh = b - t
            val cx = center.first
            val cy = center.second

            // Crisp symmetric anti-alias cushion clamped cleanly between neighbors and undetected foreground speckles
            val padX = max((bw * 0.06f).roundToInt(), (sxScale * 1.5f).roundToInt()).coerceIn(2, 10)
            val padY = max((bh * 0.06f).roundToInt(), (syScale * 1.5f).roundToInt()).coerceIn(2, 10)
            var cropL = (l - padX).coerceAtLeast(0)
            var cropT = (t - padY).coerceAtLeast(0)
            var cropR = (r + padX).coerceAtMost(srcW)
            var cropB = (b + padY).coerceAtMost(srcH)

            if (proxyFg != null && proxyFg.size >= pw * ph) {
                val proxyComp = ordered[idx].first
                val desMinX = (cropL / sxScale).toInt().coerceIn(0, proxyComp.minX)
                val desMaxX = ((cropR / sxScale).roundToInt() - 1).coerceIn(proxyComp.maxX, pw - 1)
                val desMinY = (cropT / syScale).toInt().coerceIn(0, proxyComp.minY)
                val desMaxY = ((cropB / syScale).roundToInt() - 1).coerceIn(proxyComp.maxY, ph - 1)
                val (sPX0, sPX1) = clampProxyOutwardX(proxyComp, desMinX, desMaxX)
                val (sPY0, sPY1) = clampProxyOutwardY(proxyComp, desMinY, desMaxY)
                cropL = max(cropL, (sPX0 * sxScale).roundToInt().coerceAtMost(l))
                cropR = min(cropR, ((sPX1 + 1) * sxScale).roundToInt().coerceAtLeast(r))
                cropT = max(cropT, (sPY0 * syScale).roundToInt().coerceAtMost(t))
                cropB = min(cropB, ((sPY1 + 1) * syScale).roundToInt().coerceAtLeast(b))
            }

            for (j in srcBoxes.indices) {
                if (j == idx) continue
                val otherInts = srcBoxes[j].first
                val ol = otherInts[1]
                val ot = otherInts[2]
                val or = otherInts[3]
                val ob = otherInts[4]
                if (cropB > ot && cropT < ob) {
                    if (or <= l) cropL = max(cropL, (or + l) / 2)
                    if (ol >= r) cropR = min(cropR, (r + ol + 1) / 2)
                }
                if (cropR > ol && cropL < or) {
                    if (ob <= t) cropT = max(cropT, (ob + t) / 2)
                    if (ot >= b) cropB = min(cropB, (b + ot + 1) / 2)
                }
            }

            cropL = min(cropL, l)
            cropT = min(cropT, t)
            cropR = max(cropR, r).coerceAtMost(srcW)
            cropB = max(cropB, b).coerceAtMost(srcH)

            val cropW = (cropR - cropL).coerceAtLeast(1)
            val cropH = (cropB - cropT).coerceAtLeast(1)

            DetectedEyeRegion(
                index = idx,
                boundsLeft = l,
                boundsTop = t,
                boundsRight = r,
                boundsBottom = b,
                cropLeft = cropL,
                cropTop = cropT,
                cropSize = max(cropW, cropH),
                centerX = cx,
                centerY = cy,
                areaPixels = area,
                rowIndex = ints[5],
                colIndex = ints[6],
                cropWidth = cropW,
                cropHeight = cropH
            )
        }
    }

    private fun buildFingerprint(
        raster: DecodedRaster,
        region: DetectedEyeRegion,
        usesAlphaMask: Boolean,
        bgR: Int,
        bgG: Int,
        bgB: Int
    ): RegionFingerprint {
        val patch = IntArray(PATCH_SIZE * PATCH_SIZE * 3)
        val bw = (region.boundsRight - region.boundsLeft).coerceAtLeast(1)
        val bh = (region.boundsBottom - region.boundsTop).coerceAtLeast(1)
        val pixels = raster.argbPixels

        var k = 0
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        for (py in 0 until PATCH_SIZE) {
            val sy = (region.boundsTop + ((py + 0.5f) / PATCH_SIZE * bh)).toInt().coerceIn(0, raster.height - 1)
            val rowOff = sy * raster.width
            for (px in 0 until PATCH_SIZE) {
                val sx = (region.boundsLeft + ((px + 0.5f) / PATCH_SIZE * bw)).toInt().coerceIn(0, raster.width - 1)
                val argb = pixels[rowOff + sx]
                val a = ((argb ushr 24) and 0xFF) / 255f
                val rr = (argb ushr 16) and 0xFF
                val gg = (argb ushr 8) and 0xFF
                val bb = argb and 0xFF
                // Composite onto uniform background so transparent & matte PNGs compare uniformly
                val pr = (rr * a + bgR * (1f - a)).roundToInt().coerceIn(0, 255)
                val pg = (gg * a + bgG * (1f - a)).roundToInt().coerceIn(0, 255)
                val pb = (bb * a + bgB * (1f - a)).roundToInt().coerceIn(0, 255)
                patch[k++] = pr
                patch[k++] = pg
                patch[k++] = pb
                sumR += pr
                sumG += pg
                sumB += pb
            }
        }
        val count = PATCH_SIZE * PATCH_SIZE
        val effectiveBg = if (usesAlphaMask) Triple(255, 255, 255) else Triple(bgR, bgG, bgB)
        return RegionFingerprint(
            patchPremulRgb = patch,
            bgR = effectiveBg.first,
            bgG = effectiveBg.second,
            bgB = effectiveBg.third,
            meanR = (sumR / count).toInt(),
            meanG = (sumG / count).toInt(),
            meanB = (sumB / count).toInt()
        )
    }

    private data class MatchMetrics(
        val meanSim: Float,
        val strongDiffFraction: Float,
        val chromaDiffFraction: Float,
        val meanChromaShift: Float
    )

    private fun computeMatchScore(a: RegionFingerprint, b: RegionFingerprint, mirrorB: Boolean): MatchMetrics {
        var weightedDiff = 0f
        var activeWeight = 0f
        var activeCount = 0
        var strongDiffCount = 0
        var chromaDiffCount = 0
        var chromaShiftSum = 0f
        val pa = a.patchPremulRgb
        val pb = b.patchPremulRgb

        for (y in 0 until PATCH_SIZE) {
            for (x in 0 until PATCH_SIZE) {
                val idxA = (y * PATCH_SIZE + x) * 3
                val bx = if (mirrorB) (PATCH_SIZE - 1 - x) else x
                val idxB = (y * PATCH_SIZE + bx) * 3

                val ar = pa[idxA]; val ag = pa[idxA + 1]; val ab = pa[idxA + 2]
                val br = pb[idxB]; val bg = pb[idxB + 1]; val bb = pb[idxB + 2]

                val distA = max(abs(ar - a.bgR), max(abs(ag - a.bgG), abs(ab - a.bgB)))
                val distB = max(abs(br - b.bgR), max(abs(bg - b.bgG), abs(bb - b.bgB)))
                val isForeground = max(distA, distB) > 20
                val w = if (isForeground) 1f else 0.1f

                val maxChDiff = max(abs(ar - br), max(abs(ag - bg), abs(ab - bb)))
                if (isForeground) {
                    activeCount++
                    if (maxChDiff > 32) strongDiffCount++
                    val chromaShift = (abs((ar - ag) - (br - bg)) +
                        abs((ag - ab) - (bg - bb)) +
                        abs((ar - ab) - (br - bb))) / 3f
                    chromaShiftSum += chromaShift
                    if (chromaShift > 18f) chromaDiffCount++
                }

                val rgbDiff = (abs(ar - br) + abs(ag - bg) + abs(ab - bb)) / (3f * 255f)
                weightedDiff += rgbDiff * w
                activeWeight += w
            }
        }
        val meanSim = if (activeWeight <= 0f) 1f else (1f - (weightedDiff / activeWeight)).coerceIn(0f, 1f)
        val strongDiffFraction = if (activeCount <= 0) 0f else strongDiffCount.toFloat() / activeCount.toFloat()
        val chromaDiffFraction = if (activeCount <= 0) 0f else chromaDiffCount.toFloat() / activeCount.toFloat()
        val meanChromaShift = if (activeCount <= 0) 0f else chromaShiftSum / activeCount.toFloat()
        return MatchMetrics(meanSim, strongDiffFraction, chromaDiffFraction, meanChromaShift)
    }

    private fun isSameEyeDesign(fps: List<RegionFingerprint>, idxA: Int, idxB: Int): Boolean {
        val a = fps[idxA]
        val b = fps[idxB]
        // Fast O(1) mean color reject speeds up 400+ pair deduplication cleanly without touching 24x24 patch
        val meanDelta = max(abs(a.meanR - b.meanR), max(abs(a.meanG - b.meanG), abs(a.meanB - b.meanB)))
        if (meanDelta > 34) return false

        fun passes(m: MatchMetrics): Boolean =
            m.meanSim >= SIMILARITY_THRESHOLD &&
                m.strongDiffFraction <= MAX_STRONG_DIFF_FRACTION &&
                m.chromaDiffFraction <= MAX_CHROMA_DIFF_FRACTION &&
                m.meanChromaShift <= MAX_MEAN_CHROMA_SHIFT

        if (passes(computeMatchScore(a, b, mirrorB = false))) return true
        return passes(computeMatchScore(a, b, mirrorB = true))
    }

    private fun greedyDeduplicate(indices: List<Int>, fps: List<RegionFingerprint>): List<Int> {
        val kept = ArrayList<Int>()
        for (idx in indices) {
            val dup = kept.any { rep -> isSameEyeDesign(fps, rep, idx) }
            if (!dup) kept.add(idx)
        }
        return kept
    }

    private fun isSamePairDesign(fps: List<RegionFingerprint>, pA: Pair<Int, Int>, pB: Pair<Int, Int>): Boolean {
        val direct = isSameEyeDesign(fps, pA.first, pB.first) && isSameEyeDesign(fps, pA.second, pB.second)
        val crossed = isSameEyeDesign(fps, pA.first, pB.second) && isSameEyeDesign(fps, pA.second, pB.first)
        return direct || crossed
    }

    private fun buildSplitPlan(
        srcW: Int,
        srcH: Int,
        regions: List<DetectedEyeRegion>,
        fps: List<RegionFingerprint>,
        outerFps: List<OuterIrisFingerprint>
    ): EyeAutoSplitPlan {
        val all = regions.indices.toList()
        return when (regions.size) {
            0, 1 -> singleOrEmptyPlan(srcW, srcH, regions)
            2 -> {
                val symmetric = isSameEyeDesign(fps, 0, 1)
                val pairs = listOf(0 to 1)
                if (symmetric) {
                    EyeAutoSplitPlan(
                        sourceWidth = srcW,
                        sourceHeight = srcH,
                        topology = EyeSheetTopology.ONE_PAIR_SYMMETRIC,
                        regions = regions,
                        recommendedIndices = listOf(0),
                        pairRepresentativeIndices = listOf(0, 1),
                        allIndices = all,
                        pairGroups = pairs,
                        dedupedPairGroups = pairs,
                        summaryTitle = "检测到 1 对（2 颗）同款眼珠",
                        summaryDetail = "自动按【左+右成对】绑定为 1 对，铺满整页排布时左右两眼始终两两相伴。"
                    )
                } else {
                    val mDirect = computeMatchScore(fps[0], fps[1], mirrorB = false)
                    val mMirror = computeMatchScore(fps[0], fps[1], mirrorB = true)
                    val bestChromaDiff = min(mDirect.chromaDiffFraction, mMirror.chromaDiffFraction)
                    val meanDelta = max(
                        abs(fps[0].meanR - fps[1].meanR),
                        max(abs(fps[0].meanG - fps[1].meanG), abs(fps[0].meanB - fps[1].meanB))
                    )
                    val looksLikeTwoDistinctEyes = meanDelta > 45 || bestChromaDiff > 0.25f
                    EyeAutoSplitPlan(
                        sourceWidth = srcW,
                        sourceHeight = srcH,
                        topology = EyeSheetTopology.ONE_PAIR_ASYMMETRIC,
                        regions = regions,
                        recommendedIndices = listOf(0, 1),
                        pairRepresentativeIndices = listOf(0, 1),
                        allIndices = all,
                        pairGroups = pairs,
                        dedupedPairGroups = pairs,
                        summaryTitle = if (looksLikeTwoDistinctEyes) {
                            "检测到 2 颗外观不同的眼珠"
                        } else {
                            "检测到 1 对（2 颗）左/右独立高光对眼"
                        },
                        summaryDetail = if (looksLikeTwoDistinctEyes) {
                            "两只眼珠差异较大（可能是异瞳对眼，也可能是 2 颗不同款单眼）：可保持成对导入，也可直接点下方「按独立单颗拆开导入」避免绑成一对。"
                        } else {
                            "自动将左眼与右眼绑定为 1 对（保留各自高光细节，铺满整页两两成对印刷）。"
                        },
                        suggestSingleImportByDefault = looksLikeTwoDistinctEyes
                    )
                }
            }
            4 -> {
                // Pair 1 = (0, 1), Pair 2 = (2, 3) (supports both 2x2 grid and 1x4 strip)
                val pairs = listOf(0 to 1, 2 to 3)
                val pairsIdentical = isSamePairDesign(fps, pairs[0], pairs[1])

                if (pairsIdentical) {
                    val leftRightSymmetric = isSameEyeDesign(fps, 0, 1)
                    val rec = if (leftRightSymmetric) listOf(0) else listOf(0, 1)
                    val detail = "检测到 2 对重复对眼（#1+#2 与 #3+#4 同款），推荐去重折合为 1 对（左+右成对铺满整页）；亦可保留 2 对各自两两成对。"
                    EyeAutoSplitPlan(
                        sourceWidth = srcW,
                        sourceHeight = srcH,
                        topology = EyeSheetTopology.TWO_PAIRS_IDENTICAL,
                        regions = regions,
                        recommendedIndices = rec,
                        pairRepresentativeIndices = listOf(0, 1),
                        allIndices = all,
                        pairGroups = pairs,
                        dedupedPairGroups = listOf(0 to 1),
                        summaryTitle = "检测到 2 对（4 颗）重复眼珠 · 已去重折合为 1 对",
                        summaryDetail = detail
                    )
                } else {
                    val rec1 = if (isSameEyeDesign(fps, 0, 1)) listOf(0) else listOf(0, 1)
                    val rec2 = if (isSameEyeDesign(fps, 2, 3)) listOf(2) else listOf(2, 3)
                    val rec = greedyDeduplicate(rec1 + rec2, fps)
                    val cf = analyzeAndGroupPairColorFamilies(regions, outerFps, pairs, pairs)
                    val detail = if (cf.familyCount > 0) {
                        "检测到同色双款对眼（如无爱心/有爱心），已自动绑定为同色小组，在「同色分块避让」时将紧挨排在一起。"
                    } else {
                        "已按行分组绑定为第 1 对（#1+#2）与第 2 对（#3+#4），两两成对并默认铺满整页。"
                    }
                    EyeAutoSplitPlan(
                        sourceWidth = srcW,
                        sourceHeight = srcH,
                        topology = EyeSheetTopology.TWO_PAIRS_DISTINCT,
                        regions = regions,
                        recommendedIndices = rec,
                        pairRepresentativeIndices = listOf(0, 1),
                        allIndices = all,
                        pairGroups = cf.orderedPairs,
                        dedupedPairGroups = cf.orderedDeduped,
                        summaryTitle = "检测到 2 对（4 颗）眼珠 · 已自动两两成对",
                        summaryDetail = detail,
                        pairColorFamilyIndices = if (cf.familyCount > 0) cf.pairColorFamilyIndices else null,
                        pairSwatchArgbs = cf.pairSwatchArgbs
                    )
                }
            }
            else -> {
                val rec = greedyDeduplicate(all, fps)
                val pairs = buildSmartPairs(regions, fps)
                val dedupedPairs = ArrayList<Pair<Int, Int>>()
                val isCatalogSheet = pairs.size >= 3
                for (p in pairs) {
                    val isDup = if (isCatalogSheet) {
                        dedupedPairs.any { existing -> isNearIdenticalCatalogPair(fps, existing, p) }
                    } else {
                        dedupedPairs.any { existing -> isSamePairDesign(fps, existing, p) }
                    }
                    if (!isDup) {
                        dedupedPairs.add(p)
                    }
                }
                // Guard against subpixel rounding dropping a single item inside a uniform multi-row grid (PC parity)
                val guardedDeduped = if (isCatalogSheet && dedupedPairs.size < pairs.size) {
                    val rawRowCounts = pairs.groupBy { regions[it.first].rowIndex }.mapValues { it.value.size }
                    val vals = rawRowCounts.values.toList()
                    if (vals.size >= 3 && vals.all { it >= 2 && it == vals[0] }) {
                        val dedupSet = dedupedPairs.toHashSet()
                        val keptPerRow = rawRowCounts.keys.map { rIdx ->
                            pairs.count { regions[it.first].rowIndex == rIdx && it in dedupSet }
                        }
                        if (keptPerRow.any { it in 2 until vals[0] }) pairs.toList() else dedupedPairs
                    } else {
                        dedupedPairs
                    }
                } else {
                    dedupedPairs
                }

                val cf = analyzeAndGroupPairColorFamilies(regions, outerFps, pairs, guardedDeduped)
                val duplicateCount = (cf.orderedPairs.size - cf.orderedDeduped.size).coerceAtLeast(0)
                EyeAutoSplitPlan(
                    sourceWidth = srcW,
                    sourceHeight = srcH,
                    topology = EyeSheetTopology.MULTI_EYE_GRID,
                    regions = regions,
                    recommendedIndices = rec,
                    pairRepresentativeIndices = if (regions.size >= 2) listOf(0, 1) else rec,
                    allIndices = all,
                    pairGroups = cf.orderedPairs,
                    dedupedPairGroups = cf.orderedDeduped,
                    summaryTitle = when {
                        cf.orderedPairs.isNotEmpty() && duplicateCount > 0 ->
                            "共识别 ${cf.orderedPairs.size} 对（${regions.size} 颗）· 已自动去重为 ${cf.orderedDeduped.size} 对"
                        cf.orderedPairs.isNotEmpty() ->
                            "共识别 ${cf.orderedPairs.size} 对不同色眼珠（${regions.size} 颗）"
                        else ->
                            "检测到 ${regions.size} 颗独立眼珠"
                    },
                    summaryDetail = when {
                        cf.orderedDeduped.isNotEmpty() && cf.familyCount > 0 ->
                            "检测到 ${cf.familyCount} 组同色双款/多款（共 ${cf.orderedDeduped.size} 对），已自动按同色相邻排序并绑定同色小组。"
                        cf.orderedDeduped.isNotEmpty() && duplicateCount > 0 ->
                            "已自动跳过 $duplicateCount 组完全相同的重复对，保留 ${cf.orderedDeduped.size} 对不同款式/配色默认勾选，确认后统一选尺寸排版。"
                        cf.orderedDeduped.isNotEmpty() ->
                            "已全部识别为 ${cf.orderedDeduped.size} 对左右成对素材，默认全选，确认后统一选尺寸按原方式铺满整页。"
                        else ->
                            "已按视觉特征智能去重为 ${rec.size} 款独立眼珠，也可全部拆开导入。"
                    },
                    pairColorFamilyIndices = if (cf.familyCount > 0) cf.pairColorFamilyIndices else null,
                    pairSwatchArgbs = cf.pairSwatchArgbs
                )
            }
        }
    }

    private data class PairColorFamilyGroupingResult(
        val orderedPairs: List<Pair<Int, Int>>,
        val orderedDeduped: List<Pair<Int, Int>>,
        val pairColorFamilyIndices: List<Int>,
        val pairSwatchArgbs: List<Int>,
        val familyCount: Int
    )

    private fun isNearIdenticalCatalogPair(
        fps: List<RegionFingerprint>,
        a: Pair<Int, Int>,
        b: Pair<Int, Int>
    ): Boolean {
        fun exactEye(idxA: Int, idxB: Int): Boolean {
            val fa = fps[idxA]
            val fb = fps[idxB]
            val rgbDiff = abs(fa.meanR - fb.meanR) + abs(fa.meanG - fb.meanG) + abs(fa.meanB - fb.meanB)
            if (rgbDiff >= 5) return false
            val sc = computeMatchScore(fa, fb, mirrorB = false)
            return sc.meanSim >= 0.985f && sc.strongDiffFraction == 0f
        }
        return exactEye(a.first, b.first) && exactEye(a.second, b.second)
    }

    /**
     * 1:1 port of PC `PsdAnalyzers.AnalyzeAndGroupPairColorFamilies`:
     * Detects vertically stacked or horizontally adjacent same-color variants (e.g. plain + heart pupil),
     * reorders same-color pairs adjacent to one another, and emits 1-based color family indices & swatches.
     */
    private fun analyzeAndGroupPairColorFamilies(
        regions: List<DetectedEyeRegion>,
        outerFps: List<OuterIrisFingerprint>,
        pairs: List<Pair<Int, Int>>,
        deduped: List<Pair<Int, Int>>
    ): PairColorFamilyGroupingResult {
        if (pairs.isEmpty()) {
            return PairColorFamilyGroupingResult(pairs, deduped, emptyList(), emptyList(), 0)
        }
        val defaultSwatches = pairs.map { outerFps[it.first].swatchArgb }
        if (deduped.size < 2 || deduped.size > 60) {
            return PairColorFamilyGroupingResult(pairs, deduped, List(pairs.size) { 0 }, defaultSwatches, 0)
        }

        val m = deduped.size
        val parent = IntArray(m) { it }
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

        fun pairCenterX(p: Pair<Int, Int>): Float = (regions[p.first].centerX + regions[p.second].centerX) * 0.5f
        fun pairWidth(p: Pair<Int, Int>): Float = max(
            1f,
            (max(regions[p.first].boundsRight, regions[p.second].boundsRight) -
                min(regions[p.first].boundsLeft, regions[p.second].boundsLeft)).toFloat()
        )
        fun pairRow(p: Pair<Int, Int>): Int = regions[p.first].rowIndex

        val avgPairW = deduped.map { pairWidth(it) }.average().toFloat()
        val requireDistinctInner = m > 40
        var verticalMatched = 0

        // Pass 1: Vertically aligned same-color variants in consecutive rows (e.g. 2x2 plain+heart blocks)
        for (i in 0 until m) {
            val rowA = pairRow(deduped[i])
            val cxA = pairCenterX(deduped[i])
            val fpA = outerFps[deduped[i].first]
            var bestJ = -1
            var bestDist = Float.MAX_VALUE
            for (j in i + 1 until m) {
                if (pairRow(deduped[j]) != rowA + 1) continue
                val cxB = pairCenterX(deduped[j])
                if (abs(cxA - cxB) > avgPairW * 0.34f) continue
                val fpB = outerFps[deduped[j].first]
                if (!OuterIrisColorCore.isSameColorVariant(fpA, fpB, requireDistinctInner)) continue
                val cmp = OuterIrisColorCore.compare(fpA, fpB)
                if (cmp.meanRgbDistance < bestDist) {
                    bestDist = cmp.meanRgbDistance
                    bestJ = j
                }
            }
            if (bestJ >= 0) {
                union(i, bestJ)
                verticalMatched++
            }
        }

        // Pass 2: Horizontally adjacent same-color variants in the same row when no vertical blocks were detected
        if (verticalMatched == 0 && m <= 40) {
            for (i in 0 until m - 1) {
                if (pairRow(deduped[i]) != pairRow(deduped[i + 1])) continue
                val fpA = outerFps[deduped[i].first]
                val fpB = outerFps[deduped[i + 1].first]
                if (OuterIrisColorCore.isSameColorVariant(fpA, fpB, requireDistinctInner = true)) {
                    union(i, i + 1)
                }
            }
        }

        val clusters = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until m) {
            clusters.getOrPut(find(i)) { mutableListOf() }.add(i)
        }
        val multiRoots = clusters.filterValues { it.size >= 2 }.keys
        if (multiRoots.isEmpty()) {
            return PairColorFamilyGroupingResult(pairs, deduped, List(pairs.size) { 0 }, defaultSwatches, 0)
        }

        var nextFam = 1
        val orderedDeduped = ArrayList<Pair<Int, Int>>(m)
        val dedupFamilyIdx = HashMap<Pair<Int, Int>, Int>()
        for ((_, memberIndices) in clusters.entries.sortedBy { it.value.first() }) {
            val famIdx = if (memberIndices.size >= 2) nextFam++ else 0
            for (idx in memberIndices) {
                val p = deduped[idx]
                orderedDeduped.add(p)
                dedupFamilyIdx[p] = famIdx
            }
        }

        val dedupSet = orderedDeduped.toHashSet()
        val orderedPairs = ArrayList<Pair<Int, Int>>(pairs.size)
        orderedPairs.addAll(orderedDeduped)
        for (p in pairs) {
            if (p !in dedupSet) orderedPairs.add(p)
        }

        val famIndices = orderedPairs.map { dedupFamilyIdx[it] ?: 0 }
        val swatches = orderedPairs.map { outerFps[it.first].swatchArgb }
        return PairColorFamilyGroupingResult(orderedPairs, orderedDeduped, famIndices, swatches, nextFam - 1)
    }

    /**
     * Pairs detected eye regions using reciprocal baseline horizontal chains + 1D DP cost minimization
     * so staggered collage blocks and mismatched row offsets never cross-pair wrong rows or neighbors.
     */
    private fun buildSmartPairs(
        regions: List<DetectedEyeRegion>,
        fps: List<RegionFingerprint>
    ): List<Pair<Int, Int>> {
        val n = regions.size
        if (n < 2) return emptyList()

        val ws = IntArray(n) { (regions[it].boundsRight - regions[it].boundsLeft).coerceAtLeast(1) }
        val hs = IntArray(n) { (regions[it].boundsBottom - regions[it].boundsTop).coerceAtLeast(1) }
        val rightOf = IntArray(n) { -1 }
        val bestLeftScore = FloatArray(n) { Float.MAX_VALUE }
        val bestLeftSrc = IntArray(n) { -1 }

        for (i in 0 until n) {
            val a = regions[i]
            var bestJ = -1
            var bestGap = Float.MAX_VALUE
            for (j in 0 until n) {
                if (i == j) continue
                val b = regions[j]
                val minW = min(ws[i], ws[j]).toFloat()
                val maxW = max(ws[i], ws[j]).toFloat()
                val minH = min(hs[i], hs[j]).toFloat()
                val maxH = max(hs[i], hs[j]).toFloat()
                if (b.centerX <= a.centerX + minW * 0.4f) continue
                val dy = abs(b.centerY - a.centerY)
                if (dy > minH * 0.36f) continue
                if (minH / maxH < 0.72f) continue
                val gap = (b.boundsLeft - a.boundsRight).toFloat()
                if (gap < -minW * 0.25f || gap > maxW * 1.85f) continue
                if (gap < bestGap) {
                    bestGap = gap
                    bestJ = j
                }
            }
            if (bestJ >= 0) {
                val dy = abs(regions[bestJ].centerY - a.centerY)
                val edgeScore = bestGap + dy * 2f
                rightOf[i] = bestJ
                if (edgeScore < bestLeftScore[bestJ]) {
                    bestLeftScore[bestJ] = edgeScore
                    bestLeftSrc[bestJ] = i
                }
            }
        }

        // Keep strictly reciprocal 1:1 links to isolate staggered blocks cleanly
        val hasLeft = BooleanArray(n)
        for (i in 0 until n) {
            val j = rightOf[i]
            if (j >= 0) {
                if (bestLeftSrc[j] == i) {
                    hasLeft[j] = true
                } else {
                    rightOf[i] = -1
                }
            }
        }

        val runs = ArrayList<List<Int>>()
        for (i in 0 until n) {
            if (!hasLeft[i]) {
                val run = ArrayList<Int>()
                var cur = i
                run.add(cur)
                while (rightOf[cur] >= 0) {
                    cur = rightOf[cur]
                    run.add(cur)
                }
                runs.add(run)
            }
        }

        // Fallback for pure single-column vertical sheets where every horizontal run is length 1
        if (runs.all { it.size == 1 }) {
            return (0 until n - 1 step 2).map { regions[it].index to regions[it + 1].index }
        }

        val pairs = ArrayList<Pair<Int, Int>>(n / 2)
        for (run in runs) {
            if (run.size < 2) continue
            if (run.size == 2) {
                pairs.add(regions[run[0]].index to regions[run[1]].index)
                continue
            }
            val kLen = run.size
            val runGaps = FloatArray(kLen - 1) { k ->
                (regions[run[k + 1]].boundsLeft - regions[run[k]].boundsRight).toFloat().coerceAtLeast(0f)
            }
            val sortedGaps = runGaps.sortedArray()
            val medGap = sortedGaps[sortedGaps.size / 2]

            val dp = FloatArray(kLen + 1)
            val pick = IntArray(kLen + 1)
            val unpairedPenalty = 160f

            for (k in kLen - 1 downTo 0) {
                var best = unpairedPenalty + dp[k + 1]
                var ch = 0
                if (k + 1 < kLen) {
                    val u = regions[run[k]].index
                    val v = regions[run[k + 1]].index
                    val mDirect = computeMatchScore(fps[u], fps[v], mirrorB = false)
                    val mMirror = computeMatchScore(fps[u], fps[v], mirrorB = true)
                    val bestSim = max(mDirect.meanSim, mMirror.meanSim)
                    val bestChroma = min(mDirect.meanChromaShift, mMirror.meanChromaShift)
                    val visualDiff = (1f - bestSim) * 180f + bestChroma * 0.45f
                    val dy = abs(regions[v].centerY - regions[u].centerY)
                    val excessGap = max(0f, runGaps[k] - medGap)
                    val pairCost = visualDiff + excessGap * 3.0f + dy * 4.0f
                    val take = pairCost + dp[k + 2]
                    if (take < best) {
                        best = take
                        ch = 1
                    }
                }
                dp[k] = best
                pick[k] = ch
            }

            var k = 0
            while (k < kLen) {
                if (pick[k] == 1) {
                    pairs.add(regions[run[k]].index to regions[run[k + 1]].index)
                    k += 2
                } else {
                    k += 1
                }
            }
        }

        // Recover adjacent same-row orphans that were skipped by strict DP chains
        val used = pairs.flatMapTo(HashSet()) { listOf(it.first, it.second) }
        val orphans = regions.indices
            .filter { it !in used }
            .sortedWith(compareBy({ regions[it].rowIndex }, { regions[it].centerX }))
        for (idxU in orphans.indices) {
            val u = orphans[idxU]
            if (u in used) continue
            val ru = regions[u]
            var bestV = -1
            var bestScore = Float.MAX_VALUE
            for (idxV in (idxU + 1) until orphans.size) {
                val v = orphans[idxV]
                if (v in used) continue
                val rv = regions[v]
                val minW = min(ws[u], ws[v]).toFloat()
                val maxW = max(ws[u], ws[v]).toFloat()
                val minH = min(hs[u], hs[v]).toFloat()
                val maxH = max(hs[u], hs[v]).toFloat()
                if (rv.centerX <= ru.centerX + minW * 0.4f) continue
                val dy = abs(rv.centerY - ru.centerY)
                if (dy > minH * 0.45f) continue
                if (minH / maxH < 0.72f) continue
                val gap = (rv.boundsLeft - ru.boundsRight).toFloat()
                if (gap < -minW * 0.2f || gap > maxW * 2.0f) continue
                val simDirect = computeMatchScore(fps[u], fps[v], mirrorB = false).meanSim
                val simMirror = computeMatchScore(fps[u], fps[v], mirrorB = true).meanSim
                val bestSim = max(simDirect, simMirror)
                if (bestSim >= 0.84f) {
                    val score = gap + dy * 3f + (1f - bestSim) * 120f
                    if (score < bestScore) {
                        bestScore = score
                        bestV = v
                    }
                }
            }
            if (bestV >= 0) {
                pairs.add(ru.index to regions[bestV].index)
                used.add(u)
                used.add(bestV)
            }
        }

        // Order matched pairs naturally top-to-bottom, left-to-right
        pairs.sortWith(compareBy(
            { min(regions[it.first].centerY, regions[it.second].centerY) },
            { min(regions[it.first].centerX, regions[it.second].centerX) }
        ))
        return pairs
    }

    private fun singleOrEmptyPlan(
        srcW: Int,
        srcH: Int,
        regions: List<DetectedEyeRegion>
    ): EyeAutoSplitPlan {
        val indices = regions.indices.toList()
        return EyeAutoSplitPlan(
            sourceWidth = srcW,
            sourceHeight = srcH,
            topology = EyeSheetTopology.SINGLE_OR_EMPTY,
            regions = regions,
            recommendedIndices = indices,
            pairRepresentativeIndices = indices,
            allIndices = indices,
            summaryTitle = "单颗眼珠原图",
            summaryDetail = "无需切分，直接进入排版。"
        )
    }

    companion object {
        private const val PROXY_MAX_DIM = 1800f
        private const val PATCH_SIZE = 24
        private const val SIMILARITY_THRESHOLD = 0.91f
        private const val MAX_STRONG_DIFF_FRACTION = 0.11f
        private const val MAX_CHROMA_DIFF_FRACTION = 0.10f
        private const val MAX_MEAN_CHROMA_SHIFT = 15f
    }
}
