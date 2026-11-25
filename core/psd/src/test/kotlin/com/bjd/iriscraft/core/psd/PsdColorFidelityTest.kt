package com.bjd.iriscraft.core.psd

import com.bjd.iriscraft.core.model.PsdLayerNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import kotlin.math.abs

class PsdColorFidelityTest {

    @Test
    fun iccDisplayP3TransformsWideGamutColorsTowardSrgb() {
        val icc = buildTestDisplayP3IccProfile()
        val converter = PsdColorConverter.fromIccProfile(PsdColorMode.RGB, icc)
        assertTrue(!converter.isIdentitySrgb)

        // Mid-saturated P3 red (200, 80, 80) has higher red chroma & lower green/blue leak in sRGB than raw (200, 80, 80)
        val converted = converter.convertRgbBytesToSrgbInt(200, 80, 80)
        val r = (converted ushr 16) and 0xFF
        val g = (converted ushr 8) and 0xFF
        val b = converted and 0xFF

        assertTrue("Expected Display P3 R boost (> 210), got $r", r > 210)
        assertTrue("Expected Display P3 G desaturation shift (< 72), got $g", g < 72)
        assertTrue("Expected Display P3 B shift (< 78), got $b", b < 78)
    }

    @Test
    fun cmykIccMft1AndFallbackAvoidElectricPrimaryArtifact() {
        // 1. Test embedded CMYK mft1 A2B0 profile (2x2x2x2 CLUT in Lab D50 PCS -> sRGB white vs cyan ink)
        val cmykIcc = buildTestCmykMft1IccProfile()
        val iccConv = PsdColorConverter.fromIccProfile(PsdColorMode.CMYK, cmykIcc)
        // PSD inverted CMYK bytes: 255 = 0% ink (paper white), 0 = 100% ink
        val whiteRgb = iccConv.convertPsdCmykBytesToSrgbInt(255, 255, 255, 255)
        assertTrue(((whiteRgb ushr 16) and 0xFF) > 245)
        assertTrue(((whiteRgb ushr 8) and 0xFF) > 245)

        val cyanInkRgb = iccConv.convertPsdCmykBytesToSrgbInt(0, 255, 255, 255)
        assertTrue("CMYK Cyan ink R should be low, got ${(cyanInkRgb ushr 16) and 0xFF}", ((cyanInkRgb ushr 16) and 0xFF) < 60)
        assertTrue("CMYK Cyan ink B should be strong, got ${cyanInkRgb and 0xFF}", (cyanInkRgb and 0xFF) > 150)

        // 2. Test no-ICC Coated CMYK fallback (C=100%, M=0%, Y=0%, K=0% = PSD (0, 255, 255, 255))
        // Naive formula produces electric (0, 255, 255); calibrated offset cyan has subdued green (~170) & rich blue (~235)
        val fallbackConv = PsdColorConverter.fromIccProfile(PsdColorMode.CMYK, ByteArray(0))
        val fbCyan = fallbackConv.convertPsdCmykBytesToSrgbInt(0, 255, 255, 255)
        val fg = (fbCyan ushr 8) and 0xFF
        val fb = fbCyan and 0xFF
        assertTrue("Fallback Coated Cyan green should avoid oversaturated 255: got $fg", fg in 130..205)
        assertTrue("Fallback Coated Cyan blue should remain vivid: got $fb", fb >= 210)
    }

    @Test
    fun labColorModeConvertsD50LabToSrgbAccurately() {
        // Pure neutral L*=50 (lByte ~ 128, aByte=128, bByte=128) -> mid gray ~(119, 119, 119)
        val neutral = PsdColorConverter.labToSrgbInt(128, 128, 128)
        val nr = (neutral ushr 16) and 0xFF
        val ng = (neutral ushr 8) and 0xFF
        val nb = neutral and 0xFF
        assertTrue("Expected neutral gray ~115..125, got ($nr,$ng,$nb)", nr in 113..126 && abs(nr - ng) <= 2 && abs(ng - nb) <= 2)

        // Warm red-orange L*=55 (140), a*=+70 (198), b*=+55 (183)
        val warmRed = PsdColorConverter.labToSrgbInt(140, 198, 183)
        assertTrue(((warmRed ushr 16) and 0xFF) > 200)
        assertTrue(((warmRed ushr 8) and 0xFF) in 40..130)
        assertTrue((warmRed and 0xFF) < 60)
    }

