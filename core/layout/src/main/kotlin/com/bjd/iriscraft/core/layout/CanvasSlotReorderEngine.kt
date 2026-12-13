package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.LayoutPage
import com.bjd.iriscraft.core.model.LayoutPlan
import com.bjd.iriscraft.core.model.PlacedEyeItem
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** User-selectable canvas drag-to-reorder behavior mode (zero twitchy edge aiming). */
enum class CanvasDragActionMode(val shortLabel: String) {
    /** iOS Home Screen / Photos style live-shifting insert. */
    INSERT("插队"),
    /** Direct 1-to-1 exchange leaving all unrelated slots untouched. */
    SWAP("互换")
}

/** User-selectable canvas drag-to-reorder scope. */
enum class CanvasDragScopeMode(val shortLabel: String) {
    /** WYSIWYG: move or swap only the single grabbed eye / eye-pair slot. */
    SINGLE_SLOT("单对"),
    /** Move or swap all occurrences of the grabbed eye style together on the fixed grid. */
    WHOLE_STYLE("整款")
}

/**
 * One physical visual unit (either a Left+Right pair sharing [pairGroupId], or a single eye)
 * anchored on a specific [pageIndex] in a [LayoutPlan].
 */
data class CanvasSlotUnit(
    val unitKey: String,
    val pageIndex: Int,
    val assetId: String,
    val items: List<PlacedEyeItem>,
    val minXMm: Float,
    val maxXMm: Float,
    val minYMm: Float,
    val maxYMm: Float
) {
    val anchorXMm: Float get() = (minXMm + maxXMm) * 0.5f
    val anchorYMm: Float get() = (minYMm + maxYMm) * 0.5f
}

data class CanvasLivePreviewResult(
    val items: List<PlacedEyeItem>,
    val dropSlots: List<CanvasSlotUnit>,
    val liftedCount: Int
)

data class CanvasSlotReorderResult(
    val plan: LayoutPlan,
    val assets: List<EyeAsset>,
    val changed: Boolean,
    val summary: String
)

/**
 * Pure Kotlin WYSIWYG grid-slot reorder engine for [LayoutPlan].
 *
 * Unlike full-sheet regeneration, every physical slot keeps its exact millimeter anchor
 * `(pageIndex, anchorXMm, anchorYMm)` so dragging an eye never triggers unexpected page-wide
 * weight recalculations or visual jumping:
 * - [CanvasDragScopeMode.SINGLE_SLOT] + [CanvasDragActionMode.INSERT]: shifts only slots
 *   between source and target by 1 slot (supports live real-time preview during drag!).
 * - [CanvasDragScopeMode.SINGLE_SLOT] + [CanvasDragActionMode.SWAP]: swaps only source and
 *   target slots; every other eye on every page stays 100% motionless.
 * - [CanvasDragScopeMode.WHOLE_STYLE]: moves or swaps all slots of the dragged style on the
 *   fixed grid slots without altering counts or weights, and syncs [assets] list ordering.
 */
object CanvasSlotReorderEngine {

    fun unitKeyFor(item: PlacedEyeItem): String =
        item.pairGroupId?.takeIf { it.isNotBlank() }?.let { "pair:$it" } ?: "item:${item.instanceId}"

    /** Extracts visual units on a single page in reading order (top-to-bottom rows, left-to-right). */
    fun extractPageUnits(page: LayoutPage): List<CanvasSlotUnit> {
        val grouped = LinkedHashMap<String, MutableList<PlacedEyeItem>>()
        for (item in page.items) {
            if (item.deleted) continue
            grouped.getOrPut(unitKeyFor(item)) { mutableListOf() }.add(item)
        }
        if (grouped.isEmpty()) return emptyList()

        val units = grouped.entries.map { (key, list) ->
            val ordered = list.sortedWith(compareBy<PlacedEyeItem> { it.isRightEyeInPair }.thenBy { it.effectiveCenterXMm })
            var minX = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (it in ordered) {
                minX = min(minX, it.effectiveCenterXMm - it.printedWidthMm * 0.5f)
                maxX = max(maxX, it.effectiveCenterXMm + it.printedWidthMm * 0.5f)
                minY = min(minY, it.effectiveCenterYMm - it.printedHeightMm * 0.5f)
                maxY = max(maxY, it.effectiveCenterYMm + it.printedHeightMm * 0.5f)
            }
            CanvasSlotUnit(
                unitKey = key,
                pageIndex = page.pageIndex,
                assetId = ordered.first().assetId,
                items = ordered,
                minXMm = minX,
                maxXMm = maxX,
                minYMm = minY,
                maxYMm = maxY
            )
        }

        // Stable reading-order sort: cluster rows within 45% of median unit height, then left-to-right
        val heights = units.map { (it.maxYMm - it.minYMm).coerceAtLeast(2f) }.sorted()
        val rowTolerance = (heights[heights.size / 2] * 0.45f).coerceAtLeast(2f)
        val sortedByY = units.sortedBy { it.anchorYMm }
        val rows = mutableListOf<MutableList<CanvasSlotUnit>>()
        for (u in sortedByY) {
            val lastRow = rows.lastOrNull()
            if (lastRow != null && abs(u.anchorYMm - lastRow.first().anchorYMm) <= rowTolerance) {
                lastRow.add(u)
            } else {
                rows.add(mutableListOf(u))
            }
        }
        return rows.flatMap { row -> row.sortedBy { it.anchorXMm } }
    }

