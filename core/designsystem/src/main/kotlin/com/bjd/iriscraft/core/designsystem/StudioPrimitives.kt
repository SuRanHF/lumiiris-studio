package com.bjd.iriscraft.core.designsystem

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.model.UiDesignStyle
import com.github.skydoves.colorpicker.compose.AlphaSlider
import com.github.skydoves.colorpicker.compose.BrightnessSlider
import com.github.skydoves.colorpicker.compose.HsvColorPicker
import com.github.skydoves.colorpicker.compose.rememberColorPickerController
import io.github.robinpcrd.cupertino.CupertinoButton
import io.github.robinpcrd.cupertino.CupertinoButtonDefaults
import io.github.robinpcrd.cupertino.CupertinoSlider
import io.github.robinpcrd.cupertino.CupertinoSwitch
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiuixButtonDefaults
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Slider as MiuixSlider
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch

@Composable
fun StudioTopBar(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val palette = LocalStudioPalette.current
    val style = LocalUiStyle.current

    when (style) {
        UiDesignStyle.CUPERTINO -> {
            // Centered iOS HIG Navigation Bar + hairline bottom divider
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .background(if (palette.isDark) Color(0xF0161618) else Color(0xF2F9F9FB))
                    .statusBarsPadding()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = title,
                            color = palette.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                color = palette.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.align(Alignment.CenterEnd),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions
                    )
                }
                HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
            }
        }

        UiDesignStyle.MIUIX -> {
            // Xiaomi HyperOS spacious left-aligned bold header
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .background(palette.background)
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = palette.textPrimary,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            color = palette.textSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions
                )
            }
        }

        UiDesignStyle.LIQUID_GLASS -> {
            // Detached floating translucent glass header pill
            val pillShape = RoundedCornerShape(24.dp)
            val glassBg = if (palette.isDark) Color(0x99192236) else Color(0xC8FFFFFF)
            val rim = Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = if (palette.isDark) 0.34f else 0.92f),
                    palette.primary.copy(alpha = 0.22f)
                )
            )
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(pillShape)
                        .background(glassBg)
                        .border(1.dp, rim, pillShape)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = palette.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                color = palette.textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions
                    )
                }
            }
        }

        UiDesignStyle.MATERIAL_EXPRESSIVE -> {
            // Google Material 3 Expressive tonal surface header with pill accent
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp),
                modifier = modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp, 28.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = palette.textPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions
                    )
                }
            }
        }
    }
}

@Composable
fun StudioCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val style = LocalUiStyle.current
    val palette = LocalStudioPalette.current

    Column(modifier = modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                color = if (style == UiDesignStyle.MATERIAL_EXPRESSIVE) palette.primary else palette.textSecondary,
                fontSize = if (style == UiDesignStyle.CUPERTINO) 12.sp else 13.sp,
                fontWeight = if (style == UiDesignStyle.MATERIAL_EXPRESSIVE) FontWeight.Bold else FontWeight.SemiBold,
                modifier = Modifier.padding(
                    start = if (style == UiDesignStyle.CUPERTINO) 14.dp else 6.dp,
                    bottom = 6.dp
                )
            )
        }

        when (style) {
            UiDesignStyle.MIUIX -> {
                MiuixCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 16.dp,
                    insideMargin = PaddingValues(14.dp)
                ) {
                    Column(content = content)
                }
            }

            UiDesignStyle.LIQUID_GLASS -> {
                val shape = RoundedCornerShape(18.dp)
                val cardBrush = if (palette.isDark) {
                    Brush.verticalGradient(listOf(Color(0x99232938), Color(0x88191E2A)))
                } else {
                    Brush.verticalGradient(listOf(Color(0xE6FFFFFF), Color(0xC8F7FAFF)))
                }
                val rimBrush = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = if (palette.isDark) 0.34f else 0.94f),
                        palette.primary.copy(alpha = 0.20f),
                        Color.White.copy(alpha = if (palette.isDark) 0.12f else 0.50f)
                    )
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(cardBrush)
                        .border(1.dp, rimBrush, shape)
                        .padding(contentPadding)
                ) {
                    Column(content = content)
                }
            }

            UiDesignStyle.CUPERTINO -> {
                // Crisp iOS inset grouped container (flat surface, restrained 12dp radius, hairline rim, zero heavy shadow)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = palette.cardBackground,
                    border = BorderStroke(0.5.dp, palette.divider.copy(alpha = 0.72f))
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), content = content)
                }
            }

            UiDesignStyle.MATERIAL_EXPRESSIVE -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Column(modifier = Modifier.padding(14.dp), content = content)
                }
            }
        }
    }
}

