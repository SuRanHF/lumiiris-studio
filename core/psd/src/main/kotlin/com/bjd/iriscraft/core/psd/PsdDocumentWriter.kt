package com.bjd.iriscraft.core.psd

import com.bjd.iriscraft.core.model.OutputColorMode
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class EncodedPsdLayer(
    val name: String,
    val width: Int,
    val height: Int,
    val ch0: Array<ByteArray>,
    val ch1: Array<ByteArray>,
    val ch2: Array<ByteArray>,
    val ch3: Array<ByteArray>?,
    val alpha: Array<ByteArray>,
    val hasTransparency: Boolean,
    val rowHasAlpha: BooleanArray? = null
)

/**
 * Pure-Kotlin Adobe Photoshop 8BPS (PSD v1 / PSB v2) writer matching LumiIris Desktop 1:1:
 * - Preserves exact 16.16 fixed-point physical PPI resolution (`0x03ED`)
 * - Preserves UTF-16BE Unicode layer names (`luni`) with 4-byte aligned Pascal ASCII fallback
 * - Uses PackBits RLE channel compression across all layer channels and Section 5 composite
 * - Writes Section 5 Maximize-Compatibility merged image data (white-matted when transparent)
 * - Supports both `RGB/8` and true `CMYK/8` 4-channel Coated ink separation (GCR/UCA/300% TAC)
 */
object PsdDocumentWriter {

    private val srgbTonalTable: FloatArray = FloatArray(256) { i ->
        (i / 255.0).pow(1.65).toFloat()
    }

    /**
     * Separates straight 8-bit sRGB into Adobe Photoshop inverted 8-bit Coated CMYK bytes
     * (`255 = 0% ink / paper white`, `0 = 100% ink`), packed into a 32-bit int:
     * `(psdC shl 24) or (psdM shl 16) or (psdY shl 8) or psdK`.
     */
    fun convertSrgbToPsdCmykPacked(r: Int, g: Int, b: Int): Int {
        val ri = r and 0xFF
        val gi = g and 0xFF
        val bi = b and 0xFF
        if (ri == 255 && gi == 255 && bi == 255) {
            return -1 // 0xFFFFFFFF -> (255, 255, 255, 255)
        }

        val rf = srgbTonalTable[ri]
        val gf = srgbTonalTable[gi]
        val bf = srgbTonalTable[bi]

        val c0 = 1f - rf
        val m0 = 1f - gf
        val y0 = 1f - bf

        val blueOverlap = max(0f, min(c0, m0) - y0)
        val greenOverlap = max(0f, min(c0, y0) - m0)
        val cP = (c0 - 0.08f * greenOverlap).coerceIn(0f, 1f)
        val mP = (m0 - 0.18f * blueOverlap).coerceIn(0f, 1f)
        val yP = y0.coerceIn(0f, 1f)

        val kRaw = min(cP, min(mP, yP))
        val k = if (kRaw <= 0.06f) 0f else 0.95f * ((kRaw - 0.06f) / 0.94f).toDouble().pow(1.15).toFloat()
        val uca = if (kRaw > 0.55f) 0.50f * ((kRaw - 0.55f) / 0.45f).toDouble().pow(1.35).toFloat() else 0f
        val gcrRemove = k * 0.78f - uca

        var c = (cP - gcrRemove * 0.92f).coerceIn(0f, 1f)
        var m = (mP - gcrRemove * 1.04f).coerceIn(0f, 1f)
        var y = (yP - gcrRemove * 1.05f).coerceIn(0f, 1f)

        val cmySum = c + m + y
        if (cmySum + k > 3.00f && cmySum > 0.001f) {
            val scale = (3.00f - k) / cmySum
            c *= scale
            m *= scale
            y *= scale
        }

        val psdC = ((1f - c) * 255f).roundToInt().coerceIn(0, 255)
        val psdM = ((1f - m) * 255f).roundToInt().coerceIn(0, 255)
        val psdY = ((1f - y) * 255f).roundToInt().coerceIn(0, 255)
        val psdK = ((1f - k) * 255f).roundToInt().coerceIn(0, 255)
        return (psdC shl 24) or (psdM shl 16) or (psdY shl 8) or psdK
    }