    /** Extracts all visual units across every page in global reading order. */
    fun extractAllUnits(plan: LayoutPlan): List<CanvasSlotUnit> =
        plan.pages.flatMap { extractPageUnits(it) }

    /**
     * Computes a lightweight live preview list of [PlacedEyeItem]s for a single page while the user
     * is dragging [sourceUnitKey] over [targetUnitKey].
     *
     * Returns [CanvasLivePreviewResult] containing the shifted items and ALL vacated landing slot(s)
     * so both [CanvasDragScopeMode.SINGLE_SLOT] (1 slot) and [CanvasDragScopeMode.WHOLE_STYLE]
     * (all copies of that style) render crisp drop highlights without ever splitting target styles.
     */
    fun buildSinglePagePreview(
        pageUnits: List<CanvasSlotUnit>,
        sourceUnitKey: String,
        sourceAssetId: String,
        targetUnitKey: String?,
        actionMode: CanvasDragActionMode,
        scopeMode: CanvasDragScopeMode
    ): CanvasLivePreviewResult {
        if (pageUnits.isEmpty()) return CanvasLivePreviewResult(emptyList(), emptyList(), 0)
        val srcIdx = pageUnits.indexOfFirst { it.unitKey == sourceUnitKey }
        val dstIdx = targetUnitKey?.let { key -> pageUnits.indexOfFirst { it.unitKey == key } } ?: -1
        val liftedCount = if (scopeMode == CanvasDragScopeMode.WHOLE_STYLE) {
            pageUnits.count { it.assetId == sourceAssetId }.coerceAtLeast(1)
        } else {
            1
        }

        // Cross-page drag (source lives on another page, target is on current page)
        if (srcIdx < 0) {
            val targetUnit = if (dstIdx in pageUnits.indices) pageUnits[dstIdx] else null
            val targetSlots = when {
                targetUnit == null -> emptyList()
                scopeMode == CanvasDragScopeMode.WHOLE_STYLE ->
                    pageUnits.filter { it.assetId == targetUnit.assetId }
                else -> listOf(targetUnit)
            }
            return CanvasLivePreviewResult(pageUnits.flatMap { it.items }, targetSlots, liftedCount)
        }

        if (dstIdx < 0 || dstIdx == srcIdx ||
            (scopeMode == CanvasDragScopeMode.WHOLE_STYLE && pageUnits[dstIdx].assetId == sourceAssetId)
        ) {
            val dropSlots = mutableListOf<CanvasSlotUnit>()
            val remaining = ArrayList<PlacedEyeItem>(pageUnits.size * 2)
            for (u in pageUnits) {
                val hide = if (scopeMode == CanvasDragScopeMode.WHOLE_STYLE) u.assetId == sourceAssetId else u.unitKey == sourceUnitKey
                if (hide) dropSlots.add(u) else remaining.addAll(u.items)
            }
            return CanvasLivePreviewResult(remaining, dropSlots, liftedCount)
        }

        val permuted = permuteUnits(
            slots = pageUnits,
            srcIdx = srcIdx,
            dstIdx = dstIdx,
            actionMode = actionMode,
            scopeMode = scopeMode
        )

        val previewItems = ArrayList<PlacedEyeItem>(pageUnits.size * 2)
        val dropSlots = mutableListOf<CanvasSlotUnit>()
        for (i in pageUnits.indices) {
            val content = permuted[i]
            val isHiddenTarget = when (scopeMode) {
                CanvasDragScopeMode.SINGLE_SLOT -> content.unitKey == sourceUnitKey
                CanvasDragScopeMode.WHOLE_STYLE -> content.assetId == sourceAssetId
            }
            if (isHiddenTarget) {
                dropSlots.add(pageUnits[i])
                continue
            }
            previewItems.addAll(reanchorUnit(content, pageUnits[i]))
        }
        return CanvasLivePreviewResult(previewItems, dropSlots, liftedCount)
    }

