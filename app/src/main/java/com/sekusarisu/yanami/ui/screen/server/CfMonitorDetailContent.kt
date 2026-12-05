package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.PublicMonitorMetrics
import com.sekusarisu.yanami.data.remote.PublicMonitorNode
import com.sekusarisu.yanami.data.remote.PublicMonitorSample
import com.sekusarisu.yanami.ui.screen.AdaptiveContentPane
import com.sekusarisu.yanami.ui.screen.nodedetail.ChartCard
import com.sekusarisu.yanami.ui.screen.nodedetail.ChartSectionSurface
import com.sekusarisu.yanami.ui.screen.nodedetail.ErrorContent
import com.sekusarisu.yanami.ui.screen.nodedetail.LoadingContent
import com.sekusarisu.yanami.ui.screen.nodedetail.UsageBar
import com.sekusarisu.yanami.ui.screen.rememberAdaptiveLayoutInfo
import com.sekusarisu.yanami.ui.screen.server.CfDetailHistoryContent.Charts
import com.sekusarisu.yanami.ui.screen.server.CfDetailHistoryContent.ChartsWithWarning
import com.sekusarisu.yanami.ui.screen.server.CfDetailHistoryContent.Empty
import com.sekusarisu.yanami.ui.screen.server.CfDetailHistoryContent.Loading
import com.sekusarisu.yanami.ui.screen.server.CfDetailHistoryContent.Retry

internal enum class CfDetailMetric(val label: Int, val read: (PublicMonitorMetrics) -> Double?) {
    CPU(R.string.node_detail_cpu_usage, PublicMonitorMetrics::cpu),
    MEMORY(R.string.node_detail_ram, PublicMonitorMetrics::memory),
    DISK(R.string.node_detail_disk, PublicMonitorMetrics::disk)
}

internal data class CfDetailSeries(val metric: CfDetailMetric, val values: List<Double>, val times: List<String>)

internal fun cfMonitorDetailSeries(samples: List<PublicMonitorSample>): List<CfDetailSeries> {
    val ordered = samples.sortedBy { it.time }
    return CfDetailMetric.entries.mapNotNull { metric ->
        val points = ordered.mapNotNull { sample ->
            metric.read(sample.metrics)?.let { sample.time.toString() to it }
        }
        if (points.isEmpty()) return@mapNotNull null
        val (times, values) = points.unzip()
        CfDetailSeries(metric, values, times)
    }
}

internal enum class CfDetailHistoryContent { Loading, Empty, Retry, Charts, ChartsWithWarning }

internal fun cfMonitorDetailHistoryContent(
    series: List<CfDetailSeries>,
    isInitialLoading: Boolean,
    error: String?
): CfDetailHistoryContent = when {
    error != null -> if (series.isEmpty()) Retry else ChartsWithWarning
    isInitialLoading -> Loading
    series.isEmpty() -> Empty
    else -> Charts
}

/** Content for a detail page; the caller owns navigation and the one-hour history request. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CfMonitorDetailContent(
    node: PublicMonitorNode,
    history: List<PublicMonitorSample>?,
    isLoading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    chartAnimationEnabled: Boolean = true
) {
    val wide = rememberAdaptiveLayoutInfo().isTabletLandscape
    val series = remember(history) { cfMonitorDetailSeries(history.orEmpty()) }
    val historyContent = cfMonitorDetailHistoryContent(series, isLoading && history == null, error)
    AdaptiveContentPane(modifier = modifier, maxWidth = if (wide) 1440.dp else 920.dp) {
        PullToRefreshBox(
            isRefreshing = isLoading && history != null,
            onRefresh = { if (!isLoading) onRefresh() },
            modifier = Modifier.fillMaxSize()
        ) {
            key(node.id) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item { Spacer(Modifier.height(4.dp)) }
                    item { CfMonitorOverview(node) }
                    item { CfMonitorHistoryHeader() }
                    if (historyContent == ChartsWithWarning) {
                        item(key = "history-refresh-warning") {
                            Text(
                                text = stringResource(R.string.node_refresh_failed, checkNotNull(error)),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    when (historyContent) {
                        Retry -> item {
                            ChartSectionSurface {
                                ErrorContent(
                                    checkNotNull(error),
                                    onRetry,
                                    Modifier.fillMaxWidth().padding(vertical = 16.dp)
                                )
                            }
                        }
                        Loading -> item {
                            ChartSectionSurface { LoadingContent(Modifier.fillMaxWidth().height(200.dp)) }
                        }
                        Empty -> item {
                            ChartSectionSurface {
                                Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        stringResource(R.string.node_detail_no_records),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Charts, ChartsWithWarning -> series.chunked(if (wide) 2 else 1).forEach { row ->
                            item(key = row.first().metric.name) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    row.forEach { chart ->
                                        ChartSectionSurface(Modifier.weight(1f)) {
                                            ChartCard(
                                                title = stringResource(chart.metric.label),
                                                data = chart.values,
                                                times = chart.times,
                                                color = when (chart.metric) {
                                                    CfDetailMetric.CPU -> MaterialTheme.colorScheme.primary
                                                    CfDetailMetric.MEMORY -> MaterialTheme.colorScheme.tertiary
                                                    CfDetailMetric.DISK -> MaterialTheme.colorScheme.secondary
                                                },
                                                suffix = "%",
                                                chartAnimationEnabled = chartAnimationEnabled
                                            )
                                        }
                                    }
                                    if (wide && row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(4.dp)) }
                }
            }
        }
    }
}

@Composable
private fun CfMonitorOverview(node: PublicMonitorNode) {
    ChartSectionSurface {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (node.region.isNotBlank()) {
                    Text(node.region, style = MaterialTheme.typography.headlineMedium)
                }
                Text(
                    node.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val colors = MaterialTheme.colorScheme
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (node.online) colors.primaryContainer else colors.errorContainer,
                    contentColor = if (node.online) colors.onPrimaryContainer else colors.onErrorContainer
                ) {
                    Text(
                        stringResource(if (node.online) R.string.node_status_online else R.string.node_status_offline),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            val metrics = CfDetailMetric.entries.mapNotNull { metric -> metric.read(node.metrics)?.let { metric to it } }
            if (node.os.isNotBlank() || metrics.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
            }
            if (node.os.isNotBlank()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.node_detail_os), style = MaterialTheme.typography.bodySmall)
                    Text(node.os, style = MaterialTheme.typography.bodySmall)
                }
            }
            metrics.forEach { (metric, value) ->
                UsageBar(stringResource(metric.label), value, "%.1f%%".format(value))
            }
        }
    }
}

@Composable
private fun CfMonitorHistoryHeader() {
    // The CF endpoint has a fixed one-hour range, so do not expose Komari's range selector.
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        tonalElevation = 1.dp
    ) {
        Box(Modifier.heightIn(min = 60.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
            Text(
                stringResource(R.string.cf_monitor_history),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}