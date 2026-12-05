package com.bjd.iriscraft.core.image

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Strips outer UI chrome/margins, partitions 2/3/4-view collages, selects the front-facing doll
 * head panel using symmetry + eye detections, and trims studio backdrops around the head.
 */
internal object DollHeadFrontCropper {

    fun autoCropFrontDollHeadBitmap(
        source: Bitmap,
        mlKitFrontFaceHint: DollHeadSocketAnalyzer.NormalizedRect? = null
    ): DollHeadSocketAnalyzer.AutoCroppedHeadBitmapResult {
        val w = source.width.coerceAtLeast(1)
        val h = source.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val res = autoCropFrontDollHeadPixels(pixels, w, h, mlKitFrontFaceHint)
        val outBmp = if (!res.wasCropped && source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            Bitmap.createBitmap(res.pixels, res.width, res.height, Bitmap.Config.ARGB_8888)
        }
        return DollHeadSocketAnalyzer.AutoCroppedHeadBitmapResult(
            bitmap = outBmp,
            wasCropped = res.wasCropped,
            selectedPanelReason = res.selectedPanelReason
        )
    }

    fun autoCropFrontDollHeadPixels(
        pixels: IntArray,
        w: Int,
        h: Int,
        mlKitFrontFaceHint: DollHeadSocketAnalyzer.NormalizedRect? = null
    ): DollHeadSocketAnalyzer.AutoCroppedHeadResult {
        if (w < 16 || h < 16 || pixels.size < w * h) {
            return DollHeadSocketAnalyzer.AutoCroppedHeadResult(
                pixels = pixels.copyOf(),
                width = w,
                height = h,
                sourceCropX = 0,
                sourceCropY = 0,
                sourceCropWidth = w,
                sourceCropHeight = h,
                wasCropped = false,
                selectedPanelReason = "too-small"
            )
        }

        // 1. Strip outer screenshot/print borders and thin screenshot footer/header chrome bars.
        val outerBox = stripOuterFrameAndChrome(pixels, w, h)

        // 2. Partition collages separated by crisp thin horizontal/vertical gutters.
        val rawPanels = ArrayList<DollHeadSocketAnalyzer.PixelBox>()
        partitionCollagePanels(pixels, w, h, outerBox, depth = 0, outPanels = rawPanels)
        val panels = rawPanels.filter { it.width >= w * 0.20f && it.height >= h * 0.20f }
            .ifEmpty { listOf(outerBox) }

        val hintPxX = mlKitFrontFaceHint?.let { (it.centerX * w).toInt() }
        val hintPxY = mlKitFrontFaceHint?.let { (it.centerY * h).toInt() }

        // 3. Evaluate each panel: find its tight foreground head silhouette + bilateral & eye scores.
        var bestBox = panels.first()
        var bestScore = Float.NEGATIVE_INFINITY
        var bestReason = "single-panel"

        for (panel in panels) {
            val fg = computeTightPanelHeadBox(pixels, w, h, panel)
            if (fg.width < 24 || fg.height < 24) continue

            val paddedFg = expandBoxWithMargin(fg, panel, marginFraction = 0.035f)
            val panelAreaFrac = (panel.area.toFloat() / outerBox.area.coerceAtLeast(1).toFloat())
            val aspect = fg.width.toFloat() / fg.height.coerceAtLeast(1).toFloat()

            var score = panelAreaFrac * 70f
            val containsHint = hintPxX != null && hintPxY != null &&
                hintPxX in panel.left until panel.right &&
                hintPxY in panel.top until panel.bottom
            if (containsHint) {
                score += 900f
            }

            // Downsample fg for fast CV eye detection + bilateral mirror correlation
            val subW = min(260, fg.width)
            val subH = max(24, (fg.height * (subW.toFloat() / fg.width)).toInt())
            val subPixels = downsampleBoxPixels(pixels, w, h, fg, subW, subH)
            val sym = computeHorizontalSymmetryScore(subPixels, subW, subH)
            score += sym * 220f

            val cvEyes = DollHeadSocketAnalyzer.detectBjdEyePairCvPixels(subPixels, subW, subH)
                ?: DollHeadSocketAnalyzer.autoDetectDollEyeSocketsCvPixels(subPixels, subW, subH)
            if (cvEyes != null) {
                score += 280f
                val eyeMidX = (cvEyes.leftSocket.centerX + cvEyes.rightSocket.centerX) * 0.5f
                val centerPenalty = abs(eyeMidX - 0.5f) * 320f
                val yAlign = 1f - abs(cvEyes.leftSocket.centerY - cvEyes.rightSocket.centerY) * 8f
                val wRatio = min(cvEyes.leftSocket.halfWidth, cvEyes.rightSocket.halfWidth) /
                    max(0.01f, max(cvEyes.leftSocket.halfWidth, cvEyes.rightSocket.halfWidth))
                score += yAlign.coerceIn(0f, 1f) * 80f + wRatio * 80f - centerPenalty
            }

            if (aspect in 0.62f..1.35f) {
                score += 45f
            }

            // For crowded non-uniform backgrounds where ML Kit or CV eyes are small relative to panel
            val finalBox = if (cvEyes != null && !hasUniformPanelBackdrop(pixels, w, h, panel)) {
                computeEyeGuidedHeadZoomBox(cvEyes, fg, panel) ?: paddedFg
            } else {
                paddedFg
            }

            if (score > bestScore) {
                bestScore = score
                bestBox = finalBox
                bestReason = when {
                    panels.size > 1 && containsHint -> "collage-mlkit-front"
                    panels.size > 1 && cvEyes != null -> "collage-sym-eyes"
                    panels.size > 1 -> "collage-best-panel"
                    cvEyes != null -> "single-head-tight"
                    else -> "single-head-silhouette"
                }
            }
        }

        // Strip outer frame & chrome lines, then detect any internal collage dividers
        val wasOuterTrimmed = outerBox.left > 0 || outerBox.top > 0 || outerBox.right < w || outerBox.bottom < h
        val areaRatio = bestBox.area.toFloat() / (w * h).toFloat()
        val wasCropped = (areaRatio < 0.96f || (wasOuterTrimmed && areaRatio < 0.992f)) &&
            bestBox.width >= 24 && bestBox.height >= 24
        if (!wasCropped) {
            return DollHeadSocketAnalyzer.AutoCroppedHeadResult(
                pixels = pixels.copyOf(),
                width = w,
                height = h,
                sourceCropX = 0,
                sourceCropY = 0,
                sourceCropWidth = w,
                sourceCropHeight = h,
                wasCropped = false,
                selectedPanelReason = bestReason
            )
        }

        val cw = bestBox.width
        val ch = bestBox.height
        val cropped = IntArray(cw * ch)
        for (y in 0 until ch) {
            val srcOff = (bestBox.top + y) * w + bestBox.left
            System.arraycopy(pixels, srcOff, cropped, y * cw, cw)
        }
        return DollHeadSocketAnalyzer.AutoCroppedHeadResult(
            pixels = cropped,
            width = cw,
            height = ch,
            sourceCropX = bestBox.left,
            sourceCropY = bestBox.top,
            sourceCropWidth = cw,
            sourceCropHeight = ch,
            wasCropped = true,
            selectedPanelReason = bestReason
        )
    }

