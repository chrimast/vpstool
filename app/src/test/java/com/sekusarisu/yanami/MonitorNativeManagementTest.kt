package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class MonitorNativeManagementTest {
    @Test fun typedEditPreservesFreshUnexposedFieldsAndSendsNumericAgentSettings() = runBlocking {
        var lists = 0
        var edited: JsonObject? = null
        val api = fixture { body -> when (body["action"]!!.jsonPrimitive.content) {
            "login" -> """{"success":true,"token":"fixture"}"""
            "list" -> { lists++; """{"success":true,"servers":[{"id":"server-1","name":"Before","region_override":"JP","price":"${lists}","node_1":null,"collect_interval":2,"report_interval":60,"reset_day":1,"connection_mode":"auto","ping_mode":"icmp"}]}""" }
            "edit" -> { edited = body; """{"success":true}""" }
            else -> error("unexpected action")
        } }
        val original = api.signIn("admin", "fixture").single()
        val config = MonitorServerConfig.from(original).copy(name = "After", tags = "prod", reportInterval = 120, hidden = true)
        api.edit(original, config)
        val sent = requireNotNull(edited)
        assertEquals("2", sent["price"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, sent["node_1"])
        assertEquals(JsonPrimitive(120), sent["report_interval"])
        assertEquals(JsonPrimitive(2), sent["collect_interval"])
        assertEquals("JP", sent["region"]!!.jsonPrimitive.content)
        assertEquals("prod", sent["tags"]!!.jsonPrimitive.content)
        assertEquals("1", sent["is_hidden"]!!.jsonPrimitive.content)
    }

    @Test fun addAndOrderUseOriginalApiPayloads() = runBlocking {
        val payloads = mutableListOf<JsonObject>()
        val api = fixture { body -> payloads += body; when (body["action"]!!.jsonPrimitive.content) {
            "login" -> """{"success":true,"token":"fixture"}"""
            "list" -> """{"success":true,"servers":[]}"""
            "add" -> """{"success":true,"id":"created-id"}"""
            else -> """{"success":true}"""
        } }
        api.signIn("admin", "fixture")
        assertEquals("created-id", api.add(MonitorServerConfig(name = "New", group = "Edge", region = "DE", networkInterface = "eth0")))
        api.saveOrder(listOf("second", "first"))
        assertEquals("Edge", payloads[2]["server_group"]!!.jsonPrimitive.content)
        assertEquals("eth0", payloads[2]["interface"]!!.jsonPrimitive.content)
        assertEquals(JsonArray(listOf(JsonPrimitive("second"), JsonPrimitive("first"))), payloads[3]["orders"])
    }

    @Test fun deploymentReadsOnlyNeededSettingsAndQuotesShellArguments() = runBlocking {
        val api = fixture { body -> when (body["action"]!!.jsonPrimitive.content) {
            "login" -> """{"success":true,"token":"fixture"}"""
            "list" -> """{"success":true,"servers":[{"id":"server-1","name":"Node","custom_ct":0}]}"""
            "get_settings" -> """{"success":true,"api_secret":"a'b $(touch nope)","settings":{"wss_report_enabled":false,"cloudflare_token":"must-not-appear","custom_ct":"disabled.test","node_1":"default.test"}}"""
            else -> error("unexpected action")
        } }
        val client = api.signIn("admin", "fixture").single()
        val deployment = api.deployment(client)
        val linux = deployment.linuxCommand()
        assertTrue(linux.contains("'a'\"'\"'b $(touch nope)'"))
        assertTrue(linux.contains("https://example.test/prefix/update"))
        assertTrue(linux.contains("-connection_mode='http'"))
        assertTrue(linux.contains("-ping_mode='tcp'"))
        assertTrue(linux.contains("-ct=''"))
        assertTrue(linux.contains("-node_1='default.test'"))
        assertFalse(linux.contains("disabled.test"))
        assertFalse(linux.contains("must-not-appear"))
        assertTrue(deployment.dockerCommand().contains("-e SECRET='a'\"'\"'b $(touch nope)'"))
        assertFalse(deployment.toString().contains("touch nope"))
    }

    @Test fun invalidAgentConfigurationIsRejectedLocally() {
        assertFalse(MonitorServerConfig(name = "Node", collectInterval = 3).isValid)
        assertFalse(MonitorServerConfig(name = "Node", reportInterval = 10).isValid)
        assertFalse(MonitorServerConfig(name = "Node", resetDay = 32).isValid)
        assertFalse(MonitorServerConfig(name = "Node", networkInterface = "eth0;echo").isValid)
        assertTrue(MonitorServerConfig(name = "Node", networkInterface = "eth0, eth1", resetDay = 0).isValid)
    }

    @Test fun batchDeleteSendsTheSelectedIdsInOneRequest() = runBlocking {
        val payloads = mutableListOf<JsonObject>()
        val api = fixture { body ->
            payloads += body
            when (body["action"]!!.jsonPrimitive.content) {
                "login" -> """{"success":true,"token":"fixture"}"""
                "list" -> """{"success":true,"servers":[]}"""
                "batch_delete" -> """{"success":true}"""
                else -> error("unexpected action")
            }
        }
        api.signIn("admin", "fixture")
        api.deleteBatch(setOf("first", "second"))
        assertEquals(3, payloads.size)
        assertEquals(JsonArray(listOf(JsonPrimitive("first"), JsonPrimitive("second"))), payloads.last()["ids"])
    }

    private fun fixture(respond: (JsonObject) -> String) = MonitorAdminApi("https://example.test/prefix/", Interceptor { chain ->
        val request = chain.request()
        val body = Buffer().apply { request.body!!.writeTo(this) }.readUtf8()
        val result = respond(Json.parseToJsonElement(body).jsonObject)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
            .body(result.toResponseBody("application/json".toMediaType())).build()
    })
}
