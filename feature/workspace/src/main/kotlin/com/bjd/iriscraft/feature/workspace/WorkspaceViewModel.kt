package com.bjd.iriscraft.feature.workspace

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bjd.iriscraft.core.image.EyeBitmapProcessor
import com.bjd.iriscraft.core.image.ImageImportHelper
import com.bjd.iriscraft.core.image.SheetExporter
import com.bjd.iriscraft.core.layout.DefaultPrintLayoutEngine
import com.bjd.iriscraft.core.layout.DefaultShowcaseLayoutEngine
import com.bjd.iriscraft.core.layout.PrintLayoutEngine
import com.bjd.iriscraft.core.layout.ShowcaseLayoutEngine
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeSourceType
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.IrisProject
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPresetTemplate
import com.bjd.iriscraft.core.model.LayoutUnitMode
import com.bjd.iriscraft.core.model.MultiColorOrderMode
import com.bjd.iriscraft.core.model.PsdLayerNode
import com.bjd.iriscraft.core.model.WorkMode
import com.bjd.iriscraft.core.project.ProjectRepository
import com.bjd.iriscraft.core.psd.EyeSheetTopology
import com.bjd.iriscraft.core.psd.PsdAndroidDecoder
import com.bjd.iriscraft.core.psd.PsdColorVariantsAnalysis
import com.bjd.iriscraft.core.psd.PsdLayerClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

