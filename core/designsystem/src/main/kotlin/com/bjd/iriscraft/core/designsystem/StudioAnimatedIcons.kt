package com.bjd.iriscraft.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Custom animated vector icons for the 4 bottom navigation tabs:
 * - "workspace": 2x2 mosaic tiles pop & align with a spring rotation on the hero tile
 * - "tryon": stylized eye performs a crisp playful blink + iris glint when selected
 * - "showcase": 3 swatch cards smoothly fan open when selected
 * - "settings": 3 hardware slider knobs glide smoothly into active positions
 */
@Composable
fun StudioAnimatedNavIcon(
    tabId: String,
    selected: Boolean,
    tint: Color,
    size: Dp = 22.dp,
    modifier: Modifier = Modifier
) {
    when (tabId) {
        "workspace" -> AnimatedWorkspaceGridIcon(selected, tint, size, modifier)
        "tryon" -> AnimatedTryOnEyeIcon(selected, tint, size, modifier)
        "showcase" -> AnimatedShowcaseFanIcon(selected, tint, size, modifier)
        "settings" -> AnimatedSettingsSlidersIcon(selected, tint, size, modifier)
        else -> AnimatedWorkspaceGridIcon(selected, tint, size, modifier)
    }
}

@Composable
private fun AnimatedWorkspaceGridIcon(
    selected: Boolean,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val popAnim = remember { Animatable(if (selected) 1f else 0f) }
    val spinAnim = remember { Animatable(0f) }
    LaunchedEffect(selected) {
        if (selected) {
            launch {
                popAnim.snapTo(0.35f)
                popAnim.animateTo(1f, spring(dampingRatio = 0.48f, stiffness = 420f))
            }
            launch {
                spinAnim.snapTo(-45f)
                spinAnim.animateTo(0f, spring(dampingRatio = 0.56f, stiffness = 360f))
            }
        } else {
            popAnim.animateTo(0f, tween(180))
        }
    }

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val pad = w * 0.11f
        val gap = w * 0.10f
        val tile = (w - pad * 2f - gap) * 0.5f
        val cr = CornerRadius(tile * 0.28f)
        val stroke = Stroke(width = w * 0.085f, join = StrokeJoin.Round)
        val fillActive = popAnim.value > 0.5f

        val positions = listOf(
            Offset(pad, pad),
            Offset(pad + tile + gap, pad),
            Offset(pad, pad + tile + gap),
            Offset(pad + tile + gap, pad + tile + gap)
        )
        positions.forEachIndexed { idx, topLeft ->
            val center = Offset(topLeft.x + tile * 0.5f, topLeft.y + tile * 0.5f)
            val s = if (selected) 0.90f + 0.10f * popAnim.value else 1f
            withTransform({
                scale(scaleX = s, scaleY = s, pivot = center)
                if (idx == 1 && selected) rotate(degrees = spinAnim.value, pivot = center)
            }) {
                if (fillActive && idx == 0) {
                    drawRoundRect(color = tint, topLeft = topLeft, size = Size(tile, tile), cornerRadius = cr)
                } else if (fillActive && idx == 3) {
                    drawRoundRect(color = tint.copy(alpha = 0.24f), topLeft = topLeft, size = Size(tile, tile), cornerRadius = cr)
                    drawRoundRect(color = tint, topLeft = topLeft, size = Size(tile, tile), cornerRadius = cr, style = stroke)
                } else {
                    drawRoundRect(color = tint, topLeft = topLeft, size = Size(tile, tile), cornerRadius = cr, style = stroke)
                }
            }
        }
    }
}

@Composable
private fun AnimatedTryOnEyeIcon(
    selected: Boolean,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier
) {
    // 1f = fully open, 0.12f = blinked closed
    val openness = remember { Animatable(1f) }
    val irisPop = remember { Animatable(if (selected) 1f else 0.88f) }

    LaunchedEffect(selected) {
        if (selected) {
            // Playful quick blink on tab entry
            openness.animateTo(0.10f, tween(95, easing = FastOutSlowInEasing))
            openness.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = 460f))
            irisPop.animateTo(1.08f, spring(dampingRatio = 0.48f, stiffness = 440f))
            irisPop.animateTo(1f, tween(140))
        } else {
            openness.animateTo(1f, tween(120))
            irisPop.animateTo(0.88f, tween(140))
        }
    }

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w * 0.5f
        val cy = h * 0.52f
        val rx = w * 0.41f
        val ry = h * 0.30f * openness.value.coerceIn(0.08f, 1.1f)
        val strokeW = w * 0.088f

        val eyePath = Path().apply {
            moveTo(cx - rx, cy)
            quadraticTo(cx, cy - ry * 1.85f, cx + rx, cy)
            quadraticTo(cx, cy + ry * 1.85f, cx - rx, cy)
            close()
        }

        if (selected && openness.value > 0.45f) {
            drawPath(path = eyePath, color = tint.copy(alpha = 0.14f))
        }
        drawPath(
            path = eyePath,
            color = tint,
            style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        if (openness.value > 0.35f) {
            val irisR = w * 0.185f * irisPop.value * openness.value.coerceAtMost(1f)
            if (selected) {
                drawCircle(color = tint, radius = irisR, center = Offset(cx, cy))
                // Sparkle glint dot inside iris
                drawCircle(
                    color = Color.White.copy(alpha = 0.92f),
                    radius = irisR * 0.34f,
                    center = Offset(cx - irisR * 0.32f, cy - irisR * 0.30f)
                )
            } else {
                drawCircle(
                    color = tint,
                    radius = irisR,
                    center = Offset(cx, cy),
                    style = Stroke(width = strokeW * 0.95f)
                )
            }
        }
    }
}

