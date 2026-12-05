package com.bjd.iriscraft.feature.workspace

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioTopBar
import com.bjd.iriscraft.core.designsystem.studioBounceClick
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.WorkMode
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    onNavigateToShowcase: () -> Unit,
    onNavigateToTryOn: () -> Unit = {},
    bottomBarInsetPadding: PaddingValues,
    onCanvasInteractingChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalStudioPalette.current

    var showPhoneInspectorSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var showBatchResizeDialog by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) viewModel.importFilesFromUris(uris)
    }

    val launchImport = {
        filePicker.launch(
            arrayOf(
                "image/*",
                "application/octet-stream",
                "image/vnd.adobe.photoshop",
                "application/x-photoshop"
            )
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        StudioTopBar(
            title = "璃瞳 · LumiIris",
            subtitle = "${state.config.workMode.displayName} · ${state.plan.statistics.totalActiveItems}颗 / ${state.plan.statistics.pageCount}页",
            actions = {
                IconButton(
                    onClick = viewModel::undo,
                    enabled = state.canUndo
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = "撤销",
                        tint = if (state.canUndo) palette.primary else palette.textSecondary.copy(alpha = 0.35f)
                    )
                }
                IconButton(
                    onClick = viewModel::redo,
                    enabled = state.canRedo
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Redo,
                        contentDescription = "重做",
                        tint = if (state.canRedo) palette.primary else palette.textSecondary.copy(alpha = 0.35f)
                    )
                }
                IconButton(
                    onClick = {
                        viewModel.prepareAssetForTryOn(state.selectedAssetId)
                        onNavigateToTryOn()
                    }
                ) {
                    Icon(Icons.Rounded.Visibility, contentDescription = "2.5D 试戴", tint = palette.primary)
                }
                IconButton(onClick = launchImport) {
                    Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = "导入图片或PSD", tint = palette.primary)
                }
                IconButton(onClick = { showExportSheet = true }) {
                    Icon(Icons.Rounded.IosShare, contentDescription = "导出与打印", tint = palette.primary)
                }
            }
        )

        AnimatedVisibility(
            visible = !state.statusMessage.isNullOrBlank(),
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            if (!state.statusMessage.isNullOrBlank()) {
                val msg = state.statusMessage
                val isErrorBanner = msg.contains("失败")
                val isDowngradeBanner = !isErrorBanner && (msg.contains("降档") || msg.contains("已降至"))
                val bannerBg = when {
                    isErrorBanner -> Color(0xFFDC2626).copy(alpha = 0.13f)
                    isDowngradeBanner -> Color(0xFFD97706).copy(alpha = 0.15f)
                    else -> palette.primary.copy(alpha = 0.12f)
                }
                val bannerFg = when {
                    isErrorBanner -> Color(0xFFDC2626)
                    isDowngradeBanner -> Color(0xFFB45309)
                    else -> palette.primary
                }
                Surface(
                    color = bannerBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            msg,
                            color = bannerFg,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { viewModel.clearStatusMessage() }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = bannerFg, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val isTabletExpanded = maxWidth >= 760.dp

            val currentPage = state.plan.pages.getOrNull(state.currentPageIndex)
                ?: state.plan.pages.first()

            if (isTabletExpanded) {
                // Tablet / Landscape Adaptive 3-Pane Studio Workbench
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomBarInsetPadding.calculateBottomPadding())
                ) {
                    // Left Asset Library Strip
                    Column(
                        modifier = Modifier
                            .width(196.dp)
                            .fillMaxHeight()
                            .background(palette.background)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StudioPrimaryButton(
                            text = "+ 导入 PNG/PSD",
                            onClick = launchImport,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (state.assets.isNotEmpty()) {
                            StudioPrimaryButton(
                                text = "统一改大小",
                                secondary = true,
                                onClick = { showBatchResizeDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            )
                            StudioPrimaryButton(
                                text = "一键清空 (${state.assets.size})",
                                secondary = true,
                                onClick = { showClearConfirmDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(state.assets, key = { it.id }) { asset ->
                                AssetThumbnailCard(
                                    asset = asset,
                                    selected = asset.id == state.selectedAssetId,
                                    onSelect = { viewModel.selectAsset(asset.id) },
                                    onEdit = { viewModel.openFissionEditor(asset) },
                                    onRemove = { viewModel.removeAsset(asset.id) },
                                    modifier = Modifier.animateItem()
                                )
                            }
                        }
                    }

                    // Center Interactive Canvas
                    Box(modifier = Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                        InteractiveSheetCanvas(
                            page = currentPage,
                            totalPages = state.plan.pages.size,
                            assets = state.assets,
                            config = state.config,
                            selectedPlacedInstanceId = state.selectedPlacedInstanceId,
                            layoutPulseNonce = state.layoutPulseNonce,
                            onSelectPlacedInstance = viewModel::selectPlacedInstance,
                            onNudgePlacedInstance = viewModel::nudgePlacedItem,
                            onDeletePlacedInstance = viewModel::deletePlacedItem,
                            onReplacePlacedInstance = viewModel::replacePlacedItemWithSelectedAsset,
                            onPageChange = viewModel::selectPage,
                            onInteractingChange = onCanvasInteractingChange
                        )
                        if (state.config.workMode == WorkMode.SHOWCASE) {
                            Surface(
                                color = palette.primary,
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(14.dp)
                                    .clickable { onNavigateToShowcase() }
                            ) {
                                Text(
                                    "前往展示色卡预览 →",
                                    color = palette.onPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    // Right Inspector Panel
                    InspectorPanel(
                        config = state.config,
                        statistics = state.plan.statistics,
                        savedPresets = state.savedPresets,
                        onUpdateConfig = viewModel::updateConfig,
                        onOneClickLayout = viewModel::runOneClickLayout,
                        onSavePreset = viewModel::saveCurrentAsPreset,
                        onApplyPreset = viewModel::applyPreset,
                        onSaveProject = { viewModel.saveCurrentProject() },
                        modifier = Modifier
                            .width(330.dp)
                            .fillMaxHeight()
                            .background(palette.background)
                    )
                }
            } else {
                // Phone / Portrait Compact Workbench
                Column(modifier = Modifier.fillMaxSize()) {
                    // Horizontal compact asset strip
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.primary.copy(alpha = 0.14f),
                                modifier = Modifier.clickable(onClick = launchImport)
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null, tint = palette.primary)
                                    Text("导入图/PSD", fontSize = 10.sp, color = palette.primary, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        if (state.assets.isNotEmpty()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = palette.surfaceElevated,
                                    modifier = Modifier.clickable { showBatchResizeDialog = true }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(Icons.Rounded.Tune, contentDescription = "统一改大小", tint = palette.primary)
                                        Text("统一改大小", fontSize = 10.sp, color = palette.primary, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                            item {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFFEF4444).copy(alpha = 0.12f),
                                    modifier = Modifier.clickable { showClearConfirmDialog = true }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "一键清空", tint = Color(0xFFEF4444))
                                        Text("一键清空", fontSize = 10.sp, color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        items(state.assets, key = { it.id }) { asset ->
                            CompactPhoneAssetPill(
                                asset = asset,
                                selected = asset.id == state.selectedAssetId,
                                onSelect = { viewModel.selectAsset(asset.id) },
                                onEdit = { viewModel.openFissionEditor(asset) },
                                onRemove = { viewModel.removeAsset(asset.id) },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }

                    // Canvas with quick floating parameter & one-click layout capsule above FloatingBottomBar
                    Box(modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                        InteractiveSheetCanvas(
                            page = currentPage,
                            totalPages = state.plan.pages.size,
                            assets = state.assets,
                            config = state.config,
                            selectedPlacedInstanceId = state.selectedPlacedInstanceId,
                            layoutPulseNonce = state.layoutPulseNonce,
                            onSelectPlacedInstance = viewModel::selectPlacedInstance,
                            onNudgePlacedInstance = viewModel::nudgePlacedItem,
                            onDeletePlacedInstance = viewModel::deletePlacedItem,
                            onReplacePlacedInstance = viewModel::replacePlacedItemWithSelectedAsset,
                            onPageChange = viewModel::selectPage,
                            onInteractingChange = onCanvasInteractingChange,
                            bottomOverlayPadding = bottomBarInsetPadding.calculateBottomPadding() + 62.dp,
                            modifier = Modifier.fillMaxSize()
                        )

                        // Floating quick action row just above the global Floating Bottom Dock
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(
                                    bottom = bottomBarInsetPadding.calculateBottomPadding() + 8.dp,
                                    start = 16.dp,
                                    end = 16.dp
                                ),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = palette.cardBackground.copy(alpha = 0.95f),
                                shadowElevation = 6.dp,
                                modifier = Modifier.studioBounceClick(withHaptic = true) { showPhoneInspectorSheet = true }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = palette.primary, modifier = Modifier.size(18.dp))
                                    Text("参数调节", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                                }
                            }
                            StudioPrimaryButton(
                                text = "一键排好",
                                onClick = {
                                    if (state.assets.isEmpty()) launchImport()
                                    else viewModel.runOneClickLayout()
                                }
                            )
                            if (state.config.workMode == WorkMode.SHOWCASE) {
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = palette.cardBackground.copy(alpha = 0.95f),
                                    shadowElevation = 6.dp,
                                    modifier = Modifier.clickable { onNavigateToShowcase() }
                                ) {
                                    Icon(
                                        Icons.Rounded.GridView,
                                        contentDescription = "展示色卡",
                                        tint = palette.primary,
                                        modifier = Modifier.padding(10.dp).size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (state.isBusy) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = palette.primary)
                }
            }
        }
    }

    if (showPhoneInspectorSheet) {
        ModalBottomSheet(onDismissRequest = { showPhoneInspectorSheet = false }) {
            InspectorPanel(
                config = state.config,
                statistics = state.plan.statistics,
                savedPresets = state.savedPresets,
                onUpdateConfig = viewModel::updateConfig,
                onOneClickLayout = {
                    viewModel.runOneClickLayout()
                    showPhoneInspectorSheet = false
                },
                onSavePreset = viewModel::saveCurrentAsPreset,
                onApplyPreset = viewModel::applyPreset,
                onSaveProject = { viewModel.saveCurrentProject() },
                modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)
            )
        }
    }

    if (showExportSheet) {
        ModalBottomSheet(onDismissRequest = { showExportSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("导出与打印", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Text(
                    "当前配置：${state.config.dpi} DPI · ${state.config.colorMode.displayName}。可在此直接切换导出清晰度，导出后可自选本地保存位置或一键存入相册。",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                StudioSegmentedSelector(
                    options = listOf(600, 900, 1200),
                    selected = when {
                        state.config.dpi >= 1100 -> 1200
                        state.config.dpi >= 800 -> 900
                        else -> 600
                    },
                    labelOf = {
                        when (it) {
                            1200 -> "1200 DPI 极限"
                            900 -> "900 DPI 超清"
                            else -> "600 DPI 高清"
                        }
                    },
                    onSelect = { chosenDpi ->
                        viewModel.updateConfig(false) { it.copy(dpi = chosenDpi) }
                    }
                )
                StudioPrimaryButton(
                    text = "导出当前页高清 PNG (${state.config.dpi} DPI)",
                    onClick = {
                        showExportSheet = false
                        viewModel.exportCurrentPrintPng()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (state.plan.pages.size > 1) {
                    StudioPrimaryButton(
                        text = "一键导出全部 ${state.plan.pages.size} 页高清 PNG 到相册",
                        secondary = true,
                        onClick = {
                            showExportSheet = false
                            viewModel.exportAllPagesPngToGallery()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                StudioPrimaryButton(
                    text = "导出多页精确尺寸 PDF (${state.plan.pages.size} 页)",
                    onClick = {
                        showExportSheet = false
                        viewModel.exportAllPagesPdf()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                StudioPrimaryButton(
                    text = "直接调用安卓系统无线打印",
                    secondary = true,
                    onClick = {
                        showExportSheet = false
                        viewModel.triggerSystemPrint(context)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    state.pendingMultiEyeSplit?.let { multiSplit ->
        MultiEyeSplitDialog(
            split = multiSplit,
            onDismissKeepUnsplit = viewModel::dismissMultiEyeSplitKeepUnsplit,
            onApplyPairs = viewModel::applyMultiEyePairGroups,
            onApplySelection = viewModel::applyMultiEyeSplitSelection
        )
    }

    state.pendingQuickImportAsset?.let { importedAsset ->
        QuickImportConfirmDialog(
            asset = importedAsset,
            currentConfig = state.config,
            isOnlyAsset = state.assets.size <= 1,
            batchCount = state.pendingQuickImportAssetIds.size.coerceAtLeast(1),
            onDismiss = viewModel::dismissQuickImportDialog,
            onConfirmAndLayout = { dMm, ratio, strategy, count, unitMode, hGap, vGap ->
                viewModel.confirmQuickImport(
                    asset = importedAsset,
                    diameterMm = dMm,
                    irisRatio = ratio,
                    fillStrategy = strategy,
                    desiredCount = count,
                    unitMode = unitMode,
                    hGapMm = hGap,
                    vGapMm = vGap
                )
            }
        )
    }

    if (showBatchResizeDialog && state.assets.isNotEmpty()) {
        BatchResizeAllEyesDialog(
            assetCount = state.assets.size,
            initialHeightMm = state.assets.firstOrNull()?.nominalDiameterMm ?: 14f,
            onConfirm = { heightMm ->
                showBatchResizeDialog = false
                viewModel.resizeAllAssets(heightMm)
            },
            onDismiss = { showBatchResizeDialog = false }
        )
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = { Text("一键清空眼珠") },
            text = { Text("确定要清空当前全部 ${state.assets.size} 款眼珠素材吗？纸张大小、眼径与间距等参数会保留。") },
            confirmButton = {
                StudioPrimaryButton(
                    text = "确认清空",
                    onClick = {
                        showClearConfirmDialog = false
                        viewModel.clearAllAssets()
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) { Text("取消") }
            }
        )
    }

    state.psdSession?.let { session ->
        PsdImportDialog(
            session = session,
            initialMultiColorOrderMode = state.config.multiColorOrderMode,
            onDismiss = viewModel::dismissPsdDialog,
            onImportComposite = { includeBg -> viewModel.importPsdComposite(session, includeBg) },
            onImportCustomLayers = { nodes, includeBg -> viewModel.importPsdCustomLayers(session, nodes, includeBg) },
            onImportSplitBatch = { ids, includeBg -> viewModel.importPsdSplitBatch(session, ids, includeBg) },
            onImportColorVariants = { ids, includeBg, orderMode ->
                viewModel.importPsdColorVariants(session, ids, includeBg, orderMode)
            }
        )
    }

    state.editingAssetForFission?.let { asset ->
        AssetDetailAndFissionDialog(
            asset = asset,
            onDismiss = { viewModel.openFissionEditor(null) },
            onApplyAssetEdit = { updated ->
                viewModel.updateAsset(asset.id) { updated }
                viewModel.openFissionEditor(null)
            },
            onGenerateColorVariants = { curated, count ->
                viewModel.generateColorVariants(asset, curated, count)
            },
            onGenerateMultiSizes = { sizes, countEach ->
                viewModel.generateMultiSizeAssets(asset, sizes, countEach)
            },
            onDeleteAsset = {
                viewModel.removeAsset(asset.id)
                viewModel.openFissionEditor(null)
            }
        )
    }

    ExportCompleteDialogHost(
        lastExport = state.lastExport,
        exportErrorMessage = state.exportErrorMessage,
        viewModel = viewModel
    )
}

@Composable
fun ExportCompleteDialogHost(
    lastExport: ExportResultFeedback?,
    viewModel: WorkspaceViewModel,
    exportErrorMessage: String? = null
) {
    val context = LocalContext.current
    val palette = LocalStudioPalette.current
    var pendingSavePath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSaveMime by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSaveTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSaveNote by rememberSaveable { mutableStateOf<String?>(null) }

    fun resolveFeedbackForSave(): ExportResultFeedback? {
        val path = pendingSavePath
        return if (!path.isNullOrBlank()) {
            ExportResultFeedback(
                title = pendingSaveTitle ?: "导出文件",
                file = File(path),
                mimeType = pendingSaveMime ?: "image/png",
                note = pendingSaveNote
            )
        } else {
            lastExport
        }
    }

    val savePngLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val fb = resolveFeedbackForSave()
        pendingSavePath = null
        pendingSaveMime = null
        pendingSaveTitle = null
        pendingSaveNote = null
        if (uri != null && fb != null) {
            viewModel.saveExportToCustomUri(fb, uri)
        }
    }

    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val fb = resolveFeedbackForSave()
        pendingSavePath = null
        pendingSaveMime = null
        pendingSaveTitle = null
        pendingSaveNote = null
        if (uri != null && fb != null) {
            viewModel.saveExportToCustomUri(fb, uri)
        }
    }

    val saveErrorLogLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val txtFile = viewModel.prepareErrorLogTextFile()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    txtFile.inputStream().use { input -> input.copyTo(out) }
                    out.flush()
                }
            }.onFailure { err ->
                viewModel.reportShareFailure(err)
            }
        }
    }

    lastExport?.let { feedback ->
        val quickFolderLabel = if (feedback.mimeType.startsWith("image/")) {
            "一键存入系统相册 (Pictures/LumiIris)"
        } else {
            "一键存入下载目录 (Download/LumiIris)"
        }
        AlertDialog(
            onDismissRequest = viewModel::clearExportFeedback,
            title = { Text(feedback.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!feedback.note.isNullOrBlank()) {
                        Surface(
                            color = Color(0xFFD97706).copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = feedback.note,
                                fontSize = 12.sp,
                                color = Color(0xFFB45309),
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                    Text(
                        text = "文件已准备好：${feedback.file.name}",
                        fontSize = 13.sp,
                        color = palette.textSecondary
                    )
                    StudioPrimaryButton(
                        text = "选择导出路径（保存到本地目录）",
                        onClick = {
                            pendingSavePath = feedback.file.absolutePath
                            pendingSaveMime = feedback.mimeType
                            pendingSaveTitle = feedback.title
                            pendingSaveNote = feedback.note
                            runCatching {
                                if (feedback.mimeType == "application/pdf") {
                                    savePdfLauncher.launch(feedback.file.name)
                                } else {
                                    savePngLauncher.launch(feedback.file.name)
                                }
                            }.onFailure { err ->
                                pendingSavePath = null
                                viewModel.reportShareFailure(err)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    StudioPrimaryButton(
                        text = quickFolderLabel,
                        secondary = true,
                        onClick = { viewModel.saveExportToSystemLibrary(feedback) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        runCatching {
                            val uri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                feedback.file
                            )
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = feedback.mimeType
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "分享排版成果"))
                            viewModel.clearExportFeedback()
                        }.onFailure { err ->
                            viewModel.reportShareFailure(err)
                        }
                    }
                ) { Text("分享给其他应用") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::clearExportFeedback) { Text("关闭") }
            }
        )
    }

    exportErrorMessage?.let { errMsg ->
        AlertDialog(
            onDismissRequest = viewModel::clearExportError,
            title = { Text("导出失败", color = Color(0xFFDC2626)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = errMsg,
                        fontSize = 13.sp,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "可导出纯文本错误运行日志（仅含运行轨迹与崩溃/报错原因，不含任何软件图片），发给开发者快速定位。",
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                    StudioPrimaryButton(
                        text = "分享 / 发送纯文本错误日志 (.txt)",
                        secondary = true,
                        onClick = {
                            runCatching {
                                val logFile = viewModel.prepareErrorLogTextFile()
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    logFile
                                )
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(shareIntent, "分享纯文本错误日志"))
                            }.onFailure { err ->
                                viewModel.reportShareFailure(err)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioPrimaryButton(
                            text = "保存到下载目录",
                            secondary = true,
                            onClick = { viewModel.saveErrorLogToDownloads() },
                            modifier = Modifier.weight(1f)
                        )
                        StudioPrimaryButton(
                            text = "复制日志",
                            secondary = true,
                            onClick = { viewModel.copyErrorLogToClipboard() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    TextButton(
                        onClick = {
                            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                            runCatching {
                                saveErrorLogLauncher.launch("LumiIris_ErrorLog_$stamp.txt")
                            }.onFailure { err ->
                                viewModel.reportShareFailure(err)
                            }
                        },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("自选路径保存日志 (.txt)", fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                StudioPrimaryButton(
                    text = "知道了",
                    onClick = viewModel::clearExportError
                )
            }
        )
    }
}

private fun formatDiameterLabel(mm: Float): String {
    val rounded = kotlin.math.round(mm)
    return if (kotlin.math.abs(mm - rounded) < 0.05f) {
        "${rounded.toInt()}mm"
    } else {
        "${"%.1f".format(mm)}mm"
    }
}

@Composable
private fun AssetThumbnailCard(
    asset: EyeAsset,
    selected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    val thumbReq = remember(asset.localBitmapPath) {
        ImageRequest.Builder(context)
            .data(File(asset.localBitmapPath))
            .size(144)
            .build()
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.cardBackground,
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = if (selected) 2.dp else 0.5.dp,
                color = if (selected) palette.primary else palette.divider,
                shape = RoundedCornerShape(14.dp)
            )
            .studioBounceClick(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = thumbReq,
                contentDescription = asset.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.surfaceElevated.copy(alpha = 0.45f))
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "${asset.code} ${asset.name}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${formatDiameterLabel(asset.nominalDiameterMm)} × ${asset.desiredCount}",
                    fontSize = 10.sp,
                    color = palette.textSecondary
                )
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.Palette, contentDescription = "调色/裂变/尺寸", tint = palette.primary, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "移除", tint = palette.textSecondary, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun CompactPhoneAssetPill(
    asset: EyeAsset,
    selected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    val pillThumbReq = remember(asset.localBitmapPath) {
        ImageRequest.Builder(context)
            .data(File(asset.localBitmapPath))
            .size(128)
            .build()
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.cardBackground,
        modifier = modifier
            .border(
                width = if (selected) 2.dp else 0.5.dp,
                color = if (selected) palette.primary else palette.divider,
                shape = RoundedCornerShape(16.dp)
            )
            .studioBounceClick(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            AsyncImage(
                model = pillThumbReq,
                contentDescription = asset.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surfaceElevated.copy(alpha = 0.45f))
            )
            Column {
                Text(
                    if (asset.isPairedAsset) "${asset.code} 成对" else asset.code,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
                Text(formatDiameterLabel(asset.nominalDiameterMm), fontSize = 10.sp, color = palette.textSecondary)
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = "编辑/裂变", tint = palette.primary, modifier = Modifier.size(15.dp))
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "删除眼珠", tint = Color(0xFFEF4444), modifier = Modifier.size(15.dp))
            }
        }
    }
}
