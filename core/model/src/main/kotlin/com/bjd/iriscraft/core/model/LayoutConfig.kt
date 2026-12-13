package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class WorkMode(val displayName: String) {
    PRINT("打印生产"),
    SHOWCASE("展示色卡")
}

@Serializable
enum class ArrangementMode(val displayName: String) {
    GRID("标准网格"),
    HONEYCOMB("错位蜂窝")
}

@Serializable
enum class MarginAlignmentMode(val displayName: String) {
    DISTRIBUTE_TO_MARGINS("贴边匀布"),
    ANCHOR_TOP_LEFT("贴齐左上"),
    CENTER_COMPACT("紧凑居中")
}

@Serializable
enum class LayoutUnitMode(val displayName: String) {
    SINGLE("单颗独立"),
    PAIR("左右成对")
}

@Serializable
enum class FillStrategy(val displayName: String) {
    AUTO_FILL_SINGLE("铺满整页（推荐）"),
    MIXED_BATCH("指定数量混排")
}

@Serializable
enum class MultiColorOrderMode(val displayName: String, val patternPreview: String) {
    GROUPED_BLOCKS("同色分块", "红红红 / 蓝蓝蓝（按款分块）"),
    INTERLEAVED("颜色交替", "红蓝绿 / 黑白紫（逐格交替）")
}

@Serializable
enum class GroupSplitDirection(val displayName: String) {
    TOP_BOTTOM("上下分排"),
    LEFT_RIGHT("左右分排")
}

@Serializable
enum class ZoneLabelPlacement(val displayName: String) {
    RIGHT_STRIP("右侧留空"),
    LEFT_STRIP("左侧留空"),
    TOP_STRIP("顶部留空"),
    BOTTOM_STRIP("底部留空"),
    CORNER_TOP_LEFT("左上角留空"),
    CORNER_BOTTOM_RIGHT("右下角留空")
}

@Serializable
data class ZoneLabelOffsetMm(
    val deltaXMm: Float = 0f,
    val deltaYMm: Float = 0f
)

@Serializable
data class ZoneLabelConfig(
    val enabled: Boolean = false,
    val placement: ZoneLabelPlacement = ZoneLabelPlacement.RIGHT_STRIP,
    val reserveBandMm: Float = 12f,
    val fontSizePt: Float = 18f,
    val colorArgb: Int = 0xFF1E293B.toInt(),
    val bold: Boolean = true,
    val prefix: String = "",
    val suffix: String = "",
    val showDividerLine: Boolean = false,
    val customTextByZoneKey: Map<String, String> = emptyMap(),
    val manualOffsetsByZoneKey: Map<String, ZoneLabelOffsetMm> = emptyMap()
)

@Serializable
data class PageZoneLabelItem(
    val zoneKey: String,
    val text: String,
    val centerXMm: Float,
    val centerYMm: Float,
    val boxLeftMm: Float,
    val boxTopMm: Float,
    val boxWidthMm: Float,
    val boxHeightMm: Float,
    val manualOffsetXMm: Float = 0f,
    val manualOffsetYMm: Float = 0f
) {
    val effectiveCenterXMm: Float get() = centerXMm + manualOffsetXMm
    val effectiveCenterYMm: Float get() = centerYMm + manualOffsetYMm
}

@Serializable
enum class CutLineStyle(val displayName: String) {
    SOLID("细实线"),
    DASHED("虚线")
}

@Serializable
enum class OutputColorMode(val displayName: String, val subtitle: String) {
    RGB("RGB 鲜亮", "保留 sRGB 全色域鲜亮色彩，适合屏幕预览与高饱和写真喷墨"),
    CMYK("CMYK 印刷", "屏幕软打样收敛荧光色，导出 PSD 自动生成真 CMYK/8 四色印刷通道")
}

@Serializable
data class MarginsMm(
    val top: Float = 8f,
    val bottom: Float = 8f,
    val left: Float = 8f,
    val right: Float = 8f
)

@Serializable
data class PrintGuidesConfig(
    val cutCircleEnabled: Boolean = true,
    val cutCircleStyle: CutLineStyle = CutLineStyle.DASHED,
    val cutCircleColorArgb: Int = 0xFF6B7280.toInt(),
    val cutCircleStrokeMm: Float = 0.18f,
    val crosshairEnabled: Boolean = false,
    val bleedMm: Float = 0f,
    val irisGuideEnabled: Boolean = true,
    val irisGuideColorArgb: Int = 0x802563EB.toInt(),
    val labelEnabled: Boolean = true,
    val labelFontSizePt: Float = 6.5f,
    val colorCalibrationBarEnabled: Boolean = true,
    val calibrationRulerEnabled: Boolean = false,
    val applyShowcaseWatermark: Boolean = false
)

/**
 * Compensates for optical dome magnification caused by glass cabochons or UV resin domes.
 * Example: when [magnificationFactor] = 1.08f, a 14.0mm target eye is printed at 14.0 / 1.08 = 12.96mm.
 */
@Serializable
data class OpticalCompensationConfig(
    val enabled: Boolean = false,
    val magnificationFactor: Float = 1.08f
) {
    fun effectiveScale(): Float = if (!enabled || magnificationFactor <= 0.1f) 1f else 1f / magnificationFactor
}

/**
 * Concentric circular eye-white base rendered behind smaller iris/stem artwork.
 * Mirrors PC LumiIris v1.2.6 EyeBaseConfig 1:1.
 */