@Composable
private fun AnimatedShowcaseFanIcon(
    selected: Boolean,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val fanProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.52f, stiffness = 360f),
        label = "showcaseFan"
    )

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cardW = w * 0.44f
        val cardH = h * 0.62f
        val pivot = Offset(w * 0.5f, h * 0.80f)
        val topLeft = Offset((w - cardW) * 0.5f, h * 0.18f)
        val cr = CornerRadius(w * 0.10f)
        val stroke = Stroke(width = w * 0.082f, join = StrokeJoin.Round)
        val spreadDeg = 17f * fanProgress + 5f

        // Left fanned card
        rotate(degrees = -spreadDeg, pivot = pivot) {
            drawRoundRect(color = tint.copy(alpha = 0.18f + 0.10f * fanProgress), topLeft = topLeft, size = Size(cardW, cardH), cornerRadius = cr)
            drawRoundRect(color = tint.copy(alpha = 0.72f), topLeft = topLeft, size = Size(cardW, cardH), cornerRadius = cr, style = stroke)
        }
        // Right fanned card
        rotate(degrees = spreadDeg, pivot = pivot) {
            drawRoundRect(color = tint.copy(alpha = 0.18f + 0.10f * fanProgress), topLeft = topLeft, size = Size(cardW, cardH), cornerRadius = cr)
            drawRoundRect(color = tint.copy(alpha = 0.72f), topLeft = topLeft, size = Size(cardW, cardH), cornerRadius = cr, style = stroke)
        }
        // Front hero card
        val liftY = -h * 0.04f * fanProgress
        val frontTopLeft = Offset(topLeft.x, topLeft.y + liftY)
        drawRoundRect(
            color = if (selected) tint else Color.Transparent,
            topLeft = frontTopLeft,
            size = Size(cardW, cardH),
            cornerRadius = cr
        )
        drawRoundRect(color = tint, topLeft = frontTopLeft, size = Size(cardW, cardH), cornerRadius = cr, style = stroke)
        // Tiny swatch dot on front card
        drawCircle(
            color = if (selected) Color.White.copy(alpha = 0.9f) else tint,
            radius = w * 0.07f,
            center = Offset(w * 0.5f, frontTopLeft.y + cardH * 0.42f)
        )
    }
}

@Composable
private fun AnimatedSettingsSlidersIcon(
    selected: Boolean,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val shift by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = 360f),
        label = "settingsSliders"
    )

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val left = w * 0.14f
        val right = w * 0.86f
        val strokeW = w * 0.088f
        val knobR = w * 0.115f

        val rows = listOf(
            Triple(h * 0.24f, 0.28f, 0.72f),
            Triple(h * 0.50f, 0.72f, 0.30f),
            Triple(h * 0.76f, 0.38f, 0.68f)
        )
        rows.forEach { (y, startFrac, endFrac) ->
            val knobX = left + (right - left) * (startFrac + (endFrac - startFrac) * shift)
            drawLine(
                color = tint.copy(alpha = 0.38f),
                start = Offset(left, y),
                end = Offset(right, y),
                strokeWidth = strokeW,
                cap = StrokeCap.Round
            )
            drawLine(
                color = tint,
                start = Offset(left, y),
                end = Offset(knobX, y),
                strokeWidth = strokeW,
                cap = StrokeCap.Round
            )
            drawCircle(color = tint, radius = knobR, center = Offset(knobX, y))
            if (!selected) {
                drawCircle(color = Color.White, radius = knobR * 0.44f, center = Offset(knobX, y))
            }
        }
    }
}

/**
 * Animated Undo / Redo curved arrow with crisp spring whip kick on each trigger.
 */
