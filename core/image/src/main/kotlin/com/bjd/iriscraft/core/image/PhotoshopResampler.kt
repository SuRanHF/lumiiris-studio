package com.bjd.iriscraft.core.image

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 1:1 port of PC LumiIris v1.3.6 PhotoshopResampler.
 * Separable 2-pass Photoshop-grade Bicubic / Bicubic Sharper resampler with
 * adaptive antialiasing support, alpha-weighted premultiplied filtering,
 * and local neighborhood min/max clamping (zero color overshoot, zero dark edge fringes).
 */
object PhotoshopResampler {

    private class AxisContributors(val indices: IntArray, val weights: FloatArray)

    private fun keysCubic(rawX: Float, a: Float): Float {
        val x = abs(rawX)
        return when {
            x < 1f -> ((a + 2f) * x - (a + 3f)) * x * x + 1f
            x < 2f -> (((a * x - 5f * a) * x + 8f * a) * x - 4f * a)
            else -> 0f
        }
    }

    private fun buildAxisContributors(srcLen: Int, dstLen: Int): Array<AxisContributors> {
        if (dstLen == srcLen) {
            return Array(dstLen) { i -> AxisContributors(intArrayOf(i), floatArrayOf(1f)) }
        }
        val scale = dstLen.toFloat() / srcLen.toFloat()
        val isDownscale = dstLen < srcLen
        val a = if (isDownscale) -0.75f else -0.5f // Bicubic Sharper on downscale, Bicubic on upscale
        val filterScale = if (isDownscale) max(scale, 1f / 16f) else 1f
        val support = 2f / filterScale

        val merged = LinkedHashMap<Int, Float>(16)
        return Array(dstLen) { dstIdx ->
            val center = (dstIdx + 0.5f) / scale - 0.5f
            val start = floor(center - support).toInt()
            val end = ceil(center + support).toInt()

            merged.clear()
            var weightSum = 0f
            for (rawSrc in start..end) {
                val w = keysCubic((rawSrc - center) * filterScale, a)
                if (abs(w) < 1e-7f) continue
                val clamped = rawSrc.coerceIn(0, srcLen - 1)
                merged[clamped] = (merged[clamped] ?: 0f) + w
                weightSum += w
            }

            if (merged.isEmpty() || abs(weightSum) < 1e-6f) {
                val nearest = center.roundToInt().coerceIn(0, srcLen - 1)
                AxisContributors(intArrayOf(nearest), floatArrayOf(1f))
            } else {
                val invSum = 1f / weightSum
                val sortedKeys = merged.keys.sorted()
                val idxList = ArrayList<Int>(sortedKeys.size)
                val wList = ArrayList<Float>(sortedKeys.size)
                for (k in sortedKeys) {
                    val norm = (merged[k] ?: 0f) * invSum
                    if (abs(norm) >= 1e-7f) {
                        idxList.add(k)
                        wList.add(norm)
                    }
                }
                if (idxList.isEmpty()) {
                    val nearest = center.roundToInt().coerceIn(0, srcLen - 1)
                    AxisContributors(intArrayOf(nearest), floatArrayOf(1f))
                } else {
                    AxisContributors(idxList.toIntArray(), wList.toFloatArray())
                }
            }
        }
    }

