package com.bjd.iriscraft.core.psd

import com.bjd.iriscraft.core.model.PsdLayerNode
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
    val channelSlices: List<ChannelFileSlice> = emptyList(),
    val extras: PsdLayerExtras = PsdLayerExtras()
)

data class ParsedPsdDocument(
    val header: PsdHeader,
    val paletteBytes: ByteArray,
    val layersTopToBottom: List<ParsedPsdLayer>,
    val mergedImageFileOffset: Long,
    val hasMergedImage: Boolean,
    val hasMergedTransparency: Boolean = false,
    val iccProfileBytes: ByteArray = ByteArray(0),
    val indexedTransparentIndex: Int = -1,
    val colorConverter: PsdColorConverter = PsdColorConverter.identity(header.colorMode)
)

/**
 * Streaming, zero-OOM binary parser for Adobe Photoshop PSD / PSB files.
 *
 * Key guarantees:
 * - [parseMetadata] uses [RandomAccessFile] to read headers, DPI (`0x03ED`), ICC profile (`0x040F`),
 *   Unicode layer names (`luni`), group hierarchy & blend mode (`lsct`), fill opacity (`iOpa`),
 *   clipping masks (`clbl`/`infx`), Layer Masks (`-2`/`-3`), adjustment/fill blocks (`SoCo`, `GdFl`,
 *   `curv`, `levl`, `hue2`, `blnc`, `selc`, `CgEd`, `vibA`, `expA`, `phfl`, `blwh`, `grdm`, etc.),
 *   Layer Effects (`lfx2`/`lmfx`), and 16/32-bit global `Lr16`/`Lr32` layer sections without loading
 *   full uncompressed layers into JVM heap.
 * - [openPixelSession] keeps one file descriptor open during compositing and decodes only the
 *   overlap between each layer and the requested ROI onto a globally registered grid.
 */
class PsdBinaryParser {

    internal interface PixelSession : Closeable {
        fun asCompositorSource(): PsdLayerPixelSource
        fun decodeMergedComposite(maxOutputDimension: Int = 1600): DecodedRaster?
    }

    fun parseMetadata(file: File): ParsedPsdDocument {
        RandomAccessFile(file, "r").use { raf ->
            return parseMetadataFromSource(RafSource(raf))
        }
    }

    fun parseMetadata(bytes: ByteArray): ParsedPsdDocument {
        return parseMetadataFromSource(ByteArraySource(bytes))
    }

    internal fun openPixelSession(file: File, doc: ParsedPsdDocument): PixelSession {
        val raf = RandomAccessFile(file, "r")
        return SourcePixelSession(doc, RafSource(raf), closeable = raf)
    }

    internal fun openPixelSession(bytes: ByteArray, doc: ParsedPsdDocument): PixelSession {
        return SourcePixelSession(doc, ByteArraySource(bytes), closeable = null)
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
            return readMergedImageStreaming(src, doc, maxOutputDimension)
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
        return readMergedImageStreaming(src, doc, maxOutputDimension)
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
        require(depth == 8 || depth == 16 || depth == 32) { "暂仅支持 8-bit / 16-bit / 32-bit PSD（当前为 ${depth}-bit）" }

        // Color Mode Data (palette for Indexed; duotone curve data otherwise)
        val colorDataLen = src.readUInt32()
        val paletteBytes = if (colorMode == PsdColorMode.INDEXED && colorDataLen in 1..4096) {
            src.readBytes(colorDataLen.toInt())
        } else {
            src.skip(colorDataLen)
            ByteArray(0)
        }

        // Image Resources: extract 0x03ED DPI, 0x040F ICC profile, 0x0417 Indexed transparency index
        val resourcesLen = src.readUInt32()
        val resourcesEnd = min(src.length(), src.position() + resourcesLen)
        var dpi = 300
        var iccBytes = ByteArray(0)
        var indexedTransIdx = -1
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
            val safeAvail = min(blockSize, resourcesEnd - blockStart)
            when (resId) {
                0x03ED -> if (safeAvail >= 16) {
                    val hResFixed = src.readUInt32()
                    val parsedDpi = (hResFixed ushr 16).toInt()
                    if (parsedDpi in 36..2400) dpi = parsedDpi
                }
                0x040F -> if (safeAvail in 132L..8L * 1024L * 1024L) {
                    iccBytes = src.readBytes(safeAvail.toInt())
                }
                0x0417 -> if (safeAvail >= 2) {
                    indexedTransIdx = src.readUInt16()
                }
            }
            val paddedBlockSize = if (blockSize % 2L != 0L) blockSize + 1L else blockSize
            src.seek(min(resourcesEnd, blockStart + paddedBlockSize))
        }
        src.seek(resourcesEnd)

        val header = PsdHeader(isPsb, channels, height, width, depth, colorMode, dpi)
        val colorConverter = PsdColorConverter.fromIccProfile(colorMode, iccBytes)

        // Section 4: Layer & Mask Information
        val layerMaskTotalLen = if (isPsb) src.readUInt64() else src.readUInt32()
        val layerMaskEnd = min(src.length(), src.position() + layerMaskTotalLen)
        var parsedLayersBottomToTop = mutableListOf<ParsedPsdLayer>()
        var hasMergedTransparency = false

