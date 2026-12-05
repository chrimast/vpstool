package com.sekusarisu.yanami.ui.screen.client

import com.sekusarisu.yanami.data.remote.MonitorAdminApi
import com.sekusarisu.yanami.data.remote.MonitorServerConfig
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CfClientMappingTest {
    @Test fun listUsesObservedRegionAndMapsCfMetadata() = runBlocking {
        val client = MonitorAdminApi { response("Old", "12.50") }.clients().single()
        val managed = client.toManagedClient()
        assertEquals("one", managed.uuid)
        assertEquals("🇯🇵", managed.region)
        assertEquals("203.0.113.1", managed.ipv4)
        assertEquals("", managed.ipv6)
        assertEquals("Linux", managed.os)
        assertEquals(3, managed.weight)
        assertEquals("", managed.token)
        assertEquals("", MonitorServerConfig.from(client).region)
        val draft = client.toClientDraft()
        assertEquals("quarter", draft.billingCycle)
        assertEquals("total", draft.trafficLimitType)
    }

    @Test fun editingOneFieldPreservesFreshCfFieldsAndDoesNotWriteMetrics() = runBlocking {
        var lists = 0
        var edited = false
        val api = MonitorAdminApi { payload ->
            when (payload["action"]) {
                JsonPrimitive("list") -> if (lists++ == 0) response("Old", "12.50") else response("Old", "19.50", "Fresh note")
                JsonPrimitive("edit") -> {
                    edited = true
                    assertEquals(JsonPrimitive("one"), payload["id"])
                    assertEquals(JsonPrimitive("Renamed"), payload["name"])
                    assertEquals(JsonPrimitive("Fresh note"), payload["note"])
                    assertEquals(JsonPrimitive("19.50"), payload["price"])
                    assertEquals(JsonPrimitive("quarter"), payload["billing_cycle"])
                    assertEquals(JsonPrimitive(""), payload["region"])
                    assertEquals(JsonPrimitive("1200"), payload["rx_correction"])
                    assertEquals(JsonPrimitive("eth0"), payload["interface"])
                    assertFalse(payload.containsKey("terminal_enabled"))
                    assertFalse(payload.containsKey("ip_v4"))
                    Json.parseToJsonElement("""{"success":true}""").jsonObject
                }
                else -> error("Unexpected action")
            }
        }
        val original = api.clients().single()
        val draft = original.toClientDraft().copy(name = "Renamed")
        api.editManagedClient(original, draft)
        assertEquals(2, lists)
        assertEquals(true, edited)
    }

    @Test fun sortingSendsOrderedIdsAndDeploymentSecretComesFromAdminSettings() = runBlocking {
        val actions = mutableListOf<JsonPrimitive>()
        val api = MonitorAdminApi { payload ->
            val action = payload["action"] as JsonPrimitive
            actions += action
            when (action.content) {
                "save_order" -> {
                    assertEquals(JsonArray(listOf(JsonPrimitive("two"), JsonPrimitive("one"))), payload["orders"])
                    Json.parseToJsonElement("""{"success":true}""").jsonObject
                }
                "get_settings" -> Json.parseToJsonElement("""{"success":true,"api_secret":"fixture-secret"}""").jsonObject
                else -> error("Unexpected action")
            }
        }
        api.saveOrder(listOf("two", "one"))
        assertEquals("fixture-secret", api.deploymentSecret())
        assertEquals(listOf(JsonPrimitive("save_order"), JsonPrimitive("get_settings")), actions)
    }

    private fun response(name: String, price: String, note: String = "Note") = Json.parseToJsonElement(
        """{"success":true,"servers":[{"id":"one","name":"$name","note":"$note","region":"🇯🇵","region_override":"","price":"$price","billing_cycle":"quarter","traffic_calc_type":"total","rx_correction":"1200","interface":"eth0","terminal_enabled":"1","sort_order":3,"os":"Linux","ip_v4":"203.0.113.1","ip_v6":"0"}]}"""
    ).jsonObject
}
