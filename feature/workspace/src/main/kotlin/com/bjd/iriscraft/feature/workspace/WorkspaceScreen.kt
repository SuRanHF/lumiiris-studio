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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Print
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
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSliderRow
import com.bjd.iriscraft.core.designsystem.StudioTopBar
import com.bjd.iriscraft.core.designsystem.studioBounceClick
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.OutputColorMode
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
    var renamingGroup by remember { mutableStateOf<WorkspaceAssetGroupSummary?>(null) }
    var renameGroupInput by remember { mutableStateOf("") }
    var resizingGroup by remember { mutableStateOf<WorkspaceAssetGroupSummary?>(null) }
    var eyeBaseEditingGroup by remember { mutableStateOf<WorkspaceAssetGroupSummary?>(null) }
    val tabletCollapsedGroupIds = remember { mutableStateMapOf<String, Boolean>() }

    val assetGroups = remember(state.assets) { state.assets.groupedByImportOrder() }
    val displayedPhoneAssets = remember(state.assets, state.selectedImportGroupId) {
        val fid = state.selectedImportGroupId
        if (fid.isNullOrBlank()) state.assets
        else state.assets.filter { it.effectiveImportGroupId == fid }
    }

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
                                modifier = Modifier.weight(1f)
                            )
                            StudioPrimaryButton(
                                text = if (state.eyeLibraryGroups.isNotEmpty()) "眼珠库(${state.eyeLibraryGroups.size})" else "眼珠库",
                                secondary = true,
                                onClick = { viewModel.setShowEyeLibrarySheet(true) },
                                modifier = Modifier.weight(1f)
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
                // Phone / Portrait Compact Grouped Workbench (2-row collapsible strip)
                Column(modifier = Modifier.fillMaxSize()) {
                    // Row 1: Import + Eye Library + Group Filter Pills (with per-group actions menu)
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        item(key = "act_import") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.primary.copy(alpha = 0.14f),
                                modifier = Modifier.clickable(onClick = launchImport)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null, tint = palette.primary, modifier = Modifier.size(16.dp))
                                    Text("导入图/PSD", fontSize = 11.sp, color = palette.primary, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        item(key = "act_library") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.primary.copy(alpha = 0.10f),
                                modifier = Modifier
                                    .border(0.6.dp, palette.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                    .clickable { viewModel.setShowEyeLibrarySheet(true) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Rounded.FolderSpecial, contentDescription = null, tint = palette.primary, modifier = Modifier.size(16.dp))
                                    Text(
                                        if (state.eyeLibraryGroups.isNotEmpty()) "眼珠库(${state.eyeLibraryGroups.size})" else "眼珠库",
                                        fontSize = 11.sp,
                                        color = palette.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        if (state.assets.isNotEmpty()) {
                            item(key = "act_collapse") {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.surfaceElevated,
                                    modifier = Modifier.clickable { viewModel.toggleTopAssetRowExpanded() }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Icon(
                                            if (state.isTopAssetRowExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                            contentDescription = "展开/收起眼珠条",
                                            tint = palette.textPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            if (state.isTopAssetRowExpanded) "收起" else "展开(${state.assets.size})",
                                            fontSize = 10.sp,
                                            color = palette.textPrimary,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                            if (assetGroups.size > 1) {
                                item(key = "grp_all") {
                                    val allSel = state.selectedImportGroupId == null
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (allSel) palette.primary else palette.cardBackground,
                                        modifier = Modifier
                                            .border(0.6.dp, if (allSel) palette.primary else palette.divider, RoundedCornerShape(12.dp))
                                            .clickable { viewModel.selectImportGroupFilter(null) }
                                    ) {
                                        Text(
                                            "全部 (${state.assets.size})",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (allSel) palette.onPrimary else palette.textPrimary,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                            items(assetGroups, key = { "pgrp_${it.groupId}" }) { group ->
                                PhoneGroupPill(
                                    group = group,
                                    selected = state.selectedImportGroupId == group.groupId,
                                    onSelect = {
                                        val next = if (state.selectedImportGroupId == group.groupId) null else group.groupId
                                        viewModel.selectImportGroupFilter(next)
                                    },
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
                            item(key = "act_resize_all") {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.surfaceElevated,
                                    modifier = Modifier.clickable { showBatchResizeDialog = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(Icons.Rounded.Tune, contentDescription = "统一改大小", tint = palette.primary, modifier = Modifier.size(15.dp))
                                        Text("改大小", fontSize = 10.sp, color = palette.primary, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                            item(key = "act_clear_all") {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFFEF4444).copy(alpha = 0.12f),
                                    modifier = Modifier.clickable { showClearConfirmDialog = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "一键清空", tint = Color(0xFFEF4444), modifier = Modifier.size(15.dp))
                                        Text("清空", fontSize = 10.sp, color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }

                    // Row 2: Collapsible Horizontal Eye Cards with inline enable & weight stepper
                    AnimatedVisibility(visible = state.isTopAssetRowExpanded && displayedPhoneAssets.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(displayedPhoneAssets, key = { it.id }) { asset ->
                                CompactPhoneAssetPill(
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
            onDismiss = viewModel::dismissQuickImportDialog,
            onConfirmAndLayout = { dMm, ratio, strategy, count, unitMode, hGap, vGap, useOrigDpi, saveLib, customGroupName ->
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

private fun formatDiameterLabel(mm: Float): String {
    val rounded = kotlin.math.round(mm)
    return if (kotlin.math.abs(mm - rounded) < 0.05f) {
        "${rounded.toInt()}mm"
    } else {
        "${"%.1f".format(mm)}mm"
    }
}

private fun formatWeightLabel(w: Float): String {
    val snapped = kotlin.math.round(w * 2f) / 2f
    return if (kotlin.math.abs(snapped - kotlin.math.round(snapped)) < 0.05f) {
        "${snapped.toInt()}×"
    } else {
        "${"%.1f".format(snapped)}×"
    }
}

@Composable
private fun GroupActionsDropdownMenu(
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
private fun PhoneGroupPill(
    group: WorkspaceAssetGroupSummary,
    selected: Boolean,
    onSelect: () -> Unit,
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
    val allPaused = group.enabledCount == 0

    Box {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = when {
                selected -> palette.primary.copy(alpha = 0.16f)
                allPaused -> palette.surfaceElevated.copy(alpha = 0.5f)
                else -> palette.cardBackground
            },
            modifier = Modifier
                .border(
                    width = if (selected) 1.5.dp else 0.6.dp,
                    color = if (selected) palette.primary else palette.divider,
                    shape = RoundedCornerShape(12.dp)
                )
                .clickable(onClick = onSelect)
        ) {
            Row(
                modifier = Modifier.padding(start = 9.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = group.name.take(10),
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (allPaused) palette.textSecondary else palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${group.enabledCount}/${group.assets.size}",
                    fontSize = 10.sp,
                    color = if (selected) palette.primary else palette.textSecondary
                )
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(22.dp)
                ) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = "分组操作",
                        tint = if (selected) palette.primary else palette.textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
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

@Composable
private fun CompactPhoneAssetPill(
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
    val pillThumbReq = remember(asset.localBitmapPath) {
        ImageRequest.Builder(context)
            .data(File(asset.localBitmapPath))
            .size(128)
            .build()
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.cardBackground,
        modifier = modifier
            .alpha(if (asset.enabled) 1f else 0.50f)
            .border(
                width = if (selected) 2.dp else 0.5.dp,
                color = if (selected) palette.primary else palette.divider,
                shape = RoundedCornerShape(14.dp)
            )
            .studioBounceClick(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            AsyncImage(
                model = pillThumbReq,
                contentDescription = asset.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surfaceElevated.copy(alpha = 0.45f))
                    .clickable(onClick = onToggleEnabled)
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    if (asset.isPairedAsset) "${asset.code} 成对" else asset.code,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
                Text(
                    formatDiameterLabel(asset.nominalDiameterMm) + if (!asset.enabled) " 停" else "",
                    fontSize = 9.sp,
                    color = palette.textSecondary
                )
            }
            // Compact inline weight stepper (- 1× +)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = palette.surfaceElevated.copy(alpha = 0.7f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        Icons.Rounded.Remove,
                        contentDescription = "降权重",
                        tint = palette.textSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { onWeightDelta(-0.5f) }
                    )
                    Text(
                        formatWeightLabel(asset.effectiveLayoutWeight),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (asset.effectiveLayoutWeight > 1.01f) palette.primary else palette.textPrimary
                    )
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = "加权重",
                        tint = palette.primary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { onWeightDelta(0.5f) }
                    )
                }
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = "编辑/裂变", tint = palette.primary, modifier = Modifier.size(14.dp))
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "删除眼珠", tint = Color(0xFFEF4444), modifier = Modifier.size(14.dp))
            }
        }
    }
}
