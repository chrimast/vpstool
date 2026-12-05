package com.sekusarisu.yanami.data.remote

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PanelDetectorTest {
    @Test
    fun detectsPrivateCfFromAnonymousConfigUnderBasePath() = runBlocking {
        val detector = PanelDetector { request ->
            assertEquals("https://monitor.example/panel/api/config", request.url.toString())
            assertEquals("GET", request.method)
            listOf("Authorization", "Cookie", "X-App-Password", "X-Turnstile-Token", "X-Turnstile-Verified")
                .forEach { assertNull(request.header(it)) }
            config(false)
        }

        assertEquals(DetectedPanel.Cf("https://monitor.example/panel/", "2.8.7 CF-Monitor", false),
            detector.detect("https://monitor.example/panel/admin/#/admin"))
    }

    @Test
    fun detectsPublicCfWithTheSameSignature() = runBlocking {
        assertEquals(DetectedPanel.Cf("https://monitor.example/", "2.8.6 Stable", true),
            PanelDetector { config(true).replace("2.8.7 CF-Monitor", "2.8.6 Stable") }.detect("https://monitor.example"))
    }

    @Test
    fun absentOrUnrelatedConfigRequiresPositiveKomariVersion() = runBlocking {
        for (reply in listOf(null, "<html>index</html>", """{"version":"2.8.7","is_public":true}""")) {
            val paths = mutableListOf<String>()
            val detector = PanelDetector { request ->
                paths += request.url.encodedPath
                if (request.url.encodedPath.endsWith("/config")) reply ?: throw PublicMonitorHttpException(404)
                else komariVersion
            }

            assertEquals(DetectedPanel.Komari("https://monitor.example/panel", "1.1.2"),
                detector.detect("https://monitor.example/panel/"))
            assertEquals(listOf("/panel/api/config", "/panel/api/version"), paths)
        }
    }

    @Test
    fun malformedConfigCannotIdentifyCf() {
        val replies = listOf("not JSON", config(false).replace("false,", "\"false\","), """{"version":"2.8.7 CF-Monitor"}""")
        for (reply in replies) {
            assertThrows(UnsupportedPanelException::class.java) {
                runBlocking { PanelDetector { reply }.detect("https://monitor.example") }
            }
        }
    }

    @Test
    fun authRedirectRateLimitAndServerErrorsStopDetection() {
        for (status in listOf(302, 401, 403, 429, 500, 503)) {
            val requests = mutableListOf<Request>()
            val error = assertThrows(PublicMonitorHttpException::class.java) {
                runBlocking {
                    PanelDetector { request ->
                        requests += request
                        throw PublicMonitorHttpException(status)
                    }.detect("https://monitor.example")
                }
            }
            assertEquals(status, error.statusCode)
            assertEquals(listOf("/api/config"), requests.map { it.url.encodedPath })
        }
    }

    @Test
    fun transportFailureIsPreserved() {
        val cause = IOException("connection failed")
        val error = assertThrows(IOException::class.java) {
            runBlocking { PanelDetector { throw cause }.detect("https://monitor.example") }
        }
        assertEquals(cause, error)
    }

    @Test
    fun nonHttpsAndEmbeddedCredentialsAreRejectedBeforeRequest() {
        for (url in listOf("http://monitor.example", "https://user:secret@monitor.example")) {
            assertThrows(InvalidPanelUrlException::class.java) {
                runBlocking { PanelDetector { error("Unexpected request") }.detect(url) }
            }
        }
    }

    private fun config(isPublic: Boolean) =
        """{"version":"2.8.7 CF-Monitor","is_public":$isPublic,"turnstile_enabled":false,"turnstile_site_key":"","custom_ct_name":"CT"}"""

    private val komariVersion = """{"status":"success","message":"","data":{"version":"1.1.2","hash":"abc123"}}"""
}
