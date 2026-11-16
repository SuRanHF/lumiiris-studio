package com.bjd.iriscraft.core.designsystem

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import com.bjd.iriscraft.core.model.UiDesignStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Style-differentiated physics and motion tokens:
 * - CUPERTINO: smooth critically-damped iOS glides
 * - MIUIX: snappy HyperOS spring bounce with slight overshoot
 * - MATERIAL_EXPRESSIVE: Google Expressive energetic waveform spring
 * - LIQUID_GLASS: viscous fluid gel transitions + damped droplet drag physics
 */
object StudioMotion {

    fun floatSpring(style: UiDesignStyle) = when (style) {
        UiDesignStyle.CUPERTINO -> spring<Float>(dampingRatio = 0.90f, stiffness = 400f)
        UiDesignStyle.MIUIX -> spring<Float>(dampingRatio = 0.66f, stiffness = 480f)
        UiDesignStyle.MATERIAL_EXPRESSIVE -> spring<Float>(dampingRatio = 0.64f, stiffness = 380f)
        UiDesignStyle.LIQUID_GLASS -> spring<Float>(dampingRatio = 0.72f, stiffness = 320f)
    }

    fun dpSpring(style: UiDesignStyle) = when (style) {
        UiDesignStyle.CUPERTINO -> spring<Dp>(dampingRatio = 0.90f, stiffness = 420f)
        UiDesignStyle.MIUIX -> spring<Dp>(dampingRatio = 0.66f, stiffness = 480f)
        UiDesignStyle.MATERIAL_EXPRESSIVE -> spring<Dp>(dampingRatio = 0.64f, stiffness = 380f)
        UiDesignStyle.LIQUID_GLASS -> spring<Dp>(dampingRatio = 0.72f, stiffness = 320f)
    }

    fun intOffsetSpring(style: UiDesignStyle) = when (style) {
        UiDesignStyle.CUPERTINO -> spring<IntOffset>(dampingRatio = 0.92f, stiffness = 400f)
        UiDesignStyle.MIUIX -> spring<IntOffset>(dampingRatio = 0.72f, stiffness = 450f)
        UiDesignStyle.MATERIAL_EXPRESSIVE -> spring<IntOffset>(dampingRatio = 0.70f, stiffness = 380f)
        UiDesignStyle.LIQUID_GLASS -> spring<IntOffset>(dampingRatio = 0.80f, stiffness = 330f)
    }

    fun tabContentTransform(
        style: UiDesignStyle,
        forward: Boolean
    ): AnimatedContentTransitionScope<String>.() -> ContentTransform = {
        val dir = if (forward) 1 else -1
        val offsetSpec = intOffsetSpring(style)
        when (style) {
            UiDesignStyle.CUPERTINO -> {
                (slideInHorizontally(animationSpec = offsetSpec) { it / 4 * dir } +
                    fadeIn(animationSpec = tween(200))) togetherWith
                    (slideOutHorizontally(animationSpec = offsetSpec) { -it / 5 * dir } +
                        fadeOut(animationSpec = tween(160)))
            }
            UiDesignStyle.MIUIX -> {
                (slideInHorizontally(animationSpec = offsetSpec) { it / 6 * dir } +
                    scaleIn(initialScale = 0.96f, animationSpec = floatSpring(style)) +
                    fadeIn(animationSpec = tween(180))) togetherWith
                    (scaleOut(targetScale = 0.97f, animationSpec = tween(150)) +
                        fadeOut(animationSpec = tween(140)))
            }
            UiDesignStyle.MATERIAL_EXPRESSIVE -> {
                (slideInHorizontally(animationSpec = offsetSpec) { it / 4 * dir } +
                    scaleIn(initialScale = 0.93f, animationSpec = floatSpring(style)) +
                    fadeIn(animationSpec = tween(220))) togetherWith
                    (slideOutHorizontally(animationSpec = offsetSpec) { -it / 5 * dir } +
                        fadeOut(animationSpec = tween(160)))
            }
            UiDesignStyle.LIQUID_GLASS -> {
                (scaleIn(initialScale = 0.965f, animationSpec = floatSpring(style)) +
                    fadeIn(animationSpec = tween(220))) togetherWith
                    (scaleOut(targetScale = 1.02f, animationSpec = tween(170)) +
                        fadeOut(animationSpec = tween(150)))
            }
        }
    }
}

