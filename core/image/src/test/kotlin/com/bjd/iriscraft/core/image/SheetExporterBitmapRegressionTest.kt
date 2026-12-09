package com.bjd.iriscraft.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeBaseConfig
import com.bjd.iriscraft.core.model.EyeMetrics
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPage
import com.bjd.iriscraft.core.model.LayoutPlan
import com.bjd.iriscraft.core.model.LayoutStatistics
import com.bjd.iriscraft.core.model.MarginsMm
import com.bjd.iriscraft.core.model.OutputColorMode
import com.bjd.iriscraft.core.model.PlacedEyeItem
import com.bjd.iriscraft.core.model.PrintGuidesConfig
import com.bjd.iriscraft.core.model.ShowcaseCardItem
import com.bjd.iriscraft.core.model.ShowcasePlan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.OutputStream
import java.nio.file.Files

@Implements(PdfDocument::class)
class TestShadowPdfDocument {
    private val finishedPages = mutableListOf<PdfDocument.PageInfo>()
    private val renderedBitmaps = mutableListOf<Bitmap>()
    private var currentPage: PdfDocument.Page? = null
    private var closed = false

    @Implementation
    fun __constructor__() {
        closed = false
        currentPage = null
        finishedPages.clear()
        renderedBitmaps.clear()
    }

    @Implementation
    fun startPage(pageInfo: PdfDocument.PageInfo): PdfDocument.Page {
        check(!closed) { "document is closed!" }
        check(currentPage == null) { "Current page not finished!" }
        val bmp = Bitmap.createBitmap(
            pageInfo.pageWidth.coerceAtLeast(1),
            pageInfo.pageHeight.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        renderedBitmaps.add(bmp)
        val page = ReflectionHelpers.callConstructor(
            PdfDocument.Page::class.java,
            ReflectionHelpers.ClassParameter.from(Canvas::class.java, Canvas(bmp)),
            ReflectionHelpers.ClassParameter.from(PdfDocument.PageInfo::class.java, pageInfo)
        )
        currentPage = page
        return page
    }

    @Implementation
    fun finishPage(page: PdfDocument.Page) {
        check(!closed) { "document is closed!" }
        check(currentPage === page) { "invalid page" }
        ReflectionHelpers.callInstanceMethod<Void>(page, "finish")
        finishedPages.add(page.info)
        currentPage = null
    }

    @Implementation
    fun writeTo(out: OutputStream) {
        check(!closed) { "document is closed!" }
        check(currentPage == null) { "Current page not finished!" }
        val summary = buildString {
            append("%PDF-1.4\n")
            finishedPages.forEachIndexed { idx, info ->
                append("% Page ${idx + 1}: /MediaBox [0 0 ${info.pageWidth} ${info.pageHeight}]\n")
            }
            append("%%EOF\n")
        }
        out.write(summary.toByteArray(Charsets.UTF_8))
    }

    @Implementation
    fun getPages(): List<PdfDocument.PageInfo> = finishedPages.toList()

    @Implementation
    fun close() {
        closed = true
        renderedBitmaps.forEach { if (!it.isRecycled) it.recycle() }
        renderedBitmaps.clear()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class SheetExporterBitmapRegressionTest {

    private fun createPaintedIrisFile(dir: File, name: String, widthPx: Int, heightPx: Int, colorArgb: Int): File {
        dir.mkdirs()
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)
        val cx = widthPx * 0.5f
        val cy = heightPx * 0.5f
        val r = kotlin.math.min(widthPx, heightPx) * 0.44f
        val irisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorArgb
            style = Paint.Style.FILL
        }
        val pupilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, r, irisPaint)
        canvas.drawCircle(cx, cy, r * 0.35f, pupilPaint)
        canvas.drawCircle(cx - r * 0.25f, cy - r * 0.25f, r * 0.14f, highlightPaint)
        val outFile = File(dir, name)
        runBlocking { ImageImportHelper.saveBitmapAsPng(bmp, outFile) }
        bmp.recycle()
        return outFile
    }

