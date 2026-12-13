package com.bjd.iriscraft.feature.workspace

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.LocalUiStyle
import com.bjd.iriscraft.core.designsystem.StudioMotion
import com.bjd.iriscraft.core.image.EyeBitmapProcessor
import com.bjd.iriscraft.core.image.ImageImportHelper
import com.bjd.iriscraft.core.layout.AssetReorderPlanner
import com.bjd.iriscraft.core.layout.CanvasReorderDropAction
import com.bjd.iriscraft.core.model.AppRuntimeDiagnostics
import com.bjd.iriscraft.core.model.CutLineStyle
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeMetrics
import com.bjd.iriscraft.core.model.GroupSplitDirection
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.LayoutPage
import com.bjd.iriscraft.core.model.PlacedEyeItem
import com.bjd.iriscraft.core.model.UnitConverter
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Mutable draw-phase viewport telemetry read by gestures without triggering recomposition. */
@Stable
private class SheetViewportMetrics {
    var basePxPerMm: Float = 1f
    var pxPerMm: Float = 1f
    var originX: Float = 0f
    var originY: Float = 0f
    var width: Float = 0f
    var height: Float = 0f
    var sheetW: Float = 0f
    var sheetH: Float = 0f
}

private data class CanvasDragTargetHit(
    val targetAssetId: String,
    val targetGroupKey: String,
    val targetLabel: String,
    val action: CanvasReorderDropAction,
    val isCrossGroup: Boolean,
    val highlightMinXMm: Float,
    val highlightMaxXMm: Float,
    val highlightMinYMm: Float,
    val highlightMaxYMm: Float,
    val horizontalBeam: Boolean
)

private data class CanvasDragReorderState(
    val sourceAssetId: String,
    val sourceGroupKey: String,
    val sourceBitmapKey: String?,
    val sourceLabel: String,
    val sourceGroupLabel: String,
    val sourceGroupSize: Int,
    val fingerScreen: Offset,
    val targetHit: CanvasDragTargetHit? = null,
    val edgePageDir: Int = 0,
    val edgePageProgress: Float = 0f
)

private data class PlacedUnitBoundsMm(
    val assetId: String,
    val groupKey: String,
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float
) {
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f
    val halfW: Float get() = ((maxX - minX) * 0.5f).coerceAtLeast(1f)
    val halfH: Float get() = ((maxY - minY) * 0.5f).coerceAtLeast(1f)
}

