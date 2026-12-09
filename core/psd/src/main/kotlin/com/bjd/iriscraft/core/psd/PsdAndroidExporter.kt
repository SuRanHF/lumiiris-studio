package com.bjd.iriscraft.core.psd

import android.graphics.Bitmap
import com.bjd.iriscraft.core.model.OutputColorMode
import java.io.File

/**
 * Android [Bitmap] bridge for [PsdDocumentWriter].
 * Streams pixels row-by-row via [Bitmap.getPixels] so high-DPI mobile exports never copy
 * the entire ARGB canvas into a giant heap [IntArray].
 */
object PsdAndroidExporter {

    fun encodeLayer(
        bitmap: Bitmap,
        layerName: String,
        colorMode: OutputColorMode = OutputColorMode.RGB
    ): EncodedPsdLayer {
        require(!bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
            "无效的位图，无法编码 PSD 图层。"
        }
        val w = bitmap.width
        val h = bitmap.height
        return PsdDocumentWriter.encodeLayerRowByRow(
            width = w,
            height = h,
            layerName = layerName,
            colorMode = colorMode
        ) { y, rowOut ->
            bitmap.getPixels(rowOut, 0, w, 0, y, w, 1)
        }
    }

    fun writeSingleLayerPsd(
        bitmap: Bitmap,
        outputFile: File,
        dpi: Double = 300.0,
        layerName: String = "璃瞳 1:1 印刷排版",
        colorMode: OutputColorMode = OutputColorMode.RGB
    ) {
        val encoded = encodeLayer(bitmap, layerName, colorMode)
        writeMultiLayerPsd(
            mergedCompositeBitmap = bitmap,
            layersBottomToTop = listOf(encoded),
            outputFile = outputFile,
            dpi = dpi,
            colorMode = colorMode
        )
    }

    fun writeMultiLayerPsd(
        mergedCompositeBitmap: Bitmap,
        layersBottomToTop: List<EncodedPsdLayer>,
        outputFile: File,
        dpi: Double = 300.0,
        colorMode: OutputColorMode = OutputColorMode.RGB
    ) {
        require(!mergedCompositeBitmap.isRecycled && mergedCompositeBitmap.width > 0 && mergedCompositeBitmap.height > 0) {
            "无效的合并位图，无法导出 PSD。"
        }
        val w = mergedCompositeBitmap.width
        val h = mergedCompositeBitmap.height
        PsdDocumentWriter.writeMultiLayerPsd(
            width = w,
            height = h,
            fillMergedRowArgb = { y, rowOut ->
                mergedCompositeBitmap.getPixels(rowOut, 0, w, 0, y, w, 1)
            },
            layersBottomToTop = layersBottomToTop,
            outputFile = outputFile,
            dpi = dpi,
            colorMode = colorMode
        )
    }
}
