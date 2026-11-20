package com.bjd.iriscraft.core.image

import com.bjd.iriscraft.core.model.NormalizedPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class DollHeadSocketAnalyzerTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun alphaOf(px: Int): Int = (px ushr 24) and 0xFF

    @Test
    fun `stripOuterWhiteMarginAndTrimPixels preserves non-circular tall oval and interior white highlight`() {
        val w = 120
        val h = 160
        val whitePaper = argb(255, 255, 255, 255)
        val darkBlueIris = argb(255, 36, 68, 128)
        val innerHighlight = argb(255, 255, 255, 255)
        val pixels = IntArray(w * h) { whitePaper }

        // Draw a tall vertical non-circular oval (rx=24, ry=46) centered at (60, 80)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - 60f) / 24f
                val dy = (y - 80f) / 46f
                if (dx * dx + dy * dy <= 1f) {
                    pixels[y * w + x] = darkBlueIris
                }
                // Interior white specular catchlight completely surrounded by iris pixels
                val hdx = (x - 52f) / 5f
                val hdy = (y - 68f) / 5f
                if (hdx * hdx + hdy * hdy <= 1f) {
                    pixels[y * w + x] = innerHighlight
                }
            }
        }

        val res = DollHeadSocketAnalyzer.stripOuterWhiteMarginAndTrimPixels(pixels, w, h)

        // Exterior corners stripped & tightly cropped to vertical aspect ratio
        assertTrue("Expected tall non-square aspect height > width, got ${res.width}x${res.height}", res.height > res.width * 1.4f)
        assertTrue("Expected trimmed width around 48..54, got ${res.width}", res.width in 46..56)
        assertTrue("Expected trimmed height around 92..98, got ${res.height}", res.height in 88..100)

        // Corner inside trimmed crop must remain transparent (preserving oval corner cut)
        assertEquals(0, alphaOf(res.pixels[0]))

        // Interior white highlight pixel must remain completely opaque (255), NOT punched out!
        val relHx = 52 - (60 - res.width / 2)
        val relHy = 68 - (80 - res.height / 2)
        val highlightSample = res.pixels[relHy.coerceIn(0, res.height - 1) * res.width + relHx.coerceIn(0, res.width - 1)]
        assertEquals(255, alphaOf(highlightSample))
        assertEquals(255, (highlightSample ushr 16) and 0xFF)
    }

    @Test
    fun `stripOuterWhiteMarginAndTrimPixels preserves existing alpha PNG and trims padding`() {
        val w = 100
        val h = 100
        val transparent = argb(0, 0, 0, 0)
        val pinkEye = argb(255, 228, 120, 160)
        val pixels = IntArray(w * h) { transparent }

        // Heart/capsule shape inside [30..69, 25..74]
        for (y in 25..74) {
            for (x in 30..69) {
                pixels[y * w + x] = pinkEye
            }
        }

        val res = DollHeadSocketAnalyzer.stripOuterWhiteMarginAndTrimPixels(pixels, w, h)
        assertTrue("Width should shrink near 42, got ${res.width}", res.width in 40..44)
        assertTrue("Height should shrink near 52, got ${res.height}", res.height in 50..54)
        assertEquals(255, alphaOf(res.pixels[(res.height / 2) * res.width + (res.width / 2)]))
    }

    @Test
    fun `refineStrokeToEyeSocketPixels grows short brush strokes to full eye sockets without leaking onto skin`() {
        val w = 200
        val h = 150
        val skin = argb(255, 245, 212, 196)
        val irisDark = argb(255, 28, 44, 72)
        val scleraCool = argb(255, 232, 240, 248)
        val glareDot = argb(255, 255, 255, 255)

        val headPixels = IntArray(w * h) { skin }
        val strokeAlpha = IntArray(w * h)
        val existingMask = IntArray(w * h)

        // Two almond eye sockets centered at (64, 75) and (136, 75), rx=22, ry=13
        fun paintEye(cx: Int, cy: Int) {
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val dx = (x - cx) / 22f
                    val dy = (y - cy) / 13f
                    if (dx * dx + dy * dy <= 1f) {
                        val idx = y * w + x
                        headPixels[idx] = if (abs(x - cx) < 10 && abs(y - cy) < 10) irisDark else scleraCool
                        // Enclosed white glare dot inside original eye
                        if ((x - (cx - 4)) * (x - (cx - 4)) + (y - (cy - 3)) * (y - (cy - 3)) <= 9) {
                            headPixels[idx] = glareDot
                        }
                    }
                }
            }
            // Short brush dab covering only the middle of each eye
            for (y in (cy - 4)..(cy + 4)) {
                for (x in (cx - 8)..(cx + 8)) {
                    strokeAlpha[y * w + x] = 255
                }
            }
        }

        paintEye(64, 75)
        paintEye(136, 75)

        val result = DollHeadSocketAnalyzer.refineStrokeToEyeSocketPixels(headPixels, strokeAlpha, existingMask, w, h)

        // Verify glare dot inside eye is filled
        assertTrue("Glare dot inside left eye should be filled", result[72 * w + 60] >= 200)
        // Verify sclera outer corner beyond original brush stroke was expanded into
        assertTrue("Outer corner of left eye sclera should be captured", result[75 * w + 46] >= 180)
        // Verify skin outside eyes was NOT leaked into
        assertEquals("Cheek skin below left eye must remain untouched", 0, result[105 * w + 64])
        assertEquals("Nose bridge skin between eyes must remain untouched", 0, result[75 * w + 100])
        assertEquals("Forehead skin must remain untouched", 0, result[25 * w + 100])
    }

    @Test
    fun `detectEyeSocketsFromAlpha detects two symmetric sockets, single socket, or empty mask`() {
        val w = 200
        val h = 150
        val mask = IntArray(w * h)

        // Empty mask -> 0 sockets
        val empty = DollHeadSocketAnalyzer.detectEyeSocketsFromAlpha(mask, w, h)
        assertEquals(0, empty.count)
        assertNull(empty.left)
        assertNull(empty.right)

        // Left socket only around (60, 72)
        for (y in 60..84) {
            for (x in 40..80) {
                mask[y * w + x] = 255
            }
        }
        val oneLeft = DollHeadSocketAnalyzer.detectEyeSocketsFromAlpha(mask, w, h)
        assertEquals(1, oneLeft.count)
        assertNotNull(oneLeft.left)
        assertNull(oneLeft.right)
        assertEquals(0.30f, oneLeft.left!!.centerX, 0.02f)

        // Add Right socket around (140, 72)
        for (y in 60..84) {
            for (x in 120..160) {
                mask[y * w + x] = 255
            }
        }
        val both = DollHeadSocketAnalyzer.detectEyeSocketsFromAlpha(mask, w, h)
        assertEquals(2, both.count)
        assertNotNull(both.left)
        assertNotNull(both.right)
        assertEquals(0.30f, both.left!!.centerX, 0.02f)
        assertEquals(0.70f, both.right!!.centerX, 0.02f)
    }

    @Test
    fun `buildSocketCastShadowPixels casts strong shadow near top rim and zero outside socket`() {
        val w = 160
        val h = 120
        val mask = IntArray(w * h)
        // Punch an eye socket ellipse centered at (80, 60) rx=28, ry=16
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - 80f) / 28f
                val dy = (y - 60f) / 16f
                if (dx * dx + dy * dy <= 1f) {
                    mask[y * w + x] = 255
                }
            }
        }

        val shadow = DollHeadSocketAnalyzer.buildSocketCastShadowPixels(
            maskAlpha = mask,
            w = w,
            h = h,
            intensity = 0.85f,
            avgHalfHeightNorm = 16f / h
        )

        // Outside the socket must have exact 0 alpha
        assertEquals(0, alphaOf(shadow[10 * w + 10]))
        assertEquals(0, alphaOf(shadow[38 * w + 80]))

        // Just under the upper eyelid (y=47) must have stronger shadow than the lower center (y=68)
        val topRimAlpha = alphaOf(shadow[47 * w + 80])
        val lowerCenterAlpha = alphaOf(shadow[68 * w + 80])
        assertTrue("Expected upper eyelid rim shadow ($topRimAlpha) > lower center ($lowerCenterAlpha)", topRimAlpha > lowerCenterAlpha + 20)
        assertTrue("Expected meaningful upper rim shadow >= 60, got $topRimAlpha", topRimAlpha >= 60)
    }

    @Test
    fun `expandContourAroundCentroid and rasterizeEyeContoursToMaskPixels expand and feather smoothly`() {
        val leftPoly = listOf(
            NormalizedPoint(0.24f, 0.48f),
            NormalizedPoint(0.32f, 0.43f),
            NormalizedPoint(0.40f, 0.48f),
            NormalizedPoint(0.32f, 0.53f)
        )
        val rightPoly = listOf(
            NormalizedPoint(0.60f, 0.48f),
            NormalizedPoint(0.68f, 0.43f),
            NormalizedPoint(0.76f, 0.48f),
            NormalizedPoint(0.68f, 0.53f)
        )

        val expanded = DollHeadSocketAnalyzer.expandContourAroundCentroid(leftPoly, expandRatio = 0.25f)
        assertTrue(expanded[1].y < leftPoly[1].y)
        assertTrue(expanded[3].y > leftPoly[3].y)

        val w = 200
        val h = 150
        val tightMask = DollHeadSocketAnalyzer.rasterizeEyeContoursToMaskPixels(leftPoly, rightPoly, w, h, expandRatio = 0f, featherRatio = 0.08f)
        val grownMask = DollHeadSocketAnalyzer.rasterizeEyeContoursToMaskPixels(leftPoly, rightPoly, w, h, expandRatio = 0.25f, featherRatio = 0.08f)

        assertTrue("Left eye center must be punched out", tightMask[(0.48f * h).toInt() * w + (0.32f * w).toInt()] >= 240)
        assertTrue("Right eye center must be punched out", tightMask[(0.48f * h).toInt() * w + (0.68f * w).toInt()] >= 240)
        assertEquals("Nose bridge must stay intact", 0, tightMask[(0.48f * h).toInt() * w + (0.50f * w).toInt()])
        assertTrue("Expanded contour must cover more pixels than tight contour", grownMask.count { it >= 128 } > tightMask.count { it >= 128 })
    }

    @Test
    fun `autoDetectDollEyeSocketsCvPixels detects symmetric doll eyes automatically without user strokes`() {
        val w = 180
        val h = 180
        val backdrop = argb(255, 245, 245, 248)
        val skin = argb(255, 250, 224, 210)
        val sclera = argb(255, 236, 242, 248)
        val darkIris = argb(255, 32, 46, 76)
        val pixels = IntArray(w * h) { backdrop }

        // Oval doll face centered at (90, 96) rx=62, ry=74
        for (y in 0 until h) {
            for (x in 0 until w) {
                val fx = (x - 90f) / 62f
                val fy = (y - 96f) / 74f
                if (fx * fx + fy * fy <= 1f) {
                    pixels[y * w + x] = skin
                }
            }
        }

        // Two almond eyes at (60, 88) and (120, 88), rx=16, ry=9
        fun paintEye(cx: Float, cy: Float) {
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val dx = (x - cx) / 16f
                    val dy = (y - cy) / 9f
                    if (dx * dx + dy * dy <= 1f) {
                        val isIris = hypot(x - cx, y - cy) <= 7.5f
                        pixels[y * w + x] = if (isIris) darkIris else sclera
                    }
                }
            }
        }
        paintEye(60f, 88f)
        paintEye(120f, 88f)

        val cv = DollHeadSocketAnalyzer.autoDetectDollEyeSocketsCvPixels(pixels, w, h)
        assertNotNull("Expected Tier-2 CV detector to locate both eye sockets", cv)
        assertEquals(60f / w, cv!!.leftSocket.centerX, 0.04f)
        assertEquals(120f / w, cv.rightSocket.centerX, 0.04f)
        assertEquals(88f / h, cv.leftSocket.centerY, 0.04f)
        assertEquals(88f / h, cv.rightSocket.centerY, 0.04f)
        assertTrue(cv.leftContour.size >= 8)
        assertTrue(cv.rightContour.size >= 8)
    }

    @Test
    fun `contourToAnchorBox computes accurate centroid and bounding extents`() {
        val contour = listOf(
            NormalizedPoint(0.22f, 0.50f),
            NormalizedPoint(0.30f, 0.44f),
            NormalizedPoint(0.38f, 0.50f),
            NormalizedPoint(0.30f, 0.56f)
        )
        val box = DollHeadSocketAnalyzer.contourToAnchorBox(contour)
        assertNotNull(box)
        assertEquals(0.30f, box!!.centerX, 0.005f)
        assertEquals(0.50f, box.centerY, 0.005f)
        assertEquals(0.08f, box.halfWidth, 0.005f)
        assertEquals(0.06f, box.halfHeight, 0.005f)
    }
}
