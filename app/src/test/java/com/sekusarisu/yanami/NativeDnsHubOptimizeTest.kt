package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.*
import org.junit.Test

class NativeDnsHubOptimizeTest {
    private data class Request(val path: String, val method: String, val body: JsonElement? = null)
    private class Exchange(var response: String) {
        val calls = mutableListOf<Request>()
        val api = NativeDnsHubOptimizeApi { path, method, body ->
            calls += Request(path, method, body)
            Json.parseToJsonElement(response)
        }
    }

    private val account = DnsHubAccount("account", "Edge", "cloudflare")
    private val zone = DnsHubDomain("example.test", "zone-1")
    private val input = DnsHubOptimizeInput(" www ", "4", "v6", "2", "300")

    @Test fun previewReadsCandidatesWithoutWritingDns() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":{"DEF":[{"ip":"2001:db8::1","latency":13}],"CT":[{"ip":"2001:db8::2"}],"CU":[]}}""")
        val preview = exchange.api.preview("4", "v6")
        assertEquals(mapOf("DEF" to listOf("2001:db8::1"), "CT" to listOf("2001:db8::2")), preview)
        assertEquals(listOf(Request("/api/dnshub/optimize/preview?cdnType=4&ipType=v6", "GET")), exchange.calls)
    }

    @Test fun applySendsZoneAndTypedSettingsAndDecodesWriteCounts() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":{"added":2,"changed":1,"deleted":3}}""")
        assertEquals(DnsHubOptimizeResult(2, 1, 3), exchange.api.apply(account, zone, input))
        assertEquals(Request("/api/dnshub/optimize/apply", "POST", Json.parseToJsonElement(target)), exchange.calls.single())
    }

    @Test fun jobsReadTheWorkerScheduleAndSummarizeTheLastRun() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":[$job]}""")
        val row = exchange.api.jobs().single()
        assertEquals("account", row.accountId)
        assertEquals(zone, row.domain)
        assertEquals(input.copy(name = "www"), row.input)
        assertEquals(6, row.intervalHours)
        assertTrue(row.enabled)
        assertEquals("2026-11-21T00:00:00Z", row.lastRunAt)
        assertEquals(DnsHubOptimizeResult(2, 1, 3), row.lastCounts)
        assertEquals(Request("/api/dnshub/optimize/jobs", "GET"), exchange.calls.single())
    }

    @Test fun scheduleCreateAndEditSendExplicitEnabledAndInterval() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":$job}""")
        val existing = exchange.api.saveJob(account, zone, input, 6, true)
        exchange.api.saveJob(account, zone, input, 24, false, existing)
        val path = "/api/dnshub/optimize/jobs"
        assertEquals(Request(path, "POST", Json.parseToJsonElement(target.dropLast(1) + ",\"intervalHours\":6,\"enabled\":true}")), exchange.calls.first())
        assertEquals(Request("$path/job-1", "PATCH", Json.parseToJsonElement(target.dropLast(1) + ",\"intervalHours\":24,\"enabled\":false}")), exchange.calls.last())
    }

    @Test fun jobToggleRunAndDeleteUseTheirOwnWorkerRoutes() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":$job}""")
        exchange.api.setEnabled("job-1", false)
        exchange.response = """{"success":true,"data":{"result":{"added":0,"changed":1,"deleted":0}}}"""
        assertEquals(DnsHubOptimizeResult(0, 1, 0), exchange.api.runJob("job-1"))
        exchange.response = """{"success":true}"""
        exchange.api.deleteJob("job-1")
        val path = "/api/dnshub/optimize/jobs/job-1"
        assertEquals(listOf(
            Request(path, "PATCH", Json.parseToJsonElement("""{"enabled":false}""")),
            Request("$path/run", "POST", Json.parseToJsonElement("{}")),
            Request(path, "DELETE")
        ), exchange.calls)
    }

    @Test fun rejectedSettingsAndUnsafeIdsNeverReachTheTransport() {
        val exchange = Exchange("{}")
        val invalid = listOf(input.copy(name = " "), input.copy(recordNum = "6"), input.copy(ttl = "0"), input.copy(ipType = "other"))
        invalid.forEach {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { exchange.api.apply(account, zone, it) } }
        }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { exchange.api.apply(account.copy(provider = "unknown"), zone, input) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { exchange.api.saveJob(account, zone, input, 169, true) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { exchange.api.runJob("../other") } }
        assertTrue(exchange.calls.isEmpty())
    }

    @Test fun upstreamIpv6JobCannotBeSilentlyChangedToIpv4() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":[$job]}""")
        val existing = exchange.api.jobs().single()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { exchange.api.saveJob(account, zone, input.copy(ipType = "v4"), 6, true, existing) }
        }
        assertEquals(1, exchange.calls.size)
    }

    @Test fun malformedOrFailedWriteResponseIsNeverReportedAsSuccess() {
        val exchange = Exchange("""{"success":true,"data":{"added":2}}""")
        assertThrows(MonitorFeatureProtocolException::class.java) { runBlocking { exchange.api.apply(account, zone, input) } }
        exchange.response = """{"success":false,"error":"private provider details"}"""
        val failure = assertThrows(MonitorFeatureProtocolException::class.java) { runBlocking { exchange.api.runJob("job-1") } }
        assertFalse(failure.message.orEmpty().contains("private provider details"))
    }

    @Test fun jobFailureDoesNotRetainRawProviderErrors() = runBlocking {
        val exchange = Exchange("""{"success":true,"data":[${job.replace("ok added=2 changed=1 deleted=3", "error private provider details") }]}""")
        val row = exchange.api.jobs().single()
        assertNull(row.lastCounts)
        assertTrue(row.lastFailed)
        assertFalse(row.toString().contains("private provider details"))
    }


    private companion object {
        const val target = """{"accountId":"account","domain":"example.test","domainId":"zone-1","name":"www","cdnType":"4","ipType":"v6","recordNum":2,"ttl":300}"""
        val job = target.dropLast(1) + ""","id":"job-1","intervalHours":6,"enabled":true,"lastRunAt":"2026-11-21T00:00:00Z","lastResult":"ok added=2 changed=1 deleted=3"}"""
    }
}