/**
 * Inspired by Kyant0/AndroidLiquidGlass `DampedDragAnimation`:
 * Tracks continuous horizontal droplet position (in slot index units `0f..(tabCount-1)`),
 * press expansion, and velocity-driven elastic stretch (`stretchX`, `stretchY`) when dragging
 * or tapping across bottom bar tabs.
 */
@Stable
class DampedLiquidTabState(
    private val tabCount: Int,
    private val scope: CoroutineScope
) {
    val position = Animatable(0f)
    val pressScale = Animatable(1f)
    var isDragging by mutableStateOf(false)
        private set
    var velocityRatio by mutableFloatStateOf(0f)
        private set

    fun snapToTarget(index: Int, animate: Boolean = true) {
        val clamped = index.toFloat().coerceIn(0f, (tabCount - 1).coerceAtLeast(0).toFloat())
        scope.launch {
            if (animate) {
                // Quick droplet stretch impulse on tab click
                launch {
                    pressScale.animateTo(1.12f, spring(dampingRatio = 0.55f, stiffness = 600f))
                    pressScale.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 360f))
                }
                position.animateTo(
                    clamped,
                    spring(dampingRatio = 0.68f, stiffness = 340f)
                )
            } else {
                position.snapTo(clamped)
            }
        }
    }

    fun startDrag() {
        isDragging = true
        scope.launch {
            pressScale.animateTo(1.18f, spring(dampingRatio = 0.62f, stiffness = 500f))
        }
    }

    fun dragBySlots(deltaSlots: Float) {
        val maxIdx = (tabCount - 1).coerceAtLeast(0).toFloat()
        val rawNext = position.value + deltaSlots
        // Rubber-band damping near left/right edges
        val next = when {
            rawNext < 0f -> rawNext * 0.28f
            rawNext > maxIdx -> maxIdx + (rawNext - maxIdx) * 0.28f
            else -> rawNext
        }
        velocityRatio = (deltaSlots * 4.5f).coerceIn(-0.35f, 0.35f)
        scope.launch { position.snapTo(next) }
    }

    fun endDrag(onSettledIndex: (Int) -> Unit): Int {
        isDragging = false
        velocityRatio = 0f
        val maxIdx = (tabCount - 1).coerceAtLeast(0)
        val target = position.value.let { kotlin.math.round(it).toInt().coerceIn(0, maxIdx) }
        scope.launch {
            launch { pressScale.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 380f)) }
            position.animateTo(
                target.toFloat(),
                spring(dampingRatio = 0.64f, stiffness = 360f)
            )
        }
        onSettledIndex(target)
        return target
    }

    val stretchScaleX: Float
        get() = pressScale.value + abs(velocityRatio) * 0.38f

    val stretchScaleY: Float
        get() = pressScale.value - abs(velocityRatio) * 0.18f
}

@Composable
fun rememberDampedLiquidTabState(tabCount: Int): DampedLiquidTabState {
    val scope = rememberCoroutineScope()
    return remember(tabCount, scope) { DampedLiquidTabState(tabCount, scope) }
}

/**
 * Tactile press-bounce scale + optional haptic feedback calibrated per UI style.
 */
fun Modifier.studioBounceClick(
    enabled: Boolean = true,
    withHaptic: Boolean = false,
    onClick: () -> Unit
): Modifier = composed {
    val style = LocalUiStyle.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val targetScale = when {
        !pressed -> 1f
        style == UiDesignStyle.CUPERTINO -> 0.96f
        style == UiDesignStyle.MIUIX -> 0.92f
        style == UiDesignStyle.MATERIAL_EXPRESSIVE -> 0.93f
        else -> 0.94f
    }
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = StudioMotion.floatSpring(style),
        label = "studioBounceScale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            onClick = {
                if (withHaptic) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                onClick()
            }
        )
}
