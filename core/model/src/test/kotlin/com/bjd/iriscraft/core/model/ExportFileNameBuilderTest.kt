package com.bjd.iriscraft.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportFileNameBuilderTest {

    private fun sampleAsset(group: String, mm: Float) = EyeAsset(
        id = "a1",
        name = "星海",
        localBitmapPath = "/tmp/a1.png",
        nominalDiameterMm = mm,
        targetWidthMm = mm,
        targetHeightMm = mm,
        importGroupId = "g_$group",
        importGroupName = group
    )

    @Test
    fun `default template builds clean group-size-tag filename`() {
        val name = ExportFileNameBuilder.buildBaseName(
            naming = ExportNamingConfig(template = "{group}-{size}-{tag}", exportTag = "水贴"),
            assets = listOf(sampleAsset("列", 13f)),
            config = LayoutConfig(dpi = 900, colorMode = OutputColorMode.CMYK)
        )
        assertEquals("列-13-水贴", name)
    }

    @Test
    fun `omits empty tag without dangling separators and supports multi-page suffix`() {
        val name = ExportFileNameBuilder.buildBaseName(
            naming = ExportNamingConfig(template = "{group}-{size}-{tag}-{color}-{dpi}", exportTag = ""),
            assets = listOf(sampleAsset("星海", 7f), sampleAsset("星海", 8f)),
            config = LayoutConfig(dpi = 1200, colorMode = OutputColorMode.CMYK),
            pageIndexZeroBased = 1,
            totalPages = 3
        )
        assertEquals("星海-7+8-CMYK-1200dpi-P2", name)
    }

    @Test
    fun `sanitizes illegal characters and reserved Windows filenames`() {
        val cleaned = ExportFileNameBuilder.sanitizeFileName("a/b:c*d?e\"f<g>h|i")
        assertFalse(cleaned.contains('/'))
        assertFalse(cleaned.contains(':'))
        assertFalse(cleaned.contains('*'))
        val reserved = ExportFileNameBuilder.sanitizeFileName("CON")
        assertTrue(reserved.endsWith("_file"))
    }
}
