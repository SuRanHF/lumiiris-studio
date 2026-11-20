package com.bjd.iriscraft.core.image

import com.bjd.iriscraft.core.model.NormalizedPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DollHeadExactCutoutTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun drawClayHead(
        pixels: IntArray,
        imgW: Int,
        cx: Int,
        cy: Int,
        headRx: Int,
        headRy: Int,
        isFront: Boolean
    ) {
        val skin = argb(226, 226, 226)
        val crease = argb(72, 72, 72)
        val socket = argb(166, 166, 166)
        val lip = argb(120, 120, 120)

        for (y in (cy - headRy).coerceAtLeast(0)..(cy + headRy).coerceAtMost(pixels.size / imgW - 1)) {
            for (x in (cx - headRx).coerceAtLeast(0)..(cx + headRx).coerceAtMost(imgW - 1)) {
                val dx = (x - cx).toFloat() / headRx
                val dy = (y - cy).toFloat() / headRy
                if (dx * dx + dy * dy <= 1f) {
                    pixels[y * imgW + x] = skin
                }
            }
        }

        fun paintAlmondEye(ex: Int, ey: Int, rx: Int, ry: Int) {
            for (y in (ey - ry - 3)..(ey + ry + 3)) {
                for (x in (ex - rx - 3)..(ex + rx + 3)) {
                    if (x < 0 || x >= imgW || y < 0 || y * imgW >= pixels.size) continue
                    val nx = (x - ex).toFloat() / rx
                    val upperLim = -(1f - nx * nx * 0.85f) * 0.9f
                    val lowerLim = (1f - nx * nx * 0.85f) * 0.9f
                    val ny = (y - ey).toFloat() / ry
                    if (abs(nx) <= 1.0f && ny in upperLim..lowerLim) {
                        pixels[y * imgW + x] = if (ny < upperLim + 0.22f) crease else socket
                    }
                }
            }
        }

        val eyeY = cy - (headRy * 0.08f).toInt()
        val eyeRx = (headRx * 0.16f).toInt().coerceAtLeast(8)
        val eyeRy = (headRy * 0.09f).toInt().coerceAtLeast(5)
        if (isFront) {
            val offset = (headRx * 0.34f).toInt()
            paintAlmondEye(cx - offset, eyeY, eyeRx, eyeRy)
            paintAlmondEye(cx + offset, eyeY, eyeRx, eyeRy)
            // Tiny sculpted lip shadow
            for (x in (cx - eyeRx / 2)..(cx + eyeRx / 2)) {
                val ly = cy + (headRy * 0.45f).toInt()
                if (ly in 0 until pixels.size / imgW) {
                    pixels[ly * imgW + x] = lip
                }
            }
        } else {
            // Off-center single side profile eye
            paintAlmondEye(cx - (headRx * 0.52f).toInt(), eyeY, (eyeRx * 0.65f).toInt(), eyeRy)
        }
    }

    @Test
    fun autoCropFrontDollHeadPixels_splitsCollageAndMaximizesFrontHead() {
        val w = 360
        val h = 440
        val white = argb(252, 252, 252)
        val darkStudio = argb(48, 48, 48)
        val pixels = IntArray(w * h) { darkStudio }

        // Outer 10px white margin around whole collage
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (x < 10 || x >= w - 10 || y < 8 || y >= h - 8) {
                    pixels[y * w + x] = white
                }
            }
        }
        // Horizontal white divider across y = 250..253
        for (y in 250..253) {
            for (x in 10 until w - 10) pixels[y * w + x] = white
        }
        // Vertical white divider in bottom half across x = 179..181
        for (y in 254 until h - 8) {
            for (x in 179..181) pixels[y * w + x] = white
        }

        // Top panel: centered front head (with generous dark padding on left & right)
        drawClayHead(pixels, w, cx = 180, cy = 128, headRx = 72, headRy = 86, isFront = true)
        // Bottom-left panel: side profile
        drawClayHead(pixels, w, cx = 92, cy = 345, headRx = 56, headRy = 68, isFront = false)
        // Bottom-right panel: off-center small head + bright corner watermark block
        drawClayHead(pixels, w, cx = 278, cy = 345, headRx = 52, headRy = 64, isFront = false)
        for (y in 405 until 422) {
            for (x in 295 until 340) pixels[y * w + x] = argb(210, 210, 210)
        }

        val res = DollHeadSocketAnalyzer.autoCropFrontDollHeadPixels(pixels, w, h)
        assertTrue("Expected collage to be auto-cropped", res.wasCropped)
        // Should zoom tightly around the front head (~144x172 + 3.5% padding)
        assertTrue("Cropped width (${res.width}) should be tight (< 200)", res.width in 135..200)
        assertTrue("Cropped height (${res.height}) should be tight (< 225)", res.height in 155..225)
        assertTrue("Front head should sit in top panel", res.sourceCropY < 50)
    }

    @Test
    fun extractExactEyeSocketsPixels_hugsAlmondClayBoundaryWithoutLeaking() {
        val w = 240
        val h = 240
        val darkStudio = argb(48, 48, 48)
        val pixels = IntArray(w * h) { darkStudio }
        drawClayHead(pixels, w, cx = 120, cy = 120, headRx = 92, headRy = 104, isFront = true)

        val trueSocketMask = IntArray(w * h) { i ->
            val r = (pixels[i] ushr 16) and 0xFF
            if (r == 166 || r == 72) 255 else 0
        }

        // Coarse deliberately rough & slightly shifted seed contours
        fun coarseBoxContour(cxNorm: Float, cyNorm: Float): List<NormalizedPoint> = listOf(
            NormalizedPoint(cxNorm - 0.13f, cyNorm - 0.05f),
            NormalizedPoint(cxNorm + 0.13f, cyNorm - 0.05f),
            NormalizedPoint(cxNorm + 0.13f, cyNorm + 0.05f),
            NormalizedPoint(cxNorm - 0.13f, cyNorm + 0.05f)
        )

        val eyeYNorm = (120f - 104f * 0.08f) / h
        val leftXNorm = (120f - 92f * 0.34f) / w
        val rightXNorm = (120f + 92f * 0.34f) / w

        val extracted = DollHeadSocketAnalyzer.extractExactEyeSocketsPixels(
            headPixels = pixels,
            w = w,
            h = h,
            seedLeftContour = coarseBoxContour(leftXNorm + 0.01f, eyeYNorm - 0.005f),
            seedRightContour = coarseBoxContour(rightXNorm - 0.01f, eyeYNorm + 0.005f)
        )

        assertEquals(2, extracted.socketCount)
        var inter = 0
        var union = 0
        for (i in 0 until w * h) {
            val pred = extracted.baseAlphaMask[i] >= 128
            val gt = trueSocketMask[i] >= 128
            if (pred && gt) inter++
            if (pred || gt) union++
        }
        val iou = if (union == 0) 0f else inter.toFloat() / union.toFloat()
        assertTrue("Expected high IoU (>= 0.85) against exact almond clay socket, got $iou", iou >= 0.85f)
    }

    @Test
    fun applyDistanceExpandAndFeatherPixels_zeroPreservesExactAndSlidersScaleUniformly() {
        val w = 120
        val h = 120
        val base = IntArray(w * h)
        for (y in 45..70) {
            for (x in 25..45) base[y * w + x] = 255
            for (x in 75..95) base[y * w + x] = 255
        }

        val exact = DollHeadSocketAnalyzer.applyDistanceExpandAndFeatherPixels(base, w, h, expandRatio = 0f, featherRatio = 0f)
        assertTrue("expand=0,feather=0 should be identical", base.contentEquals(exact))

        val eroded = DollHeadSocketAnalyzer.applyDistanceExpandAndFeatherPixels(base, w, h, expandRatio = -0.10f, featherRatio = 0f)
        val expanded = DollHeadSocketAnalyzer.applyDistanceExpandAndFeatherPixels(base, w, h, expandRatio = 0.12f, featherRatio = 0f)
        val feathered = DollHeadSocketAnalyzer.applyDistanceExpandAndFeatherPixels(base, w, h, expandRatio = 0f, featherRatio = 0.14f)

        val baseCount = base.count { it >= 128 }
        val erodedCount = eroded.count { it >= 128 }
        val expandedCount = expanded.count { it >= 128 }
        val softEdgeCount = feathered.count { it in 1..254 }

        assertTrue("Negative expand ($erodedCount) must be smaller than base ($baseCount)", erodedCount in 10 until baseCount)
        assertTrue("Positive expand ($expandedCount) must be larger than base ($baseCount)", expandedCount > baseCount)
        assertNotNull(softEdgeCount)
        assertTrue("Feathering must produce smooth partial-alpha rim ($softEdgeCount)", softEdgeCount > 40)
    }

    @Test
    fun extractExactEyeSocketsPixels_producesSmoothSubpixelMatteWithoutStairsteps() {
        val w = 720
        val h = 720
        val pixels = IntArray(w * h) { argb(46, 46, 46) }
        val cx = 360
        val cy = 360
        val headRx = 260f
        val headRy = 290f

        val eyeY = cy - 20f
        val leftEyeX = cx - 96f
        val rightEyeX = cx + 96f
        val eyeRx = 54f
        val eyeRy = 28f
        val trueMask = BooleanArray(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val hdx = (x - cx) / headRx
                val hdy = (y - cy) / headRy
                if (hdx * hdx + hdy * hdy > 1f) continue

                // Realistic sculpt lighting gradient: darker at temples (x edges), brighter down cheeks (+y)
                val templeShade = abs(hdx) * 44f
                val cheekLift = (hdy * 18f).coerceIn(-12f, 16f)
                val skinVal = (232f - templeShade + cheekLift).toInt().coerceIn(176, 245)

                // Check smooth almond distance against either eye
                val lex = (x - leftEyeX) / eyeRx
                val rex = (x - rightEyeX) / eyeRx
                val ex = if (abs(lex) < abs(rex)) lex else rex
                val ey = (y - eyeY) / eyeRy
                val lim = if (abs(ex) < 1f) (1f - ex * ex * 0.85f) * 0.92f else -1f
                if (lim > 0f) {
                    val margin = lim - abs(ey)
                    if (margin > -0.08f) {
                        val isCrease = ey < -lim + 0.20f
                        val targetVal = if (isCrease) 76 else 164
                        // 2px anti-aliased transition at eye border
                        val cov = ((margin + 0.04f) / 0.08f).coerceIn(0f, 1f)
                        val v = (skinVal * (1f - cov) + targetVal * cov).toInt().coerceIn(0, 255)
                        pixels[y * w + x] = argb(v, v, v)
                        if (cov >= 0.5f) trueMask[y * w + x] = true
                        continue
                    }
                }
                pixels[y * w + x] = argb(skinVal, skinVal, skinVal)
            }
        }

        val leftSeeds = listOf(
            NormalizedPoint((leftEyeX - eyeRx * 0.85f) / w, (eyeY - eyeRy * 0.8f) / h),
            NormalizedPoint((leftEyeX + eyeRx * 0.85f) / w, (eyeY - eyeRy * 0.8f) / h),
            NormalizedPoint((leftEyeX + eyeRx * 0.85f) / w, (eyeY + eyeRy * 0.8f) / h),
            NormalizedPoint((leftEyeX - eyeRx * 0.85f) / w, (eyeY + eyeRy * 0.8f) / h)
        )
        val rightSeeds = listOf(
            NormalizedPoint((rightEyeX - eyeRx * 0.85f) / w, (eyeY - eyeRy * 0.8f) / h),
            NormalizedPoint((rightEyeX + eyeRx * 0.85f) / w, (eyeY - eyeRy * 0.8f) / h),
            NormalizedPoint((rightEyeX + eyeRx * 0.85f) / w, (eyeY + eyeRy * 0.8f) / h),
            NormalizedPoint((rightEyeX - eyeRx * 0.85f) / w, (eyeY + eyeRy * 0.8f) / h)
        )

        val res = DollHeadSocketAnalyzer.extractExactEyeSocketsPixels(pixels, w, h, leftSeeds, rightSeeds)
        assertEquals(2, res.socketCount)

        var inter = 0
        var union = 0
        var partialAlphaCount = 0
        for (i in 0 until w * h) {
            val a = res.baseAlphaMask[i]
            if (a in 1..254) partialAlphaCount++
            val pred = a >= 128
            val gt = trueMask[i]
            if (pred && gt) inter++
            if (pred || gt) union++
        }
        val iou = if (union == 0) 0f else inter.toFloat() / union.toFloat()
        assertTrue("Expected HD IoU >= 0.88 on AA clay gradient head, got $iou", iou >= 0.88f)
        assertTrue("Expected rich sub-pixel partial alpha rim (>120 px), got $partialAlphaCount", partialAlphaCount > 120)
    }

    @Test
    fun extractExactEyeSocketsPixels_paintedMakeupEyePreservesEyelashesAndEyeshadow() {
        val w = 480
        val h = 480
        val warmSkin = argb(232, 198, 174)
        val eyeshadow = argb(214, 152, 150)
        val lash = argb(32, 24, 26)
        val sclera = argb(245, 245, 248)
        val iris = argb(42, 118, 196)
        val pupil = argb(18, 18, 22)
        val catchlight = argb(254, 254, 255)

        val pixels = IntArray(w * h) { argb(245, 242, 240) }
        val cx = 240
        val cy = 240
        for (y in 40..440) {
            for (x in 70..410) {
                val dx = (x - cx) / 170f
                val dy = (y - cy) / 200f
                if (dx * dx + dy * dy <= 1f) pixels[y * w + x] = warmSkin
            }
        }

        val trueOpenMask = BooleanArray(w * h)
        val eyeY = 225f
        val leftX = 172f
        val rightX = 308f
        val rx = 38f
        val ry = 20f

        for (ex in listOf(leftX, rightX)) {
            for (y in 180..270) {
                for (x in (ex - 55).toInt()..(ex + 55).toInt()) {
                    val nx = (x - ex) / rx
                    val ny = (y - eyeY) / ry
                    val r2 = nx * nx + ny * ny
                    val lim = if (abs(nx) < 1f) (1f - nx * nx * 0.82f) * 0.92f else -1f
                    // Eyeshadow halo directly above upper lid (should NOT be cut out)
                    if (abs(nx) < 1.15f && ny in -1.7f..-lim - 0.14f) {
                        pixels[y * w + x] = eyeshadow
                    }
                    // Painted outer upper eyelash curve (should stay intact as head border)
                    if (lim > 0f && ny in (-lim - 0.14f)..-lim) {
                        pixels[y * w + x] = lash
                    }
                    // Actual eye opening (sclera + colorful iris + dark pupil + bright catchlight)
                    if (lim > 0f && abs(ny) <= lim) {
                        trueOpenMask[y * w + x] = true
                        val dxPx = x - ex
                        val dyPx = y - eyeY
                        val distPx = kotlin.math.sqrt(dxPx * dxPx + dyPx * dyPx)
                        val irisR = ry * 0.78f
                        pixels[y * w + x] = when {
                            (dxPx + 4f) * (dxPx + 4f) + (dyPx + 4f) * (dyPx + 4f) <= 9f -> catchlight
                            distPx <= irisR * 0.42f -> pupil
                            distPx <= irisR -> iris
                            else -> sclera
                        }
                    } else if (r2 > 1.25f) {
                        // no-op
                    }
                }
            }
        }

        val lSeed = listOf(
            NormalizedPoint((leftX - rx * 0.9f) / w, (eyeY - ry * 0.8f) / h),
            NormalizedPoint((leftX + rx * 0.9f) / w, (eyeY - ry * 0.8f) / h),
            NormalizedPoint((leftX + rx * 0.9f) / w, (eyeY + ry * 0.8f) / h),
            NormalizedPoint((leftX - rx * 0.9f) / w, (eyeY + ry * 0.8f) / h)
        )
        val rSeed = listOf(
            NormalizedPoint((rightX - rx * 0.9f) / w, (eyeY - ry * 0.8f) / h),
            NormalizedPoint((rightX + rx * 0.9f) / w, (eyeY - ry * 0.8f) / h),
            NormalizedPoint((rightX + rx * 0.9f) / w, (eyeY + ry * 0.8f) / h),
            NormalizedPoint((rightX - rx * 0.9f) / w, (eyeY + ry * 0.8f) / h)
        )

        val res = DollHeadSocketAnalyzer.extractExactEyeSocketsPixels(pixels, w, h, lSeed, rSeed)
        assertEquals(2, res.socketCount)

        // Verify interior catchlight dot was kept solidly inside mask (not left as an empty hole)
        val catchAlpha = res.baseAlphaMask[(eyeY.toInt() - 4) * w + (leftX.toInt() - 4)]
        assertTrue("Interior catchlight hole should be filled (>= 200), got $catchAlpha", catchAlpha >= 200)

        // Verify outer eyeshadow above upper eyelash was NOT eaten into cutout mask
        val shadowAlpha = res.baseAlphaMask[(eyeY - ry * 1.35f).toInt() * w + leftX.toInt()]
        assertTrue("Outer eyeshadow above lid should stay unmasked (< 64), got $shadowAlpha", shadowAlpha < 64)

        var inter = 0
        var union = 0
        for (i in 0 until w * h) {
            val pred = res.baseAlphaMask[i] >= 128
            val gt = trueOpenMask[i]
            if (pred && gt) inter++
            if (pred || gt) union++
        }
        val iou = if (union == 0) 0f else inter.toFloat() / union.toFloat()
        assertTrue("Expected painted makeup eye IoU >= 0.78, got $iou", iou >= 0.78f)
    }

    @Test
    fun decontaminateSocketRimPixels_removesLowerLidOutlineAndPreservesDarkLashes() {
        val w = 120
        val h = 120
        val skin = argb(240, 240, 240)
        val socket = argb(152, 152, 152)
        val pixels = IntArray(w * h) { skin }
        val mask = IntArray(w * h)

        // Clay eye opening across x in 30..90, y in 42..72 with 3px AA transition along lower lid
        for (y in 42..72) {
            for (x in 30..90) {
                mask[y * w + x] = 255
                pixels[y * w + x] = socket
            }
        }
        // Lower-lid AA rim: y=73 (207 -> 163), y=74 (97 -> 196), y=75 (23 -> 225)
        val rimSpecs = listOf(73 to (207 to 163), 74 to (97 to 196), 75 to (23 to 225))
        for ((ry, spec) in rimSpecs) {
            val (ma, lum) = spec
            val c = argb(lum, lum, lum)
            for (x in 30..90) {
                mask[ry * w + x] = ma
                pixels[ry * w + x] = c
            }
        }

        val probeX = 60
        var minBefore = 255
        for (y in 70..78) {
            val mf = mask[y * w + probeX] / 255f
            val pl = pixels[y * w + probeX] and 0xFF
            val comp = kotlin.math.round(pl * (1f - mf) + 245f * mf).toInt()
            if (comp < minBefore) minBefore = comp
        }
        assertTrue("Baseline composited lower lid should show dark grey valley <= 218, was $minBefore", minBefore <= 218)

        val cleaned = DollHeadSocketAnalyzer.decontaminateSocketRimPixels(pixels, w, h, mask)
        var minAfter = 255
        for (y in 70..78) {
            val mf = mask[y * w + probeX] / 255f
            val cl = cleaned[y * w + probeX] and 0xFF
            val comp = kotlin.math.round(cl * (1f - mf) + 245f * mf).toInt()
            if (comp < minAfter) minAfter = comp
        }
        assertTrue("Decontaminated lower lid should eliminate outline valley (min >= 237), got $minAfter", minAfter >= 237)

        // Second check: painted eye with white sclera inside, warm skin outside, and dark upper lash (28) on rim
        val warmSkin = argb(228, 200, 178)
        val whiteSclera = argb(245, 245, 248)
        val lash = argb(28, 24, 26)
        val lashPixels = IntArray(w * h) { warmSkin }
        val lashMask = IntArray(w * h)
        for (y in 50..80) {
            for (x in 30..90) {
                lashMask[y * w + x] = 255
                lashPixels[y * w + x] = whiteSclera
            }
        }
        for (x in 30..90) {
            lashMask[49 * w + x] = 110
            lashPixels[49 * w + x] = lash
            lashMask[48 * w + x] = 0
            lashPixels[48 * w + x] = lash
        }
        val cleanedLash = DollHeadSocketAnalyzer.decontaminateSocketRimPixels(lashPixels, w, h, lashMask)
        val c49 = cleanedLash[49 * w + probeX]
        val luma49 = 0.299f * ((c49 ushr 16) and 0xFF) + 0.587f * ((c49 ushr 8) and 0xFF) + 0.114f * (c49 and 0xFF)
        assertTrue("Dark upper eyelash (y=49) must stay dark (< 65), got $luma49", luma49 < 65f)
    }

    @Test
    fun buildSocketCastShadowPixels_castsUpperShadowWithoutDarkeningLowerLid() {
        val w = 160
        val h = 120
        val mask = IntArray(w * h)
        for (y in 30..90) {
            for (x in 40..120) {
                mask[y * w + x] = 255
            }
        }
        val shadow = DollHeadSocketAnalyzer.buildSocketCastShadowPixels(
            maskAlpha = mask,
            w = w,
            h = h,
            intensity = 0.70f,
            avgHalfHeightNorm = 0.25f
        )
        val upperAlpha = (shadow[35 * w + 80] ushr 24) and 0xFF
        assertTrue("Upper eyelid interior (y=35) must keep strong shadow (>= 25), got $upperAlpha", upperAlpha >= 25)
        for (y in 82..89) {
            val lowerAlpha = (shadow[y * w + 80] ushr 24) and 0xFF
            assertEquals("Lower eyelid rim (y=$y) must have zero dark border shadow", 0, lowerAlpha)
        }
    }

    @Test
    fun extractExactEyeSocketsPixels_recoversFullLowerSocketFromCompressedUpperShiftedSeed() {
        val w = 720
        val h = 720
        val skin = argb(236, 236, 236)
        val socket = argb(154, 154, 154)
        val crease = argb(68, 68, 68)
        val pixels = IntArray(w * h) { argb(44, 44, 44) }
        val cx = 360f
        val cy = 360f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val hdx = (x - cx) / 260f
                val hdy = (y - cy) / 290f
                if (hdx * hdx + hdy * hdy <= 1f) pixels[y * w + x] = skin
            }
        }

        val trueMask = BooleanArray(w * h)
        val eyeY = 380f
        val leftX = 240f
        val rightX = 480f
        val rx = 74f
        val ry = 38f
        for (ex in listOf(leftX, rightX)) {
            for (y in (eyeY - ry - 4).toInt()..(eyeY + ry + 4).toInt()) {
                for (x in (ex - rx - 4).toInt()..(ex + rx + 4).toInt()) {
                    val nx = (x - ex) / rx
                    val ny = (y - eyeY) / ry
                    val lim = if (abs(nx) < 1f) (1f - nx * nx * 0.85f) * 0.94f else -1f
                    if (lim > 0f && abs(ny) <= lim) {
                        trueMask[y * w + x] = true
                        pixels[y * w + x] = if (ny < -lim + 0.16f) crease else socket
                    }
                }
            }
        }

        // Compressed human-like seed shifted upward (hh = 0.42 * ry, cy shifted up -0.25 * ry)
        fun compressedSeed(ex: Float): List<NormalizedPoint> {
            val sCy = eyeY - ry * 0.25f
            val sHh = ry * 0.42f
            val sHw = rx * 0.82f
            return listOf(
                NormalizedPoint((ex - sHw) / w, sCy / h),
                NormalizedPoint(ex / w, (sCy - sHh) / h),
                NormalizedPoint((ex + sHw) / w, sCy / h),
                NormalizedPoint(ex / w, (sCy + sHh) / h)
            )
        }

        val res = DollHeadSocketAnalyzer.extractExactEyeSocketsPixels(
            headPixels = pixels,
            w = w,
            h = h,
            seedLeftContour = compressedSeed(leftX),
            seedRightContour = compressedSeed(rightX)
        )
        assertEquals(2, res.socketCount)

        // Verify bottom-most clay socket rows (near eyeY + ry*0.80) are completely cut out (maskA >= 200)
        val botCheckY = (eyeY + ry * 0.78f).toInt()
        val botAlphaL = res.baseAlphaMask[botCheckY * w + leftX.toInt()]
        val botAlphaR = res.baseAlphaMask[botCheckY * w + rightX.toInt()]
        assertTrue("Bottom clay socket left must be fully cut out (>= 200), got $botAlphaL", botAlphaL >= 200)
        assertTrue("Bottom clay socket right must be fully cut out (>= 200), got $botAlphaR", botAlphaR >= 200)

        var inter = 0
        var union = 0
        for (i in 0 until w * h) {
            val pred = res.baseAlphaMask[i] >= 128
            val gt = trueMask[i]
            if (pred && gt) inter++
            if (pred || gt) union++
        }
        val iou = if (union == 0) 0f else inter.toFloat() / union.toFloat()
        assertTrue("Expected full clay socket recovery IoU >= 0.90 even from tight ML Kit seed, got $iou", iou >= 0.90f)
    }
}
