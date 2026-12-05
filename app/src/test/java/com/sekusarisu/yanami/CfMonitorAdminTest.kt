package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.MonitorAdminApi
import com.sekusarisu.yanami.data.remote.MonitorAdminException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CfMonitorAdminTest {
    @Test
    fun acceptsBrowserAdminUrlAndPreservesDeploymentPrefix() = runBlocking {
        for ((url, path) in listOf(
            "https://example.test/admin#/admin" to "/admin/api",
            "https://example.test/admin" to "/admin/api",
            "https://example.test/prefix/admin/" to "/prefix/admin/api",
            "https://example.test/prefix/admin#admin" to "/prefix/admin/api"
        )) {
            val api = api(url) { requestPath, action, auth ->
                assertEquals(path, requestPath)
                when (action) {
                    "login" -> {
                        assertNull(auth)
                        200 to """{"success":true,"token":"fixture-jwt"}"""
                    }
                    "list" -> {
                        assertEquals("Bearer fixture-jwt", auth)
                        200 to """{"success":true,"servers":[]}"""
                    }
                    else -> error("Unexpected action $action")
                }
            }
            assertTrue(api.signIn("user", "fixture-password").isEmpty())
            assertTrue(api.signedIn)
        }
    }

    @Test
    fun distinguishesRejectedCredentialsFromInitialListDenial() = runBlocking {
        val rejected = api { _, action, _ ->
            assertEquals("login", action)
            401 to """{"error":"invalidCredentials","code":401}"""
        }
        val listDenied = api { _, action, _ ->
            if (action == "login") 200 to """{"success":true,"token":"fixture-jwt"}"""
            else 401 to """{"error":"Unauthorized","code":401}"""
        }
        val loginError = denied { rejected.signIn("user", "fixture-password") }
        val listError = denied { listDenied.signIn("user", "fixture-password") }
        assertEquals(401, loginError.status)
        assertEquals(401, listError.status)
        assertNull(loginError.reason)
        assertEquals(MonitorAdminException.Reason.CLIENT_LIST, listError.reason)
        assertFalse(listDenied.signedIn)
    }

    @Test
    fun reportsTurnstileChallengeAfterLoginWhenServerListIsProtected() = runBlocking {
        val protectedList = api { _, action, _ ->
            if (action == "login") 200 to """{"success":true,"token":"fixture-jwt"}"""
            else 403 to """{"error":"verificationFailed","code":403}"""
        }

        val error = denied { protectedList.signIn("user", "fixture-password") }

        assertEquals(MonitorAdminException.Reason.CLIENT_LIST, error.reason)
        assertEquals(403, error.status)
        assertFalse(protectedList.signedIn)
    }

    @Test
    fun rendersAnHtmlLoginChallengeAsAnActionableTurnstileError() = runBlocking {
        val api = MonitorAdminApi("https://example.test/", Interceptor { chain ->
            val request = chain.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .header("Content-Type", "text/html")
                .body("""<!doctype html><title>Cloudflare Monitor</title><div id=\"app\"></div>"""
                    .toResponseBody("text/html".toMediaType())).build()
        })

        val error = denied { api.signIn("admin", "fixture-password") }

        assertEquals(MonitorAdminException.Reason.HTML_CHALLENGE, error.reason)
        assertFalse(api.signedIn)
    }

    @Test
    fun preservesEdgeChallengeAtLoginAndInitialList() = runBlocking {
        for (challengedAction in listOf("login", "list")) {
            val api = MonitorAdminApi("https://example.test/", Interceptor { chain ->
                val request = chain.request()
                val payload = Buffer().apply { requireNotNull(request.body).writeTo(this) }.readUtf8()
                val action = Json.parseToJsonElement(payload).jsonObject.getValue("action").jsonPrimitive.content
                val reply = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("Fixture")
                if (action == challengedAction) {
                    reply.code(403).header("cf-mitigated", "challenge")
                        .body("<html>Challenge</html>".toResponseBody("text/html".toMediaType()))
                } else {
                    reply.code(200).body("""{"success":true,"token":"fixture-jwt"}""".toResponseBody())
                }
                reply.build()
            })
            val error = denied { api.signIn("admin", "fixture-password") }
            assertEquals(403, error.status)
            assertEquals("EDGE_CHALLENGE", error.reason?.name)
            assertFalse(api.signedIn)
        }
    }

    @Test
    fun adminUrlNormalizationStillRejectsUnsafeUrls() {
        for (url in listOf(
            "http://example.test/admin#/admin",
            "https://user:password@example.test/admin#/admin",
            "https://example.test/admin?site=other#/admin",
            "https://example.test/admin#unrecognized"
        )) {
            assertNull(MonitorAdminApi.parseBase(url))
        }
    }

    @Test
    fun featuresStayUnderConfiguredPrefix() = runBlocking {
        val requested = mutableListOf<String>()
        val api = MonitorAdminApi("https://example.test/monitor/", Interceptor { chain ->
            val req = chain.request()
            requested += req.url.encodedPath
            val text = when (requested.size) {
                1 -> """{"success":true,"token":"fixture-jwt"}"""
                2 -> """{"success":true,"servers":[]}"""
                else -> """{"success":true}"""
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(text.toResponseBody()).build()
        })
        api.signIn("user", "fixture-password")
        api.featureRequest("/api/wafpanel/nodes?probe=1", "GET", null)
        assertEquals(listOf("/monitor/admin/api", "/monitor/admin/api", "/monitor/api/wafpanel/nodes"), requested)
    }

    private suspend fun denied(block: suspend () -> Unit): MonitorAdminException {
        try {
            block()
        } catch (error: MonitorAdminException) {
            return error
        }
        throw AssertionError("Expected the operation to fail")
    }

    private fun api(
        url: String = "https://example.test/",
        respond: (path: String, action: String, auth: String?) -> Pair<Int, String>
    ) = MonitorAdminApi(url, Interceptor { chain ->
        val request = chain.request()
        val payload = Buffer().apply { requireNotNull(request.body).writeTo(this) }.readUtf8()
        val action = Json.parseToJsonElement(payload).jsonObject.getValue("action").jsonPrimitive.content
        val (status, json) = respond(request.url.encodedPath, action, request.header("Authorization"))
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(status).message("Fixture").body(json.toResponseBody("application/json".toMediaType())).build()
    })
}
