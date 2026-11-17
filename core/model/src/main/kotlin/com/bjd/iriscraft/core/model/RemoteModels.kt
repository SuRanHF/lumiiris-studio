package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable

@Serializable
data class AppVersionInfo(
    val versionCode: Int,
    val versionName: String,
    val minSupportedVersionCode: Int = 1,
    val forceUpdate: Boolean = false,
    val changelog: String = "",
    val apkUrl: String = "",
    val fallbackApkUrl: String = "",
    val externalPageUrl: String = "",
    val accessCode: String = "",
    val sha256: String = "",
    val fileSizeBytes: Long = 0L,
    val publishedAt: String = ""
)

@Serializable
data class InAppNotice(
    val id: String,
    val title: String,
    val body: String,
    val priority: String = "NORMAL", // LOW, NORMAL, HIGH, URGENT
    val actionLabel: String? = null,
    val actionUrl: String? = null,
    val showAsModalOnStartup: Boolean = false,
    val publishedAt: String = "",
    val expiresAt: String? = null
)

@Serializable
data class RemoteResourcePack(
    val id: String,
    val name: String,
    val type: String, // "HIGHLIGHT_OVERLAY" | "PAPER_PRESET" | "TEMPLATE"
    val description: String,
    val version: Int = 1,
    val downloadUrl: String,
    val previewUrl: String? = null,
    val sha256: String = "",
    val fileSizeBytes: Long = 0L
)

@Serializable
enum class PushChannelType(val channelId: String, val channelName: String) {
    UPDATES("iriscraft_updates", "应用更新提醒"),
    NOTICES("iriscraft_notices", "远端公告与活动推送"),
    RESOURCES("iriscraft_resources", "素材与模板同步")
}

@Serializable
data class PushPayload(
    val messageId: String,
    val title: String,
    val body: String,
    val channel: PushChannelType = PushChannelType.NOTICES,
    val deepLink: String? = null,
    val receivedAtEpochMs: Long = 0L
)
