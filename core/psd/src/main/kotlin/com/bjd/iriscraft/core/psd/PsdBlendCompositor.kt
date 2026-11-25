package com.bjd.iriscraft.core.psd

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin pixel buffer representing a decoded raster region in output-canvas space.
 * Pixels are packed 32-bit non-premultiplied sRGB ARGB (`0xAARRGGBB`).
 */
internal data class ScaledRasterBuffer(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val pixels: IntArray
)

/**
 * Abstracts lazy region decoding of raster channels and layer masks for [PsdBlendCompositor].
 */
internal interface PsdLayerPixelSource {
    /**
     * Decodes [layer]'s pixel channels covering the intersection with PSD ROI
     * `[roiLeft..roiRight, roiTop..roiBottom]` scaled by [scale] into output space.
     * Coordinates `(left, top, width, height)` in the returned buffer are relative to
     * the output canvas `(0..outW, 0..outH)`.
     */
    fun decodeLayerRasterForRoi(
        layer: ParsedPsdLayer,
        roiLeft: Int,
        roiTop: Int,
        roiRight: Int,
        roiBottom: Int,
        outW: Int,
        outH: Int,
        scale: Float
    ): ScaledRasterBuffer?

    /**
     * Decodes [layer]'s user/vector mask (`channelId == -2` or `-3`) mapped onto the
     * full output ROI (`outW x outH`), returning an `outW * outH` byte alpha array (`0..255`),
     * or `null` if the layer has no active mask.
     */
    fun decodeLayerMaskForRoi(
        layer: ParsedPsdLayer,
        roiLeft: Int,
        roiTop: Int,
        outW: Int,
        outH: Int,
        scale: Float
    ): ByteArray?
}

/**
 * Pure-Kotlin Adobe Photoshop-faithful layer tree compositor.
 *
 * Implements:
 * - All 27 Photoshop blend modes (`norm`, `diss`, `dark`, `mul `, `idiv`, `lbrn`, `dkCl`,
 *   `lite`, `scrn`, `div `, `lddg`, `lgCl`, `over`, `sLit`, `hLit`, `vLit`, `lLit`, `pLit`,
 *   `hMix`, `diff`, `smud`, `fsub`, `fdiv`, `hue `, `sat `, `colr`, `lum `)
 * - Special 8 Fill Opacity (`iOpa`) neutral-color scaling
 * - Pass-Through (`"pass"`) vs isolated (`"norm"`, etc.) group compositing with group opacity/masks
 * - Clipping Mask (`clipping == true`) stacks respecting `'clbl'` (Blend Clipped Layers as Group)
 * - Layer Masks (`-2`/`-3`) with bounds, `defaultColor`, `inverted`, `density`, and `featherPx`
 * - Fill & Adjustment layers (`SoCo`, `GdFl`, `curv`, `levl`, `hue2`, `blnc`, `selc`, `CgEd`/`brit`,
 *   `vibA`, `expA`, `phfl`, `blwh`, `grdm`, `nvrt`, `post`, `thrs`)
 * - Layer Styles (`lfx2`/`lmfx`: `SoFi`, `GrFl`, `DrSh`, `IrSh`, `OrGl`, `IrGl`, `FrFX`)
 */
internal object PsdBlendCompositor {

    private sealed class CompositeNode {
        data class Leaf(
            val parsed: ParsedPsdLayer,
            val effectiveNode: com.bjd.iriscraft.core.model.PsdLayerNode
        ) : CompositeNode()

        data class Group(
            val header: ParsedPsdLayer,
            val effectiveNode: com.bjd.iriscraft.core.model.PsdLayerNode,
            val childrenTopToBottom: List<CompositeNode>
        ) : CompositeNode()
    }

    /**
     * Renders [doc] restricted to PSD region `[roiLeft..roiRight, roiTop..roiBottom]`
     * into an `outW x outH` non-premultiplied ARGB `IntArray`.
     */
    fun composeRegion(
        doc: ParsedPsdDocument,
        effectiveNodes: List<com.bjd.iriscraft.core.model.PsdLayerNode>?,
        pixelSource: PsdLayerPixelSource,
        roiLeft: Int,
        roiTop: Int,
        roiRight: Int,
        roiBottom: Int,
        outW: Int,
        outH: Int
    ): IntArray {
        val out = IntArray(outW * outH)
        if (outW <= 0 || outH <= 0 || roiRight <= roiLeft || roiBottom <= roiTop) return out

        val scale = outW.toFloat() / (roiRight - roiLeft).toFloat()
        val nodeById = effectiveNodes?.associateBy { it.id }
        val rootNodes = buildCompositeTree(doc.layersTopToBottom, nodeById)

        val ctx = RenderContext(
            doc = doc,
            pixelSource = pixelSource,
            roiLeft = roiLeft,
            roiTop = roiTop,
            roiRight = roiRight,
            roiBottom = roiBottom,
            outW = outW,
            outH = outH,
            scale = scale
        )

        renderChildrenBottomToTop(rootNodes, backdrop = out, ctx = ctx)
        return out
    }

    private data class RenderContext(
        val doc: ParsedPsdDocument,
        val pixelSource: PsdLayerPixelSource,
        val roiLeft: Int,
        val roiTop: Int,
        val roiRight: Int,
        val roiBottom: Int,
        val outW: Int,
        val outH: Int,
        val scale: Float
    )

    private fun buildCompositeTree(
        layersTopToBottom: List<ParsedPsdLayer>,
        overrideById: Map<String, com.bjd.iriscraft.core.model.PsdLayerNode>?
    ): List<CompositeNode> {
        var idx = 0
        fun parseList(expectedParentId: String?): List<CompositeNode> {
            val result = ArrayList<CompositeNode>()
            while (idx < layersTopToBottom.size) {
                val parsed = layersTopToBottom[idx]
                if (parsed.sectionDividerType == 3) {
                    idx++
                    continue
                }
                if (parsed.node.parentGroupId != expectedParentId) {
                    return result
                }

                val effective = overrideById?.get(parsed.node.id) ?: parsed.node
                idx++
                if (parsed.node.isGroup || parsed.sectionDividerType == 1 || parsed.sectionDividerType == 2) {
                    val children = parseList(expectedParentId = parsed.node.id)
                    result += CompositeNode.Group(parsed, effective, children)
                } else {
                    result += CompositeNode.Leaf(parsed, effective)
                }
            }
            return result
        }
        return parseList(expectedParentId = null)
    }

    private fun renderChildrenBottomToTop(
        childrenTopToBottom: List<CompositeNode>,
        backdrop: IntArray,
        ctx: RenderContext
    ) {
        if (childrenTopToBottom.isEmpty()) return
        // PSD visual compositing processes Bottom -> Top
        val bottomToTop = childrenTopToBottom.asReversed()
        var i = 0
        while (i < bottomToTop.size) {
            val node = bottomToTop[i]
            val clipped = ArrayList<CompositeNode>()
            var j = i + 1
            while (j < bottomToTop.size) {
                val next = bottomToTop[j]
                val isClipped = when (next) {
                    is CompositeNode.Leaf -> next.parsed.extras.clipping
                    is CompositeNode.Group -> next.header.extras.clipping
                }
                if (!isClipped) break
                clipped += next
                j++
            }
            i = j

            if (!isNodeVisible(node)) continue

            if (clipped.isEmpty()) {
                renderSingleNode(node, backdrop, clipAlphaMask = null, ctx = ctx)
            } else {
                renderBaseWithClippedNodes(node, clipped, backdrop, ctx)
            }
        }
    }

