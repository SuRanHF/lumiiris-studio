package com.bjd.iriscraft.core.image

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import com.bjd.iriscraft.core.model.CutLineStyle
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPage
import com.bjd.iriscraft.core.model.LayoutPlan
import com.bjd.iriscraft.core.model.OutputColorMode
import com.bjd.iriscraft.core.model.ShowcaseConfig
import com.bjd.iriscraft.core.model.ShowcasePlan
import com.bjd.iriscraft.core.model.ShowcaseTemplateStyle
import com.bjd.iriscraft.core.model.UnitConverter
import com.bjd.iriscraft.core.model.WatermarkPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Renders print pages and showcase charts into lossless PNG, exact-mm PDF, or System Print Manager.
 */
object SheetExporter {

    suspend fun exportPrintPng(
        context: Context,
        page: LayoutPage,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig,
        outputFile: File,
        includeIrisGuide: Boolean = false
    ): File = withContext(Dispatchers.IO) {
        val safeDpi = config.dpi.coerceIn(72, 1200)
        var pxW = UnitConverter.mmToPx(page.widthMm, safeDpi).coerceAtLeast(100)
        var pxH = UnitConverter.mmToPx(page.heightMm, safeDpi).coerceAtLeast(100)

        // Memory-aware resolution cap: up to 150 MP (full A4 @ 1200 DPI = 9921 x 14031 px) when RAM allows
        val maxPixels = computeSafeMaxExportPixels(context)
        val totalPixels = pxW.toDouble() * pxH.toDouble()
        var effectiveDpi = if (totalPixels > maxPixels) {
            val scale = kotlin.math.sqrt(maxPixels / totalPixels).toFloat()
            pxW = (pxW * scale).roundToInt().coerceAtLeast(100)
            pxH = (pxH * scale).roundToInt().coerceAtLeast(100)
            (safeDpi * scale).roundToInt().coerceAtLeast(72)
        } else {
            safeDpi
        }

        val bitmap: Bitmap = try {
            Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            System.gc()
            pxW = (pxW * 0.72f).roundToInt().coerceAtLeast(100)
            pxH = (pxH * 0.72f).roundToInt().coerceAtLeast(100)
            effectiveDpi = (effectiveDpi * 0.72f).roundToInt().coerceAtLeast(72)
            Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
        }
        val canvas = Canvas(bitmap)
        drawPrintPageOnCanvas(
            context = context,
            canvas = canvas,
            page = page,
            assetsById = assetsById,
            config = config,
            pxPerMm = effectiveDpi / 25.4f,
            includeIrisGuide = includeIrisGuide,
            bitmapRenderDpi = effectiveDpi
        )

        outputFile.parentFile?.mkdirs()
        FileOutputStream(outputFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        bitmap.recycle()
        outputFile
    }

    private fun computeSafeMaxExportPixels(context: Context): Double {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching 85_000_000.0
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            when {
                mi.availMem >= 2_200_000_000L -> 150_000_000.0 // Supports full A4 @ 1200 DPI (9921x14031 ~139.2 MP)
                mi.availMem >= 1_200_000_000L -> 95_000_000.0  // ~A4 @ 990 DPI
                else -> 60_000_000.0                           // ~A4 @ 790 DPI
            }
        }.getOrDefault(85_000_000.0)
    }

