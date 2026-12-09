package com.bjd.iriscraft

import android.app.Application
import android.content.Context
import android.os.Build
import com.bjd.iriscraft.core.model.AppRuntimeDiagnostics
import com.bjd.iriscraft.core.network.AppPreferencesStore
import com.bjd.iriscraft.core.network.RemoteApiClient
import com.bjd.iriscraft.core.project.EyeLibraryRepository
import com.bjd.iriscraft.core.project.ProjectRepository
import com.bjd.iriscraft.core.push.AliyunEmasPushAdapter
import com.bjd.iriscraft.core.push.InAppPushAndResourceManager
import com.bjd.iriscraft.core.push.PushSyncWorker
import com.bjd.iriscraft.core.push.SystemNotificationHelper
import com.bjd.iriscraft.core.push.SystemPushProvider
import com.bjd.iriscraft.core.update.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val prefsStore = AppPreferencesStore(appContext)
    val apiClient = RemoteApiClient()
    val projectRepository = ProjectRepository(appContext)
    val eyeLibraryRepository = EyeLibraryRepository(appContext)
    val updateManager = UpdateManager(appContext, apiClient)
    val pushAndResourceManager = InAppPushAndResourceManager(appContext, apiClient, prefsStore)
    val systemPushProvider: SystemPushProvider = AliyunEmasPushAdapter()
}

class IrisCraftApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val deviceSummary = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}, ABI=${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"})"
        AppRuntimeDiagnostics.init(
            directory = java.io.File(filesDir, "logs"),
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            deviceSummary = deviceSummary
        )
        AppRuntimeDiagnostics.installUncaughtExceptionHandler()
        container = AppContainer(this)
        // Offload notification channels, push SDK, WorkManager SQLite & DataStore warm-up off main startup path
        appScope.launch {
            runCatching { container.prefsStore.preferences.first() }
            runCatching { container.projectRepository.pruneStaleCaches(cacheDir, BuildConfig.VERSION_NAME) }
            SystemNotificationHelper.ensureChannels(this@IrisCraftApplication)
            container.systemPushProvider.initialize(this@IrisCraftApplication)
            PushSyncWorker.schedulePeriodic(this@IrisCraftApplication)
        }
    }
}
