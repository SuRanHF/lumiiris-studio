package com.bjd.iriscraft.core.image

import android.graphics.Bitmap
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure pixel-level & Bitmap decontamination along punched doll-head eye-socket boundaries so
 * DST_OUT compositing over white sclera leaves clean eyelid transitions without dark rim bleed.
 */
internal object DollHeadRimDecontaminator {

    fun buildDecontaminatedHeadBitmap(headBmp: Bitmap?, maskBmp: Bitmap?): Bitmap? {
        if (headBmp == null || headBmp.isRecycled || maskBmp == null || maskBmp.isRecycled) return null
        val mw = maskBmp.width.coerceAtLeast(1)
        val mh = maskBmp.height.coerceAtLeast(1)
        val maskPixels = IntArray(mw * mh)
        maskBmp.getPixels(maskPixels, 0, mw, 0, 0, mw, mh)
        val maskAlpha = IntArray(mw * mh) { (maskPixels[it] ushr 24) and 0xFF }
        val maskBounds = DollHeadSocketAnalyzer.findNonZeroAlphaBounds(maskAlpha, mw, mh) ?: return null

        val hw = headBmp.width.coerceAtLeast(1)
        val hh = headBmp.height.coerceAtLeast(1)
        val sx = hw / mw.toFloat()
        val sy = hh / mh.toFloat()
        val pad = 14
        val bx0 = ((maskBounds.left * sx).toInt() - pad).coerceIn(0, hw - 1)
        val by0 = ((maskBounds.top * sy).toInt() - pad).coerceIn(0, hh - 1)
        val bx1 = (ceil((maskBounds.right * sx).toDouble()).toInt() + pad).coerceIn(bx0 + 1, hw)
        val by1 = (ceil((maskBounds.bottom * sy).toDouble()).toInt() + pad).coerceIn(by0 + 1, hh)
        val rw = bx1 - bx0
        val rh = by1 - by0

        val outBmp = headBmp.copy(Bitmap.Config.ARGB_8888, true) ?: return null
        val roiPixels = IntArray(rw * rh)
        outBmp.getPixels(roiPixels, 0, rw, bx0, by0, rw, rh)
        decontaminateSocketRimRoiInPlace(
            roiPixels = roiPixels,
            rw = rw,
            rh = rh,
            roiLeft = bx0,
            roiTop = by0,
            fullW = hw,
            fullH = hh,
            maskAlpha = maskAlpha,
            maskW = mw,
            maskH = mh
        )
        outBmp.setPixels(roiPixels, 0, rw, bx0, by0, rw, rh)
        return outBmp
    }

    fun decontaminateSocketRimPixels(
        headPixels: IntArray,
        w: Int,
        h: Int,
        maskAlpha: IntArray,
        maskW: Int = w,
        maskH: Int = h
    ): IntArray {
        val total = w * h
        if (w <= 0 || h <= 0 || maskW <= 0 || maskH <= 0 || headPixels.size < total || maskAlpha.size < maskW * maskH) {
            return headPixels.copyOf()
        }
        val maskBounds = DollHeadSocketAnalyzer.findNonZeroAlphaBounds(maskAlpha, maskW, maskH)
            ?: return headPixels.copyOf()
        val sx = w / maskW.toFloat()
        val sy = h / maskH.toFloat()
        val pad = 14
        val bx0 = ((maskBounds.left * sx).toInt() - pad).coerceIn(0, w - 1)
        val by0 = ((maskBounds.top * sy).toInt() - pad).coerceIn(0, h - 1)
        val bx1 = (ceil((maskBounds.right * sx).toDouble()).toInt() + pad).coerceIn(bx0 + 1, w)
        val by1 = (ceil((maskBounds.bottom * sy).toDouble()).toInt() + pad).coerceIn(by0 + 1, h)
        val rw = bx1 - bx0
        val rh = by1 - by0

        val roiPixels = IntArray(rw * rh)
        for (ly in 0 until rh) {
            System.arraycopy(headPixels, (by0 + ly) * w + bx0, roiPixels, ly * rw, rw)
        }
        decontaminateSocketRimRoiInPlace(
            roiPixels = roiPixels,
            rw = rw,
            rh = rh,
            roiLeft = bx0,
            roiTop = by0,
            fullW = w,
            fullH = h,
            maskAlpha = maskAlpha,
            maskW = maskW,
            maskH = maskH
        )
        val out = headPixels.copyOf()
        for (ly in 0 until rh) {
            System.arraycopy(roiPixels, ly * rw, out, (by0 + ly) * w + bx0, rw)
        }
        return out
    }

