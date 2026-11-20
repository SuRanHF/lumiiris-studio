package com.bjd.iriscraft.core.image

import android.graphics.Bitmap
import com.bjd.iriscraft.core.model.EyeSocketAnchorBox
import com.bjd.iriscraft.core.model.NormalizedPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure pixel-level & Bitmap utilities for:
 * 1. Stripping exterior white paper background while preserving non-circular silhouettes & interior highlights.
 * 2. Smart skin-aware region growing from quick finger brush strokes into recessed doll-head eye sockets.
 * 3. Detecting left/right socket bounds from a user/auto cutout mask.
 * 4. Generating soft recessed upper-eyelid cast shadows & orbital AO strictly inside punched eye holes.
 */
object DollHeadSocketAnalyzer {

    class TrimmedPixels(
        val pixels: IntArray,
        val width: Int,
        val height: Int
    )

    data class DetectedMaskSockets(
        val left: EyeSocketAnchorBox?,
        val right: EyeSocketAnchorBox?,
        val count: Int
    )

    data class CvEyePairResult(
        val leftContour: List<NormalizedPoint>,
        val rightContour: List<NormalizedPoint>,
        val leftSocket: EyeSocketAnchorBox,
        val rightSocket: EyeSocketAnchorBox
    )

    private data class CvBlobCandidate(
        val count: Int,
        val cx: Float,
        val cy: Float,
        val bw: Float,
        val bh: Float,
        val meanSaliency: Float
    )

    private data class SocketCompStats(
        val pixelCount: Int,
        val centerXNorm: Float,
        val centerYNorm: Float,
        val halfWidthNorm: Float,
        val halfHeightNorm: Float,
        val tiltDeg: Float
    )

    fun prepareOriginalTryOnEyeBitmap(source: Bitmap): Bitmap {
        val w = source.width.coerceAtLeast(1)
        val h = source.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val trimmed = stripOuterWhiteMarginAndTrimPixels(pixels, w, h)
        return Bitmap.createBitmap(trimmed.pixels, trimmed.width, trimmed.height, Bitmap.Config.ARGB_8888)
    }

