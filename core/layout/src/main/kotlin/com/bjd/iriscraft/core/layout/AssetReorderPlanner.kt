package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.EyeAsset

/**
 * Drop action resolved from the pointer position over a target eye unit on the canvas:
 * - [SWAP]: drop near target center -> exchange positions of source and target.
 * - [INSERT_BEFORE]: drop near target leading edge -> extract source and insert before target.
 * - [INSERT_AFTER]: drop near target trailing edge -> extract source and insert after target.
 */
enum class CanvasReorderDropAction {
    SWAP,
    INSERT_BEFORE,
    INSERT_AFTER
}

data class AssetReorderResult(
    val assets: List<EyeAsset>,
    val changed: Boolean,
    val movedWholeGroup: Boolean,
    val clearedColorFamilyLock: Boolean,
    val summary: String
)

/**
 * Pure Kotlin planner for canvas long-press drag-to-reorder.
 *
 * Grouping rules mirror [DefaultPrintLayoutEngine.designGroupKey] 1:1:
 * - Dragging within the same design group reorders the two eye styles inside that group.
 * - Dragging across two different design groups moves/swaps the entire source group band
 *   against the target group band (if each group has 1 eye, this behaves identically to
 *   single-eye reordering).
 * - If an active color-family grouping would override the user's new manual order inside a
 *   group, the conflicting color-family lock on that group is automatically released so the
 *   dragged order always takes immediate visual effect.
 */
object AssetReorderPlanner {

    /**
     * 1:1 parity with PC `PrintLayoutEngine.DesignGroupKey`:
     * `importGroupId` ALWAYS takes precedence over `psdGroupId` so assets imported together
     * stay in one unified import group even when originating from PSD/split sources.
     */
    fun designGroupKey(asset: EyeAsset): String = when {
        !asset.importGroupId.isNullOrBlank() -> "imp:${asset.importGroupId}"
        !asset.psdGroupId.isNullOrBlank() -> "grp:${asset.psdGroupId}"
        !asset.psdSourcePath.isNullOrBlank() -> "psd:${asset.psdSourcePath}"
        else -> "manual"
    }

    fun isCrossGroupReorder(
        assets: List<EyeAsset>,
        sourceAssetId: String,
        targetAssetId: String
    ): Boolean {
        val src = assets.firstOrNull { it.id == sourceAssetId } ?: return false
        val dst = assets.firstOrNull { it.id == targetAssetId } ?: return false
        return designGroupKey(src) != designGroupKey(dst)
    }

    fun groupDisplayName(groupAssets: List<EyeAsset>): String {
        val first = groupAssets.firstOrNull() ?: return "分组"
        if (groupAssets.size == 1) {
            return first.name.ifBlank { first.code.ifBlank { "眼珠" } }
        }
        return first.effectiveImportGroupName.ifBlank { first.name.ifBlank { "分组" } }
    }

