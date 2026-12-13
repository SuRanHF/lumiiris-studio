package com.bjd.iriscraft.core.image

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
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
import com.bjd.iriscraft.core.model.AppRuntimeDiagnostics
import com.bjd.iriscraft.core.model.CutLineStyle
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeBaseConfig
import com.bjd.iriscraft.core.model.EyeMetrics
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

data class PrintPngExportResult(
    val file: File,
    val requestedDpi: Int,
    val actualDpi: Int,
    val widthPx: Int,
    val heightPx: Int,
    val wasDowngraded: Boolean,
    val downgradeReason: String? = null
)

data class ShowcasePngExportResult(
    val file: File,
    val requestedWidthPx: Int,
    val requestedHeightPx: Int,
    val actualWidthPx: Int,
    val actualHeightPx: Int,
    val wasScaledDown: Boolean,
    val downgradeReason: String? = null
)

data class PrintPsdExportResult(
    val file: File,
    val requestedDpi: Int,
    val actualDpi: Int,
    val widthPx: Int,
    val heightPx: Int,
    val layerCount: Int,
    val colorMode: OutputColorMode,
    val wasDowngraded: Boolean,
    val downgradeReason: String? = null
)

data class ShowcasePsdExportResult(
    val file: File,
    val requestedWidthPx: Int,
    val requestedHeightPx: Int,
    val actualWidthPx: Int,
    val actualHeightPx: Int,
    val layerCount: Int,
    val colorMode: OutputColorMode,
    val wasScaledDown: Boolean,
    val downgradeReason: String? = null
)

enum class PrintRenderPass {
    ALL,
    BACKGROUND_ONLY,
    EYE_BASE_ONLY,
    STEM_ARTWORK_ONLY,
    GUIDES_AND_OVERLAYS_ONLY
}

enum class ShowcaseRenderPass {
    ALL,
    BACKGROUND_AND_CARDS_ONLY,
    EYE_BASE_ONLY,
    STEM_ARTWORK_ONLY,
    TEXT_AND_WATERMARK_ONLY
}

/**
 * Renders print pages and showcase charts into lossless PNG, exact-mm PDF, or System Print Manager.
 */
object SheetExporter {

    private const val MAX_EXPORT_AXIS_PX = 15_000
    private const val MAX_DRAW_CACHE_BYTES = 32L * 1024L * 1024L

    internal data class ExportDpiPlan(
        val requestedDpi: Int,
        val effectiveDpi: Int,
        val widthPx: Int,
        val heightPx: Int,
        val downgradeReason: String?
    )

    internal fun resolveInitialExportDpi(
        widthMm: Float,
        heightMm: Float,
        requestedDpi: Int,
        maxPixels: Double,
        maxAxisPx: Int = MAX_EXPORT_AXIS_PX
    ): ExportDpiPlan {
        val safeRequested = requestedDpi.coerceIn(72, 2400)
        val rawW = UnitConverter.mmToPx(widthMm, safeRequested).coerceAtLeast(100)
        val rawH = UnitConverter.mmToPx(heightMm, safeRequested).coerceAtLeast(100)
        val totalPixels = rawW.toDouble() * rawH.toDouble()
        var capScale = if (totalPixels > maxPixels) kotlin.math.sqrt(maxPixels / totalPixels) else 1.0
        val maxSide = max(rawW, rawH)
        if (maxSide * capScale > maxAxisPx) {
            capScale = min(capScale, maxAxisPx.toDouble() / maxSide.toDouble())
        }
        return if (capScale < 0.995) {
            val cappedDpi = (safeRequested * capScale).roundToInt().coerceIn(72, max(72, safeRequested - 1))
            ExportDpiPlan(
                requestedDpi = safeRequested,
                effectiveDpi = cappedDpi,
                widthPx = UnitConverter.mmToPx(widthMm, cappedDpi).coerceAtLeast(100),
                heightPx = UnitConverter.mmToPx(heightMm, cappedDpi).coerceAtLeast(100),
                downgradeReason = "设备可用内存限制"
            )
        } else {
            ExportDpiPlan(
                requestedDpi = safeRequested,
                effectiveDpi = safeRequested,
                widthPx = rawW,
                heightPx = rawH,
                downgradeReason = null
            )
        }
    }

    internal fun nextStepDownDpi(currentDpi: Int): Int {
        val stepTarget = when {
            currentDpi > 960 -> 900
            currentDpi > 660 -> 600
            currentDpi > 480 -> 450
            currentDpi > 330 -> 300
            currentDpi > 220 -> 200
            currentDpi > 165 -> 150
            currentDpi > 110 -> 100
            else -> 72
        }
        val minFloor = if (currentDpi > 180) 150 else 72
        val proportional = (currentDpi * 0.72f).roundToInt().coerceAtLeast(minFloor)
        return min(stepTarget, proportional).coerceAtMost(max(minFloor, currentDpi - 24))
    }

