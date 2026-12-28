package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPlan
import com.bjd.iriscraft.core.model.PlacedEyeItem
import com.bjd.iriscraft.core.model.ShowcasePlan

interface PrintLayoutEngine {
    /**
     * Generates a complete multi-page [LayoutPlan] from the supplied [assets] and [config].
     */
    fun generatePlan(
        assets: List<EyeAsset>,
        config: LayoutConfig,
        primaryAssetId: String? = null
    ): LayoutPlan

    /**
     * Applies manual position nudge to one placed item while keeping everything else intact.
     */
    fun nudgeItem(plan: LayoutPlan, instanceId: String, deltaXMm: Float, deltaYMm: Float): LayoutPlan

    /**
     * Soft-deletes one placed item and updates statistics.
     */
    fun deleteItem(plan: LayoutPlan, instanceId: String): LayoutPlan

    /**
     * Replaces the asset reference for a single placed item.
     */
    fun replaceItemAsset(plan: LayoutPlan, instanceId: String, newAsset: EyeAsset, config: LayoutConfig): LayoutPlan

    /**
     * Toggles horizontal mirroring for a single placed item on the sheet without affecting other instances.
     */
    fun toggleMirrorItem(plan: LayoutPlan, instanceId: String): LayoutPlan
}

interface ShowcaseLayoutEngine {
    /**
     * Computes grid coordinates and pixel dimensions for Mode 2 (Showcase / Color Chart).
     */
    fun generateShowcase(
        assets: List<EyeAsset>,
        config: LayoutConfig
    ): ShowcasePlan
}