    private fun isFrameLinePixel(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val chroma = maxC - minC
        val luma = DollHeadSocketAnalyzer.rgbLuma(argb)
        return chroma <= 26 && (luma >= 208f || luma <= 20f)
    }

    internal fun stripOuterFrameAndChrome(pixels: IntArray, w: Int, h: Int): DollHeadSocketAnalyzer.PixelBox {
        var left = 0
        var right = w
        var top = 0
        var bottom = h

        fun isRowDividerOrFrame(y: Int, xStart: Int, xEnd: Int, minFrac: Float): Boolean {
            val span = xEnd - xStart
            if (span <= 0) return false
            val step = max(1, span / 160)
            var total = 0
            var frameHits = 0
            var x = xStart
            while (x < xEnd) {
                total++
                if (isFrameLinePixel(pixels[y * w + x])) frameHits++
                x += step
            }
            return total > 0 && frameHits.toFloat() / total.toFloat() >= minFrac
        }

        fun isColDividerOrFrame(x: Int, yStart: Int, yEnd: Int, minFrac: Float): Boolean {
            val span = yEnd - yStart
            if (span <= 0) return false
            val step = max(1, span / 160)
            var total = 0
            var frameHits = 0
            var y = yStart
            while (y < yEnd) {
                total++
                if (isFrameLinePixel(pixels[y * w + x])) frameHits++
                y += step
            }
            return total > 0 && frameHits.toFloat() / total.toFloat() >= minFrac
        }

        // Peel continuous pure white/light-grey/black page margins from all 4 outer sides (up to 10%)
        val maxYPeel = (h * 0.10f).toInt()
        val maxXPeel = (w * 0.10f).toInt()
        while (top < maxYPeel && isRowDividerOrFrame(top, left, right, 0.85f)) top++
        while (bottom > h - maxYPeel && bottom - 1 > top && isRowDividerOrFrame(bottom - 1, left, right, 0.85f)) bottom--
        while (left < maxXPeel && isColDividerOrFrame(left, top, bottom, 0.85f)) left++
        while (right > w - maxXPeel && right - 1 > left && isColDividerOrFrame(right - 1, top, bottom, 0.85f)) right--

        // Skip 2px JPEG anti-aliasing bleed right inside any peeled margin
        if (top > 0) top = min(bottom - 32, top + 2)
        if (bottom < h) bottom = max(top + 32, bottom - 2)
        if (left > 0) left = min(right - 32, left + 2)
        if (right < w) right = max(left + 32, right - 2)

        // Also detect thin screenshot toolbar divider lines inside the outer 4.5% (e.g. ZBrush bottom bar)
        val chromeBandY = max(4, ((bottom - top) * 0.045f).toInt())
        for (y in top + chromeBandY downTo top + 1) {
            if (y < bottom && isRowDividerOrFrame(y, left, right, 0.82f)) {
                top = (y + 3).coerceAtMost(bottom - 32)
                break
            }
        }
        for (y in bottom - chromeBandY until bottom) {
            if (y > top && isRowDividerOrFrame(y, left, right, 0.82f)) {
                bottom = (y - 2).coerceAtLeast(top + 32)
                break
            }
        }
        val chromeBandX = max(4, ((right - left) * 0.045f).toInt())
        for (x in left + chromeBandX downTo left + 1) {
            if (x < right && isColDividerOrFrame(x, top, bottom, 0.82f)) {
                left = (x + 3).coerceAtMost(right - 32)
                break
            }
        }
        for (x in right - chromeBandX until right) {
            if (x > left && isColDividerOrFrame(x, top, bottom, 0.82f)) {
                right = (x - 2).coerceAtLeast(left + 32)
                break
            }
        }

        return if (right - left >= 32 && bottom - top >= 32) {
            DollHeadSocketAnalyzer.PixelBox(left, top, right, bottom)
        } else {
            DollHeadSocketAnalyzer.PixelBox(0, 0, w, h)
        }
    }

