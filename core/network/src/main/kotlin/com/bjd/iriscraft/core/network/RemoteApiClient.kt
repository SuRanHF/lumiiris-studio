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

/**
 * Standardized HTTP client speaking the documented Aliyun Server API contract (`docs/05_API_SPEC.md`).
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
            val req = Request.Builder().url("$clean/api/v1/app/version").get().build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.message}")
            }
            System.currentTimeMillis() - start
        }
    }

    suspend fun fetchLatestVersion(baseUrl: String): Result<AppVersionInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = normalizeBaseUrl(baseUrl)
            val req = Request.Builder().url("$clean/api/v1/app/version").get().build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("检查更新失败: HTTP ${resp.code}")
                val body = resp.body?.string() ?: error("服务器返回空响应")
                json.decodeFromString<AppVersionInfo>(body)
            }
        }
    }

    suspend fun fetchNotices(baseUrl: String): Result<List<InAppNotice>> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = normalizeBaseUrl(baseUrl)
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
