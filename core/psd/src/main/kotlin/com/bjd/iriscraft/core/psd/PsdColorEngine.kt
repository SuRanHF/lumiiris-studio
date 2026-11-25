package com.bjd.iriscraft.core.psd

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-Kotlin ICC color profile & pixel channel converter aligned with Adobe Photoshop's
 * internal D50/D65 color management math:
 * - Reads ICC profiles embedded in PSD Image Resource `0x040F` (`Display P3`, `Adobe RGB`,
 *   `ProPhoto RGB`, `CMYK A2B0` `mft1`/`mft2`/`mAB `, `Grayscale kTRC`).
 * - Converts `RGB`, `CMYK`, `Grayscale`, `Indexed`, `Duotone`, and `CIE Lab` channels to sRGB.
 * - Un-premultiplies Photoshop Section 5 white-matte composite transparency when `layerCount < 0`.
 */
class PsdColorConverter private constructor(
    val colorMode: PsdColorMode,
    val profileName: String,
    val isIdentitySrgb: Boolean,
    private val rgbToSrgbMatrix: FloatArray?,   // 9-element matrix transforming linearized profile RGB -> linear sRGB
    private val rgbTrcLuts: Array<FloatArray>?, // 3 x 256 linearized input LUTs
    private val grayTrcLut: FloatArray?,        // 256 luminance LUT for Grayscale ICC
    private val cmykLut17: IntArray?            // 17^4 cached 0x00RRGGBB lookup table for CMYK (ink index 0..16 per axis)
) {

    fun convertRgbBytesToSrgbInt(rByte: Int, gByte: Int, bByte: Int): Int {
        if (isIdentitySrgb || rgbToSrgbMatrix == null || rgbTrcLuts == null) {
            return ((rByte and 0xFF) shl 16) or ((gByte and 0xFF) shl 8) or (bByte and 0xFF)
        }
        val lr = rgbTrcLuts[0][rByte and 0xFF]
        val lg = rgbTrcLuts[1][gByte and 0xFF]
        val lb = rgbTrcLuts[2][bByte and 0xFF]
        val sr = rgbToSrgbMatrix[0] * lr + rgbToSrgbMatrix[1] * lg + rgbToSrgbMatrix[2] * lb
        val sg = rgbToSrgbMatrix[3] * lr + rgbToSrgbMatrix[4] * lg + rgbToSrgbMatrix[5] * lb
        val sb = rgbToSrgbMatrix[6] * lr + rgbToSrgbMatrix[7] * lg + rgbToSrgbMatrix[8] * lb
        val rOut = linearToSrgbByte(sr)
        val gOut = linearToSrgbByte(sg)
        val bOut = linearToSrgbByte(sb)
        return (rOut shl 16) or (gOut shl 8) or bOut
    }

    fun convertGrayByteToSrgbInt(grayByte: Int): Int {
        val g = grayByte and 0xFF
        val lut = grayTrcLut ?: return (g shl 16) or (g shl 8) or g
        val linY = lut[g]
        val v = linearToSrgbByte(linY)
        return (v shl 16) or (v shl 8) or v
    }

    /**
     * Converts Photoshop inverted CMYK channel bytes (`255 = 0% ink`, `0 = 100% ink`) to 0x00RRGGBB sRGB.
     */
    fun convertPsdCmykBytesToSrgbInt(cByte: Int, mByte: Int, yByte: Int, kByte: Int): Int {
        val cInk = (255 - (cByte and 0xFF)) / 255f
        val mInk = (255 - (mByte and 0xFF)) / 255f
        val yInk = (255 - (yByte and 0xFF)) / 255f
        val kInk = (255 - (kByte and 0xFF)) / 255f
        return convertInkFractionsToSrgbInt(cInk, mInk, yInk, kInk)
    }

    /**
     * Converts standard `[0..1]` CMYK ink coverage fractions (used in `SoCo`/`GdFl`/`lfx2` CMYC descriptors) to sRGB.
     */
    fun convertInkFractionsToSrgbInt(cInk: Float, mInk: Float, yInk: Float, kInk: Float): Int {
        val lut = cmykLut17
        if (lut != null) {
            return sampleCmykLut17(lut, cInk.coerceIn(0f, 1f), mInk.coerceIn(0f, 1f), yInk.coerceIn(0f, 1f), kInk.coerceIn(0f, 1f))
        }
        return fallbackCoatedCmykInkToSrgbInt(cInk.coerceIn(0f, 1f), mInk.coerceIn(0f, 1f), yInk.coerceIn(0f, 1f), kInk.coerceIn(0f, 1f))
    }

    companion object {
        private val D50_TO_SRGB_MATRIX = floatArrayOf(
            3.1338561f, -1.6168667f, -0.4906146f,
            -0.9787684f, 1.9161415f, 0.0334540f,
            0.0719453f, -0.2289914f, 1.4052427f
        )

        private val LINEAR_TO_SRGB_TABLE = IntArray(4096) { i ->
            val lin = i / 4095.0
            val s = if (lin <= 0.0031308) lin * 12.92 else 1.055 * lin.pow(1.0 / 2.4) - 0.055
            (s * 255.0).roundToInt().coerceIn(0, 255)
        }

        fun identity(colorMode: PsdColorMode): PsdColorConverter =
            PsdColorConverter(colorMode, "Default", isIdentitySrgb = true, null, null, null, null)

        fun linearToSrgbByte(lin: Float): Int {
            val c = lin.coerceIn(0f, 1f)
            return LINEAR_TO_SRGB_TABLE[(c * 4095f + 0.5f).toInt().coerceIn(0, 4095)]
        }

        fun srgbByteToLinear(v: Int): Float {
            val f = (v and 0xFF) / 255f
            return if (f <= 0.04045f) f / 12.92f else ((f + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
        }

        fun fromIccProfile(colorMode: PsdColorMode, iccBytes: ByteArray): PsdColorConverter {
            if (iccBytes.size < 132 || readAscii(iccBytes, 36, 4) != "acsp") {
                return if (colorMode == PsdColorMode.CMYK) {
                    PsdColorConverter(colorMode, "Uncalibrated CMYK", false, null, null, null, null)
                } else {
                    identity(colorMode)
                }
            }

            val profileSpace = readAscii(iccBytes, 16, 4)
            val pcsSpace = readAscii(iccBytes, 20, 4)
            val versionMajor = iccBytes[8].toInt() and 0xFF
            val tags = parseTagTable(iccBytes)
            val desc = tags["desc"]?.let { parseProfileDesc(iccBytes, it.offset, it.size) }.orEmpty()

            if (colorMode == PsdColorMode.RGB && profileSpace == "RGB ") {
                if (desc.contains("sRGB", ignoreCase = true) && !desc.contains("linear", ignoreCase = true)) {
                    // Double-check red chromaticity matches sRGB D50 roughly before taking fast-path
                    val rXyz = tags["rXYZ"]?.let { parseXyzTag(iccBytes, it.offset, it.size) }
                    if (rXyz == null || (abs(rXyz[0] - 0.43607f) < 0.015f && abs(rXyz[1] - 0.22249f) < 0.015f)) {
                        return PsdColorConverter(colorMode, desc, isIdentitySrgb = true, null, null, null, null)
                    }
                }
                val rXyz = tags["rXYZ"]?.let { parseXyzTag(iccBytes, it.offset, it.size) }
                val gXyz = tags["gXYZ"]?.let { parseXyzTag(iccBytes, it.offset, it.size) }
                val bXyz = tags["bXYZ"]?.let { parseXyzTag(iccBytes, it.offset, it.size) }
                val rTrc = tags["rTRC"]?.let { parseTrcLut256(iccBytes, it.offset, it.size) }
                val gTrc = tags["gTRC"]?.let { parseTrcLut256(iccBytes, it.offset, it.size) }
                val bTrc = tags["bTRC"]?.let { parseTrcLut256(iccBytes, it.offset, it.size) }

                if (rXyz != null && gXyz != null && bXyz != null && rTrc != null && gTrc != null && bTrc != null) {
                    val mRgbToXyzD50 = floatArrayOf(
                        rXyz[0], gXyz[0], bXyz[0],
                        rXyz[1], gXyz[1], bXyz[1],
                        rXyz[2], gXyz[2], bXyz[2]
                    )
                    val combined = mul3x3(D50_TO_SRGB_MATRIX, mRgbToXyzD50)
                    val isNearIdentity =
                        abs(combined[0] - 1f) < 0.025f && abs(combined[4] - 1f) < 0.025f && abs(combined[8] - 1f) < 0.025f &&
                            abs(combined[1]) < 0.02f && abs(combined[2]) < 0.02f &&
                            abs(combined[3]) < 0.02f && abs(combined[5]) < 0.02f &&
                            abs(combined[6]) < 0.02f && abs(combined[7]) < 0.02f &&
                            abs(rTrc[128] - srgbByteToLinear(128)) < 0.015f
                    if (isNearIdentity) {
                        return PsdColorConverter(colorMode, desc.ifBlank { "sRGB" }, isIdentitySrgb = true, null, null, null, null)
                    }
                    return PsdColorConverter(
                        colorMode = colorMode,
                        profileName = desc.ifBlank { "ICC RGB" },
                        isIdentitySrgb = false,
                        rgbToSrgbMatrix = combined,
                        rgbTrcLuts = arrayOf(rTrc, gTrc, bTrc),
                        grayTrcLut = null,
                        cmykLut17 = null
                    )
                }
            }

            if (colorMode == PsdColorMode.GRAYSCALE && profileSpace == "GRAY") {
                val kTrc = tags["kTRC"]?.let { parseTrcLut256(iccBytes, it.offset, it.size) }
                if (kTrc != null) {
                    // Check if standard gamma ~2.2 / sRGB TRC (within ~1.5 gray levels)
                    val matchesSrgb = abs(linearToSrgbByte(kTrc[128]) - 128) <= 2 &&
                        abs(linearToSrgbByte(kTrc[64]) - 64) <= 2
                    return PsdColorConverter(
                        colorMode = colorMode,
                        profileName = desc.ifBlank { "ICC Gray" },
                        isIdentitySrgb = matchesSrgb,
                        rgbToSrgbMatrix = null,
                        rgbTrcLuts = null,
                        grayTrcLut = if (matchesSrgb) null else kTrc,
                        cmykLut17 = null
                    )
                }
            }

            if (colorMode == PsdColorMode.CMYK && profileSpace == "CMYK") {
                val a2b0 = tags["A2B0"] ?: tags["A2B1"]
                if (a2b0 != null) {
                    val lut17 = buildCmykLut17FromIcc(iccBytes, a2b0.offset, a2b0.size, pcsSpace, versionMajor)
                    if (lut17 != null) {
                        return PsdColorConverter(
                            colorMode = colorMode,
                            profileName = desc.ifBlank { "ICC CMYK" },
                            isIdentitySrgb = false,
                            rgbToSrgbMatrix = null,
                            rgbTrcLuts = null,
                            grayTrcLut = null,
                            cmykLut17 = lut17
                        )
                    }
                }
                return PsdColorConverter(colorMode, desc.ifBlank { "CMYK" }, false, null, null, null, null)
            }

            return if (colorMode == PsdColorMode.CMYK) {
                PsdColorConverter(colorMode, "CMYK", false, null, null, null, null)
            } else {
                identity(colorMode)
            }
        }

        fun labToSrgbInt(lByte: Int, aByte: Int, bByte: Int): Int {
            val lStar = (lByte and 0xFF) * (100f / 255f)
            val aStar = (aByte and 0xFF) - 128f
            val bStar = (bByte and 0xFF) - 128f
            return cieLabD50ToSrgbInt(lStar, aStar, bStar)
        }

        fun cieLabD50ToSrgbInt(lStar: Float, aStar: Float, bStar: Float): Int {
            val fy = (lStar + 16f) / 116f
            val fx = fy + aStar / 500f
            val fz = fy - bStar / 200f
            val delta = 6f / 29f
            val delta2 = delta * delta
            fun invF(t: Float): Float = if (t > delta) t * t * t else 3f * delta2 * (t - 4f / 29f)
            val x = 0.96422f * invF(fx)
            val y = 1.00000f * invF(fy)
            val z = 0.82521f * invF(fz)
            return xyzD50ToSrgbInt(x, y, z)
        }

        fun xyzD50ToSrgbInt(x: Float, y: Float, z: Float): Int {
            val r = linearToSrgbByte(D50_TO_SRGB_MATRIX[0] * x + D50_TO_SRGB_MATRIX[1] * y + D50_TO_SRGB_MATRIX[2] * z)
            val g = linearToSrgbByte(D50_TO_SRGB_MATRIX[3] * x + D50_TO_SRGB_MATRIX[4] * y + D50_TO_SRGB_MATRIX[5] * z)
            val b = linearToSrgbByte(D50_TO_SRGB_MATRIX[6] * x + D50_TO_SRGB_MATRIX[7] * y + D50_TO_SRGB_MATRIX[8] * z)
            return (r shl 16) or (g shl 8) or b
        }

        /**
         * Un-premultiplies an sRGB pixel that Photoshop pre-composited onto a solid white (255,255,255)
         * matte in Section 5 merged image data when `rawLayerCount < 0`.
         */
        fun unpremultiplyWhiteMatte(srgbInt: Int, alphaByte: Int): Int {
            val aInt = alphaByte and 0xFF
            if (aInt == 0) return 0
            if (aInt >= 255) return (0xFF shl 24) or (srgbInt and 0x00FFFFFF)
            val a = aInt / 255f
            val invMatte = 255f * (1f - a)
            val r = ((((srgbInt ushr 16) and 0xFF) - invMatte) / a).roundToInt().coerceIn(0, 255)
            val g = ((((srgbInt ushr 8) and 0xFF) - invMatte) / a).roundToInt().coerceIn(0, 255)
            val b = (((srgbInt and 0xFF) - invMatte) / a).roundToInt().coerceIn(0, 255)
            return (aInt shl 24) or (r shl 16) or (g shl 8) or b
        }

        /**
         * Empirical Coated-CMYK (FOGRA39/SWOP-like) analytical fallback when a CMYK PSD embeds no ICC profile.
         * Uses Neugebauer-style ink primary chromaticities & dot-gain curves rather than naive `C*K`.
         */
        fun fallbackCoatedCmykInkToSrgbInt(c: Float, m: Float, y: Float, k: Float): Int {
            // Subtle ink dot-gain curve typical of coated offset printing
            fun dg(v: Float): Float = v + 0.14f * v * (1f - v)
            val cc = dg(c); val mm = dg(m); val yy = dg(y); val kk = dg(k)
            val oneMinusC = 1f - cc
            val oneMinusM = 1f - mm
            val oneMinusY = 1f - yy
            val oneMinusK = 1f - kk

            // Neugebauer 16-inkant primaries in linear light (approximate Coated SWOP / Japan Color)
            val rLin = (oneMinusC * oneMinusM * oneMinusY * oneMinusK * 1.00f) +
                (cc * oneMinusM * oneMinusY * oneMinusK * 0.02f) +
                (oneMinusC * mm * oneMinusY * oneMinusK * 0.72f) +
                (oneMinusC * oneMinusM * yy * oneMinusK * 0.96f) +
                (oneMinusC * mm * yy * oneMinusK * 0.68f) +
                (cc * oneMinusM * yy * oneMinusK * 0.01f) +
                (cc * mm * oneMinusY * oneMinusK * 0.05f) +
                (cc * mm * yy * oneMinusK * 0.04f)
            val gLin = (oneMinusC * oneMinusM * oneMinusY * oneMinusK * 1.00f) +
                (cc * oneMinusM * oneMinusY * oneMinusK * 0.44f) +
                (oneMinusC * mm * oneMinusY * oneMinusK * 0.04f) +
                (oneMinusC * oneMinusM * yy * oneMinusK * 0.88f) +
                (oneMinusC * mm * yy * oneMinusK * 0.03f) +
                (cc * oneMinusM * yy * oneMinusK * 0.34f) +
                (cc * mm * oneMinusY * oneMinusK * 0.04f) +
                (cc * mm * yy * oneMinusK * 0.03f)
            val bLin = (oneMinusC * oneMinusM * oneMinusY * oneMinusK * 1.00f) +
                (cc * oneMinusM * oneMinusY * oneMinusK * 0.82f) +
                (oneMinusC * mm * oneMinusY * oneMinusK * 0.24f) +
                (oneMinusC * oneMinusM * yy * oneMinusK * 0.02f) +
                (oneMinusC * mm * yy * oneMinusK * 0.03f) +
                (cc * oneMinusM * yy * oneMinusK * 0.06f) +
                (cc * mm * oneMinusY * oneMinusK * 0.28f) +
                (cc * mm * yy * oneMinusK * 0.03f)

            val r = linearToSrgbByte(rLin.coerceIn(0f, 1f))
            val g = linearToSrgbByte(gLin.coerceIn(0f, 1f))
            val b = linearToSrgbByte(bLin.coerceIn(0f, 1f))
            return (r shl 16) or (g shl 8) or b
        }

        private fun sampleCmykLut17(lut: IntArray, c: Float, m: Float, y: Float, k: Float): Int {
            val fc = c * 16f; val fm = m * 16f; val fy = y * 16f; val fk = k * 16f
            val c0 = fc.toInt().coerceIn(0, 15); val tc = fc - c0
            val m0 = fm.toInt().coerceIn(0, 15); val tm = fm - m0
            val y0 = fy.toInt().coerceIn(0, 15); val ty = fy - y0
            val k0 = fk.toInt().coerceIn(0, 15); val tk = fk - k0

            val sC = 17 * 17 * 17
            val sM = 17 * 17
            val sY = 17
            var accR = 0f; var accG = 0f; var accB = 0f
            for (dc in 0..1) {
                val wc = if (dc == 0) 1f - tc else tc
                val baseC = (c0 + dc) * sC
                for (dm in 0..1) {
                    val wcm = wc * (if (dm == 0) 1f - tm else tm)
                    val baseCM = baseC + (m0 + dm) * sM
                    for (dy in 0..1) {
                        val wcmy = wcm * (if (dy == 0) 1f - ty else ty)
                        val baseCMY = baseCM + (y0 + dy) * sY
                        val p0 = lut[baseCMY + k0]
                        val p1 = lut[baseCMY + k0 + 1]
                        val w0 = wcmy * (1f - tk)
                        val w1 = wcmy * tk
                        accR += ((p0 ushr 16) and 0xFF) * w0 + ((p1 ushr 16) and 0xFF) * w1
                        accG += ((p0 ushr 8) and 0xFF) * w0 + ((p1 ushr 8) and 0xFF) * w1
                        accB += (p0 and 0xFF) * w0 + (p1 and 0xFF) * w1
                    }
                }
            }
            return (accR.roundToInt().coerceIn(0, 255) shl 16) or
                (accG.roundToInt().coerceIn(0, 255) shl 8) or
                accB.roundToInt().coerceIn(0, 255)
        }

        // ── ICC Binary Tag Parsing ────────────────────────────────────────────────

        private data class IccTag(val sig: String, val offset: Int, val size: Int)

        private fun parseTagTable(b: ByteArray): Map<String, IccTag> {
            val count = readInt32(b, 128).coerceIn(0, 256)
            val map = HashMap<String, IccTag>(count)
            var pos = 132
            for (i in 0 until count) {
                if (pos + 12 > b.size) break
                val sig = readAscii(b, pos, 4)
                val off = readInt32(b, pos + 4)
                val sz = readInt32(b, pos + 8)
                if (off >= 128 && sz >= 8 && off + sz <= b.size) {
                    map[sig] = IccTag(sig, off, sz)
                }
                pos += 12
            }
            return map
        }

        private fun parseProfileDesc(b: ByteArray, off: Int, sz: Int): String {
            if (sz < 12 || off + sz > b.size) return ""
            val type = readAscii(b, off, 4)
            return when (type) {
                "desc" -> {
                    val strLen = readInt32(b, off + 8).coerceIn(0, max(0, sz - 12))
                    if (strLen <= 0) "" else String(b, off + 12, strLen, Charsets.US_ASCII).trim('\u0000', ' ')
                }
                "mluc" -> {
                    if (sz < 28) "" else {
                        val recLen = readInt32(b, off + 20).coerceIn(0, sz)
                        val recOff = readInt32(b, off + 24)
                        if (recOff >= 16 && off + recOff + recLen <= b.size && recLen >= 2) {
                            String(b, off + recOff, recLen, Charsets.UTF_16BE).trim('\u0000', ' ')
                        } else ""
                    }
                }
                else -> ""
            }
        }

        private fun parseXyzTag(b: ByteArray, off: Int, sz: Int): FloatArray? {
            if (sz < 20 || off + 20 > b.size) return null
            if (readAscii(b, off, 4) != "XYZ ") return null
            return floatArrayOf(
                readS15Fixed16(b, off + 8),
                readS15Fixed16(b, off + 12),
                readS15Fixed16(b, off + 16)
            )
        }

        private fun parseTrcLut256(b: ByteArray, off: Int, sz: Int): FloatArray? {
            if (sz < 12 || off + sz > b.size) return null
            val type = readAscii(b, off, 4)
            return when (type) {
                "curv" -> {
                    val n = readInt32(b, off + 8).coerceAtLeast(0)
                    when {
                        n == 0 -> FloatArray(256) { it / 255f }
                        n == 1 && off + 14 <= b.size -> {
                            val gamma = readUInt16(b, off + 12) / 256.0
                            FloatArray(256) { (it / 255.0).pow(gamma).toFloat() }
                        }
                        n > 1 && off + 12 + n * 2 <= b.size -> {
                            FloatArray(256) { idx ->
                                val pos = (idx / 255.0) * (n - 1)
                                val i0 = pos.toInt().coerceIn(0, n - 1)
                                val i1 = (i0 + 1).coerceAtMost(n - 1)
                                val f = (pos - i0).toFloat()
                                val y0 = readUInt16(b, off + 12 + i0 * 2) / 65535f
                                val y1 = readUInt16(b, off + 12 + i1 * 2) / 65535f
                                (y0 + (y1 - y0) * f).coerceIn(0f, 1f)
                            }
                        }
                        else -> null
                    }
                }
                "para" -> {
                    if (off + 12 > b.size) return null
                    val funcType = readUInt16(b, off + 8)
                    val pCount = when (funcType) {
                        0 -> 1; 1 -> 3; 2 -> 4; 3 -> 5; 4 -> 7; else -> return null
                    }
                    if (off + 12 + pCount * 4 > b.size) return null
                    val p = FloatArray(pCount) { readS15Fixed16(b, off + 12 + it * 4) }
                    FloatArray(256) { idx -> evalParaCurve(funcType, p, idx / 255f) }
                }
                else -> null
            }
        }

        private fun evalParaCurve(funcType: Int, p: FloatArray, x: Float): Float {
            val v = when (funcType) {
                0 -> x.toDouble().pow(p[0].toDouble()).toFloat()
                1 -> {
                    val thr = if (p[1] != 0f) -p[2] / p[1] else 0f
                    if (x >= thr) (p[1] * x + p[2]).coerceAtLeast(0f).toDouble().pow(p[0].toDouble()).toFloat() else 0f
                }
                2 -> {
                    val thr = if (p[1] != 0f) -p[2] / p[1] else 0f
                    if (x >= thr) (p[1] * x + p[2]).coerceAtLeast(0f).toDouble().pow(p[0].toDouble()).toFloat() + p[3] else p[3]
                }
                3 -> {
                    if (x >= p[4]) (p[1] * x + p[2]).coerceAtLeast(0f).toDouble().pow(p[0].toDouble()).toFloat() else p[3] * x
                }
                4 -> {
                    if (x >= p[4]) (p[1] * x + p[2]).coerceAtLeast(0f).toDouble().pow(p[0].toDouble()).toFloat() + p[5] else p[3] * x + p[6]
                }
                else -> x
            }
            return v.coerceIn(0f, 1f)
        }

        private fun buildCmykLut17FromIcc(
            b: ByteArray,
            off: Int,
            sz: Int,
            pcsSpace: String,
            versionMajor: Int
        ): IntArray? {
            if (off + 48 > b.size || sz < 48) return null
            val type = readAscii(b, off, 4)
            return when (type) {
                "mft1", "mft2" -> {
                    val inCh = b[off + 8].toInt() and 0xFF
                    val outCh = b[off + 9].toInt() and 0xFF
                    val grid = b[off + 10].toInt() and 0xFF
                    if (inCh != 4 || outCh != 3 || grid < 2 || grid > 33) return null
                    val is16 = type == "mft2"
                    val inEntries: Int
                    val outEntries: Int
                    val tableStart: Int
                    if (is16) {
                        if (off + 52 > b.size) return null
                        inEntries = readUInt16(b, off + 48).coerceIn(2, 4096)
                        outEntries = readUInt16(b, off + 50).coerceIn(2, 4096)
                        tableStart = off + 52
                    } else {
                        inEntries = 256
                        outEntries = 256
                        tableStart = off + 48
                    }
                    val bps = if (is16) 2 else 1
                    val inTablesBytes = 4 * inEntries * bps
                    val clutPoints = grid * grid * grid * grid
                    val clutBytes = clutPoints * 3 * bps
                    val outTablesBytes = 3 * outEntries * bps
                    if (tableStart + inTablesBytes + clutBytes + outTablesBytes > off + sz) return null

                    val inTables = Array(4) { ch ->
                        val tOff = tableStart + ch * inEntries * bps
                        FloatArray(inEntries) { idx ->
                            if (is16) readUInt16(b, tOff + idx * 2) / 65535f else (b[tOff + idx].toInt() and 0xFF) / 255f
                        }
                    }
                    val clutOff = tableStart + inTablesBytes
                    val outTableOff = clutOff + clutBytes
                    val outTables = Array(3) { ch ->
                        val tOff = outTableOff + ch * outEntries * bps
                        FloatArray(outEntries) { idx ->
                            if (is16) readUInt16(b, tOff + idx * 2) / 65535f else (b[tOff + idx].toInt() and 0xFF) / 255f
                        }
                    }

                    val lut17 = IntArray(17 * 17 * 17 * 17)
                    var outIdx = 0
                    val gMinus1 = (grid - 1).toFloat()
                    for (ic in 0..16) {
                        val cIn = sample1d(inTables[0], ic / 16f) * gMinus1
                        for (im in 0..16) {
                            val mIn = sample1d(inTables[1], im / 16f) * gMinus1
                            for (iy in 0..16) {
                                val yIn = sample1d(inTables[2], iy / 16f) * gMinus1
                                for (ik in 0..16) {
                                    val kIn = sample1d(inTables[3], ik / 16f) * gMinus1
                                    val (p0, p1, p2) = sampleClut4D(b, clutOff, grid, is16, cIn, mIn, yIn, kIn)
                                    val o0 = sample1d(outTables[0], p0)
                                    val o1 = sample1d(outTables[1], p1)
                                    val o2 = sample1d(outTables[2], p2)
                                    lut17[outIdx++] = pcsToSrgbInt(pcsSpace, isIccV4Pcs = false, is16BitLut = is16, o0, o1, o2)
                                }
                            }
                        }
                    }
                    lut17
                }
                "mAB " -> {
                    val inCh = b[off + 8].toInt() and 0xFF
                    val outCh = b[off + 9].toInt() and 0xFF
                    if (inCh != 4 || outCh != 3) return null
                    val bOff = readInt32(b, off + 12)
                    val mOff = readInt32(b, off + 20)
                    val clutOffRel = readInt32(b, off + 24)
                    val aOff = readInt32(b, off + 28)
                    val matOff = readInt32(b, off + 16)
                    if (clutOffRel <= 0 || off + clutOffRel + 20 > off + sz) return null

                    val aCurves = if (aOff > 0) parseAlignedCurveSeries(b, off + aOff, 4, off + sz) else null
                    val mCurves = if (mOff > 0) parseAlignedCurveSeries(b, off + mOff, 3, off + sz) else null
                    val bCurves = if (bOff > 0) parseAlignedCurveSeries(b, off + bOff, 3, off + sz) else null
                    val matrix3x4 = if (matOff > 0 && off + matOff + 48 <= off + sz) {
                        FloatArray(12) { readS15Fixed16(b, off + matOff + it * 4) }
                    } else null

                    val cHeader = off + clutOffRel
                    val grids = IntArray(4) { b[cHeader + it].toInt() and 0xFF }
                    if (grids.any { it < 2 || it > 33 }) return null
                    val prec = b[cHeader + 16].toInt() and 0xFF
                    val is16 = prec == 2
                    val clutDataOff = cHeader + 20
                    val totalPts = grids[0] * grids[1] * grids[2] * grids[3] * 3 * (if (is16) 2 else 1)
                    if (clutDataOff + totalPts > off + sz) return null

                    val lut17 = IntArray(17 * 17 * 17 * 17)
                    var outIdx = 0
                    for (ic in 0..16) {
                        val cVal = (aCurves?.get(0)?.let { sample1d(it, ic / 16f) } ?: (ic / 16f)) * (grids[0] - 1)
                        for (im in 0..16) {
                            val mVal = (aCurves?.get(1)?.let { sample1d(it, im / 16f) } ?: (im / 16f)) * (grids[1] - 1)
                            for (iy in 0..16) {
                                val yVal = (aCurves?.get(2)?.let { sample1d(it, iy / 16f) } ?: (iy / 16f)) * (grids[2] - 1)
                                for (ik in 0..16) {
                                    val kVal = (aCurves?.get(3)?.let { sample1d(it, ik / 16f) } ?: (ik / 16f)) * (grids[3] - 1)
                                    var (x0, x1, x2) = sampleClut4DVariable(b, clutDataOff, grids, is16, cVal, mVal, yVal, kVal)
                                    if (mCurves != null) {
                                        x0 = sample1d(mCurves[0], x0)
                                        x1 = sample1d(mCurves[1], x1)
                                        x2 = sample1d(mCurves[2], x2)
                                    }
                                    if (matrix3x4 != null) {
                                        val nx0 = matrix3x4[0] * x0 + matrix3x4[1] * x1 + matrix3x4[2] * x2 + matrix3x4[9]
                                        val nx1 = matrix3x4[3] * x0 + matrix3x4[4] * x1 + matrix3x4[5] * x2 + matrix3x4[10]
                                        val nx2 = matrix3x4[6] * x0 + matrix3x4[7] * x1 + matrix3x4[8] * x2 + matrix3x4[11]
                                        x0 = nx0.coerceIn(0f, 1f); x1 = nx1.coerceIn(0f, 1f); x2 = nx2.coerceIn(0f, 1f)
                                    }
                                    if (bCurves != null) {
                                        x0 = sample1d(bCurves[0], x0)
                                        x1 = sample1d(bCurves[1], x1)
                                        x2 = sample1d(bCurves[2], x2)
                                    }
                                    lut17[outIdx++] = pcsToSrgbInt(pcsSpace, isIccV4Pcs = versionMajor >= 4, is16BitLut = is16, x0, x1, x2)
                                }
                            }
                        }
                    }
                    lut17
                }
                else -> null
            }
        }

        private fun parseAlignedCurveSeries(b: ByteArray, startOff: Int, count: Int, endLimit: Int): Array<FloatArray>? {
            val out = ArrayList<FloatArray>(count)
            var pos = startOff
            for (i in 0 until count) {
                if (pos + 12 > endLimit) return null
                val type = readAscii(b, pos, 4)
                val size: Int = when (type) {
                    "curv" -> {
                        val n = readInt32(b, pos + 8).coerceAtLeast(0)
                        12 + n * 2
                    }
                    "para" -> {
                        val ft = readUInt16(b, pos + 8)
                        val pc = when (ft) { 0 -> 1; 1 -> 3; 2 -> 4; 3 -> 5; 4 -> 7; else -> return null }
                        12 + pc * 4
                    }
                    else -> return null
                }
                val lut = parseTrcLut256(b, pos, size) ?: return null
                out += lut
                pos += (size + 3) and -4
            }
            return out.toTypedArray()
        }

        private fun pcsToSrgbInt(pcsSpace: String, isIccV4Pcs: Boolean, is16BitLut: Boolean, c0: Float, c1: Float, c2: Float): Int {
            return if (pcsSpace == "Lab ") {
                val lStar: Float
                val aStar: Float
                val bStar: Float
                if (!isIccV4Pcs && is16BitLut) {
                    // ICC v2 16-bit Lab: L = val * (65535 / 65280) * 100; ab = val * (65535/256) - 128
                    lStar = (c0 * 65535f / 65280f) * 100f
                    aStar = (c1 * 65535f / 256f) - 128f
                    bStar = (c2 * 65535f / 256f) - 128f
                } else {
                    lStar = c0 * 100f
                    aStar = c1 * 255f - 128f
                    bStar = c2 * 255f - 128f
                }
                cieLabD50ToSrgbInt(lStar, aStar, bStar)
            } else {
                // XYZ PCS: ICC v2/v4 XYZ encoding scales X,Y,Z by 1.99996948 (max = 1 + 32767/32768)
                val scale = 65535f / 32768f
                xyzD50ToSrgbInt(c0 * scale, c1 * scale, c2 * scale)
            }
        }

        private fun sample1d(table: FloatArray, x: Float): Float {
            val f = x.coerceIn(0f, 1f) * (table.size - 1)
            val i0 = f.toInt().coerceIn(0, table.size - 1)
            val i1 = (i0 + 1).coerceAtMost(table.size - 1)
            val t = f - i0
            return table[i0] + (table[i1] - table[i0]) * t
        }

        private fun sampleClut4D(
            b: ByteArray,
            clutOff: Int,
            grid: Int,
            is16: Boolean,
            c: Float,
            m: Float,
            y: Float,
            k: Float
        ): Triple<Float, Float, Float> = sampleClut4DVariable(b, clutOff, intArrayOf(grid, grid, grid, grid), is16, c, m, y, k)

        private fun sampleClut4DVariable(
            b: ByteArray,
            clutOff: Int,
            g: IntArray,
            is16: Boolean,
            c: Float,
            m: Float,
            y: Float,
            k: Float
        ): Triple<Float, Float, Float> {
            val c0 = c.toInt().coerceIn(0, max(0, g[0] - 2)); val tc = (c - c0).coerceIn(0f, 1f)
            val m0 = m.toInt().coerceIn(0, max(0, g[1] - 2)); val tm = (m - m0).coerceIn(0f, 1f)
            val y0 = y.toInt().coerceIn(0, max(0, g[2] - 2)); val ty = (y - y0).coerceIn(0f, 1f)
            val k0 = k.toInt().coerceIn(0, max(0, g[3] - 2)); val tk = (k - k0).coerceIn(0f, 1f)

            val sY = g[3]
            val sM = g[2] * sY
            val sC = g[1] * sM
            val bps = if (is16) 2 else 1
            var a0 = 0f; var a1 = 0f; var a2 = 0f

            for (dc in 0..1) {
                val wc = if (dc == 0) 1f - tc else tc
                val oC = (c0 + dc).coerceAtMost(g[0] - 1) * sC
                for (dm in 0..1) {
                    val wcm = wc * (if (dm == 0) 1f - tm else tm)
                    val oCM = oC + (m0 + dm).coerceAtMost(g[1] - 1) * sM
                    for (dy in 0..1) {
                        val wcmy = wcm * (if (dy == 0) 1f - ty else ty)
                        val oCMY = oCM + (y0 + dy).coerceAtMost(g[2] - 1) * sY
                        for (dk in 0..1) {
                            val w = wcmy * (if (dk == 0) 1f - tk else tk)
                            val ptOff = clutOff + (oCMY + (k0 + dk).coerceAtMost(g[3] - 1)) * 3 * bps
                            val v0 = if (is16) readUInt16(b, ptOff) / 65535f else (b[ptOff].toInt() and 0xFF) / 255f
                            val v1 = if (is16) readUInt16(b, ptOff + bps) / 65535f else (b[ptOff + 1].toInt() and 0xFF) / 255f
                            val v2 = if (is16) readUInt16(b, ptOff + bps * 2) / 65535f else (b[ptOff + 2].toInt() and 0xFF) / 255f
                            a0 += v0 * w; a1 += v1 * w; a2 += v2 * w
                        }
                    }
                }
            }
            return Triple(a0.coerceIn(0f, 1f), a1.coerceIn(0f, 1f), a2.coerceIn(0f, 1f))
        }

        private fun mul3x3(a: FloatArray, b: FloatArray): FloatArray = FloatArray(9) { idx ->
            val r = idx / 3
            val c = idx % 3
            a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
        }

        private fun readAscii(b: ByteArray, off: Int, len: Int): String =
            if (off < 0 || off + len > b.size) "" else String(b, off, len, Charsets.US_ASCII)

        private fun readUInt16(b: ByteArray, off: Int): Int =
            ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

        private fun readInt32(b: ByteArray, off: Int): Int =
            ((b[off].toInt() and 0xFF) shl 24) or
                ((b[off + 1].toInt() and 0xFF) shl 16) or
                ((b[off + 2].toInt() and 0xFF) shl 8) or
                (b[off + 3].toInt() and 0xFF)

        private fun readS15Fixed16(b: ByteArray, off: Int): Float = readInt32(b, off) / 65536f
    }
}
