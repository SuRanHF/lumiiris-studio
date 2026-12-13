package com.bjd.iriscraft.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.bjd.iriscraft.core.model.EyeAsset
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class OuterIrisFingerprint(
    val cellR: FloatArray,
    val cellG: FloatArray,
    val cellB: FloatArray,
    val cellValid: BooleanArray,
    val meanR: Float,
    val meanG: Float,
    val meanB: Float,
    val hueDeg: Float,
    val saturation: Float,
    val swatchArgb: Int
) {
    val swatchHex: String
        get() = "#%02X%02X%02X".format(
            Locale.US,
            (swatchArgb ushr 16) and 0xFF,
            (swatchArgb ushr 8) and 0xFF,
            swatchArgb and 0xFF
        )
}

data class OuterIrisMatchResult(
    val outerSimilarity: Float,
    val innerSimilarity: Float,
    val meanRgbDistance: Float,
    val hueDiffDeg: Float,
    val minSaturation: Float
)

data class DetectedColorFamilyGroup(
    val familyId: String,
    val familyName: String,
    val swatchHex: String,
    val memberAssetIds: List<String>
)

/**
 * 1:1 port of PC LumiIris v1.3.6 EyeColorFamilyMatcher.
 * Matches same-color eye variants (e.g. heart-pupil vs plain-pupil of the same colorway)
 * by comparing the outer iris ring (0.45..0.85 normalized radius) while ignoring center pupil motifs.
 */
object EyeColorFamilyMatcher {

    private const val GRID_N = 12