@Composable
fun StudioAnimatedUndoRedoIcon(
    isRedo: Boolean,
    triggerNonce: Int,
    tint: Color,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    val kick = remember { Animatable(0f) }
    LaunchedEffect(triggerNonce) {
        if (triggerNonce > 0) {
            kick.snapTo(if (isRedo) 30f else -30f)
            kick.animateTo(0f, spring(dampingRatio = 0.46f, stiffness = 420f))
        }
    }

    Canvas(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                rotationZ = kick.value
                scaleX = if (isRedo) -1f else 1f
            }
    ) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.10f
        // Curved undo arc
        val path = Path().apply {
            moveTo(w * 0.24f, h * 0.40f)
            lineTo(w * 0.60f, h * 0.40f)
            cubicTo(w * 0.82f, h * 0.40f, w * 0.84f, h * 0.76f, w * 0.58f, h * 0.76f)
            lineTo(w * 0.34f, h * 0.76f)
        }
        drawPath(path, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Arrowhead pointing left
        val head = Path().apply {
            moveTo(w * 0.40f, h * 0.23f)
            lineTo(w * 0.21f, h * 0.40f)
            lineTo(w * 0.40f, h * 0.57f)
        }
        drawPath(head, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * Animated Export/Share tray with upward-launching arrow bounce on tap.
 */
@Composable
fun StudioAnimatedExportIcon(
    triggerNonce: Int,
    tint: Color,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    val launchY = remember { Animatable(0f) }
    LaunchedEffect(triggerNonce) {
        if (triggerNonce > 0) {
            launchY.animateTo(-0.22f, tween(110, easing = FastOutSlowInEasing))
            launchY.animateTo(0f, spring(dampingRatio = 0.46f, stiffness = 420f))
        }
    }

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f

        // Bottom tray U-shape
        val tray = Path().apply {
            moveTo(w * 0.20f, h * 0.56f)
            lineTo(w * 0.20f, h * 0.80f)
            quadraticTo(w * 0.20f, h * 0.86f, w * 0.26f, h * 0.86f)
            lineTo(w * 0.74f, h * 0.86f)
            quadraticTo(w * 0.80f, h * 0.86f, w * 0.80f, h * 0.80f)
            lineTo(w * 0.80f, h * 0.56f)
        }
        drawPath(tray, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Upward arrow bouncing vertically
        val dy = h * launchY.value
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.64f + dy),
            end = Offset(w * 0.50f, h * 0.18f + dy),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        val head = Path().apply {
            moveTo(w * 0.33f, h * 0.35f + dy)
            lineTo(w * 0.50f, h * 0.17f + dy)
            lineTo(w * 0.67f, h * 0.35f + dy)
        }
        drawPath(head, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * Animated Horizontal Flip icon performing a crisp 180-degree 3D Y-axis flip on each tap.
 */
@Composable
fun StudioAnimatedFlipIcon(
    triggerNonce: Int,
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier
) {
    val rotY by animateFloatAsState(
        targetValue = triggerNonce * 180f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 360f),
        label = "flipRotY"
    )

    Canvas(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                rotationY = rotY
                cameraDistance = 12f * density
            }
    ) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        val dash = PathEffect.dashPathEffect(floatArrayOf(w * 0.12f, w * 0.10f))

        // Center symmetry axis
        drawLine(
            color = tint.copy(alpha = 0.6f),
            start = Offset(w * 0.50f, h * 0.12f),
            end = Offset(w * 0.50f, h * 0.88f),
            strokeWidth = sw * 0.85f,
            cap = StrokeCap.Round,
            pathEffect = dash
        )
        // Left solid wing
        val leftTri = Path().apply {
            moveTo(w * 0.40f, h * 0.24f)
            lineTo(w * 0.14f, h * 0.74f)
            lineTo(w * 0.40f, h * 0.74f)
            close()
        }
        drawPath(leftTri, tint)
        // Right outlined wing
        val rightTri = Path().apply {
            moveTo(w * 0.60f, h * 0.24f)
            lineTo(w * 0.86f, h * 0.74f)
            lineTo(w * 0.60f, h * 0.74f)
            close()
        }
        drawPath(rightTri, tint, style = Stroke(sw, join = StrokeJoin.Round))
    }
}

/**
 * Animated Import photo-sparkle icon (gentle breathing sparkle + spring pop on tap).
 */
@Composable
fun StudioAnimatedImportIcon(
    tint: Color,
    triggerNonce: Int = 0,
    ambientBreath: Boolean = false,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    val pop = remember { Animatable(1f) }
    LaunchedEffect(triggerNonce) {
        if (triggerNonce > 0) {
            pop.snapTo(1.24f)
            pop.animateTo(1f, spring(dampingRatio = 0.48f, stiffness = 420f))
        }
    }
    val infinite = rememberInfiniteTransition(label = "importSparkle")
    val glintScale by infinite.animateFloat(
        initialValue = if (ambientBreath) 0.76f else 1f,
        targetValue = if (ambientBreath) 1.15f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1350, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "importGlint"
    )

    Canvas(
        modifier = modifier
            .size(size)
            .graphicsLayer { scaleX = pop.value; scaleY = pop.value }
    ) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.09f
        val cr = CornerRadius(w * 0.15f)
        // Photo frame
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.22f),
            size = Size(w * 0.68f, h * 0.64f),
            cornerRadius = cr,
            style = Stroke(sw, join = StrokeJoin.Round)
        )
        // Mini eye circle inside frame
        drawCircle(
            color = tint.copy(alpha = 0.25f),
            radius = w * 0.15f,
            center = Offset(w * 0.46f, h * 0.54f)
        )
        drawCircle(
            color = tint,
            radius = w * 0.08f,
            center = Offset(w * 0.46f, h * 0.54f)
        )
        // Plus / 4-point sparkle top-right
        val sx = w * 0.80f
        val sy = h * 0.22f
        val arm = w * 0.13f * glintScale
        drawLine(tint, Offset(sx - arm, sy), Offset(sx + arm, sy), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(tint, Offset(sx, sy - arm), Offset(sx, sy + arm), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

/**
 * Animated Eye-Library folder icon whose lid opens slightly with elastic spring on tap.
 */
@Composable
fun StudioAnimatedLibraryIcon(
    tint: Color,
    triggerNonce: Int = 0,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    val openProgress = remember { Animatable(0f) }
    LaunchedEffect(triggerNonce) {
        if (triggerNonce > 0) {
            openProgress.animateTo(1f, tween(120, easing = FastOutSlowInEasing))
            openProgress.animateTo(0f, spring(dampingRatio = 0.50f, stiffness = 360f))
        }
    }

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.09f
        // Folder back
        val backPath = Path().apply {
            moveTo(w * 0.12f, h * 0.30f)
            lineTo(w * 0.12f, h * 0.24f)
            quadraticTo(w * 0.12f, h * 0.18f, w * 0.18f, h * 0.18f)
            lineTo(w * 0.42f, h * 0.18f)
            lineTo(w * 0.50f, h * 0.28f)
            lineTo(w * 0.82f, h * 0.28f)
            quadraticTo(w * 0.88f, h * 0.28f, w * 0.88f, h * 0.34f)
            lineTo(w * 0.88f, h * 0.78f)
            quadraticTo(w * 0.88f, h * 0.84f, w * 0.82f, h * 0.84f)
            lineTo(w * 0.18f, h * 0.84f)
            quadraticTo(w * 0.12f, h * 0.84f, w * 0.12f, h * 0.78f)
            close()
        }
        drawPath(backPath, tint.copy(alpha = 0.16f))
        drawPath(backPath, tint, style = Stroke(sw, join = StrokeJoin.Round))

        // Peeking eye bead rising inside folder when opened
        val peekLift = -h * 0.10f * openProgress.value
        drawCircle(
            color = tint,
            radius = w * 0.10f,
            center = Offset(w * 0.50f, h * 0.56f + peekLift)
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.9f),
            radius = w * 0.035f,
            center = Offset(w * 0.47f, h * 0.53f + peekLift)
        )
    }
}