    internal fun isMemoryOrBitmapAllocFailure(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is OutOfMemoryError) return true
            val msg = cur.message?.lowercase().orEmpty()
            if (msg.contains("out of memory") ||
                msg.contains("oom") ||
                msg.contains("allocate") ||
                msg.contains("bitmap")
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    internal fun computeInSampleSize(srcW: Int, srcH: Int, minRequiredPx: Int): Int {
        val safeReq = minRequiredPx.coerceAtLeast(64)
        var inSample = 1
        while ((srcW / (inSample * 2)) >= safeReq * 2 && (srcH / (inSample * 2)) >= safeReq * 2) {
            inSample *= 2
        }
        return inSample
    }

    suspend fun exportPrintPng(
        context: Context,
        page: LayoutPage,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig,
        outputFile: File,
        includeIrisGuide: Boolean = false
    ): PrintPngExportResult = withContext(Dispatchers.IO) {
        require(page.widthMm > 0f && page.heightMm > 0f) {
            "页面物理尺寸无效（${page.widthMm}×${page.heightMm}mm）"
        }
        pruneOldExportCache(outputFile.parentFile, keepFile = outputFile)
        val maxPixels = computeSafeMaxExportPixels(context)
        val initialPlan = resolveInitialExportDpi(
            widthMm = page.widthMm,
            heightMm = page.heightMm,
            requestedDpi = config.dpi,
            maxPixels = maxPixels
        )
        var effectiveDpi = initialPlan.effectiveDpi
        var pxW = initialPlan.widthPx
        var pxH = initialPlan.heightPx
        var downgradeReason = initialPlan.downgradeReason

        if (effectiveDpi < initialPlan.requestedDpi) {
            AppRuntimeDiagnostics.logWarning(
                "EXPORT_PNG",
                "预估像素超限，初始 DPI 从 ${initialPlan.requestedDpi} 降档至 $effectiveDpi (${pxW}x${pxH}px)"
            )
        }

        var attempt = 0
        while (true) {
            var bitmap: Bitmap? = null
            try {
                bitmap = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                drawPrintPageOnCanvas(
                    context = context,
                    canvas = canvas,
                    page = page,
                    assetsById = assetsById,
                    config = config,
                    pxPerMm = effectiveDpi / 25.4f,
                    includeIrisGuide = includeIrisGuide,
                    bitmapRenderDpi = effectiveDpi,
                    maxItemBitmapSidePx = 2200
                )
                outputFile.parentFile?.mkdirs()
                val ok = FileOutputStream(outputFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos).also {
                        fos.flush()
                    }
                }
                if (!ok || !outputFile.exists() || outputFile.length() <= 0L) {
                    error("系统 PNG 编码写入失败（请检查存储空间是否充足或更换导出路径）")
                }
                return@withContext PrintPngExportResult(
                    file = outputFile,
                    requestedDpi = initialPlan.requestedDpi,
                    actualDpi = effectiveDpi,
                    widthPx = pxW,
                    heightPx = pxH,
                    wasDowngraded = effectiveDpi < initialPlan.requestedDpi,
                    downgradeReason = if (effectiveDpi < initialPlan.requestedDpi) downgradeReason else null
                )
            } catch (t: Throwable) {
                if (outputFile.exists()) outputFile.delete()
                val isMem = isMemoryOrBitmapAllocFailure(t)
                if (!isMem || effectiveDpi <= 72 || attempt >= 6) {
                    if (isMem) {
                        throw IllegalStateException(
                            "设备可用内存不足（原设定 ${initialPlan.requestedDpi} DPI，已尝试降至 ${effectiveDpi} DPI [${pxW}×${pxH}px] 仍无法分配渲染内存），建议清理后台或改用「导出 PDF」",
                            t
                        )
                    }
                    throw t
                }
                attempt++
                val prevDpi = effectiveDpi
                effectiveDpi = nextStepDownDpi(effectiveDpi)
                pxW = UnitConverter.mmToPx(page.widthMm, effectiveDpi).coerceAtLeast(100)
                pxH = UnitConverter.mmToPx(page.heightMm, effectiveDpi).coerceAtLeast(100)
                downgradeReason = "渲染/编码过程内存不足，已自动降档保护导出"
                AppRuntimeDiagnostics.logWarning(
                    "EXPORT_PNG",
                    "第 $attempt 次内存降档：$prevDpi DPI -> $effectiveDpi DPI (${pxW}x${pxH}px), 原因=${t.message ?: t.javaClass.simpleName}"
                )
                System.gc()
            } finally {
                if (bitmap != null && !bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("PNG 导出未产生有效输出")
    }

    /**
     * Memory-guarded 1:1 physical-scale PSD export for print pages.
     * Uses straight sRGB rendering when [config.colorMode] is [OutputColorMode.CMYK] so the PSD writer
     * performs exact Coated CMYK/8 separation without double soft-proofing.
     * Automatically separates into editable layers (`画布底色层` / `眼底垫片层` / `眼柄图案层` / `裁切与标号辅助层`)
     * whenever concentric eye base is active on any placed item.
     */
    suspend fun <L> exportPrintPsdWithWriter(
        context: Context,
        page: LayoutPage,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig,
        outputFile: File,
        includeIrisGuide: Boolean = false,
        writeSingleLayer: (bitmap: Bitmap, dpi: Double, layerName: String, colorMode: OutputColorMode, outFile: File) -> Unit,
        encodePassLayer: (bitmap: Bitmap, layerName: String, colorMode: OutputColorMode) -> L,
        writeMultiLayer: (mergedBitmap: Bitmap, encodedLayers: List<L>, dpi: Double, colorMode: OutputColorMode, outFile: File) -> Unit
    ): PrintPsdExportResult = withContext(Dispatchers.IO) {
        require(page.widthMm > 0f && page.heightMm > 0f) {
            "页面物理尺寸无效（${page.widthMm}×${page.heightMm}mm）"
        }
        pruneOldExportCache(outputFile.parentFile, keepFile = outputFile)
        val hasAnyEyeBase = page.items.any { !it.deleted && it.printedBaseDiameterMm > 0.01f }
        val baseMaxPixels = computeSafeMaxExportPixels(context)
        // Multi-layer PSD holds mergedBmp + working layerBmp + RLE strips; cap slightly lower to stay OOM-safe
        val maxPixels = if (hasAnyEyeBase) min(baseMaxPixels * 0.62, 46_000_000.0) else min(baseMaxPixels * 0.85, 68_000_000.0)
        val initialPlan = resolveInitialExportDpi(
            widthMm = page.widthMm,
            heightMm = page.heightMm,
            requestedDpi = config.dpi,
            maxPixels = maxPixels
        )
        var effectiveDpi = initialPlan.effectiveDpi
        var pxW = initialPlan.widthPx
        var pxH = initialPlan.heightPx
        var downgradeReason = initialPlan.downgradeReason

        if (effectiveDpi < initialPlan.requestedDpi) {
            AppRuntimeDiagnostics.logWarning(
                "EXPORT_PSD",
                "预估像素超限，初始 PSD DPI 从 ${initialPlan.requestedDpi} 降档至 $effectiveDpi (${pxW}x${pxH}px, multiLayer=$hasAnyEyeBase)"
            )
        }

        // True CMYK/8 PSD separates from vivid straight sRGB rather than pre-soft-proofed sRGB
        val renderConfig = if (config.colorMode == OutputColorMode.CMYK) {
            config.copy(colorMode = OutputColorMode.RGB)
        } else {
            config
        }

        var attempt = 0
        while (true) {
            var singleOrMergedBmp: Bitmap? = null
            var layerBmp: Bitmap? = null
            val sharedProcessed = LinkedHashMap<String, Bitmap>()
            val sharedResampled = LinkedHashMap<String, Bitmap>()
            try {
                outputFile.parentFile?.mkdirs()
                val pxPerMm = effectiveDpi / 25.4f
                val layerCount: Int

                if (!hasAnyEyeBase) {
                    singleOrMergedBmp = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(singleOrMergedBmp)
                    drawPrintPageOnCanvas(
                        context = context,
                        canvas = canvas,
                        page = page,
                        assetsById = assetsById,
                        config = renderConfig,
                        pxPerMm = pxPerMm,
                        includeIrisGuide = includeIrisGuide,
                        bitmapRenderDpi = effectiveDpi,
                        maxItemBitmapSidePx = 2200,
                        externalProcessedCache = sharedProcessed,
                        externalResampledCache = sharedResampled,
                        pass = PrintRenderPass.ALL
                    )
                    recycleCacheMaps(sharedProcessed, sharedResampled)
                    writeSingleLayer(
                        singleOrMergedBmp,
                        effectiveDpi.toDouble(),
                        "璃瞳 1:1 印刷排版 P${page.pageIndex + 1}",
                        config.colorMode,
                        outputFile
                    )
                    layerCount = 1
                } else {
                    singleOrMergedBmp = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
                    val mergedCanvas = Canvas(singleOrMergedBmp)
                    layerBmp = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
                    val layerCanvas = Canvas(layerBmp)
                    val encodedLayers = ArrayList<L>(4)
                    val compositePaint = Paint(Paint.ANTI_ALIAS_FLAG)

                    fun capturePass(pass: PrintRenderPass, layerName: String) {
                        layerBmp!!.eraseColor(Color.TRANSPARENT)
                        drawPrintPageOnCanvas(
                            context = context,
                            canvas = layerCanvas,
                            page = page,
                            assetsById = assetsById,
                            config = renderConfig,
                            pxPerMm = pxPerMm,
                            includeIrisGuide = includeIrisGuide,
                            bitmapRenderDpi = effectiveDpi,
                            maxItemBitmapSidePx = 2200,
                            externalProcessedCache = sharedProcessed,
                            externalResampledCache = sharedResampled,
                            pass = pass
                        )
                        mergedCanvas.drawBitmap(layerBmp!!, 0f, 0f, compositePaint)
                        encodedLayers += encodePassLayer(layerBmp!!, layerName, config.colorMode)
                    }

                    if ((renderConfig.backgroundColorArgb ushr 24) != 0) {
                        capturePass(PrintRenderPass.BACKGROUND_ONLY, "画布底色层")
                    }
                    capturePass(PrintRenderPass.EYE_BASE_ONLY, "眼底垫片层")
                    capturePass(PrintRenderPass.STEM_ARTWORK_ONLY, "眼柄图案层")

                    val g = renderConfig.guides
                    val hasGuidesPass = g.cutCircleEnabled ||
                        (includeIrisGuide && g.irisGuideEnabled) ||
                        g.crosshairEnabled ||
                        g.labelEnabled ||
                        g.calibrationRulerEnabled ||
                        g.colorCalibrationBarEnabled ||
                        (g.applyShowcaseWatermark && renderConfig.showcaseConfig.watermarkEnabled) ||
                        (renderConfig.zoneLabel.enabled && page.zoneLabels.isNotEmpty())
                    if (hasGuidesPass) {
                        capturePass(PrintRenderPass.GUIDES_AND_OVERLAYS_ONLY, "裁切与标号辅助层")
                    }

                    // Free working layer bitmap and asset caches BEFORE serializing PSD to disk
                    if (!layerBmp.isRecycled) layerBmp.recycle()
                    layerBmp = null
                    recycleCacheMaps(sharedProcessed, sharedResampled)

                    writeMultiLayer(
                        singleOrMergedBmp,
                        encodedLayers,
                        effectiveDpi.toDouble(),
                        config.colorMode,
                        outputFile
                    )
                    layerCount = encodedLayers.size
                }

                if (!outputFile.exists() || outputFile.length() <= 0L) {
                    error("PSD 文件写入失败（请检查剩余存储空间是否充足）")
                }
                return@withContext PrintPsdExportResult(
                    file = outputFile,
                    requestedDpi = initialPlan.requestedDpi,
                    actualDpi = effectiveDpi,
                    widthPx = pxW,
                    heightPx = pxH,
                    layerCount = layerCount,
                    colorMode = config.colorMode,
                    wasDowngraded = effectiveDpi < initialPlan.requestedDpi,
                    downgradeReason = if (effectiveDpi < initialPlan.requestedDpi) downgradeReason else null
                )
            } catch (t: Throwable) {
                if (outputFile.exists()) outputFile.delete()
                val isMem = isMemoryOrBitmapAllocFailure(t)
                if (!isMem || effectiveDpi <= 72 || attempt >= 6) {
                    if (isMem) {
                        throw IllegalStateException(
                            "设备可用内存不足（原设定 ${initialPlan.requestedDpi} DPI，已尝试降至 ${effectiveDpi} DPI [${pxW}×${pxH}px] 仍无法分配 PSD 导出内存），建议清理后台或改用「导出 PDF」",
                            t
                        )
                    }
                    throw t
                }
                attempt++
                val prevDpi = effectiveDpi
                effectiveDpi = nextStepDownDpi(effectiveDpi)
                pxW = UnitConverter.mmToPx(page.widthMm, effectiveDpi).coerceAtLeast(100)
                pxH = UnitConverter.mmToPx(page.heightMm, effectiveDpi).coerceAtLeast(100)
                downgradeReason = "PSD 渲染/编码内存不足，已自动降档保护导出"
                AppRuntimeDiagnostics.logWarning(
                    "EXPORT_PSD",
                    "第 $attempt 次 PSD 内存降档：$prevDpi DPI -> $effectiveDpi DPI (${pxW}x${pxH}px), 原因=${t.message ?: t.javaClass.simpleName}"
                )
                System.gc()
            } finally {
                recycleCacheMaps(sharedProcessed, sharedResampled)
                if (layerBmp != null && !layerBmp.isRecycled) layerBmp.recycle()
                if (singleOrMergedBmp != null && !singleOrMergedBmp.isRecycled) singleOrMergedBmp.recycle()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("PSD 导出未产生有效输出")
    }

    private fun computeSafeMaxExportPixels(context: Context): Double {
        val rt = Runtime.getRuntime()
        val runtimeMaxMb = rt.maxMemory() / (1024.0 * 1024.0)
        val runtimeFreeMb = max(0L, rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024.0 * 1024.0)
        val heapBasedCap = when {
            runtimeMaxMb < 220.0 -> 20_000_000.0
            runtimeMaxMb < 380.0 || runtimeFreeMb < 140.0 -> 36_000_000.0
            else -> 92_000_000.0
        }
        val sysBasedCap = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching 48_000_000.0
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            when {
                mi.lowMemory -> 18_000_000.0
                mi.availMem >= 3_400_000_000L -> 92_000_000.0
                mi.availMem >= 2_200_000_000L -> 64_000_000.0
                mi.availMem >= 1_200_000_000L -> 38_000_000.0
                else -> 22_000_000.0
            }
        }.getOrDefault(48_000_000.0)
        return min(heapBasedCap, sysBasedCap)
    }

    suspend fun exportPrintPdf(
        context: Context,
        plan: LayoutPlan,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig,
        outputFile: File,
        includeIrisGuide: Boolean = false
    ): File = withContext(Dispatchers.IO) {
        require(plan.pages.isNotEmpty()) { "当前没有可导出的排版页面，请先导入素材" }
        pruneOldExportCache(outputFile.parentFile, keepFile = outputFile)
        val ptPerMm = 72f / 25.4f
        var pdfBitmapDpi = config.dpi.coerceIn(300, 600)
        var attempt = 0

        while (true) {
            val pdf = PdfDocument()
            // Share caches across all pages & recycle ONLY after pdf.writeTo() + pdf.close()
            // so Android PdfDocument / SkPDFDevice never references a recycled bitmap during serialization!
            val sharedProcessedCache = LinkedHashMap<String, Bitmap>()
            val sharedResampledCache = LinkedHashMap<String, Bitmap>()
            val deferredRecycle = mutableListOf<Bitmap>()
            try {
                for (page in plan.pages) {
                    require(page.widthMm > 0f && page.heightMm > 0f) {
                        "第 ${page.pageIndex + 1} 页物理尺寸无效（${page.widthMm}×${page.heightMm}mm）"
                    }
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
                        bitmapRenderDpi = pdfBitmapDpi,
                        maxItemBitmapSidePx = 1400,
                        externalProcessedCache = sharedProcessedCache,
                        externalResampledCache = sharedResampledCache,
                        deferBitmapRecycleInto = deferredRecycle
                    )
                    pdf.finishPage(pdfPage)
                }
                outputFile.parentFile?.mkdirs()
                FileOutputStream(outputFile).use { fos ->
                    pdf.writeTo(fos)
                    fos.flush()
                }
                if (!outputFile.exists() || outputFile.length() <= 0L) {
                    error("PDF 文件生成为空（请检查存储空间是否充足）")
                }
                return@withContext outputFile
            } catch (t: Throwable) {
                if (outputFile.exists()) outputFile.delete()
                val isMem = isMemoryOrBitmapAllocFailure(t)
                if (!isMem || pdfBitmapDpi <= 150 || attempt >= 3) {
                    throw t
                }
                attempt++
                val prevDpi = pdfBitmapDpi
                pdfBitmapDpi = nextStepDownDpi(pdfBitmapDpi).coerceAtLeast(150)
                AppRuntimeDiagnostics.logWarning(
                    "EXPORT_PDF",
                    "第 $attempt 次 PDF 渲染内存降档：$prevDpi DPI -> $pdfBitmapDpi DPI, 原因=${t.message ?: t.javaClass.simpleName}"
                )
                System.gc()
            } finally {
                runCatching { pdf.close() }
                recycleCacheMaps(sharedProcessedCache, sharedResampledCache)
                deferredRecycle.forEach { if (!it.isRecycled) it.recycle() }
                deferredRecycle.clear()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("PDF 导出未产生有效输出")
    }

    fun printWithSystemManager(
        activityContext: Context,
        jobName: String,
        plan: LayoutPlan,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig
    ) {
        val printManager = activityContext.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            ?: run {
                AppRuntimeDiagnostics.logError("SYS_PRINT", "系统 PrintManager 服务不可用")
                return
            }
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
                val sharedProcessedCache = LinkedHashMap<String, Bitmap>()
                val sharedResampledCache = LinkedHashMap<String, Bitmap>()
                val deferredRecycle = mutableListOf<Bitmap>()
                try {
                    val ptPerMm = 72f / 25.4f
                    val printDpi = config.dpi.coerceIn(300, 600)
                    for (page in plan.pages) {
                        if (cancellationSignal?.isCanceled == true) {
                            callback.onWriteCancelled()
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
                            bitmapRenderDpi = printDpi,
                            maxItemBitmapSidePx = 1400,
                            externalProcessedCache = sharedProcessedCache,
                            externalResampledCache = sharedResampledCache,
                            deferBitmapRecycleInto = deferredRecycle
                        )
                        pdf.finishPage(pdfPage)
                    }
                    FileOutputStream(destination.fileDescriptor).use { fos ->
                        pdf.writeTo(fos)
                        fos.flush()
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (t: Throwable) {
                    AppRuntimeDiagnostics.recordExportFailure("系统无线打印", "pages=${plan.pages.size}", t)
                    callback.onWriteFailed(t.message ?: "打印输出失败")
                } finally {
                    runCatching { pdf.close() }
                    recycleCacheMaps(sharedProcessedCache, sharedResampledCache)
                    deferredRecycle.forEach { if (!it.isRecycled) it.recycle() }
                    deferredRecycle.clear()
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
    ): ShowcasePngExportResult = withContext(Dispatchers.IO) {
        pruneOldExportCache(outputFile.parentFile, keepFile = outputFile)
        val reqW = plan.widthPx.coerceAtLeast(240)
        val reqH = plan.heightPx.coerceAtLeast(240)
        val maxPixels = computeSafeMaxExportPixels(context)
        var scale = 1.0
        val reqPixels = reqW.toDouble() * reqH.toDouble()
        if (reqPixels > maxPixels) {
            scale = kotlin.math.sqrt(maxPixels / reqPixels)
        }
        val maxSide = max(reqW, reqH)
        if (maxSide * scale > MAX_EXPORT_AXIS_PX) {
            scale = min(scale, MAX_EXPORT_AXIS_PX.toDouble() / maxSide.toDouble())
        }
        var downgradeReason = if (scale < 0.995) "设备可用内存限制" else null
        var curW = (reqW * scale).roundToInt().coerceAtLeast(240)
        var curH = (reqH * scale).roundToInt().coerceAtLeast(240)

        var attempt = 0
        while (true) {
            var out: Bitmap? = null
            val processedCache = LinkedHashMap<String, Bitmap>()
            val resampledCache = LinkedHashMap<String, Bitmap>()
            try {
                out = Bitmap.createBitmap(curW, curH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                drawShowcaseOnCanvas(
                    context = context,
                    canvas = canvas,
                    widthPx = curW,
                    heightPx = curH,
                    plan = plan,
                    assetsById = assetsById,
                    config = config,
                    processedCache = processedCache,
                    resampledCache = resampledCache,
                    pass = ShowcaseRenderPass.ALL
                )

                outputFile.parentFile?.mkdirs()
                val ok = FileOutputStream(outputFile).use { fos ->
                    out.compress(Bitmap.CompressFormat.PNG, 100, fos).also {
                        fos.flush()
                    }
                }
                if (!ok || !outputFile.exists() || outputFile.length() <= 0L) {
                    error("系统 PNG 编码写入失败（请检查存储空间是否充足）")
                }
                val scaledDown = curW < reqW || curH < reqH
                return@withContext ShowcasePngExportResult(
                    file = outputFile,
                    requestedWidthPx = reqW,
                    requestedHeightPx = reqH,
                    actualWidthPx = curW,
                    actualHeightPx = curH,
                    wasScaledDown = scaledDown,
                    downgradeReason = if (scaledDown) downgradeReason else null
                )
            } catch (t: Throwable) {
                if (outputFile.exists()) outputFile.delete()
                val isMem = isMemoryOrBitmapAllocFailure(t)
                if (!isMem || max(curW, curH) <= 720 || attempt >= 5) {
                    if (isMem) {
                        throw IllegalStateException(
                            "设备内存不足，展示图无法按 ${curW}×${curH}px 导出，建议清理后台后重试",
                            t
                        )
                    }
                    throw t
                }
                attempt++
                val prevW = curW
                curW = (curW * 0.72f).roundToInt().coerceAtLeast(480)
                curH = (curH * 0.72f).roundToInt().coerceAtLeast(480)
                downgradeReason = "渲染过程内存不足，已自动降低输出分辨率完成导出"
                AppRuntimeDiagnostics.logWarning(
                    "EXPORT_SHOWCASE",
                    "第 $attempt 次展示图内存降档：${prevW}px -> ${curW}px, 原因=${t.message ?: t.javaClass.simpleName}"
                )
                System.gc()
            } finally {
                recycleCacheMaps(processedCache, resampledCache)
                if (out != null && !out.isRecycled) out.recycle()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("展示图导出未产生有效输出")
    }

    /**
     * Memory-guarded PSD export for Showcase color charts (supports RGB/8 & true CMYK/8,
     * auto-separating into `背景与卡片层` / `眼底垫片层` / `眼柄图案层` / `文字与水印层` when eye base is active).
     */
    suspend fun <L> exportShowcasePsdWithWriter(
        context: Context,
        plan: ShowcasePlan,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig,
        outputFile: File,
        writeSingleLayer: (bitmap: Bitmap, dpi: Double, layerName: String, colorMode: OutputColorMode, outFile: File) -> Unit,
        encodePassLayer: (bitmap: Bitmap, layerName: String, colorMode: OutputColorMode) -> L,
        writeMultiLayer: (mergedBitmap: Bitmap, encodedLayers: List<L>, dpi: Double, colorMode: OutputColorMode, outFile: File) -> Unit
    ): ShowcasePsdExportResult = withContext(Dispatchers.IO) {
        pruneOldExportCache(outputFile.parentFile, keepFile = outputFile)
        val hasAnyEyeBase = plan.cards.any { card ->
            val asset = assetsById[card.assetId]
            asset != null && asset.isEyeBaseActive(config.eyeBase)
        }
        val reqW = plan.widthPx.coerceAtLeast(240)
        val reqH = plan.heightPx.coerceAtLeast(240)
        val baseMaxPixels = computeSafeMaxExportPixels(context)
        val maxPixels = if (hasAnyEyeBase) min(baseMaxPixels * 0.62, 42_000_000.0) else min(baseMaxPixels * 0.85, 64_000_000.0)
        var scale = 1.0
        val reqPixels = reqW.toDouble() * reqH.toDouble()
        if (reqPixels > maxPixels) {
            scale = kotlin.math.sqrt(maxPixels / reqPixels)
        }
        val maxSide = max(reqW, reqH)
        if (maxSide * scale > MAX_EXPORT_AXIS_PX) {
            scale = min(scale, MAX_EXPORT_AXIS_PX.toDouble() / maxSide.toDouble())
        }
        var downgradeReason = if (scale < 0.995) "设备可用内存限制" else null
        var curW = (reqW * scale).roundToInt().coerceAtLeast(240)
        var curH = (reqH * scale).roundToInt().coerceAtLeast(240)

        val renderConfig = if (config.colorMode == OutputColorMode.CMYK) {
            config.copy(colorMode = OutputColorMode.RGB)
        } else {
            config
        }

        var attempt = 0
        while (true) {
            var singleOrMergedBmp: Bitmap? = null
            var layerBmp: Bitmap? = null
            val processedCache = LinkedHashMap<String, Bitmap>()
            val resampledCache = LinkedHashMap<String, Bitmap>()
            try {
                outputFile.parentFile?.mkdirs()
                val layerCount: Int
                if (!hasAnyEyeBase) {
                    singleOrMergedBmp = Bitmap.createBitmap(curW, curH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(singleOrMergedBmp)
                    drawShowcaseOnCanvas(
                        context = context,
                        canvas = canvas,
                        widthPx = curW,
                        heightPx = curH,
                        plan = plan,
                        assetsById = assetsById,
                        config = renderConfig,
                        processedCache = processedCache,
                        resampledCache = resampledCache,
                        pass = ShowcaseRenderPass.ALL
                    )
                    recycleCacheMaps(processedCache, resampledCache)
                    writeSingleLayer(
                        singleOrMergedBmp,
                        300.0,
                        "璃瞳 展示色卡",
                        config.colorMode,
                        outputFile
                    )
                    layerCount = 1
                } else {
                    singleOrMergedBmp = Bitmap.createBitmap(curW, curH, Bitmap.Config.ARGB_8888)
                    val mergedCanvas = Canvas(singleOrMergedBmp)
                    layerBmp = Bitmap.createBitmap(curW, curH, Bitmap.Config.ARGB_8888)
                    val layerCanvas = Canvas(layerBmp)
                    val encodedLayers = ArrayList<L>(4)
                    val compositePaint = Paint(Paint.ANTI_ALIAS_FLAG)

                    fun capturePass(pass: ShowcaseRenderPass, layerName: String) {
                        layerBmp!!.eraseColor(Color.TRANSPARENT)
                        drawShowcaseOnCanvas(
                            context = context,
                            canvas = layerCanvas,
                            widthPx = curW,
                            heightPx = curH,
                            plan = plan,
                            assetsById = assetsById,
                            config = renderConfig,
                            processedCache = processedCache,
                            resampledCache = resampledCache,
                            pass = pass
                        )
                        mergedCanvas.drawBitmap(layerBmp!!, 0f, 0f, compositePaint)
                        encodedLayers += encodePassLayer(layerBmp!!, layerName, config.colorMode)
                    }

                    capturePass(ShowcaseRenderPass.BACKGROUND_AND_CARDS_ONLY, "背景与卡片层")
                    capturePass(ShowcaseRenderPass.EYE_BASE_ONLY, "眼底垫片层")
                    capturePass(ShowcaseRenderPass.STEM_ARTWORK_ONLY, "眼柄图案层")
                    capturePass(ShowcaseRenderPass.TEXT_AND_WATERMARK_ONLY, "文字与水印层")

                    if (!layerBmp.isRecycled) layerBmp.recycle()
                    layerBmp = null
                    recycleCacheMaps(processedCache, resampledCache)

                    writeMultiLayer(
                        singleOrMergedBmp,
                        encodedLayers,
                        300.0,
                        config.colorMode,
                        outputFile
                    )
                    layerCount = encodedLayers.size
                }

                if (!outputFile.exists() || outputFile.length() <= 0L) {
                    error("色卡 PSD 文件写入失败（请检查剩余存储空间是否充足）")
                }
                val scaledDown = curW < reqW || curH < reqH
                return@withContext ShowcasePsdExportResult(
                    file = outputFile,
                    requestedWidthPx = reqW,
                    requestedHeightPx = reqH,
                    actualWidthPx = curW,
                    actualHeightPx = curH,
                    layerCount = layerCount,
                    colorMode = config.colorMode,
                    wasScaledDown = scaledDown,
                    downgradeReason = if (scaledDown) downgradeReason else null
                )
            } catch (t: Throwable) {
                if (outputFile.exists()) outputFile.delete()
                val isMem = isMemoryOrBitmapAllocFailure(t)
                if (!isMem || max(curW, curH) <= 720 || attempt >= 5) {
                    if (isMem) {
                        throw IllegalStateException(
                            "设备内存不足，展示色卡 PSD 无法按 ${curW}×${curH}px 导出，建议清理后台后重试",
                            t
                        )
                    }
                    throw t
                }
                attempt++
                val prevW = curW
                curW = (curW * 0.72f).roundToInt().coerceAtLeast(480)
                curH = (curH * 0.72f).roundToInt().coerceAtLeast(480)
                downgradeReason = "色卡 PSD 编码内存不足，已自动降低输出分辨率完成导出"
                AppRuntimeDiagnostics.logWarning(
                    "EXPORT_SHOWCASE_PSD",
                    "第 $attempt 次色卡 PSD 内存降档：${prevW}px -> ${curW}px, 原因=${t.message ?: t.javaClass.simpleName}"
                )
                System.gc()
            } finally {
                recycleCacheMaps(processedCache, resampledCache)
                if (layerBmp != null && !layerBmp.isRecycled) layerBmp.recycle()
                if (singleOrMergedBmp != null && !singleOrMergedBmp.isRecycled) singleOrMergedBmp.recycle()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("色卡 PSD 导出未产生有效输出")
    }

    private fun drawShowcaseOnCanvas(
        context: Context,
        canvas: Canvas,
        widthPx: Int,
        heightPx: Int,
        plan: ShowcasePlan,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig,
        processedCache: LinkedHashMap<String, Bitmap>,
        resampledCache: LinkedHashMap<String, Bitmap>,
        pass: ShowcaseRenderPass
    ) {
        val drawBgCards = pass == ShowcaseRenderPass.ALL || pass == ShowcaseRenderPass.BACKGROUND_AND_CARDS_ONLY
        val drawEyeBase = pass == ShowcaseRenderPass.ALL || pass == ShowcaseRenderPass.EYE_BASE_ONLY
        val drawStem = pass == ShowcaseRenderPass.ALL || pass == ShowcaseRenderPass.STEM_ARTWORK_ONLY
        val drawText = pass == ShowcaseRenderPass.ALL || pass == ShowcaseRenderPass.TEXT_AND_WATERMARK_ONLY

        val sc = config.showcaseConfig
        val eb = config.eyeBase
        val w = widthPx
        val h = heightPx
        val bgArgb = EyeBitmapProcessor.proofArgbColor(sc.backgroundColorArgb, config.colorMode)
        val cardArgb = EyeBitmapProcessor.proofArgbColor(sc.cardColorArgb, config.colorMode)

        if (drawBgCards) {
            canvas.drawColor(bgArgb)
        }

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
        if (drawText) {
            canvas.drawText(sc.headerTitle, w * 0.5f, headerH * 0.48f, titlePaint)
            if (sc.subtitle.isNotBlank()) {
                canvas.drawText(sc.subtitle, w * 0.5f, headerH * 0.74f, subPaint)
            }
        }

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

        fun drawCardSpecimen(asset: EyeAsset, eyeCx: Float, eyeCy: Float, eyeBox: Float) {
            val hasBase = asset.isEyeBaseActive(eb)
            if (!hasBase) {
                if (!drawStem) return
                val estTargetBox = eyeBox.roundToInt().coerceAtLeast(128)
                val bmp = processedCache.getOrPut(asset.id) {
                    val raw = decodeBoundedAssetBitmap(asset.localBitmapPath, minRequiredPx = estTargetBox)
                    if (raw != null) {
                        try {
                            EyeBitmapProcessor.processAssetBitmap(raw, asset, context, config.colorMode)
                        } finally {
                            if (!raw.isRecycled) raw.recycle()
                        }
                    } else {
                        Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                    }
                }
                val dstRect = fitAspectRect(bmp.width, bmp.height, eyeCx, eyeCy, eyeBox)
                val targetW = dstRect.width().roundToInt().coerceAtLeast(16)
                val targetH = dstRect.height().roundToInt().coerceAtLeast(16)
                val resampledKey = "${asset.id}_${targetW}x${targetH}"
                val crispBmp = getOrBuildResampled(bmp, resampledKey, targetW, targetH, resampledCache)
                canvas.drawBitmap(crispBmp, null, dstRect, cardBmpPaint)
                evictBitmapCacheIfOverBudget(processedCache, keepKey = asset.id, maxBytes = MAX_DRAW_CACHE_BYTES)
                evictBitmapCacheIfOverBudget(resampledCache, keepKey = resampledKey, maxBytes = MAX_DRAW_CACHE_BYTES)
                return
            }

            val baseMm = asset.effectiveEyeBaseDiameterMm(eb)
            val stemMaxMm = max(0.5f, max(asset.targetWidthMm, asset.targetHeightMm))
            val outerMm = max(stemMaxMm, baseMm)
            val baseRadPx = eyeBox * 0.5f * (baseMm / outerMm)
            val stemWPx = max(4f, eyeBox * (asset.targetWidthMm / outerMm))
            val stemHPx = max(4f, eyeBox * (asset.targetHeightMm / outerMm))
            val unitPxPerMm = eyeBox / max(1f, outerMm)

            if (drawEyeBase) {
                drawConcentricEyeBase(
                    canvas = canvas,
                    cx = eyeCx,
                    cy = eyeCy,
                    baseRadius = baseRadPx,
                    stemRadiusX = stemWPx * 0.5f,
                    stemRadiusY = stemHPx * 0.5f,
                    unitPerMm = unitPxPerMm,
                    eyeBase = eb,
                    colorMode = config.colorMode
                )
            }
            if (drawStem) {
                val estTargetBox = max(stemWPx, stemHPx).roundToInt().coerceAtLeast(128)
                val bmp = processedCache.getOrPut(asset.id) {
                    val raw = decodeBoundedAssetBitmap(asset.localBitmapPath, minRequiredPx = estTargetBox)
                    if (raw != null) {
                        try {
                            EyeBitmapProcessor.processAssetBitmap(raw, asset, context, config.colorMode)
                        } finally {
                            if (!raw.isRecycled) raw.recycle()
                        }
                    } else {
                        Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                    }
                }
                val (fitW, fitH) = EyeMetrics.fitProportionalBox(
                    bmpW = bmp.width,
                    bmpH = bmp.height,
                    boxW = stemWPx,
                    boxH = stemHPx,
                    lockAspectRatio = asset.lockAspectRatio
                )
                val dstRect = RectF(eyeCx - fitW * 0.5f, eyeCy - fitH * 0.5f, eyeCx + fitW * 0.5f, eyeCy + fitH * 0.5f)
                val targetW = fitW.roundToInt().coerceAtLeast(16)
                val targetH = fitH.roundToInt().coerceAtLeast(16)
                val resampledKey = "${asset.id}_${targetW}x${targetH}"
                val crispBmp = getOrBuildResampled(bmp, resampledKey, targetW, targetH, resampledCache)
                canvas.drawBitmap(crispBmp, null, dstRect, cardBmpPaint)
                evictBitmapCacheIfOverBudget(processedCache, keepKey = asset.id, maxBytes = MAX_DRAW_CACHE_BYTES)
                evictBitmapCacheIfOverBudget(resampledCache, keepKey = resampledKey, maxBytes = MAX_DRAW_CACHE_BYTES)
            }
        }

        for (card in plan.cards) {
            val left = padding + card.col * (cardW + gap)
            val top = headerH + padding * 0.5f + card.row * (cardH + gap)
            val rect = RectF(left, top, left + cardW, top + cardH)
            if (drawBgCards) {
                canvas.drawRoundRect(rect, cornerPx, cornerPx, cardPaint)
            }

            val asset = assetsById[card.assetId] ?: continue

            if (sc.templateStyle == ShowcaseTemplateStyle.DETAIL_LONG) {
                val eyeBox = cardH * 0.74f
                val eyeCx = left + cardW * 0.06f + eyeBox * 0.5f
                val eyeCy = top + cardH * 0.5f
                drawCardSpecimen(asset, eyeCx, eyeCy, eyeBox)

                if (drawText) {
                    val tx = left + cardW * 0.06f + eyeBox + cardW * 0.06f
                    labelPaint.textAlign = Paint.Align.LEFT
                    badgePaint.textAlign = Paint.Align.LEFT
                    canvas.drawText("${card.code}  ${card.name}", tx, top + cardH * 0.44f, labelPaint)
                    if (sc.showSizeBadge) {
                        canvas.drawText(
                            "规格参考: ${card.sizeLabel}  ·  虹膜比 ${(asset.irisRatio * 100).roundToInt()}%",
                            tx,
                            top + cardH * 0.64f,
                            badgePaint
                        )
                    }
                }
            } else {
                val eyeBox = min(cardW, cardH) * 0.64f
                val eyeCx = left + cardW * 0.5f
                val eyeCy = top + cardH * 0.09f + eyeBox * 0.5f
                drawCardSpecimen(asset, eyeCx, eyeCy, eyeBox)

                if (drawText) {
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
        }

        if (drawText && sc.watermarkEnabled) {
            drawWatermarkOverlay(
                canvas = canvas,
                widthPx = w.toFloat(),
                heightPx = h.toFloat(),
                sc = sc,
                referenceBgArgb = bgArgb,
                paddingPx = padding
            )
        }
    }

    private fun drawConcentricEyeBase(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        baseRadius: Float,
        stemRadiusX: Float,
        stemRadiusY: Float,
        unitPerMm: Float,
        eyeBase: EyeBaseConfig,
        colorMode: OutputColorMode
    ) {
        val safeRad = max(0.5f, baseRadius)
        val baseColor = EyeBitmapProcessor.proofArgbColor(eyeBase.colorArgb, colorMode)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = baseColor
        }
        canvas.drawCircle(cx, cy, safeRad, fillPaint)

        if (eyeBase.softRimShadowEnabled && eyeBase.softRimShadowStrength > 0.005f) {
            val shadowArgb = EyeBitmapProcessor.proofArgbColor(eyeBase.softRimShadowColorArgb, colorMode)
            val sr = (shadowArgb ushr 16) and 0xFF
            val sg = (shadowArgb ushr 8) and 0xFF
            val sb = shadowArgb and 0xFF
            val strength = eyeBase.softRimShadowStrength.coerceIn(0f, 0.85f)

            val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = RadialGradient(
                    cx,
                    cy,
                    safeRad,
                    intArrayOf(
                        Color.argb(0, sr, sg, sb),
                        Color.argb((strength * 115f).roundToInt().coerceIn(0, 255), sr, sg, sb),
                        Color.argb((strength * 255f).roundToInt().coerceIn(0, 255), sr, sg, sb)
                    ),
                    floatArrayOf(0.66f, 0.88f, 1.0f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(cx, cy, safeRad, gradPaint)

            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(0.35f, 0.09f * unitPerMm)
                color = Color.argb((strength * 140f).roundToInt().coerceIn(0, 255), sr, sg, sb)
            }
            canvas.drawCircle(cx, cy, safeRad, rimPaint)
        }

        if (eyeBase.stemGuideEnabled && stemRadiusX > 0.2f && stemRadiusY > 0.2f) {
            val guideColor = EyeBitmapProcessor.proofArgbColor(eyeBase.stemGuideColorArgb, colorMode)
            val stemGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = guideColor
                strokeWidth = max(0.35f, 0.14f * unitPerMm)
                if (eyeBase.stemGuideStyle == CutLineStyle.DASHED) {
                    pathEffect = DashPathEffect(floatArrayOf(1.0f * unitPerMm, 0.9f * unitPerMm), 0f)
                }
            }
            canvas.drawOval(
                RectF(cx - stemRadiusX, cy - stemRadiusY, cx + stemRadiusX, cy + stemRadiusY),
                stemGuidePaint
            )
        }
    }

    private fun drawPrintPageOnCanvas(
        context: Context,
        canvas: Canvas,
        page: LayoutPage,
        assetsById: Map<String, EyeAsset>,
        config: LayoutConfig,
        pxPerMm: Float,
        includeIrisGuide: Boolean,
        bitmapRenderDpi: Int = config.dpi,
        maxItemBitmapSidePx: Int = 2200,
        externalProcessedCache: LinkedHashMap<String, Bitmap>? = null,
        externalResampledCache: LinkedHashMap<String, Bitmap>? = null,
        deferBitmapRecycleInto: MutableList<Bitmap>? = null,
        pass: PrintRenderPass = PrintRenderPass.ALL
    ) {
        val drawBg = pass == PrintRenderPass.ALL || pass == PrintRenderPass.BACKGROUND_ONLY
        val drawEyeBase = pass == PrintRenderPass.ALL || pass == PrintRenderPass.EYE_BASE_ONLY
        val drawStem = pass == PrintRenderPass.ALL || pass == PrintRenderPass.STEM_ARTWORK_ONLY
        val drawGuides = pass == PrintRenderPass.ALL || pass == PrintRenderPass.GUIDES_AND_OVERLAYS_ONLY

        val bgColor = EyeBitmapProcessor.proofArgbColor(config.backgroundColorArgb, config.colorMode)
        if (drawBg && (bgColor ushr 24) != 0) {
            canvas.drawColor(bgColor)
        }
        if (pass == PrintRenderPass.BACKGROUND_ONLY) {
            return
        }

        val ownsCaches = externalProcessedCache == null || externalResampledCache == null
        val processedCache = externalProcessedCache ?: LinkedHashMap()
        val resampledCache = externalResampledCache ?: LinkedHashMap()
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

        val targetPxPerMm = max(pxPerMm, bitmapRenderDpi.coerceIn(150, 2400) / 25.4f)

        try {
            for (item in page.items) {
                if (item.deleted) continue
                val asset = assetsById[item.assetId] ?: continue

                val cx = item.effectiveCenterXMm * pxPerMm
                val cy = item.effectiveCenterYMm * pxPerMm
                val wPx = item.printedWidthMm * pxPerMm
                val hPx = item.printedHeightMm * pxPerMm
                val bleedMm = config.guides.bleedMm.coerceAtLeast(0f)
                val bleedPx = bleedMm * pxPerMm

                val hasBase = item.printedBaseDiameterMm > 0.01f
                val stemWMm = item.effectiveStemPrintedWidthMm
                val stemHMm = item.effectiveStemPrintedHeightMm
                val wStemPx = stemWMm * pxPerMm
                val hStemPx = stemHMm * pxPerMm
                val baseCoversOuter = hasBase && item.printedBaseDiameterMm >= max(stemWMm, stemHMm) - 0.01f
                val baseBleedPx = if (baseCoversOuter) bleedPx else 0f
                val stemBleedMm = if (baseCoversOuter) 0f else bleedMm
                val stemBleedPx = if (baseCoversOuter) 0f else bleedPx

                if (drawEyeBase && hasBase) {
                    drawConcentricEyeBase(
                        canvas = canvas,
                        cx = cx,
                        cy = cy,
                        baseRadius = item.printedBaseDiameterMm * pxPerMm * 0.5f + baseBleedPx,
                        stemRadiusX = wStemPx * 0.5f,
                        stemRadiusY = hStemPx * 0.5f,
                        unitPerMm = pxPerMm,
                        eyeBase = config.eyeBase,
                        colorMode = config.colorMode
                    )
                }

                if (drawStem) {
                    val useRight = item.isRightEyeInPair && asset.isPairedAsset
                    val cacheKey = if (useRight) "${asset.id}_R" else "${asset.id}_L"

                    val targetW = ((stemWMm + stemBleedMm * 2f) * targetPxPerMm)
                        .roundToInt().coerceIn(32, maxItemBitmapSidePx)
                    val targetH = ((stemHMm + stemBleedMm * 2f) * targetPxPerMm)
                        .roundToInt().coerceIn(32, maxItemBitmapSidePx)

                    val bmp = processedCache.getOrPut(cacheKey) {
                        val rawPath = asset.bitmapPathFor(item.isRightEyeInPair)
                        val raw = decodeBoundedAssetBitmap(
                            path = rawPath,
                            minRequiredPx = max(targetW, targetH)
                        )
                        if (raw != null) {
                            try {
                                EyeBitmapProcessor.processAssetBitmap(raw, asset, context, config.colorMode)
                            } finally {
                                if (!raw.isRecycled) raw.recycle()
                            }
                        } else {
                            AppRuntimeDiagnostics.logWarning(
                                "EXPORT_ASSET",
                                "眼珠素材位图解码失败，已用空白占位: asset=${asset.name}, file=${AppRuntimeDiagnostics.sanitizeFileRef(rawPath)}"
                            )
                            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                        }
                    }

                    val boxW = (wStemPx + stemBleedPx * 2f).coerceAtLeast(1f)
                    val boxH = (hStemPx + stemBleedPx * 2f).coerceAtLeast(1f)
                    val (fitW, fitH) = EyeMetrics.fitProportionalBox(
                        bmpW = bmp.width,
                        bmpH = bmp.height,
                        boxW = boxW,
                        boxH = boxH,
                        lockAspectRatio = asset.lockAspectRatio
                    )
                    val drawTargetW = ((fitW / pxPerMm) * targetPxPerMm).roundToInt().coerceIn(32, maxItemBitmapSidePx)
                    val drawTargetH = ((fitH / pxPerMm) * targetPxPerMm).roundToInt().coerceIn(32, maxItemBitmapSidePx)
                    val effectiveResampledKey = "${cacheKey}_${drawTargetW}x${drawTargetH}"
                    val drawBmp = getOrBuildResampled(
                        src = bmp,
                        cacheKey = effectiveResampledKey,
                        targetW = drawTargetW,
                        targetH = drawTargetH,
                        cache = resampledCache
                    )

                    canvas.save()
                    canvas.translate(cx, cy)
                    if (item.rotationDeg != 0f) canvas.rotate(item.rotationDeg)
                    if (item.mirrorHorizontal) canvas.scale(-1f, 1f)

                    val drawRect = RectF(
                        -fitW * 0.5f,
                        -fitH * 0.5f,
                        fitW * 0.5f,
                        fitH * 0.5f
                    )
                    canvas.drawBitmap(drawBmp, null, drawRect, bitmapPaint)
                    canvas.restore()

                    evictBitmapCacheIfOverBudget(processedCache, keepKey = cacheKey, maxBytes = MAX_DRAW_CACHE_BYTES, deferRecycleInto = deferBitmapRecycleInto)
                    evictBitmapCacheIfOverBudget(resampledCache, keepKey = effectiveResampledKey, maxBytes = MAX_DRAW_CACHE_BYTES, deferRecycleInto = deferBitmapRecycleInto)
                }

                if (drawGuides) {
                    if (config.guides.cutCircleEnabled) {
                        canvas.drawOval(RectF(cx - wPx * 0.5f, cy - hPx * 0.5f, cx + wPx * 0.5f, cy + hPx * 0.5f), cutPaint)
                    }

                    if (includeIrisGuide && config.guides.irisGuideEnabled) {
                        val iw = wStemPx * item.irisRatio
                        val ih = hStemPx * item.irisRatio
                        canvas.drawOval(RectF(cx - iw * 0.5f, cy - ih * 0.5f, cx + iw * 0.5f, cy + ih * 0.5f), irisPaint)
                    }

                    if (config.guides.crosshairEnabled) {
                        val arm = min(wStemPx, hStemPx) * 0.14f
                        canvas.drawLine(cx - arm, cy, cx + arm, cy, crossPaint)
                        canvas.drawLine(cx, cy - arm, cx, cy + arm, crossPaint)
                    }

                    if (config.guides.labelEnabled && item.label.isNotBlank()) {
                        val labelY = cy + hPx * 0.5f + bleedPx + 2.4f * pxPerMm
                        canvas.drawText(item.label, cx, labelY, labelPaint)
                    }
                }
            }

            if (drawGuides) {
                if (config.zoneLabel.enabled && page.zoneLabels.isNotEmpty()) {
                    drawZoneLabels(canvas, page, config, pxPerMm)
                }

                if (config.guides.calibrationRulerEnabled) {
                    drawCalibrationRuler(
                        canvas = canvas,
                        paperW = page.widthMm,
                        marginLeft = config.margins.left,
                        marginTop = config.margins.top,
                        pxPerMm = pxPerMm
                    )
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
            }
        } finally {
            if (ownsCaches) {
                recycleCacheMaps(processedCache, resampledCache)
            }
        }
    }

    private fun pruneOldExportCache(exportDir: File?, keepFile: File?) {
        if (exportDir == null || !exportDir.exists()) return
        runCatching {
            val now = System.currentTimeMillis()
            val files = exportDir.listFiles { f -> f.isFile && f != keepFile }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
            files.forEachIndexed { idx, f ->
                val isStale = (now - f.lastModified()) > 2L * 3600L * 1000L
                if (idx >= 4 || isStale) {
                    f.delete()
                }
            }
        }
    }

    private fun decodeBoundedAssetBitmap(path: String, minRequiredPx: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, boundsOpts)
        val outW = boundsOpts.outWidth
        val outH = boundsOpts.outHeight
        if (outW <= 0 || outH <= 0) {
            return BitmapFactory.decodeFile(path)
        }
        val sample = computeInSampleSize(outW, outH, minRequiredPx)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(path, decodeOpts)
    }

    private fun evictBitmapCacheIfOverBudget(
        cache: LinkedHashMap<String, Bitmap>,
        keepKey: String,
        maxBytes: Long,
        deferRecycleInto: MutableList<Bitmap>? = null
    ) {
        var total = 0L
        for (bmp in cache.values) {
            if (!bmp.isRecycled) total += bmp.allocationByteCount.toLong()
        }
        if (total <= maxBytes) return
        val it = cache.entries.iterator()
        while (it.hasNext() && total > maxBytes) {
            val entry = it.next()
            if (entry.key == keepKey) continue
            val bmp = entry.value
            if (!bmp.isRecycled) {
                total -= bmp.allocationByteCount.toLong()
                if (deferRecycleInto != null) {
                    deferRecycleInto += bmp
                } else {
                    bmp.recycle()
                }
            }
            it.remove()
        }
    }

    private fun recycleCacheMaps(
        processedCache: MutableMap<String, Bitmap>,
        resampledCache: MutableMap<String, Bitmap>
    ) {
        resampledCache.values.forEach { if (it !in processedCache.values && !it.isRecycled) it.recycle() }
        processedCache.values.forEach { if (!it.isRecycled) it.recycle() }
        resampledCache.clear()
        processedCache.clear()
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
            val maxDim = max(max(src.width, src.height), max(targetW, targetH))
            if (maxDim <= 2400) {
                PhotoshopResampler.resizeBitmap(src, targetW, targetH)
            } else {
                resampleUltraCrisp(src, targetW, targetH)
            }
        }
    }

    private fun drawZoneLabels(
        canvas: Canvas,
        page: LayoutPage,
        config: LayoutConfig,
        unitPerMm: Float
    ) {
        val zoneCfg = config.zoneLabel
        val labels = page.zoneLabels
        if (!zoneCfg.enabled || labels.isEmpty()) return

        val fontSizePx = zoneCfg.fontSizePt.coerceIn(8f, 72f) * (unitPerMm * 25.4f / 72f)
        val inkColor = EyeBitmapProcessor.proofArgbColor(zoneCfg.colorArgb, config.colorMode)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = inkColor
            textSize = fontSizePx
            typeface = if (zoneCfg.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = Paint.Align.CENTER
        }
        val fm = textPaint.fontMetrics
        val baselineShift = -(fm.ascent + fm.descent) * 0.5f

        if (zoneCfg.showDividerLine) {
            val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = Color.argb(72, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor))
                strokeWidth = max(0.4f, 0.18f * unitPerMm)
                pathEffect = DashPathEffect(floatArrayOf(1.6f * unitPerMm, 1.2f * unitPerMm), 0f)
            }
            for (lbl in labels) {
                if (lbl.boxWidthMm <= 0.5f || lbl.boxHeightMm <= 0.5f) continue
                canvas.drawRect(
                    RectF(
                        lbl.boxLeftMm * unitPerMm,
                        lbl.boxTopMm * unitPerMm,
                        (lbl.boxLeftMm + lbl.boxWidthMm) * unitPerMm,
                        (lbl.boxTopMm + lbl.boxHeightMm) * unitPerMm
                    ),
                    divPaint
                )
            }
        }

        for (lbl in labels) {
            if (lbl.text.isBlank()) continue
            val cx = lbl.effectiveCenterXMm * unitPerMm
            val cy = lbl.effectiveCenterYMm * unitPerMm
            canvas.drawText(lbl.text, cx, cy + baselineShift, textPaint)
        }
    }

    /**
     * Studio-grade resampler combining premultiplied-alpha Catmull-Rom 4x4 bicubic upscaling
     * with progressive multi-stage halving and thresholded micro-sharpening so iris detail,
     * catchlights, and curved borders render razor-sharp even under intense pinch-zoom.
     */
    private fun safeMutableCopy(src: Bitmap): Bitmap {
        val copied = src.copy(Bitmap.Config.ARGB_8888, true)
        if (copied != null) return copied
        val out = Bitmap.createBitmap(src.width.coerceAtLeast(1), src.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, null)
        return out
    }

    private fun ensureMutableBitmap(bitmap: Bitmap, protectSource: Bitmap? = null): Bitmap {
        if (!bitmap.isRecycled && bitmap.isMutable) return bitmap
        val copy = safeMutableCopy(bitmap)
        if (copy !== bitmap && bitmap !== protectSource && !bitmap.isRecycled) {
            bitmap.recycle()
        }
        return copy
    }

    private fun resampleUltraCrisp(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val tw = targetW.coerceAtLeast(8)
        val th = targetH.coerceAtLeast(8)
        if (src.width == tw && src.height == th) {
            val copy = safeMutableCopy(src)
            applyAdaptiveUnsharpMask(copy, amount = 0.22f)
            return copy
        }

        // Upscaling or mild magnification: premultiplied Catmull-Rom bicubic + adaptive crispness
        if (tw > src.width || th > src.height) {
            val bicubic = ensureMutableBitmap(upscaleCatmullRomPremul(src, tw, th), protectSource = src)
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
        val scaled = if (current.width == tw && current.height == th) {
            safeMutableCopy(current).also {
                if (ownedCurrent && current !== src) current.recycle()
            }
        } else {
            Bitmap.createScaledBitmap(current, tw, th, true).also {
                if (ownedCurrent && current !== src) current.recycle()
            }
        }
        val finalBmp = ensureMutableBitmap(scaled, protectSource = src)
        applyAdaptiveUnsharpMask(finalBmp, amount = 0.28f)
        return finalBmp
    }

    private fun upscaleCatmullRomPremul(src: Bitmap, dstW: Int, dstH: Int): Bitmap {
        val srcW = src.width
        val srcH = src.height
        val rt = Runtime.getRuntime()
        val freeHeap = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
        val neededScratchBytes = dstW.toLong() * dstH.toLong() * 20L + srcW.toLong() * srcH.toLong() * 4L
        if (srcW < 2 || srcH < 2 || srcW > 1600 || srcH > 1600 || dstW > 1600 || dstH > 1600 || freeHeap < neededScratchBytes * 3L) {
            return Bitmap.createScaledBitmap(src, dstW, dstH, true)
        }
        val inPx = try {
            IntArray(srcW * srcH)
        } catch (_: OutOfMemoryError) {
            return Bitmap.createScaledBitmap(src, dstW, dstH, true)
        }
        src.getPixels(inPx, 0, srcW, 0, 0, srcW, srcH)

        // Premultiply source into float channels per row for halo-free Catmull-Rom horizontal pass
        val tmpA: FloatArray
        val tmpR: FloatArray
        val tmpG: FloatArray
        val tmpB: FloatArray
        try {
            tmpA = FloatArray(dstW * srcH)
            tmpR = FloatArray(dstW * srcH)
            tmpG = FloatArray(dstW * srcH)
            tmpB = FloatArray(dstW * srcH)
        } catch (_: OutOfMemoryError) {
            return Bitmap.createScaledBitmap(src, dstW, dstH, true)
        }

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

        val outBmp = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        val outRowBuf = IntArray(dstW)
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

            for (x in 0 until dstW) {
                val aVal = (tmpA[r0 + x] * w0 + tmpA[r1 + x] * w1 + tmpA[r2 + x] * w2 + tmpA[r3 + x] * w3).coerceIn(0f, 255f)
                val aInt = (aVal + 0.5f).toInt().coerceIn(0, 255)
                if (aInt == 0) {
                    outRowBuf[x] = 0
                } else {
                    val pr = (tmpR[r0 + x] * w0 + tmpR[r1 + x] * w1 + tmpR[r2 + x] * w2 + tmpR[r3 + x] * w3).coerceIn(0f, aVal)
                    val pg = (tmpG[r0 + x] * w0 + tmpG[r1 + x] * w1 + tmpG[r2 + x] * w2 + tmpG[r3 + x] * w3).coerceIn(0f, aVal)
                    val pb = (tmpB[r0 + x] * w0 + tmpB[r1 + x] * w1 + tmpB[r2 + x] * w2 + tmpB[r3 + x] * w3).coerceIn(0f, aVal)
                    val invA = 255f / aVal.coerceAtLeast(1f)
                    val rInt = (pr * invA + 0.5f).toInt().coerceIn(0, 255)
                    val gInt = (pg * invA + 0.5f).toInt().coerceIn(0, 255)
                    val bInt = (pb * invA + 0.5f).toInt().coerceIn(0, 255)
                    outRowBuf[x] = (aInt shl 24) or (rInt shl 16) or (gInt shl 8) or bInt
                }
            }
            outBmp.setPixels(outRowBuf, 0, dstW, 0, y, dstW, 1)
        }
        return outBmp
    }

    /**
     * Edge-aware micro-sharpening (Unsharp Mask) skipping transparent pixels so semi-transparent
     * circle boundaries never halo while inner iris details gain vector-like crisp edge contrast.
     */
    private fun applyAdaptiveUnsharpMask(bitmap: Bitmap, amount: Float) {
        if (bitmap.isRecycled || !bitmap.isMutable) return
        val w = bitmap.width
        val h = bitmap.height
        if (w < 6 || h < 6 || w > 1600 || h > 1600) return
        val rt = Runtime.getRuntime()
        val freeHeap = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
        if (freeHeap < w.toLong() * h.toLong() * 12L) return

        val src = try {
            IntArray(w * h)
        } catch (_: OutOfMemoryError) {
            return
        }
        val outRow = IntArray(w)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)

        val diffThresh = 5f
        val maxDelta = 30f
        for (y in 1 until h - 1) {
            val row = y * w
            outRow[0] = src[row]
            outRow[w - 1] = src[row + w - 1]
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = src[idx]
                val a = (c ushr 24) and 0xFF
                if (a < 32) {
                    outRow[x] = c
                    continue
                }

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
                if (count < 4) {
                    outRow[x] = c
                    continue
                }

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

                outRow[x] = (a shl 24) or
                    (sharpenCh(cr, avgR) shl 16) or
                    (sharpenCh(cg, avgG) shl 8) or
                    sharpenCh(cb, avgB)
            }
            bitmap.setPixels(outRow, 0, w, 0, y, w, 1)
        }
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

    private fun drawCalibrationRuler(
        canvas: Canvas,
        paperW: Float,
        marginLeft: Float,
        marginTop: Float,
        pxPerMm: Float
    ) {
        if (paperW < 52f || marginTop < 3f) return
        val startMm = min(marginLeft.coerceAtLeast(2f), (paperW - 56f).coerceAtLeast(2f))
        val baseY = (marginTop * 0.68f).coerceAtLeast(2.4f) * pxPerMm
        val startX = startMm * pxPerMm
        val endX = (startMm + 50f) * pxPerMm

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, 45, 52, 68)
            strokeWidth = max(0.7f, 0.22f * pxPerMm)
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            color = Color.argb(220, 45, 52, 68)
            textSize = max(4.2f, min(2.0f * pxPerMm, marginTop * 0.34f * pxPerMm))
            textAlign = Paint.Align.CENTER
        }
        canvas.drawLine(startX, baseY, endX, baseY, linePaint)
        for (mm in 0..50) {
            val x = (startMm + mm) * pxPerMm
            val tickH = when {
                mm % 10 == 0 -> min(2.0f, marginTop * 0.32f) * pxPerMm
                mm % 5 == 0 -> min(1.4f, marginTop * 0.23f) * pxPerMm
                else -> min(0.8f, marginTop * 0.14f) * pxPerMm
            }
            canvas.drawLine(x, baseY - tickH, x, baseY, linePaint)
            if (mm % 10 == 0) {
                val lbl = if (mm == 50) "50mm 校验尺" else "$mm"
                if (mm == 50) textPaint.textAlign = Paint.Align.LEFT
                val lx = if (mm == 50) x + 1.2f * pxPerMm else x
                canvas.drawText(lbl, lx, baseY + textPaint.textSize * 0.95f, textPaint)
                textPaint.textAlign = Paint.Align.CENTER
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
