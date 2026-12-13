package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeMetrics
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.GroupSplitDirection
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.QuickBatchJobItem
import com.bjd.iriscraft.core.model.QuickBatchSplitOverride
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.round

data class QuickBatchPreparedJob(
    val job: QuickBatchJobItem,
    val assets: List<EyeAsset>,
    val config: LayoutConfig,
    val effectiveSizesMm: List<Float>,
    val displayLabel: String
)

/**
 * 1:1 port of PC LumiIris v1.3.6 QuickBatchExportPlanner.
 * Plans multi-size batch print sheets (single-size full pages and multi-size split sheets
 * such as 13, 12, 10, 7+8, 4+5) from a snapshot of source EyeAssets without mutating workspace state.
 */
object QuickBatchExportPlanner {
    const val ALL_ENABLED_SCOPE = "ALL_ENABLED"
    const val MIN_SIZE_MM = 2f
    const val MAX_SIZE_MM = 100f
    const val MAX_SIZES_PER_JOB = 4
    const val MAX_JOBS_PER_BATCH = 32

    private val numberTokenRegex = Regex("""([0-9]+(?:\.[0-9]+)?)\s*(?:mm|MM)?\s*(?:\(\s*([+-]?[0-9]+)\s*\))?""")
    private val segmentSplitRegex = Regex("""[,，、;；\r\n]+""")

    fun createDefaultJobs(): List<QuickBatchJobItem> = listOf(
        QuickBatchJobItem("qb_def_13", listOf(13f), QuickBatchSplitOverride.FOLLOW_CURRENT, enabled = true),
        QuickBatchJobItem("qb_def_12", listOf(12f), QuickBatchSplitOverride.FOLLOW_CURRENT, enabled = true),
        QuickBatchJobItem("qb_def_10", listOf(10f), QuickBatchSplitOverride.FOLLOW_CURRENT, enabled = true),
        QuickBatchJobItem("qb_def_7_8", listOf(7f, 8f), QuickBatchSplitOverride.FOLLOW_CURRENT, enabled = true),
        QuickBatchJobItem("qb_def_4_5", listOf(4f, 5f), QuickBatchSplitOverride.FOLLOW_CURRENT, enabled = true)
    )

    fun normalizeJobs(rawJobs: List<QuickBatchJobItem>?): List<QuickBatchJobItem> {
        if (rawJobs.isNullOrEmpty()) return emptyList()
        val list = mutableListOf<QuickBatchJobItem>()
        val seenIds = HashSet<String>()
        for (item in rawJobs) {
            if (item.sizesMm.isEmpty()) continue
            val cleanedSizes = item.sizesMm
                .filter { !it.isNaN() && !it.isInfinite() && it >= 1f }
                .map { round(it.coerceIn(MIN_SIZE_MM, MAX_SIZE_MM) * 10f) / 10f }
                .take(MAX_SIZES_PER_JOB)
            if (cleanedSizes.isEmpty()) continue

            val rawId = item.id.trim()
            val id = if (rawId.isEmpty() || !seenIds.add(rawId)) {
                "qb_${UUID.randomUUID().toString().replace("-", "").take(8)}".also { seenIds.add(it) }
            } else rawId

            val cleanTag = item.customTagOverride?.trim()?.takeIf { it.isNotEmpty() }
            val cleanSlotWeights = item.sizeWeightDeltas?.takeIf { it.isNotEmpty() }?.let { sw ->
                val mapped = List(cleanedSizes.size) { i ->
                    if (i < sw.size) sw[i].coerceIn(EyeAsset.MIN_LAYOUT_WEIGHT_DELTA, EyeAsset.MAX_LAYOUT_WEIGHT_DELTA) else 0
                }
                if (mapped.any { it != 0 }) mapped else null
            }
            val cleanAssetOverrides = item.assetWeightDeltaOverrides?.takeIf { it.isNotEmpty() }?.let { rawMap ->
                buildMap {
                    for ((k, v) in rawMap) {
                        val key = k.trim()
                        if (key.isNotEmpty()) {
                            put(key, v.coerceIn(EyeAsset.MIN_LAYOUT_WEIGHT_DELTA, EyeAsset.MAX_LAYOUT_WEIGHT_DELTA))
                        }
                    }
                }.takeIf { it.isNotEmpty() }
            }

            list.add(
                QuickBatchJobItem(
                    id = id,
                    sizesMm = cleanedSizes,
                    splitDirectionOverride = item.splitDirectionOverride,
                    enabled = item.enabled,
                    customTagOverride = cleanTag,
                    sizeWeightDeltas = cleanSlotWeights,
                    assetWeightDeltaOverrides = cleanAssetOverrides
                )
            )
            if (list.size >= MAX_JOBS_PER_BATCH) break
        }
        return list
    }

