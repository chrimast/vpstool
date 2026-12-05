package com.sekusarisu.yanami.ui.screen.nodelist

import com.sekusarisu.yanami.data.remote.PublicMonitorMetrics
import com.sekusarisu.yanami.data.remote.PublicMonitorNode
import org.junit.Assert.assertEquals
import org.junit.Test

class PanelNodeCardModelTest {
    @Test
    fun mapsIdentityStatusAndReportedUsage() {
        val card = node(PublicMonitorMetrics(cpu = 12.5, memory = 37.0, disk = 80.0)).toPanelNodeCardModel()

        assertEquals("node-1", card.id)
        assertEquals("Tokyo VPS", card.name)
        assertEquals("JP", card.region)
        assertEquals("Linux", card.os)
        assertEquals(true, card.online)
        assertEquals(
            listOf(
                PanelNodeUsage(PanelNodeMetric.CPU, 12.5),
                PanelNodeUsage(PanelNodeMetric.MEMORY, 37.0),
                PanelNodeUsage(PanelNodeMetric.DISK, 80.0)
            ),
            card.usage
        )
    }

    @Test
    fun omitsMissingMetricsButKeepsReportedZero() {
        val card = node(PublicMonitorMetrics(memory = 0.0)).toPanelNodeCardModel()

        assertEquals(listOf(PanelNodeUsage(PanelNodeMetric.MEMORY, 0.0)), card.usage)
    }

    @Test
    fun leavesUsageEmptyWhenNothingIsReported() {
        val card = node(PublicMonitorMetrics()).copy(online = false).toPanelNodeCardModel()

        assertEquals(false, card.online)
        assertEquals(emptyList<PanelNodeUsage>(), card.usage)
    }

    private fun node(metrics: PublicMonitorMetrics) = PublicMonitorNode(
        id = "node-1",
        name = "Tokyo VPS",
        region = "JP",
        os = "Linux",
        online = true,
        metrics = metrics
    )
}