    private fun partitionCollagePanels(
        pixels: IntArray,
        w: Int,
        h: Int,
        box: DollHeadSocketAnalyzer.PixelBox,
        depth: Int,
        outPanels: MutableList<DollHeadSocketAnalyzer.PixelBox>
    ) {
        if (depth >= 2 || box.width < 64 || box.height < 64) {
            outPanels.add(box)
            return
        }

        // Look for strong thin horizontal divider line (1..maxThickness) inside middle [18%..82%]
        val minSpanFrac = 0.88f
        val maxThickY = max(14, (box.height * 0.035f).toInt())
        val yMin = box.top + (box.height * 0.18f).toInt()
        val yMax = box.top + (box.height * 0.82f).toInt()

        var bestHSplitStart = -1
        var bestHSplitEnd = -1
        var y = yMin
        while (y < yMax) {
            if (rowDividerFraction(pixels, w, y, box.left, box.right) >= minSpanFrac) {
                val start = y
                while (y < yMax && rowDividerFraction(pixels, w, y, box.left, box.right) >= minSpanFrac) {
                    y++
                }
                val thick = y - start
                if (thick in 1..maxThickY &&
                    (start - box.top) >= box.height * 0.16f &&
                    (box.bottom - y) >= box.height * 0.16f
                ) {
                    bestHSplitStart = start
                    bestHSplitEnd = y
                    break
                }
            }
            y++
        }

        if (bestHSplitStart >= 0) {
            val topPanel = DollHeadSocketAnalyzer.PixelBox(box.left, box.top, box.right, bestHSplitStart)
            val botPanel = DollHeadSocketAnalyzer.PixelBox(box.left, bestHSplitEnd, box.right, box.bottom)
            partitionCollagePanels(pixels, w, h, topPanel, depth + 1, outPanels)
            partitionCollagePanels(pixels, w, h, botPanel, depth + 1, outPanels)
            return
        }

        // Look for strong thin vertical divider line inside middle [18%..82%]
        val maxThickX = max(14, (box.width * 0.035f).toInt())
        val xMin = box.left + (box.width * 0.18f).toInt()
        val xMax = box.left + (box.width * 0.82f).toInt()

        var bestVSplitStart = -1
        var bestVSplitEnd = -1
        var x = xMin
        while (x < xMax) {
            if (colDividerFraction(pixels, w, x, box.top, box.bottom) >= minSpanFrac) {
                val start = x
                while (x < xMax && colDividerFraction(pixels, w, x, box.top, box.bottom) >= minSpanFrac) {
                    x++
                }
                val thick = x - start
                if (thick in 1..maxThickX &&
                    (start - box.left) >= box.width * 0.16f &&
                    (box.right - x) >= box.width * 0.16f
                ) {
                    bestVSplitStart = start
                    bestVSplitEnd = x
                    break
                }
            }
            x++
        }

        if (bestVSplitStart >= 0) {
            val leftPanel = DollHeadSocketAnalyzer.PixelBox(box.left, box.top, bestVSplitStart, box.bottom)
            val rightPanel = DollHeadSocketAnalyzer.PixelBox(bestVSplitEnd, box.top, box.right, box.bottom)
            partitionCollagePanels(pixels, w, h, leftPanel, depth + 1, outPanels)
            partitionCollagePanels(pixels, w, h, rightPanel, depth + 1, outPanels)
            return
        }

        outPanels.add(box)
    }

