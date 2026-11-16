package com.bjd.iriscraft

import android.app.Application
import android.content.Context
import com.bjd.iriscraft.core.network.AppPreferencesStore
import com.bjd.iriscraft.core.network.RemoteApiClient
import com.bjd.iriscraft.core.project.ProjectRepository
import com.bjd.iriscraft.core.push.AliyunEmasPushAdapter
import com.bjd.iriscraft.core.push.InAppPushAndResourceManager
import com.bjd.iriscraft.core.push.PushSyncWorker
import com.bjd.iriscraft.core.push.SystemNotificationHelper
import com.bjd.iriscraft.core.push.SystemPushProvider
import com.bjd.iriscraft.core.update.UpdateManager

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val prefsStore = AppPreferencesStore(appContext)
    val apiClient = RemoteApiClient()
    val projectRepository = ProjectRepository(appContext)
    val updateManager = UpdateManager(appContext, apiClient)
    val pushAndResourceManager = InAppPushAndResourceManager(appContext, apiClient, prefsStore)
    val systemPushProvider: SystemPushProvider = AliyunEmasPushAdapter()
}

class IrisCraftApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        SystemNotificationHelper.ensureChannels(this)
        container.systemPushProvider.initialize(this)
        PushSyncWorker.schedulePeriodic(this)
    }
}