    /**
     * Encodes a layer directly from a flat straight-alpha ARGB_8888 pixel array.
     */
    fun encodeLayerFromArgb(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        layerName: String,
        colorMode: OutputColorMode = OutputColorMode.RGB
    ): EncodedPsdLayer {
        require(width > 0 && height > 0 && argbPixels.size >= width * height) {
            "无效的位图尺寸，无法编码 PSD 图层。"
        }
        return encodeLayerRowByRow(width, height, layerName, colorMode) { y, rowOut ->
            System.arraycopy(argbPixels, y * width, rowOut, 0, width)
        }
    }

    /**
     * Memory-efficient row-streaming layer encoder: allocates only single-row scratch buffers
     * (~5 * width bytes) instead of copying an entire high-DPI canvas into heap.
     */
    fun encodeLayerRowByRow(
        width: Int,
        height: Int,
        layerName: String,
        colorMode: OutputColorMode = OutputColorMode.RGB,
        fillRowArgb: (y: Int, rowOut: IntArray) -> Unit
    ): EncodedPsdLayer {
        require(width > 0 && height > 0) { "无效的位图尺寸，无法编码 PSD 图层。" }
        val isCmyk = colorMode == OutputColorMode.CMYK

        val layerCh0 = Array(height) { ByteArray(0) }
        val layerCh1 = Array(height) { ByteArray(0) }
        val layerCh2 = Array(height) { ByteArray(0) }
        val layerCh3 = if (isCmyk) Array(height) { ByteArray(0) } else null
        val layerA = Array(height) { ByteArray(0) }
        val rowHasAlpha = BooleanArray(height)

        val rowArgb = IntArray(width)
        val c0Row = ByteArray(width)
        val c1Row = ByteArray(width)
        val c2Row = ByteArray(width)
        val c3Row = if (isCmyk) ByteArray(width) else null
        val aRow = ByteArray(width)
        val packScratch = ByteArray(width + (width / 128) + 4)

        var hasTransparency = false
        for (y in 0 until height) {
            fillRowArgb(y, rowArgb)
            var anyTrans = false
            for (x in 0 until width) {
                val px = rowArgb[x]
                val a = (px ushr 24) and 0xFF
                if (a < 255) anyTrans = true
                val r = if (a == 0) 0 else (px ushr 16) and 0xFF
                val g = if (a == 0) 0 else (px ushr 8) and 0xFF
                val b = if (a == 0) 0 else px and 0xFF

                if (isCmyk) {
                    if (a == 0) {
                        c0Row[x] = 0xFF.toByte()
                        c1Row[x] = 0xFF.toByte()
                        c2Row[x] = 0xFF.toByte()
                        c3Row!![x] = 0xFF.toByte()
                    } else {
                        val packed = convertSrgbToPsdCmykPacked(r, g, b)
                        c0Row[x] = ((packed ushr 24) and 0xFF).toByte()
                        c1Row[x] = ((packed ushr 16) and 0xFF).toByte()
                        c2Row[x] = ((packed ushr 8) and 0xFF).toByte()
                        c3Row!![x] = (packed and 0xFF).toByte()
                    }
                } else {
                    c0Row[x] = r.toByte()
                    c1Row[x] = g.toByte()
                    c2Row[x] = b.toByte()
                }
                aRow[x] = a.toByte()
            }
            rowHasAlpha[y] = anyTrans
            if (anyTrans) hasTransparency = true
            layerCh0[y] = encodePackBitsRow(c0Row, width, packScratch)
            layerCh1[y] = encodePackBitsRow(c1Row, width, packScratch)
            layerCh2[y] = encodePackBitsRow(c2Row, width, packScratch)
            if (isCmyk) {
                layerCh3!![y] = encodePackBitsRow(c3Row!!, width, packScratch)
            }
            layerA[y] = encodePackBitsRow(aRow, width, packScratch)
        }

        return EncodedPsdLayer(
            name = layerName,
            width = width,
            height = height,
            ch0 = layerCh0,
            ch1 = layerCh1,
            ch2 = layerCh2,
            ch3 = layerCh3,
            alpha = layerA,
            hasTransparency = hasTransparency,
            rowHasAlpha = rowHasAlpha
        )
    }

