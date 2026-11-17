package com.bjd.iriscraft.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bjd.iriscraft.core.model.AppPreferencesModel
import com.bjd.iriscraft.core.model.AppVersionInfo
import com.bjd.iriscraft.core.model.InAppNotice
import com.bjd.iriscraft.core.model.IrisProject
import com.bjd.iriscraft.core.model.PushChannelType
import com.bjd.iriscraft.core.model.PushPayload
import com.bjd.iriscraft.core.model.RemoteResourcePack
import com.bjd.iriscraft.core.model.ThemeColorMode
import com.bjd.iriscraft.core.model.UiDesignStyle
import com.bjd.iriscraft.core.network.AppPreferencesStore
import com.bjd.iriscraft.core.network.ExternalBrowserDownloadRequiredException
import com.bjd.iriscraft.core.network.RemoteApiClient
import com.bjd.iriscraft.core.project.ProjectRepository
import com.bjd.iriscraft.core.push.AliyunEmasPushAdapter
import com.bjd.iriscraft.core.push.InAppPushAndResourceManager
import com.bjd.iriscraft.core.push.SystemNotificationHelper
import com.bjd.iriscraft.core.push.SystemPushProvider
import com.bjd.iriscraft.core.update.UpdateCheckResult
import com.bjd.iriscraft.core.update.UpdateManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val preferences: AppPreferencesModel = AppPreferencesModel(),
    val currentVersionCode: Int = 1,
    val currentVersionName: String = "1.0.0",
    val pingLatencyMs: Long? = null,
    val pingStatusText: String? = null,
    val updateStatusText: String? = null,
    val availableUpdate: AppVersionInfo? = null,
    val forceUpdate: Boolean = false,
    val downloadProgress: Float? = null,
    val notices: List<InAppNotice> = emptyList(),
    val resources: List<RemoteResourcePack> = emptyList(),
    val savedProjects: List<IrisProject> = emptyList(),
    val pushProviderName: String = "阿里云移动推送 (EMAS) 预留通道",
    val pushConfigured: Boolean = false,
    val actionMessage: String? = null
)