    suspend fun exportPrintPdf(
        context: Context,
        plan: LayoutPlan,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig,
        outputFile: File,
        includeIrisGuide: Boolean = false
    ): File = withContext(Dispatchers.IO) {
        val pdf = PdfDocument()
        try {
            val ptPerMm = 72f / 25.4f
            for (page in plan.pages) {
                val ptW = UnitConverter.mmToPt(page.widthMm).roundToInt().coerceAtLeast(72)
                val ptH = UnitConverter.mmToPt(page.heightMm).roundToInt().coerceAtLeast(72)
                val pageInfo = PdfDocument.PageInfo.Builder(ptW, ptH, page.pageIndex + 1).create()
                val pdfPage = pdf.startPage(pageInfo)
                drawPrintPageOnCanvas(
                    context = context,
                    canvas = pdfPage.canvas,
                    page = page,
                    assetsById = assetsById,
                    config = config,
                    pxPerMm = ptPerMm,
                    includeIrisGuide = includeIrisGuide,
                    bitmapRenderDpi = config.dpi.coerceIn(300, 1200)
                )
                pdf.finishPage(pdfPage)
            }
            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile).use { fos ->
                pdf.writeTo(fos)
            }
        } finally {
            pdf.close()
        }
        outputFile
    }

    fun printWithSystemManager(
        activityContext: Context,
        jobName: String,
        plan: LayoutPlan,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig
    ) {
        val printManager = activityContext.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder(jobName)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO)
                    .setPageCount(plan.pages.size)
                    .build()
                callback.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback
            ) {
                val pdf = PdfDocument()
                try {
                    val ptPerMm = 72f / 25.4f
                    for (page in plan.pages) {
                        if (cancellationSignal?.isCanceled == true) {
                            callback.onWriteCancelled()
                            pdf.close()
                            return
                        }
                        val ptW = UnitConverter.mmToPt(page.widthMm).roundToInt().coerceAtLeast(72)
                        val ptH = UnitConverter.mmToPt(page.heightMm).roundToInt().coerceAtLeast(72)
                        val info = PdfDocument.PageInfo.Builder(ptW, ptH, page.pageIndex + 1).create()
                        val pdfPage = pdf.startPage(info)
                        drawPrintPageOnCanvas(
                            context = activityContext,
                            canvas = pdfPage.canvas,
                            page = page,
                            assetsById = assetsById,
                            config = config,
                            pxPerMm = ptPerMm,
                            includeIrisGuide = false,
                            bitmapRenderDpi = config.dpi.coerceIn(300, 1200)
                        )
                        pdf.finishPage(pdfPage)
                    }
                    FileOutputStream(destination.fileDescriptor).use { fos ->
                        pdf.writeTo(fos)
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (t: Throwable) {
                    callback.onWriteFailed(t.message ?: "打印输出失败")
                } finally {
                    pdf.close()
                }
            }
        }
        printManager.print(jobName, adapter, PrintAttributes.Builder().build())
    }

    suspend fun exportShowcasePng(
        context: Context,
        plan: ShowcasePlan,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig,
        outputFile: File
    ): File = withContext(Dispatchers.IO) {
        val sc = config.showcaseConfig
        val w = plan.widthPx
        val h = plan.heightPx
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val bgArgb = EyeBitmapProcessor.proofArgbColor(sc.backgroundColorArgb, config.colorMode)
        val cardArgb = EyeBitmapProcessor.proofArgbColor(sc.cardColorArgb, config.colorMode)

        // Background
        canvas.drawColor(bgArgb)

        val headerH = w * 0.14f
        val padding = w * 0.04f
        val gap = w * 0.025f
        val cols = plan.columns.coerceAtLeast(1)
        val cardW = (w - padding * 2f - gap * (cols - 1)) / cols.toFloat()
        val cardH = when (sc.templateStyle) {
            ShowcaseTemplateStyle.DETAIL_LONG -> cardW * 0.56f
            ShowcaseTemplateStyle.COLOR_CHART -> cardW * 1.26f
            ShowcaseTemplateStyle.GRID_CARD -> cardW * 1.18f
        }
        val cornerPx = sc.cornerRadiusMm * (w / 140f)

        // Title & Subtitle
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = contrastTextColor(bgArgb)
            textSize = w * 0.036f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adjustAlpha(contrastTextColor(bgArgb), 0.65f)
            textSize = w * 0.019f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(sc.headerTitle, w * 0.5f, headerH * 0.48f, titlePaint)
        if (sc.subtitle.isNotBlank()) {
            canvas.drawText(sc.subtitle, w * 0.5f, headerH * 0.74f, subPaint)
        }

        // Processed bitmap cache
        val processedCache = HashMap<String, Bitmap>()
        val resampledCache = HashMap<String, Bitmap>()
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardArgb }
        if (sc.shadowEnabled) {
            cardPaint.setShadowLayer(w * 0.012f, 0f, w * 0.005f, Color.argb(38, 0, 0, 0))
        }

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = contrastTextColor(cardArgb)
            textSize = cardW * 0.085f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adjustAlpha(contrastTextColor(cardArgb), 0.6f)
            textSize = cardW * 0.068f
            textAlign = Paint.Align.CENTER
        }
        val cardBmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

        for (card in plan.cards) {
            val left = padding + card.col * (cardW + gap)
            val top = headerH + padding * 0.5f + card.row * (cardH + gap)
            val rect = RectF(left, top, left + cardW, top + cardH)
            canvas.drawRoundRect(rect, cornerPx, cornerPx, cardPaint)

            val asset = assetsById[card.assetId] ?: continue
            val bmp = processedCache.getOrPut(asset.id) {
                val raw = BitmapFactory.decodeFile(asset.localBitmapPath)
                if (raw != null) {
                    EyeBitmapProcessor.processAssetBitmap(raw, asset, context, config.colorMode)
                        .also { raw.recycle() }
                } else {
                    Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                }
            }

            if (sc.templateStyle == ShowcaseTemplateStyle.DETAIL_LONG) {
                val eyeBox = cardH * 0.74f
                val eyeCx = left + cardW * 0.06f + eyeBox * 0.5f
                val eyeCy = top + cardH * 0.5f
                val dstRect = fitAspectRect(bmp.width, bmp.height, eyeCx, eyeCy, eyeBox)
                val targetW = dstRect.width().roundToInt().coerceAtLeast(16)
                val targetH = dstRect.height().roundToInt().coerceAtLeast(16)
                val crispBmp = getOrBuildResampled(bmp, "${asset.id}_${targetW}x${targetH}", targetW, targetH, resampledCache)
                canvas.drawBitmap(crispBmp, null, dstRect, cardBmpPaint)

                val tx = left + cardW * 0.06f + eyeBox + cardW * 0.06f
                labelPaint.textAlign = Paint.Align.LEFT
                badgePaint.textAlign = Paint.Align.LEFT
                canvas.drawText("${card.code}  ${card.name}", tx, top + cardH * 0.44f, labelPaint)
                if (sc.showSizeBadge) {
                    canvas.drawText("规格参考: ${card.sizeLabel}  ·  虹膜比 ${(asset.irisRatio * 100).roundToInt()}%", tx, top + cardH * 0.64f, badgePaint)
                }
            } else {
                val eyeBox = min(cardW, cardH) * 0.64f
                val eyeCx = left + cardW * 0.5f
                val eyeCy = top + cardH * 0.09f + eyeBox * 0.5f
                val dstRect = fitAspectRect(bmp.width, bmp.height, eyeCx, eyeCy, eyeBox)
                val targetW = dstRect.width().roundToInt().coerceAtLeast(16)
                val targetH = dstRect.height().roundToInt().coerceAtLeast(16)
                val crispBmp = getOrBuildResampled(bmp, "${asset.id}_${targetW}x${targetH}", targetW, targetH, resampledCache)
                canvas.drawBitmap(crispBmp, null, dstRect, cardBmpPaint)

                labelPaint.textAlign = Paint.Align.CENTER
                badgePaint.textAlign = Paint.Align.CENTER
                val titleStr = buildString {
                    if (sc.showItemCode && card.code.isNotBlank()) append("${card.code} ")
                    append(card.name)
                }
                canvas.drawText(titleStr.take(14), left + cardW * 0.5f, top + cardH * 0.82f, labelPaint)
                if (sc.showSizeBadge) {
                    canvas.drawText(card.sizeLabel, left + cardW * 0.5f, top + cardH * 0.93f, badgePaint)
                }
            }
        }

        // Custom text & logo watermark with adjustable density / scale / angle
        if (sc.watermarkEnabled) {
            drawWatermarkOverlay(
                canvas = canvas,
                widthPx = w.toFloat(),
                heightPx = h.toFloat(),
                sc = sc,
                referenceBgArgb = bgArgb,
                paddingPx = padding
            )
        }

        resampledCache.values.forEach { if (it !in processedCache.values && !it.isRecycled) it.recycle() }
        processedCache.values.forEach { if (!it.isRecycled) it.recycle() }
        outputFile.parentFile?.mkdirs()
        FileOutputStream(outputFile).use { fos -> out.compress(Bitmap.CompressFormat.PNG, 100, fos) }
        out.recycle()
        outputFile
    }

    private fun drawPrintPageOnCanvas(
        context: Context,
        canvas: Canvas,
        page: LayoutPage,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig,
        pxPerMm: Float,
        includeIrisGuide: Boolean,
        bitmapRenderDpi: Int = config.dpi
    ) {
        val bgColor = EyeBitmapProcessor.proofArgbColor(config.backgroundColorArgb, config.colorMode)
        if ((bgColor ushr 24) != 0) {
            canvas.drawColor(bgColor)
        }

        val processedCache = HashMap<String, Bitmap>()
        val resampledCache = HashMap<String, Bitmap>()
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

        val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = EyeBitmapProcessor.proofArgbColor(config.guides.cutCircleColorArgb, config.colorMode)
            strokeWidth = max(0.6f, config.guides.cutCircleStrokeMm * pxPerMm)
            if (config.guides.cutCircleStyle == CutLineStyle.DASHED) {
                val dash = 1.6f * pxPerMm
                pathEffect = DashPathEffect(floatArrayOf(dash, dash * 0.8f), 0f)
            }
        }

        val irisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = EyeBitmapProcessor.proofArgbColor(config.guides.irisGuideColorArgb, config.colorMode)
            strokeWidth = max(0.5f, 0.16f * pxPerMm)
            pathEffect = DashPathEffect(floatArrayOf(1.1f * pxPerMm, 1.1f * pxPerMm), 0f)
        }

        val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = EyeBitmapProcessor.proofArgbColor(config.guides.cutCircleColorArgb, config.colorMode)
            strokeWidth = max(0.5f, 0.14f * pxPerMm)
        }

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = if ((bgColor ushr 24) == 0) Color.DKGRAY else contrastTextColor(bgColor)
            textSize = max(5f, (config.guides.labelFontSizePt / 2.8346f) * pxPerMm)
            textAlign = Paint.Align.CENTER
        }

        val targetPxPerMm = max(pxPerMm, bitmapRenderDpi.coerceIn(150, 1200) / 25.4f)

        for (item in page.items) {
            if (item.deleted) continue
            val asset = assetsById[item.assetId] ?: continue
            val useRight = item.isRightEyeInPair && asset.isPairedAsset
            val cacheKey = if (useRight) "${asset.id}_R" else "${asset.id}_L"

            val bmp = processedCache.getOrPut(cacheKey) {
                val raw = BitmapFactory.decodeFile(asset.bitmapPathFor(item.isRightEyeInPair))
                if (raw != null) {
                    EyeBitmapProcessor.processAssetBitmap(raw, asset, context, config.colorMode)
                        .also { raw.recycle() }
                } else {
                    Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                }
            }

            val cx = item.effectiveCenterXMm * pxPerMm
            val cy = item.effectiveCenterYMm * pxPerMm
            val wPx = item.printedWidthMm * pxPerMm
            val hPx = item.printedHeightMm * pxPerMm
            val bleedPx = config.guides.bleedMm.coerceAtLeast(0f) * pxPerMm

            val targetW = ((item.printedWidthMm + config.guides.bleedMm.coerceAtLeast(0f) * 2f) * targetPxPerMm)
                .roundToInt().coerceIn(32, 4096)
            val targetH = ((item.printedHeightMm + config.guides.bleedMm.coerceAtLeast(0f) * 2f) * targetPxPerMm)
                .roundToInt().coerceIn(32, 4096)
            val drawBmp = getOrBuildResampled(
                src = bmp,
                cacheKey = "${cacheKey}_${targetW}x${targetH}",
                targetW = targetW,
                targetH = targetH,
                cache = resampledCache
            )

            canvas.save()
            canvas.translate(cx, cy)
            if (item.rotationDeg != 0f) canvas.rotate(item.rotationDeg)
            if (item.mirrorHorizontal) canvas.scale(-1f, 1f)

            val drawRect = RectF(
                -(wPx * 0.5f + bleedPx),
                -(hPx * 0.5f + bleedPx),
                (wPx * 0.5f + bleedPx),
                (hPx * 0.5f + bleedPx)
            )
            canvas.drawBitmap(drawBmp, null, drawRect, bitmapPaint)
            canvas.restore()

            if (config.guides.cutCircleEnabled) {
                canvas.drawOval(RectF(cx - wPx * 0.5f, cy - hPx * 0.5f, cx + wPx * 0.5f, cy + hPx * 0.5f), cutPaint)
            }

            if (includeIrisGuide && config.guides.irisGuideEnabled) {
                val iw = wPx * item.irisRatio
                val ih = hPx * item.irisRatio
                canvas.drawOval(RectF(cx - iw * 0.5f, cy - ih * 0.5f, cx + iw * 0.5f, cy + ih * 0.5f), irisPaint)
            }

            if (config.guides.crosshairEnabled) {
                val arm = min(wPx, hPx) * 0.14f
                canvas.drawLine(cx - arm, cy, cx + arm, cy, crossPaint)
                canvas.drawLine(cx, cy - arm, cx, cy + arm, crossPaint)
            }

            if (config.guides.labelEnabled && item.label.isNotBlank()) {
                val labelY = cy + hPx * 0.5f + bleedPx + 2.4f * pxPerMm
                canvas.drawText(item.label, cx, labelY, labelPaint)
            }
        }

        if (config.guides.colorCalibrationBarEnabled) {
            drawCalibrationBar(
                canvas = canvas,
                paperW = page.widthMm,
                paperH = page.heightMm,
                marginBottom = config.margins.bottom,
                pxPerMm = pxPerMm,
                colorMode = config.colorMode
            )
        }

        if (config.guides.applyShowcaseWatermark && config.showcaseConfig.watermarkEnabled) {
            val canvasW = page.widthMm * pxPerMm
            val canvasH = page.heightMm * pxPerMm
            drawWatermarkOverlay(
                canvas = canvas,
                widthPx = canvasW,
                heightPx = canvasH,
                sc = config.showcaseConfig,
                referenceBgArgb = if ((bgColor ushr 24) == 0) Color.WHITE else bgColor,
                paddingPx = canvasW * 0.04f
            )
        }

        resampledCache.values.forEach { if (it !in processedCache.values && !it.isRecycled) it.recycle() }
        processedCache.values.forEach { if (!it.isRecycled) it.recycle() }
    }

    private fun fitAspectRect(srcW: Int, srcH: Int, cx: Float, cy: Float, maxBox: Float): RectF {
        val aspect = srcW.coerceAtLeast(1).toFloat() / srcH.coerceAtLeast(1).toFloat()
        val (dw, dh) = if (aspect >= 1f) {
            maxBox to (maxBox / aspect)
        } else {
            (maxBox * aspect) to maxBox
        }
        return RectF(cx - dw * 0.5f, cy - dh * 0.5f, cx + dw * 0.5f, cy + dh * 0.5f)
    }

    private fun getOrBuildResampled(
        src: Bitmap,
        cacheKey: String,
        targetW: Int,
        targetH: Int,
        cache: MutableMap<String, Bitmap>
    ): Bitmap {
        return cache.getOrPut(cacheKey) {
            resampleUltraCrisp(src, targetW, targetH)
        }
    }

    /**
     * Studio-grade resampler combining premultiplied-alpha Catmull-Rom 4x4 bicubic upscaling
     * with progressive multi-stage halving and thresholded micro-sharpening so iris detail,
     * catchlights, and curved borders render razor-sharp even under intense pinch-zoom.
     */
    private fun resampleUltraCrisp(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val tw = targetW.coerceAtLeast(8)
        val th = targetH.coerceAtLeast(8)
        if (src.width == tw && src.height == th) {
            val copy = src.copy(Bitmap.Config.ARGB_8888, true)
            applyAdaptiveUnsharpMask(copy, amount = 0.22f)
            return copy
        }

        // Upscaling or mild magnification: premultiplied Catmull-Rom bicubic + adaptive crispness
        if (tw > src.width || th > src.height) {
            val bicubic = upscaleCatmullRomPremul(src, tw, th)
            applyAdaptiveUnsharpMask(bicubic, amount = 0.36f)
            return bicubic
        }

        // Downscaling: multi-stage progressive 2x halving + micro-sharpen so highlights never look mushy
        var current = src
        var ownedCurrent = false
        while (current.width > tw * 1.85f || current.height > th * 1.85f) {
            val nextW = max(tw, (current.width * 0.5f).roundToInt())
            val nextH = max(th, (current.height * 0.5f).roundToInt())
            val next = Bitmap.createScaledBitmap(current, nextW, nextH, true)
            if (ownedCurrent && current !== src) {
                current.recycle()
            }
            current = next
            ownedCurrent = true
        }
        val finalBmp = if (current.width == tw && current.height == th) {
            current.copy(Bitmap.Config.ARGB_8888, true).also {
                if (ownedCurrent && current !== src) current.recycle()
            }
        } else {
            Bitmap.createScaledBitmap(current, tw, th, true).also {
                if (ownedCurrent && current !== src) current.recycle()
            }
        }
        applyAdaptiveUnsharpMask(finalBmp, amount = 0.28f)
        return finalBmp
    }

    private fun upscaleCatmullRomPremul(src: Bitmap, dstW: Int, dstH: Int): Bitmap {
        val srcW = src.width
        val srcH = src.height
        if (srcW < 2 || srcH < 2 || dstW > 2400 || dstH > 2400) {
            return Bitmap.createScaledBitmap(src, dstW, dstH, true)
        }
        val inPx = IntArray(srcW * srcH)
        src.getPixels(inPx, 0, srcW, 0, 0, srcW, srcH)

        // Premultiply source into float channels per row for halo-free Catmull-Rom horizontal pass
        val tmpA = FloatArray(dstW * srcH)
        val tmpR = FloatArray(dstW * srcH)
        val tmpG = FloatArray(dstW * srcH)
        val tmpB = FloatArray(dstW * srcH)

        val xMapIdx = IntArray(dstW)
        val xWeights = FloatArray(dstW * 4)
        val xScale = (srcW - 1f) / max(1, dstW - 1).toFloat()
        for (x in 0 until dstW) {
            val gx = x * xScale
            val ix = gx.toInt().coerceIn(0, srcW - 1)
            val t = gx - ix
            val t2 = t * t
            val t3 = t2 * t
            xMapIdx[x] = ix
            val base = x * 4
            xWeights[base] = -0.5f * t + t2 - 0.5f * t3
            xWeights[base + 1] = 1f - 2.5f * t2 + 1.5f * t3
            xWeights[base + 2] = 0.5f * t + 2f * t2 - 1.5f * t3
            xWeights[base + 3] = -0.5f * t2 + 0.5f * t3
        }

        val rowPA = FloatArray(srcW)
        val rowPR = FloatArray(srcW)
        val rowPG = FloatArray(srcW)
        val rowPB = FloatArray(srcW)

        for (y in 0 until srcH) {
            val rowStart = y * srcW
            for (sx in 0 until srcW) {
                val p = inPx[rowStart + sx]
                val a = ((p ushr 24) and 0xFF).toFloat()
                val af = a / 255f
                rowPA[sx] = a
                rowPR[sx] = ((p ushr 16) and 0xFF) * af
                rowPG[sx] = ((p ushr 8) and 0xFF) * af
                rowPB[sx] = (p and 0xFF) * af
            }
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val ix = xMapIdx[x]
                val x0 = (ix - 1).coerceIn(0, srcW - 1)
                val x1 = ix.coerceIn(0, srcW - 1)
                val x2 = (ix + 1).coerceIn(0, srcW - 1)
                val x3 = (ix + 2).coerceIn(0, srcW - 1)
                val wb = x * 4
                val w0 = xWeights[wb]
                val w1 = xWeights[wb + 1]
                val w2 = xWeights[wb + 2]
                val w3 = xWeights[wb + 3]
                val outIdx = dstRow + x
                tmpA[outIdx] = (rowPA[x0] * w0 + rowPA[x1] * w1 + rowPA[x2] * w2 + rowPA[x3] * w3).coerceIn(0f, 255f)
                tmpR[outIdx] = (rowPR[x0] * w0 + rowPR[x1] * w1 + rowPR[x2] * w2 + rowPR[x3] * w3).coerceIn(0f, 255f)
                tmpG[outIdx] = (rowPG[x0] * w0 + rowPG[x1] * w1 + rowPG[x2] * w2 + rowPG[x3] * w3).coerceIn(0f, 255f)
                tmpB[outIdx] = (rowPB[x0] * w0 + rowPB[x1] * w1 + rowPB[x2] * w2 + rowPB[x3] * w3).coerceIn(0f, 255f)
            }
        }

        val outPx = IntArray(dstW * dstH)
        val yScale = (srcH - 1f) / max(1, dstH - 1).toFloat()
        for (y in 0 until dstH) {
            val gy = y * yScale
            val iy = gy.toInt().coerceIn(0, srcH - 1)
            val t = gy - iy
            val t2 = t * t
            val t3 = t2 * t
            val w0 = -0.5f * t + t2 - 0.5f * t3
            val w1 = 1f - 2.5f * t2 + 1.5f * t3
            val w2 = 0.5f * t + 2f * t2 - 1.5f * t3
            val w3 = -0.5f * t2 + 0.5f * t3

            val r0 = (iy - 1).coerceIn(0, srcH - 1) * dstW
            val r1 = iy.coerceIn(0, srcH - 1) * dstW
            val r2 = (iy + 1).coerceIn(0, srcH - 1) * dstW
            val r3 = (iy + 2).coerceIn(0, srcH - 1) * dstW
            val outRow = y * dstW

            for (x in 0 until dstW) {
                val aVal = (tmpA[r0 + x] * w0 + tmpA[r1 + x] * w1 + tmpA[r2 + x] * w2 + tmpA[r3 + x] * w3).coerceIn(0f, 255f)
                val aInt = (aVal + 0.5f).toInt().coerceIn(0, 255)
                if (aInt == 0) {
                    outPx[outRow + x] = 0
                } else {
                    val pr = (tmpR[r0 + x] * w0 + tmpR[r1 + x] * w1 + tmpR[r2 + x] * w2 + tmpR[r3 + x] * w3).coerceIn(0f, aVal)
                    val pg = (tmpG[r0 + x] * w0 + tmpG[r1 + x] * w1 + tmpG[r2 + x] * w2 + tmpG[r3 + x] * w3).coerceIn(0f, aVal)
                    val pb = (tmpB[r0 + x] * w0 + tmpB[r1 + x] * w1 + tmpB[r2 + x] * w2 + tmpB[r3 + x] * w3).coerceIn(0f, aVal)
                    val invA = 255f / aVal.coerceAtLeast(1f)
                    val rInt = (pr * invA + 0.5f).toInt().coerceIn(0, 255)
                    val gInt = (pg * invA + 0.5f).toInt().coerceIn(0, 255)
                    val bInt = (pb * invA + 0.5f).toInt().coerceIn(0, 255)
                    outPx[outRow + x] = (aInt shl 24) or (rInt shl 16) or (gInt shl 8) or bInt
                }
            }
        }
        return Bitmap.createBitmap(outPx, dstW, dstH, Bitmap.Config.ARGB_8888)
    }

    /**
     * Edge-aware micro-sharpening (Unsharp Mask) skipping transparent pixels so semi-transparent
     * circle boundaries never halo while inner iris details gain vector-like crisp edge contrast.
     */
    private fun applyAdaptiveUnsharpMask(bitmap: Bitmap, amount: Float) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 6 || h < 6) return
        val src = IntArray(w * h)
        val dst = src.clone()
        bitmap.getPixels(src, 0, w, 0, 0, w, h)

        val diffThresh = 5f
        val maxDelta = 30f
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = src[idx]
                val a = (c ushr 24) and 0xFF
                if (a < 32) continue

                var sumR = 0
                var sumG = 0
                var sumB = 0
                var count = 0
                for (dy in -1..1) {
                    val nr = (y + dy) * w
                    for (dx in -1..1) {
                        val np = src[nr + x + dx]
                        val na = (np ushr 24) and 0xFF
                        if (na >= 32) {
                            sumR += (np ushr 16) and 0xFF
                            sumG += (np ushr 8) and 0xFF
                            sumB += np and 0xFF
                            count++
                        }
                    }
                }
                if (count < 4) continue

                val avgR = sumR.toFloat() / count
                val avgG = sumG.toFloat() / count
                val avgB = sumB.toFloat() / count
                val cr = ((c ushr 16) and 0xFF).toFloat()
                val cg = ((c ushr 8) and 0xFF).toFloat()
                val cb = (c and 0xFF).toFloat()

                fun sharpenCh(ch: Float, blur: Float): Int {
                    val d = ch - blur
                    if (kotlin.math.abs(d) < diffThresh) return ch.roundToInt().coerceIn(0, 255)
                    val boost = (d * amount).coerceIn(-maxDelta, maxDelta)
                    return (ch + boost).roundToInt().coerceIn(0, 255)
                }

                dst[idx] = (a shl 24) or
                    (sharpenCh(cr, avgR) shl 16) or
                    (sharpenCh(cg, avgG) shl 8) or
                    sharpenCh(cb, avgB)
            }
        }
        bitmap.setPixels(dst, 0, w, 0, 0, w, h)
    }

    private fun drawWatermarkOverlay(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        sc: ShowcaseConfig,
        referenceBgArgb: Int,
        paddingPx: Float
    ) {
        val wmOpacity = sc.watermarkOpacity.coerceIn(0.05f, 0.92f)
        val wmScale = sc.watermarkScale.coerceIn(0.5f, 2.5f)
        val wmText = sc.watermarkText.trim()
        val wmImage = sc.watermarkCustomImagePath?.takeIf { it.isNotBlank() }?.let { path ->
            runCatching { File(path).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) } }.getOrNull()
        }

        if (wmText.isBlank() && wmImage == null) return

        val wmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adjustAlpha(contrastTextColor(referenceBgArgb), wmOpacity)
            textSize = widthPx * 0.022f * wmScale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (wmOpacity * 255f).roundToInt().coerceIn(8, 255)
        }

        val lines = if (wmText.isBlank()) emptyList() else wmText.lines().filter { it.isNotBlank() }
        val lineHeight = wmPaint.textSize * 1.24f
        val textW = lines.maxOfOrNull { wmPaint.measureText(it) } ?: 0f
        val textH = lines.size * lineHeight

        val logoH = if (wmImage != null) widthPx * 0.055f * wmScale else 0f
        val logoW = if (wmImage != null) logoH * (wmImage.width.coerceAtLeast(1).toFloat() / wmImage.height.coerceAtLeast(1).toFloat()) else 0f
        val stampW = max(textW, logoW).coerceAtLeast(widthPx * 0.06f)
        val stampH = logoH + (if (logoH > 0f && textH > 0f) lineHeight * 0.25f else 0f) + textH

        fun drawSingleStamp(cx: Float, cy: Float, align: Paint.Align) {
            wmPaint.textAlign = align
            var curTop = cy - stampH * 0.5f
            if (wmImage != null) {
                val left = when (align) {
                    Paint.Align.RIGHT -> cx - logoW
                    Paint.Align.LEFT -> cx
                    else -> cx - logoW * 0.5f
                }
                canvas.drawBitmap(wmImage, null, RectF(left, curTop, left + logoW, curTop + logoH), imgPaint)
                curTop += logoH + lineHeight * 0.25f
            }
            var baseline = curTop + wmPaint.textSize * 0.9f
            for (line in lines) {
                canvas.drawText(line, cx, baseline, wmPaint)
                baseline += lineHeight
            }
        }

        try {
            when (sc.watermarkPosition) {
                WatermarkPosition.BOTTOM_RIGHT -> {
                    val cx = widthPx - paddingPx
                    val cy = heightPx - paddingPx * 0.65f - stampH * 0.35f
                    drawSingleStamp(cx, cy, Paint.Align.RIGHT)
                }
                WatermarkPosition.BOTTOM_CENTER -> {
                    val cx = widthPx * 0.5f
                    val cy = heightPx - paddingPx * 0.65f - stampH * 0.35f
                    drawSingleStamp(cx, cy, Paint.Align.CENTER)
                }
                WatermarkPosition.TILED -> {
                    val density = sc.watermarkDensity.coerceIn(0.4f, 2.6f)
                    val angle = sc.watermarkAngleDeg.coerceIn(-65f, 65f)
                    val stepX = max(stampW + widthPx * 0.05f, (widthPx * 0.36f) / density)
                    val stepY = max(stampH + heightPx * 0.04f, stepX * 0.72f)
                    canvas.save()
                    canvas.rotate(angle, widthPx * 0.5f, heightPx * 0.5f)
                    val bound = max(widthPx, heightPx) * 1.45f
                    var row = 0
                    var y = -bound * 0.45f
                    while (y < bound * 1.35f) {
                        val rowOffset = if (row % 2 == 1) stepX * 0.5f else 0f
                        var x = -bound * 0.45f + rowOffset
                        while (x < bound * 1.35f) {
                            drawSingleStamp(x, y, Paint.Align.CENTER)
                            x += stepX
                        }
                        y += stepY
                        row++
                    }
                    canvas.restore()
                }
            }
        } finally {
            if (wmImage != null && !wmImage.isRecycled) {
                wmImage.recycle()
            }
        }
    }

    private fun drawCalibrationBar(
        canvas: Canvas,
        paperW: Float,
        paperH: Float,
        marginBottom: Float,
        pxPerMm: Float,
        colorMode: OutputColorMode
    ) {
        val barH = (marginBottom.coerceAtLeast(4f) * 0.36f).coerceIn(1.8f, 3.2f) * pxPerMm
        val barBottomOffsetMm = max(1.0f, (marginBottom - (barH / pxPerMm)) * 0.5f)
        val barY = (paperH - barBottomOffsetMm) * pxPerMm - barH
        val swatches = intArrayOf(
            Color.CYAN, Color.MAGENTA, Color.YELLOW, Color.BLACK,
            Color.RED, Color.GREEN, Color.BLUE,
            Color.rgb(235, 235, 235), Color.rgb(190, 190, 190),
            Color.rgb(130, 130, 130), Color.rgb(70, 70, 70), Color.rgb(20, 20, 20)
        )
        val swW = 5.5f * pxPerMm
        val gap = 1.2f * pxPerMm
        val totalW = swatches.size * swW + (swatches.size - 1) * gap
        val startX = (paperW * pxPerMm - totalW) * 0.5f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        swatches.forEachIndexed { idx, col ->
            p.color = EyeBitmapProcessor.proofArgbColor(col, colorMode)
            val left = startX + idx * (swW + gap)
            canvas.drawRect(left, barY, left + swW, barY + barH, p)
        }
        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(165, 80, 86, 100)
            textSize = max(4.5f, 2.1f * pxPerMm)
            textAlign = Paint.Align.LEFT
        }
        val modeTag = if (colorMode == OutputColorMode.CMYK) "CMYK Proof" else "sRGB"
        canvas.drawText(modeTag, startX + totalW + 2.5f * pxPerMm, barY + barH * 0.78f, tagPaint)
    }

    private fun contrastTextColor(bg: Int): Int {
        val r = Color.red(bg)
        val g = Color.green(bg)
        val b = Color.blue(bg)
        val luma = 0.299 * r + 0.587 * g + 0.114 * b
        return if (luma > 140) Color.rgb(24, 24, 28) else Color.rgb(244, 245, 248)
    }

    private fun adjustAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255).roundToInt()
        return (a shl 24) or (color and 0x00FFFFFF)
    }
}