class WorkspaceViewModel(
    private val appContext: Context,
    private val projectRepository: ProjectRepository,
    private val printEngine: PrintLayoutEngine = DefaultPrintLayoutEngine(),
    private val showcaseEngine: ShowcaseLayoutEngine = DefaultShowcaseLayoutEngine(),
    private val psdDecoder: PsdAndroidDecoder = PsdAndroidDecoder()
) : ViewModel() {

    private val _uiState = MutableStateFlow(WorkspaceUiState())
    val uiState: StateFlow<WorkspaceUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val presets = projectRepository.listPresets()
            val existing = projectRepository.listProjects().firstOrNull()
            if (existing != null) {
                val restoredPlan = if (existing.plan.pages.isEmpty() && existing.assets.isNotEmpty()) {
                    printEngine.generatePlan(existing.assets, existing.config, existing.assets.firstOrNull()?.id)
                } else {
                    existing.plan
                }
                _uiState.update {
                    it.copy(
                        projectId = existing.id,
                        projectName = existing.name,
                        config = existing.config,
                        assets = existing.assets,
                        selectedAssetId = existing.assets.firstOrNull()?.id,
                        plan = restoredPlan,
                        showcasePlan = showcaseEngine.generateShowcase(existing.assets, existing.config),
                        savedPresets = presets
                    )
                }
            } else {
                _uiState.update { it.copy(savedPresets = presets) }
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
            val newPlan = printEngine.generatePlan(state.assets, newCfg, state.selectedAssetId)
            val showcaseChanged = newCfg.workMode == WorkMode.SHOWCASE ||
                newCfg.showcaseConfig != state.config.showcaseConfig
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
                currentPageIndex = state.currentPageIndex.coerceIn(0, (newPlan.pages.size - 1).coerceAtLeast(0))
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
            state.copy(
                plan = printEngine.deleteItem(state.plan, instanceId),
                selectedPlacedInstanceId = null
            )
        }
    }

    fun replacePlacedItemWithSelectedAsset(instanceId: String) {
        val state = _uiState.value
        val targetAsset = state.assets.firstOrNull { it.id == state.selectedAssetId } ?: return
        _uiState.update {
            it.copy(
                plan = printEngine.replaceItemAsset(it.plan, instanceId, targetAsset, it.config),
                statusMessage = "已替换为：${targetAsset.name}"
            )
        }
    }

    fun updateAsset(assetId: String, transform: (EyeAsset) -> EyeAsset) {
        _uiState.update { state ->
            val newAssets = state.assets.map { if (it.id == assetId) transform(it) else it }
            val newPlan = printEngine.generatePlan(newAssets, state.config, state.selectedAssetId)
            val newShowcase = showcaseEngine.generateShowcase(newAssets, state.config)
            state.copy(assets = newAssets, plan = newPlan, showcasePlan = newShowcase)
        }
    }

    fun removeAsset(assetId: String) {
        _uiState.update { state ->
            val newAssets = state.assets.filterNot { it.id == assetId }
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
                statusMessage = if (newAssets.isEmpty()) "已清空眼珠素材，请重新导入" else "已移除该眼珠并重新铺满排版"
            )
        }
        flushProjectSaveNow()
    }

    fun clearAllAssets() {
        _uiState.update { state ->
            val emptyPlan = printEngine.generatePlan(emptyList(), state.config, null)
            val emptyShowcase = showcaseEngine.generateShowcase(emptyList(), state.config)
            state.copy(
                assets = emptyList(),
                selectedAssetId = null,
                selectedPlacedInstanceId = null,
                plan = emptyPlan,
                showcasePlan = emptyShowcase,
                currentPageIndex = 0,
                statusMessage = "已一键清空全部眼珠（当前纸张与尺寸参数已保留）"
            )
        }
        flushProjectSaveNow()
    }

    fun importFilesFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在解析素材...") }
            val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
            var importedCount = 0
            var lastImportedAsset: EyeAsset? = null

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
                        _uiState.update { it.copy(isBusy = false, statusMessage = "PSD 解析失败: ${err.message}") }
                    }
                } else {
                    runCatching {
                        val bmp = ImageImportHelper.decodeUri(appContext, uri, maxDimension = 2048)
                        if (uris.size == 1) {
                            val pendingSplit = tryPrepareMultiEyeSplit(
                                bmp = bmp,
                                assetDir = assetDir,
                                sourceFileName = fileName,
                                baseName = fileName.substringBeforeLast('.').take(18),
                                sourceType = EyeSourceType.IMAGE,
                                psdSourcePath = null,
                                psdLayers = emptyList()
                            )
                            if (pendingSplit != null) {
                                _uiState.update {
                                    it.copy(
                                        isBusy = false,
                                        pendingMultiEyeSplit = pendingSplit,
                                        statusMessage = pendingSplit.plan.summaryTitle
                                    )
                                }
                                return@launch
                            }
                        }

                        val id = "eye_${UUID.randomUUID().toString().take(8)}"
                        val dest = File(assetDir, "$id.png")
                        ImageImportHelper.saveBitmapAsPng(bmp, dest)
                        val w = bmp.width
                        val h = bmp.height
                        bmp.recycle()

                        val nextIndex = _uiState.value.assets.size + 1
                        val newAsset = EyeAsset(
                            id = id,
                            name = fileName.substringBeforeLast('.').take(18),
                            code = "#%02d".format(nextIndex),
                            sourceType = EyeSourceType.IMAGE,
                            localBitmapPath = dest.absolutePath,
                            originalWidthPx = w,
                            originalHeightPx = h
                        )
                        addAssetAndRelayout(newAsset)
                        lastImportedAsset = newAsset
                        importedCount++
                    }.onFailure { err ->
                        _uiState.update { it.copy(statusMessage = "图片导入失败: ${err.message}") }
                    }
                }
            }

            _uiState.update { state ->
                val showQuickConfirm = importedCount == 1 && lastImportedAsset != null
                state.copy(
                    isBusy = false,
                    pendingQuickImportAsset = if (showQuickConfirm) lastImportedAsset else null,
                    layoutPulseNonce = if (importedCount > 0) state.layoutPulseNonce + 1 else state.layoutPulseNonce,
                    statusMessage = if (importedCount > 0) "已导入 $importedCount 个素材" else state.statusMessage
                )
            }
        }
    }

    fun dismissQuickImportDialog() {
        _uiState.update { it.copy(pendingQuickImportAsset = null) }
    }

    fun confirmQuickImport(
        asset: EyeAsset,
        diameterMm: Float,
        irisRatio: Float,
        fillStrategy: FillStrategy,
        desiredCount: Int,
        unitMode: LayoutUnitMode,
        hGapMm: Float,
        vGapMm: Float
    ) {
        _uiState.update { state ->
            val updatedAssets = state.assets.map {
                if (it.id == asset.id) {
                    it.copy(
                        targetWidthMm = diameterMm,
                        targetHeightMm = diameterMm,
                        irisRatio = irisRatio,
                        desiredCount = desiredCount
                    )
                } else {
                    it
                }
            }
            val newCfg = state.config.copy(
                fillStrategy = fillStrategy,
                unitMode = unitMode,
                horizontalGapMm = hGapMm,
                verticalGapMm = vGapMm
            )
            val newPlan = printEngine.generatePlan(updatedAssets, newCfg, asset.id)
            val newShowcase = showcaseEngine.generateShowcase(updatedAssets, newCfg)
            state.copy(
                assets = updatedAssets,
                config = newCfg,
                selectedAssetId = asset.id,
                plan = newPlan,
                showcasePlan = newShowcase,
                pendingQuickImportAsset = null,
                hasManualFillStrategyOverride = (fillStrategy == FillStrategy.MIXED_BATCH),
                currentPageIndex = 0,
                layoutPulseNonce = state.layoutPulseNonce + 1,
                statusMessage = "已按 ${"%.1f".format(diameterMm)}mm 一键排好共 ${newPlan.statistics.totalActiveItems} 颗（${newPlan.statistics.pageCount} 页）"
            )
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
                    maxOutputDimension = 1600
                )
                val firstAnalysis = withContext(Dispatchers.IO) { psdDecoder.extractMultiEyeCrops(firstBmp) }

                // A2: If colorway #1 contains 2+ pairs (4+ eyes), ask user once which pair(s) to extract and batch apply to all colors!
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
                            ImageImportHelper.saveBitmapAsPng(cropBmp, cropFile)
                            val cw = cropBmp.width
                            val ch = cropBmp.height
                            cropBmp.recycle()
                            DetectedEyeCandidate(
                                index = idx,
                                cropFile = cropFile,
                                widthPx = cw,
                                heightPx = ch,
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
                var addedCount = 0

                suspend fun ingestColorBitmap(bmp: Bitmap, colorName: String, analysis: com.bjd.iriscraft.core.psd.BitmapMultiEyeAnalysis) {
                    val pairs = analysis.plan.dedupedPairGroups
                    if (pairs.isNotEmpty() && analysis.plan.regions.size >= 2) {
                        val p = pairs.first()
                        val bmpL = psdDecoder.cropRegionBitmap(bmp, analysis.plan.regions[p.first])
                        val bmpR = psdDecoder.cropRegionBitmap(bmp, analysis.plan.regions[p.second])
                        val id = "psdc_${UUID.randomUUID().toString().take(8)}"
                        val fileL = File(assetDir, "${id}_l.png")
                        val fileR = File(assetDir, "${id}_r.png")
                        withContext(Dispatchers.IO) {
                            ImageImportHelper.saveBitmapAsPng(bmpL, fileL)
                            ImageImportHelper.saveBitmapAsPng(bmpR, fileR)
                        }
                        val lw = bmpL.width; val lh = bmpL.height
                        bmpL.recycle(); bmpR.recycle()

                        val nextIdx = _uiState.value.assets.size + 1
                        addAssetAndRelayout(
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
                                originalWidthPx = lw,
                                originalHeightPx = lh
                            )
                        )
                        addedCount++
                    } else {
                        val targetBmp = if (analysis.plan.regions.size > 1) {
                            psdDecoder.cropRegionBitmap(bmp, analysis.plan.regions[0])
                        } else {
                            psdDecoder.trimTransparentToSquare(bmp)
                        }
                        val id = "psdc_${UUID.randomUUID().toString().take(8)}"
                        val outFile = File(assetDir, "$id.png")
                        withContext(Dispatchers.IO) { ImageImportHelper.saveBitmapAsPng(targetBmp, outFile) }
                        val w = targetBmp.width; val h = targetBmp.height
                        if (targetBmp !== bmp) targetBmp.recycle()

                        val nextIdx = _uiState.value.assets.size + 1
                        addAssetAndRelayout(
                            EyeAsset(
                                id = id,
                                name = "${basePrefix}_${colorName.take(10)}",
                                code = "#%02d".format(nextIdx),
                                sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                                localBitmapPath = outFile.absolutePath,
                                psdSourcePath = session.localTempPsdFile.absolutePath,
                                psdLayers = layersSnapshot,
                                psdGroupId = designGroupId,
                                originalWidthPx = w,
                                originalHeightPx = h
                            )
                        )
                        addedCount++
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
                        maxOutputDimension = 1600
                    )
                    val an = withContext(Dispatchers.IO) { psdDecoder.extractMultiEyeCrops(bmp) }
                    ingestColorBitmap(bmp, variant.name, an)
                    bmp.recycle()
                }
                null to addedCount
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
                        state.copy(
                            isBusy = false,
                            config = cfg,
                            plan = newPlan,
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
                    maxOutputDimension = 2048
                ) ?: error("PSD 未包含可用合并预览图层")
                val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
                val baseName = session.sourceFileName.substringBeforeLast('.')
                val layers = session.document.layersTopToBottom.map { it.node }

                val pendingSplit = tryPrepareMultiEyeSplit(
                    bmp = bmp,
                    assetDir = assetDir,
                    sourceFileName = session.sourceFileName,
                    baseName = baseName,
                    sourceType = EyeSourceType.PSD_COMPOSITE,
                    psdSourcePath = session.localTempPsdFile.absolutePath,
                    psdLayers = layers
                )
                if (pendingSplit != null) {
                    return@runCatching pendingSplit to null
                }

                val id = "psd_${UUID.randomUUID().toString().take(8)}"
                val outFile = File(assetDir, "$id.png")
                ImageImportHelper.saveBitmapAsPng(bmp, outFile)
                val w = bmp.width
                val h = bmp.height
                bmp.recycle()

                val nextIdx = _uiState.value.assets.size + 1
                val asset = EyeAsset(
                    id = id,
                    name = baseName,
                    code = "#%02d".format(nextIdx),
                    sourceType = EyeSourceType.PSD_COMPOSITE,
                    localBitmapPath = outFile.absolutePath,
                    psdSourcePath = session.localTempPsdFile.absolutePath,
                    psdLayers = layers,
                    originalWidthPx = w,
                    originalHeightPx = h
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
                    maxOutputDimension = 2048
                )
                val bmp = if (!includeBackground && bgIds.isEmpty() && session.document.layersTopToBottom.size <= 1) {
                    psdDecoder.stripBorderSolidBackground(rawBmp)
                } else {
                    rawBmp
                }
                val assetDir = projectRepository.getProjectAssetDir(_uiState.value.projectId)
                val baseName = "${session.sourceFileName.substringBeforeLast('.')}·图层合成"

                val pendingSplit = tryPrepareMultiEyeSplit(
                    bmp = bmp,
                    assetDir = assetDir,
                    sourceFileName = session.sourceFileName,
                    baseName = baseName,
                    sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                    psdSourcePath = session.localTempPsdFile.absolutePath,
                    psdLayers = editedNodes
                )
                if (pendingSplit != null) {
                    return@runCatching pendingSplit to null
                }

                val id = "psdl_${UUID.randomUUID().toString().take(8)}"
                val outFile = File(assetDir, "$id.png")
                ImageImportHelper.saveBitmapAsPng(bmp, outFile)
                val w = bmp.width
                val h = bmp.height
                bmp.recycle()

                val nextIdx = _uiState.value.assets.size + 1
                val asset = EyeAsset(
                    id = id,
                    name = baseName,
                    code = "#%02d".format(nextIdx),
                    sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                    localBitmapPath = outFile.absolutePath,
                    psdSourcePath = session.localTempPsdFile.absolutePath,
                    psdLayers = editedNodes,
                    originalWidthPx = w,
                    originalHeightPx = h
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
                            layoutPulseNonce = it.layoutPulseNonce + 1,
                            statusMessage = "已按选定图层流式合成并导入"
                        )
                    }
                }
            }.onFailure { err ->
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
                    maxItemDimension = 1600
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
                if (resolvedBitmaps.size >= 2) {
                    val splitPlan = psdDecoder.analyzePreSegmentedBitmaps(resolvedBitmaps.map { it.third })
                    val recSet = splitPlan.recommendedIndices.toSet()
                    val pairSet = splitPlan.pairRepresentativeIndices.toSet()
                    val candidates = withContext(Dispatchers.IO) {
                        resolvedBitmaps.mapIndexed { idx, (_, _, bmp) ->
                            val cropFile = File(assetDir, "split_${UUID.randomUUID().toString().take(8)}_$idx.png")
                            ImageImportHelper.saveBitmapAsPng(bmp, cropFile)
                            val cw = bmp.width
                            val ch = bmp.height
                            bmp.recycle()
                            DetectedEyeCandidate(
                                index = idx,
                                cropFile = cropFile,
                                widthPx = cw,
                                heightPx = ch,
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
                        plan = splitPlan,
                        candidates = candidates
                    )
                    Triple(pending, candidates.size, null)
                } else {
                    val (gid, name, bmp) = resolvedBitmaps.single()
                    val id = "psds_${UUID.randomUUID().toString().take(8)}"
                    val outFile = File(assetDir, "$id.png")
                    withContext(Dispatchers.IO) {
                        ImageImportHelper.saveBitmapAsPng(bmp, outFile)
                    }
                    val w = bmp.width
                    val h = bmp.height
                    bmp.recycle()
                    val nextIdx = _uiState.value.assets.size + 1
                    val asset = EyeAsset(
                        id = id,
                        name = name.take(20),
                        code = "#%02d".format(nextIdx),
                        sourceType = EyeSourceType.PSD_EXTRACTED_ITEM,
                        localBitmapPath = outFile.absolutePath,
                        psdSourcePath = session.localTempPsdFile.absolutePath,
                        psdGroupId = gid,
                        originalWidthPx = w,
                        originalHeightPx = h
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
                            layoutPulseNonce = it.layoutPulseNonce + 1,
                            statusMessage = if (count > 0) "已从 PSD 流式拆出眼珠并铺满整页" else "未检测到可拆分的独立可见图层"
                        )
                    }
                }
            }.onFailure { err ->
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
                _uiState.update { it.copy(pendingMultiEyeSplit = null, statusMessage = "已取消拆分导入") }
                return@launch
            }
            val nextIdx = _uiState.value.assets.size + 1
            val asset = EyeAsset(
                id = "raw_${UUID.randomUUID().toString().take(8)}",
                name = pending.sourceFileName.substringBeforeLast('.').take(18),
                code = "#%02d".format(nextIdx),
                sourceType = pending.sourceType,
                localBitmapPath = fullFile.absolutePath,
                psdSourcePath = pending.psdSourcePath,
                psdLayers = pending.psdLayers,
                psdGroupId = pending.psdGroupId,
                originalWidthPx = pending.unsplitWidthPx,
                originalHeightPx = pending.unsplitHeightPx
            )
            addAssetAndRelayout(asset)
            _uiState.update {
                it.copy(
                    pendingMultiEyeSplit = null,
                    pendingQuickImportAsset = asset,
                    layoutPulseNonce = it.layoutPulseNonce + 1,
                    statusMessage = "已保留完整原图并铺满整页"
                )
            }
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

                // Colorway 1 uses its already cropped PNGs directly; subsequent colorways reuse normalized coordinates.
                // Group buckets by pair design sequence so Design #1 and Design #2 never mix in layout!
                validPairs.forEachIndexed { seq, (lIdx, rIdx) ->
                    val lc = candByIdx[lIdx] ?: return@forEachIndexed
                    val rc = candByIdx[rIdx] ?: return@forEachIndexed
                    val suffix = if (validPairs.size > 1) "_第${seq + 1}对" else ""
                    bucketsBySeq[seq].add(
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
                            originalWidthPx = lc.widthPx,
                            originalHeightPx = lc.heightPx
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
                        maxOutputDimension = 1600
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
                            withContext(Dispatchers.IO) {
                                ImageImportHelper.saveBitmapAsPng(cropL, fileL)
                                ImageImportHelper.saveBitmapAsPng(cropR, fileR)
                            }
                            val lw = cropL.width; val lh = cropL.height
                            cropL.recycle(); cropR.recycle()
                            val suffix = if (validPairs.size > 1) "_第${seq + 1}对" else ""
                            bucketsBySeq[seq].add(
                                EyeAsset(
                                    id = id,
                                    name = "${variant.name.take(12)}$suffix",
                                    code = "#01",
                                    sourceType = EyeSourceType.PSD_LAYER_COMPOSE,
                                    localBitmapPath = fileL.absolutePath,
                                    pairedRightBitmapPath = fileR.absolutePath,
                                    psdSourcePath = pending.psdSourcePath,
                                    psdLayers = pending.psdLayers,
                                    psdGroupId = "${batchDesignPrefix}_pair_$seq",
                                    originalWidthPx = lw,
                                    originalHeightPx = lh
                                )
                            )
                        }
                    }
                    bmp.recycle()
                }

                for (bucket in bucketsBySeq) {
                    for (rawAsset in bucket) {
                        val nextIdx = _uiState.value.assets.size + 1
                        addAssetAndRelayout(rawAsset.copy(code = "#%02d".format(nextIdx)))
                    }
                }

                _uiState.update { state ->
                    val newCfg = state.config.copy(
                        unitMode = LayoutUnitMode.PAIR,
                        fillStrategy = if (state.hasManualFillStrategyOverride) state.config.fillStrategy else FillStrategy.AUTO_FILL_SINGLE
                    )
                    val newPlan = printEngine.generatePlan(state.assets, newCfg, state.selectedAssetId)
                    state.copy(
                        isBusy = false,
                        config = newCfg,
                        plan = newPlan,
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
            var lastAdded: EyeAsset? = null
            val candByIdx = pending.candidates.associateBy { it.index }

            validPairs.forEachIndexed { seq, (lIdx, rIdx) ->
                val leftCand = candByIdx[lIdx] ?: return@forEachIndexed
                val rightCand = candByIdx[rIdx] ?: return@forEachIndexed
                val nextIdx = _uiState.value.assets.size + 1
                val pairLabel = if (validPairs.size > 1) "${baseName}·第${seq + 1}对" else "${baseName}·对眼"
                val asset = EyeAsset(
                    id = "pair_${UUID.randomUUID().toString().take(8)}",
                    name = pairLabel,
                    code = "#%02d".format(nextIdx),
                    sourceType = pending.sourceType,
                    localBitmapPath = leftCand.cropFile.absolutePath,
                    pairedRightBitmapPath = rightCand.cropFile.absolutePath,
                    psdSourcePath = pending.psdSourcePath,
                    psdLayers = pending.psdLayers,
                    psdGroupId = pending.psdGroupId ?: "${splitDesignPrefix}_pair_$seq",
                    originalWidthPx = leftCand.widthPx,
                    originalHeightPx = rightCand.heightPx
                )
                addAssetAndRelayout(asset)
                lastAdded = asset
            }

            _uiState.update { state ->
                val fillStrat = if (state.hasManualFillStrategyOverride) {
                    state.config.fillStrategy
                } else {
                    FillStrategy.AUTO_FILL_SINGLE
                }
                val newCfg = state.config.copy(
                    unitMode = LayoutUnitMode.PAIR,
                    fillStrategy = fillStrat
                )
                val newPlan = printEngine.generatePlan(state.assets, newCfg, state.selectedAssetId)
                val showQuick = validPairs.size == 1 && lastAdded != null
                state.copy(
                    config = newCfg,
                    plan = newPlan,
                    pendingMultiEyeSplit = null,
                    pendingQuickImportAsset = if (showQuick) lastAdded else null,
                    layoutPulseNonce = state.layoutPulseNonce + 1,
                    statusMessage = "已按两两成对提取 ${validPairs.size} 对眼珠并铺满整页（共 ${newPlan.statistics.totalActiveItems} 颗）"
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
            var lastAdded: EyeAsset? = null
            val chosenSet = chosen.toSet()
            val chosenCandidates = pending.candidates.filter { it.index in chosenSet }

            chosenCandidates.forEachIndexed { seq, cand ->
                val nextIdx = _uiState.value.assets.size + 1
                val suffix = if (chosenCandidates.size > 1) "_#${cand.index + 1}" else ""
                val asset = EyeAsset(
                    id = "split_${UUID.randomUUID().toString().take(8)}",
                    name = "$baseName$suffix",
                    code = "#%02d".format(nextIdx),
                    sourceType = pending.sourceType,
                    localBitmapPath = cand.cropFile.absolutePath,
                    psdSourcePath = pending.psdSourcePath,
                    psdLayers = pending.psdLayers,
                    psdGroupId = pending.psdGroupId,
                    originalWidthPx = cand.widthPx,
                    originalHeightPx = cand.heightPx
                )
                addAssetAndRelayout(asset)
                lastAdded = asset
            }

            // If user extracted 1 pair [L, R] intentionally as 2 items (e.g. asymmetric heterochromia), set SINGLE unit mode so L+R isn't doubled into 4;
            // if user collapsed to 1 clean rep or 2 distinct pair reps, prefer PAIR unit mode.
            _uiState.update { state ->
                val desiredUnitMode = when {
                    chosenCandidates.size == 1 && forcePairModeIfSingle -> LayoutUnitMode.PAIR
                    chosenCandidates.size == 2 && !forcePairModeIfSingle &&
                        (pending.plan.topology == EyeSheetTopology.ONE_PAIR_ASYMMETRIC ||
                            chosen == pending.plan.pairRepresentativeIndices) -> LayoutUnitMode.SINGLE
                    else -> state.config.unitMode
                }
                val newCfg = state.config.copy(unitMode = desiredUnitMode)
                val newPlan = printEngine.generatePlan(state.assets, newCfg, state.selectedAssetId)
                val showQuick = chosenCandidates.size == 1 && lastAdded != null
                state.copy(
                    config = newCfg,
                    plan = newPlan,
                    pendingMultiEyeSplit = null,
                    pendingQuickImportAsset = if (showQuick) lastAdded else null,
                    layoutPulseNonce = state.layoutPulseNonce + 1,
                    statusMessage = "已智能切分并提取 ${chosenCandidates.size} 颗纯净眼珠（${desiredUnitMode.displayName}）"
                )
            }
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
        psdGroupId: String? = null
    ): PendingMultiEyeSplit? = withContext(Dispatchers.IO) {
        val analysis = psdDecoder.extractMultiEyeCrops(bmp)
        if (analysis.plan.regions.size < 2 || analysis.crops.size < 2) {
            analysis.crops.forEach { it.recycle() }
            return@withContext null
        }

        val unsplitId = "unsplit_${UUID.randomUUID().toString().take(8)}"
        val unsplitFile = File(assetDir, "$unsplitId.png")
        ImageImportHelper.saveBitmapAsPng(bmp, unsplitFile)
        val rawW = bmp.width
        val rawH = bmp.height
        bmp.recycle()

        val recSet = analysis.plan.recommendedIndices.toSet()
        val pairSet = analysis.plan.pairRepresentativeIndices.toSet()
        val candidates = analysis.crops.mapIndexed { idx, cropBmp ->
            val cropFile = File(assetDir, "split_${UUID.randomUUID().toString().take(8)}_$idx.png")
            ImageImportHelper.saveBitmapAsPng(cropBmp, cropFile)
            val cw = cropBmp.width
            val ch = cropBmp.height
            cropBmp.recycle()
            DetectedEyeCandidate(
                index = idx,
                cropFile = cropFile,
                widthPx = cw,
                heightPx = ch,
                isRecommended = idx in recSet,
                isPairRepresentative = idx in pairSet
            )
        }

        PendingMultiEyeSplit(
            sourceFileName = sourceFileName,
            sourceType = sourceType,
            unsplitFullFile = unsplitFile,
            unsplitWidthPx = rawW,
            unsplitHeightPx = rawH,
            psdSourcePath = psdSourcePath,
            psdLayers = psdLayers,
            psdGroupId = psdGroupId,
            plan = analysis.plan,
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
                EyeBitmapProcessor.generateColorVariants(baseAsset, assetDir, useCurated, count)
            }.onSuccess { variants ->
                _uiState.update { state ->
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
                        layoutPulseNonce = state.layoutPulseNonce + 1,
                        statusMessage = "已衍生 ${variants.size} 个色号并自动加入排版"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "多色衍生失败: ${err.message}") }
            }
        }
    }

    fun exportCurrentPrintPng() {
        val state = _uiState.value
        val page = state.plan.pages.getOrNull(state.currentPageIndex) ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在渲染高分辨率 PNG...") }
            runCatching {
                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val file = File(outDir, "IrisCraft_P${page.pageIndex + 1}_${System.currentTimeMillis()}.png")
                SheetExporter.exportPrintPng(
                    context = appContext,
                    page = page,
                    assetsById = state.assets.associateBy { it.id },
                    config = state.config,
                    outputFile = file
                )
            }.onSuccess { file ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        lastExport = ExportResultFeedback("高清打印 PNG 已生成", file, "image/png"),
                        statusMessage = "导出 PNG 成功：${file.name}"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "PNG 导出失败: ${err.message}") }
            }
        }
    }

    fun exportAllPagesPdf() {
        val state = _uiState.value
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = "正在生成精确毫米 PDF...") }
            runCatching {
                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val file = File(outDir, "IrisCraft_PrintSheet_${System.currentTimeMillis()}.pdf")
                SheetExporter.exportPrintPdf(
                    context = appContext,
                    plan = state.plan,
                    assetsById = state.assets.associateBy { it.id },
                    config = state.config,
                    outputFile = file
                )
            }.onSuccess { file ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        lastExport = ExportResultFeedback("精确尺寸 PDF 已生成", file, "application/pdf"),
                        statusMessage = "导出 PDF 成功（共 ${state.plan.pages.size} 页）"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "PDF 导出失败: ${err.message}") }
            }
        }
    }

    fun exportShowcasePng() {
        val state = _uiState.value
        val freshPlan = showcaseEngine.generateShowcase(state.assets, state.config)
        viewModelScope.launch {
            _uiState.update { it.copy(showcasePlan = freshPlan, isBusy = true, statusMessage = "正在渲染色卡展示图...") }
            runCatching {
                val outDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val file = File(outDir, "IrisCraft_Showcase_${System.currentTimeMillis()}.png")
                SheetExporter.exportShowcasePng(
                    context = appContext,
                    plan = freshPlan,
                    assetsById = state.assets.associateBy { it.id },
                    config = state.config,
                    outputFile = file
                )
            }.onSuccess { file ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        lastExport = ExportResultFeedback("展示色卡图已生成", file, "image/png"),
                        statusMessage = "展示图导出成功：${file.name}"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, statusMessage = "展示图导出失败: ${err.message}") }
            }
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

    private fun addAssetAndRelayout(newAsset: EyeAsset) {
        _uiState.update { state ->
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
                showcasePlan = newShowcase
            )
        }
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