    fun writeSingleLayerPsd(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        outputFile: File,
        dpi: Double = 300.0,
        layerName: String = "璃瞳 1:1 印刷排版",
        colorMode: OutputColorMode = OutputColorMode.RGB
    ) {
        val encoded = encodeLayerFromArgb(argbPixels, width, height, layerName, colorMode)
        writeMultiLayerPsd(
            width = width,
            height = height,
            fillMergedRowArgb = { y, rowOut ->
                System.arraycopy(argbPixels, y * width, rowOut, 0, width)
            },
            layersBottomToTop = listOf(encoded),
            outputFile = outputFile,
            dpi = dpi,
            colorMode = colorMode
        )
    }

    fun writeMultiLayerPsd(
        width: Int,
        height: Int,
        fillMergedRowArgb: (y: Int, rowOut: IntArray) -> Unit,
        layersBottomToTop: List<EncodedPsdLayer>,
        outputFile: File,
        dpi: Double = 300.0,
        colorMode: OutputColorMode = OutputColorMode.RGB
    ) {
        require(width > 0 && height > 0) { "无效的合并位图尺寸，无法导出 PSD。" }
        require(layersBottomToTop.isNotEmpty()) { "至少需要一个 PSD 图层。" }
        for (layer in layersBottomToTop) {
            require(layer.width == width && layer.height == height) {
                "图层「${layer.name}」尺寸 (${layer.width}x${layer.height}) 与画布 (${width}x${height}) 不一致。"
            }
        }

        outputFile.parentFile?.mkdirs()

        val isPsb = width > 30000 || height > 30000
        val isCmyk = colorMode == OutputColorMode.CMYK
        val effectiveDpi = (if (dpi > 1.0) dpi else 300.0).coerceIn(36.0, 4800.0)

        val merged0: Array<ByteArray>
        val merged1: Array<ByteArray>
        val merged2: Array<ByteArray>
        var merged3: Array<ByteArray>? = null
        var mergedA: Array<ByteArray>? = null
        var hasTransparency: Boolean

        if (layersBottomToTop.size == 1 && !layersBottomToTop[0].hasTransparency) {
            val single = layersBottomToTop[0]
            hasTransparency = false
            merged0 = single.ch0
            merged1 = single.ch1
            merged2 = single.ch2
            merged3 = single.ch3
        } else {
            val singleLayer = if (layersBottomToTop.size == 1) layersBottomToTop[0] else null
            val cachedRowFlags = singleLayer?.rowHasAlpha?.takeIf { it.size == height }

            val rowArgb = IntArray(width)
            val c0Row = ByteArray(width)
            val c1Row = ByteArray(width)
            val c2Row = ByteArray(width)
            val c3Row = if (isCmyk) ByteArray(width) else null
            val aRow = ByteArray(width)
            val packScratch = ByteArray(width + (width / 128) + 4)

            if (cachedRowFlags != null) {
                hasTransparency = singleLayer.hasTransparency
                mergedA = singleLayer.alpha
            } else {
                hasTransparency = false
            }

            merged0 = Array(height) { ByteArray(0) }
            merged1 = Array(height) { ByteArray(0) }
            merged2 = Array(height) { ByteArray(0) }
            if (isCmyk) merged3 = Array(height) { ByteArray(0) }
            val tempAlphaRows = if (singleLayer == null) Array(height) { ByteArray(0) } else null

            for (y in 0 until height) {
                if (cachedRowFlags != null && !cachedRowFlags[y]) {
                    val srcSingle = singleLayer!!
                    merged0[y] = srcSingle.ch0[y]
                    merged1[y] = srcSingle.ch1[y]
                    merged2[y] = srcSingle.ch2[y]
                    if (isCmyk) merged3!![y] = srcSingle.ch3!![y]
                    continue
                }

                fillMergedRowArgb(y, rowArgb)
                var rowAnyTrans = false
                for (x in 0 until width) {
                    val px = rowArgb[x]
                    val a = (px ushr 24) and 0xFF
                    if (a < 255) rowAnyTrans = true
                    aRow[x] = a.toByte()
                    var r = (px ushr 16) and 0xFF
                    var g = (px ushr 8) and 0xFF
                    var b = px and 0xFF
                    if (a < 255) {
                        val inv = 255 - a
                        r = (r * a + 255 * inv + 127) / 255
                        g = (g * a + 255 * inv + 127) / 255
                        b = (b * a + 255 * inv + 127) / 255
                    }
                    if (isCmyk) {
                        val packed = convertSrgbToPsdCmykPacked(r, g, b)
                        c0Row[x] = ((packed ushr 24) and 0xFF).toByte()
                        c1Row[x] = ((packed ushr 16) and 0xFF).toByte()
                        c2Row[x] = ((packed ushr 8) and 0xFF).toByte()
                        c3Row!![x] = (packed and 0xFF).toByte()
                    } else {
                        c0Row[x] = r.toByte()
                        c1Row[x] = g.toByte()
                        c2Row[x] = b.toByte()
                    }
                }
                if (rowAnyTrans) hasTransparency = true
                merged0[y] = encodePackBitsRow(c0Row, width, packScratch)
                merged1[y] = encodePackBitsRow(c1Row, width, packScratch)
                merged2[y] = encodePackBitsRow(c2Row, width, packScratch)
                if (isCmyk) merged3!![y] = encodePackBitsRow(c3Row!!, width, packScratch)
                if (tempAlphaRows != null) tempAlphaRows[y] = encodePackBitsRow(aRow, width, packScratch)
            }
            if (hasTransparency && mergedA == null) {
                mergedA = tempAlphaRows
            }
        }

        BufferedOutputStream(FileOutputStream(outputFile), 65536).use { out ->
            // ------------------------------------------------------------
            // Section 1: File Header (26 bytes)
            // ------------------------------------------------------------
            writeAscii(out, "8BPS")
            writeUInt16BE(out, if (isPsb) 2 else 1)
            for (i in 0 until 6) out.write(0)
            val docChannels = (if (isCmyk) 4 else 3) + (if (hasTransparency) 1 else 0)
            writeUInt16BE(out, docChannels)
            writeUInt32BE(out, height.toLong())
            writeUInt32BE(out, width.toLong())
            writeUInt16BE(out, 8) // 8 bits per channel
            writeUInt16BE(out, if (isCmyk) 4 else 3) // 4 = CMYK, 3 = RGB

            // ------------------------------------------------------------
            // Section 2: Color Mode Data (empty for RGB & CMYK)
            // ------------------------------------------------------------
            writeUInt32BE(out, 0L)

            // ------------------------------------------------------------
            // Section 3: Image Resources (0x03ED ResolutionInfo)
            // ------------------------------------------------------------
            val resourcesBytes = buildResolutionResourceSection(effectiveDpi)
            writeUInt32BE(out, resourcesBytes.size.toLong())
            out.write(resourcesBytes)

            // ------------------------------------------------------------
            // Section 4: Layer & Mask Information
            // ------------------------------------------------------------
            val layerCount = layersBottomToTop.size
            val extraBytesPerLayer = Array(layerCount) { ByteArray(0) }
            val layerChannelsList = Array<List<Pair<Short, Array<ByteArray>>>>(layerCount) { emptyList() }
            val channelLengthsPerLayer = Array(layerCount) { LongArray(0) }

            val rowLenFieldBytes = if (isPsb) 4L else 2L
            fun computeChannelDataByteLen(rows: Array<ByteArray>): Long {
                var sum = 2L + height * rowLenFieldBytes
                for (y in 0 until height) sum += rows[y].size
                return sum
            }

            var rawLayerInfoLen = 2L // int16 layer count
            for (li in 0 until layerCount) {
                val layer = layersBottomToTop[li]
                extraBytesPerLayer[li] = buildLayerExtraData(
                    unicodeName = layer.name,
                    asciiFallback = "LumiIris Layer ${li + 1}"
                )
                val includeAlpha = layerCount > 1 || layer.hasTransparency
                val chList = ArrayList<Pair<Short, Array<ByteArray>>>(5)
                if (includeAlpha) chList.add((-1).toShort() to layer.alpha)
                chList.add(0.toShort() to layer.ch0)
                chList.add(1.toShort() to layer.ch1)
                chList.add(2.toShort() to layer.ch2)
                if (isCmyk && layer.ch3 != null) chList.add(3.toShort() to layer.ch3)
                layerChannelsList[li] = chList

                val chLens = LongArray(chList.size)
                var layerPayload = 0L
                for (ci in chList.indices) {
                    chLens[ci] = computeChannelDataByteLen(chList[ci].second)
                    layerPayload += chLens[ci]
                }
                channelLengthsPerLayer[li] = chLens

                val recordHeaderLen = 16L + 2L + chList.size * (2L + (if (isPsb) 8L else 4L)) +
                    12L + 4L + extraBytesPerLayer[li].size
                rawLayerInfoLen += recordHeaderLen + layerPayload
            }

            val layerInfoPadding = if ((rawLayerInfoLen and 1L) != 0L) 1L else 0L
            val paddedLayerInfoLen = rawLayerInfoLen + layerInfoPadding
            val layerInfoLenFieldSize = if (isPsb) 8L else 4L
            val layerMaskTotalLen = layerInfoLenFieldSize + paddedLayerInfoLen + 4L

            writePsbLength(out, isPsb, layerMaskTotalLen)
            writePsbLength(out, isPsb, paddedLayerInfoLen)
            writeInt16BE(out, (if (hasTransparency) -layerCount else layerCount).toShort())

            // All layer records (bottom to top)
            for (li in 0 until layerCount) {
                val chList = layerChannelsList[li]
                val chLens = channelLengthsPerLayer[li]
                val extraBytes = extraBytesPerLayer[li]

                writeInt32BE(out, 0) // Top
                writeInt32BE(out, 0) // Left
                writeInt32BE(out, height) // Bottom
                writeInt32BE(out, width) // Right
                writeUInt16BE(out, chList.size)
                for (ci in chList.indices) {
                    writeInt16BE(out, chList[ci].first)
                    writePsbLength(out, isPsb, chLens[ci])
                }

                writeAscii(out, "8BIM")
                writeAscii(out, "norm")
                out.write(255) // Opacity
                out.write(0)   // Clipping: base
                out.write(0)   // Flags: visible
                out.write(0)   // Filler
                writeUInt32BE(out, extraBytes.size.toLong())
                out.write(extraBytes)
            }

            // All layers' channel image data (matching record order)
            for (li in 0 until layerCount) {
                val chList = layerChannelsList[li]
                for (ci in chList.indices) {
                    val rows = chList[ci].second
                    writeUInt16BE(out, 1) // PackBits RLE
                    for (y in 0 until height) {
                        if (isPsb) writeUInt32BE(out, rows[y].size.toLong())
                        else writeUInt16BE(out, rows[y].size)
                    }
                    for (y in 0 until height) {
                        out.write(rows[y])
                    }
                }
            }

            if (layerInfoPadding > 0L) out.write(0)

            // Global Layer Mask Info (empty)
            writeUInt32BE(out, 0L)

            // ------------------------------------------------------------
            // Section 5: Merged Composite Image Data (PackBits RLE)
            // ------------------------------------------------------------
            writeUInt16BE(out, 1) // PackBits RLE
            val mergedChannels = ArrayList<Array<ByteArray>>(5).apply {
                add(merged0)
                add(merged1)
                add(merged2)
                val m3 = merged3
                if (isCmyk && m3 != null) add(m3)
                val mA = mergedA
                if (hasTransparency && mA != null) add(mA)
            }

            // All scanline byte counts first (channel-major)
            for (chRows in mergedChannels) {
                for (y in 0 until height) {
                    if (isPsb) writeUInt32BE(out, chRows[y].size.toLong())
                    else writeUInt16BE(out, chRows[y].size)
                }
            }
            // Followed by all compressed scanlines
            for (chRows in mergedChannels) {
                for (y in 0 until height) {
                    out.write(chRows[y])
                }
            }
            out.flush()
        }
    }

