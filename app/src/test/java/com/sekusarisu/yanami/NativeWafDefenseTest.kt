package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.MonitorFeatureProtocolException
import com.sekusarisu.yanami.data.remote.MonitorFeatureRequest
import com.sekusarisu.yanami.data.remote.NativeWafApi
import com.sekusarisu.yanami.data.remote.WafJailPolicy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class NativeWafDefenseTest {
    private val root = "/api/wafpanel/nodes/n"
    private val config = json("""{"jail_name":"main","filter_name":"main-filter","enabled":true,"maxretry":5,"findtime":600,"bantime":3600,"cloudflare_api_key":"private-value","jails":[{"name":"web","filter":"web-filter","enabled":false,"maxretry":3,"findtime":60,"bantime":300,"actions":{"local_ban":true}}],"custom_filters":[{"name":"web-filter","failregex":"defensive-pattern"}],"future_setting":{"value":42}}""") as JsonObject
    private val configRead = JsonObject(mapOf("config" to config, "status" to json("""{"ok":false,"output":"private-value"}"""), "missing_filters" to json("[\"missing-filter\"]")))

    @Test fun recentEventsDropRequestContentAndKeepDefensiveMetadata() = runBlocking {
        val api = NativeWafApi { path, method, body ->
            assertEquals("$root/dashboard", path)
            assertEquals("GET", method)
            assertNull(body)
            json("""{"waf_stat":[],"recent":[{"ip":"192.0.2.7","rule":"sql","localtime":"12:00","is_block":1,"uri":"/sensitive-request","match_val":"sensitive-match","req_uri":"sensitive-uri"}]}""")
        }
        val event = api.dashboard("n").recent.single()
        assertEquals("192.0.2.7", event.ip)
        assertEquals("sql", event.rule)
        assertEquals(true, event.blocked)
        assertFalse(event.toString().contains("sensitive"))
    }

    @Test fun fail2banReadsManagedJailsCatalogAndStructuredRuntimeWithoutRawOutput() = runBlocking {
        val calls = mutableListOf<String>()
        val api = NativeWafApi { path, method, body ->
            assertEquals("GET", method)
            assertNull(body)
            calls += path
            when (path) {
                "$root/autoban_config" -> configRead
                "$root/autoban_catalog" -> json("""{"filters":[{"name":"web-filter","owner":"panel","used_by":["web"],"definition":{"failregex":"defensive-pattern"}},{"name":"sshd","owner":"system","used_by":[]}]}""")
                "$root/autoban_jails/web/status" -> json("""{"name":"web","ok":true,"running":true,"currently_banned":1,"total_banned":3,"banned_ips":["192.0.2.8"],"output":"private-value"}""")
                else -> error("Unexpected route")
            }
        }
        val settings = api.fail2banConfig("n")
        assertFalse(settings.mainAvailable)
        assertEquals(listOf("main", "web"), settings.jails.map { it.name })
        assertEquals(listOf("missing-filter"), settings.missingFilters)
        assertFalse(settings.toString().contains("private-value"))
        assertFalse(settings.toString().contains("defensive-pattern"))
        val filters = api.fail2banFilters("n")
        assertEquals(listOf("panel", "system"), filters.map { it.owner })
        assertEquals(listOf("web"), filters.first().usedBy)
        val runtime = api.fail2banJailStatus("n", "web")
        assertTrue(runtime.running)
        assertEquals(1, runtime.currentlyBanned)
        assertEquals(3, runtime.totalBanned)
        assertEquals(listOf("192.0.2.8"), runtime.bannedIps)
        assertFalse(runtime.toString().contains("private-value"))
        assertEquals(listOf("$root/autoban_config", "$root/autoban_catalog", "$root/autoban_jails/web/status"), calls)
    }

    @Test fun applyValidatesFullFreshConfigPreservingUntouchedFieldsAndVerifiesReadBack() = runBlocking {
        val old = WafJailPolicy(false, 3, 60, 300)
        val next = old.copy(enabled = true, maxRetry = 4)
        val changed = json(config.toString().replace("\"enabled\":false,\"maxretry\":3", "\"enabled\":true,\"maxretry\":4"))
        val calls = mutableListOf<String>()
        val api = NativeWafApi { path, method, body ->
            calls += "$method $path"
            when (calls.size) {
                1 -> configRead
                2 -> {
                    assertEquals(changed, body)
                    json("""{"ok":true,"config":{}}""")
                }
                3 -> {
                    assertEquals(changed, body)
                    json("""{"ok":true}""")
                }
                4 -> JsonObject(configRead + ("config" to changed))
                else -> error("Unexpected request")
            }
        }
        api.applyFail2banPolicy("n", "web", old, next)
        assertEquals(listOf("GET $root/autoban_config", "POST $root/autoban_validate", "POST $root/autoban_config", "GET $root/autoban_config"), calls)
    }

    @Test fun staleOrInvalidDraftCannotWrite() {
        val calls = mutableListOf<String>()
        val api = NativeWafApi { path, method, _ -> calls += "$method $path"; configRead }
        val old = WafJailPolicy(true, 5, 600, 3600)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { api.applyFail2banPolicy("n", "main", old, old.copy(maxRetry = 0)) }
        }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.fail2banJailStatus("n", "../else") } }
        assertTrue(calls.isEmpty())
        assertThrows(MonitorFeatureProtocolException::class.java) {
            runBlocking { api.applyFail2banPolicy("n", "main", old.copy(maxRetry = 4), old.copy(maxRetry = 6)) }
        }
        assertEquals(listOf("GET $root/autoban_config"), calls)
    }

    @Test fun rejectedValidationStopsBeforeApply() {
        val calls = mutableListOf<String>()
        val api = NativeWafApi { path, method, _ ->
            calls += "$method $path"
            if (method == "GET") configRead else json("""{"ok":false,"message":"private-value"}""")
        }
        val old = WafJailPolicy(true, 5, 600, 3600)
        val failure = assertThrows(MonitorFeatureProtocolException::class.java) {
            runBlocking { api.applyFail2banPolicy("n", "main", old, old.copy(maxRetry = 6)) }
        }
        assertFalse(failure.toString().contains("private-value"))
        assertEquals(listOf("GET $root/autoban_config", "POST $root/autoban_validate"), calls)
    }

    @Test fun writeAcknowledgementWithoutMatchingReadBackRemainsUnconfirmed() {
        val calls = mutableListOf<String>()
        val api = NativeWafApi { path, method, _ ->
            calls += "$method $path"
            if (method == "GET") configRead else JsonObject(mapOf("ok" to JsonPrimitive(true)))
        }
        val old = WafJailPolicy(true, 5, 600, 3600)
        assertThrows(MonitorFeatureProtocolException::class.java) {
            runBlocking { api.applyFail2banPolicy("n", "main", old, old.copy(maxRetry = 6)) }
        }
        assertEquals(listOf("GET $root/autoban_config", "POST $root/autoban_validate", "POST $root/autoban_config", "GET $root/autoban_config"), calls)
    }

    @Test fun mainPolicyOnlyChangesSelectedFieldsAndPreservesAdditionalJails() = runBlocking {
        val old = WafJailPolicy(true, 5, 600, 3600)
        val next = old.copy(enabled = false, banTime = 7200)
        val changed = JsonObject(config + mapOf("enabled" to JsonPrimitive(false), "bantime" to JsonPrimitive(7200)))
        val posts = mutableListOf<JsonElement?>()
        var applied = false
        val api = NativeWafApi { path, method, body ->
            if (method == "GET") {
                JsonObject(configRead + ("config" to if (applied) changed else config))
            } else {
                posts += body
                if (path.endsWith("/autoban_config")) applied = true
                json("""{"ok":true}""")
            }
        }
        val result = api.applyFail2banPolicy("n", "main", old, next)
        assertEquals(next, result.jails.first().policy)
        assertEquals(listOf(changed, changed), posts)
    }

    @Test fun unavailableJailIsInspectionResultRatherThanWriteFailure() = runBlocking {
        val api = NativeWafApi { _, method, body ->
            assertEquals("GET", method)
            assertNull(body)
            json("""{"name":"main","ok":false,"running":false,"currently_banned":0,"total_banned":0,"banned_ips":[],"output":"private-value"}""")
        }
        assertFalse(api.fail2banJailStatus("n", "main").running)
    }

    private fun json(value: String): JsonElement = Json.parseToJsonElement(value)
}
