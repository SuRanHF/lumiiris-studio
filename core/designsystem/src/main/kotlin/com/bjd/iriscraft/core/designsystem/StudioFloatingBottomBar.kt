package com.bjd.iriscraft.core.designsystem

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.model.UiDesignStyle
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials

data class FloatingNavItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0
)

/**
 * Style-authentic Bottom Navigation Bar with GPU-transform-only indicator glides
 * (zero measure/layout/recomposition during sliding animations):
 * - CUPERTINO (Default): Full-width docked iOS frosted TabBar with hairline top divider
 * - MIUIX: HyperOS wide floating white squircle capsule with bouncy pill indicator
 * - LIQUID_GLASS: Draggable elastic droplet glass capsule inspired by Kyant0/AndroidLiquidGlass LiquidBottomTabs
 * - MATERIAL_EXPRESSIVE: Google Expressive compact floating pill toolbar
 */
@Composable
fun StudioFloatingBottomBar(
    items: List<FloatingNavItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return
    when (LocalUiStyle.current) {
        UiDesignStyle.CUPERTINO -> CupertinoDockedTabBar(items, selectedId, onSelect, modifier)
        UiDesignStyle.MIUIX -> MiuixFloatingCapsuleBar(items, selectedId, onSelect, modifier)
        UiDesignStyle.LIQUID_GLASS -> LiquidGlassDraggableTabs(items, selectedId, onSelect, modifier)
        UiDesignStyle.MATERIAL_EXPRESSIVE -> MaterialExpressiveFloatingToolbar(items, selectedId, onSelect, modifier)
    }
}

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
private fun CupertinoDockedTabBar(
    items: List<FloatingNavItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val hazeState = LocalHazeState.current
    val suspendGlass = LocalGlassSuspension.current.isSuspended

    val frostedModifier = if (!suspendGlass && hazeState != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier
            .hazeEffect(state = hazeState, style = HazeMaterials.ultraThin())
            .background(if (palette.isDark) Color(0xCC161618) else Color(0xDDF9F9FB))
    } else {
        Modifier.background(if (palette.isDark) Color(0xF2161618) else Color(0xF5F9F9FB))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(frostedModifier)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val selected = item.id == selectedId
                val fg by animateColorAsState(
                    targetValue = if (selected) palette.primary else palette.textSecondary,
                    label = "cupTabFg"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .studioBounceClick(withHaptic = true) { onSelect(item.id) },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        BadgedBox(
                            badge = { if (item.badgeCount > 0) Badge { Text("${item.badgeCount}") } }
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.label,
                                tint = fg,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = item.label,
                            color = fg,
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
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
private fun MiuixFloatingCapsuleBar(
    items: List<FloatingNavItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val style = UiDesignStyle.MIUIX
    val shape = RoundedCornerShape(32.dp)
    val selectedIndex = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    var innerWidthPx by remember { mutableIntStateOf(0) }
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = StudioMotion.floatSpring(style),
        label = "miuixPillFloat"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .height(64.dp)
                .shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.16f))
                .clip(shape)
                .background(palette.cardBackground)
                .border(0.6.dp, palette.divider, shape)
                .padding(6.dp)
                .onSizeChanged { innerWidthPx = it.width }
        ) {
            // GPU-only translation indicator (zero layout churn per frame)
            Box(
                modifier = Modifier
                    .fillMaxWidth(1f / items.size)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val slotPx = innerWidthPx.toFloat() / items.size.coerceAtLeast(1)
                        translationX = slotPx * animatedIndex
                    }
                    .clip(RoundedCornerShape(26.dp))
                    .background(palette.primary.copy(alpha = if (palette.isDark) 0.24f else 0.12f))
            )
            Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                items.forEach { item ->
                    val selected = item.id == selectedId
                    val fg by animateColorAsState(
                        if (selected) palette.primary else palette.textSecondary,
                        label = "miuixTabFg"
                    )
                    val pop by animateFloatAsState(
                        if (selected) 1.14f else 1f,
                        animationSpec = StudioMotion.floatSpring(style),
                        label = "miuixPop"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(26.dp))
                            .studioBounceClick(withHaptic = true) { onSelect(item.id) },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BadgedBox(badge = { if (item.badgeCount > 0) Badge { Text("${item.badgeCount}") } }) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label,
                                    tint = fg,
                                    modifier = Modifier
                                        .size(21.dp)
                                        .graphicsLayer { scaleX = pop; scaleY = pop }
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = item.label,
                                color = fg,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassDraggableTabs(
    items: List<FloatingNavItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val backdrop = LocalLayerBackdrop.current
    val suspendGlass = LocalGlassSuspension.current.isSuspended
    val haptic = LocalHapticFeedback.current

    val shape = RoundedCornerShape(34.dp)
    val dropletShape = RoundedCornerShape(28.dp)
    val selectedIndex = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val dragState = rememberDampedLiquidTabState(items.size)
    val latestItems by rememberUpdatedState(items)
    val latestOnSelect by rememberUpdatedState(onSelect)
    var innerWidthPx by remember { mutableIntStateOf(0) }

    LaunchedEffect(selectedIndex) {
        if (!dragState.isDragging) {
            dragState.snapToTarget(selectedIndex, animate = true)
        }
    }

    val rimBrush = remember(palette) {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = if (palette.isDark) 0.42f else 0.90f),
                palette.primary.copy(alpha = 0.25f),
                Color.White.copy(alpha = if (palette.isDark) 0.16f else 0.60f)
            )
        )
    }
    val dropletFill = remember(palette) {
        if (palette.isDark) {
            Brush.verticalGradient(listOf(Color(0x55FFFFFF), Color(0x22FFFFFF)))
        } else {
            Brush.verticalGradient(listOf(Color(0xEEFFFFFF), Color(0xB8F0F4FF)))
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        val barBase = Modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .height(66.dp)
            .shadow(18.dp, shape, ambientColor = Color.Black.copy(alpha = 0.26f))
            .clip(shape)

        val glassModifier = if ((!suspendGlass || dragState.isDragging) && backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            barBase
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { shape },
                    effects = {
                        vibrancy()
                        blur(12f.dp.toPx())
                        lens(
                            refractionHeight = 10f.dp.toPx(),
                            refractionAmount = 16f.dp.toPx(),
                            chromaticAberration = true
                        )
                    },
                    onDrawSurface = {
                        drawRect(if (palette.isDark) Color(0x66161D2E) else Color(0x94FFFFFF))
                    }
                )
                .border(1.2.dp, rimBrush, shape)
        } else {
            barBase
                .background(if (palette.isDark) Color(0xCC161D2E) else Color(0xCCFFFFFF))
                .border(1.2.dp, rimBrush, shape)
        }

        Box(
            modifier = glassModifier
                .padding(5.dp)
                .onSizeChanged { innerWidthPx = it.width }
                .pointerInput(items.size) {
                    val totalWidthPx = size.width.toFloat().coerceAtLeast(1f)
                    val slotPx = totalWidthPx / latestItems.size.coerceAtLeast(1)
                    detectHorizontalDragGestures(
                        onDragStart = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            dragState.startDrag()
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            dragState.dragBySlots(dragAmount / slotPx)
                        },
                        onDragEnd = {
                            val idx = dragState.endDrag { settled ->
                                latestItems.getOrNull(settled)?.let { latestOnSelect(it.id) }
                            }
                            if (idx != selectedIndex) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        onDragCancel = {
                            dragState.endDrag { settled ->
                                latestItems.getOrNull(settled)?.let { latestOnSelect(it.id) }
                            }
                        }
                    )
                }
        ) {
            // Draggable Elastic Liquid Glass Droplet Pill (100% GPU translation + stretch)
            Box(
                modifier = Modifier
                    .fillMaxWidth(1f / items.size)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val slotPx = innerWidthPx.toFloat() / items.size.coerceAtLeast(1)
                        translationX = slotPx * dragState.position.value
                        scaleX = dragState.stretchScaleX
                        scaleY = dragState.stretchScaleY
                    }
                    .clip(dropletShape)
                    .background(dropletFill)
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = if (palette.isDark) 0.45f else 0.95f),
                        shape = dropletShape
                    )
            )

            Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                items.forEachIndexed { idx, item ->
                    val proximity = (1f - kotlin.math.abs(dragState.position.value - idx)).coerceIn(0f, 1f)
                    val fg by animateColorAsState(
                        targetValue = if (proximity > 0.5f) palette.primary else palette.textSecondary,
                        label = "liqTabFg"
                    )
                    val iconScale = 1f + proximity * 0.10f
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(dropletShape)
                            .studioBounceClick(withHaptic = true) {
                                dragState.snapToTarget(idx, animate = true)
                                onSelect(item.id)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BadgedBox(badge = { if (item.badgeCount > 0) Badge { Text("${item.badgeCount}") } }) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label,
                                    tint = fg,
                                    modifier = Modifier
                                        .size(21.dp)
                                        .graphicsLayer { scaleX = iconScale; scaleY = iconScale }
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = item.label,
                                color = fg,
                                fontSize = 11.sp,
                                fontWeight = if (proximity > 0.5f) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MaterialExpressiveFloatingToolbar(
    items: List<FloatingNavItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val style = UiDesignStyle.MATERIAL_EXPRESSIVE
    val shape = RoundedCornerShape(36.dp)
    val selectedIndex = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    var innerWidthPx by remember { mutableIntStateOf(0) }
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = StudioMotion.floatSpring(style),
        label = "m3ePillFloat"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .height(68.dp)
                .shadow(10.dp, shape)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(7.dp)
                .onSizeChanged { innerWidthPx = it.width }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(1f / items.size)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val slotPx = innerWidthPx.toFloat() / items.size.coerceAtLeast(1)
                        translationX = slotPx * animatedIndex
                    }
                    .clip(RoundedCornerShape(30.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
            )
            Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                items.forEach { item ->
                    val selected = item.id == selectedId
                    val fg by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        label = "m3eFg"
                    )
                    val pop by animateFloatAsState(
                        targetValue = if (selected) 1.15f else 1f,
                        animationSpec = StudioMotion.floatSpring(style),
                        label = "m3ePop"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(30.dp))
                            .studioBounceClick(withHaptic = true) { onSelect(item.id) },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BadgedBox(badge = { if (item.badgeCount > 0) Badge { Text("${item.badgeCount}") } }) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label,
                                    tint = fg,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .graphicsLayer { scaleX = pop; scaleY = pop }
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = item.label,
                                color = fg,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