    internal fun encodePackBitsRow(
        row: ByteArray,
        len: Int = row.size,
        scratch: ByteArray = ByteArray(len + (len / 128) + 4)
    ): ByteArray {
        if (len <= 0) return ByteArray(0)
        var outPos = 0
        var i = 0
        while (i < len) {
            var run = 1
            while (i + run < len && run < 128 && row[i + run] == row[i]) {
                run++
            }
            if (run >= 3) {
                scratch[outPos++] = (-(run - 1)).toByte()
                scratch[outPos++] = row[i]
                i += run
                continue
            }

            val litStart = i
            while (i < len && (i - litStart) < 128) {
                if (i + 2 < len && row[i] == row[i + 1] && row[i] == row[i + 2]) {
                    break
                }
                i++
            }
            val litLen = i - litStart
            scratch[outPos++] = (litLen - 1).toByte()
            System.arraycopy(row, litStart, scratch, outPos, litLen)
            outPos += litLen
        }
        return scratch.copyOf(outPos)
    }

    private fun buildResolutionResourceSection(dpi: Double): ByteArray {
        val ms = ByteArrayOutputStream(32)
        writeAscii(ms, "8BIM")
        writeUInt16BE(ms, 0x03ED)
        ms.write(0) // Empty Pascal name
        ms.write(0) // Pad name to 2 bytes
        writeUInt32BE(ms, 16L)

        val fixedPpi = (dpi * 65536.0).roundToLong() and 0xFFFFFFFFL
        writeUInt32BE(ms, fixedPpi) // hRes (16.16 fixed)
        writeUInt16BE(ms, 1)        // hResUnit: pixels per inch
        writeUInt16BE(ms, 2)        // widthUnit: cm
        writeUInt32BE(ms, fixedPpi) // vRes (16.16 fixed)
        writeUInt16BE(ms, 1)        // vResUnit: pixels per inch
        writeUInt16BE(ms, 2)        // heightUnit: cm
        return ms.toByteArray()
    }

