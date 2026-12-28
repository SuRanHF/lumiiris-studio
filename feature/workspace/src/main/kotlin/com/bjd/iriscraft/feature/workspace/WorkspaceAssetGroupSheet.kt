package com.bjd.iriscraft.feature.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.model.EyeAsset
import java.io.File
import kotlin.math.abs
import kotlin.math.round

/**
 * Clean, spacious bottom sheet consolidating all asset group management, per-eye weight steppers,
 * batch resize, 1:1 DPI restore, eye-base overrides, Eye Library saving, and clearing —
 * keeping the main workspace canvas completely uncluttered without removing a single feature.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceAssetGroupSheet(
    groups: List<WorkspaceAssetGroupSummary>,
    totalAssetCount: Int,
    selectedAssetId: String?,
    eyeLibraryGroupCount: Int,
    onDismiss: () -> Unit,
    onImportFiles: () -> Unit,
    onOpenEyeLibrary: () -> Unit,
    onBatchResizeAll: () -> Unit,
    onClearAll: () -> Unit,
    onSelectAsset: (String) -> Unit,
    onToggleAssetEnabled: (String) -> Unit,
    onAssetWeightDelta: (String, Float) -> Unit,
    onEditAsset: (EyeAsset) -> Unit,
    onRemoveAsset: (String) -> Unit,
    onRenameGroup: (WorkspaceAssetGroupSummary) -> Unit,
    onToggleGroupEnabled: (String) -> Unit,
    onGroupWeightDelta: (String, Float) -> Unit,
    onResizeGroup: (WorkspaceAssetGroupSummary) -> Unit,
    onEditGroupEyeBase: (WorkspaceAssetGroupSummary) -> Unit,
    onSaveGroupToLibrary: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onAutoGroupColorFamilies: () -> Unit = {},
    onClearColorFamilies: () -> Unit = {},
    onBindColorFamily: (List<String>) -> Unit = {},
    onUnbindColorFamily: (String) -> Unit = {},
    onDissolveColorFamily: (String) -> Unit = {},
    onOpenQuickBatchExport: () -> Unit = {},
    onOpenQuickOrderSheet: () -> Unit = {},
    onSplitPairedAsset: (String) -> Unit = {},
    onPairTwoSingleAssets: (String, String) -> Unit = { _, _ -> }
) {
    val palette = LocalStudioPalette.current
    var colorBindMode by remember { mutableStateOf(false) }
    var selectedForColorBind by remember { mutableStateOf<List<String>>(emptyList()) }
    var pairMergeMode by remember { mutableStateOf(false) }
    var selectedForPairMerge by remember { mutableStateOf<List<String>>(emptyList()) }
    var batchToolsExpanded by remember { mutableStateOf(false) }
    val singleAssetCount = remember(groups) { groups.sumOf { g -> g.assets.count { !it.isPairedAsset } } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "素材分组（${groups.size} 组 · $totalAssetCount 款）",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = palette.textSecondary)
                }
            }

            // Primary Hero Row: ONE primary CTA (Import) + Secondary Library + Overflow Batch Tools
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.primary,
                    modifier = Modifier
                        .weight(1.35f)
                        .clickable {
                            onDismiss()
                            onImportFiles()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null, tint = palette.onPrimary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("导入图片 / PSD", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.onPrimary, maxLines = 1)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.surfaceElevated,
                    modifier = Modifier
                        .weight(1f)
                        .border(0.5.dp, palette.divider, RoundedCornerShape(10.dp))
                        .clickable {
                            onDismiss()
                            onOpenEyeLibrary()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.FolderSpecial, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (eyeLibraryGroupCount > 0) "眼珠库 ($eyeLibraryGroupCount)" else "眼珠库",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary,
                            maxLines = 1
                        )
                    }
                }
                if (totalAssetCount > 0) {
                    Box {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.surfaceElevated,
                            modifier = Modifier
                                .border(0.5.dp, palette.divider, RoundedCornerShape(10.dp))
                                .clickable { batchToolsExpanded = true }
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "批量工具", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                            }
                        }
                        DropdownMenu(
                            expanded = batchToolsExpanded,
                            onDismissRequest = { batchToolsExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("统一改全部大小") },
                                onClick = {
                                    batchToolsExpanded = false
                                    onDismiss()
                                    onBatchResizeAll()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("批量多尺寸出图") },
                                onClick = {
                                    batchToolsExpanded = false
                                    onDismiss()
                                    onOpenQuickBatchExport()
                                }
                            )
                            if (groups.any { g -> g.assets.any { it.hasColorFamily } }) {
                                DropdownMenuItem(
                                    text = { Text("清空全部同色组") },
                                    onClick = {
                                        batchToolsExpanded = false
                                        onClearColorFamilies()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("一键清空全部眼珠", color = Color(0xFFDC2626)) },
                                onClick = {
                                    batchToolsExpanded = false
                                    onDismiss()
                                    onClearAll()
                                }
                            )
                        }
                    }
                }
            }

            if (totalAssetCount >= 2) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.surfaceElevated.copy(alpha = 0.7f),
                        modifier = Modifier
                            .weight(1f)
                            .border(0.5.dp, palette.divider, RoundedCornerShape(8.dp))
                            .clickable {
                                colorBindMode = false
                                selectedForColorBind = emptyList()
                                pairMergeMode = false
                                selectedForPairMerge = emptyList()
                                onAutoGroupColorFamilies()
                            }
                    ) {
                        Text(
                            "自动同色",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (colorBindMode) palette.primary else palette.surfaceElevated.copy(alpha = 0.7f),
                        modifier = Modifier
                            .weight(1f)
                            .border(
                                0.5.dp,
                                if (colorBindMode) palette.primary else palette.divider,
                                RoundedCornerShape(8.dp)
                            )
                            .clickable {
                                colorBindMode = !colorBindMode
                                if (colorBindMode) {
                                    pairMergeMode = false
                                    selectedForPairMerge = emptyList()
                                } else {
                                    selectedForColorBind = emptyList()
                                }
                            }
                    ) {
                        Text(
                            if (colorBindMode) "取消绑色" else "绑同色组",
                            fontSize = 11.sp,
                            fontWeight = if (colorBindMode) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (colorBindMode) Color.White else palette.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                        )
                    }
                    if (singleAssetCount >= 2) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (pairMergeMode) palette.primary else palette.surfaceElevated.copy(alpha = 0.7f),
                            modifier = Modifier
                                .weight(1f)
                                .border(
                                    0.5.dp,
                                    if (pairMergeMode) palette.primary else palette.divider,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable {
                                    pairMergeMode = !pairMergeMode
                                    if (pairMergeMode) {
                                        colorBindMode = false
                                        selectedForColorBind = emptyList()
                                    } else {
                                        selectedForPairMerge = emptyList()
                                    }
                                }
                        ) {
                            Text(
                                if (pairMergeMode) "取消配对" else "单眼配对",
                                fontSize = 11.sp,
                                fontWeight = if (pairMergeMode) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (pairMergeMode) Color.White else palette.textPrimary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.surfaceElevated.copy(alpha = 0.7f),
                        modifier = Modifier
                            .weight(0.85f)
                            .border(0.5.dp, palette.divider, RoundedCornerShape(8.dp))
                            .clickable {
                                onDismiss()
                                onOpenQuickOrderSheet()
                            }
                    ) {
                        Text(
                            "123 调序",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                        )
                    }
                }
                if (pairMergeMode) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.primary.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.8.dp, palette.primary.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "点选 2 颗独立单眼合并为 1 对（先左后右，已选 ${selectedForPairMerge.size}/2）",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            val canMerge = selectedForPairMerge.size == 2
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = if (canMerge) palette.primary else palette.divider,
                                modifier = Modifier.clickable(enabled = canMerge) {
                                    onPairTwoSingleAssets(selectedForPairMerge[0], selectedForPairMerge[1])
                                    selectedForPairMerge = emptyList()
                                    pairMergeMode = false
                                }
                            ) {
                                Text(
                                    text = "合并为 1 对",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (canMerge) Color.White else palette.textSecondary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
                if (colorBindMode) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.primary.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.8.dp, palette.primary.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "点选 2 款及以上眼珠绑定为同色组（已选 ${selectedForColorBind.size} 款）",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            val canConfirm = selectedForColorBind.size >= 2
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = if (canConfirm) palette.primary else palette.divider,
                                modifier = Modifier.clickable(enabled = canConfirm) {
                                    onBindColorFamily(selectedForColorBind)
                                    selectedForColorBind = emptyList()
                                    colorBindMode = false
                                }
                            ) {
                                Text(
                                    text = "确认绑定",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (canConfirm) Color.White else palette.textSecondary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (groups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("还没有导入眼珠素材", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        StudioPrimaryButton(
                            text = "导入图片 / PSD",
                            onClick = {
                                onDismiss()
                                onImportFiles()
                            }
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 26.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(groups, key = { it.groupId }) { group ->
                        AssetGroupCardInSheet(
                            group = group,
                            selectedAssetId = selectedAssetId,
                            colorBindMode = colorBindMode,
                            selectedForColorBind = selectedForColorBind.toSet(),
                            onToggleColorBindSelect = { id ->
                                selectedForColorBind = if (id in selectedForColorBind) {
                                    selectedForColorBind - id
                                } else {
                                    selectedForColorBind + id
                                }
                            },
                            pairMergeMode = pairMergeMode,
                            selectedForPairMerge = selectedForPairMerge,
                            onTogglePairMergeSelect = { id ->
                                selectedForPairMerge = when {
                                    id in selectedForPairMerge -> selectedForPairMerge - id
                                    selectedForPairMerge.size < 2 -> selectedForPairMerge + id
                                    else -> listOf(selectedForPairMerge[1], id)
                                }
                            },
                            onSplitPairedAsset = onSplitPairedAsset,
                            onUnbindColorFamily = onUnbindColorFamily,
                            onDissolveColorFamily = onDissolveColorFamily,
                            onSelectAsset = {
                                onSelectAsset(it)
                                onDismiss()
                            },
                            onToggleAssetEnabled = onToggleAssetEnabled,
                            onAssetWeightDelta = onAssetWeightDelta,
                            onEditAsset = { asset ->
                                onDismiss()
                                onEditAsset(asset)
                            },
                            onRemoveAsset = onRemoveAsset,
                            onRenameGroup = { onRenameGroup(group) },
                            onToggleGroupEnabled = { onToggleGroupEnabled(group.groupId) },
                            onGroupWeightDelta = { delta -> onGroupWeightDelta(group.groupId, delta) },
                            onResizeGroup = {
                                onDismiss()
                                onResizeGroup(group)
                            },
                            onEditGroupEyeBase = {
                                onDismiss()
                                onEditGroupEyeBase(group)
                            },
                            onSaveGroupToLibrary = { onSaveGroupToLibrary(group.groupId) },
                            onDeleteGroup = { onDeleteGroup(group.groupId) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AssetGroupCardInSheet(
    group: WorkspaceAssetGroupSummary,
    selectedAssetId: String?,
    colorBindMode: Boolean,
    selectedForColorBind: Set<String>,
    onToggleColorBindSelect: (String) -> Unit,
    pairMergeMode: Boolean,
    selectedForPairMerge: List<String>,
    onTogglePairMergeSelect: (String) -> Unit,
    onSplitPairedAsset: (String) -> Unit,
    onUnbindColorFamily: (String) -> Unit,
    onDissolveColorFamily: (String) -> Unit,
    onSelectAsset: (String) -> Unit,
    onToggleAssetEnabled: (String) -> Unit,
    onAssetWeightDelta: (String, Float) -> Unit,
    onEditAsset: (EyeAsset) -> Unit,
    onRemoveAsset: (String) -> Unit,
    onRenameGroup: () -> Unit,
    onToggleGroupEnabled: () -> Unit,
    onGroupWeightDelta: (Float) -> Unit,
    onResizeGroup: () -> Unit,
    onEditGroupEyeBase: () -> Unit,
    onSaveGroupToLibrary: () -> Unit,
    onDeleteGroup: () -> Unit
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.cardBackground,
        modifier = Modifier
            .fillMaxWidth()
            .border(0.5.dp, palette.divider, RoundedCornerShape(14.dp))
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceElevated.copy(alpha = 0.42f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.name,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${group.enabledCount}/${group.assets.size} 启用 · 组权重 ${formatSheetWeight(group.groupWeight)}",
                        fontSize = 10.sp,
                        color = palette.textSecondary
                    )
                }
                IconButton(onClick = onSaveGroupToLibrary, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = "存入眼珠库", tint = palette.primary, modifier = Modifier.size(17.dp))
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "分组操作", tint = palette.textSecondary, modifier = Modifier.size(17.dp))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(text = { Text("重命名分组") }, onClick = { menuExpanded = false; onRenameGroup() })
                        DropdownMenuItem(
                            text = { Text(if (group.allEnabled) "暂停本组排版" else "恢复本组排版") },
                            onClick = { menuExpanded = false; onToggleGroupEnabled() }
                        )
                        DropdownMenuItem(
                            text = { Text("本组权重 +0.5×") },
                            onClick = { menuExpanded = false; onGroupWeightDelta(0.5f) }
                        )
                        DropdownMenuItem(
                            text = { Text("本组权重 -0.5×") },
                            onClick = { menuExpanded = false; onGroupWeightDelta(-0.5f) }
                        )
                        DropdownMenuItem(
                            text = { Text("本组改大小 / 1:1 原图尺寸") },
                            onClick = { menuExpanded = false; onResizeGroup() }
                        )
                        DropdownMenuItem(
                            text = { Text("本组同心眼底设置") },
                            onClick = { menuExpanded = false; onEditGroupEyeBase() }
                        )
                        DropdownMenuItem(
                            text = { Text("存入常驻眼珠库") },
                            onClick = { menuExpanded = false; onSaveGroupToLibrary() }
                        )
                        DropdownMenuItem(
                            text = { Text("删除整组 (${group.assets.size}款)", color = Color(0xFFDC2626)) },
                            onClick = { menuExpanded = false; onDeleteGroup() }
                        )
                    }
                }
            }

            group.assets.forEachIndexed { idx, asset ->
                HorizontalDivider(thickness = 0.5.dp, color = palette.divider.copy(alpha = 0.65f))
                val isSelected = asset.id == selectedAssetId
                val isPickedForColorBind = asset.id in selectedForColorBind
                val pairMergeIdx = selectedForPairMerge.indexOf(asset.id)
                val isPickedForPairMerge = pairMergeIdx >= 0
                val canPickForPairMerge = !asset.isPairedAsset
                var colorMenuExpanded by remember(asset.id) { mutableStateOf(false) }
                val thumbReq = remember(asset.localBitmapPath) {
                    ImageRequest.Builder(context)
                        .data(File(asset.localBitmapPath))
                        .size(128)
                        .build()
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            when {
                                colorBindMode && isPickedForColorBind -> palette.primary.copy(alpha = 0.11f)
                                pairMergeMode && isPickedForPairMerge -> palette.primary.copy(alpha = 0.11f)
                                isSelected -> palette.primary.copy(alpha = 0.06f)
                                else -> Color.Transparent
                            }
                        )
                        .alpha(
                            when {
                                pairMergeMode && !canPickForPairMerge -> 0.42f
                                !asset.enabled -> 0.48f
                                else -> 1f
                            }
                        )
                        .clickable {
                            when {
                                colorBindMode -> onToggleColorBindSelect(asset.id)
                                pairMergeMode -> if (canPickForPairMerge) onTogglePairMergeSelect(asset.id)
                                else -> onSelectAsset(asset.id)
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (colorBindMode) {
                        Icon(
                            imageVector = if (isPickedForColorBind) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = if (isPickedForColorBind) "已选" else "未选",
                            tint = if (isPickedForColorBind) palette.primary else palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    } else if (pairMergeMode) {
                        if (isPickedForPairMerge) {
                            Surface(
                                shape = CircleShape,
                                color = palette.primary
                            ) {
                                Text(
                                    text = if (pairMergeIdx == 0) "左" else "右",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.RadioButtonUnchecked,
                                contentDescription = if (canPickForPairMerge) "选择此单眼" else "已成对不可再合并",
                                tint = palette.textSecondary.copy(alpha = if (canPickForPairMerge) 1f else 0.35f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(palette.cardBackground)
                            .clickable {
                                when {
                                    colorBindMode -> onToggleColorBindSelect(asset.id)
                                    pairMergeMode -> if (canPickForPairMerge) onTogglePairMergeSelect(asset.id)
                                    else -> onToggleAssetEnabled(asset.id)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = thumbReq,
                            contentDescription = asset.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(34.dp).clip(CircleShape)
                        )
                        if (!asset.enabled) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(Color.Black.copy(alpha = 0.42f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.VisibilityOff, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "${asset.code} ${asset.name}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (asset.hasColorFamily) {
                                val swatchColor = runCatching {
                                    if (!asset.colorFamilyHex.isNullOrBlank()) {
                                        Color(android.graphics.Color.parseColor(asset.colorFamilyHex))
                                    } else {
                                        palette.primary
                                    }
                                }.getOrDefault(palette.primary)
                                val familyLabel = asset.colorFamilyName?.takeIf { it.isNotBlank() } ?: "同色组"
                                Box {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = swatchColor.copy(alpha = 0.16f),
                                        modifier = Modifier
                                            .border(0.6.dp, swatchColor.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                                            .clickable(enabled = !colorBindMode) { colorMenuExpanded = true }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(swatchColor)
                                            )
                                            Text(
                                                text = familyLabel,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.textPrimary,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = colorMenuExpanded,
                                        onDismissRequest = { colorMenuExpanded = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("仅将此款解绑同色组") },
                                            onClick = {
                                                colorMenuExpanded = false
                                                onUnbindColorFamily(asset.id)
                                            }
                                        )
                                        val fid = asset.colorFamilyId
                                        if (!fid.isNullOrBlank()) {
                                            DropdownMenuItem(
                                                text = { Text("拆开整个「$familyLabel」", color = Color(0xFFDC2626)) },
                                                onClick = {
                                                    colorMenuExpanded = false
                                                    onDissolveColorFamily(fid)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "${formatSheetMm(asset.nominalDiameterMm)} · ${if (asset.isPairedAsset) "左右成对" else "单颗"}" +
                                    if (!asset.enabled) " · 已暂停" else "",
                                fontSize = 10.sp,
                                color = palette.textSecondary
                            )
                            if (asset.isPairedAsset && !colorBindMode && !pairMergeMode) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = palette.primary.copy(alpha = 0.12f),
                                    modifier = Modifier.clickable { onSplitPairedAsset(asset.id) }
                                ) {
                                    Text(
                                        text = "拆开",
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.primary,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Clean borderless tabular weight stepper (highlight only when weight != 1x)
                    val isCustomWeight = abs(asset.effectiveLayoutWeight - 1f) > 0.05f
                    Surface(
                        shape = RoundedCornerShape(7.dp),
                        color = if (isCustomWeight) palette.primary.copy(alpha = 0.10f) else palette.surfaceElevated.copy(alpha = 0.72f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Remove,
                                contentDescription = "降权重",
                                tint = palette.textSecondary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { onAssetWeightDelta(asset.id, -0.5f) }
                            )
                            Text(
                                text = formatSheetWeight(asset.effectiveLayoutWeight),
                                fontSize = 11.sp,
                                fontWeight = if (isCustomWeight) FontWeight.Bold else FontWeight.Medium,
                                color = if (isCustomWeight) palette.primary else palette.textSecondary,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                            Icon(
                                Icons.Rounded.Add,
                                contentDescription = "加权重",
                                tint = palette.primary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { onAssetWeightDelta(asset.id, 0.5f) }
                            )
                        }
                    }

                    IconButton(onClick = { onEditAsset(asset) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = "编辑/调色/裂变", tint = palette.primary, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = { onRemoveAsset(asset.id) }, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "删除眼珠", tint = Color(0xFFEF4444), modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
    }
}

private fun formatSheetWeight(w: Float): String {
    val snapped = round(w * 2f) / 2f
    return if (abs(snapped - round(snapped)) < 0.05f) "${snapped.toInt()}×" else "${"%.1f".format(snapped)}×"
}

private fun formatSheetMm(mm: Float): String {
    val rounded = round(mm)
    return if (abs(mm - rounded) < 0.05f) "${rounded.toInt()}mm" else "${"%.1f".format(mm)}mm"
}
