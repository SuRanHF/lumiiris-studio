package com.bjd.iriscraft.core.psd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class EyeAutoSplitAnalyzerTest {

    private val analyzer = EyeAutoSplitAnalyzer()

    @Test
    fun `detects single eye with detached catchlight sparkle as SINGLE_OR_EMPTY`() {
        val w = 320
        val h = 320
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        drawSyntheticEye(pixels, w, cx = 160, cy = 160, radius = 72, irisColor = 0xFF2E7BE6.toInt(), highlightLeft = true)
        // Detached sparkle 2px outside sclera/iris
        drawFilledCircle(pixels, w, cx = 160 + 75, cy = 160, radius = 3, color = 0xFF88AAFF.toInt())

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(EyeSheetTopology.SINGLE_OR_EMPTY, plan.topology)
        assertEquals(1, plan.regions.size)
        assertEquals(listOf(0), plan.recommendedIndices)
    }

    @Test
    fun `detects 1 symmetric mirrored pair as ONE_PAIR_SYMMETRIC and recommends single base`() {
        val w = 520
        val h = 280
        val pixels = IntArray(w * h) { 0x00000000 } // transparent canvas
        drawSyntheticEye(pixels, w, cx = 140, cy = 140, radius = 70, irisColor = 0xFF3A82F6.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 380, cy = 140, radius = 70, irisColor = 0xFF3A82F6.toInt(), highlightLeft = false)

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(EyeSheetTopology.ONE_PAIR_SYMMETRIC, plan.topology)
        assertEquals(2, plan.regions.size)
        assertEquals(listOf(0), plan.recommendedIndices)
        assertEquals(listOf(0, 1), plan.pairRepresentativeIndices)
    }

    @Test
    fun `detects 2 identical pairs 2x2 and collapses 4 eyes into 1 clean pair representative`() {
        val w = 560
        val h = 560
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        // Pair 1 (top row)
        drawSyntheticEye(pixels, w, cx = 150, cy = 150, radius = 72, irisColor = 0xFF6B4EFF.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 410, cy = 150, radius = 72, irisColor = 0xFF6B4EFF.toInt(), highlightLeft = false)
        // Pair 2 (bottom row, duplicate pair)
        drawSyntheticEye(pixels, w, cx = 150, cy = 410, radius = 72, irisColor = 0xFF6B4EFF.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 410, cy = 410, radius = 72, irisColor = 0xFF6B4EFF.toInt(), highlightLeft = false)

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(EyeSheetTopology.TWO_PAIRS_IDENTICAL, plan.topology)
        assertEquals(4, plan.regions.size)
        assertEquals(listOf(0), plan.recommendedIndices)
        assertEquals(listOf(0, 1), plan.pairRepresentativeIndices)

        val crop0 = analyzer.extractCropRaster(DecodedRaster(w, h, pixels), plan.regions[0])
        assertTrue("Crop should remain crisp square", crop0.width == crop0.height && crop0.width >= 140)
        // Must not overlap neighbor right eye center (410)
        assertTrue(plan.regions[0].cropLeft + plan.regions[0].cropSize < 340)
    }

    @Test
    fun `detects 2 duplicate heterochromia pairs and preserves L plus R pair`() {
        val w = 560
        val h = 560
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        // Pair 1: Blue + Amber
        drawSyntheticEye(pixels, w, cx = 150, cy = 150, radius = 72, irisColor = 0xFF1E88E5.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 410, cy = 150, radius = 72, irisColor = 0xFFE53935.toInt(), highlightLeft = false)
        // Pair 2: Blue + Amber duplicate
        drawSyntheticEye(pixels, w, cx = 150, cy = 410, radius = 72, irisColor = 0xFF1E88E5.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 410, cy = 410, radius = 72, irisColor = 0xFFE53935.toInt(), highlightLeft = false)

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(EyeSheetTopology.TWO_PAIRS_IDENTICAL, plan.topology)
        assertEquals(4, plan.regions.size)
        assertEquals(listOf(0, 1), plan.recommendedIndices)
    }

    @Test
    fun `detects 2 distinct colorway pairs and extracts 1 representative per pair`() {
        val w = 560
        val h = 560
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        // Pair 1: Ocean Blue
        drawSyntheticEye(pixels, w, cx = 150, cy = 150, radius = 72, irisColor = 0xFF1565C0.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 410, cy = 150, radius = 72, irisColor = 0xFF1565C0.toInt(), highlightLeft = false)
        // Pair 2: Crimson Sakura
        drawSyntheticEye(pixels, w, cx = 150, cy = 410, radius = 72, irisColor = 0xFFD81B60.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 410, cy = 410, radius = 72, irisColor = 0xFFD81B60.toInt(), highlightLeft = false)

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(EyeSheetTopology.TWO_PAIRS_DISTINCT, plan.topology)
        assertEquals(4, plan.regions.size)
        assertEquals(listOf(0, 2), plan.recommendedIndices)
        assertEquals(listOf(0 to 1, 2 to 3), plan.pairGroups)
        assertEquals(listOf(0 to 1, 2 to 3), plan.dedupedPairGroups)
    }

    @Test
    fun `pre segmented 4 layers group two by two into 1 deduped pair or 2 distinct pairs`() {
        fun singleEyeRaster(irisColor: Int, highlightLeft: Boolean): DecodedRaster {
            val px = IntArray(160 * 160) { 0xFFFFFFFF.toInt() }
            drawSyntheticEye(px, 160, cx = 80, cy = 80, radius = 64, irisColor = irisColor, highlightLeft = highlightLeft)
            return DecodedRaster(160, 160, px)
        }
        // Same pair repeated across 4 layers
        val dupLayers = listOf(
            singleEyeRaster(0xFF1565C0.toInt(), true),
            singleEyeRaster(0xFF1565C0.toInt(), false),
            singleEyeRaster(0xFF1565C0.toInt(), true),
            singleEyeRaster(0xFF1565C0.toInt(), false)
        )
        val dupPlan = analyzer.analyzePreSegmentedRasters(dupLayers)
        assertEquals(EyeSheetTopology.TWO_PAIRS_IDENTICAL, dupPlan.topology)
        assertEquals(listOf(0 to 1, 2 to 3), dupPlan.pairGroups)
        assertEquals(listOf(0 to 1), dupPlan.dedupedPairGroups)

        // Two distinct colorway pairs across 4 layers
        val distinctLayers = listOf(
            singleEyeRaster(0xFF1565C0.toInt(), true),
            singleEyeRaster(0xFF1565C0.toInt(), false),
            singleEyeRaster(0xFFD81B60.toInt(), true),
            singleEyeRaster(0xFFD81B60.toInt(), false)
        )
        val distinctPlan = analyzer.analyzePreSegmentedRasters(distinctLayers)
        assertEquals(EyeSheetTopology.TWO_PAIRS_DISTINCT, distinctPlan.topology)
        assertEquals(listOf(0 to 1, 2 to 3), distinctPlan.dedupedPairGroups)
    }

    @Test
    fun `valley split separates horizontally touching shadow pair into 2 regions`() {
        val w = 440
        val h = 240
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        drawSyntheticEye(pixels, w, cx = 140, cy = 120, radius = 64, irisColor = 0xFF00897B.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 300, cy = 120, radius = 64, irisColor = 0xFF00897B.toInt(), highlightLeft = true)
        // Thin touching drop shadow bridge across middle
        for (y in 118..122) {
            for (x in 198..242) {
                pixels[y * w + x] = 0xFFCCCCCC.toInt()
            }
        }

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(2, plan.regions.size)
        assertEquals(EyeSheetTopology.ONE_PAIR_SYMMETRIC, plan.topology)
    }

    @Test
    fun `preserves elongated non-circular eye handle without clipping corners or bottom stem`() {
        val w = 640
        val h = 460
        val pixels = IntArray(w * h) { 0x00000000 }
        // Left eye with tall protruding bottom eye handle (眼柄): iris radius 68 at cy=130 -> stem reaches y=340
        drawSyntheticEye(pixels, w, cx = 165, cy = 130, radius = 68, irisColor = 0xFF3949AB.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 445, cy = 130, radius = 68, irisColor = 0xFF3949AB.toInt(), highlightLeft = false)
        for (y in 190..340) {
            for (x in 140..190) pixels[y * w + x] = 0xFF283593.toInt()
            for (x in 420..470) pixels[y * w + x] = 0xFF283593.toInt()
        }

        val raster = DecodedRaster(w, h, pixels)
        val plan = analyzer.analyze(raster)
        assertEquals(2, plan.regions.size)

        val reg0 = plan.regions[0]
        assertTrue("Handle bottom (y=340) must remain inside cropHeight", reg0.cropTop + reg0.cropHeight >= 340)
        assertTrue("Left border must not clip iris", reg0.cropLeft <= 97)

        val crop = analyzer.extractCropRaster(raster, reg0)
        assertEquals("Output must be centered 1:1 square so aspect stays intact", crop.width, crop.height)
        val nonTransparent = crop.argbPixels.count { ((it ushr 24) and 0xFF) > 0 }
        assertTrue("Cropped handle pixels must stay intact, count=$nonTransparent", nonTransparent > 18000)
    }

    @Test
    fun `does not split single eyeball with thin neck handle in valley split`() {
        val w = 360
        val h = 420
        val pixels = IntArray(w * h) { 0x00000000 }
        // Single eyeball radius 75 at cy=120, connected via narrow 16px neck to a wider bottom handle 80x90 (total height 255 > width 150 * 1.68)
        drawSyntheticEye(pixels, w, cx = 180, cy = 120, radius = 75, irisColor = 0xFF00838F.toInt(), highlightLeft = true)
        for (y in 190..215) {
            for (x in 172..188) pixels[y * w + x] = 0xFF006064.toInt()
        }
        for (y in 216..305) {
            for (x in 140..220) pixels[y * w + x] = 0xFF004D40.toInt()
        }

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(EyeSheetTopology.SINGLE_OR_EMPTY, plan.topology)
        assertEquals("Single eye + narrow-neck handle must stay as 1 region, not cut at neck", 1, plan.regions.size)
        assertTrue("Bottom of handle (305) must remain enclosed", plan.regions[0].cropTop + plan.regions[0].cropHeight >= 305)
    }

    @Test
    fun `detects dense multi-color sheet with 8 pairs deduplicating duplicates without merging pastel colors`() {
        // 4 pairs across x 2 rows = 16 eyes on transparent/white sheet (2 duplicate pairs + 6 distinct colors incl. pastels)
        val w = 1600
        val h = 760
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val pairSpecs = listOf(
            0xFFB8DCF8.toInt(), // Row 0 Pair 0: Pale Ice Blue
            0xFFB8F0D2.toInt(), // Row 0 Pair 1: Pale Mint Green (close luma to ice blue!)
            0xFFE2B8F8.toInt(), // Row 0 Pair 2: Soft Pastel Lilac
            0xFFE53935.toInt(), // Row 0 Pair 3: Crimson Red
            0xFFB8DCF8.toInt(), // Row 1 Pair 4: Duplicate Pale Ice Blue
            0xFF283593.toInt(), // Row 1 Pair 5: Deep Indigo
            0xFFFFA726.toInt(), // Row 1 Pair 6: Sunset Amber
            0xFFE53935.toInt()  // Row 1 Pair 7: Duplicate Crimson Red
        )
        val radius = 56
        val yCenters = listOf(190, 560)
        val pairStartsX = listOf(120, 480, 840, 1200)
        for (row in 0..1) {
            for (col in 0..3) {
                val color = pairSpecs[row * 4 + col]
                val lx = pairStartsX[col]
                val rx = lx + 150
                drawSyntheticEye(pixels, w, cx = lx, cy = yCenters[row], radius = radius, irisColor = color, highlightLeft = true)
                drawSyntheticEye(pixels, w, cx = rx, cy = yCenters[row], radius = radius, irisColor = color, highlightLeft = false)
            }
        }

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(EyeSheetTopology.MULTI_EYE_GRID, plan.topology)
        assertEquals(16, plan.regions.size)
        assertEquals(8, plan.pairGroups.size)
        // Must preserve ALL 6 distinct colors (must NOT falsely deduplicate pastel blue vs mint vs lilac)
        // while cleanly deduplicating the 2 identical copies down from 8 pairs -> 6 deduped pairs!
        assertEquals(6, plan.dedupedPairGroups.size)
    }

    @Test
    fun `splits row of 6 shadow-bridged eyeballs recursively into 3 distinct pairs`() {
        val w = 1080
        val h = 240
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val colors = listOf(0xFF1E88E5.toInt(), 0xFFD81B60.toInt(), 0xFF43A047.toInt())
        val centersX = listOf(110, 270, 430, 590, 750, 910)
        for (i in centersX.indices) {
            drawSyntheticEye(pixels, w, cx = centersX[i], cy = 120, radius = 64, irisColor = colors[i / 2], highlightLeft = i % 2 == 0)
        }
        // Continuous faint shadow band connecting every eye in the row
        for (y in 118..122) {
            for (x in 168..852) {
                if ((pixels[y * w + x] and 0xFFFFFF) == 0xFFFFFF) {
                    pixels[y * w + x] = 0xFFD0D0D0.toInt()
                }
            }
        }

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(6, plan.regions.size)
        assertEquals(3, plan.pairGroups.size)
        assertEquals(3, plan.dedupedPairGroups.size)
    }

    @Test
    fun `detects staggered ultra-dense collage sheet across offset blocks without merging or cross-pairing`() {
        // Simulates a dense 724x1024 eye catalog with small ~22px eyes, 4px gaps, thin grey divider line,
        // and two staggered vertical blocks whose Y rows are offset by 12px!
        val w = 724
        val h = 1024
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val palette = listOf(
            0xFFB8DCF8.toInt(), 0xFFB8F0D2.toInt(), 0xFFE2B8F8.toInt(), 0xFFE53935.toInt(),
            0xFF283593.toInt(), 0xFFFFA726.toInt(), 0xFF00897B.toInt(), 0xFFD81B60.toInt(),
            0xFF8E24AA.toInt(), 0xFF546E7A.toInt()
        )
        // Left staggered block: 4 pairs across x 8 rows = 64 eyes
        for (row in 0 until 8) {
            val cy = 32 + row * 28
            for (pairCol in 0 until 4) {
                val color = palette[(row * 4 + pairCol) % palette.size]
                val lx = 26 + pairCol * 60
                val rx = lx + 25 // only ~3px clear gap between eyeballs!
                drawSyntheticEye(pixels, w, cx = lx, cy = cy, radius = 11, irisColor = color, highlightLeft = true)
                drawSyntheticEye(pixels, w, cx = rx, cy = cy, radius = 11, irisColor = color, highlightLeft = false)
            }
        }
        // Thin vertical grey divider line separating left block & right block
        for (y in 20..260) {
            pixels[y * w + 280] = 0xFFC8C8C8.toInt()
        }
        // Right staggered block: offset vertically by +13px! 6 pairs across x 8 rows = 96 eyes
        for (row in 0 until 8) {
            val cy = 45 + row * 28
            for (pairCol in 0 until 6) {
                val color = palette[(row * 6 + pairCol + 3) % palette.size]
                val lx = 310 + pairCol * 64
                val rx = lx + 25
                drawSyntheticEye(pixels, w, cx = lx, cy = cy, radius = 11, irisColor = color, highlightLeft = true)
                drawSyntheticEye(pixels, w, cx = rx, cy = cy, radius = 11, irisColor = color, highlightLeft = false)
            }
        }

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(EyeSheetTopology.MULTI_EYE_GRID, plan.topology)
        assertEquals("Every tiny 22px eyeball across both staggered blocks must be separated cleanly", 160, plan.regions.size)
        assertEquals("All 80 pairs must match without cross-block staggered errors", 80, plan.pairGroups.size)
        for ((lIdx, rIdx) in plan.pairGroups) {
            val l = plan.regions[lIdx]
            val r = plan.regions[rIdx]
            assertTrue("Paired eyes must share baseline (dy=${abs(l.centerY - r.centerY)})", abs(l.centerY - r.centerY) <= 3f)
            assertTrue("Right eye must sit tightly to the right of left eye", r.centerX > l.centerX && r.centerX - l.centerX <= 32f)
        }
    }

    @Test
    fun `isolates transparent sheet pairs despite soft low-alpha feathered drop shadow`() {
        val w = 640
        val h = 360
        val pixels = IntArray(w * h) { 0x00000000 }
        // Paint subtle alpha=10 feathered ambient shadow linking closely spaced eyeballs
        for (y in 40..280) {
            for (x in 40..600) {
                pixels[y * w + x] = 0x0A000000
            }
        }
        val colors = listOf(0xFF1E88E5.toInt(), 0xFFD81B60.toInt(), 0xFF43A047.toInt(), 0xFF8E24AA.toInt())
        for (idx in 0 until 4) {
            val row = idx / 2
            val col = idx % 2
            val cy = 95 + row * 130
            val lx = 110 + col * 280
            val rx = lx + 115
            drawSyntheticEye(pixels, w, cx = lx, cy = cy, radius = 44, irisColor = colors[idx], highlightLeft = true)
            drawSyntheticEye(pixels, w, cx = rx, cy = cy, radius = 44, irisColor = colors[idx], highlightLeft = false)
        }

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(8, plan.regions.size)
        assertEquals(4, plan.pairGroups.size)
        assertEquals(4, plan.dedupedPairGroups.size)
    }

    @Test
    fun `white background eye with large enclosed white bow highlight stays single intact eye`() {
        val w = 320
        val h = 320
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        drawSyntheticEye(pixels, w, cx = 160, cy = 160, radius = 80, irisColor = 0xFF3949AB.toInt(), highlightLeft = true)
        // Large pure-white bone/bow highlight near top touching inner highlight zone (still enclosed by outer dark border!)
        drawFilledCircle(pixels, w, cx = 148, cy = 104, radius = 14, color = 0xFFFFFFFF.toInt())
        drawFilledCircle(pixels, w, cx = 172, cy = 104, radius = 14, color = 0xFFFFFFFF.toInt())

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(EyeSheetTopology.SINGLE_OR_EMPTY, plan.topology)
        assertEquals(1, plan.regions.size)
    }

    @Test
    fun `truncated partial eye cap at bottom canvas edge is not swallowed into eye above`() {
        val w = 520
        val h = 340
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        // Pair 1 (left + right intact eyes)
        drawSyntheticEye(pixels, w, cx = 150, cy = 120, radius = 64, irisColor = 0xFF5C6BC0.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 370, cy = 120, radius = 64, irisColor = 0xFF5C6BC0.toInt(), highlightLeft = false)
        // Truncated top-cap slice from a cropped next row at very bottom edge under right eye
        for (y in 305 until h) {
            for (x in 330..410) {
                pixels[y * w + x] = 0xFF22242E.toInt()
            }
        }

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(2, plan.regions.size)
        val regL = plan.regions[0]
        val regR = plan.regions[1]
        assertTrue("Right eye bottom (${regR.boundsBottom}) must NOT swallow bottom edge cap", regR.boundsBottom < 260)
        assertEquals(regL.boundsBottom - regL.boundsTop, regR.boundsBottom - regR.boundsTop)
    }

    @Test
    fun `disconnected fragment across gap under right eye is ignored so left and right bounds match`() {
        val w = 560
        val h = 380
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        drawSyntheticEye(pixels, w, cx = 150, cy = 130, radius = 60, irisColor = 0xFF00897B.toInt(), highlightLeft = true)
        drawSyntheticEye(pixels, w, cx = 390, cy = 130, radius = 60, irisColor = 0xFF00897B.toInt(), highlightLeft = false)
        // Stray dark smudge below right eye separated by >18% gap (y=214..234, away from bottom canvas edge)
        for (y in 214..232) {
            for (x in 360..420) {
                pixels[y * w + x] = 0xFF37474F.toInt()
            }
        }

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(2, plan.regions.size)
        val hL = plan.regions[0].boundsBottom - plan.regions[0].boundsTop
        val hR = plan.regions[1].boundsBottom - plan.regions[1].boundsTop
        assertEquals(hL, hR)
    }

    @Test
    fun `seven pair sheet with stray bottom edge cap still pairs all 7 pairs without dropping`() {
        val w = 1000
        val h = 1120
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val colors = listOf(
            0xFFE53935.toInt(), 0xFF1E88E5.toInt(), 0xFF43A047.toInt(), 0xFF8E24AA.toInt(),
            0xFFFFA726.toInt(), 0xFF00ACC1.toInt(), 0xFFD81B60.toInt()
        )
        // 7 pairs across 4 rows (row 0..2: 2 pairs/row, row 3: 1 pair on left + 1 stray bottom edge slice on right)
        val coords = listOf(
            listOf(140 to 270, 620 to 750),
            listOf(140 to 270, 620 to 750),
            listOf(140 to 270, 620 to 750),
            listOf(140 to 270)
        )
        var cIdx = 0
        for (row in coords.indices) {
            val cy = 130 + row * 240
            for ((lx, rx) in coords[row]) {
                val col = colors[cIdx++]
                drawSyntheticEye(pixels, w, cx = lx, cy = cy, radius = 54, irisColor = col, highlightLeft = true)
                drawSyntheticEye(pixels, w, cx = rx, cy = cy, radius = 54, irisColor = col, highlightLeft = false)
            }
        }
        // Stray bottom edge cap below Row 2 right pair at very bottom of image
        for (y in 1088 until h) {
            for (x in 720..780) pixels[y * w + x] = 0xFF212121.toInt()
        }

        val plan = analyzer.analyze(DecodedRaster(w, h, pixels))
        assertEquals(14, plan.regions.size)
        assertEquals(7, plan.pairGroups.size)
        assertEquals(7, plan.dedupedPairGroups.size)
    }

    @Test
    fun `detects 2x2 same-color heart and plain blocks and reorders adjacent matching PC EXE`() {
        val w = 520
        val h = 280
        val px = IntArray(w * h)
        fun drawVariant(cx: Float, cy: Float, r: Float, irisArgb: Int, withHeartPupil: Boolean) {
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val dx = (x - cx) / r
                    val dy = (y - cy) / r
                    val d = kotlin.math.sqrt(dx * dx + dy * dy)
                    if (d > 1.0f) continue
                    var col = 0xFF1C2028.toInt()
                    if (d < 0.86f) col = irisArgb
                    if (d < 0.30f) col = if (withHeartPupil) 0xFFFDF2F8.toInt() else 0xFF111318.toInt()
                    px[y * w + x] = col
                }
            }
        }
        val redIris = 0xFFC82848.toInt()
        val blueIris = 0xFF2878C8.toInt()
        // Row 0: Plain Red (L,R) and Plain Blue (L,R)
        drawVariant(64f, 68f, 44f, redIris, false)
        drawVariant(168f, 68f, 44f, redIris, false)
        drawVariant(344f, 68f, 44f, blueIris, false)
        drawVariant(448f, 68f, 44f, blueIris, false)
        // Row 1: Heart Red (L,R) and Heart Blue (L,R)
        drawVariant(64f, 198f, 44f, redIris, true)
        drawVariant(168f, 198f, 44f, redIris, true)
        drawVariant(344f, 198f, 44f, blueIris, true)
        drawVariant(448f, 198f, 44f, blueIris, true)

        val plan = analyzer.analyze(DecodedRaster(w, h, px))
        assertEquals(4, plan.pairGroups.size)
        assertEquals(4, plan.dedupedPairGroups.size)
        assertEquals(listOf(1, 1, 2, 2), plan.pairColorFamilyIndices)

        fun pairCx(p: Pair<Int, Int>) = (plan.regions[p.first].centerX + plan.regions[p.second].centerX) * 0.5f
        assertTrue(kotlin.math.abs(pairCx(plan.pairGroups[0]) - pairCx(plan.pairGroups[1])) <= 12f)
        assertTrue(kotlin.math.abs(pairCx(plan.pairGroups[2]) - pairCx(plan.pairGroups[3])) <= 12f)
        assertTrue(pairCx(plan.pairGroups[2]) - pairCx(plan.pairGroups[0]) > 200f)
    }

    @Test
    fun `analyzePreSegmentedRasters detects plain and heart color family despite transparent outer padding`() {
        fun makePaddedEye(irisArgb: Int, withHeartPupil: Boolean): DecodedRaster {
            val side = 128
            val px = IntArray(side * side) // 0x00000000 transparent padding around the eyeball
            val cx = side * 0.5f
            val cy = side * 0.5f
            val r = 40f // leaves ~24px transparent margin on every side
            for (y in 0 until side) {
                for (x in 0 until side) {
                    val dx = (x - cx) / r
                    val dy = (y - cy) / r
                    val d = kotlin.math.sqrt(dx * dx + dy * dy)
                    if (d > 1.0f) continue
                    var col = 0xFF1C2028.toInt()
                    if (d < 0.86f) col = irisArgb
                    if (d < 0.36f) col = if (withHeartPupil) 0xFFFDF2F8.toInt() else 0xFF111318.toInt()
                    px[y * side + x] = col
                }
            }
            return DecodedRaster(side, side, px)
        }

        val roseIris = 0xFFC82848.toInt()
        val rasters = listOf(
            makePaddedEye(roseIris, false),
            makePaddedEye(roseIris, false),
            makePaddedEye(roseIris, true),
            makePaddedEye(roseIris, true)
        )
        val plan = analyzer.analyzePreSegmentedRasters(rasters)
        assertEquals(2, plan.pairGroups.size)
        assertEquals(2, plan.dedupedPairGroups.size)
        assertEquals(listOf(1, 1), plan.pairColorFamilyIndices)
    }

    @Test
    fun `two visually distinct color eyes set suggestSingleImportByDefault while same-color pair keeps false`() {
        val w = 520
        val h = 280
        val distinctPx = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        drawSyntheticEye(distinctPx, w, cx = 140, cy = 140, radius = 68, irisColor = 0xFF1E88E5.toInt(), highlightLeft = true)
        drawSyntheticEye(distinctPx, w, cx = 380, cy = 140, radius = 68, irisColor = 0xFFE53935.toInt(), highlightLeft = true)
        val distinctPlan = analyzer.analyze(DecodedRaster(w, h, distinctPx))
        assertEquals(EyeSheetTopology.ONE_PAIR_ASYMMETRIC, distinctPlan.topology)
        assertEquals(true, distinctPlan.suggestSingleImportByDefault)

        // Same-color eyes where only right-side highlight differs in shape/position
        val sameColorPx = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        drawSyntheticEye(sameColorPx, w, cx = 140, cy = 140, radius = 68, irisColor = 0xFF3949AB.toInt(), highlightLeft = true)
        drawSyntheticEye(sameColorPx, w, cx = 380, cy = 140, radius = 68, irisColor = 0xFF3949AB.toInt(), highlightLeft = false)
        drawFilledCircle(sameColorPx, w, cx = 368, cy = 122, radius = 14, color = 0xFFFFFFFF.toInt())
        val sameColorPlan = analyzer.analyze(DecodedRaster(w, h, sameColorPx))
        assertEquals(false, sameColorPlan.suggestSingleImportByDefault)
    }

    private fun drawSyntheticEye(
        pixels: IntArray,
        stride: Int,
        cx: Int,
        cy: Int,
        radius: Int,
        irisColor: Int,
        highlightLeft: Boolean
    ) {
        // Dark limbal outer sclera border
        drawFilledCircle(pixels, stride, cx, cy, radius, 0xFF444854.toInt())
        // Inner soft sclera ring
        drawFilledCircle(pixels, stride, cx, cy, (radius * 0.90f).toInt(), 0xFFE6EAF2.toInt())
        // Rich colored iris
        drawFilledCircle(pixels, stride, cx, cy, (radius * 0.68f).toInt(), irisColor)
        // Pupil
        drawFilledCircle(pixels, stride, cx, cy, (radius * 0.28f).toInt(), 0xFF0D0F14.toInt())
        // Mirrored highlight dot
        val hlX = if (highlightLeft) cx - (radius * 0.25f).toInt() else cx + (radius * 0.25f).toInt()
        val hlY = cy - (radius * 0.25f).toInt()
        drawFilledCircle(pixels, stride, hlX, hlY, (radius * 0.14f).toInt().coerceAtLeast(3), 0xFFFFFFFF.toInt())
    }

    private fun drawFilledCircle(
        pixels: IntArray,
        stride: Int,
        cx: Int,
        cy: Int,
        radius: Int,
        color: Int
    ) {
        val h = pixels.size / stride
        for (y in (cy - radius)..(cy + radius)) {
            if (y !in 0 until h) continue
            for (x in (cx - radius)..(cx + radius)) {
                if (x !in 0 until stride) continue
                if (hypot((x - cx).toFloat(), (y - cy).toFloat()) <= radius) {
                    pixels[y * stride + x] = color
                }
            }
        }
    }
}
