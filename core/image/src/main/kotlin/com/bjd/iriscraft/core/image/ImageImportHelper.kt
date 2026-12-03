package com.bjd.iriscraft.core.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import com.bjd.iriscraft.core.model.AppRuntimeDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class MeasuredArtworkBitmap(
    val bitmap: Bitmap,
    val widthPx: Int,
    val heightPx: Int,
    val verticalContentRatio: Float,
    val shouldRecycle: Boolean
)

data class ExistingArtworkMeasurement(
    val widthPx: Int,
    val heightPx: Int,
    val verticalContentRatio: Float
)

internal data class PixelBounds(
    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int
)

internal data class PairHarmonizationPlan(
    val needsRewrite: Boolean,
    val canonW: Int,
    val canonH: Int,
    val leftDrawW: Int,
    val leftDrawH: Int,
    val rightDrawW: Int,
    val rightDrawH: Int,
    val effectiveVerticalRatio: Float
)

object ImageImportHelper {

    private fun trimSparseBoundary(
        rawMin: Int,
        rawMax: Int,
        counts: IntArray,
        maxStrength: IntArray,
        maxNoiseCount: Int,
        strengthCutoff: Int
    ): Pair<Int, Int> {
        var lo = rawMin
        var hi = rawMax
        while (lo < hi && counts[lo] <= maxNoiseCount && maxStrength[lo] < strengthCutoff) {
            lo++
        }
        while (hi > lo && counts[hi] <= maxNoiseCount && maxStrength[hi] < strengthCutoff) {
            hi--
        }
        return if (lo <= hi) lo to hi else rawMin to rawMax
    }

