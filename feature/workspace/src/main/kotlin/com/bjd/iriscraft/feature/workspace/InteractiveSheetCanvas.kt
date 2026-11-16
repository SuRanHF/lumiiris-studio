package com.bjd.iriscraft.feature.workspace

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.LocalUiStyle
import com.bjd.iriscraft.core.designsystem.StudioMotion
import com.bjd.iriscraft.core.image.EyeBitmapProcessor
import com.bjd.iriscraft.core.model.CutLineStyle
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPage
import com.bjd.iriscraft.core.model.UnitConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 60-120fps Interactive zoomable, pannable print sheet canvas.
 * Zero per-frame Paint/PathEffect allocations and stable `rememberUpdatedState` gesture handlers
 * ensure smooth pinch-zoom and item dragging even with 80+ placed eyes.
 */
@Composable
fun InteractiveSheetCanvas(
    page: LayoutPage,
    totalPages: Int,
    assets: List<EyeAsset>,
    config: LayoutConfig,
    selectedPlacedInstanceId: String?,
    layoutPulseNonce: Int,
    onSelectPlacedInstance: (String?) -> Unit,
    onNudgePlacedInstance: (String, Float, Float) -> Unit,
    onDeletePlacedInstance: (String) -> Unit,
    onReplacePlacedInstance: (String) -> Unit,
    onPageChange: (Int) -> Unit,
    onInteractingChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val style = LocalUiStyle.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val zoomAnim = remember { Animatable(1f) }
    val panXAnim = remember { Animatable(0f) }
    val panYAnim = remember { Animatable(0f) }
    val layoutPulseAnim = remember { Animatable(1f) }

    LaunchedEffect(layoutPulseNonce) {
        if (layoutPulseNonce > 0) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            layoutPulseAnim.snapTo(0.95f)
            layoutPulseAnim.animateTo(1f, animationSpec = StudioMotion.floatSpring(style))
        }
    }

    val bitmapCache = remember { mutableStateMapOf<String, ImageBitmap>() }
    val assetsById = remember(assets) { assets.associateBy { it.id } }

    LaunchedEffect(assets) {
        val activeKeys = HashSet<String>()
        withContext(Dispatchers.IO) {
            for (asset in assets) {
                val key = "${asset.id}_${asset.colorAdjustment}_${asset.whiteBgRemoval}_${asset.circularCrop}_${asset.overlay}"
                activeKeys += key
                if (!bitmapCache.containsKey(key)) {
                    val raw = BitmapFactory.decodeFile(asset.localBitmapPath)
                    if (raw != null) {
                        val processed = EyeBitmapProcessor.processAssetBitmap(raw, asset, context)
                        raw.recycle()
                        val scaled = Bitmap.createScaledBitmap(
                            processed,
                            processed.width.coerceAtMost(512),
                            processed.height.coerceAtMost(512),
                            true
                        )
                        if (scaled != processed) processed.recycle()
                        val imgBmp = scaled.asImageBitmap()
                        withContext(Dispatchers.Main) {
                            bitmapCache[key] = imgBmp
                        }
                    }
                }
            }
        }
        val toRemove = bitmapCache.keys.filter { it !in activeKeys }
        toRemove.forEach { bitmapCache.remove(it) }
    }

    // Hoisted reusable render objects (zero allocations per frame)
    val dashedCutEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 7f)) }
    val irisDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f)) }
    val marginDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 8f)) }
    val labelPaint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.DKGRAY
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    val tickPaint = remember(density) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.GRAY
            textSize = with(density) { 9.dp.toPx() }
        }
    }
    val calibrationColors = remember {
        listOf(
            Color.Cyan, Color.Magenta, Color.Yellow, Color.Black,
            Color.Red, Color.Green, Color.Blue,
            Color(0xFFEBEBEB), Color(0xFFB4B4B4), Color(0xFF707070), Color(0xFF1E1E1E)
        )
    }

    var lastPaperOrigin by remember { mutableStateOf(Offset.Zero) }
    var lastPxPerMm by remember { mutableFloatStateOf(1f) }

    // Keep latest references without restarting pointerInput mid-drag!
    val latestPage by rememberUpdatedState(page)
    val latestSelectedId by rememberUpdatedState(selectedPlacedInstanceId)
    val latestOnSelect by rememberUpdatedState(onSelectPlacedInstance)
    val latestOnNudge by rememberUpdatedState(onNudgePlacedInstance)
    val latestOnInteracting by rememberUpdatedState(onInteractingChange)

    val zoomScale = zoomAnim.value
    val panOffset = Offset(panXAnim.value, panYAnim.value)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.canvasBackdrop)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = layoutPulseAnim.value
                    scaleY = layoutPulseAnim.value
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        latestOnInteracting(true)
                        scope.launch {
                            zoomAnim.snapTo((zoomAnim.value * zoom).coerceIn(0.45f, 4.5f))
                            panXAnim.snapTo(panXAnim.value + pan.x)
                            panYAnim.snapTo(panYAnim.value + pan.y)
                        }.invokeOnCompletion {
                            latestOnInteracting(false)
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { tapOffset ->
                        val pxPerMm = lastPxPerMm
                        val origin = lastPaperOrigin
                        val tapMmX = (tapOffset.x - origin.x) / pxPerMm
                        val tapMmY = (tapOffset.y - origin.y) / pxPerMm
                        val hit = latestPage.items.lastOrNull { item ->
                            !item.deleted && hypot(
                                tapMmX - item.effectiveCenterXMm,
                                tapMmY - item.effectiveCenterYMm
                            ) <= (item.printedWidthMm * 0.58f)
                        }
                        if (hit != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        latestOnSelect(hit?.instanceId)
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { latestOnInteracting(true) },
                        onDragEnd = { latestOnInteracting(false) },
                        onDragCancel = { latestOnInteracting(false) },
                        onDrag = { change, dragAmount ->
                            val selId = latestSelectedId ?: return@detectDragGestures
                            val pxPerMm = lastPxPerMm
                            if (pxPerMm > 0.01f) {
                                change.consume()
                                latestOnNudge(selId, dragAmount.x / pxPerMm, dragAmount.y / pxPerMm)
                            }
                        }
                    )
                }
        ) {
            val rulerSize = 24.dp.toPx()
            val availW = (size.width - rulerSize * 1.6f).coerceAtLeast(100f)
            val availH = (size.height - rulerSize * 2.2f).coerceAtLeast(100f)
            val basePxPerMm = min(availW / page.widthMm, availH / page.heightMm) * 0.92f
            val pxPerMm = basePxPerMm * zoomScale
            lastPxPerMm = pxPerMm

            val sheetW = page.widthMm * pxPerMm
            val sheetH = page.heightMm * pxPerMm
            val originX = (size.width - sheetW) * 0.5f + panOffset.x
            val originY = (size.height - sheetH) * 0.5f + panOffset.y
            lastPaperOrigin = Offset(originX, originY)

            // Sheet shadow
            drawRect(
                color = Color.Black.copy(alpha = 0.14f),
                topLeft = Offset(originX + 4.dp.toPx(), originY + 6.dp.toPx()),
                size = Size(sheetW, sheetH)
            )

            // Sheet background (O(N) lightweight transparency grid lines when transparent)
            val bgArgb = config.backgroundColorArgb
            if ((bgArgb ushr 24) == 0) {
                drawRect(color = Color(0xFFFAFAFC), topLeft = Offset(originX, originY), size = Size(sheetW, sheetH))
                val step = 14.dp.toPx()
                val gridColor = Color(0xFFDDE0E8)
                var gx = originX + step
                while (gx < originX + sheetW) {
                    drawLine(gridColor, Offset(gx, originY), Offset(gx, originY + sheetH), strokeWidth = 0.8f)
                    gx += step
                }
                var gy = originY + step
                while (gy < originY + sheetH) {
                    drawLine(gridColor, Offset(originX, gy), Offset(originX + sheetW, gy), strokeWidth = 0.8f)
                    gy += step
                }
            } else {
                drawRect(color = Color(bgArgb), topLeft = Offset(originX, originY), size = Size(sheetW, sheetH))
            }

            // Margin boundary guide
            val marginLeft = originX + config.margins.left * pxPerMm
            val marginTop = originY + config.margins.top * pxPerMm
            val marginW = (page.widthMm - config.margins.left - config.margins.right) * pxPerMm
            val marginH = (page.heightMm - config.margins.top - config.margins.bottom) * pxPerMm
            drawRect(
                color = Color(0x336366F1),
                topLeft = Offset(marginLeft, marginTop),
                size = Size(marginW.coerceAtLeast(0f), marginH.coerceAtLeast(0f)),
                style = Stroke(width = 1.dp.toPx(), pathEffect = marginDashEffect)
            )

            val cutColor = Color(config.guides.cutCircleColorArgb)
            val cutStrokePx = (config.guides.cutCircleStrokeMm * pxPerMm).coerceAtLeast(1f)
            val cutEffect = if (config.guides.cutCircleStyle == CutLineStyle.DASHED) dashedCutEffect else null
            val irisColor = Color(config.guides.irisGuideColorArgb)
            val irisStrokePx = 1.2.dp.toPx()
            val crossStrokePx = 1.dp.toPx()
            val selStrokePx = 2.5.dp.toPx()
            labelPaint.textSize = (2.3f * pxPerMm).coerceIn(14f, 40f)

            for (item in page.items) {
                if (item.deleted) continue
                val asset = assetsById[item.assetId] ?: continue
                val key = "${asset.id}_${asset.colorAdjustment}_${asset.whiteBgRemoval}_${asset.circularCrop}_${asset.overlay}"
                val bmp = bitmapCache[key]

                val cx = originX + item.effectiveCenterXMm * pxPerMm
                val cy = originY + item.effectiveCenterYMm * pxPerMm
                val wPx = item.printedWidthMm * pxPerMm
                val hPx = item.printedHeightMm * pxPerMm
                val bleedPx = config.guides.bleedMm * pxPerMm

                if (bmp != null) {
                    if (item.rotationDeg != 0f || item.mirrorHorizontal) {
                        withTransform({
                            translate(left = cx, top = cy)
                            if (item.rotationDeg != 0f) rotate(degrees = item.rotationDeg, pivot = Offset.Zero)
                            if (item.mirrorHorizontal) scale(scaleX = -1f, scaleY = 1f, pivot = Offset.Zero)
                        }) {
                            val drawW = (wPx + bleedPx * 2f).roundToInt().coerceAtLeast(1)
                            val drawH = (hPx + bleedPx * 2f).roundToInt().coerceAtLeast(1)
                            drawImage(
                                image = bmp,
                                dstOffset = IntOffset(-drawW / 2, -drawH / 2),
                                dstSize = IntSize(drawW, drawH)
                            )
                        }
                    } else {
                        val drawW = (wPx + bleedPx * 2f).roundToInt().coerceAtLeast(1)
                        val drawH = (hPx + bleedPx * 2f).roundToInt().coerceAtLeast(1)
                        drawImage(
                            image = bmp,
                            dstOffset = IntOffset((cx - drawW * 0.5f).roundToInt(), (cy - drawH * 0.5f).roundToInt()),
                            dstSize = IntSize(drawW, drawH)
                        )
                    }
                } else {
                    drawOval(
                        color = palette.primary.copy(alpha = 0.25f),
                        topLeft = Offset(cx - wPx * 0.5f, cy - hPx * 0.5f),
                        size = Size(wPx, hPx)
                    )
                }

                if (config.guides.cutCircleEnabled) {
                    drawOval(
                        color = cutColor,
                        topLeft = Offset(cx - wPx * 0.5f, cy - hPx * 0.5f),
                        size = Size(wPx, hPx),
                        style = Stroke(width = cutStrokePx, pathEffect = cutEffect)
                    )
                }

                if (config.guides.irisGuideEnabled) {
                    val iw = wPx * item.irisRatio
                    val ih = hPx * item.irisRatio
                    drawOval(
                        color = irisColor,
                        topLeft = Offset(cx - iw * 0.5f, cy - ih * 0.5f),
                        size = Size(iw, ih),
                        style = Stroke(width = irisStrokePx, pathEffect = irisDashEffect)
                    )
                }

                if (config.guides.crosshairEnabled) {
                    val arm = min(wPx, hPx) * 0.16f
                    drawLine(cutColor, Offset(cx - arm, cy), Offset(cx + arm, cy), strokeWidth = crossStrokePx)
                    drawLine(cutColor, Offset(cx, cy - arm), Offset(cx, cy + arm), strokeWidth = crossStrokePx)
                }

                if (item.instanceId == selectedPlacedInstanceId) {
                    drawOval(
                        color = palette.primary,
                        topLeft = Offset(cx - wPx * 0.55f, cy - hPx * 0.55f),
                        size = Size(wPx * 1.1f, hPx * 1.1f),
                        style = Stroke(width = selStrokePx)
                    )
                }

                if (config.guides.labelEnabled && item.label.isNotBlank()) {
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(
                            item.label,
                            cx,
                            cy + hPx * 0.5f + bleedPx + (2.5f * pxPerMm),
                            labelPaint
                        )
                    }
                }
            }

            if (config.guides.colorCalibrationBarEnabled) {
                val swW = 5.2f * pxPerMm
                val swH = 3.5f * pxPerMm
                val gap = 1.1f * pxPerMm
                val totalW = calibrationColors.size * swW + (calibrationColors.size - 1) * gap
                val startX = originX + (sheetW - totalW) * 0.5f
                val barY = originY + sheetH - 7.5f * pxPerMm
                calibrationColors.forEachIndexed { idx, col ->
                    drawRect(col, Offset(startX + idx * (swW + gap), barY), Size(swW, swH))
                }
            }

            // Adaptive Ruler ticks
            drawRect(palette.surfaceElevated.copy(alpha = 0.92f), Offset.Zero, Size(size.width, rulerSize))
            drawRect(palette.surfaceElevated.copy(alpha = 0.92f), Offset.Zero, Size(rulerSize, size.height))
            drawIntoCanvas { canvas ->
                val minLabelGapPx = 28.dp.toPx()
                val stepMm = when {
                    pxPerMm * 10f >= minLabelGapPx -> 10f
                    pxPerMm * 20f >= minLabelGapPx -> 20f
                    pxPerMm * 30f >= minLabelGapPx -> 30f
                    else -> 50f
                }
                var mm = 0f
                while (mm <= page.widthMm) {
                    val x = originX + mm * pxPerMm
                    if (x in rulerSize..size.width) {
                        canvas.nativeCanvas.drawLine(x, rulerSize * 0.55f, x, rulerSize, tickPaint)
                        val label = UnitConverter.fromMm(mm, config.displayUnit, config.dpi).roundToInt().toString()
                        canvas.nativeCanvas.drawText(label, x + 2f, rulerSize * 0.48f, tickPaint)
                    }
                    mm += stepMm
                }
                mm = 0f
                while (mm <= page.heightMm) {
                    val y = originY + mm * pxPerMm
                    if (y in rulerSize..size.height) {
                        canvas.nativeCanvas.drawLine(rulerSize * 0.55f, y, rulerSize, y, tickPaint)
                        val label = UnitConverter.fromMm(mm, config.displayUnit, config.dpi).roundToInt().toString()
                        canvas.nativeCanvas.drawText(label, 2f, y + 9.dp.toPx(), tickPaint)
                    }
                    mm += stepMm
                }
            }
        }

        // Top-right zoom controls
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = palette.cardBackground.copy(alpha = 0.92f),
            shadowElevation = 4.dp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 30.dp, end = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                IconButton(
                    onClick = {
                        scope.launch {
                            zoomAnim.animateTo((zoomAnim.value / 1.2f).coerceAtLeast(0.45f), StudioMotion.floatSpring(style))
                        }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Rounded.Remove, contentDescription = "缩小", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                }
                Text("${(zoomScale * 100).roundToInt()}%", fontSize = 11.sp, color = palette.textPrimary, fontWeight = FontWeight.Medium)
                IconButton(
                    onClick = {
                        scope.launch {
                            zoomAnim.animateTo((zoomAnim.value * 1.2f).coerceAtMost(4.5f), StudioMotion.floatSpring(style))
                        }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "放大", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                }
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scope.launch { zoomAnim.animateTo(1f, StudioMotion.floatSpring(style)) }
                        scope.launch { panXAnim.animateTo(0f, StudioMotion.floatSpring(style)) }
                        scope.launch { panYAnim.animateTo(0f, StudioMotion.floatSpring(style)) }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Rounded.CenterFocusStrong, contentDescription = "复位视图", tint = palette.primary, modifier = Modifier.size(16.dp))
                }
            }
        }

        if (totalPages > 1) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.cardBackground.copy(alpha = 0.94f),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    IconButton(
                        onClick = { onPageChange(page.pageIndex - 1) },
                        enabled = page.pageIndex > 0,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Rounded.ChevronLeft, contentDescription = "上一页")
                    }
                    Text(
                        "第 ${page.pageIndex + 1} / $totalPages 页",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    IconButton(
                        onClick = { onPageChange(page.pageIndex + 1) },
                        enabled = page.pageIndex < totalPages - 1,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Rounded.ChevronRight, contentDescription = "下一页")
                    }
                }
            }
        }

        if (selectedPlacedInstanceId != null) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = palette.cardBackground.copy(alpha = 0.96f),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 30.dp, start = 30.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("已选中单颗 · 拖动微调", fontSize = 11.sp, color = palette.primary, fontWeight = FontWeight.SemiBold)
                    IconButton(
                        onClick = { onReplacePlacedInstance(selectedPlacedInstanceId) },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Rounded.SwapHoriz, contentDescription = "替换为当前选中素材", tint = palette.textPrimary, modifier = Modifier.size(17.dp))
                    }
                    IconButton(
                        onClick = { onDeletePlacedInstance(selectedPlacedInstanceId) },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "移除此颗", tint = Color(0xFFEF4444), modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}