    private fun buildLayerExtraData(unicodeName: String, asciiFallback: String): ByteArray {
        val ms = ByteArrayOutputStream(96)
        writeUInt32BE(ms, 0L) // Layer mask data (none)
        writeUInt32BE(ms, 0L) // Layer blending ranges (none)

        // Pascal string padded to 4-byte multiple
        val trimmedAscii = asciiFallback.take(250)
        val asciiBytes = trimmedAscii.toByteArray(Charsets.US_ASCII)
        ms.write(asciiBytes.size and 0xFF)
        ms.write(asciiBytes)
        val pascalTotal = 1 + asciiBytes.size
        val pascalPad = (4 - (pascalTotal % 4)) % 4
        for (i in 0 until pascalPad) ms.write(0)

        // Additional Layer Information: UTF-16BE Unicode Layer Name ('luni')
        val cleanName = unicodeName.takeIf { it.isNotBlank() } ?: trimmedAscii
        val utf16 = cleanName.toByteArray(Charsets.UTF_16BE)
        val rawLuniLen = 4 + utf16.size
        val luniPad = (4 - (rawLuniLen % 4)) % 4
        writeAscii(ms, "8BIM")
        writeAscii(ms, "luni")
        writeUInt32BE(ms, (rawLuniLen + luniPad).toLong())
        writeUInt32BE(ms, cleanName.length.toLong())
        ms.write(utf16)
        for (i in 0 until luniPad) ms.write(0)

        return ms.toByteArray()
    }

