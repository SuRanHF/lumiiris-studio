package com.bjd.iriscraft.feature.workspace

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.RectF
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bjd.iriscraft.core.image.DollHeadAiDetector
import com.bjd.iriscraft.core.image.DollHeadSocketAnalyzer
import com.bjd.iriscraft.core.image.EyeBitmapProcessor
import com.bjd.iriscraft.core.image.EyeColorFamilyMatcher
import com.bjd.iriscraft.core.image.ImageImportHelper
import com.bjd.iriscraft.core.image.ImageMetadataHelper
import com.bjd.iriscraft.core.image.SheetExporter
import com.bjd.iriscraft.core.layout.AssetReorderPlanner
import com.bjd.iriscraft.core.layout.CanvasDragActionMode
import com.bjd.iriscraft.core.layout.CanvasDragScopeMode
import com.bjd.iriscraft.core.layout.CanvasReorderDropAction
import com.bjd.iriscraft.core.layout.CanvasSlotReorderEngine
import com.bjd.iriscraft.core.layout.DefaultPrintLayoutEngine
import com.bjd.iriscraft.core.layout.DefaultShowcaseLayoutEngine
import com.bjd.iriscraft.core.layout.PrintLayoutEngine
import com.bjd.iriscraft.core.layout.QuickBatchExportPlanner
import com.bjd.iriscraft.core.layout.ShowcaseLayoutEngine
import com.bjd.iriscraft.core.model.AppPreferencesModel
import com.bjd.iriscraft.core.model.AppRuntimeDiagnostics
import com.bjd.iriscraft.core.model.ExportFileNameBuilder
import com.bjd.iriscraft.core.model.ExportNamingConfig
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeLibraryGroup
import com.bjd.iriscraft.core.model.EyeSourceType
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.IrisProject
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPresetTemplate
import com.bjd.iriscraft.core.model.LayoutUnitMode
import com.bjd.iriscraft.core.model.MultiColorOrderMode
import com.bjd.iriscraft.core.model.OutputColorMode
import com.bjd.iriscraft.core.model.PsdLayerNode
import com.bjd.iriscraft.core.model.QuickBatchExportFormat
import com.bjd.iriscraft.core.model.QuickBatchExportPreset
import com.bjd.iriscraft.core.model.QuickBatchJobItem
import com.bjd.iriscraft.core.model.SavedDollHeadProfile
import com.bjd.iriscraft.core.model.SocketCutoutToolMode
import com.bjd.iriscraft.core.model.TryOnConfig
import com.bjd.iriscraft.core.model.TryOnSubMode
import com.bjd.iriscraft.core.model.WorkMode
import com.bjd.iriscraft.core.model.ZoneLabelOffsetMm
import com.bjd.iriscraft.core.project.EyeLibraryRepository
import com.bjd.iriscraft.core.project.ProjectRepository
import com.bjd.iriscraft.core.psd.EyeSheetTopology
import com.bjd.iriscraft.core.psd.PsdAndroidDecoder
import com.bjd.iriscraft.core.psd.PsdAndroidExporter
import com.bjd.iriscraft.core.psd.PsdColorVariantsAnalysis
import com.bjd.iriscraft.core.psd.PsdLayerClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.bjd.iriscraft.core.image.ExistingArtworkMeasurement
import com.bjd.iriscraft.core.image.ExportSaveHelper
import com.bjd.iriscraft.core.model.EyeMetrics
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private data class PersistSnapshot(
    val projectId: String,
    val projectName: String,
    val config: LayoutConfig,
    val assets: List<EyeAsset>,
    val plan: com.bjd.iriscraft.core.model.LayoutPlan
)

private data class WorkspaceHistorySnapshot(
    val assets: List<EyeAsset>,
    val config: LayoutConfig,
    val plan: com.bjd.iriscraft.core.model.LayoutPlan,
    val selectedAssetId: String?,
    val currentPageIndex: Int,
    val hasManualFillStrategyOverride: Boolean
)

