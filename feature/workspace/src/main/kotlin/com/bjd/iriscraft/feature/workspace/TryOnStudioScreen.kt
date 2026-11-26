package com.bjd.iriscraft.feature.workspace

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as NativeCanvas
import android.graphics.Color as NativeColor
import android.graphics.Paint as NativePaint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioCard
import com.bjd.iriscraft.core.designsystem.StudioChip
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSliderRow
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.designsystem.StudioTopBar
import com.bjd.iriscraft.core.image.DollHeadSocketAnalyzer
import com.bjd.iriscraft.core.image.EyeBitmapProcessor
import com.bjd.iriscraft.core.image.ImageImportHelper
import com.bjd.iriscraft.core.model.BuiltinHeadPreset
import com.bjd.iriscraft.core.model.CatchlightStyle
import com.bjd.iriscraft.core.model.EyeAdjustTarget
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeBaseStyle
import com.bjd.iriscraft.core.model.EyeSocketAnchorBox
import com.bjd.iriscraft.core.model.SavedDollHeadProfile
import com.bjd.iriscraft.core.model.ScleraTone
import com.bjd.iriscraft.core.model.SocketCutoutToolMode
import com.bjd.iriscraft.core.model.TryOnConfig
import com.bjd.iriscraft.core.model.TryOnSubMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class TryOnDrawerState { COLLAPSED, HALF, EXPANDED }

private enum class DollHeadTab(val label: String) {
    HEAD_SOCKET("娃头抠眼"),
    EYE_ADJUST("调眼珠"),
    LIGHT_SIZE("高光尺寸")
}

private enum class BaseStemTab(val label: String) {
    BASE_LIGHT("底座高光"),
    SIZE_IRIS("外径虹膜")
}

