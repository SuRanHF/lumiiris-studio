package com.bjd.iriscraft.feature.workspace

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioChip
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.layout.QuickBatchExportPlanner
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.QuickBatchExportFormat
import com.bjd.iriscraft.core.model.QuickBatchExportPreset
import com.bjd.iriscraft.core.model.QuickBatchJobItem
import com.bjd.iriscraft.core.model.QuickBatchSplitOverride
import java.util.UUID

/**
 * 1:1 PC v1.3.6 Quick Multi-Size Batch Export Sheet:
 * Enter shorthand like "13, 12, 10, 7+8, 4+5" or pick starter presets, configure per-job split
 * direction & per-size weights, save presets, and batch-export all sheets in PSD / PNG / PDF.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun QuickBatchExportSheet(
    initialFormat: QuickBatchExportFormat,
    initialJobs: List<QuickBatchJobItem>,
    savedPresets: List<QuickBatchExportPreset>,
    enabledAssetCount: Int,
    onDismiss: () -> Unit,
    onSaveState: (QuickBatchExportFormat, List<QuickBatchJobItem>, List<QuickBatchExportPreset>?) -> Unit,
    onStartExport: (QuickBatchExportFormat, List<QuickBatchJobItem>) -> Unit
) {
    val palette = LocalStudioPalette.current
    var format by remember(initialFormat) { mutableStateOf(initialFormat) }
    var jobs by remember(initialJobs) {
        mutableStateOf(initialJobs.ifEmpty { QuickBatchExportPlanner.createDefaultJobs() })
    }
    var specInput by remember { mutableStateOf("13, 12, 10, 7+8, 4+5") }
    var presetNameInput by remember { mutableStateOf("") }
    val enabledCount = jobs.count { it.enabled }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "极速批量多尺寸出图",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "当前基于 $enabledAssetCount 款启用眼珠，一键生成多张整页/双尺寸混拼成品",
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = palette.textSecondary)
                }
            }

            StudioSegmentedSelector(
                options = QuickBatchExportFormat.entries,
                selected = format,
                labelOf = { it.displayName },
                onSelect = {
                    format = it
                    onSaveState(it, jobs, null)
                }
            )

            // Shorthand Quick Spec Parser ("13, 12, 10, 7+8, 4+5")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = specInput,
                    onValueChange = { specInput = it },
                    label = { Text("快捷规格（如 13, 12, 10, 7+8, 4+5）", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                StudioPrimaryButton(
                    text = "解析",
                    secondary = true,
                    onClick = {
                        val parsed = QuickBatchExportPlanner.parseSpecText(specInput)
                        if (parsed.isNotEmpty()) {
                            jobs = parsed
                            onSaveState(format, parsed, null)
                        }
                    }
                )
            }

            // Starter Quick Specs + Saved Presets
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                StudioChip(
                    label = "经典5张(13/12/10/7+8/4+5)",
                    selected = false,
                    onClick = {
                        specInput = "13, 12, 10, 7+8, 4+5"
                        jobs = QuickBatchExportPlanner.createDefaultJobs()
                        onSaveState(format, jobs, null)
                    }
                )
                StudioChip(
                    label = "常规4张(16/14/12/10)",
                    selected = false,
                    onClick = {
                        specInput = "16, 14, 12, 10"
                        jobs = QuickBatchExportPlanner.parseSpecText(specInput)
                        onSaveState(format, jobs, null)
                    }
                )
                savedPresets.forEach { preset ->
                    StudioChip(
                        label = "★ ${preset.name}",
                        selected = false,
                        onClick = {
                            format = preset.format
                            jobs = preset.jobs.ifEmpty { QuickBatchExportPlanner.createDefaultJobs() }
                            onSaveState(format, jobs, null)
                        }
                    )
                }
            }

            // Save Custom Batch Preset Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = presetNameInput,
                    onValueChange = { presetNameInput = it },
                    placeholder = { Text("存为批量预设名（如：常用水贴5张）", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                StudioPrimaryButton(
                    text = "存预设",
                    secondary = true,
                    enabled = presetNameInput.trim().isNotEmpty() && jobs.isNotEmpty(),
                    onClick = {
                        val p = QuickBatchExportPreset(
                            id = "qbp_${UUID.randomUUID().toString().replace("-", "").take(8)}",
                            name = presetNameInput.trim(),
                            format = format,
                            jobs = jobs,
                            updatedAtEpochMs = System.currentTimeMillis()
                        )
                        val nextPresets = listOf(p) + savedPresets.filterNot { it.name == p.name }
                        onSaveState(format, jobs, nextPresets)
                        presetNameInput = ""
                    }
                )
            }

            // Job Queue List
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(jobs, key = { _, item -> item.id }) { idx, job ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.cardBackground,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.6.dp, palette.divider, RoundedCornerShape(14.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = job.enabled,
                                    onCheckedChange = { ck ->
                                        jobs = jobs.toMutableList().also { it[idx] = job.copy(enabled = ck) }
                                        onSaveState(format, jobs, null)
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    val title = job.sizesMm.joinToString(" + ") {
                                        "${QuickBatchExportPlanner.formatCleanSize(it)}mm"
                                    }
                                    Text(
                                        text = "第 ${idx + 1} 张 · $title",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (job.enabled) palette.textPrimary else palette.textSecondary
                                    )
                                    Text(
                                        text = if (job.sizesMm.size > 1) "多尺寸同页分排" else "单尺寸铺满整页",
                                        fontSize = 10.5.sp,
                                        color = palette.textSecondary
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        jobs = jobs.filterNot { it.id == job.id }
                                        onSaveState(format, jobs, null)
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "删除任务",
                                        tint = Color(0xFFEF4444),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            if (job.sizesMm.size > 1) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("分排:", fontSize = 11.sp, color = palette.textSecondary)
                                    QuickBatchSplitOverride.entries.forEach { sp ->
                                        StudioChip(
                                            label = sp.displayName,
                                            selected = job.splitDirectionOverride == sp,
                                            onClick = {
                                                jobs = jobs.toMutableList().also {
                                                    it[idx] = job.copy(splitDirectionOverride = sp)
                                                }
                                                onSaveState(format, jobs, null)
                                            }
                                        )
                                    }
                                }

                                // Per-size slot weight steppers (PC parity)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    job.sizesMm.forEachIndexed { sIdx, sz ->
                                        val delta = job.effectiveSizeWeightDelta(sIdx)
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = palette.surfaceElevated.copy(alpha = 0.8f)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    "${QuickBatchExportPlanner.formatCleanSize(sz)}mm",
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = palette.textPrimary
                                                )
                                                Icon(
                                                    Icons.Rounded.Remove,
                                                    contentDescription = "降权",
                                                    tint = palette.textSecondary,
                                                    modifier = Modifier
                                                        .size(16.dp)
                                                        .clickable {
                                                            val base = MutableList(job.sizesMm.size) { job.effectiveSizeWeightDelta(it) }
                                                            base[sIdx] = (base[sIdx] - 1).coerceIn(
                                                                EyeAsset.MIN_LAYOUT_WEIGHT_DELTA,
                                                                EyeAsset.MAX_LAYOUT_WEIGHT_DELTA
                                                            )
                                                            jobs = jobs.toMutableList().also {
                                                                it[idx] = job.copy(sizeWeightDeltas = base)
                                                            }
                                                            onSaveState(format, jobs, null)
                                                        }
                                                )
                                                Text(
                                                    text = if (delta >= 0) "+$delta" else "$delta",
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (delta != 0) palette.primary else palette.textSecondary
                                                )
                                                Icon(
                                                    Icons.Rounded.Add,
                                                    contentDescription = "加权",
                                                    tint = palette.primary,
                                                    modifier = Modifier
                                                        .size(16.dp)
                                                        .clickable {
                                                            val base = MutableList(job.sizesMm.size) { job.effectiveSizeWeightDelta(it) }
                                                            base[sIdx] = (base[sIdx] + 1).coerceIn(
                                                                EyeAsset.MIN_LAYOUT_WEIGHT_DELTA,
                                                                EyeAsset.MAX_LAYOUT_WEIGHT_DELTA
                                                            )
                                                            jobs = jobs.toMutableList().also {
                                                                it[idx] = job.copy(sizeWeightDeltas = base)
                                                            }
                                                            onSaveState(format, jobs, null)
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

            StudioPrimaryButton(
                text = "一键批量导出 $enabledCount 份 ${format.extension.uppercase()}（自动存入系统目录）",
                enabled = enabledCount > 0 && enabledAssetCount > 0,
                onClick = {
                    onSaveState(format, jobs, null)
                    onStartExport(format, jobs)
                },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}