    private fun isNodeVisible(node: CompositeNode): Boolean = when (node) {
        is CompositeNode.Leaf -> node.effectiveNode.visible && node.effectiveNode.opacity > 0.001f
        is CompositeNode.Group -> node.effectiveNode.visible && node.effectiveNode.opacity > 0.001f
    }

    private fun renderBaseWithClippedNodes(
        base: CompositeNode,
        clippedNodes: List<CompositeNode>,
        backdrop: IntArray,
        ctx: RenderContext
    ) {
        val visibleClipped = clippedNodes.filter { isNodeVisible(it) }
        if (visibleClipped.isEmpty()) {
            renderSingleNode(base, backdrop, clipAlphaMask = null, ctx = ctx)
            return
        }

        val baseParsed = when (base) {
            is CompositeNode.Leaf -> base.parsed
            is CompositeNode.Group -> base.header
        }
        val baseEffective = when (base) {
            is CompositeNode.Leaf -> base.effectiveNode
            is CompositeNode.Group -> base.effectiveNode
        }
        val blendClippedAsGroup = baseParsed.extras.blendClippedAsGroup
        val pixelCount = ctx.outW * ctx.outH

        // Decode / render base into an isolated transparent buffer to obtain its true shape alpha mask
        val baseIsolated = IntArray(pixelCount)
        renderNodePixelsAtFullOpacity(base, baseIsolated, ctx)

        val clipMask = ByteArray(pixelCount)
        for (p in 0 until pixelCount) {
            clipMask[p] = ((baseIsolated[p] ushr 24) and 0xFF).toByte()
        }

        if (blendClippedAsGroup) {
            // Composite clipped layers inside the isolated base buffer, masked by base shape alpha
            for (clipChild in visibleClipped) {
                renderSingleNode(clipChild, baseIsolated, clipAlphaMask = clipMask, ctx = ctx)
            }
            // Enforce strict source-atop clipping alpha on baseIsolated (preserve original base alpha)
            for (p in 0 until pixelCount) {
                val baseA = clipMask[p].toInt() and 0xFF
                baseIsolated[p] = (baseA shl 24) or (baseIsolated[p] and 0x00FFFFFF)
            }
            // Apply base's Layer Mask + Layer Effects if base had any, then blend whole bundle onto backdrop
            val fx = baseParsed.extras.effects?.takeIf { it.masterEnabled }
            if (fx != null) {
                renderOuterEffectsBehind(baseIsolated, ctx.outW, ctx.outH, ctx.scale, fx, backdrop)
                applyInteriorEffects(baseIsolated, baseIsolated, baseParsed.extras.fillOpacity, ctx, fx)
            }
            blendBufferOntoBackdrop(
                src = baseIsolated,
                srcLeft = 0,
                srcTop = 0,
                srcW = ctx.outW,
                srcH = ctx.outH,
                backdrop = backdrop,
                outW = ctx.outW,
                outH = ctx.outH,
                blendKey = normalizeBlendKey(baseParsed, baseEffective),
                opacity = baseEffective.opacity,
                fillOpacity = if (fx != null) 1f else baseParsed.extras.fillOpacity,
                clipAlphaMask = null
            )
            if (fx?.stroke != null) {
                renderStrokeEffect(baseIsolated, ctx.outW, ctx.outH, ctx.scale, fx.stroke, backdrop, baseEffective.opacity, null)
            }
        } else {
            // Render base directly onto backdrop first, then each clipped child masked by clipMask
            renderSingleNode(base, backdrop, clipAlphaMask = null, ctx = ctx)
            for (clipChild in visibleClipped) {
                renderSingleNode(clipChild, backdrop, clipAlphaMask = clipMask, ctx = ctx)
            }
        }
    }

    private fun renderNodePixelsAtFullOpacity(
        node: CompositeNode,
        target: IntArray,
        ctx: RenderContext
    ) {
        when (node) {
            is CompositeNode.Group -> {
                renderChildrenBottomToTop(node.childrenTopToBottom, target, ctx)
                val mask = ctx.pixelSource.decodeLayerMaskForRoi(
                    node.header, ctx.roiLeft, ctx.roiTop, ctx.outW, ctx.outH, ctx.scale
                )
                if (mask != null) applyMaskInPlace(target, 0, 0, ctx.outW, ctx.outH, mask, ctx.outW)
            }
            is CompositeNode.Leaf -> {
                val adj = node.parsed.extras.adjustment
                if (adj is PsdAdjustmentSpec.SolidColorFill || adj is PsdAdjustmentSpec.GradientFill) {
                    val buf = generateFillLayerBuffer(node.parsed, adj, ctx)
                    val mask = ctx.pixelSource.decodeLayerMaskForRoi(
                        node.parsed, ctx.roiLeft, ctx.roiTop, ctx.outW, ctx.outH, ctx.scale
                    )
                    if (mask != null) applyMaskInPlace(buf, 0, 0, ctx.outW, ctx.outH, mask, ctx.outW)
                    System.arraycopy(buf, 0, target, 0, target.size)
                } else {
                    val raster = ctx.pixelSource.decodeLayerRasterForRoi(
                        node.parsed, ctx.roiLeft, ctx.roiTop, ctx.roiRight, ctx.roiBottom, ctx.outW, ctx.outH, ctx.scale
                    ) ?: return
                    val mask = ctx.pixelSource.decodeLayerMaskForRoi(
                        node.parsed, ctx.roiLeft, ctx.roiTop, ctx.outW, ctx.outH, ctx.scale
                    )
                    if (mask != null) {
                        applyMaskInPlace(raster.pixels, raster.left, raster.top, raster.width, raster.height, mask, ctx.outW)
                    }
                    copyRegionIntoFull(raster, target, ctx.outW, ctx.outH)
                }
            }
        }
    }

    private fun renderSingleNode(
        node: CompositeNode,
        backdrop: IntArray,
        clipAlphaMask: ByteArray?,
        ctx: RenderContext
    ) {
        when (node) {
            is CompositeNode.Group -> renderGroupNode(node, backdrop, clipAlphaMask, ctx)
            is CompositeNode.Leaf -> renderLeafNode(node, backdrop, clipAlphaMask, ctx)
        }
    }

