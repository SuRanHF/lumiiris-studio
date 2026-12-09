package com.bjd.iriscraft.feature.workspace

import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeMetrics
import com.bjd.iriscraft.core.model.EyeSourceType
import com.bjd.iriscraft.core.model.PsdLayerNode
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Factory helpers for constructing calibrated [EyeAsset] instances across multi-size generation and
 * multi-eye split/pair import flows without duplicating optical calibration setup.
 */
internal object WorkspaceAssetFactory {

    fun createMultiSizeAssets(
        baseAsset: EyeAsset,
        existingCount: Int,
        sizesMm: List<Float>,
        countPerSize: Int
    ): List<EyeAsset> {
        val sortedSizes = sizesMm.map { it.coerceIn(3f, 100f) }.distinct().sorted()
        val countEach = countPerSize.coerceIn(1, 200)
        return sortedSizes.mapIndexed { idx, mm ->
            val mmLabel = if (abs(mm - roundToIntOrSame(mm)) < 0.05f) {
                "${mm.roundToInt()}mm"
            } else {
                "${"%.1f".format(mm)}mm"
            }
            val raw = baseAsset.copy(
                id = "msz_${UUID.randomUUID().toString().take(8)}",
                name = "${baseAsset.name.take(12)}_$mmLabel",
                code = "#%02d".format(existingCount + idx + 1),
                desiredCount = countEach
            )
            EyeMetrics.applyCalibratedVerticalDiameter(raw, mm)
        }
    }

    private fun roundToIntOrSame(value: Float): Float = value.roundToInt().toFloat()

    fun createPairedSplitAsset(
        id: String = "pair_${UUID.randomUUID().toString().take(8)}",
        name: String,
        code: String,
        sourceType: EyeSourceType,
        leftBitmapPath: String,
        rightBitmapPath: String,
        psdSourcePath: String?,
        psdLayers: List<PsdLayerNode>,
        psdGroupId: String?,
        widthPx: Int,
        heightPx: Int,
        verticalContentRatio: Float,
        targetVerticalMm: Float,
        sourceDpi: Float = 0f,
        importGroupId: String? = null,
        importGroupName: String? = null
    ): EyeAsset = EyeMetrics.applyCalibratedVerticalDiameter(
        EyeAsset(
            id = id,
            name = name,
            code = code,
            sourceType = sourceType,
            localBitmapPath = leftBitmapPath,
            pairedRightBitmapPath = rightBitmapPath,
            psdSourcePath = psdSourcePath,
            psdLayers = psdLayers,
            psdGroupId = psdGroupId,
            originalWidthPx = widthPx,
            originalHeightPx = heightPx,
            verticalContentRatio = verticalContentRatio,
            sourceDpi = sourceDpi,
            importGroupId = importGroupId,
            importGroupName = importGroupName
        ),
        targetVerticalMm
    )

    fun createSingleSplitAsset(
        idPrefix: String,
        name: String,
        code: String,
        sourceType: EyeSourceType,
        bitmapPath: String,
        psdSourcePath: String?,
        psdLayers: List<PsdLayerNode>,
        psdGroupId: String?,
        widthPx: Int,
        heightPx: Int,
        verticalContentRatio: Float,
        targetVerticalMm: Float,
        sourceDpi: Float = 0f,
        importGroupId: String? = null,
        importGroupName: String? = null
    ): EyeAsset = EyeMetrics.applyCalibratedVerticalDiameter(
        EyeAsset(
            id = "${idPrefix}_${UUID.randomUUID().toString().take(8)}",
            name = name,
            code = code,
            sourceType = sourceType,
            localBitmapPath = bitmapPath,
            psdSourcePath = psdSourcePath,
            psdLayers = psdLayers,
            psdGroupId = psdGroupId,
            originalWidthPx = widthPx,
            originalHeightPx = heightPx,
            verticalContentRatio = verticalContentRatio,
            sourceDpi = sourceDpi,
            importGroupId = importGroupId,
            importGroupName = importGroupName
        ),
        targetVerticalMm
    )
}
