package com.bjd.iriscraft.feature.workspace

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioChip
import com.bjd.iriscraft.core.designsystem.StudioDropdownRow
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSliderRow
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.image.EyeBitmapProcessor
import com.bjd.iriscraft.core.image.HighlightOverlayProvider
import com.bjd.iriscraft.core.image.ImageImportHelper
import com.bjd.iriscraft.core.model.BjdEyePresets
import com.bjd.iriscraft.core.model.ColorAdjustment
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeBaseConfig
import com.bjd.iriscraft.core.model.EyeMetrics
import com.bjd.iriscraft.core.model.OutputColorMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AssetDetailAndFissionDialog(
    asset: EyeAsset,
    globalEyeBase: EyeBaseConfig = EyeBaseConfig(),
    globalPairRightEyeMirror: Boolean = false,
    isPairUnitMode: Boolean = true,
    colorMode: OutputColorMode = OutputColorMode.RGB,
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var tab by remember { mutableIntStateOf(0) } // 0=尺寸修图, 1=多色裂变, 2=同款多尺寸

    var edited by remember(asset) { mutableStateOf(asset) }
    var useCurated by remember { mutableStateOf(true) }
    var fissionCount by remember { mutableIntStateOf(6) }
    var selectedMultiSizes by remember { mutableStateOf(setOf(10f, 12f, 14f, 16f)) }
    var multiSizeCountEach by remember { mutableIntStateOf(2) }

    val overlays = remember(context) { HighlightOverlayProvider.listAll(context) }

    // Decode small bounded source bitmaps once for instantaneous live preview
    var rawLeftBmp by remember(asset.localBitmapPath) { mutableStateOf<Bitmap?>(null) }
    var rawRightBmp by remember(asset.pairedRightBitmapPath) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(asset.localBitmapPath, asset.pairedRightBitmapPath) {
        val (leftDecoded, rightDecoded) = withContext(Dispatchers.IO) {
            val l = runCatching {
                ImageImportHelper.decodeFileBounded(asset.localBitmapPath, maxDimension = 320)
            }.getOrNull()
            val r = asset.pairedRightBitmapPath?.let { path ->
                runCatching { ImageImportHelper.decodeFileBounded(path, maxDimension = 320) }.getOrNull()
            }
            l to r
        }
        rawLeftBmp = leftDecoded
        rawRightBmp = rightDecoded
    }

    DisposableEffect(asset.localBitmapPath, asset.pairedRightBitmapPath) {
        onDispose {
            rawLeftBmp?.takeIf { !it.isRecycled }?.recycle()
            rawRightBmp?.takeIf { !it.isRecycled }?.recycle()
        }
    }

    var previewLeftImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var previewRightImage by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(
        rawLeftBmp,
        rawRightBmp,
        edited.colorAdjustment,
        edited.whiteBgRemoval,
        edited.circularCrop,
        edited.overlay,
        colorMode
    ) {
        val srcL = rawLeftBmp
        val srcR = rawRightBmp
        if (srcL == null || srcL.isRecycled) {
            previewLeftImage = null
            previewRightImage = null
            return@LaunchedEffect
        }
        val (processedL, processedR) = withContext(Dispatchers.Default) {
            val pl = runCatching {
                EyeBitmapProcessor.processAssetBitmap(srcL, edited, context, colorMode).asImageBitmap()
            }.getOrNull()
            val pr = if (srcR != null && !srcR.isRecycled) {
                runCatching {
                    EyeBitmapProcessor.processAssetBitmap(srcR, edited, context, colorMode).asImageBitmap()
                }.getOrNull()
            } else {
                null
            }
            pl to pr
        }
        previewLeftImage = processedL
        previewRightImage = processedR
    }

    val showPairPreview = edited.isPairedAsset || isPairUnitMode
    val leftMirror = edited.mirrorHorizontal
    val rightMirror = edited.resolveRightEyeMirrorHorizontal(globalPairRightEyeMirror)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.cardBackground,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
        ) {
            // 1. Compact Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = edited.name.ifBlank { "眼珠编辑" },
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${edited.code} · ${"%.1f".format(edited.targetWidthMm)}×${"%.1f".format(edited.targetHeightMm)} mm",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        color = palette.textSecondary
                    )
                }
                IconButton(onClick = onDeleteAsset, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "删除此眼珠",
                        tint = Color(0xFFDC2626),
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // 2. Pinned Live Preview Stage (stays visible while scrolling sliders)
            LiveEyeEditorPreviewCard(
                edited = edited,
                globalEyeBase = globalEyeBase,
                showPairPreview = showPairPreview,
                leftImage = previewLeftImage,
                rightImage = previewRightImage ?: previewLeftImage,
                leftMirror = leftMirror,
                rightMirror = rightMirror,
                onResetColor = {
                    edited = edited.copy(colorAdjustment = ColorAdjustment())
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )

            Spacer(Modifier.height(10.dp))

            // 3. Mode Switcher
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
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
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(thickness = 0.5.dp, color = palette.divider)

            // 4. Scrollable Parameter Controls
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (tab == 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = edited.code,
                            onValueChange = { edited = edited.copy(code = it) },
                            label = { Text("色号/编号") },
                            singleLine = true,
                            modifier = Modifier.weight(0.38f)
                        )
                        OutlinedTextField(
                            value = edited.name,
                            onValueChange = { edited = edited.copy(name = it) },
                            label = { Text("名称") },
                            singleLine = true,
                            modifier = Modifier.weight(0.62f)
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
                            selected = abs(edited.nominalDiameterMm - edited.originalPhysicalHeightMm) < 0.08f,
                            onClick = {
                                edited = EyeMetrics.applyOriginalPhysicalSize(edited)
                            }
                        )
                        BjdEyePresets.all.forEach { preset ->
                            StudioChip(
                                label = preset.label,
                                selected = abs(edited.nominalDiameterMm - preset.diameterMm) < 0.1f,
                                onClick = {
                                    edited = EyeMetrics.applyCalibratedVerticalDiameter(edited, preset.diameterMm)
                                        .copy(irisRatio = preset.defaultIrisRatio)
                                }
                            )
                        }
                    }

                    StudioSwitchRow(
                        title = "参与排版",
                        subtitle = "关闭后保留在列表但暂不排入画布",
                        checked = edited.enabled,
                        onCheckedChange = { edited = edited.copy(enabled = it) }
                    )

                    StudioSliderRow(
                        label = "铺满占比权重",
                        valueText = "${"%.1f".format(edited.effectiveLayoutWeight)}×",
                        value = edited.effectiveLayoutWeight,
                        valueRange = 0.5f..5.0f,
                        onValueChange = { w ->
                            val snapped = (round(w * 2f) / 2f).coerceIn(0.5f, 5.0f)
                            edited = edited.copy(layoutWeight = snapped)
                        }
                    )

                    Text("仅右眼镜像（凑对称对眼）", fontSize = 11.5.sp, color = palette.textSecondary)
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
                        subtitle = "同时水平翻转该款的全部眼珠",
                        checked = edited.mirrorHorizontal,
                        onCheckedChange = { edited = edited.copy(mirrorHorizontal = it) }
                    )

                    StudioSliderRow(
                        label = "旋转角度",
                        valueText = "${edited.rotationDeg.toInt()}°",
                        value = edited.rotationDeg,
                        valueRange = -180f..180f,
                        onValueChange = { edited = edited.copy(rotationDeg = it) }
                    )

                    Text("单款眼底垫片覆盖", fontSize = 11.5.sp, color = palette.textSecondary)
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

                    StudioSwitchRow(
                        title = "锁定原图宽高比例",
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
                            label = "目标上下高度",
                            valueText = "${"%.1f".format(edited.nominalDiameterMm)} mm (${"%.1f".format(edited.targetWidthMm)}×${"%.1f".format(edited.targetHeightMm)})",
                            value = edited.nominalDiameterMm,
                            valueRange = 3f..100f,
                            onValueChange = { hMm ->
                                edited = EyeMetrics.applyCalibratedVerticalDiameter(edited, hMm)
                            }
                        )
                    } else {
                        StudioSliderRow(
                            label = "目标宽度",
                            valueText = "${"%.1f".format(edited.targetWidthMm)} mm",
                            value = edited.targetWidthMm,
                            valueRange = 3f..100f,
                            onValueChange = { w -> edited = edited.copy(targetWidthMm = w) }
                        )
                        StudioSliderRow(
                            label = "目标高度",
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
                        label = "指定排布数量",
                        valueText = "${edited.desiredCount}",
                        value = edited.desiredCount.toFloat(),
                        valueRange = 1f..30f,
                        onValueChange = { edited = edited.copy(desiredCount = it.toInt()) }
                    )

                    StudioSwitchRow(
                        title = "自动圆形裁切",
                        subtitle = "默认关闭以保留眼柄与边角，仅正圆无柄图可开启",
                        checked = edited.circularCrop,
                        onCheckedChange = { edited = edited.copy(circularCrop = it) }
                    )

                    StudioSwitchRow(
                        title = "白底透明去背",
                        subtitle = "适合带白色方形底图的 JPG",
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
                        label = "色相偏移",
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
                        label = "亮度调整",
                        valueText = "${(edited.colorAdjustment.brightness * 100).toInt()}%",
                        value = edited.colorAdjustment.brightness,
                        valueRange = -0.5f..0.5f,
                        onValueChange = {
                            edited = edited.copy(colorAdjustment = edited.colorAdjustment.copy(brightness = it))
                        }
                    )

                    HorizontalDivider(thickness = 0.5.dp, color = palette.divider)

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
                            text = "镜像复制",
                            secondary = true,
                            onClick = { onDuplicateAsset(true) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        StudioPrimaryButton(
                            text = "存入眼珠库",
                            secondary = true,
                            onClick = onSaveToLibrary,
                            modifier = Modifier.weight(1f)
                        )
                        if (asset.isPairedAsset) {
                            StudioPrimaryButton(
                                text = "拆成两颗单眼",
                                secondary = true,
                                onClick = onSplitPairedAsset,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                } else if (tab == 1) {
                    Text(
                        "基于当前花纹生成多组不同配色的衍生眼珠并加入当前画布。",
                        fontSize = 12.5.sp,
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
                        "选择多个尺寸一次生成多组同款眼珠，自动切换为「指定数量混排」。",
                        fontSize = 12.5.sp,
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
                        valueText = "$multiSizeCountEach 组",
                        value = multiSizeCountEach.toFloat(),
                        valueRange = 1f..20f,
                        onValueChange = { multiSizeCountEach = it.toInt().coerceIn(1, 20) }
                    )
                }
            }

            // 5. Pinned Bottom Action Bar
            HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TextButton(onClick = onDismiss) {
                    Text("取消", color = palette.textSecondary)
                }
                Spacer(Modifier.weight(1f))
                when (tab) {
                    0 -> StudioPrimaryButton(
                        text = "应用参数",
                        onClick = { onApplyAssetEdit(edited) }
                    )
                    1 -> StudioPrimaryButton(
                        text = "生成 $fissionCount 款配色",
                        onClick = { onGenerateColorVariants(useCurated, fissionCount) }
                    )
                    else -> StudioPrimaryButton(
                        text = "按 ${selectedMultiSizes.size} 种尺寸混排",
                        enabled = selectedMultiSizes.isNotEmpty(),
                        onClick = { onGenerateMultiSizes(selectedMultiSizes.sorted(), multiSizeCountEach) }
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveEyeEditorPreviewCard(
    edited: EyeAsset,
    globalEyeBase: EyeBaseConfig,
    showPairPreview: Boolean,
    leftImage: ImageBitmap?,
    rightImage: ImageBitmap?,
    leftMirror: Boolean,
    rightMirror: Boolean,
    onResetColor: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val baseActive = edited.isEyeBaseActive(globalEyeBase)
    val baseDiameterMm = if (baseActive) edited.effectiveEyeBaseDiameterMm(globalEyeBase) else 0f
    val maxEyeDim = max(edited.targetWidthMm, edited.targetHeightMm).coerceAtLeast(1f)
    val outerFootprintMm = max(maxEyeDim, baseDiameterMm).coerceAtLeast(1f)
    val eyeWidthFraction = (edited.targetWidthMm / outerFootprintMm).coerceIn(0.25f, 1f)
    val eyeHeightFraction = (edited.targetHeightMm / outerFootprintMm).coerceIn(0.25f, 1f)
    val baseFraction = if (baseActive) (baseDiameterMm / outerFootprintMm).coerceIn(0.25f, 1f) else 0f
    val baseFillColor = Color(globalEyeBase.colorArgb)
    val baseBorderColor = Color(globalEyeBase.softRimShadowColorArgb).copy(alpha = 0.65f)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.surfaceElevated.copy(alpha = 0.72f),
        modifier = modifier.border(0.5.dp, palette.divider, RoundedCornerShape(14.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (showPairPreview) "成对预览" else "单颗预览",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    val metaParts = buildList {
                        if (edited.rotationDeg.toInt() != 0) add("${edited.rotationDeg.toInt()}°")
                        if (leftMirror && rightMirror) {
                            add("整体翻转")
                        } else if (rightMirror != leftMirror) {
                            add(if (rightMirror) "右眼镜像" else "左眼镜像")
                        }
                        if (baseActive) add("眼底 ${"%.1f".format(baseDiameterMm)}mm")
                    }
                    if (metaParts.isNotEmpty()) {
                        Text(
                            text = metaParts.joinToString(" · "),
                            fontSize = 11.sp,
                            color = palette.primary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                if (!edited.colorAdjustment.isIdentity) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.cardBackground,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .border(0.5.dp, palette.divider, RoundedCornerShape(8.dp))
                            .clickable(onClick = onResetColor)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = "重置调色",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "重置调色",
                                fontSize = 10.5.sp,
                                color = palette.textSecondary
                            )
                        }
                    }
                }
            }

            // Checkerboard preview well
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(0.5.dp, palette.divider, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                // Subtle neutral checkerboard to clearly show transparent / removed white background
                val checkerA = if (palette.isDark) Color(0xFF1F232B) else Color(0xFFF3F4F6)
                val checkerB = if (palette.isDark) Color(0xFF282D37) else Color(0xFFE5E7EB)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val tile = 10.dp.toPx()
                    var y = 0f
                    var row = 0
                    while (y < size.height) {
                        var x = 0f
                        var col = 0
                        while (x < size.width) {
                            drawRect(
                                color = if ((row + col) % 2 == 0) checkerA else checkerB,
                                topLeft = Offset(x, y),
                                size = Size(tile, tile)
                            )
                            x += tile
                            col++
                        }
                        y += tile
                        row++
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SingleEyePreviewSlot(
                        image = leftImage,
                        label = if (showPairPreview) "左眼" else null,
                        rotationDeg = edited.rotationDeg,
                        mirrorHorizontal = leftMirror,
                        eyeWidthFraction = eyeWidthFraction,
                        eyeHeightFraction = eyeHeightFraction,
                        baseActive = baseActive,
                        baseFraction = baseFraction,
                        baseFillColor = baseFillColor,
                        baseBorderColor = baseBorderColor
                    )
                    if (showPairPreview) {
                        SingleEyePreviewSlot(
                            image = rightImage,
                            label = "右眼",
                            rotationDeg = edited.rotationDeg,
                            mirrorHorizontal = rightMirror,
                            eyeWidthFraction = eyeWidthFraction,
                            eyeHeightFraction = eyeHeightFraction,
                            baseActive = baseActive,
                            baseFraction = baseFraction,
                            baseFillColor = baseFillColor,
                            baseBorderColor = baseBorderColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SingleEyePreviewSlot(
    image: ImageBitmap?,
    label: String?,
    rotationDeg: Float,
    mirrorHorizontal: Boolean,
    eyeWidthFraction: Float,
    eyeHeightFraction: Float,
    baseActive: Boolean,
    baseFraction: Float,
    baseFillColor: Color,
    baseBorderColor: Color
) {
    val palette = LocalStudioPalette.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            modifier = Modifier.size(74.dp),
            contentAlignment = Alignment.Center
        ) {
            if (baseActive && baseFraction > 0.05f) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val radius = (size.minDimension * baseFraction * 0.5f)
                    drawCircle(color = baseFillColor, radius = radius)
                    drawCircle(
                        color = baseBorderColor,
                        radius = radius,
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
            }
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = label ?: "眼珠预览",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier
                        .width(74.dp * eyeWidthFraction)
                        .height(74.dp * eyeHeightFraction)
                        .graphicsLayer {
                            rotationZ = rotationDeg
                            scaleX = if (mirrorHorizontal) -1f else 1f
                        }
                )
            }
        }
        if (label != null) {
            Text(
                text = label,
                fontSize = 10.sp,
                color = palette.textSecondary,
                fontWeight = FontWeight.Medium
            )
        }
    }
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
                    text = "按每张图的有效图案上下高度重测并保持宽高比，覆盖所选 $assetCount 款眼珠。",
                    fontSize = 12.sp,
                    color = LocalStudioPalette.current.textSecondary
                )
                if (onRestoreOriginalDpi != null) {
                    StudioPrimaryButton(
                        text = "按原图 DPI 恢复 1:1 物理尺寸",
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
                        val selected = abs(targetHeightState.floatValue - preset.diameterMm) < 0.08f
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
