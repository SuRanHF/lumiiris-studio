package com.bjd.iriscraft.core.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.bjd.iriscraft.core.model.PushChannelType
import com.bjd.iriscraft.core.model.PushPayload

/**
 * Pluggable Service Provider Interface (SPI) for System-Level Push SDKs
 * (e.g., Aliyun EMAS Push, JPush, MiPush, FCM).
 *
 * Replace or extend [AliyunEmasPushAdapter] once console AppKey/AppSecret are provisioned.
 */
interface SystemPushProvider {
    val providerName: String
    val isConfigured: Boolean
    fun initialize(context: Context)
    fun getDeviceToken(): String?
    fun bindAlias(alias: String)
}

class AliyunEmasPushAdapter(
    private val appKey: String = "",
    private val appSecret: String = ""
) : SystemPushProvider {
    override val providerName: String = "阿里云移动推送 (EMAS) 预留通道"
    override val isConfigured: Boolean
        get() = appKey.isNotBlank() && appSecret.isNotBlank()

    override fun initialize(context: Context) {
        if (!isConfigured) return
        // Integration point:
        // PushServiceFactory.init(context)
        // PushServiceFactory.getCloudPushService().register(context, ...)
    }

    override fun getDeviceToken(): String? = if (isConfigured) "pending_sdk_registration" else null

    override fun bindAlias(alias: String) {
        if (!isConfigured) return
        // PushServiceFactory.getCloudPushService().bindAccount(alias, ...)
    }
}

object SystemNotificationHelper {

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        PushChannelType.entries.forEach { type ->
            val importance = if (type == PushChannelType.UPDATES) {
                NotificationManager.IMPORTANCE_HIGH
            } else {
                NotificationManager.IMPORTANCE_DEFAULT
            }
            val channel = NotificationChannel(type.channelId, type.channelName, importance)
            manager.createNotificationChannel(channel)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun showSystemNotification(
        context: Context,
        payload: PushPayload,
        launchActivityClass: Class<*>? = null
    ): Boolean {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return false

        val launchIntent = launchActivityClass?.let { Intent(context, it) }
            ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pendingIntent = launchIntent?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            PendingIntent.getActivity(
                context,
                payload.messageId.hashCode(),
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notification = NotificationCompat.Builder(context, payload.channel.channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(payload.title)
            .setContentText(payload.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(payload.body))
            .setAutoCancel(true)
            .apply { if (pendingIntent != null) setContentIntent(pendingIntent) }
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(payload.messageId.hashCode(), notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
