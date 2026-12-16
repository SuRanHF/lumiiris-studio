package com.bjd.iriscraft.core.psd

import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class DetectedColorVariantLayer(
    val layerId: String,
    val name: String,
    val swatchArgb: Int,
    val averageHueDeg: Float,
    val chromaScore: Float
)

data class PsdColorVariantsAnalysis(
    val variants: List<DetectedColorVariantLayer>,
    val parentGroupName: String? = null
)

/**
 * Pure-Kotlin analyzer that detects stacked/overlapping colorway layers inside a PSD
 * (e.g. a master BJD eye template where shared pupil/highlights/sclera wrap multiple
 * mutually-exclusive color tint layers stacked at the same canvas position).
 */
class PsdColorVariantAnalyzer(
    private val parser: PsdBinaryParser = PsdBinaryParser()
) {

    private data class LayerProbe(
        val layer: ParsedPsdLayer,
        val swatchArgb: Int,
        val meanR: Float,
        val meanG: Float,
        val meanB: Float,
        val hueDeg: Float,
        val meanSat: Float,
        val chromaticFraction: Float,
        val coverageFraction: Float,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width: Int get() = (right - left).coerceAtLeast(1)
        val height: Int get() = (bottom - top).coerceAtLeast(1)
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    fun analyze(psdFile: File, doc: ParsedPsdDocument): PsdColorVariantsAnalysis {
        val rasterLayers = doc.layersTopToBottom.filter { !it.node.isGroup && it.channelSlices.isNotEmpty() }
        if (rasterLayers.size < 2) return PsdColorVariantsAnalysis(emptyList())

        val docArea = (doc.header.width.toLong() * doc.header.height.toLong()).coerceAtLeast(1L)
        val probes = ArrayList<LayerProbe>(rasterLayers.size)
        for (layer in rasterLayers) {
            val lw = layer.node.boundsRight - layer.node.boundsLeft
            val lh = layer.node.boundsBottom - layer.node.boundsTop
            if (lw < 4 || lh < 4) continue
            val raster = runCatching { parser.decodeLayerRaster(psdFile, doc, layer, maxOutputDimension = 64) }.getOrNull() ?: continue
            probeLayer(layer, raster, docArea)?.let { probes.add(it) }
        }
        if (probes.size < 2) return PsdColorVariantsAnalysis(emptyList())

        val groupNameById = doc.layersTopToBottom
            .filter { it.node.isGroup }
            .associate { it.node.id to it.node.name }

        // Evaluate candidate clusters per parentGroupId (and root null group)
        val byParent = probes.groupBy { it.layer.node.parentGroupId }
        var bestCluster: List<LayerProbe> = emptyList()
        var bestParentName: String? = null

        for ((parentId, siblings) in byParent) {
            if (siblings.size < 2) continue
            val groupName = parentId?.let { groupNameById[it] }
            val inExplicitColorFolder = groupName?.let { looksLikeColorFolder(it) } == true

            // Filter structural layers (highlights, pupils, watermarks, solid backgrounds)
            val nonStructural = siblings.filter { probe ->
                val name = probe.layer.node.name
                if (looksLikeStructuralName(name)) return@filter false
                // Full-canvas flat solid background
                if (probe.coverageFraction > 0.90f && probe.chromaticFraction < 0.08f) return@filter false
                // If not inside an explicit color folder, require meaningful chromatic iris pigment
                if (!inExplicitColorFolder && probe.chromaticFraction < 0.10f) return@filter false
                true
            }
            if (nonStructural.size < 2) continue

            // Find largest overlapping cluster (same eyeball coordinates stacked vertically in layer tree)
            val overlappingCluster = findLargestOverlappingCluster(nonStructural)
            if (overlappingCluster.size < 2) continue

            // Verify there are meaningfully distinct colors (not just shading layers of the same color)
            if (!hasDistinctColors(overlappingCluster)) continue

            // Prevent tiled multi-eye sheets (e.g. 15 visible non-overlapping color tiles plus
            // 2 hidden backup/draft layers that happen to overlap at one tile) from being misclassified
            // as stacked single-position color variants (1:1 PC PsdAnalyzers.cs parity).
            if (!inExplicitColorFolder) {
                val overlapIds = overlappingCluster.mapTo(HashSet()) { it.layer.node.id }
                val visibleInCluster = overlappingCluster.count { it.layer.node.visible }
                val visibleOutsideCluster = nonStructural.count {
                    it.layer.node.id !in overlapIds && it.layer.node.visible
                }
                if (visibleInCluster == 0 && visibleOutsideCluster >= 2) continue
                if (visibleOutsideCluster >= 4 && visibleOutsideCluster > overlappingCluster.size) continue
            }

            if (overlappingCluster.size > bestCluster.size) {
                bestCluster = overlappingCluster
                bestParentName = groupName
            }
        }

        if (bestCluster.size < 2) return PsdColorVariantsAnalysis(emptyList())

        val result = bestCluster.map { probe ->
            DetectedColorVariantLayer(
                layerId = probe.layer.node.id,
                name = probe.layer.node.name,
                swatchArgb = probe.swatchArgb,
                averageHueDeg = probe.hueDeg,
                chromaScore = probe.meanSat
            )
        }
        return PsdColorVariantsAnalysis(
            variants = result,
            parentGroupName = bestParentName
        )
    }

    private fun probeLayer(layer: ParsedPsdLayer, raster: DecodedRaster, docArea: Long): LayerProbe? {
        val pixels = raster.argbPixels
        var opaqueCount = 0
        var chromaticCount = 0
        var sumSatWeight = 0f
        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        var rawR = 0f
        var rawG = 0f
        var rawB = 0f
        var sumHueCos = 0.0
        var sumHueSin = 0.0
        var totalSat = 0f

        for (argb in pixels) {
            val a = (argb ushr 24) and 0xFF
            if (a < 32) continue
            opaqueCount++
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            rawR += r; rawG += g; rawB += b

            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val delta = (maxC - minC).toFloat()
            val sat = if (maxC > 0) delta / maxC.toFloat() else 0f
            val valNorm = maxC / 255f

            if (sat > 0.14f && valNorm > 0.12f) {
                chromaticCount++
                val w = 0.25f + sat * 2.5f
                sumR += r * w; sumG += g * w; sumB += b * w
                sumSatWeight += w

                val hue = computeHueDeg(r, g, b, maxC, delta)
                val rad = Math.toRadians(hue.toDouble())
                sumHueCos += kotlin.math.cos(rad) * w
                sumHueSin += kotlin.math.sin(rad) * w
            }
            totalSat += sat
        }

        if (opaqueCount < 4) return null
        val avgR = if (sumSatWeight > 0f) (sumR / sumSatWeight) else (rawR / opaqueCount)
        val avgG = if (sumSatWeight > 0f) (sumG / sumSatWeight) else (rawG / opaqueCount)
        val avgB = if (sumSatWeight > 0f) (sumB / sumSatWeight) else (rawB / opaqueCount)
        val meanSat = totalSat / opaqueCount.toFloat()
        val chromFrac = chromaticCount.toFloat() / opaqueCount.toFloat()
        val lw = (layer.node.boundsRight - layer.node.boundsLeft).toLong().coerceAtLeast(1L)
        val lh = (layer.node.boundsBottom - layer.node.boundsTop).toLong().coerceAtLeast(1L)
        val cov = (lw * lh).toFloat() / docArea.toFloat()

        val dominantHue = if (sumSatWeight > 0f) {
            var deg = Math.toDegrees(kotlin.math.atan2(sumHueSin, sumHueCos)).toFloat()
            if (deg < 0f) deg += 360f
            deg
        } else 0f

        val swArgb = (0xFF shl 24) or
            (avgR.roundToInt().coerceIn(0, 255) shl 16) or
            (avgG.roundToInt().coerceIn(0, 255) shl 8) or
            avgB.roundToInt().coerceIn(0, 255)

        return LayerProbe(
            layer = layer,
            swatchArgb = swArgb,
            meanR = avgR,
            meanG = avgG,
            meanB = avgB,
            hueDeg = dominantHue,
            meanSat = meanSat,
            chromaticFraction = chromFrac,
            coverageFraction = cov,
            left = layer.node.boundsLeft,
            top = layer.node.boundsTop,
            right = layer.node.boundsRight,
            bottom = layer.node.boundsBottom
        )
    }

    private fun findLargestOverlappingCluster(items: List<LayerProbe>): List<LayerProbe> {
        var best = emptyList<LayerProbe>()
        for (anchor in items) {
            val anchorArea = anchor.width.toFloat() * anchor.height.toFloat()
            val cluster = items.filter { other ->
                val ix0 = max(anchor.left, other.left)
                val iy0 = max(anchor.top, other.top)
                val ix1 = min(anchor.right, other.right)
                val iy1 = min(anchor.bottom, other.bottom)
                val inter = max(0, ix1 - ix0).toFloat() * max(0, iy1 - iy0).toFloat()
                val union = anchorArea + other.width.toFloat() * other.height.toFloat() - inter
                val iou = if (union > 0f) inter / union else 0f
                val centerDist = kotlin.math.hypot(anchor.centerX - other.centerX, anchor.centerY - other.centerY)
                iou >= 0.25f || centerDist <= max(anchor.width, anchor.height) * 0.45f
            }
            if (cluster.size > best.size) best = cluster
        }
        return best
    }

    private fun hasDistinctColors(cluster: List<LayerProbe>): Boolean {
        for (i in cluster.indices) {
            for (j in i + 1 until cluster.size) {
                val a = cluster[i]
                val b = cluster[j]
                val rgbDist = abs(a.meanR - b.meanR) + abs(a.meanG - b.meanG) + abs(a.meanB - b.meanB)
                var hueDiff = abs(a.hueDeg - b.hueDeg)
                if (hueDiff > 180f) hueDiff = 360f - hueDiff
                if (rgbDist >= 48f || (hueDiff >= 18f && min(a.meanSat, b.meanSat) >= 0.14f)) {
                    return true
                }
            }
        }
        return false
    }

    private fun computeHueDeg(r: Int, g: Int, b: Int, maxC: Int, delta: Float): Float {
        if (delta <= 0.001f) return 0f
        val hue = when (maxC) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        return if (hue < 0f) hue + 360f else hue
    }

    private fun looksLikeColorFolder(name: String): Boolean {
        val n = name.lowercase()
        return listOf("色", "color", "iris", "虹膜", "瞳", "调色", "palette", "swatch").any { it in n }
    }

    private fun looksLikeStructuralName(name: String): Boolean {
        val n = name.lowercase()
        return listOf(
            "watermark", "水印", "sample", "试看",
            "高光", "highlight", "light",
            "瞳孔", "pupil",
            "眼白", "sclera",
            "白底", "底色", "background", "背景", "shadow", "阴影", "线稿", "outline", "cut", "裁切"
        ).any { it in n }
    }
}
