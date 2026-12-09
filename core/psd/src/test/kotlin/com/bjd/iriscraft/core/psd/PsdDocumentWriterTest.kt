package com.bjd.iriscraft.core.psd

import com.bjd.iriscraft.core.model.OutputColorMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PsdDocumentWriterTest {

    private val parser = PsdBinaryParser()

    @Test
    fun writeSingleLayerRgbPsd_roundTripsHeaderDpiUnicodeLayerNameAndPixels() {
        val tempDir = Files.createTempDirectory("psd_writer_rgb_").toFile()
        try {
            val w = 48
            val h = 32
            val pixels = IntArray(w * h) { idx ->
                val x = idx % w
                val y = idx / w
                if (x < w / 2 && y < h / 2) 0xFFE63946.toInt() else 0xFFFFFFFF.toInt()
            }
            val outFile = File(tempDir, "single_rgb.psd")
            PsdDocumentWriter.writeSingleLayerPsd(
                argbPixels = pixels,
                width = w,
                height = h,
                outputFile = outFile,
                dpi = 600.0,
                layerName = "璃瞳 1:1 印刷排版 P1",
                colorMode = OutputColorMode.RGB
            )

            assertTrue(outFile.exists() && outFile.length() > 128)
            val doc = parser.parseMetadata(outFile)
            assertEquals(false, doc.header.isPsb)
            assertEquals(w, doc.header.width)
            assertEquals(h, doc.header.height)
            assertEquals(8, doc.header.depth)
            assertEquals(PsdColorMode.RGB, doc.header.colorMode)
            assertEquals(600, doc.header.dpi)
            assertEquals(1, doc.layersTopToBottom.size)
            assertEquals("璃瞳 1:1 印刷排版 P1", doc.layersTopToBottom.single().node.name)

            val merged = parser.decodeMergedComposite(outFile, doc, maxOutputDimension = 512)!!
            assertEquals(w, merged.width)
            assertEquals(h, merged.height)
            val topLeft = merged.argbPixels[2 * w + 2]
            assertEquals(0xE6, (topLeft ushr 16) and 0xFF)
            assertEquals(0x39, (topLeft ushr 8) and 0xFF)
            assertEquals(0x46, topLeft and 0xFF)
            val bottomRight = merged.argbPixels[(h - 2) * w + (w - 2)]
            assertEquals(0xFF, (bottomRight ushr 16) and 0xFF)
            assertEquals(0xFF, (bottomRight ushr 8) and 0xFF)
            assertEquals(0xFF, bottomRight and 0xFF)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun writeMultiLayerRgbPsd_preservesFourEditableLayersAndUnicodeNames() {
        val tempDir = Files.createTempDirectory("psd_writer_multi_").toFile()
        try {
            val w = 40
            val h = 40
            val bg = IntArray(w * h) { 0xFFFFFFFF.toInt() }
            val eyeBase = IntArray(w * h) { idx ->
                val x = idx % w - 20
                val y = idx / w - 20
                if (x * x + y * y <= 14 * 14) 0xFFFFD6EA.toInt() else 0x00000000
            }
            val stem = IntArray(w * h) { idx ->
                val x = idx % w - 20
                val y = idx / w - 20
                if (x * x + y * y <= 7 * 7) 0xFF2563EB.toInt() else 0x00000000
            }
            val guides = IntArray(w * h) { idx ->
                val x = idx % w
                val y = idx / w
                if (x == 0 || y == 0) 0xFF6B7280.toInt() else 0x00000000
            }
            // Composite merged preview
            val mergedPx = IntArray(w * h) { i ->
                when {
                    (guides[i] ushr 24) > 0 -> guides[i]
                    (stem[i] ushr 24) > 0 -> stem[i]
                    (eyeBase[i] ushr 24) > 0 -> eyeBase[i]
                    else -> bg[i]
                }
            }

            val layersBottomToTop = listOf(
                PsdDocumentWriter.encodeLayerFromArgb(bg, w, h, "画布底色层", OutputColorMode.RGB),
                PsdDocumentWriter.encodeLayerFromArgb(eyeBase, w, h, "眼底垫片层", OutputColorMode.RGB),
                PsdDocumentWriter.encodeLayerFromArgb(stem, w, h, "眼柄图案层", OutputColorMode.RGB),
                PsdDocumentWriter.encodeLayerFromArgb(guides, w, h, "裁切与标号辅助层", OutputColorMode.RGB)
            )
            val outFile = File(tempDir, "multi_rgb.psd")
            PsdDocumentWriter.writeMultiLayerPsd(
                width = w,
                height = h,
                fillMergedRowArgb = { y, rowOut -> System.arraycopy(mergedPx, y * w, rowOut, 0, w) },
                layersBottomToTop = layersBottomToTop,
                outputFile = outFile,
                dpi = 300.0,
                colorMode = OutputColorMode.RGB
            )

            val doc = parser.parseMetadata(outFile)
            assertEquals(4, doc.layersTopToBottom.size)
            assertEquals(
                listOf("裁切与标号辅助层", "眼柄图案层", "眼底垫片层", "画布底色层"),
                doc.layersTopToBottom.map { it.node.name }
            )

            val stemLayer = doc.layersTopToBottom.first { it.node.name == "眼柄图案层" }
            val stemRaster = parser.decodeLayerRaster(outFile, doc, stemLayer, maxOutputDimension = 512)!!
            val centerPx = stemRaster.argbPixels[20 * w + 20]
            assertEquals(0xFF, (centerPx ushr 24) and 0xFF)
            assertEquals(0x25, (centerPx ushr 16) and 0xFF)
            assertEquals(0x63, (centerPx ushr 8) and 0xFF)
            assertEquals(0xEB, centerPx and 0xFF)
            // Outside stem circle must remain transparent
            assertEquals(0, (stemRaster.argbPixels[1 * w + 1] ushr 24) and 0xFF)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun writeTrueCmyk8Psd_outputsFourColorChannelsAndRoundTripsThroughParser() {
        val tempDir = Files.createTempDirectory("psd_writer_cmyk_").toFile()
        try {
            // Pure white maps to 0% ink (255, 255, 255, 255) in Photoshop inverted CMYK
            assertEquals(-1, PsdDocumentWriter.convertSrgbToPsdCmykPacked(255, 255, 255))

            val w = 32
            val h = 32
            val pixels = IntArray(w * h) { idx ->
                val x = idx % w
                if (x < w / 2) 0xFFDC2626.toInt() else 0xFFFFFFFF.toInt()
            }
            val outFile = File(tempDir, "print_cmyk.psd")
            PsdDocumentWriter.writeSingleLayerPsd(
                argbPixels = pixels,
                width = w,
                height = h,
                outputFile = outFile,
                dpi = 900.0,
                layerName = "真 CMYK 印刷层",
                colorMode = OutputColorMode.CMYK
            )

            val doc = parser.parseMetadata(outFile)
            assertEquals(PsdColorMode.CMYK, doc.header.colorMode)
            assertEquals(4, doc.header.channels)
            assertEquals(900, doc.header.dpi)
            assertEquals("真 CMYK 印刷层", doc.layersTopToBottom.single().node.name)

            val merged = parser.decodeMergedComposite(outFile, doc, maxOutputDimension = 512)!!
            val leftRed = merged.argbPixels[16 * w + 4]
            val rightWhite = merged.argbPixels[16 * w + 28]
            val leftR = (leftRed ushr 16) and 0xFF
            val leftG = (leftRed ushr 8) and 0xFF
            val rightR = (rightWhite ushr 16) and 0xFF
            val rightG = (rightWhite ushr 8) and 0xFF
            val rightB = rightWhite and 0xFF
            assertTrue("Expected red channel clearly stronger than green on left half: R=$leftR G=$leftG", leftR > leftG + 80)
            assertTrue("Expected right half near paper white: RGB=($rightR,$rightG,$rightB)", rightR >= 250 && rightG >= 250 && rightB >= 250)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