    private fun rowDividerFraction(pixels: IntArray, w: Int, y: Int, x0: Int, x1: Int): Float {
        val step = max(1, (x1 - x0) / 140)
        var total = 0
        var whiteCount = 0
        var blackCount = 0
        var x = x0
        while (x < x1) {
            val c = pixels[y * w + x]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val chroma = max(r, max(g, b)) - min(r, min(g, b))
            val luma = DollHeadSocketAnalyzer.rgbLuma(c)
            if (chroma <= 14) {
                if (luma >= 236f) whiteCount++
                else if (luma <= 16f) blackCount++
            }
            total++
            x += step
        }
        return if (total == 0) 0f else max(whiteCount, blackCount).toFloat() / total.toFloat()
    }

    private fun colDividerFraction(pixels: IntArray, w: Int, x: Int, y0: Int, y1: Int): Float {
        val step = max(1, (y1 - y0) / 140)
        var total = 0
        var whiteCount = 0
        var blackCount = 0
        var y = y0
        while (y < y1) {
            val c = pixels[y * w + x]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val chroma = max(r, max(g, b)) - min(r, min(g, b))
            val luma = DollHeadSocketAnalyzer.rgbLuma(c)
            if (chroma <= 14) {
                if (luma >= 236f) whiteCount++
                else if (luma <= 16f) blackCount++
            }
            total++
            y += step
        }
        return if (total == 0) 0f else max(whiteCount, blackCount).toFloat() / total.toFloat()
    }

