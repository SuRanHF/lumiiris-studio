package com.bjd.iriscraft.feature.showcase

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioCard
import com.bjd.iriscraft.core.designsystem.StudioChip
import com.bjd.iriscraft.core.designsystem.StudioColorSwatchRow
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSliderRow
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.designsystem.StudioTopBar
import com.bjd.iriscraft.core.image.EyeBitmapProcessor
import com.bjd.iriscraft.core.model.OutputColorMode
import com.bjd.iriscraft.core.model.ShowcaseTemplateStyle
import com.bjd.iriscraft.core.model.WatermarkPosition
import com.bjd.iriscraft.feature.workspace.ExportCompleteDialogHost
import com.bjd.iriscraft.feature.workspace.WorkspaceUiState
import com.bjd.iriscraft.feature.workspace.WorkspaceViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round
import kotlin.math.roundToInt

@Composable
fun ShowcaseScreen(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    bottomBarInsetPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val sc = state.config.showcaseConfig
    val enabledCount = remember(state.assets) { state.assets.count { it.enabled } }

    LaunchedEffect(state.assets, sc, state.config.eyeBase) {
        viewModel.refreshShowcasePlan()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        StudioTopBar(
            title = "展示图与色卡",
            subtitle = "${sc.templateStyle.displayName} · 共 $enabledCount 款启用",
            actions = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StudioPrimaryButton(
                        text = "导出 PSD",
                        secondary = true,
                        onClick = { viewModel.exportShowcasePsd() }
                    )
                    StudioPrimaryButton(
                        text = "导出 PNG",
                        onClick = { viewModel.exportShowcasePng() }
                    )
                }
            }
        )

        AnimatedVisibility(visible = !state.statusMessage.isNullOrBlank()) {
            val msg = state.statusMessage.orEmpty()
            if (msg.isNotBlank()) {
                val isError = msg.contains("失败")
                val isDowngrade = !isError && (msg.contains("降档") || msg.contains("已降至"))
                val fg = when {
                    isError -> Color(0xFFDC2626)
                    isDowngrade -> Color(0xFFB45309)
                    else -> palette.primary
                }
                val bg = when {
                    isError -> Color(0xFFDC2626).copy(alpha = 0.13f)
                    isDowngrade -> Color(0xFFD97706).copy(alpha = 0.15f)
                    else -> palette.primary.copy(alpha = 0.12f)
                }
                Surface(
                    color = bg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(msg, color = fg, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = viewModel::clearStatusMessage, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val isWide = maxWidth >= 760.dp
            if (isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomBarInsetPadding.calculateBottomPadding())
                ) {
                    ShowcasePreviewCardBoard(
                        state = state,
                        modifier = Modifier
                            .weight(1f)
                            .padding(16.dp)
                    )
                    ShowcaseInspectorColumn(
                        state = state,
                        viewModel = viewModel,
                        modifier = Modifier
                            .width(340.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 6.dp)
                ) {
                    ShowcasePreviewCardBoard(
                        state = state,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.43f)
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
                    ShowcaseInspectorColumn(
                        state = state,
                        viewModel = viewModel,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.57f)
                            .verticalScroll(rememberScrollState())
                            .padding(
                                start = 12.dp,
                                end = 12.dp,
                                top = 10.dp,
                                bottom = bottomBarInsetPadding.calculateBottomPadding() + 18.dp
                            )
                    )
                }
            }
        }
    }

    ExportCompleteDialogHost(
        lastExport = state.lastExport,
        exportErrorMessage = state.exportErrorMessage,
        viewModel = viewModel
    )
}

