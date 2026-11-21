package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.MonitorFeatureProtocolException
import com.sekusarisu.yanami.data.remote.NativeWafApi
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class NativeWafHistoryTest {
    private val route = "/api/wafpanel/nodes/edge/logs_history?page=2&limit=20"

    @Test fun readsOnlyAggregatesAndHonorsTheReturnedPage() = runBlocking {
        val api = NativeWafApi { path, method, body ->
            assertEquals(route, path)
            assertEquals("GET", method)
            assertNull(body)
            Json.parseToJsonElement("""{"page":1,"limit":20,"pages":1,"total":1,"data":[{"ip":"192.0.2.8","count":9,"rule":"sql, xss","first_seen":"2026-03-01 08:00:00","last_seen":"2026-03-02 08:00:00","uri":"private-value","payload":"private-value"}]}""")
        }
        val history = api.history("edge", 2)
        assertEquals(1, history.page)
        assertEquals(1, history.pages)
        val row = history.rows.single()
        assertEquals("192.0.2.8", row.ip)
        assertEquals(9L, row.count)
        assertEquals("sql, xss", row.rule)
        assertEquals("2026-03-01 08:00:00", row.firstSeen)
        assertEquals("2026-03-02 08:00:00", row.lastSeen)
        assertFalse(row.toString().contains("private-value"))
    }

    @Test fun retriesTheSameReadOnlyRouteAfterFailure() {
        val paths = mutableListOf<String>()
        val api = NativeWafApi { path, _, _ ->
            paths += path
            if (paths.size == 1) throw IOException("unavailable")
            Json.parseToJsonElement("""{"page":1,"limit":20,"pages":1,"total":0,"data":[]}""")
        }
        assertThrows(IOException::class.java) { runBlocking { api.history("edge", 2) } }
        assertTrue(runBlocking { api.history("edge", 2) }.rows.isEmpty())
        assertEquals(listOf(route, route), paths)
    }

    @Test fun rejectsMalformedOrUnsuccessfulHistory() {
        for (payload in listOf(
            """{"error":true,"message":"private-value"}""",
            """{"page":1,"limit":20,"pages":1,"total":0}""",
            """{"page":1,"limit":20,"pages":1,"total":1,"data":[]}""",
            """{"page":1,"limit":20,"pages":1,"total":1,"data":[{"ip":"192.0.2.8","count":-1}]}""",
        )) {
            val api = NativeWafApi { _, _, _ -> Json.parseToJsonElement(payload) }
            val failure = assertThrows(MonitorFeatureProtocolException::class.java) {
                runBlocking { api.history("edge", 1) }
            }
            assertFalse(failure.toString().contains("private-value"))
        }
    }
}
