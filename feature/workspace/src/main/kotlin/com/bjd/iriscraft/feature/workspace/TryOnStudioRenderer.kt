package com.bjd.iriscraft.feature.workspace

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.bjd.iriscraft.core.image.DollHeadSocketAnalyzer
import com.bjd.iriscraft.core.model.CatchlightStyle
import com.bjd.iriscraft.core.model.EyeBaseStyle
import com.bjd.iriscraft.core.model.EyeSocketAnchorBox
import com.bjd.iriscraft.core.model.SavedDollHeadProfile
import com.bjd.iriscraft.core.model.SocketCutoutToolMode
import com.bjd.iriscraft.core.model.TryOnConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure Android Canvas 2.5D eye compositor powering both live interactive preview and
 * high-res PNG export:
 * - Preserves original non-circular eye artwork shapes & aspect ratios (no forced circular crop).
 * - Supports CatchlightStyle.NONE ("无高光") across both Base/Stem and Doll Head modes.
 * - Embeds eyeball + sclera behind the doll-head cutout mask with upper-eyelid cast shadow.
 */
object TryOnStudioRenderer {

    data class EyeballRenderSpec(
        val cx: Float,
        val cy: Float,
        val rx: Float,
        val ry: Float,
        val gazeX: Float,
        val gazeY: Float,
        val irisRotationDeg: Float,
        val isRightEye: Boolean,
        val bitmap: Bitmap?
    )

    fun resolveActiveSockets(
        config: TryOnConfig,
        activeProfile: SavedDollHeadProfile?
    ): Pair<EyeSocketAnchorBox, EyeSocketAnchorBox> = if (activeProfile != null) {
        activeProfile.leftSocket to activeProfile.rightSocket
    } else {
        config.builtinHeadPreset.leftBox to config.builtinHeadPreset.rightBox
    }

    fun computeDollHeadFaceRect(bounds: RectF, customHeadBitmap: Bitmap?): RectF {
        val aspect = if (customHeadBitmap != null && customHeadBitmap.height > 0) {
            customHeadBitmap.width.toFloat() / customHeadBitmap.height.toFloat()
        } else {
            4f / 3f
        }
        val bw = bounds.width().coerceAtLeast(1f)
        val bh = bounds.height().coerceAtLeast(1f)
        val boxAspect = bw / bh
        val outW: Float
        val outH: Float
        if (aspect > boxAspect) {
            outW = bw
            outH = bw / aspect
        } else {
            outH = bh
            outW = bh * aspect
        }
        val left = bounds.centerX() - outW * 0.5f
        val top = bounds.centerY() - outH * 0.5f
        return RectF(left, top, left + outW, top + outH)
    }

    fun buildSocketPath(box: EyeSocketAnchorBox, faceRect: RectF): Path {
        val cx = faceRect.left + box.centerX * faceRect.width()
        val cy = faceRect.top + box.centerY * faceRect.height()
        val hw = (box.halfWidth * faceRect.width()).coerceAtLeast(8f)
        val hh = (box.halfHeight * faceRect.height()).coerceAtLeast(5f)
        val upperPeakY = -hh * (1f + box.upperArch.coerceIn(0f, 0.5f))
        val lowerPeakY = hh * (1f + box.lowerArch.coerceIn(0f, 0.5f))

        val path = Path()
        path.moveTo(-hw, 0f)
        path.cubicTo(-hw * 0.55f, upperPeakY * 1.15f, hw * 0.55f, upperPeakY * 1.15f, hw, 0f)
        path.cubicTo(hw * 0.55f, lowerPeakY * 1.15f, -hw * 0.55f, lowerPeakY * 1.15f, -hw, 0f)
        path.close()

        val matrix = Matrix().apply {
            postRotate(box.tiltDeg)
            postTranslate(cx, cy)
        }
        path.transform(matrix)
        return path
    }

