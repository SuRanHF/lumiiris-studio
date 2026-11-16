package com.bjd.iriscraft.core.psd

import com.bjd.iriscraft.core.model.PsdLayerNode
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class PsdColorMode(val code: Int, val label: String) {
    BITMAP(0, "Bitmap"),
    GRAYSCALE(1, "Grayscale"),
    INDEXED(2, "Indexed"),
    RGB(3, "RGB"),
    CMYK(4, "CMYK"),
    MULTICHANNEL(7, "Multichannel"),
    DUOTONE(8, "Duotone"),
    LAB(9, "Lab"),
    UNKNOWN(-1, "Unknown");

    companion object {
        fun fromCode(code: Int): PsdColorMode = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

data class PsdHeader(
    val isPsb: Boolean,
    val channels: Int,
    val height: Int,
    val width: Int,
    val depth: Int,
    val colorMode: PsdColorMode,
    val dpi: Int = 300
)

data class DecodedRaster(
    val width: Int,
    val height: Int,
    val argbPixels: IntArray
)

data class ChannelFileSlice(
    val channelId: Int,
    val fileOffset: Long,
    val dataLength: Long
)

data class ParsedPsdLayer(
    val node: PsdLayerNode,
    val sectionDividerType: Int, // 0=normal, 1=open folder, 2=closed folder, 3=bounding divider
    val channelSlices: List<ChannelFileSlice> = emptyList()
)

data class ParsedPsdDocument(
    val header: PsdHeader,
    val paletteBytes: ByteArray,
    val layersTopToBottom: List<ParsedPsdLayer>,
    val mergedImageFileOffset: Long,
    val hasMergedImage: Boolean
)

/**
 * Streaming, zero-OOM binary parser for Adobe Photoshop PSD / PSB files.
 *
 * Key memory safety guarantee:
 * - [parseMetadata] uses [RandomAccessFile] to read ONLY headers, DPI, Unicode layer names (`luni`),
 *   group hierarchy (`lsct`), and byte offsets of channel payloads — NEVER buffering full PSD bytes
 *   or all layer pixel arrays simultaneously in JVM heap.
 * - [decodeMergedComposite] and [decodeLayerRaster] seek directly to the target layer/composite
 *   offset and downsample scanline-by-scanline on the fly.
 */
class PsdBinaryParser {

    fun parseMetadata(file: File): ParsedPsdDocument {
        RandomAccessFile(file, "r").use { raf ->
            return parseMetadataFromSource(RafSource(raf))
        }
    }

    fun parseMetadata(bytes: ByteArray): ParsedPsdDocument {
        return parseMetadataFromSource(ByteArraySource(bytes))
    }

    fun decodeMergedComposite(
        file: File,
        doc: ParsedPsdDocument,
        maxOutputDimension: Int = 1600
    ): DecodedRaster? {
        if (!doc.hasMergedImage) return null
        RandomAccessFile(file, "r").use { raf ->
            val src = RafSource(raf)
            src.seek(doc.mergedImageFileOffset)
            return readMergedImageStreaming(src, doc.header, doc.paletteBytes, maxOutputDimension)
        }
    }

    fun decodeMergedComposite(
        bytes: ByteArray,
        doc: ParsedPsdDocument,
        maxOutputDimension: Int = 1600
    ): DecodedRaster? {
        if (!doc.hasMergedImage) return null
        val src = ByteArraySource(bytes)
        src.seek(doc.mergedImageFileOffset)
        return readMergedImageStreaming(src, doc.header, doc.paletteBytes, maxOutputDimension)
    }

    fun decodeLayerRaster(
        file: File,
        doc: ParsedPsdDocument,
        layer: ParsedPsdLayer,
        maxOutputDimension: Int = 1400
    ): DecodedRaster? {
        RandomAccessFile(file, "r").use { raf ->
            return decodeLayerRasterFromSource(RafSource(raf), doc, layer, maxOutputDimension)
        }
    }

    fun decodeLayerRaster(
        bytes: ByteArray,
        doc: ParsedPsdDocument,
        layer: ParsedPsdLayer,
        maxOutputDimension: Int = 1400
    ): DecodedRaster? {
        return decodeLayerRasterFromSource(ByteArraySource(bytes), doc, layer, maxOutputDimension)
    }

    private fun parseMetadataFromSource(src: BinarySource): ParsedPsdDocument {
        src.seek(0L)
        val sig = src.readAscii(4)
        require(sig == "8BPS") { "无效的 PSD 文件头标识: $sig" }
        val version = src.readUInt16()
        require(version == 1 || version == 2) { "不支持的 PSD 版本: $version" }
        val isPsb = version == 2
        src.skip(6)
        val channels = src.readUInt16()
        val height = src.readUInt32().toInt()
        val width = src.readUInt32().toInt()
        val depth = src.readUInt16()
        val colorMode = PsdColorMode.fromCode(src.readUInt16())

        require(width > 0 && height > 0) { "PSD 画布尺寸无效: ${width}x${height}" }
        require(depth == 8 || depth == 16) { "暂仅支持 8-bit 或 16-bit PSD（当前为 ${depth}-bit）" }

        // Color Mode Data
        val colorDataLen = src.readUInt32()
        val paletteBytes = if (colorDataLen in 1..4096) src.readBytes(colorDataLen.toInt()) else {
            src.skip(colorDataLen)
            ByteArray(0)
        }

        // Image Resources (extract 0x03ED DPI)
        val resourcesLen = src.readUInt32()
        val resourcesEnd = src.position() + resourcesLen
        var dpi = 300
        while (src.position() + 8 <= resourcesEnd) {
            val resSig = src.readAscii(4)
            if (resSig != "8BIM") break
            val resId = src.readUInt16()
            val pascalLen = src.readUInt8()
            val namePad = if ((1 + pascalLen) % 2 != 0) 1 else 0
            src.skip((pascalLen + namePad).toLong())
            if (src.position() + 4 > resourcesEnd) break
            val blockSize = src.readUInt32()
            val blockStart = src.position()
            if (resId == 0x03ED && blockSize >= 16) {
                val hResFixed = src.readUInt32()
                val parsedDpi = (hResFixed ushr 16).toInt()
                if (parsedDpi in 36..2400) dpi = parsedDpi
            }
            val paddedBlockSize = if (blockSize % 2L != 0L) blockSize + 1L else blockSize
            src.seek(min(resourcesEnd, blockStart + paddedBlockSize))
        }
        src.seek(resourcesEnd)

        val header = PsdHeader(isPsb, channels, height, width, depth, colorMode, dpi)

        // Layer & Mask Information (metadata + channel offsets ONLY)
        val layerMaskTotalLen = if (isPsb) src.readUInt64() else src.readUInt32()
        val layerMaskEnd = min(src.length(), src.position() + layerMaskTotalLen)
        val parsedLayersBottomToTop = mutableListOf<ParsedPsdLayer>()

        if (layerMaskTotalLen > 0L && src.position() < layerMaskEnd) {
            val layerInfoLen = if (isPsb) src.readUInt64() else src.readUInt32()
            if (layerInfoLen > 0L && src.position() + 2 <= layerMaskEnd) {
                val layerCount = abs(src.readInt16())
                val records = ArrayList<RawLayerRecord>(layerCount)
                for (i in 0 until layerCount) {
                    if (src.position() >= layerMaskEnd) break
                    records += readLayerRecord(src, i, isPsb, layerMaskEnd)
                }
                for (rec in records) {
                    val slices = ArrayList<ChannelFileSlice>(rec.channels.size)
                    for (ch in rec.channels) {
                        val chStart = src.position()
                        val chEnd = min(layerMaskEnd, chStart + ch.length)
                        if (ch.id in -1..3) {
                            slices += ChannelFileSlice(ch.id, chStart, chEnd - chStart)
                        }
                        src.seek(chEnd)
                    }
                    parsedLayersBottomToTop += ParsedPsdLayer(
                        node = PsdLayerNode(
                            id = "layer_${rec.index}",
                            name = rec.name,
                            depth = 0,
                            isGroup = rec.sectionDividerType == 1 || rec.sectionDividerType == 2,
                            visible = rec.visible,
                            opacity = rec.opacity,
                            blendKey = rec.blendKey,
                            boundsLeft = rec.left,
                            boundsTop = rec.top,
                            boundsRight = rec.right,
                            boundsBottom = rec.bottom
                        ),
                        sectionDividerType = rec.sectionDividerType,
                        channelSlices = slices
                    )
                }
            }
        }
        src.seek(layerMaskEnd)

        val mergedOffset = src.position()
        val hasMerged = (src.length() - mergedOffset) >= 2L
        val hierarchical = buildLayerHierarchy(parsedLayersBottomToTop)

        return ParsedPsdDocument(
            header = header,
            paletteBytes = paletteBytes,
            layersTopToBottom = hierarchical,
            mergedImageFileOffset = mergedOffset,
            hasMergedImage = hasMerged
        )
    }

    private data class ChannelSpec(val id: Int, val length: Long)

    private data class RawLayerRecord(
        val index: Int,
        val top: Int,
        val left: Int,
        val bottom: Int,
        val right: Int,
        val channels: List<ChannelSpec>,
        val blendKey: String,
        val opacity: Float,
        val visible: Boolean,
        val name: String,
        val sectionDividerType: Int
    )

    private fun readLayerRecord(
        src: BinarySource,
        index: Int,
        isPsb: Boolean,
        sectionEnd: Long
    ): RawLayerRecord {
        val top = src.readInt32()
        val left = src.readInt32()
        val bottom = src.readInt32()
        val right = src.readInt32()
        val channelCount = src.readUInt16()
        val channels = ArrayList<ChannelSpec>(channelCount)
        for (c in 0 until channelCount) {
            val chId = src.readInt16()
            val chLen = if (isPsb) src.readUInt64() else src.readUInt32()
            channels += ChannelSpec(chId, chLen)
        }
        val blendSig = src.readAscii(4)
        val blendKey = if (blendSig == "8BIM") src.readAscii(4) else "norm"
        val opacityByte = src.readUInt8()
        src.readUInt8() // clipping
        val flags = src.readUInt8()
        src.readUInt8() // filler
        val extraLen = src.readUInt32()
        val extraEnd = min(sectionEnd, src.position() + extraLen)

        var layerName = "图层 ${index + 1}"
        var dividerType = 0

        if (src.position() + 4 <= extraEnd) {
            val maskLen = src.readUInt32()
            src.skip(min(maskLen, extraEnd - src.position()))
        }
        if (src.position() + 4 <= extraEnd) {
            val blendRangesLen = src.readUInt32()
            src.skip(min(blendRangesLen, extraEnd - src.position()))
        }
        if (src.position() < extraEnd) {
            val pascalLen = src.readUInt8()
            val avail = min(pascalLen.toLong(), extraEnd - src.position()).toInt()
            val rawNameBytes = src.readBytes(avail)
            if (rawNameBytes.isNotEmpty()) {
                layerName = String(rawNameBytes, Charsets.UTF_8).trim().ifEmpty { layerName }
            }
            val total = 1 + pascalLen
            val pad = (4 - (total % 4)) % 4
            src.skip(min(pad.toLong(), extraEnd - src.position()))
        }

        while (src.position() + 12 <= extraEnd) {
            if (!src.peekIsSignature()) {
                var aligned = false
                for (skipTry in 1..3) {
                    if (src.position() + 12 <= extraEnd) {
                        src.skip(1)
                        if (src.peekIsSignature()) {
                            aligned = true
                            break
                        }
                    }
                }
                if (!aligned) break
            }
            val sig = src.readAscii(4)
            if (sig != "8BIM" && sig != "8B64") break
            val key = src.readAscii(4)
            val isLongKey = isPsb && key in LONG_PSB_KEYS
            val dataLen = if (isLongKey) src.readUInt64() else src.readUInt32()
            val blockStart = src.position()
            val safeEnd = min(extraEnd, blockStart + dataLen)

            when (key) {
                "luni" -> {
                    if (blockStart + 4 <= safeEnd) {
                        val charCount = src.readUInt32().toInt()
                        val byteCount = min(charCount * 2, (safeEnd - src.position()).toInt())
                        if (byteCount > 0) {
                            val utf16Bytes = src.readBytes(byteCount)
                            val decoded = String(utf16Bytes, Charsets.UTF_16BE).trimEnd('\u0000')
                            if (decoded.isNotEmpty()) layerName = decoded
                        }
                    }
                }
                "lsct", "lsdk" -> {
                    if (blockStart + 4 <= safeEnd) {
                        dividerType = src.readInt32()
                    }
                }
            }
            val padded = if (dataLen % 2L != 0L) dataLen + 1L else dataLen
            src.seek(min(extraEnd, blockStart + padded))
        }

        src.seek(extraEnd)
        return RawLayerRecord(
            index = index,
            top = top,
            left = left,
            bottom = bottom,
            right = right,
            channels = channels,
            blendKey = blendKey,
            opacity = opacityByte / 255f,
            visible = (flags and 0x02) == 0,
            name = layerName,
            sectionDividerType = dividerType
        )
    }

    private fun buildLayerHierarchy(bottomToTop: List<ParsedPsdLayer>): List<ParsedPsdLayer> {
        val topToBottom = bottomToTop.asReversed()
        val result = ArrayList<ParsedPsdLayer>(topToBottom.size)
        val groupStack = ArrayDeque<String>()

        for (layer in topToBottom) {
            when (layer.sectionDividerType) {
                1, 2 -> {
                    val parentId = groupStack.lastOrNull()
                    val node = layer.node.copy(depth = groupStack.size, isGroup = true, parentGroupId = parentId)
                    result += layer.copy(node = node)
                    groupStack.addLast(node.id)
                }
                3 -> {
                    if (groupStack.isNotEmpty()) groupStack.removeLast()
                }
                else -> {
                    val parentId = groupStack.lastOrNull()
                    val node = layer.node.copy(depth = groupStack.size, isGroup = false, parentGroupId = parentId)
                    result += layer.copy(node = node)
                }
            }
        }
        return result
    }

    private fun decodeLayerRasterFromSource(
        src: BinarySource,
        doc: ParsedPsdDocument,
        layer: ParsedPsdLayer,
        maxOutputDimension: Int
    ): DecodedRaster? {
        val w = (layer.node.boundsRight - layer.node.boundsLeft).coerceAtLeast(0)
        val h = (layer.node.boundsBottom - layer.node.boundsTop).coerceAtLeast(0)
        if (w <= 0 || h <= 0 || layer.channelSlices.isEmpty()) return null

        val step = computeDownsampleStep(w, h, maxOutputDimension)
        val outW = ceilDiv(w, step)
        val outH = ceilDiv(h, step)
        val channelDownsampled = HashMap<Int, ByteArray>()

        for (slice in layer.channelSlices) {
            if (slice.dataLength < 2L) continue
            src.seek(slice.fileOffset)
            val compression = src.readUInt16()
            val endLimit = slice.fileOffset + slice.dataLength
            val downsampled = decodeChannelDownsampled(
                src = src,
                compression = compression,
                srcW = w,
                srcH = h,
                depth = doc.header.depth,
                isPsb = doc.header.isPsb,
                step = step,
                outW = outW,
                outH = outH,
                limitEnd = endLimit
            )
            if (downsampled != null) {
                channelDownsampled[slice.channelId] = downsampled
            }
        }

        if (channelDownsampled.isEmpty()) return null
        return assembleDownsampledArgb(
            outW = outW,
            outH = outH,
            colorMode = doc.header.colorMode,
            paletteBytes = doc.paletteBytes,
            ch0 = channelDownsampled[0],
            ch1 = channelDownsampled[1],
            ch2 = channelDownsampled[2],
            ch3 = channelDownsampled[3],
            alpha = channelDownsampled[-1]
        )
    }

    private fun readMergedImageStreaming(
        src: BinarySource,
        header: PsdHeader,
        paletteBytes: ByteArray,
        maxOutputDimension: Int
    ): DecodedRaster? {
        if (src.length() - src.position() < 2L) return null
        val compression = src.readUInt16()
        val w = header.width
        val h = header.height
        val chCount = header.channels.coerceAtMost(5)
        val step = computeDownsampleStep(w, h, maxOutputDimension)
        val outW = ceilDiv(w, step)
        val outH = ceilDiv(h, step)
        val channels = arrayOfNulls<ByteArray>(chCount)
        val bytesPerSample = header.depth / 8
        val srcRowBytes = w * bytesPerSample

        when (compression) {
            0 -> {
                val rowBuf = ByteArray(srcRowBytes)
                for (c in 0 until chCount) {
                    val outCh = ByteArray(outW * outH)
                    var oy = 0
                    for (sy in 0 until h) {
                        if (src.length() - src.position() < srcRowBytes) return null
                        if (sy % step == 0 && oy < outH) {
                            src.readFully(rowBuf)
                            sampleRowInto(rowBuf, bytesPerSample, step, outW, outCh, oy * outW)
                            oy++
                        } else {
                            src.skip(srcRowBytes.toLong())
                        }
                    }
                    channels[c] = outCh
                }
            }
            1 -> {
                val totalRows = chCount * h
                val rowLengths = IntArray(totalRows)
                for (i in 0 until totalRows) {
                    rowLengths[i] = if (header.isPsb) src.readUInt32().toInt() else src.readUInt16()
                }
                val rowBuf = ByteArray(srcRowBytes)
                for (c in 0 until chCount) {
                    val outCh = ByteArray(outW * outH)
                    var oy = 0
                    for (sy in 0 until h) {
                        val compLen = rowLengths[c * h + sy].coerceAtMost((src.length() - src.position()).toInt().coerceAtLeast(0))
                        if (sy % step == 0 && oy < outH) {
                            val comp = src.readBytes(compLen)
                            rowBuf.fill(0)
                            decodePackBitsRow(comp, rowBuf, 0, srcRowBytes)
                            sampleRowInto(rowBuf, bytesPerSample, step, outW, outCh, oy * outW)
                            oy++
                        } else {
                            src.skip(compLen.toLong())
                        }
                    }
                    channels[c] = outCh
                }
            }
            2, 3 -> {
                val remaining = (src.length() - src.position()).toInt().coerceAtLeast(0)
                val compressed = src.readBytes(remaining)
                val inflater = Inflater()
                inflater.setInput(compressed)
                val rowBuf = ByteArray(srcRowBytes)
                try {
                    for (c in 0 until chCount) {
                        val outCh = ByteArray(outW * outH)
                        var oy = 0
                        for (sy in 0 until h) {
                            if (!inflateExact(inflater, rowBuf)) break
                            if (compression == 3) {
                                applyHorizontalPredictionRow(rowBuf, w, bytesPerSample)
                            }
                            if (sy % step == 0 && oy < outH) {
                                sampleRowInto(rowBuf, bytesPerSample, step, outW, outCh, oy * outW)
                                oy++
                            }
                        }
                        channels[c] = outCh
                    }
                } finally {
                    inflater.end()
                }
            }
            else -> return null
        }

        val alpha = when {
            header.colorMode == PsdColorMode.GRAYSCALE && chCount >= 2 -> channels[1]
            header.colorMode == PsdColorMode.RGB && chCount >= 4 -> channels[3]
            header.colorMode == PsdColorMode.CMYK && chCount >= 5 -> channels[4]
            else -> null
        }

        return assembleDownsampledArgb(
            outW = outW,
            outH = outH,
            colorMode = header.colorMode,
            paletteBytes = paletteBytes,
            ch0 = channels.getOrNull(0),
            ch1 = channels.getOrNull(1),
            ch2 = channels.getOrNull(2),
            ch3 = channels.getOrNull(3),
            alpha = alpha
        )
    }

    private fun decodeChannelDownsampled(
        src: BinarySource,
        compression: Int,
        srcW: Int,
        srcH: Int,
        depth: Int,
        isPsb: Boolean,
        step: Int,
        outW: Int,
        outH: Int,
        limitEnd: Long
    ): ByteArray? {
        val bytesPerSample = depth / 8
        val srcRowBytes = srcW * bytesPerSample
        val outCh = ByteArray(outW * outH)
        val rowBuf = ByteArray(srcRowBytes)

        when (compression) {
            0 -> {
                var oy = 0
                for (sy in 0 until srcH) {
                    val avail = (limitEnd - src.position()).coerceAtLeast(0L)
                    if (avail < srcRowBytes) break
                    if (sy % step == 0 && oy < outH) {
                        src.readFully(rowBuf)
                        sampleRowInto(rowBuf, bytesPerSample, step, outW, outCh, oy * outW)
                        oy++
                    } else {
                        src.skip(srcRowBytes.toLong())
                    }
                }
                return outCh
            }
            1 -> {
                val lenSize = if (isPsb) 4 else 2
                if (limitEnd - src.position() < srcH.toLong() * lenSize) return null
                val rowLengths = IntArray(srcH)
                for (r in 0 until srcH) {
                    rowLengths[r] = if (isPsb) src.readUInt32().toInt() else src.readUInt16()
                }
                var oy = 0
                for (sy in 0 until srcH) {
                    val avail = (limitEnd - src.position()).toInt().coerceAtLeast(0)
                    val compLen = rowLengths[sy].coerceAtMost(avail)
                    if (sy % step == 0 && oy < outH) {
                        val comp = src.readBytes(compLen)
                        rowBuf.fill(0)
                        decodePackBitsRow(comp, rowBuf, 0, srcRowBytes)
                        sampleRowInto(rowBuf, bytesPerSample, step, outW, outCh, oy * outW)
                        oy++
                    } else {
                        src.skip(compLen.toLong())
                    }
                }
                return outCh
            }
            2, 3 -> {
                val avail = (limitEnd - src.position()).toInt().coerceAtLeast(0)
                val compressed = src.readBytes(avail)
                val inflater = Inflater()
                inflater.setInput(compressed)
                try {
                    var oy = 0
                    for (sy in 0 until srcH) {
                        if (!inflateExact(inflater, rowBuf)) break
                        if (compression == 3) {
                            applyHorizontalPredictionRow(rowBuf, srcW, bytesPerSample)
                        }
                        if (sy % step == 0 && oy < outH) {
                            sampleRowInto(rowBuf, bytesPerSample, step, outW, outCh, oy * outW)
                            oy++
                        }
                    }
                } finally {
                    inflater.end()
                }
                return outCh
            }
            else -> return null
        }
    }

    private fun sampleRowInto(
        rowBuf: ByteArray,
        bytesPerSample: Int,
        step: Int,
        outW: Int,
        dst: ByteArray,
        dstOffset: Int
    ) {
        if (bytesPerSample == 1) {
            var sx = 0
            for (ox in 0 until outW) {
                dst[dstOffset + ox] = if (sx < rowBuf.size) rowBuf[sx] else 0
                sx += step
            }
        } else {
            var sx = 0
            for (ox in 0 until outW) {
                val idx = sx * 2
                dst[dstOffset + ox] = if (idx < rowBuf.size) rowBuf[idx] else 0
                sx += step
            }
        }
    }

    private fun inflateExact(inflater: Inflater, out: ByteArray): Boolean {
        var offset = 0
        while (offset < out.size) {
            val count = inflater.inflate(out, offset, out.size - offset)
            if (count == 0) {
                if (inflater.finished() || inflater.needsInput()) return offset > 0
            }
            offset += count
        }
        return true
    }

    private fun applyHorizontalPredictionRow(rowBuf: ByteArray, width: Int, bytesPerSample: Int) {
        if (bytesPerSample == 1) {
            var acc = 0
            for (c in 0 until min(width, rowBuf.size)) {
                acc = (acc + (rowBuf[c].toInt() and 0xFF)) and 0xFF
                rowBuf[c] = acc.toByte()
            }
        }
    }

    private fun decodePackBitsRow(src: ByteArray, dst: ByteArray, dstOffset: Int, expectedRowBytes: Int) {
        var s = 0
        var d = 0
        while (s < src.size && d < expectedRowBytes) {
            val n = src[s++].toInt()
            when {
                n in 0..127 -> {
                    val count = min(n + 1, expectedRowBytes - d)
                    val copyAvail = min(count, src.size - s)
                    System.arraycopy(src, s, dst, dstOffset + d, copyAvail)
                    s += n + 1
                    d += count
                }
                n in -127..-1 -> {
                    if (s >= src.size) break
                    val repeatByte = src[s++]
                    val count = min(1 - n, expectedRowBytes - d)
                    for (k in 0 until count) {
                        dst[dstOffset + d + k] = repeatByte
                    }
                    d += count
                }
                else -> Unit
            }
        }
    }

    private fun assembleDownsampledArgb(
        outW: Int,
        outH: Int,
        colorMode: PsdColorMode,
        paletteBytes: ByteArray,
        ch0: ByteArray?,
        ch1: ByteArray?,
        ch2: ByteArray?,
        ch3: ByteArray?,
        alpha: ByteArray?
    ): DecodedRaster {
        val total = outW * outH
        val pixels = IntArray(total)
        for (idx in 0 until total) {
            val a = if (alpha != null && idx < alpha.size) alpha[idx].toInt() and 0xFF else 255
            val (r, g, b) = when (colorMode) {
                PsdColorMode.GRAYSCALE -> {
                    val v = if (ch0 != null && idx < ch0.size) ch0[idx].toInt() and 0xFF else 0
                    Triple(v, v, v)
                }
                PsdColorMode.INDEXED -> {
                    val pIdx = if (ch0 != null && idx < ch0.size) ch0[idx].toInt() and 0xFF else 0
                    if (paletteBytes.size >= 768) {
                        Triple(
                            paletteBytes[pIdx].toInt() and 0xFF,
                            paletteBytes[256 + pIdx].toInt() and 0xFF,
                            paletteBytes[512 + pIdx].toInt() and 0xFF
                        )
                    } else {
                        Triple(pIdx, pIdx, pIdx)
                    }
                }
                PsdColorMode.CMYK -> {
                    val c = if (ch0 != null && idx < ch0.size) ch0[idx].toInt() and 0xFF else 255
                    val m = if (ch1 != null && idx < ch1.size) ch1[idx].toInt() and 0xFF else 255
                    val y = if (ch2 != null && idx < ch2.size) ch2[idx].toInt() and 0xFF else 255
                    val k = if (ch3 != null && idx < ch3.size) ch3[idx].toInt() and 0xFF else 255
                    Triple((c * k) / 255, (m * k) / 255, (y * k) / 255)
                }
                else -> {
                    val rv = if (ch0 != null && idx < ch0.size) ch0[idx].toInt() and 0xFF else 0
                    val gv = if (ch1 != null && idx < ch1.size) ch1[idx].toInt() and 0xFF else rv
                    val bv = if (ch2 != null && idx < ch2.size) ch2[idx].toInt() and 0xFF else rv
                    Triple(rv, gv, bv)
                }
            }
            pixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return DecodedRaster(outW, outH, pixels)
    }

    private fun computeDownsampleStep(w: Int, h: Int, maxOutputDimension: Int): Int {
        if (maxOutputDimension <= 0) return 1
        val maxDim = max(w, h)
        return if (maxDim > maxOutputDimension) ceilDiv(maxDim, maxOutputDimension) else 1
    }

    private fun ceilDiv(a: Int, b: Int): Int = (a + b - 1) / b

    private interface BinarySource {
        fun position(): Long
        fun length(): Long
        fun seek(pos: Long)
        fun skip(bytes: Long)
        fun readUInt8(): Int
        fun readInt16(): Int
        fun readUInt16(): Int
        fun readInt32(): Int
        fun readUInt32(): Long
        fun readUInt64(): Long
        fun readBytes(count: Int): ByteArray
        fun readFully(dst: ByteArray)
        fun readAscii(count: Int): String
        fun peekIsSignature(): Boolean
    }

    private class RafSource(private val raf: RandomAccessFile) : BinarySource {
        private val len = raf.length()
        private val scratch8 = ByteArray(8)

        override fun position(): Long = raf.filePointer
        override fun length(): Long = len
        override fun seek(pos: Long) = raf.seek(pos.coerceIn(0L, len))
        override fun skip(bytes: Long) {
            if (bytes > 0L) seek(raf.filePointer + bytes)
        }

        override fun readUInt8(): Int {
            val b = raf.read()
            if (b < 0) throw EOFException("PSD unexpected EOF")
            return b
        }

        override fun readInt16(): Int {
            raf.readFully(scratch8, 0, 2)
            return (((scratch8[0].toInt() and 0xFF) shl 8) or (scratch8[1].toInt() and 0xFF)).toShort().toInt()
        }

        override fun readUInt16(): Int {
            raf.readFully(scratch8, 0, 2)
            return ((scratch8[0].toInt() and 0xFF) shl 8) or (scratch8[1].toInt() and 0xFF)
        }

        override fun readInt32(): Int {
            raf.readFully(scratch8, 0, 4)
            return ((scratch8[0].toInt() and 0xFF) shl 24) or
                ((scratch8[1].toInt() and 0xFF) shl 16) or
                ((scratch8[2].toInt() and 0xFF) shl 8) or
                (scratch8[3].toInt() and 0xFF)
        }

        override fun readUInt32(): Long = readInt32().toLong() and 0xFFFFFFFFL

        override fun readUInt64(): Long {
            val hi = readUInt32()
            val lo = readUInt32()
            return (hi shl 32) or lo
        }

        override fun readBytes(count: Int): ByteArray {
            val safe = count.coerceIn(0, (len - raf.filePointer).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            val arr = ByteArray(safe)
            raf.readFully(arr)
            return arr
        }

        override fun readFully(dst: ByteArray) = raf.readFully(dst)

        override fun readAscii(count: Int): String = String(readBytes(count), Charsets.US_ASCII)

        override fun peekIsSignature(): Boolean {
            val p = raf.filePointer
            if (len - p < 4L) return false
            raf.readFully(scratch8, 0, 4)
            raf.seek(p)
            val s = String(scratch8, 0, 4, Charsets.US_ASCII)
            return s == "8BIM" || s == "8B64"
        }
    }

    private class ByteArraySource(private val data: ByteArray) : BinarySource {
        private var pos = 0

        override fun position(): Long = pos.toLong()
        override fun length(): Long = data.size.toLong()
        override fun seek(pos: Long) {
            this.pos = pos.toInt().coerceIn(0, data.size)
        }

        override fun skip(bytes: Long) {
            if (bytes > 0L) seek(pos + bytes)
        }

        override fun readUInt8(): Int {
            if (pos >= data.size) throw EOFException("PSD unexpected EOF")
            return data[pos++].toInt() and 0xFF
        }

        override fun readInt16(): Int {
            val b0 = readUInt8()
            val b1 = readUInt8()
            return ((b0 shl 8) or b1).toShort().toInt()
        }

        override fun readUInt16(): Int {
            val b0 = readUInt8()
            val b1 = readUInt8()
            return (b0 shl 8) or b1
        }

        override fun readInt32(): Int {
            val b0 = readUInt8()
            val b1 = readUInt8()
            val b2 = readUInt8()
            val b3 = readUInt8()
            return (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }

        override fun readUInt32(): Long = readInt32().toLong() and 0xFFFFFFFFL

        override fun readUInt64(): Long {
            val hi = readUInt32()
            val lo = readUInt32()
            return (hi shl 32) or lo
        }

        override fun readBytes(count: Int): ByteArray {
            val safe = count.coerceIn(0, data.size - pos)
            val out = data.copyOfRange(pos, pos + safe)
            pos += safe
            return out
        }

        override fun readFully(dst: ByteArray) {
            if (data.size - pos < dst.size) throw EOFException("PSD unexpected EOF")
            System.arraycopy(data, pos, dst, 0, dst.size)
            pos += dst.size
        }

        override fun readAscii(count: Int): String = String(readBytes(count), Charsets.US_ASCII)

        override fun peekIsSignature(): Boolean {
            if (data.size - pos < 4) return false
            val s = String(data, pos, 4, Charsets.US_ASCII)
            return s == "8BIM" || s == "8B64"
        }
    }

    companion object {
        private val LONG_PSB_KEYS = setOf(
            "LMsk", "Lr16", "Lr32", "Layr", "Mt16", "Mt32", "Mtrn", "Alph",
            "FMsk", "lnk2", "FEid", "FXid", "PxSD"
        )
    }
}