    private fun makeSmallEyeAsset(file: File, widthPx: Int, heightPx: Int, diameterMm: Float = 14f): EyeAsset =
        EyeMetrics.applyCalibratedVerticalDiameter(
            EyeAsset(
                id = "eye_test_1",
                name = "RegTestEye",
                code = "#01",
                localBitmapPath = file.absolutePath,
                originalWidthPx = widthPx,
                originalHeightPx = heightPx,
                verticalContentRatio = 0.88f
            ),
            diameterMm
        )

    @Test
    fun exportPrintPng_smallEyeUpscaledAt600Dpi_succeedsWithoutImmutableBitmapCrash() = runBlocking {
        val tempRoot = Files.createTempDirectory("lumi_png_regress_").toFile()
        try {
            val inputDir = File(tempRoot, "inputs")
            val exportDir = File(tempRoot, "exports")
            val eyeFile = createPaintedIrisFile(inputDir, "small_eye.png", 120, 120, Color.rgb(48, 120, 210))
            val asset = makeSmallEyeAsset(eyeFile, 120, 120, diameterMm = 14f)

            val page = LayoutPage(
                pageIndex = 0,
                widthMm = 60f,
                heightMm = 40f,
                items = listOf(
                    PlacedEyeItem("i1", asset.id, pageIndex = 0, centerXMm = 20f, centerYMm = 20f, printedWidthMm = 14f, printedHeightMm = 14f, targetWidthMm = 14f, targetHeightMm = 14f),
                    PlacedEyeItem("i2", asset.id, pageIndex = 0, centerXMm = 40f, centerYMm = 20f, printedWidthMm = 14f, printedHeightMm = 14f, targetWidthMm = 14f, targetHeightMm = 14f)
                )
            )
            val config = LayoutConfig(paperWidthMm = 60f, paperHeightMm = 40f, dpi = 600)
            val outputFile = File(exportDir, "sheet_600dpi.png")

            val result = SheetExporter.exportPrintPng(
                context = RuntimeEnvironment.getApplication(),
                page = page,
                assetsById = mapOf(asset.id to asset),
                config = config,
                outputFile = outputFile
            )

            assertTrue("Expected PNG file to exist", result.file.exists())
            assertTrue("Expected PNG file to be non-empty", result.file.length() > 0L)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(outputFile.absolutePath, bounds)
            assertEquals(result.widthPx, bounds.outWidth)
            assertEquals(result.heightPx, bounds.outHeight)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    @Config(sdk = [34], manifest = Config.NONE, shadows = [TestShadowPdfDocument::class])
    fun exportPrintPdf_twoPagesWithUpscaledEye_completesWithoutUnfinishedPageError() = runBlocking {
        val tempRoot = Files.createTempDirectory("lumi_pdf_regress_").toFile()
        try {
            val inputDir = File(tempRoot, "inputs")
            val exportDir = File(tempRoot, "exports")
            val eyeFile = createPaintedIrisFile(inputDir, "small_eye.png", 120, 120, Color.rgb(185, 70, 95))
            val asset = makeSmallEyeAsset(eyeFile, 120, 120, diameterMm = 14f)

            val pages = listOf(
                LayoutPage(
                    pageIndex = 0,
                    widthMm = 60f,
                    heightMm = 40f,
                    items = listOf(
                        PlacedEyeItem("p1_i1", asset.id, pageIndex = 0, centerXMm = 30f, centerYMm = 20f, printedWidthMm = 14f, printedHeightMm = 14f, targetWidthMm = 14f, targetHeightMm = 14f)
                    )
                ),
                LayoutPage(
                    pageIndex = 1,
                    widthMm = 60f,
                    heightMm = 40f,
                    items = listOf(
                        PlacedEyeItem("p2_i1", asset.id, pageIndex = 1, centerXMm = 30f, centerYMm = 20f, printedWidthMm = 14f, printedHeightMm = 14f, targetWidthMm = 14f, targetHeightMm = 14f)
                    )
                )
            )
            val plan = LayoutPlan(
                pages = pages,
                statistics = LayoutStatistics(totalActiveItems = 2, pageCount = 2)
            )
            val config = LayoutConfig(paperWidthMm = 60f, paperHeightMm = 40f, dpi = 600)
            val pdfFile = File(exportDir, "sheet_2pages.pdf")

            val out = SheetExporter.exportPrintPdf(
                context = RuntimeEnvironment.getApplication(),
                plan = plan,
                assetsById = mapOf(asset.id to asset),
                config = config,
                outputFile = pdfFile
            )

            assertTrue("Expected PDF file to exist", out.exists())
            assertTrue("Expected PDF file to be non-empty", out.length() > 0L)
            val content = out.readText()
            assertTrue("Expected 2 PDF pages in output", content.contains("Page 1:") && content.contains("Page 2:"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun harmonizePairedBitmapsInPlace_mismatchedPairDimensions_equalizesBothFiles() = runBlocking {
        val tempRoot = Files.createTempDirectory("lumi_pair_harmonize_").toFile()
        try {
            val leftFile = createPaintedIrisFile(tempRoot, "pair_left.png", 180, 180, Color.rgb(70, 140, 220))
            val rightFile = createPaintedIrisFile(tempRoot, "pair_right.png", 200, 180, Color.rgb(70, 140, 220))

            val measurement = ImageImportHelper.harmonizePairedBitmapsInPlace(
                leftFile = leftFile,
                rightFile = rightFile,
                leftVerticalRatio = 0.88f,
                rightVerticalRatio = 0.88f
            )

            assertNotNull("Expected valid pair harmonization measurement", measurement)
            assertEquals(200, measurement!!.widthPx)
            assertEquals(180, measurement.heightPx)

            val decodedLeft = BitmapFactory.decodeFile(leftFile.absolutePath)
            val decodedRight = BitmapFactory.decodeFile(rightFile.absolutePath)
            try {
                assertNotNull(decodedLeft)
                assertNotNull(decodedRight)
                assertEquals(200, decodedLeft!!.width)
                assertEquals(180, decodedLeft.height)
                assertEquals(200, decodedRight!!.width)
                assertEquals(180, decodedRight.height)
            } finally {
                decodedLeft?.recycle()
                decodedRight?.recycle()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun exportPrintPng_withCalibrationRulerEnabled_rendersCleanly() = runBlocking {
        val tempRoot = Files.createTempDirectory("lumi_ruler_regress_").toFile()
        try {
            val inputDir = File(tempRoot, "inputs")
            val exportDir = File(tempRoot, "exports")
            val eyeFile = createPaintedIrisFile(inputDir, "ruler_eye.png", 140, 140, Color.rgb(110, 180, 130))
            val asset = makeSmallEyeAsset(eyeFile, 140, 140, diameterMm = 12f)

            val margins = MarginsMm(top = 8f, bottom = 8f, left = 8f, right = 8f)
            val config = LayoutConfig(
                paperWidthMm = 70f,
                paperHeightMm = 45f,
                dpi = 300,
                margins = margins,
                guides = PrintGuidesConfig(
                    cutCircleEnabled = false,
                    crosshairEnabled = false,
                    irisGuideEnabled = false,
                    labelEnabled = false,
                    colorCalibrationBarEnabled = false,
                    calibrationRulerEnabled = true
                )
            )
            val page = LayoutPage(
                pageIndex = 0,
                widthMm = 70f,
                heightMm = 45f,
                items = listOf(
                    PlacedEyeItem("r1", asset.id, pageIndex = 0, centerXMm = 35f, centerYMm = 25f, printedWidthMm = 12f, printedHeightMm = 12f, targetWidthMm = 12f, targetHeightMm = 12f)
                )
            )
            val outputFile = File(exportDir, "sheet_ruler.png")

            val result = SheetExporter.exportPrintPng(
                context = RuntimeEnvironment.getApplication(),
                page = page,
                assetsById = mapOf(asset.id to asset),
                config = config,
                outputFile = outputFile
            )

            assertTrue(result.file.exists() && result.file.length() > 0L)
            val rendered = BitmapFactory.decodeFile(outputFile.absolutePath)
            assertNotNull(rendered)
            try {
                val pxPerMm = result.actualDpi / 25.4f
                val topStripEndY = (margins.top * pxPerMm * 0.9f).toInt().coerceIn(1, rendered!!.height)
                var darkHeaderPixels = 0
                for (y in 0 until topStripEndY) {
                    for (x in 0 until rendered.width) {
                        val c = rendered.getPixel(x, y)
                        val r = Color.red(c)
                        val g = Color.green(c)
                        val b = Color.blue(c)
                        if (r < 220 || g < 220 || b < 220) {
                            darkHeaderPixels++
                        }
                    }
                }
                assertTrue(
                    "Expected 50mm calibration ruler pixels in top header margin, found $darkHeaderPixels",
                    darkHeaderPixels > 50
                )
            } finally {
                rendered?.recycle()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun imageMetadataHelper_parsesPngPhysAndJpegJfifAndPsdResolutionDpi() {
        // Synthetic PNG with pHYs chunk = 23622 px/m (~600 DPI)
        val pngBytes = byteArrayOf(
            0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
            0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x09, // length = 9
            'p'.code.toByte(), 'H'.code.toByte(), 'Y'.code.toByte(), 's'.code.toByte(),
            0x00, 0x00, 0x5C, 0x46, // 23622
            0x00, 0x00, 0x5C, 0x46, // 23622
            0x01,                   // unit = meter
            0x00, 0x00, 0x00, 0x00  // dummy crc
        )
        val pngDpi = ImageMetadataHelper.readPhysicalDpi(pngBytes)
        assertNotNull(pngDpi)
        assertEquals(600.0, pngDpi!!.first, 0.5)
        assertEquals(600.0, pngDpi.second, 0.5)

        // Synthetic JPEG APP0 JFIF with 300 DPI (units = 1)
        val jpegBytes = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x10, // length = 16
            'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0x00,
            0x01, 0x01, // version 1.1
            0x01,       // units = dots per inch
            0x01, 0x2C, // Xdensity = 300
            0x01, 0x2C, // Ydensity = 300
            0x00, 0x00
        )
        val jpegDpi = ImageMetadataHelper.readPhysicalDpi(jpegBytes)
        assertNotNull(jpegDpi)
        assertEquals(300.0, jpegDpi!!.first, 0.1)
        assertEquals(300.0, jpegDpi.second, 0.1)

        // Synthetic PSD 8BPS with 0x03ED 900.0 PPI (900 * 65536 = 0x03840000)
        val psdHeader = ByteArray(26 + 4 + 4 + 28)
        psdHeader[0] = '8'.code.toByte(); psdHeader[1] = 'B'.code.toByte()
        psdHeader[2] = 'P'.code.toByte(); psdHeader[3] = 'S'.code.toByte()
        // colorModeLen = 0 at offset 26..29; resourcesLen = 28 at offset 30..33
        psdHeader[33] = 28
        var p = 34
        psdHeader[p++] = '8'.code.toByte(); psdHeader[p++] = 'B'.code.toByte()
        psdHeader[p++] = 'I'.code.toByte(); psdHeader[p++] = 'M'.code.toByte()
        psdHeader[p++] = 0x03; psdHeader[p++] = 0xED.toByte()
        psdHeader[p++] = 0; psdHeader[p++] = 0 // empty pascal name
        psdHeader[p++] = 0; psdHeader[p++] = 0; psdHeader[p++] = 0; psdHeader[p++] = 16 // dataLen = 16
        psdHeader[p++] = 0x03; psdHeader[p++] = 0x84.toByte(); psdHeader[p++] = 0x00; psdHeader[p++] = 0x00 // hRes = 900.0
        psdHeader[p++] = 0x00; psdHeader[p++] = 0x01 // ppi
        psdHeader[p++] = 0x00; psdHeader[p++] = 0x02 // cm
        psdHeader[p++] = 0x03; psdHeader[p++] = 0x84.toByte(); psdHeader[p++] = 0x00; psdHeader[p++] = 0x00 // vRes = 900.0
        psdHeader[p++] = 0x00; psdHeader[p++] = 0x01 // ppi
        psdHeader[p++] = 0x00; psdHeader[p++] = 0x02 // cm
        val psdDpi = ImageMetadataHelper.readPhysicalDpi(psdHeader)
        assertNotNull(psdDpi)
        assertEquals(900.0, psdDpi!!.first, 0.1)
        assertEquals(900.0, psdDpi.second, 0.1)
    }

    @Test
    fun exportPrintPng_withConcentricEyeBase_rendersFullPipelineAtExactPhysicalDimensions() = runBlocking {
        val tempRoot = Files.createTempDirectory("lumi_eyebase_").toFile()
        try {
            val inputDir = File(tempRoot, "inputs")
            val exportDir = File(tempRoot, "exports")
            val eyeFile = createPaintedIrisFile(inputDir, "stem.png", 120, 120, Color.rgb(30, 90, 230))
            val asset = makeSmallEyeAsset(eyeFile, 120, 120, diameterMm = 8f)

            val config = LayoutConfig(
                paperWidthMm = 40f,
                paperHeightMm = 40f,
                dpi = 300,
                eyeBase = EyeBaseConfig(
                    enabled = true,
                    defaultDiameterMm = 18f,
                    colorArgb = Color.rgb(255, 190, 220),
                    softRimShadowEnabled = true,
                    softRimShadowStrength = 0.3f,
                    stemGuideEnabled = true
                ),
                guides = PrintGuidesConfig(
                    cutCircleEnabled = true,
                    crosshairEnabled = true,
                    irisGuideEnabled = true,
                    labelEnabled = true,
                    colorCalibrationBarEnabled = false
                )
            )
            val page = LayoutPage(
                pageIndex = 0,
                widthMm = 40f,
                heightMm = 40f,
                items = listOf(
                    PlacedEyeItem(
                        instanceId = "eb_1",
                        assetId = asset.id,
                        pageIndex = 0,
                        centerXMm = 20f,
                        centerYMm = 20f,
                        printedWidthMm = 18f,
                        printedHeightMm = 18f,
                        targetWidthMm = 18f,
                        targetHeightMm = 18f,
                        stemPrintedWidthMm = 8f,
                        stemPrintedHeightMm = 8f,
                        printedBaseDiameterMm = 18f,
                        label = "#01 8mm / 底18mm"
                    )
                )
            )
            val outFile = File(exportDir, "eyebase_sheet.png")
            val result = SheetExporter.exportPrintPng(
                context = RuntimeEnvironment.getApplication(),
                page = page,
                assetsById = mapOf(asset.id to asset),
                config = config,
                outputFile = outFile,
                includeIrisGuide = true
            )
            assertTrue(result.file.exists() && result.file.length() > 0L)
            assertEquals(300, result.actualDpi)
            val rendered = BitmapFactory.decodeFile(result.file.absolutePath)
            assertNotNull(rendered)
            try {
                // 40mm @ 300 DPI = 472px
                assertEquals(472, rendered!!.width)
                assertEquals(472, rendered.height)
            } finally {
                rendered?.recycle()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun exportPrintAndShowcasePsdWithWriter_withEyeBase_emitsAllEditableLayers() = runBlocking {
        val tempRoot = Files.createTempDirectory("lumi_psd_passes_").toFile()
        try {
            val inputDir = File(tempRoot, "inputs")
            val exportDir = File(tempRoot, "exports")
            val eyeFile = createPaintedIrisFile(inputDir, "psd_stem.png", 100, 100, Color.rgb(60, 150, 240))
            val asset = makeSmallEyeAsset(eyeFile, 100, 100, diameterMm = 8f)

            val config = LayoutConfig(
                paperWidthMm = 40f,
                paperHeightMm = 40f,
                dpi = 150,
                colorMode = OutputColorMode.CMYK,
                eyeBase = EyeBaseConfig(enabled = true, defaultDiameterMm = 16f),
                guides = PrintGuidesConfig(cutCircleEnabled = true, labelEnabled = false, colorCalibrationBarEnabled = false)
            )
            val page = LayoutPage(
                pageIndex = 0,
                widthMm = 40f,
                heightMm = 40f,
                items = listOf(
                    PlacedEyeItem(
                        instanceId = "p1",
                        assetId = asset.id,
                        centerXMm = 20f,
                        centerYMm = 20f,
                        printedWidthMm = 16f,
                        printedHeightMm = 16f,
                        targetWidthMm = 16f,
                        targetHeightMm = 16f,
                        stemPrintedWidthMm = 8f,
                        stemPrintedHeightMm = 8f,
                        printedBaseDiameterMm = 16f
                    )
                )
            )
            val capturedPrintLayers = mutableListOf<String>()
            var capturedColorMode: OutputColorMode? = null
            val printOut = File(exportDir, "print_multi.psd")
            val printRes = SheetExporter.exportPrintPsdWithWriter(
                context = RuntimeEnvironment.getApplication(),
                page = page,
                assetsById = mapOf(asset.id to asset),
                config = config,
                outputFile = printOut,
                writeSingleLayer = { _, _, _, _, _ -> error("Should use multi-layer path when eye base is active") },
                encodePassLayer = { bmp, name, mode ->
                    assertTrue(!bmp.isRecycled)
                    capturedPrintLayers += name
                    capturedColorMode = mode
                    name
                },
                writeMultiLayer = { merged, layers, _, _, outFile ->
                    assertTrue(!merged.isRecycled)
                    outFile.writeBytes("PSD_OK:${layers.joinToString(",")}".toByteArray())
                }
            )
            assertEquals(4, printRes.layerCount)
            assertEquals(OutputColorMode.CMYK, capturedColorMode)
            assertEquals(listOf("画布底色层", "眼底垫片层", "眼柄图案层", "裁切与标号辅助层"), capturedPrintLayers)

            val showcasePlan = ShowcasePlan(
                widthPx = 600,
                heightPx = 700,
                columns = 1,
                rows = 1,
                cards = listOf(ShowcaseCardItem(asset.id, asset.name, asset.code, "8mm / 底16mm", 0, 0))
            )
            val capturedShowcaseLayers = mutableListOf<String>()
            val showcaseOut = File(exportDir, "showcase_multi.psd")
            val scRes = SheetExporter.exportShowcasePsdWithWriter(
                context = RuntimeEnvironment.getApplication(),
                plan = showcasePlan,
                assetsById = mapOf(asset.id to asset),
                config = config,
                outputFile = showcaseOut,
                writeSingleLayer = { _, _, _, _, _ -> error("Should use multi-layer path when eye base is active") },
                encodePassLayer = { bmp, name, _ ->
                    assertTrue(!bmp.isRecycled)
                    capturedShowcaseLayers += name
                    name
                },
                writeMultiLayer = { merged, layers, _, _, outFile ->
                    assertTrue(!merged.isRecycled)
                    outFile.writeBytes("SC_PSD_OK:${layers.joinToString(",")}".toByteArray())
                }
            )
            assertEquals(4, scRes.layerCount)
            assertEquals(listOf("背景与卡片层", "眼底垫片层", "眼柄图案层", "文字与水印层"), capturedShowcaseLayers)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
