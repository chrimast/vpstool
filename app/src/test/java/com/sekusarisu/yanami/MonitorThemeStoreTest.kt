package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.MonitorThemeStore
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class MonitorThemeStoreTest {
    @Test fun catalogUsesPublicSameOriginGetAndRetainsDeploymentPrefix() = runBlocking {
        val base = "https://monitor.example/prefix/".toHttpUrl()
        val store = MonitorThemeStore.forEndpoint(base, { _, _ -> error("unexpected admin action") }, Interceptor { chain ->
            val request = chain.request()
            assertEquals("GET", request.method)
            assertEquals("https://monitor.example/prefix/theme", request.url.toString())
            assertEquals(null, request.header("Authorization"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"themes":[]}""".toResponseBody()).build()
        })
        assertEquals(emptyList<Any>(), store.list())
    }

    @Test fun catalogRejectsRedirectsAndNonObjects() {
        val replies = listOf(302 to "", 200 to "[]", 200 to "<html>")
        for ((status, body) in replies) {
            val store = MonitorThemeStore.forEndpoint("https://monitor.example/".toHttpUrl(), { _, _ -> error("admin") },
                Interceptor { chain ->
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(status).message("test").header("Location", "https://other.example/")
                        .body(body.toResponseBody()).build()
                })
            assertThrows(IOException::class.java) { runBlocking { store.list() } }
        }
    }

    @Test fun listsRealCatalogShapeAndIgnoresUnsafeEntries() = runBlocking {
        val store = MonitorThemeStore({
            json("""{"schema":1,"themes":[
              {"id":"emerald","title":"Emerald","url":"https://github.com/Tokinx/emerald","branch":"main",
               "description":{"zh-CN":"深色主题"}},
              {"id":"pulse","title":"Pulse","url":"https://github.com/user/pulse/tree/main","versions":[
                {"commitId":"0123456789012345678901234567890123456789"},
                {"theme_url":"https://github.com/user/pulse/tree/release/site"}]},
              {"id":"bad","url":"https://github.com.evil.test/owner/repo","branch":"main"},
              null]}""")
        }, { _, _ -> error("unexpected admin request") })
        val items = store.list()
        assertEquals(listOf("Emerald", "Pulse"), items.map { it.title })
        assertEquals("深色主题", items.first().description)
        assertEquals("https://github.com/Tokinx/emerald/tree/main", items.first().versions.single().url)
        assertEquals(listOf("https://github.com/user/pulse/tree/0123456789012345678901234567890123456789",
            "https://github.com/user/pulse/tree/release/site"), items.last().versions.map { it.url })
    }

    @Test fun appliesAndRestoresWithOnlyThemeUrlInTheSettingsPatch() = runBlocking {
        val writes = mutableListOf<Pair<String, JsonObject>>()
        val store = MonitorThemeStore({ error("unexpected list") }, { action, body ->
            writes += action to body
            json("""{"success":true}""")
        })
        store.apply("https://github.com/user/theme/tree/main")
        store.reset()
        assertEquals(listOf(
            "save_settings" to json("""{"settings":{"theme_url":"https://github.com/user/theme/tree/main"}}"""),
            "save_settings" to json("""{"settings":{"theme_url":""}}""")
        ), writes)
    }

    @Test fun rejectsInvalidUrlsBeforeSubmittingAndRejectsFailedResponses() {
        var calls = 0
        val store = MonitorThemeStore({ json("""{"themes":{}}""") }, { _, _ ->
            calls++
            json("""{"success":false}""")
        })
        for (invalid in listOf("", "http://github.com/u/t/tree/main", "https://github.com:444/u/t/tree/main",
            "https://github.com@evil.test/u/t/tree/main", "https://github.com/u/t/tree/main?x=1",
            "https://github.com/u/t/tree/main/%2e%2e/dev")) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { store.apply(invalid) } }
        }
        assertEquals(0, calls)
        assertThrows(IOException::class.java) { runBlocking { store.list() } }
        assertThrows(IOException::class.java) { runBlocking { store.reset() } }
        assertEquals(1, calls)
    }

    private fun json(raw: String) = Json.parseToJsonElement(raw) as JsonObject
}