    internal fun computeAlphaContentBounds(pixels: IntArray, w: Int, h: Int): PixelBounds? {
        if (w <= 0 || h <= 0 || pixels.size < w * h) return null
        val rowCount = IntArray(h)
        val rowMaxAlpha = IntArray(h)
        val colCount = IntArray(w)
        val colMaxAlpha = IntArray(w)

        var rawMinX = w
        var rawMaxX = -1
        var rawMinY = h
        var rawMaxY = -1

        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) {
                val a = (pixels[off + x] ushr 24) and 0xFF
                if (a > 12) {
                    if (x < rawMinX) rawMinX = x
                    if (x > rawMaxX) rawMaxX = x
                    if (y < rawMinY) rawMinY = y
                    if (y > rawMaxY) rawMaxY = y
                    rowCount[y]++
                    if (a > rowMaxAlpha[y]) rowMaxAlpha[y] = a
                    colCount[x]++
                    if (a > colMaxAlpha[x]) colMaxAlpha[x] = a
                }
            }
        }

        if (rawMaxX >= rawMinX && rawMaxY >= rawMinY) {
            val maxNoise = max(1, (min(w, h) * 0.004f).toInt())
            val (minX, maxX) = trimSparseBoundary(rawMinX, rawMaxX, colCount, colMaxAlpha, maxNoise, 36)
            val (minY, maxY) = trimSparseBoundary(rawMinY, rawMaxY, rowCount, rowMaxAlpha, maxNoise, 36)
            return PixelBounds(minX, minY, maxX, maxY)
        }

        // Fallback for ultra-faint semi-transparent drawings (alpha in 5..12)
        var fbMinX = w
        var fbMaxX = -1
        var fbMinY = h
        var fbMaxY = -1
        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) {
                val a = (pixels[off + x] ushr 24) and 0xFF
                if (a > 4) {
                    if (x < fbMinX) fbMinX = x
                    if (x > fbMaxX) fbMaxX = x
                    if (y < fbMinY) fbMinY = y
                    if (y > fbMaxY) fbMaxY = y
                }
            }
        }
        return if (fbMaxX >= fbMinX && fbMaxY >= fbMinY) {
            PixelBounds(fbMinX, fbMinY, fbMaxX, fbMaxY)
        } else {
            null
        }
    }

    internal fun computeUniformOpaqueContentBounds(pixels: IntArray, w: Int, h: Int): Pair<PixelBounds, Int>? {
        if (w < 3 || h < 3 || pixels.size < w * h) return null
        val anchors = intArrayOf(
            pixels[0], pixels[w - 1], pixels[(h - 1) * w], pixels[h * w - 1],
            pixels[w / 2], pixels[(h - 1) * w + w / 2], pixels[(h / 2) * w], pixels[(h / 2) * w + w - 1]
        )
        val rs = IntArray(8)
        val gs = IntArray(8)
        val bs = IntArray(8)
        for (i in 0 until 8) {
            val p = anchors[i]
            if (((p ushr 24) and 0xFF) < 240) return null
            rs[i] = (p ushr 16) and 0xFF
            gs[i] = (p ushr 8) and 0xFF
            bs[i] = p and 0xFF
        }
        val rSorted = rs.sortedArray()
        val gSorted = gs.sortedArray()
        val bSorted = bs.sortedArray()
        val bgR = rSorted[4]
        val bgG = gSorted[4]
        val bgB = bSorted[4]
        for (i in 0 until 8) {
            val d = max(abs(rs[i] - bgR), max(abs(gs[i] - bgG), abs(bs[i] - bgB)))
            if (d > 28) return null
        }

        val rowCount = IntArray(h)
        val rowMaxDiff = IntArray(h)
        val colCount = IntArray(w)
        val colMaxDiff = IntArray(w)
        var rawMinX = w
        var rawMaxX = -1
        var rawMinY = h
        var rawMaxY = -1

        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) {
                val argb = pixels[off + x]
                if (((argb ushr 24) and 0xFF) <= 4) continue
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val diff = max(abs(r - bgR), max(abs(g - bgG), abs(b - bgB)))
                if (diff > 16) {
                    if (x < rawMinX) rawMinX = x
                    if (x > rawMaxX) rawMaxX = x
                    if (y < rawMinY) rawMinY = y
                    if (y > rawMaxY) rawMaxY = y
                    rowCount[y]++
                    if (diff > rowMaxDiff[y]) rowMaxDiff[y] = diff
                    colCount[x]++
                    if (diff > colMaxDiff[x]) colMaxDiff[x] = diff
                }
            }
        }
        if (rawMaxX < rawMinX || rawMaxY < rawMinY) return null

        val maxNoise = max(1, (min(w, h) * 0.004f).toInt())
        val (minX, maxX) = trimSparseBoundary(rawMinX, rawMaxX, colCount, colMaxDiff, maxNoise, 36)
        val (minY, maxY) = trimSparseBoundary(rawMinY, rawMaxY, rowCount, rowMaxDiff, maxNoise, 36)
        val bgArgb = (0xFF shl 24) or (bgR shl 16) or (bgG shl 8) or bgB
        return PixelBounds(minX, minY, maxX, maxY) to bgArgb
    }

    internal fun computePairHarmonizationPlan(
        wL: Int,
        hL: Int,
        ratioL: Float,
        wR: Int,
        hR: Int,
        ratioR: Float
    ): PairHarmonizationPlan {
        val safeWL = wL.coerceAtLeast(1)
        val safeHL = hL.coerceAtLeast(1)
        val safeWR = wR.coerceAtLeast(1)
        val safeHR = hR.coerceAtLeast(1)
        val rL = ratioL.coerceIn(0.25f, 1f)
        val rR = ratioR.coerceIn(0.25f, 1f)

        if (safeWL == safeWR && safeHL == safeHR) {
            return PairHarmonizationPlan(
                needsRewrite = false,
                canonW = safeWL,
                canonH = safeHL,
                leftDrawW = safeWL,
                leftDrawH = safeHL,
                rightDrawW = safeWR,
                rightDrawH = safeHR,
                effectiveVerticalRatio = ((rL + rR) * 0.5f).coerceIn(0.25f, 1f)
            )
        }

        val comparableScale =
            max(safeHL, safeHR) <= min(safeHL, safeHR) * 1.45f &&
                max(safeWL, safeWR) <= min(safeWL, safeWR) * 1.45f

        val leftDrawW: Int
        val leftDrawH: Int
        val rightDrawW: Int
        val rightDrawH: Int
        val canonW: Int
        val canonH: Int

        if (comparableScale) {
            leftDrawW = safeWL
            leftDrawH = safeHL
            rightDrawW = safeWR
            rightDrawH = safeHR
            canonW = max(safeWL, safeWR)
            canonH = max(safeHL, safeHR)
        } else {
            val targetH = max(safeHL, safeHR)
            leftDrawH = targetH
            leftDrawW = (safeWL.toFloat() * targetH / safeHL.toFloat()).roundToInt().coerceAtLeast(1)
            rightDrawH = targetH
            rightDrawW = (safeWR.toFloat() * targetH / safeHR.toFloat()).roundToInt().coerceAtLeast(1)
            canonW = max(leftDrawW, rightDrawW)
            canonH = targetH
        }

        val avgContentH = (leftDrawH * rL + rightDrawH * rR) * 0.5f
        val effectiveRatio = (avgContentH / canonH.toFloat()).coerceIn(0.25f, 1f)
        return PairHarmonizationPlan(
            needsRewrite = true,
            canonW = canonW,
            canonH = canonH,
            leftDrawW = leftDrawW,
            leftDrawH = leftDrawH,
            rightDrawW = rightDrawW,
            rightDrawH = rightDrawH,
            effectiveVerticalRatio = effectiveRatio
        )
    }

    /**
     * Decodes PNG / JPG / WebP / BMP / HEIC URIs safely using Android 10+ ImageDecoder
     * with bounded memory sampling up to [maxDimension].
     */
    suspend fun decodeUri(
        context: Context,
        uri: Uri,
        maxDimension: Int = 2048
    ): Bitmap = withContext(Dispatchers.IO) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            val w = info.size.width
            val h = info.size.height
            val longest = max(w, h)
            if (longest > maxDimension && maxDimension > 0) {
                val ratio = maxDimension.toFloat() / longest.toFloat()
                decoder.setTargetSize(
                    (w * ratio).toInt().coerceAtLeast(1),
                    (h * ratio).toInt().coerceAtLeast(1)
                )
            }
        }
    }

    /**
     * Real-time artwork boundary & vertical-span measurement:
     * 1. When outer transparent margin exists and [trimTransparent] is true, strips empty outer rows/cols tight
     *    to non-transparent artwork pixels (a > 2) so actual height equals exact image height (ratio = 1.0)
     *    while keeping true non-square proportions without forced square padding or clipping.
     * 2. When image has opaque solid outer border (e.g. white paper JPG or background kept), measures the
     *    inner non-background eye dot vertical span and records [verticalContentRatio] so printing can scale
     *    to match the user's exact millimeter height.
     */
    fun measureAndTrimArtwork(
        source: Bitmap,
        trimTransparent: Boolean = true
    ): MeasuredArtworkBitmap {
        val w = source.width.coerceAtLeast(1)
        val h = source.height.coerceAtLeast(1)
        if (w <= 2 || h <= 2) {
            return MeasuredArtworkBitmap(source, w, h, 1f, shouldRecycle = false)
        }

        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        var transparentCount = 0
        for (p in pixels) {
            if (((p ushr 24) and 0xFF) <= 4) transparentCount++
        }

        val hasAlphaMargin = transparentCount >= w * h * 0.02f
        if (hasAlphaMargin) {
            val bounds = computeAlphaContentBounds(pixels, w, h)
            if (bounds != null) {
                val artW = (bounds.maxX - bounds.minX + 1).coerceAtLeast(1)
                val artH = (bounds.maxY - bounds.minY + 1).coerceAtLeast(1)
                return if (trimTransparent) {
                    if (artW == w && artH == h) {
                        MeasuredArtworkBitmap(source, w, h, 1f, shouldRecycle = false)
                    } else {
                        val trimmed = Bitmap.createBitmap(source, bounds.minX, bounds.minY, artW, artH)
                        MeasuredArtworkBitmap(trimmed, artW, artH, 1f, shouldRecycle = true)
                    }
                } else {
                    val vRatio = (artH.toFloat() / h.toFloat()).coerceIn(0.25f, 1f)
                    MeasuredArtworkBitmap(source, w, h, vRatio, shouldRecycle = false)
                }
            }
        }

        if (trimTransparent) {
            val opaqueTrim = computeUniformOpaqueContentBounds(pixels, w, h)
            if (opaqueTrim != null) {
                val b = opaqueTrim.first
                val artW = (b.maxX - b.minX + 1).coerceAtLeast(1)
                val artH = (b.maxY - b.minY + 1).coerceAtLeast(1)
                val minSideW = max(8, (w * 0.2f).toInt())
                val minSideH = max(8, (h * 0.2f).toInt())
                if (artW >= minSideW && artH >= minSideH && (artW < w * 0.98f || artH < h * 0.98f)) {
                    val trimmed = Bitmap.createBitmap(source, b.minX, b.minY, artW, artH)
                    return MeasuredArtworkBitmap(trimmed, artW, artH, 1f, shouldRecycle = true)
                }
            }
        }

        // Opaque border canvas: sample 8 border anchors to measure actual inner eye/dot vertical height
        val anchors = intArrayOf(
            pixels[0], pixels[w - 1], pixels[(h - 1) * w], pixels[h * w - 1],
            pixels[w / 2], pixels[(h - 1) * w + w / 2], pixels[(h / 2) * w], pixels[(h / 2) * w + w - 1]
        )
        val rs = IntArray(8); val gs = IntArray(8); val bs = IntArray(8)
        for (i in 0 until 8) {
            rs[i] = (anchors[i] ushr 16) and 0xFF
            gs[i] = (anchors[i] ushr 8) and 0xFF
            bs[i] = anchors[i] and 0xFF
        }
        rs.sort(); gs.sort(); bs.sort()
        val bgR = rs[4]; val bgG = gs[4]; val bgB = bs[4]

        var oMinY = h
        var oMaxY = -1
        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) {
                val argb = pixels[off + x]
                val a = (argb ushr 24) and 0xFF
                if (a <= 4) continue
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val diff = max(abs(r - bgR), max(abs(g - bgG), abs(b - bgB)))
                if (diff > 14) {
                    if (y < oMinY) oMinY = y
                    if (y > oMaxY) oMaxY = y
                }
            }
        }
        val innerRatio = if (oMaxY > oMinY) {
            ((oMaxY - oMinY + 1).toFloat() / h.toFloat()).coerceIn(0.25f, 1f)
        } else {
            1f
        }
        return MeasuredArtworkBitmap(source, w, h, innerRatio, shouldRecycle = false)
    }

    suspend fun harmonizePairedBitmapsInPlace(
        leftFile: File,
        rightFile: File,
        leftVerticalRatio: Float = 1f,
        rightVerticalRatio: Float = 1f
    ): ExistingArtworkMeasurement? = withContext(Dispatchers.IO) {
        if (!leftFile.exists() || !rightFile.exists()) return@withContext null

        fun readBounds(file: File): Pair<Int, Int>? {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            return if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
        }

        val (wL, hL) = readBounds(leftFile) ?: return@withContext null
        val (wR, hR) = readBounds(rightFile) ?: return@withContext null
        val plan = computePairHarmonizationPlan(wL, hL, leftVerticalRatio, wR, hR, rightVerticalRatio)
        if (!plan.needsRewrite) {
            return@withContext ExistingArtworkMeasurement(plan.canonW, plan.canonH, plan.effectiveVerticalRatio)
        }

        suspend fun rewriteSide(file: File, drawW: Int, drawH: Int) {
            if (file.length() <= 0L) return
            val src = decodeFileBounded(file.absolutePath, maxDimension = 2048) ?: return
            val canvasBmp = Bitmap.createBitmap(plan.canonW, plan.canonH, Bitmap.Config.ARGB_8888)
            try {
                val sw = src.width.coerceAtLeast(1)
                val sh = src.height.coerceAtLeast(1)
                val corners = intArrayOf(
                    src.getPixel(0, 0),
                    src.getPixel(sw - 1, 0),
                    src.getPixel(0, sh - 1),
                    src.getPixel(sw - 1, sh - 1)
                )
                val transparentCorners = corners.count { ((it ushr 24) and 0xFF) <= 12 }
                val canvas = Canvas(canvasBmp)
                if (transparentCorners < 2) {
                    val cr = corners.map { (it ushr 16) and 0xFF }.sorted()[2]
                    val cg = corners.map { (it ushr 8) and 0xFF }.sorted()[2]
                    val cb = corners.map { it and 0xFF }.sorted()[2]
                    canvas.drawColor((0xFF shl 24) or (cr shl 16) or (cg shl 8) or cb)
                }
                val dstRect = RectF(
                    (plan.canonW - drawW) * 0.5f,
                    (plan.canonH - drawH) * 0.5f,
                    (plan.canonW + drawW) * 0.5f,
                    (plan.canonH + drawH) * 0.5f
                )
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(src, null, dstRect, paint)
                saveBitmapAsPng(canvasBmp, file)
            } finally {
                if (!src.isRecycled) src.recycle()
                if (!canvasBmp.isRecycled) canvasBmp.recycle()
            }
        }

        rewriteSide(leftFile, plan.leftDrawW, plan.leftDrawH)
        rewriteSide(rightFile, plan.rightDrawW, plan.rightDrawH)
        ExistingArtworkMeasurement(plan.canonW, plan.canonH, plan.effectiveVerticalRatio)
    }

    suspend fun measureExistingFile(filePath: String): ExistingArtworkMeasurement? = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists()) return@withContext null
        val bmp = decodeFileBounded(file.absolutePath, maxDimension = 1800) ?: return@withContext null
        val measured = measureAndTrimArtwork(bmp, trimTransparent = false)
        val res = ExistingArtworkMeasurement(
            widthPx = bmp.width.coerceAtLeast(1),
            heightPx = bmp.height.coerceAtLeast(1),
            verticalContentRatio = measured.verticalContentRatio
        )
        if (measured.shouldRecycle && measured.bitmap !== bmp) measured.bitmap.recycle()
        bmp.recycle()
        res
    }

    /**
     * Decodes a local image file with automatic [BitmapFactory.Options.inSampleSize] downsampling
     * so ultra-high-megapixel camera photos cannot trigger OOM.
     */
    fun decodeFileBounded(filePath: String, maxDimension: Int = 1800): Bitmap? {
        if (filePath.isBlank()) return null
        val file = File(filePath)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) {
            return BitmapFactory.decodeFile(file.absolutePath)
        }
        var sample = 1
        while (max(w / (sample * 2), h / (sample * 2)) >= maxDimension.coerceAtLeast(256)) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    suspend fun saveBitmapAsPng(bitmap: Bitmap, destFile: File): File = withContext(Dispatchers.IO) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            throw IllegalStateException("源位图已释放或尺寸无效，无法写入 PNG")
        }
        destFile.parentFile?.mkdirs()
        val ok = FileOutputStream(destFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos).also {
                fos.flush()
            }
        }
        if (!ok || !destFile.exists() || destFile.length() <= 0L) {
            if (destFile.exists()) destFile.delete()
            AppRuntimeDiagnostics.logError(
                "PNG_WRITE",
                "saveBitmapAsPng 写入失败: target=${destFile.name}, ok=$ok, len=${destFile.length()}"
            )
            throw IOException("系统 PNG 编码写入失败，请检查剩余存储空间是否充足")
        }
        destFile
    }
}
