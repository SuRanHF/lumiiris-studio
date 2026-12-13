package com.bjd.iriscraft.core.image

import com.bjd.iriscraft.core.model.EyeAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import kotlin.math.sqrt

class PcParityImagingTests {

    @Test
    fun `PhotoshopResampler preserves alpha boundaries without dark fringe or overshoot`() {
        val w = 32
        val h = 32
        val src = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = x - 15.5f
                val dy = y - 15.5f
                src[y * w + x] = if (sqrt(dx * dx + dy * dy) <= 10f) 0xFFFF88CC.toInt() else 0x00000000
            }
        }
        val down = PhotoshopResampler.resizeArgb(src, w, h, 16, 16)
        assertEquals(16 * 16, down.size)
        // Center pixel stays exact pure color without overshoot
        assertEquals(0xFFFF88CC.toInt(), down[8 * 16 + 8])
        // No opaque pixel may drop below source RGB (no black halo fringe!)
        for (px in down) {
            val a = (px ushr 24) and 0xFF
            if (a > 10) {
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                assertTrue("Expected no dark fringe, got ($r,$g,$b) a=$a", r >= 250 && g >= 132 && b >= 200)
            }
        }
        val up = PhotoshopResampler.resizeArgb(src, w, h, 48, 48)
        assertEquals(48 * 48, up.size)
        assertEquals(0xFFFF88CC.toInt(), up[24 * 48 + 24])
    }

    @Test
    fun `EyeColorFamilyMatcher groups same outer iris colorway with distinct center pupil motif`() {
        fun synthEye(outerArgb: Int, centerArgb: Int): OuterIrisFingerprint {
            val s = 64
            val px = IntArray(s * s)
            for (y in 0 until s) {
                for (x in 0 until s) {
                    val nx = ((x + 0.5f) / s - 0.5f) * 2f
                    val ny = ((y + 0.5f) / s - 0.5f) * 2f
                    val r = sqrt(nx * nx + ny * ny)
                    px[y * s + x] = when {
                        r > 0.95f -> 0x00000000
                        r < 0.30f -> centerArgb
                        else -> outerArgb
                    }
                }
            }
            return EyeColorFamilyMatcher.extractFromArgb(px, s, s)
        }

        val bluePlain = synthEye(0xFF2563EB.toInt(), 0xFF111827.toInt())
        val blueHeart = synthEye(0xFF2563EB.toInt(), 0xFFFFB6C1.toInt()) // pink heart pupil
        val rosePlain = synthEye(0xFFDB2777.toInt(), 0xFF111827.toInt())

        val assets = listOf(
            EyeAsset(id = "a1", name = "蓝普通", localBitmapPath = "", nominalDiameterMm = 14f),
            EyeAsset(id = "a2", name = "蓝爱心", localBitmapPath = "", nominalDiameterMm = 14f),
            EyeAsset(id = "a3", name = "粉普通", localBitmapPath = "", nominalDiameterMm = 14f)
        )
        val families = EyeColorFamilyMatcher.detectFamiliesFromFingerprints(
            assets,
            arrayOf(bluePlain, blueHeart, rosePlain)
        )
        assertEquals(1, families.size)
        assertEquals(listOf("a1", "a2"), families[0].memberAssetIds)
    }

    @Test
    fun `ImageMetadataHelper extracts deflated iCCP ICC profile from PNG bytes`() {
        // Synthetic 128-byte valid ICC header with "acsp" signature at offset 36
        val fakeIcc = ByteArray(128) { (it and 0xFF).toByte() }
        fakeIcc[36] = 'a'.code.toByte()
        fakeIcc[37] = 'c'.code.toByte()
        fakeIcc[38] = 's'.code.toByte()
        fakeIcc[39] = 'p'.code.toByte()

        val deflater = Deflater()
        deflater.setInput(fakeIcc)
        deflater.finish()
        val compBuf = ByteArray(256)
        val compLen = deflater.deflate(compBuf)
        deflater.end()

        val payload = ByteArrayOutputStream().apply {
            write("sRGB".toByteArray(Charsets.US_ASCII))
            write(0) // NUL
            write(0) // deflate method
            write(compBuf, 0, compLen)
        }.toByteArray()

        val png = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
            write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(payload.size).array())
            write("iCCP".toByteArray(Charsets.US_ASCII))
            write(payload)
            write(ByteArray(4)) // dummy CRC
        }.toByteArray()

        val extracted = ImageMetadataHelper.extractEmbeddedIccProfile(png)
        assertNotNull(extracted)
        assertEquals(128, extracted!!.size)
        assertEquals('a'.code.toByte(), extracted[36])
    }
}
