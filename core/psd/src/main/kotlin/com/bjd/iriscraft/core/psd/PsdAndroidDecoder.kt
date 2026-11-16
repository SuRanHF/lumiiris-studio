package com.bjd.iriscraft.core.psd

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.bjd.iriscraft.core.model.PsdLayerNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min

data class SplitEyeGroupResult(
    val groupId: String,
    val name: String,
    val bitmap: Bitmap
)

/**
 * Memory-safe Android streaming decoder for [PsdBinaryParser]:
 * - Mode A: [getMergedPreviewBitmap] seeks directly to Section 5 and downsamples scanline-by-scanline.
 * - Mode B: [composeLayers] streams one visible layer at a time onto the output canvas and recycles immediately.
 * - Mode C: [splitIntoIndependentEyes] processes one group/layer at a time and yields tightly-cropped Bitmaps.
 */
class PsdAndroidDecoder(
    private val parser: PsdBinaryParser = PsdBinaryParser()
) {

    suspend fun parseMetadata(file: File): ParsedPsdDocument =
        withContext(Dispatchers.IO) {
            parser.parseMetadata(file)
        }

    fun toBitmap(raster: DecodedRaster): Bitmap {
        return Bitmap.createBitmap(
            raster.argbPixels,
            raster.width,
            raster.height,
            Bitmap.Config.ARGB_8888
        )
    }

    suspend fun getMergedPreviewBitmap(
        psdFile: File,
        doc: ParsedPsdDocument,
        maxOutputDimension: Int = 1600
    ): Bitmap? = withContext(Dispatchers.IO) {
        val merged = parser.decodeMergedComposite(psdFile, doc, maxOutputDimension)
        if (merged != null) return@withContext toBitmap(merged)
        composeLayers(psdFile, doc, doc.layersTopToBottom.map { it.node }, maxOutputDimension)
    }

    /**
     * Mode B: Streams one layer at a time from [psdFile] according to visibility & opacity overrides.
     */
    suspend fun composeLayers(
        psdFile: File,
        doc: ParsedPsdDocument,
        layerNodes: List<PsdLayerNode>,
        maxOutputDimension: Int = 1600
    ): Bitmap = withContext(Dispatchers.IO) {
        val docMax = max(doc.header.width, doc.header.height).coerceAtLeast(1)
        val scale = if (docMax > maxOutputDimension) maxOutputDimension.toFloat() / docMax.toFloat() else 1f
        val outW = (doc.header.width * scale).toInt().coerceAtLeast(1)
        val outH = (doc.header.height * scale).toInt().coerceAtLeast(1)
        val outBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBitmap)

        val nodeById = layerNodes.associateBy { it.id }
        val hiddenGroupIds = layerNodes.filter { it.isGroup && !it.visible }.map { it.id }.toSet()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        for (parsedLayer in doc.layersTopToBottom.asReversed()) {
            val stateNode = nodeById[parsedLayer.node.id] ?: parsedLayer.node
            if (stateNode.isGroup || !stateNode.visible) continue
            if (stateNode.parentGroupId != null && stateNode.parentGroupId in hiddenGroupIds) continue

            val layerW = (stateNode.boundsRight - stateNode.boundsLeft).coerceAtLeast(0)
            val layerH = (stateNode.boundsBottom - stateNode.boundsTop).coerceAtLeast(0)
            if (layerW <= 0 || layerH <= 0) continue

            val targetLayerMax = max((layerW * scale).toInt(), (layerH * scale).toInt()).coerceIn(64, maxOutputDimension)
            val raster = parser.decodeLayerRaster(psdFile, doc, parsedLayer, targetLayerMax) ?: continue
            val layerBitmap = toBitmap(raster)

            paint.alpha = (stateNode.opacity.coerceIn(0f, 1f) * 255f).toInt()
            paint.xfermode = mapBlendMode(stateNode.blendKey)

            val dstRect = Rect(
                (stateNode.boundsLeft * scale).toInt(),
                (stateNode.boundsTop * scale).toInt(),
                (stateNode.boundsRight * scale).toInt(),
                (stateNode.boundsBottom * scale).toInt()
            )
            if (dstRect.width() > 0 && dstRect.height() > 0) {
                canvas.drawBitmap(layerBitmap, null, dstRect, paint)
            }
            layerBitmap.recycle()
        }
        outBitmap
    }

    /**
     * Mode C: Splits each top-level visible group folder (or ungrouped raster layer)
     * into an independent tightly-cropped eye Bitmap while streaming from [psdFile].
     */
    suspend fun splitIntoIndependentEyes(
        psdFile: File,
        doc: ParsedPsdDocument,
        selectedGroupOrLayerIds: Set<String>? = null,
        maxItemDimension: Int = 1280
    ): List<SplitEyeGroupResult> = withContext(Dispatchers.IO) {
        val topLevelGroups = doc.layersTopToBottom.filter { it.node.isGroup && it.node.depth == 0 }
        val results = mutableListOf<SplitEyeGroupResult>()

        if (topLevelGroups.isNotEmpty()) {
            for (group in topLevelGroups) {
                val gid = group.node.id
                if (selectedGroupOrLayerIds != null && gid !in selectedGroupOrLayerIds) continue
                val children = doc.layersTopToBottom.filter {
                    !it.node.isGroup && isDescendantOf(it.node, gid, doc.layersTopToBottom) && it.channelSlices.isNotEmpty()
                }
                if (children.isEmpty()) continue
                val cropped = renderAndCropTightStreaming(psdFile, doc, children, maxItemDimension) ?: continue
                results += SplitEyeGroupResult(gid, group.node.name, cropped)
            }
        }

        val standaloneRasters = doc.layersTopToBottom.filter {
            !it.node.isGroup && it.node.parentGroupId == null && it.channelSlices.isNotEmpty()
        }
        for (layer in standaloneRasters) {
            val lid = layer.node.id
            if (selectedGroupOrLayerIds != null && lid !in selectedGroupOrLayerIds) continue
            val cropped = renderAndCropTightStreaming(psdFile, doc, listOf(layer), maxItemDimension) ?: continue
            results += SplitEyeGroupResult(lid, layer.node.name, cropped)
        }

        results
    }

    private fun isDescendantOf(
        node: PsdLayerNode,
        ancestorId: String,
        all: List<ParsedPsdLayer>
    ): Boolean {
        var cur: String? = node.parentGroupId
        var guard = 0
        while (cur != null && guard < 32) {
            if (cur == ancestorId) return true
            cur = all.firstOrNull { it.node.id == cur }?.node?.parentGroupId
            guard++
        }
        return false
    }

    private fun renderAndCropTightStreaming(
        psdFile: File,
        doc: ParsedPsdDocument,
        layersTopToBottom: List<ParsedPsdLayer>,
        maxItemDimension: Int
    ): Bitmap? {
        var minL = Int.MAX_VALUE
        var minT = Int.MAX_VALUE
        var maxR = Int.MIN_VALUE
        var maxB = Int.MIN_VALUE

        for (l in layersTopToBottom) {
            if (!l.node.visible || l.channelSlices.isEmpty()) continue
            if (l.node.boundsRight <= l.node.boundsLeft || l.node.boundsBottom <= l.node.boundsTop) continue
            minL = min(minL, l.node.boundsLeft)
            minT = min(minT, l.node.boundsTop)
            maxR = max(maxR, l.node.boundsRight)
            maxB = max(maxB, l.node.boundsBottom)
        }
        if (minL >= maxR || minT >= maxB) return null

        val rawW = maxR - minL
        val rawH = maxB - minT
        val scale = if (max(rawW, rawH) > maxItemDimension) maxItemDimension.toFloat() / max(rawW, rawH).toFloat() else 1f
        val outW = (rawW * scale).toInt().coerceIn(1, maxItemDimension)
        val outH = (rawH * scale).toInt().coerceIn(1, maxItemDimension)

        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        for (l in layersTopToBottom.asReversed()) {
            if (!l.node.visible || l.channelSlices.isEmpty()) continue
            val lw = l.node.boundsRight - l.node.boundsLeft
            val lh = l.node.boundsBottom - l.node.boundsTop
            if (lw <= 0 || lh <= 0) continue

            val layerMax = max((lw * scale).toInt(), (lh * scale).toInt()).coerceIn(64, maxItemDimension)
            val raster = parser.decodeLayerRaster(psdFile, doc, l, layerMax) ?: continue
            val lb = toBitmap(raster)

            paint.alpha = (l.node.opacity.coerceIn(0f, 1f) * 255f).toInt()
            paint.xfermode = mapBlendMode(l.node.blendKey)
            val dst = Rect(
                ((l.node.boundsLeft - minL) * scale).toInt(),
                ((l.node.boundsTop - minT) * scale).toInt(),
                ((l.node.boundsRight - minL) * scale).toInt(),
                ((l.node.boundsBottom - minT) * scale).toInt()
            )
            canvas.drawBitmap(lb, null, dst, paint)
            lb.recycle()
        }
        return bmp
    }

    private fun mapBlendMode(key: String): PorterDuffXfermode? = when (key) {
        "mul " -> PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        "scrn" -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        "over" -> PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
        "dark" -> PorterDuffXfermode(PorterDuff.Mode.DARKEN)
        "lite" -> PorterDuffXfermode(PorterDuff.Mode.LIGHTEN)
        else -> null
    }
}
