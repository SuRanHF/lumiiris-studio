package com.bjd.iriscraft.feature.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.LocalUiStyle
import com.bjd.iriscraft.core.designsystem.StudioChip
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioAnimatedUndoRedoIcon
import com.bjd.iriscraft.core.designsystem.StudioSliderRow
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.designsystem.spotlightTarget
import com.bjd.iriscraft.core.designsystem.studioBounceClick
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPage
import com.bjd.iriscraft.core.model.OutputColorMode
import com.bjd.iriscraft.core.model.UiDesignStyle
import com.bjd.iriscraft.core.model.WorkMode
import com.bjd.iriscraft.core.model.WorkspaceLayoutScheme
import java.io.File

/**
 * Compact 1-tap dropdown chip embedded across all 4 workspace layouts so users can live-switch
 * between Classic / Scheme A / Scheme B / Scheme C right on the canvas without losing state.
 */
@Composable
internal fun WorkspaceSchemeSwitcherChip(
    currentScheme: WorkspaceLayoutScheme,
    onSelectScheme: (WorkspaceLayoutScheme) -> Unit,
    containerColor: Color? = null,
    contentColor: Color? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    var expanded by remember { mutableStateOf(false) }
    val bg = containerColor ?: palette.primary.copy(alpha = 0.12f)
    val fg = contentColor ?: palette.primary

    Box(modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = bg,
            modifier = Modifier
                .border(0.6.dp, fg.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                .clickable { expanded = true }
        ) {
            Row(
                modifier = Modifier.padding(start = 7.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    Icons.Rounded.Dashboard,
                    contentDescription = "切换四版布局",
                    tint = fg,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = currentScheme.shortName,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = fg,
                    maxLines = 1
                )
                Icon(
                    Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(13.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            WorkspaceLayoutScheme.entries.forEach { scheme ->
                val active = scheme == currentScheme
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = scheme.displayName,
                                    fontSize = 13.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) palette.primary else palette.textPrimary
                                )
                                Text(
                                    text = scheme.subtitle,
                                    fontSize = 11.sp,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (active) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = "当前方案",
                                    tint = palette.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelectScheme(scheme)
                    }
                )
            }
        }
    }
}

/**
 * Shared "More Workshop" bottom sheet for Scheme A (Canvas-First) and Scheme C (Darkroom Pro),
 * preserving 100% access to Try-On, Showcase, Full Inspector, Import, Settings, and Project Save
 * while keeping the primary workspace screen completely uncluttered.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SchemeMoreWorkshopSheet(
    currentScheme: WorkspaceLayoutScheme,
    onDismiss: () -> Unit,
    onSelectScheme: (WorkspaceLayoutScheme) -> Unit,
    onNavigateToTryOn: () -> Unit,
    onNavigateToShowcase: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onOpenFullInspector: () -> Unit,
    onImportFiles: () -> Unit,
    onSaveProject: () -> Unit
) {
    val palette = LocalStudioPalette.current

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "工坊导航与全部入口",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                WorkshopTileCard(
                    icon = Icons.Rounded.Visibility,
                    title = "2.5D 试戴室",
                    subtitle = "素头开眼实时预览",
                    onClick = { onDismiss(); onNavigateToTryOn() },
                    modifier = Modifier.weight(1f)
                )
                WorkshopTileCard(
                    icon = Icons.Rounded.GridView,
                    title = "展示色卡图",
                    subtitle = "九宫格 / 水印 / PSD",
                    onClick = { onDismiss(); onNavigateToShowcase() },
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                WorkshopTileCard(
                    icon = Icons.Rounded.Tune,
                    title = "完整参数面板",
                    subtitle = "纸张 / 光学 / 辅线 / 预设",
                    onClick = { onDismiss(); onOpenFullInspector() },
                    modifier = Modifier.weight(1f)
                )
                WorkshopTileCard(
                    icon = Icons.Rounded.AddPhotoAlternate,
                    title = "导入图 / PSD",
                    subtitle = "支持多图自动拆分与分层",
                    onClick = { onDismiss(); onImportFiles() },
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                WorkshopTileCard(
                    icon = Icons.Rounded.Settings,
                    title = "风格与检查更新",
                    subtitle = "4 套外观 / 主题 / 存储",
                    onClick = { onDismiss(); onNavigateToSettings() },
                    modifier = Modifier.weight(1f)
                )
                WorkshopTileCard(
                    icon = Icons.Rounded.Save,
                    title = "保存工程草稿",
                    subtitle = "随时载入历史排版工程",
                    onClick = { onDismiss(); onSaveProject() },
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = palette.divider)

            Text(
                text = "切换工作台四版布局",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textSecondary
            )
            StudioSegmentedSelector(
                options = WorkspaceLayoutScheme.entries,
                selected = currentScheme,
                labelOf = { it.shortName },
                onSelect = { scheme ->
                    onDismiss()
                    onSelectScheme(scheme)
                }
            )
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun WorkshopTileCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surfaceElevated.copy(alpha = 0.85f),
        modifier = modifier
            .border(0.6.dp, palette.divider, RoundedCornerShape(16.dp))
            .studioBounceClick(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(20.dp))
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
            Text(subtitle, fontSize = 10.5.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Scheme 1: CLASSIC (v2.1.0 Original 2-Row Collapsible Cards + Floating Params/Layout Row).
 */