    /**
     * Commits a drag-to-reorder operation across the entire [LayoutPlan] (including cross-page drags).
     */
    fun applyReorder(
        plan: LayoutPlan,
        assets: List<EyeAsset>,
        sourceUnitKey: String,
        targetUnitKey: String,
        actionMode: CanvasDragActionMode,
        scopeMode: CanvasDragScopeMode
    ): CanvasSlotReorderResult {
        if (sourceUnitKey == targetUnitKey) {
            return CanvasSlotReorderResult(plan, assets, changed = false, summary = "")
        }
        val allSlots = extractAllUnits(plan)
        val srcIdx = allSlots.indexOfFirst { it.unitKey == sourceUnitKey }
        val dstIdx = allSlots.indexOfFirst { it.unitKey == targetUnitKey }
        if (srcIdx < 0 || dstIdx < 0 || srcIdx == dstIdx) {
            return CanvasSlotReorderResult(plan, assets, changed = false, summary = "")
        }

        val srcUnit = allSlots[srcIdx]
        val dstUnit = allSlots[dstIdx]
        if (scopeMode == CanvasDragScopeMode.WHOLE_STYLE && srcUnit.assetId == dstUnit.assetId) {
            return CanvasSlotReorderResult(plan, assets, changed = false, summary = "")
        }

        val permuted = permuteUnits(
            slots = allSlots,
            srcIdx = srcIdx,
            dstIdx = dstIdx,
            actionMode = actionMode,
            scopeMode = scopeMode
        )

        val beforeOrder = allSlots.map { it.unitKey }
        val afterOrder = permuted.map { it.unitKey }
        if (beforeOrder == afterOrder) {
            return CanvasSlotReorderResult(plan, assets, changed = false, summary = "")
        }

        // Rebuild every page's active items at fixed slot anchors, preserving deleted tombstones
        val itemsByPage = HashMap<Int, MutableList<PlacedEyeItem>>()
        for (p in plan.pages) {
            itemsByPage[p.pageIndex] = mutableListOf()
        }
        for (i in allSlots.indices) {
            val slot = allSlots[i]
            val content = permuted[i]
            val anchored = reanchorUnit(content, slot)
            itemsByPage.getOrPut(slot.pageIndex) { mutableListOf() }.addAll(anchored)
        }

        val newPages = plan.pages.map { page ->
            val deletedKeep = page.items.filter { it.deleted }
            val activeNew = itemsByPage[page.pageIndex].orEmpty()
            page.copy(items = activeNew + deletedKeep)
        }
        val newPlan = plan.copy(pages = newPages)

        // In WHOLE_STYLE mode, also keep the assets list order synchronized (for showcase & batch export)
        val newAssets = if (scopeMode == CanvasDragScopeMode.WHOLE_STYLE) {
            val dropAction = when (actionMode) {
                CanvasDragActionMode.SWAP -> CanvasReorderDropAction.SWAP
                CanvasDragActionMode.INSERT -> if (srcIdx < dstIdx) CanvasReorderDropAction.INSERT_AFTER else CanvasReorderDropAction.INSERT_BEFORE
            }
            val reordered = AssetReorderPlanner.reorder(assets, srcUnit.assetId, dstUnit.assetId, dropAction)
            if (reordered.changed) reordered.assets else assets
        } else {
            assets
        }

        val assetsById = assets.associateBy { it.id }
        val srcName = assetsById[srcUnit.assetId]?.let { it.name.ifBlank { it.code } } ?: "眼珠"
        val dstName = assetsById[dstUnit.assetId]?.let { it.name.ifBlank { it.code } } ?: "眼珠"
        val scopeLabel = if (scopeMode == CanvasDragScopeMode.WHOLE_STYLE) "整款" else if (srcUnit.items.size >= 2) "该对" else "该颗"
        val crossPageTag = if (srcUnit.pageIndex != dstUnit.pageIndex) "（跨页）" else ""
        val summary = when (actionMode) {
            CanvasDragActionMode.SWAP -> "已互换$scopeLabel：$srcName ↔ $dstName$crossPageTag"
            CanvasDragActionMode.INSERT -> "已将$scopeLabel「$srcName」插队到「$dstName」位置$crossPageTag"
        }

        return CanvasSlotReorderResult(
            plan = newPlan,
            assets = newAssets,
            changed = true,
            summary = summary
        )
    }