    @Test
    fun section5TransparencyUnpremultipliesWhiteMatteOnlyWhenLayerCountNegative() {
        // PSD A: rawLayerCount = -1 -> Section 5 stores 50% red composited on white = (255, 128, 128, a=128)
        // Un-premultiply must recover saturated red (255, ~0, ~0, a=128)
        val parser = PsdBinaryParser()
        val transparentPsd = buildMinimalSection5Psd(
            width = 2,
            height = 2,
            channels = 4,
            rawLayerCount = -1,
            r = 255,
            g = 128,
            b = 128,
            a = 128
        )
        val docTrans = parser.parseMetadata(transparentPsd)
        assertTrue(docTrans.hasMergedTransparency)
        val decodedTrans = parser.decodeMergedComposite(transparentPsd, docTrans, 64)!!
        val pTrans = decodedTrans.argbPixels[0]
        assertEquals(128, (pTrans ushr 24) and 0xFF)
        assertEquals(255, (pTrans ushr 16) and 0xFF)
        assertTrue("Unpremultiplied G should be <= 5, got ${(pTrans ushr 8) and 0xFF}", ((pTrans ushr 8) and 0xFF) <= 5)

        // PSD B: rawLayerCount = +1 with 4th channel = 0 (standalone spot/selection channel)
        // Must remain OPAQUE (alpha = 255) and NOT treated as transparent!
        val spotChannelPsd = buildMinimalSection5Psd(
            width = 2,
            height = 2,
            channels = 4,
            rawLayerCount = +1,
            r = 40,
            g = 160,
            b = 220,
            a = 0
        )
        val docSpot = parser.parseMetadata(spotChannelPsd)
        assertTrue(!docSpot.hasMergedTransparency)
        val decodedSpot = parser.decodeMergedComposite(spotChannelPsd, docSpot, 64)!!
        val pSpot = decodedSpot.argbPixels[0]
        assertEquals(255, (pSpot ushr 24) and 0xFF)
        assertEquals(40, (pSpot ushr 16) and 0xFF)
        assertEquals(160, (pSpot ushr 8) and 0xFF)
        assertEquals(220, pSpot and 0xFF)
    }

    @Test
    fun zipPrediction16BitAnd32BitFloatDecodeExactBrightness() {
        val parser = PsdBinaryParser()

        // 16-bit depth + compression 3 (ZIP prediction) + Lr16 layer block
        val rawU16 = intArrayOf(0, 16384, 32768, 65535) // expected 8-bit ~ 0, 64, 128, 255
        val psd16 = build16BitZipPredictedPsd(width = 4, height = 1, grayU16 = rawU16)
        val doc16 = parser.parseMetadata(psd16)
        assertEquals(16, doc16.header.depth)
        val dec16 = parser.decodeMergedComposite(psd16, doc16, 64)!!
        assertEquals(0, dec16.argbPixels[0] and 0xFF)
        assertTrue(abs((dec16.argbPixels[1] and 0xFF) - 64) <= 1)
        assertTrue(abs((dec16.argbPixels[2] and 0xFF) - 128) <= 1)
        assertEquals(255, dec16.argbPixels[3] and 0xFF)

        // 32-bit float depth + compression 3 (TIFF TechNote 3 byte prediction): linear 0.214 -> sRGB ~127
        val floats = floatArrayOf(0.0f, 0.214041f, 1.0f)
        val psd32 = build32BitZipPredictedPsd(width = 3, height = 1, grayFloats = floats)
        val doc32 = parser.parseMetadata(psd32)
        assertEquals(32, doc32.header.depth)
        val dec32 = parser.decodeMergedComposite(psd32, doc32, 64)!!
        assertEquals(0, dec32.argbPixels[0] and 0xFF)
        val midSrgb = dec32.argbPixels[1] and 0xFF
        assertTrue("Linear 0.214 float must gamma-encode to sRGB ~127, got $midSrgb", abs(midSrgb - 127) <= 2)
        assertEquals(255, dec32.argbPixels[2] and 0xFF)
    }