@Serializable
data class EyeBaseConfig(
    val enabled: Boolean = false,
    val defaultDiameterMm: Float = 14.0f,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val softRimShadowEnabled: Boolean = true,
    val softRimShadowStrength: Float = 0.22f,
    val softRimShadowColorArgb: Int = 0xFF8A94A6.toInt(),
    val stemGuideEnabled: Boolean = false,
    val stemGuideStyle: CutLineStyle = CutLineStyle.DASHED,
    val stemGuideColorArgb: Int = 0x9964748B.toInt()
)

@Serializable
enum class ShowcaseTemplateStyle(val displayName: String) {
    GRID_CARD("九宫格色卡"),
    COLOR_CHART("色号图鉴表"),
    DETAIL_LONG("电商长详情图")
}

@Serializable
enum class WatermarkPosition(val displayName: String) {
    BOTTOM_RIGHT("右下角"),
    BOTTOM_CENTER("底部居中"),
    TILED("全图斜向平铺")
}

@Serializable
data class ShowcaseConfig(
    val templateStyle: ShowcaseTemplateStyle = ShowcaseTemplateStyle.GRID_CARD,
    val columns: Int = 3,
    val cardPaddingMm: Float = 6f,
    val itemSpacingMm: Float = 6f,
    val cornerRadiusMm: Float = 5f,
    val shadowEnabled: Boolean = true,
    val showItemCode: Boolean = true,
    val showSizeBadge: Boolean = true,
    val headerTitle: String = "BJD 眼珠色卡图鉴",
    val subtitle: String = "高透树脂 / 玻璃眼通用参考",
    val watermarkText: String = "@璃瞳 LumiIris",
    val watermarkEnabled: Boolean = true,
    val watermarkOpacity: Float = 0.28f,
    val watermarkPosition: WatermarkPosition = WatermarkPosition.BOTTOM_RIGHT,
    val watermarkDensity: Float = 1.0f,
    val watermarkScale: Float = 1.0f,
    val watermarkAngleDeg: Float = -28f,
    val watermarkCustomImagePath: String? = null,
    val backgroundColorArgb: Int = 0xFFF3F4F6.toInt(),
    val cardColorArgb: Int = 0xFFFFFFFF.toInt(),
    val exportWidthPx: Int = 3600
)

/**
 * Full master configuration for both Print Production and Showcase modes.
 */
@Serializable
data class LayoutConfig(
    val workMode: WorkMode = WorkMode.PRINT,
    val paperPresetId: String = PaperPresets.A4.id,
    val paperWidthMm: Float = PaperPresets.A4.widthMm,
    val paperHeightMm: Float = PaperPresets.A4.heightMm,
    val landscapePaper: Boolean = false,
    val dpi: Int = 900,
    val colorMode: OutputColorMode = OutputColorMode.RGB,
    val displayUnit: UnitType = UnitType.MM,
    val margins: MarginsMm = MarginsMm(),
    val backgroundColorArgb: Int = 0xFFFFFFFF.toInt(),
    val arrangementMode: ArrangementMode = ArrangementMode.HONEYCOMB,
    val unitMode: LayoutUnitMode = LayoutUnitMode.PAIR,
    val fillStrategy: FillStrategy = FillStrategy.AUTO_FILL_SINGLE,
    val multiColorOrderMode: MultiColorOrderMode = MultiColorOrderMode.GROUPED_BLOCKS,
    val horizontalGapMm: Float = 5f,
    val verticalGapMm: Float = 5f,
    val pairInnerGapMm: Float = 5f,
    val pairRightEyeMirror: Boolean = false,
    val autoMultiPage: Boolean = true,
    val guides: PrintGuidesConfig = PrintGuidesConfig(),
    val opticalCompensation: OpticalCompensationConfig = OpticalCompensationConfig(),
    val showcaseConfig: ShowcaseConfig = ShowcaseConfig(),
    val marginAlignment: MarginAlignmentMode = MarginAlignmentMode.DISTRIBUTE_TO_MARGINS,
    val safeSpacingGuardEnabled: Boolean = true,
    val eyeBase: EyeBaseConfig = EyeBaseConfig(),
    val groupSplitDirection: GroupSplitDirection = GroupSplitDirection.TOP_BOTTOM,
    val zoneLabel: ZoneLabelConfig = ZoneLabelConfig()
) {
    companion object {
        const val BASE_SAFE_GAP_MM = 1.5f
        const val BASE_SAFE_MARGIN_MM = 2.0f
    }

    val effectivePaperWidthMm: Float get() = if (landscapePaper) paperHeightMm else paperWidthMm
    val effectivePaperHeightMm: Float get() = if (landscapePaper) paperWidthMm else paperHeightMm

    fun effectiveGapMm(rawGapMm: Float): Float {
        val nonNeg = rawGapMm.coerceAtLeast(0f)
        if (!safeSpacingGuardEnabled) return nonNeg
        val minSafe = BASE_SAFE_GAP_MM + guides.bleedMm.coerceAtLeast(0f) * 2f
        return maxOf(minSafe, nonNeg)
    }

    fun effectiveMarginMm(rawMarginMm: Float): Float {
        val nonNeg = rawMarginMm.coerceAtLeast(0f)
        return if (safeSpacingGuardEnabled) maxOf(BASE_SAFE_MARGIN_MM, nonNeg) else nonNeg
    }
}
