package com.sekusarisu.yanami.ui.screen.nodedetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.ui.screen.AdaptiveContentPane
import com.sekusarisu.yanami.ui.screen.soundClick

@Composable
internal fun NodeDetailContent(
        state: NodeDetailContract.State,
        chartAnimationEnabled: Boolean,
        isTabletLandscape: Boolean,
        onLoadHoursChanged: (Int) -> Unit,
        onPingHoursChanged: (Int) -> Unit
) {
    val node = state.node ?: return
    val loadChartData =
            if (state.selectedLoadHours == 0) {
                state.realtimeLoadChartData
            } else {
                state.loadChartData
            }
    val loadIsLoading = (state.isCfMonitor || state.selectedLoadHours != 0) && state.isLoadRecordsLoading

    AdaptiveContentPane(maxWidth = if (isTabletLandscape) 1440.dp else 920.dp) {
        LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { Spacer(modifier = Modifier.height(4.dp)) }
            item { ServerInfoCard(node) }
            item {
                ChartSectionHeader(
                        title = stringResource(R.string.node_detail_load_chart),
                        selectedHours = if (state.isCfMonitor) 1 else state.selectedLoadHours,
                        onHoursChanged = onLoadHoursChanged,
                        showRealtime = !state.isCfMonitor,
                        fixedRange = state.isCfMonitor
                )
            }

            val charts = if (state.isCfMonitor) {
                cfCharts(state.cfHistory, chartAnimationEnabled)
            } else {
                komariCharts(loadChartData, chartAnimationEnabled)
            }
            when {
                loadIsLoading -> item { RecordsLoading() }
                charts.isEmpty() -> item {
                    NoRecords(realtime = !state.isCfMonitor && state.selectedLoadHours == 0)
                }
                isTabletLandscape -> charts.chunked(2).forEach { row ->
                    item { WideChartRow(first = row[0], second = row.getOrNull(1)) }
                }
                else -> charts.forEach { chart -> item { ChartSectionSurface(content = chart) } }
            }

            item {
                ChartSectionHeader(
                        title = stringResource(R.string.node_detail_ping_chart),
                        selectedHours = state.selectedPingHours,
                        onHoursChanged = onPingHoursChanged,
                        fixedRange = state.isCfMonitor
                )
            }

            if (state.isPingRecordsLoading) {
                item { RecordsLoading() }
            } else if (state.isCfMonitor) {
                if (state.cfHistory.ping.isEmpty()) item { NoRecords() }
                state.cfHistory.ping.forEach { route ->
                    item {
                        ChartSectionSurface {
                            PingTaskChart(route.label, route.latest, route.loss, route.values, route.times, chartAnimationEnabled)
                        }
                    }
                }
            } else if (state.pingTasks.isEmpty()) {
                item { NoRecords() }
            } else {
                state.pingTasks.forEach { task ->
                    val taskId = task.id
                    val records = state.pingChartByTaskId[taskId]
                    if (records == null || records.values.isEmpty()) {
                        item(key = "ping_empty_$taskId") {
                            ChartSectionSurface {
                                Box(
                                        modifier = Modifier.fillMaxWidth().height(100.dp),
                                        contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                            text = stringResource(R.string.node_detail_no_records),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color =
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        item(key = "ping_$taskId") {
                            ChartSectionSurface {
                                PingTaskChart(
                                        task = task,
                                        values = records.values,
                                        times = records.times,
                                        chartAnimationEnabled = chartAnimationEnabled
                                )
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

private fun komariCharts(data: NodeDetailContract.LoadChartData, animate: Boolean): List<@Composable () -> Unit> {
    if (data.timeLabels.isEmpty()) return emptyList()
    return listOf(
            metricChart(R.string.node_detail_cpu_usage, data.cpuSeries, data.timeLabels, "%", animate),
            metricChart(R.string.node_detail_ram, data.ramSeries, data.timeLabels, "%", animate),
            {
                NetworkChartCard(stringResource(R.string.node_detail_net_speed), data.netInSeries,
                        data.netOutSeries, data.timeLabels, animate)
            },
            {
                ConnectionChartCard(stringResource(R.string.node_detail_connections), data.tcpSeries,
                        data.udpSeries, data.timeLabels, "", animate)
            },
            metricChart(R.string.node_detail_process, data.processSeries, data.timeLabels, "", animate)
    )
}

private fun cfCharts(data: NodeDetailContract.CfHistory, animate: Boolean): List<@Composable () -> Unit> = buildList {
    fun metric(label: Int, series: NodeDetailContract.HistorySeries, suffix: String = "", speed: Boolean = false) {
        if (series.values.isNotEmpty()) {
            add(metricChart(label, series.values, series.times, suffix, animate, if (speed) ::formatChartSpeed else null))
        }
    }
    metric(R.string.node_detail_cpu_usage, data.cpu, "%")
    metric(R.string.node_detail_ram, data.ram, "%")
    if (data.netIn.times.isNotEmpty() && data.netIn.times == data.netOut.times) {
        add {
            NetworkChartCard(stringResource(R.string.node_detail_net_speed), data.netIn.values,
                    data.netOut.values, data.netIn.times, animate)
        }
    } else {
        metric(R.string.node_download, data.netIn, speed = true)
        metric(R.string.node_upload, data.netOut, speed = true)
    }
    if (data.tcp.times.isNotEmpty() && data.tcp.times == data.udp.times) {
        add {
            ConnectionChartCard(stringResource(R.string.node_detail_connections), data.tcp.values.map(Double::toInt),
                    data.udp.values.map(Double::toInt), data.tcp.times, "", animate)
        }
    } else {
        if (data.tcp.values.isNotEmpty()) add(protocolChart("TCP", data.tcp, animate))
        if (data.udp.values.isNotEmpty()) add(protocolChart("UDP", data.udp, animate))
    }
    metric(R.string.node_detail_process, data.processes)
}

private fun protocolChart(
        protocol: String,
        series: NodeDetailContract.HistorySeries,
        animate: Boolean
): @Composable () -> Unit = {
    ChartCard(protocol, series.values, series.times, MaterialTheme.colorScheme.primary, "", animate)
}

private fun metricChart(
        label: Int,
        values: List<Double>,
        times: List<String>,
        suffix: String,
        animate: Boolean,
        formatValue: ((Double) -> String)? = null
): @Composable () -> Unit = {
    ChartCard(stringResource(label), values, times, MaterialTheme.colorScheme.primary, suffix, animate, formatValue)
}

@Composable
private fun RecordsLoading() {
    ChartSectionSurface {
        Box(modifier = Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
private fun NoRecords(realtime: Boolean = false) {
    ChartSectionSurface {
        Box(modifier = Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
            Text(
                    text = stringResource(if (realtime) R.string.node_detail_loading else R.string.node_detail_no_records),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun ChartSectionHeader(
        title: String,
        selectedHours: Int,
        onHoursChanged: (Int) -> Unit,
        showRealtime: Boolean = false,
        fixedRange: Boolean = false
) {
    Surface(
            modifier = Modifier.height(60.dp).fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
            tonalElevation = 1.dp
    ) {
        Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
            )
            if (fixedRange) {
                Text(text = "${selectedHours}h", style = MaterialTheme.typography.labelSmall)
            } else {
                TimeRangeSelector(
                        selectedHours = selectedHours,
                        onHoursChanged = onHoursChanged,
                        showRealtime = showRealtime
                )
            }
        }
    }
}

@Composable
internal fun ChartSectionSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 1.dp
    ) {
        Box(modifier = Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun WideChartRow(first: @Composable () -> Unit, second: (@Composable () -> Unit)? = null) {
    Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
    ) {
        ChartSectionSurface(modifier = Modifier.weight(1f), content = first)
        if (second != null) {
            ChartSectionSurface(modifier = Modifier.weight(1f), content = second)
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun TimeRangeSelector(
        selectedHours: Int,
        onHoursChanged: (Int) -> Unit,
        showRealtime: Boolean = false
) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showRealtime) {
            FilterChip(
                    selected = selectedHours == 0,
                    onClick = soundClick { onHoursChanged(0) },
                    label = {
                        Text(
                                text = stringResource(R.string.node_detail_realtime),
                                style = MaterialTheme.typography.labelSmall
                        )
                    }
            )
        }
        listOf(1, 6, 24).forEach { hours ->
            FilterChip(
                    selected = selectedHours == hours,
                    onClick = soundClick { onHoursChanged(hours) },
                    label = {
                        Text(text = "${hours}h", style = MaterialTheme.typography.labelSmall)
                    }
            )
        }
    }
}

@Composable
internal fun LoadingContent(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                    text = stringResource(R.string.node_detail_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun ErrorContent(error: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
        ) {
            Icon(
                    imageVector = Icons.Default.ErrorOutline,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedButton(onClick = soundClick { onRetry() }) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.action_retry))
            }
        }
    }
}
