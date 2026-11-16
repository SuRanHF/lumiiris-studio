package com.bjd.iriscraft.core.push

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bjd.iriscraft.core.model.InAppNotice
import com.bjd.iriscraft.core.model.PushChannelType
import com.bjd.iriscraft.core.model.PushPayload
import com.bjd.iriscraft.core.model.RemoteResourcePack
import com.bjd.iriscraft.core.network.AppPreferencesStore
import com.bjd.iriscraft.core.network.RemoteApiClient
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.concurrent.TimeUnit

class InAppPushAndResourceManager(
    private val context: Context,
    private val apiClient: RemoteApiClient,
    private val prefsStore: AppPreferencesStore
) {
    suspend fun syncNotices(): Result<List<InAppNotice>> {
        val prefs = prefsStore.preferences.first()
        return apiClient.fetchNotices(prefs.serverBaseUrl)
    }

    suspend fun syncResourcePacks(): Result<List<RemoteResourcePack>> {
        val prefs = prefsStore.preferences.first()
        return apiClient.fetchResourcePacks(prefs.serverBaseUrl)
    }

    suspend fun downloadResourcePack(
        pack: RemoteResourcePack,
        onProgress: (Float) -> Unit = {}
    ): Result<File> {
        val dirName = when (pack.type) {
            "HIGHLIGHT_OVERLAY" -> "remote_overlays"
            "TEMPLATE" -> "remote_templates"
            else -> "remote_resources"
        }
        val ext = if (pack.type == "HIGHLIGHT_OVERLAY") "png" else "json"
        val destFile = File(context.filesDir, "$dirName/${pack.id}.$ext")
        return apiClient.downloadFile(
            url = pack.downloadUrl,
            destFile = destFile,
            expectedSha256 = pack.sha256,
            onProgress = onProgress
        )
    }
}

/**
 * Periodic WorkManager bridge that keeps system notifications working reliably
 * via Aliyun HTTP polling before third-party vendor Push credentials are enabled.
 */
class PushSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefsStore = AppPreferencesStore(applicationContext)
        val prefs = prefsStore.preferences.first()
        if (!prefs.enableBackgroundNoticeSync) return Result.success()

        val client = RemoteApiClient()
        val noticesResult = client.fetchNotices(prefs.serverBaseUrl)
        noticesResult.onSuccess { list ->
            val unseenUrgent = list.firstOrNull {
                it.id !in prefs.dismissedNoticeIds && (it.priority == "HIGH" || it.priority == "URGENT")
            }
            if (unseenUrgent != null) {
                SystemNotificationHelper.showSystemNotification(
                    context = applicationContext,
                    payload = PushPayload(
                        messageId = unseenUrgent.id,
                        title = unseenUrgent.title,
                        body = unseenUrgent.body,
                        channel = PushChannelType.NOTICES,
                        receivedAtEpochMs = System.currentTimeMillis()
                    )
                )
            }
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "iriscraft_notice_sync"

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<PushSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }
    }
}
