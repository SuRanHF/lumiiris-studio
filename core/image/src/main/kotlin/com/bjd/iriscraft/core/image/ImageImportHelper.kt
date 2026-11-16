package com.bjd.iriscraft.core.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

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

    suspend fun saveBitmapAsPng(bitmap: Bitmap, destFile: File): File = withContext(Dispatchers.IO) {
        destFile.parentFile?.mkdirs()
        FileOutputStream(destFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        destFile
    }
}