    fun drawSingle25DEyeball(
        canvas: Canvas,
        spec: EyeballRenderSpec,
        config: TryOnConfig
    ) {
        val rx = spec.rx.coerceAtLeast(4f)
        val ry = spec.ry.coerceAtLeast(4f)
        val minR = min(rx, ry)
        val lightRad = Math.toRadians(config.lightAngleDeg.toDouble())
        val lxDir = cos(lightRad).toFloat()
        val lyDir = sin(lightRad).toFloat()
        val elevOffset = (1f - config.lightElevation.coerceIn(0.15f, 0.95f)) * 0.55f
        val hasCatchlight = config.catchlightStyle != CatchlightStyle.NONE && config.catchlightIntensity > 0.01f

        if (config.showScleraBacking) {
            drawScleraBackingDome(
                canvas = canvas,
                cx = spec.cx,
                cy = spec.cy,
                rx = rx,
                ry = ry,
                lxDir = lxDir,
                lyDir = lyDir,
                elevOffset = elevOffset,
                drawRimHighlight = hasCatchlight,
                config = config
            )
        }

        // Compute gaze-shifted eye center
        val effectiveRatio = (config.previewIrisRatio * config.domeRefractionFactor).coerceIn(0.26f, 1.05f)
        val irisBaseRx = rx * effectiveRatio
        val irisBaseRy = ry * effectiveRatio
        val gx = spec.gazeX.coerceIn(-0.85f, 0.85f)
        val gy = spec.gazeY.coerceIn(-0.85f, 0.85f)
        val gazeLen = hypot(gx, gy)
        val clampedGx = if (gazeLen > 1f) gx / gazeLen else gx
        val clampedGy = if (gazeLen > 1f) gy / gazeLen else gy
        val travelScale = if (config.baseStyle == EyeBaseStyle.FLAT_CABOCHON) 0.45f else 0.72f
        val maxDx = (rx - irisBaseRx * 0.58f).coerceAtLeast(0f) * travelScale
        val maxDy = (ry - irisBaseRy * 0.58f).coerceAtLeast(0f) * travelScale
        val irisCx = spec.cx + clampedGx * maxDx
        val irisCy = spec.cy + clampedGy * maxDy

        val foreX = (1f - (clampedGx * clampedGx) * 0.14f).coerceIn(0.84f, 1f)
        val foreY = (1f - (clampedGy * clampedGy) * 0.14f).coerceIn(0.84f, 1f)

        val bmp = spec.bitmap
        if (bmp != null && !bmp.isRecycled) {
            // Preserve exact original shape & aspect ratio without forcing circular clipping
            val bmpAspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()).coerceIn(0.25f, 4.0f)
            var drawHalfH = irisBaseRy * foreY
            var drawHalfW = drawHalfH * bmpAspect
            if (config.showScleraBacking && bmpAspect > 1.25f && drawHalfW > rx * 1.15f) {
                val fit = (rx * 1.15f) / drawHalfW
                drawHalfW *= fit
                drawHalfH *= fit
            }
            drawOriginalEyeBitmap(
                canvas = canvas,
                bitmap = bmp,
                cx = irisCx,
                cy = irisCy,
                halfW = drawHalfW,
                halfH = drawHalfH,
                rotationDeg = spec.irisRotationDeg
            )
            if (hasCatchlight) {
                drawCatchlightOverlay(canvas, spec.cx, spec.cy, minR, minR, config)
            }
        } else {
            val irisRx = irisBaseRx * foreX
            val irisRy = irisBaseRy * foreY
            val irisClip = Path().apply {
                addOval(RectF(irisCx - irisRx, irisCy - irisRy, irisCx + irisRx, irisCy + irisRy), Path.Direction.CW)
            }
            val saveIris = canvas.save()
            canvas.clipPath(irisClip)
            drawProceduralStarryIris(canvas, irisCx, irisCy, irisRx, irisRy)
            canvas.restoreToCount(saveIris)
            if (hasCatchlight) {
                drawCatchlightOverlay(canvas, spec.cx, spec.cy, rx, ry, config)
            }
        }
    }

    private fun drawScleraBackingDome(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        lxDir: Float,
        lyDir: Float,
        elevOffset: Float,
        drawRimHighlight: Boolean,
        config: TryOnConfig,
        outerVignetteAlpha: Int = 62
    ) {
        val minR = min(rx, ry)
        val domeClip = Path().apply {
            addOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), Path.Direction.CW)
        }
        val save = canvas.save()
        canvas.clipPath(domeClip)

        val scleraCenterX = cx + lxDir * rx * elevOffset * 0.65f
        val scleraCenterY = cy + lyDir * ry * elevOffset * 0.65f
        val tone = config.scleraTone
        val scleraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                scleraCenterX,
                scleraCenterY,
                max(rx, ry) * 1.25f,
                intArrayOf(tone.centerColorArgb, tone.midColorArgb, tone.rimShadowArgb),
                floatArrayOf(0f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(cx - rx - 2f, cy - ry - 2f, cx + rx + 2f, cy + ry + 2f, scleraPaint)

        if (config.baseStyle == EyeBaseStyle.FLAT_CABOCHON) {
            val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (minR * 0.12f).coerceAtLeast(1.5f)
                color = Color.argb(42, 110, 128, 152)
            }
            canvas.drawOval(RectF(cx - rx * 0.92f, cy - ry * 0.92f, cx + rx * 0.92f, cy + ry * 0.92f), bevelPaint)
        }

        val clampedVignetteAlpha = outerVignetteAlpha.coerceIn(0, 255)
        if (clampedVignetteAlpha > 0) {
            val outerVignettePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx,
                    cy,
                    max(rx, ry),
                    intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(clampedVignetteAlpha, 40, 52, 72)),
                    floatArrayOf(0f, 0.76f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(cx - rx, cy - ry, cx + rx, cy + ry, outerVignettePaint)
        }

        if (drawRimHighlight) {
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (minR * 0.06f).coerceAtLeast(1.4f)
                color = Color.argb((115 * config.catchlightIntensity.coerceIn(0.2f, 1f)).toInt(), 240, 250, 255)
            }
            val rimArcRect = RectF(cx - rx * 0.88f, cy - ry * 0.88f, cx + rx * 0.88f, cy + ry * 0.88f)
            val oppDeg = config.lightAngleDeg + 180f
            canvas.drawArc(rimArcRect, oppDeg - 52f, 104f, false, rimPaint)
        }

        canvas.restoreToCount(save)
    }

    private fun drawOriginalEyeBitmap(
        canvas: Canvas,
        bitmap: Bitmap,
        cx: Float,
        cy: Float,
        halfW: Float,
        halfH: Float,
        rotationDeg: Float
    ) {
        val saveRot = canvas.save()
        canvas.rotate(rotationDeg, cx, cy)
        val dst = RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bitmap, null, dst, bmpPaint)
        canvas.restoreToCount(saveRot)
    }

    private fun drawProceduralStarryIris(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float
    ) {
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx,
                cy,
                max(rx, ry).coerceAtLeast(2f),
                intArrayOf(Color.rgb(18, 28, 56), Color.rgb(58, 128, 212), Color.rgb(122, 188, 245), Color.rgb(22, 46, 88)),
                floatArrayOf(0.18f, 0.45f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), basePaint)

        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(65, 224, 245, 255)
            strokeWidth = (min(rx, ry) * 0.04f).coerceAtLeast(1f)
        }
        val spokes = 24
        for (i in 0 until spokes) {
            val a = i * (2.0 * PI / spokes)
            canvas.drawLine(
                cx + (cos(a) * rx * 0.34f).toFloat(),
                cy + (sin(a) * ry * 0.34f).toFloat(),
                cx + (cos(a) * rx * 0.90f).toFloat(),
                cy + (sin(a) * ry * 0.90f).toFloat(),
                rayPaint
            )
        }

        val pupilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(12, 14, 22)
        }
        canvas.drawOval(RectF(cx - rx * 0.34f, cy - ry * 0.34f, cx + rx * 0.34f, cy + ry * 0.34f), pupilPaint)
    }

    private fun drawCatchlightOverlay(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        config: TryOnConfig
    ) {
        if (config.catchlightStyle == CatchlightStyle.NONE) return
        val intensity = config.catchlightIntensity.coerceIn(0f, 1f)
        if (intensity <= 0.01f) return
        val rad = Math.toRadians(config.lightAngleDeg.toDouble())
        val dirX = cos(rad).toFloat()
        val dirY = sin(rad).toFloat()
        val elevR = (1f - config.lightElevation.coerceIn(0.15f, 0.95f)) * 0.62f + 0.14f
        val hx = cx + dirX * rx * elevR
        val hy = cy + dirY * ry * elevR
        val minR = min(rx, ry)

        val mainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((235 * intensity).toInt(), 255, 255, 255)
        }
        val softGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                hx,
                hy,
                minR * 0.42f,
                Color.argb((120 * intensity).toInt(), 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(hx, hy, minR * 0.42f, softGlowPaint)

        when (config.catchlightStyle) {
            CatchlightStyle.NONE -> Unit
            CatchlightStyle.WINDOW_SOFT -> {
                val save = canvas.save()
                canvas.rotate(config.lightAngleDeg + 45f, hx, hy)
                val winW = minR * 0.28f
                val winH = minR * 0.18f
                canvas.drawRoundRect(
                    RectF(hx - winW, hy - winH, hx + winW, hy + winH),
                    minR * 0.08f,
                    minR * 0.08f,
                    mainPaint
                )
                canvas.restoreToCount(save)
                val sx = cx - dirX * rx * 0.42f
                val sy = cy - dirY * ry * 0.42f
                mainPaint.alpha = (150 * intensity).toInt()
                canvas.drawCircle(sx, sy, minR * 0.09f, mainPaint)
            }
            CatchlightStyle.RING_LIGHT -> {
                val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = (minR * 0.09f).coerceAtLeast(1.8f)
                    color = Color.argb((210 * intensity).toInt(), 255, 255, 255)
                }
                canvas.drawCircle(cx + dirX * rx * 0.22f, cy + dirY * ry * 0.22f, minR * 0.28f, ringPaint)
            }
            CatchlightStyle.STAR_SPARKLE -> {
                val rStar = minR * 0.28f
                val rIn = rStar * 0.24f
                val star = Path().apply {
                    moveTo(hx, hy - rStar)
                    lineTo(hx + rIn, hy - rIn)
                    lineTo(hx + rStar, hy)
                    lineTo(hx + rIn, hy + rIn)
                    lineTo(hx, hy + rStar)
                    lineTo(hx - rIn, hy + rIn)
                    lineTo(hx - rStar, hy)
                    lineTo(hx - rIn, hy - rIn)
                    close()
                }
                canvas.drawPath(star, mainPaint)
                mainPaint.alpha = (180 * intensity).toInt()
                canvas.drawCircle(cx - dirX * rx * 0.36f, cy - dirY * ry * 0.36f, minR * 0.08f, mainPaint)
            }
        }
    }

    fun drawBaseAndStemAssemblyCanvas(
        canvas: Canvas,
        bounds: RectF,
        config: TryOnConfig,
        leftEyeBitmap: Bitmap?,
        rightEyeBitmap: Bitmap?,
        isDarkSurface: Boolean
    ) {
        val w = bounds.width().coerceAtLeast(100f)
        val h = bounds.height().coerceAtLeast(100f)

        val bgPaint = Paint().apply {
            shader = LinearGradient(
                bounds.left,
                bounds.top,
                bounds.left,
                bounds.bottom,
                if (isDarkSurface) Color.rgb(24, 27, 34) else Color.rgb(244, 246, 250),
                if (isDarkSurface) Color.rgb(16, 18, 24) else Color.rgb(230, 235, 244),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(bounds, bgPaint)

        val titleColor = if (isDarkSurface) Color.argb(215, 235, 240, 248) else Color.argb(215, 38, 46, 62)
        val subColor = if (isDarkSurface) Color.argb(150, 178, 190, 210) else Color.argb(150, 95, 108, 128)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = titleColor
            textSize = (min(w, h) * 0.036f).coerceIn(22f, 44f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = subColor
            textSize = (min(w, h) * 0.026f).coerceIn(16f, 30f)
            textAlign = Paint.Align.CENTER
        }

        val topSectionH = h * 0.48f
        val topTitle = if (config.catchlightStyle == CatchlightStyle.NONE) {
            "正面成品对眼效果（左 + 右 · 无高光原图还原）"
        } else {
            "正面成品对眼效果（左 + 右 · 拖动光影可旋转高光）"
        }
        canvas.drawText(topTitle, bounds.centerX(), bounds.top + topSectionH * 0.14f, titlePaint)

        val artAspect = if (leftEyeBitmap != null && !leftEyeBitmap.isRecycled && leftEyeBitmap.height > 0) {
            (leftEyeBitmap.width.toFloat() / leftEyeBitmap.height.toFloat()).coerceIn(0.45f, 2.2f)
        } else {
            1f
        }
        val maxRadius = min(w * 0.165f, topSectionH * 0.275f)
        val pxPerMm = (maxRadius * 2f) / 24f
        val radiusBase = if (config.previewDiameterMm <= 24f) {
            (config.previewDiameterMm.coerceIn(3f, 24f) * 0.5f * pxPerMm).coerceAtLeast(10f)
        } else {
            val extraT = ((config.previewDiameterMm - 24f) / 76f).coerceIn(0f, 1f)
            (maxRadius * (1f + extraT * 0.28f)).coerceAtMost(topSectionH * 0.34f)
        }
        val rx: Float
        val ry: Float
        if (config.baseStyle == EyeBaseStyle.ANIME_OVAL) {
            rx = radiusBase * max(1f, artAspect.coerceIn(1f, 1.35f))
            ry = radiusBase * max(1.22f, (1f / artAspect).coerceIn(1f, 1.45f))
        } else {
            rx = radiusBase
            ry = radiusBase
        }
        val gapBetween = max(w * 0.08f, radiusBase * 0.45f) + rx * 2f
        val pairCy = bounds.top + topSectionH * 0.50f
        val lx = bounds.centerX() - gapBetween * 0.5f
        val rxPos = bounds.centerX() + gapBetween * 0.5f

        for (centerX in listOf(lx, rxPos)) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    centerX,
                    pairCy + ry * 0.72f,
                    rx * 1.15f,
                    Color.argb(if (isDarkSurface) 150 else 72, 12, 18, 32),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawOval(
                RectF(centerX - rx * 1.15f, pairCy + ry * 0.25f, centerX + rx * 1.15f, pairCy + ry * 1.15f),
                shadowPaint
            )

            if (config.baseStyle == EyeBaseStyle.DOME_WITH_STEM || config.baseStyle == EyeBaseStyle.ANIME_OVAL) {
                val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        centerX - rx * 0.25f,
                        pairCy + ry * 0.55f,
                        centerX + rx * 0.25f,
                        pairCy + ry * 1.18f,
                        Color.rgb(215, 222, 232),
                        Color.rgb(155, 166, 184),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(
                    RectF(centerX - rx * 0.22f, pairCy + ry * 0.65f, centerX + rx * 0.22f, pairCy + ry * 1.16f),
                    rx * 0.12f,
                    rx * 0.12f,
                    stemPaint
                )
            }
        }

        val conv = config.convergence
        drawSingle25DEyeball(
            canvas,
            EyeballRenderSpec(lx, pairCy, rx, ry, config.gazeX + conv, config.gazeY, config.leftEyeRotationDeg, false, leftEyeBitmap),
            config
        )
        drawSingle25DEyeball(
            canvas,
            EyeballRenderSpec(rxPos, pairCy, rx, ry, config.gazeX - conv, config.gazeY, config.rightEyeRotationDeg, true, rightEyeBitmap ?: leftEyeBitmap),
            config
        )

        if (!config.showScleraBacking) {
            val dashedRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = if (isDarkSurface) Color.argb(85, 220, 232, 250) else Color.argb(72, 60, 82, 118)
                pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
            }
            for (cxRing in listOf(lx, rxPos)) {
                canvas.drawOval(RectF(cxRing - rx, pairCy - ry, cxRing + rx, pairCy + ry), dashedRingPaint)
            }
        }

        // Top outer-diameter dimension bracket above left eyeball
        val bracketY = pairCy - ry - (topSectionH * 0.045f).coerceAtLeast(8f)
        val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDarkSurface) Color.argb(175, 160, 198, 255) else Color.argb(180, 48, 92, 168)
            strokeWidth = 2f
            textSize = (min(w, h) * 0.024f).coerceIn(14f, 26f)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawLine(lx - rx, bracketY, lx + rx, bracketY, dimPaint)
        canvas.drawLine(lx - rx, bracketY - 5f, lx - rx, bracketY + 5f, dimPaint)
        canvas.drawLine(lx + rx, bracketY - 5f, lx + rx, bracketY + 5f, dimPaint)
        canvas.drawText("外径 ${"%.1f".format(config.previewDiameterMm)}mm", lx, bracketY - 7f, dimPaint)

        // Calibrated millimeter scale bar under eyeballs (shows real size delta across 3~100mm)
        val rulerY = bounds.top + topSectionH * 0.81f
        val rulerSpanMm = when {
            config.previewDiameterMm > 60f -> 100
            config.previewDiameterMm > 24f -> 60
            else -> 20
        }
        val rulerStepMm = when (rulerSpanMm) {
            100 -> 25
            60 -> 15
            else -> 5
        }
        val rulerPxPerMm = (10f * pxPerMm * 2f) / rulerSpanMm.toFloat()
        val rulerHalfW = 10f * pxPerMm
        val rulerLeft = bounds.centerX() - rulerHalfW
        val rulerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDarkSurface) Color.argb(110, 185, 198, 220) else Color.argb(115, 90, 104, 128)
            strokeWidth = 2f
            textSize = (min(w, h) * 0.022f).coerceIn(12f, 22f)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawLine(rulerLeft, rulerY, rulerLeft + rulerSpanMm * rulerPxPerMm, rulerY, rulerPaint)
        for (mmTick in 0..rulerSpanMm step rulerStepMm) {
            val tx = rulerLeft + mmTick * rulerPxPerMm
            val isMajor = (mmTick == 0 || mmTick == rulerSpanMm || mmTick * 2 == rulerSpanMm)
            val tickH = if (isMajor) 9f else 5f
            canvas.drawLine(tx, rulerY - tickH, tx, rulerY + tickH * 0.4f, rulerPaint)
            if (isMajor) {
                canvas.drawText("${mmTick}mm", tx, rulerY + 20f, rulerPaint)
            }
        }
        val activeSpanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDarkSurface) Color.rgb(96, 165, 250) else Color.rgb(37, 99, 235)
            strokeWidth = 4.5f
            strokeCap = Paint.Cap.ROUND
        }
        val activeRulerEnd = rulerLeft + config.previewDiameterMm.coerceIn(0f, rulerSpanMm.toFloat()) * rulerPxPerMm
        canvas.drawLine(rulerLeft, rulerY, activeRulerEnd, rulerY, activeSpanPaint)

        val effIrisMm = config.previewDiameterMm * config.previewIrisRatio
        canvas.drawText(
            "外径 ${"%.1f".format(config.previewDiameterMm)}mm · 虹膜 ${"%.1f".format(effIrisMm)}mm (${(config.previewIrisRatio * 100).roundToInt()}%) · 折射 ${"%.2f".format(config.domeRefractionFactor)}x",
            bounds.centerX(),
            bounds.top + topSectionH * 0.94f,
            subPaint
        )

        val divPaint = Paint().apply {
            color = if (isDarkSurface) Color.argb(40, 255, 255, 255) else Color.argb(28, 30, 45, 70)
            strokeWidth = 2f
        }
        val midY = bounds.top + topSectionH
        canvas.drawLine(bounds.left + w * 0.08f, midY, bounds.right - w * 0.08f, midY, divPaint)

        val botRect = RectF(bounds.left + w * 0.05f, midY + 8f, bounds.right - w * 0.05f, bounds.bottom - 8f)
        canvas.drawText(
            "微侧 45° ${config.baseStyle.displayName} · 结构贴合示意",
            botRect.centerX(),
            botRect.top + botRect.height() * 0.13f,
            titlePaint
        )
        drawOblique45BaseProfile(canvas, botRect, config, leftEyeBitmap, isDarkSurface)
    }

    private fun drawOblique45BaseProfile(
        canvas: Canvas,
        area: RectF,
        config: TryOnConfig,
        eyeBitmap: Bitmap?,
        isDarkSurface: Boolean
    ) {
        val cx = area.centerX() - area.width() * 0.03f
        val cy = area.centerY() + area.height() * 0.06f
        val domeScale = if (config.previewDiameterMm <= 24f) {
            (config.previewDiameterMm.coerceIn(3f, 24f) / 15f).coerceIn(0.45f, 1.32f)
        } else {
            val extraT = ((config.previewDiameterMm - 24f) / 76f).coerceIn(0f, 1f)
            1.32f + extraT * 0.22f
        }
        val domeR = min(area.width() * 0.18f, area.height() * 0.31f) * domeScale

        val floorShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx + domeR * 0.28f,
                cy + domeR * 1.15f,
                domeR * 1.9f,
                Color.argb(if (isDarkSurface) 130 else 58, 12, 18, 30),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawOval(RectF(cx - domeR * 1.4f, cy + domeR * 0.65f, cx + domeR * 2.1f, cy + domeR * 1.45f), floorShadow)

        if (config.baseStyle != EyeBaseStyle.FLAT_CABOCHON) {
            val stemLen = domeR * (if (config.baseStyle == EyeBaseStyle.ANIME_OVAL) 0.95f else 1.45f)
            val stemHalfH = domeR * (if (config.baseStyle == EyeBaseStyle.ANIME_OVAL) 0.18f else 0.27f)
            val stemTop = cy - stemHalfH
            val stemBottom = cy + stemHalfH
            val stemRight = cx + domeR * 0.25f + stemLen

            val cylinderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    cx,
                    stemTop,
                    cx,
                    stemBottom,
                    intArrayOf(Color.rgb(248, 250, 253), Color.rgb(218, 224, 234), Color.rgb(162, 172, 188)),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            val stemPath = Path().apply {
                moveTo(cx + domeR * 0.2f, stemTop)
                lineTo(stemRight, stemTop)
                arcTo(RectF(stemRight - stemHalfH * 0.45f, stemTop, stemRight + stemHalfH * 0.45f, stemBottom), -90f, 180f, false)
                lineTo(cx + domeR * 0.2f, stemBottom)
                close()
            }
            canvas.drawPath(stemPath, cylinderPaint)

            val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(198, 206, 220)
            }
            canvas.drawOval(RectF(stemRight - stemHalfH * 0.42f, stemTop, stemRight + stemHalfH * 0.42f, stemBottom), capPaint)

            val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(75, 110, 124, 146)
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            for (step in listOf(0.55f, 0.80f)) {
                val gx = cx + domeR * 0.2f + stemLen * step
                canvas.drawArc(RectF(gx - stemHalfH * 0.25f, stemTop, gx + stemHalfH * 0.25f, stemBottom), -90f, 180f, false, groovePaint)
            }
        }

        val baseOvalW = if (config.baseStyle == EyeBaseStyle.FLAT_CABOCHON) domeR * 0.45f else domeR * 1.10f
        val baseRx = domeR * 0.78f
        val baseRy = domeR * (if (config.baseStyle == EyeBaseStyle.ANIME_OVAL) 1.15f else 0.98f)
        val tone = config.scleraTone

        val backBowlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx - baseRx * 0.6f,
                cy - baseRy,
                cx + baseOvalW,
                cy + baseRy,
                tone.midColorArgb,
                tone.rimShadowArgb,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawOval(RectF(cx - baseRx * 0.55f, cy - baseRy, cx + baseOvalW, cy + baseRy), backBowlPaint)

        val faceCx = cx - baseRx * 0.36f
        val faceRx = baseRx * 0.68f
        val faceRy = baseRy * 0.96f
        if (config.showScleraBacking) {
            val faceOval = RectF(faceCx - faceRx, cy - faceRy, faceCx + faceRx, cy + faceRy)
            val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    faceCx - faceRx * 0.25f,
                    cy - faceRy * 0.25f,
                    faceRy * 1.2f,
                    tone.centerColorArgb,
                    tone.midColorArgb,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawOval(faceOval, facePaint)
        }

        val irisRatio = (config.previewIrisRatio * config.domeRefractionFactor).coerceIn(0.28f, 0.96f)
        val irisRy = faceRy * irisRatio
        if (eyeBitmap != null && !eyeBitmap.isRecycled) {
            // Preserve artwork native proportions foreshortened ~0.68x horizontally for 45° angle (no oval clip)
            val bmpAspect = (eyeBitmap.width.toFloat() / eyeBitmap.height.coerceAtLeast(1).toFloat()).coerceIn(0.25f, 4.0f)
            var drawHalfH = irisRy
            var drawHalfW = drawHalfH * bmpAspect * 0.68f
            if (bmpAspect > 1.25f && drawHalfW > faceRx * 1.05f) {
                val fit = (faceRx * 1.05f) / drawHalfW
                drawHalfW *= fit
                drawHalfH *= fit
            }
            canvas.drawBitmap(
                eyeBitmap,
                null,
                RectF(faceCx - drawHalfW, cy - drawHalfH, faceCx + drawHalfW, cy + drawHalfH),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            )
        } else {
            val irisRx = faceRx * irisRatio
            val irisOval = RectF(faceCx - irisRx, cy - irisRy, faceCx + irisRx, cy + irisRy)
            val saveIris = canvas.save()
            canvas.clipPath(Path().apply { addOval(irisOval, Path.Direction.CW) })
            drawProceduralStarryIris(canvas, faceCx, cy, irisRx, irisRy)
            canvas.restoreToCount(saveIris)
        }

        if (config.showPaperStemFoldGuide && config.baseStyle != EyeBaseStyle.FLAT_CABOCHON) {
            val foldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (domeR * 0.09f).coerceAtLeast(3f)
                color = Color.argb(175, 59, 130, 246)
                strokeCap = Paint.Cap.ROUND
            }
            val foldPath = Path().apply {
                moveTo(faceCx, cy + irisRy * 0.95f)
                cubicTo(
                    faceCx + domeR * 0.15f,
                    cy + baseRy * 0.92f,
                    cx + domeR * 0.45f,
                    cy + domeR * 0.45f,
                    cx + domeR * 1.28f,
                    cy + domeR * 0.22f
                )
            }
            canvas.drawPath(foldPath, foldPaint)

            val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isDarkSurface) Color.rgb(120, 178, 255) else Color.rgb(37, 99, 235)
                textSize = (area.height() * 0.068f).coerceIn(15f, 26f)
                textAlign = Paint.Align.LEFT
            }
            canvas.drawText("蓝色虚示：打印带柄瞳片折弯贴合", cx + domeR * 0.48f, cy + domeR * 0.85f, notePaint)
        }

        val glassProtrude = domeR * (0.35f + (config.domeRefractionFactor - 1f) * 1.1f)
        val glassPath = Path().apply {
            moveTo(faceCx, cy - faceRy)
            cubicTo(
                faceCx - faceRx - glassProtrude,
                cy - faceRy * 0.82f,
                faceCx - faceRx - glassProtrude,
                cy + faceRy * 0.82f,
                faceCx,
                cy + faceRy
            )
            cubicTo(
                faceCx + faceRx * 0.4f,
                cy + faceRy * 0.55f,
                faceCx + faceRx * 0.4f,
                cy - faceRy * 0.55f,
                faceCx,
                cy - faceRy
            )
            close()
        }
        val noHighlight = config.catchlightStyle == CatchlightStyle.NONE
        val glassFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                faceCx - faceRx - glassProtrude,
                cy - faceRy,
                faceCx + faceRx * 0.3f,
                cy + faceRy * 0.5f,
                Color.argb(if (noHighlight) 38 else 115, 255, 255, 255),
                Color.argb(if (noHighlight) 12 else 25, 190, 224, 255),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawPath(glassPath, glassFillPaint)

        val glassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (domeR * 0.045f).coerceAtLeast(2f)
            color = Color.argb(if (noHighlight) 85 else 200, 230, 245, 255)
        }
        canvas.drawPath(glassPath, glassRimPaint)

        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDarkSurface) Color.argb(180, 200, 210, 228) else Color.argb(185, 70, 82, 104)
            textSize = (area.height() * 0.068f).coerceIn(15f, 25f)
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(
            if (config.baseStyle == EyeBaseStyle.FLAT_CABOCHON) "平底玻璃镜面折射" else "穹顶凸面放大 ${"%.2f".format(config.domeRefractionFactor)}x",
            area.right - area.width() * 0.04f,
            area.top + area.height() * 0.34f,
            tagPaint
        )
    }

    fun drawDollHeadTryOnCanvas(
        canvas: Canvas,
        bounds: RectF,
        config: TryOnConfig,
        activeProfile: SavedDollHeadProfile?,
        customHeadBitmap: Bitmap?,
        customBrushMaskBitmap: Bitmap?,
        leftEyeBitmap: Bitmap?,
        rightEyeBitmap: Bitmap?,
        showInteractiveGuides: Boolean,
        isDarkSurface: Boolean,
        pendingStrokeBitmap: Bitmap? = null,
        cachedSocketShadowBitmap: Bitmap? = null,
        cachedDecontaminatedHeadBitmap: Bitmap? = null
    ) {
        val faceRect = computeDollHeadFaceRect(bounds, customHeadBitmap)
        val faceW = faceRect.width().coerceAtLeast(1f)
        val faceH = faceRect.height().coerceAtLeast(1f)
        val isCustomHead = customHeadBitmap != null && !customHeadBitmap.isRecycled
        val useAnchorCutout = if (isCustomHead) activeProfile?.useAnchorBoxes == true else true

        val (leftSocket, rightSocket) = resolveActiveSockets(config, activeProfile)
        val showLeft = !isCustomHead || useAnchorCutout || activeProfile?.hasDetectedLeftSocket == true
        val showRight = !isCustomHead || useAnchorCutout || activeProfile?.hasDetectedRightSocket == true

        val ipdMm = activeProfile?.referenceInterpupillaryMm ?: config.builtinHeadPreset.interpupillaryMm
        val lxBase = faceRect.left + leftSocket.centerX * faceW
        val lyBase = faceRect.top + leftSocket.centerY * faceH
        val rxBase = faceRect.left + rightSocket.centerX * faceW
        val ryBase = faceRect.top + rightSocket.centerY * faceH

        val distPx = hypot(rxBase - lxBase, ryBase - lyBase).coerceAtLeast(24f)
        val pxPerMm = distPx / ipdMm.coerceAtLeast(16f)
        val offsetShiftPx = config.interEyeOffsetRatio * faceW * 0.16f
        val lxSocket = lxBase - offsetShiftPx
        val rxSocket = rxBase + offsetShiftPx

        canvas.drawColor(if (isDarkSurface) Color.rgb(20, 22, 28) else Color.rgb(238, 241, 246))

        // Sandwich Layer 1: Embedded Sclera & Original-Shape Eye Artwork + Eyelid Cast Shadow inside faceRect
        if (showLeft || showRight) {
            val saveEyes = canvas.save()
            canvas.clipRect(faceRect)

            val lightRad = Math.toRadians(config.lightAngleDeg.toDouble())
            val lxDir = cos(lightRad).toFloat()
            val lyDir = sin(lightRad).toFloat()
            val elevOffset = (1f - config.lightElevation.coerceIn(0.15f, 0.95f)) * 0.55f
            val hasCatchlight = config.catchlightStyle != CatchlightStyle.NONE && config.catchlightIntensity > 0.01f
            val useSocketSizedArt = isCustomHead && !useAnchorCutout

            fun renderEmbeddedSocketEye(
                isRight: Boolean,
                socketX: Float,
                socketY: Float,
                socketBox: EyeSocketAnchorBox,
                bmp: Bitmap?,
                eyeOffsetX: Float,
                eyeOffsetY: Float,
                perEyeScale: Float,
                rotDeg: Float,
                convSign: Float
            ) {
                val sockHalfW = (socketBox.halfWidth * faceW).coerceAtLeast(8f)
                val sockHalfH = (socketBox.halfHeight * faceH).coerceAtLeast(6f)
                val diameterRatio = (config.previewDiameterMm / 14.0f).coerceIn(0.35f, 3.2f)

                val irisHalfH: Float
                val irisHalfW: Float
                val bmpAspect = if (bmp != null && !bmp.isRecycled && bmp.height > 0) {
                    (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.25f, 4.0f)
                } else {
                    1f
                }

                if (useSocketSizedArt) {
                    val baseArtHalfH = max(sockHalfH * 0.92f, sockHalfW * 0.48f)
                    val irisFactor = (config.previewIrisRatio / 0.54f).coerceIn(0.55f, 1.75f)
                    irisHalfH = (baseArtHalfH * diameterRatio * config.eyeScaleMultiplier * perEyeScale * irisFactor * config.domeRefractionFactor)
                        .coerceAtLeast(6f)
                    irisHalfW = irisHalfH * bmpAspect
                } else {
                    val eyeR = (config.previewDiameterMm * 0.5f * pxPerMm * config.eyeScaleMultiplier * perEyeScale).coerceAtLeast(10f)
                    val aspectY = if (config.baseStyle == EyeBaseStyle.ANIME_OVAL) 1.18f else 1f
                    irisHalfH = eyeR * aspectY * (config.previewIrisRatio * config.domeRefractionFactor).coerceIn(0.28f, 1.0f)
                    irisHalfW = irisHalfH * bmpAspect
                }

                val backingRx = max(sockHalfW * 1.45f, max(irisHalfW * 1.18f, sockHalfH * 1.35f))
                val backingRy = max(sockHalfH * 1.65f, irisHalfH * 1.18f)

                // Dark orbital cavity cushion behind eyeball so edges never show hard clipping
                val cavityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(34, 24, 26)
                }
                canvas.drawOval(
                    RectF(socketX - backingRx * 1.05f, socketY - backingRy * 1.05f, socketX + backingRx * 1.05f, socketY + backingRy * 1.05f),
                    cavityPaint
                )

                if (config.showScleraBacking) {
                    drawScleraBackingDome(
                        canvas = canvas,
                        cx = socketX,
                        cy = socketY,
                        rx = backingRx,
                        ry = backingRy,
                        lxDir = lxDir,
                        lyDir = lyDir,
                        elevOffset = elevOffset,
                        drawRimHighlight = false,
                        config = config,
                        outerVignetteAlpha = 18
                    )
                }

                val moveRangeX = max(sockHalfW * 0.95f, irisHalfH * 0.9f)
                val moveRangeY = max(sockHalfH * 0.95f, irisHalfH * 0.75f)
                val gxTotal = (config.gazeX + convSign * config.convergence + eyeOffsetX).coerceIn(-1.6f, 1.6f)
                val gyTotal = (config.gazeY + eyeOffsetY).coerceIn(-1.6f, 1.6f)
                val irisCx = socketX + gxTotal * moveRangeX
                val irisCy = socketY + gyTotal * moveRangeY

                if (bmp != null && !bmp.isRecycled) {
                    drawOriginalEyeBitmap(
                        canvas = canvas,
                        bitmap = bmp,
                        cx = irisCx,
                        cy = irisCy,
                        halfW = irisHalfW,
                        halfH = irisHalfH,
                        rotationDeg = rotDeg
                    )
                } else {
                    val irisClip = Path().apply {
                        addOval(RectF(irisCx - irisHalfW, irisCy - irisHalfH, irisCx + irisHalfW, irisCy + irisHalfH), Path.Direction.CW)
                    }
                    val saveIris = canvas.save()
                    canvas.clipPath(irisClip)
                    drawProceduralStarryIris(canvas, irisCx, irisCy, irisHalfW, irisHalfH)
                    canvas.restoreToCount(saveIris)
                }

                if (hasCatchlight) {
                    val specR = min(backingRx, backingRy)
                    drawCatchlightOverlay(canvas, socketX, socketY, specR, specR, config)
                }
            }

            if (showLeft) {
                renderEmbeddedSocketEye(
                    isRight = false,
                    socketX = lxSocket,
                    socketY = lyBase,
                    socketBox = leftSocket,
                    bmp = leftEyeBitmap,
                    eyeOffsetX = config.leftEyeOffsetX,
                    eyeOffsetY = config.leftEyeOffsetY,
                    perEyeScale = config.leftEyeScale,
                    rotDeg = config.leftEyeRotationDeg,
                    convSign = 1f
                )
            }
            if (showRight) {
                renderEmbeddedSocketEye(
                    isRight = true,
                    socketX = rxSocket,
                    socketY = ryBase,
                    socketBox = rightSocket,
                    bmp = rightEyeBitmap ?: leftEyeBitmap,
                    eyeOffsetX = config.rightEyeOffsetX,
                    eyeOffsetY = config.rightEyeOffsetY,
                    perEyeScale = config.rightEyeScale,
                    rotDeg = config.rightEyeRotationDeg,
                    convSign = -1f
                )
            }

            // Mask-derived upper-eyelid cast shadow & orbital rim AO painted ON TOP of eyeball layer (still BEHIND doll head)
            if (customBrushMaskBitmap != null && !customBrushMaskBitmap.isRecycled && config.eyelidShadowIntensity > 0.01f) {
                val avgHalfH = when {
                    showLeft && showRight -> (leftSocket.halfHeight + rightSocket.halfHeight) * 0.5f
                    showLeft -> leftSocket.halfHeight
                    else -> rightSocket.halfHeight
                }
                val shadowBmp = cachedSocketShadowBitmap ?: DollHeadSocketAnalyzer.buildSocketCastShadowBitmap(
                    maskBmp = customBrushMaskBitmap,
                    intensity = config.eyelidShadowIntensity,
                    avgHalfHeightNorm = avgHalfH
                )
                if (shadowBmp != null && !shadowBmp.isRecycled) {
                    canvas.drawBitmap(shadowBmp, null, faceRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                    if (cachedSocketShadowBitmap == null) shadowBmp.recycle()
                }
            }

            canvas.restoreToCount(saveEyes)
        }

        // Sandwich Layer 2: Doll Head Photo / Built-in Sculpt ON TOP with feathered DST_OUT Eye Socket Cutouts
        val leftPath = buildSocketPath(leftSocket, faceRect)
        val rightPath = buildSocketPath(rightSocket, faceRect)

        val faceLayer = canvas.saveLayer(faceRect, null)
        if (customHeadBitmap != null && !customHeadBitmap.isRecycled) {
            if (customBrushMaskBitmap != null && !customBrushMaskBitmap.isRecycled) {
                val decontamBmp = cachedDecontaminatedHeadBitmap ?: DollHeadSocketAnalyzer.buildDecontaminatedHeadBitmap(
                    headBmp = customHeadBitmap,
                    maskBmp = customBrushMaskBitmap
                )
                val headToDraw = if (decontamBmp != null && !decontamBmp.isRecycled) decontamBmp else customHeadBitmap
                canvas.drawBitmap(headToDraw, null, faceRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                if (cachedDecontaminatedHeadBitmap == null && decontamBmp != null && decontamBmp !== customHeadBitmap) {
                    decontamBmp.recycle()
                }
            } else {
                canvas.drawBitmap(customHeadBitmap, null, faceRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            }
        } else {
            drawBlankDollHeadPlaceholder(canvas, faceRect, isDarkSurface)
        }

        if (useAnchorCutout) {
            val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                val featherPx = (faceW * leftSocket.featherRatio * 0.14f).coerceIn(1f, 24f)
                maskFilter = BlurMaskFilter(featherPx, BlurMaskFilter.Blur.NORMAL)
            }
            canvas.drawPath(leftPath, eraserPaint)
            canvas.drawPath(rightPath, eraserPaint)
        }

        if (customBrushMaskBitmap != null && !customBrushMaskBitmap.isRecycled) {
            val maskEraserPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            }
            canvas.drawBitmap(customBrushMaskBitmap, null, faceRect, maskEraserPaint)
        }
        canvas.restoreToCount(faceLayer)

        // Anchor-mode upper eyelid AO on built-in template or oval cutouts
        val aoAlpha = (config.eyelidShadowIntensity.coerceIn(0f, 1f) * 145).toInt()
        if (aoAlpha > 0 && useAnchorCutout) {
            for ((box, path) in listOf(leftSocket to leftPath, rightSocket to rightPath)) {
                val saveClip = canvas.save()
                canvas.clipPath(path)
                val scx = faceRect.left + box.centerX * faceW
                val scy = faceRect.top + box.centerY * faceH
                val shh = (box.halfHeight * faceH * 1.35f).coerceAtLeast(8f)
                val shw = (box.halfWidth * faceW * 1.25f).coerceAtLeast(10f)
                val lidShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        scx,
                        scy - shh,
                        scx,
                        scy + shh * 0.45f,
                        intArrayOf(Color.argb(aoAlpha, 28, 16, 18), Color.argb(aoAlpha / 3, 28, 16, 18), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.48f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(scx - shw, scy - shh, scx + shw, scy + shh, lidShadowPaint)
                canvas.restoreToCount(saveClip)
            }
        }

        if (!isCustomHead) {
            drawBlankPlaceholderSocketOutlines(
                canvas = canvas,
                faceRect = faceRect,
                leftPath = leftPath,
                rightPath = rightPath,
                isDarkSurface = isDarkSurface,
                showInteractiveGuides = showInteractiveGuides
            )
        }

        // Layer 3: Interactive Guides (live smart-brush preview or optional anchor handles)
        if (showInteractiveGuides && pendingStrokeBitmap != null && !pendingStrokeBitmap.isRecycled) {
            val strokePreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(Color.argb(145, 56, 189, 248), PorterDuff.Mode.SRC_IN)
            }
            canvas.drawBitmap(pendingStrokeBitmap, null, faceRect, strokePreviewPaint)
        }

        if (showInteractiveGuides && config.cutoutToolMode == SocketCutoutToolMode.ANCHOR_OVAL) {
            drawSocketAnchorHandles(canvas, faceRect, leftSocket, leftPath, Color.rgb(59, 130, 246))
            drawSocketAnchorHandles(canvas, faceRect, rightSocket, rightPath, Color.rgb(236, 72, 153))
        }
    }

    private fun drawBlankDollHeadPlaceholder(
        canvas: Canvas,
        faceRect: RectF,
        isDarkSurface: Boolean
    ) {
        val topTone = if (isDarkSurface) Color.rgb(52, 56, 66) else Color.rgb(245, 246, 250)
        val bottomTone = if (isDarkSurface) Color.rgb(40, 44, 52) else Color.rgb(232, 235, 242)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                faceRect.left,
                faceRect.top,
                faceRect.left,
                faceRect.bottom,
                topTone,
                bottomTone,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(faceRect, bgPaint)

        // Subtle center symmetry axis so placeholder eye alignment stays easy to read
        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (faceRect.width() * 0.003f).coerceAtLeast(1.2f)
            color = if (isDarkSurface) Color.argb(46, 200, 210, 228) else Color.argb(48, 120, 132, 152)
            pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
        }
        canvas.drawLine(
            faceRect.centerX(),
            faceRect.top + faceRect.height() * 0.16f,
            faceRect.centerX(),
            faceRect.bottom - faceRect.height() * 0.18f,
            axisPaint
        )
    }

    private fun drawBlankPlaceholderSocketOutlines(
        canvas: Canvas,
        faceRect: RectF,
        leftPath: Path,
        rightPath: Path,
        isDarkSurface: Boolean,
        showInteractiveGuides: Boolean
    ) {
        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (faceRect.width() * 0.0055f).coerceAtLeast(1.8f)
            color = if (isDarkSurface) Color.argb(140, 180, 192, 212) else Color.argb(135, 118, 130, 150)
        }
        canvas.drawPath(leftPath, outlinePaint)
        canvas.drawPath(rightPath, outlinePaint)

        if (showInteractiveGuides) {
            val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isDarkSurface) Color.argb(170, 188, 198, 218) else Color.argb(170, 96, 108, 128)
                textSize = (faceRect.height() * 0.036f).coerceIn(18f, 34f)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(
                "空白占位示意图 · 上传实拍娃头可自动抠眼",
                faceRect.centerX(),
                faceRect.bottom - faceRect.height() * 0.08f,
                hintPaint
            )
        }
    }

    private fun drawSocketAnchorHandles(
        canvas: Canvas,
        faceRect: RectF,
        box: EyeSocketAnchorBox,
        socketPath: Path,
        accentColor: Int
    ) {
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = accentColor
        }
        canvas.drawPath(socketPath, outline)

        val points = anchorHandlePoints(box, faceRect)
        val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = accentColor
        }
        for ((idx, pt) in points.withIndex()) {
            val r = if (idx == 0) 11f else 8.5f
            canvas.drawCircle(pt.first, pt.second, r, dotFill)
            canvas.drawCircle(pt.first, pt.second, r, dotRing)
        }
    }

    /**
     * Returns draggable socket control points in view pixels:
     * `[0]=Center, [1]=Left corner, [2]=Right corner, [3]=Top arch, [4]=Bottom arch`.
     */
    fun anchorHandlePoints(box: EyeSocketAnchorBox, faceRect: RectF): List<Pair<Float, Float>> {
        val cx = faceRect.left + box.centerX * faceRect.width()
        val cy = faceRect.top + box.centerY * faceRect.height()
        val hw = box.halfWidth * faceRect.width()
        val hh = box.halfHeight * faceRect.height()
        val rad = Math.toRadians(box.tiltDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        fun rot(dx: Float, dy: Float): Pair<Float, Float> =
            (cx + dx * cosA - dy * sinA) to (cy + dx * sinA + dy * cosA)
        return listOf(
            cx to cy,
            rot(-hw, 0f),
            rot(hw, 0f),
            rot(0f, -hh * (1f + box.upperArch * 0.5f)),
            rot(0f, hh * (1f + box.lowerArch * 0.5f))
        )
    }
}
