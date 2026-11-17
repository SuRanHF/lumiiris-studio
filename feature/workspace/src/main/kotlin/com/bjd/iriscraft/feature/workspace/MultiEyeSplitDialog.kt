package com.bjd.iriscraft.feature.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.AlertDialog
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
 * Displays grouped Left+Right pairs (两两成对) by default so 2-pair PSD sheets never fragment
 * into 4 unrelated single items unless manually chosen.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    val hasPairs = dedupedPairs.isNotEmpty()

    var selectedSet by remember(split) {
        mutableStateOf(plan.recommendedIndices.toSet())
    }

    val primaryButtonText = when {
        hasPairs && plan.topology == EyeSheetTopology.TWO_PAIRS_IDENTICAL ->
            "去重保留 1 对 [左+右] 铺满整页 (推荐)"
        hasPairs && plan.topology == EyeSheetTopology.TWO_PAIRS_DISTINCT ->
            "按两两成对导入 ${dedupedPairs.size} 对 铺满整页 (推荐)"
        hasPairs && (plan.topology == EyeSheetTopology.ONE_PAIR_SYMMETRIC || plan.topology == EyeSheetTopology.ONE_PAIR_ASYMMETRIC) ->
            "按左+右成对导入 1 对 铺满整页 (推荐)"
        hasPairs ->
            "按两两成对导入 ${dedupedPairs.size} 对 (推荐)"
        else ->
            "智能去重导入 (${plan.recommendedIndices.size} 颗 · 推荐)"
    }

    AlertDialog(
        onDismissRequest = onDismissKeepUnsplit,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = palette.primary)
                Column {
                    Text(plan.summaryTitle, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(split.sourceFileName, fontSize = 11.sp, color = palette.textSecondary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    plan.summaryDetail,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = palette.textSecondary
                )

                // Visual Pair Groupings (两两成对视图)
                if (allPairs.isNotEmpty()) {
                    Text(
                        "识别到的两两成对分组：",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        allPairs.forEachIndexed { pairIdx, (lIdx, rIdx) ->
                            val candL = split.candidates.getOrNull(lIdx)
                            val candR = split.candidates.getOrNull(rIdx)
                            if (candL != null && candR != null) {
                                val isRecPair = (lIdx to rIdx) in dedupedPairs
                                val reqL = remember(candL.cropFile) {
                                    ImageRequest.Builder(context).data(candL.cropFile).size(128).build()
                                }
                                val reqR = remember(candR.cropFile) {
                                    ImageRequest.Builder(context).data(candR.cropFile).size(128).build()
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isRecPair) palette.primary.copy(alpha = 0.10f) else palette.cardBackground,
                                    border = BorderStroke(
                                        width = if (isRecPair) 1.5.dp else 1.dp,
                                        color = if (isRecPair) palette.primary else palette.divider
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        AsyncImage(
                                            model = reqL,
                                            contentDescription = "左眼 #${lIdx + 1}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(38.dp).clip(CircleShape)
                                        )
                                        AsyncImage(
                                            model = reqR,
                                            contentDescription = "右眼 #${rIdx + 1}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(38.dp).clip(CircleShape)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "第 ${pairIdx + 1} 对（#${lIdx + 1} 左 + #${rIdx + 1} 右）",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = palette.textPrimary
                                            )
                                            Text(
                                                if (isRecPair) "推荐保留此对（成对印刷互不拆散）" else "与第 1 对同款，已自动去重折叠",
                                                fontSize = 10.sp,
                                                color = if (isRecPair) palette.primary else palette.textSecondary
                                            )
                                        }
                                        if (isRecPair) {
                                            Icon(
                                                Icons.Rounded.CheckCircle,
                                                contentDescription = "保留此对",
                                                tint = palette.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Secondary row when 2 pairs duplicate -> let user still keep all pairs two-by-two if desired
                if (allPairs.size > dedupedPairs.size && allPairs.size >= 2) {
                    OutlinedButton(
                        onClick = { onApplyPairs(allPairs) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("保留全部 ${allPairs.size} 对（两两成对导入，不去重）", fontSize = 12.sp)
                    }
                }

                Text(
                    "或点击单颗候选手动微调导入：",
                    fontSize = 11.sp,
                    color = palette.textSecondary
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    for (cand in split.candidates) {
                        val isSelected = cand.index in selectedSet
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
                                val next = if (isSelected) selectedSet - cand.index else selectedSet + cand.index
                                if (next.isNotEmpty()) selectedSet = next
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
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(48.dp).clip(CircleShape)
                                    )
                                    if (isSelected) {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = "已选中",
                                            tint = palette.primary,
                                            modifier = Modifier.size(15.dp)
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

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = { onApplySelection(selectedSet.sorted(), selectedSet.size == 1) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("自选 (${selectedSet.size} 颗)", fontSize = 11.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onApplySelection(plan.allIndices, false) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("全部拆为单颗 (${plan.regions.size})", fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {
            StudioPrimaryButton(
                text = primaryButtonText,
                onClick = {
                    if (hasPairs) {
                        onApplyPairs(dedupedPairs)
                    } else {
                        onApplySelection(plan.recommendedIndices, plan.recommendedIndices.size == 1)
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
