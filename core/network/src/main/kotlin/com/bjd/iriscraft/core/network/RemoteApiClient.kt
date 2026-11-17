package com.bjd.iriscraft.core.network

import com.bjd.iriscraft.core.model.AppVersionInfo
import com.bjd.iriscraft.core.model.InAppNotice
import com.bjd.iriscraft.core.model.RemoteResourcePack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Serializable
data class NoticesResponseEnvelope(
    val notices: List<InAppNotice> = emptyList()
)

@Serializable
data class ResourcesResponseEnvelope(
    val resources: List<RemoteResourcePack> = emptyList()
)

@Serializable
private data class GitHubAssetDto(
    val name: String = "",
    val browser_download_url: String = "",
    val size: Long = 0L
)

@Serializable
private data class GitHubReleaseDto(
    val tag_name: String = "",
    val name: String = "",
    val body: String = "",
    val published_at: String = "",
    val assets: List<GitHubAssetDto> = emptyList()
)

/**
 * Standardized HTTP client supporting:
 * 1. Aliyun / custom REST API (`docs/05_API_SPEC.md`)
 * 2. GitHub Public Releases repository (`https://github.com/owner/repo`) — works even with closed source via Releases-only repo
 * 3. Direct static JSON manifest URL (`https://.../version.json`)
 */