    private fun writeAscii(out: OutputStream, ascii: String) {
        for (i in ascii.indices) {
            out.write(ascii[i].code and 0x7F)
        }
    }

    private fun writeUInt16BE(out: OutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeInt16BE(out: OutputStream, value: Short) {
        val v = value.toInt()
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeUInt32BE(out: OutputStream, value: Long) {
        out.write(((value ushr 24) and 0xFFL).toInt())
        out.write(((value ushr 16) and 0xFFL).toInt())
        out.write(((value ushr 8) and 0xFFL).toInt())
        out.write((value and 0xFFL).toInt())
    }

    private fun writeInt32BE(out: OutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writePsbLength(out: OutputStream, isPsb: Boolean, value: Long) {
        if (isPsb) {
            out.write(((value ushr 56) and 0xFFL).toInt())
            out.write(((value ushr 48) and 0xFFL).toInt())
            out.write(((value ushr 40) and 0xFFL).toInt())
            out.write(((value ushr 32) and 0xFFL).toInt())
            out.write(((value ushr 24) and 0xFFL).toInt())
            out.write(((value ushr 16) and 0xFFL).toInt())
            out.write(((value ushr 8) and 0xFFL).toInt())
            out.write((value and 0xFFL).toInt())
        } else {
            writeUInt32BE(out, value)
        }
    }
}