    fun reorder(
        assets: List<EyeAsset>,
        sourceAssetId: String,
        targetAssetId: String,
        action: CanvasReorderDropAction
    ): AssetReorderResult {
        if (assets.size < 2 || sourceAssetId == targetAssetId) {
            return AssetReorderResult(assets, changed = false, movedWholeGroup = false, clearedColorFamilyLock = false, summary = "")
        }
        val srcAsset = assets.firstOrNull { it.id == sourceAssetId }
            ?: return AssetReorderResult(assets, changed = false, movedWholeGroup = false, clearedColorFamilyLock = false, summary = "")
        val dstAsset = assets.firstOrNull { it.id == targetAssetId }
            ?: return AssetReorderResult(assets, changed = false, movedWholeGroup = false, clearedColorFamilyLock = false, summary = "")

        val groupMap = LinkedHashMap<String, MutableList<EyeAsset>>()
        for (a in assets) {
            groupMap.getOrPut(designGroupKey(a)) { mutableListOf() }.add(a)
        }

        val srcKey = designGroupKey(srcAsset)
        val dstKey = designGroupKey(dstAsset)

        if (srcKey == dstKey) {
            val grp = groupMap[srcKey]
                ?: return AssetReorderResult(assets, changed = false, movedWholeGroup = false, clearedColorFamilyLock = false, summary = "")
            val srcIdx = grp.indexOfFirst { it.id == sourceAssetId }
            val dstIdx = grp.indexOfFirst { it.id == targetAssetId }
            if (srcIdx < 0 || dstIdx < 0 || srcIdx == dstIdx) {
                return AssetReorderResult(assets, changed = false, movedWholeGroup = false, clearedColorFamilyLock = false, summary = "")
            }

            val beforeIds = grp.map { it.id }
            when (action) {
                CanvasReorderDropAction.SWAP -> {
                    val tmp = grp[srcIdx]
                    grp[srcIdx] = grp[dstIdx]
                    grp[dstIdx] = tmp
                }
                CanvasReorderDropAction.INSERT_BEFORE -> {
                    val item = grp.removeAt(srcIdx)
                    val newDstIdx = grp.indexOfFirst { it.id == targetAssetId }.coerceAtLeast(0)
                    grp.add(newDstIdx, item)
                }
                CanvasReorderDropAction.INSERT_AFTER -> {
                    val item = grp.removeAt(srcIdx)
                    val newDstIdx = grp.indexOfFirst { it.id == targetAssetId }.coerceAtLeast(0)
                    grp.add((newDstIdx + 1).coerceAtMost(grp.size), item)
                }
            }

            val afterIds = grp.map { it.id }
            if (beforeIds == afterIds) {
                return AssetReorderResult(assets, changed = false, movedWholeGroup = false, clearedColorFamilyLock = false, summary = "")
            }

            // Release conflicting color-family lock only if color-family bucketing would undo the manual order.
            var clearedFamily = false
            if (grp.any { !it.colorFamilyId.isNullOrBlank() } && wouldColorFamilyOverrideOrder(grp)) {
                for (i in grp.indices) {
                    grp[i] = grp[i].copy(colorFamilyId = null, colorFamilyName = null, colorFamilyHex = null)
                }
                clearedFamily = true
            }

            val newAssets = groupMap.values.flatten()
            val srcLabel = srcAsset.name.ifBlank { srcAsset.code }
            val dstLabel = dstAsset.name.ifBlank { dstAsset.code }
            val actionText = when (action) {
                CanvasReorderDropAction.SWAP -> "已互换款式：$srcLabel ↔ $dstLabel"
                CanvasReorderDropAction.INSERT_BEFORE -> "已将「$srcLabel」插队到「$dstLabel」之前"
                CanvasReorderDropAction.INSERT_AFTER -> "已将「$srcLabel」插队到「$dstLabel」之后"
            }
            val fullSummary = if (clearedFamily) "$actionText（已自动解除该组同色系锁定）" else actionText
            return AssetReorderResult(
                assets = newAssets,
                changed = true,
                movedWholeGroup = false,
                clearedColorFamilyLock = clearedFamily,
                summary = fullSummary
            )
        } else {
            val entries = groupMap.entries.map { it.key to it.value.toList() }.toMutableList()
            val srcG = entries.indexOfFirst { it.first == srcKey }
            val dstG = entries.indexOfFirst { it.first == dstKey }
            if (srcG < 0 || dstG < 0 || srcG == dstG) {
                return AssetReorderResult(assets, changed = false, movedWholeGroup = false, clearedColorFamilyLock = false, summary = "")
            }

            val beforeKeys = entries.map { it.first }
            val srcList = entries[srcG].second
            val dstList = entries[dstG].second
            when (action) {
                CanvasReorderDropAction.SWAP -> {
                    val tmp = entries[srcG]
                    entries[srcG] = entries[dstG]
                    entries[dstG] = tmp
                }
                CanvasReorderDropAction.INSERT_BEFORE -> {
                    val item = entries.removeAt(srcG)
                    val newDstG = entries.indexOfFirst { it.first == dstKey }.coerceAtLeast(0)
                    entries.add(newDstG, item)
                }
                CanvasReorderDropAction.INSERT_AFTER -> {
                    val item = entries.removeAt(srcG)
                    val newDstG = entries.indexOfFirst { it.first == dstKey }.coerceAtLeast(0)
                    entries.add((newDstG + 1).coerceAtMost(entries.size), item)
                }
            }

            val afterKeys = entries.map { it.first }
            if (beforeKeys == afterKeys) {
                return AssetReorderResult(assets, changed = false, movedWholeGroup = false, clearedColorFamilyLock = false, summary = "")
            }

            val newAssets = entries.flatMap { it.second }
            val multiItemGroup = srcList.size > 1 || dstList.size > 1
            val srcName = groupDisplayName(srcList)
            val dstName = groupDisplayName(dstList)
            val scopeWord = if (multiItemGroup) "整组" else "款式"
            val summary = when (action) {
                CanvasReorderDropAction.SWAP -> "已互换$scopeWord：$srcName ↔ $dstName"
                CanvasReorderDropAction.INSERT_BEFORE -> "已将$scopeWord「$srcName」插队到「$dstName」之前"
                CanvasReorderDropAction.INSERT_AFTER -> "已将$scopeWord「$srcName」插队到「$dstName」之后"
            }
            return AssetReorderResult(
                assets = newAssets,
                changed = true,
                movedWholeGroup = multiItemGroup,
                clearedColorFamilyLock = false,
                summary = summary
            )
        }
    }

