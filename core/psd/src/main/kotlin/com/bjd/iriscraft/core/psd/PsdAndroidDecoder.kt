package com.bjd.iriscraft.core.psd

import android.graphics.Bitmap
import android.graphics.Canvas
import com.bjd.iriscraft.core.model.PsdLayerNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class SplitEyeGroupResult(
    val groupId: String,
    val name: String,
    val bitmap: Bitmap,
    val boundsCenterX: Float = 0f,
    val boundsCenterY: Float = 0f,
    val boundsHeight: Float = 0f
)

data class BitmapMultiEyeAnalysis(
    val plan: EyeAutoSplitPlan,
    val crops: List<Bitmap>
)

/**
 * Memory-safe Android streaming decoder for [PsdBinaryParser]:
 * - Mode A: [getMergedPreviewBitmap] seeks directly to Section 5 and downsamples scanline-by-scanline.
 * - Mode B: [composeLayers] streams one visible layer at a time onto the output canvas and recycles immediately.
 * - Mode C: [splitIntoIndependentEyes] processes one group/layer at a time and yields tightly-cropped Bitmaps.
 * - [analyzeMultiEyeBitmap] uses a lightweight <=512px analysis copy to detect 2-eye/4-eye sheets
 *   with near-zero memory overhead, then crops full-resolution square eyeballs directly from [source].
 */
