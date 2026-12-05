package com.sekusarisu.yanami.data.remote

import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CfMonitorApiTest {
    private val requests = mutableListOf<Request>()
    private val base = "https://monitor.example/panel/admin#/admin"
    private val appPassword = "0123456789abcdef".repeat(4)

    @Test
    fun `private app password stays on monitoring reads and wire data maps to shared types`() = runBlocking {
        val api = api(appPassword) { request ->
            when (request.url.encodedPath) {
                "/panel/api/config" -> 200 to """{"is_public":false}"""
                "/panel/api/servers" -> 200 to """{"servers":[{"id":"a&b","name":"VPS","last_updated":${System.currentTimeMillis()},"cpu":12.5,"ram_used":30,"ram_total":100,"ping_ct":null,"loss_ct":0,"ping":[{"ts":2000,"ct":22}]}],"sysConfig":{"show_three_net_details":true,"custom_ct_name":"Carrier"}}"""
                "/panel/api/history/all" -> 200 to """[{"timestamp":2000,"disk_used":1,"disk_total":2},{"timestamp":1000,"cpu":4}]"""
                else -> error("Unexpected endpoint")
            }
        }
        val node = api.nodes().single()
        assertTrue(node.online)
        assertEquals(PublicMonitorMetrics(cpu = 12.5, memory = 30.0, ram = MonitorCapacity(30, 100)), node.metrics)
        val route = node.latency.getValue("ct")
        assertEquals("Carrier", route.label)
        assertEquals(PublicProbeState.TIMEOUT, route.ping.state)
        assertEquals(PublicProbeValue(PublicProbeState.VALUE, 0.0), route.loss)
        assertEquals(Instant.ofEpochMilli(2000), route.history.single().time)
        val history = api.history(node.id)
        assertEquals(listOf(Instant.ofEpochMilli(1000), Instant.ofEpochMilli(2000)), history.map { it.time })
        assertEquals(50.0, history.last().metrics.disk!!, 0.0)
        val reads = requests.filterNot { it.url.encodedPath.endsWith("/config") }
        assertEquals(2, reads.size)
        assertTrue(reads.all { it.header("X-App-Password") == appPassword && it.header("Authorization") == null })
        assertTrue(requests.filter { it.url.encodedPath.endsWith("/config") }.all { it.header("X-App-Password") == null })
        assertEquals("a&b", reads.last().url.queryParameter("id"))
        assertEquals("1", reads.last().url.queryParameter("hours"))
    }

    @Test
    fun `login and global verification use separate proofs and bearer reaches both reads`() = runBlocking {
        val api = api { request ->
            when (request.url.encodedPath) {
                "/panel/api/config" -> when (request.header("X-Turnstile-Token")) {
                    null -> 200 to """{"is_public":false,"turnstile_enabled":true,"turnstile_site_key":"site"}"""
                    "global-proof" -> 200 to """{"verified":true,"turnstile_verified":"proof-value"}"""
                    else -> error("Unexpected config proof")
                }
                "/panel/admin/api" -> {
                    assertEquals("POST", request.method)
                    assertEquals("login-proof", request.header("X-Turnstile-Token"))
                    assertNull(request.header("Authorization"))
                    val body = Buffer().apply { request.body!!.writeTo(this) }.readUtf8()
                    assertEquals("""{"action":"login","username":"alice","password":"secret"}""", body)
                    200 to """{"success":true,"token":"one.two.three"}"""
                }
                "/panel/api/servers", "/panel/api/history/all" -> {
                    assertEquals("Bearer one.two.three", request.header("Authorization"))
                    assertEquals("proof-value", request.header("X-Turnstile-Verified"))
                    assertNull(request.header("X-Turnstile-Token"))
                    200 to if (request.url.encodedPath.endsWith("servers")) """{"servers":[]}""" else "[]"
                }
                else -> error("Unexpected endpoint")
            }
        }
        val challenges = mutableListOf<MonitorTurnstile.Purpose>()
        val verify: suspend (MonitorTurnstile.Challenge) -> String = {
            assertEquals("https://monitor.example/panel/verify/turnstile", it.page.toString())
            challenges += it.purpose
            if (it.purpose == MonitorTurnstile.Purpose.LOGIN) "login-proof" else "global-proof"
        }
        api.signIn("alice", "secret", verify)
        api.nodes(verify)
        api.history("vps", verify)
        assertTrue(api.signedIn)
        assertEquals(listOf(MonitorTurnstile.Purpose.LOGIN, MonitorTurnstile.Purpose.GLOBAL), challenges)
        assertTrue(requests.filter { it.url.encodedPath.endsWith("/config") }.all { it.header("Authorization") == null })
    }

    @Test
    fun `private denial clears the rejected session and preserves HTTP status`() = runBlocking {
        val api = api { request ->
            when (request.url.encodedPath) {
                "/panel/api/config" -> 200 to "{}"
                "/panel/admin/api" -> 200 to """{"success":true,"token":"one.two.three"}"""
                else -> 401 to """{"error":"Unauthorized","code":401}"""
            }
        }
        api.signIn("alice", "secret")
        val denied = assertThrows(PublicMonitorHttpException::class.java) { runBlocking { api.nodes() } }
        assertEquals(401, denied.statusCode)
        assertFalse(api.signedIn)
        Unit
    }

    @Test
    fun `credentialed reads surface redirect status`() = runBlocking {
        val api = api(appPassword) { request ->
            when (request.url.encodedPath) {
                "/panel/api/config" -> 200 to "{}"
                "/panel/api/servers" -> 307 to ""
                else -> error("Unexpected redirect")
            }
        }
        val redirect = assertThrows(PublicMonitorHttpException::class.java) { runBlocking { api.nodes() } }
        assertEquals(307, redirect.statusCode)
        assertEquals(2, requests.size)
    }

    private fun api(password: String? = null, respond: (Request) -> Pair<Int, String>): CfMonitorApi {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val (code, body) = respond(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("test")
                .apply { if (code == 307) header("Location", "https://other.example/leak") }
                .body(body.toResponseBody()).build()
        }.build()
        return CfMonitorApi(base, password, client, elapsedMillis = { 1000L })
    }
}
