package com.bjd.iriscraft.feature.workspace

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.spotlightTarget
import com.bjd.iriscraft.core.designsystem.studioBounceClick
import com.bjd.iriscraft.core.model.ArrangementMode
import com.bjd.iriscraft.core.model.EmptyHomeStyle
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.IrisProject
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPage
import com.bjd.iriscraft.core.model.LayoutUnitMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class QuickStartStarterSpec(
    val id: String,
    val title: String,
    val detail: String,
    val badge: String,
    val transformConfig: (LayoutConfig) -> LayoutConfig
)

private val quickStartSpecs = listOf(
    QuickStartStarterSpec(
        id = "pair_14",
        title = "14mm 经典成对",
        detail = "蜂窝铺满 · 5mm 间距",
        badge = "14",
        transformConfig = { cfg ->
            cfg.copy(
                unitMode = LayoutUnitMode.PAIR,
                arrangementMode = ArrangementMode.HONEYCOMB,
                fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
                horizontalGapMm = 5f,
                verticalGapMm = 5f,
                pairInnerGapMm = 5f,
                eyeBase = cfg.eyeBase.copy(enabled = false)
            )
        }
    ),
    QuickStartStarterSpec(
        id = "pair_12",
        title = "12mm 高密小眼",
        detail = "蜂窝铺满 · 3mm 间距",
        badge = "12",
        transformConfig = { cfg ->
            cfg.copy(
                unitMode = LayoutUnitMode.PAIR,
                arrangementMode = ArrangementMode.HONEYCOMB,
                fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
                horizontalGapMm = 3f,
                verticalGapMm = 3f,
                pairInnerGapMm = 3f,
                eyeBase = cfg.eyeBase.copy(enabled = false)
            )
        }
    ),
    QuickStartStarterSpec(
        id = "base_16",
        title = "16mm 同心眼底",
        detail = "自带 16mm 白色眼底垫片",
        badge = "底",
        transformConfig = { cfg ->
            cfg.copy(
                unitMode = LayoutUnitMode.PAIR,
                arrangementMode = ArrangementMode.HONEYCOMB,
                fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
                eyeBase = cfg.eyeBase.copy(enabled = true, defaultDiameterMm = 16f)
            )
        }
    ),
    QuickStartStarterSpec(
        id = "single_ind",
        title = "单颗独立排布",
        detail = "左右眼原图分导防翻倍",
        badge = "单",
        transformConfig = { cfg ->
            cfg.copy(
                unitMode = LayoutUnitMode.SINGLE,
                arrangementMode = ArrangementMode.GRID,
                fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
                eyeBase = cfg.eyeBase.copy(enabled = false)
            )
        }
    )
)

/**
 * Shared compact single-row header for both Option 2 (Workbench) and Option 4 (Minimal Canvas)
 * empty home screens, including a 1-tap pill to switch styles live on device.
 */