        if (layerMaskTotalLen > 0L && src.position() < layerMaskEnd) {
            val layerInfoLen = if (isPsb) src.readUInt64() else src.readUInt32()
            val layerInfoStart = src.position()
            val layerInfoEnd = min(layerMaskEnd, layerInfoStart + layerInfoLen)
            if (layerInfoLen > 0L && src.position() + 2 <= layerInfoEnd) {
                val (rawCount, list) = readCountedLayerInfo(src, isPsb, layerInfoEnd, colorConverter)
                hasMergedTransparency = rawCount < 0
                parsedLayersBottomToTop.addAll(list)
            }
            src.seek(layerInfoEnd)

            // Global Layer Mask Info
            if (src.position() + 4 <= layerMaskEnd) {
                val globalMaskLen = src.readUInt32()
                src.skip(min(globalMaskLen, layerMaskEnd - src.position()))
            }

            // Document-level Additional Layer Info (e.g., Lr16 / Lr32 for 16-bit & 32-bit PSDs)
            while (src.position() + 12 <= layerMaskEnd) {
                if (!src.peekIsSignature()) break
                val sig = src.readAscii(4)
                if (sig != "8BIM" && sig != "8B64") break
                val key = src.readAscii(4)
                val isLong = isPsb && key in LONG_PSB_KEYS
                val blockLen = if (isLong) src.readUInt64() else src.readUInt32()
                val blockStart = src.position()
                val blockSafeEnd = min(layerMaskEnd, blockStart + blockLen)

                if ((key == "Lr16" || key == "Lr32" || key == "Layr") &&
                    parsedLayersBottomToTop.isEmpty() &&
                    blockStart + 2 <= blockSafeEnd
                ) {
                    val (rawCount, list) = readCountedLayerInfo(src, isPsb, blockSafeEnd, colorConverter)
                    if (rawCount < 0) hasMergedTransparency = true
                    parsedLayersBottomToTop.addAll(list)
                }

                val paddedLen = if (isPsb && key in LONG_PSB_KEYS) {
                    (blockLen + 3L) and -4L
                } else {
                    if (blockLen % 2L != 0L) blockLen + 1L else blockLen
                }
                src.seek(min(layerMaskEnd, blockStart + paddedLen))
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
            hasMergedImage = hasMerged,
            hasMergedTransparency = hasMergedTransparency,
            iccProfileBytes = iccBytes,
            indexedTransparentIndex = indexedTransIdx,
            colorConverter = colorConverter
        )
    }

    private fun readCountedLayerInfo(
        src: BinarySource,
        isPsb: Boolean,
        blockEnd: Long,
        colorConverter: PsdColorConverter
    ): Pair<Int, List<ParsedPsdLayer>> {
        val rawLayerCount = src.readInt16()
        val layerCount = abs(rawLayerCount)
        val records = ArrayList<RawLayerRecord>(layerCount)
        for (i in 0 until layerCount) {
            if (src.position() >= blockEnd) break
            records += readLayerRecord(src, i, isPsb, blockEnd, colorConverter)
        }
        val layers = ArrayList<ParsedPsdLayer>(records.size)
        for (rec in records) {
            val slices = ArrayList<ChannelFileSlice>(rec.channels.size)
            for (ch in rec.channels) {
                val chStart = src.position()
                val chEnd = min(blockEnd, chStart + ch.length)
                if (ch.id in -3..3) {
                    slices += ChannelFileSlice(ch.id, chStart, chEnd - chStart)
                }
                src.seek(chEnd)
            }
            layers += ParsedPsdLayer(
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
                channelSlices = slices,
                extras = rec.extras
            )
        }
        return rawLayerCount to layers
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
        val sectionDividerType: Int,
        val extras: PsdLayerExtras
    )

