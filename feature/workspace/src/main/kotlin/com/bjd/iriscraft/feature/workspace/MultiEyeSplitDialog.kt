package com.bjd.iriscraft.feature.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.psd.EyeSheetTopology

/**
 * Interactive confirmation dialog displayed when an imported PSD/image contains 2 or 4+ eyes.
 * Displays checkable Left+Right pair cards (选择哪几对导入) so users can freely choose any subset
 * of detected pairs (1st pair, 2nd pair, all pairs, etc.), with optional advanced single-eye/custom pairing.
 */
@Composable
fun MultiEyeSplitDialog(
    split: PendingMultiEyeSplit,
    onDismissKeepUnsplit: () -> Unit,
    onApplyPairs: (pairs: List<Pair<Int, Int>>) -> Unit,
    onApplySelection: (indices: List<Int>, forcePairModeIfSingle: Boolean) -> Unit
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    val plan = split.plan

    val dedupedPairs = plan.dedupedPairGroups
    val allPairs = plan.pairGroups
    val hasPairs = allPairs.isNotEmpty()

    // Multi-pair checkbox selection: users can freely check which pair(s) to import!
    var selectedPairIndices by remember(split) {
        val defaultChecked = allPairs.indices.filter { allPairs[it] in dedupedPairs }.toSet()
        mutableStateOf(defaultChecked.ifEmpty { if (allPairs.isNotEmpty()) setOf(0) else emptySet() })
    }

    var showAdvancedSingleMode by remember(split) { mutableStateOf(!hasPairs || plan.suggestSingleImportByDefault) }
    var selectedSingles by remember(split) {
        mutableStateOf(plan.recommendedIndices.toSet())
    }

    val chosenPairsList = remember(selectedPairIndices, allPairs) {
        selectedPairIndices.sorted().mapNotNull { allPairs.getOrNull(it) }
    }

    val batch = split.colorVariantBatch
    val primaryButtonText = when {
        batch != null && hasPairs && chosenPairsList.isEmpty() -> "请至少勾选 1 对"
        batch != null && hasPairs ->
            "提取所选 ${chosenPairsList.size} 对并套用至 ${batch.variants.size} 款颜色"
        hasPairs && chosenPairsList.isEmpty() -> "请至少勾选 1 对"
        hasPairs && chosenPairsList.size == 1 && allPairs.size >= 2 && plan.topology == EyeSheetTopology.TWO_PAIRS_IDENTICAL ->
            "导入已选 ${chosenPairsList.size} 对（去重推荐）"
        hasPairs ->
            "导入已选 ${chosenPairsList.size} 对 · 铺满整页"
        else ->
            "导入已选 (${selectedSingles.size} 颗)"
    }

    val dedupedSet = remember(dedupedPairs) { dedupedPairs.toSet() }
    val duplicateCount = (allPairs.size - dedupedPairs.size).coerceAtLeast(0)

    AlertDialog(
        onDismissRequest = onDismissKeepUnsplit,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = palette.primary)
                Column {
                    Text(
                        if (batch != null) "先选第 1 款颜色里的对眼（共 ${batch.variants.size} 色）" else plan.summaryTitle,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        if (batch != null) "基准示例：${batch.variants.firstOrNull()?.name ?: split.sourceFileName} · 选择后将批量套用到所有已选颜色" else split.sourceFileName,
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    plan.summaryDetail,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = palette.textSecondary
                )

                // Checkable Left+Right Pair Cards (选择要导入哪几对), virtualized via LazyColumn for 100~400+ pair sheets
                if (hasPairs) {
                    val unpairedCount = (split.candidates.size - allPairs.size * 2).coerceAtLeast(0)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "点击勾选要导入的对眼（已选 ${selectedPairIndices.size}/${allPairs.size} 对）：",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (unpairedCount > 0) {
                        Text(
                            "另有 $unpairedCount 颗未自动配对（可点下方「手动重配对 / 按单颗拆分」查看或补选）",
                            fontSize = 10.sp,
                            color = palette.primary
                        )
                    }

                    if (allPairs.size >= 2) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    selectedPairIndices = allPairs.indices.filter { allPairs[it] in dedupedSet }.toSet()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    if (duplicateCount > 0) "自动去重 (${dedupedPairs.size} 对)" else "推荐去重 (${dedupedPairs.size} 对)",
                                    fontSize = 11.sp,
                                    maxLines = 1
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    selectedPairIndices = allPairs.indices.toSet()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("全选全部 (${allPairs.size} 对)", fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }

                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                    ) {
                        itemsIndexed(
                            items = allPairs,
                            key = { pairIdx, _ -> pairIdx }
                        ) { pairIdx, (lIdx, rIdx) ->
                            val candL = split.candidates.getOrNull(lIdx)
                            val candR = split.candidates.getOrNull(rIdx)
                            if (candL != null && candR != null) {
                                val checked = pairIdx in selectedPairIndices
                                val isRecPair = (lIdx to rIdx) in dedupedSet
                                val reqL = remember(candL.cropFile) {
                                    ImageRequest.Builder(context).data(candL.cropFile).size(128).build()
                                }
                                val reqR = remember(candR.cropFile) {
                                    ImageRequest.Builder(context).data(candR.cropFile).size(128).build()
                                }
                                val togglePair = {
                                    selectedPairIndices = if (checked) {
                                        if (selectedPairIndices.size > 1) selectedPairIndices - pairIdx else selectedPairIndices
                                    } else {
                                        selectedPairIndices + pairIdx
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (checked) palette.primary.copy(alpha = 0.11f) else palette.cardBackground,
                                    border = BorderStroke(
                                        width = if (checked) 1.5.dp else 1.dp,
                                        color = if (checked) palette.primary else palette.divider
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(onClick = togglePair)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { togglePair() }
                                        )
                                        AsyncImage(
                                            model = reqL,
                                            contentDescription = "左眼 #${lIdx + 1}",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(palette.surfaceElevated.copy(alpha = 0.5f))
                                        )
                                        AsyncImage(
                                            model = reqR,
                                            contentDescription = "右眼 #${rIdx + 1}",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(palette.surfaceElevated.copy(alpha = 0.5f))
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "第 ${pairIdx + 1} 对（#${lIdx + 1} 左 + #${rIdx + 1} 右）",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = palette.textPrimary
                                            )
                                            Text(
                                                when {
                                                    checked && isRecPair -> "已选中 · 保持左+右成对排版"
                                                    checked -> "已选中 · 两两成对导入"
                                                    !isRecPair -> "未选（检测到与前面款式颜色重复，已去重）· 点击可勾选"
                                                    else -> "未选 · 点击勾选导入此对"
                                                },
                                                fontSize = 10.sp,
                                                color = if (checked) palette.primary else palette.textSecondary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (plan.suggestSingleImportByDefault) {
                        OutlinedButton(
                            onClick = { onApplySelection(plan.allIndices, false) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "按独立单颗拆开导入 (${split.candidates.size} 颗，不绑成对)",
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }

                    TextButton(
                        onClick = { showAdvancedSingleMode = !showAdvancedSingleMode },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (showAdvancedSingleMode) "收起单颗高级自定义" else "手动重配对 / 按单颗拆分（高级）",
                            fontSize = 11.sp
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            if (showAdvancedSingleMode) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                AnimatedVisibility(visible = showAdvancedSingleMode || !hasPairs) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "点选单颗候选（选偶数颗可重新两两配对，也可按单颗散拆）：",
                            fontSize = 11.sp,
                            color = palette.textSecondary
                        )
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 58.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                        ) {
                            items(
                                items = split.candidates,
                                key = { it.index }
                            ) { cand ->
                                val isSelected = cand.index in selectedSingles
                                val imageReq = remember(cand.cropFile) {
                                    ImageRequest.Builder(context)
                                        .data(cand.cropFile)
                                        .size(144)
                                        .build()
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isSelected) palette.primary.copy(alpha = 0.12f) else palette.cardBackground,
                                    border = BorderStroke(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) palette.primary else palette.divider
                                    ),
                                    modifier = Modifier.clickable {
                                        val next = if (isSelected) selectedSingles - cand.index else selectedSingles + cand.index
                                        if (next.isNotEmpty()) selectedSingles = next
                                    }
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.padding(6.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.TopEnd) {
                                            AsyncImage(
                                                model = imageReq,
                                                contentDescription = "眼珠 #${cand.index + 1}",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier
                                                    .size(44.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(palette.surfaceElevated.copy(alpha = 0.5f))
                                            )
                                            if (isSelected) {
                                                Icon(
                                                    Icons.Rounded.CheckCircle,
                                                    contentDescription = "已选中",
                                                    tint = palette.primary,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "#${cand.index + 1}",
                                            fontSize = 10.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) palette.primary else palette.textSecondary
                                        )
                                    }
                                }
                            }
                        }

                        val orderedSingles = selectedSingles.sorted()
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (orderedSingles.size >= 2 && orderedSingles.size % 2 == 0) {
                                val customPairs = (orderedSingles.indices step 2).map {
                                    orderedSingles[it] to orderedSingles[it + 1]
                                }
                                OutlinedButton(
                                    onClick = { onApplyPairs(customPairs) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("两两配对 (${customPairs.size} 对)", fontSize = 11.sp, maxLines = 1)
                                }
                            }
                            OutlinedButton(
                                onClick = { onApplySelection(orderedSingles, orderedSingles.size == 1) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("独立单颗 (${orderedSingles.size} 颗)", fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            StudioPrimaryButton(
                text = primaryButtonText,
                onClick = {
                    if (hasPairs) {
                        if (chosenPairsList.isNotEmpty()) {
                            onApplyPairs(chosenPairsList)
                        }
                    } else {
                        val ordered = selectedSingles.sorted()
                        onApplySelection(ordered, ordered.size == 1)
                    }
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismissKeepUnsplit) {
                Text(if (split.unsplitFullFile != null) "保持整图不切" else "取消")
            }
        }
    )
}
