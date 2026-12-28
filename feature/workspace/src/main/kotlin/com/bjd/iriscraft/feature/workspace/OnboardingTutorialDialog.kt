package com.bjd.iriscraft.feature.workspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.designsystem.LocalSpotlightRegistry
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import kotlin.math.min
import kotlin.math.roundToInt

private data class SpotlightStepSpec(
    val id: String,
    val targetKeys: List<String>,
    val title: String,
    val description: String,
    val tip: String? = null,
    val isCanvasFocal: Boolean = false,
    val paddingDp: Float = 7f,
    val cornerRadiusDp: Float = 16f
)

private val spotlightSteps = listOf(
    SpotlightStepSpec(
        id = "import",
        targetKeys = listOf("import", "import_empty", "import_fallback"),
        title = "从这里导入眼珠原图或 PSD",
        description = "支持 PNG、JPG 与 CMYK 分层 PSD，整张多眼色板会自动识别拆成独立眼珠。",
        tip = "若分别导入左/右两张单眼原图，请在确认框选「单颗独立」，避免每只眼重复排成一对。",
        paddingDp = 6f,
        cornerRadiusDp = 18f
    ),
    SpotlightStepSpec(
        id = "library",
        targetKeys = listOf("library", "library_empty"),
        title = "常驻眼珠库随时调用",
        description = "常用花色可一键存入眼珠库，以后排版直接从这里导入，不用反复翻相册或找 PSD。",
        paddingDp = 6f,
        cornerRadiusDp = 18f
    ),
    SpotlightStepSpec(
        id = "canvas",
        targetKeys = listOf("canvas"),
        title = "1:1 真实毫米交互画布",
        description = "双指可自由缩放细节；长按任意眼珠拖到目标位置可插队或互换顺序（支持跨页）。",
        tip = "轻点画布上单颗眼珠会弹出「单颗微调」，可直接水平翻转这一颗或打开实时编辑。",
        isCanvasFocal = true,
        paddingDp = 0f,
        cornerRadiusDp = 16f
    ),
    SpotlightStepSpec(
        id = "params",
        targetKeys = listOf("params", "params_dock"),
        title = "毫米尺寸与排版参数",
        description = "纸张规格、眼径尺寸、仅翻右眼、同心眼底垫片与间距都在这里调整，改完实时刷新画布。",
        tip = "点击任意已导入眼珠头像还能打开底部大面板，边看左右眼实时预览边调色与修图。",
        paddingDp = 6f,
        cornerRadiusDp = 20f
    ),
    SpotlightStepSpec(
        id = "export",
        targetKeys = listOf("export"),
        title = "1:1 防缩放打印导出",
        description = "导出多页 PDF 按真实毫米锁定比例不缩放，也支持最高 2400 DPI 高清 PNG 与分层 CMYK PSD。",
        paddingDp = 6f,
        cornerRadiusDp = 16f
    ),
    SpotlightStepSpec(
        id = "tabs",
        targetKeys = listOf("bottom_nav", "more_workshop"),
        title = "试戴室、展示色卡与风格切换",
        description = "随时切到「试戴」看 2.5D 娃头效果、到「色卡」一键出带水印宣传图，或在「设置」切换 4 套布局与主题。",
        paddingDp = 5f,
        cornerRadiusDp = 22f
    )
)

/**
 * Full-screen Spotlight Coachmark Walkthrough.
 * Darkens the screen while cutting a smooth animated glowing hole directly over
 * the live UI target currently being explained, paired with a smart anchored tooltip.
 */
