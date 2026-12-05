package com.sekusarisu.yanami.ui.screen.server

import com.sekusarisu.yanami.data.remote.PublicMonitorMetrics
import com.sekusarisu.yanami.data.remote.PublicMonitorSample
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class CfMonitorDetailContentTest {
    @Test
    fun `failed refresh warns without replacing cached charts`() {
        val sample = PublicMonitorSample(Instant.EPOCH, PublicMonitorMetrics(cpu = 42.5))
        val charts = cfMonitorDetailSeries(listOf(sample))
        val error = "Refresh failed"

        assertEquals(
            CfDetailHistoryContent.ChartsWithWarning,
            cfMonitorDetailHistoryContent(charts, isInitialLoading = false, error = error)
        )
        assertEquals(
            CfDetailHistoryContent.Retry,
            cfMonitorDetailHistoryContent(emptyList(), isInitialLoading = false, error = error)
        )
    }

    @Test
    fun `history keeps each reported metric aligned with its timestamp`() {
        val early = Instant.parse("2026-01-03T10:00:00Z")
        val middle = Instant.parse("2026-01-03T10:10:00Z")
        val late = Instant.parse("2026-01-03T10:20:00Z")
        val samples = listOf(
            PublicMonitorSample(late, PublicMonitorMetrics(cpu = 42.5, disk = 91.0)),
            PublicMonitorSample(early, PublicMonitorMetrics(cpu = 0.0, memory = 20.25)),
            PublicMonitorSample(middle, PublicMonitorMetrics(memory = 30.5, disk = 90.0))
        )

        val charts = cfMonitorDetailSeries(samples)

        assertEquals(listOf(CfDetailMetric.CPU, CfDetailMetric.MEMORY, CfDetailMetric.DISK), charts.map { it.metric })
        assertEquals(listOf(0.0, 42.5), charts[0].values)
        assertEquals(listOf(early.toString(), late.toString()), charts[0].times)
        assertEquals(listOf(20.25, 30.5), charts[1].values)
        assertEquals(listOf(early.toString(), middle.toString()), charts[1].times)
        assertEquals(listOf(90.0, 91.0), charts[2].values)
        assertEquals(listOf(middle.toString(), late.toString()), charts[2].times)
    }

    @Test
    fun `only metrics with actual history produce charts`() {
        val time = Instant.parse("2026-01-03T10:00:00Z")
        val sample = PublicMonitorSample(time, PublicMonitorMetrics(disk = 0.0))

        val chart = cfMonitorDetailSeries(listOf(sample)).single()

        assertEquals(CfDetailMetric.DISK, chart.metric)
        assertEquals(listOf(0.0), chart.values)
        assertEquals(listOf(time.toString()), chart.times)
        assertEquals(emptyList<CfDetailSeries>(), cfMonitorDetailSeries(emptyList()))
        assertEquals(emptyList<CfDetailSeries>(), cfMonitorDetailSeries(listOf(sample.copy(metrics = PublicMonitorMetrics()))))
    }
}