    private fun renderGroupNode(
        group: CompositeNode.Group,
        backdrop: IntArray,
        clipAlphaMask: ByteArray?,
        ctx: RenderContext
    ) {
        val blendKey = normalizeGroupBlendKey(group.header, group.effectiveNode)
        val opacity = group.effectiveNode.opacity.coerceIn(0f, 1f)
        val fillOpacity = group.header.extras.fillOpacity.coerceIn(0f, 1f)
        val groupMask = ctx.pixelSource.decodeLayerMaskForRoi(
            group.header, ctx.roiLeft, ctx.roiTop, ctx.outW, ctx.outH, ctx.scale
        )
        val fx = group.header.extras.effects?.takeIf { it.masterEnabled }

        if (blendKey == "pass") {
            val needsSnapshot = opacity < 0.999f || groupMask != null || clipAlphaMask != null || fx != null
            if (!needsSnapshot) {
                renderChildrenBottomToTop(group.childrenTopToBottom, backdrop, ctx)
                return
            }
            val orig = backdrop.copyOf()
            renderChildrenBottomToTop(group.childrenTopToBottom, backdrop, ctx)
            // Lerp modified backdrop back onto orig using opacity * groupMask * clipAlphaMask
            for (p in backdrop.indices) {
                var w = opacity
                if (groupMask != null) w *= (groupMask[p].toInt() and 0xFF) / 255f
                if (clipAlphaMask != null) w *= (clipAlphaMask[p].toInt() and 0xFF) / 255f
                if (w >= 0.999f) continue
                if (w <= 0.001f) {
                    backdrop[p] = orig[p]
                    continue
                }
                backdrop[p] = lerpPremulPixel(orig[p], backdrop[p], w)
            }
            return
        }

        // Isolated Group (norm, mul , sLit, etc.)
        val groupBuf = IntArray(ctx.outW * ctx.outH)
        renderChildrenBottomToTop(group.childrenTopToBottom, groupBuf, ctx)
        if (groupMask != null) {
            applyMaskInPlace(groupBuf, 0, 0, ctx.outW, ctx.outH, groupMask, ctx.outW)
        }
        if (fx != null) {
            renderOuterEffectsBehind(groupBuf, ctx.outW, ctx.outH, ctx.scale, fx, backdrop)
            applyInteriorEffects(groupBuf, groupBuf, fillOpacity, ctx, fx)
        }
        blendBufferOntoBackdrop(
            src = groupBuf,
            srcLeft = 0,
            srcTop = 0,
            srcW = ctx.outW,
            srcH = ctx.outH,
            backdrop = backdrop,
            outW = ctx.outW,
            outH = ctx.outH,
            blendKey = blendKey,
            opacity = opacity,
            fillOpacity = if (fx != null) 1f else fillOpacity,
            clipAlphaMask = clipAlphaMask
        )
        if (fx?.stroke != null) {
            renderStrokeEffect(groupBuf, ctx.outW, ctx.outH, ctx.scale, fx.stroke, backdrop, opacity, clipAlphaMask)
        }
    }

    private fun renderLeafNode(
        leaf: CompositeNode.Leaf,
        backdrop: IntArray,
        clipAlphaMask: ByteArray?,
        ctx: RenderContext
    ) {
        val parsed = leaf.parsed
        val effective = leaf.effectiveNode
        val blendKey = normalizeBlendKey(parsed, effective)
        val opacity = effective.opacity.coerceIn(0f, 1f)
        val fillOpacity = parsed.extras.fillOpacity.coerceIn(0f, 1f)
        val adj = parsed.extras.adjustment
        val fx = parsed.extras.effects?.takeIf { it.masterEnabled }

        // 1. Fill Layers (Solid Color / Gradient Fill)
        if (adj is PsdAdjustmentSpec.SolidColorFill || adj is PsdAdjustmentSpec.GradientFill) {
            val mask = ctx.pixelSource.decodeLayerMaskForRoi(
                parsed, ctx.roiLeft, ctx.roiTop, ctx.outW, ctx.outH, ctx.scale
            )
            val fillBuf = generateFillLayerBuffer(parsed, adj, ctx)
            if (mask != null) applyMaskInPlace(fillBuf, 0, 0, ctx.outW, ctx.outH, mask, ctx.outW)
            blendWithEffects(
                srcPixels = fillBuf,
                srcLeft = 0,
                srcTop = 0,
                srcW = ctx.outW,
                srcH = ctx.outH,
                backdrop = backdrop,
                ctx = ctx,
                blendKey = blendKey,
                opacity = opacity,
                fillOpacity = fillOpacity,
                clipAlphaMask = clipAlphaMask,
                fx = fx
            )
            return
        }

        // 2. Adjustment Layers (Curves, Levels, Hue/Sat, Color Balance, Selective Color, etc.)
        if (adj != null) {
            val mask = ctx.pixelSource.decodeLayerMaskForRoi(
                parsed, ctx.roiLeft, ctx.roiTop, ctx.outW, ctx.outH, ctx.scale
            ) ?: parsed.extras.maskMeta?.let { meta ->
                if (!meta.disabled) ByteArray(ctx.outW * ctx.outH) { meta.defaultColor.coerceIn(0, 255).toByte() }
                else null
            }
            applyAdjustmentLayerToBackdrop(
                spec = adj,
                backdrop = backdrop,
                outW = ctx.outW,
                outH = ctx.outH,
                blendKey = blendKey,
                opacity = opacity,
                fillOpacity = fillOpacity,
                layerMask = mask,
                clipAlphaMask = clipAlphaMask
            )
            return
        }

        // 3. Normal Raster Layer
        val raster = ctx.pixelSource.decodeLayerRasterForRoi(
            parsed, ctx.roiLeft, ctx.roiTop, ctx.roiRight, ctx.roiBottom, ctx.outW, ctx.outH, ctx.scale
        ) ?: return

        val mask = ctx.pixelSource.decodeLayerMaskForRoi(
            parsed, ctx.roiLeft, ctx.roiTop, ctx.outW, ctx.outH, ctx.scale
        )
        if (mask != null) {
            applyMaskInPlace(raster.pixels, raster.left, raster.top, raster.width, raster.height, mask, ctx.outW)
        }

        blendWithEffects(
            srcPixels = raster.pixels,
            srcLeft = raster.left,
            srcTop = raster.top,
            srcW = raster.width,
            srcH = raster.height,
            backdrop = backdrop,
            ctx = ctx,
            blendKey = blendKey,
            opacity = opacity,
            fillOpacity = fillOpacity,
            clipAlphaMask = clipAlphaMask,
            fx = fx
        )
    }

