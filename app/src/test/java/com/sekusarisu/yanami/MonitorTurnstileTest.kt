package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.MonitorAdminApi
import com.sekusarisu.yanami.data.remote.MonitorAdminException
import com.sekusarisu.yanami.data.remote.MonitorTurnstile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class MonitorTurnstileTest {
    @Test
    fun globalModeRedeemsTwoTokensAndKeepsVerificationInThisSession() = runBlocking {
        val requests = mutableListOf<Request>()
        val api = fixture(requests, global = true)
        val challenges = mutableListOf<MonitorTurnstile.Purpose>()
        api.signIn("operator", "secret") { challenge ->
            assertEquals("https://panel.test/prefix/verify/turnstile", challenge.page.toString())
            assertEquals("https://panel.test/", challenge.origin.toString())
            challenges += challenge.purpose
            if (challenge.purpose == MonitorTurnstile.Purpose.LOGIN) "fresh-login" else "fresh-global"
        }
        assertEquals(listOf(MonitorTurnstile.Purpose.LOGIN, MonitorTurnstile.Purpose.GLOBAL), challenges)
        api.featureRequest("/api/dnshub/accounts", "GET", null)
        api.signOut()
        api.signIn("operator", "secret") // A separate session cannot inherit the proof.
        api.featureRequest("/api/dnshub/accounts", "GET", null)
        assertEquals(listOf("config", "login", "config", "list", "accounts", "logout", "login", "list", "accounts"), requests.map(::operation))
        assertEquals(listOf(null, "fresh-login", "fresh-global", null, null, null, null, null, null), requests.map { it.header("X-Turnstile-Token") })
        assertEquals(listOf(null, null, null, null, "fixture-proof", null, null, null, null), requests.map { it.header("X-Turnstile-Verified") })
        assertNull(requests[2].header("Authorization"))
        assertEquals("Bearer fixture-jwt", requests[4].header("Authorization"))
    }

    @Test
    fun loginOnlyCallsOneWidgetAndOffCallsNone() = runBlocking {
        for (enabled in listOf(false, true)) {
            val requests = mutableListOf<Request>()
            val api = fixture(requests, login = enabled)
            var count = 0
            api.signIn("operator", "secret") { challenge ->
                assertEquals(MonitorTurnstile.Purpose.LOGIN, challenge.purpose)
                count++
                "fresh-login"
            }
            assertEquals(if (enabled) 1 else 0, count)
            assertEquals(listOf("config", "login", "list"), requests.map(::operation))
            assertEquals(if (enabled) "fresh-login" else null, requests[1].header("X-Turnstile-Token"))
        }
    }

    @Test
    fun cancelOrRepeatedTokenNeverRedeemsGlobalOrLeavesSession() = runBlocking {
        for (cancel in listOf(false, true)) {
            val requests = mutableListOf<Request>()
            val api = fixture(requests, global = true)
            val failure = runCatching {
                api.signIn("operator", "secret") { challenge ->
                    if (cancel && challenge.purpose == MonitorTurnstile.Purpose.GLOBAL) throw CancellationException()
                    "fresh-login"
                }
            }.exceptionOrNull()
            assertTrue(if (cancel) failure is CancellationException else failure is MonitorAdminException)
            assertEquals(listOf("config", "login"), requests.map(::operation))
            assertFalse(api.signedIn)
        }
    }

    @Test
    fun onlyAnExplicitVerifiedConfigWithUsableProofCompletesSignIn() = runBlocking {
        for (reply in listOf(
            """{"verified":false,"turnstile_verified":"fixture-proof"}""",
            """{"verified":true,"turnstile_verified":null}""",
            """{"verified":true,"turnstile_verified":"contains space"}"""
        )) {
            val requests = mutableListOf<Request>()
            val api = fixture(requests, global = true, exchangeReply = reply)
            val failure = runCatching { api.signIn("operator", "secret") { it.purpose.name } }.exceptionOrNull()
            assertEquals(MonitorAdminException.Reason.TURNSTILE, (failure as MonitorAdminException).reason)
            assertEquals(listOf("config", "login", "config"), requests.map(::operation))
            assertFalse(api.signedIn)
        }
    }

    @Test
    fun edgeChallengeStopsDiscoveryOrExchangeAndKeepsEdgeDiagnosis() = runBlocking {
        for (edge in listOf("discover", "exchange")) {
            val requests = mutableListOf<Request>()
            val api = fixture(requests, global = true, edge = edge)
            var challenges = 0
            val failure = runCatching { api.signIn("operator", "secret") { challenges++; it.purpose.name } }.exceptionOrNull()
            assertEquals(MonitorAdminException.Reason.EDGE_CHALLENGE, (failure as MonitorAdminException).reason)
            assertEquals(if (edge == "discover") 0 else 2, challenges)
            assertFalse(api.signedIn)
        }
    }

    @Test
    fun widgetAcceptsOnlyTheExactPageAndWellFormedResults() {
        val challenge = MonitorTurnstile.Challenge(
            MonitorAdminApi.parseBase("https://panel.test:8443/prefix/")!!, MonitorTurnstile.Purpose.LOGIN
        )
        assertTrue(challenge.matches("https://panel.test:8443/prefix/verify/turnstile"))
        for (url in listOf(
            "http://panel.test:8443/prefix/verify/turnstile", "https://panel.test/prefix/verify/turnstile",
            "https://panel.test:8443/admin", "https://panel.test:8443/prefix/verify/turnstile?other=1",
            "https://evil.test/prefix/verify/turnstile", "https://user@panel.test:8443/prefix/verify/turnstile"
        )) assertFalse(challenge.matches(url))
        assertEquals("fixture-token", MonitorTurnstile.result("token:fixture-token"))
        for (bad in listOf(null, "ready", "token:", "token:contains space", "token:abc\n", "token:" + "a".repeat(2049))) {
            assertNull(MonitorTurnstile.result(bad))
        }
    }

    @Test
    fun acceptsOneResultOnlyAfterHandshakeOnTheExactDocument() {
        val challenge = MonitorTurnstile.Challenge(
            MonitorAdminApi.parseBase("https://panel.test/")!!, MonitorTurnstile.Purpose.LOGIN
        )
        val page = challenge.page.toString()
        val callback = MonitorTurnstile.Callback(challenge)
        assertNull(callback.receive(page, "token:premature"))
        assertNull(callback.receive("https://panel.test/admin", "ready"))
        assertNull(callback.receive(page, "token:still-premature"))
        assertNull(callback.receive(page, "ready"))
        assertNull(callback.receive("https://evil.test/", "token:wrong-document"))
        assertEquals("one-result", callback.receive(page, "token:one-result"))
        assertNull(callback.receive(page, "token:duplicate"))
    }

    private fun fixture(
        requests: MutableList<Request>, global: Boolean = false, login: Boolean = false,
        exchangeReply: String = """{"verified":true,"turnstile_verified":"fixture-proof"}""",
        edge: String? = null
    ) = MonitorAdminApi("https://panel.test/prefix/", Interceptor { chain ->
        val req = chain.request().also(requests::add)
        val response = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("Fixture")
        val body = when (operation(req)) {
            "config" -> {
                val exchange = req.header("X-Turnstile-Token") != null
                if (edge == (if (exchange) "exchange" else "discover")) {
                    return@Interceptor response.code(403).header("cf-mitigated", "challenge").body("<html>edge</html>".toResponseBody()).build()
                }
                if (exchange) exchangeReply else """{"turnstile_enabled":$global,"turnstile_login_enabled":$login,"turnstile_site_key":"public-key"}"""
            }
            "login" -> """{"success":true,"token":"fixture-jwt"}"""
            "list" -> """{"success":true,"servers":[]}"""
            "accounts", "logout" -> """{"success":true,"data":[]}"""
            else -> error("Unexpected request")
        }
        response.code(200).body(body.toResponseBody()).build()
    })

    private fun operation(request: Request): String = request.body?.let { body ->
        val json = Buffer().apply { body.writeTo(this) }.readUtf8()
        kotlinx.serialization.json.Json.decodeFromString<Map<String, String>>(json).getValue("action")
    } ?: request.url.pathSegments.last()
}
