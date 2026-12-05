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
    fun officialChannelTriesGiteeFirstThenFallsBackToGitHub() = runBlocking {
        val officialJson = """
            {"versionCode":26,"versionName":"2.0.0","apkUrl":"https://github.com/SuRanHF/lumiiris-releases/releases/download/v2.0.0/LumiIris-v2.0.0.apk"}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when {
                url.contains("gitee.com") -> 503 to ""
                url == "https://raw.githubusercontent.com/SuRanHF/lumiiris-releases/main/version.json" -> 200 to officialJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchLatestVersion(RemoteApiClient.GITEE_OFFICIAL_REPO)
        assertTrue(result.isSuccess)
        assertEquals(26, result.getOrThrow().versionCode)
        assertTrue(visited.first().startsWith("https://gitee.com/wanoujj/lumiiris-releases"))
        assertTrue(visited.any { it == "https://raw.githubusercontent.com/SuRanHF/lumiiris-releases/main/version.json" })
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
        assertTrue(visited.none { it.contains("SuRanHF/lumiiris-releases/") })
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
    fun officialChannelUsesJsDelivrWhenGiteeFailsAndRawBlocked() = runBlocking {
        val cdnJson = """
            {"versionCode":31,"versionName":"2.0.11","apkUrl":"https://github.com/SuRanHF/lumiiris-releases/releases/download/v2.0.11/LumiIris-v2.0.11.apk"}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when {
                url.contains("gitee.com") -> 503 to ""
                url == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-releases@main/version.json" -> 200 to cdnJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchLatestVersion(RemoteApiClient.GITEE_OFFICIAL_REPO)
        assertTrue(result.isSuccess)
        assertEquals(31, result.getOrThrow().versionCode)
        assertTrue(visited.any { it == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-releases@main/version.json" })
    }

    @Test
    fun fetchNoticesUsesJsDelivrFallbackWhenGiteeFails() = runBlocking {
        val noticesJson = """
            {"notices":[{"id":"release_2011","title":"正式版更新公告","body":"已修复问题"}]}
        """.trimIndent()
        val (client, visited) = fakeClient { url ->
            when {
                url.contains("gitee.com") -> 503 to ""
                url == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-releases@main/notices.json" -> 200 to noticesJson
                else -> 404 to ""
            }
        }
        val api = RemoteApiClient(client)
        val result = api.fetchNotices(RemoteApiClient.GITEE_OFFICIAL_REPO)
        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrThrow().size)
        assertEquals("release_2011", result.getOrThrow()[0].id)
        assertTrue(visited.any { it == "https://cdn.jsdelivr.net/gh/SuRanHF/lumiiris-releases@main/notices.json" })
    }
}