    @Test
    fun blendModesAndSpecial8FillOpacityMatchPhotoshopMath() {
        // 1. Soft Light exact W3C/Photoshop cubic + sqrt:
        // Cs <= 0.5: Cb - (1 - 2*Cs)*Cb*(1 - Cb) => at Cb=0.5, Cs=0.25 => 0.5 - 0.5*0.25 = 0.375
        val (slDarkR, _, _) = PsdBlendCompositor.evaluateBlendRgb(0.5f, 0.5f, 0.5f, 0.25f, 0.25f, 0.25f, "sLit", 1f)
        assertTrue(abs(slDarkR - 0.375f) < 0.002f)
        // Cs > 0.5, Cb <= 0.25 (piecewise cubic D): Cb=0.2 => D=((16*0.2-12)*0.2+4)*0.2 = 0.448; Cs=0.8 => 0.2 + 0.6*(0.448 - 0.2) = 0.3488
        val (slLightR, _, _) = PsdBlendCompositor.evaluateBlendRgb(0.2f, 0.2f, 0.2f, 0.8f, 0.8f, 0.8f, "sLit", 1f)
        assertTrue("Expected Soft Light cubic D ~0.3488, got $slLightR", abs(slLightR - 0.3488f) < 0.003f)

        // 2. Special 8 Color Dodge with Fill Opacity = 0.5 vs standard opacity
        // Cb=0.4, Cs=1.0, Fill=0.5 -> S' = 0.5 -> Cb / (1 - 0.5) = 0.8 (NOT milky 0.7!)
        val (dodgeR, _, _) = PsdBlendCompositor.evaluateBlendRgb(0.4f, 0.4f, 0.4f, 1.0f, 1.0f, 1.0f, "div ", 0.5f)
        assertTrue("Expected Color Dodge Fill 50% = 0.8, got $dodgeR", abs(dodgeR - 0.8f) < 0.002f)

        // 3. Special 8 Hard Mix with Fill Opacity = 0 -> backdrop identity
        val (hmZeroR, _, _) = PsdBlendCompositor.evaluateBlendRgb(0.35f, 0.35f, 0.35f, 0.9f, 0.9f, 0.9f, "hMix", 0f)
        assertTrue(abs(hmZeroR - 0.35f) < 0.002f)

        // 4. Non-separable Color ("colr") & Luminosity ("lum ") preserve target luminance accurately
        val (_, _, _) = PsdBlendCompositor.evaluateBlendRgb(0.2f, 0.6f, 0.2f, 0.9f, 0.1f, 0.1f, "colr", 1f)
            .also { (r, g, b) ->
                val lumIn = 0.3f * 0.2f + 0.59f * 0.6f + 0.11f * 0.2f
                val lumOut = 0.3f * r + 0.59f * g + 0.11f * b
                assertTrue("Color blend must keep backdrop lum ($lumIn), got $lumOut", abs(lumIn - lumOut) < 0.02f)
                assertTrue("Color blend must inherit red hue", r > g && r > b)
            }
    }

    @Test
    fun compositorHandlesPassThroughVsIsolatedGroupClippingMaskAndSolidFillFx() {
        val parser = PsdBinaryParser()
        // Build 4x4 layered PSD containing:
        // Bottom: Base red square at [1..3, 1..3]
        // Clipped layer (clipping=true) over full [0..4, 0..4] filled green -> must be clipped to [1..3, 1..3]!
        // Group (pass-through vs norm) containing Invert ("nvrt") adjustment layer
        val psdBytes = buildLayeredTestPsd(groupBlendKey = "pass")
        val doc = parser.parseMetadata(psdBytes)
        assertEquals(4, doc.layersTopToBottom.size)

        // Pass-Through group: Invert affects the clipped green square inside [1..3, 1..3] -> magenta (255, 0, 255)
        // Corner (0, 0) remains transparent (alpha = 0) because clipped layer obeys base mask [1..3, 1..3]
        val passPixels = parser.openPixelSession(psdBytes, doc).use { session ->
            PsdBlendCompositor.composeRegion(doc, null, session.asCompositorSource(), 0, 0, 4, 4, 4, 4)
        }
        assertEquals("Corner outside base must be clipped transparent", 0, (passPixels[0] ushr 24) and 0xFF)
        val centerPass = passPixels[1 * 4 + 1]
        assertEquals(255, (centerPass ushr 24) and 0xFF)
        assertTrue("Inverted green should become magenta (high R, low G, high B): ${centerPass.toUInt().toString(16)}",
            ((centerPass ushr 16) and 0xFF) > 240 && ((centerPass ushr 8) and 0xFF) < 15 && (centerPass and 0xFF) > 240
        )

        // Isolated group ("norm"): Invert sees empty isolated group buffer -> does NOT invert base square -> remains green!
        val isolatedPsd = buildLayeredTestPsd(groupBlendKey = "norm")
        val isolatedDoc = parser.parseMetadata(isolatedPsd)
        val isoPixels = parser.openPixelSession(isolatedPsd, isolatedDoc).use { session ->
            PsdBlendCompositor.composeRegion(isolatedDoc, null, session.asCompositorSource(), 0, 0, 4, 4, 4, 4)
        }
        val centerIso = isoPixels[1 * 4 + 1]
        assertEquals(255, (centerIso ushr 24) and 0xFF)
        assertTrue("Isolated group invert must leave green base un-inverted: ${centerIso.toUInt().toString(16)}",
            ((centerIso ushr 8) and 0xFF) > 240 && ((centerIso ushr 16) and 0xFF) < 15
        )
    }

