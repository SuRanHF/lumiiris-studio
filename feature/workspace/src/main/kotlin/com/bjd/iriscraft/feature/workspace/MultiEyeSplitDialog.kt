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
import androidx.compose.ui.graphics.Color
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
 * Shows cropped eye candidates and lets the user apply smart pair deduplication (e.g. 2 pairs -> 1 pair)
 * or pick any custom subset with 1 tap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MultiEyeSplitDialog(
    split: PendingMultiEyeSplit,
    onDismissKeepUnsplit: () -> Unit,
    onApplySelection: (indices: List<Int>, forcePairModeIfSingle: Boolean) -> Unit
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    val plan = split.plan

    var selectedSet by remember(split) {
        mutableStateOf(plan.recommendedIndices.toSet())
    }

    val primaryButtonText = when {
        plan.topology == EyeSheetTopology.TWO_PAIRS_IDENTICAL && plan.recommendedIndices.size == 1 ->
            "变成 1 对纯净眼珠 (去重提取 · 推荐)"
        plan.topology == EyeSheetTopology.TWO_PAIRS_IDENTICAL && plan.recommendedIndices.size == 2 ->
            "保留第 1 对 · 左+右 2 颗 (推荐)"
        plan.topology == EyeSheetTopology.TWO_PAIRS_DISTINCT ->
            "去重提取 ${plan.recommendedIndices.size} 款配色 (推荐)"
        plan.topology == EyeSheetTopology.ONE_PAIR_SYMMETRIC ->
            "提取纯净单瞳 · 成对排布 (推荐)"
        plan.topology == EyeSheetTopology.ONE_PAIR_ASYMMETRIC ->
            "拆分为左+右 2 颗导入 (推荐)"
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

                Text(
                    "已智能定位切分候选（点击圆圈可自选保留）：",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    for (cand in split.candidates) {
                        val isSelected = cand.index in selectedSet
                        val imageReq = remember(cand.cropFile) {
                            ImageRequest.Builder(context)
                                .data(cand.cropFile)
                                .size(192)
                                .build()
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) palette.primary.copy(alpha = 0.12f) else palette.cardBackground,
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) palette.primary else palette.divider
                            ),
                            modifier = Modifier.clickable {
                                val next = if (isSelected) selectedSet - cand.index else selectedSet + cand.index
                                if (next.isNotEmpty()) selectedSet = next
                            }
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(8.dp)
                            ) {
                                Box(contentAlignment = Alignment.TopEnd) {
                                    AsyncImage(
                                        model = imageReq,
                                        contentDescription = "眼珠 #${cand.index + 1}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(62.dp)
                                            .clip(CircleShape)
                                    )
                                    if (isSelected) {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = "已选中",
                                            tint = palette.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "#${cand.index + 1} ${if (cand.isRecommended) "·推荐" else ""}",
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) palette.primary else palette.textSecondary
                                )
                            }
                        }
                    }
                }

                // Quick action chips row for common 4-eye / 2-eye choices
                if (plan.regions.size >= 2) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (plan.regions.size >= 4 && plan.recommendedIndices.size == 1 && plan.pairRepresentativeIndices.size == 2) {
                            OutlinedButton(
                                onClick = {
                                    onApplySelection(plan.pairRepresentativeIndices, false)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("保留第1对 (2颗)", fontSize = 11.sp, maxLines = 1)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                onApplySelection(plan.allIndices, false)
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("全部拆为 ${plan.regions.size} 颗", fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }

                if (selectedSet.sorted() != plan.recommendedIndices) {
                    OutlinedButton(
                        onClick = {
                            val chosen = selectedSet.sorted()
                            onApplySelection(chosen, chosen.size == 1)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("按自选导入 (${selectedSet.size} 颗)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        },
        confirmButton = {
            StudioPrimaryButton(
                text = primaryButtonText,
                onClick = {
                    onApplySelection(plan.recommendedIndices, plan.recommendedIndices.size == 1)
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismissKeepUnsplit) {
                Text("保持整图不切")
            }
        }
    )
}
