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
    val overlay: OverlayConfig = OverlayConfig(),
    val sourceDpi: Float = 0f,
    val importGroupId: String? = null,
    val importGroupName: String? = null,
    val enabled: Boolean = true,
    val layoutWeight: Float = 1.0f,
    val groupLayoutWeight: Float = 1.0f,
    val eyeBaseEnabledOverride: Boolean? = null,
    val eyeBaseDiameterMmOverride: Float? = null,
    val colorFamilyId: String? = null,
    val colorFamilyName: String? = null,
    val colorFamilyHex: String? = null,
    val sourceIccProfilePath: String? = null,
    val rightEyeMirrorOverride: Boolean? = null
) {
    val isPairedAsset: Boolean
        get() = !pairedRightBitmapPath.isNullOrBlank()

    val hasColorFamily: Boolean
        get() = !colorFamilyId.isNullOrBlank()

    val effectiveImportGroupId: String
        get() = when {
            !importGroupId.isNullOrBlank() -> importGroupId
            !psdGroupId.isNullOrBlank() -> "psd_$psdGroupId"
            else -> "igrp_default"
        }

    val effectiveImportGroupName: String
        get() = importGroupName?.takeIf { it.isNotBlank() } ?: "默认素材组"

    val effectiveLayoutWeight: Float
        get() = layoutWeight.coerceIn(0.2f, 5.0f)

    val effectiveGroupLayoutWeight: Float
        get() = groupLayoutWeight.coerceIn(0.2f, 5.0f)

    val originalPhysicalHeightMm: Float
        get() {
            val effDpi = if (sourceDpi > 1f) sourceDpi.toDouble() else 300.0
            val rawH = (originalHeightPx.coerceAtLeast(1) * 25.4 / effDpi).toFloat() *
                verticalContentRatio.coerceIn(0.25f, 1.0f)
            return rawH.coerceIn(1f, 200f)
        }

    companion object {
        const val MIN_LAYOUT_WEIGHT_DELTA = -4
        const val MAX_LAYOUT_WEIGHT_DELTA = 10

        /** Converts PC v1.3.6 integer delta (-4..+10) into exact weight multiplier (0.2x..3.5x). */
        fun weightFromDelta(delta: Int): Float {
            val clamped = delta.coerceIn(MIN_LAYOUT_WEIGHT_DELTA, MAX_LAYOUT_WEIGHT_DELTA)
            return if (clamped >= 0) 1.0f + 0.25f * clamped else 1.0f + 0.20f * clamped
        }
    }

    fun isEyeBaseActive(globalBase: EyeBaseConfig): Boolean =
        eyeBaseEnabledOverride ?: globalBase.enabled

    fun effectiveEyeBaseDiameterMm(globalBase: EyeBaseConfig): Float =
        (eyeBaseDiameterMmOverride ?: globalBase.defaultDiameterMm).coerceIn(2f, 200f)

    fun bitmapPathFor(isRightEyeInPair: Boolean): String =
        if (isRightEyeInPair && !pairedRightBitmapPath.isNullOrBlank()) pairedRightBitmapPath else localBitmapPath

    /**
     * Resolves whether the right eye in a placed pair should be rendered horizontally mirrored.
     * - [rightEyeMirrorOverride] == true: right eye mirrors relative to left eye (works for both single & paired assets)
     * - [rightEyeMirrorOverride] == false: right eye never adds extra mirror relative to left eye
     * - [rightEyeMirrorOverride] == null: inherits global [globalPairRightEyeMirror] for single-image assets,
     *   and keeps paired L+R assets unflipped relative to their source bitmaps.
     */
    fun resolveRightEyeMirrorHorizontal(globalPairRightEyeMirror: Boolean): Boolean {
        val rightMirrorRelative = rightEyeMirrorOverride ?: if (isPairedAsset) false else globalPairRightEyeMirror
        return mirrorHorizontal xor rightMirrorRelative
    }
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
     * Restores an asset's 1:1 physical print size from its embedded physical DPI (pHYs / JFIF / PSD 0x03ED),
     * falling back to 300 DPI when no embedded DPI metadata is available.
     */
    fun applyOriginalPhysicalSize(
        asset: EyeAsset,
        ppiX: Double = 0.0,
        ppiY: Double = 0.0
    ): EyeAsset {
        val effX = when {
            ppiX > 1.0 -> ppiX
            asset.sourceDpi > 1f -> asset.sourceDpi.toDouble()
            else -> 300.0
        }
        val effY = if (ppiY > 1.0) ppiY else effX
        val canvasW = (asset.originalWidthPx.coerceAtLeast(1) * 25.4 / effX).toFloat().coerceIn(1f, 300f)
        val canvasH = (asset.originalHeightPx.coerceAtLeast(1) * 25.4 / effY).toFloat().coerceIn(1f, 300f)
        val ratio = asset.verticalContentRatio.coerceIn(0.25f, 1.0f)
        val nominalMm = (canvasH * ratio).coerceIn(1f, 200f)
        val roundedDpi = (kotlin.math.round(effY * 100.0) / 100.0).toFloat()
        return asset.copy(
            sourceDpi = roundedDpi,
            nominalDiameterMm = nominalMm,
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
