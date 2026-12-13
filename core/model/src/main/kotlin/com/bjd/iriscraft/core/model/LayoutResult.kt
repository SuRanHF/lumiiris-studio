package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable

/**
 * A single eye placed on a print page. Coordinates are in millimeters from top-left of paper.
 */
@Serializable
data class PlacedEyeItem(
    val instanceId: String,
    val assetId: String,
    val pairGroupId: String? = null,
    val isRightEyeInPair: Boolean = false,
    val pageIndex: Int = 0,
    val centerXMm: Float,
    val centerYMm: Float,
    val printedWidthMm: Float,
    val printedHeightMm: Float,
    val targetWidthMm: Float,
    val targetHeightMm: Float,
    val rotationDeg: Float = 0f,
    val mirrorHorizontal: Boolean = false,
    val irisRatio: Float = 0.52f,
    val label: String = "",
    val manualOffsetXMm: Float = 0f,
    val manualOffsetYMm: Float = 0f,
    val deleted: Boolean = false,
    val stemPrintedWidthMm: Float = 0f,
    val stemPrintedHeightMm: Float = 0f,
    val printedBaseDiameterMm: Float = 0f
) {
    val effectiveCenterXMm: Float get() = centerXMm + manualOffsetXMm
    val effectiveCenterYMm: Float get() = centerYMm + manualOffsetYMm
    val effectiveStemPrintedWidthMm: Float get() = if (stemPrintedWidthMm > 0f) stemPrintedWidthMm else printedWidthMm
    val effectiveStemPrintedHeightMm: Float get() = if (stemPrintedHeightMm > 0f) stemPrintedHeightMm else printedHeightMm
}

@Serializable
data class LayoutPage(
    val pageIndex: Int,
    val widthMm: Float,
    val heightMm: Float,
    val items: List<PlacedEyeItem>,
    val zoneLabels: List<PageZoneLabelItem> = emptyList()
)

@Serializable
data class LayoutStatistics(
    val totalActiveItems: Int = 0,
    val totalPairs: Int = 0,
    val pageCount: Int = 1,
    val areaUtilizationPercent: Float = 0f,
    val overflowCount: Int = 0
)

@Serializable
data class LayoutPlan(
    val pages: List<LayoutPage> = listOf(LayoutPage(0, 210f, 297f, emptyList())),
    val statistics: LayoutStatistics = LayoutStatistics()
)

@Serializable
data class ShowcaseCardItem(
    val assetId: String,
    val name: String,
    val code: String,
    val sizeLabel: String,
    val col: Int,
    val row: Int
)

@Serializable
data class ShowcasePlan(
    val widthPx: Int,
    val heightPx: Int,
    val columns: Int,
    val rows: Int,
    val cards: List<ShowcaseCardItem>
)