    private fun readLayerRecord(
        src: BinarySource,
        index: Int,
        isPsb: Boolean,
        sectionEnd: Long,
        colorConverter: PsdColorConverter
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
        var blendKey = if (blendSig == "8BIM") src.readAscii(4) else "norm"
        val opacityByte = src.readUInt8()
        val clipping = src.readUInt8() != 0
        val flags = src.readUInt8()
        src.readUInt8() // filler
        val extraLen = src.readUInt32()
        val extraEnd = min(sectionEnd, src.position() + extraLen)

        var layerName = "图层 ${index + 1}"
        var dividerType = 0
        var dividerBlendKey: String? = null
        var maskMeta: PsdLayerMaskMeta? = null
        var fillOpacity = 1f
        var blendClippedAsGroup = true
        var blendInteriorEffects = false
        var adjustment: PsdAdjustmentSpec? = null
        var effects: PsdLayerEffects? = null

        // 1. Layer Mask / Adjustment Mask Data
        if (src.position() + 4 <= extraEnd) {
            val maskLen = src.readUInt32()
            val maskStart = src.position()
            val maskEnd = min(extraEnd, maskStart + maskLen)
            if (maskLen >= 20L && maskStart + 18L <= maskEnd) {
                maskMeta = readMaskMeta(src, maskEnd)
            }
            src.seek(maskEnd)
        }

        // 2. Layer Blending Ranges
        if (src.position() + 4 <= extraEnd) {
            val blendRangesLen = src.readUInt32()
            src.skip(min(blendRangesLen, extraEnd - src.position()))
        }

        // 3. Layer Name (Pascal string, padded to multiple of 4 bytes)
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

        // 4. Additional Layer Information tagged blocks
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
            val availLen = (safeEnd - blockStart).coerceAtMost(2L * 1024L * 1024L).toInt()

            when (key) {
                "luni" -> if (blockStart + 4 <= safeEnd) {
                    val charCount = src.readUInt32().toInt()
                    val byteCount = min(charCount * 2, (safeEnd - src.position()).toInt())
                    if (byteCount > 0) {
                        val utf16Bytes = src.readBytes(byteCount)
                        val decoded = String(utf16Bytes, Charsets.UTF_16BE).trimEnd('\u0000')
                        if (decoded.isNotEmpty()) layerName = decoded
                    }
                }
                "lsct", "lsdk" -> if (blockStart + 4 <= safeEnd) {
                    dividerType = src.readInt32()
                    if (safeEnd - blockStart >= 12) {
                        val divSig = src.readAscii(4)
                        if (divSig == "8BIM") {
                            val parsedDivBlend = src.readAscii(4)
                            dividerBlendKey = parsedDivBlend
                            if (dividerType == 1 || dividerType == 2) {
                                blendKey = parsedDivBlend
                            }
                        }
                    }
                }
                "iOpa" -> if (availLen >= 1) {
                    fillOpacity = (src.readUInt8() / 255f).coerceIn(0f, 1f)
                }
                "clbl" -> if (availLen >= 1) {
                    blendClippedAsGroup = src.readUInt8() != 0
                }
                "infx" -> if (availLen >= 1) {
                    blendInteriorEffects = src.readUInt8() != 0
                }
                "lfx2", "lmfx" -> if (availLen >= 16) {
                    val payload = src.readBytes(availLen)
                    val parsedFx = PsdAdjustmentParser.parseLayerEffects(key, payload, colorConverter)
                    if (parsedFx != null && (key == "lfx2" || effects == null)) {
                        effects = parsedFx
                    }
                }
                in ADJUSTMENT_KEYS -> {
                    val payload = if (availLen > 0) src.readBytes(availLen) else ByteArray(0)
                    val parsedAdj = PsdAdjustmentParser.parseAdjustmentBlock(key, payload, colorConverter)
                    if (parsedAdj != null) {
                        // Prefer modern CgEd over legacy brit if both exist, otherwise keep latest
                        if (adjustment == null || key != "brit") {
                            adjustment = parsedAdj
                        }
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
            sectionDividerType = dividerType,
            extras = PsdLayerExtras(
                clipping = clipping,
                fillOpacity = fillOpacity,
                blendClippedAsGroup = blendClippedAsGroup,
                blendInteriorEffects = blendInteriorEffects,
                sectionDividerBlendKey = dividerBlendKey,
                maskMeta = maskMeta,
                adjustment = adjustment,
                effects = effects
            )
        )
    }

    private fun readMaskMeta(src: BinarySource, maskEnd: Long): PsdLayerMaskMeta {
        val mTop = src.readInt32()
        val mLeft = src.readInt32()
        val mBottom = src.readInt32()
        val mRight = src.readInt32()
        val defColor = src.readUInt8()
        val mFlags = src.readUInt8()

        val rel = (mFlags and 0x01) != 0
        val disabled = (mFlags and 0x02) != 0
        val inverted = (mFlags and 0x04) != 0
        val hasParams = (mFlags and 0x10) != 0

        var realFlags: Int? = null
        var realDef: Int? = null
        var realTop: Int? = null
        var realLeft: Int? = null
        var realBottom: Int? = null
        var realRight: Int? = null
        var density = 255
        var feather = 0.0

        val remAfterBasic = maskEnd - src.position()
        if (remAfterBasic >= 18L && !(hasParams && remAfterBasic < 18L)) {
            realFlags = src.readUInt8()
            realDef = src.readUInt8()
            realTop = src.readInt32()
            realLeft = src.readInt32()
            realBottom = src.readInt32()
            realRight = src.readInt32()
        } else if (!hasParams && remAfterBasic >= 2L) {
            src.skip(2L)
        }

        if (hasParams && src.position() < maskEnd) {
            val paramFlags = src.readUInt8()
            if ((paramFlags and 0x01) != 0 && src.position() + 1 <= maskEnd) {
                density = src.readUInt8()
            }
            if ((paramFlags and 0x02) != 0 && src.position() + 8 <= maskEnd) {
                val doubleBytes = src.readBytes(8)
                feather = ByteBuffer.wrap(doubleBytes).order(ByteOrder.BIG_ENDIAN).double
                    .let { if (it.isFinite() && it >= 0.0) it else 0.0 }
            }
            if ((paramFlags and 0x04) != 0 && src.position() + 1 <= maskEnd) {
                val vecDensity = src.readUInt8()
                if ((paramFlags and 0x01) == 0) density = vecDensity
            }
            if ((paramFlags and 0x08) != 0 && src.position() + 8 <= maskEnd) {
                val doubleBytes = src.readBytes(8)
                val vecFeather = ByteBuffer.wrap(doubleBytes).order(ByteOrder.BIG_ENDIAN).double
                if ((paramFlags and 0x02) == 0 && vecFeather.isFinite() && vecFeather >= 0.0) {
                    feather = vecFeather
                }
            }
        }

        return PsdLayerMaskMeta(
            top = mTop,
            left = mLeft,
            bottom = mBottom,
            right = mRight,
            defaultColor = defColor,
            relativeToLayer = rel,
            disabled = disabled,
            inverted = inverted,
            hasParams = hasParams,
            density = density.coerceIn(0, 255),
            featherPx = feather,
            realTop = realTop,
            realLeft = realLeft,
            realBottom = realBottom,
            realRight = realRight,
            realDefaultColor = realDef,
            realFlags = realFlags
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
                    // Keep bounding divider in layersTopToBottom ONLY if tree rebuild needs it?
                    // Wait: existing callers inspect depth/parentGroupId without sectionDividerType == 3,
                    // and PsdBlendCompositor handles depth-pop fallback gracefully even when dividers are omitted!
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

    private inner class SourcePixelSession(
        private val doc: ParsedPsdDocument,
        private val src: BinarySource,
        private val closeable: Closeable?
    ) : PixelSession {

        private val compositorSource = object : PsdLayerPixelSource {
            override fun decodeLayerRasterForRoi(
                layer: ParsedPsdLayer,
                roiLeft: Int,
                roiTop: Int,
                roiRight: Int,
                roiBottom: Int,
                outW: Int,
                outH: Int,
                scale: Float
            ): ScaledRasterBuffer? = this@SourcePixelSession.decodeLayerRasterForRoi(
                layer, roiLeft, roiTop, roiRight, roiBottom, outW, outH, scale
            )

            override fun decodeLayerMaskForRoi(
                layer: ParsedPsdLayer,
                roiLeft: Int,
                roiTop: Int,
                outW: Int,
                outH: Int,
                scale: Float
            ): ByteArray? = this@SourcePixelSession.decodeLayerMaskForRoi(
                layer, roiLeft, roiTop, outW, outH, scale
            )
        }

        override fun asCompositorSource(): PsdLayerPixelSource = compositorSource

        override fun decodeMergedComposite(maxOutputDimension: Int): DecodedRaster? {
            if (!doc.hasMergedImage) return null
            src.seek(doc.mergedImageFileOffset)
            return readMergedImageStreaming(src, doc, maxOutputDimension)
        }

        private fun decodeLayerRasterForRoi(
            layer: ParsedPsdLayer,
            roiLeft: Int,
            roiTop: Int,
            roiRight: Int,
            roiBottom: Int,
            outW: Int,
            outH: Int,
            scale: Float
        ): ScaledRasterBuffer? {
            val lLeft = layer.node.boundsLeft
            val lTop = layer.node.boundsTop
            val lRight = layer.node.boundsRight
            val lBottom = layer.node.boundsBottom
            val lW = (lRight - lLeft).coerceAtLeast(0)
            val lH = (lBottom - lTop).coerceAtLeast(0)
            if (lW <= 0 || lH <= 0 || layer.channelSlices.isEmpty()) return null

            val interL = max(lLeft, roiLeft)
            val interT = max(lTop, roiTop)
            val interR = min(lRight, roiRight)
            val interB = min(lBottom, roiBottom)
            if (interL >= interR || interT >= interB) return null

            val outX0 = floor((interL - roiLeft) * scale).toInt().coerceIn(0, outW)
            val outX1 = ceil((interR - roiLeft) * scale).toInt().coerceIn(0, outW)
            val outY0 = floor((interT - roiTop) * scale).toInt().coerceIn(0, outH)
            val outY1 = ceil((interB - roiTop) * scale).toInt().coerceIn(0, outH)
            val bufW = outX1 - outX0
            val bufH = outY1 - outY0
            if (bufW <= 0 || bufH <= 0) return null

            val invScale = 1f / scale
            val srcYForRow = IntArray(bufH) { by ->
                val oy = outY0 + by
                val psdY = floor(roiTop + (oy + 0.5f) * invScale).toInt().coerceIn(interT, interB - 1)
                (psdY - lTop).coerceIn(0, lH - 1)
            }
            val srcXForCol = IntArray(bufW) { bx ->
                val ox = outX0 + bx
                val psdX = floor(roiLeft + (ox + 0.5f) * invScale).toInt().coerceIn(interL, interR - 1)
                (psdX - lLeft).coerceIn(0, lW - 1)
            }

            val channelBufs = HashMap<Int, ByteArray>()
            for (slice in layer.channelSlices) {
                if (slice.channelId !in -1..3 || slice.dataLength < 2L) continue
                src.seek(slice.fileOffset)
                val compression = src.readUInt16()
                val endLimit = slice.fileOffset + slice.dataLength
                val isLinearFloat = doc.header.depth == 32 && slice.channelId >= 0 &&
                    (doc.header.colorMode == PsdColorMode.RGB || doc.header.colorMode == PsdColorMode.GRAYSCALE || doc.header.colorMode == PsdColorMode.DUOTONE)
                val chData = decodeChannelMapped(
                    src = src,
                    compression = compression,
                    srcW = lW,
                    srcH = lH,
                    depth = doc.header.depth,
                    isPsb = doc.header.isPsb,
                    srcYForRow = srcYForRow,
                    srcXForCol = srcXForCol,
                    outW = bufW,
                    outH = bufH,
                    limitEnd = endLimit,
                    isLinearFloat = isLinearFloat
                )
                if (chData != null) {
                    channelBufs[slice.channelId] = chData
                }
            }

            if (channelBufs.isEmpty()) return null
            val raster = assembleArgbFromChannels(
                outW = bufW,
                outH = bufH,
                doc = doc,
                ch0 = channelBufs[0],
                ch1 = channelBufs[1],
                ch2 = channelBufs[2],
                ch3 = channelBufs[3],
                alpha = channelBufs[-1],
                isSection5Merged = false
            )
            return ScaledRasterBuffer(outX0, outY0, bufW, bufH, raster.argbPixels)
        }

        private fun decodeLayerMaskForRoi(
            layer: ParsedPsdLayer,
            roiLeft: Int,
            roiTop: Int,
            outW: Int,
            outH: Int,
            scale: Float
        ): ByteArray? {
            val meta = layer.extras.maskMeta ?: return null
            if (meta.disabled) return null

            val realSlice = layer.channelSlices.firstOrNull { it.channelId == -3 }
            val userSlice = layer.channelSlices.firstOrNull { it.channelId == -2 }
            val rTop = meta.realTop
            val rLeft = meta.realLeft
            val rBottom = meta.realBottom
            val rRight = meta.realRight
            val useReal = realSlice != null && rTop != null && rLeft != null &&
                rBottom != null && rRight != null

            val slice = if (useReal) realSlice else userSlice
            val mTop = if (useReal && rTop != null) rTop else meta.top
            val mLeft = if (useReal && rLeft != null) rLeft else meta.left
            val mBottom = if (useReal && rBottom != null) rBottom else meta.bottom
            val mRight = if (useReal && rRight != null) rRight else meta.right
            val defColor = (if (useReal) meta.realDefaultColor ?: meta.defaultColor else meta.defaultColor).coerceIn(0, 255)
            val mFlags = if (useReal) (meta.realFlags ?: 0) else 0
            val inverted = if (useReal) ((mFlags and 0x04) != 0) else meta.inverted
            val disabled = if (useReal) ((mFlags and 0x02) != 0) else meta.disabled
            if (disabled) return null

            val outMask = ByteArray(outW * outH) { defColor.toByte() }
            val mW = (mRight - mLeft).coerceAtLeast(0)
            val mH = (mBottom - mTop).coerceAtLeast(0)

            val roiRight = roiLeft + ceil(outW / scale).toInt()
            val roiBottom = roiTop + ceil(outH / scale).toInt()
            val interL = max(mLeft, roiLeft)
            val interT = max(mTop, roiTop)
            val interR = min(mRight, roiRight)
            val interB = min(mBottom, roiBottom)

            if (slice != null && slice.dataLength >= 2L && mW > 0 && mH > 0 && interL < interR && interT < interB) {
                val outX0 = floor((interL - roiLeft) * scale).toInt().coerceIn(0, outW)
                val outX1 = ceil((interR - roiLeft) * scale).toInt().coerceIn(0, outW)
                val outY0 = floor((interT - roiTop) * scale).toInt().coerceIn(0, outH)
                val outY1 = ceil((interB - roiTop) * scale).toInt().coerceIn(0, outH)
                val bufW = outX1 - outX0
                val bufH = outY1 - outY0
                if (bufW > 0 && bufH > 0) {
                    val invScale = 1f / scale
                    val srcYForRow = IntArray(bufH) { by ->
                        val oy = outY0 + by
                        val psdY = floor(roiTop + (oy + 0.5f) * invScale).toInt().coerceIn(interT, interB - 1)
                        (psdY - mTop).coerceIn(0, mH - 1)
                    }
                    val srcXForCol = IntArray(bufW) { bx ->
                        val ox = outX0 + bx
                        val psdX = floor(roiLeft + (ox + 0.5f) * invScale).toInt().coerceIn(interL, interR - 1)
                        (psdX - mLeft).coerceIn(0, mW - 1)
                    }
                    src.seek(slice.fileOffset)
                    val compression = src.readUInt16()
                    val decoded = decodeChannelMapped(
                        src = src,
                        compression = compression,
                        srcW = mW,
                        srcH = mH,
                        depth = doc.header.depth,
                        isPsb = doc.header.isPsb,
                        srcYForRow = srcYForRow,
                        srcXForCol = srcXForCol,
                        outW = bufW,
                        outH = bufH,
                        limitEnd = slice.fileOffset + slice.dataLength,
                        isLinearFloat = false
                    )
                    if (decoded != null) {
                        for (by in 0 until bufH) {
                            val dstRow = (outY0 + by) * outW + outX0
                            val srcRow = by * bufW
                            System.arraycopy(decoded, srcRow, outMask, dstRow, bufW)
                        }
                    }
                }
            }

            if (inverted) {
                for (i in outMask.indices) {
                    outMask[i] = (255 - (outMask[i].toInt() and 0xFF)).toByte()
                }
            }

            if (meta.featherPx > 0.2) {
                val blurRadius = max(1, (meta.featherPx * scale).roundToInt())
                val fMask = FloatArray(outMask.size) { (outMask[it].toInt() and 0xFF) / 255f }
                val blurred = PsdBlendCompositor.gaussianBoxBlurFloat(fMask, outW, outH, blurRadius)
                for (i in outMask.indices) {
                    outMask[i] = (blurred[i] * 255f).roundToInt().coerceIn(0, 255).toByte()
                }
            }

            if (meta.density < 255) {
                val dens = meta.density
                for (i in outMask.indices) {
                    val v = outMask[i].toInt() and 0xFF
                    // Density=0 means mask has zero effect (mask outputs 255 = full reveal)
                    val eff = 255 - ((255 - v) * dens + 127) / 255
                    outMask[i] = eff.coerceIn(0, 255).toByte()
                }
            }

            return outMask
        }

        override fun close() {
            closeable?.close()
        }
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
        val isRgbOrGray = doc.header.colorMode == PsdColorMode.RGB ||
            doc.header.colorMode == PsdColorMode.GRAYSCALE ||
            doc.header.colorMode == PsdColorMode.DUOTONE

        for (slice in layer.channelSlices) {
            if (slice.channelId !in -1..3 || slice.dataLength < 2L) continue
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
                limitEnd = endLimit,
                isLinearFloat = (doc.header.depth == 32 && slice.channelId >= 0 && isRgbOrGray)
            )
            if (downsampled != null) {
                channelDownsampled[slice.channelId] = downsampled
            }
        }

        if (channelDownsampled.isEmpty()) return null
        return assembleArgbFromChannels(
            outW = outW,
            outH = outH,
            doc = doc,
            ch0 = channelDownsampled[0],
            ch1 = channelDownsampled[1],
            ch2 = channelDownsampled[2],
            ch3 = channelDownsampled[3],
            alpha = channelDownsampled[-1],
            isSection5Merged = false
        )
    }

    private fun readMergedImageStreaming(
        src: BinarySource,
        doc: ParsedPsdDocument,
        maxOutputDimension: Int
    ): DecodedRaster? {
        if (src.length() - src.position() < 2L) return null
        val header = doc.header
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
        val isRgbOrGray = header.colorMode == PsdColorMode.RGB ||
            header.colorMode == PsdColorMode.GRAYSCALE ||
            header.colorMode == PsdColorMode.DUOTONE
        val alphaChannelIdx = when (header.colorMode) {
            PsdColorMode.GRAYSCALE, PsdColorMode.DUOTONE -> 1
            PsdColorMode.RGB, PsdColorMode.LAB -> 3
            PsdColorMode.CMYK -> 4
            else -> 99
        }

        when (compression) {
            0 -> {
                val rowBuf = ByteArray(srcRowBytes)
                for (c in 0 until chCount) {
                    val outCh = ByteArray(outW * outH)
                    val isLinFloat = header.depth == 32 && c != alphaChannelIdx && isRgbOrGray
                    var oy = 0
                    for (sy in 0 until h) {
                        if (src.length() - src.position() < srcRowBytes) return null
                        if (sy % step == 0 && oy < outH) {
                            src.readFully(rowBuf)
                            sampleRowInto(rowBuf, bytesPerSample, isLinFloat, step, outW, outCh, oy * outW)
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
                    val isLinFloat = header.depth == 32 && c != alphaChannelIdx && isRgbOrGray
                    var oy = 0
                    for (sy in 0 until h) {
                        val compLen = rowLengths[c * h + sy].coerceAtMost((src.length() - src.position()).toInt().coerceAtLeast(0))
                        if (sy % step == 0 && oy < outH) {
                            val comp = src.readBytes(compLen)
                            rowBuf.fill(0)
                            decodePackBitsRow(comp, rowBuf, 0, srcRowBytes)
                            sampleRowInto(rowBuf, bytesPerSample, isLinFloat, step, outW, outCh, oy * outW)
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
                        val isLinFloat = header.depth == 32 && c != alphaChannelIdx && isRgbOrGray
                        var oy = 0
                        for (sy in 0 until h) {
                            if (!inflateExact(inflater, rowBuf)) break
                            if (compression == 3) {
                                applyHorizontalPredictionRow(rowBuf, w, bytesPerSample)
                            }
                            if (sy % step == 0 && oy < outH) {
                                sampleRowInto(rowBuf, bytesPerSample, isLinFloat, step, outW, outCh, oy * outW)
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

        // Only treat extra channel in Section 5 as merged transparency if rawLayerCount < 0
        // OR flat doc with 0 layer records (standalone spot/selection channels leave rawLayerCount > 0).
        val useAlpha = doc.hasMergedTransparency || doc.layersTopToBottom.isEmpty()
        val alpha = if (useAlpha && chCount > alphaChannelIdx) channels[alphaChannelIdx] else null

        return assembleArgbFromChannels(
            outW = outW,
            outH = outH,
            doc = doc,
            ch0 = channels.getOrNull(0),
            ch1 = channels.getOrNull(1),
            ch2 = channels.getOrNull(2),
            ch3 = channels.getOrNull(3),
            alpha = alpha,
            isSection5Merged = doc.hasMergedTransparency
        )
    }

    private fun decodeChannelMapped(
        src: BinarySource,
        compression: Int,
        srcW: Int,
        srcH: Int,
        depth: Int,
        isPsb: Boolean,
        srcYForRow: IntArray,
        srcXForCol: IntArray,
        outW: Int,
        outH: Int,
        limitEnd: Long,
        isLinearFloat: Boolean
    ): ByteArray? {
        if (outH <= 0 || outW <= 0) return null
        val bytesPerSample = depth / 8
        val srcRowBytes = srcW * bytesPerSample
        val outCh = ByteArray(outW * outH)
        val rowBuf = ByteArray(srcRowBytes)
        val minY = srcYForRow.first()
        val maxY = srcYForRow.last()
        var targetPtr = 0

        fun emitCurrentRow(sy: Int) {
            var firstRowWrittenOffset = -1
            while (targetPtr < outH && srcYForRow[targetPtr] == sy) {
                val dstOff = targetPtr * outW
                if (firstRowWrittenOffset >= 0) {
                    System.arraycopy(outCh, firstRowWrittenOffset, outCh, dstOff, outW)
                } else {
                    sampleIndexedRowInto(rowBuf, bytesPerSample, isLinearFloat, srcXForCol, outW, outCh, dstOff)
                    firstRowWrittenOffset = dstOff
                }
                targetPtr++
            }
        }

        when (compression) {
            0 -> {
                if (minY > 0) {
                    src.skip(min(minY.toLong() * srcRowBytes, max(0L, limitEnd - src.position())))
                }
                for (sy in minY..maxY) {
                    if (targetPtr >= outH) break
                    val avail = (limitEnd - src.position()).coerceAtLeast(0L)
                    if (avail < srcRowBytes) break
                    if (srcYForRow[targetPtr] == sy) {
                        src.readFully(rowBuf)
                        emitCurrentRow(sy)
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
                if (minY > 0) {
                    var skipBytes = 0L
                    for (r in 0 until minY) skipBytes += rowLengths[r]
                    src.skip(min(skipBytes, max(0L, limitEnd - src.position())))
                }
                for (sy in minY..maxY) {
                    if (targetPtr >= outH) break
                    val avail = (limitEnd - src.position()).toInt().coerceAtLeast(0)
                    val compLen = rowLengths[sy].coerceAtMost(avail)
                    if (srcYForRow[targetPtr] == sy) {
                        val comp = src.readBytes(compLen)
                        rowBuf.fill(0)
                        decodePackBitsRow(comp, rowBuf, 0, srcRowBytes)
                        emitCurrentRow(sy)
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
                    for (sy in 0..maxY) {
                        if (targetPtr >= outH) break
                        if (!inflateExact(inflater, rowBuf)) break
                        if (compression == 3) {
                            applyHorizontalPredictionRow(rowBuf, srcW, bytesPerSample)
                        }
                        if (sy >= minY && srcYForRow[targetPtr] == sy) {
                            emitCurrentRow(sy)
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
        limitEnd: Long,
        isLinearFloat: Boolean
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
                        sampleRowInto(rowBuf, bytesPerSample, isLinearFloat, step, outW, outCh, oy * outW)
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
                        sampleRowInto(rowBuf, bytesPerSample, isLinearFloat, step, outW, outCh, oy * outW)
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
                            sampleRowInto(rowBuf, bytesPerSample, isLinearFloat, step, outW, outCh, oy * outW)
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
        isLinearFloat: Boolean,
        step: Int,
        outW: Int,
        dst: ByteArray,
        dstOffset: Int
    ) {
        when (bytesPerSample) {
            1 -> {
                var sx = 0
                for (ox in 0 until outW) {
                    dst[dstOffset + ox] = if (sx < rowBuf.size) rowBuf[sx] else 0
                    sx += step
                }
            }
            2 -> {
                var sx = 0
                for (ox in 0 until outW) {
                    val idx = sx * 2
                    dst[dstOffset + ox] = if (idx + 1 < rowBuf.size) {
                        val u16 = ((rowBuf[idx].toInt() and 0xFF) shl 8) or (rowBuf[idx + 1].toInt() and 0xFF)
                        ((u16 * 255 + 32768) / 65535).coerceIn(0, 255).toByte()
                    } else 0
                    sx += step
                }
            }
            else -> {
                var sx = 0
                for (ox in 0 until outW) {
                    val idx = sx * 4
                    dst[dstOffset + ox] = if (idx + 3 < rowBuf.size) {
                        val bits = ((rowBuf[idx].toInt() and 0xFF) shl 24) or
                            ((rowBuf[idx + 1].toInt() and 0xFF) shl 16) or
                            ((rowBuf[idx + 2].toInt() and 0xFF) shl 8) or
                            (rowBuf[idx + 3].toInt() and 0xFF)
                        val f = Float.fromBits(bits)
                        val clamped = if (f.isFinite()) f.coerceIn(0f, 1f) else 0f
                        val byteVal = if (isLinearFloat) {
                            PsdColorConverter.linearToSrgbByte(clamped)
                        } else {
                            (clamped * 255f).roundToInt().coerceIn(0, 255)
                        }
                        byteVal.toByte()
                    } else 0
                    sx += step
                }
            }
        }
    }

    private fun sampleIndexedRowInto(
        rowBuf: ByteArray,
        bytesPerSample: Int,
        isLinearFloat: Boolean,
        srcXForCol: IntArray,
        outW: Int,
        dst: ByteArray,
        dstOffset: Int
    ) {
        when (bytesPerSample) {
            1 -> {
                for (ox in 0 until outW) {
                    val sx = srcXForCol[ox]
                    dst[dstOffset + ox] = if (sx < rowBuf.size) rowBuf[sx] else 0
                }
            }
            2 -> {
                for (ox in 0 until outW) {
                    val idx = srcXForCol[ox] * 2
                    dst[dstOffset + ox] = if (idx + 1 < rowBuf.size) {
                        val u16 = ((rowBuf[idx].toInt() and 0xFF) shl 8) or (rowBuf[idx + 1].toInt() and 0xFF)
                        ((u16 * 255 + 32768) / 65535).coerceIn(0, 255).toByte()
                    } else 0
                }
            }
            else -> {
                for (ox in 0 until outW) {
                    val idx = srcXForCol[ox] * 4
                    dst[dstOffset + ox] = if (idx + 3 < rowBuf.size) {
                        val bits = ((rowBuf[idx].toInt() and 0xFF) shl 24) or
                            ((rowBuf[idx + 1].toInt() and 0xFF) shl 16) or
                            ((rowBuf[idx + 2].toInt() and 0xFF) shl 8) or
                            (rowBuf[idx + 3].toInt() and 0xFF)
                        val f = Float.fromBits(bits)
                        val clamped = if (f.isFinite()) f.coerceIn(0f, 1f) else 0f
                        val byteVal = if (isLinearFloat) {
                            PsdColorConverter.linearToSrgbByte(clamped)
                        } else {
                            (clamped * 255f).roundToInt().coerceIn(0, 255)
                        }
                        byteVal.toByte()
                    } else 0
                }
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
        when (bytesPerSample) {
            1 -> {
                var acc = 0
                for (c in 0 until min(width, rowBuf.size)) {
                    acc = (acc + (rowBuf[c].toInt() and 0xFF)) and 0xFF
                    rowBuf[c] = acc.toByte()
                }
            }
            2 -> {
                var acc = 0
                val sampleCount = min(width, rowBuf.size / 2)
                for (x in 0 until sampleCount) {
                    val off = x * 2
                    val delta = ((rowBuf[off].toInt() and 0xFF) shl 8) or (rowBuf[off + 1].toInt() and 0xFF)
                    acc = (acc + delta) and 0xFFFF
                    rowBuf[off] = (acc ushr 8).toByte()
                    rowBuf[off + 1] = acc.toByte()
                }
            }
            4 -> {
                // Adobe TIFF TechNote 3: horizontal byte delta followed by 4-plane byte de-interleaving
                val sampleCount = min(width, rowBuf.size / 4)
                val totalBytes = sampleCount * 4
                for (i in 1 until totalBytes) {
                    rowBuf[i] = ((rowBuf[i - 1].toInt() and 0xFF) + (rowBuf[i].toInt() and 0xFF)).toByte()
                }
                val tmp = rowBuf.copyOfRange(0, totalBytes)
                for (x in 0 until sampleCount) {
                    val dst = x * 4
                    rowBuf[dst] = tmp[x]
                    rowBuf[dst + 1] = tmp[sampleCount + x]
                    rowBuf[dst + 2] = tmp[sampleCount * 2 + x]
                    rowBuf[dst + 3] = tmp[sampleCount * 3 + x]
                }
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

    private fun assembleArgbFromChannels(
        outW: Int,
        outH: Int,
        doc: ParsedPsdDocument,
        ch0: ByteArray?,
        ch1: ByteArray?,
        ch2: ByteArray?,
        ch3: ByteArray?,
        alpha: ByteArray?,
        isSection5Merged: Boolean
    ): DecodedRaster {
        val colorMode = doc.header.colorMode
        val paletteBytes = doc.paletteBytes
        val converter = doc.colorConverter
        val transIdx = doc.indexedTransparentIndex
        val total = outW * outH
        val pixels = IntArray(total)

        for (idx in 0 until total) {
            var a = if (alpha != null && idx < alpha.size) alpha[idx].toInt() and 0xFF else 255
            val srgb = when (colorMode) {
                PsdColorMode.GRAYSCALE, PsdColorMode.DUOTONE -> {
                    val v = if (ch0 != null && idx < ch0.size) ch0[idx].toInt() and 0xFF else 0
                    converter.convertGrayByteToSrgbInt(v)
                }
                PsdColorMode.INDEXED -> {
                    val pIdx = if (ch0 != null && idx < ch0.size) ch0[idx].toInt() and 0xFF else 0
                    if (alpha == null && pIdx == transIdx) a = 0
                    if (paletteBytes.size >= 768) {
                        val pr = paletteBytes[pIdx].toInt() and 0xFF
                        val pg = paletteBytes[256 + pIdx].toInt() and 0xFF
                        val pb = paletteBytes[512 + pIdx].toInt() and 0xFF
                        converter.convertRgbBytesToSrgbInt(pr, pg, pb)
                    } else {
                        (pIdx shl 16) or (pIdx shl 8) or pIdx
                    }
                }
                PsdColorMode.CMYK -> {
                    val c = if (ch0 != null && idx < ch0.size) ch0[idx].toInt() and 0xFF else 255
                    val m = if (ch1 != null && idx < ch1.size) ch1[idx].toInt() and 0xFF else 255
                    val y = if (ch2 != null && idx < ch2.size) ch2[idx].toInt() and 0xFF else 255
                    val k = if (ch3 != null && idx < ch3.size) ch3[idx].toInt() and 0xFF else 255
                    converter.convertPsdCmykBytesToSrgbInt(c, m, y, k)
                }
                PsdColorMode.LAB -> {
                    val l = if (ch0 != null && idx < ch0.size) ch0[idx].toInt() and 0xFF else 0
                    val aCh = if (ch1 != null && idx < ch1.size) ch1[idx].toInt() and 0xFF else 128
                    val bCh = if (ch2 != null && idx < ch2.size) ch2[idx].toInt() and 0xFF else 128
                    PsdColorConverter.labToSrgbInt(l, aCh, bCh)
                }
                else -> {
                    val rv = if (ch0 != null && idx < ch0.size) ch0[idx].toInt() and 0xFF else 0
                    val gv = if (ch1 != null && idx < ch1.size) ch1[idx].toInt() and 0xFF else rv
                    val bv = if (ch2 != null && idx < ch2.size) ch2[idx].toInt() and 0xFF else rv
                    converter.convertRgbBytesToSrgbInt(rv, gv, bv)
                }
            }

            pixels[idx] = if (isSection5Merged && alpha != null && a in 1..254) {
                PsdColorConverter.unpremultiplyWhiteMatte(srgb, a)
            } else {
                (a shl 24) or (srgb and 0x00FFFFFF)
            }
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

        private val ADJUSTMENT_KEYS = setOf(
            "SoCo", "GdFl", "nvrt", "post", "thrs", "brit", "CgEd",
            "levl", "curv", "hue2", "hue ", "blnc", "selc",
            "vibA", "expA", "phfl", "blwh", "grdm"
        )
    }
}
