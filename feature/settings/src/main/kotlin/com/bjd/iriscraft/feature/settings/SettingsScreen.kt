package com.bjd.iriscraft.feature.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bjd.iriscraft.core.designsystem.LocalStudioPalette
import com.bjd.iriscraft.core.designsystem.StudioCard
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioSegmentedSelector
import com.bjd.iriscraft.core.designsystem.StudioSwitchRow
import com.bjd.iriscraft.core.designsystem.StudioTopBar
import com.bjd.iriscraft.core.model.IrisProject
import com.bjd.iriscraft.core.model.ThemeColorMode
import com.bjd.iriscraft.core.model.UiDesignStyle

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    onLoadProject: (IrisProject) -> Unit,
    bottomBarInsetPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val palette = LocalStudioPalette.current
    var serverInput by remember(state.preferences.serverBaseUrl) {
        mutableStateOf(state.preferences.serverBaseUrl)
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
            title = "风格、更新与远端推送",
            subtitle = "当前版本 v${state.currentVersionName} (${state.currentVersionCode})"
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

            // 1. UI Design System Switcher
            StudioCard(title = "界面风格自由切换（四套原生系统质感）") {
                UiDesignStyle.entries.forEach { style ->
                    val active = style == state.preferences.uiStyle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                style.displayName,
                                fontSize = 14.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) palette.primary else palette.textPrimary
                            )
                            Text(style.subtitle, fontSize = 11.sp, color = palette.textSecondary)
                        }
                        StudioPrimaryButton(
                            text = if (active) "当前使用" else "切换",
                            secondary = !active,
                            onClick = { viewModel.setUiStyle(style) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("色彩模式（含暗房专业护眼/校色模式）", fontSize = 12.sp, color = palette.textSecondary)
                Spacer(Modifier.height(4.dp))
                StudioSegmentedSelector(
                    options = ThemeColorMode.entries,
                    selected = state.preferences.colorMode,
                    labelOf = { it.displayName },
                    onSelect = viewModel::setColorMode
                )
            }

            // 2. GitHub Releases / Server Update Check
            StudioCard(title = "GitHub 发布仓 / 自有服务端更新检查") {
                OutlinedTextField(
                    value = serverInput,
                    onValueChange = { serverInput = it },
                    label = { Text("GitHub 仓库 / version.json 或后端 URL") },
                    placeholder = { Text("https://github.com/SuRanHF/LumiIris-Releases") },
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
                if (!state.pingStatusText.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(state.pingStatusText, fontSize = 12.sp, color = palette.primary)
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
                if (!state.updateStatusText.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(state.updateStatusText, fontSize = 12.sp, color = palette.textSecondary)
                }
            }

            // 3. In-App Push & System Push Bridge
            StudioCard(title = "远端推送（App 内消息 + 系统通知通道）") {
                StudioSwitchRow(
                    title = "后台定时拉取高优推送",
                    subtitle = "通过 WorkManager 定时轮询阿里云公告并在状态栏提醒",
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

                if (state.notices.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("远端公告消息", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                    state.notices.forEach { n ->
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            Text("· [${n.priority}] ${n.title}", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                            Text(n.body, fontSize = 12.sp, color = palette.textSecondary)
                        }
                    }
                }

                if (state.resources.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("远端下发高光/模板包", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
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

            // 4. Saved Projects
            StudioCard(title = "已保存的排版工程草稿") {
                if (state.savedProjects.isEmpty()) {
                    Text("暂无保存的工程，可在工作台点击「保存工程」留档", fontSize = 12.sp, color = palette.textSecondary)
                } else {
                    state.savedProjects.forEach { proj ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(proj.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                Text("${proj.assets.size} 款素材 · ${proj.plan.statistics.totalActiveItems} 颗", fontSize = 11.sp, color = palette.textSecondary)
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
        }
    }

    state.availableUpdate?.let { info ->
        AlertDialog(
            onDismissRequest = viewModel::dismissUpdateDialog,
            title = { Text("发现新版本 v${info.versionName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(info.changelog.ifBlank { "包含性能优化与功能更新。" }, fontSize = 13.sp)
                    state.downloadProgress?.let { p ->
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                        Text("下载中 ${(p * 100).toInt()}%", fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                StudioPrimaryButton(
                    text = if (state.downloadProgress != null) "下载中..." else "立即下载更新",
                    enabled = state.downloadProgress == null,
                    onClick = viewModel::downloadAndInstallUpdate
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
