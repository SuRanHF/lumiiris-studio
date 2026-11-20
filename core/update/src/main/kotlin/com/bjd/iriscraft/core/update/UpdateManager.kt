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
import java.security.MessageDigest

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

    fun targetApkCacheFile(info: AppVersionInfo): File =
        File(context.cacheDir, "updates/LumiIris-v${info.versionName}.apk")

    fun getCachedVerifiedApk(info: AppVersionInfo): File? {
        val file = targetApkCacheFile(info)
        if (!file.exists() || file.length() < 100_000L) return null
        if (info.sha256.isNotBlank()) {
            val actual = computeFileSha256(file)
            if (!actual.equals(info.sha256.trim(), ignoreCase = true)) return null
        }
        return file
    }

    fun preferredExternalUrl(info: AppVersionInfo): String =
        info.externalPageUrl.trim().takeIf { it.isNotEmpty() }
            ?: info.apkUrl.trim().takeIf { it.isNotEmpty() && isExternalSharePageUrl(it) }
            ?: RemoteApiClient.DEFAULT_CLOUD_DRIVE_URL

    fun preferredDirectApkUrls(info: AppVersionInfo): List<String> =
        listOf(info.apkUrl, info.fallbackApkUrl)
            .map { it.trim() }
            .filter { it.isNotEmpty() && !isExternalSharePageUrl(it) }
            .distinct()

    suspend fun downloadApk(
        info: AppVersionInfo,
        onProgress: (Float) -> Unit,
        forceDirectFallback: Boolean = false
    ): Result<File> {
        getCachedVerifiedApk(info)?.let { cached ->
            onProgress(1f)
            return Result.success(cached)
        }

        if (!forceDirectFallback && info.apkUrl.isNotBlank() && isExternalSharePageUrl(info.apkUrl)) {
            return Result.failure(ExternalBrowserDownloadRequiredException(info.apkUrl))
        }

        val candidates = preferredDirectApkUrls(info)
        if (candidates.isEmpty()) {
            val shareUrl = preferredExternalUrl(info)
            return Result.failure(ExternalBrowserDownloadRequiredException(shareUrl))
        }

        val outFile = targetApkCacheFile(info)
        var lastError: Throwable? = null
        for (url in candidates) {
            onProgress(0f)
            val attempt = apiClient.downloadFile(
                url = url,
                destFile = outFile,
                expectedSha256 = info.sha256,
                onProgress = onProgress
            )
            if (attempt.isSuccess) return attempt
            lastError = attempt.exceptionOrNull()
        }
        val cloudFallbackUrl = preferredExternalUrl(info)
        if (cloudFallbackUrl.isNotBlank()) {
            return Result.failure(ExternalBrowserDownloadRequiredException(cloudFallbackUrl))
        }
        return Result.failure(lastError ?: IllegalStateException("下载地址暂不可用"))
    }

    fun isExternalSharePageUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("cloud.189.cn") ||
            lower.contains("189.cn/") ||
            lower.contains("123pan.") ||
            lower.contains("123865.") ||
            lower.contains("123684.") ||
            lower.contains("123912.") ||
            lower.contains("pan.baidu.") ||
            lower.contains("quark.cn") ||
            lower.contains("lanzou") ||
            lower.contains("alipan.") ||
            lower.contains("aliyundrive.") ||
            lower.contains("drive.uc.cn") ||
            lower.contains("ctfile.")
    }

    private fun computeFileSha256(file: File): String = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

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
