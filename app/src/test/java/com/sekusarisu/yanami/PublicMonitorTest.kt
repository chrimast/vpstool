package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.PublicMonitorApi
import com.sekusarisu.yanami.data.remote.PublicMonitorLoginException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicMonitorTest {
    @Test
    fun cfMonitorReadsFlatListAndUsesReportTimeForPresence() = runBlocking {
        val api = PublicMonitorApi(get = { url ->
            if (url.encodedPath == "/panel/api/config") return@PublicMonitorApi "{}"
            assertEquals("/panel/api/servers", url.encodedPath)
            """{"servers":[{"id":"a","name":"A","cpu":"10.5","ram_used":3,"ram_total":4,"last_updated":700001},{"id":"b","name":"B","timestamp":1000000,"last_updated":700000}],"stats":{}}"""
        }, now = { 1000000L })
        val nodes = api.nodes(base())
        assertTrue(nodes[0].online)
        assertEquals(10.5, nodes[0].metrics.cpu!!, 0.0)
        assertEquals(75.0, nodes[0].metrics.memory!!, 0.0)
        assertFalse(nodes[1].online)
    }

    @Test
    fun cfMonitorAdminDashboardUrlNormalizesToPublicApiBase() {
        assertEquals("https://example.com/panel/", PublicMonitorApi.parseBase("https://example.com/panel/admin")?.toString())
        assertEquals("https://example.com/panel/", PublicMonitorApi.parseBase("https://example.com/panel/admin#/admin")?.toString())
        assertNull(PublicMonitorApi.parseBase("https://example.com/panel/admin#/other"))
    }

    @Test
    fun cfMonitorHtmlDashboardResponseIsReportedAsLoginRequired() = runBlocking {
        val html = """<!doctype html><html><head><title>Cloudflare Monitor</title></head><body><div id="app"></div></body></html>"""
        val api = PublicMonitorApi(get = { html })
        val error = runCatching { api.nodes(base()) }.exceptionOrNull()
        assertTrue(error is PublicMonitorLoginException)
        assertFalse(error!!.message.orEmpty().contains(html))
    }

    @Test
    fun cfMonitorHistoryReadsBareArrayAndMillisecondTimestamps() = runBlocking {
        val api = PublicMonitorApi(get = { url ->
            if (url.encodedPath == "/panel/api/config") return@PublicMonitorApi "{}"
            assertEquals("/panel/api/history/all", url.encodedPath)
            assertEquals("a&b", url.queryParameter("id"))
            assertEquals("1", url.queryParameter("hours"))
            """[{"timestamp":1700000000123,"disk_used":5,"disk_total":10}]"""
        })
        val sample = api.history(base(), "a&b").single()
        assertEquals(1700000000123L, sample.time.toEpochMilli())
        assertEquals(50.0, sample.metrics.disk!!, 0.0)
        assertNull(sample.metrics.cpu)
    }

    @Test
    fun endpointRejectsCredentialsCleartextAndQuery() {
        assertEquals("https://example.com/panel/", base().toString())
        for (url in listOf("https://user:pass@example.com", "http://example.com", "https://example.com/?token=test", "ftp://example.com")) {
            assertNull(PublicMonitorApi.parseBase(url))
        }
    }

    @Test
    fun edgeChallengeIsReportedBeforePublicResponseParsing() = runBlocking {
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(403).message("Forbidden").header("cf-mitigated", "challenge")
                .body("<html>Challenge</html>".toResponseBody()).build()
        }.build()
        val error = runCatching { PublicMonitorApi(client).nodes(base()) }.exceptionOrNull()
        assertEquals("PublicMonitorEdgeChallengeException", error?.javaClass?.simpleName)
    }

    private fun base(): HttpUrl = requireNotNull(PublicMonitorApi.parseBase(" https://example.com/panel/ "))
}
