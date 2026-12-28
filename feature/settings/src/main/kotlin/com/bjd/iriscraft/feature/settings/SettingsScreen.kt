package com.bjd.iriscraft.feature.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioCard
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.designsystem.StudioTopBar
import com.bjd.iriscraft.core.model.CustomThemePalette
import com.bjd.iriscraft.core.model.EmptyHomeStyle
import com.bjd.iriscraft.core.model.IrisProject
import com.bjd.iriscraft.core.model.ThemeColorMode
import com.bjd.iriscraft.core.model.UiDesignStyle
import com.bjd.iriscraft.core.model.WorkspaceLayoutScheme
import com.bjd.iriscraft.core.network.RemoteApiClient

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    onLoadProject: (IrisProject) -> Unit,
    onReplayOnboarding: () -> Unit = {},
    bottomBarInsetPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val context = LocalContext.current
    var serverInput by remember(state.preferences.serverBaseUrl) {
        mutableStateOf(state.preferences.serverBaseUrl)
    }
    var developerModeUnlocked by rememberSaveable { mutableStateOf(false) }
    var versionTapCount by remember { mutableIntStateOf(0) }
    var devUnlockHint by remember { mutableStateOf<String?>(null) }

    val saveErrorLogLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) viewModel.saveErrorLogToCustomUri(uri)
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.triggerLocalSystemNotificationDemo()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        StudioTopBar(
            title = "风格与检查更新",
            subtitle = "璃瞳 LumiIris v${state.currentVersionName}"
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 14.dp,
                    end = 14.dp,
                    top = 8.dp,
                    bottom = bottomBarInsetPadding.calculateBottomPadding() + 18.dp
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!state.actionMessage.isNullOrBlank()) {
                StudioCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(state.actionMessage, color = palette.primary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = viewModel::clearMessage) { Text("知道了") }
                    }
                }
            }

            // 0. Four-Scheme Workspace Layout Switcher (2x2 Visual Schematic Cards)
            StudioCard(title = "工作台布局") {
                val layoutRows = remember { WorkspaceLayoutScheme.entries.chunked(2) }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    layoutRows.forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { scheme ->
                                WorkspaceLayoutPreviewCard(
                                    scheme = scheme,
                                    selected = scheme == state.preferences.workspaceLayoutScheme,
                                    onClick = { viewModel.setWorkspaceLayoutScheme(scheme) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("空画布首页样式", fontSize = 12.sp, color = palette.textSecondary)
                Spacer(Modifier.height(4.dp))
                StudioSegmentedSelector(
                    options = EmptyHomeStyle.entries,
                    selected = state.preferences.emptyHomeStyle,
                    labelOf = { it.shortName },
                    onSelect = viewModel::setEmptyHomeStyle
                )
            }

            // 1. UI Design System Switcher (2x2 Visual Schematic Cards)
            StudioCard(title = "界面风格") {
                val styleRows = remember { UiDesignStyle.entries.chunked(2) }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    styleRows.forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { style ->
                                UiStylePreviewCard(
                                    style = style,
                                    selected = style == state.preferences.uiStyle,
                                    onClick = { viewModel.setUiStyle(style) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("外观与暗房模式", fontSize = 12.sp, color = palette.textSecondary)
                Spacer(Modifier.height(4.dp))
                StudioSegmentedSelector(
                    options = ThemeColorMode.entries,
                    selected = state.preferences.colorMode,
                    labelOf = { it.displayName },
                    onSelect = viewModel::setColorMode
                )
                Spacer(Modifier.height(10.dp))
                StudioSwitchRow(
                    title = "自定义强调色",
                    checked = state.preferences.customPaletteEnabled,
                    onCheckedChange = { en ->
                        val activePal = state.preferences.activeCustomPalette
                            ?: CustomThemePalette.curatedPresets.first()
                        viewModel.setCustomPalette(en, activePal)
                    }
                )
                if (state.preferences.customPaletteEnabled) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CustomThemePalette.curatedPresets.forEach { preset ->
                            val swatch = runCatching {
                                Color(android.graphics.Color.parseColor(preset.accentHex))
                            }.getOrDefault(palette.primary)
                            val sel = state.preferences.activeCustomPalette?.id == preset.id
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(
                                        width = if (sel) 2.5.dp else 1.dp,
                                        color = if (sel) palette.textPrimary else palette.divider,
                                        shape = CircleShape
                                    )
                                    .clickable { viewModel.setCustomPalette(true, preset) }
                            )
                        }
                    }
                }
            }

            // 1.5 Workflow Efficiency Preferences (PC v1.3.6 Parity)
            StudioCard(title = "导入与导出命名") {
                StudioSwitchRow(
                    title = "导入默认使用 1:1 原图物理尺寸",
                    subtitle = "自动读取 PNG / JPEG / PSD 的 DPI 并按真实毫米还原",
                    checked = state.preferences.importOriginalSizeByDefault,
                    onCheckedChange = viewModel::setImportOriginalSizeByDefault
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = state.preferences.exportNaming.template,
                    onValueChange = { tpl ->
                        viewModel.setExportNaming(state.preferences.exportNaming.copy(template = tpl))
                    },
                    label = { Text("默认导出命名模板（如 {group}-{size}-{tag}）", fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 2. User-facing Version & Update Check (tapping version 5x unlocks Creator Developer Mode)
            StudioCard(title = "应用版本与检查更新") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (!developerModeUnlocked) {
                                versionTapCount++
                                when {
                                    versionTapCount >= 5 -> {
                                        developerModeUnlocked = true
                                        versionTapCount = 0
                                        devUnlockHint = "已开启创作者开发者调试模式"
                                    }
                                    versionTapCount >= 2 -> {
                                        devUnlockHint = "再连续轻触 ${5 - versionTapCount} 次进入开发者调试模式"
                                    }
                                }
                            } else {
                                devUnlockHint = "当前处于开发者调试模式"
                            }
                        }
                        .padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "璃瞳 · LumiIris Studio",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                            Text(
                                "当前版本 v${state.currentVersionName} (${state.currentVersionCode})",
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )
                        }
                        if (developerModeUnlocked) {
                            Text(
                                "开发者已开启",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.primary
                            )
                        }
                    }
                    if (!devUnlockHint.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(devUnlockHint!!, fontSize = 11.sp, color = palette.primary)
                    }
                }

                Spacer(Modifier.height(6.dp))
                StudioSwitchRow(
                    title = "启动时自动检查版本更新",
                    checked = state.preferences.autoCheckUpdateOnLaunch,
                    onCheckedChange = viewModel::setAutoCheckUpdate
                )
                StudioPrimaryButton(
                    text = "立即检查更新",
                    onClick = { viewModel.checkForUpdates(silentIfLatest = false) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                StudioPrimaryButton(
                    text = "重看聚光灯新手引导",
                    secondary = true,
                    onClick = onReplayOnboarding,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!state.updateStatusText.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(state.updateStatusText, fontSize = 12.sp, color = palette.textSecondary)
                }

                if (state.notices.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("官方公告", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    state.notices.forEach { n ->
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            Text("· [${n.priority}] ${n.title}", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                            Text(n.body, fontSize = 12.sp, color = palette.textSecondary)
                        }
                    }
                }

                if (state.resources.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("精选高光与模板资源", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    state.resources.forEach { pack ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pack.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                Text(pack.description, fontSize = 11.sp, color = palette.textSecondary)
                            }
                            StudioPrimaryButton(
                                text = "下载",
                                secondary = true,
                                onClick = { viewModel.downloadResourcePack(pack) }
                            )
                        }
                    }
                }
            }

            // 3. Pure-Text Runtime Diagnostics & Error Log Export (NO images/graphics)
            StudioCard(title = "运行诊断与错误日志导出（纯文本 · 无图形）") {
                val diag = state.diagnosticsSnapshot
                val hasIssue = diag.hasCrashRecord || diag.hasUncleanExitDuringExport || diag.hasExportFailure
                Surface(
                    color = if (hasIssue) Color(0xFFDC2626).copy(alpha = 0.11f) else palette.primary.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = when {
                                diag.hasCrashRecord -> "检测到异常崩溃记录：${diag.headlineReason}"
                                diag.hasUncleanExitDuringExport -> "检测到上次导出异常中断：${diag.headlineReason}"
                                diag.hasExportFailure -> "检测到近期导出失败：${diag.headlineReason}"
                                else -> "${diag.headlineReason}（已记录 ${diag.eventCount} 条纯文本事件）"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (hasIssue) Color(0xFFDC2626) else palette.textPrimary
                        )
                        Text(
                            text = "建议：${diag.headlineSuggestion}",
                            fontSize = 11.sp,
                            color = palette.textSecondary
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "只导出纯文本运行轨迹、内存状态与崩溃/失败报错原因（.txt），绝不包含任何软件图片、画布或素材图形数据。",
                    fontSize = 11.sp,
                    color = palette.textSecondary
                )
                Spacer(Modifier.height(8.dp))
                StudioPrimaryButton(
                    text = "导出并分享纯文本错误日志 (.txt)",
                    onClick = {
                        runCatching {
                            val file = viewModel.prepareErrorLogTextFile()
                            val uri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                file
                            )
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "发送纯文本错误日志"))
                        }.onFailure { err ->
                            viewModel.reportLogShareFailure(err)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioPrimaryButton(
                        text = "自选目录保存 (.txt)",
                        secondary = true,
                        onClick = {
                            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
                            runCatching {
                                saveErrorLogLauncher.launch("LumiIris_ErrorLog_$stamp.txt")
                            }.onFailure { err ->
                                viewModel.reportLogShareFailure(err)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    StudioPrimaryButton(
                        text = "存入下载目录 (.txt)",
                        secondary = true,
                        onClick = viewModel::saveErrorLogToDownloads,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioPrimaryButton(
                        text = "复制纯文本日志",
                        secondary = true,
                        onClick = viewModel::copyErrorLogToClipboard,
                        modifier = Modifier.weight(1f)
                    )
                    if (hasIssue) {
                        StudioPrimaryButton(
                            text = "清空报错记录",
                            secondary = true,
                            onClick = viewModel::clearErrorLogRecords,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 4. Hidden Creator Developer Mode (Server URLs, Connectivity & Push SDK Debugging)
            AnimatedVisibility(visible = developerModeUnlocked) {
                val isTestChannel = RemoteApiClient.isTestChannelUrl(state.preferences.serverBaseUrl)
                StudioCard(title = "创作者开发者模式（内部调试入口）") {
                    OutlinedTextField(
                        value = serverInput,
                        onValueChange = { serverInput = it },
                        label = { Text("Gitee / GitHub / version.json 更新源地址") },
                        placeholder = { Text(RemoteApiClient.DEFAULT_OFFICIAL_REPO) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioPrimaryButton(
                            text = "保存地址",
                            secondary = true,
                            onClick = { viewModel.saveServerUrl(serverInput) },
                            modifier = Modifier.weight(1f)
                        )
                        StudioPrimaryButton(
                            text = "连通性测试",
                            secondary = true,
                            onClick = { viewModel.testServerConnection(serverInput) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (isTestChannel) {
                            "当前更新通道：滚动测试版 (dev)"
                        } else {
                            "当前更新通道：官方正式版 (master)"
                        },
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioPrimaryButton(
                            text = "正式版更新",
                            secondary = isTestChannel,
                            onClick = {
                                serverInput = RemoteApiClient.DEFAULT_OFFICIAL_REPO
                                viewModel.switchUpdateChannel(isTestChannel = false)
                            },
                            modifier = Modifier.weight(1f)
                        )
                        StudioPrimaryButton(
                            text = "测试版(dev)",
                            secondary = !isTestChannel,
                            onClick = {
                                serverInput = RemoteApiClient.DEFAULT_TEST_REPO
                                viewModel.switchUpdateChannel(isTestChannel = true)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (!state.pingStatusText.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(state.pingStatusText, fontSize = 12.sp, color = palette.primary)
                    }

                    Spacer(Modifier.height(8.dp))
                    StudioSwitchRow(
                        title = "后台定时拉取高优推送",
                        subtitle = "WorkManager 轮询远端公告并在状态栏提醒",
                        checked = state.preferences.enableBackgroundNoticeSync,
                        onCheckedChange = viewModel::setBackgroundSync
                    )
                    Text(
                        "系统级 Push SDK：${state.pushProviderName}（${if (state.pushConfigured) "已配置密钥" else "待开通密钥，当前由本地桥接通道生效"}）",
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioPrimaryButton(
                            text = "同步远端消息/素材",
                            onClick = viewModel::syncNoticesAndResources,
                            modifier = Modifier.weight(1f)
                        )
                        StudioPrimaryButton(
                            text = "测试系统通知",
                            secondary = true,
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    viewModel.triggerLocalSystemNotificationDemo()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = {
                            developerModeUnlocked = false
                            versionTapCount = 0
                            devUnlockHint = null
                        },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("锁定并隐藏开发者入口")
                    }
                }
            }

            // 4. Storage & Cache Cleanup
            StudioCard(title = "存储空间与缓存清理") {
                val usage = state.storageUsage
                if (usage == null) {
                    Text("正在统计本地缓存占用...", fontSize = 12.sp, color = palette.textSecondary)
                } else {
                    fun fmtMb(bytes: Long): String = "%.1f MB".format(bytes / (1024f * 1024f))
                    Text(
                        "可清理临时缓存：${fmtMb(usage.totalCacheBytes)}（临时 PSD ${fmtMb(usage.psdTempBytes)} · 更新包 ${fmtMb(usage.updateApkBytes)} · 导出缓存 ${fmtMb(usage.exportCacheBytes)}）",
                        fontSize = 12.sp,
                        color = palette.textSecondary
                    )
                    Text(
                        "已保存工程草稿占用：${fmtMb(usage.projectAssetsBytes)} · 眼珠库持久素材：${fmtMb(usage.eyeLibraryBytes)}",
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                    Text(
                        "清理临时缓存绝不会影响已保存工程、当前工作台素材或眼珠库内的常驻眼珠。",
                        fontSize = 11.sp,
                        color = palette.textSecondary
                    )
                }
                Spacer(Modifier.height(6.dp))
                StudioPrimaryButton(
                    text = "一键清理临时缓存",
                    secondary = true,
                    onClick = viewModel::clearTemporaryCaches,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 5. Saved Projects
            var renamingProject by remember { mutableStateOf<IrisProject?>(null) }
            var renameInput by remember { mutableStateOf("") }
            var deletingProject by remember { mutableStateOf<IrisProject?>(null) }

            StudioCard(title = "已保存的排版工程草稿") {
                if (state.savedProjects.isEmpty()) {
                    Text("暂无保存的工程，可在工作台点击「保存工程」留档", fontSize = 12.sp, color = palette.textSecondary)
                } else {
                    state.savedProjects.forEach { proj ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(proj.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                Text("${proj.assets.size} 款素材 · ${proj.plan.statistics.totalActiveItems} 颗", fontSize = 11.sp, color = palette.textSecondary)
                            }
                            TextButton(
                                onClick = {
                                    renameInput = proj.name
                                    renamingProject = proj
                                }
                            ) {
                                Text("改名", fontSize = 12.sp)
                            }
                            TextButton(
                                onClick = { deletingProject = proj }
                            ) {
                                Text("删除", fontSize = 12.sp, color = Color(0xFFDC2626))
                            }
                            StudioPrimaryButton(
                                text = "载入",
                                secondary = true,
                                onClick = { onLoadProject(proj) }
                            )
                        }
                    }
                }
            }

            renamingProject?.let { target ->
                AlertDialog(
                    onDismissRequest = { renamingProject = null },
                    title = { Text("重命名工程草稿") },
                    text = {
                        OutlinedTextField(
                            value = renameInput,
                            onValueChange = { renameInput = it },
                            label = { Text("工程名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    },
                    confirmButton = {
                        StudioPrimaryButton(
                            text = "保存名称",
                            enabled = renameInput.trim().isNotEmpty(),
                            onClick = {
                                viewModel.renameSavedProject(target.id, renameInput)
                                renamingProject = null
                            }
                        )
                    },
                    dismissButton = {
                        TextButton(onClick = { renamingProject = null }) { Text("取消") }
                    }
                )
            }

            deletingProject?.let { target ->
                AlertDialog(
                    onDismissRequest = { deletingProject = null },
                    title = { Text("确认删除工程草稿") },
                    text = { Text("删除「${target.name}」会同时移除该工程保存的独立素材副本（${target.assets.size} 款），确定删除？") },
                    confirmButton = {
                        StudioPrimaryButton(
                            text = "确认删除",
                            onClick = {
                                viewModel.deleteSavedProject(target.id)
                                deletingProject = null
                            }
                        )
                    },
                    dismissButton = {
                        TextButton(onClick = { deletingProject = null }) { Text("取消") }
                    }
                )
            }
        }
    }

    state.availableUpdate?.let { info ->
        val isNetdiskPrimary = info.apkUrl.contains("cloud.189.cn", ignoreCase = true) ||
            info.apkUrl.contains("lanzou", ignoreCase = true) ||
            info.apkUrl.contains("123pan.", ignoreCase = true) ||
            info.apkUrl.contains("pan.baidu.", ignoreCase = true) ||
            info.apkUrl.contains("quark.cn", ignoreCase = true)
        val hasDirectFallback = info.fallbackApkUrl.isNotBlank() || !isNetdiskPrimary
        val effectiveCode = info.accessCode.ifBlank { RemoteApiClient.DEFAULT_CLOUD_DRIVE_ACCESS_CODE }

        AlertDialog(
            onDismissRequest = viewModel::dismissUpdateDialog,
            title = { Text("发现新版本 v${info.versionName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(info.changelog.ifBlank { "包含性能优化与功能更新。" }, fontSize = 13.sp)
                    if (effectiveCode.isNotBlank()) {
                        Text(
                            text = "网盘访问码：$effectiveCode（点击网盘下载将自动复制）",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.primary
                        )
                    }
                    state.downloadProgress?.let { p ->
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                        Text("下载中 ${(p * 100).toInt()}%", fontSize = 12.sp)
                    }
                    if (!state.updateDialogError.isNullOrBlank()) {
                        Text(
                            text = state.updateDialogError,
                            fontSize = 12.sp,
                            color = Color(0xFFDC2626),
                            fontWeight = FontWeight.Medium
                        )
                    }
                    if (state.downloadProgress == null && !isNetdiskPrimary) {
                        StudioPrimaryButton(
                            text = if (effectiveCode.isNotBlank()) {
                                "在天翼云盘打开（访问码 $effectiveCode）"
                            } else {
                                "在天翼云盘/浏览器打开下载"
                            },
                            secondary = true,
                            onClick = viewModel::openExternalUpdateDownload,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (isNetdiskPrimary && hasDirectFallback && state.downloadProgress == null && !state.readyToInstallCachedApk) {
                        StudioPrimaryButton(
                            text = "应用内直连高速尝试（GitHub 备用）",
                            secondary = true,
                            onClick = { viewModel.downloadAndInstallUpdate(useDirectFallback = true) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                val primaryText = when {
                    state.downloadProgress != null -> "下载中..."
                    state.readyToInstallCachedApk -> "立即安装 (已下载)"
                    isNetdiskPrimary && info.accessCode.isNotBlank() -> "前往网盘下载 (自动复制码)"
                    isNetdiskPrimary -> "前往网盘下载"
                    else -> "立即下载更新"
                }
                StudioPrimaryButton(
                    text = primaryText,
                    enabled = state.downloadProgress == null,
                    onClick = { viewModel.downloadAndInstallUpdate(useDirectFallback = false) }
                )
            },
            dismissButton = {
                if (!state.forceUpdate && state.downloadProgress == null) {
                    TextButton(onClick = viewModel::dismissUpdateDialog) { Text("稍后") }
                }
            }
        )
    }
}

@Composable
private fun WorkspaceLayoutPreviewCard(
    scheme: WorkspaceLayoutScheme,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val shape = RoundedCornerShape(12.dp)
    val shortTitle = when (scheme) {
        WorkspaceLayoutScheme.CLASSIC -> "经典原版"
        WorkspaceLayoutScheme.CANVAS_FIRST -> "极简画布"
        WorkspaceLayoutScheme.LIGHT_STUDIO -> "轻量分舱"
        WorkspaceLayoutScheme.DARKROOM_PRO -> "暗房精密"
    }
    val shortTrait = when (scheme) {
        WorkspaceLayoutScheme.CLASSIC -> "双行卡片条"
        WorkspaceLayoutScheme.CANVAS_FIRST -> "画布最大化"
        WorkspaceLayoutScheme.LIGHT_STUDIO -> "头像条与快调"
        WorkspaceLayoutScheme.DARKROOM_PRO -> "标尺与控制台"
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) palette.primary.copy(alpha = 0.08f)
                else palette.surfaceElevated.copy(alpha = 0.65f)
            )
            .border(
                width = if (selected) 1.5.dp else 0.5.dp,
                color = if (selected) palette.primary else palette.divider,
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (scheme == WorkspaceLayoutScheme.DARKROOM_PRO) Color(0xFF14161B) else palette.cardBackground)
                .border(0.5.dp, palette.divider, RoundedCornerShape(8.dp))
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                val w = size.width
                val h = size.height
                val isDarkCard = scheme == WorkspaceLayoutScheme.DARKROOM_PRO
                val accent = if (isDarkCard) Color(0xFFF59E0B) else palette.primary
                val neutral = if (isDarkCard) Color(0xFF333947) else palette.divider
                val sheetCol = if (isDarkCard) Color(0xFF232730) else palette.surfaceElevated

                when (scheme) {
                    WorkspaceLayoutScheme.CLASSIC -> {
                        // Top double strip
                        drawRoundRect(neutral, Offset(0f, 0f), Size(w, h * 0.14f), CornerRadius(3.dp.toPx()))
                        for (i in 0..3) {
                            drawRoundRect(
                                color = if (i == 0) accent.copy(alpha = 0.55f) else neutral,
                                topLeft = Offset(i * (w * 0.25f), h * 0.19f),
                                size = Size(w * 0.21f, h * 0.16f),
                                cornerRadius = CornerRadius(3.dp.toPx())
                            )
                        }
                        // Canvas
                        drawRoundRect(sheetCol, Offset(w * 0.12f, h * 0.40f), Size(w * 0.76f, h * 0.38f), CornerRadius(3.dp.toPx()))
                        // Bottom pills + nav
                        drawRoundRect(accent.copy(alpha = 0.75f), Offset(w * 0.22f, h * 0.84f), Size(w * 0.56f, h * 0.13f), CornerRadius(6.dp.toPx()))
                    }

                    WorkspaceLayoutScheme.CANVAS_FIRST -> {
                        // Ultra-thin top bar
                        drawRoundRect(neutral, Offset(0f, 0f), Size(w, h * 0.11f), CornerRadius(3.dp.toPx()))
                        // Maximized hero canvas
                        drawRoundRect(sheetCol, Offset(w * 0.08f, h * 0.16f), Size(w * 0.84f, h * 0.64f), CornerRadius(4.dp.toPx()))
                        drawCircle(accent.copy(alpha = 0.5f), radius = h * 0.08f, center = Offset(w * 0.36f, h * 0.46f))
                        drawCircle(accent.copy(alpha = 0.5f), radius = h * 0.08f, center = Offset(w * 0.64f, h * 0.46f))
                        // 5-key bottom dock
                        drawRoundRect(neutral, Offset(w * 0.04f, h * 0.85f), Size(w * 0.92f, h * 0.14f), CornerRadius(7.dp.toPx()))
                        for (i in 0..4) {
                            drawCircle(
                                color = if (i == 2) accent else palette.textSecondary.copy(alpha = 0.5f),
                                radius = 2.dp.toPx(),
                                center = Offset(w * (0.14f + i * 0.18f), h * 0.92f)
                            )
                        }
                    }

                    WorkspaceLayoutScheme.LIGHT_STUDIO -> {
                        // Slim circular avatar strip
                        for (i in 0..4) {
                            drawCircle(
                                color = if (i == 0) accent else neutral,
                                radius = h * 0.09f,
                                center = Offset(w * (0.12f + i * 0.19f), h * 0.11f)
                            )
                        }
                        // Tall canvas
                        drawRoundRect(sheetCol, Offset(w * 0.10f, h * 0.25f), Size(w * 0.80f, h * 0.48f), CornerRadius(4.dp.toPx()))
                        // Floating context bar + bottom nav
                        drawRoundRect(accent.copy(alpha = 0.22f), Offset(w * 0.08f, h * 0.77f), Size(w * 0.84f, h * 0.11f), CornerRadius(5.dp.toPx()))
                        drawRoundRect(neutral, Offset(0f, h * 0.91f), Size(w, h * 0.09f), CornerRadius(3.dp.toPx()))
                    }

                    WorkspaceLayoutScheme.DARKROOM_PRO -> {
                        // Ruler ticks top
                        for (i in 0..10) {
                            val x = w * (i / 10f)
                            val tickH = if (i % 5 == 0) h * 0.10f else h * 0.05f
                            drawLine(Color(0xFF7B8498), Offset(x, h * 0.12f), Offset(x, h * 0.12f - tickH), strokeWidth = 1.dp.toPx())
                        }
                        // Darkroom canvas
                        drawRoundRect(sheetCol, Offset(w * 0.12f, h * 0.18f), Size(w * 0.76f, h * 0.50f), CornerRadius(3.dp.toPx()))
                        drawCircle(accent.copy(alpha = 0.7f), radius = h * 0.08f, center = Offset(w * 0.50f, h * 0.43f))
                        // Bottom precision hardware console
                        drawRoundRect(Color(0xFF222631), Offset(0f, h * 0.73f), Size(w, h * 0.27f), CornerRadius(4.dp.toPx()))
                        drawRoundRect(accent, Offset(w * 0.08f, h * 0.80f), Size(w * 0.44f, h * 0.06f), CornerRadius(2.dp.toPx()))
                        drawRoundRect(Color(0xFF565F73), Offset(w * 0.58f, h * 0.80f), Size(w * 0.34f, h * 0.12f), CornerRadius(3.dp.toPx()))
                    }
                }
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(palette.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = "已选",
                        tint = palette.onPrimary,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = shortTitle,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) palette.primary else palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = shortTrait,
                fontSize = 11.sp,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun UiStylePreviewCard(
    style: UiDesignStyle,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    val shape = RoundedCornerShape(12.dp)
    val shortTitle = when (style) {
        UiDesignStyle.CUPERTINO -> "Cupertino"
        UiDesignStyle.MIUIX -> "Miuix 澎湃"
        UiDesignStyle.LIQUID_GLASS -> "液态玻璃"
        UiDesignStyle.MATERIAL_EXPRESSIVE -> "Material 3"
    }
    val shortTrait = when (style) {
        UiDesignStyle.CUPERTINO -> "贴底磨砂栏"
        UiDesignStyle.MIUIX -> "超椭圆白卡"
        UiDesignStyle.LIQUID_GLASS -> "折射悬浮舱"
        UiDesignStyle.MATERIAL_EXPRESSIVE -> "动态莫奈色"
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) palette.primary.copy(alpha = 0.08f)
                else palette.surfaceElevated.copy(alpha = 0.65f)
            )
            .border(
                width = if (selected) 1.5.dp else 0.5.dp,
                color = if (selected) palette.primary else palette.divider,
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(palette.cardBackground)
                .border(0.5.dp, palette.divider, RoundedCornerShape(8.dp))
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                val w = size.width
                val h = size.height
                val accent = palette.primary
                val neutral = palette.divider
                val surface = palette.surfaceElevated

                when (style) {
                    UiDesignStyle.CUPERTINO -> {
                        // Centered title line
                        drawRoundRect(palette.textPrimary.copy(alpha = 0.55f), Offset(w * 0.30f, h * 0.06f), Size(w * 0.40f, h * 0.11f), CornerRadius(3.dp.toPx()))
                        // Flat grouped inset list
                        drawRoundRect(surface, Offset(0f, h * 0.26f), Size(w, h * 0.44f), CornerRadius(5.dp.toPx()))
                        drawLine(neutral, Offset(w * 0.08f, h * 0.48f), Offset(w * 0.92f, h * 0.48f), strokeWidth = 0.8.dp.toPx())
                        // Flush bottom TabBar
                        drawRect(surface, Offset(0f, h * 0.78f), Size(w, h * 0.22f))
                        drawLine(neutral, Offset(0f, h * 0.78f), Offset(w, h * 0.78f), strokeWidth = 0.8.dp.toPx())
                        drawCircle(accent, radius = 2.4.dp.toPx(), center = Offset(w * 0.22f, h * 0.89f))
                        drawCircle(neutral, radius = 2.2.dp.toPx(), center = Offset(w * 0.50f, h * 0.89f))
                        drawCircle(neutral, radius = 2.2.dp.toPx(), center = Offset(w * 0.78f, h * 0.89f))
                    }

                    UiDesignStyle.MIUIX -> {
                        // Large left-aligned bold title
                        drawRoundRect(palette.textPrimary.copy(alpha = 0.72f), Offset(0f, h * 0.04f), Size(w * 0.48f, h * 0.15f), CornerRadius(3.dp.toPx()))
                        // Squircle elevated card
                        drawRoundRect(surface, Offset(0f, h * 0.27f), Size(w, h * 0.42f), CornerRadius(10.dp.toPx()))
                        // Bouncy floating capsule dock
                        drawRoundRect(accent.copy(alpha = 0.18f), Offset(w * 0.12f, h * 0.76f), Size(w * 0.76f, h * 0.22f), CornerRadius(11.dp.toPx()))
                        drawRoundRect(accent, Offset(w * 0.17f, h * 0.81f), Size(w * 0.22f, h * 0.12f), CornerRadius(6.dp.toPx()))
                    }

                    UiDesignStyle.LIQUID_GLASS -> {
                        // Subtle translucent glass lens card
                        drawCircle(accent.copy(alpha = 0.16f), radius = h * 0.34f, center = Offset(w * 0.28f, h * 0.38f))
                        drawCircle(Color(0xFF7C3AED).copy(alpha = 0.16f), radius = h * 0.30f, center = Offset(w * 0.72f, h * 0.44f))
                        drawRoundRect(palette.cardBackground.copy(alpha = 0.75f), Offset(w * 0.06f, h * 0.14f), Size(w * 0.88f, h * 0.50f), CornerRadius(12.dp.toPx()))
                        drawRoundRect(accent.copy(alpha = 0.45f), Offset(w * 0.06f, h * 0.14f), Size(w * 0.88f, h * 0.50f), CornerRadius(12.dp.toPx()), style = Stroke(1.dp.toPx()))
                        // Floating glass droplet pill
                        drawRoundRect(accent.copy(alpha = 0.25f), Offset(w * 0.14f, h * 0.74f), Size(w * 0.72f, h * 0.24f), CornerRadius(12.dp.toPx()))
                        drawRoundRect(accent, Offset(w * 0.14f, h * 0.74f), Size(w * 0.72f, h * 0.24f), CornerRadius(12.dp.toPx()), style = Stroke(1.dp.toPx()))
                    }

                    UiDesignStyle.MATERIAL_EXPRESSIVE -> {
                        // Organic large-radius tonal container + expressive pill dock
                        drawRoundRect(accent.copy(alpha = 0.14f), Offset(0f, h * 0.08f), Size(w * 0.62f, h * 0.56f), CornerRadius(14.dp.toPx()))
                        drawRoundRect(surface, Offset(w * 0.68f, h * 0.08f), Size(w * 0.32f, h * 0.56f), CornerRadius(14.dp.toPx()))
                        drawRoundRect(accent.copy(alpha = 0.22f), Offset(w * 0.08f, h * 0.74f), Size(w * 0.84f, h * 0.24f), CornerRadius(12.dp.toPx()))
                        drawRoundRect(accent, Offset(w * 0.14f, h * 0.79f), Size(w * 0.28f, h * 0.14f), CornerRadius(8.dp.toPx()))
                    }
                }
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(palette.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = "已选",
                        tint = palette.onPrimary,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = shortTitle,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) palette.primary else palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = shortTrait,
                fontSize = 11.sp,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