    private fun blendWithEffects(
        srcPixels: IntArray,
        srcLeft: Int,
        srcTop: Int,
        srcW: Int,
        srcH: Int,
        backdrop: IntArray,
        ctx: RenderContext,
        blendKey: String,
        opacity: Float,
        fillOpacity: Float,
        clipAlphaMask: ByteArray?,
        fx: PsdLayerEffects?
    ) {
        if (fx == null) {
            blendBufferOntoBackdrop(
                src = srcPixels,
                srcLeft = srcLeft,
                srcTop = srcTop,
                srcW = srcW,
                srcH = srcH,
                backdrop = backdrop,
                outW = ctx.outW,
                outH = ctx.outH,
                blendKey = blendKey,
                opacity = opacity,
                fillOpacity = fillOpacity,
                clipAlphaMask = clipAlphaMask
            )
            return
        }

        // Promote to full canvas buffer when effects can extend beyond layer bounds
        val fullBuf = if (srcLeft == 0 && srcTop == 0 && srcW == ctx.outW && srcH == ctx.outH) {
            srcPixels
        } else {
            IntArray(ctx.outW * ctx.outH).also { dst ->
                for (y in 0 until srcH) {
                    val dy = srcTop + y
                    if (dy !in 0 until ctx.outH) continue
                    val rowDst = dy * ctx.outW
                    val rowSrc = y * srcW
                    for (x in 0 until srcW) {
                        val dx = srcLeft + x
                        if (dx in 0 until ctx.outW) {
                            dst[rowDst + dx] = srcPixels[rowSrc + x]
                        }
                    }
                }
            }
        }

        renderOuterEffectsBehind(fullBuf, ctx.outW, ctx.outH, ctx.scale, fx, backdrop)
        val hasInteriorOverlay = fx.solidFill != null || fx.gradientFill != null || fx.innerShadow != null || fx.innerGlow != null
        val effectiveBuf = if (hasInteriorOverlay) fullBuf.copyOf() else fullBuf
        if (hasInteriorOverlay) {
            applyInteriorEffects(effectiveBuf, fullBuf, fillOpacity, ctx, fx)
        }
        blendBufferOntoBackdrop(
            src = effectiveBuf,
            srcLeft = 0,
            srcTop = 0,
            srcW = ctx.outW,
            srcH = ctx.outH,
            backdrop = backdrop,
            outW = ctx.outW,
            outH = ctx.outH,
            blendKey = blendKey,
            opacity = opacity,
            fillOpacity = if (hasInteriorOverlay) 1f else fillOpacity,
            clipAlphaMask = clipAlphaMask
        )
        if (fx.stroke != null) {
            renderStrokeEffect(fullBuf, ctx.outW, ctx.outH, ctx.scale, fx.stroke, backdrop, opacity, clipAlphaMask)
        }
    }

    private fun generateFillLayerBuffer(
        parsed: ParsedPsdLayer,
        adj: PsdAdjustmentSpec,
        ctx: RenderContext
    ): IntArray {
        val out = IntArray(ctx.outW * ctx.outH)
        when (adj) {
            is PsdAdjustmentSpec.SolidColorFill -> {
                val packed = (0xFF shl 24) or (adj.colorSrgb and 0x00FFFFFF)
                out.fill(packed)
            }
            is PsdAdjustmentSpec.GradientFill -> {
                val g = adj.gradient
                val hasLayerBox = parsed.node.boundsRight > parsed.node.boundsLeft &&
                    parsed.node.boundsBottom > parsed.node.boundsTop
                val boxLeft = if (g.alignWithLayer && hasLayerBox) parsed.node.boundsLeft.toFloat() else 0f
                val boxTop = if (g.alignWithLayer && hasLayerBox) parsed.node.boundsTop.toFloat() else 0f
                val boxW = if (g.alignWithLayer && hasLayerBox) {
                    (parsed.node.boundsRight - parsed.node.boundsLeft).toFloat()
                } else {
                    ctx.doc.header.width.toFloat()
                }
                val boxH = if (g.alignWithLayer && hasLayerBox) {
                    (parsed.node.boundsBottom - parsed.node.boundsTop).toFloat()
                } else {
                    ctx.doc.header.height.toFloat()
                }
                val invScale = 1f / ctx.scale
                for (y in 0 until ctx.outH) {
                    val py = ctx.roiTop + (y + 0.5f) * invScale
                    val row = y * ctx.outW
                    for (x in 0 until ctx.outW) {
                        val px = ctx.roiLeft + (x + 0.5f) * invScale
                        val t = g.computeParameterAt(px, py, boxLeft, boxTop, boxW, boxH)
                        out[row + x] = g.evaluate(t)
                    }
                }
            }
            else -> Unit
        }
        return out
    }

    private fun applyAdjustmentLayerToBackdrop(
        spec: PsdAdjustmentSpec,
        backdrop: IntArray,
        outW: Int,
        outH: Int,
        blendKey: String,
        opacity: Float,
        fillOpacity: Float,
        layerMask: ByteArray?,
        clipAlphaMask: ByteArray?
    ) {
        val effOp = (opacity * fillOpacity).coerceIn(0f, 1f)
        if (effOp <= 0.001f) return
        val special8 = isSpecial8Mode(blendKey)

        for (p in backdrop.indices) {
            val d = backdrop[p]
            val da = (d ushr 24) and 0xFF
            if (da == 0) continue

            var maskFactor = effOp
            if (layerMask != null) maskFactor *= (layerMask[p].toInt() and 0xFF) / 255f
            if (clipAlphaMask != null) maskFactor *= (clipAlphaMask[p].toInt() and 0xFF) / 255f
            if (maskFactor <= 0.001f) continue

            val dr = (d ushr 16) and 0xFF
            val dg = (d ushr 8) and 0xFF
            val db = d and 0xFF

            val adjRgb = PsdAdjustmentEngine.applyAdjustment(spec, dr, dg, db)
            val sr = (adjRgb ushr 16) and 0xFF
            val sg = (adjRgb ushr 8) and 0xFF
            val sb = adjRgb and 0xFF

            val finalRgb = if (blendKey == "norm") {
                val or = (dr + (sr - dr) * maskFactor).roundToInt().coerceIn(0, 255)
                val og = (dg + (sg - dg) * maskFactor).roundToInt().coerceIn(0, 255)
                val ob = (db + (sb - db) * maskFactor).roundToInt().coerceIn(0, 255)
                (or shl 16) or (og shl 8) or ob
            } else {
                val (br, bg, bb) = evaluateBlendRgb(
                    cbR = dr / 255f, cbG = dg / 255f, cbB = db / 255f,
                    csR = sr / 255f, csG = sg / 255f, csB = sb / 255f,
                    blendKey = blendKey,
                    fill = if (special8) fillOpacity else 1f,
                    x = p % outW, y = p / outW, alpha = maskFactor
                )
                val blendW = if (special8) (maskFactor / fillOpacity.coerceAtLeast(1e-4f)).coerceIn(0f, 1f) else maskFactor
                val or = ((dr / 255f + (br - dr / 255f) * blendW) * 255f).roundToInt().coerceIn(0, 255)
                val og = ((dg / 255f + (bg - dg / 255f) * blendW) * 255f).roundToInt().coerceIn(0, 255)
                val ob = ((db / 255f + (bb - db / 255f) * blendW) * 255f).roundToInt().coerceIn(0, 255)
                (or shl 16) or (og shl 8) or ob
            }

            backdrop[p] = (da shl 24) or finalRgb
        }
    }

