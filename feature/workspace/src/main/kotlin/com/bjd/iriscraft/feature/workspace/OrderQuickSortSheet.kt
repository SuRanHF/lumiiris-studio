package com.bjd.iriscraft.feature.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.layout.AssetReorderPlanner
import com.bjd.iriscraft.core.model.EyeAsset
import java.io.File

private enum class QuickOrderTapMode(val label: String, val hint: String) {
    SWAP("点选互换", "点一下编号 1，再点编号 3，秒变 3 2 1 4"),
    INSERT("点选插队", "先点要移动的编号，再点目标位置插到它前面"),
    TAP_SEQUENCE("依次点排", "按你想要的新顺序依次点卡片（点谁谁排第 1、2、3…）")
}

private enum class QuickOrderScope(val label: String) {
    GROUPS("按分组 (1 2 3 4)"),
    ASSETS("按全部款式")
}

private data class QuickOrderCardEntry(
    val key: String,
    val originalNumber: Int,
    val title: String,
    val subtitle: String,
    val thumbPath: String,
    val secondaryThumbPath: String? = null
)

/**
 * Numbered visual grid order editor (`1 2 3 4 -> 3 2 1 4`) for both imported groups and individual
 * eye styles, supporting 2-tap instant Swap, 2-tap Insert, Tap-in-Sequence ordering, Move Top/Left/Right,
 * and Reverse — zero precision-drag friction even with 30+ groups.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OrderQuickSortSheet(
    assets: List<EyeAsset>,
    onDismiss: () -> Unit,
    onApplyGroupOrder: (List<String>) -> Unit,
    onApplyAssetOrder: (List<String>) -> Unit
) {
    val palette = LocalStudioPalette.current
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    val initialGroupEntries = remember(assets) {
        val byKey = LinkedHashMap<String, MutableList<EyeAsset>>()
        for (a in assets) {
            byKey.getOrPut(AssetReorderPlanner.designGroupKey(a)) { mutableListOf() }.add(a)
        }
        byKey.entries.mapIndexed { idx, (key, list) ->
            val first = list.first()
            val second = list.getOrNull(1)
            QuickOrderCardEntry(
                key = key,
                originalNumber = idx + 1,
                title = AssetReorderPlanner.groupDisplayName(list),
                subtitle = if (list.size > 1) "${list.size}款" else "${first.targetWidthMm.toInt()}mm",
                thumbPath = first.localBitmapPath,
                secondaryThumbPath = second?.localBitmapPath ?: first.pairedRightBitmapPath
            )
        }
    }

    val initialAssetEntries = remember(assets) {
        assets.mapIndexed { idx, a ->
            QuickOrderCardEntry(
                key = a.id,
                originalNumber = idx + 1,
                title = a.name.ifBlank { a.code.ifBlank { "眼珠${idx + 1}" } },
                subtitle = "${a.targetWidthMm.toInt()}mm",
                thumbPath = a.localBitmapPath,
                secondaryThumbPath = a.pairedRightBitmapPath
            )
        }
    }

    var scope by remember {
        mutableStateOf(
            if (initialGroupEntries.size >= 2) QuickOrderScope.GROUPS else QuickOrderScope.ASSETS
        )
    }
    var tapMode by remember { mutableStateOf(QuickOrderTapMode.SWAP) }

    val workingGroups = remember(initialGroupEntries) {
        mutableStateListOf<QuickOrderCardEntry>().apply { addAll(initialGroupEntries) }
    }
    val workingAssets = remember(initialAssetEntries) {
        mutableStateListOf<QuickOrderCardEntry>().apply { addAll(initialAssetEntries) }
    }

    var pickedKey by remember { mutableStateOf<String?>(null) }
    val sequencePickedKeys = remember { mutableStateListOf<String>() }

    val activeList = if (scope == QuickOrderScope.GROUPS) workingGroups else workingAssets
    val initialKeys = remember(scope, initialGroupEntries, initialAssetEntries) {
        (if (scope == QuickOrderScope.GROUPS) initialGroupEntries else initialAssetEntries).map { it.key }
    }

    fun resetWorkingOrder() {
        pickedKey = null
        sequencePickedKeys.clear()
        if (scope == QuickOrderScope.GROUPS) {
            workingGroups.clear()
            workingGroups.addAll(initialGroupEntries)
        } else {
            workingAssets.clear()
            workingAssets.addAll(initialAssetEntries)
        }
    }

    fun buildFinalOrderedKeys(): List<String> {
        if (tapMode == QuickOrderTapMode.TAP_SEQUENCE && sequencePickedKeys.isNotEmpty()) {
            val pickedSet = sequencePickedKeys.toHashSet()
            val head = sequencePickedKeys.toList()
            val tail = activeList.map { it.key }.filter { it !in pickedSet }
            return head + tail
        }
        return activeList.map { it.key }
    }

    val finalKeys = buildFinalOrderedKeys()
    val hasChanges = finalKeys != initialKeys

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "快速编号调序（1 2 3 4 → 自由改序）",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = tapMode.hint,
                        fontSize = 11.sp,
                        color = palette.primary
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = palette.textSecondary)
                }
            }

            // Scope Switcher (Groups vs Individual Styles)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                QuickOrderScope.entries.forEach { s ->
                    val enabled = if (s == QuickOrderScope.GROUPS) initialGroupEntries.size >= 2 else initialAssetEntries.size >= 2
                    val selected = scope == s
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) palette.primary else palette.surfaceElevated,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = enabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                scope = s
                                pickedKey = null
                                sequencePickedKeys.clear()
                            }
                    ) {
                        val count = if (s == QuickOrderScope.GROUPS) initialGroupEntries.size else initialAssetEntries.size
                        Text(
                            text = "${s.label} · $count",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                selected -> palette.onPrimary
                                enabled -> palette.textPrimary
                                else -> palette.textSecondary.copy(alpha = 0.4f)
                            },
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp)
                        )
                    }
                }
            }

            // Interaction Mode Tabs: 点选互换 | 点选插队 | 依次点排
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                QuickOrderTapMode.entries.forEach { mode ->
                    val selected = tapMode == mode
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) palette.primary.copy(alpha = 0.16f) else palette.surfaceElevated.copy(alpha = 0.8f),
                        modifier = Modifier
                            .weight(1f)
                            .border(
                                width = if (selected) 1.dp else 0.dp,
                                color = if (selected) palette.primary else Color.Transparent,
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                // Commit partial sequence into activeList before switching mode
                                if (tapMode == QuickOrderTapMode.TAP_SEQUENCE && sequencePickedKeys.isNotEmpty()) {
                                    val byKey = activeList.associateBy { it.key }
                                    val reordered = buildFinalOrderedKeys().mapNotNull { byKey[it] }
                                    activeList.clear()
                                    activeList.addAll(reordered)
                                }
                                sequencePickedKeys.clear()
                                pickedKey = null
                                tapMode = mode
                            }
                    ) {
                        Text(
                            text = mode.label,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) palette.primary else palette.textPrimary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp)
                        )
                    }
                }
            }

            // Utility Bar (Move Top / Left / Right / Reverse / Reset)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val selIdx = pickedKey?.let { pk -> activeList.indexOfFirst { it.key == pk } } ?: -1
                val canMoveSel = tapMode != QuickOrderTapMode.TAP_SEQUENCE && selIdx >= 0

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.surfaceElevated,
                    modifier = Modifier.clickable(enabled = canMoveSel && selIdx > 0) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val item = activeList.removeAt(selIdx)
                        activeList.add(0, item)
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            Icons.Rounded.VerticalAlignTop,
                            contentDescription = "置顶",
                            tint = if (canMoveSel && selIdx > 0) palette.primary else palette.textSecondary.copy(alpha = 0.35f),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            "置顶",
                            fontSize = 11.sp,
                            color = if (canMoveSel && selIdx > 0) palette.textPrimary else palette.textSecondary.copy(alpha = 0.4f)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.surfaceElevated,
                    modifier = Modifier.clickable(enabled = canMoveSel && selIdx > 0) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val item = activeList.removeAt(selIdx)
                        activeList.add(selIdx - 1, item)
                    }
                ) {
                    Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Icon(
                            Icons.Rounded.ArrowBack,
                            contentDescription = "前移一位",
                            tint = if (canMoveSel && selIdx > 0) palette.textPrimary else palette.textSecondary.copy(alpha = 0.35f),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.surfaceElevated,
                    modifier = Modifier.clickable(enabled = canMoveSel && selIdx < activeList.lastIndex) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val item = activeList.removeAt(selIdx)
                        activeList.add(selIdx + 1, item)
                    }
                ) {
                    Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Icon(
                            Icons.Rounded.ArrowForward,
                            contentDescription = "后移一位",
                            tint = if (canMoveSel && selIdx < activeList.lastIndex) palette.textPrimary else palette.textSecondary.copy(alpha = 0.35f),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.surfaceElevated,
                    modifier = Modifier.clickable(enabled = activeList.size >= 2) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        sequencePickedKeys.clear()
                        pickedKey = null
                        val rev = activeList.reversed()
                        activeList.clear()
                        activeList.addAll(rev)
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(Icons.Rounded.SwapHoriz, contentDescription = "反转", tint = palette.primary, modifier = Modifier.size(14.dp))
                        Text("反转", fontSize = 11.sp, color = palette.textPrimary)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.surfaceElevated,
                    modifier = Modifier.clickable(enabled = hasChanges || sequencePickedKeys.isNotEmpty() || pickedKey != null) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        resetWorkingOrder()
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "重置", tint = palette.textSecondary, modifier = Modifier.size(14.dp))
                        Text("重置", fontSize = 11.sp, color = palette.textSecondary)
                    }
                }
            }

            // Numbered Thumbnail Grid (4 columns — super easy to see 1 2 3 4 -> 3 2 1 4!)
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(activeList, key = { _, item -> item.key }) { index, entry ->
                    val isPicked = pickedKey == entry.key
                    val seqPos = if (tapMode == QuickOrderTapMode.TAP_SEQUENCE) {
                        sequencePickedKeys.indexOf(entry.key)
                    } else -1
                    val isSeqPicked = seqPos >= 0

                    val borderColor = when {
                        isPicked || isSeqPicked -> palette.primary
                        entry.originalNumber != index + 1 -> palette.primary.copy(alpha = 0.45f)
                        else -> palette.divider
                    }
                    val cardBg = when {
                        isPicked -> palette.primary.copy(alpha = 0.16f)
                        isSeqPicked -> palette.primary.copy(alpha = 0.12f)
                        else -> palette.cardBackground
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = cardBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(if (isPicked || isSeqPicked) 2.dp else 0.8.dp, borderColor, RoundedCornerShape(14.dp))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                when (tapMode) {
                                    QuickOrderTapMode.SWAP -> {
                                        val curPick = pickedKey
                                        if (curPick == null) {
                                            pickedKey = entry.key
                                        } else if (curPick == entry.key) {
                                            pickedKey = null
                                        } else {
                                            val fromIdx = activeList.indexOfFirst { it.key == curPick }
                                            if (fromIdx >= 0 && fromIdx != index) {
                                                val tmp = activeList[fromIdx]
                                                activeList[fromIdx] = activeList[index]
                                                activeList[index] = tmp
                                            }
                                            pickedKey = null
                                        }
                                    }
                                    QuickOrderTapMode.INSERT -> {
                                        val curPick = pickedKey
                                        if (curPick == null) {
                                            pickedKey = entry.key
                                        } else if (curPick == entry.key) {
                                            pickedKey = null
                                        } else {
                                            val fromIdx = activeList.indexOfFirst { it.key == curPick }
                                            if (fromIdx >= 0 && fromIdx != index) {
                                                val moved = activeList.removeAt(fromIdx)
                                                val targetPos = activeList.indexOfFirst { it.key == entry.key }.coerceAtLeast(0)
                                                activeList.add(targetPos, moved)
                                            }
                                            pickedKey = null
                                        }
                                    }
                                    QuickOrderTapMode.TAP_SEQUENCE -> {
                                        if (isSeqPicked) {
                                            sequencePickedKeys.remove(entry.key)
                                        } else {
                                            sequencePickedKeys.add(entry.key)
                                        }
                                    }
                                }
                            }
                    ) {
                        Column(
                            modifier = Modifier.padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                val thumbFile = File(entry.thumbPath)
                                if (thumbFile.exists()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(thumbFile)
                                            .size(160)
                                            .build(),
                                        contentDescription = entry.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(54.dp)
                                            .clip(CircleShape)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(54.dp)
                                            .clip(CircleShape)
                                            .background(palette.primary.copy(alpha = 0.2f))
                                    )
                                }

                                // Current slot index badge (top-left)
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isPicked) palette.primary else palette.surfaceElevated.copy(alpha = 0.94f))
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = "${index + 1}",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (isPicked) palette.onPrimary else palette.textPrimary
                                    )
                                }

                                // Original number hint if moved OR new sequence number in TAP_SEQUENCE mode (top-right)
                                if (isSeqPicked) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(palette.primary)
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = "新${seqPos + 1}",
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = palette.onPrimary
                                        )
                                    }
                                } else if (entry.originalNumber != index + 1) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(palette.primary.copy(alpha = 0.16f))
                                            .padding(horizontal = 4.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = "原${entry.originalNumber}",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.primary
                                        )
                                    }
                                }
                            }

                            Text(
                                text = entry.title,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = entry.subtitle,
                                fontSize = 9.5.sp,
                                color = palette.textSecondary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Bottom Apply CTA
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StudioPrimaryButton(
                    text = if (hasChanges) {
                        val unit = if (scope == QuickOrderScope.GROUPS) "组" else "款"
                        "应用新顺序并排好（共 ${finalKeys.size} $unit）"
                    } else {
                        "点卡片调整顺序后再应用"
                    },
                    enabled = hasChanges,
                    onClick = {
                        if (scope == QuickOrderScope.GROUPS) {
                            onApplyGroupOrder(finalKeys)
                        } else {
                            onApplyAssetOrder(finalKeys)
                        }
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
