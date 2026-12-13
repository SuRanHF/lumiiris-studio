package com.bjd.iriscraft.feature.workspace

import com.bjd.iriscraft.core.layout.QuickBatchExportPlanner
import com.bjd.iriscraft.core.model.ExportNamingConfig
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeLibraryGroup
import com.bjd.iriscraft.core.model.EyeSourceType
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPlan
import com.bjd.iriscraft.core.model.LayoutPresetTemplate
import com.bjd.iriscraft.core.model.PsdLayerNode
import com.bjd.iriscraft.core.model.QuickBatchExportFormat
import com.bjd.iriscraft.core.model.QuickBatchExportPreset
import com.bjd.iriscraft.core.model.QuickBatchJobItem
import com.bjd.iriscraft.core.model.SavedDollHeadProfile
import com.bjd.iriscraft.core.model.ShowcasePlan
import com.bjd.iriscraft.core.model.TryOnConfig
import com.bjd.iriscraft.core.psd.DetectedColorVariantLayer
import com.bjd.iriscraft.core.psd.EyeAutoSplitPlan
import com.bjd.iriscraft.core.psd.ParsedPsdDocument
import com.bjd.iriscraft.core.psd.PsdColorVariantsAnalysis
import java.io.File

data class PsdImportSession(
    val sourceFileName: String,
    val localTempPsdFile: File,
    val document: ParsedPsdDocument,
    val colorVariants: PsdColorVariantsAnalysis = PsdColorVariantsAnalysis(emptyList()),
    val colorThumbnailFiles: Map<String, File> = emptyMap()
)

data class DetectedEyeCandidate(
    val index: Int,
    val cropFile: File,
    val widthPx: Int,
    val heightPx: Int,
    val verticalContentRatio: Float = 1.0f,
    val isRecommended: Boolean,
    val isPairRepresentative: Boolean
)

data class PendingColorVariantBatch(
    val session: PsdImportSession,
    val variants: List<DetectedColorVariantLayer>,
    val includeBackground: Boolean,
    val firstColorBitmapFile: File
)

data class PendingMultiEyeSplit(
    val sourceFileName: String,
    val sourceType: EyeSourceType,
    val unsplitFullFile: File?,
    val unsplitWidthPx: Int,
    val unsplitHeightPx: Int,
    val psdSourcePath: String?,
    val psdLayers: List<PsdLayerNode>,
    val psdGroupId: String? = null,
    val sourceDpi: Float = 0f,
    val importGroupId: String? = null,
    val importGroupName: String? = null,
    val plan: EyeAutoSplitPlan,
    val candidates: List<DetectedEyeCandidate>,
    val colorVariantBatch: PendingColorVariantBatch? = null
)

data class WorkspaceAssetGroupSummary(
    val groupId: String,
    val name: String,
    val assets: List<EyeAsset>
) {
    val enabledCount: Int get() = assets.count { it.enabled }
    val allEnabled: Boolean get() = assets.isNotEmpty() && assets.all { it.enabled }
    val avgWeight: Float get() = if (assets.isEmpty()) 1f else assets.map { it.effectiveLayoutWeight }.average().toFloat()
    val groupWeight: Float get() = if (assets.isEmpty()) 1f else assets.map { it.effectiveGroupLayoutWeight }.average().toFloat()
}

fun List<EyeAsset>.groupedByImportOrder(): List<WorkspaceAssetGroupSummary> {
    if (isEmpty()) return emptyList()
    val buckets = LinkedHashMap<String, MutableList<EyeAsset>>()
    val names = HashMap<String, String>()
    for (asset in this) {
        val gid = asset.effectiveImportGroupId
        buckets.getOrPut(gid) { mutableListOf() }.add(asset)
        if (!names.containsKey(gid) || !asset.importGroupName.isNullOrBlank()) {
            names[gid] = asset.effectiveImportGroupName
        }
    }
    return buckets.entries.map { (gid, list) ->
        WorkspaceAssetGroupSummary(
            groupId = gid,
            name = names[gid] ?: "默认素材组",
            assets = list
        )
    }
}

data class ExportResultFeedback(
    val title: String,
    val file: File,
    val mimeType: String,
    val note: String? = null
)

data class WorkspaceUiState(
    val projectId: String = "default_project",
    val projectName: String = "未命名璃瞳工程",
    val config: LayoutConfig = LayoutConfig(),
    val assets: List<EyeAsset> = emptyList(),
    val selectedAssetId: String? = null,
    val selectedPlacedInstanceId: String? = null,
    val plan: LayoutPlan = LayoutPlan(),
    val showcasePlan: ShowcasePlan = ShowcasePlan(3600, 4320, 3, 1, emptyList()),
    val currentPageIndex: Int = 0,
    val savedPresets: List<LayoutPresetTemplate> = emptyList(),
    val psdSession: PsdImportSession? = null,
    val pendingQuickImportAsset: EyeAsset? = null,
    val pendingQuickImportAssetIds: List<String> = emptyList(),
    val pendingMultiEyeSplit: PendingMultiEyeSplit? = null,
    val pendingMultiEyeSplitQueue: List<PendingMultiEyeSplit> = emptyList(),
    val pendingSplitAccumulatedAssetIds: List<String> = emptyList(),
    val editingAssetForFission: EyeAsset? = null,
    val hasManualFillStrategyOverride: Boolean = false,
    val layoutPulseNonce: Int = 0,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val lastExport: ExportResultFeedback? = null,
    val exportErrorMessage: String? = null,
    val tryOnConfig: TryOnConfig = TryOnConfig(),
    val savedDollHeads: List<SavedDollHeadProfile> = emptyList(),
    val tryOnMaskVersion: Int = 0,
    val eyeLibraryGroups: List<EyeLibraryGroup> = emptyList(),
    val selectedImportGroupId: String? = null,
    val isTopAssetRowExpanded: Boolean = true,
    val showEyeLibrarySheet: Boolean = false,
    val showQuickBatchExportSheet: Boolean = false,
    val quickBatchProgressText: String? = null,
    val exportNaming: ExportNamingConfig = ExportNamingConfig(),
    val importOriginalSizeByDefault: Boolean = false,
    val quickBatchFormat: QuickBatchExportFormat = QuickBatchExportFormat.PSD,
    val quickBatchJobs: List<QuickBatchJobItem> = QuickBatchExportPlanner.createDefaultJobs(),
    val savedQuickBatchPresets: List<QuickBatchExportPreset> = emptyList()
)