    private fun renderOuterEffectsBehind(
        shapeBuf: IntArray,
        w: Int,
        h: Int,
        scale: Float,
        fx: PsdLayerEffects,
        backdrop: IntArray
    ) {
        val count = w * h
        val alphaBase = FloatArray(count) { ((shapeBuf[it] ushr 24) and 0xFF) / 255f }

        // Outer Glow (OrGl)
        fx.outerGlow?.let { glow ->
            val blurRadius = max(1, (glow.sizePx * scale * 0.5f).roundToInt())
            val glowAlpha = applyChokeAndBlur(alphaBase, w, h, glow.chokeOrSpreadPct, blurRadius)
            val color = glow.colorSrgb
            val effectBuf = IntArray(count)
            for (p in 0 until count) {
                var a = glowAlpha[p]
                if (glow.layerKnocksOut) a = max(0f, a - alphaBase[p])
                val aInt = (a * 255f).roundToInt().coerceIn(0, 255)
                if (aInt > 0) effectBuf[p] = (aInt shl 24) or (color and 0x00FFFFFF)
            }
            blendBufferOntoBackdrop(effectBuf, 0, 0, w, h, backdrop, w, h, glow.blendKey, glow.opacity, 1f, null)
        }

        // Drop Shadow (DrSh)
        fx.dropShadow?.let { sh ->
            val rad = sh.angleDeg * PI / 180.0
            val dx = (-cos(rad) * sh.distancePx * scale).roundToInt()
            val dy = (sin(rad) * sh.distancePx * scale).roundToInt()
            val shifted = FloatArray(count)
            for (y in 0 until h) {
                val sy = y - dy
                if (sy !in 0 until h) continue
                val dstRow = y * w
                val srcRow = sy * w
                for (x in 0 until w) {
                    val sx = x - dx
                    if (sx in 0 until w) shifted[dstRow + x] = alphaBase[srcRow + sx]
                }
            }
            val blurRadius = max(0, (sh.sizePx * scale * 0.5f).roundToInt())
            val blurred = applyChokeAndBlur(shifted, w, h, sh.chokeOrSpreadPct, blurRadius)
            val effectBuf = IntArray(count)
            for (p in 0 until count) {
                var a = blurred[p]
                if (sh.layerKnocksOut) a = max(0f, a * (1f - alphaBase[p]))
                val aInt = (a * 255f).roundToInt().coerceIn(0, 255)
                if (aInt > 0) effectBuf[p] = (aInt shl 24) or (sh.colorSrgb and 0x00FFFFFF)
            }
            blendBufferOntoBackdrop(effectBuf, 0, 0, w, h, backdrop, w, h, sh.blendKey, sh.opacity, 1f, null)
        }
    }

    private fun applyInteriorEffects(
        dstBuf: IntArray,
        origShapeBuf: IntArray,
        fillOpacity: Float,
        ctx: RenderContext,
        fx: PsdLayerEffects
    ) {
        val w = ctx.outW
        val h = ctx.outH
        val count = w * h

        // First adjust source layer pixel alpha by fillOpacity while preserving shape alpha for overlays
        for (p in 0 until count) {
            val orig = origShapeBuf[p]
            val shapeA = (orig ushr 24) and 0xFF
            if (shapeA == 0) {
                dstBuf[p] = 0
                continue
            }
            val bodyA = (shapeA * fillOpacity).roundToInt().coerceIn(0, 255)
            dstBuf[p] = (bodyA shl 24) or (orig and 0x00FFFFFF)
        }

        // Gradient Overlay (GrFl)
        fx.gradientFill?.let { gFill ->
            val gradBuf = IntArray(count)
            val invScale = 1f / ctx.scale
            val g = gFill.gradient
            val docW = ctx.doc.header.width.toFloat().coerceAtLeast(1f)
            val docH = ctx.doc.header.height.toFloat().coerceAtLeast(1f)
            for (p in 0 until count) {
                val shapeA = (origShapeBuf[p] ushr 24) and 0xFF
                if (shapeA == 0) continue
                val x = p % w
                val y = p / w
                val px = ctx.roiLeft + (x + 0.5f) * invScale
                val py = ctx.roiTop + (y + 0.5f) * invScale
                val t = g.computeParameterAt(px, py, 0f, 0f, docW, docH)
                val gArgb = g.evaluate(t)
                val ga = (((gArgb ushr 24) and 0xFF) * shapeA + 127) / 255
                gradBuf[p] = (ga shl 24) or (gArgb and 0x00FFFFFF)
            }
            blendBufferOntoBackdrop(gradBuf, 0, 0, w, h, dstBuf, w, h, gFill.blendKey, gFill.opacity, 1f, null)
        }

        // Color Overlay (SoFi)
        fx.solidFill?.let { soFi ->
            val overlayBuf = IntArray(count)
            val clr = soFi.colorSrgb and 0x00FFFFFF
            for (p in 0 until count) {
                val shapeA = (origShapeBuf[p] ushr 24) and 0xFF
                if (shapeA > 0) overlayBuf[p] = (shapeA shl 24) or clr
            }
            blendBufferOntoBackdrop(overlayBuf, 0, 0, w, h, dstBuf, w, h, soFi.blendKey, soFi.opacity, 1f, null)
        }

        // Inner Shadow (IrSh) & Inner Glow (IrGl)
        val hasInner = fx.innerShadow != null || fx.innerGlow != null
        if (hasInner) {
            val invAlpha = FloatArray(count) { 1f - (((origShapeBuf[it] ushr 24) and 0xFF) / 255f) }
            fx.innerGlow?.let { ig ->
                val radius = max(1, (ig.sizePx * ctx.scale * 0.5f).roundToInt())
                val blurred = applyChokeAndBlur(invAlpha, w, h, ig.chokeOrSpreadPct, radius)
                val glowBuf = IntArray(count)
                for (p in 0 until count) {
                    val shapeA = ((origShapeBuf[p] ushr 24) and 0xFF) / 255f
                    if (shapeA <= 0f) continue
                    val raw = if (ig.innerGlowFromCenter) 1f - blurred[p] else blurred[p]
                    val aInt = (raw * shapeA * 255f).roundToInt().coerceIn(0, 255)
                    if (aInt > 0) glowBuf[p] = (aInt shl 24) or (ig.colorSrgb and 0x00FFFFFF)
                }
                blendBufferOntoBackdrop(glowBuf, 0, 0, w, h, dstBuf, w, h, ig.blendKey, ig.opacity, 1f, null)
            }
            fx.innerShadow?.let { ishw ->
                val rad = ishw.angleDeg * PI / 180.0
                val dx = (-cos(rad) * ishw.distancePx * ctx.scale).roundToInt()
                val dy = (sin(rad) * ishw.distancePx * ctx.scale).roundToInt()
                val shifted = FloatArray(count)
                for (y in 0 until h) {
                    val sy = y - dy
                    val dstRow = y * w
                    for (x in 0 until w) {
                        val sx = x - dx
                        shifted[dstRow + x] = if (sy in 0 until h && sx in 0 until w) invAlpha[sy * w + sx] else 1f
                    }
                }
                val radius = max(1, (ishw.sizePx * ctx.scale * 0.5f).roundToInt())
                val blurred = applyChokeAndBlur(shifted, w, h, ishw.chokeOrSpreadPct, radius)
                val shBuf = IntArray(count)
                for (p in 0 until count) {
                    val shapeA = ((origShapeBuf[p] ushr 24) and 0xFF) / 255f
                    if (shapeA <= 0f) continue
                    val aInt = (blurred[p] * shapeA * 255f).roundToInt().coerceIn(0, 255)
                    if (aInt > 0) shBuf[p] = (aInt shl 24) or (ishw.colorSrgb and 0x00FFFFFF)
                }
                blendBufferOntoBackdrop(shBuf, 0, 0, w, h, dstBuf, w, h, ishw.blendKey, ishw.opacity, 1f, null)
            }
        }

        // Re-clip to original silhouette shape
        for (p in 0 until count) {
            val maxA = (origShapeBuf[p] ushr 24) and 0xFF
            val curA = (dstBuf[p] ushr 24) and 0xFF
            if (curA > maxA) {
                dstBuf[p] = (maxA shl 24) or (dstBuf[p] and 0x00FFFFFF)
            }
        }
    }

