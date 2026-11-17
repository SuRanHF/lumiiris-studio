package com.bjd.iriscraft.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.bjd.iriscraft.core.model.AppVersionInfo
import com.bjd.iriscraft.core.network.ExternalBrowserDownloadRequiredException
import com.bjd.iriscraft.core.network.RemoteApiClient
import java.io.File

sealed interface UpdateCheckResult {
    data object UpToDate : UpdateCheckResult
    data class UpdateAvailable(val info: AppVersionInfo, val forceUpdate: Boolean) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

/**
 * Checks Aliyun server version JSON, downloads APK with SHA-256 verification,
 * and launches system package installer via FileProvider.
 */
class UpdateManager(
    private val context: Context,
    private val apiClient: RemoteApiClient
) {
    suspend fun checkForUpdate(baseUrl: String, currentVersionCode: Int): UpdateCheckResult {
        val result = apiClient.fetchLatestVersion(baseUrl)
        return result.fold(
            onSuccess = { remote ->
                val needsForce = remote.forceUpdate || currentVersionCode < remote.minSupportedVersionCode
                if (remote.versionCode > currentVersionCode) {
                    UpdateCheckResult.UpdateAvailable(remote, needsForce)
                } else {
                    UpdateCheckResult.UpToDate
                }
            },
            onFailure = { err ->
                UpdateCheckResult.Failed(err.message ?: "检查更新网络异常")
            }
        )
    }

    suspend fun downloadApk(
        info: AppVersionInfo,
        onProgress: (Float) -> Unit
    ): Result<File> {
        if (isExternalSharePageUrl(info.apkUrl)) {
            return Result.failure(ExternalBrowserDownloadRequiredException(info.apkUrl))
        }
        val outFile = File(context.cacheDir, "updates/LumiIris-v${info.versionName}.apk")
        return apiClient.downloadFile(
            url = info.apkUrl,
            destFile = outFile,
            expectedSha256 = info.sha256,
            onProgress = onProgress
        )
    }

    fun isExternalSharePageUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("123pan.") ||
            lower.contains("123865.") ||
            lower.contains("123684.") ||
            lower.contains("123912.") ||
            lower.contains("pan.baidu.") ||
            lower.contains("quark.cn") ||
            lower.contains("lanzou")
    }

    fun createBrowserDownloadIntent(url: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun createInstallIntent(apkFile: File): Intent {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