    fun resizeBitmap(source: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val dstW = targetW.coerceAtLeast(1)
        val dstH = targetH.coerceAtLeast(1)
        if (srcW == dstW && srcH == dstH) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
                ?: Bitmap.createBitmap(source)
        }
        val argbSrc = if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        }
        val srcPixels = IntArray(srcW * srcH)
        argbSrc.getPixels(srcPixels, 0, srcW, 0, 0, srcW, srcH)
        if (argbSrc !== source && !argbSrc.isRecycled) argbSrc.recycle()

        val dstPixels = resizeArgb(srcPixels, srcW, srcH, dstW, dstH)
        return Bitmap.createBitmap(dstPixels, dstW, dstH, Bitmap.Config.ARGB_8888)
    }

    fun resizeArgb(srcPixels: IntArray, rawSrcW: Int, rawSrcH: Int, rawDstW: Int, rawDstH: Int): IntArray {
        val srcW = rawSrcW.coerceAtLeast(1)
        val srcH = rawSrcH.coerceAtLeast(1)
        val dstW = rawDstW.coerceAtLeast(1)
        val dstH = rawDstH.coerceAtLeast(1)

        if (srcW == dstW && srcH == dstH) {
            return srcPixels.copyOf(srcW * srcH)
        }

        val xContrib = buildAxisContributors(srcW, dstW)
        val yContrib = buildAxisContributors(srcH, dstH)

        // Pass 1: Horizontal srcW -> dstW in float[4] (A, R, G, B)
        val tmp = FloatArray(dstW * srcH * 4)
        for (y in 0 until srcH) {
            val srcRowOff = y * srcW
            val tmpRowOff = y * dstW * 4
            for (x in 0 until dstW) {
                val c = xContrib[x]
                val idxs = c.indices
                val ws = c.weights

                var minA = 255f; var maxA = 0f
                var totalSumA = 0f
                var validSumA = 0f; var sumPR = 0f; var sumPG = 0f; var sumPB = 0f
                var posA = 0f; var posPR = 0f; var posPG = 0f; var posPB = 0f
                var minR = 255f; var maxR = 0f
                var minG = 255f; var maxG = 0f
                var minB = 255f; var maxB = 0f
                var hasValidRgb = false

                for (t in idxs.indices) {
                    val px = srcPixels[srcRowOff + idxs[t]]
                    val a = ((px ushr 24) and 0xFF).toFloat()
                    val w = ws[t]
                    if (a < minA) minA = a
                    if (a > maxA) maxA = a
                    totalSumA += w * a

                    if (a > 0.5f) {
                        hasValidRgb = true
                        val r = ((px ushr 16) and 0xFF).toFloat()
                        val g = ((px ushr 8) and 0xFF).toFloat()
                        val b = (px and 0xFF).toFloat()
                        if (r < minR) minR = r; if (r > maxR) maxR = r
                        if (g < minG) minG = g; if (g > maxG) maxG = g
                        if (b < minB) minB = b; if (b > maxB) maxB = b

                        val wa = w * a
                        validSumA += wa
                        sumPR += wa * r
                        sumPG += wa * g
                        sumPB += wa * b
                        if (w > 0f) {
                            posA += wa
                            posPR += wa * r
                            posPG += wa * g
                            posPB += wa * b
                        }
                    }
                }

                val outIdx = tmpRowOff + x * 4
                val outA = totalSumA.coerceIn(minA, maxA)
                if (outA <= 0.5f || !hasValidRgb) {
                    tmp[outIdx] = 0f
                    tmp[outIdx + 1] = 0f
                    tmp[outIdx + 2] = 0f
                    tmp[outIdx + 3] = 0f
                    continue
                }

                val rawR: Float
                val rawG: Float
                val rawB: Float
                if (validSumA > 1f) {
                    val inv = 1f / validSumA
                    rawR = sumPR * inv; rawG = sumPG * inv; rawB = sumPB * inv
                } else if (posA > 1e-4f) {
                    val inv = 1f / posA
                    rawR = posPR * inv; rawG = posPG * inv; rawB = posPB * inv
                } else {
                    rawR = minR; rawG = minG; rawB = minB
                }

                tmp[outIdx] = outA
                tmp[outIdx + 1] = rawR.coerceIn(minR, maxR)
                tmp[outIdx + 2] = rawG.coerceIn(minG, maxG)
                tmp[outIdx + 3] = rawB.coerceIn(minB, maxB)
            }
        }

        // Pass 2: Vertical srcH -> dstH
        val dstPixels = IntArray(dstW * dstH)
        for (y in 0 until dstH) {
            val c = yContrib[y]
            val idxs = c.indices
            val ws = c.weights
            val dstRowOff = y * dstW
            for (x in 0 until dstW) {
                var minA = 255f; var maxA = 0f
                var totalSumA = 0f
                var validSumA = 0f; var sumPR = 0f; var sumPG = 0f; var sumPB = 0f
                var posA = 0f; var posPR = 0f; var posPG = 0f; var posPB = 0f
                var minR = 255f; var maxR = 0f
                var minG = 255f; var maxG = 0f
                var minB = 255f; var maxB = 0f
                var hasValidRgb = false

                for (t in idxs.indices) {
                    val idx = (idxs[t] * dstW + x) * 4
                    val a = tmp[idx]
                    val w = ws[t]
                    if (a < minA) minA = a
                    if (a > maxA) maxA = a
                    totalSumA += w * a

                    if (a > 0.5f) {
                        hasValidRgb = true
                        val r = tmp[idx + 1]
                        val g = tmp[idx + 2]
                        val b = tmp[idx + 3]
                        if (r < minR) minR = r; if (r > maxR) maxR = r
                        if (g < minG) minG = g; if (g > maxG) maxG = g
                        if (b < minB) minB = b; if (b > maxB) maxB = b

                        val wa = w * a
                        validSumA += wa
                        sumPR += wa * r
                        sumPG += wa * g
                        sumPB += wa * b
                        if (w > 0f) {
                            posA += wa
                            posPR += wa * r
                            posPG += wa * g
                            posPB += wa * b
                        }
                    }
                }

                val outA = totalSumA.coerceIn(minA, maxA)
                if (outA <= 0.5f || !hasValidRgb) {
                    dstPixels[dstRowOff + x] = 0
                    continue
                }

                val rawR: Float
                val rawG: Float
                val rawB: Float
                if (validSumA > 1f) {
                    val inv = 1f / validSumA
                    rawR = sumPR * inv; rawG = sumPG * inv; rawB = sumPB * inv
                } else if (posA > 1e-4f) {
                    val inv = 1f / posA
                    rawR = posPR * inv; rawG = posPG * inv; rawB = posPB * inv
                } else {
                    rawR = minR; rawG = minG; rawB = minB
                }

                val ia = outA.roundToInt().coerceIn(0, 255)
                if (ia == 0) {
                    dstPixels[dstRowOff + x] = 0
                    continue
                }
                val ir = rawR.coerceIn(minR, maxR).roundToInt().coerceIn(0, 255)
                val ig = rawG.coerceIn(minG, maxG).roundToInt().coerceIn(0, 255)
                val ib = rawB.coerceIn(minB, maxB).roundToInt().coerceIn(0, 255)
                dstPixels[dstRowOff + x] = (ia shl 24) or (ir shl 16) or (ig shl 8) or ib
            }
        }
        return dstPixels
    }
}