    private fun renderStrokeEffect(
        shapeBuf: IntArray,
        w: Int,
        h: Int,
        scale: Float,
        stroke: StrokeEffect,
        backdrop: IntArray,
        layerOpacity: Float,
        clipAlphaMask: ByteArray?
    ) {
        val radiusPx = (stroke.sizePx * scale).roundToInt().coerceAtLeast(1)
        val count = w * h
        val alphaBase = FloatArray(count) { ((shapeBuf[it] ushr 24) and 0xFF) / 255f }

        val outerR = when (stroke.position) {
            "InsF" -> 0
            "CtrF" -> max(1, radiusPx / 2)
            else -> radiusPx
        }
        val innerR = when (stroke.position) {
            "OutF" -> 0
            "CtrF" -> max(1, (radiusPx + 1) / 2)
            else -> radiusPx
        }

        val dilated = if (outerR > 0) morphDilateAlpha(alphaBase, w, h, outerR) else alphaBase
        val eroded = if (innerR > 0) morphErodeAlpha(alphaBase, w, h, innerR) else alphaBase

        val strokeBuf = IntArray(count)
        for (p in 0 until count) {
            val edgeA = (dilated[p] - eroded[p]).coerceIn(0f, 1f)
            val aInt = (edgeA * 255f).roundToInt().coerceIn(0, 255)
            if (aInt == 0) continue
            val rgb = stroke.gradient?.let { grad ->
                val x = p % w
                val y = p / w
                val t = grad.computeParameterAt(x.toFloat(), y.toFloat(), 0f, 0f, w.toFloat(), h.toFloat())
                grad.evaluate(t) and 0x00FFFFFF
            } ?: (stroke.colorSrgb and 0x00FFFFFF)
            strokeBuf[p] = (aInt shl 24) or rgb
        }
        blendBufferOntoBackdrop(strokeBuf, 0, 0, w, h, backdrop, w, h, stroke.blendKey, stroke.opacity * layerOpacity, 1f, clipAlphaMask)
    }

