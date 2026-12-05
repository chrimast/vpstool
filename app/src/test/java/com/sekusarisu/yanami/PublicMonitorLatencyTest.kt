package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PublicMonitorLatencyTest {
    private val base = requireNotNull(PublicMonitorApi.parseBase("https://example.com/panel/"))

    @Test fun latestKeepsTimeoutMissingAndZeroLossDistinct() = runBlocking {
        val api = PublicMonitorApi(get = { """{"servers":[{"id":"a","ping_ct":null,"loss_ct":100,"ping_cu":false,"loss_cu":"false","ping_cm":"23.5","loss_cm":"0","ping_bd":0,"ping_node_1":12,"loss_node_1":0,"node_1_name":"Tokyo"}],"sysConfig":{"show_three_net_details":false}}""" })
        val node = api.nodes(base).single()
        assertEquals(PublicProbeState.TIMEOUT, node.latency.getValue("ct").ping.state)
        assertEquals(PublicProbeState.MISSING, node.latency.getValue("cu").ping.state)
        assertEquals(PublicProbeState.MISSING, node.latency.getValue("bd").ping.state)
        assertEquals(23.5, node.latency.getValue("cm").ping.value!!, 0.0)
        assertEquals(0.0, node.latency.getValue("cm").loss.value!!, 0.0)
        assertEquals("Tokyo", node.latency.getValue("node_1").label)
        assertFalse(node.latencyHistoryEnabled)
    }

    @Test fun windowJoinsByExactTimestampWithoutFillingMissingSamples() = runBlocking {
        val api = PublicMonitorApi(get = { """{"servers":[{"id":"a","ping":[{"ts":1700000000123,"ct":null},{"ts":1700000000999,"ct":25}],"loss":[{"ts":1700000000123,"ct":100},{"ts":1700000000777,"ct":0}]}],"sysConfig":{"show_three_net_details":true}}""" })
        val node = api.nodes(base).single()
        val points = node.latency.getValue("ct").history
        assertTrue(node.latencyHistoryEnabled)
        assertEquals(listOf(1700000000123L, 1700000000777L, 1700000000999L), points.map { it.time.toEpochMilli() })
        assertEquals(PublicProbeState.TIMEOUT, points[0].ping.state)
        assertEquals(PublicProbeState.MISSING, points[1].ping.state)
        assertEquals(0.0, points[1].loss.value!!, 0.0)
        assertEquals(PublicProbeState.MISSING, points[2].loss.state)
    }

    @Test fun disabledWindowDoesNotExposeReturnedHistory() = runBlocking {
        val api = PublicMonitorApi(get = { """{"servers":[{"id":"a","ping":[{"ts":1700000000123,"ct":25}]}],"sysConfig":{"show_three_net_details":false}}""" })
        assertTrue(api.nodes(base).single().latency.values.all { it.history.isEmpty() })
    }

    @Test fun detailHistoryParsesAllRoutesAndOriginalMilliseconds() = runBlocking {
        val api = PublicMonitorApi(get = { url ->
            if (url.encodedPath.endsWith("/api/config")) "{}"
            else """[{"timestamp":1700000000123,"ping_ct":null,"loss_ct":100,"ping_node_4":"8.5","loss_node_4":0}]"""
        })
        val sample = api.history(base, "a").single()
        assertEquals(1700000000123L, sample.time.toEpochMilli())
        assertEquals(PublicProbeState.TIMEOUT, sample.latency.getValue("ct").ping.state)
        assertEquals(8.5, sample.latency.getValue("node_4").ping.value!!, 0.0)
        assertEquals(0.0, sample.latency.getValue("node_4").loss.value!!, 0.0)
    }
}