class RemoteApiClient(
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun pingServer(baseUrl: String): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = normalizeBaseUrl(baseUrl)
            val start = System.currentTimeMillis()
            val ghRepo = parseGitHubRepo(clean)
            val probeUrl = when {
                ghRepo != null -> "https://api.github.com/repos/${ghRepo.first}/${ghRepo.second}"
                clean.endsWith(".json", ignoreCase = true) -> clean
                else -> "$clean/api/v1/app/version"
            }
            val req = Request.Builder()
                .url(probeUrl)
                .header("Accept", "application/vnd.github+json, application/json")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.message}")
            }
            System.currentTimeMillis() - start
        }
    }

    suspend fun fetchLatestVersion(baseUrl: String): Result<AppVersionInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = normalizeBaseUrl(baseUrl)
            val ghRepo = parseGitHubRepo(clean)
            if (ghRepo != null) {
                return@runCatching fetchFromGitHub(ghRepo.first, ghRepo.second)
            }
            val url = if (clean.endsWith(".json", ignoreCase = true)) clean else "$clean/api/v1/app/version"
            val req = Request.Builder().url(url).get().build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("检查更新失败: HTTP ${resp.code}")
                val body = resp.body?.string() ?: error("服务器返回空响应")
                json.decodeFromString<AppVersionInfo>(body)
            }
        }
    }

    private fun fetchFromGitHub(owner: String, repo: String): AppVersionInfo {
        // Prefer version.json in Releases repo main branch if published; else parse GitHub Releases /latest
        val rawUrl = "https://raw.githubusercontent.com/$owner/$repo/main/version.json"
        val rawReq = Request.Builder().url(rawUrl).get().build()
        runCatching {
            okHttpClient.newCall(rawReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string()
                    if (!body.isNullOrBlank()) {
                        return json.decodeFromString<AppVersionInfo>(body)
                    }
                }
            }
        }

        val apiUrl = "https://api.github.com/repos/$owner/$repo/releases/latest"
        val apiReq = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()
        okHttpClient.newCall(apiReq).execute().use { resp ->
            if (!resp.isSuccessful) error("GitHub 检查更新失败: HTTP ${resp.code}")
            val body = resp.body?.string() ?: error("GitHub 返回空响应")
            val rel = json.decodeFromString<GitHubReleaseDto>(body)
            val apkAsset = rel.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
                ?: error("GitHub Release 未挂载 .apk 安装包")
            val verName = rel.tag_name.trim().removePrefix("v").removePrefix("V").ifBlank { "1.0.0" }
            val codeFromBody = Regex("versionCode\\s*[:=]\\s*(\\d+)", RegexOption.IGNORE_CASE)
                .find(rel.body)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val shaFromBody = Regex("sha256\\s*[:=]\\s*([a-fA-F0-9]{64})", RegexOption.IGNORE_CASE)
                .find(rel.body)?.groupValues?.getOrNull(1).orEmpty()
            val inferredCode = codeFromBody ?: inferVersionCode(verName)
            return AppVersionInfo(
                versionCode = inferredCode,
                versionName = verName,
                changelog = rel.body.ifBlank { rel.name },
                apkUrl = apkAsset.browser_download_url,
                sha256 = shaFromBody,
                fileSizeBytes = apkAsset.size,
                publishedAt = rel.published_at
            )
        }
    }

    private fun inferVersionCode(verName: String): Int {
        val parts = verName.split('.').mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val major = parts.getOrElse(0) { 1 }
        val minor = parts.getOrElse(1) { 0 }
        val patch = parts.getOrElse(2) { 0 }
        return major * 100 + minor * 10 + patch
    }

    private fun parseGitHubRepo(cleanUrl: String): Pair<String, String>? {
        val regex = Regex("^https?://github\\.com/([^/]+)/([^/?#]+?)(?:\\.git)?(?:/.*)?$", RegexOption.IGNORE_CASE)
        val m = regex.matchEntire(cleanUrl) ?: return null
        return m.groupValues[1] to m.groupValues[2]
    }

    suspend fun fetchNotices(baseUrl: String): Result<List<InAppNotice>> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = normalizeBaseUrl(baseUrl)
            val ghRepo = parseGitHubRepo(clean)
            if (ghRepo != null) {
                val url = "https://raw.githubusercontent.com/${ghRepo.first}/${ghRepo.second}/main/notices.json"
                val req = Request.Builder().url(url).get().build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (resp.code == 404) return@runCatching emptyList()
                    if (!resp.isSuccessful) error("拉取公告失败: HTTP ${resp.code}")
                    val body = resp.body?.string() ?: return@runCatching emptyList()
                    return@runCatching json.decodeFromString<NoticesResponseEnvelope>(body).notices
                }
            }
            val req = Request.Builder().url("$clean/api/v1/notices").get().build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("拉取公告失败: HTTP ${resp.code}")
                val body = resp.body?.string() ?: error("服务器返回空响应")
                json.decodeFromString<NoticesResponseEnvelope>(body).notices
            }
        }
    }

    suspend fun fetchResourcePacks(baseUrl: String): Result<List<RemoteResourcePack>> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = normalizeBaseUrl(baseUrl)
            val ghRepo = parseGitHubRepo(clean)
            if (ghRepo != null) {
                val url = "https://raw.githubusercontent.com/${ghRepo.first}/${ghRepo.second}/main/resources.json"
                val req = Request.Builder().url(url).get().build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (resp.code == 404) return@runCatching emptyList()
                    if (!resp.isSuccessful) error("拉取远端素材包失败: HTTP ${resp.code}")
                    val body = resp.body?.string() ?: return@runCatching emptyList()
                    return@runCatching json.decodeFromString<ResourcesResponseEnvelope>(body).resources
                }
            }
            val req = Request.Builder().url("$clean/api/v1/resources").get().build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("拉取远端素材包失败: HTTP ${resp.code}")
                val body = resp.body?.string() ?: error("服务器返回空响应")
                json.decodeFromString<ResourcesResponseEnvelope>(body).resources
            }
        }
    }

    suspend fun downloadFile(
        url: String,
        destFile: File,
        expectedSha256: String = "",
        onProgress: (Float) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(url).get().build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("下载失败: HTTP ${resp.code}")
                val body = resp.body ?: error("下载内容为空")
                val total = body.contentLength()
                destFile.parentFile?.mkdirs()

                val digest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(16 * 1024)
                var downloaded = 0L

                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            downloaded += read
                            if (total > 0L) {
                                onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }

                if (expectedSha256.isNotBlank()) {
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) {
                        destFile.delete()
                        error("文件校验失败 (SHA-256 不匹配)")
                    }
                }
                onProgress(1f)
                destFile
            }
        }
    }

    private fun normalizeBaseUrl(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            "服务器地址必须以 http:// 或 https:// 开头"
        }
        return trimmed
    }
}