    internal fun estimatePanelBackdropRgb(
        pixels: IntArray,
        w: Int,
        h: Int,
        panel: DollHeadSocketAnalyzer.PixelBox
    ): FloatArray? {
        val rs = ArrayList<Int>(128)
        val gs = ArrayList<Int>(128)
        val bs = ArrayList<Int>(128)
        val xStep = max(1, panel.width / 24)
        val yStep = max(1, panel.height / 24)
        val marginX = max(1, (panel.width * 0.02f).toInt())
        val marginY = max(1, (panel.height * 0.02f).toInt())

        fun samplePixel(px: Int, py: Int) {
            val c = pixels[py.coerceIn(0, h - 1) * w + px.coerceIn(0, w - 1)]
            rs.add((c ushr 16) and 0xFF)
            gs.add((c ushr 8) and 0xFF)
            bs.add(c and 0xFF)
        }

        var x = panel.left + marginX
        while (x < panel.right - marginX) {
            samplePixel(x, panel.top + marginY)
            samplePixel(x, panel.bottom - 1 - marginY)
            x += xStep
        }
        var y = panel.top + marginY
        while (y < panel.bottom - marginY) {
            samplePixel(panel.left + marginX, y)
            samplePixel(panel.right - 1 - marginX, y)
            y += yStep
        }
        if (rs.size < 12) return null

        val medR = rs.sorted()[rs.size / 2].toFloat()
        val medG = gs.sorted()[gs.size / 2].toFloat()
        val medB = bs.sorted()[bs.size / 2].toFloat()

        var inliers = 0
        for (i in rs.indices) {
            val d = abs(rs[i] - medR) + abs(gs[i] - medG) + abs(bs[i] - medB)
            if (d <= 28f) inliers++
        }
        // Require >= 60% of panel border pixels to share uniform backdrop color
        return if (inliers.toFloat() / rs.size.toFloat() >= 0.60f) {
            floatArrayOf(medR, medG, medB)
        } else {
            null
        }
    }

    private fun hasUniformPanelBackdrop(
        pixels: IntArray,
        w: Int,
        h: Int,
        panel: DollHeadSocketAnalyzer.PixelBox
    ): Boolean = estimatePanelBackdropRgb(pixels, w, h, panel) != null

