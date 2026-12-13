package com.bjd.iriscraft.core.image

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.Inflater
import kotlin.math.min

/**
 * Lightweight binary header scanner that extracts embedded physical print resolution (PPI / DPI)
 * without decoding full image pixels.
 *
 * Supported formats:
 * - **PNG**: `pHYs` chunk (pixels per meter -> PPI via `* 0.0254`)
 * - **JPEG**: `APP0` (`JFIF\0`) and `APP1` (`Exif\0\0` TIFF IFD0 `0x011A`/`0x011B`/`0x0128`)
 * - **PSD / PSB**: `8BPS` Section 3 Image Resource `0x03ED` (16.16 fixed-point resolution)
 * - **BMP**: DIB header `biXPelsPerMeter` / `biYPelsPerMeter`
 */
object ImageMetadataHelper {

    private const val MIN_VALID_DPI = 36.0
    private const val MAX_VALID_DPI = 4800.0
    private const val MAX_HEADER_SCAN_BYTES = 256 * 1024

    fun readPhysicalDpi(context: Context, uri: Uri): Pair<Double, Double>? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                readPhysicalDpi(stream)
            }
        }.getOrNull()
    }

    fun readPhysicalDpi(file: File): Pair<Double, Double>? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            file.inputStream().use { stream ->
                readPhysicalDpi(stream)
            }
        }.getOrNull()
    }

    fun readPhysicalDpi(stream: InputStream): Pair<Double, Double>? {
        val header = readPrefix(stream, MAX_HEADER_SCAN_BYTES)
        if (header.size < 12) return null
        return readPhysicalDpi(header)
    }

    fun readPhysicalDpi(bytes: ByteArray): Pair<Double, Double>? {
        if (bytes.size < 12) return null
        return when {
            isPng(bytes) -> parsePngPhysDpi(bytes)
            isJpeg(bytes) -> parseJpegDpi(bytes)
            isPsd(bytes) -> parsePsdResolutionDpi(bytes)
            isBmp(bytes) -> parseBmpDpi(bytes)
            else -> null
        }?.let { (x, y) ->
            if (x in MIN_VALID_DPI..MAX_VALID_DPI && y in MIN_VALID_DPI..MAX_VALID_DPI) x to y else null
        }
    }

    private fun readPrefix(stream: InputStream, maxBytes: Int): ByteArray {
        val buf = ByteArray(maxBytes)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buf, total, maxBytes - total)
            if (read <= 0) break
            total += read
        }
        return if (total == maxBytes) buf else buf.copyOf(total)
    }

    private fun isPng(b: ByteArray): Boolean =
        b.size >= 8 &&
            (b[0].toInt() and 0xFF) == 0x89 &&
            b[1] == 'P'.code.toByte() &&
            b[2] == 'N'.code.toByte() &&
            b[3] == 'G'.code.toByte() &&
            b[4] == 0x0D.toByte() &&
            b[5] == 0x0A.toByte() &&
            b[6] == 0x1A.toByte() &&
            b[7] == 0x0A.toByte()

    private fun parsePngPhysDpi(b: ByteArray): Pair<Double, Double>? {
        var pos = 8
        while (pos + 12 <= b.size) {
            val len = readInt32BE(b, pos)
            if (len < 0) break
            val type0 = b[pos + 4].toInt() and 0xFF
            val type1 = b[pos + 5].toInt() and 0xFF
            val type2 = b[pos + 6].toInt() and 0xFF
            val type3 = b[pos + 7].toInt() and 0xFF
            val dataStart = pos + 8
            if (type0 == 'p'.code && type1 == 'H'.code && type2 == 'Y'.code && type3 == 's'.code &&
                len == 9 && dataStart + 9 <= b.size
            ) {
                val unit = b[dataStart + 8].toInt() and 0xFF
                if (unit == 1) { // meters
                    val pxPerMeterX = readUInt32BE(b, dataStart).toDouble()
                    val pxPerMeterY = readUInt32BE(b, dataStart + 4).toDouble()
                    if (pxPerMeterX > 0.0 && pxPerMeterY > 0.0) {
                        return (pxPerMeterX * 0.0254) to (pxPerMeterY * 0.0254)
                    }
                }
                return null
            }
            if (type0 == 'I'.code && type1 == 'D'.code && type2 == 'A'.code && type3 == 'T'.code) {
                break // pHYs must appear before IDAT per PNG spec
            }
            val next = dataStart.toLong() + len.toLong() + 4L
            if (next <= pos || next > b.size) break
            pos = next.toInt()
        }
        return null
    }

    private fun isJpeg(b: ByteArray): Boolean =
        b.size >= 4 && (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xFF) == 0xD8

    private fun parseJpegDpi(b: ByteArray): Pair<Double, Double>? {
        var pos = 2
        var jfifFallback: Pair<Double, Double>? = null
        while (pos + 4 <= b.size) {
            if ((b[pos].toInt() and 0xFF) != 0xFF) break
            while (pos < b.size && (b[pos].toInt() and 0xFF) == 0xFF) pos++
            if (pos >= b.size) break
            val marker = b[pos].toInt() and 0xFF
            pos++
            if (marker == 0xD9 || marker == 0xDA) break // EOI or SOS
            if (pos + 2 > b.size) break
            val segLen = readUInt16BE(b, pos)
            if (segLen < 2 || pos + segLen > b.size) break
            val segStart = pos + 2
            val segDataLen = segLen - 2

            if (marker == 0xE0 && segDataLen >= 14 &&
                b[segStart] == 'J'.code.toByte() &&
                b[segStart + 1] == 'F'.code.toByte() &&
                b[segStart + 2] == 'I'.code.toByte() &&
                b[segStart + 3] == 'F'.code.toByte() &&
                b[segStart + 4] == 0.toByte()
            ) {
                val units = b[segStart + 7].toInt() and 0xFF
                val xDen = readUInt16BE(b, segStart + 8).toDouble()
                val yDen = readUInt16BE(b, segStart + 10).toDouble()
                if (units == 1 && xDen > 0.0 && yDen > 0.0) {
                    jfifFallback = xDen to yDen
                } else if (units == 2 && xDen > 0.0 && yDen > 0.0) {
                    jfifFallback = (xDen * 2.54) to (yDen * 2.54)
                }
            } else if (marker == 0xE1 && segDataLen >= 14 &&
                b[segStart] == 'E'.code.toByte() &&
                b[segStart + 1] == 'x'.code.toByte() &&
                b[segStart + 2] == 'i'.code.toByte() &&
                b[segStart + 3] == 'f'.code.toByte() &&
                b[segStart + 4] == 0.toByte() &&
                b[segStart + 5] == 0.toByte()
            ) {
                val exifDpi = parseTiffIfd0Dpi(b, segStart + 6, segDataLen - 6)
                if (exifDpi != null) return exifDpi
            }
            pos += segLen
        }
        return jfifFallback
    }

    private fun parseTiffIfd0Dpi(b: ByteArray, tiffBase: Int, length: Int): Pair<Double, Double>? {
        val end = min(b.size, tiffBase + length)
        if (tiffBase + 8 > end) return null
        val littleEndian = when {
            b[tiffBase] == 'I'.code.toByte() && b[tiffBase + 1] == 'I'.code.toByte() -> true
            b[tiffBase] == 'M'.code.toByte() && b[tiffBase + 1] == 'M'.code.toByte() -> false
            else -> return null
        }
        fun u16(off: Int): Int = if (littleEndian) readUInt16LE(b, off) else readUInt16BE(b, off)
        fun u32(off: Int): Long = if (littleEndian) readUInt32LE(b, off) else readUInt32BE(b, off)

        if (u16(tiffBase + 2) != 42) return null
        val ifd0Rel = u32(tiffBase + 4).toInt()
        val ifdPos = tiffBase + ifd0Rel
        if (ifdPos < tiffBase || ifdPos + 2 > end) return null

        val entryCount = u16(ifdPos)
        var xRes: Double? = null
        var yRes: Double? = null
        var unit = 2 // TIFF default = inches

        for (i in 0 until entryCount) {
            val ePos = ifdPos + 2 + i * 12
            if (ePos + 12 > end) break
            val tag = u16(ePos)
            val type = u16(ePos + 2)
            val count = u32(ePos + 4)
            when (tag) {
                0x011A, 0x011B -> if (type == 5 && count >= 1L) {
                    val valOff = tiffBase + u32(ePos + 8).toInt()
                    if (valOff >= tiffBase && valOff + 8 <= end) {
                        val num = u32(valOff).toDouble()
                        val den = u32(valOff + 4).toDouble()
                        if (den > 0.0 && num > 0.0) {
                            val v = num / den
                            if (tag == 0x011A) xRes = v else yRes = v
                        }
                    }
                }
                0x0128 -> if (type == 3 && count >= 1L) {
                    unit = u16(ePos + 8)
                }
            }
        }
        val rx = xRes ?: yRes ?: return null
        val ry = yRes ?: rx
        return when (unit) {
            2 -> rx to ry
            3 -> (rx * 2.54) to (ry * 2.54)
            else -> null
        }
    }

    private fun isPsd(b: ByteArray): Boolean =
        b.size >= 34 &&
            b[0] == '8'.code.toByte() &&
            b[1] == 'B'.code.toByte() &&
            b[2] == 'P'.code.toByte() &&
            b[3] == 'S'.code.toByte()

    private fun parsePsdResolutionDpi(b: ByteArray): Pair<Double, Double>? {
        var pos = 26
        if (pos + 4 > b.size) return null
        val colorModeLen = readUInt32BE(b, pos)
        pos += 4
        if (colorModeLen < 0 || pos + colorModeLen + 4 > b.size) return null
        pos += colorModeLen.toInt()

        val resourcesLen = readUInt32BE(b, pos)
        pos += 4
        val resEnd = min(b.size.toLong(), pos.toLong() + resourcesLen).toInt()
        while (pos + 12 <= resEnd) {
            if (b[pos] != '8'.code.toByte() || b[pos + 1] != 'B'.code.toByte() ||
                b[pos + 2] != 'I'.code.toByte() || b[pos + 3] != 'M'.code.toByte()
            ) {
                break
            }
            val resId = readUInt16BE(b, pos + 4)
            pos += 6
            val nameLen = b[pos].toInt() and 0xFF
            val paddedName = if ((nameLen + 1) % 2 == 0) nameLen + 1 else nameLen + 2
            pos += paddedName
            if (pos + 4 > resEnd) break
            val dataLen = readUInt32BE(b, pos).toInt()
            pos += 4
            if (resId == 0x03ED && dataLen >= 16 && pos + 16 <= resEnd) {
                val hResRaw = readUInt32BE(b, pos) / 65536.0
                val hUnit = readUInt16BE(b, pos + 4)
                val vResRaw = readUInt32BE(b, pos + 8) / 65536.0
                val vUnit = readUInt16BE(b, pos + 12)
                val hPpi = if (hUnit == 2) hResRaw * 2.54 else hResRaw
                val vPpi = if (vUnit == 2) vResRaw * 2.54 else vResRaw
                if (hPpi > 0.0 && vPpi > 0.0) return hPpi to vPpi
            }
            val paddedData = if (dataLen % 2 == 0) dataLen else dataLen + 1
            if (paddedData < 0 || pos + paddedData > resEnd) break
            pos += paddedData
        }
        return null
    }

    private fun isBmp(b: ByteArray): Boolean =
        b.size >= 54 && b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte()

    private fun parseBmpDpi(b: ByteArray): Pair<Double, Double>? {
        val dibSize = readUInt32LE(b, 14)
        if (dibSize < 40 || b.size < 46) return null
        val xPpm = readUInt32LE(b, 38).toDouble()
        val yPpm = readUInt32LE(b, 42).toDouble()
        if (xPpm <= 0.0 || yPpm <= 0.0) return null
        return (xPpm * 0.0254) to (yPpm * 0.0254)
    }

    private fun readUInt16BE(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun readUInt16LE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun readInt32BE(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun readUInt32BE(b: ByteArray, off: Int): Long =
        readInt32BE(b, off).toLong() and 0xFFFFFFFFL

    private fun readUInt32LE(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24)

    /**
     * Extracts embedded ICC color profile bytes from PNG (`iCCP`), JPEG (`APP2 ICC_PROFILE\0`),
     * or PSD (`8BPS` Image Resource `0x040F`) headers for PC v1.3.6 color-profile parity.
     */
    fun extractEmbeddedIccProfile(context: Context, uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            extractEmbeddedIccProfile(readPrefix(stream, 1024 * 1024))
        }
    }.getOrNull()

    fun extractEmbeddedIccProfile(file: File): ByteArray? {
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            file.inputStream().use { stream ->
                extractEmbeddedIccProfile(readPrefix(stream, 1024 * 1024))
            }
        }.getOrNull()
    }

    fun extractEmbeddedIccProfile(bytes: ByteArray): ByteArray? {
        if (bytes.size < 16) return null
        val raw = when {
            isPng(bytes) -> parsePngIccProfile(bytes)
            isJpeg(bytes) -> parseJpegIccProfile(bytes)
            isPsd(bytes) -> parsePsdIccProfile(bytes)
            else -> null
        } ?: return null
        return if (raw.size >= 128 &&
            raw[36] == 'a'.code.toByte() && raw[37] == 'c'.code.toByte() &&
            raw[38] == 's'.code.toByte() && raw[39] == 'p'.code.toByte()
        ) raw else null
    }

    fun persistEmbeddedIccIfPresent(bytes: ByteArray, targetDir: File, baseName: String = "src"): String? {
        val icc = extractEmbeddedIccProfile(bytes) ?: return null
        return runCatching {
            targetDir.mkdirs()
            val hash = icc.contentHashCode().toUInt().toString(16)
            val out = File(targetDir, "${baseName}_$hash.icc")
            if (!out.exists()) out.writeBytes(icc)
            out.absolutePath
        }.getOrNull()
    }

    private fun parsePngIccProfile(b: ByteArray): ByteArray? {
        var pos = 8
        while (pos + 12 <= b.size) {
            val len = readInt32BE(b, pos)
            if (len < 0) break
            val dataStart = pos + 8
            val t0 = b[pos + 4].toInt() and 0xFF
            val t1 = b[pos + 5].toInt() and 0xFF
            val t2 = b[pos + 6].toInt() and 0xFF
            val t3 = b[pos + 7].toInt() and 0xFF
            if (t0 == 'i'.code && t1 == 'C'.code && t2 == 'C'.code && t3 == 'P'.code && dataStart + len <= b.size) {
                var nul = dataStart
                while (nul < dataStart + len && b[nul] != 0.toByte()) nul++
                val compStart = nul + 2 // null terminator + compression method byte (0 = deflate)
                if (compStart < dataStart + len && b[nul + 1] == 0.toByte()) {
                    return runCatching {
                        val inflater = Inflater()
                        inflater.setInput(b, compStart, dataStart + len - compStart)
                        val out = ByteArrayOutputStream()
                        val tmp = ByteArray(4096)
                        while (!inflater.finished()) {
                            val n = inflater.inflate(tmp)
                            if (n <= 0) break
                            out.write(tmp, 0, n)
                            if (out.size() > 4 * 1024 * 1024) break
                        }
                        inflater.end()
                        out.toByteArray()
                    }.getOrNull()
                }
            }
            if (t0 == 'I'.code && t1 == 'D'.code && t2 == 'A'.code && t3 == 'T'.code) break
            val next = dataStart.toLong() + len.toLong() + 4L
            if (next <= pos || next > b.size) break
            pos = next.toInt()
        }
        return null
    }

    private fun parseJpegIccProfile(b: ByteArray): ByteArray? {
        var pos = 2
        val chunks = sortedMapOf<Int, ByteArray>()
        var expectedCount = 0
        while (pos + 4 <= b.size) {
            if ((b[pos].toInt() and 0xFF) != 0xFF) break
            while (pos < b.size && (b[pos].toInt() and 0xFF) == 0xFF) pos++
            if (pos >= b.size) break
            val marker = b[pos].toInt() and 0xFF
            pos++
            if (marker == 0xD9 || marker == 0xDA) break
            if (pos + 2 > b.size) break
            val segLen = readUInt16BE(b, pos)
            if (segLen < 2 || pos + segLen > b.size) break
            val segStart = pos + 2
            val segDataLen = segLen - 2
            if (marker == 0xE2 && segDataLen > 14 &&
                String(b, segStart, 12, Charsets.US_ASCII) == "ICC_PROFILE\u0000"
            ) {
                val seqNo = b[segStart + 12].toInt() and 0xFF
                val total = b[segStart + 13].toInt() and 0xFF
                if (seqNo in 1..total && total > 0) {
                    expectedCount = total
                    chunks[seqNo] = b.copyOfRange(segStart + 14, segStart + segDataLen)
                }
            }
            pos += segLen
        }
        if (expectedCount == 0 || chunks.size != expectedCount) return null
        val out = ByteArrayOutputStream()
        for (i in 1..expectedCount) {
            chunks[i]?.let { out.write(it) } ?: return null
        }
        return out.toByteArray()
    }

    private fun parsePsdIccProfile(b: ByteArray): ByteArray? {
        if (b.size < 34) return null
        var pos = 26
        val colorModeLen = readUInt32BE(b, pos)
        pos += 4
        if (pos + colorModeLen > b.size) return null
        pos += colorModeLen.toInt()
        if (pos + 4 > b.size) return null
        val resLen = readUInt32BE(b, pos)
        pos += 4
        val resEnd = min(b.size.toLong(), pos.toLong() + resLen).toInt()
        while (pos + 12 <= resEnd) {
            if (b[pos] != '8'.code.toByte() || b[pos + 1] != 'B'.code.toByte() ||
                b[pos + 2] != 'I'.code.toByte() || b[pos + 3] != 'M'.code.toByte()
            ) break
            pos += 4
            val resId = readUInt16BE(b, pos)
            pos += 2
            val nameLen = b[pos].toInt() and 0xFF
            val paddedName = if ((nameLen + 1) % 2 == 0) nameLen + 1 else nameLen + 2
            pos += paddedName
            if (pos + 4 > resEnd) break
            val dataLen = readUInt32BE(b, pos).toInt()
            pos += 4
            if (resId == 0x040F && dataLen >= 128 && pos + dataLen <= resEnd) {
                return b.copyOfRange(pos, pos + dataLen)
            }
            val paddedData = if (dataLen % 2 == 0) dataLen else dataLen + 1
            if (paddedData < 0 || pos + paddedData > resEnd) break
            pos += paddedData
        }
        return null
    }
}