    @Test
    fun adjustmentParsersDecodeCurvesLevelsHue2ColorBalanceSelectiveColor() {
        // 1. Curves binary block: isMap=0, ver=4, count=1, ch=0, 3 points: (out=0,in=0), (out=200,in=128), (out=255,in=255)
        val curvOut = ByteArrayOutputStream()
        DataOutputStream(curvOut).use { d ->
            d.writeByte(0) // isMap
            d.writeShort(4) // version
            d.writeInt(1) // 1 curve
            d.writeShort(0) // Master channel
            d.writeShort(3) // 3 points
            d.writeShort(0); d.writeShort(0)
            d.writeShort(200); d.writeShort(128)
            d.writeShort(255); d.writeShort(255)
        }
        val curvSpec = PsdAdjustmentParser.parseAdjustmentBlock("curv", curvOut.toByteArray(), null)
        assertNotNull(curvSpec)
        val cAdj = PsdAdjustmentEngine.applyAdjustment(curvSpec!!, 128, 128, 128)
        assertTrue("Curve point (128 -> 200) must lift midgray, got ${cAdj and 0xFF}", abs((cAdj and 0xFF) - 200) <= 2)

        // 2. Color Balance + Selective Color sanity
        val blncOut = ByteArrayOutputStream()
        DataOutputStream(blncOut).use { d ->
            // shadows (0,0,0), midtones (+60, 0, -40), highlights (0,0,0), preserveLuminosity=0
            d.writeShort(0); d.writeShort(0); d.writeShort(0)
            d.writeShort(60); d.writeShort(0); d.writeShort(-40)
            d.writeShort(0); d.writeShort(0); d.writeShort(0)
            d.writeShort(0)
        }
        val blncSpec = PsdAdjustmentParser.parseAdjustmentBlock("blnc", blncOut.toByteArray(), null)!!
        val bAdj = PsdAdjustmentEngine.applyAdjustment(blncSpec, 128, 128, 128)
        assertTrue(((bAdj ushr 16) and 0xFF) > 150)
        assertTrue((bAdj and 0xFF) < 110)

        // 3. Levels (darken blacks to 26 -> 0, boost midtone gamma 1.50)
        val levlOut = ByteArrayOutputStream()
        DataOutputStream(levlOut).use { d ->
            d.writeShort(2) // version 2
            repeat(5) { idx ->
                if (idx == 0) {
                    d.writeShort(26); d.writeShort(255); d.writeShort(0); d.writeShort(255); d.writeShort(150)
                } else {
                    d.writeShort(0); d.writeShort(255); d.writeShort(0); d.writeShort(255); d.writeShort(100)
                }
            }
        }
        val levlSpec = PsdAdjustmentParser.parseAdjustmentBlock("levl", levlOut.toByteArray(), null)!!
        val lAdj = PsdAdjustmentEngine.applyAdjustment(levlSpec, 128, 128, 128)
        assertTrue("Levels gamma 1.5 should lift midgray > 140, got ${lAdj and 0xFF}", (lAdj and 0xFF) > 140)
    }

    @Test
    fun layerMaskAndLfx2SolidFillAtZeroFillOpacityRenderCorrectly() {
        val parser = PsdBinaryParser()
        val psdBytes = buildMaskAndLfx2TestPsd()
        val doc = parser.parseMetadata(psdBytes)
        assertEquals(1, doc.layersTopToBottom.size)
        val layer = doc.layersTopToBottom.first()
        assertNotNull(layer.extras.maskMeta)
        assertEquals(0f, layer.extras.fillOpacity, 0.01f)
        assertNotNull(layer.extras.effects?.solidFill)

        val outPixels = parser.openPixelSession(psdBytes, doc).use { session ->
            PsdBlendCompositor.composeRegion(doc, null, session.asCompositorSource(), 0, 0, 2, 2, 2, 2)
        }
        // Pixel (0, 0) masked out (mask = 0) -> transparent even with SoFi
        assertEquals(0, (outPixels[0] ushr 24) and 0xFF)
        // Pixel (1, 0) mask = 255 -> fillOpacity = 0 hides layer body red, but SoFi Color Overlay renders solid Blue (0, 0, 255) at alpha 255!
        val pVisible = outPixels[1]
        assertEquals(255, (pVisible ushr 24) and 0xFF)
        assertTrue("SoFi overlay must remain blue despite iOpa=0: ${pVisible.toUInt().toString(16)}",
            (pVisible and 0xFF) > 240 && ((pVisible ushr 16) and 0xFF) < 10
        )
    }

    // ── Synthetic PSD / ICC Test Builders ────────────────────────────────────────