    /**
     * Flood-fills exterior uniform studio backdrop on a fast coarse grid inside [panel],
     * extracts the largest connected foreground component (ignoring watermarks/specks),
     * and maps its tight bounding box back to full pixel coordinates.
     */
    internal fun computeTightPanelHeadBox(
        pixels: IntArray,
        w: Int,
        h: Int,
        panel: DollHeadSocketAnalyzer.PixelBox
    ): DollHeadSocketAnalyzer.PixelBox {
        val bg = estimatePanelBackdropRgb(pixels, w, h, panel) ?: return panel
        val gw = min(220, panel.width).coerceAtLeast(16)
        val gh = max(16, (panel.height * (gw.toFloat() / panel.width)).toInt()).coerceAtMost(260)
        val n = gw * gh
        val isBgMatch = BooleanArray(n)

        for (gy in 0 until gh) {
            val sy = (panel.top + ((gy + 0.5f) / gh) * panel.height).toInt().coerceIn(panel.top, panel.bottom - 1)
            for (gx in 0 until gw) {
                val sx = (panel.left + ((gx + 0.5f) / gw) * panel.width).toInt().coerceIn(panel.left, panel.right - 1)
                val c = pixels[sy * w + sx]
                val d = abs(((c ushr 16) and 0xFF) - bg[0]) +
                    abs(((c ushr 8) and 0xFF) - bg[1]) +
                    abs((c and 0xFF) - bg[2])
                if (d <= 32f) {
                    isBgMatch[gy * gw + gx] = true
                }
            }
        }

        // Exterior flood fill from grid perimeter
        val visited = BooleanArray(n)
        val queue = IntArray(n)
        var head = 0
        var tail = 0
        for (gx in 0 until gw) {
            if (isBgMatch[gx] && !visited[gx]) {
                visited[gx] = true
                queue[tail++] = gx
            }
            val bot = (gh - 1) * gw + gx
            if (isBgMatch[bot] && !visited[bot]) {
                visited[bot] = true
                queue[tail++] = bot
            }
        }
        for (gy in 1 until gh - 1) {
            val lIdx = gy * gw
            if (isBgMatch[lIdx] && !visited[lIdx]) {
                visited[lIdx] = true
                queue[tail++] = lIdx
            }
            val rIdx = gy * gw + gw - 1
            if (isBgMatch[rIdx] && !visited[rIdx]) {
                visited[rIdx] = true
                queue[tail++] = rIdx
            }
        }
        while (head < tail) {
            val idx = queue[head++]
            val cx = idx % gw
            val cy = idx / gw
            if (cx > 0) {
                val ni = idx - 1
                if (isBgMatch[ni] && !visited[ni]) {
                    visited[ni] = true
                    queue[tail++] = ni
                }
            }
            if (cx + 1 < gw) {
                val ni = idx + 1
                if (isBgMatch[ni] && !visited[ni]) {
                    visited[ni] = true
                    queue[tail++] = ni
                }
            }
            if (cy > 0) {
                val ni = idx - gw
                if (isBgMatch[ni] && !visited[ni]) {
                    visited[ni] = true
                    queue[tail++] = ni
                }
            }
            if (cy + 1 < gh) {
                val ni = idx + gw
                if (isBgMatch[ni] && !visited[ni]) {
                    visited[ni] = true
                    queue[tail++] = ni
                }
            }
        }

        // Largest connected foreground component (filters small corner watermarks/text)
        val fgVisited = BooleanArray(n)
        var bestArea = 0
        var bestMinX = 0
        var bestMaxX = gw - 1
        var bestMinY = 0
        var bestMaxY = gh - 1

        for (i in 0 until n) {
            if (visited[i] || fgVisited[i]) continue
            fgVisited[i] = true
            var compHead = 0
            var compTail = 0
            queue[compTail++] = i
            var minX = i % gw
            var maxX = minX
            var minY = i / gw
            var maxY = minY
            while (compHead < compTail) {
                val cur = queue[compHead++]
                val cx = cur % gw
                val cy = cur / gw
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy
                if (cx > 0) {
                    val ni = cur - 1
                    if (!visited[ni] && !fgVisited[ni]) {
                        fgVisited[ni] = true
                        queue[compTail++] = ni
                    }
                }
                if (cx + 1 < gw) {
                    val ni = cur + 1
                    if (!visited[ni] && !fgVisited[ni]) {
                        fgVisited[ni] = true
                        queue[compTail++] = ni
                    }
                }
                if (cy > 0) {
                    val ni = cur - gw
                    if (!visited[ni] && !fgVisited[ni]) {
                        fgVisited[ni] = true
                        queue[compTail++] = ni
                    }
                }
                if (cy + 1 < gh) {
                    val ni = cur + gw
                    if (!visited[ni] && !fgVisited[ni]) {
                        fgVisited[ni] = true
                        queue[compTail++] = ni
                    }
                }
            }
            if (compTail > bestArea) {
                bestArea = compTail
                bestMinX = minX
                bestMaxX = maxX
                bestMinY = minY
                bestMaxY = maxY
            }
        }

        if (bestArea < n * 0.04f) return panel

        val outLeft = (panel.left + (bestMinX.toFloat() / gw) * panel.width).toInt().coerceIn(panel.left, panel.right - 2)
        val outRight = (panel.left + ((bestMaxX + 1).toFloat() / gw) * panel.width).toInt().coerceIn(outLeft + 2, panel.right)
        val outTop = (panel.top + (bestMinY.toFloat() / gh) * panel.height).toInt().coerceIn(panel.top, panel.bottom - 2)
        val outBottom = (panel.top + ((bestMaxY + 1).toFloat() / gh) * panel.height).toInt().coerceIn(outTop + 2, panel.bottom)
        return DollHeadSocketAnalyzer.PixelBox(outLeft, outTop, outRight, outBottom)
    }