@Composable
internal fun ClassicPhoneWorkspaceBody(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    currentPage: LayoutPage,
    assetGroups: List<WorkspaceAssetGroupSummary>,
    bottomBarInsetPadding: PaddingValues,
    onImportFiles: () -> Unit,
    onOpenEyeLibrary: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenBatchResize: () -> Unit,
    onOpenClearConfirm: () -> Unit,
    onRenameGroup: (WorkspaceAssetGroupSummary) -> Unit,
    onResizeGroup: (WorkspaceAssetGroupSummary) -> Unit,
    onEditGroupEyeBase: (WorkspaceAssetGroupSummary) -> Unit,
    onNavigateToShowcase: () -> Unit,
    onOpenQuickOrderSheet: () -> Unit = {},
    onOpenOnboarding: () -> Unit = {},
    onCanvasInteractingChange: (Boolean) -> Unit
) {
    val palette = LocalStudioPalette.current
    val displayedAssets = remember(state.assets, state.selectedImportGroupId) {
        val fid = state.selectedImportGroupId
        if (fid.isNullOrBlank()) state.assets else state.assets.filter { it.effectiveImportGroupId == fid }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Row 1: Import + Eye Library + Collapse + Group Filter Pills + Resize + Clear
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            item(key = "cls_import") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.primary.copy(alpha = 0.14f),
                    modifier = Modifier
                        .spotlightTarget("import")
                        .clickable(onClick = onImportFiles)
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
            item(key = "cls_library") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.primary.copy(alpha = 0.10f),
                    modifier = Modifier
                        .spotlightTarget("library")
                        .border(0.6.dp, palette.primary.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenEyeLibrary)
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
                item(key = "cls_collapse") {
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
                                contentDescription = null,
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
                    item(key = "cls_grp_all") {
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
                items(assetGroups, key = { "cls_grp_${it.groupId}" }) { group ->
                    ClassicGroupPill(
                        group = group,
                        selected = state.selectedImportGroupId == group.groupId,
                        onSelect = {
                            val next = if (state.selectedImportGroupId == group.groupId) null else group.groupId
                            viewModel.selectImportGroupFilter(next)
                        },
                        onRename = { onRenameGroup(group) },
                        onToggleEnabled = { viewModel.toggleImportGroupEnabled(group.groupId) },
                        onWeightDelta = { delta -> viewModel.adjustImportGroupWeight(group.groupId, delta) },
                        onResizeGroup = { onResizeGroup(group) },
                        onEditEyeBase = { onEditGroupEyeBase(group) },
                        onSaveToLibrary = { viewModel.saveImportGroupToEyeLibrary(group.groupId) },
                        onDeleteGroup = { viewModel.removeImportGroup(group.groupId) }
                    )
                }
                item(key = "cls_resize") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surfaceElevated,
                        modifier = Modifier.clickable(onClick = onOpenBatchResize)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, tint = palette.primary, modifier = Modifier.size(15.dp))
                            Text("改大小", fontSize = 10.sp, color = palette.primary, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                item(key = "cls_clear") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFEF4444).copy(alpha = 0.12f),
                        modifier = Modifier.clickable(onClick = onOpenClearConfirm)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = Color(0xFFEF4444), modifier = Modifier.size(15.dp))
                            Text("清空", fontSize = 10.sp, color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Row 2: Original Horizontal Eye Cards
        AnimatedVisibility(visible = state.isTopAssetRowExpanded && displayedAssets.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                items(displayedAssets, key = { it.id }) { asset ->
                    ClassicAssetPill(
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

        // Canvas + Classic Floating Params/Layout Row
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
                onOpenQuickOrderSheet = onOpenQuickOrderSheet,
                onQuickImport = onImportFiles,
                onQuickOpenLibrary = onOpenEyeLibrary,
                onOpenOnboarding = onOpenOnboarding,
                onInteractingChange = onCanvasInteractingChange,
                bottomOverlayPadding = bottomBarInsetPadding.calculateBottomPadding() + 62.dp,
                modifier = Modifier.fillMaxSize()
            )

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
                    modifier = Modifier
                        .spotlightTarget("params")
                        .studioBounceClick(withHaptic = true, onClick = onOpenInspector)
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
                        if (state.assets.isEmpty()) onImportFiles()
                        else viewModel.runOneClickLayout()
                    }
                )
                if (state.config.workMode == WorkMode.SHOWCASE) {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = palette.cardBackground.copy(alpha = 0.95f),
                        shadowElevation = 6.dp,
                        modifier = Modifier.clickable(onClick = onNavigateToShowcase)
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

@Composable
private fun ClassicGroupPill(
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
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(22.dp)) {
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
private fun ClassicAssetPill(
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
        ImageRequest.Builder(context).data(File(asset.localBitmapPath)).size(128).build()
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
            Surface(shape = RoundedCornerShape(8.dp), color = palette.surfaceElevated.copy(alpha = 0.7f)) {
                Row(
                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        Icons.Rounded.Remove,
                        contentDescription = "降权重",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(16.dp).clickable { onWeightDelta(-0.5f) }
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
                        modifier = Modifier.size(16.dp).clickable { onWeightDelta(0.5f) }
                    )
                }
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = "编辑", tint = palette.primary, modifier = Modifier.size(14.dp))
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "删除", tint = Color(0xFFEF4444), modifier = Modifier.size(14.dp))
            }
        }
    }
}

