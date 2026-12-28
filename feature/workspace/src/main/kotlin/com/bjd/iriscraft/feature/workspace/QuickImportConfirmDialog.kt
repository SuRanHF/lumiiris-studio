package com.bjd.iriscraft.feature.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import com.bjd.iriscraft.core.designsystem.StudioChip
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSliderRow
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.model.BjdEyePresets
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeMetrics
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutUnitMode
import java.io.File

/**
 * Post-import confirmation sheet: lets the user confirm calibrated vertical height (mm),
 * fill-whole-sheet vs quantity, unit mode, and gaps on EVERY single or batch import.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickImportConfirmDialog(
    asset: EyeAsset,
    batchCount: Int = 1,
    currentConfig: LayoutConfig,
    isOnlyAsset: Boolean,
    preferredDiameterMm: Float? = null,
    onDismiss: () -> Unit,
    onConfirmAndLayout: (
        diameterMm: Float,
        irisRatio: Float,
        fillStrategy: FillStrategy,
        desiredCount: Int,
        unitMode: LayoutUnitMode,
        hGapMm: Float,
        vGapMm: Float,
        useOriginalDpi1to1: Boolean,
        alsoSaveToLibrary: Boolean,
        customGroupName: String
    ) -> Unit
) {
    val palette = LocalStudioPalette.current
    var diameterMm by remember(asset, preferredDiameterMm) {
        mutableFloatStateOf((preferredDiameterMm ?: asset.nominalDiameterMm).coerceIn(3f, 100f))
    }
    var irisRatio by remember(asset) { mutableFloatStateOf(asset.irisRatio) }
    var fillStrategy by remember(currentConfig) {
        mutableStateOf(currentConfig.fillStrategy)
    }
    var desiredCount by remember(asset) { mutableIntStateOf(asset.desiredCount) }
    var unitMode by remember(currentConfig) { mutableStateOf(currentConfig.unitMode) }
    var hGapMm by remember(currentConfig) { mutableFloatStateOf(currentConfig.horizontalGapMm) }
    var vGapMm by remember(currentConfig) { mutableFloatStateOf(currentConfig.verticalGapMm) }
    var useOriginalDpi by remember(asset) { mutableStateOf(false) }
    var alsoSaveToLibrary by remember(asset) { mutableStateOf(false) }
    var groupNameInput by remember(asset) { mutableStateOf(asset.effectiveImportGroupName) }
    val previewCalibrated = remember(asset, diameterMm, useOriginalDpi) {
        if (useOriginalDpi) EyeMetrics.applyOriginalPhysicalSize(asset)
        else EyeMetrics.applyCalibratedVerticalDiameter(asset, diameterMm)
    }
    val effectiveDpiLabel = if (asset.sourceDpi > 1f) "${asset.sourceDpi.toInt()} DPI" else "默认 300 DPI"

    val context = LocalContext.current
    val previewReq = remember(asset.localBitmapPath) {
        ImageRequest.Builder(context)
            .data(File(asset.localBitmapPath))
            .size(160)
            .build()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = previewReq,
                    contentDescription = asset.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surfaceElevated.copy(alpha = 0.5f))
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        if (batchCount > 1) "设置本批 ${batchCount} 款眼珠尺寸" else "确认排版规格",
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                    Text(
                        if (batchCount > 1) "${asset.name} 等共 ${batchCount} 款（按实测上下高度）" else asset.name,
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = groupNameInput,
                    onValueChange = { groupNameInput = it },
                    label = { Text("本次导入分组名称（随时可改）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(BjdEyePresets.SECTION_LABEL, fontSize = 12.sp, color = palette.textSecondary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StudioChip(
                        label = "原图 1:1 (${"%.1f".format(asset.originalPhysicalHeightMm)}mm · $effectiveDpiLabel)",
                        selected = useOriginalDpi,
                        onClick = {
                            useOriginalDpi = true
                            diameterMm = asset.originalPhysicalHeightMm.coerceIn(3f, 100f)
                        }
                    )
                    BjdEyePresets.all.forEach { p ->
                        StudioChip(
                            label = p.label,
                            selected = !useOriginalDpi && kotlin.math.abs(diameterMm - p.diameterMm) < 0.1f,
                            onClick = {
                                useOriginalDpi = false
                                diameterMm = p.diameterMm
                                irisRatio = p.defaultIrisRatio
                            }
                        )
                    }
                }
                StudioSliderRow(
                    label = "微调实际高度",
                    valueText = "${"%.1f".format(diameterMm)} mm",
                    value = diameterMm,
                    valueRange = 3f..100f,
                    onValueChange = {
                        useOriginalDpi = false
                        diameterMm = it
                    }
                )
                Text(
                    buildString {
                        append("实测等比输出：${"%.1f".format(previewCalibrated.targetWidthMm)} × ${"%.1f".format(previewCalibrated.targetHeightMm)} mm")
                        if (useOriginalDpi) {
                            append("（原图 $effectiveDpiLabel 1:1 物理还原）")
                        } else if (asset.verticalContentRatio < 0.99f) {
                            append("（已按内部圆点占比 ${(asset.verticalContentRatio * 100).toInt()}% 自动补偿）")
                        }
                    },
                    fontSize = 11.sp,
                    color = palette.primary
                )

                StudioSwitchRow(
                    title = "同时存入常驻眼珠库",
                    subtitle = "独立持久化保存，以后随时顺手导入免再找原文件",
                    checked = alsoSaveToLibrary,
                    onCheckedChange = { alsoSaveToLibrary = it }
                )

                StudioSegmentedSelector(
                    options = FillStrategy.entries,
                    selected = fillStrategy,
                    labelOf = {
                        if (it == FillStrategy.AUTO_FILL_SINGLE) "铺满整页（默认）" else "指定数量排布"
                    },
                    onSelect = { fillStrategy = it }
                )

                if (fillStrategy == FillStrategy.MIXED_BATCH) {
                    StudioSliderRow(
                        label = if (unitMode == LayoutUnitMode.PAIR) "排布对数" else "排布颗数",
                        valueText = "$desiredCount",
                        value = desiredCount.toFloat(),
                        valueRange = 1f..30f,
                        onValueChange = { desiredCount = it.toInt() }
                    )
                }

                StudioSegmentedSelector(
                    options = LayoutUnitMode.entries,
                    selected = unitMode,
                    labelOf = { it.displayName },
                    onSelect = { unitMode = it }
                )
                Text(
                    text = if (unitMode == LayoutUnitMode.PAIR) {
                        "左右成对：每张单眼图自动补出右眼凑成 1 对；若已分别导入左/右两张图请选「单颗独立」"
                    } else {
                        "单颗独立：每张图按单颗原样排布，不会自动多生成对称眼"
                    },
                    fontSize = 10.5.sp,
                    color = palette.textSecondary
                )

                StudioSliderRow(
                    label = "横向宽距（列距）",
                    valueText = "${"%.1f".format(hGapMm)} mm",
                    value = hGapMm,
                    valueRange = 0f..20f,
                    onValueChange = { hGapMm = it }
                )
                StudioSliderRow(
                    label = "纵向行距",
                    valueText = "${"%.1f".format(vGapMm)} mm",
                    value = vGapMm,
                    valueRange = 0f..20f,
                    onValueChange = { vGapMm = it }
                )
            }
        },
        confirmButton = {
            StudioPrimaryButton(
                text = "确认并一键排好",
                onClick = {
                    onConfirmAndLayout(
                        diameterMm,
                        irisRatio,
                        fillStrategy,
                        desiredCount,
                        unitMode,
                        hGapMm,
                        vGapMm,
                        useOriginalDpi,
                        alsoSaveToLibrary,
                        groupNameInput
                    )
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("稍后") }
        }
    )
}