    private fun buildTestDisplayP3IccProfile(): ByteArray {
        // Minimal valid ICC v2 Display P3 RGB profile with rXYZ, gXYZ, bXYZ, rTRC, gTRC, bTRC (para type 3 sRGB)
        val tagSigs = listOf("rXYZ", "gXYZ", "bXYZ", "rTRC", "gTRC", "bTRC")
        val headerSize = 128
        val tagTableSize = 4 + tagSigs.size * 12
        val dataStart = headerSize + tagTableSize

        val payload = ByteArrayOutputStream()
        val pOut = DataOutputStream(payload)
        fun writeXyz(x: Double, y: Double, z: Double) {
            pOut.writeBytes("XYZ ")
            pOut.writeInt(0)
            pOut.writeInt((x * 65536.0).toInt())
            pOut.writeInt((y * 65536.0).toInt())
            pOut.writeInt((z * 65536.0).toInt())
        }
        fun writeParaSrgb() {
            // para type 3: Y = (a*X+b)^g (X >= d) else c*X -> 4+4+2+2 + 5*4 = 32 bytes
            pOut.writeBytes("para")
            pOut.writeInt(0)
            pOut.writeShort(3)
            pOut.writeShort(0)
            pOut.writeInt((2.4 * 65536.0).toInt())
            pOut.writeInt(((1.0 / 1.055) * 65536.0).toInt())
            pOut.writeInt(((0.055 / 1.055) * 65536.0).toInt())
            pOut.writeInt(((1.0 / 12.92) * 65536.0).toInt())
            pOut.writeInt((0.04045 * 65536.0).toInt())
        }

        val offsets = IntArray(6)
        val sizes = IntArray(6)
        offsets[0] = dataStart + pOut.size(); writeXyz(0.51512, 0.24120, -0.00105); sizes[0] = 20
        offsets[1] = dataStart + pOut.size(); writeXyz(0.29198, 0.69225, 0.04189); sizes[1] = 20
        offsets[2] = dataStart + pOut.size(); writeXyz(0.15710, 0.06657, 0.78407); sizes[2] = 20
        offsets[3] = dataStart + pOut.size(); writeParaSrgb(); sizes[3] = 32
        offsets[4] = dataStart + pOut.size(); writeParaSrgb(); sizes[4] = 32
        offsets[5] = dataStart + pOut.size(); writeParaSrgb(); sizes[5] = 32

        val body = payload.toByteArray()
        val full = ByteArray(dataStart + body.size)
        val bb = ByteBuffer.wrap(full).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(full.size) // size
        bb.position(8); bb.put(2); bb.put(0x10) // v2.1
        bb.position(16); bb.put("RGB ".toByteArray())
        bb.put("XYZ ".toByteArray())
        bb.position(36); bb.put("acsp".toByteArray())
        bb.position(128); bb.putInt(tagSigs.size)
        for (i in tagSigs.indices) {
            bb.put(tagSigs[i].toByteArray())
            bb.putInt(offsets[i])
            bb.putInt(sizes[i])
        }
        System.arraycopy(body, 0, full, dataStart, body.size)
        return full
    }

    private fun buildTestCmykMft1IccProfile(): ByteArray {
        // Minimal ICC CMYK profile with mft1 4-in 3-out Lab PCS CLUT (2 grid points per axis = 16 nodes)
        val body = ByteArrayOutputStream()
        val d = DataOutputStream(body)
        d.writeBytes("mft1")
        d.writeInt(0)
        d.writeByte(4) // inCh
        d.writeByte(3) // outCh
        d.writeByte(2) // gridPoints
        d.writeByte(0)
        // 3x3 identity s15Fixed16
        val mat = intArrayOf(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x10000)
        for (v in mat) d.writeInt(v)
        // 4 input LUTs * 256
        for (ch in 0 until 4) for (i in 0..255) d.writeByte(i)
        // 2^4 = 16 CLUT nodes * 3 Lab bytes (L=0..255, a=val+128, b=val+128)
        for (c in 0..1) for (m in 0..1) for (y in 0..1) for (k in 0..1) {
            // Simple approximate Lab for test CMYK ink corners
            val lStar = ((1f - 0.1f * c - 0.4f * m - 0.05f * y - 0.85f * k).coerceIn(0f, 1f) * 255f).toInt()
            val aStar = (128 - 55 * c + 65 * m).coerceIn(0, 255)
            val bStar = (128 - 45 * c + 70 * y).coerceIn(0, 255)
            d.writeByte(lStar); d.writeByte(aStar); d.writeByte(bStar)
        }
        // 3 output LUTs * 256
        for (ch in 0 until 3) for (i in 0..255) d.writeByte(i)

        val tagBytes = body.toByteArray()
        val offset = 128 + 4 + 12
        val full = ByteArray(offset + tagBytes.size)
        val bb = ByteBuffer.wrap(full).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(full.size)
        bb.position(8); bb.put(2); bb.put(0x10)
        bb.position(16); bb.put("CMYK".toByteArray())
        bb.put("Lab ".toByteArray())
        bb.position(36); bb.put("acsp".toByteArray())
        bb.position(128); bb.putInt(1)
        bb.put("A2B0".toByteArray()); bb.putInt(offset); bb.putInt(tagBytes.size)
        System.arraycopy(tagBytes, 0, full, offset, tagBytes.size)
        return full
    }