class SettingsViewModel(
    private val appContext: Context,
    private val prefsStore: AppPreferencesStore,
    private val apiClient: RemoteApiClient,
    private val updateManager: UpdateManager,
    private val pushAndResourceManager: InAppPushAndResourceManager,
    private val projectRepository: ProjectRepository,
    private val systemPushProvider: SystemPushProvider = AliyunEmasPushAdapter(),
    private val appVersionCode: Int = 1,
    private val appVersionName: String = "1.0.0"
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            currentVersionCode = appVersionCode,
            currentVersionName = appVersionName,
            pushProviderName = systemPushProvider.providerName,
            pushConfigured = systemPushProvider.isConfigured
        )
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            prefsStore.preferences.collectLatest { prefs ->
                _uiState.update { it.copy(preferences = prefs) }
            }
        }
        refreshSavedProjects()
    }

    fun setUiStyle(style: UiDesignStyle) {
        viewModelScope.launch { prefsStore.setUiStyle(style) }
    }

    fun setColorMode(mode: ThemeColorMode) {
        viewModelScope.launch { prefsStore.setColorMode(mode) }
    }

    fun saveServerUrl(url: String) {
        viewModelScope.launch {
            prefsStore.setServerBaseUrl(url)
            _uiState.update { it.copy(actionMessage = "服务器地址已保存：${url.trim()}") }
        }
    }

    fun setAutoCheckUpdate(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setAutoCheckUpdate(enabled) }
    }

    fun setBackgroundSync(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setBackgroundSync(enabled) }
    }

    fun testServerConnection(urlOverride: String? = null) {
        val url = urlOverride ?: _uiState.value.preferences.serverBaseUrl
        viewModelScope.launch {
            _uiState.update { it.copy(pingStatusText = "正在测试连接...") }
            apiClient.pingServer(url).fold(
                onSuccess = { ms ->
                    _uiState.update {
                        it.copy(
                            pingLatencyMs = ms,
                            pingStatusText = "连接正常（延迟 ${ms}ms）"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            pingLatencyMs = null,
                            pingStatusText = "连接失败：${err.message}"
                        )
                    }
                }
            )
        }
    }

    fun checkForUpdates(silentIfLatest: Boolean = false) {
        val url = _uiState.value.preferences.serverBaseUrl
        viewModelScope.launch {
            if (!silentIfLatest) {
                _uiState.update { it.copy(updateStatusText = "正在检查远端版本...") }
            }
            when (val res = updateManager.checkForUpdate(url, appVersionCode)) {
                is UpdateCheckResult.UpToDate -> {
                    if (!silentIfLatest) {
                        _uiState.update { it.copy(updateStatusText = "当前已是最新版本 v$appVersionName") }
                    }
                }
                is UpdateCheckResult.UpdateAvailable -> {
                    _uiState.update {
                        it.copy(
                            availableUpdate = res.info,
                            forceUpdate = res.forceUpdate,
                            updateStatusText = "发现新版本 v${res.info.versionName}"
                        )
                    }
                }
                is UpdateCheckResult.Failed -> {
                    if (!silentIfLatest) {
                        _uiState.update { it.copy(updateStatusText = res.message) }
                    }
                }
            }
        }
    }

    fun dismissUpdateDialog() {
        if (!_uiState.value.forceUpdate) {
            _uiState.update { it.copy(availableUpdate = null, downloadProgress = null) }
        }
    }

    fun downloadAndInstallUpdate() {
        val info = _uiState.value.availableUpdate ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(downloadProgress = 0f, updateStatusText = "正在下载更新包...") }
            updateManager.downloadApk(info) { progress ->
                _uiState.update { it.copy(downloadProgress = progress) }
            }.fold(
                onSuccess = { apkFile ->
                    _uiState.update { it.copy(downloadProgress = null, updateStatusText = "下载完成，准备安装") }
                    if (!updateManager.canInstallPackages()) {
                        appContext.startActivity(updateManager.createUnknownSourcesSettingsIntent())
                    } else {
                        appContext.startActivity(updateManager.createInstallIntent(apkFile))
                    }
                },
                onFailure = { err ->
                    if (err is ExternalBrowserDownloadRequiredException) {
                        appContext.startActivity(updateManager.createBrowserDownloadIntent(err.targetUrl))
                        _uiState.update {
                            it.copy(
                                availableUpdate = null,
                                downloadProgress = null,
                                updateStatusText = "已在浏览器打开 v${info.versionName} 下载页，请保存并安装"
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                downloadProgress = null,
                                updateStatusText = "下载更新失败：${err.message}"
                            )
                        }
                    }
                }
            )
        }
    }

    fun syncNoticesAndResources() {
        viewModelScope.launch {
            val noticesRes = pushAndResourceManager.syncNotices()
            val packRes = pushAndResourceManager.syncResourcePacks()
            _uiState.update { state ->
                state.copy(
                    notices = noticesRes.getOrElse { state.notices },
                    resources = packRes.getOrElse { state.resources },
                    actionMessage = if (noticesRes.isSuccess || packRes.isSuccess) {
                        "已从阿里云服务器同步公告与素材包"
                    } else {
                        "远端同步失败，请检查服务器地址是否可访问"
                    }
                )
            }
        }
    }

    fun downloadResourcePack(pack: RemoteResourcePack) {
        viewModelScope.launch {
            _uiState.update { it.copy(actionMessage = "正在下载 ${pack.name}...") }
            pushAndResourceManager.downloadResourcePack(pack).fold(
                onSuccess = { file ->
                    _uiState.update { it.copy(actionMessage = "素材包已安装：${pack.name} (${file.name})") }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(actionMessage = "下载失败：${err.message}") }
                }
            )
        }
    }

    fun dismissNotice(noticeId: String) {
        viewModelScope.launch { prefsStore.dismissNotice(noticeId) }
    }

    fun triggerLocalSystemNotificationDemo() {
        val ok = SystemNotificationHelper.showSystemNotification(
            context = appContext,
            payload = PushPayload(
                messageId = "demo_${System.currentTimeMillis()}",
                title = "璃瞳 · 远端推送通道测试",
                body = "系统级通知栏通道运行正常，后续开通阿里云移动推送后将直接复用此通道。",
                channel = PushChannelType.NOTICES,
                receivedAtEpochMs = System.currentTimeMillis()
            )
        )
        _uiState.update {
            it.copy(
                actionMessage = if (ok) "已发送系统通知栏测试消息" else "请先在系统设置中授予通知权限"
            )
        }
    }

    fun refreshSavedProjects() {
        viewModelScope.launch {
            val projects = projectRepository.listProjects()
            _uiState.update { it.copy(savedProjects = projects) }
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            projectRepository.deleteProject(projectId)
            refreshSavedProjects()
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(actionMessage = null) }
    }
}
