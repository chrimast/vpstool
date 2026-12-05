package com.sekusarisu.yanami.data.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CfNodeAdapterTest {
    private val base = requireNotNull(PublicMonitorApi.parseBase("https://monitor.example"))
    private val now = 1_780_000_060_000L

    @Test
    fun mapsSnapshotWithRealUnitsAndDistinguishesZeroFromMissing() = runBlocking {
        val api = PublicMonitorApi(get = { url ->
            when (url.encodedPath) {
                "/api/config" -> "{}"
                "/api/servers" -> """{"servers":[
                    {"id":"cf-a","name":"Alpha","region":"us","server_group":"edge","os":"Linux",
                     "last_updated":1780000060000,"boot_time":"1780000000000","cpu":0,"cpu_info":"AMD",
                     "cpu_cores":4,"arch":"x86_64","ram_used":0,"ram_total":8192,
                     "disk_used":6000,"disk_total":12000,"net_in_speed":0,"net_out_speed":"2048.5",
                     "net_rx":9007199254740993,"net_tx":123,"load_avg":"0.1 0.2 0.3"},
                    {"id":"cf-b","cpu":null,"ram_used":20,"ram_total":0,"net_in_speed":-1}
                ]}"""
                else -> error("Unexpected request: $url")
            }
        }, now = { now })
        val (node, missing) = api.nodes(base).map(PublicMonitorNode::toPanelNode)

        assertEquals("cf-a", node.uuid)
        assertEquals("Alpha", node.name)
        assertEquals("🇺🇸", node.region)
        assertEquals("edge", node.group)
        assertTrue(node.isOnline)
        assertEquals(0.0, node.cpuUsage, 0.0)
        assertEquals(0L, node.memUsed)
        assertEquals(8192L, node.memTotal)
        assertEquals(6000L, node.diskUsed)
        assertEquals(0L, node.netIn)
        assertEquals(2048L, node.netOut)
        assertEquals(9007199254740993L, node.netTotalDown)
        assertEquals(123L, node.netTotalUp)
        assertEquals(60L, node.uptime)
        assertEquals(0.3, node.load15, 0.0)
        assertEquals("cf-b", missing.name)
        assertTrue(missing.cpuUsage < 0)
        assertTrue(missing.memTotal < 0)
        assertTrue(missing.netIn < 0)
    }

    @Test
    fun mapsHistoryChronologicallyWithoutFillingMissingValues() = runBlocking {
        val api = PublicMonitorApi(get = { url ->
            when (url.encodedPath) {
                "/api/config" -> "{}"
                "/api/history/all" -> {
                    assertEquals("cf-a", url.queryParameter("id"))
                    assertEquals("1", url.queryParameter("hours"))
                    """[
                        {"timestamp":1780000060000,"cpu":10,"ram_used":0,"ram_total":10,"tcp_conn":0,
                         "udp_conn":2,"processes":9,"disk_used":10,"disk_total":20,"net_in_speed":2048},
                        {"timestamp":1780000000000,"cpu":0,"ram_used":5,"ram_total":0,"net_out_speed":0}
                    ]"""
                }
                else -> error("Unexpected request: $url")
            }
        }, now = { now })
        val (first, second) = api.history(base, "cf-a").map(PublicMonitorSample::toPanelSample)
        assertTrue(first.time < second.time)
        assertEquals(0.0, first.cpu!!, 0.0)
        assertNull(first.ramPercent)
        assertNull(first.netIn)
        assertEquals(0.0, first.netOut!!, 0.0)
        assertEquals(0.0, second.ramPercent!!, 0.0)
        assertEquals(2048.0, second.netIn!!, 0.0)
        assertEquals(0, second.tcp)
        assertEquals(2, second.udp)
        assertEquals(9, second.processes)
    }
}