    fun extractFromArgb(
        pixels: IntArray,
        w: Int,
        h: Int,
        boundsLeft: Int = 0,
        boundsTop: Int = 0,
        boundsRight: Int = w,
        boundsBottom: Int = h
    ): OuterIrisFingerprint {
        val cellR = FloatArray(GRID_N * GRID_N)
        val cellG = FloatArray(GRID_N * GRID_N)
        val cellB = FloatArray(GRID_N * GRID_N)
        val cellValid = BooleanArray(GRID_N * GRID_N)
        if (w <= 0 || h <= 0 || pixels.size < w * h) {
            return OuterIrisFingerprint(cellR, cellG, cellB, cellValid, 128f, 128f, 128f, 0f, 0f, 0xFF808080.toInt())
        }

        val l = boundsLeft.coerceIn(0, w - 1)
        val t = boundsTop.coerceIn(0, h - 1)
        val r = boundsRight.coerceIn(l + 1, w)
        val b = boundsBottom.coerceIn(t + 1, h)
        val bw = max(1, r - l)
        val bh = max(1, b - t)

        var transparentSamples = 0
        var totalBorderSamples = 0
        var borderR = 0.0; var borderG = 0.0; var borderB = 0.0

        fun sampleBorder(argb: Int) {
            totalBorderSamples++
            if (((argb ushr 24) and 0xFF) < 64) {
                transparentSamples++
            } else {
                borderR += (argb ushr 16) and 0xFF
                borderG += (argb ushr 8) and 0xFF
                borderB += argb and 0xFF
            }
        }

        val stepBX = max(1, bw / 12)
        val stepBY = max(1, bh / 12)
        var sx = l
        while (sx < r) {
            sampleBorder(pixels[t * w + sx])
            sampleBorder(pixels[min(h - 1, b - 1) * w + sx])
            sx += stepBX
        }
        var sy = t
        while (sy < b) {
            sampleBorder(pixels[sy * w + l])
            sampleBorder(pixels[sy * w + min(w - 1, r - 1)])
            sy += stepBY
        }

        val useAlpha = totalBorderSamples > 0 && transparentSamples >= totalBorderSamples * 0.25
        val opaqueBorderCount = max(1, totalBorderSamples - transparentSamples)
        val bgR = (borderR / opaqueBorderCount).roundToInt()
        val bgG = (borderG / opaqueBorderCount).roundToInt()
        val bgB = (borderB / opaqueBorderCount).roundToInt()

        var outerSumR = 0.0; var outerSumG = 0.0; var outerSumB = 0.0
        var outerCellCount = 0
        var satSumR = 0.0; var satSumG = 0.0; var satSumB = 0.0; var satWeight = 0.0

        for (cy in 0 until GRID_N) {
            val y0 = t + (cy * bh) / GRID_N
            val y1 = max(y0 + 1, t + ((cy + 1) * bh) / GRID_N)
            val ny = ((cy + 0.5f) / GRID_N - 0.5f) * 2f
            val stepY = max(1, (y1 - y0) / 4)

            for (cx in 0 until GRID_N) {
                val x0 = l + (cx * bw) / GRID_N
                val x1 = max(x0 + 1, l + ((cx + 1) * bw) / GRID_N)
                val nx = ((cx + 0.5f) / GRID_N - 0.5f) * 2f
                val stepX = max(1, (x1 - x0) / 4)

                var sr = 0.0; var sg = 0.0; var sb = 0.0; var cnt = 0
                var py = y0
                while (py < y1) {
                    val rowOff = py.coerceIn(0, h - 1) * w
                    var px = x0
                    while (px < x1) {
                        val argb = pixels[rowOff + px.coerceIn(0, w - 1)]
                        val a = (argb ushr 24) and 0xFF
                        if (a > 128) {
                            val pr = (argb ushr 16) and 0xFF
                            val pg = (argb ushr 8) and 0xFF
                            val pb = argb and 0xFF
                            if (useAlpha || abs(pr - bgR) > 22 || abs(pg - bgG) > 22 || abs(pb - bgB) > 22) {
                                sr += pr; sg += pg; sb += pb; cnt++
                            }
                        }
                        px += stepX
                    }
                    py += stepY
                }

                val idx = cy * GRID_N + cx
                if (cnt <= 0) continue

                val mr = (sr / cnt).toFloat()
                val mg = (sg / cnt).toFloat()
                val mb = (sb / cnt).toFloat()
                cellValid[idx] = true
                cellR[idx] = mr
                cellG[idx] = mg
                cellB[idx] = mb

                val rn = sqrt(nx * nx + ny * ny)
                if (rn in 0.45f..0.85f) {
                    outerSumR += mr; outerSumG += mg; outerSumB += mb
                    outerCellCount++
                    val cMax = max(mr, max(mg, mb))
                    val cMin = min(mr, min(mg, mb))
                    val chroma = cMax - cMin
                    val wSwatch = 0.25 + (chroma / 255.0) * 2.5 + if (cMax > 45f) 0.5 else 0.0
                    satSumR += mr * wSwatch
                    satSumG += mg * wSwatch
                    satSumB += mb * wSwatch
                    satWeight += wSwatch
                }
            }
        }

        val meanR = if (outerCellCount > 0) (outerSumR / outerCellCount).toFloat() else 128f
        val meanG = if (outerCellCount > 0) (outerSumG / outerCellCount).toFloat() else 128f
        val meanB = if (outerCellCount > 0) (outerSumB / outerCellCount).toFloat() else 128f

        val swR = (if (satWeight > 0) (satSumR / satWeight).roundToInt() else meanR.roundToInt()).coerceIn(0, 255)
        val swG = (if (satWeight > 0) (satSumG / satWeight).roundToInt() else meanG.roundToInt()).coerceIn(0, 255)
        val swB = (if (satWeight > 0) (satSumB / satWeight).roundToInt() else meanB.roundToInt()).coerceIn(0, 255)
        val swatchArgb = (0xFF shl 24) or (swR shl 16) or (swG shl 8) or swB

        val ir = meanR.roundToInt().coerceIn(0, 255)
        val ig = meanG.roundToInt().coerceIn(0, 255)
        val ib = meanB.roundToInt().coerceIn(0, 255)
        val maxC = max(ir, max(ig, ib))
        val minC = min(ir, min(ig, ib))
        val delta = (maxC - minC).toFloat()
        val sat = if (maxC > 0) delta / maxC else 0f
        val hue = computeHueDeg(ir, ig, ib, maxC, delta)

        return OuterIrisFingerprint(cellR, cellG, cellB, cellValid, meanR, meanG, meanB, hue, sat, swatchArgb)
    }