/**
 * Scheme 2: CANVAS_FIRST (方案 A · 极简画布优先 — Procreate / 醒图风格).
 * Replaces global 4-Tab dock on workspace tab with a single-layer 5-key unified tool dock,
 * dedicating ~81% of portrait height to the live A4 print canvas!
 */
@Composable
internal fun CanvasFirstPhoneWorkspace(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    currentPage: LayoutPage,
    assetGroups: List<WorkspaceAssetGroupSummary>,
    selectedAsset: EyeAsset?,
    currentScheme: WorkspaceLayoutScheme,
    onSelectScheme: (WorkspaceLayoutScheme) -> Unit,
    onOpenGroupSheet: () -> Unit,
    onOpenEyeLibrary: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenMoreWorkshop: () -> Unit,
    onImportFiles: () -> Unit,
    onOpenQuickOrderSheet: () -> Unit = {},
    onOpenOnboarding: () -> Unit = {},
    onCanvasInteractingChange: (Boolean) -> Unit
) {
    val palette = LocalStudioPalette.current
    val style = LocalUiStyle.current
    // null | "weight" | "eyebase" | "gap"
    var activeTool by remember { mutableStateOf<String?>(null) }
    var schemeAUndoNonce by remember { mutableIntStateOf(0) }
    var schemeARedoNonce by remember { mutableIntStateOf(0) }
    val dockFloating = style != UiDesignStyle.CUPERTINO

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        // Ultra-slim Single-Row Header (~46dp + statusBar)
        Surface(
            color = palette.cardBackground.copy(alpha = 0.94f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.statusBarsPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.surfaceElevated.copy(alpha = 0.9f),
                        modifier = Modifier.studioBounceClick(onClick = onOpenGroupSheet)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = "${assetGroups.size}组·${state.plan.statistics.totalActiveItems}颗",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                            Icon(Icons.Rounded.ExpandMore, contentDescription = "管理分组", tint = palette.textSecondary, modifier = Modifier.size(15.dp))
                        }
                    }

                    WorkspaceSchemeSwitcherChip(
                        currentScheme = currentScheme,
                        onSelectScheme = onSelectScheme
                    )

                    Spacer(Modifier.weight(1f))

                    IconButton(
                        onClick = {
                            schemeAUndoNonce++
                            viewModel.undo()
                        },
                        enabled = state.canUndo,
                        modifier = Modifier.size(28.dp)
                    ) {
                        StudioAnimatedUndoRedoIcon(
                            isRedo = false,
                            triggerNonce = schemeAUndoNonce,
                            tint = if (state.canUndo) palette.textPrimary else palette.textSecondary.copy(alpha = 0.35f),
                            size = 17.dp
                        )
                    }
                    IconButton(
                        onClick = {
                            schemeARedoNonce++
                            viewModel.redo()
                        },
                        enabled = state.canRedo,
                        modifier = Modifier.size(28.dp)
                    ) {
                        StudioAnimatedUndoRedoIcon(
                            isRedo = true,
                            triggerNonce = schemeARedoNonce,
                            tint = if (state.canRedo) palette.textPrimary else palette.textSecondary.copy(alpha = 0.35f),
                            size = 17.dp
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.primary.copy(alpha = 0.14f),
                        modifier = Modifier.studioBounceClick(withHaptic = true) {
                            if (state.assets.isEmpty()) onImportFiles()
                            else viewModel.runOneClickLayout()
                        }
                    ) {
                        Text(
                            text = "排好",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.primary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.primary,
                        modifier = Modifier
                            .spotlightTarget("export")
                            .studioBounceClick(withHaptic = true, onClick = onOpenExport)
                    ) {
                        Text(
                            text = "导出",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.onPrimary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
            }
        }

        // Status Toast Banner
        WorkspaceStatusBanner(state = state, onClear = viewModel::clearStatusMessage)

        // Hero Full-Bleed Canvas (~81% height)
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
                onOpenQuickOrderSheet = onOpenQuickOrderSheet,
                onQuickImport = onImportFiles,
                onQuickOpenLibrary = onOpenEyeLibrary,
                onOpenOnboarding = onOpenOnboarding,
                onInteractingChange = onCanvasInteractingChange,
                bottomOverlayPadding = if (activeTool != null) 78.dp else 16.dp,
                modifier = Modifier.fillMaxSize()
            )

            // Unobstructed Bottom Floating Quick-Tool Strip (Weight OR EyeBase/Gap)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                AnimatedVisibility(
                    visible = activeTool != null,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = palette.cardBackground.copy(alpha = 0.95f),
                        shadowElevation = 10.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.6.dp, palette.divider, RoundedCornerShape(20.dp))
                    ) {
                    when (activeTool) {
                        "weight" -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LazyRow(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    items(state.assets, key = { it.id }) { asset ->
                                        SlimPhoneEyeAvatar(
                                            asset = asset,
                                            selected = asset.id == selectedAsset?.id,
                                            onClick = { viewModel.selectAsset(asset.id) }
                                        )
                                    }
                                }
                                if (selectedAsset != null) {
                                    Surface(shape = RoundedCornerShape(12.dp), color = palette.surfaceElevated) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.Remove,
                                                contentDescription = "降权重",
                                                tint = palette.textPrimary,
                                                modifier = Modifier.size(18.dp).clickable { viewModel.adjustAssetWeight(selectedAsset.id, -0.5f) }
                                            )
                                            Text(
                                                formatWeightLabel(selectedAsset.effectiveLayoutWeight),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.primary
                                            )
                                            Icon(
                                                Icons.Rounded.Add,
                                                contentDescription = "加权重",
                                                tint = palette.primary,
                                                modifier = Modifier.size(18.dp).clickable { viewModel.adjustAssetWeight(selectedAsset.id, 0.5f) }
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { viewModel.openFissionEditor(selectedAsset) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Rounded.AutoAwesome, contentDescription = "编辑", tint = palette.primary, modifier = Modifier.size(16.dp))
                                    }
                                }
                                IconButton(onClick = { activeTool = null }, modifier = Modifier.size(26.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = palette.textSecondary, modifier = Modifier.size(15.dp))
                                }
                            }
                        }

                        else -> {
                            val isGap = activeTool == "gap"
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
                                        options = listOf("eyebase", "gap"),
                                        selected = if (isGap) "gap" else "eyebase",
                                        labelOf = { if (it == "gap") "间距边距" else "同心眼底" },
                                        onSelect = { activeTool = it },
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = { activeTool = null; onOpenInspector() },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text("全部参数", fontSize = 11.sp, color = palette.primary)
                                    }
                                    IconButton(onClick = { activeTool = null }, modifier = Modifier.size(26.dp)) {
                                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = palette.textSecondary, modifier = Modifier.size(15.dp))
                                    }
                                }
                                if (isGap) {
                                    StudioSliderRow(
                                        label = "横/纵间距",
                                        valueText = "${"%.1f".format(state.config.horizontalGapMm)} mm",
                                        value = state.config.horizontalGapMm,
                                        valueRange = 0f..20f,
                                        onValueChange = { g ->
                                            viewModel.updateConfig(false) { it.copy(horizontalGapMm = g, verticalGapMm = g) }
                                        }
                                    )
                                } else {
                                    val eb = state.config.eyeBase
                                    StudioSwitchRow(
                                        title = "启用同心眼底垫片",
                                        checked = eb.enabled,
                                        onCheckedChange = { en ->
                                            viewModel.updateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(enabled = en)) }
                                        }
                                    )
                                    if (eb.enabled) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            listOf(12f, 14f, 16f, 18f, 20f).forEach { d ->
                                                StudioChip(
                                                    label = "${d.toInt()}mm",
                                                    selected = kotlin.math.abs(eb.defaultDiameterMm - d) < 0.1f,
                                                    onClick = {
                                                        viewModel.updateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(defaultDiameterMm = d)) }
                                                    }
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

        // Single-Layer Unified 5-Key Tool Dock (Adapts to Cupertino / MIUIX / Liquid Glass / M3E!)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(
                    horizontal = if (dockFloating) 14.dp else 0.dp,
                    vertical = if (dockFloating) 10.dp else 0.dp
                )
        ) {
            val dockShape = if (dockFloating) RoundedCornerShape(28.dp) else RoundedCornerShape(0.dp)
            Surface(
                shape = dockShape,
                color = palette.cardBackground.copy(alpha = 0.96f),
                shadowElevation = if (dockFloating) 12.dp else 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = if (dockFloating) 0.8.dp else 0.dp,
                        color = if (dockFloating) palette.divider else Color.Transparent,
                        shape = dockShape
                    )
            ) {
                Column {
                    if (!dockFloating) {
                        HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SchemeADockItem(
                            icon = Icons.Rounded.Layers,
                            label = "分组",
                            active = false,
                            onClick = onOpenGroupSheet,
                            modifier = Modifier
                                .weight(1f)
                                .spotlightTarget("import_fallback")
                        )
                        SchemeADockItem(
                            icon = Icons.Rounded.FolderSpecial,
                            label = "眼珠库",
                            active = false,
                            onClick = onOpenEyeLibrary,
                            modifier = Modifier
                                .weight(1f)
                                .spotlightTarget("library")
                        )
                        SchemeADockItem(
                            icon = Icons.Rounded.AutoAwesome,
                            label = "权重占比",
                            active = activeTool == "weight",
                            onClick = { activeTool = if (activeTool == "weight") null else "weight" },
                            modifier = Modifier.weight(1f)
                        )
                        SchemeADockItem(
                            icon = Icons.Rounded.Tune,
                            label = "眼底/间距",
                            active = activeTool == "eyebase" || activeTool == "gap",
                            onClick = {
                                activeTool = if (activeTool == "eyebase" || activeTool == "gap") null else "eyebase"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .spotlightTarget("params_dock")
                        )
                        SchemeADockItem(
                            icon = Icons.Rounded.GridView,
                            label = "更多工坊",
                            active = false,
                            onClick = onOpenMoreWorkshop,
                            modifier = Modifier
                                .weight(1f)
                                .spotlightTarget("more_workshop")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SchemeADockItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val fg = if (active) palette.primary else palette.textSecondary
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .studioBounceClick(withHaptic = true, onClick = onClick)
            .padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            maxLines = 1
        )
    }
}

/**
 * Scheme 4: DARKROOM_PRO (方案 C · 暗房精密仪 — Halide Industrial Precision Console).
 * Monospace telemetry top bar + millimeter edge ruler + zero-modal hardware bottom console.
 */
@Composable
internal fun DarkroomProPhoneWorkspace(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    currentPage: LayoutPage,
    assetGroups: List<WorkspaceAssetGroupSummary>,
    selectedAsset: EyeAsset?,
    currentScheme: WorkspaceLayoutScheme,
    onSelectScheme: (WorkspaceLayoutScheme) -> Unit,
    onOpenGroupSheet: () -> Unit,
    onOpenEyeLibrary: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenMoreWorkshop: () -> Unit,
    onImportFiles: () -> Unit,
    onOpenQuickOrderSheet: () -> Unit = {},
    onOpenOnboarding: () -> Unit = {},
    onCanvasInteractingChange: (Boolean) -> Unit
) {
    val palette = LocalStudioPalette.current
    val isDark = palette.isDark
    val bgColor = if (isDark) Color(0xFF0C0D10) else Color(0xFFF1EEE7)
    val barColor = if (isDark) Color(0xFF14161B) else Color(0xFFFAF8F3)
    val pillColor = if (isDark) Color(0xFF222631) else Color(0xFFE7E2D7)
    val textMain = if (isDark) Color(0xFFF4F4F5) else Color(0xFF18181B)
    val textSub = if (isDark) Color(0xFF8D94A4) else Color(0xFF6D6961)
    val accent = if (isDark) Color(0xFFF59E0B) else Color(0xFF18181B)
    val onAccent = if (isDark) Color(0xFF111111) else Color(0xFFFAF8F3)
    val borderCol = if (isDark) Color(0x1FFFFFFF) else Color(0x1F18181B)

    // "weight" | "gap" | "eyebase"
    var activeDial by remember { mutableStateOf("weight") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        // Monospace Telemetry Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(barColor)
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "${state.config.dpi}DPI·${state.plan.statistics.totalActiveItems}PCS",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    maxLines = 1,
                    softWrap = false
                )

                WorkspaceSchemeSwitcherChip(
                    currentScheme = currentScheme,
                    onSelectScheme = onSelectScheme,
                    containerColor = pillColor,
                    contentColor = textMain
                )

                Spacer(Modifier.weight(1f))

                // 1-tap sRGB / CMYK/8 toggle
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = pillColor,
                    modifier = Modifier.clickable {
                        val next = if (state.config.colorMode == OutputColorMode.CMYK) OutputColorMode.RGB else OutputColorMode.CMYK
                        viewModel.updateConfig(false) { it.copy(colorMode = next) }
                    }
                ) {
                    Text(
                        text = if (state.config.colorMode == OutputColorMode.CMYK) "CMYK" else "sRGB",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (state.config.colorMode == OutputColorMode.CMYK) accent else textSub,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }

                IconButton(
                    onClick = onOpenMoreWorkshop,
                    modifier = Modifier
                        .size(26.dp)
                        .spotlightTarget("more_workshop")
                ) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "更多工坊", tint = textMain, modifier = Modifier.size(17.dp))
                }

                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = pillColor,
                    modifier = Modifier.studioBounceClick(withHaptic = true) {
                        if (state.assets.isEmpty()) onImportFiles()
                        else viewModel.runOneClickLayout()
                    }
                ) {
                    Text(
                        text = "排好",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = accent,
                    modifier = Modifier
                        .spotlightTarget("export")
                        .studioBounceClick(withHaptic = true, onClick = onOpenExport)
                ) {
                    Text(
                        text = "导出",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = onAccent,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }
            }
            HorizontalDivider(thickness = 0.6.dp, color = borderCol)
        }

        // Precision Millimeter Tick Strip
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .background(bgColor)
        ) {
            val stepPx = size.width / 42f
            for (i in 0..42) {
                val x = i * stepPx
                val major = i % 5 == 0
                val tickH = if (major) size.height * 0.72f else size.height * 0.36f
                drawLine(
                    color = textSub.copy(alpha = if (major) 0.52f else 0.25f),
                    start = Offset(x, size.height),
                    end = Offset(x, size.height - tickH),
                    strokeWidth = if (major) 1.5f else 1f
                )
            }
        }

        WorkspaceStatusBanner(state = state, onClear = viewModel::clearStatusMessage)

        // Hero Canvas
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
                onOpenQuickOrderSheet = onOpenQuickOrderSheet,
                onQuickImport = onImportFiles,
                onQuickOpenLibrary = onOpenEyeLibrary,
                onOpenOnboarding = onOpenOnboarding,
                onInteractingChange = onCanvasInteractingChange,
                bottomOverlayPadding = 14.dp,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Hardware Precision Bottom Console (Zero-Modal!)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .spotlightTarget("params_dock")
                .background(barColor)
                .navigationBarsPadding()
        ) {
            HorizontalDivider(thickness = 0.6.dp, color = borderCol)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Active Hardware Dial Zone
                when (activeDial) {
                    "weight" -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (selectedAsset != null) "TARGET · ${selectedAsset.code} ${selectedAsset.name.take(8)}" else "NO ASSET LOADED",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = textSub
                            )
                            Text(
                                text = if (selectedAsset != null) "WEIGHT ${formatWeightLabel(selectedAsset.effectiveLayoutWeight)}" else "TAP 导入",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = accent
                            )
                        }
                        if (state.assets.isEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StudioPrimaryButton(
                                    text = "导入图 / PSD",
                                    onClick = onImportFiles,
                                    modifier = Modifier
                                        .weight(1f)
                                        .spotlightTarget("import")
                                )
                                StudioPrimaryButton(
                                    text = "眼珠库",
                                    secondary = true,
                                    onClick = onOpenEyeLibrary,
                                    modifier = Modifier
                                        .weight(1f)
                                        .spotlightTarget("library")
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                LazyRow(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    items(state.assets, key = { it.id }) { asset ->
                                        SlimPhoneEyeAvatar(
                                            asset = asset,
                                            selected = asset.id == selectedAsset?.id,
                                            onClick = { viewModel.selectAsset(asset.id) }
                                        )
                                    }
                                }
                                if (selectedAsset != null) {
                                    Surface(
                                        shape = RoundedCornerShape(7.dp),
                                        color = pillColor,
                                        modifier = Modifier
                                            .size(30.dp)
                                            .border(0.6.dp, borderCol, RoundedCornerShape(7.dp))
                                            .clickable { viewModel.adjustAssetWeight(selectedAsset.id, -0.5f) }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Rounded.Remove, contentDescription = "降权重", tint = textMain, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(7.dp),
                                        color = accent,
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clickable { viewModel.adjustAssetWeight(selectedAsset.id, 0.5f) }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Rounded.Add, contentDescription = "加权重", tint = onAccent, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(7.dp),
                                        color = pillColor,
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clickable { viewModel.openFissionEditor(selectedAsset) }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Rounded.AutoAwesome, contentDescription = "编辑", tint = accent, modifier = Modifier.size(15.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    "gap" -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("SPACING / PITCH", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = textSub)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "${"%.1f".format(state.config.horizontalGapMm)} MM",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent
                                )
                                Surface(
                                    shape = RoundedCornerShape(5.dp),
                                    color = if (state.config.safeSpacingGuardEnabled) accent else pillColor,
                                    modifier = Modifier.clickable {
                                        viewModel.updateConfig(false) { it.copy(safeSpacingGuardEnabled = !it.safeSpacingGuardEnabled) }
                                    }
                                ) {
                                    Text(
                                        text = if (state.config.safeSpacingGuardEnabled) "GUARD ON" else "GUARD OFF",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (state.config.safeSpacingGuardEnabled) onAccent else textSub,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        StudioSliderRow(
                            label = "统一间距",
                            valueText = "${"%.1f".format(state.config.horizontalGapMm)} mm",
                            value = state.config.horizontalGapMm,
                            valueRange = 0f..20f,
                            onValueChange = { g ->
                                viewModel.updateConfig(false) { it.copy(horizontalGapMm = g, verticalGapMm = g) }
                            }
                        )
                    }

                    else -> {
                        val eb = state.config.eyeBase
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("CONCENTRIC BASE", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = textSub)
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (eb.enabled) accent else pillColor,
                                modifier = Modifier.clickable {
                                    viewModel.updateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(enabled = !it.eyeBase.enabled)) }
                                }
                            ) {
                                Text(
                                    text = if (eb.enabled) "ON · ${eb.defaultDiameterMm.toInt()}MM" else "OFF",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (eb.enabled) onAccent else textMain,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            listOf(12f, 14f, 16f, 18f, 20f).forEach { d ->
                                val active = eb.enabled && kotlin.math.abs(eb.defaultDiameterMm - d) < 0.1f
                                Surface(
                                    shape = RoundedCornerShape(7.dp),
                                    color = if (active) accent else pillColor,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            viewModel.updateConfig(false) {
                                                it.copy(eyeBase = it.eyeBase.copy(enabled = true, defaultDiameterMm = d))
                                            }
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "${d.toInt()}",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (active) onAccent else textMain
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = borderCol)

                // Bottom 5 Hardware Keys
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    DarkroomKey(
                        label = "分组(${assetGroups.size})",
                        active = false,
                        pillColor = pillColor,
                        accent = accent,
                        textMain = textMain,
                        onAccent = onAccent,
                        onClick = onOpenGroupSheet,
                        modifier = Modifier.weight(1f)
                    )
                    DarkroomKey(
                        label = "眼珠库",
                        active = false,
                        pillColor = pillColor,
                        accent = accent,
                        textMain = textMain,
                        onAccent = onAccent,
                        onClick = onOpenEyeLibrary,
                        modifier = Modifier.weight(1f)
                    )
                    DarkroomKey(
                        label = if (activeDial == "gap") "间距" else "权重",
                        active = activeDial == "weight" || activeDial == "gap",
                        pillColor = pillColor,
                        accent = accent,
                        textMain = textMain,
                        onAccent = onAccent,
                        onClick = { activeDial = if (activeDial == "weight") "gap" else "weight" },
                        modifier = Modifier.weight(1f)
                    )
                    DarkroomKey(
                        label = "眼底",
                        active = activeDial == "eyebase",
                        pillColor = pillColor,
                        accent = accent,
                        textMain = textMain,
                        onAccent = onAccent,
                        onClick = { activeDial = "eyebase" },
                        modifier = Modifier.weight(1f)
                    )
                    DarkroomKey(
                        label = "参数",
                        active = false,
                        pillColor = pillColor,
                        accent = accent,
                        textMain = textMain,
                        onAccent = onAccent,
                        onClick = onOpenInspector,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun DarkroomKey(
    label: String,
    active: Boolean,
    pillColor: Color,
    accent: Color,
    textMain: Color,
    onAccent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (active) accent else pillColor,
        modifier = modifier.studioBounceClick(withHaptic = true, onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (active) onAccent else textMain,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun WorkspaceStatusBanner(
    state: WorkspaceUiState,
    onClear: () -> Unit
) {
    val palette = LocalStudioPalette.current
    AnimatedVisibility(
        visible = !state.statusMessage.isNullOrBlank(),
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        val msg = state.statusMessage
        if (!msg.isNullOrBlank()) {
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
                    Text(msg, color = bannerFg, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClear, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = bannerFg, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}