    private fun wouldColorFamilyOverrideOrder(group: List<EyeAsset>): Boolean {
        val buckets = LinkedHashMap<String, MutableList<String>>()
        group.forEachIndexed { idx, asset ->
            val fid = asset.colorFamilyId?.takeIf { it.isNotBlank() } ?: "_solo_$idx"
            buckets.getOrPut(fid) { mutableListOf() }.add(asset.id)
        }
        val bucketedOrder = buckets.values.flatten()
        return bucketedOrder != group.map { it.id }
    }

    /**
     * Applies an explicit group key sequence (e.g. `1 2 3 4 -> 3 2 1 4`) across all assets,
     * preserving intra-group order and keeping any unreferenced groups cleanly appended.
     */
    fun applyGroupKeyOrder(
        assets: List<EyeAsset>,
        orderedGroupKeys: List<String>
    ): List<EyeAsset> {
        if (assets.size < 2 || orderedGroupKeys.isEmpty()) return assets
        val groupMap = LinkedHashMap<String, MutableList<EyeAsset>>()
        for (a in assets) {
            groupMap.getOrPut(designGroupKey(a)) { mutableListOf() }.add(a)
        }
        val out = ArrayList<EyeAsset>(assets.size)
        val emitted = HashSet<String>()
        for (key in orderedGroupKeys) {
            val grp = groupMap[key] ?: continue
            if (emitted.add(key)) out.addAll(grp)
        }
        for ((key, grp) in groupMap) {
            if (emitted.add(key)) out.addAll(grp)
        }
        return out
    }

    /**
     * Applies an explicit asset ID order (e.g. `1 2 3 4 -> 3 2 1 4` within a group or across all items),
     * automatically releasing any conflicting color-family lock so the new order takes immediate effect.
     */
    fun applyAssetIdOrder(
        assets: List<EyeAsset>,
        orderedAssetIds: List<String>
    ): List<EyeAsset> {
        if (assets.size < 2 || orderedAssetIds.isEmpty()) return assets
        val byId = assets.associateBy { it.id }
        val out = ArrayList<EyeAsset>(assets.size)
        val emitted = HashSet<String>()
        for (id in orderedAssetIds) {
            val a = byId[id] ?: continue
            if (emitted.add(id)) out.add(a)
        }
        for (a in assets) {
            if (emitted.add(a.id)) out.add(a)
        }
        // Release conflicting color-family lock per group if it would override the explicit order
        val byGroup = LinkedHashMap<String, MutableList<EyeAsset>>()
        for (a in out) {
            byGroup.getOrPut(designGroupKey(a)) { mutableListOf() }.add(a)
        }
        val conflictIds = HashSet<String>()
        for (grp in byGroup.values) {
            if (grp.any { !it.colorFamilyId.isNullOrBlank() } && wouldColorFamilyOverrideOrder(grp)) {
                grp.forEach { conflictIds.add(it.id) }
            }
        }
        if (conflictIds.isEmpty()) return out
        return out.map { a ->
            if (a.id in conflictIds) a.copy(colorFamilyId = null, colorFamilyName = null, colorFamilyHex = null) else a
        }
    }
}
