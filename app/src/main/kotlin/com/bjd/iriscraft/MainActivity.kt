package com.bjd.iriscraft

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.bjd.iriscraft.core.designsystem.LocalUiStyle
import com.bjd.iriscraft.core.designsystem.StudioAmbientBackdrop
import com.bjd.iriscraft.core.designsystem.StudioFloatingBottomBar
import com.bjd.iriscraft.core.designsystem.StudioMotion
import com.bjd.iriscraft.core.designsystem.StudioPrimaryButton
import com.bjd.iriscraft.core.designsystem.StudioThemeWrapper
import com.bjd.iriscraft.core.designsystem.studioBackdropSource
import com.bjd.iriscraft.core.model.UiDesignStyle
import com.bjd.iriscraft.feature.settings.SettingsScreen
import com.bjd.iriscraft.feature.settings.SettingsViewModel
import com.bjd.iriscraft.feature.showcase.ShowcaseScreen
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
                        return WorkspaceViewModel(applicationContext, container.projectRepository) as T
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
                StudioThemeWrapper(
                    uiStyle = prefs.uiStyle,
                    colorMode = prefs.colorMode,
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

    var currentTab by remember { mutableStateOf("workspace") }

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

    val style = LocalUiStyle.current
    val tabOrder = remember { listOf("workspace", "tryon", "showcase", "settings") }
    var previousTab by remember { mutableStateOf("workspace") }
    val forwardTransition = remember(currentTab, previousTab) {
        tabOrder.indexOf(currentTab) >= tabOrder.indexOf(previousTab)
    }

    val navInsetsBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val barClearance = if (style == UiDesignStyle.CUPERTINO) 60.dp + navInsetsBottom else 92.dp + navInsetsBottom
    val bottomDockHeight = PaddingValues(bottom = barClearance)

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
                        bottomBarInsetPadding = bottomDockHeight,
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
                        bottomBarInsetPadding = bottomDockHeight
                    )
                }
            }
        }

        // Style-authentic Bottom Navigation (Docked iOS TabBar for Cupertino; Floating Capsule/Droplet/Toolbar for others)
        StudioFloatingBottomBar(
            items = listOf(
                FloatingNavItem("workspace", "排版工作台", Icons.Rounded.AutoAwesomeMosaic),
                FloatingNavItem("tryon", "试戴室", Icons.Rounded.Visibility),
                FloatingNavItem("showcase", "展示色卡", Icons.Rounded.GridView),
                FloatingNavItem("settings", "风格与推送", Icons.Rounded.Tune, badgeCount = badgeCount)
            ),
            selectedId = currentTab,
            onSelect = { next ->
                if (next != currentTab) {
                    previousTab = currentTab
                    currentTab = next
                    if (next == "settings") settingsVm.refreshSavedProjects()
                }
            },
            modifier = Modifier.align(Alignment.BottomCenter)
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