    private fun permuteUnits(
        slots: List<CanvasSlotUnit>,
        srcIdx: Int,
        dstIdx: Int,
        actionMode: CanvasDragActionMode,
        scopeMode: CanvasDragScopeMode
    ): List<CanvasSlotUnit> {
        val list = slots.toMutableList()
        when (scopeMode) {
            CanvasDragScopeMode.SINGLE_SLOT -> {
                when (actionMode) {
                    CanvasDragActionMode.SWAP -> {
                        val tmp = list[srcIdx]
                        list[srcIdx] = list[dstIdx]
                        list[dstIdx] = tmp
                    }
                    CanvasDragActionMode.INSERT -> {
                        val moved = list.removeAt(srcIdx)
                        list.add(dstIdx.coerceIn(0, list.size), moved)
                    }
                }
            }
            CanvasDragScopeMode.WHOLE_STYLE -> {
                val srcAssetId = slots[srcIdx].assetId
                val dstAssetId = slots[dstIdx].assetId
                if (srcAssetId == dstAssetId) return list

                when (actionMode) {
                    CanvasDragActionMode.SWAP -> {
                        val srcIndices = list.indices.filter { list[it].assetId == srcAssetId }
                        val dstIndices = list.indices.filter { list[it].assetId == dstAssetId }
                        if (srcIndices.size == dstIndices.size) {
                            // Equal count: exact 1-to-1 slot swap, zero movement of unrelated eyes!
                            for (k in srcIndices.indices) {
                                val a = srcIndices[k]
                                val b = dstIndices[k]
                                val tmp = list[a]
                                list[a] = list[b]
                                list[b] = tmp
                            }
                        } else {
                            // Unequal count: exchange blocks inside fixed grid preserving all other styles' relative order
                            val srcUnits = list.filter { it.assetId == srcAssetId }
                            val dstUnits = list.filter { it.assetId == dstAssetId }
                            val firstSrcPos = srcIndices.first()
                            val firstDstPos = dstIndices.first()
                            val out = ArrayList<CanvasSlotUnit>(list.size)
                            var emittedSrcSpot = false
                            var emittedDstSpot = false
                            for (i in list.indices) {
                                val u = list[i]
                                when {
                                    u.assetId == srcAssetId -> {
                                        if (!emittedSrcSpot && i == firstSrcPos) {
                                            out.addAll(dstUnits)
                                            emittedSrcSpot = true
                                        }
                                    }
                                    u.assetId == dstAssetId -> {
                                        if (!emittedDstSpot && i == firstDstPos) {
                                            out.addAll(srcUnits)
                                            emittedDstSpot = true
                                        }
                                    }
                                    else -> out.add(u)
                                }
                            }
                            return out
                        }
                    }
                    CanvasDragActionMode.INSERT -> {
                        // Never split the target style block in half!
                        // Dragging forward -> place entire source style right AFTER target style's last slot.
                        // Dragging backward -> place entire source style right BEFORE target style's first slot.
                        val srcFirst = list.indexOfFirst { it.assetId == srcAssetId }
                        val dstFirst = list.indexOfFirst { it.assetId == dstAssetId }
                        val draggingForward = srcFirst < dstFirst
                        val srcUnits = list.filter { it.assetId == srcAssetId }
                        val remaining = list.filterNot { it.assetId == srcAssetId }.toMutableList()
                        val insertPos = if (draggingForward) {
                            val lastDst = remaining.indexOfLast { it.assetId == dstAssetId }
                            if (lastDst < 0) return list else (lastDst + 1).coerceAtMost(remaining.size)
                        } else {
                            val firstDst = remaining.indexOfFirst { it.assetId == dstAssetId }
                            if (firstDst < 0) return list else firstDst
                        }
                        remaining.addAll(insertPos, srcUnits)
                        return remaining
                    }
                }
            }
        }
        return list
    }

    private fun reanchorUnit(content: CanvasSlotUnit, targetSlot: CanvasSlotUnit): List<PlacedEyeItem> {
        val dx = targetSlot.anchorXMm - content.anchorXMm
        val dy = targetSlot.anchorYMm - content.anchorYMm
        return content.items.map { item ->
            item.copy(
                pageIndex = targetSlot.pageIndex,
                centerXMm = item.effectiveCenterXMm + dx,
                centerYMm = item.effectiveCenterYMm + dy,
                manualOffsetXMm = 0f,
                manualOffsetYMm = 0f
            )
        }
    }
}
