package com.bjd.iriscraft.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteApiClientTest {

    private fun fakeClient(handler: (String) -> Pair<Int, String>): Pair<OkHttpClient, MutableList<String>> {
        val visited = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url.toString()
                visited += url
                val (code, body) = handler(url)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "Error")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
        return client to visited
    }

    @Test
    fun officialChannelTriesJsDelivrThenFallsBackToGitHubRawOnMaster() = runBlocking {
        val officialJson = """
            {"versionCode":43,"versionName":"2.1.10","apkUrl":"https://github.com/SuRanHF/lumiiris-studio/releases/download/v2.1.10/LumiIris-v2.1.10.apk"}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when {
                url.contains("cdn.jsdelivr.net") -> 503 to ""
                url == "https://raw.githubusercontent.com/SuRanHF/lumiiris-studio/master/version.json" -> 200 to officialJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchLatestVersion(RemoteApiClient.DEFAULT_OFFICIAL_REPO)
        assertTrue(result.isSuccess)
        assertEquals(43, result.getOrThrow().versionCode)
        assertTrue(visited.first() == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@master/version.json")
        assertTrue(visited.any { it == "https://raw.githubusercontent.com/SuRanHF/lumiiris-studio/master/version.json" })
    }

    @Test
    fun legacyOfficialAndTestUrlsMigrateCleanlyToSingleRepoBranches() = runBlocking {
        assertEquals(
            RemoteApiClient.DEFAULT_OFFICIAL_REPO,
            RemoteApiClient.migrateLegacyServerUrl("https://gitee.com/wanoujj/lumiiris-releases")
        )
        assertEquals(
            RemoteApiClient.DEFAULT_OFFICIAL_REPO,
            RemoteApiClient.migrateLegacyServerUrl("https://github.com/SuRanHF/lumiiris-releases")
        )
        assertEquals(
            RemoteApiClient.DEFAULT_TEST_REPO,
            RemoteApiClient.migrateLegacyServerUrl("https://gitee.com/wanoujj/lumiiris-test-releases")
        )
        assertEquals(
            RemoteApiClient.DEFAULT_TEST_REPO,
            RemoteApiClient.migrateLegacyServerUrl("https://github.com/SuRanHF/lumiiris-test-releases")
        )
        assertTrue(RemoteApiClient.isTestChannelUrl(RemoteApiClient.DEFAULT_TEST_REPO))
        assertTrue(RemoteApiClient.isOfficialChannelUrl(RemoteApiClient.DEFAULT_OFFICIAL_REPO))
    }

    @Test
    fun testChannelReadsDevBranchAndFallsBackToBetaLatestTagNeverMaster() = runBlocking {
        val betaJson = """
            {"versionCode":43,"versionName":"2.1.10-beta.1","apkUrl":"https://github.com/SuRanHF/lumiiris-studio/releases/download/beta-latest/LumiIris-v2.1.10-beta.43.apk"}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when {
                url == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@dev/version.json" -> 503 to ""
                url == "https://raw.githubusercontent.com/SuRanHF/lumiiris-studio/dev/version.json" -> 200 to betaJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchLatestVersion(RemoteApiClient.DEFAULT_TEST_REPO)
        assertTrue(result.isSuccess)
        assertEquals("2.1.10-beta.1", result.getOrThrow().versionName)
        assertTrue(visited.first() == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@dev/version.json")
        assertTrue(visited.any { it == "https://raw.githubusercontent.com/SuRanHF/lumiiris-studio/dev/version.json" })
        assertTrue(visited.none { it.contains("@master") || it.contains("/master/") })
    }

    @Test
    fun testChannelFallsBackToBetaLatestGitHubReleaseApiWhenDevJsonMissing() = runBlocking {
        val (client, visited) = fakeClient { _ -> 404 to "" }
        val api = RemoteApiClient(client)
        val result = api.fetchLatestVersion(RemoteApiClient.DEFAULT_TEST_REPO)
        assertTrue(result.isFailure)
        assertTrue(visited.any { it == "https://api.github.com/repos/SuRanHF/lumiiris-studio/releases/tags/beta-latest" })
        assertTrue(visited.none { it.endsWith("/releases/latest") })
    }

    @Test
    fun officialChannelUsesJsDelivrOnMainStudioRepo() = runBlocking {
        val cdnJson = """
            {"versionCode":43,"versionName":"2.1.10","apkUrl":"https://github.com/SuRanHF/lumiiris-studio/releases/download/v2.1.10/LumiIris-v2.1.10.apk"}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when {
                url == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@master/version.json" -> 200 to cdnJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchLatestVersion(RemoteApiClient.GITHUB_OFFICIAL_REPO)
        assertTrue(result.isSuccess)
        assertEquals(43, result.getOrThrow().versionCode)
        assertTrue(visited.any { it == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@master/version.json" })
    }

    @Test
    fun fetchNoticesUsesDevBranchForTestChannelAndMasterForOfficial() = runBlocking {
        val devNoticesJson = """
            {"notices":[{"id":"beta_43","title":"测试版更新","body":"滚动测试版已更新"}]}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when {
                url == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@dev/notices.json" -> 200 to devNoticesJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchNotices(RemoteApiClient.DEFAULT_TEST_REPO)
        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrThrow().size)
        assertEquals("beta_43", result.getOrThrow()[0].id)
        assertTrue(visited.any { it == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@dev/notices.json" })
    }

    @Test
    fun prefersFresherGitHubRawWhenJsDelivrEdgeCacheIsStale() = runBlocking {
        val staleCdnJson = """
            {"versionCode":46,"versionName":"2.1.13-beta.46","apkUrl":"https://github.com/SuRanHF/lumiiris-studio/releases/download/beta-latest/LumiIris-v2.1.13-beta.46.apk"}
        """.trimIndent()
        val freshRawJson = """
            {"versionCode":48,"versionName":"2.1.15-beta.48","apkUrl":"https://github.com/SuRanHF/lumiiris-studio/releases/download/beta-latest/LumiIris-v2.1.15-beta.48.apk"}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when (url) {
                "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@dev/version.json" -> 200 to staleCdnJson
                "https://raw.githubusercontent.com/SuRanHF/lumiiris-studio/dev/version.json" -> 200 to freshRawJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchLatestVersion(RemoteApiClient.DEFAULT_TEST_REPO)
        assertTrue(result.isSuccess)
        assertEquals(48, result.getOrThrow().versionCode)
        assertEquals("2.1.15-beta.48", result.getOrThrow().versionName)
        assertTrue(visited.contains("https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@dev/version.json"))
        assertTrue(visited.contains("https://raw.githubusercontent.com/SuRanHF/lumiiris-studio/dev/version.json"))
    }
}