    /**
     * Parses compact shorthand like "13, 12, 10, 7+8, 4+5" or "13、12、7(+2)+8(-1)" into normalized jobs.
     */
    fun parseSpecText(rawText: String?): List<QuickBatchJobItem> {
        if (rawText.isNullOrBlank()) return emptyList()
        val segments = rawText.split(segmentSplitRegex).map { it.trim() }.filter { it.isNotEmpty() }
        val result = mutableListOf<QuickBatchJobItem>()
        for (seg in segments) {
            val matches = numberTokenRegex.findAll(seg).toList()
            if (matches.isEmpty()) continue
            val sizes = mutableListOf<Float>()
            val weights = mutableListOf<Int>()
            var anyWeight = false
            for (m in matches) {
                val parsed = m.groupValues[1].toFloatOrNull() ?: continue
                if (parsed >= 1f) {
                    sizes.add(round(parsed.coerceIn(MIN_SIZE_MM, MAX_SIZE_MM) * 10f) / 10f)
                    val w = m.groupValues.getOrNull(2)?.toIntOrNull()?.coerceIn(
                        EyeAsset.MIN_LAYOUT_WEIGHT_DELTA,
                        EyeAsset.MAX_LAYOUT_WEIGHT_DELTA
                    ) ?: 0
                    if (w != 0) anyWeight = true
                    weights.add(w)
                    if (sizes.size >= MAX_SIZES_PER_JOB) break
                }
            }
            if (sizes.isEmpty()) continue
            result.add(
                QuickBatchJobItem(
                    id = "qb_${UUID.randomUUID().toString().replace("-", "").take(8)}",
                    sizesMm = sizes,
                    splitDirectionOverride = QuickBatchSplitOverride.FOLLOW_CURRENT,
                    enabled = true,
                    sizeWeightDeltas = if (anyWeight) weights else null
                )
            )
            if (result.size >= MAX_JOBS_PER_BATCH) break
        }
        return result
    }

    fun selectSourceAssets(allAssets: List<EyeAsset>, sourceGroupId: String?): List<EyeAsset> {
        if (allAssets.isEmpty()) return emptyList()
        if (sourceGroupId.isNullOrBlank() || sourceGroupId.equals(ALL_ENABLED_SCOPE, ignoreCase = true)) {
            return allAssets.filter { it.enabled }
        }
        val inGroup = allAssets.filter { it.effectiveImportGroupId == sourceGroupId }
        if (inGroup.isEmpty()) return emptyList()
        return inGroup.filter { it.enabled }.ifEmpty { inGroup }
    }

