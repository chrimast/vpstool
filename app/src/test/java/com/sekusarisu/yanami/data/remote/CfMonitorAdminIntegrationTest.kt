package com.sekusarisu.yanami.data.remote

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class CfMonitorAdminIntegrationTest {
    @Test fun appPasswordAloneCannotSendAdminRequests() = runBlocking {
        val api = api("a".repeat(64)) { _, _ -> error("Unexpected request without account") }
        try {
            api.admin.clients()
            fail("Expected account authentication")
        } catch (e: PublicMonitorHttpException) {
            assertEquals(401, e.statusCode)
        }
    }

    @Test fun accountCrudPreservesFreshUneditedFieldsAndUsesStableId() = runBlocking {
        val actions = mutableListOf<String>()
        var listCount = 0
        val api = api { request, body ->
            val action = body["action"]?.jsonPrimitive?.content
            if (action != null) actions += action
            if (action in listOf("list", "add", "edit", "delete")) {
                assertEquals("POST", request.method)
                assertEquals("https://example.test/panel/admin/api", request.url.toString())
                assertEquals("Bearer $token", request.header("Authorization"))
                assertNull(request.header("X-App-Password"))
            }
            when (action) {
                null -> "{}"
                "login" -> loginReply
                "list" -> {
                    val price = if (listCount++ == 0) "1" else "2"
                    """{"success":true,"servers":[{"id":"one","name":"Old","region":"observed","region_override":"","price":"$price","is_hidden":"1","terminal_enabled":"1","collect_interval":"5"}]}"""
                }
                "add" -> {
                    assertEquals("New", body["name"]!!.jsonPrimitive.content)
                    """{"success":true,"id":"two"}"""
                }
                "edit" -> {
                    assertEquals(JsonPrimitive("one"), body["id"])
                    assertEquals(JsonPrimitive("Renamed"), body["name"])
                    assertEquals(JsonPrimitive("2"), body["price"])
                    assertEquals(JsonPrimitive(""), body["region"])
                    assertEquals(JsonPrimitive("1"), body["is_hidden"])
                    assertEquals(JsonPrimitive(5), body["collect_interval"])
                    assertFalse(body.containsKey("terminal_enabled"))
                    success
                }
                "delete" -> {
                    assertEquals(setOf("action", "id"), body.keys)
                    assertEquals(JsonPrimitive("one"), body["id"])
                    success
                }
                else -> error("Unexpected action: $action")
            }
        }
        api.signIn("admin", "pw")
        val client = api.admin.clients().single()
        assertTrue(client.hidden)
        assertTrue(client.terminalEnabled)
        assertEquals("two", api.admin.add(MonitorServerConfig(name = " New ")))
        api.admin.edit(client, MonitorServerConfig.from(client).copy(name = "Renamed"))
        api.admin.delete(client)
        assertEquals(listOf("login", "list", "add", "list", "edit", "delete"), actions)
    }

    @Test fun terminalPreparationRefreshesStateWithoutTogglingIt() = runBlocking {
        var terminalEnabled = false
        var listCount = 0
        val api = api { request, body ->
            when (body["action"]?.jsonPrimitive?.content) {
                null -> {
                    assertEquals("/panel/api/config", request.url.encodedPath)
                    "{}"
                }
                "login" -> loginReply
                "list" -> {
                    assertEquals("/panel/admin/api", request.url.encodedPath)
                    assertEquals("Bearer $token", request.header("Authorization"))
                    assertEquals(JsonPrimitive(true), body["refresh"])
                    listCount++
                    """{"success":true,"servers":[{"id":"other","terminal_enabled":"0"},{"id":"one","terminal_enabled":"${if (terminalEnabled) 1 else 0}"}]}"""
                }
                else -> error("Unexpected action during terminal preparation")
            }
        }
        api.signIn("admin", "pw")
        val displayed = api.admin.clients().single { it.id == "one" }
        assertFalse(displayed.terminalEnabled)

        terminalEnabled = true
        val enabled = api.terminal(displayed.id) { error("Unexpected verification") }
        assertEquals("Terminal preparation must read the flag again", 2, listCount)
        assertTrue(enabled.terminalEnabled)

        terminalEnabled = false
        val disabled = api.terminal(displayed.id) { error("Unexpected verification") }
        assertFalse(disabled.terminalEnabled)
        assertTrue(enabled.terminalEnabled)
    }

    @Test fun terminalToggleReusesGlobalProofAndDoesNotSendAppPassword() = runBlocking {
        val toggles = mutableListOf<Boolean>()
        val api = api("a".repeat(64)) { request, body ->
            when (request.url.encodedPath) {
                "/panel/api/config" -> {
                    assertNull(request.header("Authorization"))
                    assertNull(request.header("X-App-Password"))
                    if (request.header("X-Turnstile-Token") == "global")
                        """{"verified":true,"turnstile_verified":"verified"}"""
                    else """{"turnstile_enabled":true,"turnstile_site_key":"site"}"""
                }
                "/panel/admin/api" -> {
                    when (body["action"]) {
                        JsonPrimitive("login") -> {
                            assertEquals("login", request.header("X-Turnstile-Token"))
                            loginReply
                        }
                        JsonPrimitive("list") -> {
                            assertEquals("Bearer $token", request.header("Authorization"))
                            assertEquals("verified", request.header("X-Turnstile-Verified"))
                            assertNull(request.header("X-App-Password"))
                            """{"success":true,"servers":[{"id":"one","terminal_enabled":"0"}]}"""
                        }
                        else -> error("Unexpected admin action")
                    }
                }
                "/panel/admin/api/terminal" -> {
                    assertEquals("Bearer $token", request.header("Authorization"))
                    assertEquals("verified", request.header("X-Turnstile-Verified"))
                    assertNull(request.header("X-App-Password"))
                    assertEquals(setOf("id", "enabled"), body.keys)
                    assertEquals(JsonPrimitive("one"), body["id"])
                    val enabled = body["enabled"]!!.jsonPrimitive.boolean
                    toggles += enabled
                    """{"success":true,"id":"one","terminal_enabled":"${if (enabled) 1 else 0}"}"""
                }
                else -> error("Unexpected endpoint")
            }
        }
        val proofs = mutableListOf<MonitorTurnstile.Purpose>()
        val verify: suspend (MonitorTurnstile.Challenge) -> String = {
            proofs += it.purpose
            if (it.purpose == MonitorTurnstile.Purpose.LOGIN) "login" else "global"
        }
        api.signIn("admin", "pw", verify)
        val terminal = api.terminal("one", verify)
        terminal.setEnabled(true)
        terminal.setEnabled(false)
        assertEquals(listOf(true, false), toggles)
        assertEquals(listOf(MonitorTurnstile.Purpose.LOGIN, MonitorTurnstile.Purpose.GLOBAL), proofs)
    }

    private fun api(password: String? = null, respond: (Request, JsonObject) -> String): CfMonitorApi {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val payload = request.body?.let { body ->
                Json.parseToJsonElement(Buffer().apply { body.writeTo(this) }.readUtf8()).jsonObject
            } ?: JsonObject(emptyMap())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(respond(request, payload).toResponseBody()).build()
        }.build()
        return CfMonitorApi("https://example.test/panel/", password, client, elapsedMillis = { 0L })
    }

    private val token = "e30.eyJleHAiOjQxMDI0NDQ4MDB9.signature"
    private val loginReply = """{"success":true,"token":"$token"}"""
    private val success = """{"success":true}"""
}
