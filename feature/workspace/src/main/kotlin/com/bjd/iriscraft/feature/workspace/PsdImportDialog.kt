package com.bjd.iriscraft.feature.workspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.model.PsdLayerNode

@Composable
fun PsdImportDialog(
    session: PsdImportSession,
    onDismiss: () -> Unit,
    onImportComposite: () -> Unit,
    onImportCustomLayers: (List<PsdLayerNode>) -> Unit,
    onImportSplitBatch: (Set<String>) -> Unit
) {
    val palette = LocalStudioPalette.current
    val doc = session.document

    val splittableItems = remember(doc) {
        val groups = doc.layersTopToBottom.filter { it.node.isGroup && it.node.depth == 0 }.map { it.node }
        val standalone = doc.layersTopToBottom.filter {
            !it.node.isGroup && it.node.parentGroupId == null && it.channelSlices.isNotEmpty()
        }.map { it.node }
        groups + standalone
    }

    var modeIndex by remember(doc) {
        mutableIntStateOf(if (splittableItems.size > 1) 2 else 0)
    }
    var editableLayers by remember(session) {
        mutableStateOf(doc.layersTopToBottom.map { it.node })
    }

    var selectedSplitIds by remember(splittableItems) {
        mutableStateOf(splittableItems.filter { it.visible }.map { it.id }.toSet().ifEmpty {
            splittableItems.map { it.id }.toSet()
        })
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
                    options = listOf(0, 1, 2),
                    selected = modeIndex,
                    labelOf = {
                        when (it) {
                            0 -> "A·合并成品"
                            1 -> "B·图层调控"
                            else -> "C·批量拆出"
                        }
                    },
                    onSelect = { modeIndex = it }
                )

                AnimatedContent(
                    targetState = modeIndex,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "psdModeTab"
                ) { tab ->
                    when (tab) {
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
                    0 -> "导入成品图"
                    1 -> "合成导入"
                    else -> "批量拆出 (${selectedSplitIds.size})"
                },
                onClick = {
                    when (modeIndex) {
                        0 -> onImportComposite()
                        1 -> onImportCustomLayers(editableLayers)
                        else -> onImportSplitBatch(selectedSplitIds)
                    }
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