@Composable
private fun EmptyHomeTopHeader(
    config: LayoutConfig,
    emptyHomeStyle: EmptyHomeStyle,
    onSelectEmptyHomeStyle: (EmptyHomeStyle) -> Unit,
    onOpenOnboarding: () -> Unit
) {
    val palette = LocalStudioPalette.current
    val paperTag = config.paperPresetId.removePrefix("paper_").uppercase().ifBlank { "A4" }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text(
                    text = "璃瞳",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = palette.surfaceElevated.copy(alpha = 0.9f),
                    modifier = Modifier.border(0.5.dp, palette.divider, RoundedCornerShape(6.dp))
                ) {
                    Text(
                        text = "$paperTag · ${config.dpi}DPI",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        color = palette.textSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // Live 1-tap toggle between Option 2 (起步台) & Option 4 (极简画布)
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = palette.surfaceElevated.copy(alpha = 0.9f),
            modifier = Modifier.border(0.5.dp, palette.divider, RoundedCornerShape(999.dp))
        ) {
            Row(
                modifier = Modifier.padding(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EmptyHomeStyle.entries.forEach { option ->
                    val active = option == emptyHomeStyle
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) palette.cardBackground else Color.Transparent)
                            .then(
                                if (active) Modifier.border(0.5.dp, palette.divider, RoundedCornerShape(999.dp))
                                else Modifier
                            )
                            .clickable { onSelectEmptyHomeStyle(option) }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = option.shortName,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) palette.textPrimary else palette.textSecondary,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        IconButton(
            onClick = onOpenOnboarding,
            modifier = Modifier.size(34.dp)
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.HelpOutline,
                contentDescription = "聚光灯新手引导",
                tint = palette.textSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * Option 2 · Start Workbench (起步工作台)
 * Replaces the cold blank A4 sheet on launch with primary Import + Library actions,
 * 1-tap BJD specification starters, and real recent project drafts.
 */
@Composable
internal fun EmptyHomeWorkbenchScreen(
    state: WorkspaceUiState,
    recentProjects: List<IrisProject>,
    emptyHomeStyle: EmptyHomeStyle,
    onSelectEmptyHomeStyle: (EmptyHomeStyle) -> Unit,
    onImportFiles: () -> Unit,
    onOpenEyeLibrary: () -> Unit,
    onOpenInspector: () -> Unit,
    onQuickStartWithConfig: ((LayoutConfig) -> LayoutConfig) -> Unit,
    onLoadProject: (IrisProject) -> Unit,
    onOpenOnboarding: () -> Unit,
    bottomBarInsetPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    val nonEmptyDrafts = remember(recentProjects) {
        recentProjects.filter { it.assets.isNotEmpty() }.take(5)
    }
    val dateFmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        EmptyHomeTopHeader(
            config = state.config,
            emptyHomeStyle = emptyHomeStyle,
            onSelectEmptyHomeStyle = onSelectEmptyHomeStyle,
            onOpenOnboarding = onOpenOnboarding
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = 6.dp,
                    bottom = bottomBarInsetPadding.calculateBottomPadding() + 20.dp
                ),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 1. Primary Hero Row: Import (Primary Solid) + Eye Library (Secondary Card)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.primary,
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .weight(1.32f)
                        .height(106.dp)
                        .spotlightTarget("import")
                        .studioBounceClick(withHaptic = true, onClick = onImportFiles)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Icon(
                            Icons.Rounded.AddPhotoAlternate,
                            contentDescription = null,
                            tint = palette.onPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "导入眼珠 / PSD",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.onPrimary
                            )
                            Text(
                                text = "支持 PNG · JPG · 多眼自动拆图",
                                fontSize = 11.sp,
                                color = palette.onPrimary.copy(alpha = 0.82f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.cardBackground,
                    modifier = Modifier
                        .weight(1f)
                        .height(106.dp)
                        .spotlightTarget("library")
                        .border(0.6.dp, palette.divider, RoundedCornerShape(16.dp))
                        .studioBounceClick(withHaptic = true, onClick = onOpenEyeLibrary)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Icon(
                            Icons.Rounded.FolderSpecial,
                            contentDescription = null,
                            tint = palette.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "常驻眼珠库",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                            Text(
                                text = if (state.eyeLibraryGroups.isNotEmpty()) {
                                    "已存 ${state.eyeLibraryGroups.size} 组常用款"
                                } else {
                                    "常用花色一键复用"
                                },
                                fontSize = 11.sp,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 2. Quick-Start BJD Specification Starters (2x2 Grid)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .spotlightTarget("params"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "按规格直接起步",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenInspector)
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = palette.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "自定义参数",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.primary
                        )
                    }
                }

                val rows = remember { quickStartSpecs.chunked(2) }
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    rows.forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            pair.forEach { spec ->
                                QuickStartStarterCard(
                                    spec = spec,
                                    onClick = { onQuickStartWithConfig(spec.transformConfig) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            // 3. Recent Drafts Section
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "最近草稿",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    if (nonEmptyDrafts.isNotEmpty()) {
                        Text(
                            text = "${nonEmptyDrafts.size} 份",
                            fontSize = 11.5.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            color = palette.textSecondary
                        )
                    }
                }

                if (nonEmptyDrafts.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.cardBackground.copy(alpha = 0.85f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.5.dp, palette.divider, RoundedCornerShape(14.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "暂无已存草稿",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = "导入排版后自动留档，下次直接续排",
                                    fontSize = 11.5.sp,
                                    color = palette.textSecondary
                                )
                            }
                            Text(
                                text = "新手引导",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onOpenOnboarding)
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.cardBackground,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.5.dp, palette.divider, RoundedCornerShape(14.dp))
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            nonEmptyDrafts.forEachIndexed { idx, proj ->
                                val thumbPath = proj.assets.firstOrNull()?.localBitmapPath
                                val thumbFile = remember(thumbPath) {
                                    thumbPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onLoadProject(proj) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(palette.surfaceElevated)
                                            .border(0.5.dp, palette.divider, RoundedCornerShape(9.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (thumbFile != null) {
                                            AsyncImage(
                                                model = ImageRequest.Builder(context)
                                                    .data(thumbFile)
                                                    .size(120)
                                                    .build(),
                                                contentDescription = proj.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Text(
                                                text = proj.assets.size.toString(),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = palette.primary
                                            )
                                        }
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = proj.name.ifBlank { "未命名排版" },
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val timeStr = remember(proj.updatedAtEpochMs) {
                                            dateFmt.format(Date(proj.updatedAtEpochMs))
                                        }
                                        Text(
                                            text = "${proj.assets.size} 款 · ${proj.plan.statistics.totalActiveItems} 颗 · $timeStr",
                                            fontSize = 11.sp,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                            color = palette.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        Icons.Rounded.ChevronRight,
                                        contentDescription = "打开草稿",
                                        tint = palette.textSecondary.copy(alpha = 0.6f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                if (idx < nonEmptyDrafts.lastIndex) {
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = palette.divider,
                                        modifier = Modifier.padding(start = 60.dp)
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

@Composable
private fun QuickStartStarterCard(
    spec: QuickStartStarterSpec,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(5f, 4f)) }

    Surface(
        shape = RoundedCornerShape(13.dp),
        color = palette.cardBackground,
        modifier = modifier
            .border(0.5.dp, palette.divider, RoundedCornerShape(13.dp))
            .studioBounceClick(withHaptic = true, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            // Miniature crisp geometric eye icon indicating the preset topology
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(palette.surfaceElevated.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(24.dp)) {
                    val cx = size.width * 0.5f
                    val cy = size.height * 0.5f
                    when (spec.id) {
                        "pair_14", "pair_12" -> {
                            val r = if (spec.id == "pair_12") 4.2.dp.toPx() else 5.dp.toPx()
                            drawCircle(palette.primary.copy(alpha = 0.22f), r, Offset(cx - r * 1.1f, cy))
                            drawCircle(palette.primary, r * 0.45f, Offset(cx - r * 1.1f, cy))
                            drawCircle(palette.primary.copy(alpha = 0.22f), r, Offset(cx + r * 1.1f, cy))
                            drawCircle(palette.primary, r * 0.45f, Offset(cx + r * 1.1f, cy))
                        }
                        "base_16" -> {
                            val rOuter = 9.dp.toPx()
                            drawCircle(
                                color = palette.primary.copy(alpha = 0.6f),
                                radius = rOuter,
                                center = Offset(cx, cy),
                                style = Stroke(width = 1.2.dp.toPx(), pathEffect = dash)
                            )
                            drawCircle(palette.primary.copy(alpha = 0.24f), rOuter * 0.65f, Offset(cx, cy))
                            drawCircle(palette.primary, rOuter * 0.32f, Offset(cx, cy))
                        }
                        else -> {
                            val r = 6.5.dp.toPx()
                            drawCircle(palette.primary.copy(alpha = 0.22f), r, Offset(cx, cy))
                            drawCircle(palette.primary, r * 0.48f, Offset(cx, cy))
                        }
                    }
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = spec.title,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = spec.detail,
                    fontSize = 10.5.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Option 4 · Minimal 3-Layer Canvas (极简三层画布)
 * Collapses the 5 stacked toolbars into 3 ultra-clean zones when empty:
 * 1) Single slim top bar (no disabled buttons, no duplicate strip)
 * 2) Pure unobstructed A4 drafting canvas (tap paper directly to import)
 * 3) One unified bottom action capsule (Import | Eye Library | Params)
 */
@Composable
internal fun EmptyHomeMinimalCanvasScreen(
    state: WorkspaceUiState,
    currentPage: LayoutPage,
    emptyHomeStyle: EmptyHomeStyle,
    onSelectEmptyHomeStyle: (EmptyHomeStyle) -> Unit,
    onImportFiles: () -> Unit,
    onOpenEyeLibrary: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onCanvasInteractingChange: (Boolean) -> Unit,
    bottomBarInsetPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        // Layer 1: Single slim top bar
        EmptyHomeTopHeader(
            config = state.config,
            emptyHomeStyle = emptyHomeStyle,
            onSelectEmptyHomeStyle = onSelectEmptyHomeStyle,
            onOpenOnboarding = onOpenOnboarding
        )

        // Layer 2: Unobstructed pure A4 drafting canvas + Layer 3: Single unified bottom capsule
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
        ) {
            InteractiveSheetCanvas(
                page = currentPage,
                totalPages = state.plan.pages.size,
                assets = state.assets,
                config = state.config,
                selectedPlacedInstanceId = null,
                layoutPulseNonce = state.layoutPulseNonce,
                onSelectPlacedInstance = {},
                onNudgePlacedInstance = { _, _, _ -> },
                onDeletePlacedInstance = {},
                onReplacePlacedInstance = {},
                onPageChange = {},
                showEmptyPaperActions = false,
                onTapEmptyPaper = onImportFiles,
                onInteractingChange = onCanvasInteractingChange,
                bottomOverlayPadding = bottomBarInsetPadding.calculateBottomPadding() + 72.dp,
                modifier = Modifier.fillMaxSize()
            )

            // Layer 3: One unified floating action capsule (zero duplicate buttons anywhere on screen!)
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = palette.cardBackground.copy(alpha = 0.96f),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        bottom = bottomBarInsetPadding.calculateBottomPadding() + 14.dp,
                        start = 16.dp,
                        end = 16.dp
                    )
                    .border(0.6.dp, palette.divider, RoundedCornerShape(999.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Primary Import pill
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = palette.primary,
                        modifier = Modifier
                            .spotlightTarget("import")
                            .studioBounceClick(withHaptic = true, onClick = onImportFiles)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                Icons.Rounded.AddPhotoAlternate,
                                contentDescription = null,
                                tint = palette.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "导入眼珠",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.onPrimary
                            )
                        }
                    }

                    // Eye Library segment
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .spotlightTarget("library")
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onOpenEyeLibrary)
                            .padding(horizontal = 11.dp, vertical = 9.dp)
                    ) {
                        Icon(
                            Icons.Rounded.FolderSpecial,
                            contentDescription = null,
                            tint = palette.textPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (state.eyeLibraryGroups.isNotEmpty()) "眼珠库(${state.eyeLibraryGroups.size})" else "眼珠库",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary
                        )
                    }

                    Box(
                        modifier = Modifier
                            .width(0.8.dp)
                            .height(16.dp)
                            .background(palette.divider)
                    )

                    // Params segment
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .spotlightTarget("params")
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onOpenInspector)
                            .padding(horizontal = 11.dp, vertical = 9.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = palette.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "参数",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary
                        )
                    }
                }
            }
        }
    }
}