    private fun decontaminateSocketRimRoiInPlace(
        roiPixels: IntArray,
        rw: Int,
        rh: Int,
        roiLeft: Int,
        roiTop: Int,
        fullW: Int,
        fullH: Int,
        maskAlpha: IntArray,
        maskW: Int,
        maskH: Int
    ) {
        val n = rw * rh
        if (n <= 0) return

        val roiMask = IntArray(n)
        val roiMaskFloat = FloatArray(n)
        val sameDims = maskW == fullW && maskH == fullH
        for (ly in 0 until rh) {
            val gy = roiTop + ly
            val rowOff = ly * rw
            for (lx in 0 until rw) {
                val gx = roiLeft + lx
                val m = if (sameDims) {
                    maskAlpha[gy * maskW + gx].coerceIn(0, 255)
                } else {
                    val mx = ((gx + 0.5f) * maskW / fullW.toFloat() - 0.5f).coerceIn(0f, (maskW - 1).toFloat())
                    val my = ((gy + 0.5f) * maskH / fullH.toFloat() - 0.5f).coerceIn(0f, (maskH - 1).toFloat())
                    val x0 = mx.toInt()
                    val y0 = my.toInt()
                    val x1 = (x0 + 1).coerceAtMost(maskW - 1)
                    val y1 = (y0 + 1).coerceAtMost(maskH - 1)
                    val tx = mx - x0
                    val ty = my - y0
                    val m00 = maskAlpha[y0 * maskW + x0].coerceIn(0, 255).toFloat()
                    val m10 = maskAlpha[y0 * maskW + x1].coerceIn(0, 255).toFloat()
                    val m01 = maskAlpha[y1 * maskW + x0].coerceIn(0, 255).toFloat()
                    val m11 = maskAlpha[y1 * maskW + x1].coerceIn(0, 255).toFloat()
                    val top = m00 + (m10 - m00) * tx
                    val bot = m01 + (m11 - m01) * tx
                    (top + (bot - top) * ty).roundToInt().coerceIn(0, 255)
                }
                roiMask[rowOff + lx] = m
                roiMaskFloat[rowOff + lx] = m.toFloat()
            }
        }

        val wideMask = DollHeadSocketAnalyzer.boxMeanFloat(roiMaskFloat, rw, rh, 3)
        val srcRoi = roiPixels.copyOf()

        fun sampleRoiMask(fx: Float, fy: Float): Float {
            val cx = fx.coerceIn(0f, (rw - 1).toFloat())
            val cy = fy.coerceIn(0f, (rh - 1).toFloat())
            val x0 = cx.toInt()
            val y0 = cy.toInt()
            val x1 = (x0 + 1).coerceAtMost(rw - 1)
            val y1 = (y0 + 1).coerceAtMost(rh - 1)
            val tx = cx - x0
            val ty = cy - y0
            val a00 = roiMaskFloat[y0 * rw + x0]
            val a10 = roiMaskFloat[y0 * rw + x1]
            val a01 = roiMaskFloat[y1 * rw + x0]
            val a11 = roiMaskFloat[y1 * rw + x1]
            val top = a00 + (a10 - a00) * tx
            val bot = a01 + (a11 - a01) * tx
            return top + (bot - top) * ty
        }

        for (ly in 0 until rh) {
            val rowOff = ly * rw
            for (lx in 0 until rw) {
                val idx = rowOff + lx
                val m = roiMask[idx]
                val isPartial = m in 1..254
                val isInnerBleedGuard = (m == 255) && (wideMask[idx] < 252f)
                val isOuterShoulder = (m == 0) && has8NeighborMaskAtLeast(roiMask, rw, rh, lx, ly, 16)
                if (!isPartial && !isInnerBleedGuard && !isOuterShoulder) continue

                val gx = wideMask[rowOff + (lx + 1).coerceAtMost(rw - 1)] - wideMask[rowOff + (lx - 1).coerceAtLeast(0)]
                val gy = wideMask[(ly + 1).coerceAtMost(rh - 1) * rw + lx] - wideMask[(ly - 1).coerceAtLeast(0) * rw + lx]
                val len = hypot(-gx, -gy)
                if (len < 0.5f) continue
                val nx = -gx / len
                val ny = -gy / len

                var sEdge = -1f
                var s = 0f
                while (s <= 9f) {
                    if (sampleRoiMask(lx + nx * s, ly + ny * s) <= 2f) {
                        sEdge = s
                        break
                    }
                    s += 0.5f
                }
                if (sEdge < 0f) continue

                val offsets = if (ny < -0.25f) floatArrayOf(0.5f, 1.0f, 1.5f) else floatArrayOf(1.5f, 2.5f, 3.5f)
                var fSumR = 0f
                var fSumG = 0f
                var fSumB = 0f
                var fCnt = 0
                fun addCleanSample(fx: Float, fy: Float) {
                    val sx = fx.roundToInt()
                    val sy = fy.roundToInt()
                    if (sx !in 0 until rw || sy !in 0 until rh) return
                    val sIdx = sy * rw + sx
                    if (roiMask[sIdx] > 2) return
                    val sc = srcRoi[sIdx]
                    fSumR += (sc ushr 16) and 0xFF
                    fSumG += (sc ushr 8) and 0xFF
                    fSumB += sc and 0xFF
                    fCnt++
                }
                for (off in offsets) {
                    addCleanSample(lx + nx * (sEdge + off), ly + ny * (sEdge + off))
                }
                val midDist = sEdge + offsets[1]
                addCleanSample(lx + nx * midDist - ny * 0.8f, ly + ny * midDist + nx * 0.8f)
                addCleanSample(lx + nx * midDist + ny * 0.8f, ly + ny * midDist - nx * 0.8f)
                if (fCnt == 0) continue

                val fR = fSumR / fCnt
                val fG = fSumG / fCnt
                val fB = fSumB / fCnt
                val orig = srcRoi[idx]
                val origA = (orig ushr 24) and 0xFF

                if (isInnerBleedGuard) {
                    val outR = fR.roundToInt().coerceIn(0, 255)
                    val outG = fG.roundToInt().coerceIn(0, 255)
                    val outB = fB.roundToInt().coerceIn(0, 255)
                    roiPixels[idx] = (origA shl 24) or (outR shl 16) or (outG shl 8) or outB
                    continue
                }

                // Sample interior old-socket color B_old along inward normal
                var sInEdge = -1f
                var si = 0.5f
                while (si <= 8f) {
                    if (sampleRoiMask(lx - nx * si, ly - ny * si) >= 248f) {
                        sInEdge = si
                        break
                    }
                    si += 0.5f
                }
                var bSumR = 0f
                var bSumG = 0f
                var bSumB = 0f
                var bCnt = 0
                if (sInEdge >= 0f) {
                    for (off in floatArrayOf(1.5f, 2.5f, 3.5f)) {
                        val sx = (lx - nx * (sInEdge + off)).roundToInt()
                        val sy = (ly - ny * (sInEdge + off)).roundToInt()
                        if (sx in 0 until rw && sy in 0 until rh) {
                            val sIdx = sy * rw + sx
                            if (roiMask[sIdx] >= 240) {
                                val sc = srcRoi[sIdx]
                                bSumR += (sc ushr 16) and 0xFF
                                bSumG += (sc ushr 8) and 0xFF
                                bSumB += sc and 0xFF
                                bCnt++
                            }
                        }
                    }
                    if (bCnt == 0) {
                        val sx = (lx - nx * sInEdge).roundToInt().coerceIn(0, rw - 1)
                        val sy = (ly - ny * sInEdge).roundToInt().coerceIn(0, rh - 1)
                        val sc = srcRoi[sy * rw + sx]
                        bSumR = ((sc ushr 16) and 0xFF).toFloat()
                        bSumG = ((sc ushr 8) and 0xFF).toFloat()
                        bSumB = (sc and 0xFF).toFloat()
                        bCnt = 1
                    }
                }
                val bR = if (bCnt > 0) bSumR / bCnt else fR
                val bG = if (bCnt > 0) bSumG / bCnt else fG
                val bB = if (bCnt > 0) bSumB / bCnt else fB

                val iR = ((orig ushr 16) and 0xFF).toFloat()
                val iG = ((orig ushr 8) and 0xFF).toFloat()
                val iB = (orig and 0xFF).toFloat()
                val dR = bR - fR
                val dG = bG - fG
                val dB = bB - fB
                val dNormSq = dR * dR + dG * dG + dB * dB

                val wBlend: Float = if (isPartial) {
                    if (dNormSq < 64f) {
                        (m / 255f) * 0.8f
                    } else {
                        val vR = iR - fR
                        val vG = iG - fG
                        val vB = iB - fB
                        val t = (vR * dR + vG * dG + vB * dB) / dNormSq
                        val vNormSq = vR * vR + vG * vG + vB * vB
                        val perpDist = sqrt((vNormSq - t * t * dNormSq).coerceAtLeast(0f))
                        if (t > 0.04f && perpDist <= 32f) {
                            if (t <= 1.35f || ny >= -0.25f) {
                                if (m >= 24 || t >= 0.15f) 1f else (m / 24f).coerceIn(0f, 1f)
                            } else {
                                (m / 255f * 0.45f).coerceIn(0f, 0.45f)
                            }
                        } else if (m >= 180) {
                            ((m - 180) / 75f) * 0.6f
                        } else {
                            0f
                        }
                    }
                } else {
                    // Outer shoulder: strictly lower eyelid pixels with visible old-socket contamination
                    if (ny > 0.10f && dNormSq >= 225f) {
                        val vR = iR - fR
                        val vG = iG - fG
                        val vB = iB - fB
                        val t = (vR * dR + vG * dG + vB * dB) / dNormSq
                        val vNormSq = vR * vR + vG * vG + vB * vB
                        val perpDist = sqrt((vNormSq - t * t * dNormSq).coerceAtLeast(0f))
                        if (t in 0.09f..0.95f && perpDist <= 22f) {
                            ((t - 0.06f) / 0.25f).coerceIn(0f, 0.85f)
                        } else {
                            0f
                        }
                    } else {
                        0f
                    }
                }

                if (wBlend > 0.005f) {
                    val outR = (iR + (fR - iR) * wBlend).roundToInt().coerceIn(0, 255)
                    val outG = (iG + (fG - iG) * wBlend).roundToInt().coerceIn(0, 255)
                    val outB = (iB + (fB - iB) * wBlend).roundToInt().coerceIn(0, 255)
                    roiPixels[idx] = (origA shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
        }
    }

    private fun has8NeighborMaskAtLeast(
        roiMask: IntArray,
        rw: Int,
        rh: Int,
        lx: Int,
        ly: Int,
        threshold: Int
    ): Boolean {
        val y0 = (ly - 1).coerceAtLeast(0)
        val y1 = (ly + 1).coerceAtMost(rh - 1)
        val x0 = (lx - 1).coerceAtLeast(0)
        val x1 = (lx + 1).coerceAtMost(rw - 1)
        for (yy in y0..y1) {
            val rowOff = yy * rw
            for (xx in x0..x1) {
                if (xx == lx && yy == ly) continue
                if (roiMask[rowOff + xx] >= threshold) return true
            }
        }
        return false
    }
}
