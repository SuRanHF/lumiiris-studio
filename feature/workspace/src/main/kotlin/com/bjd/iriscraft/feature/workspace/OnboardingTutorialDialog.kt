package com.bjd.iriscraft.feature.workspace

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton

private data class OnboardingStepSpec(
    val title: String,
    val description: String,
    val tip: String
)

private val onboardingSteps = listOf(
    OnboardingStepSpec(
        title = "导入眼珠与多眼自动拆图",
        description = "支持 PNG、JPG 与 CMYK 分层 PSD。整张多眼色板会自动识别并拆成独立眼珠。",
        tip = "若分别导入左右两张单眼原图，请在导入确认框选择「单颗独立」，避免每张图重复排成一对。"
    ),
    OnboardingStepSpec(
        title = "毫米尺寸与单款实时修图",
        description = "内置 8mm–22mm 娃眼尺寸与 1:1 原图 DPI 还原。轻点眼珠即可边看预览边调参数。",
        tip = "可在编辑弹窗中开启「仅翻右眼」、左右整体翻转、同心眼底垫片，或将成对素材拆成两颗单眼。"
    ),
    OnboardingStepSpec(
        title = "画布长按拖序与单颗翻转",
        description = "在纸张画布上长按任意眼珠，拖到目标位置即可插队或互换顺序，支持跨页拖拽。",
        tip = "单击画布上的任意一颗眼珠会弹出「单颗微调」条，可直接水平翻转这一颗、替换或打开编辑。"
    ),
    OnboardingStepSpec(
        title = "1:1 防缩放导出与试戴色卡",
        description = "导出打印 PDF 按真实毫米锁定尺寸不缩放，同时支持 2400 DPI 高清 PNG 与分层 CMYK PSD。",
        tip = "底栏可随时切到「试戴」查看 2.5D 娃头配戴效果，或到「色卡」一键生成带水印的展示图。"
    )
)

