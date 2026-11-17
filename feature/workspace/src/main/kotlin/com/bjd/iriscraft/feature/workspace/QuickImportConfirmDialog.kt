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
import com.bjd.iriscraft.core.model.BjdEyePresets
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutUnitMode
import java.io.File

/**
 * Post-import confirmation sheet (Choice 4C): lets the user confirm diameter,
 * fill-whole-sheet vs quantity, unit mode, and gaps right before one-click layout.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickImportConfirmDialog(
    asset: EyeAsset,
    currentConfig: LayoutConfig,
    isOnlyAsset: Boolean,
    onDismiss: () -> Unit,
    onConfirmAndLayout: (
        diameterMm: Float,
        irisRatio: Float,
        fillStrategy: FillStrategy,
        desiredCount: Int,
        unitMode: LayoutUnitMode,
        hGapMm: Float,
        vGapMm: Float
    ) -> Unit
) {
    val palette = LocalStudioPalette.current
    var diameterMm by remember(asset) { mutableFloatStateOf(asset.targetWidthMm) }
    var irisRatio by remember(asset) { mutableFloatStateOf(asset.irisRatio) }
    var fillStrategy by remember(currentConfig) {
        mutableStateOf(currentConfig.fillStrategy)
    }
    var desiredCount by remember(asset) { mutableIntStateOf(asset.desiredCount) }
    var unitMode by remember(currentConfig) { mutableStateOf(currentConfig.unitMode) }
    var hGapMm by remember(currentConfig) { mutableFloatStateOf(currentConfig.horizontalGapMm) }
    var vGapMm by remember(currentConfig) { mutableFloatStateOf(currentConfig.verticalGapMm) }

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
                    Text("确认排版规格", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(asset.name, fontSize = 11.sp, color = palette.textSecondary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("选择娃眼目标尺寸 (mm)", fontSize = 12.sp, color = palette.textSecondary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    BjdEyePresets.all.take(8).forEach { p ->
                        StudioChip(
                            label = p.label,
                            selected = kotlin.math.abs(diameterMm - p.diameterMm) < 0.1f,
                            onClick = {
                                diameterMm = p.diameterMm
                                irisRatio = p.defaultIrisRatio
                            }
                        )
                    }
                }
                StudioSliderRow(
                    label = "微调直径",
                    valueText = "${"%.1f".format(diameterMm)} mm",
                    value = diameterMm,
                    valueRange = 4f..28f,
                    onValueChange = { diameterMm = it }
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
                        vGapMm
                    )
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("稍后") }
        }
    )
}
