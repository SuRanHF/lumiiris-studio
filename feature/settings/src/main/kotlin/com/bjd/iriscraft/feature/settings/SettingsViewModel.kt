package com.bjd.iriscraft.feature.settings

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bjd.iriscraft.core.model.AppPreferencesModel
import com.bjd.iriscraft.core.model.AppRuntimeDiagnostics
import com.bjd.iriscraft.core.model.AppVersionInfo
import com.bjd.iriscraft.core.model.DiagnosticsSnapshot
import com.bjd.iriscraft.core.model.InAppNotice
import com.bjd.iriscraft.core.model.IrisProject
import com.bjd.iriscraft.core.model.PushChannelType
import com.bjd.iriscraft.core.model.PushPayload
import com.bjd.iriscraft.core.model.RemoteResourcePack
import com.bjd.iriscraft.core.model.CustomThemePalette
import com.bjd.iriscraft.core.model.EmptyHomeStyle
import com.bjd.iriscraft.core.model.ExportNamingConfig
import com.bjd.iriscraft.core.model.QuickBatchExportFormat
import com.bjd.iriscraft.core.model.QuickBatchExportPreset
import com.bjd.iriscraft.core.model.QuickBatchJobItem
import com.bjd.iriscraft.core.model.ThemeColorMode
import com.bjd.iriscraft.core.model.UiDesignStyle
import com.bjd.iriscraft.core.model.WorkspaceLayoutScheme
import com.bjd.iriscraft.core.network.AppPreferencesStore
import com.bjd.iriscraft.core.network.ExternalBrowserDownloadRequiredException
import com.bjd.iriscraft.core.network.RemoteApiClient
import com.bjd.iriscraft.core.project.AppStorageUsage
import com.bjd.iriscraft.core.project.ProjectRepository
import com.bjd.iriscraft.core.push.AliyunEmasPushAdapter
import com.bjd.iriscraft.core.push.InAppPushAndResourceManager
import com.bjd.iriscraft.core.push.SystemNotificationHelper
import com.bjd.iriscraft.core.push.SystemPushProvider
import com.bjd.iriscraft.core.update.UpdateCheckResult
import com.bjd.iriscraft.core.update.UpdateManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    val updateDialogError: String? = null,
    val readyToInstallCachedApk: Boolean = false,
    val notices: List<InAppNotice> = emptyList(),
    val resources: List<RemoteResourcePack> = emptyList(),
    val savedProjects: List<IrisProject> = emptyList(),
    val storageUsage: AppStorageUsage? = null,
    val pushProviderName: String = "阿里云移动推送 (EMAS) 预留通道",
    val pushConfigured: Boolean = false,
    val diagnosticsSnapshot: DiagnosticsSnapshot = AppRuntimeDiagnostics.getSnapshot(),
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
        refreshStorageUsage()
    }

    fun setUiStyle(style: UiDesignStyle) {
        viewModelScope.launch { prefsStore.setUiStyle(style) }
    }

    fun setColorMode(mode: ThemeColorMode) {
        viewModelScope.launch { prefsStore.setColorMode(mode) }
    }

    fun setWorkspaceLayoutScheme(scheme: WorkspaceLayoutScheme) {
        viewModelScope.launch { prefsStore.setWorkspaceLayoutScheme(scheme) }
    }

    fun setEmptyHomeStyle(style: EmptyHomeStyle) {
        viewModelScope.launch { prefsStore.setEmptyHomeStyle(style) }
    }

    fun setCustomPalette(enabled: Boolean, palette: CustomThemePalette?) {
        viewModelScope.launch { prefsStore.setCustomPalette(enabled, palette) }
    }

    fun setImportOriginalSizeByDefault(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setImportOriginalSizeByDefault(enabled) }
    }

    fun setExportNaming(naming: ExportNamingConfig) {
        viewModelScope.launch { prefsStore.setExportNaming(naming) }
    }

    fun setQuickBatchState(
        format: QuickBatchExportFormat,
        jobs: List<QuickBatchJobItem>,
        presets: List<QuickBatchExportPreset>? = null
    ) {
        viewModelScope.launch { prefsStore.setQuickBatchState(format, jobs, presets) }
    }

    fun saveServerUrl(url: String) {
        viewModelScope.launch {
            prefsStore.setServerBaseUrl(url)
            _uiState.update { it.copy(actionMessage = "服务器地址已保存：${url.trim()}") }
        }
    }

    fun switchUpdateChannel(isTestChannel: Boolean) {
        val targetUrl = if (isTestChannel) {
            RemoteApiClient.DEFAULT_TEST_REPO
        } else {
            RemoteApiClient.DEFAULT_OFFICIAL_REPO
        }
        viewModelScope.launch {
            prefsStore.setServerBaseUrl(targetUrl)
            val label = if (isTestChannel) "测试版" else "正式版"
            val route = if (isTestChannel) "jsDelivr CDN (@dev) → GitHub 滚动测试版" else "jsDelivr CDN (@master) → GitHub 主仓库"
            _uiState.update {
                it.copy(
                    pingStatusText = null,
                    actionMessage = "已切换为${label}更新源：$route"
                )
            }
        }
    }

    fun setAutoCheckUpdate(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setAutoCheckUpdate(enabled) }
    }

    fun setBackgroundSync(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setBackgroundSync(enabled) }
    }

    fun setOnboardingCompleted(completed: Boolean) {
        viewModelScope.launch { prefsStore.setOnboardingCompleted(completed) }
    }

    fun testServerConnection(urlOverride: String? = null) {
        val url = urlOverride ?: _uiState.value.preferences.serverBaseUrl
        viewModelScope.launch {
            _uiState.update { it.copy(pingStatusText = "正在测试连接（Gitee → GitHub）...") }
            apiClient.pingServerWithDetail(url).fold(
                onSuccess = { (ms, sourceLabel) ->
                    _uiState.update {
                        it.copy(
                            pingLatencyMs = ms,
                            pingStatusText = "连接正常 · $sourceLabel（延迟 ${ms}ms）"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            pingLatencyMs = null,
                            pingStatusText = "连接失败：${err.message}（更新时将自动回退天翼云盘）"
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
                _uiState.update { it.copy(updateStatusText = "正在检查远端版本（Gitee → GitHub）...") }
            }
            when (val res = updateManager.checkForUpdate(url, appVersionCode)) {
                is UpdateCheckResult.UpToDate -> {
                    if (!silentIfLatest) {
                        _uiState.update { it.copy(updateStatusText = "当前已是最新版本 v$appVersionName") }
                    }
                }
                is UpdateCheckResult.UpdateAvailable -> {
                    val hasCached = updateManager.getCachedVerifiedApk(res.info) != null
                    _uiState.update {
                        it.copy(
                            availableUpdate = res.info,
                            forceUpdate = res.forceUpdate,
                            updateDialogError = null,
                            readyToInstallCachedApk = hasCached,
                            updateStatusText = "发现新版本 v${res.info.versionName}"
                        )
                    }
                }
                is UpdateCheckResult.Failed -> {
                    if (!silentIfLatest) {
                        openCloudDriveFallback(reason = res.message)
                    }
                }
            }
        }
    }

    private fun openCloudDriveFallback(reason: String) {
        val code = RemoteApiClient.DEFAULT_CLOUD_DRIVE_ACCESS_CODE
        copyAccessCodeIfPresent(code)
        runCatching {
            appContext.startActivity(updateManager.createBrowserDownloadIntent(RemoteApiClient.DEFAULT_CLOUD_DRIVE_URL))
        }
        _uiState.update {
            it.copy(
                updateStatusText = "$reason；已自动复制访问码 $code 并跳转至天翼云盘",
                actionMessage = "Gitee 与 GitHub 均检测失败，已跳转天翼云盘（访问码 $code 已复制）"
            )
        }
    }

    fun dismissUpdateDialog() {
        if (!_uiState.value.forceUpdate && _uiState.value.downloadProgress == null) {
            _uiState.update {
                it.copy(
                    availableUpdate = null,
                    downloadProgress = null,
                    updateDialogError = null
                )
            }
        }
    }

    fun downloadAndInstallUpdate(useDirectFallback: Boolean = false) {
        val info = _uiState.value.availableUpdate ?: return
        viewModelScope.launch {
            // Check cached verified APK first so permission return installs immediately without re-downloading
            val cached = updateManager.getCachedVerifiedApk(info)
            if (cached != null) {
                if (!updateManager.canInstallPackages()) {
                    appContext.startActivity(updateManager.createUnknownSourcesSettingsIntent())
                    _uiState.update {
                        it.copy(
                            readyToInstallCachedApk = true,
                            updateDialogError = "安装包已就绪，请先开启「允许安装来自此来源的应用」后返回，再点立即安装即可。"
                        )
                    }
                } else {
                    _uiState.update { it.copy(updateDialogError = null, updateStatusText = "正在调起安装器...") }
                    appContext.startActivity(updateManager.createInstallIntent(cached))
                }
                return@launch
            }

            if (!useDirectFallback && updateManager.isExternalSharePageUrl(info.apkUrl)) {
                openExternalUpdateDownload()
                return@launch
            }

            _uiState.update {
                it.copy(
                    downloadProgress = 0f,
                    updateDialogError = null,
                    updateStatusText = "正在下载更新包..."
                )
            }
            updateManager.downloadApk(
                info = info,
                onProgress = { progress ->
                    _uiState.update { it.copy(downloadProgress = progress) }
                },
                forceDirectFallback = useDirectFallback
            ).fold(
                onSuccess = { apkFile ->
                    _uiState.update {
                        it.copy(
                            downloadProgress = null,
                            readyToInstallCachedApk = true,
                            updateDialogError = null,
                            updateStatusText = "下载完成，准备安装"
                        )
                    }
                    if (!updateManager.canInstallPackages()) {
                        appContext.startActivity(updateManager.createUnknownSourcesSettingsIntent())
                        _uiState.update {
                            it.copy(
                                updateDialogError = "安装包已下载完成！请在系统设置授权「允许安装未知来源应用」后返回，再点一下「立即安装」即可（无需重复下载）。"
                            )
                        }
                    } else {
                        appContext.startActivity(updateManager.createInstallIntent(apkFile))
                    }
                },
                onFailure = { err ->
                    if (err is ExternalBrowserDownloadRequiredException) {
                        val effectiveCode = info.accessCode.ifBlank { RemoteApiClient.DEFAULT_CLOUD_DRIVE_ACCESS_CODE }
                        copyAccessCodeIfPresent(effectiveCode)
                        appContext.startActivity(updateManager.createBrowserDownloadIntent(err.targetUrl))
                        val codeHint = if (effectiveCode.isNotBlank()) "（已复制访问码：$effectiveCode）" else ""
                        _uiState.update {
                            it.copy(
                                availableUpdate = null,
                                downloadProgress = null,
                                updateDialogError = null,
                                updateStatusText = "已在浏览器打开 v${info.versionName} 天翼云盘/下载页$codeHint"
                            )
                        }
                    } else {
                        val reason = err.message ?: "网络连接失败"
                        _uiState.update {
                            it.copy(
                                downloadProgress = null,
                                updateDialogError = "直连下载失败：$reason\n建议点击下方「在天翼云盘/浏览器打开」完成下载。",
                                updateStatusText = "下载更新失败：$reason"
                            )
                        }
                    }
                }
            )
        }
    }

    fun openExternalUpdateDownload() {
        val info = _uiState.value.availableUpdate ?: return
        val target = updateManager.preferredExternalUrl(info)
        if (target.isBlank()) return
        val effectiveCode = info.accessCode.ifBlank { RemoteApiClient.DEFAULT_CLOUD_DRIVE_ACCESS_CODE }
        copyAccessCodeIfPresent(effectiveCode)
        appContext.startActivity(updateManager.createBrowserDownloadIntent(target))
        val codeHint = if (effectiveCode.isNotBlank()) "（已自动复制访问码：$effectiveCode）" else ""
        _uiState.update {
            it.copy(
                updateDialogError = null,
                actionMessage = "已打开下载页面$codeHint",
                updateStatusText = "已前往浏览器下载 v${info.versionName}$codeHint"
            )
        }
    }

    private fun copyAccessCodeIfPresent(code: String) {
        val clean = code.trim()
        if (clean.isEmpty()) return
        runCatching {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("网盘访问码", clean))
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
            val usage = projectRepository.computeStorageUsage(appContext.cacheDir)
            _uiState.update { it.copy(savedProjects = projects, storageUsage = usage) }
        }
    }

    fun refreshStorageUsage() {
        viewModelScope.launch {
            val usage = projectRepository.computeStorageUsage(appContext.cacheDir)
            _uiState.update { it.copy(storageUsage = usage) }
        }
    }

    fun clearTemporaryCaches() {
        viewModelScope.launch {
            val freed = projectRepository.pruneStaleCaches(
                cacheDir = appContext.cacheDir,
                currentVersionName = appVersionName,
                aggressive = true
            )
            val usage = projectRepository.computeStorageUsage(appContext.cacheDir)
            val freedMb = "%.1f MB".format(freed / (1024f * 1024f))
            _uiState.update {
                it.copy(
                    storageUsage = usage,
                    actionMessage = "已清理临时缓存 $freedMb（临时 PSD / 旧安装包 / 导出缓存）"
                )
            }
        }
    }

    fun renameSavedProject(projectId: String, newName: String) {
        viewModelScope.launch {
            val ok = projectRepository.renameProject(projectId, newName)
            refreshSavedProjects()
            _uiState.update {
                it.copy(actionMessage = if (ok) "已重命名工程为「${newName.trim()}」" else "重命名失败：名称不能为空")
            }
        }
    }

    fun deleteSavedProject(projectId: String) {
        viewModelScope.launch {
            projectRepository.deleteProject(projectId)
            refreshSavedProjects()
            _uiState.update { it.copy(actionMessage = "已删除工程草稿及其素材目录") }
        }
    }

    fun deleteProject(projectId: String) = deleteSavedProject(projectId)

    fun clearMessage() {
        _uiState.update { it.copy(actionMessage = null) }
    }

    fun refreshDiagnostics() {
        _uiState.update { it.copy(diagnosticsSnapshot = AppRuntimeDiagnostics.getSnapshot()) }
    }

    fun prepareErrorLogTextFile(): File {
        val logDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
        return AppRuntimeDiagnostics.exportReportToTextFile(
            outputDir = logDir,
            extraMemorySummary = buildSystemMemorySummary()
        )
    }

    fun saveErrorLogToCustomUri(targetUri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val txtFile = prepareErrorLogTextFile()
                    val resolver = appContext.contentResolver
                    val stream = resolver.openOutputStream(targetUri, "wt")
                        ?: resolver.openOutputStream(targetUri, "w")
                        ?: resolver.openOutputStream(targetUri)
                        ?: error("无法打开目标日志保存路径")
                    stream.use { out ->
                        txtFile.inputStream().use { input -> input.copyTo(out) }
                        out.flush()
                    }
                    txtFile.name
                }
            }.onSuccess { fileName ->
                refreshDiagnostics()
                _uiState.update {
                    it.copy(actionMessage = "已导出纯文本运行日志：$fileName（不含任何软件图形）")
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(actionMessage = "日志导出失败：${err.message ?: err.javaClass.simpleName}")
                }
            }
        }
    }

    fun saveErrorLogToDownloads() {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val txtFile = prepareErrorLogTextFile()
                    val resolver = appContext.contentResolver
                    val relPath = "${Environment.DIRECTORY_DOWNLOADS}/LumiIris"
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, txtFile.name)
                        put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    val uri = resolver.insert(collection, values)
                        ?: error("系统下载目录创建日志文件失败")
                    try {
                        resolver.openOutputStream(uri)?.use { out ->
                            txtFile.inputStream().use { input -> input.copyTo(out) }
                            out.flush()
                        } ?: error("无法写入系统下载目录流")
                        resolver.update(
                            uri,
                            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                            null,
                            null
                        )
                    } catch (t: Throwable) {
                        runCatching { resolver.delete(uri, null, null) }
                        throw t
                    }
                    "$relPath/${txtFile.name}"
                }
            }.onSuccess { savedPath ->
                refreshDiagnostics()
                _uiState.update {
                    it.copy(actionMessage = "已保存纯文本运行日志至 $savedPath（不含任何图片数据）")
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(actionMessage = "保存错误日志失败：${err.message ?: err.javaClass.simpleName}")
                }
            }
        }
    }

    fun copyErrorLogToClipboard() {
        val text = AppRuntimeDiagnostics.buildPlainTextReport(extraMemorySummary = buildSystemMemorySummary())
        runCatching {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("璃瞳纯文本运行诊断日志", text))
        }.onSuccess {
            refreshDiagnostics()
            _uiState.update {
                it.copy(actionMessage = "已复制纯文本运行日志到剪贴板（不含任何图片数据，可直接粘贴反馈）")
            }
        }.onFailure { err ->
            _uiState.update {
                it.copy(actionMessage = "复制日志失败：${err.message ?: err.javaClass.simpleName}")
            }
        }
    }

    fun reportLogShareFailure(err: Throwable) {
        _uiState.update {
            it.copy(actionMessage = "调起系统分享失败：${err.message ?: err.javaClass.simpleName}；可改点「存入下载目录」或「复制纯文本日志」")
        }
    }

    fun clearErrorLogRecords() {
        AppRuntimeDiagnostics.clearRecordedErrors()
        refreshDiagnostics()
        _uiState.update { it.copy(actionMessage = "已清空历史崩溃与报错摘要记录") }
    }

    private fun buildSystemMemorySummary(): String? = runCatching {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching null
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        "avail=${mi.availMem / (1024L * 1024L)}MB / total=${mi.totalMem / (1024L * 1024L)}MB, lowMemory=${mi.lowMemory}"
    }.getOrNull()
}
