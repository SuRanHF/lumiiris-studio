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
            {"versionCode":42,"versionName":"2.1.9","apkUrl":"https://github.com/SuRanHF/lumiiris-studio/releases/download/v2.1.9/LumiIris-v2.1.9.apk"}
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
        assertEquals(42, result.getOrThrow().versionCode)
        assertTrue(visited.first() == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@master/version.json")
        assertTrue(visited.any { it == "https://raw.githubusercontent.com/SuRanHF/lumiiris-studio/master/version.json" })
    }

    @Test
    fun legacyOfficialUrlRedirectsDirectlyToMainStudioRepoWithoutHittingStaleGitee() = runBlocking {
        assertEquals(
            RemoteApiClient.GITHUB_OFFICIAL_REPO,
            RemoteApiClient.migrateLegacyServerUrl("https://gitee.com/wanoujj/lumiiris-releases")
        )
        assertEquals(
            RemoteApiClient.GITHUB_OFFICIAL_REPO,
            RemoteApiClient.migrateLegacyServerUrl("https://github.com/SuRanHF/lumiiris-releases")
        )
        assertEquals(
            RemoteApiClient.GITEE_TEST_REPO,
            RemoteApiClient.migrateLegacyServerUrl(RemoteApiClient.GITEE_TEST_REPO)
        )

        val officialJson = """
            {"versionCode":42,"versionName":"2.1.9","apkUrl":"https://github.com/SuRanHF/lumiiris-studio/releases/download/v2.1.9/LumiIris-v2.1.9.apk"}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when {
                url == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@master/version.json" -> 200 to officialJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchLatestVersion("https://gitee.com/wanoujj/lumiiris-releases")
        assertTrue(result.isSuccess)
        assertEquals("2.1.9", result.getOrThrow().versionName)
        assertTrue(visited.none { it.contains("lumiiris-releases") })
        assertTrue(visited.any { it == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@master/version.json" })
    }

    @Test
    fun testChannelTriesGiteeFirstThenFallsBackToTestGitHubRepo() = runBlocking {
        val testJson = """
            {"versionCode":25,"versionName":"2.0.6","apkUrl":"https://github.com/SuRanHF/lumiiris-test-releases/releases/download/v2.0.6/LumiIris-v2.0.6.apk"}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when {
                url.contains("gitee.com") -> 404 to ""
                url == "https://raw.githubusercontent.com/SuRanHF/lumiiris-test-releases/main/version.json" -> 200 to testJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchLatestVersion(RemoteApiClient.GITEE_TEST_REPO)
        assertTrue(result.isSuccess)
        assertEquals("2.0.6", result.getOrThrow().versionName)
        assertTrue(visited.first().startsWith("https://gitee.com/wanoujj/lumiiris-test-releases"))
        assertTrue(visited.any { it == "https://raw.githubusercontent.com/SuRanHF/lumiiris-test-releases/main/version.json" })
        assertTrue(visited.none { it.contains("SuRanHF/lumiiris-studio/") })
    }

    @Test
    fun bothGiteeAndGitHubFailReturnsInformativeFailure() = runBlocking {
        val (client, _) = fakeClient { _ -> 502 to "" }
        val api = RemoteApiClient(client)
        val result = api.fetchLatestVersion(RemoteApiClient.GITEE_TEST_REPO)
        assertTrue(result.isFailure)
        val msg = result.exceptionOrNull()?.message.orEmpty()
        assertTrue(msg.contains("Gitee"))
        assertTrue(msg.contains("GitHub"))
    }

    @Test
    fun officialChannelUsesJsDelivrOnMainStudioRepo() = runBlocking {
        val cdnJson = """
            {"versionCode":42,"versionName":"2.1.9","apkUrl":"https://github.com/SuRanHF/lumiiris-studio/releases/download/v2.1.9/LumiIris-v2.1.9.apk"}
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
        assertEquals(42, result.getOrThrow().versionCode)
        assertTrue(visited.any { it == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@master/version.json" })
    }

    @Test
    fun fetchNoticesUsesJsDelivrOnMainStudioRepo() = runBlocking {
        val noticesJson = """
            {"notices":[{"id":"release_219","title":"正式版更新公告","body":"正式版已合并至开源主仓库"}]}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when {
                url == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@master/notices.json" -> 200 to noticesJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchNotices(RemoteApiClient.DEFAULT_OFFICIAL_REPO)
        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrThrow().size)
        assertEquals("release_219", result.getOrThrow()[0].id)
        assertTrue(visited.any { it == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-studio@master/notices.json" })
    }
}