class WorkspaceViewModel(
    private val appContext: Context,
    private val projectRepository: ProjectRepository,
    private val eyeLibraryRepository: EyeLibraryRepository = EyeLibraryRepository(appContext),
    private val printEngine: PrintLayoutEngine = DefaultPrintLayoutEngine(),
    private val showcaseEngine: ShowcaseLayoutEngine = DefaultShowcaseLayoutEngine(),
    private val psdDecoder: PsdAndroidDecoder = PsdAndroidDecoder()
) : ViewModel() {

    private val _uiState = MutableStateFlow(WorkspaceUiState())
    val uiState: StateFlow<WorkspaceUiState> = _uiState.asStateFlow()
    private val exportCoordinator = WorkspaceExportCoordinator(appContext)

    private val undoStack = ArrayDeque<WorkspaceHistorySnapshot>()
    private val redoStack = ArrayDeque<WorkspaceHistorySnapshot>()
    private var lastConfigHistoryPushMs = 0L

    private fun captureHistorySnapshot(state: WorkspaceUiState): WorkspaceHistorySnapshot =
        WorkspaceHistorySnapshot(
            assets = state.assets,
            config = state.config,
            plan = state.plan,
            selectedAssetId = state.selectedAssetId,
            currentPageIndex = state.currentPageIndex,
            hasManualFillStrategyOverride = state.hasManualFillStrategyOverride
        )

    private fun pushUndoSnapshot(state: WorkspaceUiState = _uiState.value) {
        val snap = captureHistorySnapshot(state)
        if (undoStack.lastOrNull() == snap) return
        undoStack.addLast(snap)
        while (undoStack.size > 20) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val prev = undoStack.removeLast()
        val currentSnap = captureHistorySnapshot(_uiState.value)
        redoStack.addLast(currentSnap)
        while (redoStack.size > 20) redoStack.removeFirst()
        _uiState.update { state ->
            state.copy(
                assets = prev.assets,
                config = prev.config,
                plan = prev.plan,
                showcasePlan = showcaseEngine.generateShowcase(prev.assets, prev.config),
                selectedAssetId = prev.selectedAssetId,
                selectedPlacedInstanceId = null,
                currentPageIndex = prev.currentPageIndex.coerceIn(0, (prev.plan.pages.size - 1).coerceAtLeast(0)),
                hasManualFillStrategyOverride = prev.hasManualFillStrategyOverride,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已撤销上一步排版操作"
            )
        }
        flushProjectSaveNow()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val next = redoStack.removeLast()
        val currentSnap = captureHistorySnapshot(_uiState.value)
        undoStack.addLast(currentSnap)
        while (undoStack.size > 20) undoStack.removeFirst()
        _uiState.update { state ->
            state.copy(
                assets = next.assets,
                config = next.config,
                plan = next.plan,
                showcasePlan = showcaseEngine.generateShowcase(next.assets, next.config),
                selectedAssetId = next.selectedAssetId,
                selectedPlacedInstanceId = null,
                currentPageIndex = next.currentPageIndex.coerceIn(0, (next.plan.pages.size - 1).coerceAtLeast(0)),
                hasManualFillStrategyOverride = next.hasManualFillStrategyOverride,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已重做上一步排版操作"
            )
        }
        flushProjectSaveNow()
    }

    init {
        viewModelScope.launch {
            val presets = projectRepository.listPresets()
            val dollHeads = projectRepository.listDollHeads()
            val libraryGroups = runCatching { eyeLibraryRepository.listGroups() }.getOrDefault(emptyList())
            val existing = projectRepository.listProjects().firstOrNull()
            if (existing != null) {
                val restoredPlan = if (existing.plan.pages.isEmpty() && existing.assets.isNotEmpty()) {
                    printEngine.generatePlan(existing.assets, existing.config, existing.assets.firstOrNull()?.id)
                } else {
                    existing.plan
                }
                val firstAsset = existing.assets.firstOrNull()
                _uiState.update {
                    it.copy(
                        projectId = existing.id,
                        projectName = existing.name,
                        config = existing.config,
                        assets = existing.assets,
                        selectedAssetId = firstAsset?.id,
                        plan = restoredPlan,
                        showcasePlan = showcaseEngine.generateShowcase(existing.assets, existing.config),
                        savedPresets = presets,
                        savedDollHeads = dollHeads,
                        eyeLibraryGroups = libraryGroups,
                        tryOnConfig = if (firstAsset != null) {
                            it.tryOnConfig.copy(
                                previewDiameterMm = firstAsset.nominalDiameterMm,
                                previewIrisRatio = firstAsset.irisRatio
                            )
                        } else {
                            it.tryOnConfig
                        }
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        savedPresets = presets,
                        savedDollHeads = dollHeads,
                        eyeLibraryGroups = libraryGroups
                    )
                }
            }
            startAutoSaveObserver()
        }
    }

    @OptIn(FlowPreview::class)
    private fun startAutoSaveObserver() {
        viewModelScope.launch {
            _uiState
                .map { PersistSnapshot(it.projectId, it.projectName, it.config, it.assets, it.plan) }
                .distinctUntilChanged()
                .drop(1)
                .debounce(350)
                .collectLatest { snap ->
                    saveSnapshotToDisk(snap)
                }
        }
    }

    private suspend fun saveSnapshotToDisk(snap: PersistSnapshot) {
        runCatching {
            val existing = projectRepository.listProjects().firstOrNull { it.id == snap.projectId }
            val createdMs = existing?.createdAtEpochMs ?: System.currentTimeMillis()
            projectRepository.saveProject(
                IrisProject(
                    id = snap.projectId,
                    name = snap.projectName,
                    createdAtEpochMs = createdMs,
                    updatedAtEpochMs = System.currentTimeMillis(),
                    config = snap.config,
                    assets = snap.assets,
                    plan = snap.plan
                )
            )
        }
    }

    private fun flushProjectSaveNow() {
        val st = _uiState.value
        val snap = PersistSnapshot(st.projectId, st.projectName, st.config, st.assets, st.plan)
        viewModelScope.launch { saveSnapshotToDisk(snap) }
    }

    fun updateConfig(manualStrategyChanged: Boolean = false, transform: (LayoutConfig) -> LayoutConfig) {
        _uiState.update { state ->
            val newCfg = transform(state.config)
            if (newCfg != state.config) {
                val now = System.currentTimeMillis()
                if (manualStrategyChanged || now - lastConfigHistoryPushMs > 600L) {
                    pushUndoSnapshot(state)
                    lastConfigHistoryPushMs = now
                }
            }
            val newPlan = printEngine.generatePlan(state.assets, newCfg, state.selectedAssetId)
            val showcaseChanged = newCfg.workMode == WorkMode.SHOWCASE ||
                newCfg.showcaseConfig != state.config.showcaseConfig ||
                newCfg.eyeBase != state.config.eyeBase
            val newShowcase = if (showcaseChanged) {
                showcaseEngine.generateShowcase(state.assets, newCfg)
            } else {
                state.showcasePlan
            }
            state.copy(
                config = newCfg,
                plan = newPlan,
                showcasePlan = newShowcase,
                hasManualFillStrategyOverride = state.hasManualFillStrategyOverride || manualStrategyChanged,
                currentPageIndex = state.currentPageIndex.coerceIn(0, (newPlan.pages.size - 1).coerceAtLeast(0)),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun refreshShowcasePlan() {
        _uiState.update { state ->
            state.copy(showcasePlan = showcaseEngine.generateShowcase(state.assets, state.config))
        }
    }

    fun runOneClickLayout() {
        val current = _uiState.value
        if (current.assets.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "请先导入至少 1 张眼珠图片或 PSD 文件") }
            return
        }

        _uiState.update { state ->
            pushUndoSnapshot(state)
            val effectiveStrategy = if (state.hasManualFillStrategyOverride) {
                state.config.fillStrategy
            } else {
                FillStrategy.AUTO_FILL_SINGLE
            }
            val effectiveCfg = state.config.copy(fillStrategy = effectiveStrategy)
            val plan = printEngine.generatePlan(state.assets, effectiveCfg, state.selectedAssetId)
            val showcase = showcaseEngine.generateShowcase(state.assets, effectiveCfg)
            val msg = if (plan.statistics.overflowCount > 0) {
                "已排好 ${plan.statistics.totalActiveItems} 颗（有 ${plan.statistics.overflowCount} 组溢出当前页，可开启自动多页）"
            } else {
                "一键排好（${effectiveStrategy.displayName}）：共 ${plan.statistics.totalActiveItems} 颗 / ${plan.statistics.pageCount} 页（利用率 ${"%.1f".format(plan.statistics.areaUtilizationPercent)}%）"
            }
            state.copy(
                config = effectiveCfg,
                plan = plan,
                showcasePlan = showcase,
                currentPageIndex = 0,
                selectedPlacedInstanceId = null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = msg
            )
        }
    }

    fun selectPage(index: Int) {
        _uiState.update {
            it.copy(currentPageIndex = index.coerceIn(0, (it.plan.pages.size - 1).coerceAtLeast(0)))
        }
    }

    fun selectAsset(assetId: String) {
        _uiState.update { it.copy(selectedAssetId = assetId) }
    }

    fun selectPlacedInstance(instanceId: String?) {
        _uiState.update { it.copy(selectedPlacedInstanceId = instanceId) }
    }

    fun nudgePlacedItem(instanceId: String, deltaXMm: Float, deltaYMm: Float) {
        _uiState.update { state ->
            state.copy(plan = printEngine.nudgeItem(state.plan, instanceId, deltaXMm, deltaYMm))
        }
    }

    fun deletePlacedItem(instanceId: String) {
        _uiState.update { state ->
            pushUndoSnapshot(state)
            state.copy(
                plan = printEngine.deleteItem(state.plan, instanceId),
                selectedPlacedInstanceId = null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun replacePlacedItemWithSelectedAsset(instanceId: String) {
        val state = _uiState.value
        val targetAsset = state.assets.firstOrNull { it.id == state.selectedAssetId } ?: return
        _uiState.update {
            pushUndoSnapshot(it)
            it.copy(
                plan = printEngine.replaceItemAsset(it.plan, instanceId, targetAsset, it.config),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "已替换为：${targetAsset.name}"
            )
        }
    }

    fun toggleMirrorPlacedItem(instanceId: String) {
        val exists = _uiState.value.plan.pages.any { page ->
            page.items.any { it.instanceId == instanceId && !it.deleted }
        }
        if (!exists) return
        _uiState.update { state ->
            pushUndoSnapshot(state)
            state.copy(
                plan = printEngine.toggleMirrorItem(state.plan, instanceId),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "已水平翻转选中的单颗眼珠"
            )
        }
        flushProjectSaveNow()
    }

    fun openEditorForPlacedInstance(instanceId: String) {
        val state = _uiState.value
        val placed = state.plan.pages.asSequence()
            .flatMap { it.items.asSequence() }
            .firstOrNull { it.instanceId == instanceId && !it.deleted }
            ?: return
        val asset = state.assets.firstOrNull { it.id == placed.assetId } ?: return
        _uiState.update { it.copy(selectedAssetId = asset.id) }
        openFissionEditor(asset)
    }

    fun reorderCanvasSlot(
        sourceUnitKey: String,
        targetUnitKey: String,
        actionMode: CanvasDragActionMode,
        scopeMode: CanvasDragScopeMode
    ) {
        val state = _uiState.value
        val res = CanvasSlotReorderEngine.applyReorder(
            plan = state.plan,
            assets = state.assets,
            sourceUnitKey = sourceUnitKey,
            targetUnitKey = targetUnitKey,
            actionMode = actionMode,
            scopeMode = scopeMode
        )
        if (!res.changed) return

        val newShowcase = if (res.assets != state.assets) {
            showcaseEngine.generateShowcase(res.assets, state.config)
        } else {
            state.showcasePlan
        }
        val safePage = state.currentPageIndex.coerceIn(0, (res.plan.pages.size - 1).coerceAtLeast(0))
        _uiState.update { cur ->
            pushUndoSnapshot(cur)
            cur.copy(
                assets = res.assets,
                plan = res.plan,
                showcasePlan = newShowcase,
                currentPageIndex = safePage,
                selectedPlacedInstanceId = null,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = res.summary
            )
        }
        flushProjectSaveNow()
    }

    fun applyExplicitGroupOrder(orderedGroupKeys: List<String>) {
        val state = _uiState.value
        val reordered = AssetReorderPlanner.applyGroupKeyOrder(state.assets, orderedGroupKeys)
        if (reordered.map { it.id } == state.assets.map { it.id }) return
        val newPlan = printEngine.generatePlan(reordered, state.config, state.selectedAssetId)
        val newShowcase = showcaseEngine.generateShowcase(reordered, state.config)
        val safePage = state.currentPageIndex.coerceIn(0, (newPlan.pages.size - 1).coerceAtLeast(0))
        _uiState.update { cur ->
            pushUndoSnapshot(cur)
            cur.copy(
                assets = reordered,
                plan = newPlan,
                showcasePlan = newShowcase,
                currentPageIndex = safePage,
                selectedPlacedInstanceId = null,
                layoutPulseNonce = cur.layoutPulseNonce + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "已按新分组顺序重排（共 ${orderedGroupKeys.size} 组）"
            )
        }
        flushProjectSaveNow()
    }

    fun applyExplicitAssetOrder(orderedAssetIds: List<String>) {
        val state = _uiState.value
        val reordered = AssetReorderPlanner.applyAssetIdOrder(state.assets, orderedAssetIds)
        if (reordered.map { it.id } == state.assets.map { it.id }) return
        val newPlan = printEngine.generatePlan(reordered, state.config, state.selectedAssetId)
        val newShowcase = showcaseEngine.generateShowcase(reordered, state.config)
        val safePage = state.currentPageIndex.coerceIn(0, (newPlan.pages.size - 1).coerceAtLeast(0))
        _uiState.update { cur ->
            pushUndoSnapshot(cur)
            cur.copy(
                assets = reordered,
                plan = newPlan,
                showcasePlan = newShowcase,
                currentPageIndex = safePage,
                selectedPlacedInstanceId = null,
                layoutPulseNonce = cur.layoutPulseNonce + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "已按新款式顺序重排（共 ${reordered.size} 款）"
            )
        }
        flushProjectSaveNow()
    }

    fun updateAsset(assetId: String, transform: (EyeAsset) -> EyeAsset) {
        _uiState.update { state ->
            pushUndoSnapshot(state)
            val newAssets = state.assets.map { if (it.id == assetId) transform(it) else it }
            val newPlan = printEngine.generatePlan(newAssets, state.config, state.selectedAssetId)
            val newShowcase = showcaseEngine.generateShowcase(newAssets, state.config)
            state.copy(
                assets = newAssets,
                plan = newPlan,
                showcasePlan = newShowcase,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun duplicateAsset(assetId: String, mirrorHorizontally: Boolean = false) {
        var createdName = ""
        _uiState.update { state ->
            val idx = state.assets.indexOfFirst { it.id == assetId }
            val target = state.assets.getOrNull(idx) ?: return@update state
            pushUndoSnapshot(state)
            val cleanBase = target.name
                .removeSuffix("·镜像")
                .removeSuffix("·副本")
                .take(14)
                .ifBlank { "眼珠" }
            val suffix = if (mirrorHorizontally) "·镜像" else "·副本"
            val copy = target.copy(
                id = "copy_${UUID.randomUUID().toString().take(8)}",
                name = "$cleanBase$suffix",
                code = "#%02d".format(state.assets.size + 1),
                mirrorHorizontal = if (mirrorHorizontally) !target.mirrorHorizontal else target.mirrorHorizontal
            )
            createdName = copy.name
            val newAssets = state.assets.toMutableList().apply { add(idx + 1, copy) }
            val newPlan = printEngine.generatePlan(newAssets, state.config, copy.id)
            val newShowcase = showcaseEngine.generateShowcase(newAssets, state.config)
            state.copy(
                assets = newAssets,
                selectedAssetId = copy.id,
                editingAssetForFission = null,
                plan = newPlan,
                showcasePlan = newShowcase,
                layoutPulseNonce = state.layoutPulseNonce + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = if (mirrorHorizontally) "已镜像复制一份：$createdName" else "已复制一份：$createdName"
            )
        }
        if (createdName.isNotEmpty()) flushProjectSaveNow()
    }

    fun splitPairedAssetIntoSingles(assetId: String) {
        var didSplit = false
        _uiState.update { state ->
            val idx = state.assets.indexOfFirst { it.id == assetId }
            val target = state.assets.getOrNull(idx) ?: return@update state
            val rightPath = target.pairedRightBitmapPath?.takeIf { it.isNotBlank() } ?: return@update state
            pushUndoSnapshot(state)
            val cleanBase = target.name
                .removeSuffix("·对眼")
                .replace(Regex("·第\\d+对$"), "")
                .take(14)
                .ifBlank { "眼珠" }
            val leftSingle = target.copy(
                name = "$cleanBase·左",
                pairedRightBitmapPath = null,
                rightEyeMirrorOverride = null
            )
            val rightSingle = target.copy(
                id = "splitr_${UUID.randomUUID().toString().take(8)}",
                name = "$cleanBase·右",
                code = "#%02d".format(state.assets.size + 1),
                localBitmapPath = rightPath,
                pairedRightBitmapPath = null,
                mirrorHorizontal = target.resolveRightEyeMirrorHorizontal(state.config.pairRightEyeMirror),
                rightEyeMirrorOverride = null
            )
            val newAssets = state.assets.toMutableList().apply {
                removeAt(idx)
                add(idx, rightSingle)
                add(idx, leftSingle)
            }
            val switchedToSingle = state.config.unitMode == LayoutUnitMode.PAIR
            val newCfg = if (switchedToSingle) {
                state.config.copy(unitMode = LayoutUnitMode.SINGLE)
            } else {
                state.config
            }
            val newPlan = printEngine.generatePlan(newAssets, newCfg, leftSingle.id)
            val newShowcase = showcaseEngine.generateShowcase(newAssets, newCfg)
            didSplit = true
            state.copy(
                assets = newAssets,
                config = newCfg,
                selectedAssetId = leftSingle.id,
                selectedPlacedInstanceId = null,
                editingAssetForFission = null,
                plan = newPlan,
                showcasePlan = newShowcase,
                layoutPulseNonce = state.layoutPulseNonce + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = if (switchedToSingle) {
                    "已将「${target.name}」拆开为 2 颗独立单眼，并切换为单颗模式防翻倍"
                } else {
                    "已将「${target.name}」拆开为 2 颗独立单眼（左 / 右）"
                }
            )
        }
        if (didSplit) flushProjectSaveNow()
    }

    fun pairTwoSingleAssets(firstAssetId: String, secondAssetId: String) {
        if (firstAssetId.isBlank() || secondAssetId.isBlank() || firstAssetId == secondAssetId) return
        var didPair = false
        _uiState.update { state ->
            val idxA = state.assets.indexOfFirst { it.id == firstAssetId }
            val idxB = state.assets.indexOfFirst { it.id == secondAssetId }
            val a = state.assets.getOrNull(idxA) ?: return@update state
            val b = state.assets.getOrNull(idxB) ?: return@update state
            if (a.isPairedAsset || b.isPairedAsset) {
                return@update state.copy(statusMessage = "仅支持将两颗独立单眼合并为 1 对，已成对素材请先拆开")
            }
            pushUndoSnapshot(state)
            val cleanBase = a.name
                .removeSuffix("·左")
                .removeSuffix("·右")
                .take(12)
                .ifBlank { "眼珠" }
            val rightMirrorRelative = a.mirrorHorizontal xor b.mirrorHorizontal
            val merged = a.copy(
                name = "$cleanBase·对眼",
                pairedRightBitmapPath = b.localBitmapPath,
                rightEyeMirrorOverride = rightMirrorRelative
            )
            val newAssets = cleanupSingletonColorFamilies(
                state.assets.mapNotNull { item ->
                    when (item.id) {
                        a.id -> merged
                        b.id -> null
                        else -> item
                    }
                }
            )
            val newCfg = state.config.copy(unitMode = LayoutUnitMode.PAIR)
            val newPlan = printEngine.generatePlan(newAssets, newCfg, merged.id)
            val newShowcase = showcaseEngine.generateShowcase(newAssets, newCfg)
            didPair = true
            state.copy(
                assets = newAssets,
                config = newCfg,
                selectedAssetId = merged.id,
                selectedPlacedInstanceId = null,
                editingAssetForFission = null,
                plan = newPlan,
                showcasePlan = newShowcase,
                layoutPulseNonce = state.layoutPulseNonce + 1,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "已将「${a.name}」与「${b.name}」合并为 1 对（左+右）"
            )
        }
        if (didPair) flushProjectSaveNow()
    }

    fun removeAsset(assetId: String) {
        _uiState.update { state ->
            pushUndoSnapshot(state)
            val newAssets = cleanupSingletonColorFamilies(state.assets.filterNot { it.id == assetId })
            val newSel = if (state.selectedAssetId == assetId) newAssets.firstOrNull()?.id else state.selectedAssetId
            val autoCfg = if (!state.hasManualFillStrategyOverride) {
                state.config.copy(fillStrategy = FillStrategy.AUTO_FILL_SINGLE)
            } else {
                state.config
            }
            val newPlan = printEngine.generatePlan(newAssets, autoCfg, newSel)
            val newShowcase = showcaseEngine.generateShowcase(newAssets, autoCfg)
            state.copy(
                assets = newAssets,
                config = autoCfg,
                selectedAssetId = newSel,
                selectedPlacedInstanceId = null,
                plan = newPlan,
                showcasePlan = newShowcase,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = if (newAssets.isEmpty()) "已清空眼珠素材，请重新导入" else "已移除该眼珠并重新铺满排版"
            )
        }
        flushProjectSaveNow()
    }

    fun clearAllAssets() {
        _uiState.update { state ->
            pushUndoSnapshot(state)
            val emptyPlan = printEngine.generatePlan(emptyList(), state.config, null)
            val emptyShowcase = showcaseEngine.generateShowcase(emptyList(), state.config)
            state.copy(
                assets = emptyList(),
                selectedAssetId = null,
                selectedPlacedInstanceId = null,
                plan = emptyPlan,
                showcasePlan = emptyShowcase,
                currentPageIndex = 0,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "已一键清空全部眼珠（当前纸张与尺寸参数已保留）"
            )
        }
        flushProjectSaveNow()
    }

    fun importFilesFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在识别与解析素材...") }
            val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
            val batchNewAssets = mutableListOf<EyeAsset>()
            val importedIds = mutableListOf<String>()
            val pendingSplits = mutableListOf<PendingMultiEyeSplit>()
            var lastImportedAsset: EyeAsset? = null
            val targetInitMm = defaultImportVerticalMm()
            val existingAssetCount = _uiState.value.assets.size
            val batchGroupId = "igrp_${UUID.randomUUID().toString().take(8)}"
            val firstCleanName = resolveFileName(uris.first()).substringBeforeLast('.').take(16).ifBlank { "导入素材" }
            val batchGroupName = if (uris.size > 1) "$firstCleanName 等${uris.size}张" else firstCleanName

            for (uri in uris) {
                val fileName = resolveFileName(uri)
                if (fileName.endsWith(".psd", ignoreCase = true) || fileName.endsWith(".psb", ignoreCase = true)) {
                    runCatching {
                        val tempPsd = File(appContext.cacheDir, "psd_imports/${UUID.randomUUID()}_$fileName")
                        withContext(Dispatchers.IO) {
                            tempPsd.parentFile?.mkdirs()
                            appContext.contentResolver.openInputStream(uri)?.use { input ->
                                FileOutputStream(tempPsd).use { out -> input.copyTo(out) }
                            } ?: error("无法读取 PSD 文件流")
                        }
                        val parsedMeta = psdDecoder.parseMetadata(tempPsd)
                        val colorAnalysis = runCatching { psdDecoder.detectColorVariants(tempPsd, parsedMeta) }
                            .getOrDefault(PsdColorVariantsAnalysis(emptyList()))
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                psdSession = PsdImportSession(fileName, tempPsd, parsedMeta, colorAnalysis),
                                statusMessage = if (colorAnalysis.variants.size >= 2) {
                                    "已自动识别出 ${colorAnalysis.variants.size} 款叠层配色"
                                } else {
                                    null
                                }
                            )
                        }
                        if (colorAnalysis.variants.size >= 2) {
                            preloadColorVariantThumbnails(tempPsd, parsedMeta, colorAnalysis)
                        }
                        return@launch
                    }.onFailure { err ->
                        AppRuntimeDiagnostics.logError("PSD_OPEN", "PSD 解析失败: $fileName", err)
                        _uiState.update { it.copy(isBusy = false, statusMessage = "PSD 解析失败: ${err.message}") }
                    }
                } else {
                    runCatching {
                        val detectedDpi = withContext(Dispatchers.IO) {
                            ImageMetadataHelper.readPhysicalDpi(appContext, uri)?.second?.toFloat() ?: 0f
                        }
                        val detectedIccPath = withContext(Dispatchers.IO) {
                            ImageMetadataHelper.extractEmbeddedIccProfile(appContext, uri)?.let { iccBytes ->
                                val iccDir = File(assetDir, "icc").apply { mkdirs() }
                                val hash = iccBytes.contentHashCode().toUInt().toString(16)
                                File(iccDir, "src_$hash.icc").apply { if (!exists()) writeBytes(iccBytes) }.absolutePath
                            }
                        }
                        val bmp = ImageImportHelper.decodeUri(appContext, uri, maxDimension = 4096)
                        val pendingSplit = tryPrepareMultiEyeSplit(
                            bmp = bmp,
                            assetDir = assetDir,
                            sourceFileName = fileName,
                            baseName = fileName.substringBeforeLast('.').take(18),
                            sourceType = EyeSourceType.IMAGE,
                            psdSourcePath = null,
                            psdLayers = emptyList(),
                            sourceDpi = detectedDpi,
                            importGroupId = batchGroupId,
                            importGroupName = batchGroupName
                        )
                        if (pendingSplit != null) {
                            pendingSplits.add(pendingSplit)
                            return@runCatching
                        }

                        val id = "eye_${UUID.randomUUID().toString().take(8)}"
                        val dest = File(assetDir, "$id.png")
                        val metrics = measureSaveBitmap(bmp, dest, trimTransparent = true)
                        bmp.recycle()

                        val nextIndex = existingAssetCount + batchNewAssets.size + 1
                        val rawAsset = EyeAsset(
                            id = id,
                            name = fileName.substringBeforeLast('.').take(18),
                            code = "#%02d".format(nextIndex),
                            sourceType = EyeSourceType.IMAGE,
                            localBitmapPath = dest.absolutePath,
                            originalWidthPx = metrics.widthPx,
                            originalHeightPx = metrics.heightPx,
                            verticalContentRatio = metrics.verticalContentRatio,
                            sourceDpi = detectedDpi,
                            sourceIccProfilePath = detectedIccPath,
                            importGroupId = batchGroupId,
                            importGroupName = batchGroupName
                        )
                        val newAsset = if (_uiState.value.importOriginalSizeByDefault) {
                            EyeMetrics.applyOriginalPhysicalSize(rawAsset, detectedDpi.toDouble(), detectedDpi.toDouble())
                        } else {
                            EyeMetrics.applyCalibratedVerticalDiameter(rawAsset, targetInitMm)
                        }
                        batchNewAssets.add(newAsset)
                        lastImportedAsset = newAsset
                        importedIds.add(newAsset.id)
                    }.onFailure { err ->
                        AppRuntimeDiagnostics.logError("IMG_IMPORT", "图片导入失败: $fileName", err)
                        _uiState.update { it.copy(statusMessage = "图片导入失败: ${err.message}") }
                    }
                }
            }

            // PC v1.3.6 parity: commit all decoded single-eye images in ONE atomic batch (1 undo snapshot, 1 relayout)
            val importedCount = batchNewAssets.size
            if (batchNewAssets.isNotEmpty()) {
                _uiState.update { state ->
                    pushUndoSnapshot(state)
                    val newAssets = state.assets + batchNewAssets
                    val autoCfg = if (!state.hasManualFillStrategyOverride) {
                        state.config.copy(fillStrategy = FillStrategy.AUTO_FILL_SINGLE)
                    } else {
                        state.config
                    }
                    val selId = batchNewAssets.last().id
                    val newPlan = printEngine.generatePlan(newAssets, autoCfg, selId)
                    val newShowcase = showcaseEngine.generateShowcase(newAssets, autoCfg)
                    state.copy(
                        assets = newAssets,
                        selectedAssetId = selId,
                        config = autoCfg,
                        plan = newPlan,
                        showcasePlan = newShowcase,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty()
                    )
                }
                flushProjectSaveNow()
            }

            _uiState.update { state ->
                if (pendingSplits.isNotEmpty()) {
                    val firstSplit = pendingSplits.first()
                    state.copy(
                        isBusy = false,
                        pendingMultiEyeSplit = firstSplit,
                        pendingMultiEyeSplitQueue = pendingSplits.drop(1),
                        pendingSplitAccumulatedAssetIds = importedIds.toList(),
                        layoutPulseNonce = if (importedCount > 0) state.layoutPulseNonce + 1 else state.layoutPulseNonce,
                        statusMessage = firstSplit.plan.summaryTitle
                    )
                } else {
                    val showQuickConfirm = importedIds.isNotEmpty() && lastImportedAsset != null && !state.importOriginalSizeByDefault
                    state.copy(
                        isBusy = false,
                        pendingQuickImportAsset = if (showQuickConfirm) lastImportedAsset else null,
                        pendingQuickImportAssetIds = if (showQuickConfirm) importedIds.toList() else emptyList(),
                        layoutPulseNonce = if (importedCount > 0) state.layoutPulseNonce + 1 else state.layoutPulseNonce,
                        statusMessage = if (importedCount > 0) {
                            if (state.importOriginalSizeByDefault) {
                                "已按原图 1:1 真实尺寸批量导入 $importedCount 个素材（分组：$batchGroupName）"
                            } else {
                                "已批量导入 $importedCount 个素材（分组：$batchGroupName）"
                            }
                        } else state.statusMessage
                    )
                }
            }
        }
    }

    fun dismissQuickImportDialog() {
        _uiState.update { it.copy(pendingQuickImportAsset = null, pendingQuickImportAssetIds = emptyList()) }
    }

    fun confirmQuickImport(
        asset: EyeAsset,
        diameterMm: Float,
        irisRatio: Float,
        fillStrategy: FillStrategy,
        desiredCount: Int,
        unitMode: LayoutUnitMode,
        hGapMm: Float,
        vGapMm: Float,
        useOriginalDpi1to1: Boolean = false,
        alsoSaveToLibrary: Boolean = false,
        customGroupName: String? = null
    ) {
        val batchSet = _uiState.value.pendingQuickImportAssetIds.ifEmpty { listOf(asset.id) }.toSet()
        val cleanGroupName = customGroupName?.trim()?.takeIf { it.isNotBlank() }
        var savedBatchAssets: List<EyeAsset> = emptyList()

        _uiState.update { state ->
            pushUndoSnapshot(state)
            val updatedAssets = state.assets.map { item ->
                if (item.id in batchSet) {
                    val renamed = if (cleanGroupName != null) item.copy(importGroupName = cleanGroupName) else item
                    val configured = renamed.copy(irisRatio = irisRatio, desiredCount = desiredCount)
                    if (useOriginalDpi1to1) {
                        EyeMetrics.applyOriginalPhysicalSize(configured)
                    } else {
                        EyeMetrics.applyCalibratedVerticalDiameter(configured, diameterMm)
                    }
                } else {
                    item
                }
            }
            savedBatchAssets = updatedAssets.filter { it.id in batchSet }
            val newCfg = state.config.copy(
                fillStrategy = fillStrategy,
                unitMode = unitMode,
                horizontalGapMm = hGapMm,
                verticalGapMm = vGapMm
            )
            val newPlan = printEngine.generatePlan(updatedAssets, newCfg, asset.id)
            val newShowcase = showcaseEngine.generateShowcase(updatedAssets, newCfg)
            val sizeSummary = if (useOriginalDpi1to1) "原图 1:1 物理尺寸" else "真实高度 ${"%.1f".format(diameterMm)}mm"
            state.copy(
                assets = updatedAssets,
                config = newCfg,
                selectedAssetId = asset.id,
                plan = newPlan,
                showcasePlan = newShowcase,
                pendingQuickImportAsset = null,
                pendingQuickImportAssetIds = emptyList(),
                hasManualFillStrategyOverride = (fillStrategy == FillStrategy.MIXED_BATCH),
                currentPageIndex = 0,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已按$sizeSummary 排好 ${batchSet.size} 款共 ${newPlan.statistics.totalActiveItems} 颗（${newPlan.statistics.pageCount} 页）"
            )
        }
        flushProjectSaveNow()
        if (alsoSaveToLibrary && savedBatchAssets.isNotEmpty()) {
            val libGroupName = cleanGroupName ?: savedBatchAssets.first().effectiveImportGroupName
            viewModelScope.launch {
                runCatching {
                    eyeLibraryRepository.saveGroupFromAssets(libGroupName, savedBatchAssets)
                }.onSuccess { savedGroup ->
                    val allGroups = runCatching { eyeLibraryRepository.listGroups() }.getOrDefault(_uiState.value.eyeLibraryGroups)
                    _uiState.update {
                        it.copy(
                            eyeLibraryGroups = allGroups,
                            statusMessage = "${it.statusMessage.orEmpty()} · 已同步存入眼珠库「${savedGroup.name}」"
                        )
                    }
                }
            }
        }
    }

    /**
     * Re-measures every existing asset's real eye/dot vertical height ratio and scales all eyes uniformly.
     */
    fun resizeAllAssets(verticalHeightMm: Float) {
        val currentAssets = _uiState.value.assets
        if (currentAssets.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在重测全部眼珠真实上下高度并统一覆盖...") }
            val remeasured = withContext(Dispatchers.IO) {
                currentAssets.map { item ->
                    val measured = ImageImportHelper.measureExistingFile(item.localBitmapPath)
                    val base = if (measured != null) {
                        item.copy(
                            originalWidthPx = measured.widthPx,
                            originalHeightPx = measured.heightPx,
                            verticalContentRatio = measured.verticalContentRatio
                        )
                    } else {
                        item
                    }
                    EyeMetrics.applyCalibratedVerticalDiameter(base, verticalHeightMm)
                }
            }
            _uiState.update { state ->
                pushUndoSnapshot(state)
                val newPlan = printEngine.generatePlan(remeasured, state.config, state.selectedAssetId)
                val newShowcase = showcaseEngine.generateShowcase(remeasured, state.config)
                state.copy(
                    isBusy = false,
                    assets = remeasured,
                    plan = newPlan,
                    showcasePlan = newShowcase,
                    currentPageIndex = 0,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty(),
                    layoutPulseNonce = state.layoutPulseNonce + 1,
                    statusMessage = "已将全部 ${remeasured.size} 组眼珠统一覆盖为 ${"%.1f".format(verticalHeightMm)}mm（共 ${newPlan.statistics.totalActiveItems} 颗）"
                )
            }
            flushProjectSaveNow()
        }
    }

    fun dismissPsdDialog() {
        _uiState.update { it.copy(psdSession = null) }
    }

    private fun preloadColorVariantThumbnails(
        psdFile: File,
        doc: com.bjd.iriscraft.core.psd.ParsedPsdDocument,
        analysis: PsdColorVariantsAnalysis
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val allVariantIds = analysis.variants.map { it.layerId }.toSet()
            val thumbDir = File(appContext.cacheDir, "psd_thumbs").apply { mkdirs() }
            val prefix = UUID.randomUUID().toString().take(8)
            var firstFocusRegion: com.bjd.iriscraft.core.psd.DetectedEyeRegion? = null
            var refW = 1f
            var refH = 1f

            for (variant in analysis.variants) {
                if (_uiState.value.psdSession?.localTempPsdFile != psdFile) break
                runCatching {
                    val composed = psdDecoder.composeColorVariant(
                        psdFile = psdFile,
                        doc = doc,
                        activeVariantId = variant.layerId,
                        allVariantIds = allVariantIds,
                        includeBackground = false,
                        maxOutputDimension = 220
                    )
                    // If colorway contains 2 or 4 eyes, zoom crop the 1st eyeball so Mode D shows a sharp iris close-up!
                    if (firstFocusRegion == null) {
                        val eyePlan = psdDecoder.analyzeMultiEyeBitmap(composed)
                        firstFocusRegion = eyePlan.regions.firstOrNull()
                        refW = composed.width.coerceAtLeast(1).toFloat()
                        refH = composed.height.coerceAtLeast(1).toFloat()
                    }
                    val finalThumb = firstFocusRegion?.let { reg ->
                        val cw = composed.width.coerceAtLeast(1)
                        val ch = composed.height.coerceAtLeast(1)
                        val cropL = ((reg.cropLeft / refW) * cw).toInt().coerceIn(0, cw - 1)
                        val cropT = ((reg.cropTop / refH) * ch).toInt().coerceIn(0, ch - 1)
                        val cropW = ((reg.cropWidth / refW) * cw).toInt().coerceIn(1, cw - cropL)
                        val cropH = ((reg.cropHeight / refH) * ch).toInt().coerceIn(1, ch - cropT)
                        val mapped = reg.copy(
                            cropLeft = cropL,
                            cropTop = cropT,
                            cropSize = maxOf(cropW, cropH),
                            cropWidth = cropW,
                            cropHeight = cropH
                        )
                        psdDecoder.cropRegionBitmap(composed, mapped).also { composed.recycle() }
                    } ?: composed

                    val thumbFile = File(thumbDir, "${prefix}_${variant.layerId}.png")
                    ImageImportHelper.saveBitmapAsPng(finalThumb, thumbFile)
                    finalThumb.recycle()

                    _uiState.update { state ->
                        val sess = state.psdSession ?: return@update state
                        if (sess.localTempPsdFile != psdFile) return@update state
                        state.copy(
                            psdSession = sess.copy(
                                colorThumbnailFiles = sess.colorThumbnailFiles + (variant.layerId to thumbFile)
                            )
                        )
                    }
                }
            }
        }
    }

    fun importPsdColorVariants(
        session: PsdImportSession,
        selectedVariantIds: Set<String>,
        includeBackground: Boolean,
        orderMode: MultiColorOrderMode = _uiState.value.config.multiColorOrderMode
    ) {
        val variants = session.colorVariants.variants.filter { it.layerId in selectedVariantIds }
        if (variants.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "请至少勾选 1 个配色图层") }
            return
        }
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isBusy = true,
                    psdSession = null,
                    config = state.config.copy(multiColorOrderMode = orderMode),
                    statusMessage = "正在识别第 1 款配色中的对眼结构..."
                )
            }
            runCatching {
                val allVariantIds = session.colorVariants.variants.map { it.layerId }.toSet()
                val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
                val layersSnapshot = session.document.layersTopToBottom.map { it.node }
                val firstVariant = variants.first()

                val firstBmp = psdDecoder.composeColorVariant(
                    psdFile = session.localTempPsdFile,
                    doc = session.document,
                    activeVariantId = firstVariant.layerId,
                    allVariantIds = allVariantIds,
                    includeBackground = includeBackground,
                    maxOutputDimension = 3200
                )
                val firstAnalysis = withContext(Dispatchers.IO) { psdDecoder.extractMultiEyeCrops(firstBmp) }

                // A2: If colorway #1 contains 2+ pairs (4+ eyes), ask user once which pair(s) to extract and batch apply to all colors!
                val psdImportGroupId = "igrp_${UUID.randomUUID().toString().take(8)}"
                val psdImportGroupName = session.sourceFileName.substringBeforeLast('.').take(20).ifBlank { "PSD 配色组" }
                val psdDpi = session.document.header.dpi.toFloat()
                if (firstAnalysis.plan.pairGroups.size >= 2 && firstAnalysis.crops.size >= 2) {
                    val firstRawFile = File(assetDir, "colorbatch_raw_${UUID.randomUUID().toString().take(8)}.png")
                    withContext(Dispatchers.IO) {
                        ImageImportHelper.saveBitmapAsPng(firstBmp, firstRawFile)
                    }
                    firstBmp.recycle()

                    val recSet = firstAnalysis.plan.recommendedIndices.toSet()
                    val pairSet = firstAnalysis.plan.pairRepresentativeIndices.toSet()
                    val candidates = withContext(Dispatchers.IO) {
                        firstAnalysis.crops.mapIndexed { idx, cropBmp ->
                            val cropFile = File(assetDir, "split_${UUID.randomUUID().toString().take(8)}_$idx.png")
                            trimAndSaveCandidate(
                                cropBmp = cropBmp,
                                cropFile = cropFile,
                                index = idx,
                                trimTransparent = !includeBackground,
                                isRecommended = idx in recSet,
                                isPairRepresentative = idx in pairSet
                            )
                        }
                    }

                    val pending = PendingMultiEyeSplit(
                        sourceFileName = session.sourceFileName,
                        sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                        unsplitFullFile = null,
                        unsplitWidthPx = 0,
                        unsplitHeightPx = 0,
                        psdSourcePath = session.localTempPsdFile.absolutePath,
                        psdLayers = layersSnapshot,
                        sourceDpi = psdDpi,
                        importGroupId = psdImportGroupId,
                        importGroupName = psdImportGroupName,
                        plan = firstAnalysis.plan,
                        candidates = candidates,
                        colorVariantBatch = PendingColorVariantBatch(
                            session = session,
                            variants = variants,
                            includeBackground = includeBackground,
                            firstColorBitmapFile = firstRawFile
                        )
                    )
                    return@runCatching pending to 0
                }

                // Single eye or single pair per colorway: directly extract all checked colors sharing 1 design family!
                val basePrefix = session.sourceFileName.substringBeforeLast('.').take(10)
                val designGroupId = "psdc_${UUID.randomUUID().toString().take(8)}"
                val addedIds = mutableListOf<String>()
                var lastAddedAsset: EyeAsset? = null
                val targetInitMm = defaultImportVerticalMm()

                suspend fun ingestColorBitmap(bmp: Bitmap, colorName: String, analysis: com.bjd.iriscraft.core.psd.BitmapMultiEyeAnalysis) {
                    val pairs = analysis.plan.dedupedPairGroups
                    if (pairs.isNotEmpty() && analysis.plan.regions.size >= 2) {
                        val p = pairs.first()
                        val bmpL = psdDecoder.cropRegionBitmap(bmp, analysis.plan.regions[p.first])
                        val bmpR = psdDecoder.cropRegionBitmap(bmp, analysis.plan.regions[p.second])
                        val id = "psdc_${UUID.randomUUID().toString().take(8)}"
                        val fileL = File(assetDir, "${id}_l.png")
                        val fileR = File(assetDir, "${id}_r.png")
                        val metricsL = measureSaveBitmap(bmpL, fileL, trimTransparent = !includeBackground)
                        val metricsR = measureSaveBitmap(bmpR, fileR, trimTransparent = !includeBackground)
                        val pairMetrics = ImageImportHelper.harmonizePairedBitmapsInPlace(
                            leftFile = fileL,
                            rightFile = fileR,
                            leftVerticalRatio = metricsL.verticalContentRatio,
                            rightVerticalRatio = metricsR.verticalContentRatio
                        ) ?: metricsL
                        bmpL.recycle(); bmpR.recycle()

                        val nextIdx = _uiState.value.assets.size + 1
                        val asset = EyeMetrics.applyCalibratedVerticalDiameter(
                            EyeAsset(
                                id = id,
                                name = colorName.take(16),
                                code = "#%02d".format(nextIdx),
                                sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                                localBitmapPath = fileL.absolutePath,
                                pairedRightBitmapPath = fileR.absolutePath,
                                psdSourcePath = session.localTempPsdFile.absolutePath,
                                psdLayers = layersSnapshot,
                                psdGroupId = designGroupId,
                                originalWidthPx = pairMetrics.widthPx,
                                originalHeightPx = pairMetrics.heightPx,
                                verticalContentRatio = pairMetrics.verticalContentRatio,
                                sourceDpi = psdDpi,
                                importGroupId = psdImportGroupId,
                                importGroupName = psdImportGroupName
                            ),
                            targetInitMm
                        )
                        addAssetAndRelayout(asset)
                        addedIds.add(asset.id)
                        lastAddedAsset = asset
                    } else {
                        val targetBmp = if (analysis.plan.regions.size > 1) {
                            psdDecoder.cropRegionBitmap(bmp, analysis.plan.regions[0])
                        } else {
                            psdDecoder.trimTransparentToSquare(bmp)
                        }
                        val id = "psdc_${UUID.randomUUID().toString().take(8)}"
                        val outFile = File(assetDir, "$id.png")
                        val metrics = measureSaveBitmap(targetBmp, outFile, trimTransparent = !includeBackground)
                        if (targetBmp !== bmp) targetBmp.recycle()

                        val nextIdx = _uiState.value.assets.size + 1
                        val asset = EyeMetrics.applyCalibratedVerticalDiameter(
                            EyeAsset(
                                id = id,
                                name = "${basePrefix}_${colorName.take(10)}",
                                code = "#%02d".format(nextIdx),
                                sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                                localBitmapPath = outFile.absolutePath,
                                psdSourcePath = session.localTempPsdFile.absolutePath,
                                psdLayers = layersSnapshot,
                                psdGroupId = designGroupId,
                                originalWidthPx = metrics.widthPx,
                                originalHeightPx = metrics.heightPx,
                                verticalContentRatio = metrics.verticalContentRatio,
                                sourceDpi = psdDpi,
                                importGroupId = psdImportGroupId,
                                importGroupName = psdImportGroupName
                            ),
                            targetInitMm
                        )
                        addAssetAndRelayout(asset)
                        addedIds.add(asset.id)
                        lastAddedAsset = asset
                    }
                    analysis.crops.forEach { it.recycle() }
                }

                ingestColorBitmap(firstBmp, firstVariant.name, firstAnalysis)
                firstBmp.recycle()

                for (variant in variants.drop(1)) {
                    val bmp = psdDecoder.composeColorVariant(
                        psdFile = session.localTempPsdFile,
                        doc = session.document,
                        activeVariantId = variant.layerId,
                        allVariantIds = allVariantIds,
                        includeBackground = includeBackground,
                        maxOutputDimension = 3200
                    )
                    val an = withContext(Dispatchers.IO) { psdDecoder.extractMultiEyeCrops(bmp) }
                    ingestColorBitmap(bmp, variant.name, an)
                    bmp.recycle()
                }
                null to addedIds.size
            }.onSuccess { (pendingSplit, addedCount) ->
                if (pendingSplit != null) {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            pendingMultiEyeSplit = pendingSplit,
                            statusMessage = "请在弹窗选择第 1 款颜色中要保留的对眼（将套用全部配色）"
                        )
                    }
                } else {
                    _uiState.update { state ->
                        val cfg = state.config.copy(
                            unitMode = LayoutUnitMode.PAIR,
                            fillStrategy = if (state.hasManualFillStrategyOverride) state.config.fillStrategy else FillStrategy.AUTO_FILL_SINGLE
                        )
                        val newPlan = printEngine.generatePlan(state.assets, cfg, state.selectedAssetId)
                        val recentAssets = state.assets.takeLast(addedCount.coerceAtLeast(0))
                        val quickAsset = recentAssets.lastOrNull()
                        val quickIds = recentAssets.map { it.id }
                        state.copy(
                            isBusy = false,
                            config = cfg,
                            plan = newPlan,
                            pendingQuickImportAsset = quickAsset,
                            pendingQuickImportAssetIds = quickIds,
                            layoutPulseNonce = state.layoutPulseNonce + 1,
                            statusMessage = "已自动识别并合成 ${variants.size} 款配色（分块铺满整页）"
                        )
                    }
                    flushProjectSaveNow()
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "多色拆解失败: ${err.message}") }
            }
        }
    }

    fun importPsdComposite(session: PsdImportSession, includeBackground: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, psdSession = null, statusMessage = "正在流式解码 PSD 合并图层...") }
            runCatching {
                val bmp = psdDecoder.getMergedPreviewBitmap(
                    psdFile = session.localTempPsdFile,
                    doc = session.document,
                    includeBackground = includeBackground,
                    maxOutputDimension = 3200
                ) ?: error("PSD 未包含可用合并预览图层")
                val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
                val baseName = session.sourceFileName.substringBeforeLast('.')
                val layers = session.document.layersTopToBottom.map { it.node }
                val psdDpi = session.document.header.dpi.toFloat()
                val psdGroupId = "igrp_${UUID.randomUUID().toString().take(8)}"
                val psdGroupName = baseName.take(20).ifBlank { "PSD 合并图" }

                val pendingSplit = tryPrepareMultiEyeSplit(
                    bmp = bmp,
                    assetDir = assetDir,
                    sourceFileName = session.sourceFileName,
                    baseName = baseName,
                    sourceType = EyeSourceType.PSD_COMPOSITE,
                    psdSourcePath = session.localTempPsdFile.absolutePath,
                    psdLayers = layers,
                    sourceDpi = psdDpi,
                    importGroupId = psdGroupId,
                    importGroupName = psdGroupName
                )
                if (pendingSplit != null) {
                    return@runCatching pendingSplit to null
                }

                val id = "psd_${UUID.randomUUID().toString().take(8)}"
                val outFile = File(assetDir, "$id.png")
                val metrics = measureSaveBitmap(bmp, outFile, trimTransparent = !includeBackground)
                bmp.recycle()

                val nextIdx = _uiState.value.assets.size + 1
                val asset = EyeMetrics.applyCalibratedVerticalDiameter(
                    EyeAsset(
                        id = id,
                        name = baseName,
                        code = "#%02d".format(nextIdx),
                        sourceType = EyeSourceType.PSD_COMPOSITE,
                        localBitmapPath = outFile.absolutePath,
                        psdSourcePath = session.localTempPsdFile.absolutePath,
                        psdLayers = layers,
                        originalWidthPx = metrics.widthPx,
                        originalHeightPx = metrics.heightPx,
                        verticalContentRatio = metrics.verticalContentRatio,
                        sourceDpi = psdDpi,
                        importGroupId = psdGroupId,
                        importGroupName = psdGroupName
                    ),
                    defaultImportVerticalMm()
                )
                addAssetAndRelayout(asset)
                null to asset
            }.onSuccess { (pendingSplit, asset) ->
                if (pendingSplit != null) {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            pendingMultiEyeSplit = pendingSplit,
                            statusMessage = pendingSplit.plan.summaryTitle
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            pendingQuickImportAsset = asset,
                            pendingQuickImportAssetIds = listOfNotNull(asset?.id),
                            layoutPulseNonce = it.layoutPulseNonce + 1,
                            statusMessage = "已流式导入 PSD 合并成品图"
                        )
                    }
                    flushProjectSaveNow()
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "PSD 导入异常: ${err.message}") }
            }
        }
    }

    fun importPsdCustomLayers(session: PsdImportSession, editedNodes: List<PsdLayerNode>, includeBackground: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, psdSession = null, statusMessage = "正在逐层流式合成 PSD 图层...") }
            runCatching {
                val bgIds = if (includeBackground) emptySet() else PsdLayerClassifier.findBackgroundLayerIds(session.document)
                val effectiveNodes = if (!includeBackground && bgIds.isNotEmpty()) {
                    editedNodes.map { if (it.id in bgIds) it.copy(visible = false) else it }
                } else {
                    editedNodes
                }
                val rawBmp = psdDecoder.composeLayers(
                    psdFile = session.localTempPsdFile,
                    doc = session.document,
                    layerNodes = effectiveNodes,
                    maxOutputDimension = 3200
                )
                val bmp = if (!includeBackground && bgIds.isEmpty() && session.document.layersTopToBottom.size <= 1) {
                    psdDecoder.stripBorderSolidBackground(rawBmp)
                } else {
                    rawBmp
                }
                val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
                val baseName = "${session.sourceFileName.substringBeforeLast('.')}·图层合成"
                val psdDpi = session.document.header.dpi.toFloat()
                val psdGroupId = "igrp_${UUID.randomUUID().toString().take(8)}"
                val psdGroupName = session.sourceFileName.substringBeforeLast('.').take(20).ifBlank { "PSD 图层合成" }

                val pendingSplit = tryPrepareMultiEyeSplit(
                    bmp = bmp,
                    assetDir = assetDir,
                    sourceFileName = session.sourceFileName,
                    baseName = baseName,
                    sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                    psdSourcePath = session.localTempPsdFile.absolutePath,
                    psdLayers = editedNodes,
                    sourceDpi = psdDpi,
                    importGroupId = psdGroupId,
                    importGroupName = psdGroupName
                )
                if (pendingSplit != null) {
                    return@runCatching pendingSplit to null
                }

                val id = "psdl_${UUID.randomUUID().toString().take(8)}"
                val outFile = File(assetDir, "$id.png")
                val metrics = measureSaveBitmap(bmp, outFile, trimTransparent = !includeBackground)
                bmp.recycle()

                val nextIdx = _uiState.value.assets.size + 1
                val asset = EyeMetrics.applyCalibratedVerticalDiameter(
                    EyeAsset(
                        id = id,
                        name = baseName,
                        code = "#%02d".format(nextIdx),
                        sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                        localBitmapPath = outFile.absolutePath,
                        psdSourcePath = session.localTempPsdFile.absolutePath,
                        psdLayers = editedNodes,
                        originalWidthPx = metrics.widthPx,
                        originalHeightPx = metrics.heightPx,
                        verticalContentRatio = metrics.verticalContentRatio,
                        sourceDpi = psdDpi,
                        importGroupId = psdGroupId,
                        importGroupName = psdGroupName
                    ),
                    defaultImportVerticalMm()
                )
                addAssetAndRelayout(asset)
                null to asset
            }.onSuccess { (pendingSplit, asset) ->
                if (pendingSplit != null) {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            pendingMultiEyeSplit = pendingSplit,
                            statusMessage = pendingSplit.plan.summaryTitle
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            pendingQuickImportAsset = asset,
                            pendingQuickImportAssetIds = listOfNotNull(asset?.id),
                            layoutPulseNonce = it.layoutPulseNonce + 1,
                            statusMessage = "已按选定图层流式合成并导入"
                        )
                    }
                }
            }.onFailure { err ->
                AppRuntimeDiagnostics.logError("PSD_COMPOSE", "PSD 图层合成失败", err)
                _uiState.update { it.copy(isBusy = false, statusMessage = "图层合成失败: ${err.message}") }
            }
        }
    }

    fun importPsdSplitBatch(session: PsdImportSession, selectedIds: Set<String>, includeBackground: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, psdSession = null, statusMessage = "正在流式拆解 PSD 图层组并识别成对关系...") }
            runCatching {
                val rawSplitItems = psdDecoder.splitIntoIndependentEyes(
                    psdFile = session.localTempPsdFile,
                    doc = session.document,
                    selectedGroupOrLayerIds = selectedIds.ifEmpty { null },
                    includeBackground = includeBackground,
                    maxItemDimension = 3200
                )
                if (rawSplitItems.isEmpty()) return@runCatching Triple(null, 0, null)

                // Spatially sort PSD split items into 2D reading order (rows top-to-bottom, left-to-right)
                val sortedItems = sortSplitItemsReadingOrder(rawSplitItems)
                val resolvedBitmaps = ArrayList<Triple<String, String, Bitmap>>()

                for (item in sortedItems) {
                    val innerAnalysis = withContext(Dispatchers.IO) { psdDecoder.extractMultiEyeCrops(item.bitmap) }
                    if (innerAnalysis.crops.size >= 2) {
                        innerAnalysis.crops.forEachIndexed { idx, cropBmp ->
                            resolvedBitmaps.add(Triple(item.groupId, "${item.name.take(14)}_${idx + 1}", cropBmp))
                        }
                        item.bitmap.recycle()
                    } else {
                        innerAnalysis.crops.forEach { it.recycle() }
                        resolvedBitmaps.add(Triple(item.groupId, item.name, item.bitmap))
                    }
                }

                val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
                val psdDpi = session.document.header.dpi.toFloat()
                val splitImportGroupId = "igrp_${UUID.randomUUID().toString().take(8)}"
                val splitImportGroupName = session.sourceFileName.substringBeforeLast('.').take(20).ifBlank { "PSD 拆分" }
                if (resolvedBitmaps.size >= 2) {
                    val splitPlan = psdDecoder.analyzePreSegmentedBitmaps(resolvedBitmaps.map { it.third })
                    val recSet = splitPlan.recommendedIndices.toSet()
                    val pairSet = splitPlan.pairRepresentativeIndices.toSet()
                    val candidates = withContext(Dispatchers.IO) {
                        resolvedBitmaps.mapIndexed { idx, (_, _, bmp) ->
                            val cropFile = File(assetDir, "split_${UUID.randomUUID().toString().take(8)}_$idx.png")
                            trimAndSaveCandidate(
                                cropBmp = bmp,
                                cropFile = cropFile,
                                index = idx,
                                trimTransparent = !includeBackground,
                                isRecommended = idx in recSet,
                                isPairRepresentative = idx in pairSet
                            )
                        }
                    }
                    val pending = PendingMultiEyeSplit(
                        sourceFileName = session.sourceFileName,
                        sourceType = EyeSourceType.PSD_EXTRACTED_ITEM,
                        unsplitFullFile = null,
                        unsplitWidthPx = 0,
                        unsplitHeightPx = 0,
                        psdSourcePath = session.localTempPsdFile.absolutePath,
                        psdLayers = session.document.layersTopToBottom.map { it.node },
                        sourceDpi = psdDpi,
                        importGroupId = splitImportGroupId,
                        importGroupName = splitImportGroupName,
                        plan = splitPlan,
                        candidates = candidates
                    )
                    Triple(pending, candidates.size, null)
                } else {
                    val (gid, name, bmp) = resolvedBitmaps.single()
                    val id = "psds_${UUID.randomUUID().toString().take(8)}"
                    val outFile = File(assetDir, "$id.png")
                    val metrics = measureSaveBitmap(bmp, outFile, trimTransparent = !includeBackground)
                    bmp.recycle()
                    val nextIdx = _uiState.value.assets.size + 1
                    val asset = EyeMetrics.applyCalibratedVerticalDiameter(
                        EyeAsset(
                            id = id,
                            name = name.take(20),
                            code = "#%02d".format(nextIdx),
                            sourceType = EyeSourceType.PSD_EXTRACTED_ITEM,
                            localBitmapPath = outFile.absolutePath,
                            psdSourcePath = session.localTempPsdFile.absolutePath,
                            psdGroupId = gid,
                            originalWidthPx = metrics.widthPx,
                            originalHeightPx = metrics.heightPx,
                            verticalContentRatio = metrics.verticalContentRatio,
                            sourceDpi = psdDpi,
                            importGroupId = splitImportGroupId,
                            importGroupName = splitImportGroupName
                        ),
                        defaultImportVerticalMm()
                    )
                    addAssetAndRelayout(asset)
                    Triple(null, 1, asset)
                }
            }.onSuccess { (pendingSplit, count, singleAsset) ->
                if (pendingSplit != null) {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            pendingMultiEyeSplit = pendingSplit,
                            statusMessage = pendingSplit.plan.summaryTitle
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            pendingQuickImportAsset = singleAsset,
                            pendingQuickImportAssetIds = listOfNotNull(singleAsset?.id),
                            layoutPulseNonce = it.layoutPulseNonce + 1,
                            statusMessage = if (count > 0) "已从 PSD 流式拆出眼珠并铺满整页" else "未检测到可拆分的独立可见图层"
                        )
                    }
                    flushProjectSaveNow()
                }
            }.onFailure { err ->
                AppRuntimeDiagnostics.logError("PSD_SPLIT", "PSD 拆分失败", err)
                _uiState.update { it.copy(isBusy = false, statusMessage = "PSD 拆分失败: ${err.message}") }
            }
        }
    }

    private fun sortSplitItemsReadingOrder(
        items: List<com.bjd.iriscraft.core.psd.SplitEyeGroupResult>
    ): List<com.bjd.iriscraft.core.psd.SplitEyeGroupResult> {
        if (items.size <= 1) return items
        val hasValidBounds = items.all { it.boundsHeight > 0f }
        if (!hasValidBounds) return items
        val avgH = items.map { it.boundsHeight }.average().toFloat().coerceAtLeast(1f)
        val rowTol = avgH * 0.55f
        val byY = items.sortedBy { it.boundsCenterY }
        val rows = ArrayList<MutableList<com.bjd.iriscraft.core.psd.SplitEyeGroupResult>>()
        for (item in byY) {
            val row = rows.lastOrNull()
            if (row == null) {
                rows.add(mutableListOf(item))
            } else {
                val meanY = row.map { it.boundsCenterY }.average().toFloat()
                if (kotlin.math.abs(item.boundsCenterY - meanY) <= rowTol) {
                    row.add(item)
                } else {
                    rows.add(mutableListOf(item))
                }
            }
        }
        val ordered = ArrayList<com.bjd.iriscraft.core.psd.SplitEyeGroupResult>(items.size)
        rows.forEach { r ->
            r.sortBy { it.boundsCenterX }
            ordered.addAll(r)
        }
        return ordered
    }

    fun dismissMultiEyeSplitKeepUnsplit() {
        val pending = _uiState.value.pendingMultiEyeSplit ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                pending.candidates.forEach { it.cropFile.delete() }
                pending.colorVariantBatch?.firstColorBitmapFile?.delete()
            }
            val fullFile = pending.unsplitFullFile
            if (fullFile == null) {
                _uiState.update { state ->
                    advanceSplitQueueOrShowSizePicker(
                        state = state,
                        newPlan = state.plan,
                        newCfg = state.config,
                        newlyAddedAssets = emptyList(),
                        statusMsg = "已跳过拆分导入"
                    )
                }
                return@launch
            }
            val measured = withContext(Dispatchers.IO) { ImageImportHelper.measureExistingFile(fullFile.absolutePath) }
            val nextIdx = _uiState.value.assets.size + 1
            val asset = WorkspaceAssetFactory.createSingleSplitAsset(
                idPrefix = "raw",
                name = pending.sourceFileName.substringBeforeLast('.').take(18),
                code = "#%02d".format(nextIdx),
                sourceType = pending.sourceType,
                bitmapPath = fullFile.absolutePath,
                psdSourcePath = pending.psdSourcePath,
                psdLayers = pending.psdLayers,
                psdGroupId = pending.psdGroupId,
                widthPx = measured?.widthPx ?: pending.unsplitWidthPx,
                heightPx = measured?.heightPx ?: pending.unsplitHeightPx,
                verticalContentRatio = measured?.verticalContentRatio ?: 1.0f,
                targetVerticalMm = defaultImportVerticalMm(),
                sourceDpi = pending.sourceDpi,
                importGroupId = pending.importGroupId ?: "igrp_${UUID.randomUUID().toString().take(8)}",
                importGroupName = pending.importGroupName ?: pending.sourceFileName.substringBeforeLast('.').take(18)
            )
            addAssetAndRelayout(asset)
            _uiState.update { state ->
                val newPlan = printEngine.generatePlan(state.assets, state.config, asset.id)
                advanceSplitQueueOrShowSizePicker(
                    state = state,
                    newPlan = newPlan,
                    newCfg = state.config,
                    newlyAddedAssets = listOf(asset),
                    statusMsg = "已保留完整原图并铺满整页"
                )
            }
            flushProjectSaveNow()
        }
    }

    fun applyMultiEyePairGroups(pairs: List<Pair<Int, Int>>) {
        val pending = _uiState.value.pendingMultiEyeSplit ?: return
        val validPairs = pairs.filter { (l, r) ->
            pending.candidates.any { it.index == l } && pending.candidates.any { it.index == r }
        }
        if (validPairs.isEmpty()) {
            dismissMultiEyeSplitKeepUnsplit()
            return
        }

        viewModelScope.launch {
            val batch = pending.colorVariantBatch
            if (batch != null) {
                _uiState.update { it.copy(isBusy = true, pendingMultiEyeSplit = null, statusMessage = "正在批量按所选对数合成全部 ${batch.variants.size} 款颜色...") }
                val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
                val allVariantIds = batch.session.colorVariants.variants.map { it.layerId }.toSet()
                val usedIndices = validPairs.flatMap { listOf(it.first, it.second) }.toSet()
                withContext(Dispatchers.IO) {
                    pending.candidates.filter { it.index !in usedIndices }.forEach { it.cropFile.delete() }
                    batch.firstColorBitmapFile.delete()
                }

                val candByIdx = pending.candidates.associateBy { it.index }
                val firstVariant = batch.variants.first()
                val batchDesignPrefix = "psdc_${UUID.randomUUID().toString().take(8)}"
                val bucketsBySeq = Array(validPairs.size) { mutableListOf<EyeAsset>() }
                val targetInitMm = defaultImportVerticalMm()

                // Colorway 1 uses its already cropped PNGs directly; subsequent colorways reuse normalized coordinates.
                // Group buckets by pair design sequence so Design #1 and Design #2 never mix in layout!
                validPairs.forEachIndexed { seq, (lIdx, rIdx) ->
                    val lc = candByIdx[lIdx] ?: return@forEachIndexed
                    val rc = candByIdx[rIdx] ?: return@forEachIndexed
                    val pairMetrics = ImageImportHelper.harmonizePairedBitmapsInPlace(
                        leftFile = lc.cropFile,
                        rightFile = rc.cropFile,
                        leftVerticalRatio = lc.verticalContentRatio,
                        rightVerticalRatio = rc.verticalContentRatio
                    )
                    val suffix = if (validPairs.size > 1) "_第${seq + 1}对" else ""
                    bucketsBySeq[seq].add(
                        EyeMetrics.applyCalibratedVerticalDiameter(
                            EyeAsset(
                                id = "psdc_${UUID.randomUUID().toString().take(8)}",
                                name = "${firstVariant.name.take(12)}$suffix",
                                code = "#01",
                                sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                                localBitmapPath = lc.cropFile.absolutePath,
                                pairedRightBitmapPath = rc.cropFile.absolutePath,
                                psdSourcePath = pending.psdSourcePath,
                                psdLayers = pending.psdLayers,
                                psdGroupId = "${batchDesignPrefix}_pair_$seq",
                                originalWidthPx = pairMetrics?.widthPx ?: lc.widthPx,
                                originalHeightPx = pairMetrics?.heightPx ?: lc.heightPx,
                                verticalContentRatio = pairMetrics?.verticalContentRatio ?: lc.verticalContentRatio,
                                sourceDpi = pending.sourceDpi,
                                importGroupId = pending.importGroupId ?: "igrp_$batchDesignPrefix",
                                importGroupName = pending.importGroupName ?: pending.sourceFileName.substringBeforeLast('.').take(18)
                            ),
                            targetInitMm
                        )
                    )
                }

                val refW = pending.plan.sourceWidth.coerceAtLeast(1).toFloat()
                val refH = pending.plan.sourceHeight.coerceAtLeast(1).toFloat()

                for (variant in batch.variants.drop(1)) {
                    val bmp = psdDecoder.composeColorVariant(
                        psdFile = batch.session.localTempPsdFile,
                        doc = batch.session.document,
                        activeVariantId = variant.layerId,
                        allVariantIds = allVariantIds,
                        includeBackground = batch.includeBackground,
                        maxOutputDimension = 3200
                    )
                    val bw = bmp.width.coerceAtLeast(1)
                    val bh = bmp.height.coerceAtLeast(1)
                    validPairs.forEachIndexed { seq, (lIdx, rIdx) ->
                        val regL = pending.plan.regions.getOrNull(lIdx)
                        val regR = pending.plan.regions.getOrNull(rIdx)
                        if (regL != null && regR != null) {
                            fun cropMapped(r: com.bjd.iriscraft.core.psd.DetectedEyeRegion): Bitmap {
                                val cl = ((r.cropLeft / refW) * bw).toInt().coerceIn(0, bw - 1)
                                val ct = ((r.cropTop / refH) * bh).toInt().coerceIn(0, bh - 1)
                                val cw = ((r.cropWidth / refW) * bw).toInt().coerceIn(1, bw - cl)
                                val ch = ((r.cropHeight / refH) * bh).toInt().coerceIn(1, bh - ct)
                                val mapped = r.copy(
                                    cropLeft = cl,
                                    cropTop = ct,
                                    cropSize = maxOf(cw, ch),
                                    cropWidth = cw,
                                    cropHeight = ch
                                )
                                return psdDecoder.cropRegionBitmap(bmp, mapped)
                            }
                            val cropL = cropMapped(regL)
                            val cropR = cropMapped(regR)
                            val id = "psdc_${UUID.randomUUID().toString().take(8)}"
                            val fileL = File(assetDir, "${id}_l.png")
                            val fileR = File(assetDir, "${id}_r.png")
                            val metricsL = measureSaveBitmap(cropL, fileL, trimTransparent = !batch.includeBackground)
                            val metricsR = measureSaveBitmap(cropR, fileR, trimTransparent = !batch.includeBackground)
                            val pairMetrics = ImageImportHelper.harmonizePairedBitmapsInPlace(
                                leftFile = fileL,
                                rightFile = fileR,
                                leftVerticalRatio = metricsL.verticalContentRatio,
                                rightVerticalRatio = metricsR.verticalContentRatio
                            ) ?: metricsL
                            cropL.recycle(); cropR.recycle()
                            val suffix = if (validPairs.size > 1) "_第${seq + 1}对" else ""
                            bucketsBySeq[seq].add(
                                WorkspaceAssetFactory.createPairedSplitAsset(
                                    id = id,
                                    name = "${variant.name.take(12)}$suffix",
                                    code = "#01",
                                    sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                                    leftBitmapPath = fileL.absolutePath,
                                    rightBitmapPath = fileR.absolutePath,
                                    psdSourcePath = pending.psdSourcePath,
                                    psdLayers = pending.psdLayers,
                                    psdGroupId = "${batchDesignPrefix}_pair_$seq",
                                    widthPx = pairMetrics.widthPx,
                                    heightPx = pairMetrics.heightPx,
                                    verticalContentRatio = pairMetrics.verticalContentRatio,
                                    targetVerticalMm = targetInitMm,
                                    sourceDpi = pending.sourceDpi,
                                    importGroupId = pending.importGroupId ?: "igrp_$batchDesignPrefix",
                                    importGroupName = pending.importGroupName ?: pending.sourceFileName.substringBeforeLast('.').take(18)
                                )
                            )
                        }
                    }
                    bmp.recycle()
                }

                val addedAssets = mutableListOf<EyeAsset>()
                var idxOffset = 0
                val baseSize = _uiState.value.assets.size
                for (bucket in bucketsBySeq) {
                    for (rawAsset in bucket) {
                        val coded = rawAsset.copy(code = "#%02d".format(baseSize + (++idxOffset)))
                        addedAssets.add(coded)
                    }
                }
                val addedIds = addedAssets.map { it.id }
                val lastAddedBatch = addedAssets.lastOrNull()

                _uiState.update { state ->
                    pushUndoSnapshot(state)
                    val newAssets = state.assets + addedAssets
                    val newCfg = state.config.copy(
                        unitMode = LayoutUnitMode.PAIR,
                        fillStrategy = if (state.hasManualFillStrategyOverride) state.config.fillStrategy else FillStrategy.AUTO_FILL_SINGLE
                    )
                    val newPlan = printEngine.generatePlan(newAssets, newCfg, lastAddedBatch?.id ?: state.selectedAssetId)
                    val newShowcase = showcaseEngine.generateShowcase(newAssets, newCfg)
                    state.copy(
                        isBusy = false,
                        assets = newAssets,
                        selectedAssetId = lastAddedBatch?.id ?: state.selectedAssetId,
                        config = newCfg,
                        plan = newPlan,
                        showcasePlan = newShowcase,
                        pendingQuickImportAsset = lastAddedBatch,
                        pendingQuickImportAssetIds = addedIds,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                        layoutPulseNonce = state.layoutPulseNonce + 1,
                        statusMessage = "已从 ${batch.variants.size} 款颜色按所选 ${validPairs.size} 对批量提取并分块铺满"
                    )
                }
                flushProjectSaveNow()
                return@launch
            }

            val usedIndices = validPairs.flatMap { listOf(it.first, it.second) }.toSet()
            withContext(Dispatchers.IO) {
                pending.unsplitFullFile?.delete()
                pending.candidates.filter { it.index !in usedIndices }.forEach { it.cropFile.delete() }
            }

            val baseName = pending.sourceFileName.substringBeforeLast('.').take(12)
            val splitDesignPrefix = "split_${UUID.randomUUID().toString().take(8)}"
            val sharedGroupId = pending.psdGroupId ?: splitDesignPrefix
            val sharedImportGroupId = pending.importGroupId ?: "igrp_$splitDesignPrefix"
            val sharedImportGroupName = pending.importGroupName ?: baseName
            val addedAssets = ArrayList<EyeAsset>(validPairs.size)
            val candByIdx = pending.candidates.associateBy { it.index }
            val targetInitMm = defaultImportVerticalMm()
            val baseSize = _uiState.value.assets.size

            // 1:1 PC EXE parity: map detected same-color variant families (e.g. plain + heart) onto selected pairs
            val pairMetaLookup = HashMap<Pair<Int, Int>, Pair<Int, String?>>()
            val planFamIndices = pending.plan.pairColorFamilyIndices
            val planSwatches = pending.plan.pairSwatchArgbs
            pending.plan.pairGroups.forEachIndexed { pi, p ->
                val fi = if (planFamIndices != null && pi < planFamIndices.size) planFamIndices[pi] else 0
                val hex = if (planSwatches != null && pi < planSwatches.size) {
                    val argb = planSwatches[pi]
                    "#%02X%02X%02X".format(
                        java.util.Locale.US,
                        (argb ushr 16) and 0xFF,
                        (argb ushr 8) and 0xFF,
                        argb and 0xFF
                    )
                } else null
                pairMetaLookup.putIfAbsent(p, fi to hex)
            }
            val selectedFamCounts = HashMap<Int, Int>()
            for (p in validPairs) {
                val fi = pairMetaLookup[p]?.first ?: 0
                if (fi > 0) selectedFamCounts[fi] = (selectedFamCounts[fi] ?: 0) + 1
            }
            val activeFamOrder = LinkedHashMap<Int, Triple<String, String, String>>()
            var nextFamNum = nextAvailableColorFamilyNumber(_uiState.value.assets)
            for (p in validPairs) {
                val meta = pairMetaLookup[p] ?: continue
                if (meta.first > 0 && (selectedFamCounts[meta.first] ?: 0) >= 2 && meta.first !in activeFamOrder) {
                    activeFamOrder[meta.first] = Triple(
                        "cf_${splitDesignPrefix}_${meta.first}",
                        "色组 ${nextFamNum++}",
                        meta.second ?: "#2563EB"
                    )
                }
            }

            validPairs.forEachIndexed { seq, (lIdx, rIdx) ->
                val leftCand = candByIdx[lIdx] ?: return@forEachIndexed
                val rightCand = candByIdx[rIdx] ?: return@forEachIndexed
                val pairMetrics = ImageImportHelper.harmonizePairedBitmapsInPlace(
                    leftFile = leftCand.cropFile,
                    rightFile = rightCand.cropFile,
                    leftVerticalRatio = leftCand.verticalContentRatio,
                    rightVerticalRatio = rightCand.verticalContentRatio
                )
                val nextIdx = baseSize + addedAssets.size + 1
                val pairLabel = if (validPairs.size > 1) "${baseName}·第${seq + 1}对" else "${baseName}·对眼"
                val famTriple = pairMetaLookup[lIdx to rIdx]?.first?.let { activeFamOrder[it] }
                val rawPairAsset = WorkspaceAssetFactory.createPairedSplitAsset(
                    name = pairLabel,
                    code = "#%02d".format(nextIdx),
                    sourceType = pending.sourceType,
                    leftBitmapPath = leftCand.cropFile.absolutePath,
                    rightBitmapPath = rightCand.cropFile.absolutePath,
                    psdSourcePath = pending.psdSourcePath,
                    psdLayers = pending.psdLayers,
                    psdGroupId = sharedGroupId,
                    widthPx = pairMetrics?.widthPx ?: leftCand.widthPx,
                    heightPx = pairMetrics?.heightPx ?: leftCand.heightPx,
                    verticalContentRatio = pairMetrics?.verticalContentRatio ?: leftCand.verticalContentRatio,
                    targetVerticalMm = targetInitMm,
                    sourceDpi = pending.sourceDpi,
                    importGroupId = sharedImportGroupId,
                    importGroupName = sharedImportGroupName
                )
                val asset = if (famTriple != null) {
                    rawPairAsset.copy(
                        colorFamilyId = famTriple.first,
                        colorFamilyName = famTriple.second,
                        colorFamilyHex = famTriple.third
                    )
                } else rawPairAsset
                addedAssets.add(asset)
            }

            val famSummary = if (activeFamOrder.isNotEmpty()) "（已自动绑定 ${activeFamOrder.size} 组同色小组）" else ""
            _uiState.update { state ->
                pushUndoSnapshot(state)
                val newAssets = state.assets + addedAssets
                val fillStrat = if (state.hasManualFillStrategyOverride) {
                    state.config.fillStrategy
                } else {
                    FillStrategy.AUTO_FILL_SINGLE
                }
                val newCfg = state.config.copy(
                    unitMode = LayoutUnitMode.PAIR,
                    fillStrategy = fillStrat
                )
                val newAnchorId = addedAssets.lastOrNull()?.id ?: state.selectedAssetId
                val newPlan = printEngine.generatePlan(newAssets, newCfg, newAnchorId)
                val newShowcase = showcaseEngine.generateShowcase(newAssets, newCfg)
                advanceSplitQueueOrShowSizePicker(
                    state = state.copy(assets = newAssets, selectedAssetId = newAnchorId, showcasePlan = newShowcase),
                    newPlan = newPlan,
                    newCfg = newCfg,
                    newlyAddedAssets = addedAssets,
                    statusMsg = "已按两两成对提取 ${validPairs.size} 对眼珠并铺满整页（共 ${newPlan.statistics.totalActiveItems} 颗）$famSummary"
                )
            }
            flushProjectSaveNow()
        }
    }

    fun applyMultiEyeSplitSelection(selectedIndices: List<Int>, forcePairModeIfSingle: Boolean) {
        val pending = _uiState.value.pendingMultiEyeSplit ?: return
        val chosen = selectedIndices.distinct().filter { idx -> pending.candidates.any { it.index == idx } }
        if (chosen.isEmpty()) {
            dismissMultiEyeSplitKeepUnsplit()
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                pending.unsplitFullFile?.delete()
                pending.candidates.filter { it.index !in chosen }.forEach { it.cropFile.delete() }
            }

            val baseName = pending.sourceFileName.substringBeforeLast('.').take(14)
            val chosenSet = chosen.toSet()
            val chosenCandidates = pending.candidates.filter { it.index in chosenSet }
            val addedAssets = ArrayList<EyeAsset>(chosenCandidates.size)
            val targetInitMm = defaultImportVerticalMm()
            val baseSize = _uiState.value.assets.size

            chosenCandidates.forEachIndexed { _, cand ->
                val nextIdx = baseSize + addedAssets.size + 1
                val suffix = if (chosenCandidates.size > 1) "_#${cand.index + 1}" else ""
                val asset = WorkspaceAssetFactory.createSingleSplitAsset(
                    idPrefix = "split",
                    name = "$baseName$suffix",
                    code = "#%02d".format(nextIdx),
                    sourceType = pending.sourceType,
                    bitmapPath = cand.cropFile.absolutePath,
                    psdSourcePath = pending.psdSourcePath,
                    psdLayers = pending.psdLayers,
                    psdGroupId = pending.psdGroupId,
                    widthPx = cand.widthPx,
                    heightPx = cand.heightPx,
                    verticalContentRatio = cand.verticalContentRatio,
                    targetVerticalMm = targetInitMm,
                    sourceDpi = pending.sourceDpi,
                    importGroupId = pending.importGroupId ?: "igrp_${UUID.randomUUID().toString().take(8)}",
                    importGroupName = pending.importGroupName ?: baseName
                )
                addedAssets.add(asset)
            }

            // If user extracted 1 pair [L, R] intentionally as 2 items (e.g. asymmetric heterochromia), set SINGLE unit mode so L+R isn't doubled into 4;
            // if user collapsed to 1 clean rep or 2 distinct pair reps, prefer PAIR unit mode.
            _uiState.update { state ->
                pushUndoSnapshot(state)
                val newAssets = state.assets + addedAssets
                val desiredUnitMode = when {
                    chosenCandidates.size == 1 && forcePairModeIfSingle -> LayoutUnitMode.PAIR
                    !forcePairModeIfSingle -> LayoutUnitMode.SINGLE
                    else -> state.config.unitMode
                }
                val newCfg = state.config.copy(unitMode = desiredUnitMode)
                val newAnchorId = addedAssets.lastOrNull()?.id ?: state.selectedAssetId
                val newPlan = printEngine.generatePlan(newAssets, newCfg, newAnchorId)
                val newShowcase = showcaseEngine.generateShowcase(newAssets, newCfg)
                advanceSplitQueueOrShowSizePicker(
                    state = state.copy(assets = newAssets, selectedAssetId = newAnchorId, showcasePlan = newShowcase),
                    newPlan = newPlan,
                    newCfg = newCfg,
                    newlyAddedAssets = addedAssets,
                    statusMsg = "已智能切分并提取 ${chosenCandidates.size} 颗纯净眼珠（${desiredUnitMode.displayName}）"
                )
            }
            flushProjectSaveNow()
        }
    }

    private fun advanceSplitQueueOrShowSizePicker(
        state: WorkspaceUiState,
        newPlan: com.bjd.iriscraft.core.model.LayoutPlan,
        newCfg: LayoutConfig,
        newlyAddedAssets: List<EyeAsset>,
        statusMsg: String
    ): WorkspaceUiState {
        val combinedIds = (state.pendingSplitAccumulatedAssetIds + newlyAddedAssets.map { it.id }).distinct()
        val remainingSplits = state.pendingMultiEyeSplitQueue
        return if (remainingSplits.isNotEmpty()) {
            state.copy(
                config = newCfg,
                plan = newPlan,
                pendingMultiEyeSplit = remainingSplits.first(),
                pendingMultiEyeSplitQueue = remainingSplits.drop(1),
                pendingSplitAccumulatedAssetIds = combinedIds,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "$statusMsg（还有 ${remainingSplits.size} 张多图待确认）"
            )
        } else {
            val anchor = newlyAddedAssets.lastOrNull()
                ?: state.assets.lastOrNull { it.id in combinedIds }
            val showQuick = combinedIds.isNotEmpty() && anchor != null
            state.copy(
                config = newCfg,
                plan = newPlan,
                pendingMultiEyeSplit = null,
                pendingMultiEyeSplitQueue = emptyList(),
                pendingSplitAccumulatedAssetIds = emptyList(),
                pendingQuickImportAsset = if (showQuick) anchor else null,
                pendingQuickImportAssetIds = if (showQuick) combinedIds else emptyList(),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = statusMsg
            )
        }
    }

    private suspend fun tryPrepareMultiEyeSplit(
        bmp: Bitmap,
        assetDir: File,
        sourceFileName: String,
        baseName: String,
        sourceType: EyeSourceType,
        psdSourcePath: String?,
        psdLayers: List<PsdLayerNode>,
        psdGroupId: String? = null,
        sourceDpi: Float = 0f,
        importGroupId: String? = null,
        importGroupName: String? = null
    ): PendingMultiEyeSplit? = withContext(Dispatchers.IO) {
        val plan = psdDecoder.analyzeMultiEyeBitmap(bmp)
        if (plan.regions.size < 2) {
            return@withContext null
        }

        val unsplitId = "unsplit_${UUID.randomUUID().toString().take(8)}"
        val unsplitFile = File(assetDir, "$unsplitId.png")
        ImageImportHelper.saveBitmapAsPng(bmp, unsplitFile)
        val rawW = bmp.width
        val rawH = bmp.height

        val recSet = plan.recommendedIndices.toSet()
        val pairSet = plan.pairRepresentativeIndices.toSet()
        val cropMutex = Any()
        val ioLimiter = Semaphore(4)
        val candidates = coroutineScope {
            plan.regions.mapIndexed { idx, reg ->
                async(Dispatchers.IO) {
                    ioLimiter.withPermit {
                        val cropBmp = synchronized(cropMutex) {
                            psdDecoder.cropRegionBitmap(bmp, reg)
                        }
                        val cropFile = File(assetDir, "split_${UUID.randomUUID().toString().take(8)}_$idx.png")
                        trimAndSaveCandidate(
                            cropBmp = cropBmp,
                            cropFile = cropFile,
                            index = idx,
                            trimTransparent = true,
                            isRecommended = idx in recSet,
                            isPairRepresentative = idx in pairSet
                        )
                    }
                }
            }.awaitAll()
        }
        bmp.recycle()

        PendingMultiEyeSplit(
            sourceFileName = sourceFileName,
            sourceType = sourceType,
            unsplitFullFile = unsplitFile,
            unsplitWidthPx = rawW,
            unsplitHeightPx = rawH,
            psdSourcePath = psdSourcePath,
            psdLayers = psdLayers,
            psdGroupId = psdGroupId,
            sourceDpi = sourceDpi,
            importGroupId = importGroupId,
            importGroupName = importGroupName ?: baseName,
            plan = plan,
            candidates = candidates
        )
    }

    fun openFissionEditor(asset: EyeAsset?) {
        _uiState.update { it.copy(editingAssetForFission = asset) }
    }

    fun generateColorVariants(baseAsset: EyeAsset, useCurated: Boolean, count: Int) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, editingAssetForFission = null, statusMessage = "正在生成多色号裂变...") }
            runCatching {
                val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
                EyeBitmapProcessor.generateColorVariants(baseAsset, assetDir, useCurated, count).map { variant ->
                    variant.copy(
                        sourceDpi = baseAsset.sourceDpi,
                        importGroupId = baseAsset.effectiveImportGroupId,
                        importGroupName = baseAsset.effectiveImportGroupName
                    )
                }
            }.onSuccess { variants ->
                _uiState.update { state ->
                    pushUndoSnapshot(state)
                    val newAssets = state.assets + variants
                    val newCfg = if (!state.hasManualFillStrategyOverride) {
                        state.config.copy(fillStrategy = FillStrategy.AUTO_FILL_SINGLE)
                    } else state.config
                    val newPlan = printEngine.generatePlan(newAssets, newCfg, state.selectedAssetId)
                    val newShowcase = showcaseEngine.generateShowcase(newAssets, newCfg)
                    state.copy(
                        isBusy = false,
                        assets = newAssets,
                        config = newCfg,
                        plan = newPlan,
                        showcasePlan = newShowcase,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                        layoutPulseNonce = state.layoutPulseNonce + 1,
                        statusMessage = "已衍生 ${variants.size} 个色号并自动加入排版"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "多色衍生失败: ${err.message}") }
            }
        }
    }

    fun generateMultiSizeAssets(baseAsset: EyeAsset, sizesMm: List<Float>, countPerSize: Int) {
        if (sizesMm.isEmpty()) return
        _uiState.update { state ->
            pushUndoSnapshot(state)
            val created = WorkspaceAssetFactory.createMultiSizeAssets(
                baseAsset = baseAsset,
                existingCount = state.assets.size,
                sizesMm = sizesMm,
                countPerSize = countPerSize
            )
            if (created.isEmpty()) return@update state
            val newAssets = state.assets + created
            val newCfg = state.config.copy(fillStrategy = FillStrategy.MIXED_BATCH)
            val newAnchorId = created.lastOrNull()?.id ?: state.selectedAssetId
            val newPlan = printEngine.generatePlan(newAssets, newCfg, newAnchorId)
            val newShowcase = showcaseEngine.generateShowcase(newAssets, newCfg)
            state.copy(
                editingAssetForFission = null,
                assets = newAssets,
                selectedAssetId = newAnchorId,
                config = newCfg,
                hasManualFillStrategyOverride = true,
                plan = newPlan,
                showcasePlan = newShowcase,
                currentPageIndex = 0,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已生成 ${created.size} 种尺寸共 ${newPlan.statistics.totalActiveItems} 颗混排"
            )
        }
        flushProjectSaveNow()
    }

    fun exportAllPagesPngToGallery() {
        val state = _uiState.value
        val pages = state.plan.pages
        if (pages.isEmpty()) {
            val msg = "当前没有可导出的排版页，请先导入眼珠并排布"
            _uiState.update { it.copy(exportErrorMessage = msg, statusMessage = msg) }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    exportErrorMessage = null,
                    statusMessage = "正在批量导出全部 ${pages.size} 页高清 PNG 到系统相册..."
                )
            }
            AppRuntimeDiagnostics.beginOperation(
                "EXPORT_BATCH_PNG",
                "pages=${pages.size}, dpi=${state.config.dpi}, color=${state.config.colorMode.name}"
            )
            runCatching {
                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val assetsById = state.assets.associateBy { it.id }
                val ts = System.currentTimeMillis()
                var savedCount = 0
                var minActualDpi = state.config.dpi
                var anyDowngraded = false
                for (page in pages) {
                    val tempFile = File(outDir, "LumiIris_Batch_P${page.pageIndex + 1}_$ts.png")
                    try {
                        val res = SheetExporter.exportPrintPng(
                            context = appContext,
                            page = page,
                            assetsById = assetsById,
                            config = state.config,
                            outputFile = tempFile
                        )
                        if (res.wasDowngraded) anyDowngraded = true
                        minActualDpi = minOf(minActualDpi, res.actualDpi)
                        ExportSaveHelper.saveToSystemLibrary(
                            context = appContext,
                            sourceFile = res.file,
                            mimeType = "image/png",
                            displayName = "LumiIris_Sheet_P${page.pageIndex + 1}_$ts.png"
                        ).getOrThrow()
                        savedCount++
                    } finally {
                        if (tempFile.exists()) tempFile.delete()
                    }
                }
                Triple(savedCount, anyDowngraded, minActualDpi)
            }.onSuccess { (savedCount, anyDowngraded, minDpi) ->
                AppRuntimeDiagnostics.endOperationSuccess("EXPORT_BATCH_PNG", "saved=$savedCount, minDpi=$minDpi")
                val note = if (anyDowngraded) "（部分页面因内存限制自动降档至 $minDpi DPI）" else ""
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = null,
                        statusMessage = "已批量保存全部 $savedCount 页高清 PNG 到系统相册 (Pictures/LumiIris)$note"
                    )
                }
            }.onFailure { err ->
                val diag = AppRuntimeDiagnostics.recordExportFailure(
                    stage = "批量导出全部页 PNG",
                    detail = "pages=${pages.size}, dpi=${state.config.dpi}",
                    throwable = err
                )
                val reason = formatExportFailureReason(err).ifBlank { diag.plainReason }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = "批量导出 PNG 失败：$reason\n\n排查建议：${diag.suggestion}",
                        statusMessage = "批量导出 PNG 失败：$reason"
                    )
                }
            }
        }
    }

    fun exportCurrentPrintPng() {
        val state = _uiState.value
        val page = state.plan.pages.getOrNull(state.currentPageIndex)
        if (page == null) {
            val msg = "当前没有可导出的排版页，请先导入眼珠并排布"
            AppRuntimeDiagnostics.logWarning("EXPORT_PNG", msg)
            _uiState.update { it.copy(exportErrorMessage = msg, statusMessage = msg) }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    exportErrorMessage = null,
                    statusMessage = "正在渲染高分辨率 PNG（${state.config.dpi} DPI · ${state.config.colorMode.displayName}）..."
                )
            }
            AppRuntimeDiagnostics.beginOperation(
                "EXPORT_PRINT_PNG",
                "page=${page.pageIndex + 1}/${state.plan.pages.size}, size=${page.widthMm}x${page.heightMm}mm, dpi=${state.config.dpi}, color=${state.config.colorMode.name}, activeItems=${page.items.count { !it.deleted }}, assets=${state.assets.size}"
            )
            runCatching {
                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val baseName = ExportFileNameBuilder.buildBaseName(
                    naming = state.exportNaming,
                    assets = state.assets,
                    config = state.config,
                    projectName = state.projectName,
                    pageIndexZeroBased = page.pageIndex,
                    totalPages = state.plan.pages.size
                )
                val file = File(outDir, "$baseName.png")
                SheetExporter.exportPrintPng(
                    context = appContext,
                    page = page,
                    assetsById = state.assets.associateBy { it.id },
                    config = state.config,
                    outputFile = file
                )
            }.onSuccess { res ->
                AppRuntimeDiagnostics.endOperationSuccess(
                    "EXPORT_PRINT_PNG",
                    "dpi=${res.requestedDpi}->${res.actualDpi}, px=${res.widthPx}x${res.heightPx}, bytes=${res.file.length()}, downgraded=${res.wasDowngraded}"
                )
                val title = if (res.wasDowngraded) {
                    "高清打印 PNG 已就绪（已降至 ${res.actualDpi} DPI）"
                } else {
                    "高清打印 PNG 已就绪 (${res.actualDpi} DPI)"
                }
                val downgradeNote = if (res.wasDowngraded) {
                    "原设定 ${res.requestedDpi} DPI 因${res.downgradeReason ?: "设备可用内存限制"}，已自动降档至 ${res.actualDpi} DPI 导出（${res.widthPx}×${res.heightPx}px）。如需更极限分辨率可清理后台后重试或改用「导出 PDF」。"
                } else {
                    null
                }
                val bannerMsg = if (res.wasDowngraded) {
                    "已自动降档至 ${res.actualDpi} DPI 完成 PNG 导出（原设定 ${res.requestedDpi} DPI · ${res.widthPx}×${res.heightPx}px）"
                } else {
                    "已生成超清 PNG（${res.actualDpi} DPI · ${res.widthPx}×${res.heightPx}px，点击弹窗选择保存位置或存入相册）"
                }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = null,
                        lastExport = ExportResultFeedback(title, res.file, "image/png", note = downgradeNote),
                        statusMessage = bannerMsg
                    )
                }
            }.onFailure { err ->
                val diag = AppRuntimeDiagnostics.recordExportFailure(
                    stage = "导出打印 PNG",
                    detail = "dpi=${state.config.dpi}, paper=${page.widthMm}x${page.heightMm}mm, items=${page.items.count { !it.deleted }}",
                    throwable = err
                )
                val reason = formatExportFailureReason(err).ifBlank { diag.plainReason }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = "PNG 导出失败：$reason\n\n排查建议：${diag.suggestion}",
                        statusMessage = "PNG 导出失败：$reason"
                    )
                }
            }
        }
    }

    fun exportAllPagesPdf() {
        val state = _uiState.value
        if (state.plan.pages.isEmpty()) {
            val msg = "当前没有可导出的排版页，请先导入眼珠素材"
            AppRuntimeDiagnostics.logWarning("EXPORT_PDF", msg)
            _uiState.update { it.copy(exportErrorMessage = msg, statusMessage = msg) }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    exportErrorMessage = null,
                    statusMessage = "正在生成精确毫米 PDF（${state.config.colorMode.displayName}）..."
                )
            }
            AppRuntimeDiagnostics.beginOperation(
                "EXPORT_PRINT_PDF",
                "pages=${state.plan.pages.size}, paper=${state.config.effectivePaperWidthMm}x${state.config.effectivePaperHeightMm}mm, dpi=${state.config.dpi}, assets=${state.assets.size}"
            )
            runCatching {
                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val baseName = ExportFileNameBuilder.buildBaseName(
                    naming = state.exportNaming,
                    assets = state.assets,
                    config = state.config,
                    projectName = state.projectName
                )
                val file = File(outDir, "$baseName.pdf")
                SheetExporter.exportPrintPdf(
                    context = appContext,
                    plan = state.plan,
                    assetsById = state.assets.associateBy { it.id },
                    config = state.config,
                    outputFile = file
                )
            }.onSuccess { file ->
                AppRuntimeDiagnostics.endOperationSuccess(
                    "EXPORT_PRINT_PDF",
                    "pages=${state.plan.pages.size}, bytes=${file.length()}"
                )
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = null,
                        lastExport = ExportResultFeedback("精确尺寸 PDF 已就绪 (${state.plan.pages.size} 页)", file, "application/pdf"),
                        statusMessage = "已生成精确尺寸 PDF（可自定义本地路径或存入下载目录）"
                    )
                }
            }.onFailure { err ->
                val diag = AppRuntimeDiagnostics.recordExportFailure(
                    stage = "导出精确尺寸 PDF",
                    detail = "pages=${state.plan.pages.size}, dpi=${state.config.dpi}, assets=${state.assets.size}",
                    throwable = err
                )
                val reason = formatExportFailureReason(err).ifBlank { diag.plainReason }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = "PDF 导出失败：$reason\n\n排查建议：${diag.suggestion}",
                        statusMessage = "PDF 导出失败：$reason"
                    )
                }
            }
        }
    }

    fun exportShowcasePng() {
        val state = _uiState.value
        val freshPlan = showcaseEngine.generateShowcase(state.assets, state.config)
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    showcasePlan = freshPlan,
                    isBusy = true,
                    exportErrorMessage = null,
                    statusMessage = "正在渲染超清色卡展示图..."
                )
            }
            AppRuntimeDiagnostics.beginOperation(
                "EXPORT_SHOWCASE_PNG",
                "size=${freshPlan.widthPx}x${freshPlan.heightPx}, cards=${freshPlan.cards.size}, style=${state.config.showcaseConfig.templateStyle.name}"
            )
            runCatching {
                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val file = File(outDir, "LumiIris_Showcase_${System.currentTimeMillis()}.png")
                SheetExporter.exportShowcasePng(
                    context = appContext,
                    plan = freshPlan,
                    assetsById = state.assets.associateBy { it.id },
                    config = state.config,
                    outputFile = file
                )
            }.onSuccess { res ->
                AppRuntimeDiagnostics.endOperationSuccess(
                    "EXPORT_SHOWCASE_PNG",
                    "req=${res.requestedWidthPx}x${res.requestedHeightPx}, actual=${res.actualWidthPx}x${res.actualHeightPx}, bytes=${res.file.length()}"
                )
                val downgradeNote = if (res.wasScaledDown) {
                    "原计划尺寸 ${res.requestedWidthPx}×${res.requestedHeightPx}px 因${res.downgradeReason ?: "设备内存限制"}，已自动降档至 ${res.actualWidthPx}×${res.actualHeightPx}px 导出。"
                } else {
                    null
                }
                val title = if (res.wasScaledDown) {
                    "展示色卡图已就绪（已降档至 ${res.actualWidthPx}×${res.actualHeightPx}px）"
                } else {
                    "展示色卡图已就绪 (${res.actualWidthPx}px)"
                }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = null,
                        lastExport = ExportResultFeedback(title, res.file, "image/png", note = downgradeNote),
                        statusMessage = downgradeNote ?: "色卡图已生成，请选择保存到本地文件夹或相册"
                    )
                }
            }.onFailure { err ->
                val diag = AppRuntimeDiagnostics.recordExportFailure(
                    stage = "导出展示色卡图",
                    detail = "req=${freshPlan.widthPx}x${freshPlan.heightPx}, cards=${freshPlan.cards.size}",
                    throwable = err
                )
                val reason = formatExportFailureReason(err).ifBlank { diag.plainReason }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = "展示图导出失败：$reason\n\n排查建议：${diag.suggestion}",
                        statusMessage = "展示图导出失败：$reason"
                    )
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // 1:1 PC Parity: Multi-Layer RGB/8 & True CMYK/8 PSD Export (Print & Showcase)
    // -----------------------------------------------------------------------

    fun exportCurrentPrintPsd() {
        val state = _uiState.value
        val page = state.plan.pages.getOrNull(state.currentPageIndex)
        if (page == null) {
            val msg = "当前没有可导出的排版页，请先导入眼珠并排布"
            _uiState.update { it.copy(exportErrorMessage = msg, statusMessage = msg) }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    exportErrorMessage = null,
                    statusMessage = "正在生成 1:1 物理尺寸 PSD（${state.config.dpi} DPI · ${state.config.colorMode.displayName}）..."
                )
            }
            AppRuntimeDiagnostics.beginOperation(
                "EXPORT_PRINT_PSD",
                "page=${page.pageIndex + 1}/${state.plan.pages.size}, dpi=${state.config.dpi}, color=${state.config.colorMode.name}, eyeBase=${state.config.eyeBase.enabled}"
            )
            runCatching {
                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val baseName = ExportFileNameBuilder.buildBaseName(
                    naming = state.exportNaming,
                    assets = state.assets,
                    config = state.config,
                    projectName = state.projectName,
                    pageIndexZeroBased = page.pageIndex,
                    totalPages = state.plan.pages.size
                )
                val file = File(outDir, "$baseName.psd")
                SheetExporter.exportPrintPsdWithWriter(
                    context = appContext,
                    page = page,
                    assetsById = state.assets.associateBy { it.id },
                    config = state.config,
                    outputFile = file,
                    writeSingleLayer = { bmp, dpi, layerName, colorMode, outFile ->
                        PsdAndroidExporter.writeSingleLayerPsd(bmp, outFile, dpi, layerName, colorMode)
                    },
                    encodePassLayer = { bmp, layerName, colorMode ->
                        PsdAndroidExporter.encodeLayer(bmp, layerName, colorMode)
                    },
                    writeMultiLayer = { mergedBmp, encodedLayers, dpi, colorMode, outFile ->
                        PsdAndroidExporter.writeMultiLayerPsd(mergedBmp, encodedLayers, outFile, dpi, colorMode)
                    }
                )
            }.onSuccess { res ->
                AppRuntimeDiagnostics.endOperationSuccess(
                    "EXPORT_PRINT_PSD",
                    "dpi=${res.requestedDpi}->${res.actualDpi}, layers=${res.layerCount}, color=${res.colorMode.name}, bytes=${res.file.length()}"
                )
                val colorTag = if (res.colorMode == com.bjd.iriscraft.core.model.OutputColorMode.CMYK) "真 CMYK/8" else "RGB/8"
                val layerTag = if (res.layerCount > 1) "${res.layerCount} 个可编辑图层" else "单层"
                val title = "1:1 PSD 已就绪 (${res.actualDpi} DPI · $colorTag · $layerTag)"
                val note = buildString {
                    if (res.wasDowngraded) {
                        append("原设定 ${res.requestedDpi} DPI 因${res.downgradeReason ?: "设备内存限制"}，已自动降档至 ${res.actualDpi} DPI 导出（${res.widthPx}×${res.heightPx}px）。")
                    }
                    if (res.layerCount > 1) {
                        if (isNotEmpty()) append("\n")
                        append("包含可编辑图层：底色层 / 眼底垫片层 / 眼柄图案层 / 裁切辅助层，Photoshop 中可直接调色或微调。")
                    }
                }.ifBlank { null }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = null,
                        lastExport = ExportResultFeedback(title, res.file, "application/octet-stream", note = note),
                        statusMessage = "已生成 $colorTag $layerTag PSD（${res.actualDpi} DPI · ${res.widthPx}×${res.heightPx}px）"
                    )
                }
            }.onFailure { err ->
                val diag = AppRuntimeDiagnostics.recordExportFailure(
                    stage = "导出打印 PSD",
                    detail = "dpi=${state.config.dpi}, color=${state.config.colorMode.name}",
                    throwable = err
                )
                val reason = formatExportFailureReason(err).ifBlank { diag.plainReason }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = "PSD 导出失败：$reason\n\n排查建议：${diag.suggestion}",
                        statusMessage = "PSD 导出失败：$reason"
                    )
                }
            }
        }
    }

    fun exportShowcasePsd() {
        val state = _uiState.value
        val freshPlan = showcaseEngine.generateShowcase(state.assets, state.config)
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    showcasePlan = freshPlan,
                    isBusy = true,
                    exportErrorMessage = null,
                    statusMessage = "正在生成色卡 PSD（${state.config.colorMode.displayName}）..."
                )
            }
            AppRuntimeDiagnostics.beginOperation(
                "EXPORT_SHOWCASE_PSD",
                "size=${freshPlan.widthPx}x${freshPlan.heightPx}, cards=${freshPlan.cards.size}, color=${state.config.colorMode.name}"
            )
            runCatching {
                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val modeTag = if (state.config.colorMode == com.bjd.iriscraft.core.model.OutputColorMode.CMYK) "CMYK" else "RGB"
                val file = File(outDir, "LumiIris_Showcase_${modeTag}_${System.currentTimeMillis()}.psd")
                SheetExporter.exportShowcasePsdWithWriter(
                    context = appContext,
                    plan = freshPlan,
                    assetsById = state.assets.associateBy { it.id },
                    config = state.config,
                    outputFile = file,
                    writeSingleLayer = { bmp, dpi, layerName, colorMode, outFile ->
                        PsdAndroidExporter.writeSingleLayerPsd(bmp, outFile, dpi, layerName, colorMode)
                    },
                    encodePassLayer = { bmp, layerName, colorMode ->
                        PsdAndroidExporter.encodeLayer(bmp, layerName, colorMode)
                    },
                    writeMultiLayer = { mergedBmp, encodedLayers, dpi, colorMode, outFile ->
                        PsdAndroidExporter.writeMultiLayerPsd(mergedBmp, encodedLayers, outFile, dpi, colorMode)
                    }
                )
            }.onSuccess { res ->
                AppRuntimeDiagnostics.endOperationSuccess(
                    "EXPORT_SHOWCASE_PSD",
                    "px=${res.actualWidthPx}x${res.actualHeightPx}, layers=${res.layerCount}, bytes=${res.file.length()}"
                )
                val colorTag = if (res.colorMode == com.bjd.iriscraft.core.model.OutputColorMode.CMYK) "真 CMYK/8" else "RGB/8"
                val layerTag = if (res.layerCount > 1) "${res.layerCount} 层分层" else "单层"
                val title = "展示色卡 PSD 已就绪 ($colorTag · $layerTag)"
                val note = if (res.wasScaledDown) {
                    "因${res.downgradeReason ?: "内存限制"}，已自动调整至 ${res.actualWidthPx}×${res.actualHeightPx}px 导出。"
                } else null
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = null,
                        lastExport = ExportResultFeedback(title, res.file, "application/octet-stream", note = note),
                        statusMessage = "色卡 PSD 已生成（${res.actualWidthPx}×${res.actualHeightPx}px · $colorTag）"
                    )
                }
            }.onFailure { err ->
                val diag = AppRuntimeDiagnostics.recordExportFailure(
                    stage = "导出展示色卡 PSD",
                    detail = "req=${freshPlan.widthPx}x${freshPlan.heightPx}",
                    throwable = err
                )
                val reason = formatExportFailureReason(err).ifBlank { diag.plainReason }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = "色卡 PSD 导出失败：$reason\n\n排查建议：${diag.suggestion}",
                        statusMessage = "色卡 PSD 导出失败：$reason"
                    )
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Asset Grouping, Per-Eye/Group Weights, Original DPI 1:1 & Eye Base Overrides
    // -----------------------------------------------------------------------

    fun selectImportGroupFilter(groupId: String?) {
        _uiState.update { it.copy(selectedImportGroupId = groupId) }
    }

    fun toggleTopAssetRowExpanded() {
        _uiState.update { it.copy(isTopAssetRowExpanded = !it.isTopAssetRowExpanded) }
    }

    fun renameImportGroup(groupId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        _uiState.update { state ->
            pushUndoSnapshot(state)
            val updated = state.assets.map { a ->
                if (a.effectiveImportGroupId == groupId) {
                    a.copy(importGroupId = groupId, importGroupName = clean)
                } else a
            }
            state.copy(
                assets = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "已将分组重命名为「$clean」"
            )
        }
        flushProjectSaveNow()
    }

    fun toggleImportGroupEnabled(groupId: String) {
        _uiState.update { state ->
            pushUndoSnapshot(state)
            val groupItems = state.assets.filter { it.effectiveImportGroupId == groupId }
            if (groupItems.isEmpty()) return@update state
            val nextEnabled = !groupItems.all { it.enabled }
            val updated = state.assets.map { a ->
                if (a.effectiveImportGroupId == groupId) a.copy(enabled = nextEnabled) else a
            }
            val newPlan = printEngine.generatePlan(updated, state.config, state.selectedAssetId)
            val newShowcase = showcaseEngine.generateShowcase(updated, state.config)
            val gName = groupItems.first().effectiveImportGroupName
            state.copy(
                assets = updated,
                plan = newPlan,
                showcasePlan = newShowcase,
                currentPageIndex = state.currentPageIndex.coerceIn(0, (newPlan.pages.size - 1).coerceAtLeast(0)),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = if (nextEnabled) "已启用分组「$gName」参与排版" else "已暂停分组「$gName」排版"
            )
        }
        flushProjectSaveNow()
    }

    fun removeImportGroup(groupId: String) {
        _uiState.update { state ->
            pushUndoSnapshot(state)
            val removed = state.assets.filter { it.effectiveImportGroupId == groupId }
            if (removed.isEmpty()) return@update state
            val gName = removed.first().effectiveImportGroupName
            val remaining = cleanupSingletonColorFamilies(state.assets.filterNot { it.effectiveImportGroupId == groupId })
            val newSel = if (state.selectedAssetId in removed.map { it.id }) remaining.firstOrNull()?.id else state.selectedAssetId
            val newFilter = if (state.selectedImportGroupId == groupId) null else state.selectedImportGroupId
            val newPlan = printEngine.generatePlan(remaining, state.config, newSel)
            val newShowcase = showcaseEngine.generateShowcase(remaining, state.config)
            state.copy(
                assets = remaining,
                selectedAssetId = newSel,
                selectedImportGroupId = newFilter,
                selectedPlacedInstanceId = null,
                plan = newPlan,
                showcasePlan = newShowcase,
                currentPageIndex = 0,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已删除分组「$gName」（共 ${removed.size} 款）"
            )
        }
        flushProjectSaveNow()
    }

    fun toggleAssetEnabled(assetId: String) {
        _uiState.update { state ->
            pushUndoSnapshot(state)
            val target = state.assets.firstOrNull { it.id == assetId } ?: return@update state
            val nextEnabled = !target.enabled
            val updated = state.assets.map { if (it.id == assetId) it.copy(enabled = nextEnabled) else it }
            val newPlan = printEngine.generatePlan(updated, state.config, state.selectedAssetId)
            val newShowcase = showcaseEngine.generateShowcase(updated, state.config)
            state.copy(
                assets = updated,
                plan = newPlan,
                showcasePlan = newShowcase,
                currentPageIndex = state.currentPageIndex.coerceIn(0, (newPlan.pages.size - 1).coerceAtLeast(0)),
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = if (nextEnabled) "已恢复「${target.name}」排版" else "已暂停「${target.name}」排版"
            )
        }
        flushProjectSaveNow()
    }

    fun adjustAssetWeight(assetId: String, delta: Float) {
        _uiState.update { state ->
            val target = state.assets.firstOrNull { it.id == assetId } ?: return@update state
            val rawNext = ((target.effectiveLayoutWeight + delta) * 4f).let { kotlin.math.round(it) / 4f }
            val clamped = rawNext.coerceIn(0.2f, 5.0f)
            if (kotlin.math.abs(clamped - target.effectiveLayoutWeight) < 0.01f) return@update state
            pushUndoSnapshot(state)
            val updated = state.assets.map { if (it.id == assetId) it.copy(layoutWeight = clamped) else it }
            val newPlan = printEngine.generatePlan(updated, state.config, state.selectedAssetId)
            val weightText = if (clamped % 1f == 0f) "${clamped.toInt()}×" else "${"%.2f".format(clamped).trimEnd('0').trimEnd('.')}×"
            state.copy(
                assets = updated,
                plan = newPlan,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "「${target.name}」铺满权重已调至 $weightText"
            )
        }
        flushProjectSaveNow()
    }

    fun adjustImportGroupWeight(groupId: String, delta: Float) {
        _uiState.update { state ->
            val groupItems = state.assets.filter { it.effectiveImportGroupId == groupId }
            if (groupItems.isEmpty()) return@update state
            pushUndoSnapshot(state)
            val updated = state.assets.map { a ->
                if (a.effectiveImportGroupId == groupId) {
                    val rawNext = ((a.effectiveGroupLayoutWeight + delta) * 4f).let { kotlin.math.round(it) / 4f }
                    a.copy(groupLayoutWeight = rawNext.coerceIn(0.2f, 5.0f))
                } else a
            }
            val newPlan = printEngine.generatePlan(updated, state.config, state.selectedAssetId)
            val gName = groupItems.first().effectiveImportGroupName
            val avg = updated.filter { it.effectiveImportGroupId == groupId }.map { it.effectiveGroupLayoutWeight }.average()
            state.copy(
                assets = updated,
                plan = newPlan,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "分组「$gName」独立组权重已调至 ${"%.2f".format(avg).trimEnd('0').trimEnd('.')}×（与单颗权重独立叠加）"
            )
        }
        flushProjectSaveNow()
    }

    // -----------------------------------------------------------------------
    // 1:1 PC v1.3.6 Parity: Prefs Sync, Color-Family Grouping, Quick Batch Export, Project Bundle
    // -----------------------------------------------------------------------

    fun syncPreferences(prefs: AppPreferencesModel) {
        _uiState.update { cur ->
            val jobs = if (prefs.lastQuickBatchJobs.isNotEmpty()) {
                QuickBatchExportPlanner.normalizeJobs(prefs.lastQuickBatchJobs)
            } else {
                cur.quickBatchJobs.ifEmpty { QuickBatchExportPlanner.createDefaultJobs() }
            }
            cur.copy(
                exportNaming = prefs.exportNaming,
                importOriginalSizeByDefault = prefs.importOriginalSizeByDefault,
                quickBatchFormat = prefs.lastQuickBatchFormat,
                quickBatchJobs = jobs,
                savedQuickBatchPresets = prefs.savedQuickBatchPresets
            )
        }
    }

    fun setShowQuickBatchExportSheet(show: Boolean) {
        _uiState.update { it.copy(showQuickBatchExportSheet = show) }
    }

    fun updateExportNamingLocal(naming: ExportNamingConfig) {
        _uiState.update { it.copy(exportNaming = naming) }
    }

    fun updateQuickBatchLocal(format: QuickBatchExportFormat, jobs: List<QuickBatchJobItem>) {
        _uiState.update { it.copy(quickBatchFormat = format, quickBatchJobs = jobs) }
    }

    fun nudgeZoneLabel(zoneKey: String, deltaXMm: Float, deltaYMm: Float) {
        updateConfig(false) { cfg ->
            val cur = cfg.zoneLabel.manualOffsetsByZoneKey[zoneKey] ?: ZoneLabelOffsetMm()
            val updated = cfg.zoneLabel.manualOffsetsByZoneKey + (
                zoneKey to ZoneLabelOffsetMm(cur.deltaXMm + deltaXMm, cur.deltaYMm + deltaYMm)
            )
            cfg.copy(zoneLabel = cfg.zoneLabel.copy(manualOffsetsByZoneKey = updated))
        }
    }

    fun autoGroupColorFamilies() {
        val currentAssets = _uiState.value.assets
        if (currentAssets.size < 2) {
            _uiState.update { it.copy(statusMessage = "至少需要 2 款眼珠才能自动识别同色系归组") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在分析外虹膜环特征并自动归组同色系...") }
            val detected = withContext(Dispatchers.Default) {
                EyeColorFamilyMatcher.detectFamiliesAcrossAssets(currentAssets)
            }
            if (detected.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = "未检测到外环高度一致的同色系变体（不同花纹同色眼珠会自动配对归组）"
                    )
                }
                return@launch
            }
            val memberToFamily = HashMap<String, com.bjd.iriscraft.core.image.DetectedColorFamilyGroup>()
            for (fam in detected) {
                for (id in fam.memberAssetIds) memberToFamily[id] = fam
            }
            _uiState.update { st ->
                pushUndoSnapshot(st)
                val updated = st.assets.map { a ->
                    val fam = memberToFamily[a.id]
                    a.copy(
                        colorFamilyId = fam?.familyId,
                        colorFamilyName = fam?.familyName,
                        colorFamilyHex = fam?.swatchHex
                    )
                }
                val newPlan = printEngine.generatePlan(updated, st.config, st.selectedAssetId)
                val matchedCount = memberToFamily.size
                st.copy(
                    isBusy = false,
                    assets = updated,
                    plan = newPlan,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty(),
                    layoutPulseNonce = st.layoutPulseNonce + 1,
                    statusMessage = "已识别 ${detected.size} 个同色系组合（$matchedCount 款眼珠已自动相邻归组排布）"
                )
            }
            flushProjectSaveNow()
        }
    }

    private fun nextAvailableColorFamilyNumber(assets: List<EyeAsset>): Int {
        val used = HashSet<Int>()
        for (a in assets) {
            val name = a.colorFamilyName?.trim() ?: continue
            if (name.startsWith("色组")) {
                name.removePrefix("色组").trim().toIntOrNull()?.takeIf { it > 0 }?.let { used.add(it) }
            }
        }
        var next = 1
        while (next in used) next++
        return next
    }

    private fun cleanupSingletonColorFamilies(list: List<EyeAsset>): List<EyeAsset> {
        val counts = HashMap<String, Int>()
        for (a in list) {
            val fid = a.colorFamilyId?.takeIf { it.isNotBlank() } ?: continue
            counts[fid] = (counts[fid] ?: 0) + 1
        }
        return list.map { a ->
            val fid = a.colorFamilyId?.takeIf { it.isNotBlank() }
            if (fid != null && (counts[fid] ?: 0) < 2) {
                a.copy(colorFamilyId = null, colorFamilyName = null, colorFamilyHex = null)
            } else a
        }
    }

    fun bindAssetsAsColorFamily(assetIds: List<String>, customName: String? = null) {
        val idSet = assetIds.filter { it.isNotBlank() }.toHashSet()
        if (idSet.size < 2) {
            _uiState.update { it.copy(statusMessage = "请至少勾选 2 款眼珠以绑定为同色小组") }
            return
        }
        viewModelScope.launch {
            val state = _uiState.value
            val members = state.assets.filter { it.id in idSet }
            if (members.size < 2) return@launch
            val famId = "cf_${UUID.randomUUID().toString().replace("-", "").take(9)}"
            val label = customName?.trim()?.takeIf { it.isNotEmpty() }?.take(16)
                ?: "色组 ${nextAvailableColorFamilyNumber(state.assets)}"
            val swatchHex = members.firstNotNullOfOrNull { it.colorFamilyHex?.takeIf { h -> h.isNotBlank() } }
                ?: withContext(Dispatchers.IO) {
                    EyeColorFamilyMatcher.extractFromBitmapFile(members.first().localBitmapPath)?.swatchHex
                }
                ?: "#2563EB"
            _uiState.update { st ->
                pushUndoSnapshot(st)
                val updated = cleanupSingletonColorFamilies(
                    st.assets.map { a ->
                        if (a.id in idSet) {
                            a.copy(colorFamilyId = famId, colorFamilyName = label, colorFamilyHex = swatchHex)
                        } else a
                    }
                )
                val newPlan = printEngine.generatePlan(updated, st.config, st.selectedAssetId)
                st.copy(
                    assets = updated,
                    plan = newPlan,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty(),
                    layoutPulseNonce = st.layoutPulseNonce + 1,
                    statusMessage = "已将 ${members.size} 款眼珠绑定为「$label」，同色分块避让时将紧挨排布"
                )
            }
            flushProjectSaveNow()
        }
    }

    fun unbindAssetFromColorFamily(assetId: String) {
        val target = _uiState.value.assets.firstOrNull { it.id == assetId } ?: return
        if (!target.hasColorFamily) return
        _uiState.update { st ->
            pushUndoSnapshot(st)
            val updated = cleanupSingletonColorFamilies(
                st.assets.map { a ->
                    if (a.id == assetId) {
                        a.copy(colorFamilyId = null, colorFamilyName = null, colorFamilyHex = null)
                    } else a
                }
            )
            val newPlan = printEngine.generatePlan(updated, st.config, st.selectedAssetId)
            st.copy(
                assets = updated,
                plan = newPlan,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "已将「${target.name}」从同色小组解绑"
            )
        }
        flushProjectSaveNow()
    }

    fun dissolveColorFamily(colorFamilyId: String) {
        if (colorFamilyId.isBlank()) return
        val match = _uiState.value.assets.firstOrNull { it.colorFamilyId == colorFamilyId } ?: return
        val famName = match.colorFamilyName ?: "同色小组"
        _uiState.update { st ->
            pushUndoSnapshot(st)
            val updated = st.assets.map { a ->
                if (a.colorFamilyId == colorFamilyId) {
                    a.copy(colorFamilyId = null, colorFamilyName = null, colorFamilyHex = null)
                } else a
            }
            val newPlan = printEngine.generatePlan(updated, st.config, st.selectedAssetId)
            st.copy(
                assets = updated,
                plan = newPlan,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "已拆开「$famName」"
            )
        }
        flushProjectSaveNow()
    }

    fun clearColorFamilies() {
        _uiState.update { st ->
            if (st.assets.none { it.hasColorFamily }) return@update st
            pushUndoSnapshot(st)
            val updated = st.assets.map {
                it.copy(colorFamilyId = null, colorFamilyName = null, colorFamilyHex = null)
            }
            val newPlan = printEngine.generatePlan(updated, st.config, st.selectedAssetId)
            st.copy(
                assets = updated,
                plan = newPlan,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                statusMessage = "已清除同色系归组标记"
            )
        }
        flushProjectSaveNow()
    }

    fun runQuickBatchExport(
        format: QuickBatchExportFormat,
        rawJobs: List<QuickBatchJobItem>,
        sourceGroupId: String? = null
    ) {
        val state = _uiState.value
        val sourceAssets = QuickBatchExportPlanner.selectSourceAssets(state.assets, sourceGroupId)
        if (sourceAssets.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "请先导入并启用至少 1 款眼珠后再批量出图") }
            return
        }
        val activeJobs = QuickBatchExportPlanner.normalizeJobs(rawJobs).filter { it.enabled }
        if (activeJobs.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "请至少勾选 1 个批量尺寸任务") }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    showQuickBatchExportSheet = false,
                    exportErrorMessage = null,
                    quickBatchProgressText = "准备批量生成 ${activeJobs.size} 份 ${format.displayName}..."
                )
            }
            var okCount = 0
            var failCount = 0
            val savedNames = mutableListOf<String>()
            val outDir = File(appContext.cacheDir, "exports/quick_batch").apply { mkdirs() }

            for ((idx, job) in activeJobs.withIndex()) {
                val prepared = QuickBatchExportPlanner.buildJobWorkspace(sourceAssets, job, state.config) ?: continue
                _uiState.update {
                    it.copy(
                        quickBatchProgressText = "正在导出第 ${idx + 1}/${activeJobs.size} 份：${prepared.displayLabel} (${format.extension.uppercase()})...",
                        statusMessage = "极速批量出图 ${idx + 1}/${activeJobs.size} · ${prepared.displayLabel}"
                    )
                }
                val jobPlan = withContext(Dispatchers.Default) {
                    printEngine.generatePlan(prepared.assets, prepared.config, prepared.assets.firstOrNull()?.id)
                }
                val firstPage = jobPlan.pages.firstOrNull() ?: continue
                val tagOverride = job.customTagOverride?.takeIf { it.isNotBlank() }
                val namingForJob = if (tagOverride != null) {
                    state.exportNaming.copy(exportTag = tagOverride)
                } else state.exportNaming
                val baseName = ExportFileNameBuilder.buildBaseName(
                    naming = namingForJob,
                    assets = prepared.assets,
                    config = prepared.config,
                    projectName = state.projectName
                )
                val outFile = File(outDir, "$baseName.${format.extension}")
                val assetsMap = prepared.assets.associateBy { it.id }

                val res = runCatching {
                    when (format) {
                        QuickBatchExportFormat.PSD -> {
                            SheetExporter.exportPrintPsdWithWriter(
                                context = appContext,
                                page = firstPage,
                                assetsById = assetsMap,
                                config = prepared.config,
                                outputFile = outFile,
                                writeSingleLayer = { bmp, dpi, layerName, colorMode, f ->
                                    PsdAndroidExporter.writeSingleLayerPsd(bmp, f, dpi, layerName, colorMode)
                                },
                                encodePassLayer = { bmp, layerName, colorMode ->
                                    PsdAndroidExporter.encodeLayer(bmp, layerName, colorMode)
                                },
                                writeMultiLayer = { mergedBmp, encodedLayers, dpi, colorMode, f ->
                                    PsdAndroidExporter.writeMultiLayerPsd(mergedBmp, encodedLayers, f, dpi, colorMode)
                                }
                            )
                            ExportSaveHelper.saveToSystemLibrary(appContext, outFile, "application/octet-stream", outFile.name).getOrThrow()
                        }
                        QuickBatchExportFormat.PNG -> {
                            SheetExporter.exportPrintPng(appContext, firstPage, assetsMap, prepared.config, outFile)
                            ExportSaveHelper.saveToSystemLibrary(appContext, outFile, "image/png", outFile.name).getOrThrow()
                        }
                        QuickBatchExportFormat.PDF -> {
                            SheetExporter.exportPrintPdf(appContext, jobPlan, assetsMap, prepared.config, outFile)
                            ExportSaveHelper.saveToSystemLibrary(appContext, outFile, "application/pdf", outFile.name).getOrThrow()
                        }
                    }
                    outFile.name
                }
                res.onSuccess { savedName ->
                    okCount++
                    savedNames.add(savedName)
                }.onFailure { err ->
                    failCount++
                    AppRuntimeDiagnostics.recordExportFailure(
                        stage = "极速批量出图 (${prepared.displayLabel})",
                        detail = "format=${format.name}",
                        throwable = err
                    )
                }
            }

            val folderHint = if (format == QuickBatchExportFormat.PNG) "系统相册 Pictures/LumiIris" else "下载目录 Download/LumiIris"
            val summary = if (failCount == 0) {
                "极速批量出图完成！已将 $okCount 份 ${format.extension.uppercase()} 存入 $folderHint（${savedNames.take(3).joinToString("、")}${if (savedNames.size > 3) " 等" else ""}）"
            } else {
                "极速批量出图结束：成功 $okCount 份，失败 $failCount 份（已存入 $folderHint）"
            }
            _uiState.update {
                it.copy(
                    isBusy = false,
                    quickBatchProgressText = null,
                    statusMessage = summary
                )
            }
        }
    }

    fun exportCurrentProjectBundle() {
        val state = _uiState.value
        if (state.assets.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "当前工作台暂无眼珠素材可打包") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在打包便携工程包 (.lumiiris)...") }
            runCatching {
                val now = System.currentTimeMillis()
                val project = IrisProject(
                    id = state.projectId,
                    name = state.projectName,
                    createdAtEpochMs = now,
                    updatedAtEpochMs = now,
                    config = state.config,
                    assets = state.assets,
                    plan = state.plan
                )
                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val safeName = ExportFileNameBuilder.sanitizeFileName(state.projectName, "LumiIris_Project")
                val outFile = File(outDir, "$safeName.lumiiris")
                projectRepository.exportProjectBundle(project, outFile)
            }.onSuccess { file ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        lastExport = ExportResultFeedback("便携工程包已就绪 (.lumiiris)", file, "application/zip"),
                        statusMessage = "已打包完整工程：${file.name}（含全部眼珠原图与参数，可分享跨设备导入）"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "工程打包失败：${err.message}") }
            }
        }
    }

    fun importProjectBundleFromUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在解包并恢复工程 (.lumiiris)...") }
            runCatching {
                val tmpZip = File(appContext.cacheDir, "exports/import_${System.currentTimeMillis()}.lumiiris")
                tmpZip.parentFile?.mkdirs()
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        tmpZip.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("无法读取工程包文件")
                }
                val imported = projectRepository.importProjectBundle(tmpZip)
                tmpZip.delete()
                imported
            }.onSuccess { project ->
                loadProject(project)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = "已成功导入工程「${project.name}」（共 ${project.assets.size} 款眼珠）"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "导入工程包失败：${err.message}") }
            }
        }
    }

    fun resizeImportGroup(groupId: String, verticalHeightMm: Float) {
        _uiState.update { state ->
            val groupItems = state.assets.filter { it.effectiveImportGroupId == groupId }
            if (groupItems.isEmpty()) return@update state
            pushUndoSnapshot(state)
            val updated = state.assets.map { a ->
                if (a.effectiveImportGroupId == groupId) {
                    EyeMetrics.applyCalibratedVerticalDiameter(a, verticalHeightMm)
                } else a
            }
            val newPlan = printEngine.generatePlan(updated, state.config, state.selectedAssetId)
            val newShowcase = showcaseEngine.generateShowcase(updated, state.config)
            val gName = groupItems.first().effectiveImportGroupName
            state.copy(
                assets = updated,
                plan = newPlan,
                showcasePlan = newShowcase,
                currentPageIndex = 0,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已将分组「$gName」全部 ${groupItems.size} 款设为 ${"%.1f".format(verticalHeightMm)}mm"
            )
        }
        flushProjectSaveNow()
    }

    fun restoreAssetOriginalPhysicalSize(assetId: String) {
        _uiState.update { state ->
            val target = state.assets.firstOrNull { it.id == assetId } ?: return@update state
            pushUndoSnapshot(state)
            val restored = EyeMetrics.applyOriginalPhysicalSize(target)
            val updated = state.assets.map { if (it.id == assetId) restored else it }
            val newPlan = printEngine.generatePlan(updated, state.config, state.selectedAssetId)
            val newShowcase = showcaseEngine.generateShowcase(updated, state.config)
            state.copy(
                assets = updated,
                plan = newPlan,
                showcasePlan = newShowcase,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已按 ${restored.sourceDpi.toInt()} DPI 恢复「${restored.name}」1:1 原寸（${"%.1f".format(restored.nominalDiameterMm)}mm）"
            )
        }
        flushProjectSaveNow()
    }

    fun restoreImportGroupOriginalPhysicalSize(groupId: String) {
        _uiState.update { state ->
            val groupItems = state.assets.filter { it.effectiveImportGroupId == groupId }
            if (groupItems.isEmpty()) return@update state
            pushUndoSnapshot(state)
            val updated = state.assets.map { a ->
                if (a.effectiveImportGroupId == groupId) EyeMetrics.applyOriginalPhysicalSize(a) else a
            }
            val newPlan = printEngine.generatePlan(updated, state.config, state.selectedAssetId)
            val newShowcase = showcaseEngine.generateShowcase(updated, state.config)
            val gName = groupItems.first().effectiveImportGroupName
            state.copy(
                assets = updated,
                plan = newPlan,
                showcasePlan = newShowcase,
                currentPageIndex = 0,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已按原图 DPI 恢复分组「$gName」全部 ${groupItems.size} 款 1:1 物理尺寸"
            )
        }
        flushProjectSaveNow()
    }

    fun restoreAllAssetsOriginalPhysicalSize() {
        _uiState.update { state ->
            if (state.assets.isEmpty()) return@update state
            pushUndoSnapshot(state)
            val updated = state.assets.map { EyeMetrics.applyOriginalPhysicalSize(it) }
            val newPlan = printEngine.generatePlan(updated, state.config, state.selectedAssetId)
            val newShowcase = showcaseEngine.generateShowcase(updated, state.config)
            state.copy(
                assets = updated,
                plan = newPlan,
                showcasePlan = newShowcase,
                currentPageIndex = 0,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已按原图物理 DPI 恢复全部 ${updated.size} 款 1:1 尺寸"
            )
        }
        flushProjectSaveNow()
    }

    fun setImportGroupEyeBaseOverride(
        groupId: String,
        enabledOverride: Boolean?,
        diameterMmOverride: Float?
    ) {
        _uiState.update { state ->
            val groupItems = state.assets.filter { it.effectiveImportGroupId == groupId }
            if (groupItems.isEmpty()) return@update state
            pushUndoSnapshot(state)
            val updated = state.assets.map { a ->
                if (a.effectiveImportGroupId == groupId) {
                    a.copy(
                        eyeBaseEnabledOverride = enabledOverride,
                        eyeBaseDiameterMmOverride = diameterMmOverride
                    )
                } else a
            }
            val newPlan = printEngine.generatePlan(updated, state.config, state.selectedAssetId)
            val newShowcase = showcaseEngine.generateShowcase(updated, state.config)
            val gName = groupItems.first().effectiveImportGroupName
            val desc = when (enabledOverride) {
                true -> "强制开启眼底${diameterMmOverride?.let { " (${"%.1f".format(it)}mm)" } ?: ""}"
                false -> "关闭眼底"
                null -> "跟随全局眼底设置"
            }
            state.copy(
                assets = updated,
                plan = newPlan,
                showcasePlan = newShowcase,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "分组「$gName」眼底已设为：$desc"
            )
        }
        flushProjectSaveNow()
    }

    // -----------------------------------------------------------------------
    // Independent Persistent Eye Library (filesDir/eye_library/)
    // -----------------------------------------------------------------------

    fun setShowEyeLibrarySheet(show: Boolean) {
        _uiState.update { it.copy(showEyeLibrarySheet = show) }
        if (show) refreshEyeLibrary()
    }

    fun refreshEyeLibrary() {
        viewModelScope.launch {
            val groups = runCatching { eyeLibraryRepository.listGroups() }.getOrDefault(emptyList())
            _uiState.update { it.copy(eyeLibraryGroups = groups) }
        }
    }

    fun saveImportGroupToEyeLibrary(groupId: String, customName: String? = null) {
        val groupItems = _uiState.value.assets.filter { it.effectiveImportGroupId == groupId }
        if (groupItems.isEmpty()) return
        val groupName = customName?.trim()?.takeIf { it.isNotBlank() } ?: groupItems.first().effectiveImportGroupName
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在存入眼珠库「$groupName」...") }
            runCatching {
                eyeLibraryRepository.saveGroupFromAssets(groupName, groupItems)
            }.onSuccess { saved ->
                val all = runCatching { eyeLibraryRepository.listGroups() }.getOrDefault(emptyList())
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        eyeLibraryGroups = all,
                        statusMessage = "已存入眼珠库「${saved.name}」（共 ${saved.items.size} 款，独立持久化保存）"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "存入眼珠库失败：${err.message}") }
            }
        }
    }

    fun saveSingleAssetToEyeLibrary(asset: EyeAsset, customName: String? = null) {
        val groupName = customName?.trim()?.takeIf { it.isNotBlank() } ?: asset.name
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在存入眼珠库「$groupName」...") }
            runCatching {
                eyeLibraryRepository.saveGroupFromAssets(groupName, listOf(asset))
            }.onSuccess { saved ->
                val all = runCatching { eyeLibraryRepository.listGroups() }.getOrDefault(emptyList())
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        eyeLibraryGroups = all,
                        statusMessage = "已将「${asset.name}」存入眼珠库「${saved.name}」"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "存入眼珠库失败：${err.message}") }
            }
        }
    }

    fun renameEyeLibraryGroup(libraryGroupId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val ok = runCatching { eyeLibraryRepository.renameGroup(libraryGroupId, clean) }.getOrDefault(false)
            val all = runCatching { eyeLibraryRepository.listGroups() }.getOrDefault(_uiState.value.eyeLibraryGroups)
            _uiState.update {
                it.copy(
                    eyeLibraryGroups = all,
                    statusMessage = if (ok) "眼珠库分组已改名为「$clean」" else "改名失败"
                )
            }
        }
    }

    fun deleteEyeLibraryGroup(libraryGroupId: String) {
        viewModelScope.launch {
            runCatching { eyeLibraryRepository.deleteGroup(libraryGroupId) }
            val all = runCatching { eyeLibraryRepository.listGroups() }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    eyeLibraryGroups = all,
                    statusMessage = "已从眼珠库删除该分组"
                )
            }
        }
    }

    fun deleteEyeLibraryItem(libraryGroupId: String, itemId: String) {
        viewModelScope.launch {
            runCatching { eyeLibraryRepository.deleteItemFromGroup(libraryGroupId, itemId) }
            val all = runCatching { eyeLibraryRepository.listGroups() }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    eyeLibraryGroups = all,
                    statusMessage = "已从眼珠库移除该款眼珠"
                )
            }
        }
    }

    fun importFromEyeLibrary(group: EyeLibraryGroup, itemIds: Set<String>? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, showEyeLibrarySheet = false, statusMessage = "正在从眼珠库导入「${group.name}」...") }
            runCatching {
                val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
                val newImportGroupId = "igrp_${UUID.randomUUID().toString().take(8)}"
                val materialized = eyeLibraryRepository.materializeAssetsIntoProject(
                    group = group,
                    itemIds = itemIds,
                    targetProjectAssetDir = assetDir,
                    assignedImportGroupId = newImportGroupId,
                    assignedImportGroupName = group.name
                )
                if (materialized.isEmpty()) error("眼珠库中未找到可用素材文件")
                val baseIdx = _uiState.value.assets.size
                materialized.mapIndexed { idx, a -> a.copy(code = "#%02d".format(baseIdx + idx + 1)) }
            }.onSuccess { imported ->
                _uiState.update { state ->
                    pushUndoSnapshot(state)
                    val newAssets = state.assets + imported
                    val effectiveCfg = if (!state.hasManualFillStrategyOverride) {
                        state.config.copy(fillStrategy = FillStrategy.AUTO_FILL_SINGLE)
                    } else state.config
                    val anchorId = imported.last().id
                    val newPlan = printEngine.generatePlan(newAssets, effectiveCfg, anchorId)
                    val newShowcase = showcaseEngine.generateShowcase(newAssets, effectiveCfg)
                    state.copy(
                        isBusy = false,
                        assets = newAssets,
                        config = effectiveCfg,
                        selectedAssetId = anchorId,
                        plan = newPlan,
                        showcasePlan = newShowcase,
                        currentPageIndex = 0,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                        layoutPulseNonce = state.layoutPulseNonce + 1,
                        statusMessage = "已从眼珠库导入「${group.name}」${imported.size} 款（共 ${newPlan.statistics.totalActiveItems} 颗）"
                    )
                }
                flushProjectSaveNow()
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "从眼珠库导入失败：${err.message}") }
            }
        }
    }

    fun importImageUrisDirectlyToEyeLibrary(uris: List<Uri>, customGroupName: String? = null) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在直接导入 ${uris.size} 张图片到眼珠库...") }
            val tempDir = File(appContext.cacheDir, "eye_lib_staging_${UUID.randomUUID().toString().take(8)}").apply { mkdirs() }
            runCatching {
                val staged = mutableListOf<EyeAsset>()
                val firstBase = resolveFileName(uris.first()).substringBeforeLast('.').take(16).ifBlank { "眼珠库素材" }
                val groupName = customGroupName?.trim()?.takeIf { it.isNotBlank() }
                    ?: if (uris.size > 1) "$firstBase 等${uris.size}款" else firstBase
                uris.forEachIndexed { idx, uri ->
                    val fileName = resolveFileName(uri)
                    if (fileName.endsWith(".psd", ignoreCase = true) || fileName.endsWith(".psb", ignoreCase = true)) {
                        return@forEachIndexed
                    }
                    val detectedDpi = withContext(Dispatchers.IO) {
                        ImageMetadataHelper.readPhysicalDpi(appContext, uri)?.second?.toFloat() ?: 0f
                    }
                    val bmp = ImageImportHelper.decodeUri(appContext, uri, maxDimension = 3200)
                    val outFile = File(tempDir, "stage_$idx.png")
                    val metrics = measureSaveBitmap(bmp, outFile, trimTransparent = true)
                    bmp.recycle()
                    staged += EyeMetrics.applyCalibratedVerticalDiameter(
                        EyeAsset(
                            id = "stg_$idx",
                            name = fileName.substringBeforeLast('.').take(18),
                            code = "#%02d".format(idx + 1),
                            sourceType = EyeSourceType.IMAGE,
                            localBitmapPath = outFile.absolutePath,
                            originalWidthPx = metrics.widthPx,
                            originalHeightPx = metrics.heightPx,
                            verticalContentRatio = metrics.verticalContentRatio,
                            sourceDpi = detectedDpi
                        ),
                        14f
                    )
                }
                if (staged.isEmpty()) error("请选择 PNG/JPG/WebP 图片文件（PSD 请先在工作台拆解后再一键存入眼珠库）")
                eyeLibraryRepository.saveGroupFromAssets(groupName, staged)
            }.onSuccess { saved ->
                val all = runCatching { eyeLibraryRepository.listGroups() }.getOrDefault(emptyList())
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        eyeLibraryGroups = all,
                        statusMessage = "已导入 ${saved.items.size} 款到眼珠库「${saved.name}」"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "导入眼珠库失败：${err.message}") }
            }
            withContext(Dispatchers.IO) { runCatching { tempDir.deleteRecursively() } }
        }
    }

    fun saveExportToSystemLibrary(feedback: ExportResultFeedback) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, exportErrorMessage = null) }
            exportCoordinator.saveExportToSystemLibrary(feedback)
                .onSuccess { savedLocation ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            lastExport = null,
                            exportErrorMessage = null,
                            statusMessage = "已保存到 $savedLocation"
                        )
                    }
                }
                .onFailure { err ->
                    val reason = formatExportFailureReason(err)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            exportErrorMessage = "保存到系统目录失败：$reason",
                            statusMessage = "保存到系统目录失败：$reason"
                        )
                    }
                }
        }
    }

    fun saveExportToCustomUri(feedback: ExportResultFeedback, targetUri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, exportErrorMessage = null) }
            exportCoordinator.saveExportToCustomUri(feedback, targetUri)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            lastExport = null,
                            exportErrorMessage = null,
                            statusMessage = "已导出到本地选定位置：${feedback.file.name}"
                        )
                    }
                }
                .onFailure { err ->
                    val reason = formatExportFailureReason(err)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            exportErrorMessage = "导出至所选路径失败：$reason",
                            statusMessage = "导出至所选路径失败：$reason"
                        )
                    }
                }
        }
    }

    fun reportShareFailure(err: Throwable) {
        val diag = AppRuntimeDiagnostics.recordExportFailure(
            stage = "调用系统分享",
            detail = "intent=ACTION_SEND",
            throwable = err
        )
        val reason = formatExportFailureReason(err).ifBlank { diag.plainReason }
        _uiState.update {
            it.copy(
                exportErrorMessage = "调起分享失败：$reason\n\n建议：${diag.suggestion}",
                statusMessage = "调起分享失败：$reason"
            )
        }
    }

    fun prepareErrorLogTextFile(): File = exportCoordinator.prepareErrorLogTextFile()

    fun copyErrorLogToClipboard() {
        exportCoordinator.copyErrorLogToClipboard()
            .onSuccess {
                _uiState.update {
                    it.copy(statusMessage = "已复制纯文本运行/错误日志到剪贴板（不含任何图片数据）")
                }
            }
            .onFailure { err ->
                _uiState.update {
                    it.copy(statusMessage = "复制日志失败：${err.message ?: err.javaClass.simpleName}")
                }
            }
    }

    fun saveErrorLogToDownloads() {
        viewModelScope.launch {
            exportCoordinator.saveErrorLogToDownloads()
                .onSuccess { savedLoc ->
                    _uiState.update {
                        it.copy(statusMessage = "已保存纯文本错误日志到 $savedLoc（不含任何图片数据）")
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusMessage = "保存错误日志失败：${formatExportFailureReason(err)}")
                    }
                }
        }
    }

    private fun buildSystemMemorySummary(): String? =
        WorkspaceErrorFormatter.buildSystemMemorySummary(appContext)

    fun setCustomWatermarkImage(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val bmp = ImageImportHelper.decodeUri(appContext, uri, maxDimension = 1024)
                val wmDir = File(appContext.filesDir, "watermarks").apply { mkdirs() }
                val wmFile = File(wmDir, "custom_wm_${System.currentTimeMillis()}.png")
                withContext(Dispatchers.IO) {
                    ImageImportHelper.saveBitmapAsPng(bmp, wmFile)
                }
                bmp.recycle()
                wmFile.absolutePath
            }.onSuccess { path ->
                updateConfig { cfg ->
                    cfg.copy(
                        showcaseConfig = cfg.showcaseConfig.copy(
                            watermarkEnabled = true,
                            watermarkCustomImagePath = path
                        )
                    )
                }
                _uiState.update { it.copy(statusMessage = "已添加自定义图片/Logo水印") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = "水印图片读取失败: ${err.message}") }
            }
        }
    }

    fun clearCustomWatermarkImage() {
        updateConfig { cfg ->
            cfg.copy(showcaseConfig = cfg.showcaseConfig.copy(watermarkCustomImagePath = null))
        }
    }

    fun triggerSystemPrint(activityContext: Context) {
        val state = _uiState.value
        SheetExporter.printWithSystemManager(
            activityContext = activityContext,
            jobName = "${state.projectName}_Print",
            plan = state.plan,
            assetsById = state.assets.associateBy { it.id },
            config = state.config
        )
    }

    fun saveCurrentProject(name: String? = null) {
        viewModelScope.launch {
            val state = _uiState.value
            val finalName = name?.takeIf { it.isNotBlank() } ?: state.projectName
            val proj = IrisProject(
                id = state.projectId,
                name = finalName,
                createdAtEpochMs = System.currentTimeMillis(),
                updatedAtEpochMs = System.currentTimeMillis(),
                config = state.config,
                assets = state.assets,
                plan = state.plan
            )
            projectRepository.saveProject(proj)
            _uiState.update { it.copy(projectName = finalName, statusMessage = "工程已保存：$finalName") }
        }
    }

    fun loadProject(project: IrisProject) {
        _uiState.update {
            it.copy(
                projectId = project.id,
                projectName = project.name,
                config = project.config,
                assets = project.assets,
                selectedAssetId = project.assets.firstOrNull()?.id,
                plan = project.plan,
                showcasePlan = showcaseEngine.generateShowcase(project.assets, project.config),
                currentPageIndex = 0,
                layoutPulseNonce = it.layoutPulseNonce + 1,
                statusMessage = "已载入工程：${project.name}"
            )
        }
    }

    fun saveCurrentAsPreset(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val template = LayoutPresetTemplate(
                id = "preset_${UUID.randomUUID().toString().take(8)}",
                name = name.trim(),
                description = "${_uiState.value.config.paperPresetId.uppercase()} · ${_uiState.value.config.arrangementMode.displayName}",
                createdAtEpochMs = System.currentTimeMillis(),
                config = _uiState.value.config
            )
            projectRepository.savePreset(template)
            val updated = projectRepository.listPresets()
            _uiState.update { it.copy(savedPresets = updated, statusMessage = "已保存预设：${template.name}") }
        }
    }

    fun applyPreset(template: LayoutPresetTemplate) {
        updateConfig(manualStrategyChanged = true) { template.config }
        _uiState.update {
            it.copy(
                layoutPulseNonce = it.layoutPulseNonce + 1,
                statusMessage = "已套用预设：${template.name}"
            )
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun clearExportFeedback() {
        _uiState.update { it.copy(lastExport = null) }
    }

    fun clearExportError() {
        _uiState.update { it.copy(exportErrorMessage = null) }
    }

    private fun formatExportFailureReason(err: Throwable): String =
        WorkspaceErrorFormatter.formatExportFailureReason(err)

    fun updateTryOnConfig(transform: (TryOnConfig) -> TryOnConfig) {
        _uiState.update { state ->
            state.copy(tryOnConfig = transform(state.tryOnConfig))
        }
    }

    fun prepareAssetForTryOn(assetId: String?) {
        _uiState.update { state ->
            val target = state.assets.firstOrNull { it.id == assetId }
                ?: state.assets.firstOrNull { it.id == state.selectedAssetId }
                ?: state.assets.firstOrNull()
            val refraction = if (state.config.opticalCompensation.enabled) {
                state.config.opticalCompensation.magnificationFactor
            } else {
                state.tryOnConfig.domeRefractionFactor
            }
            if (target == null) {
                state.copy(tryOnConfig = state.tryOnConfig.copy(domeRefractionFactor = refraction))
            } else {
                state.copy(
                    selectedAssetId = target.id,
                    tryOnConfig = state.tryOnConfig.copy(
                        previewDiameterMm = target.nominalDiameterMm,
                        previewIrisRatio = target.irisRatio,
                        domeRefractionFactor = refraction
                    )
                )
            }
        }
    }

    fun applyTryOnParametersToWorkspace(applyToAll: Boolean) {
        _uiState.update { state ->
            val tryOn = state.tryOnConfig
            val targetId = state.selectedAssetId ?: state.assets.firstOrNull()?.id
            if (state.assets.isEmpty()) {
                return@update state.copy(statusMessage = "请先在工作台导入至少 1 款眼珠素材")
            }
            val updatedAssets = state.assets.map { asset ->
                if (applyToAll || asset.id == targetId) {
                    EyeMetrics.applyCalibratedVerticalDiameter(
                        asset.copy(irisRatio = tryOn.previewIrisRatio),
                        tryOn.previewDiameterMm
                    )
                } else {
                    asset
                }
            }
            val newPlan = printEngine.generatePlan(updatedAssets, state.config, targetId)
            val newShowcase = showcaseEngine.generateShowcase(updatedAssets, state.config)
            val scopeLabel = if (applyToAll) "全部 ${updatedAssets.size} 款" else "当前眼珠"
            state.copy(
                assets = updatedAssets,
                plan = newPlan,
                showcasePlan = newShowcase,
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已将试戴参数（眼径 ${"%.1f".format(tryOn.previewDiameterMm)}mm · 虹膜 ${(tryOn.previewIrisRatio * 100).toInt()}%）同步至${scopeLabel}"
            )
        }
        flushProjectSaveNow()
    }

    fun importDollHeadPhoto(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在裁切正脸并进行高清精抠（多轮边缘精修 + 亚像素柔边）...") }
            runCatching {
                val headDir = projectRepository.getDollHeadDir()
                val fileName = resolveFileName(uri).substringBeforeLast('.').ifBlank { "娃头" }.take(14)
                val id = "head_${UUID.randomUUID().toString().take(8)}"
                val photoFile = File(headDir, "$id.png")
                val rawBmp = ImageImportHelper.decodeUri(appContext, uri, maxDimension = 2048)

                val fullRes = DollHeadAiDetector.detectCropAndCutoutDollHead(
                    rawHeadBitmap = rawBmp,
                    expandRatio = 0.0f,
                    featherRatio = 0.04f
                )
                withContext(Dispatchers.IO) {
                    ImageImportHelper.saveBitmapAsPng(fullRes.croppedHeadBitmap, photoFile)
                    if (fullRes.croppedHeadBitmap !== rawBmp && !fullRes.croppedHeadBitmap.isRecycled) {
                        fullRes.croppedHeadBitmap.recycle()
                    }
                    if (!rawBmp.isRecycled) rawBmp.recycle()
                }

                val maskFilePath: String?
                val dispBmp = fullRes.displayMaskBitmap
                if (dispBmp != null) {
                    val maskFile = File(headDir, "mask_$id.png")
                    withContext(Dispatchers.IO) {
                        ImageImportHelper.saveBitmapAsPng(dispBmp, maskFile)
                        if (!dispBmp.isRecycled) dispBmp.recycle()
                    }
                    maskFilePath = maskFile.absolutePath
                } else {
                    maskFilePath = null
                }

                val baseMaskFilePath: String?
                val baseBmp = fullRes.baseExactMaskBitmap
                if (baseBmp != null) {
                    val baseMaskFile = File(headDir, "base_mask_$id.png")
                    withContext(Dispatchers.IO) {
                        ImageImportHelper.saveBitmapAsPng(baseBmp, baseMaskFile)
                        if (!baseBmp.isRecycled) baseBmp.recycle()
                    }
                    baseMaskFilePath = baseMaskFile.absolutePath
                } else {
                    baseMaskFilePath = null
                }

                val preset = _uiState.value.tryOnConfig.builtinHeadPreset
                val profile = SavedDollHeadProfile(
                    id = id,
                    name = fileName,
                    photoPath = photoFile.absolutePath,
                    brushMaskPath = maskFilePath,
                    baseAiMaskPath = baseMaskFilePath,
                    useAnchorBoxes = false,
                    hasDetectedLeftSocket = fullRes.leftSocket != null,
                    hasDetectedRightSocket = fullRes.rightSocket != null,
                    leftSocket = fullRes.leftSocket ?: preset.leftBox,
                    rightSocket = fullRes.rightSocket ?: preset.rightBox,
                    leftEyeContour = fullRes.leftContour,
                    rightEyeContour = fullRes.rightContour,
                    socketExpandRatio = 0.0f,
                    socketFeatherRatio = 0.04f,
                    autoDetectMethod = fullRes.method,
                    referenceInterpupillaryMm = preset.interpupillaryMm
                )
                val nextProfiles = listOf(profile) + _uiState.value.savedDollHeads
                projectRepository.saveDollHeads(nextProfiles)
                Triple(nextProfiles, profile, fullRes.wasAutoCropped)
            }.onSuccess { (nextProfiles, created, wasCropped) ->
                val detectedAny = created.hasDetectedLeftSocket || created.hasDetectedRightSocket
                val methodLabel = when (created.autoDetectMethod) {
                    "AI_EXACT" -> "AI 像素级眼眶贴合"
                    "CV_EXACT" -> "视觉像素级眼眶贴合"
                    "AI_CONTOUR" -> "AI 人脸眼廓识别"
                    "CV_SYMMETRY" -> "对称轮廓视觉识别"
                    else -> ""
                }
                val cropPrefix = if (wasCropped) "已自动裁切放大正面娃头 · " else ""
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        savedDollHeads = nextProfiles,
                        tryOnMaskVersion = state.tryOnMaskVersion + 1,
                        tryOnConfig = state.tryOnConfig.copy(
                            subMode = TryOnSubMode.DOLL_HEAD_TRY_ON,
                            activeCustomHeadId = created.id,
                            cutoutToolMode = if (detectedAny) SocketCutoutToolMode.ADJUST_EYES else SocketCutoutToolMode.SMART_BRUSH,
                            gazeX = 0f,
                            gazeY = 0f,
                            eyeScaleMultiplier = 1f,
                            leftEyeOffsetX = 0f,
                            leftEyeOffsetY = 0f,
                            rightEyeOffsetX = 0f,
                            rightEyeOffsetY = 0f,
                            leftEyeScale = 1f,
                            rightEyeScale = 1f
                        ),
                        statusMessage = if (detectedAny) {
                            "${cropPrefix}已通过${methodLabel}抠出「${created.name}」眼眶并嵌入头内"
                        } else {
                            "${cropPrefix}已导入「${created.name}」（未检测到正面双眼），请用「涂抹自动识别」轻涂眼眶松手自动抠出"
                        }
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "导入娃头照片失败: ${err.message}") }
            }
        }
    }

    fun runAiAutoDetectOnActiveHead() {
        val activeId = _uiState.value.tryOnConfig.activeCustomHeadId ?: return
        val profile = _uiState.value.savedDollHeads.firstOrNull { it.id == activeId } ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在裁切正脸并进行高清精抠（多轮边缘精修 + 亚像素柔边）...") }
            runCatching {
                val headBmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(profile.photoPath) }
                    ?: error("无法读取已保存的娃头照片")
                val fullRes = DollHeadAiDetector.detectCropAndCutoutDollHead(
                    rawHeadBitmap = headBmp,
                    expandRatio = 0.0f,
                    featherRatio = 0.04f
                )
                withContext(Dispatchers.IO) {
                    if (fullRes.wasAutoCropped) {
                        ImageImportHelper.saveBitmapAsPng(fullRes.croppedHeadBitmap, File(profile.photoPath))
                    }
                    if (fullRes.croppedHeadBitmap !== headBmp && !fullRes.croppedHeadBitmap.isRecycled) {
                        fullRes.croppedHeadBitmap.recycle()
                    }
                    if (!headBmp.isRecycled) headBmp.recycle()
                }

                val dispBmp = fullRes.displayMaskBitmap
                if (dispBmp == null) {
                    return@runCatching Triple<List<SavedDollHeadProfile>?, String, Boolean>(null, "", fullRes.wasAutoCropped)
                }

                val headDir = projectRepository.getDollHeadDir()
                val maskFile = File(headDir, "mask_$activeId.png")
                withContext(Dispatchers.IO) {
                    ImageImportHelper.saveBitmapAsPng(dispBmp, maskFile)
                    if (!dispBmp.isRecycled) dispBmp.recycle()
                }

                val baseMaskFilePath: String?
                val baseBmp = fullRes.baseExactMaskBitmap
                if (baseBmp != null) {
                    val baseMaskFile = File(headDir, "base_mask_$activeId.png")
                    withContext(Dispatchers.IO) {
                        ImageImportHelper.saveBitmapAsPng(baseBmp, baseMaskFile)
                        if (!baseBmp.isRecycled) baseBmp.recycle()
                    }
                    baseMaskFilePath = baseMaskFile.absolutePath
                } else {
                    baseMaskFilePath = null
                }

                val updated = _uiState.value.savedDollHeads.map { p ->
                    if (p.id == activeId) {
                        p.copy(
                            brushMaskPath = maskFile.absolutePath,
                            baseAiMaskPath = baseMaskFilePath,
                            useAnchorBoxes = false,
                            hasDetectedLeftSocket = fullRes.leftSocket != null,
                            hasDetectedRightSocket = fullRes.rightSocket != null,
                            leftSocket = fullRes.leftSocket ?: p.leftSocket,
                            rightSocket = fullRes.rightSocket ?: p.rightSocket,
                            leftEyeContour = fullRes.leftContour,
                            rightEyeContour = fullRes.rightContour,
                            socketExpandRatio = 0.0f,
                            socketFeatherRatio = 0.04f,
                            autoDetectMethod = fullRes.method
                        )
                    } else {
                        p
                    }
                }
                projectRepository.saveDollHeads(updated)
                Triple<List<SavedDollHeadProfile>?, String, Boolean>(updated, fullRes.method, fullRes.wasAutoCropped)
            }.onSuccess { (updated, method, wasCropped) ->
                if (updated == null) {
                    _uiState.update { state ->
                        state.copy(
                            isBusy = false,
                            tryOnMaskVersion = state.tryOnMaskVersion + (if (wasCropped) 1 else 0),
                            tryOnConfig = state.tryOnConfig.copy(cutoutToolMode = SocketCutoutToolMode.SMART_BRUSH),
                            statusMessage = "未检测到标准正面双眼，请使用「涂抹自动识别」在眼眶轻涂一笔自动抠出"
                        )
                    }
                } else {
                    val methodLabel = when (method) {
                        "AI_EXACT" -> "AI 像素级眼眶贴合"
                        "CV_EXACT" -> "视觉像素级眼眶贴合"
                        "AI_CONTOUR" -> "AI 人脸眼廓识别"
                        else -> "对称轮廓视觉识别"
                    }
                    val cropPrefix = if (wasCropped) "已自动放大正面娃头 · " else ""
                    _uiState.update { state ->
                        state.copy(
                            isBusy = false,
                            savedDollHeads = updated,
                            tryOnMaskVersion = state.tryOnMaskVersion + 1,
                            tryOnConfig = state.tryOnConfig.copy(cutoutToolMode = SocketCutoutToolMode.ADJUST_EYES),
                            statusMessage = "${cropPrefix}已通过${methodLabel}重新抠出双眼眼眶，眼珠已嵌入娃头内"
                        )
                    }
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "AI 自动识别失败: ${err.message}") }
            }
        }
    }

    fun updateActiveDollHeadContourAdjust(
        expandRatio: Float,
        featherRatio: Float,
        newMaskBmp: Bitmap?,
        detected: DollHeadSocketAnalyzer.DetectedMaskSockets?
    ) {
        val activeId = _uiState.value.tryOnConfig.activeCustomHeadId ?: return
        val maskSnapshot = newMaskBmp?.takeIf { !it.isRecycled }?.copy(Bitmap.Config.ARGB_8888, false)
        var nextList: List<SavedDollHeadProfile>? = null
        _uiState.update { state ->
            val updated = state.savedDollHeads.map { p ->
                if (p.id == activeId) {
                    p.copy(
                        socketExpandRatio = expandRatio,
                        socketFeatherRatio = featherRatio,
                        hasDetectedLeftSocket = detected?.left != null || p.hasDetectedLeftSocket,
                        hasDetectedRightSocket = detected?.right != null || p.hasDetectedRightSocket,
                        leftSocket = detected?.left ?: p.leftSocket,
                        rightSocket = detected?.right ?: p.rightSocket
                    )
                } else {
                    p
                }
            }
            nextList = updated
            state.copy(savedDollHeads = updated)
        }
        nextList?.let { list ->
            viewModelScope.launch {
                if (maskSnapshot != null) {
                    val headDir = projectRepository.getDollHeadDir()
                    val maskFile = File(headDir, "mask_$activeId.png")
                    withContext(Dispatchers.IO) {
                        ImageImportHelper.saveBitmapAsPng(maskSnapshot, maskFile)
                        maskSnapshot.recycle()
                    }
                    val synced = list.map { p ->
                        if (p.id == activeId) p.copy(brushMaskPath = maskFile.absolutePath) else p
                    }
                    projectRepository.saveDollHeads(synced)
                } else {
                    projectRepository.saveDollHeads(list)
                }
            }
        }
    }

    fun updateActiveDollHeadProfile(transform: (SavedDollHeadProfile) -> SavedDollHeadProfile) {
        val activeId = _uiState.value.tryOnConfig.activeCustomHeadId ?: return
        var nextList: List<SavedDollHeadProfile>? = null
        _uiState.update { state ->
            val updated = state.savedDollHeads.map { if (it.id == activeId) transform(it) else it }
            nextList = updated
            state.copy(savedDollHeads = updated)
        }
        nextList?.let { list ->
            viewModelScope.launch { projectRepository.saveDollHeads(list) }
        }
    }

    fun saveDollHeadBrushMask(headId: String, maskBmp: Bitmap) {
        val detected = DollHeadSocketAnalyzer.detectEyeSocketsFromBitmap(maskBmp)
        saveDollHeadMaskAndSockets(headId, maskBmp, detected)
    }

    fun saveDollHeadMaskAndSockets(
        headId: String,
        maskBmp: Bitmap,
        detected: DollHeadSocketAnalyzer.DetectedMaskSockets
    ) {
        val snapshotCopy = maskBmp.copy(Bitmap.Config.ARGB_8888, false)
        viewModelScope.launch {
            runCatching {
                val headDir = projectRepository.getDollHeadDir()
                val maskFile = File(headDir, "mask_$headId.png")
                withContext(Dispatchers.IO) {
                    ImageImportHelper.saveBitmapAsPng(snapshotCopy, maskFile)
                    snapshotCopy.recycle()
                }
                val updated = _uiState.value.savedDollHeads.map { p ->
                    if (p.id == headId) {
                        p.copy(
                            brushMaskPath = maskFile.absolutePath,
                            useAnchorBoxes = false,
                            hasDetectedLeftSocket = detected.left != null,
                            hasDetectedRightSocket = detected.right != null,
                            leftSocket = detected.left ?: p.leftSocket,
                            rightSocket = detected.right ?: p.rightSocket
                        )
                    } else {
                        p
                    }
                }
                projectRepository.saveDollHeads(updated)
                updated
            }.onSuccess { updated ->
                _uiState.update { it.copy(savedDollHeads = updated) }
            }
        }
    }

    fun clearDollHeadBrushMask(headId: String) {
        viewModelScope.launch {
            runCatching {
                val preset = _uiState.value.tryOnConfig.builtinHeadPreset
                val updated = _uiState.value.savedDollHeads.map { p ->
                    if (p.id == headId) {
                        p.brushMaskPath?.let { File(it).delete() }
                        p.baseAiMaskPath?.let { File(it).delete() }
                        p.copy(
                            brushMaskPath = null,
                            baseAiMaskPath = null,
                            useAnchorBoxes = false,
                            hasDetectedLeftSocket = false,
                            hasDetectedRightSocket = false,
                            leftEyeContour = emptyList(),
                            rightEyeContour = emptyList(),
                            socketExpandRatio = 0.0f,
                            socketFeatherRatio = 0.04f,
                            autoDetectMethod = "",
                            leftSocket = preset.leftBox,
                            rightSocket = preset.rightBox
                        )
                    } else p
                }
                projectRepository.saveDollHeads(updated)
                updated
            }.onSuccess { updated ->
                _uiState.update { state ->
                    state.copy(
                        savedDollHeads = updated,
                        tryOnMaskVersion = state.tryOnMaskVersion + 1,
                        tryOnConfig = state.tryOnConfig.copy(cutoutToolMode = SocketCutoutToolMode.SMART_BRUSH),
                        statusMessage = "已清空娃头眼眶遮罩，可点「自动抠眼眶」或手动涂抹"
                    )
                }
            }
        }
    }

    fun deleteSavedDollHead(headId: String) {
        viewModelScope.launch {
            val target = _uiState.value.savedDollHeads.firstOrNull { it.id == headId } ?: return@launch
            withContext(Dispatchers.IO) {
                File(target.photoPath).delete()
                target.brushMaskPath?.let { File(it).delete() }
                target.baseAiMaskPath?.let { File(it).delete() }
            }
            val next = _uiState.value.savedDollHeads.filterNot { it.id == headId }
            projectRepository.saveDollHeads(next)
            _uiState.update { state ->
                val nextActive = if (state.tryOnConfig.activeCustomHeadId == headId) null else state.tryOnConfig.activeCustomHeadId
                state.copy(
                    savedDollHeads = next,
                    tryOnConfig = state.tryOnConfig.copy(activeCustomHeadId = nextActive),
                    statusMessage = "已删除保存的娃头模板「${target.name}」"
                )
            }
        }
    }

    fun exportTryOnPreviewPng(isDarkSurface: Boolean = false) {
        val state = _uiState.value
        val tryOn = state.tryOnConfig
        val activeAsset = state.assets.firstOrNull { it.id == state.selectedAssetId } ?: state.assets.firstOrNull()
        val activeProfile = state.savedDollHeads.firstOrNull { it.id == tryOn.activeCustomHeadId }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, exportErrorMessage = null, statusMessage = "正在生成 2.5D 高清试戴效果图...") }
            AppRuntimeDiagnostics.beginOperation(
                "EXPORT_TRYON_PNG",
                "subMode=${tryOn.subMode.name}, hasAsset=${activeAsset != null}, hasProfile=${activeProfile != null}"
            )
            runCatching {
                withContext(Dispatchers.IO) {
                    var leftBmp: Bitmap? = null
                    var rightBmp: Bitmap? = null
                    var headBmp: Bitmap? = null
                    var maskBmp: Bitmap? = null
                    try {
                        leftBmp = activeAsset?.let { a ->
                            ImageImportHelper.decodeFileBounded(a.localBitmapPath, maxDimension = 1400)?.let { raw ->
                                val processed = EyeBitmapProcessor.processAssetBitmap(
                                    raw,
                                    a.copy(circularCrop = false),
                                    appContext,
                                    state.config.colorMode
                                )
                                if (processed !== raw) raw.recycle()
                                DollHeadSocketAnalyzer.prepareOriginalTryOnEyeBitmap(processed).also {
                                    if (it !== processed) processed.recycle()
                                }
                            }
                        }
                        rightBmp = activeAsset?.pairedRightBitmapPath?.let { rPath ->
                            ImageImportHelper.decodeFileBounded(rPath, maxDimension = 1400)?.let { raw ->
                                val processed = EyeBitmapProcessor.processAssetBitmap(
                                    raw,
                                    activeAsset.copy(circularCrop = false),
                                    appContext,
                                    state.config.colorMode
                                )
                                if (processed !== raw) raw.recycle()
                                DollHeadSocketAnalyzer.prepareOriginalTryOnEyeBitmap(processed).also {
                                    if (it !== processed) processed.recycle()
                                }
                            }
                        }
                        headBmp = activeProfile?.photoPath?.let { ImageImportHelper.decodeFileBounded(it, maxDimension = 1600) }
                        maskBmp = activeProfile?.brushMaskPath?.let { ImageImportHelper.decodeFileBounded(it, maxDimension = 1280) }

                        val resolutions = listOf(2000 to 1500, 1440 to 1080, 1024 to 768)
                        var exported: File? = null
                        var actualSize = 2000 to 1500
                        var lastMemErr: Throwable? = null

                        for ((outW, outH) in resolutions) {
                            var outBmp: Bitmap? = null
                            try {
                                outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                                val canvas = Canvas(outBmp)
                                val bounds = RectF(0f, 0f, outW.toFloat(), outH.toFloat())
                                if (tryOn.subMode == TryOnSubMode.BASE_AND_STEM) {
                                    TryOnStudioRenderer.drawBaseAndStemAssemblyCanvas(
                                        canvas = canvas,
                                        bounds = bounds,
                                        config = tryOn,
                                        leftEyeBitmap = leftBmp,
                                        rightEyeBitmap = rightBmp,
                                        isDarkSurface = isDarkSurface
                                    )
                                } else {
                                    TryOnStudioRenderer.drawDollHeadTryOnCanvas(
                                        canvas = canvas,
                                        bounds = bounds,
                                        config = tryOn,
                                        activeProfile = activeProfile,
                                        customHeadBitmap = headBmp,
                                        customBrushMaskBitmap = maskBmp,
                                        leftEyeBitmap = leftBmp,
                                        rightEyeBitmap = rightBmp,
                                        showInteractiveGuides = false,
                                        isDarkSurface = isDarkSurface
                                    )
                                }
                                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                                val target = File(outDir, "LumiIris_TryOn_${System.currentTimeMillis()}.png")
                                ImageImportHelper.saveBitmapAsPng(outBmp, target)
                                exported = target
                                actualSize = outW to outH
                                break
                            } catch (t: Throwable) {
                                val isMem = t is OutOfMemoryError || (t.message?.contains("allocate", ignoreCase = true) == true)
                                if (!isMem) throw t
                                lastMemErr = t
                                System.gc()
                            } finally {
                                if (outBmp != null && !outBmp.isRecycled) outBmp.recycle()
                            }
                        }
                        val finalFile = exported ?: throw (lastMemErr ?: IllegalStateException("试戴效果图生成失败"))
                        finalFile to actualSize
                    } finally {
                        leftBmp?.let { if (!it.isRecycled) it.recycle() }
                        rightBmp?.let { if (!it.isRecycled) it.recycle() }
                        headBmp?.let { if (!it.isRecycled) it.recycle() }
                        maskBmp?.let { if (!it.isRecycled) it.recycle() }
                    }
                }
            }.onSuccess { (file, sizePair) ->
                val (wPx, hPx) = sizePair
                AppRuntimeDiagnostics.endOperationSuccess(
                    "EXPORT_TRYON_PNG",
                    "size=${wPx}x${hPx}, bytes=${file.length()}"
                )
                val downgraded = wPx < 2000
                val note = if (downgraded) "因设备可用内存受限，已自动降至 ${wPx}×${hPx}px 完成导出。" else null
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = null,
                        lastExport = ExportResultFeedback("2.5D 试戴高清效果图已就绪 (${wPx}×${hPx})", file, "image/png", note = note),
                        statusMessage = note ?: "已生成 2.5D 试戴效果图（点击弹窗可存入系统相册或分享）"
                    )
                }
            }.onFailure { err ->
                val diag = AppRuntimeDiagnostics.recordExportFailure(
                    stage = "导出 2.5D 试戴效果图",
                    detail = "subMode=${tryOn.subMode.name}",
                    throwable = err
                )
                val reason = formatExportFailureReason(err).ifBlank { diag.plainReason }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        exportErrorMessage = "试戴效果图导出失败：$reason\n\n排查建议：${diag.suggestion}",
                        statusMessage = "试戴效果图导出失败：$reason"
                    )
                }
            }
        }
    }

    private fun addAssetAndRelayout(newAsset: EyeAsset) {
        _uiState.update { state ->
            pushUndoSnapshot(state)
            val newAssets = state.assets + newAsset
            // Always fill whole page by default unless user explicitly chooses manual counts
            val effectiveStrategy = if (state.hasManualFillStrategyOverride) {
                state.config.fillStrategy
            } else {
                FillStrategy.AUTO_FILL_SINGLE
            }
            val effectiveCfg = state.config.copy(fillStrategy = effectiveStrategy)
            val newPlan = printEngine.generatePlan(newAssets, effectiveCfg, newAsset.id)
            val newShowcase = showcaseEngine.generateShowcase(newAssets, effectiveCfg)
            state.copy(
                assets = newAssets,
                config = effectiveCfg,
                selectedAssetId = newAsset.id,
                plan = newPlan,
                showcasePlan = newShowcase,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    private fun defaultImportVerticalMm(): Float {
        return _uiState.value.assets.firstOrNull()?.nominalDiameterMm ?: 14f
    }

    private suspend fun measureSaveBitmap(
        bmp: Bitmap,
        destFile: File,
        trimTransparent: Boolean
    ): ExistingArtworkMeasurement = withContext(Dispatchers.IO) {
        val measured = ImageImportHelper.measureAndTrimArtwork(bmp, trimTransparent = trimTransparent)
        ImageImportHelper.saveBitmapAsPng(measured.bitmap, destFile)
        val out = ExistingArtworkMeasurement(
            widthPx = measured.widthPx,
            heightPx = measured.heightPx,
            verticalContentRatio = measured.verticalContentRatio
        )
        if (measured.shouldRecycle && !measured.bitmap.isRecycled) {
            measured.bitmap.recycle()
        }
        out
    }

    private suspend fun trimAndSaveCandidate(
        cropBmp: Bitmap,
        cropFile: File,
        index: Int,
        trimTransparent: Boolean,
        isRecommended: Boolean,
        isPairRepresentative: Boolean
    ): DetectedEyeCandidate {
        val measured = ImageImportHelper.measureAndTrimArtwork(cropBmp, trimTransparent = trimTransparent)
        ImageImportHelper.saveBitmapAsPng(measured.bitmap, cropFile)
        if (measured.shouldRecycle && !measured.bitmap.isRecycled) {
            measured.bitmap.recycle()
        }
        cropBmp.recycle()
        return DetectedEyeCandidate(
            index = index,
            cropFile = cropFile,
            widthPx = measured.widthPx,
            heightPx = measured.heightPx,
            verticalContentRatio = measured.verticalContentRatio,
            isRecommended = isRecommended,
            isPairRepresentative = isPairRepresentative
        )
    }

    private fun resolveFileName(uri: Uri): String {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx) ?: "eye_${System.currentTimeMillis()}.png"
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "eye_${System.currentTimeMillis()}.png"
    }
}
