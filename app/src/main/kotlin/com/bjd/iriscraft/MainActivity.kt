package com.bjd.iriscraft

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.bjd.iriscraft.core.model.AppRuntimeDiagnostics
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bjd.iriscraft.core.designsystem.FloatingNavItem
import com.bjd.iriscraft.core.designsystem.GlassSuspensionController
import com.bjd.iriscraft.core.designsystem.LocalSpotlightRegistry
import com.bjd.iriscraft.core.designsystem.LocalUiStyle
import com.bjd.iriscraft.core.designsystem.SpotlightRegistry
import com.bjd.iriscraft.core.designsystem.StudioAmbientBackdrop
import com.bjd.iriscraft.core.designsystem.StudioFloatingBottomBar
import com.bjd.iriscraft.core.designsystem.StudioMotion
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioThemeWrapper
import com.bjd.iriscraft.core.designsystem.spotlightTarget
import com.bjd.iriscraft.core.designsystem.studioBackdropSource
import com.bjd.iriscraft.core.model.UiDesignStyle
import com.bjd.iriscraft.core.model.WorkspaceLayoutScheme
import com.bjd.iriscraft.feature.settings.SettingsScreen
import com.bjd.iriscraft.feature.settings.SettingsViewModel
import com.bjd.iriscraft.feature.showcase.ShowcaseScreen
import com.bjd.iriscraft.feature.workspace.SpotlightGuideOverlay
import com.bjd.iriscraft.feature.workspace.TryOnStudioScreen
import com.bjd.iriscraft.feature.workspace.WorkspaceScreen
import com.bjd.iriscraft.feature.workspace.WorkspaceViewModel
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as IrisCraftApplication).container

        setContent {
            val prefsOrNull by container.prefsStore.preferences.collectAsStateWithLifecycle(
                initialValue = null
            )
            val glassSuspension = remember { GlassSuspensionController() }

            val workspaceVm: WorkspaceViewModel = viewModel(
                factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        return WorkspaceViewModel(
                            appContext = applicationContext,
                            projectRepository = container.projectRepository,
                            eyeLibraryRepository = container.eyeLibraryRepository
                        ) as T
                    }
                }
            )

            val settingsVm: SettingsViewModel = viewModel(
                factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        return SettingsViewModel(
                            appContext = applicationContext,
                            prefsStore = container.prefsStore,
                            apiClient = container.apiClient,
                            updateManager = container.updateManager,
                            pushAndResourceManager = container.pushAndResourceManager,
                            projectRepository = container.projectRepository,
                            systemPushProvider = container.systemPushProvider,
                            appVersionCode = BuildConfig.VERSION_CODE,
                            appVersionName = BuildConfig.VERSION_NAME
                        ) as T
                    }
                }
            )

            val prefs = prefsOrNull
            if (prefs != null) {
                LaunchedEffect(prefs) {
                    workspaceVm.syncPreferences(prefs)
                }
                StudioThemeWrapper(
                    uiStyle = prefs.uiStyle,
                    colorMode = prefs.colorMode,
                    customPaletteEnabled = prefs.customPaletteEnabled,
                    activeCustomPalette = prefs.activeCustomPalette,
                    glassSuspension = glassSuspension
                ) {
                    MainShell(
                        workspaceVm = workspaceVm,
                        settingsVm = settingsVm,
                        autoCheckOnLaunch = prefs.autoCheckUpdateOnLaunch,
                        glassSuspension = glassSuspension
                    )
                }
            }
        }
    }
}

