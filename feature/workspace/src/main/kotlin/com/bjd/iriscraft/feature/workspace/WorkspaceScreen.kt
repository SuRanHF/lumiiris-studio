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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import com.bjd.iriscraft.core.designsystem.StudioAnimatedExportIcon
import com.bjd.iriscraft.core.designsystem.StudioAnimatedImportIcon
import com.bjd.iriscraft.core.designsystem.StudioAnimatedLibraryIcon
import com.bjd.iriscraft.core.designsystem.StudioAnimatedUndoRedoIcon
import com.bjd.iriscraft.core.designsystem.StudioChip
import com.bjd.iriscraft.core.designsystem.StudioIrisSpinnerLoader
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSliderRow
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.designsystem.StudioTopBar
import com.bjd.iriscraft.core.designsystem.spotlightTarget
import com.bjd.iriscraft.core.designsystem.studioBounceClick
import com.bjd.iriscraft.core.model.EmptyHomeStyle
import com.bjd.iriscraft.core.model.ExportFileNameBuilder
import com.bjd.iriscraft.core.model.ExportNamingConfig
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.IrisProject
import com.bjd.iriscraft.core.model.LayoutUnitMode
import com.bjd.iriscraft.core.model.OutputColorMode
import com.bjd.iriscraft.core.model.QuickBatchExportFormat
import com.bjd.iriscraft.core.model.QuickBatchExportPreset
import com.bjd.iriscraft.core.model.QuickBatchJobItem
import com.bjd.iriscraft.core.model.WorkMode
import com.bjd.iriscraft.core.model.WorkspaceLayoutScheme
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    onNavigateToShowcase: () -> Unit,
    onNavigateToTryOn: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    layoutScheme: WorkspaceLayoutScheme = WorkspaceLayoutScheme.LIGHT_STUDIO,
    onSelectLayoutScheme: (WorkspaceLayoutScheme) -> Unit = {},
    emptyHomeStyle: EmptyHomeStyle = EmptyHomeStyle.WORKBENCH,
    onSelectEmptyHomeStyle: (EmptyHomeStyle) -> Unit = {},
    recentProjects: List<IrisProject> = emptyList(),
    onLoadProject: (IrisProject) -> Unit = {},
    onPersistExportNaming: (ExportNamingConfig) -> Unit = {},
    onPersistQuickBatchState: (QuickBatchExportFormat, List<QuickBatchJobItem>, List<QuickBatchExportPreset>?) -> Unit = { _, _, _ -> },
    onOpenOnboarding: () -> Unit = {},
    onRegisterImportAction: ((() -> Unit)?) -> Unit = {},
    bottomBarInsetPadding: PaddingValues,
    onCanvasInteractingChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalStudioPalette.current

    var showPhoneInspectorSheet by remember { mutableStateOf(false) }
    var showAssetGroupSheet by remember { mutableStateOf(false) }
    var showQuickOrderSheet by remember { mutableStateOf(false) }
    var showMoreWorkshopSheet by remember { mutableStateOf(false) }
    var quickTuneTab by remember { mutableStateOf<Int?>(null) } // null=collapsed, 0=间距, 1=眼底, 2=模式
    var showExportSheet by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var pendingStarterDiameterMm by remember { mutableStateOf<Float?>(null) }
    var undoAnimNonce by remember { mutableIntStateOf(0) }
    var redoAnimNonce by remember { mutableIntStateOf(0) }
    var exportAnimNonce by remember { mutableIntStateOf(0) }
    var importAnimNonce by remember { mutableIntStateOf(0) }
    var libraryAnimNonce by remember { mutableIntStateOf(0) }
    var showBatchResizeDialog by remember { mutableStateOf(false) }
    var renamingGroup by remember { mutableStateOf<WorkspaceAssetGroupSummary?>(null) }
    var renameGroupInput by remember { mutableStateOf("") }
    var resizingGroup by remember { mutableStateOf<WorkspaceAssetGroupSummary?>(null) }
    var eyeBaseEditingGroup by remember { mutableStateOf<WorkspaceAssetGroupSummary?>(null) }
    val tabletCollapsedGroupIds = remember { mutableStateMapOf<String, Boolean>() }

    val assetGroups = remember(state.assets) { state.assets.groupedByImportOrder() }
    val selectedAsset = remember(state.assets, state.selectedAssetId) {
        state.assets.firstOrNull { it.id == state.selectedAssetId } ?: state.assets.firstOrNull()
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) viewModel.importFilesFromUris(uris)
    }

    val bundlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) viewModel.importProjectBundleFromUri(uri)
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

    DisposableEffect(launchImport) {
        onRegisterImportAction(launchImport)
        onDispose { onRegisterImportAction(null) }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        val isTabletExpanded = maxWidth >= 760.dp
        val currentPage = state.plan.pages.getOrNull(state.currentPageIndex)
            ?: state.plan.pages.first()
        val usesCustomFullScreenPhoneShell = !isTabletExpanded &&
            (layoutScheme == WorkspaceLayoutScheme.CANVAS_FIRST || layoutScheme == WorkspaceLayoutScheme.DARKROOM_PRO)

        if (!isTabletExpanded && state.assets.isEmpty()) {
            if (emptyHomeStyle == EmptyHomeStyle.WORKBENCH) {
                EmptyHomeWorkbenchScreen(
                    state = state,
                    recentProjects = recentProjects,
                    onImportFiles = {
                        pendingStarterDiameterMm = null
                        launchImport()
                    },
                    onOpenEyeLibrary = { viewModel.setShowEyeLibrarySheet(true) },
                    onOpenInspector = { showPhoneInspectorSheet = true },
                    onQuickStartWithConfig = { targetDiameterMm, transform ->
                        pendingStarterDiameterMm = targetDiameterMm
                        viewModel.updateConfig(false, transform)
                        launchImport()
                    },
                    onLoadProject = onLoadProject,
                    onOpenOnboarding = onOpenOnboarding,
                    bottomBarInsetPadding = bottomBarInsetPadding
                )
            } else {
                EmptyHomeMinimalCanvasScreen(
                    state = state,
                    currentPage = currentPage,
                    onImportFiles = {
                        pendingStarterDiameterMm = null
                        launchImport()
                    },
                    onOpenEyeLibrary = { viewModel.setShowEyeLibrarySheet(true) },
                    onOpenInspector = { showPhoneInspectorSheet = true },
                    onOpenOnboarding = onOpenOnboarding,
                    onCanvasInteractingChange = onCanvasInteractingChange,
                    bottomBarInsetPadding = bottomBarInsetPadding
                )
            }
        } else if (usesCustomFullScreenPhoneShell) {
            if (layoutScheme == WorkspaceLayoutScheme.CANVAS_FIRST) {
                CanvasFirstPhoneWorkspace(
                    state = state,
                    viewModel = viewModel,
                    currentPage = currentPage,
                    assetGroups = assetGroups,
                    selectedAsset = selectedAsset,
                    currentScheme = layoutScheme,
                    onSelectScheme = onSelectLayoutScheme,
                    onOpenGroupSheet = { showAssetGroupSheet = true },
                    onOpenEyeLibrary = { viewModel.setShowEyeLibrarySheet(true) },
                    onOpenInspector = { showPhoneInspectorSheet = true },
                    onOpenExport = { showExportSheet = true },
                    onOpenMoreWorkshop = { showMoreWorkshopSheet = true },
                    onImportFiles = launchImport,
                    onOpenQuickOrderSheet = { showQuickOrderSheet = true },
                    onOpenOnboarding = onOpenOnboarding,
                    onCanvasInteractingChange = onCanvasInteractingChange
                )
            } else {
                DarkroomProPhoneWorkspace(
                    state = state,
                    viewModel = viewModel,
                    currentPage = currentPage,
                    assetGroups = assetGroups,
                    selectedAsset = selectedAsset,
                    currentScheme = layoutScheme,
                    onSelectScheme = onSelectLayoutScheme,
                    onOpenGroupSheet = { showAssetGroupSheet = true },
                    onOpenEyeLibrary = { viewModel.setShowEyeLibrarySheet(true) },
                    onOpenInspector = { showPhoneInspectorSheet = true },
                    onOpenExport = { showExportSheet = true },
                    onOpenMoreWorkshop = { showMoreWorkshopSheet = true },
                    onImportFiles = launchImport,
                    onOpenQuickOrderSheet = { showQuickOrderSheet = true },
                    onOpenOnboarding = onOpenOnboarding,
                    onCanvasInteractingChange = onCanvasInteractingChange
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Transparent)
            ) {
                StudioTopBar(
                    title = "璃瞳",
                    subtitle = "${state.plan.statistics.totalActiveItems}颗 · ${state.plan.statistics.pageCount}页",
                    actions = {
                        IconButton(
                            onClick = {
                                undoAnimNonce++
                                viewModel.undo()
                            },
                            enabled = state.canUndo,
                            modifier = Modifier.size(38.dp)
                        ) {
                            StudioAnimatedUndoRedoIcon(
                                isRedo = false,
                                triggerNonce = undoAnimNonce,
                                tint = if (state.canUndo) palette.primary else palette.textSecondary.copy(alpha = 0.35f),
                                size = 20.dp
                            )
                        }
                        IconButton(
                            onClick = {
                                redoAnimNonce++
                                viewModel.redo()
                            },
                            enabled = state.canRedo,
                            modifier = Modifier.size(38.dp)
                        ) {
                            StudioAnimatedUndoRedoIcon(
                                isRedo = true,
                                triggerNonce = redoAnimNonce,
                                tint = if (state.canRedo) palette.primary else palette.textSecondary.copy(alpha = 0.35f),
                                size = 20.dp
                            )
                        }
                        IconButton(
                            onClick = {
                                exportAnimNonce++
                                showExportSheet = true
                            },
                            modifier = Modifier
                                .size(38.dp)
                                .spotlightTarget("export")
                        ) {
                            StudioAnimatedExportIcon(
                                triggerNonce = exportAnimNonce,
                                tint = palette.primary,
                                size = 20.dp
                            )
                        }
                    }
                )

                WorkspaceStatusBanner(state = state, onClear = viewModel::clearStatusMessage)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (isTabletExpanded) {
                // Tablet / Landscape Adaptive 3-Pane Studio Workbench
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomBarInsetPadding.calculateBottomPadding())
                ) {
                    // Left Grouped Asset Library Strip (Tablet / Landscape)
                    Column(
                        modifier = Modifier
                            .width(236.dp)
                            .fillMaxHeight()
                            .background(palette.background)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StudioPrimaryButton(
                                text = "+ 导入",
                                onClick = launchImport,
                                modifier = Modifier
                                    .weight(1f)
                                    .spotlightTarget("import")
                            )
                            StudioPrimaryButton(
                                text = if (state.eyeLibraryGroups.isNotEmpty()) "眼珠库(${state.eyeLibraryGroups.size})" else "眼珠库",
                                secondary = true,
                                onClick = { viewModel.setShowEyeLibrarySheet(true) },
                                modifier = Modifier
                                    .weight(1f)
                                    .spotlightTarget("library")
                            )
                        }
                        if (state.assets.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                StudioPrimaryButton(
                                    text = "改大小",
                                    secondary = true,
                                    onClick = { showBatchResizeDialog = true },
                                    modifier = Modifier.weight(1f)
                                )
                                StudioPrimaryButton(
                                    text = "清空(${state.assets.size})",
                                    secondary = true,
                                    onClick = { showClearConfirmDialog = true },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            assetGroups.forEach { group ->
                                val isCollapsed = tabletCollapsedGroupIds[group.groupId] == true
                                item(key = "tgrp_${group.groupId}") {
                                    TabletGroupHeaderRow(
                                        group = group,
                                        collapsed = isCollapsed,
                                        onToggleCollapse = { tabletCollapsedGroupIds[group.groupId] = !isCollapsed },
                                        onRename = {
                                            renameGroupInput = group.name
                                            renamingGroup = group
                                        },
                                        onToggleEnabled = { viewModel.toggleImportGroupEnabled(group.groupId) },
                                        onWeightDelta = { delta -> viewModel.adjustImportGroupWeight(group.groupId, delta) },
                                        onResizeGroup = { resizingGroup = group },
                                        onEditEyeBase = { eyeBaseEditingGroup = group },
                                        onSaveToLibrary = { viewModel.saveImportGroupToEyeLibrary(group.groupId) },
                                        onDeleteGroup = { viewModel.removeImportGroup(group.groupId) }
                                    )
                                }
                                if (!isCollapsed) {
                                    items(group.assets, key = { it.id }) { asset ->
                                        AssetThumbnailCard(
                                            asset = asset,
                                            selected = asset.id == state.selectedAssetId,
                                            onSelect = { viewModel.selectAsset(asset.id) },
                                            onToggleEnabled = { viewModel.toggleAssetEnabled(asset.id) },
                                            onWeightDelta = { delta -> viewModel.adjustAssetWeight(asset.id, delta) },
                                            onEdit = { viewModel.openFissionEditor(asset) },
                                            onRemove = { viewModel.removeAsset(asset.id) },
                                            modifier = Modifier.animateItem()
                                        )
                                    }
                                }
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
                            onToggleMirrorPlacedInstance = viewModel::toggleMirrorPlacedItem,
                            onEditAssetForPlacedInstance = viewModel::openEditorForPlacedInstance,
                            onPageChange = viewModel::selectPage,
                            onReorderSlot = viewModel::reorderCanvasSlot,
                            onOpenQuickOrderSheet = { showQuickOrderSheet = true },
                            onQuickImport = launchImport,
                            onQuickOpenLibrary = { viewModel.setShowEyeLibrarySheet(true) },
                            onOpenOnboarding = onOpenOnboarding,
                            onInteractingChange = onCanvasInteractingChange
                        )
                        if (state.config.workMode == WorkMode.SHOWCASE) {
                            Surface(
                                color = palette.primary,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(14.dp)
                                    .clickable { onNavigateToShowcase() }
                            ) {
                                Text(
                                    "查看展示色卡",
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
                        assets = state.assets,
                        projectName = state.projectName,
                        exportNaming = state.exportNaming,
                        onUpdateExportNaming = { naming ->
                            viewModel.updateExportNamingLocal(naming)
                            onPersistExportNaming(naming)
                        },
                        onExportProjectBundle = { viewModel.exportCurrentProjectBundle() },
                        onImportProjectBundle = {
                            bundlePicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        },
                        modifier = Modifier
                            .width(330.dp)
                            .fillMaxHeight()
                            .spotlightTarget("params")
                            .background(palette.background)
                    )
                }
            } else if (layoutScheme == WorkspaceLayoutScheme.CLASSIC) {
                // Scheme 1: Classic (v2.1.0 Original 2-row collapsible strip + scheme quick switcher row)
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        WorkspaceSchemeSwitcherChip(
                            currentScheme = layoutScheme,
                            onSelectScheme = onSelectLayoutScheme
                        )
                        Text(
                            text = "经典原版 · 点左侧切 4 版布局",
                            fontSize = 10.5.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    ClassicPhoneWorkspaceBody(
                        state = state,
                        viewModel = viewModel,
                        currentPage = currentPage,
                        assetGroups = assetGroups,
                        bottomBarInsetPadding = bottomBarInsetPadding,
                        onImportFiles = launchImport,
                        onOpenEyeLibrary = { viewModel.setShowEyeLibrarySheet(true) },
                        onOpenInspector = { showPhoneInspectorSheet = true },
                        onOpenBatchResize = { showBatchResizeDialog = true },
                        onOpenClearConfirm = { showClearConfirmDialog = true },
                        onRenameGroup = { grp ->
                            renameGroupInput = grp.name
                            renamingGroup = grp
                        },
                        onResizeGroup = { grp -> resizingGroup = grp },
                        onEditGroupEyeBase = { grp -> eyeBaseEditingGroup = grp },
                        onNavigateToShowcase = onNavigateToShowcase,
                        onOpenQuickOrderSheet = { showQuickOrderSheet = true },
                        onOpenOnboarding = onOpenOnboarding,
                        onCanvasInteractingChange = onCanvasInteractingChange
                    )
                }
            } else {
                // Scheme 3 (Default): LIGHT_STUDIO (方案 B · 轻量分舱工坊)
                Column(modifier = Modifier.fillMaxSize()) {
                    // Single sleek 46dp top strip: Scheme Switcher + Import + Eye Library + Group Manager + Circular Eye Avatars
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        item(key = "act_scheme") {
                            WorkspaceSchemeSwitcherChip(
                                currentScheme = layoutScheme,
                                onSelectScheme = onSelectLayoutScheme
                            )
                        }
                        item(key = "act_import") {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = palette.primary.copy(alpha = 0.14f),
                                modifier = Modifier
                                    .spotlightTarget("import")
                                    .studioBounceClick {
                                        importAnimNonce++
                                        launchImport()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    StudioAnimatedImportIcon(
                                        tint = palette.primary,
                                        triggerNonce = importAnimNonce,
                                        size = 15.dp
                                    )
                                    Text(
                                        "导入",
                                        fontSize = 11.sp,
                                        color = palette.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        item(key = "act_library") {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = palette.surfaceElevated.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .spotlightTarget("library")
                                    .border(0.6.dp, palette.divider, RoundedCornerShape(18.dp))
                                    .studioBounceClick {
                                        libraryAnimNonce++
                                        viewModel.setShowEyeLibrarySheet(true)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    StudioAnimatedLibraryIcon(
                                        tint = palette.primary,
                                        triggerNonce = libraryAnimNonce,
                                        size = 15.dp
                                    )
                                    Text(
                                        if (state.eyeLibraryGroups.isNotEmpty()) "眼珠库(${state.eyeLibraryGroups.size})" else "眼珠库",
                                        fontSize = 11.sp,
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                        if (state.assets.isNotEmpty()) {
                            item(key = "act_group_sheet") {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = palette.cardBackground,
                                    modifier = Modifier
                                        .border(0.6.dp, palette.divider, RoundedCornerShape(18.dp))
                                        .studioBounceClick { showAssetGroupSheet = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 9.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            "分组(${assetGroups.size})",
                                            fontSize = 11.sp,
                                            color = palette.textPrimary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Icon(
                                            Icons.Rounded.ExpandMore,
                                            contentDescription = "管理全部分组与眼珠",
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                            items(state.assets, key = { it.id }) { asset ->
                                SlimPhoneEyeAvatar(
                                    asset = asset,
                                    selected = asset.id == selectedAsset?.id,
                                    onClick = { viewModel.selectAsset(asset.id) },
                                    modifier = Modifier.animateItem()
                                )
                            }
                        }
                    }

                    // Maximized Interactive Canvas + Live Quick-Tune Floating Panel + Sleek Contextual Control Bar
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
                            onToggleMirrorPlacedInstance = viewModel::toggleMirrorPlacedItem,
                            onEditAssetForPlacedInstance = viewModel::openEditorForPlacedInstance,
                            onPageChange = viewModel::selectPage,
                            onReorderSlot = viewModel::reorderCanvasSlot,
                            onOpenQuickOrderSheet = { showQuickOrderSheet = true },
                            onQuickImport = launchImport,
                            onQuickOpenLibrary = { viewModel.setShowEyeLibrarySheet(true) },
                            onOpenOnboarding = onOpenOnboarding,
                            onInteractingChange = onCanvasInteractingChange,
                            bottomOverlayPadding = bottomBarInsetPadding.calculateBottomPadding() + 58.dp,
                            modifier = Modifier.fillMaxSize()
                        )

                        if (state.config.workMode == WorkMode.SHOWCASE) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = palette.primary,
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 10.dp, end = 12.dp)
                                    .studioBounceClick { onNavigateToShowcase() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.GridView,
                                        contentDescription = null,
                                        tint = palette.onPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        "色卡预览",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.onPrimary
                                    )
                                }
                            }
                        }

                        // Contextual Live Quick-Tune Panel + Sleek Floating Dock above Bottom Navigation
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(
                                    bottom = bottomBarInsetPadding.calculateBottomPadding() + 6.dp,
                                    start = 10.dp,
                                    end = 10.dp
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AnimatedVisibility(
                                visible = quickTuneTab != null,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut()
                            ) {
                                val activeTab = quickTuneTab ?: 0
                                QuickTuneFloatingCard(
                                    activeTab = activeTab,
                                    config = state.config,
                                    onSelectTab = { quickTuneTab = it },
                                    onDismiss = { quickTuneTab = null },
                                    onUpdateConfig = viewModel::updateConfig,
                                    onOpenFullInspector = {
                                        quickTuneTab = null
                                        showPhoneInspectorSheet = true
                                    }
                                )
                            }

                            if (selectedAsset == null) {
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = palette.cardBackground.copy(alpha = 0.95f),
                                    shadowElevation = 6.dp,
                                    modifier = Modifier
                                        .spotlightTarget("params")
                                        .border(0.6.dp, palette.divider, RoundedCornerShape(22.dp))
                                        .studioBounceClick(withHaptic = true) { showPhoneInspectorSheet = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = palette.primary, modifier = Modifier.size(16.dp))
                                        Text("排版参数", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                                    }
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = palette.cardBackground.copy(alpha = 0.96f),
                                    shadowElevation = 8.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(0.6.dp, palette.divider, RoundedCornerShape(22.dp))
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        // Selected eye tag -> taps open Group & Asset Sheet
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = palette.surfaceElevated.copy(alpha = 0.85f),
                                            modifier = Modifier
                                                .weight(1f, fill = false)
                                                .clickable { showAssetGroupSheet = true }
                                        ) {
                                            Text(
                                                text = "${selectedAsset.code} ${formatDiameterLabel(selectedAsset.nominalDiameterMm)}",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (selectedAsset.enabled) palette.textPrimary else palette.textSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }

                                        // Inline weight stepper (- 1.5× +)
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = palette.surfaceElevated.copy(alpha = 0.8f)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Remove,
                                                    contentDescription = "降低权重",
                                                    tint = palette.textSecondary,
                                                    modifier = Modifier
                                                        .size(18.dp)
                                                        .clickable { viewModel.adjustAssetWeight(selectedAsset.id, -0.5f) }
                                                )
                                                Text(
                                                    text = formatWeightLabel(selectedAsset.effectiveLayoutWeight),
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (kotlin.math.abs(selectedAsset.effectiveLayoutWeight - 1f) > 0.05f) palette.primary else palette.textPrimary
                                                )
                                                Icon(
                                                    Icons.Rounded.Add,
                                                    contentDescription = "提高权重",
                                                    tint = palette.primary,
                                                    modifier = Modifier
                                                        .size(18.dp)
                                                        .clickable { viewModel.adjustAssetWeight(selectedAsset.id, 0.5f) }
                                                )
                                            }
                                        }

                                        // Edit / Fission / Multi-Size icon button
                                        Surface(
                                            shape = CircleShape,
                                            color = palette.surfaceElevated.copy(alpha = 0.8f),
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clickable { viewModel.openFissionEditor(selectedAsset) }
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    Icons.Rounded.AutoAwesome,
                                                    contentDescription = "编辑/裂变/尺寸",
                                                    tint = palette.primary,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }

                                        Spacer(Modifier.weight(1f))

                                        // Live Quick-Tune toggle
                                        val qtOpen = quickTuneTab != null
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (qtOpen) palette.primary.copy(alpha = 0.16f) else palette.surfaceElevated.copy(alpha = 0.8f),
                                            modifier = Modifier
                                                .border(
                                                    width = if (qtOpen) 1.dp else 0.dp,
                                                    color = if (qtOpen) palette.primary else Color.Transparent,
                                                    shape = RoundedCornerShape(14.dp)
                                                )
                                                .clickable { quickTuneTab = if (qtOpen) null else 0 }
                                        ) {
                                            Text(
                                                text = "快调",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (qtOpen) palette.primary else palette.textPrimary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }

                                        // Full 3-tab Inspector button
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = palette.surfaceElevated.copy(alpha = 0.85f),
                                            modifier = Modifier
                                                .spotlightTarget("params")
                                                .studioBounceClick(withHaptic = true) {
                                                    quickTuneTab = null
                                                    showPhoneInspectorSheet = true
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Tune,
                                                    contentDescription = "全部参数",
                                                    tint = palette.primary,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    "参数",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = palette.textPrimary
                                                )
                                            }
                                        }

                                        // Compact One-Click Layout CTA
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = palette.primary,
                                            modifier = Modifier.studioBounceClick(withHaptic = true) {
                                                viewModel.runOneClickLayout()
                                            }
                                        ) {
                                            Text(
                                                text = "排好",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.onPrimary,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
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
                    .background(Color.Black.copy(alpha = 0.24f)),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = palette.cardBackground.copy(alpha = 0.96f),
                    shadowElevation = 10.dp,
                    modifier = Modifier.border(0.5.dp, palette.divider, RoundedCornerShape(18.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StudioIrisSpinnerLoader(color = palette.primary, size = 42.dp)
                        Text(
                            text = state.statusMessage?.take(22)?.ifBlank { null } ?: "正在处理...",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (showMoreWorkshopSheet) {
        SchemeMoreWorkshopSheet(
            currentScheme = layoutScheme,
            onDismiss = { showMoreWorkshopSheet = false },
            onSelectScheme = onSelectLayoutScheme,
            onNavigateToTryOn = {
                viewModel.prepareAssetForTryOn(state.selectedAssetId)
                onNavigateToTryOn()
            },
            onNavigateToShowcase = onNavigateToShowcase,
            onNavigateToSettings = onNavigateToSettings,
            onOpenFullInspector = { showPhoneInspectorSheet = true },
            onImportFiles = launchImport,
            onSaveProject = { viewModel.saveCurrentProject() }
        )
    }

    if (showAssetGroupSheet) {
        WorkspaceAssetGroupSheet(
            groups = assetGroups,
            totalAssetCount = state.assets.size,
            selectedAssetId = selectedAsset?.id,
            eyeLibraryGroupCount = state.eyeLibraryGroups.size,
            onDismiss = { showAssetGroupSheet = false },
            onImportFiles = {
                showAssetGroupSheet = false
                launchImport()
            },
            onOpenEyeLibrary = {
                showAssetGroupSheet = false
                viewModel.setShowEyeLibrarySheet(true)
            },
            onBatchResizeAll = {
                showAssetGroupSheet = false
                showBatchResizeDialog = true
            },
            onClearAll = {
                showAssetGroupSheet = false
                showClearConfirmDialog = true
            },
            onSelectAsset = { id -> viewModel.selectAsset(id) },
            onToggleAssetEnabled = viewModel::toggleAssetEnabled,
            onAssetWeightDelta = viewModel::adjustAssetWeight,
            onEditAsset = { asset ->
                showAssetGroupSheet = false
                viewModel.openFissionEditor(asset)
            },
            onRemoveAsset = viewModel::removeAsset,
            onRenameGroup = { grp ->
                showAssetGroupSheet = false
                renameGroupInput = grp.name
                renamingGroup = grp
            },
            onToggleGroupEnabled = viewModel::toggleImportGroupEnabled,
            onGroupWeightDelta = viewModel::adjustImportGroupWeight,
            onResizeGroup = { grp ->
                showAssetGroupSheet = false
                resizingGroup = grp
            },
            onEditGroupEyeBase = { grp ->
                showAssetGroupSheet = false
                eyeBaseEditingGroup = grp
            },
            onSaveGroupToLibrary = viewModel::saveImportGroupToEyeLibrary,
            onDeleteGroup = viewModel::removeImportGroup,
            onAutoGroupColorFamilies = viewModel::autoGroupColorFamilies,
            onClearColorFamilies = viewModel::clearColorFamilies,
            onBindColorFamily = { ids -> viewModel.bindAssetsAsColorFamily(ids) },
            onUnbindColorFamily = viewModel::unbindAssetFromColorFamily,
            onDissolveColorFamily = viewModel::dissolveColorFamily,
            onOpenQuickBatchExport = { viewModel.setShowQuickBatchExportSheet(true) },
            onOpenQuickOrderSheet = { showQuickOrderSheet = true },
            onSplitPairedAsset = viewModel::splitPairedAssetIntoSingles,
            onPairTwoSingleAssets = viewModel::pairTwoSingleAssets
        )
    }

    if (showQuickOrderSheet && state.assets.size >= 2) {
        OrderQuickSortSheet(
            assets = state.assets,
            onDismiss = { showQuickOrderSheet = false },
            onApplyGroupOrder = viewModel::applyExplicitGroupOrder,
            onApplyAssetOrder = viewModel::applyExplicitAssetOrder
        )
    }

    if (state.showQuickBatchExportSheet) {
        QuickBatchExportSheet(
            initialFormat = state.quickBatchFormat,
            initialJobs = state.quickBatchJobs,
            savedPresets = state.savedQuickBatchPresets,
            enabledAssetCount = state.assets.count { it.enabled },
            onDismiss = { viewModel.setShowQuickBatchExportSheet(false) },
            onSaveState = { fmt, jobs, presets ->
                viewModel.updateQuickBatchLocal(fmt, jobs)
                onPersistQuickBatchState(fmt, jobs, presets)
            },
            onStartExport = { fmt, jobs ->
                viewModel.runQuickBatchExport(fmt, jobs)
            }
        )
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
                assets = state.assets,
                projectName = state.projectName,
                exportNaming = state.exportNaming,
                onUpdateExportNaming = { naming ->
                    viewModel.updateExportNamingLocal(naming)
                    onPersistExportNaming(naming)
                },
                onExportProjectBundle = {
                    showPhoneInspectorSheet = false
                    viewModel.exportCurrentProjectBundle()
                },
                onImportProjectBundle = {
                    showPhoneInspectorSheet = false
                    bundlePicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                },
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
                val previewBase = ExportFileNameBuilder.buildBaseName(
                    naming = state.exportNaming,
                    assets = state.assets,
                    config = state.config,
                    projectName = state.projectName
                )
                Text(
                    "当前配置：${state.config.dpi} DPI · ${state.config.colorMode.displayName} · 文件名：$previewBase",
                    fontSize = 12.sp,
                    color = palette.textSecondary
                )
                StudioPrimaryButton(
                    text = "批量多尺寸出图",
                    secondary = true,
                    onClick = {
                        showExportSheet = false
                        viewModel.setShowQuickBatchExportSheet(true)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                StudioSegmentedSelector(
                    options = listOf(600, 900, 1200, 2400),
                    selected = when {
                        state.config.dpi >= 2000 -> 2400
                        state.config.dpi >= 1100 -> 1200
                        state.config.dpi >= 800 -> 900
                        else -> 600
                    },
                    labelOf = {
                        when (it) {
                            2400 -> "2400"
                            1200 -> "1200"
                            900 -> "900"
                            else -> "600"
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
                val currentPrintPage = state.plan.pages.getOrNull(state.currentPageIndex)
                val hasActiveEyeBase = currentPrintPage?.items?.any { !it.deleted && it.printedBaseDiameterMm > 0.01f } == true
                val psdColorTag = if (state.config.colorMode == OutputColorMode.CMYK) "真CMYK/8" else "RGB/8"
                val psdLayerTag = if (hasActiveEyeBase) "多图层分层" else "单层"
                StudioPrimaryButton(
                    text = "导出当前页 1:1 PSD (${state.config.dpi} DPI · $psdColorTag · $psdLayerTag)",
                    onClick = {
                        showExportSheet = false
                        viewModel.exportCurrentPrintPsd()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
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
            preferredDiameterMm = pendingStarterDiameterMm,
            onDismiss = {
                pendingStarterDiameterMm = null
                viewModel.dismissQuickImportDialog()
            },
            onConfirmAndLayout = { dMm, ratio, strategy, count, unitMode, hGap, vGap, useOrigDpi, saveLib, customGroupName ->
                pendingStarterDiameterMm = null
                viewModel.confirmQuickImport(
                    asset = importedAsset,
                    diameterMm = dMm,
                    irisRatio = ratio,
                    fillStrategy = strategy,
                    desiredCount = count,
                    unitMode = unitMode,
                    hGapMm = hGap,
                    vGapMm = vGap,
                    useOriginalDpi1to1 = useOrigDpi,
                    alsoSaveToLibrary = saveLib,
                    customGroupName = customGroupName
                )
            }
        )
    }

    if (showBatchResizeDialog && state.assets.isNotEmpty()) {
        BatchResizeAllEyesDialog(
            assetCount = state.assets.size,
            initialHeightMm = state.assets.firstOrNull()?.nominalDiameterMm ?: 14f,
            onRestoreOriginalDpi = {
                showBatchResizeDialog = false
                viewModel.restoreAllAssetsOriginalPhysicalSize()
            },
            onConfirm = { heightMm ->
                showBatchResizeDialog = false
                viewModel.resizeAllAssets(heightMm)
            },
            onDismiss = { showBatchResizeDialog = false }
        )
    }

    resizingGroup?.let { grp ->
        BatchResizeAllEyesDialog(
            assetCount = grp.assets.size,
            initialHeightMm = grp.assets.firstOrNull()?.nominalDiameterMm ?: 14f,
            title = "修改分组「${grp.name}」大小",
            confirmLabel = "覆盖本组 (${grp.assets.size}款)",
            onRestoreOriginalDpi = {
                viewModel.restoreImportGroupOriginalPhysicalSize(grp.groupId)
                resizingGroup = null
            },
            onConfirm = { heightMm ->
                viewModel.resizeImportGroup(grp.groupId, heightMm)
                resizingGroup = null
            },
            onDismiss = { resizingGroup = null }
        )
    }

    renamingGroup?.let { grp ->
        AlertDialog(
            onDismissRequest = { renamingGroup = null },
            title = { Text("重命名眼珠分组") },
            text = {
                OutlinedTextField(
                    value = renameGroupInput,
                    onValueChange = { renameGroupInput = it },
                    label = { Text("分组名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                StudioPrimaryButton(
                    text = "保存名称",
                    enabled = renameGroupInput.trim().isNotEmpty(),
                    onClick = {
                        viewModel.renameImportGroup(grp.groupId, renameGroupInput)
                        renamingGroup = null
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { renamingGroup = null }) { Text("取消") }
            }
        )
    }

    eyeBaseEditingGroup?.let { grp ->
        val sample = grp.assets.firstOrNull()
        var modeIdx by remember(grp) {
            mutableIntStateOf(
                when (sample?.eyeBaseEnabledOverride) {
                    true -> 1
                    false -> 2
                    null -> 0
                }
            )
        }
        var diamMm by remember(grp) {
            mutableFloatStateOf(
                sample?.eyeBaseDiameterMmOverride ?: state.config.eyeBase.defaultDiameterMm
            )
        }
        AlertDialog(
            onDismissRequest = { eyeBaseEditingGroup = null },
            title = { Text("分组眼底垫片 · ${grp.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "可为本组 ${grp.assets.size} 款眼珠单独覆盖全局同心眼底设置：",
                        fontSize = 12.sp,
                        color = palette.textSecondary
                    )
                    StudioSegmentedSelector(
                        options = listOf(0, 1, 2),
                        selected = modeIdx,
                        labelOf = {
                            when (it) {
                                0 -> "跟随全局(${if (state.config.eyeBase.enabled) "开" else "关"})"
                                1 -> "强制开启"
                                else -> "强制关闭"
                            }
                        },
                        onSelect = { modeIdx = it }
                    )
                    if (modeIdx == 1 || (modeIdx == 0 && state.config.eyeBase.enabled)) {
                        StudioSliderRow(
                            label = "本组眼底直径",
                            valueText = "${"%.1f".format(diamMm)} mm",
                            value = diamMm,
                            valueRange = 4f..30f,
                            onValueChange = { diamMm = it }
                        )
                    }
                }
            },
            confirmButton = {
                StudioPrimaryButton(
                    text = "应用到本组",
                    onClick = {
                        val enOverride = when (modeIdx) {
                            1 -> true
                            2 -> false
                            else -> null
                        }
                        val dOverride = if (modeIdx == 1) diamMm else null
                        viewModel.setImportGroupEyeBaseOverride(grp.groupId, enOverride, dOverride)
                        eyeBaseEditingGroup = null
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { eyeBaseEditingGroup = null }) { Text("取消") }
            }
        )
    }

    if (state.showEyeLibrarySheet) {
        EyeLibrarySheet(
            groups = state.eyeLibraryGroups,
            onDismiss = { viewModel.setShowEyeLibrarySheet(false) },
            onImportGroupToWorkspace = { grp -> viewModel.importFromEyeLibrary(grp, null) },
            onImportSelectedItemsToWorkspace = { grp, ids -> viewModel.importFromEyeLibrary(grp, ids) },
            onRenameGroup = viewModel::renameEyeLibraryGroup,
            onDeleteGroup = viewModel::deleteEyeLibraryGroup,
            onDeleteItem = viewModel::deleteEyeLibraryItem,
            onDirectImportImagesToLibrary = { uris -> viewModel.importImageUrisDirectlyToEyeLibrary(uris) }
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
            globalEyeBase = state.config.eyeBase,
            globalPairRightEyeMirror = state.config.pairRightEyeMirror,
            isPairUnitMode = state.config.unitMode == LayoutUnitMode.PAIR,
            colorMode = state.config.colorMode,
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
            onSaveToLibrary = {
                viewModel.saveSingleAssetToEyeLibrary(asset)
                viewModel.openFissionEditor(null)
            },
            onDuplicateAsset = { mirror ->
                viewModel.duplicateAsset(asset.id, mirrorHorizontally = mirror)
            },
            onSplitPairedAsset = {
                viewModel.splitPairedAssetIntoSingles(asset.id)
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

    val savePsdLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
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
                                when {
                                    feedback.mimeType == "application/pdf" -> savePdfLauncher.launch(feedback.file.name)
                                    feedback.file.name.endsWith(".psd", ignoreCase = true) ||
                                        feedback.file.name.endsWith(".psb", ignoreCase = true) ||
                                        feedback.file.name.endsWith(".lumiiris", ignoreCase = true) ||
                                        feedback.mimeType == "application/zip" ||
                                        feedback.mimeType == "application/octet-stream" -> savePsdLauncher.launch(feedback.file.name)
                                    else -> savePngLauncher.launch(feedback.file.name)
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

internal fun formatDiameterLabel(mm: Float): String {
    val rounded = kotlin.math.round(mm)
    return if (kotlin.math.abs(mm - rounded) < 0.05f) {
        "${rounded.toInt()}mm"
    } else {
        "${"%.1f".format(mm)}mm"
    }
}

internal fun formatWeightLabel(w: Float): String {
    val snapped = kotlin.math.round(w * 2f) / 2f
    return if (kotlin.math.abs(snapped - kotlin.math.round(snapped)) < 0.05f) {
        "${snapped.toInt()}×"
    } else {
        "${"%.1f".format(snapped)}×"
    }
}

@Composable
internal fun GroupActionsDropdownMenu(
    expanded: Boolean,
    group: WorkspaceAssetGroupSummary,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onToggleEnabled: () -> Unit,
    onWeightDelta: (Float) -> Unit,
    onResizeGroup: () -> Unit,
    onEditEyeBase: () -> Unit,
    onSaveToLibrary: () -> Unit,
    onDeleteGroup: () -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text("重命名分组") },
            onClick = { onDismiss(); onRename() }
        )
        DropdownMenuItem(
            text = { Text(if (group.allEnabled) "暂停本组排版" else "恢复本组排版") },
            onClick = { onDismiss(); onToggleEnabled() }
        )
        DropdownMenuItem(
            text = { Text("本组权重 +0.5×（当前均值 ${formatWeightLabel(group.avgWeight)}）") },
            onClick = { onDismiss(); onWeightDelta(0.5f) }
        )
        DropdownMenuItem(
            text = { Text("本组权重 -0.5×") },
            onClick = { onDismiss(); onWeightDelta(-0.5f) }
        )
        DropdownMenuItem(
            text = { Text("本组改大小 / 1:1 原图尺寸") },
            onClick = { onDismiss(); onResizeGroup() }
        )
        DropdownMenuItem(
            text = { Text("本组同心眼底设置") },
            onClick = { onDismiss(); onEditEyeBase() }
        )
        DropdownMenuItem(
            text = { Text("存入常驻眼珠库") },
            onClick = { onDismiss(); onSaveToLibrary() }
        )
        DropdownMenuItem(
            text = { Text("删除整组 (${group.assets.size}款)", color = Color(0xFFDC2626)) },
            onClick = { onDismiss(); onDeleteGroup() }
        )
    }
}

@Composable
internal fun SlimPhoneEyeAvatar(
    asset: EyeAsset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    val avatarReq = remember(asset.localBitmapPath) {
        ImageRequest.Builder(context)
            .data(File(asset.localBitmapPath))
            .size(112)
            .build()
    }
    val hasCustomWeight = kotlin.math.abs(asset.effectiveLayoutWeight - 1f) > 0.05f

    Box(
        modifier = modifier
            .size(38.dp)
            .studioBounceClick(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = avatarReq,
            contentDescription = asset.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(34.dp)
                .alpha(if (asset.enabled) 1f else 0.36f)
                .clip(CircleShape)
                .background(palette.surfaceElevated.copy(alpha = 0.55f))
                .border(
                    width = if (selected) 2.dp else 0.8.dp,
                    color = if (selected) palette.primary else palette.divider,
                    shape = CircleShape
                )
        )
        if (!asset.enabled) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color(0xCC111827),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Text(
                    text = "停",
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 3.dp)
                )
            }
        } else if (hasCustomWeight) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = palette.primary,
                modifier = Modifier.align(Alignment.BottomEnd)
            ) {
                Text(
                    text = formatWeightLabel(asset.effectiveLayoutWeight),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.onPrimary,
                    modifier = Modifier.padding(horizontal = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun QuickTuneFloatingCard(
    activeTab: Int,
    config: com.bjd.iriscraft.core.model.LayoutConfig,
    onSelectTab: (Int) -> Unit,
    onDismiss: () -> Unit,
    onUpdateConfig: (Boolean, (com.bjd.iriscraft.core.model.LayoutConfig) -> com.bjd.iriscraft.core.model.LayoutConfig) -> Unit,
    onOpenFullInspector: () -> Unit
) {
    val palette = LocalStudioPalette.current

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.cardBackground.copy(alpha = 0.95f),
        shadowElevation = 10.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(0.6.dp, palette.divider, RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StudioSegmentedSelector(
                    options = listOf(0, 1, 2),
                    selected = activeTab,
                    labelOf = {
                        when (it) {
                            0 -> "间距"
                            1 -> "同心眼底"
                            else -> "模式·色彩"
                        }
                    },
                    onSelect = onSelectTab,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "收起快调",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            when (activeTab) {
                0 -> {
                    StudioSliderRow(
                        label = "横/纵统一间距",
                        valueText = "${"%.1f".format(config.horizontalGapMm)} mm",
                        value = config.horizontalGapMm,
                        valueRange = 0f..20f,
                        onValueChange = { g ->
                            onUpdateConfig(false) { it.copy(horizontalGapMm = g, verticalGapMm = g) }
                        }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(2f, 5f, 8f).forEach { gap ->
                            StudioChip(
                                label = "${gap.toInt()}mm",
                                selected = kotlin.math.abs(config.horizontalGapMm - gap) < 0.2f &&
                                    kotlin.math.abs(config.verticalGapMm - gap) < 0.2f,
                                onClick = {
                                    onUpdateConfig(false) { it.copy(horizontalGapMm = gap, verticalGapMm = gap) }
                                }
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        StudioChip(
                            label = if (config.safeSpacingGuardEnabled) "防重叠:开" else "防重叠:关",
                            selected = config.safeSpacingGuardEnabled,
                            onClick = {
                                onUpdateConfig(false) { it.copy(safeSpacingGuardEnabled = !it.safeSpacingGuardEnabled) }
                            }
                        )
                    }
                }

                1 -> {
                    val eb = config.eyeBase
                    StudioSwitchRow(
                        title = "启用同心眼底垫片",
                        checked = eb.enabled,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(enabled = en)) }
                        }
                    )
                    if (eb.enabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(12f, 14f, 16f, 18f, 20f).forEach { d ->
                                StudioChip(
                                    label = "${d.toInt()}mm",
                                    selected = kotlin.math.abs(eb.defaultDiameterMm - d) < 0.1f,
                                    onClick = {
                                        onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(defaultDiameterMm = d)) }
                                    }
                                )
                            }
                        }
                        StudioSliderRow(
                            label = "眼底直径",
                            valueText = "${"%.1f".format(eb.defaultDiameterMm)} mm",
                            value = eb.defaultDiameterMm,
                            valueRange = 4f..30f,
                            onValueChange = { d ->
                                onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(defaultDiameterMm = d)) }
                            }
                        )
                    }
                }

                else -> {
                    StudioSegmentedSelector(
                        options = OutputColorMode.entries,
                        selected = config.colorMode,
                        labelOf = { it.displayName },
                        onSelect = { cm -> onUpdateConfig(false) { it.copy(colorMode = cm) } }
                    )
                    StudioSegmentedSelector(
                        options = LayoutUnitMode.entries,
                        selected = config.unitMode,
                        labelOf = { it.displayName },
                        onSelect = { u -> onUpdateConfig(false) { it.copy(unitMode = u) } }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StudioSegmentedSelector(
                            options = FillStrategy.entries,
                            selected = config.fillStrategy,
                            labelOf = { it.displayName },
                            onSelect = { f -> onUpdateConfig(true) { it.copy(fillStrategy = f) } },
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onOpenFullInspector,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text("更多", fontSize = 11.sp, color = palette.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabletGroupHeaderRow(
    group: WorkspaceAssetGroupSummary,
    collapsed: Boolean,
    onToggleCollapse: () -> Unit,
    onRename: () -> Unit,
    onToggleEnabled: () -> Unit,
    onWeightDelta: (Float) -> Unit,
    onResizeGroup: () -> Unit,
    onEditEyeBase: () -> Unit,
    onSaveToLibrary: () -> Unit,
    onDeleteGroup: () -> Unit
) {
    val palette = LocalStudioPalette.current
    var menuExpanded by remember { mutableStateOf(false) }

    Box {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = palette.surfaceElevated.copy(alpha = 0.72f),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleCollapse)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (collapsed) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                    contentDescription = null,
                    tint = palette.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(3.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        group.name,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${group.enabledCount}/${group.assets.size}启用 · 均值${formatWeightLabel(group.avgWeight)}",
                        fontSize = 9.sp,
                        color = palette.textSecondary
                    )
                }
                IconButton(onClick = onSaveToLibrary, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = "存入眼珠库", tint = palette.primary, modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "分组菜单", tint = palette.textSecondary, modifier = Modifier.size(15.dp))
                }
            }
        }
        GroupActionsDropdownMenu(
            expanded = menuExpanded,
            group = group,
            onDismiss = { menuExpanded = false },
            onRename = onRename,
            onToggleEnabled = onToggleEnabled,
            onWeightDelta = onWeightDelta,
            onResizeGroup = onResizeGroup,
            onEditEyeBase = onEditEyeBase,
            onSaveToLibrary = onSaveToLibrary,
            onDeleteGroup = onDeleteGroup
        )
    }
}

@Composable
private fun AssetThumbnailCard(
    asset: EyeAsset,
    selected: Boolean,
    onSelect: () -> Unit,
    onToggleEnabled: () -> Unit,
    onWeightDelta: (Float) -> Unit,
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
            .alpha(if (asset.enabled) 1f else 0.52f)
            .border(
                width = if (selected) 2.dp else 0.5.dp,
                color = if (selected) palette.primary else palette.divider,
                shape = RoundedCornerShape(14.dp)
            )
            .studioBounceClick(onClick = onSelect)
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = thumbReq,
                    contentDescription = asset.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.surfaceElevated.copy(alpha = 0.45f))
                )
                Spacer(Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${asset.code} ${asset.name}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${formatDiameterLabel(asset.nominalDiameterMm)} · ${if (asset.isPairedAsset) "成对" else "单颗"}",
                        fontSize = 10.sp,
                        color = palette.textSecondary
                    )
                }
                IconButton(onClick = onToggleEnabled, modifier = Modifier.size(24.dp)) {
                    Icon(
                        if (asset.enabled) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        contentDescription = if (asset.enabled) "暂停排版" else "恢复排版",
                        tint = if (asset.enabled) palette.primary else palette.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Rounded.Palette, contentDescription = "调色/裂变/尺寸", tint = palette.primary, modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = onRemove, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "移除", tint = palette.textSecondary, modifier = Modifier.size(14.dp))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("占比权重", fontSize = 10.sp, color = palette.textSecondary)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = palette.surfaceElevated,
                        modifier = Modifier.clickable { onWeightDelta(-0.5f) }
                    ) {
                        Icon(Icons.Rounded.Remove, contentDescription = "降低权重", tint = palette.textPrimary, modifier = Modifier.padding(2.dp).size(14.dp))
                    }
                    Text(
                        formatWeightLabel(asset.effectiveLayoutWeight),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (asset.effectiveLayoutWeight > 1.01f) palette.primary else palette.textPrimary
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = palette.surfaceElevated,
                        modifier = Modifier.clickable { onWeightDelta(0.5f) }
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "提高权重", tint = palette.primary, modifier = Modifier.padding(2.dp).size(14.dp))
                    }
                }
            }
        }
    }
}