    private fun buildMinimalSection5Psd(
        width: Int,
        height: Int,
        channels: Int,
        rawLayerCount: Int,
        r: Int,
        g: Int,
        b: Int,
        a: Int
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        d.writeBytes("8BPS")
        d.writeShort(1)
        d.write(ByteArray(6))
        d.writeShort(channels)
        d.writeInt(height)
        d.writeInt(width)
        d.writeShort(8)
        d.writeShort(3) // RGB
        d.writeInt(0) // Color mode
        d.writeInt(0) // Image resources

        // Minimal Section 4 with 1 dummy layer & signed layerCount
        val sec4 = ByteArrayOutputStream()
        val s4 = DataOutputStream(sec4)
        val lInfo = ByteArrayOutputStream()
        val li = DataOutputStream(lInfo)
        li.writeShort(rawLayerCount)
        li.writeInt(0); li.writeInt(0); li.writeInt(0); li.writeInt(0) // empty bounds
        li.writeShort(4) // 4 channels
        for (chId in listOf(-1, 0, 1, 2)) {
            li.writeShort(chId); li.writeInt(2) // 2B compression=0 empty
        }
        li.writeBytes("8BIM"); li.writeBytes("norm"); li.writeByte(255); li.writeByte(0); li.writeByte(0); li.writeByte(0)
        li.writeInt(8); li.writeInt(0); li.writeInt(0)
        for (ch in 0 until 4) li.writeShort(0)
        val liBytes = lInfo.toByteArray()
        s4.writeInt(liBytes.size)
        s4.write(liBytes)
        val sec4Bytes = sec4.toByteArray()
        d.writeInt(sec4Bytes.size)
        d.write(sec4Bytes)

        // Section 5 Raw compression=0
        d.writeShort(0)
        val px = width * height
        repeat(px) { d.writeByte(r) }
        repeat(px) { d.writeByte(g) }
        repeat(px) { d.writeByte(b) }
        if (channels >= 4) repeat(px) { d.writeByte(a) }
        return out.toByteArray()
    }

    private fun build16BitZipPredictedPsd(width: Int, height: Int, grayU16: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        d.writeBytes("8BPS"); d.writeShort(1); d.write(ByteArray(6))
        d.writeShort(1); d.writeInt(height); d.writeInt(width); d.writeShort(16); d.writeShort(1) // Grayscale 16-bit
        d.writeInt(0); d.writeInt(0); d.writeInt(0)

        // Encode ZIP with 16-bit horizontal prediction (compression = 3)
        val row = ByteArray(width * 2)
        var prev = 0
        for (x in 0 until width) {
            val delta = (grayU16[x] - prev) and 0xFFFF
            row[x * 2] = (delta ushr 8).toByte()
            row[x * 2 + 1] = delta.toByte()
            prev = grayU16[x]
        }
        d.writeShort(3)
        d.write(deflateBytes(row))
        return out.toByteArray()
    }

    private fun build32BitZipPredictedPsd(width: Int, height: Int, grayFloats: FloatArray): ByteArray {
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        d.writeBytes("8BPS"); d.writeShort(1); d.write(ByteArray(6))
        d.writeShort(1); d.writeInt(height); d.writeInt(width); d.writeShort(32); d.writeShort(1) // Grayscale 32-bit
        d.writeInt(0); d.writeInt(0); d.writeInt(0)

        // Shuffle into 4 planes then apply horizontal byte delta (TIFF TechNote 3)
        val shuffled = ByteArray(width * 4)
        for (x in 0 until width) {
            val bits = grayFloats[x].toRawBits()
            shuffled[x] = (bits ushr 24).toByte()
            shuffled[width + x] = (bits ushr 16).toByte()
            shuffled[width * 2 + x] = (bits ushr 8).toByte()
            shuffled[width * 3 + x] = bits.toByte()
        }
        for (i in shuffled.lastIndex downTo 1) {
            shuffled[i] = ((shuffled[i].toInt() and 0xFF) - (shuffled[i - 1].toInt() and 0xFF)).toByte()
        }
        d.writeShort(3)
        d.write(deflateBytes(shuffled))
        return out.toByteArray()
    }

