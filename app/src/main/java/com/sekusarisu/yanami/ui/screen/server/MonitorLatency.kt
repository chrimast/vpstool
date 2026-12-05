package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.PublicLatencyPoint
import com.sekusarisu.yanami.data.remote.PublicLatencyRoute
import com.sekusarisu.yanami.data.remote.PublicMonitorNode
import com.sekusarisu.yanami.data.remote.PublicMonitorSample
import com.sekusarisu.yanami.data.remote.PublicProbeState
import com.sekusarisu.yanami.data.remote.PublicProbeValue
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Reads only public, already collected samples; never starts network probes. */
@Composable
internal fun MonitorLatencyOverview(nodes: List<PublicMonitorNode>) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val node = nodes.firstOrNull { it.id == selectedId } ?: nodes.firstOrNull() ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.node_detail_ping_chart), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            nodes.forEach { candidate ->
                FilterChip(selected = candidate.id == node.id, onClick = { selectedId = candidate.id }, label = { Text(candidate.name) })
            }
        }
        MonitorLatencyPanel(node)
    }
}

@Composable
internal fun MonitorLatencyPanel(node: PublicMonitorNode, samples: List<PublicMonitorSample>? = null) {
    var selectedRoute by rememberSaveable(node.id) { mutableStateOf<String?>(null) }
    val routes = node.latency.values.map { route ->
        if (samples == null) route else route.copy(history = samples.map { sample ->
            val value = sample.latency[route.key]
            PublicLatencyPoint(sample.time, value?.ping ?: missingProbe, value?.loss ?: missingProbe)
        })
    }.filter { route ->
        route.ping.state != PublicProbeState.MISSING || route.loss.state != PublicProbeState.MISSING ||
            route.history.any { it.ping.state != PublicProbeState.MISSING || it.loss.state != PublicProbeState.MISSING }
    }
    val route = routes.firstOrNull { it.key == selectedRoute } ?: routes.firstOrNull()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (route == null) {
                Text("暂无延迟样本 / No latency samples")
            } else {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    routes.forEach { candidate ->
                        FilterChip(selected = route.key == candidate.key, onClick = { selectedRoute = candidate.key }, label = { Text(candidate.label) })
                    }
                }
                Text("${route.label} · RTT ${probeText(route.ping, "ms")} · 丢包 / Loss ${probeText(route.loss, "%")}")
                if (route.history.isEmpty()) {
                    Text(if (samples == null && !node.latencyHistoryEnabled) "历史窗口未公开 / History window disabled" else "暂无历史样本 / No history samples", style = MaterialTheme.typography.bodySmall)
                } else {
                    LatencySampleChart(route)
                    // Exact sample times and explicit timeout/missing states remain accessible
                    // instead of converting them to zero or connecting a line across gaps.
                    Column(Modifier.fillMaxWidth().height(160.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        route.history.asReversed().forEach { point ->
                            Text("${latencyTime.format(point.time)} · ${probeText(point.ping, "ms")} · ${probeText(point.loss, "%")}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

private val missingProbe = PublicProbeValue(PublicProbeState.MISSING)
private val latencyTime = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault())
private fun probeText(probe: PublicProbeValue, unit: String): String = when (probe.state) {
    PublicProbeState.MISSING -> "—"
    PublicProbeState.TIMEOUT -> "超时 / Timeout"
    PublicProbeState.VALUE -> "${probe.value} $unit"
}

@Composable
private fun LatencySampleChart(route: PublicLatencyRoute) {
    val pingColor = MaterialTheme.colorScheme.primary
    val lossColor = MaterialTheme.colorScheme.tertiary
    val timeoutColor = MaterialTheme.colorScheme.error
    val points = route.history
    val first = points.first().time.toEpochMilli()
    val span = (points.last().time.toEpochMilli() - first).coerceAtLeast(1).toDouble()
    val maxPing = points.mapNotNull { it.ping.value }.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
    Text("RTT (ms)", color = pingColor, style = MaterialTheme.typography.labelMedium)
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val inset = 4.dp.toPx()
        points.forEach { point ->
            val x = if (points.size == 1) size.width / 2 else
                (inset + ((point.time.toEpochMilli() - first) / span) * (size.width - 2 * inset)).toFloat()
            point.ping.value?.let { value ->
                drawCircle(pingColor, 3.dp.toPx(), Offset(x, (size.height * (0.45 - value / maxPing * 0.4)).toFloat()))
            }
            if (point.ping.state == PublicProbeState.TIMEOUT) drawCircle(timeoutColor, 3.dp.toPx(), Offset(x, size.height * 0.45f))
            point.loss.value?.let { value ->
                drawCircle(lossColor, 3.dp.toPx(), Offset(x, (size.height * (0.95 - value / 100 * 0.4)).toFloat()))
            }
        }
    }
    Text("丢包 / Loss (%)", color = lossColor, style = MaterialTheme.typography.labelMedium)
    Text("${latencyTime.format(points.first().time)} → ${latencyTime.format(points.last().time)}", style = MaterialTheme.typography.bodySmall)
}
