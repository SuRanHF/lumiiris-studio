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
    val created_at: String = "",
    val assets: List<GitHubAssetDto> = emptyList()
)

class ExternalBrowserDownloadRequiredException(val targetUrl: String) :
    IllegalStateException("需要使用系统浏览器打开网盘或网页下载链接")

/**
 * Standardized HTTP client supporting:
 * 1. Gitee Public Releases / raw manifests (`https://gitee.com/owner/repo`) with auto GitHub fallback
 * 2. GitHub Public Releases repository (`https://github.com/owner/repo`)
 * 3. Direct static JSON manifest URL (`https://.../version.json`) or Aliyun REST API (`docs/05_API_SPEC.md`)
 */
class RemoteApiClient(
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        const val GITHUB_OFFICIAL_REPO = "https://github.com/SuRanHF/lumiiris-studio"
        const val DEFAULT_OFFICIAL_REPO = GITHUB_OFFICIAL_REPO
        const val GITHUB_TEST_REPO = "https://github.com/SuRanHF/lumiiris-studio/tree/dev"
        const val DEFAULT_TEST_REPO = GITHUB_TEST_REPO
        const val GITEE_OFFICIAL_REPO = "https://gitee.com/wanoujj/lumiiris-releases"
        const val GITEE_TEST_REPO = "https://gitee.com/wanoujj/lumiiris-test-releases"
        const val DEFAULT_CLOUD_DRIVE_URL = "https://cloud.189.cn/web/share?code=NRfquinUjm6r"
        const val DEFAULT_CLOUD_DRIVE_ACCESS_CODE = "9tv6"
        const val GITHUB_FALLBACK_REPO = GITHUB_OFFICIAL_REPO

        private val DEV_BRANCH_URL_REGEX =
            Regex("lumiiris-studio(?:/tree/|@|#|\\?branch=)dev(?:$|/|\\?|#)", RegexOption.IGNORE_CASE)

        fun isLegacyTestChannelUrl(url: String): Boolean =
            url.contains("lumiiris-test-releases", ignoreCase = true)

        fun isTestChannelUrl(url: String): Boolean =
            isLegacyTestChannelUrl(url) || DEV_BRANCH_URL_REGEX.containsMatchIn(url)

        fun isLegacyOfficialChannelUrl(url: String): Boolean =
            url.contains("lumiiris-releases", ignoreCase = true) && !isLegacyTestChannelUrl(url)

        fun isOfficialChannelUrl(url: String): Boolean =
            (url.contains("lumiiris-studio", ignoreCase = true) || isLegacyOfficialChannelUrl(url)) &&
                !isTestChannelUrl(url)

        fun migrateLegacyServerUrl(storedUrl: String?): String {
            val clean = storedUrl?.trim().orEmpty()
            return when {
                clean.isBlank() || isLegacyOfficialChannelUrl(clean) -> DEFAULT_OFFICIAL_REPO
                isLegacyTestChannelUrl(clean) -> DEFAULT_TEST_REPO
                else -> clean
            }
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun pingServer(baseUrl: String): Result<Long> = pingServerWithDetail(baseUrl).map { it.first }

    suspend fun pingServerWithDetail(baseUrl: String): Result<Pair<Long, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = normalizeBaseUrl(baseUrl)
            val channelRepos = resolveBuiltinChannelRepos(clean)
            if (channelRepos != null) {
                val (giteeRepo, ghRepo, preferredBranches, _, channelLabel) = channelRepos
                var giteeMsg: String? = null
                if (giteeRepo != null) {
                    val giteeAttempt = runCatching {
                        probeSingleUrl("https://gitee.com/api/v5/repos/${giteeRepo.first}/${giteeRepo.second}")
                    }
                    if (giteeAttempt.isSuccess) {
                        return@runCatching giteeAttempt.getOrThrow() to "Gitee 主源（$channelLabel）"
                    }
                    giteeMsg = giteeAttempt.exceptionOrNull()?.message ?: "未知错误"
                }
                for (branch in preferredBranches) {
                    val cdnAttempt = runCatching {
                        probeSingleUrl(jsDelivrUrl(ghRepo.first, ghRepo.second, "version.json", branch))
                    }
                    if (cdnAttempt.isSuccess) {
                        val suffix = if (giteeMsg != null) " · Gitee 暂不可用" else ""
                        return@runCatching cdnAttempt.getOrThrow() to "jsDelivr CDN 加速源（$channelLabel @$branch$suffix）"
                    }
                }
                val ghAttempt = runCatching {
                    probeSingleUrl("https://api.github.com/repos/${ghRepo.first}/${ghRepo.second}")
                }
                if (ghAttempt.isSuccess) {
                    val suffix = if (giteeMsg != null) " · Gitee 暂不可用" else ""
                    return@runCatching ghAttempt.getOrThrow() to "GitHub 官方源（$channelLabel$suffix）"
                }
                val ghMsg = ghAttempt.exceptionOrNull()?.message ?: "未知错误"
                if (giteeMsg != null) {
                    error("Gitee($giteeMsg) 与 GitHub($ghMsg) 均不可达")
                } else {
                    error("jsDelivr CDN 与 GitHub($ghMsg) 均不可达")
                }
            }

            val giteeRepo = parseGiteeRepo(clean)
            val ghRepo = parseGitHubRepo(clean)
            val probeUrl = when {
                giteeRepo != null -> "https://gitee.com/api/v5/repos/${giteeRepo.first}/${giteeRepo.second}"
                ghRepo != null -> "https://api.github.com/repos/${ghRepo.first}/${ghRepo.second}"
                clean.endsWith(".json", ignoreCase = true) -> clean
                else -> "$clean/api/v1/app/version"
            }
            probeSingleUrl(probeUrl) to "自定义更新源"
        }
    }

    private fun probeSingleUrl(probeUrl: String): Long {
        val start = System.currentTimeMillis()
        val req = Request.Builder()
            .url(probeUrl)
            .header("Accept", "application/vnd.github+json, application/json")
            .get()
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.message}")
        }
        return System.currentTimeMillis() - start
    }

    suspend fun fetchLatestVersion(baseUrl: String): Result<AppVersionInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = normalizeBaseUrl(baseUrl)
            val channelRepos = resolveBuiltinChannelRepos(clean)
            if (channelRepos != null) {
                val (giteeRepo, ghRepo, preferredBranches, releaseApiEndpoint, channelLabel) = channelRepos
                var giteeMsg: String? = null
                if (giteeRepo != null) {
                    val primaryResult = runCatching { fetchFromGitee(giteeRepo.first, giteeRepo.second) }
                    if (primaryResult.isSuccess) return@runCatching primaryResult.getOrThrow()
                    giteeMsg = primaryResult.exceptionOrNull()?.message ?: "不可达"
                }
                val ghResult = runCatching {
                    fetchFromGitHub(ghRepo.first, ghRepo.second, preferredBranches, releaseApiEndpoint)
                }
                if (ghResult.isSuccess) return@runCatching ghResult.getOrThrow()
                val ghMsg = ghResult.exceptionOrNull()?.message ?: "不可达"
                if (giteeMsg != null) {
                    error("${channelLabel}检查更新失败（Gitee: $giteeMsg；GitHub: $ghMsg）")
                } else {
                    error("${channelLabel}检查更新失败（GitHub/CDN: $ghMsg）")
                }
            }
            val giteeRepo = parseGiteeRepo(clean)
            if (giteeRepo != null) {
                val primaryResult = runCatching { fetchFromGitee(giteeRepo.first, giteeRepo.second) }
                if (primaryResult.isSuccess) return@runCatching primaryResult.getOrThrow()
                val ghFallback = parseGitHubRepo(GITHUB_FALLBACK_REPO)
                if (ghFallback != null) {
                    return@runCatching fetchFromGitHub(ghFallback.first, ghFallback.second)
                }
                throw primaryResult.exceptionOrNull()!!
            }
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

    private data class BuiltinChannelRepos(
        val giteeRepo: Pair<String, String>?,
        val githubRepo: Pair<String, String>,
        val preferredBranches: List<String>,
        val releaseApiEndpoint: String,
        val channelLabel: String
    )

    private fun resolveBuiltinChannelRepos(cleanUrl: String): BuiltinChannelRepos? = when {
        isTestChannelUrl(cleanUrl) -> BuiltinChannelRepos(
            giteeRepo = parseGiteeRepo(cleanUrl)?.takeIf { !isLegacyTestChannelUrl(cleanUrl) },
            githubRepo = parseGitHubRepo(cleanUrl)?.takeIf { !isLegacyTestChannelUrl(cleanUrl) }
                ?: parseGitHubRepo(GITHUB_OFFICIAL_REPO)!!,
            preferredBranches = listOf("dev"),
            releaseApiEndpoint = "tags/beta-latest",
            channelLabel = "测试版"
        )
        isOfficialChannelUrl(cleanUrl) -> BuiltinChannelRepos(
            giteeRepo = parseGiteeRepo(cleanUrl)?.takeIf { !isLegacyOfficialChannelUrl(cleanUrl) },
            githubRepo = parseGitHubRepo(cleanUrl)?.takeIf { !isLegacyOfficialChannelUrl(cleanUrl) }
                ?: parseGitHubRepo(GITHUB_OFFICIAL_REPO)!!,
            preferredBranches = listOf("master", "main"),
            releaseApiEndpoint = "latest",
            channelLabel = "正式版"
        )
        else -> null
    }

    private fun fetchFromGitee(owner: String, repo: String): AppVersionInfo {
        for (branch in listOf("main", "master")) {
            val rawUrl = "https://gitee.com/$owner/$repo/raw/$branch/version.json"
            val rawReq = Request.Builder().url(rawUrl).get().build()
            runCatching {
                okHttpClient.newCall(rawReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string()
                        if (!body.isNullOrBlank() && body.trimStart().startsWith("{")) {
                            return json.decodeFromString<AppVersionInfo>(body)
                        }
                    }
                }
            }
        }

        val apiUrl = "https://gitee.com/api/v5/repos/$owner/$repo/releases/latest"
        val apiReq = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/json")
            .get()
            .build()
        okHttpClient.newCall(apiReq).execute().use { resp ->
            if (!resp.isSuccessful) error("Gitee 检查更新失败: HTTP ${resp.code}")
            val body = resp.body?.string() ?: error("Gitee 返回空响应")
            val rel = json.decodeFromString<GitHubReleaseDto>(body)
            return mapReleaseDto(rel, sourceLabel = "Gitee")
        }
    }

    private fun jsDelivrUrl(owner: String, repo: String, file: String, branch: String = "master"): String =
        "https://cdn.jsdelivr.net/gh/$owner/$repo@$branch/$file"

    private fun githubCandidateUrls(
        owner: String,
        repo: String,
        file: String,
        branches: List<String> = listOf("master", "main")
    ): List<String> = buildList {
        for (branch in branches) {
            add(jsDelivrUrl(owner, repo, file, branch))
        }
        for (branch in branches) {
            add("https://raw.githubusercontent.com/$owner/$repo/$branch/$file")
        }
    }

    private fun tryFetchJsonFromUrl(url: String, client: OkHttpClient = okHttpClient): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("Cache-Control", "no-cache")
            .header("Pragma", "no-cache")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null
            else resp.body?.string()?.takeIf { it.trimStart().startsWith("{") }
        }
    }.getOrNull()

    private fun fetchFromGitHub(
        owner: String,
        repo: String,
        branches: List<String> = listOf("master", "main"),
        releaseApiEndpoint: String = "latest"
    ): AppVersionInfo {
        var best: AppVersionInfo? = null
        val secondaryClient = okHttpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        for (url in githubCandidateUrls(owner, repo, "version.json", branches)) {
            val client = if (best == null) okHttpClient else secondaryClient
            val body = tryFetchJsonFromUrl(url, client)
            if (body != null) {
                val parsed = runCatching { json.decodeFromString<AppVersionInfo>(body) }.getOrNull()
                if (parsed != null && (best == null || parsed.versionCode > best.versionCode)) {
                    best = parsed
                }
            }
        }
        if (best != null) return best

        val apiUrl = "https://api.github.com/repos/$owner/$repo/releases/$releaseApiEndpoint"
        val apiReq = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()
        okHttpClient.newCall(apiReq).execute().use { resp ->
            if (!resp.isSuccessful) error("GitHub 检查更新失败: HTTP ${resp.code}")
            val body = resp.body?.string() ?: error("GitHub 返回空响应")
            val rel = json.decodeFromString<GitHubReleaseDto>(body)
            return mapReleaseDto(rel, sourceLabel = "GitHub")
        }
    }

    private fun mapReleaseDto(rel: GitHubReleaseDto, sourceLabel: String): AppVersionInfo {
        val apkAsset = rel.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
            ?: error("$sourceLabel Release 未挂载 .apk 安装包")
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
            publishedAt = rel.published_at.ifBlank { rel.created_at }
        )
    }

    private fun inferVersionCode(verName: String): Int {
        val parts = verName.split('.').mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val major = parts.getOrElse(0) { 1 }
        val minor = parts.getOrElse(1) { 0 }
        val patch = parts.getOrElse(2) { 0 }
        return major * 100 + minor * 10 + patch
    }

    private fun parseGiteeRepo(cleanUrl: String): Pair<String, String>? {
        val regex = Regex("^https?://gitee\\.com/([^/]+)/([^/?#]+?)(?:\\.git)?(?:/.*)?$", RegexOption.IGNORE_CASE)
        val m = regex.matchEntire(cleanUrl) ?: return null
        return m.groupValues[1] to m.groupValues[2]
    }

    private fun parseGitHubRepo(cleanUrl: String): Pair<String, String>? {
        val regex = Regex("^https?://github\\.com/([^/]+)/([^/?#]+?)(?:\\.git)?(?:/.*)?$", RegexOption.IGNORE_CASE)
        val m = regex.matchEntire(cleanUrl) ?: return null
        return m.groupValues[1] to m.groupValues[2]
    }

    suspend fun fetchNotices(baseUrl: String): Result<List<InAppNotice>> = withContext(Dispatchers.IO) {
        runCatching {
            fetchRepoOrApiJson(
                baseUrl = baseUrl,
                repoFileName = "notices.json",
                apiPath = "/api/v1/notices",
                parseJson = { body -> json.decodeFromString<NoticesResponseEnvelope>(body).notices },
                fallbackOnNotFound = { emptyList() }
            )
        }
    }

    suspend fun fetchResourcePacks(baseUrl: String): Result<List<RemoteResourcePack>> = withContext(Dispatchers.IO) {
        runCatching {
            fetchRepoOrApiJson(
                baseUrl = baseUrl,
                repoFileName = "resources.json",
                apiPath = "/api/v1/resources",
                parseJson = { body -> json.decodeFromString<ResourcesResponseEnvelope>(body).resources },
                fallbackOnNotFound = { emptyList() }
            )
        }
    }

    private fun <T> fetchRepoOrApiJson(
        baseUrl: String,
        repoFileName: String,
        apiPath: String,
        parseJson: (String) -> T,
        fallbackOnNotFound: () -> T
    ): T {
        val clean = normalizeBaseUrl(baseUrl)
        val channelRepos = resolveBuiltinChannelRepos(clean)
        if (channelRepos != null) {
            val (giteeRepo, ghRepo, preferredBranches, _, _) = channelRepos
            if (giteeRepo != null) {
                for (branch in listOf("main", "master")) {
                    val url = "https://gitee.com/${giteeRepo.first}/${giteeRepo.second}/raw/$branch/$repoFileName"
                    val parsed = runCatching {
                        okHttpClient.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                            if (!resp.isSuccessful) null
                            else resp.body?.string()?.takeIf { it.trimStart().startsWith("{") }?.let(parseJson)
                        }
                    }.getOrNull()
                    if (parsed != null) return parsed
                }
            }
            for (ghTryUrl in githubCandidateUrls(ghRepo.first, ghRepo.second, repoFileName, preferredBranches)) {
                val body = tryFetchJsonFromUrl(ghTryUrl)
                if (body != null) {
                    runCatching { return parseJson(body) }
                }
            }
            return fallbackOnNotFound()
        }
        val giteeRepo = parseGiteeRepo(clean)
        if (giteeRepo != null) {
            for (branch in listOf("main", "master")) {
                val url = "https://gitee.com/${giteeRepo.first}/${giteeRepo.second}/raw/$branch/$repoFileName"
                val parsed = tryFetchJsonFromUrl(url)?.let { runCatching { parseJson(it) }.getOrNull() }
                if (parsed != null) return parsed
            }
            val gh = parseGitHubRepo(GITHUB_FALLBACK_REPO)
            if (gh != null) {
                for (ghTryUrl in githubCandidateUrls(gh.first, gh.second, repoFileName)) {
                    val body = tryFetchJsonFromUrl(ghTryUrl)
                    if (body != null) {
                        runCatching { return parseJson(body) }
                    }
                }
            }
            return fallbackOnNotFound()
        }
        val ghRepo = parseGitHubRepo(clean)
        if (ghRepo != null) {
            for (ghTryUrl in githubCandidateUrls(ghRepo.first, ghRepo.second, repoFileName)) {
                val body = tryFetchJsonFromUrl(ghTryUrl)
                if (body != null) {
                    runCatching { return parseJson(body) }
                }
            }
            return fallbackOnNotFound()
        }
        val req = Request.Builder().url("$clean$apiPath").get().build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("请求失败: HTTP ${resp.code}")
            val body = resp.body?.string() ?: error("服务器返回空响应")
            return parseJson(body)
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
                val contentType = resp.header("Content-Type").orEmpty()
                if (destFile.name.endsWith(".apk", ignoreCase = true) &&
                    contentType.contains("text/html", ignoreCase = true)
                ) {
                    throw ExternalBrowserDownloadRequiredException(url)
                }
                val body = resp.body ?: error("下载内容为空")
                val total = body.contentLength()
                destFile.parentFile?.mkdirs()

                val digest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(16 * 1024)
                var downloaded = 0L

                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        var firstChunk = true
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            if (firstChunk && destFile.name.endsWith(".apk", ignoreCase = true)) {
                                firstChunk = false
                                val isZipApk = read >= 2 && buf[0] == 'P'.code.toByte() && buf[1] == 'K'.code.toByte()
                                if (!isZipApk) {
                                    destFile.delete()
                                    throw ExternalBrowserDownloadRequiredException(url)
                                }
                            }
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