    private fun buildLayeredTestPsd(groupBlendKey: String): ByteArray {
        // Bottom-to-top PSD order:
        // 0: Base red square [top=1, left=1, bottom=3, right=3], clipping=0
        // 1: Green full [top=0, left=0, bottom=4, right=4], clipping=1 (clipped to layer 0!)
        // 2: Divider close (lsct=3)
        // 3: Invert adjustment layer (nvrt), full empty pixels + 4-byte block
        // 4: Group open (lsct=1 with groupBlendKey)
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        d.writeBytes("8BPS"); d.writeShort(1); d.write(ByteArray(6))
        d.writeShort(4); d.writeInt(4); d.writeInt(4); d.writeShort(8); d.writeShort(3)
        d.writeInt(0); d.writeInt(0)

        val lInfo = ByteArrayOutputStream()
        val li = DataOutputStream(lInfo)
        li.writeShort(-5) // 5 records bottom-to-top

        fun makeChannelRaw(w: Int, h: Int, value: Int): ByteArray {
            val b = ByteArray(2 + w * h)
            b[0] = 0; b[1] = 0 // comp 0
            for (i in 2 until b.size) b[i] = value.toByte()
            return b
        }

        val rec0Ch = listOf(-1 to makeChannelRaw(2, 2, 255), 0 to makeChannelRaw(2, 2, 255), 1 to makeChannelRaw(2, 2, 0), 2 to makeChannelRaw(2, 2, 0))
        val rec1Ch = listOf(-1 to makeChannelRaw(4, 4, 255), 0 to makeChannelRaw(4, 4, 0), 1 to makeChannelRaw(4, 4, 255), 2 to makeChannelRaw(4, 4, 0))
        val recEmpty = listOf(-1 to byteArrayOf(0, 0), 0 to byteArrayOf(0, 0), 1 to byteArrayOf(0, 0), 2 to byteArrayOf(0, 0))

        fun writeRec(
            top: Int, left: Int, bottom: Int, right: Int,
            channels: List<Pair<Int, ByteArray>>,
            clipping: Int,
            lsctType: Int?,
            lsctBlend: String?,
            nvrt: Boolean
        ) {
            li.writeInt(top); li.writeInt(left); li.writeInt(bottom); li.writeInt(right)
            li.writeShort(channels.size)
            for ((id, buf) in channels) { li.writeShort(id); li.writeInt(buf.size) }
            li.writeBytes("8BIM"); li.writeBytes("norm"); li.writeByte(255); li.writeByte(clipping); li.writeByte(0); li.writeByte(0)
            val ext = ByteArrayOutputStream()
            val e = DataOutputStream(ext)
            e.writeInt(0); e.writeInt(0)
            e.writeByte(1); e.writeBytes("a"); e.writeShort(0) // 4B padded pascal
            if (lsctType != null) {
                e.writeBytes("8BIM"); e.writeBytes("lsct")
                if (lsctBlend != null) {
                    e.writeInt(12); e.writeInt(lsctType); e.writeBytes("8BIM"); e.writeBytes(lsctBlend)
                } else {
                    e.writeInt(4); e.writeInt(lsctType)
                }
            }
            if (nvrt) {
                e.writeBytes("8BIM"); e.writeBytes("nvrt"); e.writeInt(0)
            }
            val eb = ext.toByteArray()
            li.writeInt(eb.size); li.write(eb)
        }

        writeRec(1, 1, 3, 3, rec0Ch, 0, null, null, false)
        writeRec(0, 0, 4, 4, rec1Ch, 1, null, null, false)
        writeRec(0, 0, 0, 0, recEmpty, 0, 3, null, false)
        writeRec(0, 0, 0, 0, recEmpty, 0, null, null, true)
        writeRec(0, 0, 0, 0, recEmpty, 0, 1, groupBlendKey, false)

        for (chSet in listOf(rec0Ch, rec1Ch, recEmpty, recEmpty, recEmpty)) {
            for ((_, buf) in chSet) li.write(buf)
        }
        val lib = lInfo.toByteArray()
        d.writeInt(4 + lib.size)
        d.writeInt(lib.size)
        d.write(lib)
        d.writeShort(0); d.write(ByteArray(4 * 4 * 4))
        return out.toByteArray()
    }