class PsdAndroidDecoder(
    private val parser: PsdBinaryParser = PsdBinaryParser(),
    private val autoSplitter: EyeAutoSplitAnalyzer = EyeAutoSplitAnalyzer(),
    private val colorVariantAnalyzer: PsdColorVariantAnalyzer = PsdColorVariantAnalyzer(parser)
) {

    suspend fun detectColorVariants(psdFile: File, doc: ParsedPsdDocument): PsdColorVariantsAnalysis =
        withContext(Dispatchers.IO) {
            colorVariantAnalyzer.analyze(psdFile, doc)
        }

    suspend fun composeColorVariant(
        psdFile: File,
        doc: ParsedPsdDocument,
        activeVariantId: String,
        allVariantIds: Set<String>,
        includeBackground: Boolean = false,
        maxOutputDimension: Int = 1600
    ): Bitmap = withContext(Dispatchers.IO) {
        val bgIds = if (includeBackground) emptySet() else PsdLayerClassifier.findBackgroundLayerIds(doc)
        val nodeMap = doc.layersTopToBottom.associate { it.node.id to it.node }
        val activeAncestors = HashSet<String>()
        var curParent = nodeMap[activeVariantId]?.parentGroupId
        var guard = 0
        while (curParent != null && guard < 32) {
            activeAncestors.add(curParent)
            curParent = nodeMap[curParent]?.parentGroupId
            guard++
        }
        val overrideNodes = doc.layersTopToBottom.map { parsed ->
            val n = parsed.node
            when {
                n.id in bgIds -> n.copy(visible = false)
                n.id in allVariantIds -> n.copy(visible = n.id == activeVariantId)
                n.id in activeAncestors -> n.copy(visible = true)
                else -> n
            }
        }
        val composed = composeLayers(psdFile, doc, overrideNodes, maxOutputDimension)
        // Background in multi-layer PSDs belongs to PSD background layers; only trim pure studio paper on flat 1-layer docs
        if (!includeBackground && bgIds.isEmpty() && doc.layersTopToBottom.size <= 1) {
            stripBorderSolidBackground(composed)
        } else {
            composed
        }
    }

    /**
     * Flood-fills solid opaque outer sheet margins touching image borders to alpha=0
     * while preserving interior white specular catchlights, light rims & eye handles intact.
     */
    fun stripBorderSolidBackground(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 2 || h <= 2) return source
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        var transparentEdges = 0
        val perimeterCoords = ArrayList<Int>(w * 2 + h * 2)
        for (x in 0 until w) {
            perimeterCoords.add(x)
            perimeterCoords.add((h - 1) * w + x)
        }
        for (y in 1 until h - 1) {
            perimeterCoords.add(y * w)
            perimeterCoords.add(y * w + (w - 1))
        }

        for (idx in perimeterCoords) {
            if (((pixels[idx] ushr 24) and 0xFF) < 32) transparentEdges++
        }
        // Already has transparent borders
        if (transparentEdges > perimeterCoords.size * 0.25f) return source

        // Sample median border color from 8 anchor border pixels
        val anchors = intArrayOf(
            pixels[0], pixels[w - 1], pixels[(h - 1) * w], pixels[h * w - 1],
            pixels[w / 2], pixels[(h - 1) * w + w / 2], pixels[(h / 2) * w], pixels[(h / 2) * w + w - 1]
        )
        val rs = IntArray(8); val gs = IntArray(8); val bs = IntArray(8)
        for (i in 0 until 8) {
            rs[i] = (anchors[i] ushr 16) and 0xFF
            gs[i] = (anchors[i] ushr 8) and 0xFF
            bs[i] = anchors[i] and 0xFF
        }
        rs.sort(); gs.sort(); bs.sort()
        val bgR = rs[4]; val bgG = gs[4]; val bgB = bs[4]

        // Only strip pure/near-pure neutral studio white or obsidian outer paper without nibbling pale artwork edges
        val maxBg = max(bgR, max(bgG, bgB))
        val minBg = min(bgR, min(bgG, bgB))
        val isNeutralCanvas = (maxBg - minBg <= 14) && (minBg >= 244 || maxBg <= 18)
        if (!isNeutralCanvas) return source

        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0

        fun isBgColor(argb: Int): Boolean {
            val a = (argb ushr 24) and 0xFF
            if (a < 24) return true
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            return max(kotlin.math.abs(r - bgR), max(kotlin.math.abs(g - bgG), kotlin.math.abs(b - bgB))) <= 12
        }

        for (idx in perimeterCoords) {
            if (!visited[idx] && isBgColor(pixels[idx])) {
                visited[idx] = true
                queue[tail++] = idx
            }
        }
        if (tail == 0) return source

        while (head < tail) {
            val cur = queue[head++]
            pixels[cur] = pixels[cur] and 0x00FFFFFF // alpha = 0
            val x = cur % w
            val y = cur / w
            if (x > 0) {
                val n = cur - 1
                if (!visited[n] && isBgColor(pixels[n])) { visited[n] = true; queue[tail++] = n }
            }
            if (x + 1 < w) {
                val n = cur + 1
                if (!visited[n] && isBgColor(pixels[n])) { visited[n] = true; queue[tail++] = n }
            }
            if (y > 0) {
                val n = cur - w
                if (!visited[n] && isBgColor(pixels[n])) { visited[n] = true; queue[tail++] = n }
            }
            if (y + 1 < h) {
                val n = cur + w
                if (!visited[n] && isBgColor(pixels[n])) { visited[n] = true; queue[tail++] = n }
            }
        }

        val out = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        source.recycle()
        return out
    }

    fun analyzeMultiEyeBitmap(source: Bitmap): EyeAutoSplitPlan {
        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val maxAnalyzeDim = 1800
        val scale = if (max(srcW, srcH) > maxAnalyzeDim) {
            maxAnalyzeDim.toFloat() / max(srcW, srcH).toFloat()
        } else {
            1f
        }
        val aw = (srcW * scale).toInt().coerceAtLeast(1)
        val ah = (srcH * scale).toInt().coerceAtLeast(1)
        val proxyBmp = if (aw == srcW && ah == srcH && source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            // Preserve crisp thin gaps on dense >1800px sheets without bilinear halo smear
            Bitmap.createScaledBitmap(source, aw, ah, false)
        }
        val pixels = IntArray(aw * ah)
        proxyBmp.getPixels(pixels, 0, aw, 0, 0, aw, ah)
        if (proxyBmp !== source) proxyBmp.recycle()

        val rawPlan = autoSplitter.analyze(DecodedRaster(aw, ah, pixels))
        if (aw == srcW && ah == srcH) return rawPlan

        val invX = srcW.toFloat() / aw.toFloat()
        val invY = srcH.toFloat() / ah.toFloat()
        val mappedRegions = rawPlan.regions.map { reg ->
            val l = (reg.boundsLeft * invX).toInt().coerceIn(0, srcW - 1)
            val t = (reg.boundsTop * invY).toInt().coerceIn(0, srcH - 1)
            val r = (reg.boundsRight * invX).toInt().coerceIn(l + 1, srcW)
            val b = (reg.boundsBottom * invY).toInt().coerceIn(t + 1, srcH)
            val cropL = min((reg.cropLeft * invX).toInt().coerceIn(0, srcW - 1), l)
            val cropT = min((reg.cropTop * invY).toInt().coerceIn(0, srcH - 1), t)
            val cropR = max(((reg.cropLeft + reg.cropWidth) * invX).roundToInt(), r).coerceIn(cropL + 1, srcW)
            val cropB = max(((reg.cropTop + reg.cropHeight) * invY).roundToInt(), b).coerceIn(cropT + 1, srcH)
            val cropW = (cropR - cropL).coerceAtLeast(1)
            val cropH = (cropB - cropT).coerceAtLeast(1)
            reg.copy(
                boundsLeft = l,
                boundsTop = t,
                boundsRight = r,
                boundsBottom = b,
                cropLeft = cropL,
                cropTop = cropT,
                cropSize = max(cropW, cropH),
                centerX = reg.centerX * invX,
                centerY = reg.centerY * invY,
                areaPixels = (reg.areaPixels * invX * invY).toInt(),
                cropWidth = cropW,
                cropHeight = cropH
            )
        }
        return rawPlan.copy(
            sourceWidth = srcW,
            sourceHeight = srcH,
            regions = mappedRegions
        )
    }

    fun cropRegionBitmap(source: Bitmap, region: DetectedEyeRegion): Bitmap {
        val left = region.cropLeft.coerceIn(0, (source.width - 1).coerceAtLeast(0))
        val top = region.cropTop.coerceIn(0, (source.height - 1).coerceAtLeast(0))
        val cw = region.cropWidth.coerceIn(1, (source.width - left).coerceAtLeast(1))
        val ch = region.cropHeight.coerceIn(1, (source.height - top).coerceAtLeast(1))
        // Keep exact unclipped rectangle proportions without artificial top/bottom transparent padding
        return Bitmap.createBitmap(source, left, top, cw, ch)
    }

    /**
     * Exact pixel-level trim for single-eye canvases: keeps every non-transparent pixel intact
     * with safety margin and centers onto a 1:1 transparent square without approximation clipping.
     */
    fun trimTransparentToSquare(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 2 || h <= 2) return source
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        var minX = w
        var maxX = -1
        var minY = h
        var maxY = -1
        var transparentCount = 0
        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) {
                val a = (pixels[off + x] ushr 24) and 0xFF
                if (a > 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                } else {
                    transparentCount++
                }
            }
        }
        if (maxX < minX || maxY < minY || transparentCount < w * h * 0.05f) {
            if (w == h) return source.copy(Bitmap.Config.ARGB_8888, false)
            val side = max(w, h)
            val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(source, (side - w) * 0.5f, (side - h) * 0.5f, null)
            return out
        }

        val bw = maxX - minX + 1
        val bh = maxY - minY + 1
        val pad = max((max(bw, bh) * 0.04f).roundToInt(), 4)
        val l = (minX - pad).coerceAtLeast(0)
        val t = (minY - pad).coerceAtLeast(0)
        val r = (maxX + 1 + pad).coerceAtMost(w)
        val b = (maxY + 1 + pad).coerceAtMost(h)
        val cw = (r - l).coerceAtLeast(1)
        val ch = (b - t).coerceAtLeast(1)
        return Bitmap.createBitmap(source, l, t, cw, ch)
    }

    suspend fun extractMultiEyeCrops(source: Bitmap): BitmapMultiEyeAnalysis = withContext(Dispatchers.IO) {
        val plan = analyzeMultiEyeBitmap(source)
        val crops = if (plan.regions.size >= 2) {
            plan.regions.map { reg -> cropRegionBitmap(source, reg) }
        } else {
            emptyList()
        }
        BitmapMultiEyeAnalysis(plan = plan, crops = crops)
    }

    suspend fun analyzePreSegmentedBitmaps(bitmaps: List<Bitmap>): EyeAutoSplitPlan = withContext(Dispatchers.IO) {
        val rasters = bitmaps.map { bmp ->
            val dim = 96
            val scale = min(1f, dim.toFloat() / max(bmp.width, bmp.height).coerceAtLeast(1).toFloat())
            val w = (bmp.width * scale).toInt().coerceAtLeast(1)
            val h = (bmp.height * scale).toInt().coerceAtLeast(1)
            val proxy = if (w == bmp.width && h == bmp.height && bmp.config == Bitmap.Config.ARGB_8888) {
                bmp
            } else {
                Bitmap.createScaledBitmap(bmp, w, h, true)
            }
            val pixels = IntArray(w * h)
            proxy.getPixels(pixels, 0, w, 0, 0, w, h)
            if (proxy !== bmp) proxy.recycle()
            DecodedRaster(w, h, pixels)
        }
        autoSplitter.analyzePreSegmentedRasters(rasters)
    }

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
        includeBackground: Boolean = false,
        maxOutputDimension: Int = 1600
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (!includeBackground) {
            val bgIds = PsdLayerClassifier.findBackgroundLayerIds(doc)
            if (bgIds.isNotEmpty()) {
                val nodesWithoutBg = doc.layersTopToBottom.map { parsed ->
                    val n = parsed.node
                    if (n.id in bgIds) n.copy(visible = false) else n
                }
                return@withContext composeLayers(psdFile, doc, nodesWithoutBg, maxOutputDimension)
            }
        }
        val isFlatSingleLayer = doc.layersTopToBottom.size <= 1
        val merged = parser.decodeMergedComposite(psdFile, doc, maxOutputDimension)
        if (merged != null) {
            val rawBmp = toBitmap(merged)
            return@withContext if (!includeBackground && isFlatSingleLayer) {
                stripBorderSolidBackground(rawBmp)
            } else {
                rawBmp
            }
        }
        val composed = composeLayers(psdFile, doc, doc.layersTopToBottom.map { it.node }, maxOutputDimension)
        if (!includeBackground && isFlatSingleLayer) stripBorderSolidBackground(composed) else composed
    }

    /**
     * Mode B: Streams one layer at a time from [psdFile] using the pure-Kotlin
     * [PsdBlendCompositor] (27 blend modes, Pass-Through/Isolated groups, Clipping Masks,
     * Layer Masks, Fill/Adjustment layers, and Layer Styles).
     */
    suspend fun composeLayers(
        psdFile: File,
        doc: ParsedPsdDocument,
        layerNodes: List<PsdLayerNode>,
        maxOutputDimension: Int = 1600
    ): Bitmap = withContext(Dispatchers.IO) {
        val docW = doc.header.width.coerceAtLeast(1)
        val docH = doc.header.height.coerceAtLeast(1)
        val docMax = max(docW, docH)
        val scale = if (docMax > maxOutputDimension) maxOutputDimension.toFloat() / docMax.toFloat() else 1f
        val outW = (docW * scale).toInt().coerceAtLeast(1)
        val outH = (docH * scale).toInt().coerceAtLeast(1)

        val pixels = parser.openPixelSession(psdFile, doc).use { session ->
            PsdBlendCompositor.composeRegion(
                doc = doc,
                effectiveNodes = layerNodes,
                pixelSource = session.asCompositorSource(),
                roiLeft = 0,
                roiTop = 0,
                roiRight = docW,
                roiBottom = docH,
                outW = outW,
                outH = outH
            )
        }
        Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
    }

    /**
     * Mode C: Splits each top-level visible group folder (or ungrouped raster layer)
     * into an independent tightly-cropped eye Bitmap while streaming from [psdFile].
     */
    suspend fun splitIntoIndependentEyes(
        psdFile: File,
        doc: ParsedPsdDocument,
        selectedGroupOrLayerIds: Set<String>? = null,
        includeBackground: Boolean = false,
        maxItemDimension: Int = 1280
    ): List<SplitEyeGroupResult> = withContext(Dispatchers.IO) {
        val bgIds = if (includeBackground) emptySet() else PsdLayerClassifier.findBackgroundLayerIds(doc)
        val topLevelGroups = doc.layersTopToBottom.filter { it.node.isGroup && it.node.depth == 0 }
        val results = mutableListOf<SplitEyeGroupResult>()

        parser.openPixelSession(psdFile, doc).use { session ->
            val compositorSource = session.asCompositorSource()

            if (topLevelGroups.isNotEmpty()) {
                for (group in topLevelGroups) {
                    val gid = group.node.id
                    if (gid in bgIds) continue
                    if (selectedGroupOrLayerIds != null && gid !in selectedGroupOrLayerIds) continue

                    val descendants = doc.layersTopToBottom.filter {
                        !it.node.isGroup &&
                            it.node.id !in bgIds &&
                            isDescendantOf(it.node, gid, doc.layersTopToBottom)
                    }
                    val visibleBounded = descendants.filter {
                        it.node.visible && it.channelSlices.any { s -> s.channelId >= -1 } &&
                            it.node.boundsRight > it.node.boundsLeft && it.node.boundsBottom > it.node.boundsTop
                    }
                    if (visibleBounded.isEmpty()) continue

                    val activeIds = doc.layersTopToBottom
                        .filter {
                            it.node.id == gid ||
                                (it.node.id !in bgIds && isDescendantOf(it.node, gid, doc.layersTopToBottom))
                        }
                        .map { it.node.id }
                        .toSet()

                    val effectiveNodes = doc.layersTopToBottom.map { parsed ->
                        val n = parsed.node
                        when {
                            n.id == gid -> n.copy(visible = true)
                            n.id in activeIds -> n
                            else -> n.copy(visible = false)
                        }
                    }

                    val cropped = renderSubsetCroppedTight(
                        doc = doc,
                        compositorSource = compositorSource,
                        boundedLayers = visibleBounded,
                        effectiveNodes = effectiveNodes,
                        maxItemDimension = maxItemDimension
                    ) ?: continue
                    val (cx, cy, bh) = computeBoundsCenter(visibleBounded)
                    results += SplitEyeGroupResult(gid, group.node.name, cropped, cx, cy, bh)
                }
            }

            val standaloneRasters = doc.layersTopToBottom.filter {
                !it.node.isGroup &&
                    it.node.parentGroupId == null &&
                    !it.extras.clipping &&
                    it.node.id !in bgIds &&
                    it.channelSlices.any { s -> s.channelId >= -1 }
            }
            for (layer in standaloneRasters) {
                val lid = layer.node.id
                if (selectedGroupOrLayerIds != null && lid !in selectedGroupOrLayerIds) continue
                if (!layer.node.visible) continue
                // Include contiguous clipping layers immediately above this base layer (earlier in top-to-bottom list)
                val baseIdx = doc.layersTopToBottom.indexOfFirst { it.node.id == lid }
                val clippedAboveIds = HashSet<String>()
                var k = baseIdx - 1
                while (k >= 0) {
                    val above = doc.layersTopToBottom[k]
                    if (above.node.parentGroupId == null && above.extras.clipping && above.node.id !in bgIds) {
                        clippedAboveIds += above.node.id
                        k--
                    } else {
                        break
                    }
                }
                val effectiveNodes = doc.layersTopToBottom.map { parsed ->
                    val n = parsed.node
                    if (n.id == lid || n.id in clippedAboveIds) n else n.copy(visible = false)
                }
                val cropped = renderSubsetCroppedTight(
                    doc = doc,
                    compositorSource = compositorSource,
                    boundedLayers = listOf(layer),
                    effectiveNodes = effectiveNodes,
                    maxItemDimension = maxItemDimension
                ) ?: continue
                val (cx, cy, bh) = computeBoundsCenter(listOf(layer))
                results += SplitEyeGroupResult(lid, layer.node.name, cropped, cx, cy, bh)
            }
        }

        results
    }

    private fun computeBoundsCenter(layers: List<ParsedPsdLayer>): Triple<Float, Float, Float> {
        var minL = Int.MAX_VALUE
        var minT = Int.MAX_VALUE
        var maxR = Int.MIN_VALUE
        var maxB = Int.MIN_VALUE
        for (l in layers) {
            if (!l.node.visible || l.channelSlices.isEmpty()) continue
            if (l.node.boundsRight <= l.node.boundsLeft || l.node.boundsBottom <= l.node.boundsTop) continue
            minL = min(minL, l.node.boundsLeft)
            minT = min(minT, l.node.boundsTop)
            maxR = max(maxR, l.node.boundsRight)
            maxB = max(maxB, l.node.boundsBottom)
        }
        if (minL >= maxR || minT >= maxB) return Triple(0f, 0f, 0f)
        return Triple((minL + maxR) * 0.5f, (minT + maxB) * 0.5f, (maxB - minT).toFloat())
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

    private fun renderSubsetCroppedTight(
        doc: ParsedPsdDocument,
        compositorSource: PsdLayerPixelSource,
        boundedLayers: List<ParsedPsdLayer>,
        effectiveNodes: List<PsdLayerNode>,
        maxItemDimension: Int
    ): Bitmap? {
        var minL = Int.MAX_VALUE
        var minT = Int.MAX_VALUE
        var maxR = Int.MIN_VALUE
        var maxB = Int.MIN_VALUE

        for (l in boundedLayers) {
            if (!l.node.visible) continue
            if (l.node.boundsRight <= l.node.boundsLeft || l.node.boundsBottom <= l.node.boundsTop) continue
            val fxPad = computeEffectMargin(l.extras.effects)
            minL = min(minL, l.node.boundsLeft - fxPad)
            minT = min(minT, l.node.boundsTop - fxPad)
            maxR = max(maxR, l.node.boundsRight + fxPad)
            maxB = max(maxB, l.node.boundsBottom + fxPad)
        }
        if (minL >= maxR || minT >= maxB) return null

        val roiL = minL.coerceIn(0, doc.header.width - 1)
        val roiT = minT.coerceIn(0, doc.header.height - 1)
        val roiR = maxR.coerceIn(roiL + 1, doc.header.width)
        val roiB = maxB.coerceIn(roiT + 1, doc.header.height)

        val rawW = roiR - roiL
        val rawH = roiB - roiT
        val scale = if (max(rawW, rawH) > maxItemDimension) maxItemDimension.toFloat() / max(rawW, rawH).toFloat() else 1f
        val outW = (rawW * scale).roundToInt().coerceIn(1, maxItemDimension)
        val outH = (rawH * scale).roundToInt().coerceIn(1, maxItemDimension)

        val pixels = PsdBlendCompositor.composeRegion(
            doc = doc,
            effectiveNodes = effectiveNodes,
            pixelSource = compositorSource,
            roiLeft = roiL,
            roiTop = roiT,
            roiRight = roiR,
            roiBottom = roiB,
            outW = outW,
            outH = outH
        )
        return Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
    }

    private fun computeEffectMargin(fx: PsdLayerEffects?): Int {
        if (fx == null || !fx.masterEnabled) return 0
        var pad = 0
        fx.dropShadow?.let { pad = max(pad, ceil(it.distancePx + it.sizePx).toInt()) }
        fx.outerGlow?.let { pad = max(pad, ceil(it.sizePx).toInt()) }
        fx.stroke?.let { if (it.position != "InsF") pad = max(pad, ceil(it.sizePx).toInt()) }
        return pad.coerceAtMost(256)
    }
}