@Composable
fun SpotlightGuideOverlay(
    onDismiss: () -> Unit,
    onFinishAndImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val registry = LocalSpotlightRegistry.current
    val density = LocalDensity.current

    // Keep only steps whose real UI target is currently mounted (fallback to all if none registered yet)
    val activeSteps = remember(registry?.targets?.toMap()) {
        if (registry == null) {
            spotlightSteps
        } else {
            val matched = spotlightSteps.filter { registry.resolveFirst(it.targetKeys) != null }
            if (matched.isNotEmpty()) matched else spotlightSteps
        }
    }

    var stepIndex by remember { mutableIntStateOf(0) }
    val safeIndex = stepIndex.coerceIn(0, (activeSteps.size - 1).coerceAtLeast(0))
    val currentStep = activeSteps[safeIndex]
    val totalSteps = activeSteps.size

    var overlayOriginInRoot by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    overlayOriginInRoot = coords.positionInRoot()
                }
            }
    ) {
        val screenW = with(density) { maxWidth.toPx() }
        val screenH = with(density) { maxHeight.toPx() }

        // Resolve real target bounds relative to this full-screen overlay
        val rawRootRect = registry?.resolveFirst(currentStep.targetKeys)
        val localTargetRect: Rect = remember(rawRootRect, overlayOriginInRoot, currentStep, screenW, screenH) {
            if (rawRootRect != null) {
                val shifted = rawRootRect.translate(-overlayOriginInRoot.x, -overlayOriginInRoot.y)
                if (currentStep.isCanvasFocal) {
                    // Spotlight a clean centered focal frame on the A4 sheet so scrim framing looks sharp
                    val focalW = min(shifted.width * 0.68f, with(density) { 232.dp.toPx() }).coerceAtLeast(120f)
                    val focalH = min(shifted.height * 0.36f, with(density) { 172.dp.toPx() }).coerceAtLeast(110f)
                    val cx = shifted.center.x
                    val cy = shifted.top + shifted.height * 0.42f
                    Rect(
                        left = (cx - focalW * 0.5f).coerceIn(16f, screenW - focalW - 16f),
                        top = (cy - focalH * 0.5f).coerceIn(48f, screenH - focalH - 48f),
                        right = (cx + focalW * 0.5f).coerceIn(16f + focalW, screenW - 16f),
                        bottom = (cy + focalH * 0.5f).coerceIn(48f + focalH, screenH - 48f)
                    )
                } else {
                    val pad = with(density) { currentStep.paddingDp.dp.toPx() }
                    Rect(
                        left = (shifted.left - pad).coerceAtLeast(4f),
                        top = (shifted.top - pad).coerceAtLeast(4f),
                        right = (shifted.right + pad).coerceAtMost(screenW - 4f),
                        bottom = (shifted.bottom + pad).coerceAtMost(screenH - 4f)
                    )
                }
            } else {
                // Safe centered fallback if layout hasn't reported yet
                val fw = with(density) { 180.dp.toPx() }
                val fh = with(density) { 72.dp.toPx() }
                Rect(
                    left = (screenW - fw) * 0.5f,
                    top = screenH * 0.32f,
                    right = (screenW + fw) * 0.5f,
                    bottom = screenH * 0.32f + fh
                )
            }
        }

        // Smooth spring glide of the spotlight beam between targets
        val beamSpec = spring<Float>(dampingRatio = 0.84f, stiffness = 340f)
        val animLeft by animateFloatAsState(localTargetRect.left, beamSpec, label = "spotL")
        val animTop by animateFloatAsState(localTargetRect.top, beamSpec, label = "spotT")
        val animRight by animateFloatAsState(localTargetRect.right, beamSpec, label = "spotR")
        val animBottom by animateFloatAsState(localTargetRect.bottom, beamSpec, label = "spotB")
        val animRadius by animateFloatAsState(
            with(density) { currentStep.cornerRadiusDp.dp.toPx() },
            beamSpec,
            label = "spotCorner"
        )

        // Subtle breathing glow around the spotlight rim
        val infiniteTransition = rememberInfiniteTransition(label = "spotlightPulse")
        val pulseAlpha by infiniteTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulseAlpha"
        )
        val pulseExpandPx by infiniteTransition.animateFloat(
            initialValue = 1.5f,
            targetValue = 5.5f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulseExpand"
        )

        val currentRect = Rect(animLeft, animTop, animRight, animBottom)

        // Full-screen scrim with real BlendMode.Clear cutout + breathing highlight halo
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .pointerInput(safeIndex, totalSteps, currentRect) {
                    detectTapGestures { tapOffset ->
                        // Tapping inside the lit spotlight target advances cleanly to next step
                        if (currentRect.contains(tapOffset)) {
                            if (safeIndex < totalSteps - 1) {
                                stepIndex = safeIndex + 1
                            } else {
                                onDismiss()
                            }
                        }
                    }
                }
        ) {
            // 1. Deep translucent darkroom scrim
            drawRect(color = Color(0xFF070A10).copy(alpha = 0.74f))

            val holeW = (animRight - animLeft).coerceAtLeast(4f)
            val holeH = (animBottom - animTop).coerceAtLeast(4f)
            val maxR = min(holeW, holeH) * 0.5f
            val r = animRadius.coerceAtMost(maxR)

            // 2. Cut out real glowing hole onto the live UI element underneath
            drawRoundRect(
                color = Color.Transparent,
                topLeft = Offset(animLeft, animTop),
                size = Size(holeW, holeH),
                cornerRadius = CornerRadius(r, r),
                blendMode = BlendMode.Clear
            )

            // 3. Soft breathing outer glow ring
            val haloExpand = pulseExpandPx.dp.toPx()
            drawRoundRect(
                color = palette.primary.copy(alpha = pulseAlpha * 0.34f),
                topLeft = Offset(animLeft - haloExpand, animTop - haloExpand),
                size = Size(holeW + haloExpand * 2f, holeH + haloExpand * 2f),
                cornerRadius = CornerRadius(r + haloExpand, r + haloExpand),
                style = Stroke(width = 2.5.dp.toPx())
            )

            // 4. Crisp inner spotlight rim
            drawRoundRect(
                color = Color.White.copy(alpha = 0.92f),
                topLeft = Offset(animLeft, animTop),
                size = Size(holeW, holeH),
                cornerRadius = CornerRadius(r, r),
                style = Stroke(width = 1.6.dp.toPx())
            )
        }

        // Smart anchored tooltip placement (auto above or below the lit spotlight hole)
        val placeBelow = localTargetRect.center.y < screenH * 0.52f
        val sideMarginPx = with(density) { 16.dp.toPx() }
        val maxCardWidthPx = with(density) { 356.dp.toPx() }
        val cardWidthPx = min(screenW - sideMarginPx * 2f, maxCardWidthPx)
        val cardLeftPx = (localTargetRect.center.x - cardWidthPx * 0.5f)
            .coerceIn(sideMarginPx, (screenW - cardWidthPx - sideMarginPx).coerceAtLeast(sideMarginPx))

        val arrowHeightDp = 9.dp
        val arrowGapPx = with(density) { 10.dp.toPx() }
        val arrowCenterXInCardPx = (localTargetRect.center.x - cardLeftPx)
            .coerceIn(with(density) { 26.dp.toPx() }, (cardWidthPx - with(density) { 26.dp.toPx() }).coerceAtLeast(26f))

        var measuredCardHeightPx by remember(density) {
            mutableIntStateOf(with(density) { 205.dp.toPx().roundToInt() })
        }
        val targetCardTopPx = if (placeBelow) {
            (localTargetRect.bottom + arrowGapPx)
                .coerceAtMost((screenH - measuredCardHeightPx - with(density) { 28.dp.toPx() }).coerceAtLeast(24f))
        } else {
            (localTargetRect.top - arrowGapPx - measuredCardHeightPx)
                .coerceAtLeast(with(density) { 36.dp.toPx() })
        }

        val animCardLeft by animateFloatAsState(cardLeftPx, beamSpec, label = "cardL")
        val animCardTop by animateFloatAsState(targetCardTopPx, beamSpec, label = "cardT")

        Column(
            modifier = Modifier
                .width(with(density) { cardWidthPx.toDp() })
                .offset { IntOffset(animCardLeft.roundToInt(), animCardTop.roundToInt()) }
                .onGloballyPositioned { coords ->
                    if (coords.size.height > 0) {
                        measuredCardHeightPx = coords.size.height
                    }
                }
        ) {
            if (placeBelow) {
                SpotlightPointerTriangle(
                    pointingUp = true,
                    centerXPx = arrowCenterXInCardPx,
                    fillColor = palette.cardBackground,
                    strokeColor = palette.divider,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(arrowHeightDp)
                )
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.cardBackground,
                shadowElevation = 14.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.6.dp, palette.divider, RoundedCornerShape(18.dp))
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Header: step counter + segmented pills + skip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "${safeIndex + 1} / $totalSteps",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            color = palette.primary
                        )
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            for (i in 0 until totalSteps) {
                                val pillW by animateDpAsState(
                                    targetValue = if (i == safeIndex) 20.dp else 7.dp,
                                    animationSpec = tween(200),
                                    label = "spotStepDot"
                                )
                                Box(
                                    modifier = Modifier
                                        .width(pillW)
                                        .height(4.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                i == safeIndex -> palette.primary
                                                i < safeIndex -> palette.primary.copy(alpha = 0.4f)
                                                else -> palette.divider
                                            }
                                        )
                                )
                            }
                        }
                        TextButton(onClick = onDismiss) {
                            Text("跳过", fontSize = 12.sp, color = palette.textSecondary)
                        }
                    }

                    AnimatedContent(
                        targetState = safeIndex,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(130)) },
                        label = "spotlightCopy"
                    ) { idx ->
                        val step = activeSteps[idx]
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(
                                text = step.title,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                            Text(
                                text = step.description,
                                fontSize = 12.5.sp,
                                color = palette.textPrimary.copy(alpha = 0.86f),
                                lineHeight = 18.sp
                            )
                            if (!step.tip.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = palette.surfaceElevated.copy(alpha = 0.85f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(0.5.dp, palette.divider, RoundedCornerShape(10.dp))
                                ) {
                                    Text(
                                        text = step.tip,
                                        fontSize = 11.5.sp,
                                        color = palette.textSecondary,
                                        lineHeight = 16.5.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = palette.divider)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (safeIndex > 0) {
                            TextButton(onClick = { stepIndex = safeIndex - 1 }) {
                                Text("上一步", fontSize = 12.5.sp, color = palette.textSecondary)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (safeIndex < totalSteps - 1) {
                            StudioPrimaryButton(
                                text = "下一步",
                                onClick = { stepIndex = safeIndex + 1 }
                            )
                        } else {
                            TextButton(onClick = onDismiss) {
                                Text("完成", fontSize = 12.5.sp, color = palette.textSecondary)
                            }
                            StudioPrimaryButton(
                                text = "导入眼珠",
                                onClick = onFinishAndImport
                            )
                        }
                    }
                }
            }

            if (!placeBelow) {
                SpotlightPointerTriangle(
                    pointingUp = false,
                    centerXPx = arrowCenterXInCardPx,
                    fillColor = palette.cardBackground,
                    strokeColor = palette.divider,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(arrowHeightDp)
                )
            }
        }
    }
}

@Composable
private fun SpotlightPointerTriangle(
    pointingUp: Boolean,
    centerXPx: Float,
    fillColor: Color,
    strokeColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val halfBase = 8.dp.toPx()
        val tipY = if (pointingUp) 0f else size.height
        val baseY = if (pointingUp) size.height else 0f
        val path = Path().apply {
            moveTo(centerXPx - halfBase, baseY)
            lineTo(centerXPx, tipY)
            lineTo(centerXPx + halfBase, baseY)
            close()
        }
        drawPath(path = path, color = fillColor)
        drawLine(
            color = strokeColor,
            start = Offset(centerXPx - halfBase, baseY),
            end = Offset(centerXPx, tipY),
            strokeWidth = 0.8.dp.toPx()
        )
        drawLine(
            color = strokeColor,
            start = Offset(centerXPx, tipY),
            end = Offset(centerXPx + halfBase, baseY),
            strokeWidth = 0.8.dp.toPx()
        )
    }
}
