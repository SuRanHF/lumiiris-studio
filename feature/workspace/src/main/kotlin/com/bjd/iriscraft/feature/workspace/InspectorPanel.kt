package com.bjd.iriscraft.feature.workspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioCard
import com.bjd.iriscraft.core.designsystem.StudioChip
import com.bjd.iriscraft.core.designsystem.StudioColorSwatchRow
import com.bjd.iriscraft.core.designsystem.StudioDropdownRow
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSliderRow
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.designsystem.StudioVisualOptionRow
import com.bjd.iriscraft.core.model.ArrangementMode
import com.bjd.iriscraft.core.model.CutLineStyle
import com.bjd.iriscraft.core.model.ExportFileNameBuilder
import com.bjd.iriscraft.core.model.ExportNamingConfig
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.GroupSplitDirection
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPresetTemplate
import com.bjd.iriscraft.core.model.LayoutStatistics
import com.bjd.iriscraft.core.model.LayoutUnitMode
import com.bjd.iriscraft.core.model.MarginAlignmentMode
import com.bjd.iriscraft.core.model.MultiColorOrderMode
import com.bjd.iriscraft.core.model.OutputColorMode
import com.bjd.iriscraft.core.model.PaperPresets
import com.bjd.iriscraft.core.model.UnitConverter
import com.bjd.iriscraft.core.model.UnitType
import com.bjd.iriscraft.core.model.WorkMode
import com.bjd.iriscraft.core.model.ZoneLabelPlacement

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InspectorPanel(
    config: LayoutConfig,
    statistics: LayoutStatistics,
    savedPresets: List<LayoutPresetTemplate>,
    onUpdateConfig: (Boolean, (LayoutConfig) -> LayoutConfig) -> Unit,
    onOneClickLayout: () -> Unit,
    onSavePreset: (String) -> Unit,
    onApplyPreset: (LayoutPresetTemplate) -> Unit,
    onSaveProject: () -> Unit,
    assets: List<EyeAsset> = emptyList(),
    projectName: String = "",
    exportNaming: ExportNamingConfig = ExportNamingConfig(),
    onUpdateExportNaming: (ExportNamingConfig) -> Unit = {},
    onExportProjectBundle: () -> Unit = {},
    onImportProjectBundle: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    var sectionTab by remember { mutableIntStateOf(0) } // 0=纸张间距, 1=光学辅线, 2=统计预设
    var newPresetName by remember { mutableStateOf("") }
    val unitDisplayScale = when (config.displayUnit) {
        UnitType.MM -> 1f
        UnitType.CM -> 0.1f
        UnitType.INCH -> 1f / 25.4f
        UnitType.PX -> config.dpi / 25.4f
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Mode switcher (Print vs Showcase)
        StudioSegmentedSelector(
            options = WorkMode.entries,
            selected = config.workMode,
            labelOf = { it.displayName },
            onSelect = { mode -> onUpdateConfig(false) { it.copy(workMode = mode) } }
        )

        StudioSegmentedSelector(
            options = listOf(0, 1, 2),
            selected = sectionTab,
            labelOf = {
                when (it) {
                    0 -> "排版与宽距"
                    1 -> "光学与辅线"
                    else -> "预设与统计"
                }
            },
            onSelect = { sectionTab = it }
        )

        AnimatedContent(
            targetState = sectionTab,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "inspectorTab"
        ) { activeTab ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (activeTab) {
                    0 -> {
                StudioCard(title = "纸张与单位") {
                    StudioDropdownRow(
                        title = "纸张规格",
                        selectedLabel = PaperPresets.byId(config.paperPresetId).name,
                        options = PaperPresets.all,
                        optionLabel = { it.name },
                        onSelect = { p ->
                            onUpdateConfig(false) {
                                it.copy(
                                    paperPresetId = p.id,
                                    paperWidthMm = if (p.id == "custom") it.paperWidthMm else p.widthMm,
                                    paperHeightMm = if (p.id == "custom") it.paperHeightMm else p.heightMm
                                )
                            }
                        }
                    )

                    if (config.paperPresetId == PaperPresets.CUSTOM.id) {
                        StudioSliderRow(
                            label = "自定义宽度",
                            valueText = UnitConverter.formatValue(config.paperWidthMm, config.displayUnit, config.dpi),
                            value = config.paperWidthMm,
                            valueRange = 50f..450f,
                            displayScale = unitDisplayScale,
                            unitSuffix = config.displayUnit.suffix,
                            onValueChange = { w -> onUpdateConfig(false) { it.copy(paperWidthMm = w) } }
                        )
                        StudioSliderRow(
                            label = "自定义高度",
                            valueText = UnitConverter.formatValue(config.paperHeightMm, config.displayUnit, config.dpi),
                            value = config.paperHeightMm,
                            valueRange = 50f..600f,
                            displayScale = unitDisplayScale,
                            unitSuffix = config.displayUnit.suffix,
                            onValueChange = { h -> onUpdateConfig(false) { it.copy(paperHeightMm = h) } }
                        )
                    }

                    StudioSegmentedSelector(
                        options = listOf(UnitType.MM, UnitType.CM, UnitType.PX),
                        selected = config.displayUnit,
                        labelOf = { it.suffix },
                        onSelect = { u -> onUpdateConfig(false) { it.copy(displayUnit = u) } }
                    )

                    Spacer(Modifier.height(6.dp))
                    StudioSwitchRow(
                        title = "横向纸张",
                        checked = config.landscapePaper,
                        onCheckedChange = { l -> onUpdateConfig(false) { it.copy(landscapePaper = l) } }
                    )

                    StudioDropdownRow(
                        title = "导出分辨率 (DPI)",
                        selectedLabel = "${config.dpi} DPI",
                        options = listOf(300, 600, 900, 1200, 2400),
                        optionLabel = {
                            when (it) {
                                2400 -> "$it DPI (PC 对齐极限 · 自动内存护航)"
                                1200 -> "$it DPI (极限印刷级)"
                                900 -> "$it DPI (矢量级超清推荐)"
                                else -> "$it DPI"
                            }
                        },
                        onSelect = { d -> onUpdateConfig(false) { it.copy(dpi = d) } }
                    )

                    Text("色彩输出模式", fontSize = 11.sp, color = palette.textSecondary)
                    Spacer(Modifier.height(3.dp))
                    StudioSegmentedSelector(
                        options = OutputColorMode.entries,
                        selected = config.colorMode,
                        labelOf = { it.displayName },
                        onSelect = { cm -> onUpdateConfig(false) { it.copy(colorMode = cm) } }
                    )
                    Text(
                        text = config.colorMode.subtitle,
                        fontSize = 11.sp,
                        color = palette.textSecondary,
                        modifier = Modifier.padding(top = 3.dp, bottom = 4.dp)
                    )

                    StudioColorSwatchRow(
                        label = "纸张背景色（支持透明）",
                        colorArgb = config.backgroundColorArgb,
                        onColorSelected = { col -> onUpdateConfig(false) { it.copy(backgroundColorArgb = col) } }
                    )
                }

                StudioCard(title = "排列方式与宽距间距") {
                    StudioVisualOptionRow(
                        options = ArrangementMode.entries,
                        selected = config.arrangementMode,
                        labelOf = { it.displayName },
                        onSelect = { a -> onUpdateConfig(false) { it.copy(arrangementMode = a) } }
                    ) { mode, fg, muted ->
                        val r = size.height * 0.16f
                        val cols = 3
                        val dx = size.width / (cols + 0.6f)
                        val y1 = size.height * 0.28f
                        val y2 = size.height * 0.72f
                        for (c in 0 until cols) {
                            val x1 = dx * (c + 0.6f)
                            drawCircle(fg, radius = r, center = Offset(x1, y1))
                            val shift = if (mode == ArrangementMode.HONEYCOMB) dx * 0.45f else 0f
                            val x2 = (x1 + shift).coerceAtMost(size.width - r)
                            drawCircle(muted, radius = r, center = Offset(x2, y2))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    StudioSegmentedSelector(
                        options = LayoutUnitMode.entries,
                        selected = config.unitMode,
                        labelOf = { it.displayName },
                        onSelect = { u -> onUpdateConfig(false) { it.copy(unitMode = u) } }
                    )
                    Spacer(Modifier.height(8.dp))
                    StudioSegmentedSelector(
                        options = FillStrategy.entries,
                        selected = config.fillStrategy,
                        labelOf = { it.displayName },
                        onSelect = { f -> onUpdateConfig(true) { it.copy(fillStrategy = f) } }
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("多款排布", fontSize = 11.sp, color = palette.textSecondary)
                    Spacer(Modifier.height(4.dp))
                    StudioVisualOptionRow(
                        options = MultiColorOrderMode.entries,
                        selected = config.multiColorOrderMode,
                        labelOf = { it.displayName },
                        onSelect = { order ->
                            onUpdateConfig(false) { it.copy(multiColorOrderMode = order) }
                        }
                    ) { mode, fg, muted ->
                        val r = size.height * 0.17f
                        val xs = listOf(size.width * 0.2f, size.width * 0.5f, size.width * 0.8f)
                        val ys = listOf(size.height * 0.28f, size.height * 0.72f)
                        if (mode == MultiColorOrderMode.GROUPED_BLOCKS) {
                            xs.forEach { x -> drawCircle(fg, r, Offset(x, ys[0])) }
                            xs.forEach { x -> drawCircle(muted, r, Offset(x, ys[1])) }
                        } else {
                            ys.forEachIndexed { row, y ->
                                xs.forEachIndexed { col, x ->
                                    val c = if ((row + col) % 2 == 0) fg else muted
                                    drawCircle(c, r, Offset(x, y))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("多组分排方向", fontSize = 11.sp, color = palette.textSecondary)
                    Spacer(Modifier.height(4.dp))
                    StudioVisualOptionRow(
                        options = GroupSplitDirection.entries,
                        selected = config.groupSplitDirection,
                        labelOf = { it.displayName },
                        onSelect = { dir ->
                            onUpdateConfig(false) { it.copy(groupSplitDirection = dir) }
                        }
                    ) { dir, fg, muted ->
                        val cr = CornerRadius(3f, 3f)
                        if (dir == GroupSplitDirection.TOP_BOTTOM) {
                            drawRoundRect(fg, Offset(2f, 1f), Size(size.width - 4f, size.height * 0.40f), cr)
                            drawRoundRect(muted, Offset(2f, size.height * 0.56f), Size(size.width - 4f, size.height * 0.40f), cr)
                        } else {
                            drawRoundRect(fg, Offset(2f, 2f), Size(size.width * 0.42f, size.height - 4f), cr)
                            drawRoundRect(muted, Offset(size.width * 0.54f, 2f), Size(size.width * 0.42f, size.height - 4f), cr)
                        }
                    }

                    StudioSliderRow(
                        label = "横向宽距（列间距）",
                        valueText = UnitConverter.formatValue(config.horizontalGapMm, config.displayUnit, config.dpi),
                        value = config.horizontalGapMm,
                        valueRange = 0f..25f,
                        displayScale = unitDisplayScale,
                        unitSuffix = config.displayUnit.suffix,
                        onValueChange = { g -> onUpdateConfig(false) { it.copy(horizontalGapMm = g) } }
                    )
                    StudioSliderRow(
                        label = "纵向行距",
                        valueText = UnitConverter.formatValue(config.verticalGapMm, config.displayUnit, config.dpi),
                        value = config.verticalGapMm,
                        valueRange = 0f..25f,
                        displayScale = unitDisplayScale,
                        unitSuffix = config.displayUnit.suffix,
                        onValueChange = { g -> onUpdateConfig(false) { it.copy(verticalGapMm = g) } }
                    )
                    if (config.unitMode == LayoutUnitMode.PAIR) {
                        StudioSliderRow(
                            label = "成对左右眼内间距",
                            valueText = UnitConverter.formatValue(config.pairInnerGapMm, config.displayUnit, config.dpi),
                            value = config.pairInnerGapMm,
                            valueRange = 0f..15f,
                            displayScale = unitDisplayScale,
                            unitSuffix = config.displayUnit.suffix,
                            onValueChange = { g -> onUpdateConfig(false) { it.copy(pairInnerGapMm = g) } }
                        )
                        StudioSwitchRow(
                            title = "右眼自动水平镜像",
                            checked = config.pairRightEyeMirror,
                            onCheckedChange = { m -> onUpdateConfig(false) { it.copy(pairRightEyeMirror = m) } }
                        )
                    }

                    StudioSliderRow(
                        label = "四周安全边距",
                        valueText = UnitConverter.formatValue(config.margins.left, config.displayUnit, config.dpi),
                        value = config.margins.left,
                        valueRange = 0f..30f,
                        displayScale = unitDisplayScale,
                        unitSuffix = config.displayUnit.suffix,
                        onValueChange = { m ->
                            onUpdateConfig(false) {
                                it.copy(margins = it.margins.copy(top = m, bottom = m, left = m, right = m))
                            }
                        }
                    )

                    Spacer(Modifier.height(8.dp))
                    Text("页边距对齐", fontSize = 11.sp, color = palette.textSecondary)
                    Spacer(Modifier.height(4.dp))
                    StudioVisualOptionRow(
                        options = MarginAlignmentMode.entries,
                        selected = config.marginAlignment,
                        labelOf = { it.displayName },
                        onSelect = { align ->
                            onUpdateConfig(false) { it.copy(marginAlignment = align) }
                        }
                    ) { align, fg, muted ->
                        val r = size.height * 0.16f
                        val y = size.height * 0.5f
                        when (align) {
                            MarginAlignmentMode.DISTRIBUTE_TO_MARGINS -> {
                                drawCircle(fg, r, Offset(r + 2f, y))
                                drawCircle(muted, r, Offset(size.width * 0.5f, y))
                                drawCircle(fg, r, Offset(size.width - r - 2f, y))
                            }
                            MarginAlignmentMode.ANCHOR_TOP_LEFT -> {
                                val topY = size.height * 0.30f
                                drawCircle(fg, r, Offset(r + 2f, topY))
                                drawCircle(muted, r, Offset(r * 3.4f + 2f, topY))
                                drawCircle(muted, r, Offset(r * 5.8f + 2f, topY))
                            }
                            MarginAlignmentMode.CENTER_COMPACT -> {
                                val cx = size.width * 0.5f
                                drawCircle(muted, r, Offset(cx - r * 2.5f, y))
                                drawCircle(fg, r, Offset(cx, y))
                                drawCircle(muted, r, Offset(cx + r * 2.5f, y))
                            }
                        }
                    }

                    StudioSwitchRow(
                        title = "安全间距守护（防压边/防重叠）",
                        subtitle = if (config.safeSpacingGuardEnabled) {
                            "当前有效底线：间距 ≥ ${"%.1f".format(config.effectiveGapMm(0f))}mm · 边距 ≥ ${"%.1f".format(config.effectiveMarginMm(0f))}mm"
                        } else {
                            "已关闭，允许 0mm 零间距紧贴排版"
                        },
                        checked = config.safeSpacingGuardEnabled,
                        onCheckedChange = { guard ->
                            onUpdateConfig(false) { it.copy(safeSpacingGuardEnabled = guard) }
                        }
                    )

                    StudioSwitchRow(
                        title = "放不下时自动分页",
                        subtitle = "关闭则保留单页并提示溢出数量",
                        checked = config.autoMultiPage,
                        onCheckedChange = { mp -> onUpdateConfig(false) { it.copy(autoMultiPage = mp) } }
                    )
                }
            }

            1 -> {
                StudioCard(title = "同心眼底垫片（兼容小眼柄）") {
                    val eb = config.eyeBase
                    StudioSwitchRow(
                        title = "启用同心眼底垫片",
                        subtitle = "为小尺寸眼柄自动叠加圆形底色垫片；导出 PSD 自动分离为独立可编辑图层",
                        checked = eb.enabled,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(enabled = en)) }
                        }
                    )
                    if (eb.enabled) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(10f, 12f, 14f, 16f, 18f, 20f).forEach { d ->
                                StudioChip(
                                    label = "${d.toInt()}mm底",
                                    selected = kotlin.math.abs(eb.defaultDiameterMm - d) < 0.1f,
                                    onClick = {
                                        onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(defaultDiameterMm = d)) }
                                    }
                                )
                            }
                        }
                        StudioSliderRow(
                            label = "全局眼底直径",
                            valueText = "${"%.1f".format(eb.defaultDiameterMm)} mm",
                            value = eb.defaultDiameterMm,
                            valueRange = 4f..30f,
                            onValueChange = { d ->
                                onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(defaultDiameterMm = d)) }
                            }
                        )
                        StudioColorSwatchRow(
                            label = "眼底垫片底色",
                            colorArgb = eb.colorArgb,
                            onColorSelected = { col ->
                                onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(colorArgb = col)) }
                            }
                        )
                        StudioSwitchRow(
                            title = "柔和外缘暗角阴影",
                            subtitle = "模拟眼白边缘自然立体阴影",
                            checked = eb.softRimShadowEnabled,
                            onCheckedChange = { en ->
                                onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(softRimShadowEnabled = en)) }
                            }
                        )
                        if (eb.softRimShadowEnabled) {
                            StudioSliderRow(
                                label = "暗角阴影强度",
                                valueText = "${(eb.softRimShadowStrength * 100).toInt()}%",
                                value = eb.softRimShadowStrength,
                                valueRange = 0.05f..0.75f,
                                onValueChange = { s ->
                                    onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(softRimShadowStrength = s)) }
                                }
                            )
                            StudioColorSwatchRow(
                                label = "阴影色相",
                                colorArgb = eb.softRimShadowColorArgb,
                                onColorSelected = { col ->
                                    onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(softRimShadowColorArgb = col)) }
                                }
                            )
                        }
                        StudioSwitchRow(
                            title = "内部眼柄定位参考线",
                            checked = eb.stemGuideEnabled,
                            onCheckedChange = { en ->
                                onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(stemGuideEnabled = en)) }
                            }
                        )
                        if (eb.stemGuideEnabled) {
                            StudioSegmentedSelector(
                                options = CutLineStyle.entries,
                                selected = eb.stemGuideStyle,
                                labelOf = { it.displayName },
                                onSelect = { s ->
                                    onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(stemGuideStyle = s)) }
                                }
                            )
                            StudioColorSwatchRow(
                                label = "定位线颜色",
                                colorArgb = eb.stemGuideColorArgb,
                                onColorSelected = { col ->
                                    onUpdateConfig(false) { it.copy(eyeBase = it.eyeBase.copy(stemGuideColorArgb = col)) }
                                }
                            )
                        }
                    }
                }

                StudioCard(title = "分区留白大字标签（PC 1:1 对齐）") {
                    val zl = config.zoneLabel
                    StudioSwitchRow(
                        title = "启用分区留白大字",
                        subtitle = "在留白区自动印出各组尺寸大字，防重叠且自动归入 PSD 辅助层",
                        checked = zl.enabled,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(zoneLabel = it.zoneLabel.copy(enabled = en)) }
                        }
                    )
                    if (zl.enabled) {
                        StudioDropdownRow(
                            title = "留白方位",
                            selectedLabel = zl.placement.displayName,
                            options = ZoneLabelPlacement.entries,
                            optionLabel = { it.displayName },
                            onSelect = { pl ->
                                onUpdateConfig(false) { it.copy(zoneLabel = it.zoneLabel.copy(placement = pl)) }
                            }
                        )
                        StudioSliderRow(
                            label = "留白带宽",
                            valueText = "${"%.0f".format(zl.reserveBandMm)} mm",
                            value = zl.reserveBandMm,
                            valueRange = 6f..32f,
                            onValueChange = { b ->
                                onUpdateConfig(false) { it.copy(zoneLabel = it.zoneLabel.copy(reserveBandMm = b)) }
                            }
                        )
                        StudioSliderRow(
                            label = "大字字号",
                            valueText = "${"%.0f".format(zl.fontSizePt)} pt",
                            value = zl.fontSizePt,
                            valueRange = 10f..48f,
                            onValueChange = { fs ->
                                onUpdateConfig(false) { it.copy(zoneLabel = it.zoneLabel.copy(fontSizePt = fs)) }
                            }
                        )
                        StudioColorSwatchRow(
                            label = "大字颜色",
                            colorArgb = zl.colorArgb,
                            onColorSelected = { col ->
                                onUpdateConfig(false) { it.copy(zoneLabel = it.zoneLabel.copy(colorArgb = col)) }
                            }
                        )
                        StudioSwitchRow(
                            title = "大字加粗",
                            checked = zl.bold,
                            onCheckedChange = { b ->
                                onUpdateConfig(false) { it.copy(zoneLabel = it.zoneLabel.copy(bold = b)) }
                            }
                        )
                        StudioSwitchRow(
                            title = "显示虚线分区框",
                            checked = zl.showDividerLine,
                            onCheckedChange = { d ->
                                onUpdateConfig(false) { it.copy(zoneLabel = it.zoneLabel.copy(showDividerLine = d)) }
                            }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = zl.prefix,
                                onValueChange = { p ->
                                    onUpdateConfig(false) { it.copy(zoneLabel = it.zoneLabel.copy(prefix = p)) }
                                },
                                label = { Text("前缀", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = zl.suffix,
                                onValueChange = { s ->
                                    onUpdateConfig(false) { it.copy(zoneLabel = it.zoneLabel.copy(suffix = s)) }
                                },
                                label = { Text("后缀 (如 mm)", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                StudioCard(title = "BJD 玻璃/滴胶折射补偿") {
                    StudioSwitchRow(
                        title = "启用光学放大补偿",
                        subtitle = "玻璃片盖上会显大，开启后打印自动按倍率缩印",
                        checked = config.opticalCompensation.enabled,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(opticalCompensation = it.opticalCompensation.copy(enabled = en)) }
                        }
                    )
                    if (config.opticalCompensation.enabled) {
                        val mag = config.opticalCompensation.magnificationFactor
                        val samplePrinted = 14f / mag
                        StudioSliderRow(
                            label = "玻璃放大倍率",
                            valueText = "${"%.2f".format(mag)}x (14mm→${"%.2f".format(samplePrinted)}mm)",
                            value = mag,
                            valueRange = 0.85f..1.35f,
                            onValueChange = { f ->
                                onUpdateConfig(false) { it.copy(opticalCompensation = it.opticalCompensation.copy(magnificationFactor = f)) }
                            }
                        )
                    }
                }

                StudioCard(title = "裁剪与印刷辅助线") {
                    StudioSwitchRow(
                        title = "外围裁切圆框",
                        checked = config.guides.cutCircleEnabled,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(guides = it.guides.copy(cutCircleEnabled = en)) }
                        }
                    )
                    if (config.guides.cutCircleEnabled) {
                        StudioSegmentedSelector(
                            options = CutLineStyle.entries,
                            selected = config.guides.cutCircleStyle,
                            labelOf = { it.displayName },
                            onSelect = { s -> onUpdateConfig(false) { it.copy(guides = it.guides.copy(cutCircleStyle = s)) } }
                        )
                        StudioColorSwatchRow(
                            label = "裁切线颜色",
                            colorArgb = config.guides.cutCircleColorArgb,
                            onColorSelected = { c -> onUpdateConfig(false) { it.copy(guides = it.guides.copy(cutCircleColorArgb = c)) } }
                        )
                    }
                    StudioSwitchRow(
                        title = "外径 / 虹膜双参考环（仅预览）",
                        checked = config.guides.irisGuideEnabled,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(guides = it.guides.copy(irisGuideEnabled = en)) }
                        }
                    )
                    StudioSwitchRow(
                        title = "圆心十字准星",
                        subtitle = "方便圆规刀或打孔冲子对准圆心",
                        checked = config.guides.crosshairEnabled,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(guides = it.guides.copy(crosshairEnabled = en)) }
                        }
                    )
                    StudioSliderRow(
                        label = "外扩出血位 (Bleed)",
                        valueText = "${"%.1f".format(config.guides.bleedMm)} mm",
                        value = config.guides.bleedMm,
                        valueRange = 0f..3f,
                        onValueChange = { b -> onUpdateConfig(false) { it.copy(guides = it.guides.copy(bleedMm = b)) } }
                    )
                    StudioSwitchRow(
                        title = "打印尺寸与编号小字",
                        checked = config.guides.labelEnabled,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(guides = it.guides.copy(labelEnabled = en)) }
                        }
                    )
                    StudioSwitchRow(
                        title = "底部打印机校色测试条",
                        checked = config.guides.colorCalibrationBarEnabled,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(guides = it.guides.copy(colorCalibrationBarEnabled = en)) }
                        }
                    )
                    StudioSwitchRow(
                        title = "50mm 实寸防缩印校验尺",
                        subtitle = "印在页眉留白处，方便实测打印店是否按 100% 原比例输出",
                        checked = config.guides.calibrationRulerEnabled,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(guides = it.guides.copy(calibrationRulerEnabled = en)) }
                        }
                    )
                    StudioSwitchRow(
                        title = "打印图叠加防盗水印",
                        subtitle = "复用色卡页的水印文本 / Logo / 密度设置",
                        checked = config.guides.applyShowcaseWatermark,
                        onCheckedChange = { en ->
                            onUpdateConfig(false) { it.copy(guides = it.guides.copy(applyShowcaseWatermark = en)) }
                        }
                    )
                }
            }

            else -> {
                StudioCard(title = "当前排版统计") {
                    Text("有效眼珠总数：${statistics.totalActiveItems} 颗（${statistics.totalPairs} 对）", color = palette.textPrimary, fontSize = 13.sp)
                    Text("页数：${statistics.pageCount} 页 · 纸张面积利用率：${"%.1f".format(statistics.areaUtilizationPercent)}%", color = palette.textSecondary, fontSize = 12.sp)
                    if (statistics.overflowCount > 0) {
                        Text(
                            "⚠ 有 ${statistics.overflowCount} 组超出当前页未能排入",
                            color = androidx.compose.ui.graphics.Color(0xFFEF4444),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    StudioPrimaryButton(
                        text = "保存当前工程草稿",
                        secondary = true,
                        onClick = onSaveProject,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioPrimaryButton(
                            text = "导出工程包 (.lumiiris)",
                            secondary = true,
                            onClick = onExportProjectBundle,
                            modifier = Modifier.weight(1f)
                        )
                        StudioPrimaryButton(
                            text = "导入工程包",
                            secondary = true,
                            onClick = onImportProjectBundle,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                StudioCard(title = "智能导出文件名模板（PC 1:1 对齐）") {
                    val previewName = ExportFileNameBuilder.buildBaseName(
                        naming = exportNaming,
                        assets = assets,
                        config = config,
                        projectName = projectName
                    )
                    Text(
                        text = "当前导出文件名预览：$previewName.psd",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primary
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = exportNaming.template,
                        onValueChange = { t -> onUpdateExportNaming(exportNaming.copy(template = t)) },
                        label = { Text("命名模板", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("{group}", "{size}", "{tag}", "{base}", "{color}", "{dpi}", "{date}").forEach { tok ->
                            StudioChip(
                                label = tok,
                                selected = exportNaming.template.contains(tok),
                                onClick = {
                                    val next = if (exportNaming.template.contains(tok)) exportNaming.template
                                    else (exportNaming.template.trimEnd('-') + "-" + tok).trimStart('-')
                                    onUpdateExportNaming(exportNaming.copy(template = next))
                                }
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = exportNaming.exportTag,
                        onValueChange = { tag -> onUpdateExportNaming(exportNaming.copy(exportTag = tag)) },
                        label = { Text("工艺标签 {tag}（如：水贴 / 玻璃眼）", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                StudioCard(title = "常用参数预设模板") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newPresetName,
                            onValueChange = { newPresetName = it },
                            placeholder = { Text("例如：A4 14mm 玻璃眼") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        StudioPrimaryButton(
                            text = "存预设",
                            onClick = {
                                onSavePreset(newPresetName)
                                newPresetName = ""
                            }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    if (savedPresets.isEmpty()) {
                        Text("暂无已保存的预设模板", color = palette.textSecondary, fontSize = 12.sp)
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            savedPresets.forEach { preset ->
                                StudioChip(
                                    label = preset.name,
                                    selected = false,
                                    onClick = { onApplyPreset(preset) }
                                )
                            }
                        }
                    }
                }
            }
        }
            }
        }

        StudioPrimaryButton(
            text = "一键排好",
            onClick = onOneClickLayout,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
