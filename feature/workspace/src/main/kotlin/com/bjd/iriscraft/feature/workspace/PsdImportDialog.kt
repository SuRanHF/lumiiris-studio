package com.bjd.iriscraft.feature.workspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.model.MultiColorOrderMode
import com.bjd.iriscraft.core.model.PsdLayerNode
import com.bjd.iriscraft.core.psd.PsdLayerClassifier

@Composable
fun PsdImportDialog(
    session: PsdImportSession,
    initialMultiColorOrderMode: MultiColorOrderMode = MultiColorOrderMode.GROUPED_BLOCKS,
    onDismiss: () -> Unit,
    onImportComposite: (includeBackground: Boolean) -> Unit,
    onImportCustomLayers: (List<PsdLayerNode>, includeBackground: Boolean) -> Unit,
    onImportSplitBatch: (Set<String>, includeBackground: Boolean) -> Unit,
    onImportColorVariants: (Set<String>, includeBackground: Boolean, orderMode: MultiColorOrderMode) -> Unit = { _, _, _ -> }
) {
    val palette = LocalStudioPalette.current
    val doc = session.document
    val colorVariants = session.colorVariants.variants
    val hasColorVariants = colorVariants.size >= 2
    val bgLayerIds = remember(doc) { PsdLayerClassifier.findBackgroundLayerIds(doc) }
    var includeBackground by remember(doc) { mutableStateOf(false) }

    val splittableItems = remember(doc) {
        val groups = doc.layersTopToBottom.filter { it.node.isGroup && it.node.depth == 0 && it.node.id !in bgLayerIds }.map { it.node }
        val standalone = doc.layersTopToBottom.filter {
            !it.node.isGroup && it.node.parentGroupId == null && it.channelSlices.isNotEmpty() && it.node.id !in bgLayerIds
        }.map { it.node }
        groups + standalone
    }

    // Modes: 0=A合并, 1=B图层调控, 2=C批量拆出, 3=D多色层自动拆出 (only when detected >=2)
    val tabOptions = remember(hasColorVariants) {
        if (hasColorVariants) listOf(3, 0, 1, 2) else listOf(0, 1, 2)
    }

    var modeIndex by remember(doc, hasColorVariants) {
        mutableIntStateOf(
            when {
                hasColorVariants -> 3
                splittableItems.size > 1 -> 2
                else -> 0
            }
        )
    }
    var editableLayers by remember(session) {
        mutableStateOf(
            doc.layersTopToBottom.map { parsed ->
                val n = parsed.node
                if (n.id in bgLayerIds) n.copy(visible = false) else n
            }
        )
    }

    var selectedSplitIds by remember(splittableItems) {
        mutableStateOf(splittableItems.filter { it.visible }.map { it.id }.toSet().ifEmpty {
            splittableItems.map { it.id }.toSet()
        })
    }

    var selectedColorIds by remember(colorVariants) {
        mutableStateOf(colorVariants.map { it.layerId }.toSet())
    }
    var selectedOrderMode by remember(initialMultiColorOrderMode) {
        mutableStateOf(initialMultiColorOrderMode)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("PSD 流式解析导入", fontWeight = FontWeight.Bold)
                Text(
                    "${session.sourceFileName} · ${doc.header.width}×${doc.header.height}px · ${doc.header.colorMode.label} ${doc.header.depth}bit",
                    fontSize = 11.sp,
                    color = palette.textSecondary
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StudioSegmentedSelector(
                    options = tabOptions,
                    selected = modeIndex,
                    labelOf = {
                        when (it) {
                            3 -> "D·多色(${colorVariants.size})"
                            0 -> "A·合并"
                            1 -> "B·图层"
                            else -> "C·拆组"
                        }
                    },
                    onSelect = { modeIndex = it }
                )

                StudioSwitchRow(
                    title = "导入 PSD 背景图层",
                    subtitle = if (includeBackground) "已开启：保留原白底 / 背景板" else "默认关闭：自动透明抠底排版",
                    checked = includeBackground,
                    onCheckedChange = { checked ->
                        includeBackground = checked
                        if (bgLayerIds.isNotEmpty()) {
                            editableLayers = editableLayers.map { n ->
                                if (n.id in bgLayerIds) n.copy(visible = checked) else n
                            }
                        }
                    }
                )

                AnimatedContent(
                    targetState = modeIndex,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "psdModeTab"
                ) { tab ->
                    when (tab) {
                        3 -> {
                            var colorViewMode by remember { mutableIntStateOf(0) } // 0=缩略图网格, 1=色号列表
                            val context = LocalContext.current
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Rounded.Palette, contentDescription = null, tint = palette.primary, modifier = Modifier.size(16.dp))
                                    Text(
                                        buildString {
                                            append("识别到 ${colorVariants.size} 款叠层配色")
                                            session.colorVariants.parentGroupName?.let { append("（$it）") }
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.primary,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                StudioSegmentedSelector(
                                    options = listOf(0, 1),
                                    selected = colorViewMode,
                                    labelOf = { if (it == 0) "实拍缩略图" else "色卡与图层名" },
                                    onSelect = { colorViewMode = it }
                                )

                                StudioSegmentedSelector(
                                    options = MultiColorOrderMode.entries,
                                    selected = selectedOrderMode,
                                    labelOf = {
                                        if (it == MultiColorOrderMode.GROUPED_BLOCKS) {
                                            "同色分块（红红红）"
                                        } else {
                                            "颜色交替（红蓝绿）"
                                        }
                                    },
                                    onSelect = { selectedOrderMode = it }
                                )

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        "已选 ${selectedColorIds.size}/${colorVariants.size}",
                                        fontSize = 11.sp,
                                        color = palette.textSecondary
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        TextButton(onClick = { selectedColorIds = colorVariants.map { it.layerId }.toSet() }) {
                                            Text("全选", fontSize = 11.sp)
                                        }
                                        TextButton(onClick = { selectedColorIds = emptySet() }) {
                                            Text("全不选", fontSize = 11.sp)
                                        }
                                    }
                                }

                                if (colorViewMode == 0) {
                                    LazyVerticalGrid(
                                        columns = GridCells.Fixed(3),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 225.dp)
                                    ) {
                                        items(colorVariants, key = { it.layerId }) { variant ->
                                            val checked = variant.layerId in selectedColorIds
                                            val thumbFile = session.colorThumbnailFiles[variant.layerId]
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (checked) palette.primary.copy(alpha = 0.12f) else palette.cardBackground,
                                                border = BorderStroke(
                                                    width = if (checked) 1.5.dp else 1.dp,
                                                    color = if (checked) palette.primary else palette.divider
                                                ),
                                                modifier = Modifier.clickable {
                                                    selectedColorIds = if (checked) selectedColorIds - variant.layerId else selectedColorIds + variant.layerId
                                                }
                                            ) {
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    modifier = Modifier.padding(6.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.TopEnd) {
                                                        if (thumbFile != null) {
                                                            val req = remember(thumbFile) {
                                                                ImageRequest.Builder(context).data(thumbFile).size(160).build()
                                                            }
                                                            AsyncImage(
                                                                model = req,
                                                                contentDescription = variant.name,
                                                                contentScale = ContentScale.Fit,
                                                                modifier = Modifier
                                                                    .size(56.dp)
                                                                    .clip(RoundedCornerShape(10.dp))
                                                                    .background(palette.surfaceElevated.copy(alpha = 0.5f))
                                                            )
                                                        } else {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(54.dp)
                                                                    .clip(CircleShape)
                                                                    .background(Color(variant.swatchArgb))
                                                                    .border(1.dp, palette.divider, CircleShape)
                                                            )
                                                        }
                                                        if (checked) {
                                                            Icon(
                                                                Icons.Rounded.CheckCircle,
                                                                contentDescription = "已选",
                                                                tint = palette.primary,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                        }
                                                    }
                                                    Spacer(Modifier.height(3.dp))
                                                    Text(
                                                        text = variant.name,
                                                        fontSize = 10.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                                                        color = if (checked) palette.primary else palette.textPrimary
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                                        items(colorVariants, key = { it.layerId }) { variant ->
                                            val checked = variant.layerId in selectedColorIds
                                            val thumbFile = session.colorThumbnailFiles[variant.layerId]
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        selectedColorIds = if (checked) selectedColorIds - variant.layerId else selectedColorIds + variant.layerId
                                                    }
                                                    .padding(vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Checkbox(
                                                    checked = checked,
                                                    onCheckedChange = { on ->
                                                        selectedColorIds = if (on) selectedColorIds + variant.layerId else selectedColorIds - variant.layerId
                                                    }
                                                )
                                                if (thumbFile != null) {
                                                    val req = remember(thumbFile) {
                                                        ImageRequest.Builder(context).data(thumbFile).size(96).build()
                                                    }
                                                    AsyncImage(
                                                        model = req,
                                                        contentDescription = variant.name,
                                                        contentScale = ContentScale.Fit,
                                                        modifier = Modifier
                                                            .size(30.dp)
                                                            .clip(RoundedCornerShape(6.dp))
                                                            .background(palette.surfaceElevated.copy(alpha = 0.5f))
                                                    )
                                                    Spacer(Modifier.width(6.dp))
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .size(14.dp)
                                                        .clip(CircleShape)
                                                        .background(Color(variant.swatchArgb))
                                                        .border(1.dp, palette.divider, CircleShape)
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text(variant.name, fontSize = 13.sp, color = palette.textPrimary)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        0 -> {
                            Text(
                                if (doc.hasMergedImage) {
                                    "直接按流式下采样读取 PSD 内嵌的 Photoshop 合并预览图层（保留 PS 样式与调色效果），低内存安全导入。"
                                } else {
                                    "该 PSD 未包含合并预览层，将自动逐层流式合并可见图层作为成品图导入。"
                                },
                                fontSize = 13.sp,
                                color = palette.textSecondary
                            )
                        }
                        1 -> {
                            Column {
                                Text("开关或调节任意图层的透明度后合成导入：", fontSize = 12.sp, color = palette.textSecondary)
                                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                                    items(editableLayers, key = { it.id }) { node ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = (node.depth * 14).dp, top = 2.dp, bottom = 2.dp)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    if (node.isGroup) Icons.Rounded.Folder else Icons.Rounded.Layers,
                                                    contentDescription = null,
                                                    tint = if (node.isGroup) palette.primary else palette.textSecondary
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(node.name, modifier = Modifier.weight(1f), fontSize = 13.sp)
                                                Switch(
                                                    checked = node.visible,
                                                    onCheckedChange = { checked ->
                                                        editableLayers = editableLayers.map {
                                                            if (it.id == node.id) it.copy(visible = checked) else it
                                                        }
                                                    }
                                                )
                                            }
                                            if (!node.isGroup && node.visible) {
                                                Slider(
                                                    value = node.opacity,
                                                    onValueChange = { op ->
                                                        editableLayers = editableLayers.map {
                                                            if (it.id == node.id) it.copy(opacity = op) else it
                                                        }
                                                    },
                                                    valueRange = 0f..1f
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            Column {
                                Text(
                                    "检测到 ${splittableItems.size} 个顶层图层组/独立图层，勾选要拆分成独立眼珠批量导入的项：",
                                    fontSize = 12.sp,
                                    color = palette.textSecondary
                                )
                                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                                    items(splittableItems, key = { it.id }) { item ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Checkbox(
                                                checked = item.id in selectedSplitIds,
                                                onCheckedChange = { checked ->
                                                    selectedSplitIds = if (checked) selectedSplitIds + item.id else selectedSplitIds - item.id
                                                }
                                            )
                                            Text(
                                                text = "${if (item.isGroup) "[组] " else ""}${item.name}",
                                                fontSize = 13.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            StudioPrimaryButton(
                text = when (modeIndex) {
                    3 -> "一键拆出 (${selectedColorIds.size} 色)"
                    0 -> "导入成品图"
                    1 -> "合成导入"
                    else -> "批量拆出 (${selectedSplitIds.size})"
                },
                onClick = {
                    when (modeIndex) {
                        3 -> onImportColorVariants(selectedColorIds, includeBackground, selectedOrderMode)
                        0 -> onImportComposite(includeBackground)
                        1 -> onImportCustomLayers(editableLayers, includeBackground)
                        else -> onImportSplitBatch(selectedSplitIds, includeBackground)
                    }
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
