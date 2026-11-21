package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.MonitorTurnstile
import com.sekusarisu.yanami.data.remote.PublicMonitorApi
import com.sekusarisu.yanami.data.remote.PublicMonitorEdgeChallengeException
import com.sekusarisu.yanami.data.remote.PublicMonitorHttpException
import com.sekusarisu.yanami.data.remote.PublicMonitorVerificationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicMonitorTurnstileTest {
    private val base = requireNotNull(PublicMonitorApi.parseBase("https://monitor.example/panel/"))

    @Test
    fun globalVerificationRedeemsWidgetTokenOnceAndUsesBodyProofForListAndHistory() = runBlocking {
        val fixture = Fixture()
        var prompts = 0
        val verify: suspend (MonitorTurnstile.Challenge) -> String = { challenge ->
            assertEquals(MonitorTurnstile.Purpose.GLOBAL, challenge.purpose)
            assertEquals("https://monitor.example/panel/verify/turnstile", challenge.page.toString())
            "widget-${++prompts}"
        }
        val node = fixture.api.nodes(base, verify).single()
        fixture.api.history(base, node.id, verify)
        assertEquals(1, prompts)
        assertEquals(listOf("api/config", "api/config", "api/servers", "api/history/all"), fixture.paths())
        assertEquals(listOf(null, "widget-1", null, null), fixture.requests.map { it.header("X-Turnstile-Token") })
        assertEquals(listOf(null, null, "proof-1", "proof-1"), fixture.requests.map { it.header("X-Turnstile-Verified") })
        assertEquals("node & 1", fixture.requests.last().url.queryParameter("id"))
        assertTrue(fixture.requests.all { it.header("Authorization") == null })
    }

    @Test
    fun aDifferentHostPortOrBasePathNeverReceivesThePreviousProof() = runBlocking {
        val fixture = Fixture()
        fixture.api.nodes(base) { "widget-1" }
        for (url in listOf("https://other.example/panel/", "https://monitor.example:8443/panel/", "https://monitor.example/other/")) {
            val before = fixture.requests.size
            val error = runCatching { fixture.api.nodes(requireNotNull(PublicMonitorApi.parseBase(url))) }.exceptionOrNull()
            assertTrue(error is PublicMonitorVerificationException)
            val request = fixture.requests.drop(before).single()
            assertTrue(request.url.encodedPath.endsWith("/api/config"))
            assertNull(request.header("X-Turnstile-Verified"))
        }
    }

    @Test
    fun handoffRequiresAnHttpsBase() = runBlocking {
        val fixture = Fixture()
        val cleartext = base.newBuilder().scheme("http").build()
        assertTrue(runCatching { fixture.api.nodes(cleartext) { error("Unexpected widget") } }.isFailure)
        assertTrue(fixture.requests.isEmpty())
    }

    @Test
    fun expiryRequiresAFreshWidgetTokenBeforeHistory() = runBlocking {
        var elapsed = 50L
        val fixture = Fixture(elapsedMillis = { elapsed })
        fixture.api.nodes(base) { "widget-1" }
        elapsed += 3_600_000L
        fixture.api.history(base, "node & 1") { "widget-2" }
        assertEquals(listOf(null, "widget-2", null), fixture.requests.takeLast(3).map { it.header("X-Turnstile-Token") })
        assertEquals("proof-2", fixture.requests.last().header("X-Turnstile-Verified"))
    }

    @Test
    fun rejectedProofIsDiscardedWithoutRetryingTheFailedHistoryRequest() = runBlocking {
        var reject = true
        val fixture = Fixture(override = { req ->
            if (reject && req.url.encodedPath.endsWith("/api/history/all")) {
                req.reply(403, """{"error":"Turnstile verification failed","code":403}""")
            } else null
        })
        fixture.api.nodes(base) { "widget-1" }
        val error = runCatching { fixture.api.history(base, "node & 1") { error("Unexpected widget") } }.exceptionOrNull()
        assertTrue(error is PublicMonitorVerificationException)
        assertEquals(listOf("api/config", "api/config", "api/servers", "api/history/all"), fixture.paths())
        reject = false
        fixture.api.history(base, "node & 1") { "widget-2" }
        assertEquals("proof-2", fixture.requests.last().header("X-Turnstile-Verified"))
    }

    @Test
    fun cancellationNeverRedeemsOrLoadsProtectedData() = runBlocking {
        val fixture = Fixture()
        val cancellation = kotlinx.coroutines.CancellationException()
        val error = runCatching { fixture.api.nodes(base) { throw cancellation } }.exceptionOrNull()
        assertTrue(error is kotlinx.coroutines.CancellationException)
        assertEquals(listOf("api/config"), fixture.paths())
    }

    @Test
    fun malformedOrUnverifiedExchangesNeverLoadProtectedData() = runBlocking {
        for (body in listOf(
            """{"verified":false,"turnstile_verified":"proof"}""",
            """{"verified":true}""",
            """{"verified":true,"turnstile_verified":"bad proof"}""",
            """{"verified":true,"turnstile_verified":123}"""
        )) {
            val fixture = Fixture(override = { req ->
                if (req.header("X-Turnstile-Token") != null) req.reply(200, body) else null
            })
            val error = runCatching { fixture.api.nodes(base) { "widget-1" } }.exceptionOrNull()
            assertTrue(error is PublicMonitorVerificationException)
            assertEquals(listOf("api/config", "api/config"), fixture.paths())
        }
    }

    @Test
    fun missingConfigAndLoginOnlyConfigStillAllowAnonymousMonitoring() = runBlocking {
        for ((code, body) in listOf(
            404 to "", 405 to "", 200 to "<html>Old monitor</html>",
            200 to "{}", 200 to """{"turnstile_enabled":false,"turnstile_login_enabled":true,"turnstile_site_key":"site-key"}"""
        )) {
            val fixture = Fixture(override = { req ->
                if (req.url.encodedPath.endsWith("/api/config")) req.reply(code, body) else null
            })
            fixture.api.nodes(base) { error("Unexpected widget") }
            assertEquals(listOf("api/config", "api/servers"), fixture.paths())
            assertTrue(fixture.requests.all { it.header("X-Turnstile-Token") == null && it.header("X-Turnstile-Verified") == null })
        }
    }

    @Test
    fun edgeChallengeTakesPrecedenceAtDiscoveryExchangeListAndHistory() = runBlocking {
        for ((path, occurrence) in listOf("api/config" to 1, "api/config" to 2, "api/servers" to 1, "api/history/all" to 1)) {
            var seen = 0
            val fixture = Fixture(override = { req ->
                if (req.url.encodedPath.endsWith(path) && ++seen == occurrence) {
                    req.reply(403, """{"error":"Turnstile verification failed"}""", edge = true)
                } else null
            })
            val error = runCatching {
                fixture.api.nodes(base) { "widget-1" }
                fixture.api.history(base, "node & 1") { error("Unexpected widget") }
            }.exceptionOrNull()
            assertTrue(error is PublicMonitorEdgeChallengeException)
            assertEquals(path, fixture.paths().last())
        }
    }

    @Test
    fun genericForbiddenIsNotTreatedAsTurnstile() = runBlocking {
        val fixture = Fixture(override = { req ->
            when {
                req.url.encodedPath.endsWith("/api/config") -> req.reply(200, "{}")
                else -> req.reply(403, """{"error":"Forbidden"}""")
            }
        })
        val error = runCatching { fixture.api.nodes(base) { error("Unexpected widget") } }.exceptionOrNull()
        assertEquals(403, (error as? PublicMonitorHttpException)?.statusCode)
        assertEquals(listOf("api/config", "api/servers"), fixture.paths())
    }

    private class Fixture(
        elapsedMillis: () -> Long = { 100 },
        override: (Request) -> Response? = { null }
    ) {
        val requests = mutableListOf<Request>()
        val api = PublicMonitorApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            override(request) ?: when {
                request.url.encodedPath.endsWith("/api/config") -> {
                    val widget = request.header("X-Turnstile-Token")
                    request.reply(200, if (widget == null) """{"turnstile_enabled":true,"turnstile_site_key":"site-key"}"""
                        else """{"verified":true,"turnstile_verified":"proof-${widget.substringAfter('-')}"}""")
                }
                request.url.encodedPath.endsWith("/api/servers") -> request.reply(200, """{"servers":[{"id":"node & 1"}]}""")
                request.url.encodedPath.endsWith("/api/history/all") -> request.reply(200, "[]")
                else -> error("Unexpected public path ${request.url.encodedPath}")
            }
        }.build(), elapsedMillis = elapsedMillis)

        fun paths() = requests.map { it.url.encodedPath.substringAfter("/panel/") }
    }

    private companion object {
        fun Request.reply(code: Int, body: String, edge: Boolean = false): Response = Response.Builder()
            .request(this).protocol(Protocol.HTTP_1_1).code(code).message("Fixture")
            .apply { if (edge) header("cf-mitigated", "challenge") }
            .body(body.toResponseBody()).build()
    }
}
