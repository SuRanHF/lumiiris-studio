package com.bjd.iriscraft.feature.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioChip
import com.bjd.iriscraft.core.designsystem.StudioDropdownRow
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSliderRow
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.image.HighlightOverlayProvider
import com.bjd.iriscraft.core.model.BjdEyePresets
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeBaseConfig
import com.bjd.iriscraft.core.model.EyeMetrics

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssetDetailAndFissionDialog(
    asset: EyeAsset,
    globalEyeBase: EyeBaseConfig = EyeBaseConfig(),
    globalPairRightEyeMirror: Boolean = false,
    onDismiss: () -> Unit,
    onApplyAssetEdit: (EyeAsset) -> Unit,
    onGenerateColorVariants: (useCurated: Boolean, count: Int) -> Unit,
    onGenerateMultiSizes: (sizesMm: List<Float>, countPerSize: Int) -> Unit = { _, _ -> },
    onSaveToLibrary: () -> Unit = {},
    onDuplicateAsset: (mirrorHorizontally: Boolean) -> Unit = {},
    onSplitPairedAsset: () -> Unit = {},
    onDeleteAsset: () -> Unit = {}
) {
    val context = LocalContext.current
    val palette = LocalStudioPalette.current
    var tab by remember { mutableIntStateOf(0) } // 0=尺寸调色预处理, 1=一稿多色裂变, 2=同款多尺寸混排

    var edited by remember(asset) { mutableStateOf(asset) }
    var useCurated by remember { mutableStateOf(true) }
    var fissionCount by remember { mutableIntStateOf(6) }
    var selectedMultiSizes by remember { mutableStateOf(setOf(10f, 12f, 14f, 16f)) }
    var multiSizeCountEach by remember { mutableIntStateOf(2) }

    val overlays = remember(context) { HighlightOverlayProvider.listAll(context) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("眼珠编辑 · ${asset.name}", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StudioSegmentedSelector(
                    options = listOf(0, 1, 2),
                    selected = tab,
                    labelOf = {
                        when (it) {
                            0 -> "尺寸与修图"
                            1 -> "多色裂变"
                            else -> "同款多尺寸"
                        }
                    },
                    onSelect = { tab = it }
                )

                if (tab == 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = edited.code,
                            onValueChange = { edited = edited.copy(code = it) },
                            label = { Text("色号/编号") },
                            singleLine = true,
                            modifier = Modifier.weight(0.4f)
                        )
                        OutlinedTextField(
                            value = edited.name,
                            onValueChange = { edited = edited.copy(name = it) },
                            label = { Text("名称") },
                            singleLine = true,
                            modifier = Modifier.weight(0.6f)
                        )
                    }

                    Text(BjdEyePresets.SECTION_LABEL, fontSize = 12.sp, color = palette.textSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val dpiText = if (edited.sourceDpi > 1f) "${edited.sourceDpi.toInt()}DPI" else "300DPI"
                        StudioChip(
                            label = "1:1 原寸 (${"%.1f".format(edited.originalPhysicalHeightMm)}mm · $dpiText)",
                            selected = kotlin.math.abs(edited.nominalDiameterMm - edited.originalPhysicalHeightMm) < 0.08f,
                            onClick = {
                                edited = EyeMetrics.applyOriginalPhysicalSize(edited)
                            }
                        )
                        BjdEyePresets.all.forEach { preset ->
                            StudioChip(
                                label = preset.label,
                                selected = kotlin.math.abs(edited.nominalDiameterMm - preset.diameterMm) < 0.1f,
                                onClick = {
                                    edited = EyeMetrics.applyCalibratedVerticalDiameter(edited, preset.diameterMm)
                                        .copy(irisRatio = preset.defaultIrisRatio)
                                }
                            )
                        }
                    }

                    StudioSwitchRow(
                        title = "参与排版（取消则暂停）",
                        checked = edited.enabled,
                        onCheckedChange = { edited = edited.copy(enabled = it) }
                    )

                    StudioSliderRow(
                        label = "铺满占比权重（越高排得越多）",
                        valueText = "${"%.1f".format(edited.effectiveLayoutWeight)}×",
                        value = edited.effectiveLayoutWeight,
                        valueRange = 0.5f..5.0f,
                        onValueChange = { w ->
                            val snapped = (kotlin.math.round(w * 2f) / 2f).coerceIn(0.5f, 5.0f)
                            edited = edited.copy(layoutWeight = snapped)
                        }
                    )

                    Text("单款眼底垫片覆盖", fontSize = 11.sp, color = palette.textSecondary)
                    val baseModeIdx = when (edited.eyeBaseEnabledOverride) {
                        null -> 0
                        true -> 1
                        false -> 2
                    }
                    StudioSegmentedSelector(
                        options = listOf(0, 1, 2),
                        selected = baseModeIdx,
                        labelOf = {
                            when (it) {
                                0 -> "跟随全局(${if (globalEyeBase.enabled) "开" else "关"})"
                                1 -> "单独开启"
                                else -> "单独关闭"
                            }
                        },
                        onSelect = { idx ->
                            edited = when (idx) {
                                0 -> edited.copy(eyeBaseEnabledOverride = null, eyeBaseDiameterMmOverride = null)
                                1 -> edited.copy(
                                    eyeBaseEnabledOverride = true,
                                    eyeBaseDiameterMmOverride = edited.eyeBaseDiameterMmOverride ?: globalEyeBase.defaultDiameterMm
                                )
                                else -> edited.copy(eyeBaseEnabledOverride = false)
                            }
                        }
                    )
                    if (edited.isEyeBaseActive(globalEyeBase)) {
                        val curBaseMm = edited.effectiveEyeBaseDiameterMm(globalEyeBase)
                        StudioSliderRow(
                            label = "此款眼底直径",
                            valueText = "${"%.1f".format(curBaseMm)} mm",
                            value = curBaseMm,
                            valueRange = 4f..30f,
                            onValueChange = { d -> edited = edited.copy(eyeBaseDiameterMmOverride = d) }
                        )
                    }

                    StudioPrimaryButton(
                        text = "存入常驻眼珠库",
                        secondary = true,
                        onClick = onSaveToLibrary,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        StudioPrimaryButton(
                            text = "复制一份",
                            secondary = true,
                            onClick = { onDuplicateAsset(false) },
                            modifier = Modifier.weight(1f)
                        )
                        StudioPrimaryButton(
                            text = "镜像复制（反向）",
                            secondary = true,
                            onClick = { onDuplicateAsset(true) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (asset.isPairedAsset) {
                        StudioPrimaryButton(
                            text = "拆开为两颗独立单眼（左 / 右分开）",
                            secondary = true,
                            onClick = onSplitPairedAsset,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    StudioSwitchRow(
                        title = "锁定原图宽高比例",
                        subtitle = "关闭后可单独微调宽度与高度",
                        checked = edited.lockAspectRatio,
                        onCheckedChange = { locked ->
                            edited = if (locked) {
                                EyeMetrics.applyCalibratedVerticalDiameter(
                                    edited.copy(lockAspectRatio = true),
                                    edited.nominalDiameterMm
                                )
                            } else {
                                edited.copy(lockAspectRatio = false)
                            }
                        }
                    )

                    if (edited.lockAspectRatio) {
                        StudioSliderRow(
                            label = "目标上下高度 (mm)",
                            valueText = "${"%.1f".format(edited.nominalDiameterMm)} mm (输出 ${"%.1f".format(edited.targetWidthMm)}×${"%.1f".format(edited.targetHeightMm)})",
                            value = edited.nominalDiameterMm,
                            valueRange = 3f..100f,
                            onValueChange = { hMm ->
                                edited = EyeMetrics.applyCalibratedVerticalDiameter(edited, hMm)
                            }
                        )
                    } else {
                        StudioSliderRow(
                            label = "目标宽度 (mm)",
                            valueText = "${"%.1f".format(edited.targetWidthMm)} mm",
                            value = edited.targetWidthMm,
                            valueRange = 3f..100f,
                            onValueChange = { w -> edited = edited.copy(targetWidthMm = w) }
                        )
                        StudioSliderRow(
                            label = "目标高度 (mm)",
                            valueText = "${"%.1f".format(edited.targetHeightMm)} mm",
                            value = edited.targetHeightMm,
                            valueRange = 3f..100f,
                            onValueChange = { h -> edited = edited.copy(targetHeightMm = h, nominalDiameterMm = h) }
                        )
                    }

                    StudioSliderRow(
                        label = "虹膜参考占比",
                        valueText = "${(edited.irisRatio * 100).toInt()}% (${"%.1f".format(edited.targetWidthMm * edited.irisRatio)}mm)",
                        value = edited.irisRatio,
                        valueRange = 0.25f..0.85f,
                        onValueChange = { edited = edited.copy(irisRatio = it) }
                    )

                    StudioSliderRow(
                        label = "排版数量（对 / 颗）",
                        valueText = "${edited.desiredCount}",
                        value = edited.desiredCount.toFloat(),
                        valueRange = 1f..30f,
                        onValueChange = { edited = edited.copy(desiredCount = it.toInt()) }
                    )

                    StudioSliderRow(
                        label = "旋转角度",
                        valueText = "${edited.rotationDeg.toInt()}°",
                        value = edited.rotationDeg,
                        valueRange = -180f..180f,
                        onValueChange = { edited = edited.copy(rotationDeg = it) }
                    )

                    Text("仅右眼镜像（凑对称对眼）", fontSize = 11.sp, color = palette.textSecondary)
                    val rightMirrorIdx = when (edited.rightEyeMirrorOverride) {
                        null -> 0
                        true -> 1
                        false -> 2
                    }
                    val followRightLabel = if (edited.isPairedAsset) {
                        "跟随默认(原样)"
                    } else {
                        "跟随全局(${if (globalPairRightEyeMirror) "开" else "关"})"
                    }
                    StudioSegmentedSelector(
                        options = listOf(0, 1, 2),
                        selected = rightMirrorIdx,
                        labelOf = {
                            when (it) {
                                0 -> followRightLabel
                                1 -> "仅翻右眼"
                                else -> "不翻右眼"
                            }
                        },
                        onSelect = { idx ->
                            edited = edited.copy(
                                rightEyeMirrorOverride = when (idx) {
                                    1 -> true
                                    2 -> false
                                    else -> null
                                }
                            )
                        }
                    )

                    StudioSwitchRow(
                        title = "左右整体水平翻转",
                        subtitle = "同时水平翻转该款的全部眼珠（左+右）",
                        checked = edited.mirrorHorizontal,
                        onCheckedChange = { edited = edited.copy(mirrorHorizontal = it) }
                    )

                    StudioSwitchRow(
                        title = "自动圆形裁切",
                        subtitle = "默认关闭以完整保留眼柄与非圆形边角，仅正圆无柄素材可开启",
                        checked = edited.circularCrop,
                        onCheckedChange = { edited = edited.copy(circularCrop = it) }
                    )

                    StudioSwitchRow(
                        title = "白底一键透明去背",
                        subtitle = "适合带白色方形底图的 JPG 素材",
                        checked = edited.whiteBgRemoval.enabled,
                        onCheckedChange = { en ->
                            edited = edited.copy(whiteBgRemoval = edited.whiteBgRemoval.copy(enabled = en))
                        }
                    )

                    StudioDropdownRow(
                        title = "叠加高光 / 美瞳模板",
                        selectedLabel = overlays.firstOrNull { it.id == edited.overlay.overlayId }?.name ?: "无叠加",
                        options = listOf<String?>(null) + overlays.map { it.id },
                        optionLabel = { id ->
                            if (id == null) "无叠加" else overlays.firstOrNull { it.id == id }?.name ?: id
                        },
                        onSelect = { id ->
                            edited = edited.copy(overlay = edited.overlay.copy(overlayId = id))
                        }
                    )

                    StudioSliderRow(
                        label = "色相偏移 (Hue)",
                        valueText = "${edited.colorAdjustment.hueShiftDeg.toInt()}°",
                        value = edited.colorAdjustment.hueShiftDeg,
                        valueRange = -180f..180f,
                        onValueChange = {
                            edited = edited.copy(colorAdjustment = edited.colorAdjustment.copy(hueShiftDeg = it))
                        }
                    )
                    StudioSliderRow(
                        label = "饱和度",
                        valueText = "${"%.2f".format(edited.colorAdjustment.saturation)}x",
                        value = edited.colorAdjustment.saturation,
                        valueRange = 0f..2f,
                        onValueChange = {
                            edited = edited.copy(colorAdjustment = edited.colorAdjustment.copy(saturation = it))
                        }
                    )
                    StudioSliderRow(
                        label = "亮度 / 对比度调整",
                        valueText = "${(edited.colorAdjustment.brightness * 100).toInt()}%",
                        value = edited.colorAdjustment.brightness,
                        valueRange = -0.5f..0.5f,
                        onValueChange = {
                            edited = edited.copy(colorAdjustment = edited.colorAdjustment.copy(brightness = it))
                        }
                    )
                } else if (tab == 1) {
                    Text(
                        "基于当前眼珠花纹，一键裂变生成多组不同配色的衍生眼珠并自动排进画布，适合快速打样整盘多色眼！",
                        fontSize = 13.sp,
                        color = palette.textSecondary
                    )
                    StudioSegmentedSelector(
                        options = listOf(true, false),
                        selected = useCurated,
                        labelOf = { if (it) "精选 BJD 配色盘" else "均匀色谱分布" },
                        onSelect = { useCurated = it }
                    )
                    StudioSliderRow(
                        label = "生成色号数量",
                        valueText = "$fissionCount 个色号",
                        value = fissionCount.toFloat(),
                        valueRange = 2f..if (useCurated) 8f else 12f,
                        onValueChange = { fissionCount = it.toInt() }
                    )
                } else {
                    Text(
                        "挑选多个尺寸一次生成多组同款眼珠，自动切换为「指定数量混排」，方便娃娘试色对比大小！",
                        fontSize = 13.sp,
                        color = palette.textSecondary
                    )
                    Text(BjdEyePresets.SECTION_LABEL, fontSize = 12.sp, color = palette.textSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        BjdEyePresets.all.forEach { preset ->
                            val isSelected = preset.diameterMm in selectedMultiSizes
                            StudioChip(
                                label = preset.label,
                                selected = isSelected,
                                onClick = {
                                    selectedMultiSizes = if (isSelected) {
                                        if (selectedMultiSizes.size > 1) selectedMultiSizes - preset.diameterMm else selectedMultiSizes
                                    } else {
                                        selectedMultiSizes + preset.diameterMm
                                    }
                                }
                            )
                        }
                    }
                    StudioSliderRow(
                        label = "每个尺寸数量",
                        valueText = "$multiSizeCountEach 组（按当前单颗/成对模式）",
                        value = multiSizeCountEach.toFloat(),
                        valueRange = 1f..20f,
                        onValueChange = { multiSizeCountEach = it.toInt().coerceIn(1, 20) }
                    )
                }
            }
        },
        confirmButton = {
            when (tab) {
                0 -> StudioPrimaryButton(
                    text = "应用参数",
                    onClick = { onApplyAssetEdit(edited) }
                )
                1 -> StudioPrimaryButton(
                    text = "一键生成并加入排版",
                    onClick = { onGenerateColorVariants(useCurated, fissionCount) }
                )
                else -> StudioPrimaryButton(
                    text = "按 ${selectedMultiSizes.size} 种尺寸混排",
                    enabled = selectedMultiSizes.isNotEmpty(),
                    onClick = { onGenerateMultiSizes(selectedMultiSizes.sorted(), multiSizeCountEach) }
                )
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDeleteAsset) {
                    Text("删除此眼珠", color = androidx.compose.ui.graphics.Color(0xFFEF4444))
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        }
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BatchResizeAllEyesDialog(
    assetCount: Int,
    initialHeightMm: Float,
    title: String = "统一修改全部眼珠大小",
    confirmLabel: String = "覆盖全部 ($assetCount)",
    onRestoreOriginalDpi: (() -> Unit)? = null,
    onConfirm: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val targetHeightState = androidx.compose.runtime.remember(initialHeightMm) {
        androidx.compose.runtime.mutableFloatStateOf(initialHeightMm.coerceIn(3f, 100f))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(androidx.compose.foundation.rememberScrollState())
            ) {
                Text(
                    text = "将按每张图的实际有效图案上下高度实时重测，并保持原图宽高比例，一键覆盖所选 $assetCount 款眼珠。",
                    fontSize = 12.sp,
                    color = LocalStudioPalette.current.textSecondary
                )
                if (onRestoreOriginalDpi != null) {
                    StudioPrimaryButton(
                        text = "一键按原图 DPI 恢复 1:1 物理尺寸",
                        secondary = true,
                        onClick = onRestoreOriginalDpi,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    text = BjdEyePresets.SECTION_LABEL,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LocalStudioPalette.current.textPrimary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BjdEyePresets.all.forEach { preset ->
                        val selected = kotlin.math.abs(targetHeightState.floatValue - preset.diameterMm) < 0.08f
                        StudioChip(
                            label = preset.label,
                            selected = selected,
                            onClick = { targetHeightState.floatValue = preset.diameterMm }
                        )
                    }
                }
                StudioSliderRow(
                    label = "目标上下高度",
                    valueText = "%.1f mm".format(targetHeightState.floatValue),
                    value = targetHeightState.floatValue,
                    valueRange = 3f..100f,
                    onValueChange = { targetHeightState.floatValue = it }
                )
            }
        },
        confirmButton = {
            StudioPrimaryButton(
                text = confirmLabel,
                onClick = { onConfirm(targetHeightState.floatValue) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