/**
 * 60-120fps Interactive zoomable, pannable print sheet canvas.
 * Zero per-frame Paint/PathEffect allocations and stable `rememberUpdatedState` gesture handlers
 * ensure smooth pinch-zoom, item nudging, and long-press drag-to-reorder even with 80+ placed eyes.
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
    onReorderAssets: (String, String, CanvasReorderDropAction) -> Unit = { _, _, _ -> },
    onInteractingChange: (Boolean) -> Unit = {},
    bottomOverlayPadding: Dp = 12.dp,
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

    LaunchedEffect(page, assets, config.colorMode) {
        val visibleAssetIds = page.items.asSequence()
            .filter { !it.deleted }
            .mapTo(HashSet()) { it.assetId }
        val targetAssets = if (visibleAssetIds.isNotEmpty()) {
            assets.filter { it.id in visibleAssetIds }
        } else {
            assets.take(24)
        }
        val activeKeys = HashSet<String>(assets.size * 2)
        for (asset in assets) {
            activeKeys += "${asset.id}_L_${asset.localBitmapPath}_${asset.colorAdjustment}_${asset.whiteBgRemoval}_${asset.circularCrop}_${asset.overlay}_${config.colorMode}"
            asset.pairedRightBitmapPath?.let { rightPath ->
                activeKeys += "${asset.id}_R_${rightPath}_${asset.colorAdjustment}_${asset.whiteBgRemoval}_${asset.circularCrop}_${asset.overlay}_${config.colorMode}"
            }
        }
        val decodedBatch = LinkedHashMap<String, ImageBitmap>()

        withContext(Dispatchers.IO) {
            for (asset in targetAssets) {
                val sidePairs = buildList {
                    add("L" to asset.localBitmapPath)
                    asset.pairedRightBitmapPath?.let { add("R" to it) }
                }
                for ((sideTag, filePath) in sidePairs) {
                    val key = "${asset.id}_${sideTag}_${filePath}_${asset.colorAdjustment}_${asset.whiteBgRemoval}_${asset.circularCrop}_${asset.overlay}_${config.colorMode}"
                    if (!bitmapCache.containsKey(key)) {
                        val raw = runCatching {
                            ImageImportHelper.decodeFileBounded(filePath, maxDimension = 1024)
                        }.onFailure { err ->
                            AppRuntimeDiagnostics.logWarning("CANVAS_PREVIEW", "缩略图解码失败: ${err.message}")
                        }.getOrNull()
                        if (raw != null) {
                            val processed = EyeBitmapProcessor.processAssetBitmap(raw, asset, context, config.colorMode)
                            raw.recycle()
                            val longest = max(processed.width, processed.height).coerceAtLeast(1)
                            val scaled = if (longest > 1024) {
                                val r = 1024f / longest.toFloat()
                                val sw = (processed.width * r).roundToInt().coerceAtLeast(1)
                                val sh = (processed.height * r).roundToInt().coerceAtLeast(1)
                                Bitmap.createScaledBitmap(processed, sw, sh, true).also {
                                    if (it !== processed) processed.recycle()
                                }
                            } else {
                                processed
                            }
                            decodedBatch[key] = scaled.asImageBitmap()
                            if (decodedBatch.size >= 16) {
                                val chunk = decodedBatch.toMap()
                                decodedBatch.clear()
                                withContext(Dispatchers.Main) {
                                    bitmapCache.putAll(chunk)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (decodedBatch.isNotEmpty()) {
            bitmapCache.putAll(decodedBatch)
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

    val metrics = remember { SheetViewportMetrics() }
    var flingJob by remember { mutableStateOf<Job?>(null) }
    var dragReorderState by remember { mutableStateOf<CanvasDragReorderState?>(null) }

    // Keep latest references without restarting pointerInput mid-drag!
    val latestPage by rememberUpdatedState(page)
    val latestTotalPages by rememberUpdatedState(totalPages)
    val latestAssets by rememberUpdatedState(assets)
    val latestAssetsById by rememberUpdatedState(assetsById)
    val latestConfig by rememberUpdatedState(config)
    val latestSelectedId by rememberUpdatedState(selectedPlacedInstanceId)
    val latestOnSelect by rememberUpdatedState(onSelectPlacedInstance)
    val latestOnNudge by rememberUpdatedState(onNudgePlacedInstance)
    val latestOnPageChange by rememberUpdatedState(onPageChange)
    val latestOnReorderAssets by rememberUpdatedState(onReorderAssets)
    val latestOnInteracting by rememberUpdatedState(onInteractingChange)
    val latestStyle by rememberUpdatedState(style)

    val isDragReordering = dragReorderState != null
    val swapBadgePaint = remember(density) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = with(density) { 12.dp.toPx() }
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }

    fun buildPlacedUnitsForPage(pageNow: LayoutPage, mapById: Map<String, EyeAsset>): List<PlacedUnitBoundsMm> {
        val groupedByPair = LinkedHashMap<String, MutableList<PlacedEyeItem>>()
        val solo = mutableListOf<PlacedEyeItem>()
        for (item in pageNow.items) {
            if (item.deleted) continue
            val pg = item.pairGroupId
            if (!pg.isNullOrBlank()) {
                groupedByPair.getOrPut(pg) { mutableListOf() }.add(item)
            } else {
                solo.add(item)
            }
        }
        val out = ArrayList<PlacedUnitBoundsMm>(groupedByPair.size + solo.size)
        for (pairItems in groupedByPair.values) {
            val first = pairItems.first()
            val asset = mapById[first.assetId] ?: continue
            val gk = AssetReorderPlanner.designGroupKey(asset)
            var minX = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (it in pairItems) {
                minX = min(minX, it.effectiveCenterXMm - it.printedWidthMm * 0.5f)
                maxX = max(maxX, it.effectiveCenterXMm + it.printedWidthMm * 0.5f)
                minY = min(minY, it.effectiveCenterYMm - it.printedHeightMm * 0.5f)
                maxY = max(maxY, it.effectiveCenterYMm + it.printedHeightMm * 0.5f)
            }
            out.add(PlacedUnitBoundsMm(first.assetId, gk, minX, maxX, minY, maxY))
        }
        for (it in solo) {
            val asset = mapById[it.assetId] ?: continue
            val gk = AssetReorderPlanner.designGroupKey(asset)
            out.add(
                PlacedUnitBoundsMm(
                    assetId = it.assetId,
                    groupKey = gk,
                    minX = it.effectiveCenterXMm - it.printedWidthMm * 0.5f,
                    maxX = it.effectiveCenterXMm + it.printedWidthMm * 0.5f,
                    minY = it.effectiveCenterYMm - it.printedHeightMm * 0.5f,
                    maxY = it.effectiveCenterYMm + it.printedHeightMm * 0.5f
                )
            )
        }
        return out
    }

    fun resolveDragTargetHit(
        drag: CanvasDragReorderState,
        fingerScreen: Offset,
        prevHit: CanvasDragTargetHit?
    ): CanvasDragTargetHit? {
        val pxMm = metrics.pxPerMm
        if (pxMm <= 0.01f) return null
        val pageNow = latestPage
        val mapById = latestAssetsById
        val cfgNow = latestConfig
        val fingerMmX = (fingerScreen.x - metrics.originX) / pxMm
        val fingerMmY = (fingerScreen.y - metrics.originY) / pxMm

        val units = buildPlacedUnitsForPage(pageNow, mapById)
        val extraMarginMm = max(3.5f, with(density) { 18.dp.toPx() } / pxMm)
        var bestUnit: PlacedUnitBoundsMm? = null
        var bestDist = Float.POSITIVE_INFINITY
        for (u in units) {
            if (u.assetId == drag.sourceAssetId) continue
            if (fingerMmX < u.minX - extraMarginMm || fingerMmX > u.maxX + extraMarginMm ||
                fingerMmY < u.minY - extraMarginMm || fingerMmY > u.maxY + extraMarginMm
            ) continue
            val d = hypot(fingerMmX - u.centerX, fingerMmY - u.centerY)
            if (d < bestDist) {
                bestDist = d
                bestUnit = u
            }
        }
        val targetUnit = bestUnit ?: return null
        val targetAsset = mapById[targetUnit.assetId] ?: return null
        val isCrossGroup = targetUnit.groupKey != drag.sourceGroupKey
        val minHalfMm = max(4f, with(density) { 14.dp.toPx() } / pxMm)
        val effHalfW = max(targetUnit.halfW, minHalfMm)
        val effHalfH = max(targetUnit.halfH, minHalfMm)
        val relX = (fingerMmX - targetUnit.centerX) / effHalfW
        val relY = (fingerMmY - targetUnit.centerY) / effHalfH

        val sameTargetAsPrev = prevHit != null && prevHit.targetAssetId == targetUnit.assetId
        val swapThreshold = if (sameTargetAsPrev && prevHit.action == CanvasReorderDropAction.SWAP) 0.57f
        else if (sameTargetAsPrev) 0.46f
        else 0.52f

        val isTopBottomCrossGroup = isCrossGroup && cfgNow.groupSplitDirection == GroupSplitDirection.TOP_BOTTOM
        val action = if (isTopBottomCrossGroup) {
            when {
                abs(relY) > swapThreshold && abs(relY) >= abs(relX) ->
                    if (relY < 0f) CanvasReorderDropAction.INSERT_BEFORE else CanvasReorderDropAction.INSERT_AFTER
                abs(relX) > swapThreshold ->
                    if (relX < 0f) CanvasReorderDropAction.INSERT_BEFORE else CanvasReorderDropAction.INSERT_AFTER
                else -> CanvasReorderDropAction.SWAP
            }
        } else {
            when {
                relX < -swapThreshold -> CanvasReorderDropAction.INSERT_BEFORE
                relX > swapThreshold -> CanvasReorderDropAction.INSERT_AFTER
                else -> CanvasReorderDropAction.SWAP
            }
        }

        // Compute highlight bounds: full group band for cross-group drag, or target unit for same-group drag
        var hMinX = targetUnit.minX
        var hMaxX = targetUnit.maxX
        var hMinY = targetUnit.minY
        var hMaxY = targetUnit.maxY
        if (isCrossGroup) {
            val groupUnits = units.filter { it.groupKey == targetUnit.groupKey }
            if (groupUnits.isNotEmpty()) {
                hMinX = groupUnits.minOf { it.minX }
                hMaxX = groupUnits.maxOf { it.maxX }
                hMinY = groupUnits.minOf { it.minY }
                hMaxY = groupUnits.maxOf { it.maxY }
            }
        }

        val targetGroupAssets = latestAssets.filter { AssetReorderPlanner.designGroupKey(it) == targetUnit.groupKey }
        val targetLabel = if (isCrossGroup && (targetGroupAssets.size > 1 || drag.sourceGroupSize > 1)) {
            AssetReorderPlanner.groupDisplayName(targetGroupAssets)
        } else {
            targetAsset.name.ifBlank { targetAsset.code.ifBlank { "眼珠" } }
        }

        return CanvasDragTargetHit(
            targetAssetId = targetUnit.assetId,
            targetGroupKey = targetUnit.groupKey,
            targetLabel = targetLabel,
            action = action,
            isCrossGroup = isCrossGroup,
            highlightMinXMm = hMinX,
            highlightMaxXMm = hMaxX,
            highlightMinYMm = hMinY,
            highlightMaxYMm = hMaxY,
            horizontalBeam = isTopBottomCrossGroup
        )
    }

    // Only the zoom badge text subscribes to rounded integer %, keeping pan/zoom completely draw-phase only.
    val zoomPercent by remember { derivedStateOf { (zoomAnim.value * 100f).roundToInt() } }

    fun clampPanForZoom(rawPanX: Float, rawPanY: Float, targetZoom: Float): Offset {
        val pageNow = latestPage
        val sw = pageNow.widthMm * metrics.basePxPerMm * targetZoom
        val sh = pageNow.heightMm * metrics.basePxPerMm * targetZoom
        val maxX = (sw * 0.55f + metrics.width * 0.35f).coerceAtLeast(160f)
        val maxY = (sh * 0.55f + metrics.height * 0.35f).coerceAtLeast(160f)
        return Offset(rawPanX.coerceIn(-maxX, maxX), rawPanY.coerceIn(-maxY, maxY))
    }

    // 60fps edge auto-pan when zoomed in + multi-page left/right edge dwell auto-flip while dragging an eye
    LaunchedEffect(isDragReordering) {
        if (!isDragReordering) return@LaunchedEffect
        val panZonePx = with(density) { 46.dp.toPx() }
        val pageZonePx = with(density) { 38.dp.toPx() }
        val rulerGuardPx = with(density) { 26.dp.toPx() }
        val maxPanSpeedPx = with(density) { 420.dp.toPx() }
        val pageDwellSec = 0.55f
        val pageCooldownSec = 0.70f

        var lastFrameNs = 0L
        var edgeDir = 0
        var dwellSec = 0f
        var cooldownSec = 0f

        while (true) {
            val nowNs = withFrameNanos { it }
            val cur = dragReorderState ?: break
            val dt = if (lastFrameNs == 0L) 0f else ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrameNs = nowNs
            if (dt <= 0f) continue
            if (cooldownSec > 0f) cooldownSec = (cooldownSec - dt).coerceAtLeast(0f)

            val w = metrics.width
            val h = metrics.height
            if (w <= 1f || h <= 1f) continue
            val finger = cur.fingerScreen

            var pannedHorizontally = false
            var pannedAny = false
            if (zoomAnim.value > 1.04f) {
                val leftRatio = ((panZonePx + rulerGuardPx - finger.x) / panZonePx).coerceIn(0f, 1f)
                val rightRatio = ((finger.x - (w - panZonePx)) / panZonePx).coerceIn(0f, 1f)
                val topRatio = ((panZonePx + rulerGuardPx - finger.y) / panZonePx).coerceIn(0f, 1f)
                val bottomRatio = ((finger.y - (h - panZonePx)) / panZonePx).coerceIn(0f, 1f)

                val dx = (leftRatio - rightRatio) * maxPanSpeedPx * dt
                val dy = (topRatio - bottomRatio) * maxPanSpeedPx * dt
                if (abs(dx) > 0.1f || abs(dy) > 0.1f) {
                    val oldX = panXAnim.value
                    val oldY = panYAnim.value
                    val clamped = clampPanForZoom(oldX + dx, oldY + dy, zoomAnim.value)
                    if (abs(clamped.x - oldX) > 0.15f) {
                        panXAnim.snapTo(clamped.x)
                        pannedHorizontally = true
                        pannedAny = true
                    }
                    if (abs(clamped.y - oldY) > 0.15f) {
                        panYAnim.snapTo(clamped.y)
                        pannedAny = true
                    }
                }
            }

            var newEdgeDir = 0
            var newProgress = 0f
            val totalPg = latestTotalPages
            val curPgIdx = latestPage.pageIndex
            if (totalPg > 1 && !pannedHorizontally && cooldownSec <= 0f) {
                val wantDir = when {
                    finger.x <= pageZonePx + rulerGuardPx * 0.5f && curPgIdx > 0 -> -1
                    finger.x >= w - pageZonePx && curPgIdx < totalPg - 1 -> 1
                    else -> 0
                }
                if (wantDir != 0) {
                    if (wantDir == edgeDir) {
                        dwellSec += dt
                    } else {
                        edgeDir = wantDir
                        dwellSec = dt
                    }
                    newEdgeDir = wantDir
                    newProgress = (dwellSec / pageDwellSec).coerceIn(0f, 1f)
                    if (dwellSec >= pageDwellSec) {
                        val nextPage = (curPgIdx + wantDir).coerceIn(0, totalPg - 1)
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        latestOnPageChange(nextPage)
                        dwellSec = 0f
                        edgeDir = 0
                        cooldownSec = pageCooldownSec
                        newEdgeDir = 0
                        newProgress = 0f
                    }
                } else {
                    edgeDir = 0
                    dwellSec = 0f
                }
            } else {
                edgeDir = 0
                dwellSec = 0f
            }

            val refreshedHit = if (pannedAny || cur.edgePageDir != newEdgeDir) {
                resolveDragTargetHit(cur, finger, cur.targetHit)
            } else {
                cur.targetHit
            }
            if (refreshedHit != cur.targetHit || cur.edgePageDir != newEdgeDir || abs(cur.edgePageProgress - newProgress) > 0.02f) {
                dragReorderState = cur.copy(
                    targetHit = refreshedHit,
                    edgePageDir = newEdgeDir,
                    edgePageProgress = newProgress
                )
            }
        }
    }

    fun computeFocalZoomTarget(
        focalScreen: Offset,
        panDelta: Offset,
        targetZoomRaw: Float
    ): Triple<Float, Float, Float> {
        val curZoom = zoomAnim.value.coerceAtLeast(0.01f)
        val nextZoom = targetZoomRaw.coerceIn(0.45f, 6.0f)
        if (metrics.width <= 0f || metrics.height <= 0f) {
            return Triple(nextZoom, panXAnim.value + panDelta.x, panYAnim.value + panDelta.y)
        }
        val cxView = metrics.width * 0.5f
        val cyView = metrics.height * 0.5f
        val ratio = nextZoom / curZoom
        val rawX = (focalScreen.x - cxView) + panDelta.x - (focalScreen.x - (cxView + panXAnim.value)) * ratio
        val rawY = (focalScreen.y - cyView) + panDelta.y - (focalScreen.y - (cyView + panYAnim.value)) * ratio
        val clamped = clampPanForZoom(rawX, rawY, nextZoom)
        return Triple(nextZoom, clamped.x, clamped.y)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(palette.canvasBackdrop)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .graphicsLayer {
                    scaleX = layoutPulseAnim.value
                    scaleY = layoutPulseAnim.value
                    clip = true
                }
                .pointerInput(Unit) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        flingJob?.cancel()
                        flingJob = null

                        // Hit-test placed item under pointer for both selected-item nudge & long-press drag reorder
                        val curPxPerMm = metrics.pxPerMm.coerceAtLeast(0.01f)
                        val downMmX = (firstDown.position.x - metrics.originX) / curPxPerMm
                        val downMmY = (firstDown.position.y - metrics.originY) / curPxPerMm
                        val hitDownItem = latestPage.items.lastOrNull { item ->
                            !item.deleted && hypot(
                                downMmX - item.effectiveCenterXMm,
                                downMmY - item.effectiveCenterYMm
                            ) <= max(item.printedWidthMm * 0.62f, item.printedHeightMm * 0.62f)
                        }
                        val activeSelId = latestSelectedId
                        var draggingSelectedId = if (activeSelId != null) {
                            val selItem = latestPage.items.firstOrNull { it.instanceId == activeSelId && !it.deleted }
                            if (selItem != null && hypot(
                                    downMmX - selItem.effectiveCenterXMm,
                                    downMmY - selItem.effectiveCenterYMm
                                ) <= (selItem.printedWidthMm * 0.65f)
                            ) {
                                activeSelId
                            } else {
                                null
                            }
                        } else {
                            null
                        }

                        var pastSlop = false
                        var zoomAccum = 1f
                        var panAccum = Offset.Zero
                        var usedMultiTouch = false
                        var interactingSignaled = false
                        var pointerStillDown = true
                        var reorderDragActive = false
                        var currentPointerPos = firstDown.position
                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(firstDown.uptimeMillis, firstDown.position)

                        // Long-press (~300ms within touchSlop) on any eye lifts it for Swap/Insert reordering
                        val distinctAssetsCount = latestAssets.count { it.enabled }
                        val longPressJob = if (hitDownItem != null && distinctAssetsCount >= 2) {
                            scope.launch {
                                delay(300L)
                                if (pointerStillDown && !pastSlop && !usedMultiTouch) {
                                    val srcAsset = latestAssetsById[hitDownItem.assetId] ?: return@launch
                                    val srcGroupKey = AssetReorderPlanner.designGroupKey(srcAsset)
                                    val srcGroupAssets = latestAssets.filter { AssetReorderPlanner.designGroupKey(it) == srcGroupKey }
                                    val useRight = hitDownItem.isRightEyeInPair && srcAsset.isPairedAsset
                                    val sideTag = if (useRight) "R" else "L"
                                    val sidePath = srcAsset.bitmapPathFor(hitDownItem.isRightEyeInPair)
                                    val bmpKey = "${srcAsset.id}_${sideTag}_${sidePath}_${srcAsset.colorAdjustment}_${srcAsset.whiteBgRemoval}_${srcAsset.circularCrop}_${srcAsset.overlay}_${latestConfig.colorMode}"

                                    reorderDragActive = true
                                    draggingSelectedId = null
                                    if (!interactingSignaled) {
                                        interactingSignaled = true
                                        latestOnInteracting(true)
                                    }
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val initialState = CanvasDragReorderState(
                                        sourceAssetId = srcAsset.id,
                                        sourceGroupKey = srcGroupKey,
                                        sourceBitmapKey = bmpKey,
                                        sourceLabel = srcAsset.name.ifBlank { srcAsset.code.ifBlank { "眼珠" } },
                                        sourceGroupLabel = AssetReorderPlanner.groupDisplayName(srcGroupAssets),
                                        sourceGroupSize = srcGroupAssets.size,
                                        fingerScreen = currentPointerPos
                                    )
                                    dragReorderState = initialState
                                }
                            }
                        } else {
                            null
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    if (reorderDragActive) {
                                        event.changes.forEach { it.consume() }
                                    }
                                    break
                                }

                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = false)

                                if (pressed.size >= 2) {
                                    usedMultiTouch = true
                                    draggingSelectedId = null
                                    longPressJob?.cancel()
                                    if (reorderDragActive) {
                                        reorderDragActive = false
                                        dragReorderState = null
                                    }
                                }

                                if (reorderDragActive) {
                                    val single = pressed.first()
                                    currentPointerPos = single.position
                                    val curDrag = dragReorderState
                                    if (curDrag != null) {
                                        val nextHit = resolveDragTargetHit(curDrag, single.position, curDrag.targetHit)
                                        val hitChanged = nextHit?.targetAssetId != curDrag.targetHit?.targetAssetId ||
                                            nextHit?.action != curDrag.targetHit?.action
                                        if (hitChanged && nextHit != null) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        dragReorderState = curDrag.copy(
                                            fingerScreen = single.position,
                                            targetHit = nextHit
                                        )
                                    }
                                    event.changes.forEach { it.consume() }
                                    continue
                                }

                                if (!pastSlop) {
                                    currentPointerPos = pressed.first().position
                                    zoomAccum *= zoomChange
                                    panAccum += panChange
                                    val centroidSize = if (pressed.size >= 2) 120f else 0f
                                    val zoomMotion = abs(1f - zoomAccum) * centroidSize
                                    val panMotion = panAccum.getDistance()
                                    if (pressed.size >= 2 && (zoomMotion > slop || panMotion > slop) || panMotion > slop) {
                                        pastSlop = true
                                        longPressJob?.cancel()
                                    }
                                }

                                if (pastSlop) {
                                    if (!interactingSignaled) {
                                        interactingSignaled = true
                                        latestOnInteracting(true)
                                    }
                                    if (pressed.size >= 2 || usedMultiTouch) {
                                        val (nextZ, nextX, nextY) = computeFocalZoomTarget(
                                            focalScreen = centroid,
                                            panDelta = panChange,
                                            targetZoomRaw = zoomAnim.value * zoomChange
                                        )
                                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            zoomAnim.snapTo(nextZ)
                                            panXAnim.snapTo(nextX)
                                            panYAnim.snapTo(nextY)
                                        }
                                    } else {
                                        val single = pressed.first()
                                        velocityTracker.addPosition(single.uptimeMillis, single.position)
                                        val selDrag = draggingSelectedId
                                        if (selDrag != null) {
                                            val pxMm = metrics.pxPerMm
                                            if (pxMm > 0.01f) {
                                                latestOnNudge(selDrag, panChange.x / pxMm, panChange.y / pxMm)
                                            }
                                        } else {
                                            val clamped = clampPanForZoom(
                                                panXAnim.value + panChange.x,
                                                panYAnim.value + panChange.y,
                                                zoomAnim.value
                                            )
                                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                panXAnim.snapTo(clamped.x)
                                                panYAnim.snapTo(clamped.y)
                                            }
                                        }
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        } finally {
                            pointerStillDown = false
                            longPressJob?.cancel()
                        }

                        if (reorderDragActive) {
                            val finalDrag = dragReorderState
                            dragReorderState = null
                            latestOnInteracting(false)
                            val hit = finalDrag?.targetHit
                            if (finalDrag != null && hit != null) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                latestOnReorderAssets(finalDrag.sourceAssetId, hit.targetAssetId, hit.action)
                            }
                        } else if (pastSlop) {
                            if (!usedMultiTouch && draggingSelectedId == null) {
                                val vel = velocityTracker.calculateVelocity()
                                if (hypot(vel.x, vel.y) > 110f) {
                                    val pageNow = latestPage
                                    val curZoom = zoomAnim.value
                                    val sw = pageNow.widthMm * metrics.basePxPerMm * curZoom
                                    val sh = pageNow.heightMm * metrics.basePxPerMm * curZoom
                                    val maxX = (sw * 0.55f + metrics.width * 0.35f).coerceAtLeast(160f)
                                    val maxY = (sh * 0.55f + metrics.height * 0.35f).coerceAtLeast(160f)
                                    flingJob = scope.launch {
                                        try {
                                            panXAnim.updateBounds(-maxX, maxX)
                                            panYAnim.updateBounds(-maxY, maxY)
                                            val decaySpec = exponentialDecay<Float>(frictionMultiplier = 1.65f, absVelocityThreshold = 0.5f)
                                            val jobX = launch { panXAnim.animateDecay(vel.x, decaySpec) }
                                            val jobY = launch { panYAnim.animateDecay(vel.y, decaySpec) }
                                            jobX.join()
                                            jobY.join()
                                        } finally {
                                            panXAnim.updateBounds(null, null)
                                            panYAnim.updateBounds(null, null)
                                            latestOnInteracting(false)
                                        }
                                    }
                                } else {
                                    latestOnInteracting(false)
                                }
                            } else {
                                latestOnInteracting(false)
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { tapOffset ->
                            val pxPerMm = metrics.pxPerMm.coerceAtLeast(0.01f)
                            val tapMmX = (tapOffset.x - metrics.originX) / pxPerMm
                            val tapMmY = (tapOffset.y - metrics.originY) / pxPerMm
                            val hit = latestPage.items.lastOrNull { item ->
                                !item.deleted && hypot(
                                    tapMmX - item.effectiveCenterXMm,
                                    tapMmY - item.effectiveCenterYMm
                                ) <= (item.printedWidthMm * 0.6f)
                            }
                            if (hit != null) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            latestOnSelect(hit?.instanceId)
                        },
                        onDoubleTap = { tapOffset ->
                            flingJob?.cancel()
                            flingJob = null
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val springSpec = StudioMotion.floatSpring(latestStyle)
                            val (targetZ, targetX, targetY) = if (zoomAnim.value > 1.35f) {
                                Triple(1f, 0f, 0f)
                            } else {
                                computeFocalZoomTarget(
                                    focalScreen = tapOffset,
                                    panDelta = Offset.Zero,
                                    targetZoomRaw = 2.25f
                                )
                            }
                            scope.launch {
                                panXAnim.updateBounds(null, null)
                                panYAnim.updateBounds(null, null)
                                latestOnInteracting(true)
                                try {
                                    val j1 = launch { zoomAnim.animateTo(targetZ, springSpec) }
                                    val j2 = launch { panXAnim.animateTo(targetX, springSpec) }
                                    val j3 = launch { panYAnim.animateTo(targetY, springSpec) }
                                    j1.join(); j2.join(); j3.join()
                                } finally {
                                    latestOnInteracting(false)
                                }
                            }
                        }
                    )
                }
        ) {
            val zoomScale = zoomAnim.value
            val panOffset = Offset(panXAnim.value, panYAnim.value)
            val rulerSize = 24.dp.toPx()
            val availW = (size.width - rulerSize * 1.6f).coerceAtLeast(100f)
            val availH = (size.height - rulerSize * 2.2f).coerceAtLeast(100f)
            val basePxPerMm = min(availW / page.widthMm, availH / page.heightMm) * 0.92f
            val pxPerMm = basePxPerMm * zoomScale

            val sheetW = page.widthMm * pxPerMm
            val sheetH = page.heightMm * pxPerMm
            val originX = (size.width - sheetW) * 0.5f + panOffset.x
            val originY = (size.height - sheetH) * 0.5f + panOffset.y

            metrics.basePxPerMm = basePxPerMm
            metrics.pxPerMm = pxPerMm
            metrics.originX = originX
            metrics.originY = originY
            metrics.width = size.width
            metrics.height = size.height
            metrics.sheetW = sheetW
            metrics.sheetH = sheetH

            // Sheet shadow
            drawRect(
                color = Color.Black.copy(alpha = 0.14f),
                topLeft = Offset(originX + 4.dp.toPx(), originY + 6.dp.toPx()),
                size = Size(sheetW, sheetH)
            )

            // Sheet background (O(N) lightweight transparency grid lines when transparent)
            val bgArgb = EyeBitmapProcessor.proofArgbColor(config.backgroundColorArgb, config.colorMode)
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

            val cutColor = Color(EyeBitmapProcessor.proofArgbColor(config.guides.cutCircleColorArgb, config.colorMode))
            val cutStrokePx = (config.guides.cutCircleStrokeMm * pxPerMm).coerceAtLeast(1f)
            val cutEffect = if (config.guides.cutCircleStyle == CutLineStyle.DASHED) dashedCutEffect else null
            val irisColor = Color(EyeBitmapProcessor.proofArgbColor(config.guides.irisGuideColorArgb, config.colorMode))
            val irisStrokePx = 1.2.dp.toPx()
            val crossStrokePx = 1.dp.toPx()
            val selStrokePx = 2.5.dp.toPx()
            val eyeBaseFillColor = Color(EyeBitmapProcessor.proofArgbColor(config.eyeBase.colorArgb, config.colorMode))
            val eyeBaseShadowBase = Color(EyeBitmapProcessor.proofArgbColor(config.eyeBase.softRimShadowColorArgb, config.colorMode))
            val eyeBaseStemGuideColor = Color(EyeBitmapProcessor.proofArgbColor(config.eyeBase.stemGuideColorArgb, config.colorMode))
            val eyeBaseStemEffect = if (config.eyeBase.stemGuideStyle == CutLineStyle.DASHED) irisDashEffect else null
            labelPaint.textSize = (2.3f * pxPerMm).coerceIn(14f, 40f)
            val activeDrag = dragReorderState
            val dragHighlightColor = palette.primary

            for (item in page.items) {
                if (item.deleted) continue
                val asset = assetsById[item.assetId] ?: continue
                val isGhostSource = activeDrag != null && (
                    item.assetId == activeDrag.sourceAssetId ||
                        (activeDrag.targetHit?.isCrossGroup == true &&
                            AssetReorderPlanner.designGroupKey(asset) == activeDrag.sourceGroupKey)
                    )
                val itemAlpha = if (isGhostSource) 0.28f else 1f

                val cx = originX + item.effectiveCenterXMm * pxPerMm
                val cy = originY + item.effectiveCenterYMm * pxPerMm
                val wPx = item.printedWidthMm * pxPerMm
                val hPx = item.printedHeightMm * pxPerMm
                val bleedMm = config.guides.bleedMm.coerceAtLeast(0f)
                val bleedPx = bleedMm * pxPerMm

                // Viewport culling: skip off-screen items completely when zoomed in
                val halfExtent = max(wPx, hPx) * 0.6f + bleedPx
                if (cx + halfExtent < -20f || cx - halfExtent > size.width + 20f ||
                    cy + halfExtent + 48f < -20f || cy - halfExtent > size.height + 20f
                ) {
                    continue
                }

                val hasBase = item.printedBaseDiameterMm > 0.01f
                val stemWMm = item.effectiveStemPrintedWidthMm
                val stemHMm = item.effectiveStemPrintedHeightMm
                val wStemPx = stemWMm * pxPerMm
                val hStemPx = stemHMm * pxPerMm
                val baseCoversOuter = hasBase && item.printedBaseDiameterMm >= max(stemWMm, stemHMm) - 0.01f
                val baseBleedPx = if (baseCoversOuter) bleedPx else 0f
                val stemBleedPx = if (baseCoversOuter) 0f else bleedPx

                if (hasBase) {
                    val baseRadius = (item.printedBaseDiameterMm * pxPerMm * 0.5f + baseBleedPx).coerceAtLeast(1f)
                    val center = Offset(cx, cy)
                    drawCircle(color = eyeBaseFillColor, radius = baseRadius, center = center)
                    if (config.eyeBase.softRimShadowEnabled && config.eyeBase.softRimShadowStrength > 0.005f) {
                        val s = config.eyeBase.softRimShadowStrength.coerceIn(0f, 0.85f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colorStops = arrayOf(
                                    0.66f to eyeBaseShadowBase.copy(alpha = 0f),
                                    0.88f to eyeBaseShadowBase.copy(alpha = (s * 0.45f).coerceIn(0f, 1f)),
                                    1.0f to eyeBaseShadowBase.copy(alpha = s)
                                ),
                                center = center,
                                radius = baseRadius
                            ),
                            radius = baseRadius,
                            center = center
                        )
                        drawCircle(
                            color = eyeBaseShadowBase.copy(alpha = (s * 0.55f).coerceIn(0f, 1f)),
                            radius = baseRadius,
                            center = center,
                            style = Stroke(width = max(0.8f, 0.09f * pxPerMm))
                        )
                    }
                    if (config.eyeBase.stemGuideEnabled && wStemPx > 1f && hStemPx > 1f) {
                        drawOval(
                            color = eyeBaseStemGuideColor,
                            topLeft = Offset(cx - wStemPx * 0.5f, cy - hStemPx * 0.5f),
                            size = Size(wStemPx, hStemPx),
                            style = Stroke(width = max(0.8f, 0.14f * pxPerMm), pathEffect = eyeBaseStemEffect)
                        )
                    }
                }

                val useRight = item.isRightEyeInPair && asset.isPairedAsset
                val sideTag = if (useRight) "R" else "L"
                val sidePath = asset.bitmapPathFor(item.isRightEyeInPair)
                val key = "${asset.id}_${sideTag}_${sidePath}_${asset.colorAdjustment}_${asset.whiteBgRemoval}_${asset.circularCrop}_${asset.overlay}_${config.colorMode}"
                val bmp = bitmapCache[key]

                if (bmp != null) {
                    val boxW = (wStemPx + stemBleedPx * 2f).coerceAtLeast(1f)
                    val boxH = (hStemPx + stemBleedPx * 2f).coerceAtLeast(1f)
                    val (fitW, fitH) = EyeMetrics.fitProportionalBox(
                        bmpW = bmp.width,
                        bmpH = bmp.height,
                        boxW = boxW,
                        boxH = boxH,
                        lockAspectRatio = asset.lockAspectRatio
                    )
                    val drawW = fitW.roundToInt().coerceAtLeast(1)
                    val drawH = fitH.roundToInt().coerceAtLeast(1)
                    if (item.rotationDeg != 0f || item.mirrorHorizontal) {
                        withTransform({
                            translate(left = cx, top = cy)
                            if (item.rotationDeg != 0f) rotate(degrees = item.rotationDeg, pivot = Offset.Zero)
                            if (item.mirrorHorizontal) scale(scaleX = -1f, scaleY = 1f, pivot = Offset.Zero)
                        }) {
                            drawImage(
                                image = bmp,
                                dstOffset = IntOffset(-drawW / 2, -drawH / 2),
                                dstSize = IntSize(drawW, drawH),
                                alpha = itemAlpha
                            )
                        }
                    } else {
                        drawImage(
                            image = bmp,
                            dstOffset = IntOffset((cx - drawW * 0.5f).roundToInt(), (cy - drawH * 0.5f).roundToInt()),
                            dstSize = IntSize(drawW, drawH),
                            alpha = itemAlpha
                        )
                    }
                } else {
                    drawOval(
                        color = palette.primary.copy(alpha = 0.25f * itemAlpha),
                        topLeft = Offset(cx - wStemPx * 0.5f, cy - hStemPx * 0.5f),
                        size = Size(wStemPx, hStemPx)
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
                    val iw = wStemPx * item.irisRatio
                    val ih = hStemPx * item.irisRatio
                    drawOval(
                        color = irisColor,
                        topLeft = Offset(cx - iw * 0.5f, cy - ih * 0.5f),
                        size = Size(iw, ih),
                        style = Stroke(width = irisStrokePx, pathEffect = irisDashEffect)
                    )
                }

                if (config.guides.crosshairEnabled) {
                    val arm = min(wStemPx, hStemPx) * 0.16f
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

            if (config.zoneLabel.enabled && page.zoneLabels.isNotEmpty()) {
                val zCfg = config.zoneLabel
                val inkArgb = EyeBitmapProcessor.proofArgbColor(zCfg.colorArgb, config.colorMode)
                val zFontPx = (zCfg.fontSizePt.coerceIn(8f, 72f) * (pxPerMm * 25.4f / 72f)).coerceAtLeast(6f)
                if (zCfg.showDividerLine) {
                    val divColor = Color(inkArgb).copy(alpha = 0.28f)
                    val divDash = PathEffect.dashPathEffect(floatArrayOf(1.6f * pxPerMm, 1.2f * pxPerMm), 0f)
                    for (lbl in page.zoneLabels) {
                        if (lbl.boxWidthMm <= 0.5f || lbl.boxHeightMm <= 0.5f) continue
                        drawRect(
                            color = divColor,
                            topLeft = Offset(originX + lbl.boxLeftMm * pxPerMm, originY + lbl.boxTopMm * pxPerMm),
                            size = Size(lbl.boxWidthMm * pxPerMm, lbl.boxHeightMm * pxPerMm),
                            style = Stroke(width = max(0.6f, 0.18f * pxPerMm), pathEffect = divDash)
                        )
                    }
                }
                drawIntoCanvas { canvas ->
                    val zPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = inkArgb
                        textSize = zFontPx
                        typeface = if (zCfg.bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
                        textAlign = android.graphics.Paint.Align.CENTER
                    }
                    val fm = zPaint.fontMetrics
                    val shift = -(fm.ascent + fm.descent) * 0.5f
                    for (lbl in page.zoneLabels) {
                        if (lbl.text.isBlank()) continue
                        canvas.nativeCanvas.drawText(
                            lbl.text,
                            originX + lbl.effectiveCenterXMm * pxPerMm,
                            originY + lbl.effectiveCenterYMm * pxPerMm + shift,
                            zPaint
                        )
                    }
                }
            }

            if (config.guides.calibrationRulerEnabled && page.widthMm >= 52f && config.margins.top >= 3f) {
                val startMm = min(config.margins.left.coerceAtLeast(2f), (page.widthMm - 56f).coerceAtLeast(2f))
                val baseY = originY + (config.margins.top * 0.68f).coerceAtLeast(2.4f) * pxPerMm
                val startX = originX + startMm * pxPerMm
                val endX = originX + (startMm + 50f) * pxPerMm
                val rulerColor = Color(0xCC2D3444)
                val strokePx = max(0.8f, 0.22f * pxPerMm)
                drawLine(rulerColor, Offset(startX, baseY), Offset(endX, baseY), strokeWidth = strokePx)
                drawIntoCanvas { canvas ->
                    val rTextPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = 0xDD2D3444.toInt()
                        textSize = max(6f, min(2.0f * pxPerMm, config.margins.top * 0.34f * pxPerMm))
                        textAlign = android.graphics.Paint.Align.CENTER
                    }
                    for (mm in 0..50) {
                        val x = originX + (startMm + mm) * pxPerMm
                        val tickH = when {
                            mm % 10 == 0 -> min(2.0f, config.margins.top * 0.32f) * pxPerMm
                            mm % 5 == 0 -> min(1.4f, config.margins.top * 0.23f) * pxPerMm
                            else -> min(0.8f, config.margins.top * 0.14f) * pxPerMm
                        }
                        canvas.nativeCanvas.drawLine(x, baseY - tickH, x, baseY, tickPaint)
                        if (mm % 10 == 0) {
                            val lbl = if (mm == 50) "50mm 校验尺" else "$mm"
                            rTextPaint.textAlign = if (mm == 50) android.graphics.Paint.Align.LEFT else android.graphics.Paint.Align.CENTER
                            val lx = if (mm == 50) x + 1.2f * pxPerMm else x
                            canvas.nativeCanvas.drawText(lbl, lx, baseY + rTextPaint.textSize * 0.95f, rTextPaint)
                        }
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

            // Canvas Long-Press Drag-to-Reorder visuals (target highlight / insertion beam + floating lifted eye)
            if (activeDrag != null) {
                val hit = activeDrag.targetHit
                if (hit != null) {
                    val padPx = 3.dp.toPx()
                    val leftPx = originX + hit.highlightMinXMm * pxPerMm - padPx
                    val rightPx = originX + hit.highlightMaxXMm * pxPerMm + padPx
                    val topPx = originY + hit.highlightMinYMm * pxPerMm - padPx
                    val bottomPx = originY + hit.highlightMaxYMm * pxPerMm + padPx
                    val boxW = (rightPx - leftPx).coerceAtLeast(12f)
                    val boxH = (bottomPx - topPx).coerceAtLeast(12f)
                    val cr = CornerRadius(10.dp.toPx(), 10.dp.toPx())

                    when (hit.action) {
                        CanvasReorderDropAction.SWAP -> {
                            drawRoundRect(
                                color = dragHighlightColor.copy(alpha = 0.16f),
                                topLeft = Offset(leftPx, topPx),
                                size = Size(boxW, boxH),
                                cornerRadius = cr
                            )
                            drawRoundRect(
                                color = dragHighlightColor,
                                topLeft = Offset(leftPx, topPx),
                                size = Size(boxW, boxH),
                                cornerRadius = cr,
                                style = Stroke(width = 2.6.dp.toPx())
                            )
                            val badgeCenter = Offset((leftPx + rightPx) * 0.5f, (topPx + bottomPx) * 0.5f)
                            val badgeR = 13.dp.toPx()
                            drawCircle(color = dragHighlightColor, radius = badgeR, center = badgeCenter)
                            drawCircle(color = Color.White, radius = badgeR, center = badgeCenter, style = Stroke(width = 1.6.dp.toPx()))
                            drawIntoCanvas { canvas ->
                                val fm = swapBadgePaint.fontMetrics
                                val shift = -(fm.ascent + fm.descent) * 0.5f
                                canvas.nativeCanvas.drawText("⇄", badgeCenter.x, badgeCenter.y + shift, swapBadgePaint)
                            }
                        }
                        CanvasReorderDropAction.INSERT_BEFORE,
                        CanvasReorderDropAction.INSERT_AFTER -> {
                            drawRoundRect(
                                color = dragHighlightColor.copy(alpha = 0.08f),
                                topLeft = Offset(leftPx, topPx),
                                size = Size(boxW, boxH),
                                cornerRadius = cr
                            )
                            val beamStroke = 3.6.dp.toPx()
                            val capR = 4.5.dp.toPx()
                            if (hit.horizontalBeam) {
                                val yLine = if (hit.action == CanvasReorderDropAction.INSERT_BEFORE) topPx - 2.dp.toPx() else bottomPx + 2.dp.toPx()
                                drawLine(
                                    color = dragHighlightColor.copy(alpha = 0.30f),
                                    start = Offset(leftPx, yLine),
                                    end = Offset(rightPx, yLine),
                                    strokeWidth = beamStroke * 2.2f,
                                    cap = StrokeCap.Round
                                )
                                drawLine(
                                    color = dragHighlightColor,
                                    start = Offset(leftPx, yLine),
                                    end = Offset(rightPx, yLine),
                                    strokeWidth = beamStroke,
                                    cap = StrokeCap.Round
                                )
                                drawCircle(color = dragHighlightColor, radius = capR, center = Offset(leftPx, yLine))
                                drawCircle(color = dragHighlightColor, radius = capR, center = Offset(rightPx, yLine))
                            } else {
                                val xLine = if (hit.action == CanvasReorderDropAction.INSERT_BEFORE) leftPx - 2.dp.toPx() else rightPx + 2.dp.toPx()
                                drawLine(
                                    color = dragHighlightColor.copy(alpha = 0.30f),
                                    start = Offset(xLine, topPx),
                                    end = Offset(xLine, bottomPx),
                                    strokeWidth = beamStroke * 2.2f,
                                    cap = StrokeCap.Round
                                )
                                drawLine(
                                    color = dragHighlightColor,
                                    start = Offset(xLine, topPx),
                                    end = Offset(xLine, bottomPx),
                                    strokeWidth = beamStroke,
                                    cap = StrokeCap.Round
                                )
                                drawCircle(color = dragHighlightColor, radius = capR, center = Offset(xLine, topPx))
                                drawCircle(color = dragHighlightColor, radius = capR, center = Offset(xLine, bottomPx))
                            }
                        }
                    }
                }

                // Floating lifted eye thumbnail elevated above the fingertip so thumb never obscures drop target
                val finger = activeDrag.fingerScreen
                val liftOffsetPx = 54.dp.toPx()
                val previewR = 23.dp.toPx()
                val previewCenter = Offset(
                    x = finger.x.coerceIn(previewR + 8.dp.toPx(), (size.width - previewR - 8.dp.toPx()).coerceAtLeast(previewR + 8.dp.toPx())),
                    y = (finger.y - liftOffsetPx).coerceAtLeast(previewR + 30.dp.toPx())
                )
                // Aim dot under finger + light tether line
                drawLine(
                    color = dragHighlightColor.copy(alpha = 0.55f),
                    start = Offset(previewCenter.x, previewCenter.y + previewR),
                    end = finger,
                    strokeWidth = 1.6.dp.toPx(),
                    pathEffect = irisDashEffect
                )
                drawCircle(color = dragHighlightColor.copy(alpha = 0.22f), radius = 10.dp.toPx(), center = finger)
                drawCircle(color = dragHighlightColor, radius = 4.dp.toPx(), center = finger)

                // Soft elevation shadow + white/primary halo ring
                drawCircle(
                    color = Color.Black.copy(alpha = 0.24f),
                    radius = previewR + 3.dp.toPx(),
                    center = Offset(previewCenter.x, previewCenter.y + 4.dp.toPx())
                )
                drawCircle(
                    color = Color.White,
                    radius = previewR + 2.5.dp.toPx(),
                    center = previewCenter
                )
                val previewBmp = activeDrag.sourceBitmapKey?.let { bitmapCache[it] }
                if (previewBmp != null) {
                    val clipOval = Path().apply {
                        addOval(
                            Rect(
                                left = previewCenter.x - previewR,
                                top = previewCenter.y - previewR,
                                right = previewCenter.x + previewR,
                                bottom = previewCenter.y + previewR
                            )
                        )
                    }
                    clipPath(clipOval) {
                        val d = (previewR * 2f).roundToInt().coerceAtLeast(2)
                        drawImage(
                            image = previewBmp,
                            dstOffset = IntOffset((previewCenter.x - previewR).roundToInt(), (previewCenter.y - previewR).roundToInt()),
                            dstSize = IntSize(d, d)
                        )
                    }
                } else {
                    drawCircle(color = dragHighlightColor.copy(alpha = 0.35f), radius = previewR, center = previewCenter)
                }
                drawCircle(
                    color = dragHighlightColor,
                    radius = previewR + 2.5.dp.toPx(),
                    center = previewCenter,
                    style = Stroke(width = 2.2.dp.toPx())
                )
            }
        }

        // Top-right zoom controls (temporarily hidden while drag-reordering so top status pill stays unobstructed)
        if (dragReorderState == null) Surface(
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
                        flingJob?.cancel()
                        val (targetZ, targetX, targetY) = computeFocalZoomTarget(
                            focalScreen = Offset(metrics.width * 0.5f, metrics.height * 0.5f),
                            panDelta = Offset.Zero,
                            targetZoomRaw = zoomAnim.value / 1.25f
                        )
                        val springSpec = StudioMotion.floatSpring(style)
                        scope.launch {
                            panXAnim.updateBounds(null, null)
                            panYAnim.updateBounds(null, null)
                            val j1 = launch { zoomAnim.animateTo(targetZ, springSpec) }
                            val j2 = launch { panXAnim.animateTo(targetX, springSpec) }
                            val j3 = launch { panYAnim.animateTo(targetY, springSpec) }
                            j1.join(); j2.join(); j3.join()
                        }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Rounded.Remove, contentDescription = "缩小", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                }
                Text("$zoomPercent%", fontSize = 11.sp, color = palette.textPrimary, fontWeight = FontWeight.Medium)
                IconButton(
                    onClick = {
                        flingJob?.cancel()
                        val (targetZ, targetX, targetY) = computeFocalZoomTarget(
                            focalScreen = Offset(metrics.width * 0.5f, metrics.height * 0.5f),
                            panDelta = Offset.Zero,
                            targetZoomRaw = zoomAnim.value * 1.25f
                        )
                        val springSpec = StudioMotion.floatSpring(style)
                        scope.launch {
                            panXAnim.updateBounds(null, null)
                            panYAnim.updateBounds(null, null)
                            val j1 = launch { zoomAnim.animateTo(targetZ, springSpec) }
                            val j2 = launch { panXAnim.animateTo(targetX, springSpec) }
                            val j3 = launch { panYAnim.animateTo(targetY, springSpec) }
                            j1.join(); j2.join(); j3.join()
                        }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "放大", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                }
                IconButton(
                    onClick = {
                        flingJob?.cancel()
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val springSpec = StudioMotion.floatSpring(style)
                        scope.launch {
                            panXAnim.updateBounds(null, null)
                            panYAnim.updateBounds(null, null)
                            val j1 = launch { zoomAnim.animateTo(1f, springSpec) }
                            val j2 = launch { panXAnim.animateTo(0f, springSpec) }
                            val j3 = launch { panYAnim.animateTo(0f, springSpec) }
                            j1.join(); j2.join(); j3.join()
                        }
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
                    .padding(bottom = bottomOverlayPadding)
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
                        Icon(
                            Icons.Rounded.ChevronLeft,
                            contentDescription = "上一页",
                            tint = if (page.pageIndex > 0) palette.textPrimary else palette.textSecondary.copy(alpha = 0.35f)
                        )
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
                        Icon(
                            Icons.Rounded.ChevronRight,
                            contentDescription = "下一页",
                            tint = if (page.pageIndex < totalPages - 1) palette.textPrimary else palette.textSecondary.copy(alpha = 0.35f)
                        )
                    }
                }
            }
        }

        val liveDrag = dragReorderState
        if (liveDrag != null) {
            val hit = liveDrag.targetHit
            val hintText = if (hit == null) {
                "拖到其他眼珠上（中心=互换 · 边缘=插队 · 空白松手取消）"
            } else {
                val multiGroupMove = hit.isCrossGroup && (liveDrag.sourceGroupSize > 1 || assets.count { AssetReorderPlanner.designGroupKey(it) == hit.targetGroupKey } > 1)
                val scopeWord = if (multiGroupMove) "整组" else "款式"
                val srcName = if (multiGroupMove) liveDrag.sourceGroupLabel else liveDrag.sourceLabel
                when (hit.action) {
                    CanvasReorderDropAction.SWAP -> "⇄ 互换$scopeWord：$srcName ↔ ${hit.targetLabel}"
                    CanvasReorderDropAction.INSERT_BEFORE -> "┃ 将$scopeWord「$srcName」插队到「${hit.targetLabel}」之前"
                    CanvasReorderDropAction.INSERT_AFTER -> "┃ 将$scopeWord「$srcName」插队到「${hit.targetLabel}」之后"
                }
            }
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = if (hit != null) palette.primary else palette.cardBackground.copy(alpha = 0.96f),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 30.dp, start = 16.dp, end = 16.dp)
            ) {
                Text(
                    text = hintText,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (hit != null) palette.onPrimary else palette.textPrimary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }

            if (liveDrag.edgePageDir != 0 && totalPages > 1) {
                val targetPageNumber = (page.pageIndex + liveDrag.edgePageDir + 1).coerceIn(1, totalPages)
                val edgeAlign = if (liveDrag.edgePageDir < 0) Alignment.CenterStart else Alignment.CenterEnd
                val edgeLabel = if (liveDrag.edgePageDir < 0) "◀ 翻至第 $targetPageNumber 页" else "翻至第 $targetPageNumber 页 ▶"
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.primary.copy(alpha = 0.95f),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .align(edgeAlign)
                        .padding(horizontal = 10.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = edgeLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.onPrimary
                        )
                        LinearProgressIndicator(
                            progress = { liveDrag.edgePageProgress.coerceIn(0f, 1f) },
                            color = palette.onPrimary,
                            trackColor = palette.onPrimary.copy(alpha = 0.25f),
                            modifier = Modifier
                                .padding(top = 5.dp)
                                .width(72.dp)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                        )
                    }
                }
            }
        }

        if (selectedPlacedInstanceId != null && liveDrag == null) {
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
