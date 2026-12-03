package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class EyeSourceType {
    IMAGE,
    PSD_COMPOSITE,
    PSD_LAYER_COMPOSE,
    PSD_EXTRACTED_ITEM,
    DERIVED_COLOR_VARIANT
}

@Serializable
data class PsdLayerNode(
    val id: String,
    val name: String,
    val depth: Int,
    val isGroup: Boolean,
    val visible: Boolean,
    val opacity: Float, // 0f..1f
    val blendKey: String,
    val boundsLeft: Int,
    val boundsTop: Int,
    val boundsRight: Int,
    val boundsBottom: Int,
    val parentGroupId: String? = null
)

@Serializable
data class ColorAdjustment(
    val hueShiftDeg: Float = 0f,      // -180..180
    val saturation: Float = 1f,       // 0..2
    val brightness: Float = 0f,       // -1..1
    val contrast: Float = 1f          // 0.2..2
) {
    val isIdentity: Boolean
        get() = hueShiftDeg == 0f && saturation == 1f && brightness == 0f && contrast == 1f
}

@Serializable
data class WhiteBgRemovalConfig(
    val enabled: Boolean = false,
    val threshold: Float = 0.90f, // 0.6..0.99 luminance threshold
    val feather: Float = 0.08f
)

@Serializable
data class OverlayConfig(
    val overlayId: String? = null,
    val opacity: Float = 0.85f
)

/**
 * Single eye / iris graphic asset imported into the studio project.
 */
@Serializable
data class EyeAsset(
    val id: String,
    val name: String,
    val code: String = "#01",
    val sourceType: EyeSourceType = EyeSourceType.IMAGE,
    val localBitmapPath: String,
    val pairedRightBitmapPath: String? = null,
    val psdSourcePath: String? = null,
    val psdGroupId: String? = null,
    val psdLayers: List<PsdLayerNode> = emptyList(),
    val originalWidthPx: Int = 1000,
    val originalHeightPx: Int = 1000,
    val nominalDiameterMm: Float = 14.0f,
    val verticalContentRatio: Float = 1.0f,
    val targetWidthMm: Float = 14.0f,
    val targetHeightMm: Float = 14.0f,
    val lockAspectRatio: Boolean = true,
    val irisRatio: Float = 0.52f,
    val rotationDeg: Float = 0f,
    val mirrorHorizontal: Boolean = false,
    val desiredCount: Int = 4, // Pairs in PAIR mode, singles in SINGLE mode
    val colorAdjustment: ColorAdjustment = ColorAdjustment(),
    val whiteBgRemoval: WhiteBgRemovalConfig = WhiteBgRemovalConfig(),
    val circularCrop: Boolean = false,
    val overlay: OverlayConfig = OverlayConfig()
) {
    val isPairedAsset: Boolean
        get() = !pairedRightBitmapPath.isNullOrBlank()

    fun bitmapPathFor(isRightEyeInPair: Boolean): String =
        if (isRightEyeInPair && !pairedRightBitmapPath.isNullOrBlank()) pairedRightBitmapPath else localBitmapPath
}

object EyeMetrics {
    /**
     * Adjusts [EyeAsset.targetHeightMm] & proportional [EyeAsset.targetWidthMm] so the actual
     * measured eye/dot pixels occupy [verticalHeightMm] top-to-bottom without squashing.
     */
    fun applyCalibratedVerticalDiameter(asset: EyeAsset, verticalHeightMm: Float): EyeAsset {
        val safeMm = verticalHeightMm.coerceIn(3f, 100f)
        val ratio = asset.verticalContentRatio.coerceIn(0.25f, 1.0f)
        val canvasH = (safeMm / ratio).coerceIn(3f, 400f)
        val aspect = if (asset.originalWidthPx > 0 && asset.originalHeightPx > 0) {
            asset.originalWidthPx.toFloat() / asset.originalHeightPx.toFloat()
        } else {
            1f
        }
        val canvasW = if (asset.lockAspectRatio) {
            (canvasH * aspect).coerceIn(3f, 400f)
        } else {
            asset.targetWidthMm
        }
        return asset.copy(
            nominalDiameterMm = safeMm,
            targetWidthMm = canvasW,
            targetHeightMm = canvasH
        )
    }

    /**
     * Computes centered proportional draw dimensions inside [boxW] x [boxH] so paired or
     * legacy bitmaps with slightly mismatched aspect ratios are never squashed/stretched
     * when [lockAspectRatio] is true.
     */
    fun fitProportionalBox(
        bmpW: Int,
        bmpH: Int,
        boxW: Float,
        boxH: Float,
        lockAspectRatio: Boolean
    ): Pair<Float, Float> {
        if (!lockAspectRatio || bmpW <= 0 || bmpH <= 0 || boxW <= 0f || boxH <= 0f) {
            return boxW to boxH
        }
        val bmpAspect = bmpW.toFloat() / bmpH.toFloat()
        val boxAspect = boxW / boxH
        if (kotlin.math.abs(bmpAspect - boxAspect) <= 0.015f) {
            return boxW to boxH
        }
        return if (bmpAspect > boxAspect) {
            boxW to (boxW / bmpAspect)
        } else {
            (boxH * bmpAspect) to boxH
        }
    }
}

@Serializable
data class ColorVariantPreset(
    val name: String,
    val hueShiftDeg: Float,
    val saturation: Float = 1f,
    val brightness: Float = 0f
)

object CuratedBjdColorVariants {
    val presets: List<ColorVariantPreset> = listOf(
        ColorVariantPreset("樱花粉", -45f, 1.1f, 0.04f),
        ColorVariantPreset("冰海蓝", 165f, 1.08f, 0.02f),
        ColorVariantPreset("琥珀金", 32f, 1.15f, 0.03f),
        ColorVariantPreset("紫罗兰", -110f, 1.05f, 0f),
        ColorVariantPreset("翡翠绿", 110f, 1.1f, -0.02f),
        ColorVariantPreset("薄荷青", 138f, 1.02f, 0.05f),
        ColorVariantPreset("酒红魅", -15f, 1.2f, -0.04f),
        ColorVariantPreset("冷烟灰", 0f, 0.25f, 0.04f)
    )
}