@Composable
fun OnboardingTutorialDialog(
    onDismiss: () -> Unit,
    onFinishAndImport: () -> Unit
) {
    val palette = LocalStudioPalette.current
    var stepIndex by remember { mutableIntStateOf(0) }
    val totalSteps = onboardingSteps.size

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.cardBackground,
            shadowElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 420.dp)
                .border(0.5.dp, palette.divider, RoundedCornerShape(22.dp))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header: step counter + segmented progress pills + skip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${stepIndex + 1} / $totalSteps",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        color = palette.primary
                    )
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        for (i in 0 until totalSteps) {
                            val pillWidth by animateDpAsState(
                                targetValue = if (i == stepIndex) 26.dp else 10.dp,
                                animationSpec = tween(220),
                                label = "onboardingStepPill"
                            )
                            val pillColor = when {
                                i == stepIndex -> palette.primary
                                i < stepIndex -> palette.primary.copy(alpha = 0.42f)
                                else -> palette.divider
                            }
                            Box(
                                modifier = Modifier
                                    .width(pillWidth)
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(pillColor)
                            )
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("跳过", fontSize = 12.5.sp, color = palette.textSecondary)
                    }
                }

                // Animated visual + text content
                AnimatedContent(
                    targetState = stepIndex,
                    transitionSpec = {
                        val forward = targetState >= initialState
                        val slideIn = slideInHorizontally(tween(220)) { w -> if (forward) w / 4 else -w / 4 }
                        val slideOut = slideOutHorizontally(tween(180)) { w -> if (forward) -w / 4 else w / 4 }
                        (slideIn + fadeIn(tween(220))) togetherWith (slideOut + fadeOut(tween(160)))
                    },
                    label = "onboardingStepContent"
                ) { current ->
                    val spec = onboardingSteps[current]
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OnboardingStepIllustration(
                            step = current,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(168.dp)
                        )

                        Text(
                            text = spec.title,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )

                        Text(
                            text = spec.description,
                            fontSize = 13.sp,
                            color = palette.textPrimary.copy(alpha = 0.88f),
                            lineHeight = 19.sp
                        )

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.surfaceElevated.copy(alpha = 0.85f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(0.5.dp, palette.divider, RoundedCornerShape(10.dp))
                        ) {
                            Text(
                                text = spec.tip,
                                fontSize = 12.sp,
                                color = palette.textSecondary,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(thickness = 0.5.dp, color = palette.divider)

                // Footer navigation
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (stepIndex > 0) {
                        TextButton(onClick = { stepIndex-- }) {
                            Text("上一步", color = palette.textSecondary)
                        }
                    } else {
                        TextButton(onClick = onDismiss) {
                            Text("先自己看看", color = palette.textSecondary)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (stepIndex < totalSteps - 1) {
                        StudioPrimaryButton(
                            text = "下一步",
                            onClick = { stepIndex++ }
                        )
                    } else {
                        TextButton(onClick = onDismiss) {
                            Text("进入画布", color = palette.textSecondary)
                        }
                        StudioPrimaryButton(
                            text = "导入眼珠",
                            onClick = onFinishAndImport
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingStepIllustration(
    step: Int,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val primary = palette.primary
    val secondary = Color(0xFF7C3AED)
    val surface = palette.surfaceElevated
    val card = palette.cardBackground
    val stroke = palette.divider
    val ink = palette.textPrimary
    val muted = palette.textSecondary

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(surface.copy(alpha = 0.72f))
            .border(0.5.dp, stroke, RoundedCornerShape(14.dp))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)

            when (step) {
                0 -> {
                    // Multi-eye sheet splitting into single/paired circles
                    val sheetW = w * 0.34f
                    val sheetH = h * 0.68f
                    val sx = w * 0.10f
                    val sy = (h - sheetH) * 0.5f
                    drawRoundRect(
                        color = card,
                        topLeft = Offset(sx, sy),
                        size = Size(sheetW, sheetH),
                        cornerRadius = CornerRadius(10.dp.toPx())
                    )
                    drawRoundRect(
                        color = stroke,
                        topLeft = Offset(sx, sy),
                        size = Size(sheetW, sheetH),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(1.dp.toPx())
                    )
                    val eyeR = (sheetW * 0.16f).coerceAtMost(sheetH * 0.17f)
                    val eyeCols = listOf(0.32f, 0.68f)
                    val eyeRows = listOf(0.34f, 0.68f)
                    val irisColors = listOf(primary, secondary, Color(0xFF0D9488), Color(0xFFD97706))
                    var cIdx = 0
                    for (ry in eyeRows) {
                        for (rx in eyeCols) {
                            val cx = sx + sheetW * rx
                            val cy = sy + sheetH * ry
                            val col = irisColors[cIdx++ % irisColors.size]
                            drawCircle(color = col.copy(alpha = 0.22f), radius = eyeR, center = Offset(cx, cy))
                            drawCircle(color = col, radius = eyeR * 0.55f, center = Offset(cx, cy))
                            drawCircle(color = card, radius = eyeR * 0.16f, center = Offset(cx - eyeR * 0.24f, cy - eyeR * 0.24f))
                            drawRect(
                                color = primary.copy(alpha = 0.7f),
                                topLeft = Offset(cx - eyeR * 1.18f, cy - eyeR * 1.18f),
                                size = Size(eyeR * 2.36f, eyeR * 2.36f),
                                style = Stroke(1.1.dp.toPx(), pathEffect = dash)
                            )
                        }
                    }

                    // Flow connector
                    val ax1 = sx + sheetW + w * 0.05f
                    val ax2 = w * 0.58f
                    val ay = h * 0.5f
                    drawLine(
                        color = primary,
                        start = Offset(ax1, ay),
                        end = Offset(ax2, ay),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = primary,
                        start = Offset(ax2 - 8.dp.toPx(), ay - 6.dp.toPx()),
                        end = Offset(ax2, ay),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = primary,
                        start = Offset(ax2 - 8.dp.toPx(), ay + 6.dp.toPx()),
                        end = Offset(ax2, ay),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )

                    // Right side: Paired unit card (top) & Single unit card (bottom)
                    val rxBox = w * 0.63f
                    val rw = w * 0.28f
                    val rh = h * 0.30f
                    val topY = h * 0.16f
                    val botY = h * 0.54f
                    drawRoundRect(
                        color = card,
                        topLeft = Offset(rxBox, topY),
                        size = Size(rw, rh),
                        cornerRadius = CornerRadius(10.dp.toPx())
                    )
                    drawRoundRect(
                        color = primary,
                        topLeft = Offset(rxBox, topY),
                        size = Size(rw, rh),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(1.3.dp.toPx())
                    )
                    val pr = rh * 0.28f
                    drawCircle(color = primary.copy(alpha = 0.25f), radius = pr, center = Offset(rxBox + rw * 0.35f, topY + rh * 0.5f))
                    drawCircle(color = primary, radius = pr * 0.5f, center = Offset(rxBox + rw * 0.35f, topY + rh * 0.5f))
                    drawCircle(color = primary.copy(alpha = 0.25f), radius = pr, center = Offset(rxBox + rw * 0.65f, topY + rh * 0.5f))
                    drawCircle(color = primary, radius = pr * 0.5f, center = Offset(rxBox + rw * 0.65f, topY + rh * 0.5f))

                    drawRoundRect(
                        color = card,
                        topLeft = Offset(rxBox, botY),
                        size = Size(rw, rh),
                        cornerRadius = CornerRadius(10.dp.toPx())
                    )
                    drawRoundRect(
                        color = stroke,
                        topLeft = Offset(rxBox, botY),
                        size = Size(rw, rh),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(1.dp.toPx())
                    )
                    drawCircle(color = secondary.copy(alpha = 0.25f), radius = pr, center = Offset(rxBox + rw * 0.5f, botY + rh * 0.5f))
                    drawCircle(color = secondary, radius = pr * 0.5f, center = Offset(rxBox + rw * 0.5f, botY + rh * 0.5f))
                }

                1 -> {
                    // Millimeter ruler + symmetric Left/Right mirror eye preview + concentric base
                    val cy = h * 0.50f
                    val rOuter = h * 0.28f
                    val rInner = rOuter * 0.72f
                    val lx = w * 0.33f
                    val rx = w * 0.67f

                    // Symmetry axis
                    drawLine(
                        color = primary.copy(alpha = 0.55f),
                        start = Offset(w * 0.5f, h * 0.14f),
                        end = Offset(w * 0.5f, h * 0.86f),
                        strokeWidth = 1.2.dp.toPx(),
                        pathEffect = dash
                    )

                    // Left eye with concentric eye base
                    drawCircle(color = card, radius = rOuter, center = Offset(lx, cy))
                    drawCircle(color = stroke, radius = rOuter, center = Offset(lx, cy), style = Stroke(1.2.dp.toPx()))
                    drawCircle(color = primary.copy(alpha = 0.22f), radius = rInner, center = Offset(lx, cy))
                    drawCircle(color = primary, radius = rInner * 0.56f, center = Offset(lx, cy))
                    drawCircle(color = card, radius = rInner * 0.18f, center = Offset(lx - rInner * 0.26f, cy - rInner * 0.24f))

                    // Right eye mirrored (highlight flipped horizontally!)
                    drawCircle(color = card, radius = rOuter, center = Offset(rx, cy))
                    drawCircle(color = primary, radius = rOuter, center = Offset(rx, cy), style = Stroke(1.4.dp.toPx()))
                    drawCircle(color = primary.copy(alpha = 0.22f), radius = rInner, center = Offset(rx, cy))
                    drawCircle(color = primary, radius = rInner * 0.56f, center = Offset(rx, cy))
                    drawCircle(color = card, radius = rInner * 0.18f, center = Offset(rx + rInner * 0.26f, cy - rInner * 0.24f))

                    // Bottom millimeter dimension ruler bar
                    val rulerY = h * 0.88f
                    drawLine(
                        color = muted.copy(alpha = 0.65f),
                        start = Offset(lx - rOuter, rulerY),
                        end = Offset(lx + rOuter, rulerY),
                        strokeWidth = 1.2.dp.toPx()
                    )
                    drawLine(
                        color = muted.copy(alpha = 0.65f),
                        start = Offset(lx - rOuter, rulerY - 4.dp.toPx()),
                        end = Offset(lx - rOuter, rulerY + 4.dp.toPx()),
                        strokeWidth = 1.2.dp.toPx()
                    )
                    drawLine(
                        color = muted.copy(alpha = 0.65f),
                        start = Offset(lx + rOuter, rulerY - 4.dp.toPx()),
                        end = Offset(lx + rOuter, rulerY + 4.dp.toPx()),
                        strokeWidth = 1.2.dp.toPx()
                    )
                }

                2 -> {
                    // Mini A4 canvas grid with dragged eye & floating single-eye bar
                    val sheetW = w * 0.64f
                    val sheetH = h * 0.78f
                    val sx = (w - sheetW) * 0.5f
                    val sy = (h - sheetH) * 0.5f
                    drawRoundRect(
                        color = card,
                        topLeft = Offset(sx, sy),
                        size = Size(sheetW, sheetH),
                        cornerRadius = CornerRadius(10.dp.toPx())
                    )
                    drawRoundRect(
                        color = stroke,
                        topLeft = Offset(sx, sy),
                        size = Size(sheetW, sheetH),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(1.dp.toPx())
                    )

                    val cols = 4
                    val rows = 2
                    val cellW = (sheetW - 24.dp.toPx()) / cols
                    val cellH = (sheetH - 28.dp.toPx()) / rows
                    val r = (minOf(cellW, cellH) * 0.34f)
                    for (row in 0 until rows) {
                        for (col in 0 until cols) {
                            val cx = sx + 12.dp.toPx() + cellW * (col + 0.5f)
                            val cy = sy + 18.dp.toPx() + cellH * (row + 0.5f)
                            if (row == 0 && col == 1) {
                                // Drop slot target
                                drawCircle(
                                    color = primary,
                                    radius = r,
                                    center = Offset(cx, cy),
                                    style = Stroke(1.5.dp.toPx(), pathEffect = dash)
                                )
                            } else if (row == 1 && col == 2) {
                                // Selected single eye with highlight ring
                                drawCircle(color = primary.copy(alpha = 0.25f), radius = r, center = Offset(cx, cy))
                                drawCircle(color = primary, radius = r * 0.52f, center = Offset(cx, cy))
                                drawCircle(color = primary, radius = r * 1.25f, center = Offset(cx, cy), style = Stroke(1.5.dp.toPx()))
                            } else {
                                val c = if ((row + col) % 2 == 0) secondary else muted
                                drawCircle(color = c.copy(alpha = 0.22f), radius = r, center = Offset(cx, cy))
                                drawCircle(color = c.copy(alpha = 0.65f), radius = r * 0.5f, center = Offset(cx, cy))
                            }
                        }
                    }

                    // Lifted eye slightly offset with curved motion cue
                    val liftedCx = sx + 12.dp.toPx() + cellW * 1.85f
                    val liftedCy = sy + 18.dp.toPx() + cellH * 0.28f
                    drawCircle(color = primary.copy(alpha = 0.16f), radius = r * 1.35f, center = Offset(liftedCx, liftedCy))
                    drawCircle(color = primary, radius = r * 1.05f, center = Offset(liftedCx, liftedCy))
                    drawCircle(color = card, radius = r * 0.35f, center = Offset(liftedCx, liftedCy))

                    // Mini floating pill bar at top-left of sheet
                    drawRoundRect(
                        color = ink.copy(alpha = 0.9f),
                        topLeft = Offset(sx + 8.dp.toPx(), sy + 6.dp.toPx()),
                        size = Size(72.dp.toPx(), 16.dp.toPx()),
                        cornerRadius = CornerRadius(8.dp.toPx())
                    )
                    for (i in 0..2) {
                        drawCircle(
                            color = card.copy(alpha = 0.85f),
                            radius = 2.5.dp.toPx(),
                            center = Offset(sx + 24.dp.toPx() + i * 18.dp.toPx(), sy + 14.dp.toPx())
                        )
                    }
                }

                else -> {
                    // Export 1:1 Sheet + Try-On head + Showcase grid
                    val cardW = w * 0.25f
                    val cardH = h * 0.64f
                    val gap = w * 0.05f
                    val startX = (w - (cardW * 3 + gap * 2)) * 0.5f
                    val cyTop = (h - cardH) * 0.5f

                    // 1. 1:1 Print PDF/PSD sheet
                    drawRoundRect(
                        color = card,
                        topLeft = Offset(startX, cyTop),
                        size = Size(cardW, cardH),
                        cornerRadius = CornerRadius(10.dp.toPx())
                    )
                    drawRoundRect(
                        color = primary,
                        topLeft = Offset(startX, cyTop),
                        size = Size(cardW, cardH),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(1.3.dp.toPx())
                    )
                    for (r in 0..1) {
                        for (c in 0..1) {
                            drawCircle(
                                color = primary.copy(alpha = 0.7f),
                                radius = cardW * 0.12f,
                                center = Offset(
                                    startX + cardW * (0.33f + c * 0.34f),
                                    cyTop + cardH * (0.35f + r * 0.30f)
                                )
                            )
                        }
                    }

                    // 2. Try-on pair silhouette
                    val x2 = startX + cardW + gap
                    drawRoundRect(
                        color = card,
                        topLeft = Offset(x2, cyTop),
                        size = Size(cardW, cardH),
                        cornerRadius = CornerRadius(10.dp.toPx())
                    )
                    drawRoundRect(
                        color = stroke,
                        topLeft = Offset(x2, cyTop),
                        size = Size(cardW, cardH),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(1.dp.toPx())
                    )
                    val eyeR = cardW * 0.13f
                    drawCircle(color = secondary.copy(alpha = 0.28f), radius = eyeR * 1.4f, center = Offset(x2 + cardW * 0.34f, cyTop + cardH * 0.48f))
                    drawCircle(color = secondary, radius = eyeR * 0.8f, center = Offset(x2 + cardW * 0.34f, cyTop + cardH * 0.48f))
                    drawCircle(color = secondary.copy(alpha = 0.28f), radius = eyeR * 1.4f, center = Offset(x2 + cardW * 0.66f, cyTop + cardH * 0.48f))
                    drawCircle(color = secondary, radius = eyeR * 0.8f, center = Offset(x2 + cardW * 0.66f, cyTop + cardH * 0.48f))

                    // 3. Showcase 3x3 card
                    val x3 = x2 + cardW + gap
                    drawRoundRect(
                        color = card,
                        topLeft = Offset(x3, cyTop),
                        size = Size(cardW, cardH),
                        cornerRadius = CornerRadius(10.dp.toPx())
                    )
                    drawRoundRect(
                        color = stroke,
                        topLeft = Offset(x3, cyTop),
                        size = Size(cardW, cardH),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(1.dp.toPx())
                    )
                    val miniR = cardW * 0.08f
                    for (r in 0..2) {
                        for (c in 0..2) {
                            drawCircle(
                                color = if ((r + c) % 2 == 0) primary.copy(alpha = 0.65f) else secondary.copy(alpha = 0.65f),
                                radius = miniR,
                                center = Offset(
                                    x3 + cardW * (0.24f + c * 0.26f),
                                    cyTop + cardH * (0.28f + r * 0.22f)
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}