    private fun expandBoxWithMargin(
        box: DollHeadSocketAnalyzer.PixelBox,
        clampBounds: DollHeadSocketAnalyzer.PixelBox,
        marginFraction: Float
    ): DollHeadSocketAnalyzer.PixelBox {
        val pad = max(4, (max(box.width, box.height) * marginFraction).toInt())
        return DollHeadSocketAnalyzer.PixelBox(
            left = max(clampBounds.left, box.left - pad),
            top = max(clampBounds.top, box.top - pad),
            right = min(clampBounds.right, box.right + pad),
            bottom = min(clampBounds.bottom, box.bottom + pad)
        )
    }

    private fun downsampleBoxPixels(
        pixels: IntArray,
        w: Int,
        h: Int,
        box: DollHeadSocketAnalyzer.PixelBox,
        dstW: Int,
        dstH: Int
    ): IntArray {
        val out = IntArray(dstW * dstH)
        for (y in 0 until dstH) {
            val sy = (box.top + ((y + 0.5f) / dstH) * box.height).toInt().coerceIn(0, h - 1)
            for (x in 0 until dstW) {
                val sx = (box.left + ((x + 0.5f) / dstW) * box.width).toInt().coerceIn(0, w - 1)
                out[y * dstW + x] = pixels[sy * w + sx]
            }
        }
        return out
    }

    private fun computeHorizontalSymmetryScore(pixels: IntArray, w: Int, h: Int): Float {
        if (w < 8 || h < 8) return 0f
        var sumAbsDiff = 0.0
        var count = 0
        val y0 = (h * 0.15f).toInt()
        val y1 = (h * 0.85f).toInt()
        val xHalf = w / 2
        for (y in y0 until y1 step 2) {
            for (x in 0 until xHalf step 2) {
                val l1 = DollHeadSocketAnalyzer.rgbLuma(pixels[y * w + x])
                val l2 = DollHeadSocketAnalyzer.rgbLuma(pixels[y * w + (w - 1 - x)])
                sumAbsDiff += abs(l1 - l2)
                count++
            }
        }
        if (count == 0) return 0f
        val meanDiff = (sumAbsDiff / count).toFloat()
        return (1f - meanDiff / 75f).coerceIn(0f, 1f)
    }

    private fun computeEyeGuidedHeadZoomBox(
        eyes: DollHeadSocketAnalyzer.CvEyePairResult,
        fgBox: DollHeadSocketAnalyzer.PixelBox,
        panel: DollHeadSocketAnalyzer.PixelBox
    ): DollHeadSocketAnalyzer.PixelBox? {
        val ipdNorm = abs(eyes.rightSocket.centerX - eyes.leftSocket.centerX)
        if (ipdNorm < 0.04f || ipdNorm > 0.24f) return null
        val midXNorm = (eyes.leftSocket.centerX + eyes.rightSocket.centerX) * 0.5f
        val midYNorm = (eyes.leftSocket.centerY + eyes.rightSocket.centerY) * 0.5f
        val cx = fgBox.left + midXNorm * fgBox.width
        val cy = fgBox.top + midYNorm * fgBox.height
        val ipdPx = ipdNorm * fgBox.width
        val outLeft = (cx - ipdPx * 2.0f).toInt().coerceAtLeast(panel.left)
        val outRight = (cx + ipdPx * 2.0f).toInt().coerceAtMost(panel.right)
        val outTop = (cy - ipdPx * 2.25f).toInt().coerceAtLeast(panel.top)
        val outBottom = (cy + ipdPx * 2.15f).toInt().coerceAtMost(panel.bottom)
        if (outRight - outLeft < 32 || outBottom - outTop < 32) return null
        return DollHeadSocketAnalyzer.PixelBox(outLeft, outTop, outRight, outBottom)
    }
}
