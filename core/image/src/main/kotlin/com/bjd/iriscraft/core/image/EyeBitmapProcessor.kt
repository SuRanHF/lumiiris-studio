package com.bjd.iriscraft.core.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import com.bjd.iriscraft.core.model.ColorAdjustment
import com.bjd.iriscraft.core.model.CuratedBjdColorVariants
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeSourceType
import com.bjd.iriscraft.core.model.OutputColorMode
import com.bjd.iriscraft.core.model.WhiteBgRemovalConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class HighlightOverlayDescriptor(
    val id: String,
    val name: String,
    val isBuiltIn: Boolean,
    val remotePngPath: String? = null
)

object HighlightOverlayProvider {
    val builtIns: List<HighlightOverlayDescriptor> = listOf(
        HighlightOverlayDescriptor("star_dual", "星星双高光", true),
        HighlightOverlayDescriptor("crescent_water", "月牙水润光", true),
        HighlightOverlayDescriptor("diamond_sparkle", "日系碎钻点光", true),
        HighlightOverlayDescriptor("soft_window", "柔雾窗影高光", true),
        HighlightOverlayDescriptor("limbal_dark", "深色美瞳锁边环", true),
        HighlightOverlayDescriptor("glass_dome", "立体玻璃球光泽", true)
    )

    fun listAll(context: Context): List<HighlightOverlayDescriptor> {
        val remoteDir = File(context.filesDir, "remote_overlays")
        val remote = remoteDir.listFiles { f -> f.extension.equals("png", ignoreCase = true) }
            ?.map { f ->
                HighlightOverlayDescriptor(
                    id = "remote_${f.nameWithoutExtension}",
                    name = f.nameWithoutExtension,
                    isBuiltIn = false,
                    remotePngPath = f.absolutePath
                )
            }.orEmpty()
        return builtIns + remote
    }

    fun drawOverlay(
        canvas: Canvas,
        overlayId: String,
        opacity: Float,
        cx: Float,
        cy: Float,
        radius: Float,
        context: Context? = null
    ) {
        val alphaInt = (opacity.coerceIn(0f, 1f) * 255).toInt()
        if (overlayId.startsWith("remote_") && context != null) {
            val file = File(context.filesDir, "remote_overlays/${overlayId.removePrefix("remote_")}.png")
            if (file.exists()) {
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                if (bmp != null) {
                    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = alphaInt }
                    val rect = android.graphics.RectF(cx - radius, cy - radius, cx + radius, cy + radius)
                    canvas.drawBitmap(bmp, null, rect, p)
                    bmp.recycle()
                    return
                }
            }
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        when (overlayId) {
            "star_dual" -> {
                paint.color = Color.argb(alphaInt, 255, 255, 255)
                canvas.drawCircle(cx - radius * 0.28f, cy - radius * 0.28f, radius * 0.13f, paint)
                canvas.drawCircle(cx + radius * 0.24f, cy + radius * 0.26f, radius * 0.06f, paint)
                // Four-point tiny sparkle
                val sx = cx - radius * 0.12f
                val sy = cy - radius * 0.36f
                val sr = radius * 0.09f
                val path = Path().apply {
                    moveTo(sx, sy - sr)
                    lineTo(sx + sr * 0.25f, sy - sr * 0.25f)
                    lineTo(sx + sr, sy)
                    lineTo(sx + sr * 0.25f, sy + sr * 0.25f)
                    lineTo(sx, sy + sr)
                    lineTo(sx - sr * 0.25f, sy + sr * 0.25f)
                    lineTo(sx - sr, sy)
                    lineTo(sx - sr * 0.25f, sy - sr * 0.25f)
                    close()
                }
                canvas.drawPath(path, paint)
            }
            "crescent_water" -> {
                paint.shader = LinearGradient(
                    cx, cy + radius * 0.1f, cx, cy + radius * 0.9f,
                    Color.argb(0, 255, 255, 255),
                    Color.argb((alphaInt * 0.65f).toInt(), 255, 255, 255),
                    Shader.TileMode.CLAMP
                )
                canvas.drawArc(
                    cx - radius * 0.68f, cy - radius * 0.45f,
                    cx + radius * 0.68f, cy + radius * 0.85f,
                    25f, 130f, false,
                    paint.apply { style = Paint.Style.STROKE; strokeWidth = radius * 0.12f; strokeCap = Paint.Cap.ROUND }
                )
                paint.shader = null
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(alphaInt, 255, 255, 255)
                canvas.drawOval(cx - radius * 0.36f, cy - radius * 0.42f, cx - radius * 0.14f, cy - radius * 0.22f, paint)
            }
            "diamond_sparkle" -> {
                paint.color = Color.argb(alphaInt, 255, 255, 255)
                val pts = listOf(
                    Triple(-0.25f, -0.32f, 0.10f),
                    Triple(-0.38f, -0.15f, 0.05f),
                    Triple(0.28f, -0.22f, 0.045f),
                    Triple(0.20f, 0.32f, 0.055f),
                    Triple(-0.18f, 0.28f, 0.035f)
                )
                for ((dx, dy, r) in pts) {
                    canvas.drawCircle(cx + radius * dx, cy + radius * dy, radius * r, paint)
                }
            }
            "soft_window" -> {
                paint.shader = RadialGradient(
                    cx - radius * 0.24f, cy - radius * 0.26f, radius * 0.42f,
                    Color.argb((alphaInt * 0.85f).toInt(), 255, 255, 255),
                    Color.argb(0, 255, 255, 255),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx - radius * 0.24f, cy - radius * 0.26f, radius * 0.42f, paint)
            }
            "limbal_dark" -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = radius * 0.11f
                paint.color = Color.argb((alphaInt * 0.55f).toInt(), 18, 22, 32)
                canvas.drawCircle(cx, cy, radius * 0.50f, paint)
            }
            "glass_dome" -> {
                paint.shader = LinearGradient(
                    cx - radius, cy - radius, cx + radius, cy + radius,
                    intArrayOf(
                        Color.argb((alphaInt * 0.5f).toInt(), 255, 255, 255),
                        Color.argb(0, 255, 255, 255),
                        Color.argb((alphaInt * 0.25f).toInt(), 220, 235, 255)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, radius * 0.96f, paint)
            }
        }
    }
}