    fun extractFromBitmapFile(path: String?): OuterIrisFingerprint? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 1 || bounds.outHeight <= 1) return null
            var inSample = 1
            while (max(bounds.outWidth / (inSample * 2), bounds.outHeight / (inSample * 2)) >= 192) {
                inSample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = inSample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeFile(path, opts) ?: return null
            val work = if (max(raw.width, raw.height) > 192) {
                val scale = 192f / max(raw.width, raw.height)
                val nw = max(16, (raw.width * scale).roundToInt())
                val nh = max(16, (raw.height * scale).roundToInt())
                Bitmap.createScaledBitmap(raw, nw, nh, true).also {
                    if (it !== raw && !raw.isRecycled) raw.recycle()
                }
            } else raw
            try {
                val px = IntArray(work.width * work.height)
                work.getPixels(px, 0, work.width, 0, 0, work.width, work.height)
                val (l, t, r, b) = findTightVisibleBounds(px, work.width, work.height)
                extractFromArgb(px, work.width, work.height, l, t, r, b)
            } finally {
                if (!work.isRecycled) work.recycle()
            }
        }.getOrNull()
    }

    fun compare(a: OuterIrisFingerprint, b: OuterIrisFingerprint): OuterIrisMatchResult {
        var outerSumDiff = 0.0; var innerSumDiff = 0.0
        var outerCnt = 0; var innerCnt = 0
        var mr1 = 0.0; var mg1 = 0.0; var mb1 = 0.0
        var mr2 = 0.0; var mg2 = 0.0; var mb2 = 0.0

        for (cy in 0 until GRID_N) {
            val ny = ((cy + 0.5f) / GRID_N - 0.5f) * 2f
            for (cx in 0 until GRID_N) {
                val nx = ((cx + 0.5f) / GRID_N - 0.5f) * 2f
                val rn = sqrt(nx * nx + ny * ny)
                val idx = cy * GRID_N + cx
                if (!a.cellValid[idx] || !b.cellValid[idx]) continue

                val d = (abs(a.cellR[idx] - b.cellR[idx]) +
                    abs(a.cellG[idx] - b.cellG[idx]) +
                    abs(a.cellB[idx] - b.cellB[idx])) / (3f * 255f)

                if (rn in 0.45f..0.85f) {
                    outerSumDiff += d; outerCnt++
                    mr1 += a.cellR[idx]; mg1 += a.cellG[idx]; mb1 += a.cellB[idx]
                    mr2 += b.cellR[idx]; mg2 += b.cellG[idx]; mb2 += b.cellB[idx]
                } else if (rn < 0.38f) {
                    innerSumDiff += d; innerCnt++
                }
            }
        }

        val outerSim = if (outerCnt > 0) (1.0 - outerSumDiff / outerCnt).toFloat().coerceIn(0f, 1f) else 0f
        val innerSim = if (innerCnt > 0) (1.0 - innerSumDiff / innerCnt).toFloat().coerceIn(0f, 1f) else 1f
        val meanDist = if (outerCnt > 0) {
            sqrt(
                ((mr1 - mr2) / outerCnt).pow(2) +
                    ((mg1 - mg2) / outerCnt).pow(2) +
                    ((mb1 - mb2) / outerCnt).pow(2)
            ).toFloat()
        } else 999f

        var hueDiff = abs(a.hueDeg - b.hueDeg)
        if (hueDiff > 180f) hueDiff = 360f - hueDiff
        val minSat = min(a.saturation, b.saturation)
        return OuterIrisMatchResult(outerSim, innerSim, meanDist, hueDiff, minSat)
    }

    fun isSameColorVariant(
        a: OuterIrisFingerprint,
        b: OuterIrisFingerprint,
        requireDistinctInner: Boolean = false
    ): Boolean {
        val m = compare(a, b)
        if (m.outerSimilarity < 0.935f || m.meanRgbDistance > 7.5f) return false
        if (m.minSaturation >= 0.12f && m.hueDiffDeg > 12.0f) return false
        if (requireDistinctInner && m.innerSimilarity > 0.968f) return false
        return true
    }

    fun detectFamiliesAcrossAssets(assets: List<EyeAsset>): List<DetectedColorFamilyGroup> {
        val n = assets.size
        if (n < 2) return emptyList()
        val fps = Array(n) { i -> extractFromBitmapFile(assets[i].localBitmapPath) }
        return detectFamiliesFromFingerprints(assets, fps)
    }

    internal fun detectFamiliesFromFingerprints(
        assets: List<EyeAsset>,
        fps: Array<OuterIrisFingerprint?>
    ): List<DetectedColorFamilyGroup> {
        val n = assets.size
        if (n < 2) return emptyList()
        val parent = IntArray(n) { it }
        fun find(x0: Int): Int {
            var x = x0
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        fun union(a: Int, b: Int) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) {
                if (ra < rb) parent[rb] = ra else parent[ra] = rb
            }
        }

        data class Edge(val a: Int, val b: Int, val dist: Float)
        val edges = mutableListOf<Edge>()
        for (i in 0 until n) {
            val fi = fps[i] ?: continue
            val di = assets[i].nominalDiameterMm
            for (j in i + 1 until n) {
                val fj = fps[j] ?: continue
                val dj = assets[j].nominalDiameterMm
                val sizeTol = max(2.2f, max(di, dj) * 0.20f)
                if (abs(di - dj) > sizeTol) continue
                val m = compare(fi, fj)
                if (m.outerSimilarity >= 0.935f &&
                    m.meanRgbDistance <= 7.5f &&
                    (m.minSaturation < 0.12f || m.hueDiffDeg <= 12.0f)
                ) {
                    edges.add(Edge(i, j, m.meanRgbDistance))
                }
            }
        }

        edges.sortBy { it.dist }
        for (e in edges) {
            val ra = find(e.a); val rb = find(e.b)
            if (ra == rb) continue
            val membersA = (0 until n).filter { find(it) == ra }
            val membersB = (0 until n).filter { find(it) == rb }
            var allCompatible = true
            outer@ for (ma in membersA) {
                for (mb in membersB) {
                    val fa = fps[ma]; val fb = fps[mb]
                    if (fa == null || fb == null || !isSameColorVariant(fa, fb)) {
                        allCompatible = false
                        break@outer
                    }
                }
            }
            if (allCompatible) union(ra, rb)
        }

        val groupsByRoot = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until n) {
            groupsByRoot.getOrPut(find(i)) { mutableListOf() }.add(i)
        }

        val result = mutableListOf<DetectedColorFamilyGroup>()
        var seq = 1
        for (members in groupsByRoot.values.sortedBy { it[0] }) {
            if (members.size < 2) continue
            val repFp = fps[members[0]]
            val swatchHex = repFp?.swatchHex ?: "#2563EB"
            val famId = "cf_${UUID.randomUUID().toString().replace("-", "").take(9)}"
            result.add(
                DetectedColorFamilyGroup(
                    familyId = famId,
                    familyName = "色组 ${seq++}",
                    swatchHex = swatchHex,
                    memberAssetIds = members.map { assets[it].id }
                )
            )
        }
        return result
    }

    private fun computeHueDeg(r: Int, g: Int, b: Int, maxC: Int, delta: Float): Float {
        if (delta < 1e-4f) return 0f
        val h = when (maxC) {
            r -> ((g - b) / delta) % 6f
            g -> (b - r) / delta + 2f
            else -> (r - g) / delta + 4f
        } * 60f
        return if (h < 0f) h + 360f else h
    }

    private fun findTightVisibleBounds(px: IntArray, w: Int, h: Int): IntArray {
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) {
                if (((px[off + x] ushr 24) and 0xFF) > 24) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX >= minX && maxY >= minY) intArrayOf(minX, minY, maxX + 1, maxY + 1)
        else intArrayOf(0, 0, w, h)
    }
}