/**
 * Bespoke animated vector iris-orbit spinner replacing generic Material CircularProgressIndicator.
 */
@Composable
fun StudioIrisSpinnerLoader(
    color: Color,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "irisLoader")
    val angle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "irisSpin"
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.84f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(820, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "irisPulse"
    )

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val cx = w * 0.5f
        val cy = this.size.height * 0.5f
        val rOuter = w * 0.42f

        // Faint track ring
        drawCircle(
            color = color.copy(alpha = 0.16f),
            radius = rOuter,
            center = Offset(cx, cy),
            style = Stroke(width = 2.6.dp.toPx())
        )

        // Rotating sweep arc
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 115f,
            useCenter = false,
            topLeft = Offset(cx - rOuter, cy - rOuter),
            size = Size(rOuter * 2f, rOuter * 2f),
            style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round)
        )

        // Breathing inner iris circle
        val rInner = w * 0.17f * pulse
        drawCircle(color = color.copy(alpha = 0.26f), radius = rInner * 1.45f, center = Offset(cx, cy))
        drawCircle(color = color, radius = rInner, center = Offset(cx, cy))

        // Orbiting tiny highlight bead
        val rad = (angle + 115f) * PI / 180.0
        val dotX = cx + rOuter * cos(rad).toFloat()
        val dotY = cy + rOuter * sin(rad).toFloat()
        drawCircle(color = color, radius = 3.2.dp.toPx(), center = Offset(dotX, dotY))
    }
}