@Composable
private fun MainShell(
    workspaceVm: WorkspaceViewModel,
    settingsVm: SettingsViewModel,
    autoCheckOnLaunch: Boolean,
    glassSuspension: GlassSuspensionController
) {
    val workspaceState by workspaceVm.uiState.collectAsStateWithLifecycle()
    val settingsState by settingsVm.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var currentTab by remember { mutableStateOf("workspace") }
    var replayOnboardingNonce by remember { mutableIntStateOf(0) }
    var showSpotlightGuide by rememberSaveable { mutableStateOf(false) }
    var handledAutoSpotlight by rememberSaveable { mutableStateOf(false) }
    var workspaceImportAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val spotlightRegistry = remember { SpotlightRegistry() }
    var showStartupCrashDialog by remember {
        mutableStateOf(
            AppRuntimeDiagnostics.getSnapshot().let {
                it.hasCrashRecord || it.hasUncleanExitDuringExport
            }
        )
    }

    LaunchedEffect(currentTab) {
        glassSuspension.isSuspended = true
        withFrameNanos { }
        delay(650)
        glassSuspension.isSuspended = false
    }

    LaunchedEffect(autoCheckOnLaunch) {
        if (autoCheckOnLaunch) {
            // Defer cold-start network sync so UI JIT & shader compilation finish cleanly first
            delay(1800)
            settingsVm.checkForUpdates(silentIfLatest = true)
            settingsVm.syncNoticesAndResources()
        }
    }

    val unreadNotices = remember(settingsState.notices, settingsState.preferences.dismissedNoticeIds) {
        settingsState.notices.filter { it.id !in settingsState.preferences.dismissedNoticeIds }
    }
    val modalNotice = unreadNotices.firstOrNull { it.showAsModalOnStartup }
    val badgeCount = unreadNotices.size + if (settingsState.availableUpdate != null) 1 else 0

    val latestWorkspaceAssets by rememberUpdatedState(workspaceState.assets)
    val latestModalNotice by rememberUpdatedState(modalNotice)
    LaunchedEffect(settingsState.preferences.hasCompletedOnboarding) {
        if (!settingsState.preferences.hasCompletedOnboarding && !handledAutoSpotlight) {
            delay(520)
            handledAutoSpotlight = true
            if (latestWorkspaceAssets.isEmpty() && !showStartupCrashDialog && latestModalNotice == null) {
                showSpotlightGuide = true
            } else if (latestWorkspaceAssets.isNotEmpty()) {
                settingsVm.setOnboardingCompleted(true)
            }
        }
    }
    LaunchedEffect(replayOnboardingNonce) {
        if (replayOnboardingNonce > 0) {
            // Let tab switch animation settle so every spotlight target reports final root coordinates
            delay(280)
            showSpotlightGuide = true
        }
    }

    val style = LocalUiStyle.current
    val tabOrder = remember { listOf("workspace", "tryon", "showcase", "settings") }
    var previousTab by remember { mutableStateOf("workspace") }
    val forwardTransition = remember(currentTab, previousTab) {
        tabOrder.indexOf(currentTab) >= tabOrder.indexOf(previousTab)
    }

    val isPhoneWidth = LocalConfiguration.current.screenWidthDp < 760
    val layoutScheme = settingsState.preferences.workspaceLayoutScheme
    val showGlobalBottomBar = currentTab != "workspace" || !isPhoneWidth || workspaceState.assets.isEmpty() ||
        (layoutScheme != WorkspaceLayoutScheme.CANVAS_FIRST && layoutScheme != WorkspaceLayoutScheme.DARKROOM_PRO)

    val navInsetsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val barClearance = if (style == UiDesignStyle.CUPERTINO) 60.dp + navInsetsBottom else 92.dp + navInsetsBottom
    val bottomDockHeight = PaddingValues(bottom = barClearance)
    val workspaceBottomDockHeight = if (showGlobalBottomBar) bottomDockHeight else PaddingValues(0.dp)

    CompositionLocalProvider(LocalSpotlightRegistry provides spotlightRegistry) {
    Box(modifier = Modifier.fillMaxSize()) {
        // Content layer captured by Haze or Backdrop ONLY for active style when not actively dragging
        Box(
            modifier = Modifier
                .fillMaxSize()
                .studioBackdropSource()
        ) {
            StudioAmbientBackdrop()
            AnimatedContent(
                targetState = currentTab,
                transitionSpec = StudioMotion.tabContentTransform(style, forwardTransition),
                label = "mainTabTransition"
            ) { tab ->
                when (tab) {
                    "workspace" -> WorkspaceScreen(
                        state = workspaceState,
                        viewModel = workspaceVm,
                        onNavigateToShowcase = {
                            previousTab = currentTab
                            currentTab = "showcase"
                        },
                        onNavigateToTryOn = {
                            workspaceVm.prepareAssetForTryOn(workspaceState.selectedAssetId)
                            previousTab = currentTab
                            currentTab = "tryon"
                        },
                        onNavigateToSettings = {
                            previousTab = currentTab
                            currentTab = "settings"
                            settingsVm.refreshSavedProjects()
                            settingsVm.refreshDiagnostics()
                        },
                        layoutScheme = layoutScheme,
                        onSelectLayoutScheme = settingsVm::setWorkspaceLayoutScheme,
                        emptyHomeStyle = settingsState.preferences.emptyHomeStyle,
                        onSelectEmptyHomeStyle = settingsVm::setEmptyHomeStyle,
                        recentProjects = settingsState.savedProjects,
                        onLoadProject = { project -> workspaceVm.loadProject(project) },
                        onPersistExportNaming = settingsVm::setExportNaming,
                        onPersistQuickBatchState = settingsVm::setQuickBatchState,
                        onOpenOnboarding = { showSpotlightGuide = true },
                        onRegisterImportAction = { action -> workspaceImportAction = action },
                        bottomBarInsetPadding = workspaceBottomDockHeight,
                        onCanvasInteractingChange = { active -> glassSuspension.isSuspended = active }
                    )
                    "tryon" -> TryOnStudioScreen(
                        state = workspaceState,
                        viewModel = workspaceVm,
                        onNavigateBackToWorkspace = {
                            previousTab = currentTab
                            currentTab = "workspace"
                        },
                        bottomBarInsetPadding = bottomDockHeight,
                        onCanvasInteractingChange = { active -> glassSuspension.isSuspended = active }
                    )
                    "showcase" -> ShowcaseScreen(
                        state = workspaceState,
                        viewModel = workspaceVm,
                        bottomBarInsetPadding = bottomDockHeight
                    )
                    else -> SettingsScreen(
                        state = settingsState,
                        viewModel = settingsVm,
                        onLoadProject = { project ->
                            workspaceVm.loadProject(project)
                            previousTab = currentTab
                            currentTab = "workspace"
                        },
                        onReplayOnboarding = {
                            replayOnboardingNonce++
                            previousTab = currentTab
                            currentTab = "workspace"
                        },
                        bottomBarInsetPadding = bottomDockHeight
                    )
                }
            }
        }

        // Style-authentic Bottom Navigation (hidden on phone workspace tab when Scheme A or Scheme C owns its dedicated single-layer bottom dock)
        if (showGlobalBottomBar) {
            StudioFloatingBottomBar(
                items = listOf(
                    FloatingNavItem("workspace", "排版", Icons.Rounded.AutoAwesomeMosaic),
                    FloatingNavItem("tryon", "试戴", Icons.Rounded.Visibility),
                    FloatingNavItem("showcase", "色卡", Icons.Rounded.GridView),
                    FloatingNavItem("settings", "设置", Icons.Rounded.Tune, badgeCount = badgeCount)
                ),
                selectedId = currentTab,
                onSelect = { next ->
                    if (next != currentTab) {
                        if (next == "tryon") {
                            workspaceVm.prepareAssetForTryOn(workspaceState.selectedAssetId)
                        }
                        previousTab = currentTab
                        currentTab = next
                        if (next == "settings") {
                            settingsVm.refreshSavedProjects()
                            settingsVm.refreshDiagnostics()
                        }
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .spotlightTarget("bottom_nav")
            )
        }

        if (showSpotlightGuide && currentTab == "workspace") {
            SpotlightGuideOverlay(
                onDismiss = {
                    showSpotlightGuide = false
                    settingsVm.setOnboardingCompleted(true)
                },
                onFinishAndImport = {
                    showSpotlightGuide = false
                    settingsVm.setOnboardingCompleted(true)
                    workspaceImportAction?.invoke()
                }
            )
        }
    }
    }

    // Startup Crash / Interrupted Export Recovery Dialog
    if (showStartupCrashDialog) {
        val diag = settingsState.diagnosticsSnapshot
        AlertDialog(
            onDismissRequest = { showStartupCrashDialog = false },
            title = { Text("上次运行异常中止原因", color = Color(0xFFDC2626)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = diag.headlineReason,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "排查建议：${diag.headlineSuggestion}",
                        fontSize = 12.sp
                    )
                    Text(
                        text = "可立即导出纯文本错误日志（.txt，不含任何软件图片），直接发群或开发者定位。",
                        fontSize = 11.sp
                    )
                    StudioPrimaryButton(
                        text = "分享 / 发送纯文本崩溃日志 (.txt)",
                        secondary = true,
                        onClick = {
                            runCatching {
                                val file = settingsVm.prepareErrorLogTextFile()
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
                                context.startActivity(Intent.createChooser(shareIntent, "发送纯文本崩溃日志"))
                            }.onFailure { err ->
                                settingsVm.reportLogShareFailure(err)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    StudioPrimaryButton(
                        text = "保存崩溃日志到下载目录 (.txt)",
                        secondary = true,
                        onClick = {
                            settingsVm.saveErrorLogToDownloads()
                            showStartupCrashDialog = false
                            previousTab = currentTab
                            currentTab = "settings"
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                StudioPrimaryButton(
                    text = "忽略并已知晓",
                    onClick = {
                        settingsVm.clearErrorLogRecords()
                        showStartupCrashDialog = false
                    }
                )
            },
            dismissButton = {
                TextButton(onClick = { showStartupCrashDialog = false }) { Text("稍后在设置查看") }
            }
        )
    }

    // Startup In-App Priority Notice Modal
    if (modalNotice != null) {
        AlertDialog(
            onDismissRequest = { settingsVm.dismissNotice(modalNotice.id) },
            title = { Text(modalNotice.title) },
            text = { Text(modalNotice.body) },
            confirmButton = {
                StudioPrimaryButton(
                    text = modalNotice.actionLabel ?: "我知道了",
                    onClick = { settingsVm.dismissNotice(modalNotice.id) }
                )
            },
            dismissButton = {
                TextButton(onClick = { settingsVm.dismissNotice(modalNotice.id) }) {
                    Text("关闭")
                }
            }
        )
    }
}
