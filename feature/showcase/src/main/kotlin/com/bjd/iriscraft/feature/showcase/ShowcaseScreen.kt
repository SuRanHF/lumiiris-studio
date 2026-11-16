package com.bjd.iriscraft.feature.showcase

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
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
import com.bjd.iriscraft.core.designsystem.StudioColorSwatchRow
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSliderRow
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.designsystem.StudioTopBar
import com.bjd.iriscraft.core.model.ShowcaseTemplateStyle
import com.bjd.iriscraft.core.model.WatermarkPosition
import com.bjd.iriscraft.feature.workspace.WorkspaceUiState
import com.bjd.iriscraft.feature.workspace.WorkspaceViewModel
import java.io.File

@Composable
fun ShowcaseScreen(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    bottomBarInsetPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val sc = state.config.showcaseConfig

    LaunchedEffect(state.assets.size, sc) {
        viewModel.refreshShowcasePlan()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        StudioTopBar(
            title = "展示图与色卡",
            subtitle = "${sc.templateStyle.displayName} · 共 ${state.assets.size} 款素材",
            actions = {
                StudioPrimaryButton(
                    text = "导出色卡图",
                    onClick = { viewModel.exportShowcasePng() }
                )
            }
        )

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
                        .verticalScroll(rememberScrollState())
                        .padding(
                            start = 12.dp,
                            end = 12.dp,
                            top = 8.dp,
                            bottom = bottomBarInsetPadding.calculateBottomPadding() + 16.dp
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ShowcasePreviewCardBoard(
                        state = state,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(360.dp)
                    )
                    ShowcaseInspectorColumn(
                        state = state,
                        viewModel = viewModel,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun ShowcasePreviewCardBoard(
    state: WorkspaceUiState,
    modifier: Modifier = Modifier
) {
    val sc = state.config.showcaseConfig
    val bgCol = Color(sc.backgroundColorArgb)
    val cardCol = Color(sc.cardColorArgb)
    val textDark = (0.299 * bgCol.red + 0.587 * bgCol.green + 0.114 * bgCol.blue) > 0.55

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = bgCol,
        shadowElevation = 6.dp,
        modifier = modifier
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Column(modifier = Modifier.fillMaxSize()) {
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

                if (state.assets.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            "请先在「排版」页导入眼珠 PNG 或 PSD",
                            color = Color.Gray,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    val context = LocalContext.current
                    val itemShape = remember(sc.cornerRadiusMm) { RoundedCornerShape(sc.cornerRadiusMm.dp * 2) }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(state.showcasePlan.columns.coerceAtLeast(1)),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(state.assets, key = { it.id }) { asset ->
                            val req = remember(asset.localBitmapPath) {
                                ImageRequest.Builder(context)
                                    .data(File(asset.localBitmapPath))
                                    .size(256)
                                    .build()
                            }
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
                                    AsyncImage(
                                        model = req,
                                        contentDescription = asset.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                    )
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
                                        Text(
                                            text = "${"%.0f".format(asset.targetWidthMm)}mm",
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

            if (sc.watermarkEnabled && sc.watermarkText.isNotBlank()) {
                Text(
                    text = sc.watermarkText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = (if (textDark) Color.Black else Color.White).copy(alpha = sc.watermarkOpacity),
                    modifier = Modifier.align(
                        when (sc.watermarkPosition) {
                            WatermarkPosition.BOTTOM_CENTER -> Alignment.BottomCenter
                            WatermarkPosition.TILED -> Alignment.Center
                            WatermarkPosition.BOTTOM_RIGHT -> Alignment.BottomEnd
                        }
                    )
                )
            }
        }
    }
}

@Composable
private fun ShowcaseInspectorColumn(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    modifier: Modifier = Modifier
) {
    val sc = state.config.showcaseConfig
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StudioCard(title = "展示版式") {
            StudioSegmentedSelector(
                options = ShowcaseTemplateStyle.entries,
                selected = sc.templateStyle,
                labelOf = { it.displayName },
                onSelect = { st ->
                    viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(templateStyle = st)) }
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

        StudioCard(title = "标题与店铺水印") {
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
                    label = { Text("水印文本") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                StudioSegmentedSelector(
                    options = WatermarkPosition.entries,
                    selected = sc.watermarkPosition,
                    labelOf = { it.displayName },
                    onSelect = { wp ->
                        viewModel.updateConfig { it.copy(showcaseConfig = it.showcaseConfig.copy(watermarkPosition = wp)) }
                    }
                )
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