    /**
     * Strips ONLY border-connected near-white paper margin (preserving interior highlights,
     * sclera whites, and arbitrary non-circular silhouettes), then crops tightly to non-transparent bounds.
     */
    fun stripOuterWhiteMarginAndTrimPixels(
        pixels: IntArray,
        w: Int,
        h: Int
    ): TrimmedPixels {
        if (w <= 0 || h <= 0 || pixels.size < w * h) {
            return TrimmedPixels(pixels.copyOf(), max(1, w), max(1, h))
        }
        val out = pixels.copyOf(w * h)

        var borderTotal = 0
        var borderTransparent = 0
        for (x in 0 until w) {
            borderTotal++
            if (((out[x] ushr 24) and 0xFF) < 200) borderTransparent++
            if (h > 1) {
                borderTotal++
                if (((out[(h - 1) * w + x] ushr 24) and 0xFF) < 200) borderTransparent++
            }
        }
        for (y in 1 until h - 1) {
            borderTotal++
            if (((out[y * w] ushr 24) and 0xFF) < 200) borderTransparent++
            if (w > 1) {
                borderTotal++
                if (((out[y * w + w - 1] ushr 24) and 0xFF) < 200) borderTransparent++
            }
        }

        val alreadyTransparentBorder = borderTotal > 0 && borderTransparent.toFloat() / borderTotal.toFloat() >= 0.20f
        if (!alreadyTransparentBorder) {
            val visited = BooleanArray(w * h)
            val queue = IntArray(w * h)
            var qHead = 0
            var qTail = 0

            fun seedIfWhite(idx: Int) {
                if (!visited[idx] && isExteriorPaperWhite(out[idx])) {
                    visited[idx] = true
                    out[idx] = out[idx] and 0x00FFFFFF
                    queue[qTail++] = idx
                }
            }

            for (x in 0 until w) {
                seedIfWhite(x)
                seedIfWhite((h - 1) * w + x)
            }
            for (y in 1 until h - 1) {
                seedIfWhite(y * w)
                seedIfWhite(y * w + (w - 1))
            }

            while (qHead < qTail) {
                val cur = queue[qHead++]
                val cx = cur % w
                val cy = cur / w
                if (cx > 0) seedIfWhite(cur - 1)
                if (cx + 1 < w) seedIfWhite(cur + 1)
                if (cy > 0) seedIfWhite(cur - w)
                if (cy + 1 < h) seedIfWhite(cur + w)
            }

            // 1px soft edge feather only along pixels touching stripped exterior paper
            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until w) {
                    val idx = rowOff + x
                    if (visited[idx]) continue
                    val px = out[idx]
                    val a = (px ushr 24) and 0xFF
                    if (a == 0) continue
                    val touchesBg = (x > 0 && visited[idx - 1]) ||
                        (x + 1 < w && visited[idx + 1]) ||
                        (y > 0 && visited[idx - w]) ||
                        (y + 1 < h && visited[idx + w])
                    if (!touchesBg) continue
                    val (whiteness, chroma) = pixelWhitenessAndChroma(px)
                    if (whiteness >= 205f && chroma <= 34f) {
                        val factor = ((224f - whiteness) / 19f).coerceIn(0f, 1f)
                        val na = (a * factor).roundToInt().coerceIn(0, 255)
                        out[idx] = (na shl 24) or (px and 0x00FFFFFF)
                    }
                }
            }
        }

        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                val a = (out[rowOff + x] ushr 24) and 0xFF
                if (a >= 20) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) {
            return TrimmedPixels(out, w, h)
        }

        val cx0 = max(0, minX - 1)
        val cy0 = max(0, minY - 1)
        val cx1 = min(w - 1, maxX + 1)
        val cy1 = min(h - 1, maxY + 1)
        val cw = cx1 - cx0 + 1
        val ch = cy1 - cy0 + 1
        val cropped = IntArray(cw * ch)
        for (y in 0 until ch) {
            System.arraycopy(out, (cy0 + y) * w + cx0, cropped, y * cw, cw)
        }
        return TrimmedPixels(cropped, cw, ch)
    }

    private fun isExteriorPaperWhite(argb: Int): Boolean {
        val a = (argb ushr 24) and 0xFF
        if (a < 40) return true
        val (whiteness, chroma) = pixelWhitenessAndChroma(argb)
        return whiteness >= 224f && chroma <= 28f
    }

    private fun pixelWhitenessAndChroma(argb: Int): Pair<Float, Float> {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val luma = 0.299f * r + 0.587f * g + 0.114f * b
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val chroma = (maxC - minC).toFloat()
        return (luma - chroma * 1.15f) to chroma
    }

    /**
     * Expands quick user brush strokes painted over eye sockets in [strokeMask] into clean
     * eyelid-bounded socket holes using local skin/resin color modeling from [headBitmap],
     * merging into [existingMask] and returning a new ARGB_8888 alpha mask matching [strokeMask].
     */
    fun refineStrokeToEyeSocketBitmap(
        headBitmap: Bitmap?,
        strokeMask: Bitmap,
        existingMask: Bitmap
    ): Bitmap {
        val w = existingMask.width.coerceAtLeast(1)
        val h = existingMask.height.coerceAtLeast(1)
        val strokeScaled = if (strokeMask.width == w && strokeMask.height == h) {
            strokeMask
        } else {
            Bitmap.createScaledBitmap(strokeMask, w, h, true)
        }
        val strokePixels = IntArray(w * h)
        strokeScaled.getPixels(strokePixels, 0, w, 0, 0, w, h)
        if (strokeScaled !== strokeMask) strokeScaled.recycle()

        val existingPixels = IntArray(w * h)
        existingMask.getPixels(existingPixels, 0, w, 0, 0, w, h)

        val strokeAlpha = IntArray(w * h) { (strokePixels[it] ushr 24) and 0xFF }
        val existingAlpha = IntArray(w * h) { (existingPixels[it] ushr 24) and 0xFF }

        val mergedAlpha: IntArray = if (headBitmap != null && !headBitmap.isRecycled) {
            val headScaled = if (headBitmap.width == w && headBitmap.height == h) {
                headBitmap
            } else {
                Bitmap.createScaledBitmap(headBitmap, w, h, true)
            }
            val headPixels = IntArray(w * h)
            headScaled.getPixels(headPixels, 0, w, 0, 0, w, h)
            if (headScaled !== headBitmap) headScaled.recycle()
            refineStrokeToEyeSocketPixels(headPixels, strokeAlpha, existingAlpha, w, h)
        } else {
            IntArray(w * h) { max(existingAlpha[it], strokeAlpha[it]) }
        }

        val outPixels = IntArray(w * h) { i ->
            val a = mergedAlpha[i].coerceIn(0, 255)
            if (a == 0) 0 else (a shl 24)
        }
        return Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Pure pixel-array implementation of local skin-aware eye-socket segmentation + hole filling.
     */
    fun refineStrokeToEyeSocketPixels(
        headPixels: IntArray,
        strokeAlpha: IntArray,
        existingMaskAlpha: IntArray,
        w: Int,
        h: Int
    ): IntArray {
        val total = w * h
        val outMask = existingMaskAlpha.copyOf(total)
        if (w <= 4 || h <= 4 || headPixels.size < total || strokeAlpha.size < total) {
            return outMask
        }

        val strokeVisited = BooleanArray(total)
        val queue = IntArray(total)
        val compPixels = IntArray(total)

        for (startIdx in 0 until total) {
            if (strokeVisited[startIdx] || strokeAlpha[startIdx] < 64) continue

            var qHead = 0
            var qTail = 0
            var compLen = 0
            strokeVisited[startIdx] = true
            queue[qTail++] = startIdx

            var sMinX = w
            var sMaxX = -1
            var sMinY = h
            var sMaxY = -1

            while (qHead < qTail) {
                val cur = queue[qHead++]
                compPixels[compLen++] = cur
                val cx = cur % w
                val cy = cur / w
                if (cx < sMinX) sMinX = cx
                if (cx > sMaxX) sMaxX = cx
                if (cy < sMinY) sMinY = cy
                if (cy > sMaxY) sMaxY = cy

                if (cx > 0 && !strokeVisited[cur - 1] && strokeAlpha[cur - 1] >= 64) {
                    strokeVisited[cur - 1] = true
                    queue[qTail++] = cur - 1
                }
                if (cx + 1 < w && !strokeVisited[cur + 1] && strokeAlpha[cur + 1] >= 64) {
                    strokeVisited[cur + 1] = true
                    queue[qTail++] = cur + 1
                }
                if (cy > 0 && !strokeVisited[cur - w] && strokeAlpha[cur - w] >= 64) {
                    strokeVisited[cur - w] = true
                    queue[qTail++] = cur - w
                }
                if (cy + 1 < h && !strokeVisited[cur + w] && strokeAlpha[cur + w] >= 64) {
                    strokeVisited[cur + w] = true
                    queue[qTail++] = cur + w
                }
            }

            if (compLen < 16) continue

            val spanX = sMaxX - sMinX + 1
            val spanY = sMaxY - sMinY + 1
            val padX = (spanX * 0.95f).roundToInt()
                .coerceIn((w * 0.11f).roundToInt().coerceAtLeast(10), (w * 0.24f).roundToInt().coerceAtLeast(16))
            val padY = (spanY * 0.95f).roundToInt()
                .coerceIn((h * 0.11f).roundToInt().coerceAtLeast(10), (h * 0.22f).roundToInt().coerceAtLeast(16))
            val wx0 = max(0, sMinX - padX)
            val wx1 = min(w - 1, sMaxX + padX)
            val wy0 = max(0, sMinY - padY)
            val wy1 = min(h - 1, sMaxY + padY)
            val ww = wx1 - wx0 + 1
            val wh = wy1 - wy0 + 1
            val wTotal = ww * wh

            // Sample surrounding doll skin/resin from outer perimeter ring of the local window
            val ringW = max(2, ww / 7)
            val ringH = max(2, wh / 7)
            val borderSamples = ArrayList<Int>(wTotal / 2)
            for (ly in 0 until wh) {
                val gy = wy0 + ly
                val inYRing = ly < ringH || ly >= wh - ringH
                for (lx in 0 until ww) {
                    val gx = wx0 + lx
                    if (!inYRing && lx >= ringW && lx < ww - ringW) continue
                    val gi = gy * w + gx
                    if (strokeAlpha[gi] >= 32 || existingMaskAlpha[gi] >= 128) continue
                    borderSamples.add(headPixels[gi])
                }
            }

            if (borderSamples.size < 8) {
                for (i in 0 until compLen) {
                    val gi = compPixels[i]
                    outMask[gi] = max(outMask[gi], strokeAlpha[gi])
                }
                continue
            }

            // Use 45th..90th luminance slice to avoid dark brows/hair/eyeliner or specular glare
            borderSamples.sortBy { rgbLuma(it) }
            val trimLo = if (borderSamples.size >= 16) (borderSamples.size * 0.45f).toInt() else 0
            val trimHi = if (borderSamples.size >= 16) (borderSamples.size * 0.90f).toInt().coerceAtLeast(trimLo + 1) else borderSamples.size
            val skinSlice = borderSamples.subList(trimLo, trimHi)

            val rs = skinSlice.map { (it ushr 16) and 0xFF }.sorted()
            val gs = skinSlice.map { (it ushr 8) and 0xFF }.sorted()
            val bs = skinSlice.map { it and 0xFF }.sorted()
            val skinR = rs[rs.size / 2].toFloat()
            val skinG = gs[gs.size / 2].toFloat()
            val skinB = bs[bs.size / 2].toFloat()
            val skinChroma = max(skinR, max(skinG, skinB)) - min(skinR, min(skinG, skinB))
            val skinRb = skinR - skinB

            val spreads = FloatArray(skinSlice.size) { idx ->
                val p = skinSlice[idx]
                computeSkinColorDistance(p, skinR, skinG, skinB, skinChroma, skinRb)
            }.sortedArray()
            val skinSpread = spreads[spreads.size / 2]

            val skinDist = FloatArray(wTotal)
            val lumaBuf = FloatArray(wTotal)
            for (ly in 0 until wh) {
                val gy = wy0 + ly
                val lOff = ly * ww
                val gOff = gy * w + wx0
                for (lx in 0 until ww) {
                    val argb = headPixels[gOff + lx]
                    skinDist[lOff + lx] = computeSkinColorDistance(argb, skinR, skinG, skinB, skinChroma, skinRb)
                    lumaBuf[lOff + lx] = rgbLuma(argb)
                }
            }

            val gradMag = FloatArray(wTotal)
            for (ly in 1 until wh - 1) {
                val lOff = ly * ww
                for (lx in 1 until ww - 1) {
                    val wi = lOff + lx
                    val gxVal = (lumaBuf[wi + 1 - ww] + 2f * lumaBuf[wi + 1] + lumaBuf[wi + 1 + ww]) -
                        (lumaBuf[wi - 1 - ww] + 2f * lumaBuf[wi - 1] + lumaBuf[wi - 1 + ww])
                    val gyVal = (lumaBuf[wi - 1 + ww] + 2f * lumaBuf[wi + ww] + lumaBuf[wi + 1 + ww]) -
                        (lumaBuf[wi - 1 - ww] + 2f * lumaBuf[wi - ww] + lumaBuf[wi + 1 - ww])
                    gradMag[wi] = hypot(gxVal, gyVal) * 0.25f
                }
            }

            val strokeDistList = FloatArray(compLen) { idx ->
                val gi = compPixels[idx]
                val lx = (gi % w) - wx0
                val ly = (gi / w) - wy0
                skinDist[ly * ww + lx]
            }.sortedArray()
            val strokeMedianDist = strokeDistList[strokeDistList.size / 2]

            val floorThr = (skinSpread * 2.1f + 10f).coerceIn(12f, 38f)
            var curThr = min(floorThr, max(12f, strokeMedianDist * 0.55f)).coerceAtLeast(12f)
            val edgeStopThr = max(48f, skinSpread * 5.0f + 40f)
            val maxSafeArea = max(compLen * 5.0f, total * 0.11f).roundToInt()

            var winningRegion: BooleanArray? = null
            val localQueue = IntArray(wTotal)

            for (attempt in 0 until 3) {
                val region = BooleanArray(wTotal)
                var lHead = 0
                var lTail = 0
                for (i in 0 until compLen) {
                    val gi = compPixels[i]
                    val wi = ((gi / w) - wy0) * ww + ((gi % w) - wx0)
                    if (!region[wi]) {
                        region[wi] = true
                        localQueue[lTail++] = wi
                    }
                }

                var leaked = false
                var grownCount = lTail
                while (lHead < lTail) {
                    val wi = localQueue[lHead++]
                    val lx = wi % ww
                    val ly = wi / ww
                    if ((lx == 0 && wx0 > 0) || (lx == ww - 1 && wx1 < w - 1) ||
                        (ly == 0 && wy0 > 0) || (ly == wh - 1 && wy1 < h - 1)
                    ) {
                        leaked = true
                        break
                    }
                    if (grownCount > maxSafeArea) {
                        leaked = true
                        break
                    }

                    fun tryExpand(nwi: Int) {
                        if (region[nwi]) return
                        val d = skinDist[nwi]
                        if (d < curThr) return
                        if (gradMag[nwi] > edgeStopThr && d < curThr * 1.35f) return
                        region[nwi] = true
                        localQueue[lTail++] = nwi
                        grownCount++
                    }

                    if (lx > 0) tryExpand(wi - 1)
                    if (lx + 1 < ww) tryExpand(wi + 1)
                    if (ly > 0) tryExpand(wi - ww)
                    if (ly + 1 < wh) tryExpand(wi + ww)
                }

                if (!leaked) {
                    winningRegion = region
                    break
                }
                curThr *= 1.38f
            }

            if (winningRegion == null) {
                for (i in 0 until compLen) {
                    val gi = compPixels[i]
                    outMask[gi] = max(outMask[gi], strokeAlpha[gi])
                }
                continue
            }

            // Fill enclosed interior islands (e.g. specular catchlights on original doll eye)
            val extVisited = BooleanArray(wTotal)
            var eHead = 0
            var eTail = 0
            fun seedExterior(wi: Int) {
                if (!winningRegion[wi] && !extVisited[wi]) {
                    extVisited[wi] = true
                    localQueue[eTail++] = wi
                }
            }
            for (lx in 0 until ww) {
                seedExterior(lx)
                seedExterior((wh - 1) * ww + lx)
            }
            for (ly in 1 until wh - 1) {
                seedExterior(ly * ww)
                seedExterior(ly * ww + (ww - 1))
            }
            while (eHead < eTail) {
                val wi = localQueue[eHead++]
                val lx = wi % ww
                val ly = wi / ww
                if (lx > 0) seedExterior(wi - 1)
                if (lx + 1 < ww) seedExterior(wi + 1)
                if (ly > 0) seedExterior(wi - ww)
                if (ly + 1 < wh) seedExterior(wi + ww)
            }
            for (wi in 0 until wTotal) {
                if (!winningRegion[wi] && !extVisited[wi]) {
                    winningRegion[wi] = true
                }
            }

            // 1px morphological closing (bridges tiny 1px lash gaps without losing original true pixels)
            val dilated = BooleanArray(wTotal)
            for (ly in 0 until wh) {
                val lOff = ly * ww
                for (lx in 0 until ww) {
                    val wi = lOff + lx
                    if (winningRegion[wi]) {
                        dilated[wi] = true
                    } else {
                        val hasTrueNeighbor = (lx > 0 && winningRegion[wi - 1]) ||
                            (lx + 1 < ww && winningRegion[wi + 1]) ||
                            (ly > 0 && winningRegion[wi - ww]) ||
                            (ly + 1 < wh && winningRegion[wi + ww])
                        if (hasTrueNeighbor) dilated[wi] = true
                    }
                }
            }
            val closed = BooleanArray(wTotal)
            for (ly in 0 until wh) {
                val lOff = ly * ww
                for (lx in 0 until ww) {
                    val wi = lOff + lx
                    if (winningRegion[wi]) {
                        closed[wi] = true
                    } else if (dilated[wi]) {
                        val surrounded = (lx == 0 || dilated[wi - 1]) &&
                            (lx + 1 == ww || dilated[wi + 1]) &&
                            (ly == 0 || dilated[wi - ww]) &&
                            (ly + 1 == wh || dilated[wi + ww])
                        if (surrounded) closed[wi] = true
                    }
                }
            }

            // Stage 3: Trimap F/B alpha matting + O(N) Guided Image Filter along the exact lid rim
            val regionFloat = FloatArray(wTotal) { wi -> if (closed[wi]) 1f else 0f }
            val guidedAlpha = refineMaskWithTrimapGuidedMatting(
                pixels = headPixels,
                w = w,
                h = h,
                roiLeft = wx0,
                roiTop = wy0,
                roiW = ww,
                roiH = wh,
                geomAlpha = regionFloat
            )
            for (ly in 0 until wh) {
                val gy = wy0 + ly
                val lOff = ly * ww
                val gOff = gy * w + wx0
                for (lx in 0 until ww) {
                    val a = guidedAlpha[lOff + lx]
                    if (a > 0) {
                        outMask[gOff + lx] = max(outMask[gOff + lx], a)
                    }
                }
            }
        }

        return outMask
    }

    private fun rgbLuma(argb: Int): Float {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    private fun computeSkinColorDistance(
        argb: Int,
        skinR: Float,
        skinG: Float,
        skinB: Float,
        skinChroma: Float,
        skinRb: Float
    ): Float {
        val r = ((argb ushr 16) and 0xFF).toFloat()
        val g = ((argb ushr 8) and 0xFF).toFloat()
        val b = (argb and 0xFF).toFloat()
        val dr = r - skinR
        val dg = g - skinG
        val db = b - skinB
        val baseDist = sqrt(0.30f * dr * dr + 0.59f * dg * dg + 0.11f * db * db)
        val chroma = max(r, max(g, b)) - min(r, min(g, b))
        val rb = r - b
        return baseDist + 0.25f * abs(rb - skinRb) + 0.18f * abs(chroma - skinChroma)
    }

    fun detectEyeSocketsFromBitmap(maskBmp: Bitmap?): DetectedMaskSockets {
        if (maskBmp == null || maskBmp.isRecycled) return DetectedMaskSockets(null, null, 0)
        val w = maskBmp.width.coerceAtLeast(1)
        val h = maskBmp.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        maskBmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val alpha = IntArray(w * h) { (pixels[it] ushr 24) and 0xFF }
        return detectEyeSocketsFromAlpha(alpha, w, h)
    }

    /**
     * Locates up to two largest eye-socket cutout components from an alpha mask array.
     */
    fun detectEyeSocketsFromAlpha(maskAlpha: IntArray, w: Int, h: Int): DetectedMaskSockets {
        val total = w * h
        if (w <= 0 || h <= 0 || maskAlpha.size < total) {
            return DetectedMaskSockets(null, null, 0)
        }
        val minArea = max(24, (total * 0.0012f).roundToInt())
        val visited = BooleanArray(total)
        val queue = IntArray(total)
        val components = ArrayList<SocketCompStats>(4)

        for (start in 0 until total) {
            if (visited[start] || maskAlpha[start] < 80) continue
            var qHead = 0
            var qTail = 0
            visited[start] = true
            queue[qTail++] = start

            var sumX = 0.0
            var sumY = 0.0
            var sumXX = 0.0
            var sumYY = 0.0
            var sumXY = 0.0
            var minX = w
            var maxX = -1
            var minY = h
            var maxY = -1
            var count = 0

            while (qHead < qTail) {
                val cur = queue[qHead++]
                val cx = cur % w
                val cy = cur / w
                count++
                sumX += cx
                sumY += cy
                sumXX += cx.toDouble() * cx
                sumYY += cy.toDouble() * cy
                sumXY += cx.toDouble() * cy
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy

                if (cx > 0 && !visited[cur - 1] && maskAlpha[cur - 1] >= 80) {
                    visited[cur - 1] = true
                    queue[qTail++] = cur - 1
                }
                if (cx + 1 < w && !visited[cur + 1] && maskAlpha[cur + 1] >= 80) {
                    visited[cur + 1] = true
                    queue[qTail++] = cur + 1
                }
                if (cy > 0 && !visited[cur - w] && maskAlpha[cur - w] >= 80) {
                    visited[cur - w] = true
                    queue[qTail++] = cur - w
                }
                if (cy + 1 < h && !visited[cur + w] && maskAlpha[cur + w] >= 80) {
                    visited[cur + w] = true
                    queue[qTail++] = cur + w
                }
            }

            if (count < minArea) continue
            val meanX = sumX / count
            val meanY = sumY / count
            val mu20 = sumXX / count - meanX * meanX
            val mu02 = sumYY / count - meanY * meanY
            val mu11 = sumXY / count - meanX * meanY
            val trace = mu20 + mu02
            val diff = mu20 - mu02
            val root = sqrt(max(0.0, diff * diff + 4.0 * mu11 * mu11))
            val lambda1 = (trace + root) * 0.5
            val lambda2 = (trace - root) * 0.5
            val tiltDeg = if (trace > 4.0 && lambda1 > lambda2 * 1.2) {
                (0.5 * atan2(2.0 * mu11, diff) * 180.0 / PI).toFloat().coerceIn(-22f, 22f)
            } else {
                0f
            }

            components.add(
                SocketCompStats(
                    pixelCount = count,
                    centerXNorm = (meanX.toFloat() / w).coerceIn(0.05f, 0.95f),
                    centerYNorm = (meanY.toFloat() / h).coerceIn(0.05f, 0.95f),
                    halfWidthNorm = (((maxX - minX + 1) * 0.5f) / w).coerceIn(0.03f, 0.32f),
                    halfHeightNorm = (((maxY - minY + 1) * 0.5f) / h).coerceIn(0.025f, 0.28f),
                    tiltDeg = tiltDeg
                )
            )
        }

        if (components.isEmpty()) return DetectedMaskSockets(null, null, 0)
        val topTwo = components.sortedByDescending { it.pixelCount }.take(2).sortedBy { it.centerXNorm }

        fun toAnchorBox(s: SocketCompStats) = EyeSocketAnchorBox(
            centerX = s.centerXNorm,
            centerY = s.centerYNorm,
            halfWidth = s.halfWidthNorm,
            halfHeight = s.halfHeightNorm,
            tiltDeg = s.tiltDeg
        )

        return if (topTwo.size >= 2) {
            DetectedMaskSockets(left = toAnchorBox(topTwo[0]), right = toAnchorBox(topTwo[1]), count = 2)
        } else {
            val single = toAnchorBox(topTwo[0])
            if (single.centerX < 0.5f) {
                DetectedMaskSockets(left = single, right = null, count = 1)
            } else {
                DetectedMaskSockets(left = null, right = single, count = 1)
            }
        }
    }

    fun buildSocketCastShadowBitmap(
        maskBmp: Bitmap?,
        intensity: Float,
        avgHalfHeightNorm: Float = 0.065f
    ): Bitmap? {
        if (maskBmp == null || maskBmp.isRecycled || intensity <= 0.01f) return null
        val w = maskBmp.width.coerceAtLeast(1)
        val h = maskBmp.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        maskBmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val alpha = IntArray(w * h) { (pixels[it] ushr 24) and 0xFF }
        val shadowPixels = buildSocketCastShadowPixels(alpha, w, h, intensity, avgHalfHeightNorm)
        return Bitmap.createBitmap(shadowPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Generates a soft upper-eyelid drop shadow + subtle orbital rim AO strictly inside the
     * punched eye-socket openings (`maskAlpha > 0`). Outside pixels are strictly transparent (`0`).
     */
    fun buildSocketCastShadowPixels(
        maskAlpha: IntArray,
        w: Int,
        h: Int,
        intensity: Float,
        avgHalfHeightNorm: Float = 0.065f
    ): IntArray {
        val total = w * h
        val out = IntArray(total)
        val clampedIntensity = intensity.coerceIn(0f, 1f)
        if (clampedIntensity <= 0.01f || w <= 0 || h <= 0 || maskAlpha.size < total) {
            return out
        }

        // Operate strictly within the padded bounding box around punched sockets (identical output, ~12x faster at 1280px)
        val maskBounds = findNonZeroAlphaBounds(maskAlpha, w, h) ?: return out
        val avgHalfH = avgHalfHeightNorm.coerceIn(0.03f, 0.16f) * h
        val dropY = (avgHalfH * 0.42f).roundToInt().coerceIn(3, max(4, h / 8))
        val blurUpperR = (avgHalfH * 0.36f).roundToInt().coerceIn(3, max(4, h / 12))
        val blurRimR = (avgHalfH * 0.22f).roundToInt().coerceIn(2, max(3, h / 18))
        val pad = dropY + blurUpperR * 2 + 6

        val bx0 = (maskBounds.left - pad).coerceAtLeast(0)
        val by0 = (maskBounds.top - pad).coerceAtLeast(0)
        val bx1 = (maskBounds.right + pad).coerceAtMost(w)
        val by1 = (maskBounds.bottom + pad).coerceAtMost(h)
        val bw = (bx1 - bx0).coerceAtLeast(1)
        val bh = (by1 - by0).coerceAtLeast(1)
        val bTotal = bw * bh

        val faceAlphaSub = IntArray(bTotal)
        val holeAlphaSub = IntArray(bTotal)
        for (ly in 0 until bh) {
            val gOff = (by0 + ly) * w + bx0
            val sOff = ly * bw
            for (lx in 0 until bw) {
                val m = maskAlpha[gOff + lx].coerceIn(0, 255)
                holeAlphaSub[sOff + lx] = m
                faceAlphaSub[sOff + lx] = 255 - m
            }
        }

        val shiftedFace = IntArray(bTotal)
        for (ly in 0 until bh) {
            val srcLy = (ly - dropY).coerceAtLeast(0)
            System.arraycopy(faceAlphaSub, srcLy * bw, shiftedFace, ly * bw, bw)
        }

        val upperBlurred = boxBlurTwice(shiftedFace, bw, bh, blurUpperR)
        val rimBlurred = boxBlurTwice(faceAlphaSub, bw, bh, blurRimR)

        // Directional shadow & rim AO weights: fade smoothly down to 0 before reaching lower eyelid
        val upperWeightSub = FloatArray(bTotal)
        val rimWeightSub = FloatArray(bTotal)
        for (lx in 0 until bw) {
            var ly = 0
            while (ly < bh) {
                while (ly < bh && holeAlphaSub[ly * bw + lx] <= 4) ly++
                if (ly >= bh) break
                val runTop = ly
                while (ly < bh && holeAlphaSub[ly * bw + lx] > 4) ly++
                val runBot = ly - 1
                val runSpan = max(1, runBot - runTop).toFloat()
                for (ry in runTop..runBot) {
                    val vFrac = (ry - runTop).toFloat() / runSpan
                    val us = ((vFrac - 0.62f) / 0.20f).coerceIn(0f, 1f)
                    upperWeightSub[ry * bw + lx] = 1f - us * us * (3f - 2f * us)
                    val s = ((vFrac - 0.42f) / 0.30f).coerceIn(0f, 1f)
                    val fade = 1f - s * s * (3f - 2f * s)
                    rimWeightSub[ry * bw + lx] = 0.24f * fade
                }
            }
        }

        val shadowRgb = (34 shl 16) or (18 shl 8) or 22
        val maxAlphaScale = clampedIntensity * 0.72f

        for (ly in 0 until bh) {
            val gOff = (by0 + ly) * w + bx0
            val sOff = ly * bw
            for (lx in 0 until bw) {
                val holeFactor = holeAlphaSub[sOff + lx] / 255f
                if (holeFactor <= 0f) continue
                val combined = ((upperBlurred[sOff + lx] * 0.88f * upperWeightSub[sOff + lx] +
                    rimBlurred[sOff + lx] * rimWeightSub[sOff + lx]).coerceIn(0f, 255f)) *
                    holeFactor * maxAlphaScale
                val a = combined.roundToInt().coerceIn(0, 215)
                if (a > 0) {
                    out[gOff + lx] = (a shl 24) or shadowRgb
                }
            }
        }
        return out
    }

    /**
     * Builds an RGB-decontaminated copy of [headBmp] along the narrow eye-socket rim of [maskBmp]
     * so DST_OUT compositing over white sclera never leaves old dark socket bleed along eyelids.
     */
    fun buildDecontaminatedHeadBitmap(headBmp: Bitmap?, maskBmp: Bitmap?): Bitmap? {
        if (headBmp == null || headBmp.isRecycled || maskBmp == null || maskBmp.isRecycled) return null
        val mw = maskBmp.width.coerceAtLeast(1)
        val mh = maskBmp.height.coerceAtLeast(1)
        val maskPixels = IntArray(mw * mh)
        maskBmp.getPixels(maskPixels, 0, mw, 0, 0, mw, mh)
        val maskAlpha = IntArray(mw * mh) { (maskPixels[it] ushr 24) and 0xFF }
        val maskBounds = findNonZeroAlphaBounds(maskAlpha, mw, mh) ?: return null

        val hw = headBmp.width.coerceAtLeast(1)
        val hh = headBmp.height.coerceAtLeast(1)
        val sx = hw / mw.toFloat()
        val sy = hh / mh.toFloat()
        val pad = 14
        val bx0 = ((maskBounds.left * sx).toInt() - pad).coerceIn(0, hw - 1)
        val by0 = ((maskBounds.top * sy).toInt() - pad).coerceIn(0, hh - 1)
        val bx1 = (kotlin.math.ceil((maskBounds.right * sx).toDouble()).toInt() + pad).coerceIn(bx0 + 1, hw)
        val by1 = (kotlin.math.ceil((maskBounds.bottom * sy).toDouble()).toInt() + pad).coerceIn(by0 + 1, hh)
        val rw = bx1 - bx0
        val rh = by1 - by0

        val outBmp = headBmp.copy(Bitmap.Config.ARGB_8888, true) ?: return null
        val roiPixels = IntArray(rw * rh)
        outBmp.getPixels(roiPixels, 0, rw, bx0, by0, rw, rh)
        decontaminateSocketRimRoiInPlace(
            roiPixels = roiPixels,
            rw = rw,
            rh = rh,
            roiLeft = bx0,
            roiTop = by0,
            fullW = hw,
            fullH = hh,
            maskAlpha = maskAlpha,
            maskW = mw,
            maskH = mh
        )
        outBmp.setPixels(roiPixels, 0, rw, bx0, by0, rw, rh)
        return outBmp
    }

    /**
     * Pure JVM foreground color decontamination along the socket cutout rim. Removes old interior
     * socket color contamination from semi-transparent eyelid boundary pixels prior to DST_OUT blending.
     */
    fun decontaminateSocketRimPixels(
        headPixels: IntArray,
        w: Int,
        h: Int,
        maskAlpha: IntArray,
        maskW: Int = w,
        maskH: Int = h
    ): IntArray {
        val total = w * h
        if (w <= 0 || h <= 0 || maskW <= 0 || maskH <= 0 || headPixels.size < total || maskAlpha.size < maskW * maskH) {
            return headPixels.copyOf()
        }
        val maskBounds = findNonZeroAlphaBounds(maskAlpha, maskW, maskH) ?: return headPixels.copyOf()
        val sx = w / maskW.toFloat()
        val sy = h / maskH.toFloat()
        val pad = 14
        val bx0 = ((maskBounds.left * sx).toInt() - pad).coerceIn(0, w - 1)
        val by0 = ((maskBounds.top * sy).toInt() - pad).coerceIn(0, h - 1)
        val bx1 = (kotlin.math.ceil((maskBounds.right * sx).toDouble()).toInt() + pad).coerceIn(bx0 + 1, w)
        val by1 = (kotlin.math.ceil((maskBounds.bottom * sy).toDouble()).toInt() + pad).coerceIn(by0 + 1, h)
        val rw = bx1 - bx0
        val rh = by1 - by0

        val roiPixels = IntArray(rw * rh)
        for (ly in 0 until rh) {
            System.arraycopy(headPixels, (by0 + ly) * w + bx0, roiPixels, ly * rw, rw)
        }
        decontaminateSocketRimRoiInPlace(
            roiPixels = roiPixels,
            rw = rw,
            rh = rh,
            roiLeft = bx0,
            roiTop = by0,
            fullW = w,
            fullH = h,
            maskAlpha = maskAlpha,
            maskW = maskW,
            maskH = maskH
        )
        val out = headPixels.copyOf()
        for (ly in 0 until rh) {
            System.arraycopy(roiPixels, ly * rw, out, (by0 + ly) * w + bx0, rw)
        }
        return out
    }

    private fun decontaminateSocketRimRoiInPlace(
        roiPixels: IntArray,
        rw: Int,
        rh: Int,
        roiLeft: Int,
        roiTop: Int,
        fullW: Int,
        fullH: Int,
        maskAlpha: IntArray,
        maskW: Int,
        maskH: Int
    ) {
        val n = rw * rh
        if (n <= 0) return

        val roiMask = IntArray(n)
        val roiMaskFloat = FloatArray(n)
        val sameDims = maskW == fullW && maskH == fullH
        for (ly in 0 until rh) {
            val gy = roiTop + ly
            val rowOff = ly * rw
            for (lx in 0 until rw) {
                val gx = roiLeft + lx
                val m = if (sameDims) {
                    maskAlpha[gy * maskW + gx].coerceIn(0, 255)
                } else {
                    val mx = ((gx + 0.5f) * maskW / fullW.toFloat() - 0.5f).coerceIn(0f, (maskW - 1).toFloat())
                    val my = ((gy + 0.5f) * maskH / fullH.toFloat() - 0.5f).coerceIn(0f, (maskH - 1).toFloat())
                    val x0 = mx.toInt()
                    val y0 = my.toInt()
                    val x1 = (x0 + 1).coerceAtMost(maskW - 1)
                    val y1 = (y0 + 1).coerceAtMost(maskH - 1)
                    val tx = mx - x0
                    val ty = my - y0
                    val m00 = maskAlpha[y0 * maskW + x0].coerceIn(0, 255).toFloat()
                    val m10 = maskAlpha[y0 * maskW + x1].coerceIn(0, 255).toFloat()
                    val m01 = maskAlpha[y1 * maskW + x0].coerceIn(0, 255).toFloat()
                    val m11 = maskAlpha[y1 * maskW + x1].coerceIn(0, 255).toFloat()
                    val top = m00 + (m10 - m00) * tx
                    val bot = m01 + (m11 - m01) * tx
                    (top + (bot - top) * ty).roundToInt().coerceIn(0, 255)
                }
                roiMask[rowOff + lx] = m
                roiMaskFloat[rowOff + lx] = m.toFloat()
            }
        }

        val wideMask = boxMeanFloat(roiMaskFloat, rw, rh, 3)
        val srcRoi = roiPixels.copyOf()

        fun sampleRoiMask(fx: Float, fy: Float): Float {
            val cx = fx.coerceIn(0f, (rw - 1).toFloat())
            val cy = fy.coerceIn(0f, (rh - 1).toFloat())
            val x0 = cx.toInt()
            val y0 = cy.toInt()
            val x1 = (x0 + 1).coerceAtMost(rw - 1)
            val y1 = (y0 + 1).coerceAtMost(rh - 1)
            val tx = cx - x0
            val ty = cy - y0
            val a00 = roiMaskFloat[y0 * rw + x0]
            val a10 = roiMaskFloat[y0 * rw + x1]
            val a01 = roiMaskFloat[y1 * rw + x0]
            val a11 = roiMaskFloat[y1 * rw + x1]
            val top = a00 + (a10 - a00) * tx
            val bot = a01 + (a11 - a01) * tx
            return top + (bot - top) * ty
        }

        for (ly in 0 until rh) {
            val rowOff = ly * rw
            for (lx in 0 until rw) {
                val idx = rowOff + lx
                val m = roiMask[idx]
                val isPartial = m in 1..254
                val isInnerBleedGuard = (m == 255) && (wideMask[idx] < 252f)
                val isOuterShoulder = (m == 0) && has8NeighborMaskAtLeast(roiMask, rw, rh, lx, ly, 16)
                if (!isPartial && !isInnerBleedGuard && !isOuterShoulder) continue

                val gx = wideMask[rowOff + (lx + 1).coerceAtMost(rw - 1)] - wideMask[rowOff + (lx - 1).coerceAtLeast(0)]
                val gy = wideMask[(ly + 1).coerceAtMost(rh - 1) * rw + lx] - wideMask[(ly - 1).coerceAtLeast(0) * rw + lx]
                val len = hypot(-gx, -gy)
                if (len < 0.5f) continue
                val nx = -gx / len
                val ny = -gy / len

                var sEdge = -1f
                var s = 0f
                while (s <= 9f) {
                    if (sampleRoiMask(lx + nx * s, ly + ny * s) <= 2f) {
                        sEdge = s
                        break
                    }
                    s += 0.5f
                }
                if (sEdge < 0f) continue

                val offsets = if (ny < -0.25f) floatArrayOf(0.5f, 1.0f, 1.5f) else floatArrayOf(1.5f, 2.5f, 3.5f)
                var fSumR = 0f
                var fSumG = 0f
                var fSumB = 0f
                var fCnt = 0
                fun addCleanSample(fx: Float, fy: Float) {
                    val sx = fx.roundToInt()
                    val sy = fy.roundToInt()
                    if (sx !in 0 until rw || sy !in 0 until rh) return
                    val sIdx = sy * rw + sx
                    if (roiMask[sIdx] > 2) return
                    val sc = srcRoi[sIdx]
                    fSumR += (sc ushr 16) and 0xFF
                    fSumG += (sc ushr 8) and 0xFF
                    fSumB += sc and 0xFF
                    fCnt++
                }
                for (off in offsets) {
                    addCleanSample(lx + nx * (sEdge + off), ly + ny * (sEdge + off))
                }
                val midDist = sEdge + offsets[1]
                addCleanSample(lx + nx * midDist - ny * 0.8f, ly + ny * midDist + nx * 0.8f)
                addCleanSample(lx + nx * midDist + ny * 0.8f, ly + ny * midDist - nx * 0.8f)
                if (fCnt == 0) continue

                val fR = fSumR / fCnt
                val fG = fSumG / fCnt
                val fB = fSumB / fCnt
                val orig = srcRoi[idx]
                val origA = (orig ushr 24) and 0xFF

                if (isInnerBleedGuard) {
                    val outR = fR.roundToInt().coerceIn(0, 255)
                    val outG = fG.roundToInt().coerceIn(0, 255)
                    val outB = fB.roundToInt().coerceIn(0, 255)
                    roiPixels[idx] = (origA shl 24) or (outR shl 16) or (outG shl 8) or outB
                    continue
                }

                // Sample interior old-socket color B_old along inward normal
                var sInEdge = -1f
                var si = 0.5f
                while (si <= 8f) {
                    if (sampleRoiMask(lx - nx * si, ly - ny * si) >= 248f) {
                        sInEdge = si
                        break
                    }
                    si += 0.5f
                }
                var bSumR = 0f
                var bSumG = 0f
                var bSumB = 0f
                var bCnt = 0
                if (sInEdge >= 0f) {
                    for (off in floatArrayOf(1.5f, 2.5f, 3.5f)) {
                        val sx = (lx - nx * (sInEdge + off)).roundToInt()
                        val sy = (ly - ny * (sInEdge + off)).roundToInt()
                        if (sx in 0 until rw && sy in 0 until rh) {
                            val sIdx = sy * rw + sx
                            if (roiMask[sIdx] >= 240) {
                                val sc = srcRoi[sIdx]
                                bSumR += (sc ushr 16) and 0xFF
                                bSumG += (sc ushr 8) and 0xFF
                                bSumB += sc and 0xFF
                                bCnt++
                            }
                        }
                    }
                    if (bCnt == 0) {
                        val sx = (lx - nx * sInEdge).roundToInt().coerceIn(0, rw - 1)
                        val sy = (ly - ny * sInEdge).roundToInt().coerceIn(0, rh - 1)
                        val sc = srcRoi[sy * rw + sx]
                        bSumR = ((sc ushr 16) and 0xFF).toFloat()
                        bSumG = ((sc ushr 8) and 0xFF).toFloat()
                        bSumB = (sc and 0xFF).toFloat()
                        bCnt = 1
                    }
                }
                val bR = if (bCnt > 0) bSumR / bCnt else fR
                val bG = if (bCnt > 0) bSumG / bCnt else fG
                val bB = if (bCnt > 0) bSumB / bCnt else fB

                val iR = ((orig ushr 16) and 0xFF).toFloat()
                val iG = ((orig ushr 8) and 0xFF).toFloat()
                val iB = (orig and 0xFF).toFloat()
                val dR = bR - fR
                val dG = bG - fG
                val dB = bB - fB
                val dNormSq = dR * dR + dG * dG + dB * dB

                val wBlend: Float = if (isPartial) {
                    if (dNormSq < 64f) {
                        (m / 255f) * 0.8f
                    } else {
                        val vR = iR - fR
                        val vG = iG - fG
                        val vB = iB - fB
                        val t = (vR * dR + vG * dG + vB * dB) / dNormSq
                        val vNormSq = vR * vR + vG * vG + vB * vB
                        val perpDist = sqrt((vNormSq - t * t * dNormSq).coerceAtLeast(0f))
                        if (t > 0.04f && perpDist <= 32f) {
                            if (t <= 1.35f || ny >= -0.25f) {
                                if (m >= 24 || t >= 0.15f) 1f else (m / 24f).coerceIn(0f, 1f)
                            } else {
                                (m / 255f * 0.45f).coerceIn(0f, 0.45f)
                            }
                        } else if (m >= 180) {
                            ((m - 180) / 75f) * 0.6f
                        } else {
                            0f
                        }
                    }
                } else {
                    // Outer shoulder: strictly lower eyelid pixels with visible old-socket contamination
                    if (ny > 0.10f && dNormSq >= 225f) {
                        val vR = iR - fR
                        val vG = iG - fG
                        val vB = iB - fB
                        val t = (vR * dR + vG * dG + vB * dB) / dNormSq
                        val vNormSq = vR * vR + vG * vG + vB * vB
                        val perpDist = sqrt((vNormSq - t * t * dNormSq).coerceAtLeast(0f))
                        if (t in 0.09f..0.95f && perpDist <= 22f) {
                            ((t - 0.06f) / 0.25f).coerceIn(0f, 0.85f)
                        } else {
                            0f
                        }
                    } else {
                        0f
                    }
                }

                if (wBlend > 0.005f) {
                    val outR = (iR + (fR - iR) * wBlend).roundToInt().coerceIn(0, 255)
                    val outG = (iG + (fG - iG) * wBlend).roundToInt().coerceIn(0, 255)
                    val outB = (iB + (fB - iB) * wBlend).roundToInt().coerceIn(0, 255)
                    roiPixels[idx] = (origA shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
        }
    }

    private fun has8NeighborMaskAtLeast(
        roiMask: IntArray,
        rw: Int,
        rh: Int,
        lx: Int,
        ly: Int,
        threshold: Int
    ): Boolean {
        val y0 = (ly - 1).coerceAtLeast(0)
        val y1 = (ly + 1).coerceAtMost(rh - 1)
        val x0 = (lx - 1).coerceAtLeast(0)
        val x1 = (lx + 1).coerceAtMost(rw - 1)
        for (yy in y0..y1) {
            val rowOff = yy * rw
            for (xx in x0..x1) {
                if (xx == lx && yy == ly) continue
                if (roiMask[rowOff + xx] >= threshold) return true
            }
        }
        return false
    }

    private fun boxBlurTwice(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val pass1 = boxBlurSeparable(src, w, h, radius)
        return boxBlurSeparable(pass1, w, h, radius)
    }

    private fun boxBlurSeparable(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        if (radius <= 0) return src.copyOf()
        val horiz = IntArray(w * h)
        val vert = IntArray(w * h)
        val window = radius * 2 + 1

        // Horizontal pass
        for (y in 0 until h) {
            val rowOff = y * w
            var sum = 0
            for (k in -radius..radius) {
                sum += src[rowOff + k.coerceIn(0, w - 1)]
            }
            for (x in 0 until w) {
                horiz[rowOff + x] = sum / window
                val removeX = (x - radius).coerceIn(0, w - 1)
                val addX = (x + radius + 1).coerceIn(0, w - 1)
                sum += src[rowOff + addX] - src[rowOff + removeX]
            }
        }

        // Vertical pass
        for (x in 0 until w) {
            var sum = 0
            for (k in -radius..radius) {
                sum += horiz[k.coerceIn(0, h - 1) * w + x]
            }
            for (y in 0 until h) {
                vert[y * w + x] = sum / window
                val removeY = (y - radius).coerceIn(0, h - 1)
                val addY = (y + radius + 1).coerceIn(0, h - 1)
                sum += horiz[addY * w + x] - horiz[removeY * w + x]
            }
        }

        return vert
    }

    /**
     * Expands or shrinks an eye-contour polygon radially around its centroid, favoring fuller
     * vertical eyelid height so BJD doll sockets avoid clipping top/bottom lashes or iris arcs.
     */
    fun expandContourAroundCentroid(
        points: List<NormalizedPoint>,
        expandRatio: Float
    ): List<NormalizedPoint> {
        if (points.size < 3) return points
        var sx = 0f
        var sy = 0f
        for (p in points) {
            sx += p.x
            sy += p.y
        }
        val cx = sx / points.size
        val cy = sy / points.size
        val clamped = expandRatio.coerceIn(-0.35f, 0.55f)
        val scaleX = (1f + clamped * 0.85f).coerceIn(0.45f, 1.85f)
        val scaleY = (1f + clamped * 1.15f).coerceIn(0.45f, 2.05f)
        return points.map { p ->
            NormalizedPoint(
                x = (cx + (p.x - cx) * scaleX).coerceIn(0.01f, 0.99f),
                y = (cy + (p.y - cy) * scaleY).coerceIn(0.01f, 0.99f)
            )
        }
    }

    /**
     * Computes bounding center, half-axes, and principal-axis tilt angle from a normalized contour.
     */
    fun contourToAnchorBox(points: List<NormalizedPoint>): EyeSocketAnchorBox? {
        if (points.size < 3) return null
        var minX = 1f
        var maxX = 0f
        var minY = 1f
        var maxY = 0f
        var sx = 0.0
        var sy = 0.0
        for (p in points) {
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
            sx += p.x
            sy += p.y
        }
        val n = points.size
        val mx = sx / n
        val my = sy / n
        var mu20 = 0.0
        var mu02 = 0.0
        var mu11 = 0.0
        for (p in points) {
            val dx = p.x - mx
            val dy = p.y - my
            mu20 += dx * dx
            mu02 += dy * dy
            mu11 += dx * dy
        }
        val diff = mu20 - mu02
        val tiltDeg = if ((mu20 + mu02) > 1e-6) {
            (0.5 * atan2(2.0 * mu11, diff) * 180.0 / PI).toFloat().coerceIn(-25f, 25f)
        } else {
            0f
        }
        return EyeSocketAnchorBox(
            centerX = ((minX + maxX) * 0.5f).coerceIn(0.05f, 0.95f),
            centerY = ((minY + maxY) * 0.5f).coerceIn(0.05f, 0.95f),
            halfWidth = ((maxX - minX) * 0.5f).coerceIn(0.03f, 0.34f),
            halfHeight = ((maxY - minY) * 0.5f).coerceIn(0.025f, 0.30f),
            tiltDeg = tiltDeg
        )
    }

    /**
     * Rasterizes left & right eye-contour polygons into a softly feathered cutout alpha mask Bitmap.
     */
    fun rasterizeEyeContoursToMaskBitmap(
        leftContour: List<NormalizedPoint>,
        rightContour: List<NormalizedPoint>,
        w: Int,
        h: Int,
        expandRatio: Float = 0.10f,
        featherRatio: Float = 0.08f
    ): Bitmap {
        val safeW = w.coerceAtLeast(32)
        val safeH = h.coerceAtLeast(32)
        val alpha = rasterizeEyeContoursToMaskPixels(
            leftContour = leftContour,
            rightContour = rightContour,
            w = safeW,
            h = safeH,
            expandRatio = expandRatio,
            featherRatio = featherRatio
        )
        val argb = IntArray(safeW * safeH) { i ->
            val a = alpha[i].coerceIn(0, 255)
            if (a == 0) 0 else (a shl 24)
        }
        return Bitmap.createBitmap(argb, safeW, safeH, Bitmap.Config.ARGB_8888)
    }

    /**
     * Pure JVM-testable Chaikin-smoothed polygon scanline rasterizer + separable edge feathering.
     */
    fun rasterizeEyeContoursToMaskPixels(
        leftContour: List<NormalizedPoint>,
        rightContour: List<NormalizedPoint>,
        w: Int,
        h: Int,
        expandRatio: Float = 0.10f,
        featherRatio: Float = 0.08f
    ): IntArray {
        val total = w * h
        val mask = IntArray(total)
        if (w <= 0 || h <= 0) return mask

        for (contour in listOf(leftContour, rightContour)) {
            if (contour.size < 3) continue
            val expanded = expandContourAroundCentroid(contour, expandRatio)
            val smooth = smoothClosedPolygonChaikin(expanded, iterations = 2)
            fillPolygonScanline(smooth, mask, w, h)
        }

        val blurR = (featherRatio.coerceIn(0f, 0.25f) * min(w, h) * 0.09f).roundToInt().coerceIn(0, 8)
        return if (blurR > 0) boxBlurSeparable(mask, w, h, blurR) else mask
    }

    private fun smoothClosedPolygonChaikin(
        points: List<NormalizedPoint>,
        iterations: Int
    ): List<NormalizedPoint> {
        var cur = points
        repeat(iterations.coerceIn(0, 3)) {
            if (cur.size < 3) return cur
            val next = ArrayList<NormalizedPoint>(cur.size * 2)
            for (i in cur.indices) {
                val p0 = cur[i]
                val p1 = cur[(i + 1) % cur.size]
                next.add(NormalizedPoint(0.75f * p0.x + 0.25f * p1.x, 0.75f * p0.y + 0.25f * p1.y))
                next.add(NormalizedPoint(0.25f * p0.x + 0.75f * p1.x, 0.25f * p0.y + 0.75f * p1.y))
            }
            cur = next
        }
        return cur
    }

    private fun fillPolygonScanline(
        poly: List<NormalizedPoint>,
        mask: IntArray,
        w: Int,
        h: Int
    ) {
        val n = poly.size
        if (n < 3) return
        val px = FloatArray(n) { poly[it].x * w }
        val py = FloatArray(n) { poly[it].y * h }
        var minY = h - 1
        var maxY = 0
        for (yVal in py) {
            val yi = yVal.toInt()
            if (yi < minY) minY = yi
            if (yi > maxY) maxY = yi
        }
        val y0 = minY.coerceIn(0, h - 1)
        val y1 = maxY.coerceIn(0, h - 1)
        val nodes = FloatArray(n + 2)

        for (y in y0..y1) {
            val scanY = y + 0.5f
            var nodeCount = 0
            var j = n - 1
            for (i in 0 until n) {
                val yi = py[i]
                val yj = py[j]
                if ((yi < scanY && yj >= scanY) || (yj < scanY && yi >= scanY)) {
                    nodes[nodeCount++] = px[i] + (scanY - yi) / (yj - yi) * (px[j] - px[i])
                }
                j = i
            }
            if (nodeCount < 2) continue
            nodes.sort(0, nodeCount)
            var idx = 0
            while (idx + 1 < nodeCount) {
                val xStart = nodes[idx].toInt().coerceIn(0, w - 1)
                val xEnd = nodes[idx + 1].toInt().coerceIn(0, w - 1)
                val rowOff = y * w
                for (x in xStart..xEnd) {
                    mask[rowOff + x] = 255
                }
                idx += 2
            }
        }
    }

    /**
     * Tier-2 pure Kotlin CV fallback detector for blank resin doll sculpts ("素头"), anime heads,
     * or tight close-up eye photos when neural face detection returns no faces.
     */
    fun autoDetectDollEyeSocketsCvBitmap(headBmp: Bitmap?): CvEyePairResult? {
        if (headBmp == null || headBmp.isRecycled) return null
        val w = headBmp.width.coerceAtLeast(1)
        val h = headBmp.height.coerceAtLeast(1)
        val pixels = IntArray(w * h)
        headBmp.getPixels(pixels, 0, w, 0, 0, w, h)
        return autoDetectDollEyeSocketsCvPixels(pixels, w, h)
    }

    fun autoDetectDollEyeSocketsCvPixels(
        headPixels: IntArray,
        w: Int,
        h: Int
    ): CvEyePairResult? {
        if (w < 32 || h < 32 || headPixels.size < w * h) return null

        val pw = min(192, w).coerceAtLeast(32)
        val ph = ((h.toFloat() * pw / w).roundToInt()).coerceIn(32, 192)
        val pTotal = pw * ph
        val proxy = IntArray(pTotal)
        for (py in 0 until ph) {
            val sy = ((py + 0.5f) * h / ph).toInt().coerceIn(0, h - 1)
            val sRow = sy * w
            val pRow = py * pw
            for (px in 0 until pw) {
                val sx = ((px + 0.5f) * w / pw).toInt().coerceIn(0, w - 1)
                proxy[pRow + px] = headPixels[sRow + sx]
            }
        }

        // Estimate studio backdrop color from corners & strip connected exterior background if uniform
        val isBg = detectProxyExteriorBackground(proxy, pw, ph)

        // Collect resin/skin pixels from central face region (55th..90th luma slice skips hair & dark irises)
        val skinCandidates = ArrayList<Int>(pTotal / 4)
        val roiX0 = (pw * 0.25f).toInt()
        val roiX1 = (pw * 0.75f).toInt()
        val roiY0 = (ph * 0.22f).toInt()
        val roiY1 = (ph * 0.76f).toInt()
        for (py in roiY0 until roiY1) {
            val rowOff = py * pw
            for (px in roiX0 until roiX1) {
                val idx = rowOff + px
                if (!isBg[idx]) skinCandidates.add(proxy[idx])
            }
        }
        if (skinCandidates.size < 24) return null

        skinCandidates.sortBy { rgbLuma(it) }
        val sliceLo = (skinCandidates.size * 0.55f).toInt()
        val sliceHi = (skinCandidates.size * 0.90f).toInt().coerceAtLeast(sliceLo + 1)
        val skinSlice = skinCandidates.subList(sliceLo, sliceHi)

        val rs = skinSlice.map { (it ushr 16) and 0xFF }.sorted()
        val gs = skinSlice.map { (it ushr 8) and 0xFF }.sorted()
        val bs = skinSlice.map { it and 0xFF }.sorted()
        val skinR = rs[rs.size / 2].toFloat()
        val skinG = gs[gs.size / 2].toFloat()
        val skinB = bs[bs.size / 2].toFloat()
        val skinLuma = 0.299f * skinR + 0.587f * skinG + 0.114f * skinB
        val skinChroma = max(skinR, max(skinG, skinB)) - min(skinR, min(skinG, skinB))
        val skinRb = skinR - skinB

        val spreads = FloatArray(skinSlice.size) { idx ->
            computeSkinColorDistance(skinSlice[idx], skinR, skinG, skinB, skinChroma, skinRb)
        }.sortedArray()
        val skinSpread = spreads[spreads.size / 2]

        // Compute interior eye-socket saliency map inside face facial zone
        val saliency = FloatArray(pTotal)
        val salMask = BooleanArray(pTotal)
        val minSal = max(18f, skinSpread * 2.4f + 14f)
        val sx0 = (pw * 0.08f).toInt()
        val sx1 = (pw * 0.92f).toInt()
        val sy0 = (ph * 0.18f).toInt()
        val sy1 = (ph * 0.74f).toInt()

        for (py in sy0 until sy1) {
            val rowOff = py * pw
            for (px in sx0 until sx1) {
                val idx = rowOff + px
                if (isBg[idx]) continue
                val argb = proxy[idx]
                val sDist = computeSkinColorDistance(argb, skinR, skinG, skinB, skinChroma, skinRb)
                val lumaDrop = max(0f, skinLuma - rgbLuma(argb)) * 0.45f
                val totalSal = sDist + lumaDrop
                saliency[idx] = totalSal
                if (totalSal >= minSal) {
                    salMask[idx] = true
                }
            }
        }

        // Light 3x3 morphological closing to bridge highlight specks inside sockets
        val closed = BooleanArray(pTotal)
        for (py in sy0 + 1 until sy1 - 1) {
            val rowOff = py * pw
            for (px in sx0 + 1 until sx1 - 1) {
                val idx = rowOff + px
                if (salMask[idx]) {
                    closed[idx] = true
                } else {
                    var count = 0
                    if (salMask[idx - 1]) count++
                    if (salMask[idx + 1]) count++
                    if (salMask[idx - pw]) count++
                    if (salMask[idx + pw]) count++
                    if (count >= 3) closed[idx] = true
                }
            }
        }

        val visited = BooleanArray(pTotal)
        val queue = IntArray(pTotal)
        val candidates = ArrayList<CvBlobCandidate>(12)
        val minBlobArea = max(14, (pTotal * 0.0018f).roundToInt())
        val maxBlobArea = (pTotal * 0.068f).roundToInt()

        for (start in 0 until pTotal) {
            if (visited[start] || !closed[start]) continue
            var qHead = 0
            var qTail = 0
            visited[start] = true
            queue[qTail++] = start

            var count = 0
            var sumX = 0f
            var sumY = 0f
            var sumSal = 0f
            var minX = pw
            var maxX = -1
            var minY = ph
            var maxY = -1
            var touchesExteriorBg = false

            while (qHead < qTail) {
                val cur = queue[qHead++]
                val cx = cur % pw
                val cy = cur / pw
                count++
                sumX += cx
                sumY += cy
                sumSal += saliency[cur]
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy

                fun pushIfSalient(nIdx: Int) {
                    if (isBg[nIdx]) {
                        touchesExteriorBg = true
                    } else if (!visited[nIdx] && closed[nIdx]) {
                        visited[nIdx] = true
                        queue[qTail++] = nIdx
                    }
                }
                if (cx > 0) pushIfSalient(cur - 1)
                if (cx + 1 < pw) pushIfSalient(cur + 1)
                if (cy > 0) pushIfSalient(cur - pw)
                if (cy + 1 < ph) pushIfSalient(cur + pw)
            }

            if (touchesExteriorBg || count !in minBlobArea..maxBlobArea) continue
            val bwNorm = (maxX - minX + 1f) / pw
            val bhNorm = (maxY - minY + 1f) / ph
            val cxNorm = sumX / (count * pw)
            val cyNorm = sumY / (count * ph)
            val aspect = bwNorm / bhNorm.coerceAtLeast(0.01f)
            if (bwNorm !in 0.045f..0.34f || bhNorm !in 0.025f..0.24f) continue
            if (aspect !in 0.75f..3.8f || cyNorm !in 0.20f..0.72f) continue

            candidates.add(
                CvBlobCandidate(
                    count = count,
                    cx = cxNorm,
                    cy = cyNorm,
                    bw = bwNorm,
                    bh = bhNorm,
                    meanSaliency = sumSal / count
                )
            )
        }

        if (candidates.size < 2) return null

        var bestScore = Float.NEGATIVE_INFINITY
        var bestLeft: CvBlobCandidate? = null
        var bestRight: CvBlobCandidate? = null

        for (i in candidates.indices) {
            for (j in i + 1 until candidates.size) {
                val a = candidates[i]
                val b = candidates[j]
                val left = if (a.cx <= b.cx) a else b
                val right = if (a.cx <= b.cx) b else a

                val dx = right.cx - left.cx
                val dy = abs(right.cy - left.cy)
                if (dx !in 0.16f..0.68f || dy > 0.11f) continue

                val areaRatio = min(left.count, right.count).toFloat() / max(left.count, right.count).toFloat()
                val bwRatio = min(left.bw, right.bw) / max(left.bw, right.bw)
                val bhRatio = min(left.bh, right.bh) / max(left.bh, right.bh)
                if (areaRatio < 0.28f || bwRatio < 0.40f || bhRatio < 0.40f) continue

                val midX = (left.cx + right.cx) * 0.5f
                val avgCy = (left.cy + right.cy) * 0.5f
                val score = areaRatio * 2.2f +
                    (1f - dy / 0.12f) * 2.0f +
                    min(left.meanSaliency, right.meanSaliency) / 80f -
                    abs(midX - 0.5f) * 2.0f -
                    abs(avgCy - 0.48f) * 1.4f

                if (score > bestScore) {
                    bestScore = score
                    bestLeft = left
                    bestRight = right
                }
            }
        }

        val winLeft = bestLeft ?: return null
        val winRight = bestRight ?: return null
        val leftContour = buildAlmondContourFromBlob(winLeft)
        val rightContour = buildAlmondContourFromBlob(winRight)
        val leftBox = contourToAnchorBox(leftContour) ?: return null
        val rightBox = contourToAnchorBox(rightContour) ?: return null
        return CvEyePairResult(
            leftContour = leftContour,
            rightContour = rightContour,
            leftSocket = leftBox,
            rightSocket = rightBox
        )
    }

    private fun detectProxyExteriorBackground(
        proxy: IntArray,
        pw: Int,
        ph: Int
    ): BooleanArray {
        val total = pw * ph
        val isBg = BooleanArray(total)
        val borderPixels = ArrayList<Int>(pw * 2 + ph * 2)
        for (x in 0 until pw) {
            borderPixels.add(proxy[x])
            borderPixels.add(proxy[(ph - 1) * pw + x])
        }
        for (y in 1 until ph - 1) {
            borderPixels.add(proxy[y * pw])
            borderPixels.add(proxy[y * pw + (pw - 1)])
        }
        val rMed = borderPixels.map { (it ushr 16) and 0xFF }.sorted()[borderPixels.size / 2].toFloat()
        val gMed = borderPixels.map { (it ushr 8) and 0xFF }.sorted()[borderPixels.size / 2].toFloat()
        val bMed = borderPixels.map { it and 0xFF }.sorted()[borderPixels.size / 2].toFloat()
        val medChroma = max(rMed, max(gMed, bMed)) - min(rMed, min(gMed, bMed))
        val medRb = rMed - bMed
        val medLuma = 0.299f * rMed + 0.587f * gMed + 0.114f * bMed

        val borderDists = borderPixels.map {
            computeSkinColorDistance(it, rMed, gMed, bMed, medChroma, medRb)
        }.sorted()
        val uniformBorderFraction = borderDists.count { it <= 24f }.toFloat() / borderPixels.size.coerceAtLeast(1)
        if (uniformBorderFraction < 0.35f && medLuma < 228f) {
            return isBg
        }

        val tol = 24f
        val queue = IntArray(total)
        var qHead = 0
        var qTail = 0
        fun seed(idx: Int) {
            if (!isBg[idx] && computeSkinColorDistance(proxy[idx], rMed, gMed, bMed, medChroma, medRb) <= tol) {
                isBg[idx] = true
                queue[qTail++] = idx
            }
        }
        for (x in 0 until pw) {
            seed(x)
            seed((ph - 1) * pw + x)
        }
        for (y in 1 until ph - 1) {
            seed(y * pw)
            seed(y * pw + (pw - 1))
        }
        while (qHead < qTail) {
            val cur = queue[qHead++]
            if (qTail > total * 0.72f) {
                return BooleanArray(total)
            }
            val cx = cur % pw
            val cy = cur / pw
            if (cx > 0) seed(cur - 1)
            if (cx + 1 < pw) seed(cur + 1)
            if (cy > 0) seed(cur - pw)
            if (cy + 1 < ph) seed(cur + pw)
        }
        return isBg
    }

    private fun buildAlmondContourFromBlob(blob: CvBlobCandidate): List<NormalizedPoint> {
        val hw = blob.bw * 0.5f
        val hh = blob.bh * 0.5f
        val pts = ArrayList<NormalizedPoint>(16)
        val steps = 16
        for (i in 0 until steps) {
            val theta = (2.0 * PI * i / steps)
            val cosT = cos(theta).toFloat()
            val sinT = sin(theta).toFloat()
            // Subtle almond pinch near horizontal eye corners
            val cornerFactor = 1f - 0.12f * abs(cosT) * abs(cosT)
            val x = (blob.cx + cosT * hw).coerceIn(0.01f, 0.99f)
            val y = (blob.cy + sinT * hh * cornerFactor).coerceIn(0.01f, 0.99f)
            pts.add(NormalizedPoint(x, y))
        }
        return pts
    }

    // ------------------------------------------------------------------------
    // v2.0.3: Front-Head Auto-Crop + Pixel-Exact Socket Segmentation + SDF
    // ------------------------------------------------------------------------

    data class NormalizedRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
        val width: Float get() = (right - left).coerceAtLeast(0f)
        val height: Float get() = (bottom - top).coerceAtLeast(0f)
    }

    private data class PixelBox(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width: Int get() = kotlin.math.max(0, right - left)
        val height: Int get() = kotlin.math.max(0, bottom - top)
        val area: Int get() = width * height
    }

    data class AutoCroppedHeadResult(
        val pixels: IntArray,
        val width: Int,
        val height: Int,
        val sourceCropX: Int,
        val sourceCropY: Int,
        val sourceCropWidth: Int,
        val sourceCropHeight: Int,
        val wasCropped: Boolean,
        val selectedPanelReason: String
    )

    data class AutoCroppedHeadBitmapResult(
        val bitmap: Bitmap,
        val wasCropped: Boolean,
        val selectedPanelReason: String
    )

    data class ExactSocketExtractionResult(
        val baseAlphaMask: IntArray,
        val maskWidth: Int,
        val maskHeight: Int,
        val leftContour: List<NormalizedPoint>,
        val rightContour: List<NormalizedPoint>,
        val leftSocket: EyeSocketAnchorBox,
        val rightSocket: EyeSocketAnchorBox,
        val socketCount: Int
    )

    data class ExactSocketExtractionBitmapResult(
        val baseMaskBitmap: Bitmap,
        val leftContour: List<NormalizedPoint>,
        val rightContour: List<NormalizedPoint>,
        val leftSocket: EyeSocketAnchorBox,
        val rightSocket: EyeSocketAnchorBox,
        val socketCount: Int
    )

    /**
     * Strips outer uniform UI margins, splits 2/3/4-view collages across crisp dividers,
     * scores and selects the main front-facing doll head panel, removes uniform studio
     * backdrop margins, and crops tightly (~3.5% margin) so the front head fills the frame.
     */
    fun autoCropFrontDollHeadBitmap(
        source: Bitmap,
        mlKitFrontFaceHint: NormalizedRect? = null
    ): AutoCroppedHeadBitmapResult {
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
        return AutoCroppedHeadBitmapResult(
            bitmap = outBmp,
            wasCropped = res.wasCropped,
            selectedPanelReason = res.selectedPanelReason
        )
    }

    fun autoCropFrontDollHeadPixels(
        pixels: IntArray,
        w: Int,
        h: Int,
        mlKitFrontFaceHint: NormalizedRect? = null
    ): AutoCroppedHeadResult {
        if (w < 16 || h < 16 || pixels.size < w * h) {
            return AutoCroppedHeadResult(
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
        val rawPanels = ArrayList<PixelBox>()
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
            val subW = kotlin.math.min(260, fg.width)
            val subH = kotlin.math.max(24, (fg.height * (subW.toFloat() / fg.width)).toInt())
            val subPixels = downsampleBoxPixels(pixels, w, h, fg, subW, subH)
            val sym = computeHorizontalSymmetryScore(subPixels, subW, subH)
            score += sym * 220f

            val cvEyes = detectBjdEyePairCvPixels(subPixels, subW, subH)
                ?: autoDetectDollEyeSocketsCvPixels(subPixels, subW, subH)
            if (cvEyes != null) {
                score += 280f
                val eyeMidX = (cvEyes.leftSocket.centerX + cvEyes.rightSocket.centerX) * 0.5f
                val centerPenalty = abs(eyeMidX - 0.5f) * 320f
                val yAlign = 1f - abs(cvEyes.leftSocket.centerY - cvEyes.rightSocket.centerY) * 8f
                val wRatio = kotlin.math.min(cvEyes.leftSocket.halfWidth, cvEyes.rightSocket.halfWidth) /
                    kotlin.math.max(0.01f, kotlin.math.max(cvEyes.leftSocket.halfWidth, cvEyes.rightSocket.halfWidth))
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
            return AutoCroppedHeadResult(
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
        return AutoCroppedHeadResult(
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
        val maxC = kotlin.math.max(r, kotlin.math.max(g, b))
        val minC = kotlin.math.min(r, kotlin.math.min(g, b))
        val chroma = maxC - minC
        val luma = rgbLuma(argb)
        return chroma <= 26 && (luma >= 208f || luma <= 20f)
    }

    private fun stripOuterFrameAndChrome(pixels: IntArray, w: Int, h: Int): PixelBox {
        var left = 0
        var right = w
        var top = 0
        var bottom = h

        fun isRowDividerOrFrame(y: Int, xStart: Int, xEnd: Int, minFrac: Float): Boolean {
            val span = xEnd - xStart
            if (span <= 0) return false
            val step = kotlin.math.max(1, span / 160)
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
            val step = kotlin.math.max(1, span / 160)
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
        if (top > 0) top = kotlin.math.min(bottom - 32, top + 2)
        if (bottom < h) bottom = kotlin.math.max(top + 32, bottom - 2)
        if (left > 0) left = kotlin.math.min(right - 32, left + 2)
        if (right < w) right = kotlin.math.max(left + 32, right - 2)

        // Also detect thin screenshot toolbar divider lines inside the outer 4.5% (e.g. ZBrush bottom bar)
        val chromeBandY = kotlin.math.max(4, ((bottom - top) * 0.045f).toInt())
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
        val chromeBandX = kotlin.math.max(4, ((right - left) * 0.045f).toInt())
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
            PixelBox(left, top, right, bottom)
        } else {
            PixelBox(0, 0, w, h)
        }
    }

    private fun partitionCollagePanels(
        pixels: IntArray,
        w: Int,
        h: Int,
        box: PixelBox,
        depth: Int,
        outPanels: MutableList<PixelBox>
    ) {
        if (depth >= 2 || box.width < 64 || box.height < 64) {
            outPanels.add(box)
            return
        }

        // Look for strong thin horizontal divider line (1..maxThickness) inside middle [18%..82%]
        val minSpanFrac = 0.88f
        val maxThickY = kotlin.math.max(14, (box.height * 0.035f).toInt())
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
            val topPanel = PixelBox(box.left, box.top, box.right, bestHSplitStart)
            val botPanel = PixelBox(box.left, bestHSplitEnd, box.right, box.bottom)
            partitionCollagePanels(pixels, w, h, topPanel, depth + 1, outPanels)
            partitionCollagePanels(pixels, w, h, botPanel, depth + 1, outPanels)
            return
        }

        // Look for strong thin vertical divider line inside middle [18%..82%]
        val maxThickX = kotlin.math.max(14, (box.width * 0.035f).toInt())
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
            val leftPanel = PixelBox(box.left, box.top, bestVSplitStart, box.bottom)
            val rightPanel = PixelBox(bestVSplitEnd, box.top, box.right, box.bottom)
            partitionCollagePanels(pixels, w, h, leftPanel, depth + 1, outPanels)
            partitionCollagePanels(pixels, w, h, rightPanel, depth + 1, outPanels)
            return
        }

        outPanels.add(box)
    }

    private fun rowDividerFraction(pixels: IntArray, w: Int, y: Int, x0: Int, x1: Int): Float {
        val step = kotlin.math.max(1, (x1 - x0) / 140)
        var total = 0
        var whiteCount = 0
        var blackCount = 0
        var x = x0
        while (x < x1) {
            val c = pixels[y * w + x]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val chroma = kotlin.math.max(r, kotlin.math.max(g, b)) - kotlin.math.min(r, kotlin.math.min(g, b))
            val luma = rgbLuma(c)
            if (chroma <= 14) {
                if (luma >= 236f) whiteCount++
                else if (luma <= 16f) blackCount++
            }
            total++
            x += step
        }
        return if (total == 0) 0f else kotlin.math.max(whiteCount, blackCount).toFloat() / total.toFloat()
    }

    private fun colDividerFraction(pixels: IntArray, w: Int, x: Int, y0: Int, y1: Int): Float {
        val step = kotlin.math.max(1, (y1 - y0) / 140)
        var total = 0
        var whiteCount = 0
        var blackCount = 0
        var y = y0
        while (y < y1) {
            val c = pixels[y * w + x]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val chroma = kotlin.math.max(r, kotlin.math.max(g, b)) - kotlin.math.min(r, kotlin.math.min(g, b))
            val luma = rgbLuma(c)
            if (chroma <= 14) {
                if (luma >= 236f) whiteCount++
                else if (luma <= 16f) blackCount++
            }
            total++
            y += step
        }
        return if (total == 0) 0f else kotlin.math.max(whiteCount, blackCount).toFloat() / total.toFloat()
    }

    private fun estimatePanelBackdropRgb(pixels: IntArray, w: Int, h: Int, panel: PixelBox): FloatArray? {
        val rs = ArrayList<Int>(128)
        val gs = ArrayList<Int>(128)
        val bs = ArrayList<Int>(128)
        val xStep = kotlin.math.max(1, panel.width / 24)
        val yStep = kotlin.math.max(1, panel.height / 24)
        val marginX = kotlin.math.max(1, (panel.width * 0.02f).toInt())
        val marginY = kotlin.math.max(1, (panel.height * 0.02f).toInt())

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

    private fun hasUniformPanelBackdrop(pixels: IntArray, w: Int, h: Int, panel: PixelBox): Boolean =
        estimatePanelBackdropRgb(pixels, w, h, panel) != null

    /**
     * Flood-fills exterior uniform studio backdrop on a fast coarse grid inside [panel],
     * extracts the largest connected foreground component (ignoring watermarks/specks),
     * and maps its tight bounding box back to full pixel coordinates.
     */
    private fun computeTightPanelHeadBox(pixels: IntArray, w: Int, h: Int, panel: PixelBox): PixelBox {
        val bg = estimatePanelBackdropRgb(pixels, w, h, panel) ?: return panel
        val gw = kotlin.math.min(220, panel.width).coerceAtLeast(16)
        val gh = kotlin.math.max(16, (panel.height * (gw.toFloat() / panel.width)).toInt()).coerceAtMost(260)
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
        return PixelBox(outLeft, outTop, outRight, outBottom)
    }

    private fun expandBoxWithMargin(box: PixelBox, clampBounds: PixelBox, marginFraction: Float): PixelBox {
        val pad = kotlin.math.max(4, (kotlin.math.max(box.width, box.height) * marginFraction).toInt())
        return PixelBox(
            left = kotlin.math.max(clampBounds.left, box.left - pad),
            top = kotlin.math.max(clampBounds.top, box.top - pad),
            right = kotlin.math.min(clampBounds.right, box.right + pad),
            bottom = kotlin.math.min(clampBounds.bottom, box.bottom + pad)
        )
    }

    private fun downsampleBoxPixels(pixels: IntArray, w: Int, h: Int, box: PixelBox, dstW: Int, dstH: Int): IntArray {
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
                val l1 = rgbLuma(pixels[y * w + x])
                val l2 = rgbLuma(pixels[y * w + (w - 1 - x)])
                sumAbsDiff += abs(l1 - l2)
                count++
            }
        }
        if (count == 0) return 0f
        val meanDiff = (sumAbsDiff / count).toFloat()
        return (1f - meanDiff / 75f).coerceIn(0f, 1f)
    }

    private fun computeEyeGuidedHeadZoomBox(
        eyes: CvEyePairResult,
        fgBox: PixelBox,
        panel: PixelBox
    ): PixelBox? {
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
        return PixelBox(outLeft, outTop, outRight, outBottom)
    }

    /**
     * Refines coarse ML Kit / CV eye contours onto exact per-pixel eyelid / orbital boundaries.
     * Supports both blank sculpted hollow clay/resin BJD sockets AND painted/sclera-filled eyes.
     */
    fun extractExactEyeSocketsBitmap(
        headBitmap: Bitmap,
        seedLeftContour: List<NormalizedPoint>,
        seedRightContour: List<NormalizedPoint>,
        targetMaskWidth: Int,
        targetMaskHeight: Int
    ): ExactSocketExtractionBitmapResult {
        val w = targetMaskWidth.coerceIn(64, 1440)
        val h = targetMaskHeight.coerceIn(64, 1440)
        val scaled = if (headBitmap.width == w && headBitmap.height == h) {
            headBitmap
        } else {
            Bitmap.createScaledBitmap(headBitmap, w, h, true)
        }
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== headBitmap && !scaled.isRecycled) {
            scaled.recycle()
        }

        val res = extractExactEyeSocketsPixels(
            headPixels = pixels,
            w = w,
            h = h,
            seedLeftContour = seedLeftContour,
            seedRightContour = seedRightContour
        )

        val maskBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outPixels = IntArray(w * h)
        for (i in outPixels.indices) {
            val a = res.baseAlphaMask[i].coerceIn(0, 255)
            outPixels[i] = (a shl 24) or 0x00FFFFFF
        }
        maskBmp.setPixels(outPixels, 0, w, 0, 0, w, h)
        return ExactSocketExtractionBitmapResult(
            baseMaskBitmap = maskBmp,
            leftContour = res.leftContour,
            rightContour = res.rightContour,
            leftSocket = res.leftSocket,
            rightSocket = res.rightSocket,
            socketCount = res.socketCount
        )
    }

    fun extractExactEyeSocketsPixels(
        headPixels: IntArray,
        w: Int,
        h: Int,
        seedLeftContour: List<NormalizedPoint>,
        seedRightContour: List<NormalizedPoint>
    ): ExactSocketExtractionResult {
        val baseAlpha = IntArray(w * h)
        val seedLeftBox = if (seedLeftContour.size >= 3) contourToAnchorBox(seedLeftContour) else null
        val seedRightBox = if (seedRightContour.size >= 3) contourToAnchorBox(seedRightContour) else null

        val midNoseX = if (seedLeftBox != null && seedRightBox != null) {
            (((seedLeftBox.centerX + seedRightBox.centerX) * 0.5f) * w).toInt().coerceIn(2, w - 2)
        } else {
            w / 2
        }

        var refinedLeftContour = seedLeftContour
        var refinedRightContour = seedRightContour

        if (seedLeftBox != null) {
            val leftMask = segmentSingleSocketFromSeed(
                pixels = headPixels,
                w = w,
                h = h,
                seedBox = seedLeftBox,
                xMinClamp = 1,
                xMaxClamp = kotlin.math.max(2, midNoseX - 1)
            )
            if (leftMask != null) {
                for (i in baseAlpha.indices) {
                    if (leftMask[i] > baseAlpha[i]) baseAlpha[i] = leftMask[i]
                }
                extractContourFromBinaryMask(leftMask, w, h, 24)?.let { refinedLeftContour = it }
            }
        }

        if (seedRightBox != null) {
            val rightMask = segmentSingleSocketFromSeed(
                pixels = headPixels,
                w = w,
                h = h,
                seedBox = seedRightBox,
                xMinClamp = kotlin.math.min(w - 2, midNoseX + 1),
                xMaxClamp = w - 1
            )
            if (rightMask != null) {
                for (i in baseAlpha.indices) {
                    if (rightMask[i] > baseAlpha[i]) baseAlpha[i] = rightMask[i]
                }
                extractContourFromBinaryMask(rightMask, w, h, 24)?.let { refinedRightContour = it }
            }
        }

        val detected = detectEyeSocketsFromAlpha(baseAlpha, w, h)
        val fallbackLeft = seedLeftBox ?: detected.left ?: EyeSocketAnchorBox(centerX = 0.34f, centerY = 0.45f, halfWidth = 0.08f, halfHeight = 0.045f)
        val fallbackRight = seedRightBox ?: detected.right ?: EyeSocketAnchorBox(centerX = 0.66f, centerY = 0.45f, halfWidth = 0.08f, halfHeight = 0.045f)
        val dLeft = detected.left
        val dRight = detected.right
        val finalLeft = if (dLeft != null && (detected.count >= 2 || (seedLeftBox != null && dLeft.centerX < midNoseX / w.toFloat()))) {
            dLeft
        } else {
            fallbackLeft
        }
        val finalRight = if (dRight != null && (detected.count >= 2 || (seedRightBox != null && dRight.centerX >= midNoseX / w.toFloat()))) {
            dRight
        } else {
            fallbackRight
        }

        return ExactSocketExtractionResult(
            baseAlphaMask = baseAlpha,
            maskWidth = w,
            maskHeight = h,
            leftContour = refinedLeftContour,
            rightContour = refinedRightContour,
            leftSocket = finalLeft,
            rightSocket = finalRight,
            socketCount = detected.count
        )
    }

    private fun segmentSingleSocketFromSeed(
        pixels: IntArray,
        w: Int,
        h: Int,
        seedBox: EyeSocketAnchorBox,
        xMinClamp: Int,
        xMaxClamp: Int
    ): IntArray? {
        val cx = (seedBox.centerX * w).toInt().coerceIn(xMinClamp, xMaxClamp - 1)
        val cy = (seedBox.centerY * h).toInt().coerceIn(1, h - 2)
        val hw = kotlin.math.max(6f, seedBox.halfWidth * w)
        val hh = kotlin.math.max(4f, seedBox.halfHeight * h)
        // Human-trained eye contours (ML Kit) & thin horizontal brush strokes can under-estimate BJD
        // socket height by 2x; ensure vertical ROI, skin annulus, and clay flood keep full BJD aperture room.
        val safeHh = kotlin.math.max(hh, hw * 0.72f)

        val roiLeft = (cx - hw * 1.85f).toInt().coerceIn(xMinClamp, xMaxClamp - 2)
        val roiRight = (cx + hw * 1.85f).toInt().coerceIn(roiLeft + 2, xMaxClamp)
        val roiTop = (cy - safeHh * 2.2f).toInt().coerceIn(1, h - 2)
        val roiBottom = (cy + safeHh * 2.2f).toInt().coerceIn(roiTop + 2, h - 1)
        val roiW = roiRight - roiLeft
        val roiH = roiBottom - roiTop
        if (roiW < 8 || roiH < 8) return null

        // 1. Sample surrounding clay/skin annulus (normalized radius 1.25..1.85) + 4-quadrant local light field
        val skinLumas = ArrayList<Float>(128)
        val skinSamples = ArrayList<Int>(128)
        val upperLumas = ArrayList<Float>(48)
        val lowerLumas = ArrayList<Float>(48)
        val leftLumas = ArrayList<Float>(48)
        val rightLumas = ArrayList<Float>(48)
        for (y in roiTop until roiBottom) {
            val dy = (y - cy) / safeHh
            for (x in roiLeft until roiRight) {
                val dx = (x - cx) / hw
                val rSq = dx * dx + dy * dy
                if (rSq in 1.55f..3.35f) {
                    val c = pixels[y * w + x]
                    val l = rgbLuma(c)
                    skinLumas.add(l)
                    skinSamples.add(c)
                    if (dy < -0.35f) upperLumas.add(l)
                    else if (dy > 0.35f) lowerLumas.add(l)
                    if (dx < -0.35f) leftLumas.add(l)
                    else if (dx > 0.35f) rightLumas.add(l)
                }
            }
        }
        if (skinLumas.size < 16) return null
        val sortedIdx = skinLumas.indices.sortedBy { skinLumas[it] }
        val lo = (sortedIdx.size * 0.55f).toInt().coerceIn(0, sortedIdx.size - 1)
        val hi = (sortedIdx.size * 0.90f).toInt().coerceIn(lo + 1, sortedIdx.size)
        var sR = 0f
        var sG = 0f
        var sB = 0f
        var sLuma = 0f
        var sCount = 0
        for (k in lo until hi) {
            val c = skinSamples[sortedIdx[k]]
            sR += (c ushr 16) and 0xFF
            sG += (c ushr 8) and 0xFF
            sB += c and 0xFF
            sLuma += skinLumas[sortedIdx[k]]
            sCount++
        }
        if (sCount == 0) return null
        sR /= sCount
        sG /= sCount
        sB /= sCount
        sLuma /= sCount
        val skinChroma = kotlin.math.max(sR, kotlin.math.max(sG, sB)) - kotlin.math.min(sR, kotlin.math.min(sG, sB))
        val skinRb = sR - sB

        fun percentileMean(list: List<Float>, fallback: Float): Float {
            if (list.size < 8) return fallback
            val s = list.sorted()
            val qLo = (s.size * 0.50f).toInt().coerceIn(0, s.size - 1)
            val qHi = (s.size * 0.88f).toInt().coerceIn(qLo + 1, s.size)
            var sum = 0f
            for (k in qLo until qHi) sum += s[k]
            return sum / (qHi - qLo)
        }
        val sUpperLuma = percentileMean(upperLumas, sLuma)
        val sLowerLuma = percentileMean(lowerLumas, sLuma)
        val sLeftLuma = percentileMean(leftLumas, sLuma)
        val sRightLuma = percentileMean(rightLumas, sLuma)

        fun localSkinLumaAt(gx: Float, gy: Float): Float {
            val tx = ((gx - cx) / hw).coerceIn(-1f, 1f)
            val ty = ((gy - cy) / safeHh).coerceIn(-1f, 1f)
            val skinX = if (tx < 0f) sLuma + (-tx) * (sLeftLuma - sLuma) else sLuma + tx * (sRightLuma - sLuma)
            val skinY = if (ty < 0f) sLuma + (-ty) * (sUpperLuma - sLuma) else sLuma + ty * (sLowerLuma - sLuma)
            val ax = abs(tx)
            val ay = abs(ty)
            val denom = ax + ay
            if (denom < 1e-4f) return sLuma
            val wx = ax / denom
            return wx * skinX + (1f - wx) * skinY
        }

        // 2. Inspect eye interior core vs Type A (hollow blank clay/resin) or Type B (painted/sclera)
        var coreCount = 0
        var scleraBrightCount = 0
        var colorfulCount = 0
        val coreLumas = ArrayList<Float>(64)

        var bestSeedX = cx
        var bestSeedY = cy
        var bestSeedScore = Float.NEGATIVE_INFINITY

        val searchRx = kotlin.math.max(2, (hw * 0.50f).toInt())
        val searchRy = kotlin.math.max(2, (hh * 0.50f).toInt())
        for (y in (cy - searchRy).coerceAtLeast(roiTop + 1)..(cy + searchRy).coerceAtMost(roiBottom - 2)) {
            for (x in (cx - searchRx).coerceAtLeast(roiLeft + 1)..(cx + searchRx).coerceAtMost(roiRight - 2)) {
                val c = pixels[y * w + x]
                val luma = rgbLuma(c)
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val chroma = kotlin.math.max(r, kotlin.math.max(g, b)) - kotlin.math.min(r, kotlin.math.min(g, b))
                coreCount++
                coreLumas.add(luma)
                if (luma >= sLuma + 10f && chroma <= 26) scleraBrightCount++
                if (chroma >= 28 && computeSkinColorDistance(c, sR, sG, sB, skinChroma, skinRb) >= 22f) colorfulCount++

                val grad = localSobelMag(pixels, w, h, x, y)
                val sDist = computeSkinColorDistance(c, sR, sG, sB, skinChroma, skinRb)
                val drop = (sLuma - luma).coerceAtLeast(0f)
                val distCenter = kotlin.math.sqrt(((x - cx) / hw) * ((x - cx) / hw) + ((y - cy) / hh) * ((y - cy) / hh))
                val score = sDist + drop - 1.4f * grad - 12f * distCenter
                if (score > bestSeedScore) {
                    bestSeedScore = score
                    bestSeedX = x
                    bestSeedY = y
                }
            }
        }
        // Fallback: if compressed/offset seed missed the dark cavity vertically, scan safe BJD vertical window
        if (coreLumas.none { it <= sLuma - 14f } && scleraBrightCount == 0 && colorfulCount == 0 && safeHh > hh) {
            val safeSearchRy = kotlin.math.max(searchRy, (safeHh * 0.55f).toInt())
            for (y in (cy - safeSearchRy).coerceAtLeast(roiTop + 1)..(cy + safeSearchRy).coerceAtMost(roiBottom - 2)) {
                for (x in (cx - searchRx).coerceAtLeast(roiLeft + 1)..(cx + searchRx).coerceAtMost(roiRight - 2)) {
                    val c = pixels[y * w + x]
                    val luma = rgbLuma(c)
                    val r = (c ushr 16) and 0xFF
                    val g = (c ushr 8) and 0xFF
                    val b = c and 0xFF
                    val chroma = kotlin.math.max(r, kotlin.math.max(g, b)) - kotlin.math.min(r, kotlin.math.min(g, b))
                    coreCount++
                    coreLumas.add(luma)
                    if (luma >= sLuma + 10f && chroma <= 26) scleraBrightCount++
                    if (chroma >= 28 && computeSkinColorDistance(c, sR, sG, sB, skinChroma, skinRb) >= 22f) colorfulCount++

                    val grad = localSobelMag(pixels, w, h, x, y)
                    val sDist = computeSkinColorDistance(c, sR, sG, sB, skinChroma, skinRb)
                    val drop = (sLuma - luma).coerceAtLeast(0f)
                    val distCenter = kotlin.math.sqrt(((x - cx) / hw) * ((x - cx) / hw) + ((y - cy) / safeHh) * ((y - cy) / safeHh))
                    val score = sDist + drop - 1.4f * grad - 12f * distCenter
                    if (score > bestSeedScore) {
                        bestSeedScore = score
                        bestSeedX = x
                        bestSeedY = y
                    }
                }
            }
        }
        if (coreCount == 0 || coreLumas.isEmpty()) return null

        // Robust interior reference luma from 3x3 patch around locked seed
        val seedPatchLumas = ArrayList<Float>(9)
        for (dy in -1..1) {
            for (dx in -1..1) {
                seedPatchLumas.add(rgbLuma(pixels[(bestSeedY + dy).coerceIn(0, h - 1) * w + (bestSeedX + dx).coerceIn(0, w - 1)]))
            }
        }
        seedPatchLumas.sort()
        val seedLuma = seedPatchLumas[seedPatchLumas.size / 2]

        val isPaintedOrScleraEye = (scleraBrightCount > coreCount * 0.14f) || (colorfulCount > coreCount * 0.14f)
        val nonSkinDarkCore = coreLumas.filter { it <= sLuma - 14f }.sorted()
        val cavityFloorLuma = when {
            nonSkinDarkCore.isNotEmpty() -> nonSkinDarkCore[(nonSkinDarkCore.size * 0.65f).toInt().coerceIn(0, nonSkinDarkCore.size - 1)]
            else -> seedLuma
        }

        // If seed fell on a narrow dark upper-lid crease, prefer an interior low-gradient pixel near cavityFloorLuma
        if (!isPaintedOrScleraEye && nonSkinDarkCore.isNotEmpty() && seedLuma < cavityFloorLuma - 22f) {
            var altBestScore = Float.NEGATIVE_INFINITY
            for (y in (cy - searchRy).coerceAtLeast(roiTop + 1)..(cy + searchRy).coerceAtMost(roiBottom - 2)) {
                for (x in (cx - searchRx).coerceAtLeast(roiLeft + 1)..(cx + searchRx).coerceAtMost(roiRight - 2)) {
                    val luma = rgbLuma(pixels[y * w + x])
                    if (luma <= cavityFloorLuma + 8f && luma >= cavityFloorLuma - 14f) {
                        val grad = localSobelMag(pixels, w, h, x, y)
                        val distCenter = kotlin.math.sqrt(((x - cx) / hw) * ((x - cx) / hw) + ((y - cy) / hh) * ((y - cy) / hh))
                        val score = -grad * 2f - distCenter * 15f - abs(luma - cavityFloorLuma) * 0.5f
                        if (score > altBestScore) {
                            altBestScore = score
                            bestSeedX = x
                            bestSeedY = y
                        }
                    }
                }
            }
        }

        val roiN = roiW * roiH
        val queue = IntArray(roiN)
        val effectiveInteriorLuma = if (nonSkinDarkCore.isNotEmpty()) cavityFloorLuma else seedLuma
        val lumaDrop = (sLuma - effectiveInteriorLuma).coerceAtLeast(16f)
        val claySocketCap = kotlin.math.min(
            sLuma - lumaDrop * 0.36f,
            effectiveInteriorLuma + kotlin.math.max(16f, lumaDrop * 0.30f)
        )
        val clayCavityFloorMin = effectiveInteriorLuma - 30f
        val gradStride = (hw / 42f).roundToInt().coerceIn(1, 3)

        val geomAlpha: FloatArray

        if (isPaintedOrScleraEye) {
            // Type B (Painted / Makeup / Eyed doll photo): K-Means F/B clustering + iterative bilateral MRF
            geomAlpha = segmentPaintedEyeWithIterativeMrf(
                pixels = pixels,
                w = w,
                h = h,
                roiLeft = roiLeft,
                roiTop = roiTop,
                roiW = roiW,
                roiH = roiH,
                cx = cx.toFloat(),
                cy = cy.toFloat(),
                hw = hw,
                hh = hh,
                bestSeedX = bestSeedX,
                bestSeedY = bestSeedY
            )
        } else {
            // Type A (Blank Clay / Sculpted Socket): Multi-scale gradient-gated Stage 1 + 144-ray active rim + 4x4 SSAA
            val inMask = BooleanArray(roiN)
            var qHead = 0
            var qTail = 0
            fun toRoiIdx(x: Int, y: Int): Int = (y - roiTop) * roiW + (x - roiLeft)

            val seedCurLuma = rgbLuma(pixels[bestSeedY * w + bestSeedX])
            val seedCurGrad = multiScaleSobelMag(pixels, w, h, bestSeedX, bestSeedY, gradStride)
            if (seedCurLuma < clayCavityFloorMin || seedCurLuma > claySocketCap || seedCurGrad > 22f) {
                var bandBestScore = Float.NEGATIVE_INFINITY
                for (y in (cy - searchRy).coerceAtLeast(roiTop + 1)..(cy + searchRy).coerceAtMost(roiBottom - 2)) {
                    for (x in (cx - searchRx).coerceAtLeast(roiLeft + 1)..(cx + searchRx).coerceAtMost(roiRight - 2)) {
                        val luma = rgbLuma(pixels[y * w + x])
                        val grad = multiScaleSobelMag(pixels, w, h, x, y, gradStride)
                        if (luma in clayCavityFloorMin..claySocketCap && grad <= 22f) {
                            val distCenter = kotlin.math.sqrt(((x - cx) / hw) * ((x - cx) / hw) + ((y - cy) / hh) * ((y - cy) / hh))
                            val score = -grad * 2f - distCenter * 15f - abs(luma - effectiveInteriorLuma) * 0.5f
                            if (score > bandBestScore) {
                                bandBestScore = score
                                bestSeedX = x
                                bestSeedY = y
                            }
                        }
                    }
                }
            }

            fun isClayCorePixel(x: Int, y: Int, enforceSmoothGrad: Boolean): Boolean {
                val nx = (x - bestSeedX) / hw
                val ny = (y - bestSeedY) / safeHh
                if ((nx * nx) / (1.40f * 1.40f) + (ny * ny) / (1.42f * 1.42f) > 1.0f) return false
                val luma = rgbLuma(pixels[y * w + x])
                val locSkin = localSkinLumaAt(x.toFloat(), y.toFloat())
                val locDrop = (locSkin - effectiveInteriorLuma).coerceAtLeast(12f)
                val locCap = kotlin.math.min(
                    locSkin - locDrop * 0.36f,
                    effectiveInteriorLuma + kotlin.math.max(16f, locDrop * 0.30f)
                )
                if (luma < clayCavityFloorMin || luma > locCap) return false
                if (enforceSmoothGrad && multiScaleSobelMag(pixels, w, h, x, y, gradStride) > 22f) return false
                return true
            }

            val sIdx = toRoiIdx(bestSeedX, bestSeedY)
            inMask[sIdx] = true
            queue[qTail++] = sIdx
            while (qHead < qTail) {
                val cur = queue[qHead++]
                val lx = cur % roiW
                val ly = cur / roiW
                val gx = roiLeft + lx
                val gy = roiTop + ly
                if (lx > 0 && !inMask[cur - 1] && isClayCorePixel(gx - 1, gy, true)) { inMask[cur - 1] = true; queue[qTail++] = cur - 1 }
                if (lx + 1 < roiW && !inMask[cur + 1] && isClayCorePixel(gx + 1, gy, true)) { inMask[cur + 1] = true; queue[qTail++] = cur + 1 }
                if (ly > 0 && !inMask[cur - roiW] && isClayCorePixel(gx, gy - 1, true)) { inMask[cur - roiW] = true; queue[qTail++] = cur - roiW }
                if (ly + 1 < roiH && !inMask[cur + roiW] && isClayCorePixel(gx, gy + 1, true)) { inMask[cur + roiW] = true; queue[qTail++] = cur + roiW }
            }

            val minCoreArea = kotlin.math.max(12, (hw * hh * 0.22f).toInt())
            val maxArea = (hw * safeHh * 5.8f).toInt()
            if (qTail < minCoreArea) {
                inMask.fill(false)
                inMask[sIdx] = true
                qHead = 0
                qTail = 1
                queue[0] = sIdx
                while (qHead < qTail) {
                    val cur = queue[qHead++]
                    val lx = cur % roiW
                    val ly = cur / roiW
                    val gx = roiLeft + lx
                    val gy = roiTop + ly
                    if (lx > 0 && !inMask[cur - 1] && isClayCorePixel(gx - 1, gy, false)) { inMask[cur - 1] = true; queue[qTail++] = cur - 1 }
                    if (lx + 1 < roiW && !inMask[cur + 1] && isClayCorePixel(gx + 1, gy, false)) { inMask[cur + 1] = true; queue[qTail++] = cur + 1 }
                    if (ly > 0 && !inMask[cur - roiW] && isClayCorePixel(gx, gy - 1, false)) { inMask[cur - roiW] = true; queue[qTail++] = cur - roiW }
                    if (ly + 1 < roiH && !inMask[cur + roiW] && isClayCorePixel(gx, gy + 1, false)) { inMask[cur + roiW] = true; queue[qTail++] = cur + roiW }
                }
            }
            if (qTail < kotlin.math.max(10, (hw * hh * 0.16f).toInt()) || qTail > maxArea) return null

            // Fill any tiny enclosed highlight holes inside Stage 1 cavity core
            val extBg = BooleanArray(roiN)
            var eh = 0
            var et = 0
            fun seedExt(idx: Int) { if (!inMask[idx] && !extBg[idx]) { extBg[idx] = true; queue[et++] = idx } }
            for (lx in 0 until roiW) { seedExt(lx); seedExt((roiH - 1) * roiW + lx) }
            for (ly in 1 until roiH - 1) { seedExt(ly * roiW); seedExt(ly * roiW + roiW - 1) }
            while (eh < et) {
                val cur = queue[eh++]
                val lx = cur % roiW
                val ly = cur / roiW
                if (lx > 0) seedExt(cur - 1)
                if (lx + 1 < roiW) seedExt(cur + 1)
                if (ly > 0) seedExt(cur - roiW)
                if (ly + 1 < roiH) seedExt(cur + roiW)
            }
            for (i in 0 until roiN) if (!extBg[i]) inMask[i] = true

            geomAlpha = snapAndSupersampleClaySocketContour(
                pixels = pixels,
                w = w,
                h = h,
                roiLeft = roiLeft,
                roiTop = roiTop,
                roiW = roiW,
                roiH = roiH,
                stage1Core = inMask,
                hw = hw,
                hh = safeHh,
                claySocketCap = claySocketCap,
                localSkinLuma = ::localSkinLumaAt
            )
        }

        // Stage 3: Image-Guided Trimap F/B Alpha Matting + O(N) Guided Image Filter along exact rim
        val mattedRoiAlpha = refineMaskWithTrimapGuidedMatting(
            pixels = pixels,
            w = w,
            h = h,
            roiLeft = roiLeft,
            roiTop = roiTop,
            roiW = roiW,
            roiH = roiH,
            geomAlpha = geomAlpha
        )

        val coreCountCheck = mattedRoiAlpha.count { it >= 128 }
        val minArea = kotlin.math.max(12, (hw * hh * 0.22f).toInt())
        val maxArea = (hw * safeHh * 5.8f).toInt()
        if (coreCountCheck < minArea || coreCountCheck > maxArea) return null

        val fullAlpha = IntArray(w * h)
        for (ly in 0 until roiH) {
            for (lx in 0 until roiW) {
                val a = mattedRoiAlpha[ly * roiW + lx]
                if (a > 0) {
                    fullAlpha[(roiTop + ly) * w + (roiLeft + lx)] = a
                }
            }
        }
        return fullAlpha
    }

    private fun multiScaleSobelMag(pixels: IntArray, w: Int, h: Int, x: Int, y: Int, stride: Int): Float {
        val g1 = localSobelMag(pixels, w, h, x, y)
        if (stride <= 1) return g1
        val sx0 = (x - stride).coerceIn(0, w - 1)
        val sx1 = (x + stride).coerceIn(0, w - 1)
        val sy0 = (y - stride).coerceIn(0, h - 1)
        val sy1 = (y + stride).coerceIn(0, h - 1)
        val tl = rgbLuma(pixels[sy0 * w + sx0])
        val tc = rgbLuma(pixels[sy0 * w + x])
        val tr = rgbLuma(pixels[sy0 * w + sx1])
        val ml = rgbLuma(pixels[y * w + sx0])
        val mr = rgbLuma(pixels[y * w + sx1])
        val bl = rgbLuma(pixels[sy1 * w + sx0])
        val bc = rgbLuma(pixels[sy1 * w + x])
        val br = rgbLuma(pixels[sy1 * w + sx1])
        val gx = -tl + tr - 2f * ml + 2f * mr - bl + br
        val gy = -tl - 2f * tc - tr + bl + 2f * bc + br
        return kotlin.math.max(g1, (abs(gx) + abs(gy)) * 0.25f)
    }

    private fun sampleBilinearLuma(pixels: IntArray, w: Int, h: Int, fx: Float, fy: Float): Float {
        val x0 = fx.toInt().coerceIn(0, w - 1)
        val y0 = fy.toInt().coerceIn(0, h - 1)
        val x1 = (x0 + 1).coerceAtMost(w - 1)
        val y1 = (y0 + 1).coerceAtMost(h - 1)
        val tx = (fx - x0).coerceIn(0f, 1f)
        val ty = (fy - y0).coerceIn(0f, 1f)
        val l00 = rgbLuma(pixels[y0 * w + x0])
        val l10 = rgbLuma(pixels[y0 * w + x1])
        val l01 = rgbLuma(pixels[y1 * w + x0])
        val l11 = rgbLuma(pixels[y1 * w + x1])
        val top = l00 + (l10 - l00) * tx
        val bot = l01 + (l11 - l01) * tx
        return top + (bot - top) * ty
    }

    private fun snapAndSupersampleClaySocketContour(
        pixels: IntArray,
        w: Int,
        h: Int,
        roiLeft: Int,
        roiTop: Int,
        roiW: Int,
        roiH: Int,
        stage1Core: BooleanArray,
        hw: Float,
        hh: Float,
        claySocketCap: Float,
        localSkinLuma: (Float, Float) -> Float
    ): FloatArray {
        var sumX = 0.0
        var sumY = 0.0
        var count = 0
        for (ly in 0 until roiH) {
            for (lx in 0 until roiW) {
                if (stage1Core[ly * roiW + lx]) {
                    sumX += lx + 0.5
                    sumY += ly + 0.5
                    count++
                }
            }
        }
        val out = FloatArray(roiW * roiH)
        if (count == 0) return out
        val coreCx = (sumX / count).toFloat()
        val coreCy = (sumY / count).toFloat()

        val numRays = 144
        val rawRadii = FloatArray(numRays)
        val maxRayR = kotlin.math.hypot(roiW.toFloat(), roiH.toFloat())
        val twoPi = (2.0 * PI).toFloat()

        for (k in 0 until numRays) {
            val theta = twoPi * k / numRays.toFloat()
            val dx = cos(theta)
            val dy = sin(theta)

            // 1. Find exact exit radius of wing-free Stage 1 cavity core along ray
            var rCore = 1.5f
            var missStreak = 0
            var r = 0.5f
            while (r <= maxRayR) {
                val lx = (coreCx + dx * r).toInt()
                val ly = (coreCy + dy * r).toInt()
                if (lx !in 0 until roiW || ly !in 0 until roiH) break
                if (stage1Core[ly * roiW + lx]) {
                    rCore = r
                    missStreak = 0
                } else {
                    missStreak++
                    if (missStreak >= 3) break
                }
                r += 0.5f
            }

            // 2. Sample local interior cavity luma & local exterior skin along ray direction
            val cavLuma = (
                sampleBilinearLuma(pixels, w, h, roiLeft + coreCx + dx * kotlin.math.max(0.5f, rCore - 2.5f), roiTop + coreCy + dy * kotlin.math.max(0.5f, rCore - 2.5f)) +
                    sampleBilinearLuma(pixels, w, h, roiLeft + coreCx + dx * kotlin.math.max(0.5f, rCore - 1.5f), roiTop + coreCy + dy * kotlin.math.max(0.5f, rCore - 1.5f)) +
                    sampleBilinearLuma(pixels, w, h, roiLeft + coreCx + dx * kotlin.math.max(0.5f, rCore - 0.5f), roiTop + coreCy + dy * kotlin.math.max(0.5f, rCore - 0.5f))
                ) / 3f

            val gxRim = roiLeft + coreCx + dx * rCore
            val gyRim = roiTop + coreCy + dy * rCore
            val skinEdge = localSkinLuma(gxRim, gyRim)
            val locDrop = (skinEdge - cavLuma).coerceAtLeast(12f)
            val latFade = 1f - ((abs(dx) - 0.58f) / 0.28f).coerceIn(0f, 1f)
            val lowerBlend = ((dy - 0.05f) / 0.30f).coerceIn(0f, 1f) * latFade
            val baseMidLuma = kotlin.math.min(claySocketCap + 3f, cavLuma + locDrop * 0.44f)
            val lowerMidLuma = (cavLuma + locDrop * 0.66f).coerceAtMost(skinEdge - 11f)
            val midLuma = baseMidLuma + (lowerMidLuma - baseMidLuma) * lowerBlend
            val baseStop = kotlin.math.min(claySocketCap + 8f, skinEdge - 10f)
            val lowerStop = (skinEdge - 7f).coerceAtLeast(midLuma + 4f)
            val stopCeiling = (baseStop + (lowerStop - baseStop) * lowerBlend).coerceAtLeast(midLuma + 2f)

            val isLateralCorner = abs(dx) > 0.76f
            val isUpperArch = dy < -0.22f && abs(dx) <= 0.80f
            val maxSearch = if (isLateralCorner) {
                kotlin.math.max(2.5f, hh * 0.14f).coerceAtMost(6.0f)
            } else {
                kotlin.math.max(3.5f, hh * 0.32f).coerceAtMost(12.0f)
            }

            val rStart = kotlin.math.max(0.5f, rCore - 1.5f)
            val rEnd = kotlin.math.min(maxRayR, rCore + maxSearch)
            var snappedR = rCore + 0.5f

            var curR = rStart
            var prevLuma = sampleBilinearLuma(pixels, w, h, roiLeft + coreCx + dx * curR, roiTop + coreCy + dy * curR)
            var prevR = curR
            var minLuma = prevLuma
            var rMin = curR
            var foundCross = false
            var rCross = snappedR
            var bestPosGrad = -1f
            var bestGradR = snappedR

            curR += 0.25f
            while (curR <= rEnd) {
                val fx = roiLeft + coreCx + dx * curR
                val fy = roiTop + coreCy + dy * curR
                if (fx < 1f || fx >= w - 1f || fy < 1f || fy >= h - 1f) break
                val luma = sampleBilinearLuma(pixels, w, h, fx, fy)

                if (luma < minLuma) {
                    minLuma = luma
                    rMin = curR
                }

                if (isUpperArch && minLuma < cavLuma - 12f && curR > rMin && luma > minLuma + 22f) {
                    // Tuck cleanly under the overhanging bright clay upper lid cliff past the dark trough center
                    snappedR = rMin * 0.25f + curR * 0.75f
                    foundCross = true
                    rCross = snappedR
                    break
                }

                if (!foundCross && prevLuma <= midLuma && luma > midLuma) {
                    val t = ((midLuma - prevLuma) / kotlin.math.max(1e-3f, luma - prevLuma)).coerceIn(0f, 1f)
                    rCross = prevR + 0.25f * t
                    foundCross = true
                    bestGradR = rCross
                }

                // Track steepest positive boundary transition near/within wall range
                val lFwd = sampleBilinearLuma(pixels, w, h, roiLeft + coreCx + dx * (curR + 0.5f), roiTop + coreCy + dy * (curR + 0.5f))
                val lBwd = sampleBilinearLuma(pixels, w, h, roiLeft + coreCx + dx * (curR - 0.5f), roiTop + coreCy + dy * (curR - 0.5f))
                val posGrad = lFwd - lBwd
                if (posGrad > bestPosGrad && luma in (cavLuma - 10f)..stopCeiling) {
                    bestPosGrad = posGrad
                    bestGradR = curR
                }

                if (foundCross && curR > rCross + 1.25f) break
                if (luma > stopCeiling && curR > rStart + 0.5f) {
                    if (!foundCross) {
                        val t = ((midLuma - prevLuma) / kotlin.math.max(1e-3f, luma - prevLuma)).coerceIn(0f, 1f)
                        rCross = prevR + 0.25f * t
                        foundCross = true
                    }
                    break
                }

                prevLuma = luma
                prevR = curR
                curR += 0.25f
            }

            rawRadii[k] = when {
                isUpperArch && foundCross -> rCross
                lowerBlend > 0.30f && foundCross -> if (bestGradR >= rCross - 0.5f && abs(bestGradR - rCross) <= 1.25f) {
                    0.80f * rCross + 0.20f * bestGradR
                } else {
                    rCross
                }
                foundCross && abs(bestGradR - rCross) <= 1.25f -> 0.55f * rCross + 0.45f * bestGradR
                foundCross -> rCross
                bestPosGrad > 10f -> bestGradR
                else -> rCore + 0.5f
            }
        }

        // 3. Corner-preserving 5-tap circular smoothing on 144-ray radii (with convex lower-lid anti-shrinkage)
        val smoothRadii = FloatArray(numRays)
        for (k in 0 until numRays) {
            val rM2 = rawRadii[(k - 2 + numRays) % numRays]
            val rM1 = rawRadii[(k - 1 + numRays) % numRays]
            val r0 = rawRadii[k]
            val rP1 = rawRadii[(k + 1) % numRays]
            val rP2 = rawRadii[(k + 2) % numRays]
            val avg5 = 0.10f * rM2 + 0.22f * rM1 + 0.36f * r0 + 0.22f * rP1 + 0.10f * rP2
            val thetaSmooth = twoPi * k / numRays.toFloat()
            val cosT = cos(thetaSmooth)
            val sinT = sin(thetaSmooth)
            val cornerSharp = ((abs(cosT) - 0.78f).coerceIn(0f, 0.22f)) / 0.22f
            val blend = 1f - 0.68f * cornerSharp
            val lowerSmoothBlend = ((sinT - 0.05f) / 0.30f).coerceIn(0f, 1f) *
                (1f - ((abs(cosT) - 0.58f) / 0.28f).coerceIn(0f, 1f))
            val delta = if (lowerSmoothBlend > 0.35f && avg5 < r0) {
                (avg5 - r0) * blend * 0.35f
            } else {
                (avg5 - r0) * blend
            }
            smoothRadii[k] = r0 + delta
        }

        // 4. Exact 4x4 sub-pixel supersampling via continuous O(1) polar boundary interpolation
        fun evalPolarRadius(dx: Float, dy: Float): Float {
            var ang = atan2(dy, dx)
            if (ang < 0f) ang += twoPi
            val binPos = ang * numRays / twoPi
            val b0 = binPos.toInt() % numRays
            val b1 = (b0 + 1) % numRays
            val f = binPos - binPos.toInt()
            return smoothRadii[b0] + (smoothRadii[b1] - smoothRadii[b0]) * f
        }

        for (ly in 0 until roiH) {
            val pyCenter = ly + 0.5f
            val dyC = pyCenter - coreCy
            for (lx in 0 until roiW) {
                val pxCenter = lx + 0.5f
                val dxC = pxCenter - coreCx
                val distC = kotlin.math.sqrt(dxC * dxC + dyC * dyC)
                val rBound = if (distC < 1e-4f) smoothRadii[0] else evalPolarRadius(dxC, dyC)

                val idx = ly * roiW + lx
                if (distC <= rBound - 1.6f) {
                    out[idx] = 1f
                } else if (distC >= rBound + 1.6f) {
                    out[idx] = 0f
                } else {
                    var insideSub = 0
                    for (sy in 0 until 4) {
                        val sdy = (ly + (sy + 0.5f) * 0.25f) - coreCy
                        for (sx in 0 until 4) {
                            val sdx = (lx + (sx + 0.5f) * 0.25f) - coreCx
                            val sdSq = sdx * sdx + sdy * sdy
                            val sb = if (sdSq < 1e-6f) smoothRadii[0] else evalPolarRadius(sdx, sdy)
                            if (sdSq <= sb * sb) insideSub++
                        }
                    }
                    out[idx] = insideSub / 16f
                }
            }
        }
        return out
    }

    private fun segmentPaintedEyeWithIterativeMrf(
        pixels: IntArray,
        w: Int,
        h: Int,
        roiLeft: Int,
        roiTop: Int,
        roiW: Int,
        roiH: Int,
        cx: Float,
        cy: Float,
        hw: Float,
        hh: Float,
        bestSeedX: Int,
        bestSeedY: Int
    ): FloatArray {
        val roiN = roiW * roiH
        val bgHh = kotlin.math.max(hh, hw * 0.70f)
        val fgR = ArrayList<Float>(128)
        val fgG = ArrayList<Float>(128)
        val fgB = ArrayList<Float>(128)
        val bgR = ArrayList<Float>(192)
        val bgG = ArrayList<Float>(192)
        val bgB = ArrayList<Float>(192)

        for (ly in 0 until roiH) {
            val gy = roiTop + ly
            val ny = (gy - cy) / bgHh
            val nys = (gy - bestSeedY) / hh
            for (lx in 0 until roiW) {
                val gx = roiLeft + lx
                val c = pixels[gy * w + gx]
                val r = ((c ushr 16) and 0xFF).toFloat()
                val g = ((c ushr 8) and 0xFF).toFloat()
                val b = (c and 0xFF).toFloat()
                val nxs = (gx - bestSeedX) / hw
                val rSeedSq = nxs * nxs + nys * nys
                val nx = (gx - cx) / hw
                val rAnnSq = nx * nx + ny * ny
                if (rSeedSq <= 0.48f) {
                    fgR.add(r); fgG.add(g); fgB.add(b)
                } else if (rAnnSq in 1.50f..3.35f) {
                    bgR.add(r); bgG.add(g); bgB.add(b)
                }
            }
        }

        if (fgR.size < 4 || bgR.size < 8) {
            return FloatArray(roiN)
        }

        val kClusters = 4
        fun fitKMeans(rs: List<Float>, gs: List<Float>, bs: List<Float>): FloatArray {
            val m = rs.size
            val kActual = kotlin.math.min(kClusters, m)
            val cR = FloatArray(kActual)
            val cG = FloatArray(kActual)
            val cB = FloatArray(kActual)
            // Deterministic stratified initialization across RGB luminance
            val order = (0 until m).sortedBy { rs[it] * 0.3f + gs[it] * 0.59f + bs[it] * 0.11f }
            for (k in 0 until kActual) {
                val idx = order[((k + 0.5f) / kActual * m).toInt().coerceIn(0, m - 1)]
                cR[k] = rs[idx]; cG[k] = gs[idx]; cB[k] = bs[idx]
            }
            val sumR = FloatArray(kActual)
            val sumG = FloatArray(kActual)
            val sumB = FloatArray(kActual)
            val cnt = IntArray(kActual)
            repeat(6) {
                sumR.fill(0f); sumG.fill(0f); sumB.fill(0f); cnt.fill(0)
                for (i in 0 until m) {
                    var bestK = 0
                    var bestD = Float.MAX_VALUE
                    val pr = rs[i]; val pg = gs[i]; val pb = bs[i]
                    for (k in 0 until kActual) {
                        val dr = pr - cR[k]; val dg = pg - cG[k]; val db = pb - cB[k]
                        val d = dr * dr + dg * dg + db * db
                        if (d < bestD) { bestD = d; bestK = k }
                    }
                    sumR[bestK] += pr; sumG[bestK] += pg; sumB[bestK] += pb; cnt[bestK]++
                }
                for (k in 0 until kActual) {
                    if (cnt[k] > 0) {
                        cR[k] = sumR[k] / cnt[k]
                        cG[k] = sumG[k] / cnt[k]
                        cB[k] = sumB[k] / cnt[k]
                    }
                }
            }
            val packed = FloatArray(kActual * 3)
            for (k in 0 until kActual) {
                packed[k * 3] = cR[k]; packed[k * 3 + 1] = cG[k]; packed[k * 3 + 2] = cB[k]
            }
            return packed
        }

        val fgC = fitKMeans(fgR, fgG, fgB)
        val bgC = fitKMeans(bgR, bgG, bgB)
        fun minClusterSqDist(clusters: FloatArray, r: Float, g: Float, b: Float): Float {
            var best = Float.MAX_VALUE
            var i = 0
            while (i < clusters.size) {
                val dr = r - clusters[i]; val dg = g - clusters[i + 1]; val db = b - clusters[i + 2]
                val d = dr * dr + dg * dg + db * db
                if (d < best) best = d
                i += 3
            }
            return best
        }

        // Mean adjacent squared color difference for bilateral smoothness beta
        var pairSqSum = 0.0
        var pairCnt = 0
        for (ly in 0 until roiH) {
            for (lx in 0 until roiW - 1) {
                val c0 = pixels[(roiTop + ly) * w + (roiLeft + lx)]
                val c1 = pixels[(roiTop + ly) * w + (roiLeft + lx + 1)]
                val dr = ((c0 ushr 16) and 0xFF) - ((c1 ushr 16) and 0xFF)
                val dg = ((c0 ushr 8) and 0xFF) - ((c1 ushr 8) and 0xFF)
                val db = (c0 and 0xFF) - (c1 and 0xFF)
                pairSqSum += (dr * dr + dg * dg + db * db).toDouble()
                pairCnt++
            }
        }
        val avgDiffSq = (pairSqSum / pairCnt.coerceAtLeast(1)).toFloat().coerceAtLeast(120f)

        val prob = FloatArray(roiN)
        val unary = FloatArray(roiN)
        val hardFg = BooleanArray(roiN)
        val hardBg = BooleanArray(roiN)

        for (ly in 0 until roiH) {
            val gy = roiTop + ly
            val ny = (gy - bestSeedY) / hh
            val nyBg = (gy - bestSeedY) / bgHh
            for (lx in 0 until roiW) {
                val gx = roiLeft + lx
                val nx = (gx - bestSeedX) / hw
                val rSq = nx * nx + ny * ny
                val rBgSq = nx * nx + nyBg * nyBg
                val idx = ly * roiW + lx
                if (rSq <= 0.16f) {
                    hardFg[idx] = true
                    prob[idx] = 1f
                    unary[idx] = 1f
                    continue
                }
                if (rBgSq >= 1.56f) {
                    hardBg[idx] = true
                    prob[idx] = 0f
                    unary[idx] = -1f
                    continue
                }
                val c = pixels[gy * w + gx]
                val r = ((c ushr 16) and 0xFF).toFloat()
                val g = ((c ushr 8) and 0xFF).toFloat()
                val b = (c and 0xFF).toFloat()
                val dFg = minClusterSqDist(fgC, r, g, b)
                val dBg = minClusterSqDist(bgC, r, g, b)
                val shapeBias = (0.95f - kotlin.math.sqrt(rBgSq)) * 1800f - if (ny < -0.92f) 1400f else 0f
                val rawGain = (dBg - dFg + shapeBias) / 5500f
                unary[idx] = rawGain.coerceIn(-1f, 1f)
                prob[idx] = (0.5f + 0.5f * unary[idx]).coerceIn(0f, 1f)
            }
        }

        // Precompute horizontal & vertical bilateral edge weights
        val wRight = FloatArray(roiN)
        val wDown = FloatArray(roiN)
        for (ly in 0 until roiH) {
            for (lx in 0 until roiW) {
                val idx = ly * roiW + lx
                val c0 = pixels[(roiTop + ly) * w + (roiLeft + lx)]
                val r0 = (c0 ushr 16) and 0xFF
                val g0 = (c0 ushr 8) and 0xFF
                val b0 = c0 and 0xFF
                if (lx + 1 < roiW) {
                    val c1 = pixels[(roiTop + ly) * w + (roiLeft + lx + 1)]
                    val d2 = (r0 - ((c1 ushr 16) and 0xFF)) * (r0 - ((c1 ushr 16) and 0xFF)) +
                        (g0 - ((c1 ushr 8) and 0xFF)) * (g0 - ((c1 ushr 8) and 0xFF)) +
                        (b0 - (c1 and 0xFF)) * (b0 - (c1 and 0xFF))
                    wRight[idx] = 0.24f / (1f + d2 / avgDiffSq)
                }
                if (ly + 1 < roiH) {
                    val c2 = pixels[(roiTop + ly + 1) * w + (roiLeft + lx)]
                    val d2 = (r0 - ((c2 ushr 16) and 0xFF)) * (r0 - ((c2 ushr 16) and 0xFF)) +
                        (g0 - ((c2 ushr 8) and 0xFF)) * (g0 - ((c2 ushr 8) and 0xFF)) +
                        (b0 - (c2 and 0xFF)) * (b0 - (c2 and 0xFF))
                    wDown[idx] = 0.24f / (1f + d2 / avgDiffSq)
                }
            }
        }

        val nextProb = prob.copyOf()
        repeat(6) {
            for (ly in 0 until roiH) {
                for (lx in 0 until roiW) {
                    val idx = ly * roiW + lx
                    if (hardFg[idx]) { nextProb[idx] = 1f; continue }
                    if (hardBg[idx]) { nextProb[idx] = 0f; continue }
                    var sumNbr = 0f
                    var sumW = 0f
                    if (lx > 0) { val wl = wRight[idx - 1]; sumNbr += wl * (prob[idx - 1] - 0.5f); sumW += wl }
                    if (lx + 1 < roiW) { val wr = wRight[idx]; sumNbr += wr * (prob[idx + 1] - 0.5f); sumW += wr }
                    if (ly > 0) { val wu = wDown[idx - roiW]; sumNbr += wu * (prob[idx - roiW] - 0.5f); sumW += wu }
                    if (ly + 1 < roiH) { val wd = wDown[idx]; sumNbr += wd * (prob[idx + roiW] - 0.5f); sumW += wd }
                    val score = unary[idx] * 0.55f + sumNbr * 1.35f / (sumW.coerceAtLeast(0.05f) + 0.35f)
                    nextProb[idx] = (0.5f + score).coerceIn(0f, 1f)
                }
            }
            System.arraycopy(nextProb, 0, prob, 0, roiN)
        }

        // Extract main connected component around (bestSeedX, bestSeedY) + fill enclosed catchlight holes
        val bin = BooleanArray(roiN) { prob[it] >= 0.5f }
        val seedRoiIdx = ((bestSeedY - roiTop).coerceIn(0, roiH - 1)) * roiW + (bestSeedX - roiLeft).coerceIn(0, roiW - 1)
        val mainComp = BooleanArray(roiN)
        val q = IntArray(roiN)
        if (bin[seedRoiIdx]) {
            var qh = 0; var qt = 0
            mainComp[seedRoiIdx] = true; q[qt++] = seedRoiIdx
            while (qh < qt) {
                val cur = q[qh++]
                val lx = cur % roiW; val ly = cur / roiW
                if (lx > 0 && bin[cur - 1] && !mainComp[cur - 1]) { mainComp[cur - 1] = true; q[qt++] = cur - 1 }
                if (lx + 1 < roiW && bin[cur + 1] && !mainComp[cur + 1]) { mainComp[cur + 1] = true; q[qt++] = cur + 1 }
                if (ly > 0 && bin[cur - roiW] && !mainComp[cur - roiW]) { mainComp[cur - roiW] = true; q[qt++] = cur - roiW }
                if (ly + 1 < roiH && bin[cur + roiW] && !mainComp[cur + roiW]) { mainComp[cur + roiW] = true; q[qt++] = cur + roiW }
            }
        } else {
            System.arraycopy(bin, 0, mainComp, 0, roiN)
        }

        val extBg = BooleanArray(roiN)
        var eh = 0; var et = 0
        fun seedE(i: Int) { if (!mainComp[i] && !extBg[i]) { extBg[i] = true; q[et++] = i } }
        for (lx in 0 until roiW) { seedE(lx); seedE((roiH - 1) * roiW + lx) }
        for (ly in 1 until roiH - 1) { seedE(ly * roiW); seedE(ly * roiW + roiW - 1) }
        while (eh < et) {
            val cur = q[eh++]; val lx = cur % roiW; val ly = cur / roiW
            if (lx > 0) seedE(cur - 1)
            if (lx + 1 < roiW) seedE(cur + 1)
            if (ly > 0) seedE(cur - roiW)
            if (ly + 1 < roiH) seedE(cur + roiW)
        }
        return FloatArray(roiN) { i -> if (mainComp[i] || !extBg[i]) 1f else 0f }
    }

    /**
     * Stage 3: Image-guided trimap F/B alpha matting + O(N) Guided Image Filter.
     * Produces clean 0/255 interior/exterior and silky photographic sub-pixel blending on the narrow rim.
     */
    private fun refineMaskWithTrimapGuidedMatting(
        pixels: IntArray,
        w: Int,
        h: Int,
        roiLeft: Int,
        roiTop: Int,
        roiW: Int,
        roiH: Int,
        geomAlpha: FloatArray
    ): IntArray {
        val n = roiW * roiH
        if (n <= 0) return IntArray(0)
        // Keep unknown trimap tight (1px -> ~3px band, 2px -> ~5px band on large HD heads) while locking interior opacity below
        val bandR = if (roiH >= 96) 2 else 1
        val defIn = BooleanArray(n)
        val defOut = BooleanArray(n)

        for (ly in 0 until roiH) {
            val yMin = kotlin.math.max(0, ly - bandR)
            val yMax = kotlin.math.min(roiH - 1, ly + bandR)
            for (lx in 0 until roiW) {
                val idx = ly * roiW + lx
                val a = geomAlpha[idx]
                val xMin = kotlin.math.max(0, lx - bandR)
                val xMax = kotlin.math.min(roiW - 1, lx + bandR)
                if (a >= 0.96f) {
                    var allIn = true
                    for (yy in yMin..yMax) {
                        val rowOff = yy * roiW
                        for (xx in xMin..xMax) {
                            if (geomAlpha[rowOff + xx] < 0.85f) { allIn = false; break }
                        }
                        if (!allIn) break
                    }
                    if (allIn) defIn[idx] = true
                } else if (a <= 0.04f) {
                    var allOut = true
                    for (yy in yMin..yMax) {
                        val rowOff = yy * roiW
                        for (xx in xMin..xMax) {
                            if (geomAlpha[rowOff + xx] > 0.15f) { allOut = false; break }
                        }
                        if (!allOut) break
                    }
                    if (allOut) defOut[idx] = true
                }
            }
        }

        val guideI = FloatArray(n)
        val alphaInit = FloatArray(n)
        val winR = bandR * 2 + 2

        for (ly in 0 until roiH) {
            val gy = roiTop + ly
            for (lx in 0 until roiW) {
                val idx = ly * roiW + lx
                val c = pixels[gy * w + (roiLeft + lx)]
                guideI[idx] = rgbLuma(c) / 255f

                if (defIn[idx]) {
                    alphaInit[idx] = 1f
                    continue
                }
                if (defOut[idx]) {
                    alphaInit[idx] = 0f
                    continue
                }

                // Estimate local foreground eyelid skin RGB (defOut) & interior socket RGB (defIn)
                var bSumR = 0f; var bSumG = 0f; var bSumB = 0f; var bCnt = 0
                var fSumR = 0f; var fSumG = 0f; var fSumB = 0f; var fCnt = 0
                val yMin = kotlin.math.max(0, ly - winR)
                val yMax = kotlin.math.min(roiH - 1, ly + winR)
                val xMin = kotlin.math.max(0, lx - winR)
                val xMax = kotlin.math.min(roiW - 1, lx + winR)
                for (yy in yMin..yMax) {
                    val rowOff = yy * roiW
                    val gRow = (roiTop + yy) * w + roiLeft
                    for (xx in xMin..xMax) {
                        val nIdx = rowOff + xx
                        val nc = pixels[gRow + xx]
                        if (defIn[nIdx]) {
                            bSumR += (nc ushr 16) and 0xFF
                            bSumG += (nc ushr 8) and 0xFF
                            bSumB += nc and 0xFF
                            bCnt++
                        } else if (defOut[nIdx]) {
                            fSumR += (nc ushr 16) and 0xFF
                            fSumG += (nc ushr 8) and 0xFF
                            fSumB += nc and 0xFF
                            fCnt++
                        }
                    }
                }
                if (bCnt > 0 && fCnt > 0) {
                    val fR = fSumR / fCnt; val fG = fSumG / fCnt; val fB = fSumB / fCnt
                    val bR = bSumR / bCnt; val bG = bSumG / bCnt; val bB = bSumB / bCnt
                    val dR = fR - bR; val dG = fG - bG; val dB = fB - bB
                    val normSq = dR * dR + dG * dG + dB * dB
                    if (normSq >= 400f) {
                        val ir = ((c ushr 16) and 0xFF).toFloat()
                        val ig = ((c ushr 8) and 0xFF).toFloat()
                        val ib = (c and 0xFF).toFloat()
                        // Linear matting: I = alpha * Socket(B) + (1 - alpha) * Lid(F) => alpha = (F - I)·(F - B) / ||F - B||^2
                        val alphaProj = (((fR - ir) * dR + (fG - ig) * dG + (fB - ib) * dB) / normSq).coerceIn(0f, 1f)
                        alphaInit[idx] = (0.55f * alphaProj + 0.45f * geomAlpha[idx]).coerceIn(0f, 1f)
                    } else {
                        alphaInit[idx] = geomAlpha[idx]
                    }
                } else {
                    alphaInit[idx] = geomAlpha[idx]
                }
            }
        }

        // O(N) Guided Image Filter along the narrow unknown rim
        val gfRadius = bandR
        val eps = 0.0018f
        val meanI = boxMeanFloat(guideI, roiW, roiH, gfRadius)
        val meanP = boxMeanFloat(alphaInit, roiW, roiH, gfRadius)
        val ii = FloatArray(n) { guideI[it] * guideI[it] }
        val ip = FloatArray(n) { guideI[it] * alphaInit[it] }
        val corrI = boxMeanFloat(ii, roiW, roiH, gfRadius)
        val corrIp = boxMeanFloat(ip, roiW, roiH, gfRadius)

        val aCoeff = FloatArray(n)
        val bCoeff = FloatArray(n)
        for (i in 0 until n) {
            val varI = (corrI[i] - meanI[i] * meanI[i]).coerceAtLeast(0f)
            val covIp = corrIp[i] - meanI[i] * meanP[i]
            val a = covIp / (varI + eps)
            aCoeff[i] = a
            bCoeff[i] = meanP[i] - a * meanI[i]
        }
        val meanA = boxMeanFloat(aCoeff, roiW, roiH, gfRadius)
        val meanB = boxMeanFloat(bCoeff, roiW, roiH, gfRadius)

        val outAlpha = IntArray(n)
        for (i in 0 until n) {
            outAlpha[i] = when {
                defIn[i] -> 255
                defOut[i] -> 0
                else -> {
                    val refined = (meanA[i] * guideI[i] + meanB[i]).coerceIn(0f, 1f)
                    val finalAlpha = if (geomAlpha[i] >= 0.96f && alphaInit[i] >= 0.90f) {
                        1f
                    } else {
                        refined
                    }
                    (finalAlpha * 255f).roundToInt().coerceIn(0, 255)
                }
            }
        }
        return outAlpha
    }

    private fun boxMeanFloat(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val n = w * h
        if (radius <= 0 || n == 0) return src.copyOf()
        val horiz = FloatArray(n)
        val out = FloatArray(n)
        val window = (radius * 2 + 1).toFloat()

        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (k in -radius..radius) {
                sum += src[row + k.coerceIn(0, w - 1)]
            }
            for (x in 0 until w) {
                horiz[row + x] = sum / window
                val leftIdx = (x - radius).coerceIn(0, w - 1)
                val rightIdx = (x + radius + 1).coerceIn(0, w - 1)
                sum += src[row + rightIdx] - src[row + leftIdx]
            }
        }
        for (x in 0 until w) {
            var sum = 0f
            for (k in -radius..radius) {
                sum += horiz[k.coerceIn(0, h - 1) * w + x]
            }
            for (y in 0 until h) {
                out[y * w + x] = sum / window
                val topIdx = (y - radius).coerceIn(0, h - 1)
                val botIdx = (y + radius + 1).coerceIn(0, h - 1)
                sum += horiz[botIdx * w + x] - horiz[topIdx * w + x]
            }
        }
        return out
    }

    private fun findNonZeroAlphaBounds(alpha: IntArray, w: Int, h: Int, minAlpha: Int = 1): PixelBox? {
        var minX = w
        var maxX = -1
        var minY = h
        var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (alpha[row + x] >= minAlpha) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX < minX || maxY < minY) null else PixelBox(minX, minY, maxX + 1, maxY + 1)
    }

    private fun localSobelMag(pixels: IntArray, w: Int, h: Int, x: Int, y: Int): Float {
        if (x <= 0 || x >= w - 1 || y <= 0 || y >= h - 1) return 0f
        val tl = rgbLuma(pixels[(y - 1) * w + (x - 1)])
        val tc = rgbLuma(pixels[(y - 1) * w + x])
        val tr = rgbLuma(pixels[(y - 1) * w + (x + 1)])
        val ml = rgbLuma(pixels[y * w + (x - 1)])
        val mr = rgbLuma(pixels[y * w + (x + 1)])
        val bl = rgbLuma(pixels[(y + 1) * w + (x - 1)])
        val bc = rgbLuma(pixels[(y + 1) * w + x])
        val br = rgbLuma(pixels[(y + 1) * w + (x + 1)])
        val gx = -tl + tr - 2f * ml + 2f * mr - bl + br
        val gy = -tl - 2f * tc - tr + bl + 2f * bc + br
        return (abs(gx) + abs(gy)) * 0.25f
    }

    private fun extractContourFromBinaryMask(
        alphaMask: IntArray,
        w: Int,
        h: Int,
        numRays: Int = 24
    ): List<NormalizedPoint>? {
        var sumX = 0.0
        var sumY = 0.0
        var count = 0
        var maxR = 0f
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (alphaMask[y * w + x] >= 128) {
                    sumX += x
                    sumY += y
                    count++
                }
            }
        }
        if (count < 8) return null
        val cx = (sumX / count).toFloat()
        val cy = (sumY / count).toFloat()

        // Find bounding radius around centroid
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (alphaMask[y * w + x] >= 128) {
                    val d = kotlin.math.sqrt((x - cx) * (x - cx) + (y - cy) * (y - cy))
                    if (d > maxR) maxR = d
                }
            }
        }
        val maxSearchR = kotlin.math.max(4, (maxR + 3f).toInt())
        val pts = ArrayList<NormalizedPoint>(numRays)
        for (i in 0 until numRays) {
            val theta = (2.0 * PI * i) / numRays
            val dx = cos(theta).toFloat()
            val dy = sin(theta).toFloat()
            var lastInsideX = cx
            var lastInsideY = cy
            var outsideStreak = 0
            for (r in 1..maxSearchR) {
                val px = (cx + dx * r).roundToInt().coerceIn(0, w - 1)
                val py = (cy + dy * r).roundToInt().coerceIn(0, h - 1)
                if (alphaMask[py * w + px] >= 128) {
                    lastInsideX = px.toFloat()
                    lastInsideY = py.toFloat()
                    outsideStreak = 0
                } else {
                    outsideStreak++
                    if (outsideStreak >= 3) break
                }
            }
            pts.add(
                NormalizedPoint(
                    x = (lastInsideX / w.toFloat()).coerceIn(0.01f, 0.99f),
                    y = (lastInsideY / h.toFloat()).coerceIn(0.01f, 0.99f)
                )
            )
        }
        return pts
    }

    /**
     * Applies non-destructive uniform morphological expansion/shrinkage and smooth feathering
     * via fast 2-pass Chamfer (10, 14) signed distance field directly on [baseMaskBitmap].
     * At expandRatio == 0f, the 0.0px contour stays 100% faithful to the segmented eyelid boundary.
     */
    fun applyDistanceExpandAndFeatherBitmap(
        baseMaskBitmap: Bitmap,
        expandRatio: Float,
        featherRatio: Float
    ): Bitmap {
        val w = baseMaskBitmap.width.coerceAtLeast(1)
        val h = baseMaskBitmap.height.coerceAtLeast(1)
        val baseAlpha = IntArray(w * h)
        baseMaskBitmap.getPixels(baseAlpha, 0, w, 0, 0, w, h)
        for (i in baseAlpha.indices) {
            baseAlpha[i] = (baseAlpha[i] ushr 24) and 0xFF
        }
        val adjusted = applyDistanceExpandAndFeatherPixels(
            baseAlphaMask = baseAlpha,
            w = w,
            h = h,
            expandRatio = expandRatio,
            featherRatio = featherRatio
        )
        val outPixels = IntArray(w * h)
        for (i in outPixels.indices) {
            outPixels[i] = (adjusted[i].coerceIn(0, 255) shl 24) or 0x00FFFFFF
        }
        return Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    fun applyDistanceExpandAndFeatherPixels(
        baseAlphaMask: IntArray,
        w: Int,
        h: Int,
        expandRatio: Float,
        featherRatio: Float
    ): IntArray {
        if (w <= 0 || h <= 0 || baseAlphaMask.size < w * h) return baseAlphaMask.copyOf()
        val detected = detectEyeSocketsFromAlpha(baseAlphaMask, w, h)
        val dLeft = detected.left
        val dRight = detected.right
        val refHeightPx = when {
            dLeft != null && dRight != null -> ((dLeft.halfHeight + dRight.halfHeight) * h).coerceAtLeast(12f)
            dLeft != null -> (dLeft.halfHeight * 2f * h).coerceAtLeast(12f)
            dRight != null -> (dRight.halfHeight * 2f * h).coerceAtLeast(12f)
            else -> (h * 0.08f).coerceAtLeast(12f)
        }

        val expandPx = expandRatio.coerceIn(-0.20f, 0.25f) * refHeightPx
        val featherPx = featherRatio.coerceIn(0f, 0.30f) * refHeightPx

        // At default 0% expand / <=4.5% feather, preserve HD Guided-Matting alpha directly when already antialiased
        val hasExistingMatte = baseAlphaMask.any { it in 1..254 }
        if (abs(expandPx) < 0.05f && (featherPx < 0.25f || (hasExistingMatte && featherRatio <= 0.045f))) {
            return baseAlphaMask.copyOf()
        }

        val nzBounds = findNonZeroAlphaBounds(baseAlphaMask, w, h, minAlpha = 64) ?: return IntArray(w * h)
        val pad = kotlin.math.max(16, (abs(expandPx) + featherPx + 8f).roundToInt())
        val bx0 = (nzBounds.left - pad).coerceAtLeast(0)
        val by0 = (nzBounds.top - pad).coerceAtLeast(0)
        val bx1 = (nzBounds.right + pad).coerceAtMost(w)
        val by1 = (nzBounds.bottom + pad).coerceAtMost(h)
        val bw = (bx1 - bx0).coerceAtLeast(1)
        val bh = (by1 - by0).coerceAtLeast(1)
        val bn = bw * bh

        val inf = 1_000_000
        val distOut = IntArray(bn)
        val distIn = IntArray(bn)
        val isInsideSub = BooleanArray(bn)
        for (ly in 0 until bh) {
            val gRow = (by0 + ly) * w + bx0
            val sRow = ly * bw
            for (lx in 0 until bw) {
                val inside = baseAlphaMask[gRow + lx] >= 128
                isInsideSub[sRow + lx] = inside
                distOut[sRow + lx] = if (inside) 0 else inf
                distIn[sRow + lx] = if (inside) inf else 0
            }
        }

        chamferDistancePass(distOut, bw, bh, inf)
        chamferDistancePass(distIn, bw, bh, inf)

        val halfFeather = kotlin.math.max(0.6f, featherPx * 0.5f)
        val out = IntArray(w * h)
        for (ly in 0 until bh) {
            val gRow = (by0 + ly) * w + bx0
            val sRow = ly * bw
            for (lx in 0 until bw) {
                val sIdx = sRow + lx
                val signedPx = if (isInsideSub[sIdx]) {
                    -(distIn[sIdx] - 5) * 0.1f
                } else {
                    (distOut[sIdx] - 5) * 0.1f
                }
                val shifted = signedPx - expandPx
                val alphaFloat = when {
                    shifted <= -halfFeather -> 1f
                    shifted >= halfFeather -> 0f
                    else -> {
                        val t = ((halfFeather - shifted) / (2f * halfFeather)).coerceIn(0f, 1f)
                        t * t * (3f - 2f * t)
                    }
                }
                val a = (alphaFloat * 255f).roundToInt().coerceIn(0, 255)
                if (a > 0) out[gRow + lx] = a
            }
        }
        return out
    }

    private fun chamferDistancePass(dist: IntArray, w: Int, h: Int, inf: Int) {
        // Forward pass
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val idx = row + x
                var d = dist[idx]
                if (d == 0) continue
                if (x > 0 && dist[idx - 1] + 10 < d) d = dist[idx - 1] + 10
                if (y > 0) {
                    val up = idx - w
                    if (dist[up] + 10 < d) d = dist[up] + 10
                    if (x > 0 && dist[up - 1] + 14 < d) d = dist[up - 1] + 14
                    if (x + 1 < w && dist[up + 1] + 14 < d) d = dist[up + 1] + 14
                }
                if (d < inf) dist[idx] = d
            }
        }
        // Backward pass
        for (y in h - 1 downTo 0) {
            val row = y * w
            for (x in w - 1 downTo 0) {
                val idx = row + x
                var d = dist[idx]
                if (d == 0) continue
                if (x + 1 < w && dist[idx + 1] + 10 < d) d = dist[idx + 1] + 10
                if (y + 1 < h) {
                    val down = idx + w
                    if (dist[down] + 10 < d) d = dist[down] + 10
                    if (x + 1 < w && dist[down + 1] + 14 < d) d = dist[down + 1] + 14
                    if (x > 0 && dist[down - 1] + 14 < d) d = dist[down - 1] + 14
                }
                dist[idx] = d
            }
        }
    }

    /**
     * Head-silhouette-aware symmetric CV eye-pair detector supporting both realistic proportions
     * (eyes around y=0.34..0.48) and stylized/BJD large-cranium sculpts (eyes around y=0.52..0.66).
     */
    fun detectBjdEyePairCvBitmap(headBitmap: Bitmap): CvEyePairResult? {
        val scale = kotlin.math.min(1f, 280f / kotlin.math.max(headBitmap.width, headBitmap.height).coerceAtLeast(1))
        val sw = kotlin.math.max(48, (headBitmap.width * scale).roundToInt())
        val sh = kotlin.math.max(48, (headBitmap.height * scale).roundToInt())
        val scaled = if (headBitmap.width == sw && headBitmap.height == sh) {
            headBitmap
        } else {
            Bitmap.createScaledBitmap(headBitmap, sw, sh, true)
        }
        val px = IntArray(sw * sh)
        scaled.getPixels(px, 0, sw, 0, 0, sw, sh)
        if (scaled !== headBitmap && !scaled.isRecycled) scaled.recycle()
        return detectBjdEyePairCvPixels(px, sw, sh)
    }

    fun detectBjdEyePairCvPixels(headPixels: IntArray, w: Int, h: Int): CvEyePairResult? {
        if (w < 40 || h < 40 || headPixels.size < w * h) return null

        // 1. Estimate head foreground silhouette excluding exterior studio backdrop & chrome strips
        val cleanBounds = stripOuterFrameAndChrome(headPixels, w, h)
        val fgBox = computeTightPanelHeadBox(headPixels, w, h, cleanBounds)
        val fgW = fgBox.width.coerceAtLeast(24)
        val fgH = fgBox.height.coerceAtLeast(24)

        val isExtBg = BooleanArray(w * h)
        val bgRgb = estimatePanelBackdropRgb(headPixels, w, h, cleanBounds)
        if (bgRgb != null) {
            val q = IntArray(w * h)
            var qh = 0
            var qt = 0
            fun matchBg(idx: Int): Boolean {
                val c = headPixels[idx]
                return abs(((c ushr 16) and 0xFF) - bgRgb[0]) +
                    abs(((c ushr 8) and 0xFF) - bgRgb[1]) +
                    abs((c and 0xFF) - bgRgb[2]) <= 34f
            }
            for (x in cleanBounds.left until cleanBounds.right) {
                val t = cleanBounds.top * w + x
                if (matchBg(t) && !isExtBg[t]) { isExtBg[t] = true; q[qt++] = t }
                val b = (cleanBounds.bottom - 1) * w + x
                if (matchBg(b) && !isExtBg[b]) { isExtBg[b] = true; q[qt++] = b }
            }
            for (y in cleanBounds.top + 1 until cleanBounds.bottom - 1) {
                val l = y * w + cleanBounds.left
                if (matchBg(l) && !isExtBg[l]) { isExtBg[l] = true; q[qt++] = l }
                val r = y * w + cleanBounds.right - 1
                if (matchBg(r) && !isExtBg[r]) { isExtBg[r] = true; q[qt++] = r }
            }
            while (qh < qt) {
                val cur = q[qh++]
                val cx = cur % w
                val cy = cur / w
                if (cx > cleanBounds.left && !isExtBg[cur - 1] && matchBg(cur - 1)) { isExtBg[cur - 1] = true; q[qt++] = cur - 1 }
                if (cx + 1 < cleanBounds.right && !isExtBg[cur + 1] && matchBg(cur + 1)) { isExtBg[cur + 1] = true; q[qt++] = cur + 1 }
                if (cy > cleanBounds.top && !isExtBg[cur - w] && matchBg(cur - w)) { isExtBg[cur - w] = true; q[qt++] = cur - w }
                if (cy + 1 < cleanBounds.bottom && !isExtBg[cur + w] && matchBg(cur + w)) { isExtBg[cur + w] = true; q[qt++] = cur + w }
            }
        }

        // 2. Sample matte skin/clay stats inside face core (40th..75th luma ignores highlights & dark eyes)
        val roiLeft = (fgBox.left + fgW * 0.16f).toInt().coerceIn(1, w - 3)
        val roiRight = (fgBox.left + fgW * 0.84f).toInt().coerceIn(roiLeft + 2, w - 1)
        val roiTop = (fgBox.top + fgH * 0.28f).toInt().coerceIn(1, h - 3)
        val roiBot = (fgBox.top + fgH * 0.69f).toInt().coerceIn(roiTop + 2, h - 1)

        val faceLumas = ArrayList<Float>(512)
        val faceSamples = ArrayList<Int>(512)
        for (y in roiTop until roiBot step 2) {
            for (x in roiLeft until roiRight step 2) {
                val idx = y * w + x
                if (!isExtBg[idx]) {
                    val c = headPixels[idx]
                    faceLumas.add(rgbLuma(c))
                    faceSamples.add(c)
                }
            }
        }
        if (faceLumas.size < 32) return null
        val sortedIdx = faceLumas.indices.sortedBy { faceLumas[it] }
        val lo = (sortedIdx.size * 0.40f).toInt().coerceIn(0, sortedIdx.size - 1)
        val hi = (sortedIdx.size * 0.75f).toInt().coerceIn(lo + 1, sortedIdx.size)
        var sR = 0f
        var sG = 0f
        var sB = 0f
        var sLuma = 0f
        var sCount = 0
        for (k in lo until hi) {
            val c = faceSamples[sortedIdx[k]]
            sR += (c ushr 16) and 0xFF
            sG += (c ushr 8) and 0xFF
            sB += c and 0xFF
            sLuma += faceLumas[sortedIdx[k]]
            sCount++
        }
        if (sCount == 0) return null
        sR /= sCount
        sG /= sCount
        sB /= sCount
        sLuma /= sCount
        val skinChroma = kotlin.math.max(sR, kotlin.math.max(sG, sB)) - kotlin.math.min(sR, kotlin.math.min(sG, sB))
        val skinRb = sR - sB

        // 3. Build salient eye map inside [roiLeft..roiRight, roiTop..roiBot]
        val rw = roiRight - roiLeft
        val rh = roiBot - roiTop
        val rn = rw * rh
        val sal = BooleanArray(rn)
        val salScore = FloatArray(rn)
        val minDrop = kotlin.math.max(28f, sLuma * 0.16f)

        for (ly in 0 until rh) {
            val gy = roiTop + ly
            for (lx in 0 until rw) {
                val gx = roiLeft + lx
                val gi = gy * w + gx
                if (isExtBg[gi]) continue
                // Skip within 4px of exterior silhouette so temple/jaw shadows don't bridge to eyes
                if (gx >= 4 && gx + 4 < w && gy >= 4 && gy + 4 < h &&
                    (isExtBg[gi - 4] || isExtBg[gi + 4] || isExtBg[gi - 4 * w] || isExtBg[gi + 4 * w])
                ) continue

                val c = headPixels[gi]
                val luma = rgbLuma(c)
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val chroma = kotlin.math.max(r, kotlin.math.max(g, b)) - kotlin.math.min(r, kotlin.math.min(g, b))
                val drop = (sLuma - luma).coerceAtLeast(0f)
                val dist = computeSkinColorDistance(c, sR, sG, sB, skinChroma, skinRb)
                val isWhiteSclera = luma >= sLuma + 16f && chroma <= 24
                if (drop >= minDrop || dist >= 34f || isWhiteSclera) {
                    sal[ly * rw + lx] = true
                    salScore[ly * rw + lx] = drop + dist * 0.5f + if (isWhiteSclera) 20f else 0f
                }
            }
        }

        // Morphological 3x3 close inside ROI to merge crease + iris + sclera into clean socket blobs
        val dilated = BooleanArray(rn)
        for (ly in 1 until rh - 1) {
            for (lx in 1 until rw - 1) {
                var any = false
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (sal[(ly + dy) * rw + (lx + dx)]) {
                            any = true
                            break
                        }
                    }
                    if (any) break
                }
                dilated[ly * rw + lx] = any
            }
        }
        val closed = BooleanArray(rn)
        for (ly in 1 until rh - 1) {
            for (lx in 1 until rw - 1) {
                var all = true
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (!dilated[(ly + dy) * rw + (lx + dx)]) {
                            all = false
                            break
                        }
                    }
                    if (!all) break
                }
                closed[ly * rw + lx] = all
            }
        }

        // 4. Connected components -> CvBlobCandidate in full normalized coords
        val visited = BooleanArray(rn)
        val queue = IntArray(rn)
        val blobs = ArrayList<CvBlobCandidate>()
        val midFaceX = (fgBox.left + fgW * 0.5f) / w.toFloat()

        for (i in 0 until rn) {
            if (!closed[i] || visited[i]) continue
            visited[i] = true
            var head = 0
            var tail = 0
            queue[tail++] = i
            var minX = i % rw
            var maxX = minX
            var minY = i / rw
            var maxY = minY
            var sumSal = 0f
            while (head < tail) {
                val cur = queue[head++]
                val lx = cur % rw
                val ly = cur / rw
                if (lx < minX) minX = lx
                if (lx > maxX) maxX = lx
                if (ly < minY) minY = ly
                if (ly > maxY) maxY = ly
                sumSal += salScore[cur]
                if (lx > 0 && closed[cur - 1] && !visited[cur - 1]) { visited[cur - 1] = true; queue[tail++] = cur - 1 }
                if (lx + 1 < rw && closed[cur + 1] && !visited[cur + 1]) { visited[cur + 1] = true; queue[tail++] = cur + 1 }
                if (ly > 0 && closed[cur - rw] && !visited[cur - rw]) { visited[cur - rw] = true; queue[tail++] = cur - rw }
                if (ly + 1 < rh && closed[cur + rw] && !visited[cur + rw]) { visited[cur + rw] = true; queue[tail++] = cur + rw }
            }

            val bwPx = maxX - minX + 1
            val bhPx = maxY - minY + 1
            val bwRel = bwPx.toFloat() / fgW.toFloat()
            val bhRel = bhPx.toFloat() / fgH.toFloat()
            val aspect = bwPx.toFloat() / bhPx.coerceAtLeast(1).toFloat()
            if (tail < 18 || bwRel !in 0.06f..0.30f || bhRel !in 0.025f..0.18f || aspect !in 0.85f..4.2f) {
                continue
            }

            val cxNorm = (roiLeft + (minX + maxX + 1) * 0.5f) / w.toFloat()
            val cyNorm = (roiTop + (minY + maxY + 1) * 0.5f) / h.toFloat()
            val distFromMid = abs(cxNorm - midFaceX) * (w.toFloat() / fgW.toFloat())
            if (distFromMid < 0.06f || distFromMid > 0.34f) continue

            blobs.add(
                CvBlobCandidate(
                    count = tail,
                    cx = cxNorm,
                    cy = cyNorm,
                    bw = bwPx.toFloat() / w.toFloat(),
                    bh = bhPx.toFloat() / h.toFloat(),
                    meanSaliency = sumSal / tail.toFloat()
                )
            )
        }

        if (blobs.size < 2) return null

        // 5. Pairwise bilateral symmetry scoring
        var bestLeft: CvBlobCandidate? = null
        var bestRight: CvBlobCandidate? = null
        var bestPairScore = Float.NEGATIVE_INFINITY
        val fgWFrac = fgW.toFloat() / w.toFloat()
        val fgHFrac = fgH.toFloat() / h.toFloat()

        for (i in blobs.indices) {
            for (j in i + 1 until blobs.size) {
                val b1 = blobs[i]
                val b2 = blobs[j]
                val l = if (b1.cx < b2.cx) b1 else b2
                val r = if (b1.cx < b2.cx) b2 else b1
                if (l.cx >= midFaceX || r.cx <= midFaceX) continue

                val ipdRel = (r.cx - l.cx) / fgWFrac
                val yDiffRel = abs(l.cy - r.cy) / fgHFrac
                val midShiftRel = abs(((l.cx + r.cx) * 0.5f) - midFaceX) / fgWFrac
                val wRatio = kotlin.math.min(l.bw, r.bw) / kotlin.math.max(0.005f, kotlin.math.max(l.bw, r.bw))
                val hRatio = kotlin.math.min(l.bh, r.bh) / kotlin.math.max(0.005f, kotlin.math.max(l.bh, r.bh))

                if (ipdRel !in 0.16f..0.64f || yDiffRel > 0.06f || midShiftRel > 0.10f) continue
                if (wRatio < 0.52f || hRatio < 0.48f) continue

                val areaScore = kotlin.math.min(l.count, r.count).toFloat()
                val salAvg = (l.meanSaliency + r.meanSaliency) * 0.5f
                val symScore = (1f - yDiffRel * 10f).coerceIn(0f, 1f) * (1f - midShiftRel * 6f).coerceIn(0f, 1f) * wRatio * hRatio
                val totalScore = areaScore * salAvg * (0.4f + symScore * 2.5f)
                if (totalScore > bestPairScore) {
                    bestPairScore = totalScore
                    bestLeft = l
                    bestRight = r
                }
            }
        }

        val winL = bestLeft ?: return null
        val winR = bestRight ?: return null
        val leftContour = buildAlmondContourFromBlob(winL)
        val rightContour = buildAlmondContourFromBlob(winR)
        val leftBox = contourToAnchorBox(leftContour)
            ?: EyeSocketAnchorBox(centerX = winL.cx, centerY = winL.cy, halfWidth = winL.bw * 0.5f, halfHeight = winL.bh * 0.5f)
        val rightBox = contourToAnchorBox(rightContour)
            ?: EyeSocketAnchorBox(centerX = winR.cx, centerY = winR.cy, halfWidth = winR.bw * 0.5f, halfHeight = winR.bh * 0.5f)
        return CvEyePairResult(
            leftContour = leftContour,
            rightContour = rightContour,
            leftSocket = leftBox,
            rightSocket = rightBox
        )
    }
}
