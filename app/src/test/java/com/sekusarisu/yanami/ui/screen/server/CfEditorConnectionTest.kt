package com.sekusarisu.yanami.ui.screen.server

import com.sekusarisu.yanami.data.remote.CfMonitorApi
import com.sekusarisu.yanami.data.remote.DetectedPanel
import com.sekusarisu.yanami.data.remote.MonitorTurnstile
import com.sekusarisu.yanami.domain.model.AuthType
import com.sekusarisu.yanami.domain.model.ServerType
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

class CfEditorConnectionTest {
    private val panel = DetectedPanel.Cf("https://monitor.example/", "2.8.7 CF-Monitor", false)

    @Test
    fun guestProfileDoesNotPromptDuringEditorTest() = runBlocking {
        val state = ServerContract.AddState(name = "Private CF", authType = AuthType.GUEST)
        assertNull(panel.openEditorSession(state, verify = { error("Unexpected verification") },
            createApi = { error("Guest profile does not open an authenticated session") }))
        assertEquals(ServerType.CF_MONITOR, state.toServerInstance(panel).serverType)
    }

    @Test
    fun passwordUsesExistingLoginVerificationAndPreservesCredentialsForEncryptedStorage() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = fixtureClient(requests)
        val state = ServerContract.AddState(name = "Private CF", username = "alice", password = "secret")
        val session = panel.openEditorSession(state,
            verify = { challenge ->
                assertEquals(MonitorTurnstile.Purpose.LOGIN, challenge.purpose)
                "fixture-proof"
            },
            createApi = { appPassword -> CfMonitorApi(panel.baseUrl, appPassword, client) { 0L } })

        assertTrue(session!!.signedIn)
        assertEquals("fixture-proof", requests.single { it.url.encodedPath == "/admin/api" }.header("X-Turnstile-Token"))
        assertEquals("Bearer fixture.jwt.token", requests.last().header("Authorization"))
        val saved = state.toServerInstance(panel)
        assertEquals(AuthType.PASSWORD, saved.authType)
        assertEquals("alice", saved.username)
        assertEquals("secret", saved.password)
        assertNull(saved.apiKey)
        assertNull(saved.sessionToken)
    }

    @Test
    fun apiKeyIsAnAppPasswordForMonitoringReadsAndIsPreservedForEncryptedStorage() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = fixtureClient(requests)
        val key = "a".repeat(64)
        val state = ServerContract.AddState(name = "Private CF", authType = AuthType.API_KEY, apiKey = key)
        panel.openEditorSession(state,
            verify = { error("Unexpected verification") },
            createApi = { appPassword -> CfMonitorApi(panel.baseUrl, appPassword, client) { 0L } })

        assertEquals(listOf("/api/config", "/api/servers"), requests.map { it.url.encodedPath })
        assertNull(requests.first().header("X-App-Password"))
        assertEquals(key, requests.last().header("X-App-Password"))
        assertEquals(key, state.toServerInstance(panel).apiKey)
    }

    private fun fixtureClient(requests: MutableList<Request>) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        requests += request
        val body = when (request.url.encodedPath) {
            "/api/config" -> """{"is_public":false,"turnstile_login_enabled":true,"turnstile_site_key":"fixture"}"""
            "/admin/api" -> """{"success":true,"token":"fixture.jwt.token"}"""
            "/api/servers" -> """{"servers":[]}"""
            else -> error("Unexpected route")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody()).build()
    }.build()
}