    fun buildJobWorkspace(
        sourceAssets: List<EyeAsset>,
        job: QuickBatchJobItem,
        baseConfig: LayoutConfig,
        globalAssetWeightOverrides: Map<String, Int>? = null
    ): QuickBatchPreparedJob? {
        if (sourceAssets.isEmpty() || job.sizesMm.isEmpty()) return null
        val sizes = job.sizesMm
            .filter { !it.isNaN() && !it.isInfinite() && it >= 1f }
            .map { round(it.coerceIn(MIN_SIZE_MM, MAX_SIZE_MM) * 10f) / 10f }
            .take(MAX_SIZES_PER_JOB)
        if (sizes.isEmpty()) return null

        val distinctNames = sourceAssets
            .map { it.effectiveImportGroupName.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toMutableList()
        if (distinctNames.size > 1) distinctNames.removeAll { it == "默认素材组" }
        val sharedGroupLabel = when (distinctNames.size) {
            0 -> "默认素材组"
            1 -> distinctNames[0]
            2 -> "${distinctNames[0]}+${distinctNames[1]}"
            else -> "${distinctNames[0]}+${distinctNames[1]}等${distinctNames.size}组"
        }

        val isMultiSize = sizes.size > 1
        val builtAssets = ArrayList<EyeAsset>(sourceAssets.size * sizes.size)

        for ((slot, sizeMm) in sizes.withIndex()) {
            val slotDelta = if (isMultiSize) job.effectiveSizeWeightDelta(slot) else 0
            val slotGroupWeight = EyeAsset.weightFromDelta(slotDelta)
            val groupId = if (isMultiSize) "qb_slot_$slot" else "qb_single"
            for ((idx, src) in sourceAssets.withIndex()) {
                val scopedFamilyId = src.colorFamilyId?.takeIf { it.isNotBlank() }?.let { cf ->
                    if (isMultiSize) "qbs${slot}_${src.effectiveImportGroupId}_$cf" else "${src.effectiveImportGroupId}_$cf"
                }
                val scopedPsdGroupId = src.psdGroupId?.takeIf { it.isNotBlank() }?.let { pg ->
                    if (isMultiSize) "qbs${slot}_$pg" else pg
                }
                val resolvedWeight = when {
                    job.assetWeightDeltaOverrides?.containsKey(src.id) == true ->
                        EyeAsset.weightFromDelta(job.assetWeightDeltaOverrides!![src.id]!!)
                    globalAssetWeightOverrides?.containsKey(src.id) == true ->
                        EyeAsset.weightFromDelta(globalAssetWeightOverrides[src.id]!!)
                    else -> src.effectiveLayoutWeight
                }
                val cloned = src.copy(
                    id = if (isMultiSize) "qb_${slot}_${idx}_${src.id}" else "qb_${idx}_${src.id}",
                    enabled = true,
                    importGroupId = groupId,
                    importGroupName = sharedGroupLabel,
                    psdGroupId = scopedPsdGroupId,
                    colorFamilyId = scopedFamilyId,
                    layoutWeight = resolvedWeight,
                    groupLayoutWeight = slotGroupWeight
                )
                builtAssets.add(EyeMetrics.applyCalibratedVerticalDiameter(cloned, sizeMm))
            }
        }

        val resolvedSplit = when (job.splitDirectionOverride) {
            QuickBatchSplitOverride.TOP_BOTTOM -> GroupSplitDirection.TOP_BOTTOM
            QuickBatchSplitOverride.LEFT_RIGHT -> GroupSplitDirection.LEFT_RIGHT
            QuickBatchSplitOverride.FOLLOW_CURRENT -> baseConfig.groupSplitDirection
        }

        val jobConfig = baseConfig.copy(
            fillStrategy = if (isMultiSize) FillStrategy.AUTO_FILL_SINGLE else baseConfig.fillStrategy,
            groupSplitDirection = resolvedSplit
        )

        val displayLabel = sizes.joinToString("+") { formatCleanSize(it) } + "mm"
        return QuickBatchPreparedJob(
            job = job,
            assets = builtAssets,
            config = jobConfig,
            effectiveSizesMm = sizes,
            displayLabel = displayLabel
        )
    }

    fun formatCleanSize(v: Float): String {
        val r = round(v)
        return if (abs(v - r) < 0.05f) r.toInt().toString() else "%.1f".format(Locale.US, v)
    }
}
