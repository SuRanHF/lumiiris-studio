package com.bjd.iriscraft.core.psd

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
    val summaryDetail: String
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
        val bgB: Int
    )

    fun analyze(raster: DecodedRaster): EyeAutoSplitPlan {
        val srcW = raster.width
        val srcH = raster.height
        val pixels = raster.argbPixels
        if (srcW <= 1 || srcH <= 1 || pixels.size < srcW * srcH) {
            return singleOrEmptyPlan(srcW, srcH, emptyList())
        }

        // Adaptive proxy resolution: keeps fine gaps cleanly separated even on dense 10~30+ pair sheets
        val proxyMaxDim = if (max(srcW, srcH) > 1200) 896f else 512f
        val scale = min(1f, proxyMaxDim / max(srcW, srcH).toFloat())
        val pw = (srcW * scale).roundToInt().coerceAtLeast(1)
        val ph = (srcH * scale).roundToInt().coerceAtLeast(1)
        val proxyPixels = IntArray(pw * ph)
        val proxyMaxAlpha = IntArray(pw * ph)
        var transparentCells = 0

        for (py in 0 until ph) {
            val sy0 = (py * srcH) / ph
            val sy1 = (((py + 1) * srcH) / ph).coerceIn(sy0 + 1, srcH)
            val cy = ((sy0 + sy1) / 2).coerceIn(0, srcH - 1)
            val outOff = py * pw
            for (px in 0 until pw) {
                val sx0 = (px * srcW) / pw
                val sx1 = (((px + 1) * srcW) / pw).coerceIn(sx0 + 1, srcW)
                val cx = ((sx0 + sx1) / 2).coerceIn(0, srcW - 1)
                var maxA = 0
                var repArgb = pixels[cy * srcW + cx]
                for (sy in sy0 until sy1) {
                    val rowOff = sy * srcW
                    for (sx in sx0 until sx1) {
                        val argb = pixels[rowOff + sx]
                        val a = (argb ushr 24) and 0xFF
                        if (a > maxA) {
                            maxA = a
                            repArgb = argb
                        }
                    }
                }
                proxyPixels[outOff + px] = repArgb
                proxyMaxAlpha[outOff + px] = maxA
                if (maxA < 16) transparentCells++
            }
        }

        val usesAlphaMask = transparentCells.toFloat() / (pw * ph).toFloat() > 0.12f
        val (bgR, bgG, bgB) = if (usesAlphaMask) Triple(255, 255, 255) else estimateBorderBgColor(proxyPixels, pw, ph)
        val minProxyDim = max(4, (min(pw, ph) * 0.032f).roundToInt())

        // Try standard clean threshold first; if opaque halos/drop-shadows welded sheet into 1 giant blob, tighten threshold
        var activeFg = buildForegroundMask(pixels, srcW, srcH, proxyMaxAlpha, pw, ph, usesAlphaMask, bgR, bgG, bgB, diffThreshold = 10)
        var filtered = detectAndSplitComponents(activeFg, pw, ph, minProxyDim)

        if (!usesAlphaMask && filtered.size <= 1) {
            val tightFg = buildForegroundMask(pixels, srcW, srcH, proxyMaxAlpha, pw, ph, usesAlphaMask = false, bgR, bgG, bgB, diffThreshold = 24)
            val tightFiltered = detectAndSplitComponents(tightFg, pw, ph, minProxyDim)
            if (tightFiltered.size >= 2) {
                activeFg = tightFg
                filtered = tightFiltered
            }
        }

        if (filtered.size <= 1) {
            val singleList = filtered.firstOrNull()?.let { comp ->
                buildRegions(listOf(comp to (0 to 0)), srcW, srcH, pw, ph)
            } ?: emptyList()
            return singleOrEmptyPlan(srcW, srcH, singleList)
        }

        // Sort components in row-major reading order (top-to-bottom rows, left-to-right columns)
        val sorted = sortReadingOrder(filtered)
        val regions = buildRegions(sorted, srcW, srcH, pw, ph)

        // Compute normalized visual fingerprints on original high-res raster for similarity matching
        val fingerprints = regions.map { buildFingerprint(raster, it, usesAlphaMask, bgR, bgG, bgB) }
        return buildSplitPlan(srcW, srcH, regions, fingerprints)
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
        val fps = rasters.map { raster ->
            val hasAlpha = raster.argbPixels.any { ((it ushr 24) and 0xFF) < 32 }
            val (bgR, bgG, bgB) = if (hasAlpha) {
                Triple(255, 255, 255)
            } else {
                estimateBorderBgColor(raster.argbPixels, raster.width, raster.height)
            }
            val reg = DetectedEyeRegion(
                index = 0,
                boundsLeft = 0,
                boundsTop = 0,
                boundsRight = raster.width,
                boundsBottom = raster.height,
                cropLeft = 0,
                cropTop = 0,
                cropSize = min(raster.width, raster.height),
                centerX = raster.width * 0.5f,
                centerY = raster.height * 0.5f,
                areaPixels = raster.width * raster.height,
                rowIndex = 0,
                colIndex = 0
            )
            buildFingerprint(raster, reg, hasAlpha, bgR, bgG, bgB)
        }
        return buildSplitPlan(rasters[0].width, rasters[0].height, regions, fps)
    }

    private fun buildForegroundMask(
        pixels: IntArray,
        srcW: Int,
        srcH: Int,
        proxyMaxAlpha: IntArray,
        pw: Int,
        ph: Int,
        usesAlphaMask: Boolean,
        bgR: Int,
        bgG: Int,
        bgB: Int,
        diffThreshold: Int
    ): BooleanArray {
        val fg = BooleanArray(pw * ph)
        for (py in 0 until ph) {
            val outOff = py * pw
            if (usesAlphaMask) {
                for (px in 0 until pw) {
                    fg[outOff + px] = proxyMaxAlpha[outOff + px] >= 2
                }
            } else {
                val sy0 = (py * srcH) / ph
                val sy1 = (((py + 1) * srcH) / ph).coerceIn(sy0 + 1, srcH)
                for (px in 0 until pw) {
                    if (proxyMaxAlpha[outOff + px] < 4) continue
                    val sx0 = (px * srcW) / pw
                    val sx1 = (((px + 1) * srcW) / pw).coerceIn(sx0 + 1, srcW)
                    var hit = false
                    outer@ for (sy in sy0 until sy1) {
                        val rowOff = sy * srcW
                        for (sx in sx0 until sx1) {
                            val argb = pixels[rowOff + sx]
                            val a = (argb ushr 24) and 0xFF
                            if (a >= 4) {
                                val r = (argb ushr 16) and 0xFF
                                val g = (argb ushr 8) and 0xFF
                                val b = argb and 0xFF
                                val maxDiff = max(abs(r - bgR), max(abs(g - bgG), abs(b - bgB)))
                                if (maxDiff > diffThreshold) {
                                    hit = true
                                    break@outer
                                }
                            }
                        }
                    }
                    fg[outOff + px] = hit
                }
            }
        }
        return fg
    }

    private fun detectAndSplitComponents(
        fg: BooleanArray,
        pw: Int,
        ph: Int,
        minProxyDim: Int
    ): List<ProxyComponent> {
        // Separable 3x3 dilation (radius=1) bridges internal highlight sparkles
        val dilH = BooleanArray(pw * ph)
        for (y in 0 until ph) {
            val rowOff = y * pw
            for (x in 0 until pw) {
                val left = if (x > 0) fg[rowOff + x - 1] else false
                val mid = fg[rowOff + x]
                val right = if (x + 1 < pw) fg[rowOff + x + 1] else false
                dilH[rowOff + x] = left || mid || right
            }
        }
        val connectedMask = BooleanArray(pw * ph)
        for (y in 0 until ph) {
            val rowOff = y * pw
            val prevOff = if (y > 0) (y - 1) * pw else rowOff
            val nextOff = if (y + 1 < ph) (y + 1) * pw else rowOff
            for (x in 0 until pw) {
                connectedMask[rowOff + x] = dilH[prevOff + x] || dilH[rowOff + x] || dilH[nextOff + x]
            }
        }

        val rawComponents = extractConnectedComponents(connectedMask, fg, pw, ph)
        if (rawComponents.isEmpty()) return emptyList()

        val nonFrame = rawComponents.filterNot { comp ->
            val fillRatio = comp.area.toFloat() / (comp.width * comp.height).toFloat()
            comp.width > pw * 0.88f && comp.height > ph * 0.88f && fillRatio < 0.16f
        }
        if (nonFrame.isEmpty()) return emptyList()

        // Recursively split touching eyeballs along projection valleys (handles both pairs & long rows)
        val splitAdjusted = ArrayList<ProxyComponent>(nonFrame.size * 2)
        for (comp in nonFrame) {
            splitAdjusted.addAll(splitJoinedComponentsRecursively(comp, fg, pw, minProxyDim, depth = 0))
        }

        val plausibleCircular = splitAdjusted.filter { comp ->
            val w = comp.width.toFloat()
            val h = comp.height.toFloat()
            val aspect = max(w, h) / min(w, h).coerceAtLeast(1f)
            comp.width >= minProxyDim && comp.height >= minProxyDim && aspect <= 3.5f
        }
        if (plausibleCircular.isEmpty()) return emptyList()

        val refArea = if (plausibleCircular.size >= 4) {
            val sortedAreas = plausibleCircular.map { it.area }.sorted()
            sortedAreas[(sortedAreas.size * 0.72f).toInt().coerceIn(0, sortedAreas.lastIndex)]
        } else {
            plausibleCircular.maxOf { it.area }
        }
        val refDim = if (plausibleCircular.size >= 4) {
            val sortedDims = plausibleCircular.map { max(it.width, it.height) }.sorted()
            sortedDims[(sortedDims.size * 0.72f).toInt().coerceIn(0, sortedDims.lastIndex)]
        } else {
            plausibleCircular.maxOf { max(it.width, it.height) }
        }

        val primaries = plausibleCircular.filter {
            it.area >= max(9, (refArea * 0.38f).roundToInt()) &&
                max(it.width, it.height) >= max(4, (refDim * 0.52f).roundToInt())
        }.ifEmpty {
            listOf(plausibleCircular.maxBy { it.area })
        }

        // Attach detached satellite parts (e.g. eye handles / outer catchlights) to nearest primary eyeball
        val mergedPrimaries = primaries.toMutableList()
        val primarySet = primaries.toSet()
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
                    (kotlin.math.abs(edgeDist - bestEdgeDist) <= 0.5f && centerDist < bestCenterDist)
                ) {
                    bestEdgeDist = edgeDist
                    bestCenterDist = centerDist
                    bestIdx = i
                }
            }
            if (bestIdx >= 0 && bestEdgeDist <= refDim * 0.65f && bestCenterDist <= refDim * 2.1f) {
                val p = mergedPrimaries[bestIdx]
                mergedPrimaries[bestIdx] = ProxyComponent(
                    minX = min(p.minX, part.minX),
                    maxX = max(p.maxX, part.maxX),
                    minY = min(p.minY, part.minY),
                    maxY = max(p.maxY, part.maxY),
                    area = p.area + part.area
                )
            }
        }
        return mergedPrimaries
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

        if (w > h * 1.62f && w >= minProxyDim * 2 + 4) {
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
            // Prefer central cut around ~2 units when near 2:1, or closest strong valley for multi-eye chains
            val margin = (h * 0.55f).roundToInt().coerceIn(2, w / 3)
            var bestDx = -1
            var bestScore = Float.MAX_VALUE
            val valleyThreshold = max(1, (peak * 0.24f).roundToInt())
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
            if (bestDx in 1 until (w - 1)) {
                val splitX = comp.minX + bestDx
                val left = tighterSubBounds(fg, pw, comp.minX, splitX - 1, comp.minY, comp.maxY)
                val right = tighterSubBounds(fg, pw, splitX + 1, comp.maxX, comp.minY, comp.maxY)
                if (left != null && right != null && isValidSplitHalves(left, right, horizontalSplit = true, minProxyDim = minProxyDim)) {
                    return splitJoinedComponentsRecursively(left, fg, pw, minProxyDim, depth + 1) +
                        splitJoinedComponentsRecursively(right, fg, pw, minProxyDim, depth + 1)
                }
            }
        } else if (h > w * 1.62f && h >= minProxyDim * 2 + 4) {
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
            val margin = (w * 0.55f).roundToInt().coerceIn(2, h / 3)
            var bestDy = -1
            var bestScore = Float.MAX_VALUE
            val valleyThreshold = max(1, (peak * 0.24f).roundToInt())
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
            if (bestDy in 1 until (h - 1)) {
                val splitY = comp.minY + bestDy
                val top = tighterSubBounds(fg, pw, comp.minX, comp.maxX, comp.minY, splitY - 1)
                val bottom = tighterSubBounds(fg, pw, comp.minX, comp.maxX, splitY + 1, comp.maxY)
                if (top != null && bottom != null && isValidSplitHalves(top, bottom, horizontalSplit = false, minProxyDim = minProxyDim)) {
                    return splitJoinedComponentsRecursively(top, fg, pw, minProxyDim, depth + 1) +
                        splitJoinedComponentsRecursively(bottom, fg, pw, minProxyDim, depth + 1)
                }
            }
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
        connectedMask: BooleanArray,
        fg: BooleanArray,
        pw: Int,
        ph: Int
    ): List<ProxyComponent> {
        val visited = BooleanArray(pw * ph)
        val queue = IntArray(pw * ph)
        val result = ArrayList<ProxyComponent>()

        for (start in connectedMask.indices) {
            if (!connectedMask[start] || visited[start]) continue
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

                if (fg[idx]) {
                    fgArea++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }

                if (x > 0) {
                    val n = idx - 1
                    if (connectedMask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (x + 1 < pw) {
                    val n = idx + 1
                    if (connectedMask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (y > 0) {
                    val n = idx - pw
                    if (connectedMask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
                }
                if (y + 1 < ph) {
                    val n = idx + pw
                    if (connectedMask[n] && !visited[n]) { visited[n] = true; queue[tail++] = n }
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
        ph: Int
    ): List<DetectedEyeRegion> {
        val sxScale = srcW.toFloat() / pw.toFloat()
        val syScale = srcH.toFloat() / ph.toFloat()
        val areaScale = sxScale * syScale

        val srcBoxes = ordered.mapIndexed { idx, (c, rowCol) ->
            val l = (c.minX * sxScale).roundToInt().coerceIn(0, srcW - 1)
            val t = (c.minY * syScale).roundToInt().coerceIn(0, srcH - 1)
            val r = ((c.maxX + 1) * sxScale).roundToInt().coerceIn(l + 1, srcW)
            val b = ((c.maxY + 1) * syScale).roundToInt().coerceIn(t + 1, srcH)
            val cx = (l + r) * 0.5f
            val cy = (t + b) * 0.5f
            Triple(intArrayOf(idx, l, t, r, b, rowCol.first, rowCol.second), cx to cy, (c.area * areaScale).roundToInt())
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

            // Generous 12% safety margin for anti-aliased rims / protruding eye handles;
            // only clamp extra outer padding against neighboring bounds — never clip inside [l..r, t..b]!
            val padX = max((bw * 0.12f).roundToInt(), (sxScale * 2f).roundToInt().coerceAtLeast(6))
            val padY = max((bh * 0.12f).roundToInt(), (syScale * 2f).roundToInt().coerceAtLeast(6))
            var cropL = (l - padX).coerceAtLeast(0)
            var cropT = (t - padY).coerceAtLeast(0)
            var cropR = (r + padX).coerceAtMost(srcW)
            var cropB = (b + padY).coerceAtMost(srcH)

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
                patch[k++] = (rr * a + bgR * (1f - a)).roundToInt().coerceIn(0, 255)
                patch[k++] = (gg * a + bgG * (1f - a)).roundToInt().coerceIn(0, 255)
                patch[k++] = (bb * a + bgB * (1f - a)).roundToInt().coerceIn(0, 255)
            }
        }
        val effectiveBg = if (usesAlphaMask) Triple(255, 255, 255) else Triple(bgR, bgG, bgB)
        return RegionFingerprint(patch, effectiveBg.first, effectiveBg.second, effectiveBg.third)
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
        fun passes(m: MatchMetrics): Boolean =
            m.meanSim >= SIMILARITY_THRESHOLD &&
                m.strongDiffFraction <= MAX_STRONG_DIFF_FRACTION &&
                m.chromaDiffFraction <= MAX_CHROMA_DIFF_FRACTION &&
                m.meanChromaShift <= MAX_MEAN_CHROMA_SHIFT

        if (passes(computeMatchScore(fps[idxA], fps[idxB], mirrorB = false))) return true
        return passes(computeMatchScore(fps[idxA], fps[idxB], mirrorB = true))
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
        fps: List<RegionFingerprint>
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
                        summaryTitle = "检测到 1 对（2 颗）左/右独立高光对眼",
                        summaryDetail = "自动将左眼与右眼绑定为 1 对（保留各自高光细节，铺满整页两两成对印刷）。"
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
                    EyeAutoSplitPlan(
                        sourceWidth = srcW,
                        sourceHeight = srcH,
                        topology = EyeSheetTopology.TWO_PAIRS_DISTINCT,
                        regions = regions,
                        recommendedIndices = rec,
                        pairRepresentativeIndices = listOf(0, 1),
                        allIndices = all,
                        pairGroups = pairs,
                        dedupedPairGroups = pairs,
                        summaryTitle = "检测到 2 对（4 颗）眼珠 · 已自动两两成对",
                        summaryDetail = "已按行分组绑定为第 1 对（#1+#2）与第 2 对（#3+#4），两两成对并默认铺满整页。"
                    )
                }
            }
            else -> {
                val rec = greedyDeduplicate(all, fps)
                val pairs = buildSmartPairs(regions, fps)
                val dedupedPairs = ArrayList<Pair<Int, Int>>()
                for (p in pairs) {
                    if (dedupedPairs.none { existing -> isSamePairDesign(fps, existing, p) }) {
                        dedupedPairs.add(p)
                    }
                }
                val duplicateCount = (pairs.size - dedupedPairs.size).coerceAtLeast(0)
                EyeAutoSplitPlan(
                    sourceWidth = srcW,
                    sourceHeight = srcH,
                    topology = EyeSheetTopology.MULTI_EYE_GRID,
                    regions = regions,
                    recommendedIndices = rec,
                    pairRepresentativeIndices = if (regions.size >= 2) listOf(0, 1) else rec,
                    allIndices = all,
                    pairGroups = pairs,
                    dedupedPairGroups = dedupedPairs,
                    summaryTitle = when {
                        pairs.isNotEmpty() && duplicateCount > 0 ->
                            "共识别 ${pairs.size} 对（${regions.size} 颗）· 已自动去重为 ${dedupedPairs.size} 对"
                        pairs.isNotEmpty() ->
                            "共识别 ${pairs.size} 对不同色眼珠（${regions.size} 颗）"
                        else ->
                            "检测到 ${regions.size} 颗独立眼珠"
                    },
                    summaryDetail = when {
                        dedupedPairs.isNotEmpty() && duplicateCount > 0 ->
                            "已自动跳过 $duplicateCount 组完全相同的重复对，保留 ${dedupedPairs.size} 对不同款式/配色默认勾选，确认后统一选尺寸排版。"
                        dedupedPairs.isNotEmpty() ->
                            "已全部识别为 ${dedupedPairs.size} 对左右成对素材，默认全选，确认后统一选尺寸按原方式铺满整页。"
                        else ->
                            "已按视觉特征智能去重为 ${rec.size} 款独立眼珠，也可全部拆开导入。"
                    }
                )
            }
        }
    }

    /**
     * Pairs detected eye regions row-by-row left+right while gracefully handling odd counts
     * or vertical column layouts on multi-pair PNG sheets.
     */
    private fun buildSmartPairs(
        regions: List<DetectedEyeRegion>,
        fps: List<RegionFingerprint>
    ): List<Pair<Int, Int>> {
        if (regions.size < 2) return emptyList()
        val byRow = regions.groupBy { it.rowIndex }.toSortedMap().values.toList()
        val allRowsSingle = byRow.all { it.size == 1 }
        if (allRowsSingle) {
            return (0 until regions.size - 1 step 2).map { regions[it].index to regions[it + 1].index }
        }

        val pairs = ArrayList<Pair<Int, Int>>()
        for (row in byRow) {
            if (row.size < 2) continue
            if (row.size % 2 == 0) {
                for (i in 0 until row.size step 2) {
                    pairs.add(row[i].index to row[i + 1].index)
                }
            } else {
                // Odd row count: greedily pair closest symmetric/adjacent neighbors so 1 extra eye doesn't kill the whole row
                var i = 0
                while (i + 1 < row.size) {
                    if (i + 2 == row.size) {
                        val d01 = abs(row[i + 1].centerX - row[i].centerX)
                        val d12 = abs(row[i + 2].centerX - row[i + 1].centerX)
                        val same01 = isSameEyeDesign(fps, row[i].index, row[i + 1].index)
                        val same12 = isSameEyeDesign(fps, row[i + 1].index, row[i + 2].index)
                        if (!same01 && same12 || d12 < d01 * 0.7f) {
                            pairs.add(row[i + 1].index to row[i + 2].index)
                            break
                        }
                    }
                    pairs.add(row[i].index to row[i + 1].index)
                    i += 2
                }
            }
        }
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
        private const val PATCH_SIZE = 24
        private const val SIMILARITY_THRESHOLD = 0.91f
        private const val MAX_STRONG_DIFF_FRACTION = 0.11f
        private const val MAX_CHROMA_DIFF_FRACTION = 0.10f
        private const val MAX_MEAN_CHROMA_SHIFT = 15f
    }
}