    private fun morphDilateAlpha(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val tmp = FloatArray(src.size)
        val out = FloatArray(src.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var m = 0f
                val x0 = max(0, x - r)
                val x1 = min(w - 1, x + r)
                for (xx in x0..x1) {
                    val v = src[row + xx]
                    if (v > m) m = v
                }
                tmp[row + x] = m
            }
        }
        for (y in 0 until h) {
            val row = y * w
            val y0 = max(0, y - r)
            val y1 = min(h - 1, y + r)
            for (x in 0 until w) {
                var m = 0f
                for (yy in y0..y1) {
                    val v = tmp[yy * w + x]
                    if (v > m) m = v
                }
                out[row + x] = m
            }
        }
        return out
    }

    private fun morphErodeAlpha(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val tmp = FloatArray(src.size)
        val out = FloatArray(src.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var m = 1f
                val x0 = max(0, x - r)
                val x1 = min(w - 1, x + r)
                for (xx in x0..x1) {
                    val v = src[row + xx]
                    if (v < m) m = v
                }
                tmp[row + x] = m
            }
        }
        for (y in 0 until h) {
            val row = y * w
            val y0 = max(0, y - r)
            val y1 = min(h - 1, y + r)
            for (x in 0 until w) {
                var m = 1f
                for (yy in y0..y1) {
                    val v = tmp[yy * w + x]
                    if (v < m) m = v
                }
                out[row + x] = m
            }
        }
        return out
    }

    private fun applyChokeAndBlur(src: FloatArray, w: Int, h: Int, chokePct: Float, radius: Int): FloatArray {
        val spread = (chokePct / 100f).coerceIn(0f, 1f)
        val dilated = if (spread > 0.01f && radius > 0) {
            val expandR = max(1, (radius * spread).roundToInt())
            morphDilateAlpha(src, w, h, expandR)
        } else src
        val blurred = if (radius > 0) gaussianBoxBlurFloat(dilated, w, h, radius) else dilated.copyOf()
        if (spread > 0.01f) {
            val gain = 1f / (1f - spread * 0.85f).coerceAtLeast(0.1f)
            for (i in blurred.indices) {
                blurred[i] = (blurred[i] * gain).coerceIn(0f, 1f)
            }
        }
        return blurred
    }

    /** Fast 3-pass separable box blur for Gaussian approximation on alpha fields. */
    internal fun gaussianBoxBlurFloat(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        if (radius <= 0 || w <= 1 || h <= 1) return src.copyOf()
        var cur = src.copyOf()
        var tmp = FloatArray(src.size)
        val r = max(1, (radius / 1.5f).roundToInt()).coerceAtMost(max(w, h))
        val win = 2 * r + 1
        val invWin = 1f / win

        repeat(2) {
            // Horizontal pass
            for (y in 0 until h) {
                val row = y * w
                var sum = 0f
                for (dx in -r..r) {
                    sum += cur[row + dx.coerceIn(0, w - 1)]
                }
                for (x in 0 until w) {
                    tmp[row + x] = sum * invWin
                    val addIdx = (x + r + 1).coerceIn(0, w - 1)
                    val remIdx = (x - r).coerceIn(0, w - 1)
                    sum += cur[row + addIdx] - cur[row + remIdx]
                }
            }
            // Vertical pass
            for (x in 0 until w) {
                var sum = 0f
                for (dy in -r..r) {
                    sum += tmp[dy.coerceIn(0, h - 1) * w + x]
                }
                for (y in 0 until h) {
                    cur[y * w + x] = (sum * invWin).coerceIn(0f, 1f)
                    val addY = (y + r + 1).coerceIn(0, h - 1)
                    val remY = (y - r).coerceIn(0, h - 1)
                    sum += tmp[addY * w + x] - tmp[remY * w + x]
                }
            }
        }
        return cur
    }

    private fun applyMaskInPlace(
        pixels: IntArray,
        bufLeft: Int,
        bufTop: Int,
        bufW: Int,
        bufH: Int,
        maskFull: ByteArray,
        fullW: Int
    ) {
        val fullH = maskFull.size / fullW
        for (y in 0 until bufH) {
            val gy = bufTop + y
            if (gy !in 0 until fullH) continue
            val rowSrc = y * bufW
            val rowMask = gy * fullW
            for (x in 0 until bufW) {
                val gx = bufLeft + x
                if (gx !in 0 until fullW) continue
                val argb = pixels[rowSrc + x]
                val a = (argb ushr 24) and 0xFF
                if (a == 0) continue
                val ma = maskFull[rowMask + gx].toInt() and 0xFF
                val combined = (a * ma + 127) / 255
                pixels[rowSrc + x] = (combined shl 24) or (argb and 0x00FFFFFF)
            }
        }
    }

    private fun copyRegionIntoFull(src: ScaledRasterBuffer, full: IntArray, fullW: Int, fullH: Int) {
        for (y in 0 until src.height) {
            val dy = src.top + y
            if (dy !in 0 until fullH) continue
            val dstRow = dy * fullW
            val srcRow = y * src.width
            for (x in 0 until src.width) {
                val dx = src.left + x
                if (dx in 0 until fullW) {
                    full[dstRow + dx] = src.pixels[srcRow + x]
                }
            }
        }
    }

    /**
     * Composites [src] rectangle `(srcLeft, srcTop, srcW, srcH)` onto [backdrop] (`outW x outH`)
     * using exact Adobe Photoshop Porter-Duff + Special-8 Fill Opacity blending math.
     */
    internal fun blendBufferOntoBackdrop(
        src: IntArray,
        srcLeft: Int,
        srcTop: Int,
        srcW: Int,
        srcH: Int,
        backdrop: IntArray,
        outW: Int,
        outH: Int,
        blendKey: String,
        opacity: Float,
        fillOpacity: Float,
        clipAlphaMask: ByteArray?
    ) {
        val op = opacity.coerceIn(0f, 1f)
        val fill = fillOpacity.coerceIn(0f, 1f)
        if (op <= 0.001f || fill <= 0.001f) return

        val special8 = isSpecial8Mode(blendKey)
        val startY = max(0, srcTop)
        val endY = min(outH, srcTop + srcH)
        val startX = max(0, srcLeft)
        val endX = min(outW, srcLeft + srcW)
        if (startY >= endY || startX >= endX) return

        for (y in startY until endY) {
            val sy = y - srcTop
            val srcRow = sy * srcW - srcLeft
            val dstRow = y * outW
            for (x in startX until endX) {
                val s = src[srcRow + x]
                val saByte = (s ushr 24) and 0xFF
                if (saByte == 0) continue

                var sa = (saByte / 255f) * op
                if (clipAlphaMask != null) {
                    sa *= (clipAlphaMask[dstRow + x].toInt() and 0xFF) / 255f
                }
                if (sa <= 1e-4f) continue

                val sr = ((s ushr 16) and 0xFF) / 255f
                val sg = ((s ushr 8) and 0xFF) / 255f
                val sb = (s and 0xFF) / 255f

                val d = backdrop[dstRow + x]
                val daByte = (d ushr 24) and 0xFF

                if (blendKey == "diss") {
                    val threshold = sa * fill
                    if (spatialHash(x, y) < threshold) {
                        val rr = (sr * 255f).roundToInt().coerceIn(0, 255)
                        val rg = (sg * 255f).roundToInt().coerceIn(0, 255)
                        val rb = (sb * 255f).roundToInt().coerceIn(0, 255)
                        backdrop[dstRow + x] = (0xFF shl 24) or (rr shl 16) or (rg shl 8) or rb
                    }
                    continue
                }

                if (daByte == 0) {
                    val outA = (sa * fill * 255f).roundToInt().coerceIn(0, 255)
                    backdrop[dstRow + x] = (outA shl 24) or (s and 0x00FFFFFF)
                    continue
                }

                val da = daByte / 255f
                val br = ((d ushr 16) and 0xFF) / 255f
                val bg = ((d ushr 8) and 0xFF) / 255f
                val bb = (d and 0xFF) / 255f

                val aBlendOnBackdrop = if (special8) sa else sa * fill
                val aOnEmpty = sa * fill
                val ao = da + aOnEmpty * (1f - da)
                if (ao <= 1e-5f) {
                    backdrop[dstRow + x] = 0
                    continue
                }

                if (blendKey == "norm") {
                    val invA = 1f - aBlendOnBackdrop
                    val keepD = invA * da
                    val putS = aBlendOnBackdrop
                    val outR = ((keepD * br + putS * sr) / ao * 255f).roundToInt().coerceIn(0, 255)
                    val outG = ((keepD * bg + putS * sg) / ao * 255f).roundToInt().coerceIn(0, 255)
                    val outB = ((keepD * bb + putS * sb) / ao * 255f).roundToInt().coerceIn(0, 255)
                    val outA = (ao * 255f).roundToInt().coerceIn(0, 255)
                    backdrop[dstRow + x] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
                    continue
                }

                val (mr, mg, mb) = evaluateBlendRgb(
                    cbR = br, cbG = bg, cbB = bb,
                    csR = sr, csG = sg, csB = sb,
                    blendKey = blendKey,
                    fill = fill,
                    x = x,
                    y = y,
                    alpha = sa
                )

                val invAs = 1f - aBlendOnBackdrop
                val invAb = 1f - da
                val bothA = aBlendOnBackdrop * da
                val pr = invAs * da * br + invAb * aOnEmpty * sr + bothA * mr
                val pg = invAs * da * bg + invAb * aOnEmpty * sg + bothA * mg
                val pb = invAs * da * bb + invAb * aOnEmpty * sb + bothA * mb

                val outR = (pr / ao * 255f).roundToInt().coerceIn(0, 255)
                val outG = (pg / ao * 255f).roundToInt().coerceIn(0, 255)
                val outB = (pb / ao * 255f).roundToInt().coerceIn(0, 255)
                val outA = (ao * 255f).roundToInt().coerceIn(0, 255)
                backdrop[dstRow + x] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    internal fun isSpecial8Mode(blendKey: String): Boolean = when (blendKey) {
        "idiv", "lbrn", "div ", "lddg", "vLit", "lLit", "hMix", "diff" -> true
        else -> false
    }

    /**
     * Exact per-pixel Adobe Photoshop blend mode evaluation `B(Cb, Cs)` in `[0, 1]`.
     */
    internal fun evaluateBlendRgb(
        cbR: Float,
        cbG: Float,
        cbB: Float,
        csR: Float,
        csG: Float,
        csB: Float,
        blendKey: String,
        fill: Float,
        x: Int = 0,
        y: Int = 0,
        alpha: Float = 1f
    ): Triple<Float, Float, Float> = when (blendKey) {
        "norm" -> Triple(csR, csG, csB)
        "diss" -> if (spatialHash(x, y) < alpha * fill) Triple(csR, csG, csB) else Triple(cbR, cbG, cbB)
        "dkCl" -> if (lum(csR, csG, csB) < lum(cbR, cbG, cbB)) Triple(csR, csG, csB) else Triple(cbR, cbG, cbB)
        "lgCl" -> if (lum(csR, csG, csB) > lum(cbR, cbG, cbB)) Triple(csR, csG, csB) else Triple(cbR, cbG, cbB)
        "hue " -> {
            val s = sat(cbR, cbG, cbB)
            val l = lum(cbR, cbG, cbB)
            val (sr, sg, sb) = setSat(csR, csG, csB, s)
            setLumClip(sr, sg, sb, l)
        }
        "sat " -> {
            val s = sat(csR, csG, csB)
            val l = lum(cbR, cbG, cbB)
            val (sr, sg, sb) = setSat(cbR, cbG, cbB, s)
            setLumClip(sr, sg, sb, l)
        }
        "colr" -> setLumClip(csR, csG, csB, lum(cbR, cbG, cbB))
        "lum " -> setLumClip(cbR, cbG, cbB, lum(csR, csG, csB))
        else -> Triple(
            blendChannel(cbR, csR, blendKey, fill),
            blendChannel(cbG, csG, blendKey, fill),
            blendChannel(cbB, csB, blendKey, fill)
        )
    }

    private fun blendChannel(cb: Float, cs: Float, blendKey: String, fill: Float): Float = when (blendKey) {
        "dark" -> min(cb, cs)
        "mul " -> cb * cs
        "idiv" -> {
            // Color Burn (Special 8: neutral 1.0)
            val s = 1f - fill + fill * cs
            when {
                cb >= 1f -> 1f
                s <= 1e-6f -> 0f
                else -> (1f - min(1f, (1f - cb) / s)).coerceIn(0f, 1f)
            }
        }
        "lbrn" -> {
            // Linear Burn (Special 8: neutral 1.0)
            val s = 1f - fill + fill * cs
            (cb + s - 1f).coerceIn(0f, 1f)
        }
        "lite" -> max(cb, cs)
        "scrn" -> cb + cs - cb * cs
        "div " -> {
            // Color Dodge (Special 8: neutral 0.0)
            val s = fill * cs
            when {
                cb <= 0f -> 0f
                s >= 0.99999f -> 1f
                else -> min(1f, cb / (1f - s)).coerceIn(0f, 1f)
            }
        }
        "lddg" -> {
            // Linear Dodge / Add (Special 8: neutral 0.0)
            (cb + fill * cs).coerceIn(0f, 1f)
        }
        "over" -> if (cb <= 0.5f) 2f * cb * cs else 1f - 2f * (1f - cb) * (1f - cs)
        "sLit" -> {
            // Exact W3C / Adobe PDF / Photoshop Soft Light piecewise cubic + sqrt
            if (cs <= 0.5f) {
                (cb - (1f - 2f * cs) * cb * (1f - cb)).coerceIn(0f, 1f)
            } else {
                val d = if (cb <= 0.25f) ((16f * cb - 12f) * cb + 4f) * cb else sqrt(cb)
                (cb + (2f * cs - 1f) * (d - cb)).coerceIn(0f, 1f)
            }
        }
        "hLit" -> if (cs <= 0.5f) 2f * cb * cs else 1f - 2f * (1f - cb) * (1f - cs)
        "vLit" -> {
            // Vivid Light (Special 8: neutral 0.5)
            val s = 0.5f * (1f - fill) + fill * cs
            if (s <= 0.5f) {
                val sBurn = 2f * s
                when {
                    sBurn <= 1e-6f -> if (cb >= 1f) 1f else 0f
                    else -> (1f - min(1f, (1f - cb) / sBurn)).coerceIn(0f, 1f)
                }
            } else {
                val sDodge = 2f * (s - 0.5f)
                when {
                    cb <= 0f -> 0f
                    sDodge >= 0.99999f -> 1f
                    else -> min(1f, cb / (1f - sDodge)).coerceIn(0f, 1f)
                }
            }
        }
        "lLit" -> {
            // Linear Light (Special 8: neutral 0.5)
            val s = 0.5f * (1f - fill) + fill * cs
            (cb + 2f * s - 1f).coerceIn(0f, 1f)
        }
        "pLit" -> if (cs <= 0.5f) min(cb, 2f * cs) else max(cb, 2f * cs - 1f)
        "hMix" -> {
            // Hard Mix (Special 8)
            if (fill >= 0.9999f) {
                if (cb + cs >= 1f) 1f else 0f
            } else {
                ((cb - (1f - cs) * fill) / (1f - fill)).coerceIn(0f, 1f)
            }
        }
        "diff" -> {
            // Difference (Special 8: neutral 0.0)
            abs(cb - fill * cs)
        }
        "smud" -> cb + cs - 2f * cb * cs
        "fsub" -> max(0f, cb - cs)
        "fdiv" -> if (cs <= 1e-6f) 1f else min(1f, cb / cs)
        else -> cs
    }

    private fun lum(r: Float, g: Float, b: Float): Float = 0.3f * r + 0.59f * g + 0.11f * b

    private fun sat(r: Float, g: Float, b: Float): Float = max(r, max(g, b)) - min(r, min(g, b))

    private fun setSat(r: Float, g: Float, b: Float, s: Float): Triple<Float, Float, Float> {
        val c = floatArrayOf(r, g, b)
        var iMin = 0
        var iMid = 1
        var iMax = 2
        if (c[iMin] > c[iMid]) { val t = iMin; iMin = iMid; iMid = t }
        if (c[iMid] > c[iMax]) { val t = iMid; iMid = iMax; iMax = t }
        if (c[iMin] > c[iMid]) { val t = iMin; iMin = iMid; iMid = t }

        if (c[iMax] > c[iMin]) {
            c[iMid] = ((c[iMid] - c[iMin]) * s) / (c[iMax] - c[iMin])
            c[iMax] = s
        } else {
            c[iMid] = 0f
            c[iMax] = 0f
        }
        c[iMin] = 0f
        return Triple(c[0], c[1], c[2])
    }

    private fun setLumClip(r: Float, g: Float, b: Float, targetL: Float): Triple<Float, Float, Float> =
        PsdAdjustmentEngine.setLumClip(r, g, b, targetL)

    private fun spatialHash(x: Int, y: Int): Float {
        var h = (x * 374761393) xor (y * 668265263)
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return ((h and 0xFFFF) / 65535f)
    }

    private fun lerpPremulPixel(a: Int, b: Int, t: Float): Int {
        val aA = ((a ushr 24) and 0xFF) / 255f
        val bA = ((b ushr 24) and 0xFF) / 255f
        val outA = aA + (bA - aA) * t
        if (outA <= 1e-5f) return 0
        val aR = ((a ushr 16) and 0xFF) / 255f * aA
        val aG = ((a ushr 8) and 0xFF) / 255f * aA
        val aB = (a and 0xFF) / 255f * aA
        val bR = ((b ushr 16) and 0xFF) / 255f * bA
        val bG = ((b ushr 8) and 0xFF) / 255f * bA
        val bB = (b and 0xFF) / 255f * bA
        val oR = ((aR + (bR - aR) * t) / outA * 255f).roundToInt().coerceIn(0, 255)
        val oG = ((aG + (bG - aG) * t) / outA * 255f).roundToInt().coerceIn(0, 255)
        val oB = ((aB + (bB - aB) * t) / outA * 255f).roundToInt().coerceIn(0, 255)
        val oAlpha = (outA * 255f).roundToInt().coerceIn(0, 255)
        return (oAlpha shl 24) or (oR shl 16) or (oG shl 8) or oB
    }

    private fun normalizeBlendKey(
        parsed: ParsedPsdLayer,
        effective: com.bjd.iriscraft.core.model.PsdLayerNode
    ): String {
        val k = effective.blendKey
        return if (k == "pass") "norm" else k.padEnd(4, ' ').take(4)
    }

    private fun normalizeGroupBlendKey(
        header: ParsedPsdLayer,
        effective: com.bjd.iriscraft.core.model.PsdLayerNode
    ): String {
        val explicit = header.extras.sectionDividerBlendKey
        val candidate = if (effective.blendKey != header.node.blendKey) {
            effective.blendKey
        } else {
            explicit ?: effective.blendKey
        }
        return candidate.padEnd(4, ' ').take(4)
    }
}
