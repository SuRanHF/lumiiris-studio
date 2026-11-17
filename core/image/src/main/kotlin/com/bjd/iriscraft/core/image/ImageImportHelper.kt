package com.bjd.iriscraft.core.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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

object ImageImportHelper {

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
        var tMinX = w
        var tMaxX = -1
        var tMinY = h
        var tMaxY = -1

        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) {
                val a = (pixels[off + x] ushr 24) and 0xFF
                if (a <= 4) {
                    transparentCount++
                } else {
                    if (x < tMinX) tMinX = x
                    if (x > tMaxX) tMaxX = x
                    if (y < tMinY) tMinY = y
                    if (y > tMaxY) tMaxY = y
                }
            }
        }

        val hasAlphaMargin = transparentCount >= w * h * 0.02f && tMaxX >= tMinX && tMaxY >= tMinY
        if (hasAlphaMargin) {
            if (trimTransparent) {
                val artW = (tMaxX - tMinX + 1).coerceAtLeast(1)
                val artH = (tMaxY - tMinY + 1).coerceAtLeast(1)
                if (artW == w && artH == h) {
                    return MeasuredArtworkBitmap(source, w, h, 1f, shouldRecycle = false)
                }
                val trimmed = Bitmap.createBitmap(source, tMinX, tMinY, artW, artH)
                return MeasuredArtworkBitmap(trimmed, artW, artH, 1f, shouldRecycle = true)
            } else {
                val artH = (tMaxY - tMinY + 1).coerceAtLeast(1)
                val vRatio = (artH.toFloat() / h.toFloat()).coerceIn(0.25f, 1f)
                return MeasuredArtworkBitmap(source, w, h, vRatio, shouldRecycle = false)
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

    suspend fun measureExistingFile(filePath: String): ExistingArtworkMeasurement? = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists()) return@withContext null
        val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext null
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

    suspend fun saveBitmapAsPng(bitmap: Bitmap, destFile: File): File = withContext(Dispatchers.IO) {
        destFile.parentFile?.mkdirs()
        FileOutputStream(destFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        destFile
    }
}
