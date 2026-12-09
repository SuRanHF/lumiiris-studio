package com.bjd.iriscraft.feature.workspace

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.model.EyeLibraryGroup
import java.io.File
import kotlin.math.abs
import kotlin.math.round

/**
 * Independent persistent Eye Library drawer/sheet (`filesDir/eye_library/`).
 * Lets users browse saved eye groups, search, rename/delete groups or items,
 * import new image files straight into the library, and add whole groups or
 * individual eyes into the current workspace with one tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EyeLibrarySheet(
    groups: List<EyeLibraryGroup>,
    onDismiss: () -> Unit,
    onImportGroupToWorkspace: (EyeLibraryGroup) -> Unit,
    onImportSelectedItemsToWorkspace: (EyeLibraryGroup, Set<String>) -> Unit,
    onRenameGroup: (groupId: String, newName: String) -> Unit,
    onDeleteGroup: (groupId: String) -> Unit,
    onDeleteItem: (groupId: String, itemId: String) -> Unit,
    onDirectImportImagesToLibrary: (List<Uri>) -> Unit
) {
    val palette = LocalStudioPalette.current
    var searchQuery by remember { mutableStateOf("") }
    var expandedGroupId by remember { mutableStateOf<String?>(null) }
    val selectedItemsByGroup = remember { mutableStateMapOf<String, Set<String>>() }
    var renamingGroup by remember { mutableStateOf<EyeLibraryGroup?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deletingGroup by remember { mutableStateOf<EyeLibraryGroup?>(null) }

    val directImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onDirectImportImagesToLibrary(uris)
        }
    }

    val filteredGroups = remember(groups, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) groups
        else groups.filter { grp ->
            grp.name.contains(q, ignoreCase = true) ||
                grp.items.any { it.name.contains(q, ignoreCase = true) || it.code.contains(q, ignoreCase = true) }
        }
    }
    val totalItemCount = remember(groups) { groups.sumOf { it.items.size } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.FolderSpecial, contentDescription = null, tint = palette.primary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "常驻眼珠库（${groups.size} 组 · $totalItemCount 款）",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Text(
                        "独立持久保存，清空画布或清缓存不会丢失，可随时一键调用",
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = palette.textSecondary)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索分组名或眼珠名...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                StudioPrimaryButton(
                    text = "+ 存图入库",
                    secondary = true,
                    onClick = { directImagePicker.launch(arrayOf("image/*")) }
                )
            }

            if (filteredGroups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            Icons.Rounded.AddPhotoAlternate,
                            contentDescription = null,
                            tint = palette.textSecondary.copy(alpha = 0.5f),
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            if (groups.isEmpty()) "眼珠库还是空的" else "未找到匹配的眼珠分组",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Text(
                            if (groups.isEmpty()) {
                                "可点上方「+ 存图入库」直接导入常驻素材，或在工作台点击任意分组菜单 →「存入眼珠库」。"
                            } else {
                                "试试换个关键词，或清空搜索框查看全部 ${groups.size} 组。"
                            },
                            fontSize = 12.sp,
                            color = palette.textSecondary
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filteredGroups, key = { it.id }) { group ->
                        val isExpanded = expandedGroupId == group.id
                        val chosenIds = selectedItemsByGroup[group.id] ?: emptySet()
                        EyeLibraryGroupCard(
                            group = group,
                            expanded = isExpanded,
                            selectedItemIds = chosenIds,
                            onToggleExpand = {
                                expandedGroupId = if (isExpanded) null else group.id
                            },
                            onToggleItemSelect = { itemId ->
                                val next = if (itemId in chosenIds) chosenIds - itemId else chosenIds + itemId
                                selectedItemsByGroup[group.id] = next
                            },
                            onImportAll = { onImportGroupToWorkspace(group) },
                            onImportSelected = {
                                if (chosenIds.isNotEmpty()) {
                                    onImportSelectedItemsToWorkspace(group, chosenIds)
                                }
                            },
                            onRename = {
                                renameText = group.name
                                renamingGroup = group
                            },
                            onDeleteGroup = { deletingGroup = group },
                            onDeleteItem = { itemId -> onDeleteItem(group.id, itemId) }
                        )
                    }
                }
            }
        }
    }

    renamingGroup?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingGroup = null },
            title = { Text("重命名眼珠库分组") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("分组名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                StudioPrimaryButton(
                    text = "保存名称",
                    enabled = renameText.trim().isNotEmpty(),
                    onClick = {
                        onRenameGroup(target.id, renameText)
                        renamingGroup = null
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { renamingGroup = null }) { Text("取消") }
            }
        )
    }

    deletingGroup?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingGroup = null },
            title = { Text("从眼珠库删除分组") },
            text = { Text("确定要从常驻眼珠库永久删除「${target.name}」（共 ${target.items.size} 款）吗？已导入到排版工作台的副本不受影响。") },
            confirmButton = {
                StudioPrimaryButton(
                    text = "确认删除",
                    onClick = {
                        onDeleteGroup(target.id)
                        deletingGroup = null
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { deletingGroup = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun EyeLibraryGroupCard(
    group: EyeLibraryGroup,
    expanded: Boolean,
    selectedItemIds: Set<String>,
    onToggleExpand: () -> Unit,
    onToggleItemSelect: (String) -> Unit,
    onImportAll: () -> Unit,
    onImportSelected: () -> Unit,
    onRename: () -> Unit,
    onDeleteGroup: () -> Unit,
    onDeleteItem: (String) -> Unit
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.cardBackground,
        modifier = Modifier
            .fillMaxWidth()
            .border(0.6.dp, palette.divider, RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        group.name,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "共 ${group.items.size} 款" +
                            (group.items.count { it.isPairedAsset }.takeIf { it > 0 }?.let { " · 含 $it 对左右成对" } ?: ""),
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                }
                IconButton(onClick = onRename, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.Edit, contentDescription = "改名", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onDeleteGroup, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除分组", tint = Color(0xFFDC2626), modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onToggleExpand, modifier = Modifier.size(30.dp)) {
                    Icon(
                        if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "展开单颗选择",
                        tint = palette.primary
                    )
                }
            }

            // Preview thumbnail strip
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(group.items.take(8), key = { it.id }) { item ->
                    val req = remember(item.localBitmapPath) {
                        ImageRequest.Builder(context).data(File(item.localBitmapPath)).size(112).build()
                    }
                    AsyncImage(
                        model = req,
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.surfaceElevated.copy(alpha = 0.5f))
                    )
                }
                if (group.items.size > 8) {
                    item {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.primary.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("+${group.items.size - 8}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = palette.primary)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StudioPrimaryButton(
                    text = "整组加入排版 (${group.items.size}款)",
                    onClick = onImportAll,
                    modifier = Modifier.weight(1f)
                )
                StudioPrimaryButton(
                    text = if (expanded) "收起单选" else "挑单款导入",
                    secondary = true,
                    onClick = onToggleExpand
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    group.items.forEach { item ->
                        val checked = item.id in selectedItemIds
                        val req = remember(item.localBitmapPath) {
                            ImageRequest.Builder(context).data(File(item.localBitmapPath)).size(96).build()
                        }
                        val d = item.nominalDiameterMm
                        val dStr = if (abs(d - round(d)) < 0.05f) "${d.toInt()}mm" else "${"%.1f".format(d)}mm"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (checked) palette.primary.copy(alpha = 0.10f) else palette.surfaceElevated.copy(alpha = 0.45f))
                                .clickable { onToggleItemSelect(item.id) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (checked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                contentDescription = null,
                                tint = if (checked) palette.primary else palette.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            AsyncImage(
                                model = req,
                                contentDescription = item.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(6.dp))
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    item.name,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "$dStr" + (if (item.isPairedAsset) " · 左右成对" else "") +
                                        (if (item.sourceDpi > 1f) " · ${item.sourceDpi.toInt()}DPI" else ""),
                                    fontSize = 10.sp,
                                    color = palette.textSecondary
                                )
                            }
                            IconButton(onClick = { onDeleteItem(item.id) }, modifier = Modifier.size(26.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "移除此款", tint = palette.textSecondary, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                    if (selectedItemIds.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        StudioPrimaryButton(
                            text = "导入已选 ${selectedItemIds.size} 款到排版",
                            onClick = onImportSelected,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