@Composable
private fun ShowcasePreviewCardBoard(
    state: WorkspaceUiState,
    modifier: Modifier = Modifier
) {
    val sc = state.config.showcaseConfig
    val bgCol = Color(EyeBitmapProcessor.proofArgbColor(sc.backgroundColorArgb, state.config.colorMode))
    val cardCol = Color(EyeBitmapProcessor.proofArgbColor(sc.cardColorArgb, state.config.colorMode))
    val textDark = (0.299 * bgCol.red + 0.587 * bgCol.green + 0.114 * bgCol.blue) > 0.55

    var wmPreviewBmp by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(sc.watermarkCustomImagePath) {
        val path = sc.watermarkCustomImagePath
        wmPreviewBmp = if (!path.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                runCatching { File(path).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) } }.getOrNull()
            }
        } else {
            null
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = bgCol,
        shadowElevation = 6.dp,
        modifier = modifier
    ) {
        Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                Text(
                    text = sc.headerTitle,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (textDark) Color(0xFF18181B) else Color(0xFFF4F4F5),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                if (sc.subtitle.isNotBlank()) {
                    Text(
                        text = sc.subtitle,
                        fontSize = 11.sp,
                        color = (if (textDark) Color(0xFF52525B) else Color(0xFFD4D4D8)),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(12.dp))

                val enabledAssets = remember(state.assets) { state.assets.filter { it.enabled } }
                if (enabledAssets.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            if (state.assets.isEmpty()) "请先在「排版」页导入眼珠 PNG 或 PSD" else "当前全部眼珠处于暂停状态，请在排版页启用",
                            color = Color.Gray,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    val context = LocalContext.current
                    val itemShape = remember(sc.cornerRadiusMm) { RoundedCornerShape(sc.cornerRadiusMm.dp * 2) }
                    val eb = state.config.eyeBase
                    val baseFillCol = Color(EyeBitmapProcessor.proofArgbColor(eb.colorArgb, state.config.colorMode))
                    val baseShadowCol = Color(EyeBitmapProcessor.proofArgbColor(eb.softRimShadowColorArgb, state.config.colorMode))
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(state.showcasePlan.columns.coerceAtLeast(1)),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(enabledAssets, key = { it.id }) { asset ->
                            val req = remember(asset.localBitmapPath) {
                                ImageRequest.Builder(context)
                                    .data(File(asset.localBitmapPath))
                                    .size(640)
                                    .build()
                            }
                            val hasBase = asset.isEyeBaseActive(eb)
                            val baseMm = asset.effectiveEyeBaseDiameterMm(eb)
                            val stemMaxMm = max(0.5f, max(asset.targetWidthMm, asset.targetHeightMm))
                            val outerMm = if (hasBase) max(stemMaxMm, baseMm) else stemMaxMm
                            val stemScale = if (hasBase) (stemMaxMm / outerMm).coerceIn(0.25f, 1f) else 1f
                            val baseScale = if (hasBase) (baseMm / outerMm).coerceIn(0.25f, 1f) else 1f
                            Surface(
                                shape = itemShape,
                                color = cardCol,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (sc.shadowEnabled) Modifier.shadow(4.dp, itemShape) else Modifier)
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier.size(64.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (hasBase) {
                                            Canvas(modifier = Modifier.fillMaxSize()) {
                                                val r = (size.minDimension * 0.5f * baseScale).coerceAtLeast(2f)
                                                val c = Offset(size.width * 0.5f, size.height * 0.5f)
                                                drawCircle(color = baseFillCol, radius = r, center = c)
                                                if (eb.softRimShadowEnabled && eb.softRimShadowStrength > 0.005f) {
                                                    val s = eb.softRimShadowStrength.coerceIn(0f, 0.85f)
                                                    drawCircle(
                                                        brush = Brush.radialGradient(
                                                            colorStops = arrayOf(
                                                                0.66f to baseShadowCol.copy(alpha = 0f),
                                                                0.88f to baseShadowCol.copy(alpha = s * 0.45f),
                                                                1.0f to baseShadowCol.copy(alpha = s)
                                                            ),
                                                            center = c,
                                                            radius = r
                                                        ),
                                                        radius = r,
                                                        center = c
                                                    )
                                                    drawCircle(
                                                        color = baseShadowCol.copy(alpha = s * 0.55f),
                                                        radius = r,
                                                        center = c,
                                                        style = Stroke(width = 1f)
                                                    )
                                                }
                                            }
                                        }
                                        AsyncImage(
                                            model = req,
                                            contentDescription = asset.name,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.size((64f * stemScale).dp)
                                        )
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = buildString {
                                            if (sc.showItemCode) append("${asset.code} ")
                                            append(asset.name)
                                        },
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (sc.showSizeBadge) {
                                        val d = asset.nominalDiameterMm
                                        val dLabel = if (abs(d - round(d)) < 0.05f) "${d.roundToInt()}mm" else "${"%.1f".format(d)}mm"
                                        val fullLabel = if (hasBase) {
                                            val bLabel = if (abs(baseMm - round(baseMm)) < 0.05f) "${baseMm.roundToInt()}mm" else "${"%.1f".format(baseMm)}mm"
                                            "$dLabel / 底$bLabel"
                                        } else dLabel
                                        Text(
                                            text = fullLabel,
                                            fontSize = 10.sp,
                                            color = Color.Gray
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Real-time interactive watermark preview layer (supports text + custom Logo + density + angle)
            if (sc.watermarkEnabled && (sc.watermarkText.isNotBlank() || wmPreviewBmp != null)) {
                val baseInk = if (textDark) Color.Black else Color.White
                val wmPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
                val imgPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }

                Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
                    val w = size.width
                    val h = size.height
                    val opacity = sc.watermarkOpacity.coerceIn(0.05f, 0.92f)
                    val scale = sc.watermarkScale.coerceIn(0.5f, 2.5f)
                    wmPaint.color = baseInk.copy(alpha = opacity).toArgb()
                    wmPaint.textSize = w * 0.030f * scale
                    wmPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    imgPaint.alpha = (opacity * 255f).roundToInt().coerceIn(8, 255)

                    val lines = sc.watermarkText.trim().takeIf { it.isNotEmpty() }?.lines()?.filter { it.isNotBlank() }.orEmpty()
                    val lineH = wmPaint.textSize * 1.24f
                    val textW = lines.maxOfOrNull { wmPaint.measureText(it) } ?: 0f
                    val textH = lines.size * lineH
                    val logo = wmPreviewBmp?.takeIf { !it.isRecycled }
                    val logoH = if (logo != null) w * 0.075f * scale else 0f
                    val logoW = if (logo != null) logoH * (logo.width.coerceAtLeast(1).toFloat() / logo.height.coerceAtLeast(1).toFloat()) else 0f
                    val stampW = max(textW, logoW).coerceAtLeast(w * 0.08f)
                    val stampH = logoH + (if (logoH > 0f && textH > 0f) lineH * 0.2f else 0f) + textH

                    drawIntoCanvas { canvas ->
                        val nc = canvas.nativeCanvas
                        fun drawStamp(cx: Float, cy: Float, align: Paint.Align) {
                            wmPaint.textAlign = align
                            var curTop = cy - stampH * 0.5f
                            if (logo != null) {
                                val left = when (align) {
                                    Paint.Align.RIGHT -> cx - logoW
                                    Paint.Align.LEFT -> cx
                                    else -> cx - logoW * 0.5f
                                }
                                nc.drawBitmap(logo, null, RectF(left, curTop, left + logoW, curTop + logoH), imgPaint)
                                curTop += logoH + lineH * 0.2f
                            }
                            var baseline = curTop + wmPaint.textSize * 0.9f
                            for (line in lines) {
                                nc.drawText(line, cx, baseline, wmPaint)
                                baseline += lineH
                            }
                        }

                        val pad = w * 0.045f
                        when (sc.watermarkPosition) {
                            WatermarkPosition.BOTTOM_RIGHT -> drawStamp(w - pad, h - pad - stampH * 0.35f, Paint.Align.RIGHT)
                            WatermarkPosition.BOTTOM_CENTER -> drawStamp(w * 0.5f, h - pad - stampH * 0.35f, Paint.Align.CENTER)
                            WatermarkPosition.TILED -> {
                                val density = sc.watermarkDensity.coerceIn(0.4f, 2.6f)
                                val angle = sc.watermarkAngleDeg.coerceIn(-65f, 65f)
                                val stepX = max(stampW + w * 0.06f, (w * 0.38f) / density)
                                val stepY = max(stampH + h * 0.05f, stepX * 0.72f)
                                nc.save()
                                nc.rotate(angle, w * 0.5f, h * 0.5f)
                                val bound = max(w, h) * 1.45f
                                var row = 0
                                var y = -bound * 0.45f
                                while (y < bound * 1.35f) {
                                    val rowOffset = if (row % 2 == 1) stepX * 0.5f else 0f
                                    var x = -bound * 0.45f + rowOffset
                                    while (x < bound * 1.35f) {
                                        drawStamp(x, y, Paint.Align.CENTER)
                                        x += stepX
                                    }
                                    y += stepY
                                    row++
                                }
                                nc.restore()
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShowcaseInspectorColumn(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    modifier: Modifier = Modifier
) {
    val sc = state.config.showcaseConfig
    val wmPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            viewModel.setCustomWatermarkImage(uri)
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StudioCard(title = "展示版式与画质") {
            StudioSegmentedSelector(
                options = ShowcaseTemplateStyle.entries,
                selected = sc.templateStyle,
                labelOf = { it.displayName },
                onSelect = { st ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(templateStyle = st)) }
                }
            )
            Spacer(Modifier.height(6.dp))
            StudioSegmentedSelector(
                options = listOf(2400, 3600, 4800),
                selected = sc.exportWidthPx.coerceIn(2400, 4800).let { w ->
                    when {
                        w >= 4300 -> 4800
                        w >= 3100 -> 3600
                        else -> 2400
                    }
                },
                labelOf = {
                    when (it) {
                        4800 -> "4800px 极限"
                        3600 -> "3600px 超清"
                        else -> "2400px 高清"
                    }
                },
                onSelect = { widthPx ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(exportWidthPx = widthPx)) }
                }
            )
            Spacer(Modifier.height(6.dp))
            StudioSegmentedSelector(
                options = OutputColorMode.entries,
                selected = state.config.colorMode,
                labelOf = { it.displayName },
                onSelect = { cm ->
                    viewModel.updateConfig { it.copy(colorMode = cm) }
                }
            )
            if (sc.templateStyle != ShowcaseTemplateStyle.DETAIL_LONG) {
                StudioSliderRow(
                    label = "每行列数",
                    valueText = "${sc.columns} 列",
                    value = sc.columns.toFloat(),
                    valueRange = 2f..5f,
                    onValueChange = { c ->
                        viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(columns = c.toInt())) }
                    }
                )
            }
            StudioSliderRow(
                label = "卡片圆角",
                valueText = "${"%.1f".format(sc.cornerRadiusMm)} mm",
                value = sc.cornerRadiusMm,
                valueRange = 0f..14f,
                onValueChange = { r ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(cornerRadiusMm = r)) }
                }
            )
            StudioSwitchRow(
                title = "卡片投影",
                checked = sc.shadowEnabled,
                onCheckedChange = { sh ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(shadowEnabled = sh)) }
                }
            )
            StudioSwitchRow(
                title = "显示款号编号",
                checked = sc.showItemCode,
                onCheckedChange = { c ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(showItemCode = c)) }
                }
            )
            StudioSwitchRow(
                title = "显示直径规格标签",
                checked = sc.showSizeBadge,
                onCheckedChange = { b ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(showSizeBadge = b)) }
                }
            )
        }

        StudioCard(title = "标题与自定义防盗水印") {
            OutlinedTextField(
                value = sc.headerTitle,
                onValueChange = { t ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(headerTitle = t)) }
                },
                label = { Text("主标题") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = sc.subtitle,
                onValueChange = { s ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(subtitle = s)) }
                },
                label = { Text("副标题说明") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            StudioSwitchRow(
                title = "开启防盗水印",
                checked = sc.watermarkEnabled,
                onCheckedChange = { w ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(watermarkEnabled = w)) }
                }
            )
            if (sc.watermarkEnabled) {
                OutlinedTextField(
                    value = sc.watermarkText,
                    onValueChange = { wt ->
                        viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(watermarkText = wt)) }
                    },
                    label = { Text("自定义水印文字（支持换行）") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("@璃瞳 LumiIris", "禁止盗图二改", "原创手作 · 盗图必究", "仅作色卡参考").forEach { tag ->
                        StudioChip(
                            label = tag,
                            selected = sc.watermarkText == tag,
                            onClick = {
                                viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(watermarkText = tag)) }
                            }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    StudioPrimaryButton(
                        text = if (sc.watermarkCustomImagePath.isNullOrBlank()) "添加图片/Logo水印" else "更换Logo水印",
                        secondary = true,
                        onClick = { wmPicker.launch("image/*") },
                        modifier = Modifier.weight(1f)
                    )
                    if (!sc.watermarkCustomImagePath.isNullOrBlank()) {
                        StudioPrimaryButton(
                            text = "移除图片",
                            secondary = true,
                            onClick = { viewModel.clearCustomWatermarkImage() }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                StudioSegmentedSelector(
                    options = WatermarkPosition.entries,
                    selected = sc.watermarkPosition,
                    labelOf = { it.displayName },
                    onSelect = { wp ->
                        viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(watermarkPosition = wp)) }
                    }
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "稀疏" to 0.65f,
                        "适中" to 1.0f,
                        "密集" to 1.55f,
                        "超密" to 2.2f
                    ).forEach { (label, densityVal) ->
                        StudioChip(
                            label = "密度·$label",
                            selected = sc.watermarkPosition == WatermarkPosition.TILED && abs(sc.watermarkDensity - densityVal) < 0.12f,
                            onClick = {
                                viewModel.updateConfig {
                                    it.copy(
                                        showcaseConfig = it.showcaseConfig.copy(
                                            watermarkPosition = WatermarkPosition.TILED,
                                            watermarkDensity = densityVal
                                        )
                                    )
                                }
                            }
                        )
                    }
                }
                StudioSliderRow(
                    label = "平铺密度",
                    valueText = "${"%.2f".format(sc.watermarkDensity)}x",
                    value = sc.watermarkDensity,
                    valueRange = 0.4f..2.6f,
                    onValueChange = { d ->
                        viewModel.updateConfig {
                            it.copy(
                                showcaseConfig = it.showcaseConfig.copy(
                                    watermarkPosition = WatermarkPosition.TILED,
                                    watermarkDensity = d
                                )
                            )
                        }
                    }
                )
                StudioSliderRow(
                    label = "水印大小",
                    valueText = "${"%.1f".format(sc.watermarkScale)}x",
                    value = sc.watermarkScale,
                    valueRange = 0.6f..2.2f,
                    onValueChange = { s ->
                        viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(watermarkScale = s)) }
                    }
                )
                StudioSliderRow(
                    label = "水印透明度",
                    valueText = "${(sc.watermarkOpacity * 100).roundToInt()}%",
                    value = sc.watermarkOpacity,
                    valueRange = 0.06f..0.88f,
                    onValueChange = { op ->
                        viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(watermarkOpacity = op)) }
                    }
                )
                if (sc.watermarkPosition == WatermarkPosition.TILED) {
                    StudioSliderRow(
                        label = "倾斜角度",
                        valueText = "${sc.watermarkAngleDeg.roundToInt()}°",
                        value = sc.watermarkAngleDeg,
                        valueRange = -60f..60f,
                        onValueChange = { deg ->
                            viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(watermarkAngleDeg = deg)) }
                        }
                    )
                }
            }
            StudioColorSwatchRow(
                label = "展板背景色",
                colorArgb = sc.backgroundColorArgb,
                onColorSelected = { col ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(backgroundColorArgb = col)) }
                }
            )
            StudioColorSwatchRow(
                label = "卡片底色",
                colorArgb = sc.cardColorArgb,
                onColorSelected = { col ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(cardColorArgb = col)) }
                }
            )
        }
    }
}