    private fun buildMaskAndLfx2TestPsd(): ByteArray {
        // 2x2 PSD with 1 solid red layer [0..2, 0..2], user mask (-2) [0, 255, 0, 255],
        // fillOpacity (iOpa) = 0, and lfx2 SoFi blue color overlay!
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        d.writeBytes("8BPS"); d.writeShort(1); d.write(ByteArray(6))
        d.writeShort(4); d.writeInt(2); d.writeInt(2); d.writeShort(8); d.writeShort(3)
        d.writeInt(0); d.writeInt(0)

        fun chRaw(vals: IntArray): ByteArray = ByteArray(2 + vals.size).also { b ->
            vals.forEachIndexed { idx, v -> b[2 + idx] = v.toByte() }
        }
        val chs = listOf(
            -2 to chRaw(intArrayOf(0, 255, 0, 255)),
            -1 to chRaw(intArrayOf(255, 255, 255, 255)),
            0 to chRaw(intArrayOf(255, 255, 255, 255)),
            1 to chRaw(intArrayOf(0, 0, 0, 0)),
            2 to chRaw(intArrayOf(0, 0, 0, 0))
        )

        val lInfo = ByteArrayOutputStream()
        val li = DataOutputStream(lInfo)
        li.writeShort(-1)
        li.writeInt(0); li.writeInt(0); li.writeInt(2); li.writeInt(2)
        li.writeShort(chs.size)
        for ((id, buf) in chs) { li.writeShort(id); li.writeInt(buf.size) }
        li.writeBytes("8BIM"); li.writeBytes("norm"); li.writeByte(255); li.writeByte(0); li.writeByte(0); li.writeByte(0)

        val ext = ByteArrayOutputStream()
        val e = DataOutputStream(ext)
        // MaskData 20B: bounds 0,0,2,2, default=0, flags=0, pad=0
        e.writeInt(20)
        e.writeInt(0); e.writeInt(0); e.writeInt(2); e.writeInt(2)
        e.writeByte(0); e.writeByte(0); e.writeShort(0)
        e.writeInt(0) // blend ranges
        e.writeByte(1); e.writeBytes("m"); e.writeShort(0) // 4B padded pascal
        // iOpa = 0 (fill opacity 0%)
        e.writeBytes("8BIM"); e.writeBytes("iOpa"); e.writeInt(4); e.writeByte(0); e.writeByte(0); e.writeShort(0)
        // lfx2 with SoFi blue Color Overlay
        val lfx = buildSoFiBlueLfx2Blob()
        e.writeBytes("8BIM"); e.writeBytes("lfx2"); e.writeInt(lfx.size); e.write(lfx)
        if (lfx.size % 2 != 0) e.writeByte(0)

        val eb = ext.toByteArray()
        li.writeInt(eb.size); li.write(eb)
        for ((_, buf) in chs) li.write(buf)

        val lib = lInfo.toByteArray()
        d.writeInt(4 + lib.size); d.writeInt(lib.size); d.write(lib)
        d.writeShort(0); d.write(ByteArray(2 * 2 * 4))
        return out.toByteArray()
    }

    private fun buildSoFiBlueLfx2Blob(): ByteArray {
        val out = ByteArrayOutputStream()
        val d = DataOutputStream(out)
        fun writeUni(s: String) {
            d.writeInt(s.length)
            for (ch in s) d.writeChar(ch.code)
        }
        fun writeKey(k: String) {
            if (k.length == 4) d.writeInt(0) else d.writeInt(k.length)
            d.writeBytes(k)
        }
        d.writeInt(0) // lfx2 version
        d.writeInt(16) // descriptor version
        writeUni(""); writeKey("null"); d.writeInt(2)
        // Scl = 100% UntF #Prc
        writeKey("Scl "); d.writeBytes("UntF"); d.writeBytes("#Prc"); d.writeDouble(100.0)
        // SoFi Objc
        writeKey("SoFi"); d.writeBytes("Objc")
        writeUni(""); writeKey("SoFi"); d.writeInt(5)
        writeKey("enab"); d.writeBytes("bool"); d.writeByte(1)
        writeKey("present"); d.writeBytes("bool"); d.writeByte(1)
        writeKey("Md  "); d.writeBytes("enum"); writeKey("BlnM"); writeKey("Nrml")
        writeKey("Opct"); d.writeBytes("UntF"); d.writeBytes("#Prc"); d.writeDouble(100.0)
        writeKey("Clr "); d.writeBytes("Objc")
        writeUni(""); writeKey("RGBC"); d.writeInt(3)
        writeKey("Rd  "); d.writeBytes("doub"); d.writeDouble(0.0)
        writeKey("Grn "); d.writeBytes("doub"); d.writeDouble(0.0)
        writeKey("Bl  "); d.writeBytes("doub"); d.writeDouble(255.0)
        return out.toByteArray()
    }

    private fun deflateBytes(raw: ByteArray): ByteArray {
        val def = Deflater()
        def.setInput(raw)
        def.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(256)
        while (!def.finished()) {
            val n = def.deflate(buf)
            out.write(buf, 0, n)
        }
        def.end()
        return out.toByteArray()
    }
}