@Composable
fun StudioSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val style = LocalUiStyle.current
    val palette = LocalStudioPalette.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(title, color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = palette.textSecondary, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
        Spacer(Modifier.width(10.dp))
        when (style) {
            UiDesignStyle.CUPERTINO -> {
                CupertinoSwitch(checked = checked, onCheckedChange = onCheckedChange)
            }
            UiDesignStyle.MIUIX -> {
                MiuixSwitch(checked = checked, onCheckedChange = onCheckedChange)
            }
            else -> {
                Switch(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    colors = SwitchDefaults.colors(checkedTrackColor = palette.primary)
                )
            }
        }
    }
}

@Composable
fun StudioSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    displayScale: Float = if (valueText.trimEnd().endsWith("%")) 100f else 1f,
    unitSuffix: String = ""
) {
    val style = LocalUiStyle.current
    val palette = LocalStudioPalette.current
    var showDirectInput by remember { mutableStateOf(false) }

    val safeScale = displayScale.coerceAtLeast(0.0001f)
    val effectiveSuffix = remember(valueText, unitSuffix) {
        when {
            unitSuffix.isNotBlank() -> unitSuffix
            valueText.trimEnd().endsWith("%") -> "%"
            valueText.trimEnd().endsWith("°") -> "°"
            valueText.trimEnd().endsWith("x", ignoreCase = true) -> "x"
            valueText.trimEnd().endsWith("mm", ignoreCase = true) -> "mm"
            valueText.trimEnd().endsWith("cm", ignoreCase = true) -> "cm"
            valueText.trimEnd().endsWith("px", ignoreCase = true) -> "px"
            else -> ""
        }
    }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = palette.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(7.dp),
                color = palette.surfaceElevated.copy(alpha = 0.85f),
                border = BorderStroke(0.5.dp, palette.divider),
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .clickable { showDirectInput = true }
            ) {
                Text(
                    text = valueText,
                    color = palette.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        when (style) {
            UiDesignStyle.CUPERTINO -> {
                CupertinoSlider(
                    value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                    onValueChange = onValueChange,
                    valueRange = valueRange
                )
            }
            UiDesignStyle.MIUIX -> {
                MiuixSlider(
                    value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                    onValueChange = onValueChange,
                    valueRange = valueRange
                )
            }
            else -> {
                Slider(
                    value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                    onValueChange = onValueChange,
                    valueRange = valueRange,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.primary,
                        activeTrackColor = palette.primary
                    )
                )
            }
        }
    }

    if (showDirectInput) {
        val displayCurrent = value.coerceIn(valueRange.start, valueRange.endInclusive) * safeScale
        val minDisp = valueRange.start * safeScale
        val maxDisp = valueRange.endInclusive * safeScale
        val initialStr = formatCleanEditableNumber(displayCurrent)
        var textInput by remember(value, showDirectInput) { mutableStateOf(initialStr) }

        AlertDialog(
            onDismissRequest = { showDirectInput = false },
            title = { Text("直接填写 · $label") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "可填范围：${formatCleanEditableNumber(minDisp)} ~ ${formatCleanEditableNumber(maxDisp)} $effectiveSuffix".trim(),
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = textInput,
                        onValueChange = { textInput = it },
                        singleLine = true,
                        label = {
                            Text(if (effectiveSuffix.isNotEmpty()) "数值 ($effectiveSuffix)" else "数值")
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (valueRange.start < 0f) KeyboardType.Text else KeyboardType.Decimal
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                StudioPrimaryButton(
                    text = "确定",
                    onClick = {
                        val parsed = textInput.trim().toFloatOrNull()
                        if (parsed != null && !parsed.isNaN()) {
                            val internal = (parsed / safeScale).coerceIn(valueRange.start, valueRange.endInclusive)
                            onValueChange(internal)
                        }
                        showDirectInput = false
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showDirectInput = false }) { Text("取消") }
            }
        )
    }
}