@Composable
fun TryOnStudioScreen(
    state: WorkspaceUiState,
    viewModel: WorkspaceViewModel,
    onNavigateBackToWorkspace: () -> Unit,
    bottomBarInsetPadding: PaddingValues,
    onCanvasInteractingChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tryOn = state.tryOnConfig
    val activeAsset = remember(state.assets, state.selectedAssetId) {
        state.assets.firstOrNull { it.id == state.selectedAssetId } ?: state.assets.firstOrNull()
    }
    val activeCustomProfile = remember(state.savedDollHeads, tryOn.activeCustomHeadId) {
        state.savedDollHeads.firstOrNull { it.id == tryOn.activeCustomHeadId }
    }

    val builtinOverrides = remember { mutableStateMapOf<BuiltinHeadPreset, Pair<EyeSocketAnchorBox, EyeSocketAnchorBox>>() }
    val effectiveProfileForRender = remember(activeCustomProfile, tryOn.builtinHeadPreset, builtinOverrides[tryOn.builtinHeadPreset]) {
        if (activeCustomProfile != null) {
            activeCustomProfile
        } else {
            val pair = builtinOverrides[tryOn.builtinHeadPreset]
                ?: (tryOn.builtinHeadPreset.leftBox to tryOn.builtinHeadPreset.rightBox)
            SavedDollHeadProfile(
                id = "builtin_${tryOn.builtinHeadPreset.name}",
                name = tryOn.builtinHeadPreset.displayName,
                photoPath = "",
                useAnchorBoxes = true,
                hasDetectedLeftSocket = true,
                hasDetectedRightSocket = true,
                leftSocket = pair.first,
                rightSocket = pair.second,
                referenceInterpupillaryMm = tryOn.builtinHeadPreset.interpupillaryMm
            )
        }
    }

    // Decoded processed left/right eye bitmaps preserving EXACT original non-circular shape & aspect ratio
    var leftEyeBmp by remember { mutableStateOf<Bitmap?>(null) }
    var rightEyeBmp by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(activeAsset, state.config.colorMode) {
        if (activeAsset == null) {
            leftEyeBmp = null
            rightEyeBmp = null
            return@LaunchedEffect
        }
        val (lBmp, rBmp) = withContext(Dispatchers.IO) {
            val l = ImageImportHelper.decodeFileBounded(activeAsset.localBitmapPath, maxDimension = 1280)?.let { raw ->
                val processed = EyeBitmapProcessor.processAssetBitmap(
                    raw,
                    activeAsset.copy(circularCrop = false),
                    context,
                    state.config.colorMode
                )
                if (processed !== raw) raw.recycle()
                DollHeadSocketAnalyzer.prepareOriginalTryOnEyeBitmap(processed).also {
                    if (it !== processed) processed.recycle()
                }
            }
            val r = activeAsset.pairedRightBitmapPath?.let { path ->
                ImageImportHelper.decodeFileBounded(path, maxDimension = 1280)?.let { raw ->
                    val processed = EyeBitmapProcessor.processAssetBitmap(
                        raw,
                        activeAsset.copy(circularCrop = false),
                        context,
                        state.config.colorMode
                    )
                    if (processed !== raw) raw.recycle()
                    DollHeadSocketAnalyzer.prepareOriginalTryOnEyeBitmap(processed).also {
                        if (it !== processed) processed.recycle()
                    }
                }
            }
            l to r
        }
        leftEyeBmp = lBmp
        rightEyeBmp = rBmp
    }

    // Decoded custom doll head bitmap + immutable base AI mask + live cutout mask + pending stroke + 1-step undo
    var customHeadBmp by remember { mutableStateOf<Bitmap?>(null) }
    var baseAiMaskBmp by remember { mutableStateOf<Bitmap?>(null) }
    var brushMaskBmp by remember { mutableStateOf<Bitmap?>(null) }
    var pendingStrokeBmp by remember { mutableStateOf<Bitmap?>(null) }
    var undoMaskBmp by remember { mutableStateOf<Bitmap?>(null) }
    var maskRevisionNonce by remember { mutableIntStateOf(0) }
    var brushRedrawNonce by remember { mutableIntStateOf(0) }
    var sdfUpdateJob by remember { mutableStateOf<Job?>(null) }
    var expandRatioState by remember(activeCustomProfile?.id, state.tryOnMaskVersion) {
        mutableFloatStateOf(activeCustomProfile?.socketExpandRatio ?: 0.0f)
    }
    var featherRatioState by remember(activeCustomProfile?.id, state.tryOnMaskVersion) {
        mutableFloatStateOf(activeCustomProfile?.socketFeatherRatio ?: 0.04f)
    }

    // Spacious viewport zoom/pan & collapsible 3-state bottom drawer + category tabs
    var drawerState by remember { mutableStateOf(TryOnDrawerState.HALF) }
    var dollHeadTab by remember { mutableStateOf(DollHeadTab.HEAD_SOCKET) }
    var baseStemTab by remember { mutableStateOf(BaseStemTab.BASE_LIGHT) }
    var viewportZoom by remember { mutableFloatStateOf(1f) }
    var viewportPan by remember { mutableStateOf(Offset.Zero) }
    var isPanningCanvas by remember { mutableStateOf(false) }

    LaunchedEffect(tryOn.subMode, activeCustomProfile?.id) {
        viewportZoom = 1f
        viewportPan = Offset.Zero
        isPanningCanvas = false
    }

    LaunchedEffect(activeCustomProfile?.id, activeCustomProfile?.photoPath, state.tryOnMaskVersion) {
        val path = activeCustomProfile?.photoPath
        val decodedHead = if (path.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) { ImageImportHelper.decodeFileBounded(path, maxDimension = 1600) }
        }
        customHeadBmp = decodedHead

        val (maskW, maskH) = computeMaskDimensions(decodedHead)
        val baseMaskPath = activeCustomProfile?.baseAiMaskPath
        val loadedBaseMask = withContext(Dispatchers.IO) {
            val decoded = if (!baseMaskPath.isNullOrBlank()) BitmapFactory.decodeFile(baseMaskPath) else null
            when {
                decoded == null -> null
                decoded.width == maskW && decoded.height == maskH -> decoded
                else -> Bitmap.createScaledBitmap(decoded, maskW, maskH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            }
        }
        baseAiMaskBmp = loadedBaseMask

        val maskPath = activeCustomProfile?.brushMaskPath
        val loadedMask = withContext(Dispatchers.IO) {
            val decoded = if (!maskPath.isNullOrBlank()) BitmapFactory.decodeFile(maskPath) else null
            when {
                decoded == null -> Bitmap.createBitmap(maskW, maskH, Bitmap.Config.ARGB_8888)
                decoded.width == maskW && decoded.height == maskH -> decoded.copy(Bitmap.Config.ARGB_8888, true).also {
                    if (it !== decoded) decoded.recycle()
                }
                else -> Bitmap.createScaledBitmap(decoded, maskW, maskH, true).let { scaled ->
                    if (scaled !== decoded) decoded.recycle()
                    if (scaled.isMutable) {
                        scaled
                    } else {
                        (scaled.copy(Bitmap.Config.ARGB_8888, true) ?: Bitmap.createBitmap(maskW, maskH, Bitmap.Config.ARGB_8888)).also {
                            if (it !== scaled) scaled.recycle()
                        }
                    }
                }
            }
        }
        brushMaskBmp = loadedMask
        pendingStrokeBmp = Bitmap.createBitmap(maskW, maskH, Bitmap.Config.ARGB_8888)
        undoMaskBmp = null
        maskRevisionNonce++
        brushRedrawNonce++
    }

    // Debounce persisting distance-field / contour slider edits while UI preview updates live
    LaunchedEffect(expandRatioState, featherRatioState, activeCustomProfile?.id) {
        val prof = activeCustomProfile ?: return@LaunchedEffect
        if (prof.baseAiMaskPath == null && prof.leftEyeContour.isEmpty() && prof.rightEyeContour.isEmpty()) {
            return@LaunchedEffect
        }
        if (abs(expandRatioState - prof.socketExpandRatio) <= 0.002f &&
            abs(featherRatioState - prof.socketFeatherRatio) <= 0.002f
        ) {
            return@LaunchedEffect
        }
        delay(260)
        val curMask = brushMaskBmp
        val detected = withContext(Dispatchers.Default) {
            DollHeadSocketAnalyzer.detectEyeSocketsFromBitmap(curMask)
        }
        viewModel.updateActiveDollHeadContourAdjust(
            expandRatio = expandRatioState,
            featherRatio = featherRatioState,
            newMaskBmp = curMask,
            detected = detected
        )
    }

    val handleContourSliderChange: (Float, Float) -> Unit = { newExpand, newFeather ->
        expandRatioState = newExpand
        featherRatioState = newFeather
        val prof = activeCustomProfile
        val baseSnapshot = baseAiMaskBmp
        if (prof != null && baseSnapshot != null && !baseSnapshot.isRecycled) {
            sdfUpdateJob?.cancel()
            sdfUpdateJob = scope.launch {
                val adjustedMask = withContext(Dispatchers.Default) {
                    DollHeadSocketAnalyzer.applyDistanceExpandAndFeatherBitmap(
                        baseMaskBitmap = baseSnapshot,
                        expandRatio = newExpand,
                        featherRatio = newFeather
                    )
                }
                brushMaskBmp = adjustedMask
                maskRevisionNonce++
                brushRedrawNonce++
            }
        } else if (prof != null && (prof.leftEyeContour.isNotEmpty() || prof.rightEyeContour.isNotEmpty())) {
            val (maskW, maskH) = computeMaskDimensions(customHeadBmp)
            val rasterized = DollHeadSocketAnalyzer.rasterizeEyeContoursToMaskBitmap(
                leftContour = prof.leftEyeContour,
                rightContour = prof.rightEyeContour,
                w = maskW,
                h = maskH,
                expandRatio = newExpand,
                featherRatio = newFeather
            )
            brushMaskBmp = rasterized
            maskRevisionNonce++
            brushRedrawNonce++
        }
    }

    // Cached upper-eyelid recessed shadow bitmap (only rebuilt when mask changes or shadow slider moves)
    val socketShadowBmp = remember(brushMaskBmp, maskRevisionNonce, tryOn.eyelidShadowIntensity) {
        val avgHalfH = (effectiveProfileForRender.leftSocket.halfHeight + effectiveProfileForRender.rightSocket.halfHeight) * 0.5f
        DollHeadSocketAnalyzer.buildSocketCastShadowBitmap(
            maskBmp = brushMaskBmp,
            intensity = tryOn.eyelidShadowIntensity,
            avgHalfHeightNorm = avgHalfH
        )
    }

    // Cached foreground-decontaminated head bitmap along eye-socket rim (eliminates DST_OUT rim outlines)
    val decontaminatedHeadBmp = remember(customHeadBmp, brushMaskBmp, maskRevisionNonce) {
        DollHeadSocketAnalyzer.buildDecontaminatedHeadBitmap(
            headBmp = customHeadBmp,
            maskBmp = brushMaskBmp
        )
    }

    val headPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) viewModel.importDollHeadPhoto(uri)
    }

    val applySocketPairUpdate: ((Pair<EyeSocketAnchorBox, EyeSocketAnchorBox>) -> Pair<EyeSocketAnchorBox, EyeSocketAnchorBox>) -> Unit =
        { updater ->
            if (activeCustomProfile != null) {
                viewModel.updateActiveDollHeadProfile { p ->
                    val (nl, nr) = updater(p.leftSocket to p.rightSocket)
                    p.copy(leftSocket = nl, rightSocket = nr)
                }
            } else {
                val cur = builtinOverrides[tryOn.builtinHeadPreset]
                    ?: (tryOn.builtinHeadPreset.leftBox to tryOn.builtinHeadPreset.rightBox)
                builtinOverrides[tryOn.builtinHeadPreset] = updater(cur)
            }
        }

    val handleBrushStart: (SocketCutoutToolMode) -> Unit = { mode ->
        if (mode == SocketCutoutToolMode.BRUSH_ERASER || mode == SocketCutoutToolMode.BRUSH_RESTORE) {
            brushMaskBmp?.let { curMask ->
                undoMaskBmp = curMask.copy(Bitmap.Config.ARGB_8888, false)
            }
        } else if (mode == SocketCutoutToolMode.SMART_BRUSH) {
            pendingStrokeBmp?.eraseColor(NativeColor.TRANSPARENT)
        }
    }

    val handleBrushStep: (SocketCutoutToolMode, Float, Float, Float, Float, Float) -> Unit =
        { mode, x0Norm, y0Norm, x1Norm, y1Norm, brushRadiusNorm ->
            when (mode) {
                SocketCutoutToolMode.SMART_BRUSH -> {
                    pendingStrokeBmp?.let { stroke ->
                        applyBrushLineSegmentToMask(stroke, x0Norm, y0Norm, x1Norm, y1Norm, isErase = true, brushRadiusNorm = brushRadiusNorm, softFeather = false)
                        brushRedrawNonce++
                    }
                }
                SocketCutoutToolMode.BRUSH_ERASER, SocketCutoutToolMode.BRUSH_RESTORE -> {
                    brushMaskBmp?.let { mask ->
                        applyBrushLineSegmentToMask(
                            mask = mask,
                            x0Norm = x0Norm,
                            y0Norm = y0Norm,
                            x1Norm = x1Norm,
                            y1Norm = y1Norm,
                            isErase = mode == SocketCutoutToolMode.BRUSH_ERASER,
                            brushRadiusNorm = brushRadiusNorm,
                            softFeather = true
                        )
                        brushRedrawNonce++
                    }
                }
                else -> Unit
            }
        }

    val handleBrushEnd: (SocketCutoutToolMode) -> Unit = { mode ->
        val curMask = brushMaskBmp
        val customId = activeCustomProfile?.id
        when (mode) {
            SocketCutoutToolMode.SMART_BRUSH -> {
                val curStroke = pendingStrokeBmp
                if (curMask != null && curStroke != null && customId != null) {
                    val prevSnapshot = curMask.copy(Bitmap.Config.ARGB_8888, false)
                    val strokeSnapshot = curStroke.copy(Bitmap.Config.ARGB_8888, false)
                    undoMaskBmp = prevSnapshot.copy(Bitmap.Config.ARGB_8888, false)
                    curStroke.eraseColor(NativeColor.TRANSPARENT)
                    brushRedrawNonce++

                    val headSnapshot = customHeadBmp
                    scope.launch {
                        val (refined, detected) = withContext(Dispatchers.Default) {
                            val out = DollHeadSocketAnalyzer.refineStrokeToEyeSocketBitmap(
                                headBitmap = headSnapshot,
                                strokeMask = strokeSnapshot,
                                existingMask = prevSnapshot
                            )
                            val det = DollHeadSocketAnalyzer.detectEyeSocketsFromBitmap(out)
                            out to det
                        }
                        prevSnapshot.recycle()
                        strokeSnapshot.recycle()
                        brushMaskBmp = refined
                        maskRevisionNonce++
                        brushRedrawNonce++
                        viewModel.saveDollHeadMaskAndSockets(customId, refined, detected)
                    }
                }
            }
            SocketCutoutToolMode.BRUSH_ERASER, SocketCutoutToolMode.BRUSH_RESTORE -> {
                if (curMask != null && customId != null) {
                    maskRevisionNonce++
                    val maskCopy = curMask.copy(Bitmap.Config.ARGB_8888, false)
                    scope.launch {
                        val detected = withContext(Dispatchers.Default) {
                            DollHeadSocketAnalyzer.detectEyeSocketsFromBitmap(maskCopy)
                        }
                        maskCopy.recycle()
                        viewModel.saveDollHeadMaskAndSockets(customId, curMask, detected)
                    }
                }
            }
            else -> Unit
        }
    }

    val handleUndoMask: () -> Unit = {
        val prev = undoMaskBmp
        val customId = activeCustomProfile?.id
        if (prev != null && !prev.isRecycled && customId != null) {
            val restored = prev.copy(Bitmap.Config.ARGB_8888, true)
            undoMaskBmp = null
            brushMaskBmp = restored
            maskRevisionNonce++
            brushRedrawNonce++
            scope.launch {
                val det = withContext(Dispatchers.Default) {
                    DollHeadSocketAnalyzer.detectEyeSocketsFromBitmap(restored)
                }
                viewModel.saveDollHeadMaskAndSockets(customId, restored, det)
            }
        }
    }

    val handleResetAllMask: () -> Unit = {
        sdfUpdateJob?.cancel()
        baseAiMaskBmp = null
        undoMaskBmp = null
        pendingStrokeBmp?.eraseColor(NativeColor.TRANSPARENT)
        val (mw, mh) = computeMaskDimensions(customHeadBmp)
        brushMaskBmp = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        maskRevisionNonce++
        brushRedrawNonce++
        if (activeCustomProfile != null) {
            viewModel.clearDollHeadBrushMask(activeCustomProfile.id)
        } else {
            builtinOverrides.remove(tryOn.builtinHeadPreset)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        StudioTopBar(
            title = "2.5D 试戴室",
            subtitle = buildString {
                append(activeAsset?.name ?: "内置示例眸纹")
                append(" · 外径 ${"%.1f".format(tryOn.previewDiameterMm)}mm")
                append(" · 虹膜 ${(tryOn.previewIrisRatio * 100).roundToInt()}%")
            },
            actions = {
                StudioPrimaryButton(
                    text = "导出效果图",
                    onClick = { viewModel.exportTryOnPreviewPng(palette.isDark) }
                )
            }
        )

        if (state.isBusy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        AnimatedVisibility(visible = !state.statusMessage.isNullOrBlank()) {
            Surface(
                color = palette.primary.copy(alpha = 0.12f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = state.statusMessage.orEmpty(),
                        fontSize = 11.sp,
                        color = palette.primary,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = viewModel::clearStatusMessage) {
                        Text("知道了", fontSize = 11.sp)
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StudioSegmentedSelector(
                options = TryOnSubMode.entries,
                selected = tryOn.subMode,
                labelOf = { it.displayName },
                onSelect = { mode -> viewModel.updateTryOnConfig { it.copy(subMode = mode) } }
            )

            if (state.assets.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(state.assets, key = { it.id }) { asset ->
                        TryOnAssetChip(
                            asset = asset,
                            selected = asset.id == activeAsset?.id,
                            onSelect = { viewModel.prepareAssetForTryOn(asset.id) }
                        )
                    }
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(bottom = bottomBarInsetPadding.calculateBottomPadding())
        ) {
            val isWide = maxWidth >= 760.dp
            val toggleFullscreen: () -> Unit = {
                drawerState = if (drawerState == TryOnDrawerState.COLLAPSED) {
                    TryOnDrawerState.HALF
                } else {
                    TryOnDrawerState.COLLAPSED
                }
            }
            val resetViewportView: () -> Unit = {
                viewportZoom = 1f
                viewportPan = Offset.Zero
                isPanningCanvas = false
            }

            if (isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TryOnInteractiveViewport(
                        tryOn = tryOn,
                        activeProfile = effectiveProfileForRender,
                        customHeadBitmap = customHeadBmp,
                        brushMaskBitmap = brushMaskBmp,
                        pendingStrokeBitmap = pendingStrokeBmp,
                        socketShadowBitmap = socketShadowBmp,
                        decontaminatedHeadBitmap = decontaminatedHeadBmp,
                        brushRedrawNonce = brushRedrawNonce,
                        leftEyeBitmap = leftEyeBmp,
                        rightEyeBitmap = rightEyeBmp,
                        viewportZoom = viewportZoom,
                        viewportPan = viewportPan,
                        isPanningCanvas = isPanningCanvas,
                        isDrawerCollapsed = false,
                        showFullscreenToggle = false,
                        onZoomChange = { nextZoom ->
                            viewportZoom = nextZoom.coerceIn(1f, 3.5f)
                            if (viewportZoom <= 1.02f) {
                                viewportPan = Offset.Zero
                                isPanningCanvas = false
                            }
                        },
                        onPanChange = { nextPan -> viewportPan = nextPan },
                        onTogglePanMode = {
                            if (viewportZoom > 1.02f) isPanningCanvas = !isPanningCanvas
                        },
                        onResetView = resetViewportView,
                        onToggleFullscreen = {},
                        onUpdateConfig = viewModel::updateTryOnConfig,
                        onUpdateSockets = applySocketPairUpdate,
                        onBrushStart = handleBrushStart,
                        onBrushStep = handleBrushStep,
                        onBrushEnd = handleBrushEnd,
                        onInteractingChange = onCanvasInteractingChange,
                        modifier = Modifier
                            .weight(1.1f)
                            .fillMaxHeight()
                    )

                    Column(
                        modifier = Modifier
                            .weight(0.95f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TryOnDrawerCategoryTabs(
                            subMode = tryOn.subMode,
                            selectedDollTab = dollHeadTab,
                            selectedBaseTab = baseStemTab,
                            onSelectDollTab = { dollHeadTab = it },
                            onSelectBaseTab = { baseStemTab = it }
                        )

                        TryOnControlsPanel(
                            state = state,
                            activeAsset = activeAsset,
                            activeCustomProfile = activeCustomProfile,
                            effectiveProfile = effectiveProfileForRender,
                            selectedDollTab = dollHeadTab,
                            selectedBaseTab = baseStemTab,
                            canUndoMask = undoMaskBmp != null && activeCustomProfile != null,
                            expandRatio = expandRatioState,
                            featherRatio = featherRatioState,
                            onContourAdjustChange = handleContourSliderChange,
                            onRunAiAutoDetect = viewModel::runAiAutoDetectOnActiveHead,
                            onUpdateConfig = viewModel::updateTryOnConfig,
                            onApplyToWorkspace = { all -> viewModel.applyTryOnParametersToWorkspace(all) },
                            onNavigateBack = onNavigateBackToWorkspace,
                            onImportHeadPhoto = { headPhotoPicker.launch("image/*") },
                            onDeleteHead = { id -> viewModel.deleteSavedDollHead(id) },
                            onMirrorLeftSocketToRight = {
                                applySocketPairUpdate { (left, _) ->
                                    val mirrored = left.copy(
                                        centerX = (1f - left.centerX).coerceIn(0.5f, 0.92f),
                                        tiltDeg = -left.tiltDeg
                                    )
                                    left to mirrored
                                }
                            },
                            onUpdateSockets = applySocketPairUpdate,
                            onToggleAnchorCutout = { enabled ->
                                viewModel.updateActiveDollHeadProfile { it.copy(useAnchorBoxes = enabled) }
                            },
                            onUndoMask = handleUndoMask,
                            onResetSocketAndMask = handleResetAllMask,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                    }
                }
            } else {
                val targetDrawerHeight = when (drawerState) {
                    TryOnDrawerState.COLLAPSED -> 66.dp
                    TryOnDrawerState.HALF -> (maxHeight * 0.43f).coerceIn(220.dp, 340.dp)
                    TryOnDrawerState.EXPANDED -> (maxHeight * 0.68f).coerceIn(300.dp, (maxHeight - 130.dp).coerceAtLeast(300.dp))
                }
                val animatedDrawerHeight by animateDpAsState(
                    targetValue = targetDrawerHeight,
                    label = "tryon_drawer_height"
                )
                var dragAccumPx by remember { mutableFloatStateOf(0f) }
                var didStepThisDrag by remember { mutableStateOf(false) }

                Column(modifier = Modifier.fillMaxSize()) {
                    TryOnInteractiveViewport(
                        tryOn = tryOn,
                        activeProfile = effectiveProfileForRender,
                        customHeadBitmap = customHeadBmp,
                        brushMaskBitmap = brushMaskBmp,
                        pendingStrokeBitmap = pendingStrokeBmp,
                        socketShadowBitmap = socketShadowBmp,
                        decontaminatedHeadBitmap = decontaminatedHeadBmp,
                        brushRedrawNonce = brushRedrawNonce,
                        leftEyeBitmap = leftEyeBmp,
                        rightEyeBitmap = rightEyeBmp,
                        viewportZoom = viewportZoom,
                        viewportPan = viewportPan,
                        isPanningCanvas = isPanningCanvas,
                        isDrawerCollapsed = drawerState == TryOnDrawerState.COLLAPSED,
                        showFullscreenToggle = true,
                        onZoomChange = { nextZoom ->
                            viewportZoom = nextZoom.coerceIn(1f, 3.5f)
                            if (viewportZoom <= 1.02f) {
                                viewportPan = Offset.Zero
                                isPanningCanvas = false
                            }
                        },
                        onPanChange = { nextPan -> viewportPan = nextPan },
                        onTogglePanMode = {
                            if (viewportZoom > 1.02f) isPanningCanvas = !isPanningCanvas
                        },
                        onResetView = resetViewportView,
                        onToggleFullscreen = toggleFullscreen,
                        onUpdateConfig = viewModel::updateTryOnConfig,
                        onUpdateSockets = applySocketPairUpdate,
                        onBrushStart = handleBrushStart,
                        onBrushStep = handleBrushStep,
                        onBrushEnd = handleBrushEnd,
                        onInteractingChange = onCanvasInteractingChange,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )

                    Surface(
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                        color = palette.cardBackground,
                        border = BorderStroke(0.7.dp, palette.divider),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(animatedDrawerHeight)
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pointerInput(Unit) {
                                        detectVerticalDragGestures(
                                            onDragStart = {
                                                dragAccumPx = 0f
                                                didStepThisDrag = false
                                            },
                                            onVerticalDrag = { change, dragAmount ->
                                                change.consume()
                                                if (didStepThisDrag) return@detectVerticalDragGestures
                                                dragAccumPx += dragAmount
                                                if (dragAccumPx < -38f) {
                                                    drawerState = when (drawerState) {
                                                        TryOnDrawerState.COLLAPSED -> TryOnDrawerState.HALF
                                                        TryOnDrawerState.HALF -> TryOnDrawerState.EXPANDED
                                                        TryOnDrawerState.EXPANDED -> TryOnDrawerState.EXPANDED
                                                    }
                                                    didStepThisDrag = true
                                                } else if (dragAccumPx > 38f) {
                                                    drawerState = when (drawerState) {
                                                        TryOnDrawerState.EXPANDED -> TryOnDrawerState.HALF
                                                        TryOnDrawerState.HALF -> TryOnDrawerState.COLLAPSED
                                                        TryOnDrawerState.COLLAPSED -> TryOnDrawerState.COLLAPSED
                                                    }
                                                    didStepThisDrag = true
                                                }
                                            }
                                        )
                                    }
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(18.dp)
                                        .clickable {
                                            drawerState = when (drawerState) {
                                                TryOnDrawerState.COLLAPSED -> TryOnDrawerState.HALF
                                                TryOnDrawerState.HALF -> TryOnDrawerState.EXPANDED
                                                TryOnDrawerState.EXPANDED -> TryOnDrawerState.COLLAPSED
                                            }
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .size(width = 38.dp, height = 4.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(palette.divider.copy(alpha = 0.85f))
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.align(Alignment.CenterEnd)
                                    ) {
                                        Text(
                                            text = when (drawerState) {
                                                TryOnDrawerState.COLLAPSED -> "展开"
                                                TryOnDrawerState.HALF -> "再高"
                                                TryOnDrawerState.EXPANDED -> "收起"
                                            },
                                            fontSize = 10.sp,
                                            color = palette.textSecondary
                                        )
                                        Icon(
                                            imageVector = if (drawerState == TryOnDrawerState.EXPANDED) {
                                                Icons.Rounded.KeyboardArrowDown
                                            } else {
                                                Icons.Rounded.KeyboardArrowUp
                                            },
                                            contentDescription = null,
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                TryOnDrawerCategoryTabs(
                                    subMode = tryOn.subMode,
                                    selectedDollTab = dollHeadTab,
                                    selectedBaseTab = baseStemTab,
                                    onSelectDollTab = { tab ->
                                        dollHeadTab = tab
                                        if (drawerState == TryOnDrawerState.COLLAPSED) {
                                            drawerState = TryOnDrawerState.HALF
                                        }
                                    },
                                    onSelectBaseTab = { tab ->
                                        baseStemTab = tab
                                        if (drawerState == TryOnDrawerState.COLLAPSED) {
                                            drawerState = TryOnDrawerState.HALF
                                        }
                                    }
                                )
                            }

                            if (drawerState != TryOnDrawerState.COLLAPSED) {
                                TryOnControlsPanel(
                                    state = state,
                                    activeAsset = activeAsset,
                                    activeCustomProfile = activeCustomProfile,
                                    effectiveProfile = effectiveProfileForRender,
                                    selectedDollTab = dollHeadTab,
                                    selectedBaseTab = baseStemTab,
                                    canUndoMask = undoMaskBmp != null && activeCustomProfile != null,
                                    expandRatio = expandRatioState,
                                    featherRatio = featherRatioState,
                                    onContourAdjustChange = handleContourSliderChange,
                                    onRunAiAutoDetect = viewModel::runAiAutoDetectOnActiveHead,
                                    onUpdateConfig = viewModel::updateTryOnConfig,
                                    onApplyToWorkspace = { all -> viewModel.applyTryOnParametersToWorkspace(all) },
                                    onNavigateBack = onNavigateBackToWorkspace,
                                    onImportHeadPhoto = { headPhotoPicker.launch("image/*") },
                                    onDeleteHead = { id -> viewModel.deleteSavedDollHead(id) },
                                    onMirrorLeftSocketToRight = {
                                        applySocketPairUpdate { (left, _) ->
                                            val mirrored = left.copy(
                                                centerX = (1f - left.centerX).coerceIn(0.5f, 0.92f),
                                                tiltDeg = -left.tiltDeg
                                            )
                                            left to mirrored
                                        }
                                    },
                                    onUpdateSockets = applySocketPairUpdate,
                                    onToggleAnchorCutout = { enabled ->
                                        viewModel.updateActiveDollHeadProfile { it.copy(useAnchorBoxes = enabled) }
                                    },
                                    onUndoMask = handleUndoMask,
                                    onResetSocketAndMask = handleResetAllMask,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    ExportCompleteDialogHost(
        lastExport = state.lastExport,
        exportErrorMessage = state.exportErrorMessage,
        viewModel = viewModel
    )
}

private fun computeMaskDimensions(headBmp: Bitmap?): Pair<Int, Int> {
    if (headBmp == null || headBmp.width <= 0 || headBmp.height <= 0) return 800 to 600
    val maxDim = max(headBmp.width, headBmp.height)
    if (maxDim <= 1280) {
        return headBmp.width.coerceAtLeast(128) to headBmp.height.coerceAtLeast(128)
    }
    val maxSide = 1280f
    return if (headBmp.width >= headBmp.height) {
        1280 to (headBmp.height * maxSide / headBmp.width).roundToInt().coerceIn(128, 1280)
    } else {
        (headBmp.width * maxSide / headBmp.height).roundToInt().coerceIn(128, 1280) to 1280
    }
}

@Composable
private fun TryOnAssetChip(
    asset: EyeAsset,
    selected: Boolean,
    onSelect: () -> Unit
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    val req = remember(asset.localBitmapPath) {
        ImageRequest.Builder(context)
            .data(File(asset.localBitmapPath))
            .size(96)
            .build()
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) palette.primary.copy(alpha = 0.14f) else palette.cardBackground,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 0.7.dp,
            color = if (selected) palette.primary else palette.divider
        ),
        modifier = Modifier.clickable(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AsyncImage(
                model = req,
                contentDescription = asset.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(palette.surfaceElevated.copy(alpha = 0.5f))
            )
            Column {
                Text(
                    text = "${asset.code} ${asset.name}",
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) palette.primary else palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${"%.1f".format(asset.nominalDiameterMm)}mm · ${(asset.irisRatio * 100).roundToInt()}%",
                    fontSize = 10.sp,
                    color = palette.textSecondary
                )
            }
        }
    }
}

@Composable
private fun TryOnDrawerCategoryTabs(
    subMode: TryOnSubMode,
    selectedDollTab: DollHeadTab,
    selectedBaseTab: BaseStemTab,
    onSelectDollTab: (DollHeadTab) -> Unit,
    onSelectBaseTab: (BaseStemTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        if (subMode == TryOnSubMode.DOLL_HEAD_TRY_ON) {
            DollHeadTab.entries.forEach { tab ->
                val sel = tab == selectedDollTab
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (sel) palette.primary.copy(alpha = 0.14f) else palette.surfaceElevated.copy(alpha = 0.7f),
                    border = BorderStroke(
                        width = if (sel) 1.2.dp else 0.6.dp,
                        color = if (sel) palette.primary else palette.divider
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectDollTab(tab) }
                ) {
                    Text(
                        text = tab.label,
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        color = if (sel) palette.primary else palette.textPrimary,
                        maxLines = 1,
                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 8.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        } else {
            BaseStemTab.entries.forEach { tab ->
                val sel = tab == selectedBaseTab
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (sel) palette.primary.copy(alpha = 0.14f) else palette.surfaceElevated.copy(alpha = 0.7f),
                    border = BorderStroke(
                        width = if (sel) 1.2.dp else 0.6.dp,
                        color = if (sel) palette.primary else palette.divider
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectBaseTab(tab) }
                ) {
                    Text(
                        text = tab.label,
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        color = if (sel) palette.primary else palette.textPrimary,
                        maxLines = 1,
                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 8.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun TryOnInteractiveViewport(
    tryOn: TryOnConfig,
    activeProfile: SavedDollHeadProfile,
    customHeadBitmap: Bitmap?,
    brushMaskBitmap: Bitmap?,
    pendingStrokeBitmap: Bitmap?,
    socketShadowBitmap: Bitmap?,
    decontaminatedHeadBitmap: Bitmap?,
    brushRedrawNonce: Int,
    leftEyeBitmap: Bitmap?,
    rightEyeBitmap: Bitmap?,
    viewportZoom: Float,
    viewportPan: Offset,
    isPanningCanvas: Boolean,
    isDrawerCollapsed: Boolean,
    showFullscreenToggle: Boolean,
    onZoomChange: (Float) -> Unit,
    onPanChange: (Offset) -> Unit,
    onTogglePanMode: () -> Unit,
    onResetView: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onUpdateConfig: ((TryOnConfig) -> TryOnConfig) -> Unit,
    onUpdateSockets: ((Pair<EyeSocketAnchorBox, EyeSocketAnchorBox>) -> Pair<EyeSocketAnchorBox, EyeSocketAnchorBox>) -> Unit,
    onBrushStart: (SocketCutoutToolMode) -> Unit,
    onBrushStep: (SocketCutoutToolMode, Float, Float, Float, Float, Float) -> Unit,
    onBrushEnd: (SocketCutoutToolMode) -> Unit,
    onInteractingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val density = LocalDensity.current
    var canvasWidthPx by remember { mutableFloatStateOf(1f) }
    var canvasHeightPx by remember { mutableFloatStateOf(1f) }

    val latestTryOn by rememberUpdatedState(tryOn)
    val latestProfile by rememberUpdatedState(activeProfile)
    val latestCustomHeadBmp by rememberUpdatedState(customHeadBitmap)
    val latestZoom by rememberUpdatedState(viewportZoom)
    val latestPan by rememberUpdatedState(viewportPan)
    val latestIsPanning by rememberUpdatedState(isPanningCanvas)
    val latestOnZoomChange by rememberUpdatedState(onZoomChange)
    val latestOnPanChange by rememberUpdatedState(onPanChange)
    val latestOnUpdateConfig by rememberUpdatedState(onUpdateConfig)
    val latestOnUpdateSockets by rememberUpdatedState(onUpdateSockets)
    val latestOnBrushStart by rememberUpdatedState(onBrushStart)
    val latestOnBrushStep by rememberUpdatedState(onBrushStep)
    val latestOnBrushEnd by rememberUpdatedState(onBrushEnd)
    val latestOnInteracting by rememberUpdatedState(onInteractingChange)

    val handleHitRadiusPx = with(density) { 28.dp.toPx() }
    var activeAnchorTargetIsRight by remember { mutableStateOf(false) }
    var activeAnchorHandleIdx by remember { mutableIntStateOf(-1) }
    var lastBrushNorm by remember { mutableStateOf<Offset?>(null) }

    val screenToCanvas: (Offset) -> Offset = { pt ->
        val z = latestZoom.coerceAtLeast(1f)
        val p = latestPan
        val cx = canvasWidthPx * 0.5f
        val cy = canvasHeightPx * 0.5f
        Offset(
            x = cx + (pt.x - cx - p.x) / z,
            y = cy + (pt.y - cy - p.y) / z
        )
    }

    val clampPanForZoom: (Offset, Float) -> Offset = { pan, z ->
        if (z <= 1.02f) {
            Offset.Zero
        } else {
            val maxX = canvasWidthPx * (z - 1f) * 0.5f + canvasWidthPx * 0.10f
            val maxY = canvasHeightPx * (z - 1f) * 0.5f + canvasHeightPx * 0.10f
            Offset(
                x = pan.x.coerceIn(-maxX, maxX),
                y = pan.y.coerceIn(-maxY, maxY)
            )
        }
    }

    val hasAnyDetectedSocket = activeProfile.hasDetectedLeftSocket || activeProfile.hasDetectedRightSocket
    val isCustomHead = customHeadBitmap != null && !customHeadBitmap.isRecycled

    val hintText = when {
        isPanningCanvas && viewportZoom > 1.02f ->
            "移图查看中：单指平移视图 · 双指缩放画布"
        tryOn.subMode == TryOnSubMode.BASE_AND_STEM ->
            if (tryOn.catchlightStyle == CatchlightStyle.NONE) "已选无高光 · 按原图轮廓与底座贴合显示"
            else "手指拖动可旋转高光方向，检视折射与带柄折弯"
        tryOn.cutoutToolMode == SocketCutoutToolMode.ADJUST_EYES ->
            if (isCustomHead && !activeProfile.useAnchorBoxes && !hasAnyDetectedSocket) {
                "请先切到「涂抹自动识别」涂抹娃头左右眼眶"
            } else {
                "${tryOn.eyeAdjustTarget.displayName}：单指移眼珠 · 双指捏合缩放/旋转"
            }
        tryOn.cutoutToolMode == SocketCutoutToolMode.SMART_BRUSH ->
            "在眼睛区域轻涂一笔，松手自动识别并把眼珠嵌进头里"
        tryOn.cutoutToolMode == SocketCutoutToolMode.BRUSH_ERASER ->
            "手动精细擦除眼眶边缘照片"
        tryOn.cutoutToolMode == SocketCutoutToolMode.BRUSH_RESTORE ->
            "在照片上涂抹恢复被擦除的眼皮边缘"
        else -> "拖动红/蓝眼眶控制点微调眼睑轮廓"
    }

    val isTransformMode = tryOn.subMode == TryOnSubMode.DOLL_HEAD_TRY_ON &&
        tryOn.cutoutToolMode == SocketCutoutToolMode.ADJUST_EYES

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (palette.isDark) Color(0xFF14161D) else Color(0xFFEEF1F7))
            .clipToBounds()
            .onSizeChanged {
                canvasWidthPx = it.width.toFloat().coerceAtLeast(1f)
                canvasHeightPx = it.height.toFloat().coerceAtLeast(1f)
            }
            .pointerInput(isTransformMode, isPanningCanvas, tryOn.subMode, tryOn.cutoutToolMode, activeProfile.id) {
                if (isPanningCanvas) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        latestOnInteracting(true)
                        try {
                            do {
                                val event = awaitPointerEvent()
                                val pan = event.calculatePan()
                                val zoom = event.calculateZoom()
                                if (pan != Offset.Zero || abs(zoom - 1f) > 0.002f) {
                                    val nextZoom = (latestZoom * zoom).coerceIn(1f, 3.5f)
                                    val nextPan = clampPanForZoom(latestPan + pan, nextZoom)
                                    latestOnZoomChange(nextZoom)
                                    latestOnPanChange(nextPan)
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            latestOnInteracting(false)
                        }
                    }
                } else if (isTransformMode) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        latestOnInteracting(true)
                        try {
                            do {
                                val event = awaitPointerEvent()
                                val pan = event.calculatePan()
                                val zoom = event.calculateZoom()
                                val rotation = event.calculateRotation()
                                val moved = pan != Offset.Zero || abs(zoom - 1f) > 0.002f || abs(rotation) > 0.1f
                                if (moved) {
                                    val zScale = latestZoom.coerceAtLeast(1f)
                                    val dx = pan.x / (canvasWidthPx * 0.16f * zScale).coerceAtLeast(24f)
                                    val dy = pan.y / (canvasHeightPx * 0.16f * zScale).coerceAtLeast(24f)
                                    latestOnUpdateConfig { cfg ->
                                        when (cfg.eyeAdjustTarget) {
                                            EyeAdjustTarget.BOTH -> cfg.copy(
                                                gazeX = (cfg.gazeX + dx).coerceIn(-1.2f, 1.2f),
                                                gazeY = (cfg.gazeY + dy).coerceIn(-1.2f, 1.2f),
                                                eyeScaleMultiplier = (cfg.eyeScaleMultiplier * zoom).coerceIn(0.45f, 2.2f),
                                                leftEyeRotationDeg = (cfg.leftEyeRotationDeg + rotation).coerceIn(-180f, 180f),
                                                rightEyeRotationDeg = (cfg.rightEyeRotationDeg + rotation).coerceIn(-180f, 180f)
                                            )
                                            EyeAdjustTarget.LEFT_ONLY -> cfg.copy(
                                                leftEyeOffsetX = (cfg.leftEyeOffsetX + dx).coerceIn(-1.2f, 1.2f),
                                                leftEyeOffsetY = (cfg.leftEyeOffsetY + dy).coerceIn(-1.2f, 1.2f),
                                                leftEyeScale = (cfg.leftEyeScale * zoom).coerceIn(0.45f, 2.2f),
                                                leftEyeRotationDeg = (cfg.leftEyeRotationDeg + rotation).coerceIn(-180f, 180f)
                                            )
                                            EyeAdjustTarget.RIGHT_ONLY -> cfg.copy(
                                                rightEyeOffsetX = (cfg.rightEyeOffsetX + dx).coerceIn(-1.2f, 1.2f),
                                                rightEyeOffsetY = (cfg.rightEyeOffsetY + dy).coerceIn(-1.2f, 1.2f),
                                                rightEyeScale = (cfg.rightEyeScale * zoom).coerceIn(0.45f, 2.2f),
                                                rightEyeRotationDeg = (cfg.rightEyeRotationDeg + rotation).coerceIn(-180f, 180f)
                                            )
                                        }
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            latestOnInteracting(false)
                        }
                    }
                } else {
                    detectDragGestures(
                        onDragStart = { downOffset ->
                            latestOnInteracting(true)
                            val mappedDown = screenToCanvas(downOffset)
                            val cur = latestTryOn
                            if (cur.subMode == TryOnSubMode.DOLL_HEAD_TRY_ON) {
                                val faceRect = TryOnStudioRenderer.computeDollHeadFaceRect(
                                    RectF(0f, 0f, canvasWidthPx, canvasHeightPx),
                                    latestCustomHeadBmp
                                )
                                when (cur.cutoutToolMode) {
                                    SocketCutoutToolMode.ANCHOR_OVAL -> {
                                        val prof = latestProfile
                                        val leftPts = TryOnStudioRenderer.anchorHandlePoints(prof.leftSocket, faceRect)
                                        val rightPts = TryOnStudioRenderer.anchorHandlePoints(prof.rightSocket, faceRect)
                                        var bestDist = handleHitRadiusPx / latestZoom.coerceAtLeast(1f)
                                        var bestRight = false
                                        var bestIdx = -1
                                        for ((idx, pt) in leftPts.withIndex()) {
                                            val d = hypot(mappedDown.x - pt.first, mappedDown.y - pt.second)
                                            if (d < bestDist) {
                                                bestDist = d
                                                bestRight = false
                                                bestIdx = idx
                                            }
                                        }
                                        for ((idx, pt) in rightPts.withIndex()) {
                                            val d = hypot(mappedDown.x - pt.first, mappedDown.y - pt.second)
                                            if (d < bestDist) {
                                                bestDist = d
                                                bestRight = true
                                                bestIdx = idx
                                            }
                                        }
                                        activeAnchorTargetIsRight = bestRight
                                        activeAnchorHandleIdx = bestIdx
                                    }
                                    SocketCutoutToolMode.SMART_BRUSH,
                                    SocketCutoutToolMode.BRUSH_ERASER,
                                    SocketCutoutToolMode.BRUSH_RESTORE -> {
                                        latestOnBrushStart(cur.cutoutToolMode)
                                        val nx = ((mappedDown.x - faceRect.left) / faceRect.width()).coerceIn(0f, 1f)
                                        val ny = ((mappedDown.y - faceRect.top) / faceRect.height()).coerceIn(0f, 1f)
                                        lastBrushNorm = Offset(nx, ny)
                                        latestOnBrushStep(cur.cutoutToolMode, nx, ny, nx, ny, cur.brushRadiusNorm)
                                    }
                                    SocketCutoutToolMode.ADJUST_EYES -> Unit
                                }
                            }
                        },
                        onDragEnd = {
                            latestOnInteracting(false)
                            lastBrushNorm = null
                            activeAnchorHandleIdx = -1
                            val mode = latestTryOn.cutoutToolMode
                            if (latestTryOn.subMode == TryOnSubMode.DOLL_HEAD_TRY_ON &&
                                (mode == SocketCutoutToolMode.SMART_BRUSH ||
                                    mode == SocketCutoutToolMode.BRUSH_ERASER ||
                                    mode == SocketCutoutToolMode.BRUSH_RESTORE)
                            ) {
                                latestOnBrushEnd(mode)
                            }
                        },
                        onDragCancel = {
                            latestOnInteracting(false)
                            lastBrushNorm = null
                            activeAnchorHandleIdx = -1
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val cur = latestTryOn
                            val z = latestZoom.coerceAtLeast(1f)
                            val adjDrag = dragAmount / z
                            if (cur.subMode == TryOnSubMode.BASE_AND_STEM) {
                                latestOnUpdateConfig { cfg ->
                                    cfg.copy(
                                        lightAngleDeg = cfg.lightAngleDeg + adjDrag.x * 0.45f,
                                        lightElevation = (cfg.lightElevation - adjDrag.y / canvasHeightPx * 0.9f)
                                            .coerceIn(0.15f, 0.95f)
                                    )
                                }
                                return@detectDragGestures
                            }

                            val faceRect = TryOnStudioRenderer.computeDollHeadFaceRect(
                                RectF(0f, 0f, canvasWidthPx, canvasHeightPx),
                                latestCustomHeadBmp
                            )
                            when (cur.cutoutToolMode) {
                                SocketCutoutToolMode.ANCHOR_OVAL -> {
                                    val hIdx = activeAnchorHandleIdx
                                    if (hIdx >= 0) {
                                        val dxNorm = adjDrag.x / faceRect.width().coerceAtLeast(1f)
                                        val dyNorm = adjDrag.y / faceRect.height().coerceAtLeast(1f)
                                        latestOnUpdateSockets { (left, right) ->
                                            val target = if (activeAnchorTargetIsRight) right else left
                                            val rad = Math.toRadians(target.tiltDeg.toDouble())
                                            val cosA = cos(rad).toFloat()
                                            val sinA = sin(rad).toFloat()
                                            val rotDx = dxNorm * cosA + dyNorm * sinA
                                            val rotDy = -dxNorm * sinA + dyNorm * cosA

                                            val edited = when (hIdx) {
                                                0 -> target.copy(
                                                    centerX = (target.centerX + dxNorm).coerceIn(0.08f, 0.92f),
                                                    centerY = (target.centerY + dyNorm).coerceIn(0.08f, 0.92f)
                                                )
                                                1 -> target.copy(halfWidth = (target.halfWidth - rotDx).coerceIn(0.04f, 0.28f))
                                                2 -> target.copy(halfWidth = (target.halfWidth + rotDx).coerceIn(0.04f, 0.28f))
                                                3 -> target.copy(halfHeight = (target.halfHeight - rotDy).coerceIn(0.025f, 0.24f))
                                                4 -> target.copy(halfHeight = (target.halfHeight + rotDy).coerceIn(0.025f, 0.24f))
                                                else -> target
                                            }
                                            if (activeAnchorTargetIsRight) left to edited else edited to right
                                        }
                                    }
                                }
                                SocketCutoutToolMode.SMART_BRUSH,
                                SocketCutoutToolMode.BRUSH_ERASER,
                                SocketCutoutToolMode.BRUSH_RESTORE -> {
                                    val pos = screenToCanvas(change.position)
                                    val nx = ((pos.x - faceRect.left) / faceRect.width()).coerceIn(0f, 1f)
                                    val ny = ((pos.y - faceRect.top) / faceRect.height()).coerceIn(0f, 1f)
                                    val prev = lastBrushNorm ?: Offset(nx, ny)
                                    lastBrushNorm = Offset(nx, ny)
                                    latestOnBrushStep(cur.cutoutToolMode, prev.x, prev.y, nx, ny, cur.brushRadiusNorm)
                                }
                                SocketCutoutToolMode.ADJUST_EYES -> Unit
                            }
                        }
                    )
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            @Suppress("UNUSED_EXPRESSION")
            brushRedrawNonce

            val bounds = RectF(0f, 0f, size.width, size.height)
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                val saveCount = nc.save()
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                nc.translate(cx + viewportPan.x, cy + viewportPan.y)
                nc.scale(viewportZoom, viewportZoom)
                nc.translate(-cx, -cy)
                if (tryOn.subMode == TryOnSubMode.BASE_AND_STEM) {
                    TryOnStudioRenderer.drawBaseAndStemAssemblyCanvas(
                        canvas = nc,
                        bounds = bounds,
                        config = tryOn,
                        leftEyeBitmap = leftEyeBmpOrNull(leftEyeBitmap),
                        rightEyeBitmap = leftEyeBmpOrNull(rightEyeBitmap),
                        isDarkSurface = palette.isDark
                    )
                } else {
                    TryOnStudioRenderer.drawDollHeadTryOnCanvas(
                        canvas = nc,
                        bounds = bounds,
                        config = tryOn,
                        activeProfile = activeProfile,
                        customHeadBitmap = customHeadBitmap,
                        customBrushMaskBitmap = brushMaskBitmap,
                        leftEyeBitmap = leftEyeBmpOrNull(leftEyeBitmap),
                        rightEyeBitmap = leftEyeBmpOrNull(rightEyeBitmap),
                        showInteractiveGuides = true,
                        isDarkSurface = palette.isDark,
                        pendingStrokeBitmap = pendingStrokeBitmap,
                        cachedSocketShadowBitmap = socketShadowBitmap,
                        cachedDecontaminatedHeadBitmap = decontaminatedHeadBitmap
                    )
                }
                nc.restoreToCount(saveCount)
            }
        }

        // Top-right floating viewport zoom & fullscreen HUD
        Surface(
            color = palette.cardBackground.copy(alpha = 0.88f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(0.6.dp, palette.divider),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                listOf(1.0f to "1x", 1.8f to "1.8x", 2.8f to "2.8x", 3.5f to "3.5x").forEach { (presetZoom, label) ->
                    val active = abs(viewportZoom - presetZoom) < 0.15f
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (active) palette.primary.copy(alpha = 0.16f) else Color.Transparent,
                        modifier = Modifier.clickable {
                            if (presetZoom <= 1.02f) {
                                onResetView()
                            } else {
                                onZoomChange(presetZoom)
                                val nextPan = if (latestTryOn.subMode == TryOnSubMode.DOLL_HEAD_TRY_ON &&
                                    abs(viewportZoom - 1f) < 0.05f &&
                                    viewportPan == Offset.Zero
                                ) {
                                    val faceRect = TryOnStudioRenderer.computeDollHeadFaceRect(
                                        RectF(0f, 0f, canvasWidthPx, canvasHeightPx),
                                        latestCustomHeadBmp
                                    )
                                    val eyeMidNormX = (latestProfile.leftSocket.centerX + latestProfile.rightSocket.centerX) * 0.5f
                                    val eyeMidNormY = (latestProfile.leftSocket.centerY + latestProfile.rightSocket.centerY) * 0.5f
                                    val eyeX = faceRect.left + eyeMidNormX * faceRect.width()
                                    val eyeY = faceRect.top + eyeMidNormY * faceRect.height()
                                    val cx = canvasWidthPx * 0.5f
                                    val cy = canvasHeightPx * 0.5f
                                    clampPanForZoom(
                                        Offset((cx - eyeX) * presetZoom, (cy - eyeY) * presetZoom),
                                        presetZoom
                                    )
                                } else {
                                    clampPanForZoom(viewportPan, presetZoom)
                                }
                                onPanChange(nextPan)
                            }
                        }
                    ) {
                        Text(
                            text = label,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) palette.primary else palette.textPrimary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
                if (viewportZoom > 1.02f) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isPanningCanvas) palette.primary else palette.surfaceElevated,
                        modifier = Modifier.clickable(onClick = onTogglePanMode)
                    ) {
                        Text(
                            text = "移图",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isPanningCanvas) Color.White else palette.textPrimary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
                if (showFullscreenToggle) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isDrawerCollapsed) palette.primary.copy(alpha = 0.16f) else Color.Transparent,
                        modifier = Modifier.clickable(onClick = onToggleFullscreen)
                    ) {
                        Text(
                            text = if (isDrawerCollapsed) "还原" else "全屏",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDrawerCollapsed) palette.primary else palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        // Bottom status & quick-action pill
        Surface(
            color = palette.cardBackground.copy(alpha = 0.88f),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = hintText,
                    fontSize = 10.sp,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (tryOn.subMode == TryOnSubMode.DOLL_HEAD_TRY_ON &&
                    tryOn.cutoutToolMode == SocketCutoutToolMode.ADJUST_EYES &&
                    (!isCustomHead || activeProfile.useAnchorBoxes || hasAnyDetectedSocket)
                ) {
                    Text(
                        text = tryOn.eyeAdjustTarget.displayName,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.primary,
                        modifier = Modifier.clickable {
                            val entries = EyeAdjustTarget.entries
                            val next = entries[(tryOn.eyeAdjustTarget.ordinal + 1) % entries.size]
                            onUpdateConfig { it.copy(eyeAdjustTarget = next) }
                        }
                    )
                }
                if (tryOn.subMode == TryOnSubMode.DOLL_HEAD_TRY_ON &&
                    tryOn.cutoutToolMode == SocketCutoutToolMode.SMART_BRUSH &&
                    hasAnyDetectedSocket
                ) {
                    Text(
                        text = "✨ 去调整眼珠",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.primary,
                        modifier = Modifier.clickable {
                            onUpdateConfig { it.copy(cutoutToolMode = SocketCutoutToolMode.ADJUST_EYES) }
                        }
                    )
                } else if (tryOn.subMode == TryOnSubMode.DOLL_HEAD_TRY_ON &&
                    (abs(tryOn.gazeX) > 0.01f || abs(tryOn.gazeY) > 0.01f ||
                        abs(tryOn.leftEyeOffsetX) > 0.01f || abs(tryOn.leftEyeOffsetY) > 0.01f ||
                        abs(tryOn.rightEyeOffsetX) > 0.01f || abs(tryOn.rightEyeOffsetY) > 0.01f ||
                        abs(tryOn.eyeScaleMultiplier - 1f) > 0.02f)
                ) {
                    Text(
                        text = "回正",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.primary,
                        modifier = Modifier.clickable {
                            onUpdateConfig {
                                it.copy(
                                    gazeX = 0f,
                                    gazeY = 0f,
                                    eyeScaleMultiplier = 1f,
                                    leftEyeOffsetX = 0f,
                                    leftEyeOffsetY = 0f,
                                    rightEyeOffsetX = 0f,
                                    rightEyeOffsetY = 0f,
                                    leftEyeScale = 1f,
                                    rightEyeScale = 1f
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}

private fun leftEyeBmpOrNull(bmp: Bitmap?): Bitmap? = if (bmp != null && !bmp.isRecycled) bmp else null

private fun applyBrushLineSegmentToMask(
    mask: Bitmap,
    x0Norm: Float,
    y0Norm: Float,
    x1Norm: Float,
    y1Norm: Float,
    isErase: Boolean,
    brushRadiusNorm: Float,
    softFeather: Boolean
) {
    if (mask.isRecycled) return
    val canvas = NativeCanvas(mask)
    val x0 = x0Norm * mask.width
    val y0 = y0Norm * mask.height
    val x1 = x1Norm * mask.width
    val y1 = y1Norm * mask.height
    val maxSide = max(mask.width, mask.height).toFloat()
    val r = (brushRadiusNorm.coerceIn(0.01f, 0.12f) * maxSide).coerceAtLeast(4f)
    val dist = hypot(x1 - x0, y1 - y0)
    val steps = (dist / max(2f, r * 0.35f)).roundToInt().coerceIn(1, 24)

    val paint = NativePaint(NativePaint.ANTI_ALIAS_FLAG)
    for (s in 0..steps) {
        val t = s.toFloat() / steps.toFloat()
        val cx = x0 + (x1 - x0) * t
        val cy = y0 + (y1 - y0) * t
        if (isErase) {
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_OVER)
            if (softFeather) {
                paint.shader = RadialGradient(
                    cx,
                    cy,
                    r,
                    intArrayOf(NativeColor.BLACK, NativeColor.BLACK, NativeColor.TRANSPARENT),
                    floatArrayOf(0f, 0.62f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                paint.shader = null
                paint.color = NativeColor.BLACK
            }
        } else {
            paint.shader = null
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        canvas.drawCircle(cx, cy, r, paint)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TryOnControlsPanel(
    state: WorkspaceUiState,
    activeAsset: EyeAsset?,
    activeCustomProfile: SavedDollHeadProfile?,
    effectiveProfile: SavedDollHeadProfile,
    selectedDollTab: DollHeadTab,
    selectedBaseTab: BaseStemTab,
    canUndoMask: Boolean,
    expandRatio: Float,
    featherRatio: Float,
    onContourAdjustChange: (expandRatio: Float, featherRatio: Float) -> Unit,
    onRunAiAutoDetect: () -> Unit,
    onUpdateConfig: ((TryOnConfig) -> TryOnConfig) -> Unit,
    onApplyToWorkspace: (applyToAll: Boolean) -> Unit,
    onNavigateBack: () -> Unit,
    onImportHeadPhoto: () -> Unit,
    onDeleteHead: (String) -> Unit,
    onMirrorLeftSocketToRight: () -> Unit,
    onUpdateSockets: ((Pair<EyeSocketAnchorBox, EyeSocketAnchorBox>) -> Pair<EyeSocketAnchorBox, EyeSocketAnchorBox>) -> Unit,
    onToggleAnchorCutout: (Boolean) -> Unit,
    onUndoMask: () -> Unit,
    onResetSocketAndMask: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val tryOn = state.tryOnConfig

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (tryOn.subMode == TryOnSubMode.DOLL_HEAD_TRY_ON) {
            when (selectedDollTab) {
                DollHeadTab.HEAD_SOCKET -> {
                    StudioCard(title = "娃头底图与像素级 AI 抠眼眶") {
                        StudioPrimaryButton(
                            text = "+ 上传娃头照片（自动裁剪正脸 + 像素级抠眼）",
                            onClick = onImportHeadPhoto,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (activeCustomProfile != null) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                StudioPrimaryButton(
                                    text = "✨ AI 一键自动抠眼眶",
                                    secondary = true,
                                    onClick = onRunAiAutoDetect,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = onResetSocketAndMask,
                                    modifier = Modifier.weight(0.7f)
                                ) {
                                    Text("清空重来", fontSize = 11.sp, maxLines = 1)
                                }
                            }
                            if (activeCustomProfile.baseAiMaskPath != null ||
                                activeCustomProfile.leftEyeContour.isNotEmpty() ||
                                activeCustomProfile.rightEyeContour.isNotEmpty()
                            ) {
                                Spacer(Modifier.height(6.dp))
                                val methodTag = when (activeCustomProfile.autoDetectMethod) {
                                    "AI_EXACT" -> "AI 像素级贴合已就绪"
                                    "CV_EXACT" -> "视觉像素级贴合已就绪"
                                    "AI_CONTOUR" -> "AI 人脸眼廓识别已就绪"
                                    "CV_SYMMETRY" -> "对称轮廓视觉识别已就绪"
                                    else -> "像素级轮廓遮罩已就绪"
                                }
                                Text(methodTag, fontSize = 11.sp, color = palette.primary, fontWeight = FontWeight.Medium)
                                StudioSliderRow(
                                    label = "AI 眼眶精准微调（收缩/扩张）",
                                    valueText = "${if (expandRatio >= 0f) "+" else ""}${(expandRatio * 100).roundToInt()}%",
                                    value = expandRatio,
                                    valueRange = -0.18f..0.24f,
                                    onValueChange = { nextExp -> onContourAdjustChange(nextExp, featherRatio) }
                                )
                                StudioSliderRow(
                                    label = "边缘羽化柔和度",
                                    valueText = "${(featherRatio * 100).roundToInt()}%",
                                    value = featherRatio,
                                    valueRange = 0f..0.20f,
                                    onValueChange = { nextFeather -> onContourAdjustChange(expandRatio, nextFeather) }
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))

                        if (state.savedDollHeads.isNotEmpty()) {
                            Text("我的实拍娃头库", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                            Spacer(Modifier.height(4.dp))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(state.savedDollHeads, key = { it.id }) { prof ->
                                    val isSel = prof.id == tryOn.activeCustomHeadId
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isSel) palette.primary.copy(alpha = 0.14f) else palette.surfaceElevated,
                                        border = BorderStroke(if (isSel) 1.5.dp else 0.7.dp, if (isSel) palette.primary else palette.divider),
                                        modifier = Modifier.clickable {
                                            val nextTool = if (!prof.hasDetectedLeftSocket && !prof.hasDetectedRightSocket && !prof.useAnchorBoxes) {
                                                SocketCutoutToolMode.SMART_BRUSH
                                            } else {
                                                SocketCutoutToolMode.ADJUST_EYES
                                            }
                                            onUpdateConfig {
                                                it.copy(
                                                    activeCustomHeadId = prof.id,
                                                    cutoutToolMode = nextTool
                                                )
                                            }
                                        }
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                        ) {
                                            Text(
                                                prof.name,
                                                fontSize = 11.sp,
                                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                                color = if (isSel) palette.primary else palette.textPrimary
                                            )
                                            IconButton(
                                                onClick = { onDeleteHead(prof.id) },
                                                modifier = Modifier.size(22.dp)
                                            ) {
                                                Icon(Icons.Rounded.Close, contentDescription = "删除娃头", modifier = Modifier.size(13.dp))
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }

                        if (activeCustomProfile == null) {
                            Text(
                                "当前画布为空白占位示意图，点击上方「+ 上传娃头照片」即可替换为实拍娃头",
                                fontSize = 11.sp,
                                color = palette.textSecondary
                            )
                        }

                        Spacer(Modifier.height(8.dp))
                        Text("修补工具（自动抠眼后可微调边缘或切去调眼珠）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            SocketCutoutToolMode.entries.forEach { mode ->
                                StudioChip(
                                    label = mode.displayName,
                                    selected = tryOn.cutoutToolMode == mode,
                                    onClick = { onUpdateConfig { it.copy(cutoutToolMode = mode) } }
                                )
                            }
                        }

                        if (tryOn.cutoutToolMode == SocketCutoutToolMode.SMART_BRUSH ||
                            tryOn.cutoutToolMode == SocketCutoutToolMode.BRUSH_ERASER ||
                            tryOn.cutoutToolMode == SocketCutoutToolMode.BRUSH_RESTORE
                        ) {
                            Spacer(Modifier.height(6.dp))
                            StudioSliderRow(
                                label = "画笔粗细",
                                valueText = "${(tryOn.brushRadiusNorm * 100).roundToInt()}%",
                                value = tryOn.brushRadiusNorm,
                                valueRange = 0.012f..0.090f,
                                onValueChange = { v -> onUpdateConfig { it.copy(brushRadiusNorm = v) } }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = onUndoMask,
                                    enabled = canUndoMask,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("撤销上一步", fontSize = 11.sp, maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = onResetSocketAndMask,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("清空遮罩重画", fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        } else if (tryOn.cutoutToolMode == SocketCutoutToolMode.ANCHOR_OVAL) {
                            Spacer(Modifier.height(6.dp))
                            if (activeCustomProfile != null) {
                                StudioSwitchRow(
                                    title = "叠加四点椭圆选区",
                                    subtitle = "关闭时仅使用涂抹识别遮罩",
                                    checked = activeCustomProfile.useAnchorBoxes,
                                    onCheckedChange = onToggleAnchorCutout
                                )
                            }
                            StudioSliderRow(
                                label = "左眼眶倾斜角",
                                valueText = "${"%.0f".format(effectiveProfile.leftSocket.tiltDeg)}°",
                                value = effectiveProfile.leftSocket.tiltDeg,
                                valueRange = -30f..30f,
                                onValueChange = { deg ->
                                    onUpdateSockets { (l, r) -> l.copy(tiltDeg = deg) to r }
                                }
                            )
                            StudioSliderRow(
                                label = "眼眶边缘羽化",
                                valueText = "${(effectiveProfile.leftSocket.featherRatio * 100).roundToInt()}%",
                                value = effectiveProfile.leftSocket.featherRatio,
                                valueRange = 0f..0.20f,
                                onValueChange = { f ->
                                    onUpdateSockets { (l, r) -> l.copy(featherRatio = f) to r.copy(featherRatio = f) }
                                }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(onClick = onMirrorLeftSocketToRight, modifier = Modifier.weight(1f)) {
                                    Text("左眶镜像到右眶", fontSize = 11.sp, maxLines = 1)
                                }
                                OutlinedButton(onClick = onResetSocketAndMask, modifier = Modifier.weight(1f)) {
                                    Text("清空重置", fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }

                DollHeadTab.EYE_ADJUST -> {
                    StudioCard(title = "随时微调眼珠位置、角度与比例") {
                        Text("随时微调对象（画布单指拖动 · 双指缩放旋转）", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        Spacer(Modifier.height(6.dp))
                        StudioSegmentedSelector(
                            options = EyeAdjustTarget.entries,
                            selected = tryOn.eyeAdjustTarget,
                            labelOf = { it.displayName },
                            onSelect = { target ->
                                onUpdateConfig {
                                    it.copy(
                                        cutoutToolMode = SocketCutoutToolMode.ADJUST_EYES,
                                        eyeAdjustTarget = target
                                    )
                                }
                            }
                        )
                        if (tryOn.cutoutToolMode != SocketCutoutToolMode.ADJUST_EYES) {
                            Spacer(Modifier.height(6.dp))
                            StudioPrimaryButton(
                                text = "切换画布手势为「调眼珠位置」",
                                secondary = true,
                                onClick = { onUpdateConfig { it.copy(cutoutToolMode = SocketCutoutToolMode.ADJUST_EYES) } },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        StudioSliderRow(
                            label = "眼珠整体缩放",
                            valueText = "${"%.2f".format(tryOn.eyeScaleMultiplier)}x",
                            value = tryOn.eyeScaleMultiplier,
                            valueRange = 0.50f..2.00f,
                            onValueChange = { v -> onUpdateConfig { it.copy(eyeScaleMultiplier = v) } }
                        )
                        StudioSliderRow(
                            label = "上眼睑眼窝投影深浅",
                            valueText = "${(tryOn.eyelidShadowIntensity * 100).roundToInt()}%",
                            value = tryOn.eyelidShadowIntensity,
                            valueRange = 0f..1f,
                            onValueChange = { v -> onUpdateConfig { it.copy(eyelidShadowIntensity = v) } }
                        )
                        StudioSliderRow(
                            label = "双瞳对眼内聚度（防外斜）",
                            valueText = "${"%.2f".format(tryOn.convergence)}",
                            value = tryOn.convergence,
                            valueRange = -0.35f..0.35f,
                            onValueChange = { v -> onUpdateConfig { it.copy(convergence = v) } }
                        )
                        StudioSliderRow(
                            label = "左右眼距微调",
                            valueText = "${(tryOn.interEyeOffsetRatio * 100).roundToInt()}%",
                            value = tryOn.interEyeOffsetRatio,
                            valueRange = -0.20f..0.20f,
                            onValueChange = { v -> onUpdateConfig { it.copy(interEyeOffsetRatio = v) } }
                        )
                        StudioSliderRow(
                            label = "左眼旋转",
                            valueText = "${tryOn.leftEyeRotationDeg.roundToInt()}°",
                            value = tryOn.leftEyeRotationDeg,
                            valueRange = -180f..180f,
                            onValueChange = { v -> onUpdateConfig { it.copy(leftEyeRotationDeg = v) } }
                        )
                        StudioSliderRow(
                            label = "右眼旋转",
                            valueText = "${tryOn.rightEyeRotationDeg.roundToInt()}°",
                            value = tryOn.rightEyeRotationDeg,
                            valueRange = -180f..180f,
                            onValueChange = { v -> onUpdateConfig { it.copy(rightEyeRotationDeg = v) } }
                        )
                        OutlinedButton(
                            onClick = {
                                onUpdateConfig {
                                    it.copy(
                                        gazeX = 0f,
                                        gazeY = 0f,
                                        eyeScaleMultiplier = 1f,
                                        leftEyeOffsetX = 0f,
                                        leftEyeOffsetY = 0f,
                                        rightEyeOffsetX = 0f,
                                        rightEyeOffsetY = 0f,
                                        leftEyeScale = 1f,
                                        rightEyeScale = 1f,
                                        convergence = 0.05f,
                                        interEyeOffsetRatio = 0f,
                                        leftEyeRotationDeg = 0f,
                                        rightEyeRotationDeg = 0f
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.CenterFocusWeak, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("一键回正视线、缩放与眼距", fontSize = 12.sp)
                        }
                    }
                }

                DollHeadTab.LIGHT_SIZE -> {
                    StudioCard(title = "高光样式与眼白底球") {
                        Text("环境反射高光样式", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            CatchlightStyle.entries.forEach { cs ->
                                StudioChip(
                                    label = cs.displayName,
                                    selected = tryOn.catchlightStyle == cs,
                                    onClick = { onUpdateConfig { it.copy(catchlightStyle = cs) } }
                                )
                            }
                        }
                        if (tryOn.catchlightStyle != CatchlightStyle.NONE) {
                            StudioSliderRow(
                                label = "高光亮度",
                                valueText = "${(tryOn.catchlightIntensity * 100).roundToInt()}%",
                                value = tryOn.catchlightIntensity,
                                valueRange = 0f..1f,
                                onValueChange = { v -> onUpdateConfig { it.copy(catchlightIntensity = v) } }
                            )
                        }

                        Spacer(Modifier.height(6.dp))
                        StudioSwitchRow(
                            title = "显示眼白底球（纯全眼原图可关）",
                            subtitle = "若上传的是含眼白的完整眼图可关闭，只显示原图嵌进眼眶",
                            checked = tryOn.showScleraBacking,
                            onCheckedChange = { checked -> onUpdateConfig { it.copy(showScleraBacking = checked) } }
                        )
                        if (tryOn.showScleraBacking) {
                            Spacer(Modifier.height(4.dp))
                            StudioSegmentedSelector(
                                options = ScleraTone.entries,
                                selected = tryOn.scleraTone,
                                labelOf = { it.displayName },
                                onSelect = { tone -> onUpdateConfig { it.copy(scleraTone = tone) } }
                            )
                        }
                    }

                    TryOnDiameterIrisCalibrationCard(
                        state = state,
                        activeAsset = activeAsset,
                        tryOn = tryOn,
                        onUpdateConfig = onUpdateConfig,
                        onApplyToWorkspace = onApplyToWorkspace,
                        onNavigateBack = onNavigateBack
                    )
                }
            }
        } else {
            when (selectedBaseTab) {
                BaseStemTab.BASE_LIGHT -> {
                    StudioCard(title = "底座 & 眼柄造型、原图与高光") {
                        Text("底座与眼柄款式", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            EyeBaseStyle.entries.forEach { st ->
                                StudioChip(
                                    label = st.displayName,
                                    selected = tryOn.baseStyle == st,
                                    onClick = { onUpdateConfig { it.copy(baseStyle = st) } }
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(tryOn.baseStyle.subtitle, fontSize = 11.sp, color = palette.textSecondary)

                        Spacer(Modifier.height(8.dp))
                        StudioSwitchRow(
                            title = "显示白色眼白底座",
                            subtitle = "关闭后可单独检视无边框原始眼珠形状",
                            checked = tryOn.showScleraBacking,
                            onCheckedChange = { checked -> onUpdateConfig { it.copy(showScleraBacking = checked) } }
                        )
                        if (tryOn.showScleraBacking) {
                            Spacer(Modifier.height(4.dp))
                            Text("眼白底座色调", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                            Spacer(Modifier.height(6.dp))
                            StudioSegmentedSelector(
                                options = ScleraTone.entries,
                                selected = tryOn.scleraTone,
                                labelOf = { it.displayName },
                                onSelect = { tone -> onUpdateConfig { it.copy(scleraTone = tone) } }
                            )
                        }

                        Spacer(Modifier.height(8.dp))
                        Text("环境反射高光样式", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            CatchlightStyle.entries.forEach { cs ->
                                StudioChip(
                                    label = cs.displayName,
                                    selected = tryOn.catchlightStyle == cs,
                                    onClick = { onUpdateConfig { it.copy(catchlightStyle = cs) } }
                                )
                            }
                        }

                        if (tryOn.catchlightStyle != CatchlightStyle.NONE) {
                            StudioSliderRow(
                                label = "高光亮度",
                                valueText = "${(tryOn.catchlightIntensity * 100).roundToInt()}%",
                                value = tryOn.catchlightIntensity,
                                valueRange = 0f..1f,
                                onValueChange = { v -> onUpdateConfig { it.copy(catchlightIntensity = v) } }
                            )
                        }

                        if (tryOn.baseStyle != EyeBaseStyle.FLAT_CABOCHON) {
                            StudioSwitchRow(
                                title = "显示带柄瞳片折弯贴合示意",
                                subtitle = "演示打印带柄瞳片如何绕过半球沿贴合到立体圆柱眼柄",
                                checked = tryOn.showPaperStemFoldGuide,
                                onCheckedChange = { checked -> onUpdateConfig { it.copy(showPaperStemFoldGuide = checked) } }
                            )
                        }
                    }
                }

                BaseStemTab.SIZE_IRIS -> {
                    TryOnDiameterIrisCalibrationCard(
                        state = state,
                        activeAsset = activeAsset,
                        tryOn = tryOn,
                        onUpdateConfig = onUpdateConfig,
                        onApplyToWorkspace = onApplyToWorkspace,
                        onNavigateBack = onNavigateBack
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TryOnDiameterIrisCalibrationCard(
    state: WorkspaceUiState,
    activeAsset: EyeAsset?,
    tryOn: TryOnConfig,
    onUpdateConfig: ((TryOnConfig) -> TryOnConfig) -> Unit,
    onApplyToWorkspace: (applyToAll: Boolean) -> Unit,
    onNavigateBack: () -> Unit
) {
    StudioCard(title = "眼珠直径与虹膜占比试戴（实时预览 + 同步回排版）") {
        val quickMm = listOf(10f, 12f, 14f, 16f, 18f, 20f)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            quickMm.forEach { mm ->
                StudioChip(
                    label = "${mm.toInt()}mm",
                    selected = abs(tryOn.previewDiameterMm - mm) < 0.1f,
                    onClick = { onUpdateConfig { it.copy(previewDiameterMm = mm) } }
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        StudioSliderRow(
            label = "眼珠外径 (mm)",
            valueText = "${"%.1f".format(tryOn.previewDiameterMm)} mm",
            value = tryOn.previewDiameterMm,
            valueRange = 3f..100f,
            onValueChange = { v -> onUpdateConfig { it.copy(previewDiameterMm = v) } }
        )
        StudioSliderRow(
            label = "虹膜占比 (黑眼珠比例)",
            valueText = "${(tryOn.previewIrisRatio * 100).roundToInt()}%",
            value = tryOn.previewIrisRatio,
            valueRange = 0.35f..0.85f,
            onValueChange = { v -> onUpdateConfig { it.copy(previewIrisRatio = v) } }
        )
        StudioSliderRow(
            label = "玻璃穹顶光学折射",
            valueText = "${"%.2f".format(tryOn.domeRefractionFactor)}x",
            value = tryOn.domeRefractionFactor,
            valueRange = 1.00f..1.22f,
            onValueChange = { v -> onUpdateConfig { it.copy(domeRefractionFactor = v) } }
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StudioPrimaryButton(
                text = if (activeAsset != null) "应用到当前眼珠" else "请先导入眼珠",
                enabled = activeAsset != null,
                onClick = { onApplyToWorkspace(false) },
                modifier = Modifier.weight(1f)
            )
            StudioPrimaryButton(
                text = "应用到全部 (${state.assets.size})",
                secondary = true,
                enabled = state.assets.isNotEmpty(),
                onClick = { onApplyToWorkspace(true) },
                modifier = Modifier.weight(1f)
            )
        }
        if (state.assets.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = onNavigateBack,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("返回排版工作台查看", fontSize = 12.sp)
            }
        }
    }
}
