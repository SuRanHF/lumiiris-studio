package com.bjd.iriscraft.core.psd

/**
 * Identifies PSD background / paper base layers so users can cleanly toggle
 * transparent cutout import vs. original canvas background across all 4 import modes.
 */
object PsdLayerClassifier {

    private val backgroundKeywords = listOf(
        "background", "背景", "白底", "底色", "底图", "背景板", "纸底", "画布底", "canvas", "matte"
    )

    fun findBackgroundLayerIds(doc: ParsedPsdDocument): Set<String> {
        val rasterLayers = doc.layersTopToBottom.filter { !it.node.isGroup && it.channelSlices.isNotEmpty() }
        // Never treat the sole raster layer in a PSD as removable background metadata
        if (rasterLayers.size <= 1) return emptySet()

        val docW = doc.header.width.coerceAtLeast(1)
        val docH = doc.header.height.coerceAtLeast(1)
        val result = HashSet<String>()

        for (layer in rasterLayers) {
            val lower = layer.node.name.trim().lowercase()
            if (lower == "bg" || backgroundKeywords.any { it in lower }) {
                result.add(layer.node.id)
            }
        }

        // Also detect the bottom-most full-canvas backdrop layer (e.g. unnamed "图层 0" / "Layer 0" / "Layer 1")
        val bottomMost = rasterLayers.lastOrNull()
        if (bottomMost != null) {
            val lw = (bottomMost.node.boundsRight - bottomMost.node.boundsLeft).coerceAtLeast(0)
            val lh = (bottomMost.node.boundsBottom - bottomMost.node.boundsTop).coerceAtLeast(0)
            if (lw >= docW * 0.94f && lh >= docH * 0.94f) {
                result.add(bottomMost.node.id)
            }
        }
        return result
    }
}