private fun formatCleanEditableNumber(v: Float): String {
    val formatted = if (kotlin.math.abs(v) >= 100f) "%.1f".format(v) else "%.2f".format(v)
    return formatted.trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

/**
 * Visual choice tile row replacing verbose text-only option selectors with compact geometric diagrams.
 */
@Composable
fun <T> StudioVisualOptionRow(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    drawGraphic: DrawScope.(option: T, primaryColor: Color, mutedColor: Color) -> Unit
) {
    val palette = LocalStudioPalette.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val shape = RoundedCornerShape(10.dp)
            val fgColor = if (isSelected) palette.primary else palette.textSecondary
            val mutedColor = if (isSelected) palette.primary.copy(alpha = 0.38f) else palette.textSecondary.copy(alpha = 0.32f)
            Surface(
                shape = shape,
                color = if (isSelected) palette.primary.copy(alpha = 0.10f) else palette.surfaceElevated.copy(alpha = 0.55f),
                border = BorderStroke(
                    width = if (isSelected) 1.2.dp else 0.5.dp,
                    color = if (isSelected) palette.primary else palette.divider
                ),
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .clickable { onSelect(option) }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
                ) {
                    Canvas(modifier = Modifier.size(width = 30.dp, height = 18.dp)) {
                        drawGraphic(option, fgColor, mutedColor)
                    }
                    Text(
                        text = labelOf(option),
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isSelected) palette.primary else palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun StudioPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    secondary: Boolean = false
) {
    val style = LocalUiStyle.current
    val palette = LocalStudioPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = when {
            !pressed -> 1f
            style == UiDesignStyle.MIUIX -> 0.93f
            style == UiDesignStyle.MATERIAL_EXPRESSIVE -> 0.94f
            else -> 0.96f
        },
        animationSpec = StudioMotion.floatSpring(style),
        label = "btnBounce"
    )
    val bounceMod = modifier.graphicsLayer {
        scaleX = pressScale
        scaleY = pressScale
    }

    when {
        style == UiDesignStyle.CUPERTINO && !secondary -> {
            CupertinoButton(
                onClick = onClick,
                enabled = enabled,
                interactionSource = interactionSource,
                colors = CupertinoButtonDefaults.filledButtonColors(),
                modifier = bounceMod
            ) {
                val fg = if (enabled) palette.onPrimary else palette.onPrimary.copy(alpha = 0.72f)
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides fg
                ) {
                    Text(
                        text = text,
                        color = fg,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        style == UiDesignStyle.CUPERTINO && secondary -> {
            CupertinoButton(
                onClick = onClick,
                enabled = enabled,
                interactionSource = interactionSource,
                colors = CupertinoButtonDefaults.tintedButtonColors(),
                modifier = bounceMod
            ) {
                val fg = if (enabled) palette.primary else palette.primary.copy(alpha = 0.5f)
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides fg
                ) {
                    Text(
                        text = text,
                        color = fg,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        style == UiDesignStyle.MIUIX -> {
            MiuixButton(
                onClick = onClick,
                enabled = enabled,
                colors = if (secondary) MiuixButtonDefaults.buttonColors() else MiuixButtonDefaults.buttonColorsPrimary(),
                modifier = bounceMod
            ) {
                val fg = when {
                    secondary && enabled -> palette.textPrimary
                    secondary -> palette.textSecondary
                    enabled -> palette.onPrimary
                    else -> palette.onPrimary.copy(alpha = 0.72f)
                }
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides fg
                ) {
                    Text(
                        text = text,
                        color = fg,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        secondary -> {
            FilledTonalButton(
                onClick = onClick,
                enabled = enabled,
                interactionSource = interactionSource,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = palette.surfaceElevated,
                    contentColor = palette.textPrimary
                ),
                modifier = bounceMod
            ) {
                Text(
                    text = text,
                    color = if (enabled) palette.textPrimary else palette.textSecondary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        else -> {
            Button(
                onClick = onClick,
                enabled = enabled,
                interactionSource = interactionSource,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.primary,
                    contentColor = palette.onPrimary,
                    disabledContainerColor = palette.primary.copy(alpha = 0.42f),
                    disabledContentColor = palette.onPrimary.copy(alpha = 0.72f)
                ),
                modifier = bounceMod
            ) {
                val fg = if (enabled) palette.onPrimary else palette.onPrimary.copy(alpha = 0.72f)
                Text(
                    text = text,
                    color = fg,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun <T> StudioSegmentedSelector(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    if (options.isEmpty()) return
    val style = LocalUiStyle.current
    val palette = LocalStudioPalette.current

    if (style == UiDesignStyle.MATERIAL_EXPRESSIVE) {
        SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
            options.forEachIndexed { index, item ->
                SegmentedButton(
                    selected = item == selected,
                    onClick = { onSelect(item) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    label = { Text(labelOf(item), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }
        }
    } else {
        val outerShape = RoundedCornerShape(12.dp)
        val selectedIndex = options.indexOf(selected).coerceAtLeast(0)
        var innerWidthPx by remember { mutableIntStateOf(0) }
        val animatedIndex by animateFloatAsState(
            targetValue = selectedIndex.toFloat(),
            animationSpec = StudioMotion.floatSpring(style),
            label = "segThumbFloat"
        )
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(outerShape)
                .background(palette.surfaceElevated)
                .padding(3.dp)
                .onSizeChanged { innerWidthPx = it.width }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(1f / options.size)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val slotPx = innerWidthPx.toFloat() / options.size.coerceAtLeast(1)
                        translationX = slotPx * animatedIndex
                    }
                    .clip(RoundedCornerShape(9.dp))
                    .background(palette.cardBackground)
            )
            Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                options.forEach { item ->
                    val isSel = item == selected
                    val textColor by animateColorAsState(
                        targetValue = if (isSel) palette.primary else palette.textSecondary,
                        label = "segTextColor"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(9.dp))
                            .studioBounceClick { onSelect(item) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = labelOf(item),
                            color = textColor,
                            fontSize = 12.sp,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun <T> StudioDropdownRow(
    title: String,
    selectedLabel: String,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit
) {
    val palette = LocalStudioPalette.current
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = true }
                .padding(vertical = 8.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, color = palette.textPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(
                selectedLabel,
                color = palette.primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = palette.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(optionLabel(opt)) },
                    onClick = {
                        expanded = false
                        onSelect(opt)
                    }
                )
            }
        }
    }
}

@Composable
fun StudioChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 12.sp, maxLines = 1) }
    )
}

@Composable
fun StudioColorSwatchRow(
    label: String,
    colorArgb: Int,
    onColorSelected: (Int) -> Unit
) {
    val palette = LocalStudioPalette.current
    var showPicker by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { showPicker = true }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = palette.textPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
        val isTransparent = (colorArgb ushr 24) == 0
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(if (isTransparent) Color.LightGray else Color(colorArgb))
                .border(1.5.dp, palette.divider, CircleShape)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (isTransparent) "透明" else "#%06X".format(colorArgb and 0xFFFFFF),
            color = palette.textSecondary,
            fontSize = 12.sp
        )
    }

    if (showPicker) {
        StudioColorPickerDialog(
            initialColorArgb = colorArgb,
            onDismiss = { showPicker = false },
            onConfirm = {
                showPicker = false
                onColorSelected(it)
            }
        )
    }
}

@Composable
fun StudioColorPickerDialog(
    initialColorArgb: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val controller = rememberColorPickerController()
    var pickedColor by remember { mutableStateOf(Color(initialColorArgb)) }

    val quickSwatches = listOf(
        "纯白" to 0xFFFFFFFF.toInt(),
        "纯黑" to 0xFF000000.toInt(),
        "透明" to 0x00000000,
        "浅灰" to 0xFFF3F4F6.toInt(),
        "冷蓝" to 0xFF2563EB.toInt(),
        "玫瑰" to 0xFFE11D48.toInt()
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择颜色") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HsvColorPicker(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    controller = controller,
                    initialColor = Color(if ((initialColorArgb ushr 24) == 0) 0xFFFFFFFF.toInt() else initialColorArgb),
                    onColorChanged = { env -> pickedColor = env.color }
                )
                AlphaSlider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp),
                    controller = controller
                )
                BrightnessSlider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp),
                    controller = controller
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickSwatches.forEach { (title, argb) ->
                        OutlinedButton(
                            onClick = { onConfirm(argb) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(title, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = {
            StudioPrimaryButton(
                text = "确定",
                onClick = { onConfirm(pickedColor.toArgb()) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
