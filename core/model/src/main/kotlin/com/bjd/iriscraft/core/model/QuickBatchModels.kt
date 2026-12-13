package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class QuickBatchExportFormat(val displayName: String, val extension: String) {
    PSD("1:1 多图层 PSD", "psd"),
    PNG("高清印刷 PNG", "png"),
    PDF("防缩放 PDF", "pdf")
}

@Serializable
enum class QuickBatchSplitOverride(val displayName: String) {
    FOLLOW_CURRENT("跟随当前"),
    TOP_BOTTOM("上下分排"),
    LEFT_RIGHT("左右分排")
}

/**
 * Single output sheet job inside Quick Multi-Size Batch Export (PC v1.3.6 parity).
 * Example: sizesMm = [13f] -> full-page 13mm; sizesMm = [7f, 8f] -> split 7mm + 8mm on one sheet.
 */
@Serializable
data class QuickBatchJobItem(
    val id: String,
    val sizesMm: List<Float>,
    val splitDirectionOverride: QuickBatchSplitOverride = QuickBatchSplitOverride.FOLLOW_CURRENT,
    val enabled: Boolean = true,
    val customTagOverride: String? = null,
    val sizeWeightDeltas: List<Int>? = null,
    val assetWeightDeltaOverrides: Map<String, Int>? = null
) {
    fun effectiveSizeWeightDelta(slotIndex: Int): Int {
        val list = sizeWeightDeltas ?: return 0
        if (slotIndex < 0 || slotIndex >= list.size) return 0
        return list[slotIndex].coerceIn(EyeAsset.MIN_LAYOUT_WEIGHT_DELTA, EyeAsset.MAX_LAYOUT_WEIGHT_DELTA)
    }
}

@Serializable
data class QuickBatchExportPreset(
    val id: String,
    val name: String,
    val format: QuickBatchExportFormat = QuickBatchExportFormat.PSD,
    val jobs: List<QuickBatchJobItem> = emptyList(),
    val updatedAtEpochMs: Long = 0L
)
