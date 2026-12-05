package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.*
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.*
import org.junit.Test

class NativeDnsWafTest {
    private data class Request(val path: String, val method: String, val body: JsonElement?)
    private class Exchange(var response: String) {
        val requests = mutableListOf<Request>()
        val transport: MonitorFeatureRequest = { path, method, body ->
            requests += Request(path, method, body)
            Json.parseToJsonElement(response)
        }
    }

    @Test fun dnsReadsAccountDomainLinesAndPagedRecords() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":[{"id":"account","name":"Cloud DNS","provider":"dnspod","credentials":{"secret":"redacted"}}]}""")
        val api = NativeDnsHubApi(exchange.transport)
        val account = api.accounts().single()
        assertEquals("Cloud DNS", account.name)
        assertFalse(account.toString().contains("secret"))
        exchange.response = """{"success":true,"data":{"total":51,"list":[{"Domain":"example.test","DomainId":42}]}}"""
        val domains = api.domains(account, 1, "a & 中")
        assertTrue(domains.hasNext)
        assertEquals("/api/dnshub/accounts/account/domains?page=1&q=a%20%26%20%E4%B8%AD", exchange.requests.last().path)
        val domain = domains.rows.single()
        exchange.response = """{"success":true,"data":[{"id":"0","name":"Default"},{"id":"1","name":"Proxy"}]}"""
        assertEquals("Proxy", api.lines(account, domain).last().name)
        exchange.response = """{"success":true,"data":{"total":51,"list":[{"RecordId":7,"Name":"@","Type":"MX","Value":"mail.example.test","Line":"0","TTL":600,"MX":10,"Remark":"mail","Status":"1"}]}}"""
        val records = api.records(account, domain, 2)
        assertFalse(records.hasNext)
        assertEquals("7", records.rows.single().id)
        assertEquals("10", records.rows.single().draft.mx)
        assertEquals("/api/dnshub/accounts/account/records?domain=example.test&domainId=42&page=2&pageSize=50", exchange.requests.last().path)
    }

    @Test fun dnsWritesRecordFieldsAndUsesStatusOnlyPatch() = runBlocking {
        val exchange = Exchange("""{"success":true}""")
        val api = NativeDnsHubApi(exchange.transport)
        val account = DnsHubAccount("a", "DNS", "aliyun")
        val domain = DnsHubDomain("example.test", "id +/")
        val draft = DnsHubRecordDraft(name = "@", type = "MX", value = "mail.example.test", ttl = "300", mx = "0", remark = "incoming")
        api.saveRecord(account, domain, draft)
        api.saveRecord(account, domain, draft, DnsHubRecord("7", draft, true))
        api.setRecordStatus(account, domain, "7", false)
        api.deleteRecord(account, domain, "7")
        val body = Json.parseToJsonElement("""{"domain":"example.test","domainId":"id +/","Name":"@","Type":"MX","Value":"mail.example.test","Line":"0","TTL":300,"MX":0,"Remark":"incoming"}""")
        val path = "/api/dnshub/accounts/a/records"
        assertEquals(Request(path, "POST", body), exchange.requests[0])
        assertEquals(Request("$path/7", "PATCH", body), exchange.requests[1])
        assertEquals(Request("$path/7", "PATCH", Json.parseToJsonElement("""{"domain":"example.test","domainId":"id +/","Status":"0"}""")), exchange.requests[2])
        assertEquals(Request("$path/7?domain=example.test&domainId=id%20%2B%2F", "DELETE", null), exchange.requests[3])
    }

    @Test fun dnsRejectsInvalidFieldsBeforeSubmitting() = runBlocking {
        val exchange = Exchange("""{"success":true}""")
        val api = NativeDnsHubApi(exchange.transport)
        val account = DnsHubAccount("a", "DNS", "cloudflare")
        val domain = DnsHubDomain("example.test", "id")
        val draft = DnsHubRecordDraft(name = "a", value = "192.0.2.1")
        for (invalid in listOf(draft.copy(ttl = "0"), draft.copy(type = "MX", mx = "65536"), draft.copy(value = " "))) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { api.saveRecord(account, domain, invalid) } }
        }
        assertTrue(exchange.requests.isEmpty())
    }

    @Test fun dnsProviderCredentialsUseMetadataAndBlankUpdatesKeepSecrets() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":[{"id":"cloudflare","name":"Cloudflare","fields":[{"id":"apikey","label":"API Token","type":"password"},{"id":"auth","label":"Mode","placeholder":"1"}]}]}""")
        val api = NativeDnsHubApi(exchange.transport)
        val provider = api.providers().single()
        assertTrue(provider.fields.first().secret)
        assertEquals("1", provider.fields.last().placeholder)
        exchange.response = """{"success":true}"""
        api.saveAccount("DNS", provider, mapOf("apikey" to "  ", "auth" to "1", "other" to "ignore"), "aa")
        api.addDomain(DnsHubAccount("aa", "DNS", "cloudflare"), "example.test")
        api.deleteAccount("aa")
        assertEquals(Request("/api/dnshub/accounts/aa", "PATCH", Json.parseToJsonElement("""{"name":"DNS","provider":"cloudflare","credentials":{"auth":"1"}}""")), exchange.requests[1])
        assertEquals(Request("/api/dnshub/accounts/aa/domains", "POST", Json.parseToJsonElement("""{"Domain":"example.test"}""")), exchange.requests[2])
        assertEquals(Request("/api/dnshub/accounts/aa", "DELETE", null), exchange.requests[3])
    }

    @Test fun wafUsesProbeStatusAndNeverRetainsReturnedSecrets() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":[{"id":"n","name":"Edge","url":"https://example.test","online":false,"status":"auth","message":"test-secret","token":"test-secret"}]}""")
        val api = NativeWafApi(exchange.transport)
        val node = api.nodes().single()
        assertEquals(Request("/api/wafpanel/nodes?probe=1", "GET", null), exchange.requests.single())
        assertFalse(node.online)
        assertEquals("auth", node.status)
        assertFalse(node.toString().contains("test-secret"))
    }

    @Test fun wafReadsAgentDashboardAndShowsOnlyLiveSupportedRules() = runBlocking {
        val exchange = Exchange("""{"waf_state":"on","waf_mode":"protection","waf_stat":[{"req_count":12,"attack_count":3,"count4xx":2}],"recent":[{"ip":"192.0.2.1","rule":"sql","uri":"/","localtime":"12:00","is_block":1}]}""")
        val api = NativeWafApi(exchange.transport)
        val dashboard = api.dashboard("n")
        assertEquals("12", dashboard.requests)
        assertEquals(true, dashboard.recent.single().blocked)
        exchange.response = """{"waf":{"state":"on"},"sql":{"state":"off"},"cdn":{"state":"on"},"xss":{"state":"unknown"}}"""
        assertEquals(mapOf("waf" to true, "sql" to false), api.rules("n"))
        assertEquals(listOf("/api/wafpanel/nodes/n/dashboard", "/api/wafpanel/nodes/n/rules"), exchange.requests.map { it.path })
    }

    @Test fun wafOnlyWritesSupportedRulesAndChecksAgentAcknowledgment() = runBlocking {
        val exchange = Exchange("""{"ok":true}""")
        val api = NativeWafApi(exchange.transport)
        api.toggleRule("n", "sql", true)
        api.reload("n")
        assertEquals(Request("/api/wafpanel/nodes/n/rule_toggle", "POST", Json.parseToJsonElement("""{"rule":"sql","state":"on"}""")), exchange.requests[0])
        assertEquals(Request("/api/wafpanel/nodes/n/reload", "POST", Json.parseToJsonElement("{}")), exchange.requests[1])
        assertThrows(IllegalArgumentException::class.java) { runBlocking { api.toggleRule("n", "cdn", true) } }
        assertEquals(2, exchange.requests.size)
        exchange.response = """{"ok":false,"message":"test-secret"}"""
        val failure = assertThrows(IOException::class.java) { runBlocking { api.toggleRule("n", "sql", false) } }
        assertFalse(failure.toString().contains("test-secret"))
    }

    @Test fun wafNodeEditsOmitBlankTokenAndNewNodesSendExplicitToken() = runBlocking {
        val exchange = Exchange("""{"success":true}""")
        val api = NativeWafApi(exchange.transport)
        api.saveNode("Edge", "https://example.test", "test-token")
        val existing = com.sekusarisu.yanami.data.remote.WafNode("node", "Edge", "https://example.test", true, "ok")
        api.saveNode("Edge", "https://example.test/", "", existing)
        for (destination in listOf("https://elsewhere.test", "http://example.test", "https://example.test/alternate")) {
            assertTrue(runCatching { api.saveNode("Edge", destination, "", existing) }.exceptionOrNull() is IllegalArgumentException)
        }
        api.deleteNode("node")
        assertEquals(Request("/api/wafpanel/nodes", "POST", Json.parseToJsonElement("""{"name":"Edge","url":"https://example.test","token":"test-token"}""")), exchange.requests[0])
        assertEquals(Request("/api/wafpanel/nodes/node", "PATCH", Json.parseToJsonElement("""{"name":"Edge"}""")), exchange.requests[1])
        assertEquals(Request("/api/wafpanel/nodes/node", "DELETE", null), exchange.requests[2])
    }

    @Test fun wafGeoPolicyUsesAgentFields() = runBlocking {
        val exchange = Exchange("""{"state":"on","action":"deny","rules":["CN","US"]}""")
        val api = NativeWafApi(exchange.transport)
        val policy = requireNotNull(api.geo("node"))
        assertEquals(WafGeoPolicy(true, "deny", listOf("CN", "US")), policy)
        exchange.response = """{"ok":true}"""
        api.saveGeo("node", policy.copy(enabled = false))
        assertEquals(Request("/api/wafpanel/nodes/node/geo_config", "POST", Json.parseToJsonElement("""{"state":"off","action":"deny","rules":["CN","US"]}""")), exchange.requests.last())
    }

    @Test fun invalidEnvelopesAndUnsafeRouteIdsFailClosed() {
        val exchange = Exchange("""{"success":false,"error":"test-secret"}""")
        val failure = assertThrows(IOException::class.java) { runBlocking { NativeDnsHubApi(exchange.transport).accounts() } }
        assertFalse(failure.toString().contains("test-secret"))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { NativeWafApi(exchange.transport).rules("../other") } }
        assertEquals(1, exchange.requests.size)
    }

    @Test fun wafReloadReadsAgentReloadedFieldEvenWithoutOk() = runBlocking {
        val exchange = Exchange("""{"reloaded":true,"output":""}""")
        val api = NativeWafApi(exchange.transport)
        api.reload("n")
        exchange.response = """{"ok":true,"reloaded":false,"output":"test-secret"}"""
        val failure = assertThrows(IOException::class.java) { runBlocking { api.toggleRule("n", "waf", true) } }
        assertFalse(failure.toString().contains("test-secret"))
    }

    @Test fun dnsFixedProviderPagesNeverOfferRepeatingNextButton() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":{"total":250,"list":[{"RecordId":7,"Name":"@","Type":"A","Value":"192.0.2.1","TTL":600}]}}""")
        val api = NativeDnsHubApi(exchange.transport)
        val zone = DnsHubDomain("example.test", "id")
        for (provider in listOf("namesilo", "dnsla", "west")) {
            assertFalse(api.records(DnsHubAccount("id", "Name", provider), zone, 1).hasNext)
        }
    }

    @Test fun cloudflareEditKeepsPausedRecordPaused() = runBlocking {
        val exchange = Exchange("""{"success":true}""")
        val api = NativeDnsHubApi(exchange.transport)
        val account = DnsHubAccount("id", "Name", "cloudflare")
        val zone = DnsHubDomain("example.test", "id")
        val draft = DnsHubRecordDraft(name = "@", value = "192.0.2.1")
        api.saveRecord(account, zone, draft, DnsHubRecord("7", draft, false))
        assertEquals("__root___pause", (exchange.requests.single().body as kotlinx.serialization.json.JsonObject).getValue("Name").toString().trim('"'))
    }

    @Test fun dnslaRejectsUnknownRecordTypeInsteadOfWritingAnARecord() = runBlocking {
        val exchange = Exchange("""{"success":true}""")
        val api = NativeDnsHubApi(exchange.transport)
        val account = DnsHubAccount("id", "Name", "dnsla")
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { api.saveRecord(account, DnsHubDomain("example.test", "id"), DnsHubRecordDraft(name = "@", type = "CAA", value = "0 issue ca.example.test")) }
        }
        assertTrue(exchange.requests.isEmpty())
    }
}