object EyeBitmapProcessor {

    /**
     * Applies white-background removal, color matrix adjustment, circular crop, optional highlight overlay,
     * and optional CMYK print gamut soft-proofing.
     */
    fun processAssetBitmap(
        source: Bitmap,
        asset: EyeAsset,
        context: Context? = null,
        colorMode: OutputColorMode = OutputColorMode.RGB
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            error("眼珠源图已释放或尺寸无效（${source.width}×${source.height}）")
        }
        val removedBg = if (asset.whiteBgRemoval.enabled) {
            removeWhiteBackground(source, asset.whiteBgRemoval)
        } else {
            null
        }
        val working = removedBg ?: source
        try {
            val w = working.width
            val h = working.height
            val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)

            if (asset.circularCrop) {
                val path = Path().apply {
                    addOval(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
                }
                canvas.clipPath(path)
            }

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            if (!asset.colorAdjustment.isIdentity) {
                paint.colorFilter = ColorMatrixColorFilter(buildColorMatrix(asset.colorAdjustment))
            }
            canvas.drawBitmap(working, 0f, 0f, paint)

            val overlayId = asset.overlay.overlayId
            if (!overlayId.isNullOrBlank()) {
                HighlightOverlayProvider.drawOverlay(
                    canvas = canvas,
                    overlayId = overlayId,
                    opacity = asset.overlay.opacity,
                    cx = w * 0.5f,
                    cy = h * 0.5f,
                    radius = min(w, h) * 0.5f,
                    context = context
                )
            }

            if (colorMode == OutputColorMode.CMYK) {
                applyCmykSoftProofInPlace(output)
            }

            return output
        } finally {
            if (removedBg != null && removedBg !== source && !removedBg.isRecycled) {
                removedBg.recycle()
            }
        }
    }

    /**
     * Converts a single ARGB color through realistic CMYK ink-gamut soft proofing when [colorMode] is CMYK.
     */
    fun proofArgbColor(argb: Int, colorMode: OutputColorMode): Int {
        if (colorMode != OutputColorMode.CMYK) return argb
        val a = (argb ushr 24) and 0xFF
        if (a == 0) return argb
        return (a shl 24) or (proofRgbIntToCmykPreview(argb) and 0x00FFFFFF)
    }

    /**
     * In-place Coated-CMYK gamut mapping & ink dot-gain simulation on an ARGB_8888 bitmap.
     * Leaves pure white (#FFFFFF) clean and preserves alpha transparency.
     */
    fun applyCmykSoftProofInPlace(bitmap: Bitmap) {
        if (bitmap.isRecycled || !bitmap.isMutable) return
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val px = pixels[i]
            val a = (px ushr 24) and 0xFF
            if (a == 0) continue
            pixels[i] = (a shl 24) or (proofRgbIntToCmykPreview(px) and 0x00FFFFFF)
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun proofRgbIntToCmykPreview(argb: Int): Int {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f

        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val kRaw = 1f - maxC
        if (kRaw >= 0.999f) {
            // Maximum coated ink density ~94% K rather than infinite OLED pure zero
            return Color.rgb(18, 17, 20)
        }

        val inv = 1f / (1f - kRaw)
        var c = ((1f - r - kRaw) * inv).coerceIn(0f, 1f)
        var m = ((1f - g - kRaw) * inv).coerceIn(0f, 1f)
        var y = ((1f - b - kRaw) * inv).coerceIn(0f, 1f)

        // Realistic ink TAC cap & out-of-gamut fluorescent compression (Coated ISO/FOGRA style)
        val totalInk = c + m + y + kRaw
        if (totalInk > 2.95f) {
            val scale = (2.95f - kRaw).coerceAtLeast(0f) / (c + m + y).coerceAtLeast(0.001f)
            c *= scale
            m *= scale
            y *= scale
        }

        // Ink impurity cross-absorption: real Cyan carries slight M/Y reflection loss, Magenta carries slight Y,
        // suppressing neon sRGB peaks that home/shop CMYK printers cannot reproduce
        val cEff = (c * 0.92f + m * 0.05f).coerceIn(0f, 1f)
        val mEff = (m * 0.91f + c * 0.08f + y * 0.03f).coerceIn(0f, 1f)
        val yEff = (y * 0.95f + m * 0.04f).coerceIn(0f, 1f)
        val kEff = (kRaw * 0.94f).coerceIn(0f, 0.94f)

        // Slight soft gamut compression on extreme chroma
        val chroma = maxC - minC
        val gamutSoften = (1f - 0.08f * chroma * chroma).coerceIn(0.88f, 1f)

        val outR = (((1f - cEff) * (1f - kEff)) * gamutSoften + r * (1f - gamutSoften)).coerceIn(0f, 1f)
        val outG = (((1f - mEff) * (1f - kEff)) * gamutSoften + g * (1f - gamutSoften)).coerceIn(0f, 1f)
        val outB = (((1f - yEff) * (1f - kEff)) * gamutSoften + b * (1f - gamutSoften)).coerceIn(0f, 1f)

        // Keep pure paper white crisp (#FFFFFF -> #FFFFFF)
        val nr = ((outR * 255f) + 0.5f).toInt().coerceIn(0, 255)
        val ng = ((outG * 255f) + 0.5f).toInt().coerceIn(0, 255)
        val nb = ((outB * 255f) + 0.5f).toInt().coerceIn(0, 255)
        return Color.rgb(nr, ng, nb)
    }

    /**
     * Generates N multi-colorway variants from one base eye design ("一稿多色裂变").
     */
    suspend fun generateColorVariants(
        baseAsset: EyeAsset,
        outputDir: File,
        useCuratedPalette: Boolean,
        customCount: Int = 6
    ): List<EyeAsset> = withContext(Dispatchers.IO) {
        val baseBitmap = BitmapFactory.decodeFile(baseAsset.localBitmapPath) ?: return@withContext emptyList()
        val rightBitmap = baseAsset.pairedRightBitmapPath?.let { BitmapFactory.decodeFile(it) }
        val specs = if (useCuratedPalette) {
            CuratedBjdColorVariants.presets.take(customCount.coerceIn(1, CuratedBjdColorVariants.presets.size))
        } else {
            val count = customCount.coerceIn(2, 12)
            (0 until count).map { idx ->
                val hue = ((360f / count) * idx).let { if (it > 180f) it - 360f else it }
                com.bjd.iriscraft.core.model.ColorVariantPreset(
                    name = "色号 ${idx + 1}",
                    hueShiftDeg = hue,
                    saturation = 1.05f,
                    brightness = 0f
                )
            }
        }

        val results = mutableListOf<EyeAsset>()
        outputDir.mkdirs()

        specs.forEachIndexed { idx, preset ->
            val adj = ColorAdjustment(
                hueShiftDeg = preset.hueShiftDeg,
                saturation = preset.saturation,
                brightness = preset.brightness,
                contrast = baseAsset.colorAdjustment.contrast
            )
            val variantAsset = baseAsset.copy(
                id = "var_${UUID.randomUUID().toString().take(8)}",
                name = "${baseAsset.name} · ${preset.name}",
                code = "#V${idx + 1}",
                sourceType = EyeSourceType.DERIVED_COLOR_VARIANT,
                psdGroupId = baseAsset.psdGroupId ?: baseAsset.id,
                colorAdjustment = adj
            )
            val rendered = processAssetBitmap(baseBitmap, variantAsset)
            val outFile = File(outputDir, "${variantAsset.id}.png")
            ImageImportHelper.saveBitmapAsPng(rendered, outFile)
            rendered.recycle()

            val rightPath = if (rightBitmap != null) {
                val renderedR = processAssetBitmap(rightBitmap, variantAsset)
                val outFileR = File(outputDir, "${variantAsset.id}_r.png")
                ImageImportHelper.saveBitmapAsPng(renderedR, outFileR)
                renderedR.recycle()
                outFileR.absolutePath
            } else {
                null
            }

            // Store clean baked PNG with identity ColorAdjustment so downstream doesn't double-apply
            results += variantAsset.copy(
                localBitmapPath = outFile.absolutePath,
                pairedRightBitmapPath = rightPath,
                colorAdjustment = ColorAdjustment()
            )
        }

        baseBitmap.recycle()
        rightBitmap?.recycle()
        results
    }

    fun removeWhiteBackground(source: Bitmap, config: WhiteBgRemovalConfig): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val thresh = (config.threshold.coerceIn(0.5f, 0.99f) * 255f)
        val featherRange = max(8f, config.feather.coerceIn(0.01f, 0.35f) * 255f)

        for (i in pixels.indices) {
            val px = pixels[i]
            val a = (px ushr 24) and 0xFF
            if (a == 0) continue
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF

            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val chroma = (maxC - minC).toFloat()

            // Pure white / neutral light background has high luminance and low saturation/chroma
            val whitenessScore = luma - chroma * 1.15f
            if (whitenessScore >= thresh) {
                pixels[i] = (px and 0x00FFFFFF)
            } else if (whitenessScore >= thresh - featherRange) {
                val factor = ((thresh - whitenessScore) / featherRange).coerceIn(0f, 1f)
                val newA = (a * factor).toInt()
                pixels[i] = (newA shl 24) or (px and 0x00FFFFFF)
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    fun buildColorMatrix(adj: ColorAdjustment): ColorMatrix {
        val matrix = ColorMatrix()

        // 1. Hue rotation
        if (adj.hueShiftDeg != 0f) {
            val rad = Math.toRadians(adj.hueShiftDeg.toDouble())
            val cosVal = cos(rad).toFloat()
            val sinVal = sin(rad).toFloat()
            val lumR = 0.213f
            val lumG = 0.715f
            val lumB = 0.072f
            val hueMat = floatArrayOf(
                lumR + cosVal * (1 - lumR) + sinVal * (-lumR),
                lumG + cosVal * (-lumG) + sinVal * (-lumG),
                lumB + cosVal * (-lumB) + sinVal * (1 - lumB), 0f, 0f,

                lumR + cosVal * (-lumR) + sinVal * 0.143f,
                lumG + cosVal * (1 - lumG) + sinVal * 0.140f,
                lumB + cosVal * (-lumB) + sinVal * (-0.283f), 0f, 0f,

                lumR + cosVal * (-lumR) + sinVal * (-(1 - lumR)),
                lumG + cosVal * (-lumG) + sinVal * lumG,
                lumB + cosVal * (1 - lumB) + sinVal * lumB, 0f, 0f,

                0f, 0f, 0f, 1f, 0f
            )
            matrix.postConcat(ColorMatrix(hueMat))
        }

        // 2. Saturation
        if (adj.saturation != 1f) {
            val satMat = ColorMatrix()
            satMat.setSaturation(adj.saturation.coerceIn(0f, 2.5f))
            matrix.postConcat(satMat)
        }

        // 3. Contrast & Brightness
        val c = adj.contrast.coerceIn(0.2f, 2.5f)
        val bOffset = (adj.brightness.coerceIn(-1f, 1f) * 255f) + 128f * (1f - c)
        if (c != 1f || adj.brightness != 0f) {
            val bcMat = ColorMatrix(
                floatArrayOf(
                    c, 0f, 0f, 0f, bOffset,
                    0f, c, 0f, 0f, bOffset,
                    0f, 0f, c, 0f, bOffset,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            matrix.postConcat(bcMat)
        }

        return matrix
    }
}
