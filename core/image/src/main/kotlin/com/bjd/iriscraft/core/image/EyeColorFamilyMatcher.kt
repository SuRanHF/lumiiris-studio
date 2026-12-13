package com.bjd.iriscraft.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.bjd.iriscraft.core.model.DetectedColorFamilyGroup
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.OuterIrisColorCore
import com.bjd.iriscraft.core.model.OuterIrisFingerprint
import com.bjd.iriscraft.core.model.OuterIrisMatchResult
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

typealias OuterIrisFingerprint = com.bjd.iriscraft.core.model.OuterIrisFingerprint
typealias OuterIrisMatchResult = com.bjd.iriscraft.core.model.OuterIrisMatchResult
typealias DetectedColorFamilyGroup = com.bjd.iriscraft.core.model.DetectedColorFamilyGroup

/**
 * Android bitmap facade over pure-Kotlin [OuterIrisColorCore], matching PC LumiIris
 * `EyeColorFamilyMatcher.cs` 1:1.
 */
object EyeColorFamilyMatcher {

    fun extractFromArgb(
        pixels: IntArray,
        w: Int,
        h: Int,
        boundsLeft: Int = 0,
        boundsTop: Int = 0,
        boundsRight: Int = w,
        boundsBottom: Int = h
    ): OuterIrisFingerprint = OuterIrisColorCore.extractFromArgb(
        pixels, w, h, boundsLeft, boundsTop, boundsRight, boundsBottom
    )

    fun extractFromBitmapFile(path: String?): OuterIrisFingerprint? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 1 || bounds.outHeight <= 1) return null
            var inSample = 1
            while (max(bounds.outWidth / (inSample * 2), bounds.outHeight / (inSample * 2)) >= 192) {
                inSample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = inSample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeFile(path, opts) ?: return null
            val work = if (max(raw.width, raw.height) > 192) {
                val scale = 192f / max(raw.width, raw.height)
                val nw = max(16, (raw.width * scale).roundToInt())
                val nh = max(16, (raw.height * scale).roundToInt())
                Bitmap.createScaledBitmap(raw, nw, nh, true).also {
                    if (it !== raw && !raw.isRecycled) raw.recycle()
                }
            } else {
                raw
            }
            try {
                val px = IntArray(work.width * work.height)
                work.getPixels(px, 0, work.width, 0, 0, work.width, work.height)
                val b = OuterIrisColorCore.findTightVisibleBounds(px, work.width, work.height)
                OuterIrisColorCore.extractFromArgb(px, work.width, work.height, b[0], b[1], b[2], b[3])
            } finally {
                if (!work.isRecycled) work.recycle()
            }
        }.getOrNull()
    }

    fun compare(a: OuterIrisFingerprint, b: OuterIrisFingerprint): OuterIrisMatchResult =
        OuterIrisColorCore.compare(a, b)

    fun isSameColorVariant(
        a: OuterIrisFingerprint,
        b: OuterIrisFingerprint,
        requireDistinctInner: Boolean = false
    ): Boolean = OuterIrisColorCore.isSameColorVariant(a, b, requireDistinctInner)

    fun detectFamiliesAcrossAssets(assets: List<EyeAsset>): List<DetectedColorFamilyGroup> {
        val n = assets.size
        if (n < 2) return emptyList()
        val fps = Array<OuterIrisFingerprint?>(n) { i -> extractFromBitmapFile(assets[i].localBitmapPath) }
        return OuterIrisColorCore.detectFamiliesFromFingerprints(assets, fps)
    }

    fun detectFamiliesFromFingerprints(
        assets: List<EyeAsset>,
        fps: Array<OuterIrisFingerprint?>
    ): List<DetectedColorFamilyGroup> = OuterIrisColorCore.detectFamiliesFromFingerprints(assets, fps)
}
