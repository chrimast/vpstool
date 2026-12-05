package com.sekusarisu.yanami.ui.screen.nodedetail

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.domain.model.Node
import com.sekusarisu.yanami.domain.model.TrafficLimitUsage
import com.sekusarisu.yanami.domain.model.calculateTrafficLimitUsage
import com.sekusarisu.yanami.ui.screen.nodelist.formatBytes
import com.sekusarisu.yanami.ui.screen.nodelist.formatUptime
import com.sekusarisu.yanami.ui.screen.rememberAdaptiveLayoutInfo
import com.sekusarisu.yanami.ui.traffic.formatTrafficLimitDetail
import com.sekusarisu.yanami.ui.traffic.formatTrafficLimitTypeLabel

@Composable
internal fun ServerInfoCard(node: Node) {
    val adaptiveInfo = rememberAdaptiveLayoutInfo()
    val trafficLimitUsage = node.calculateTrafficLimitUsage()
    Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = node.region, style = MaterialTheme.typography.headlineMedium)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                        text = node.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(8.dp))
                StatusChip(node.isOnline)
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
            Spacer(modifier = Modifier.height(12.dp))

            if (adaptiveInfo.isTabletLandscape) {
                Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        PlatformInfo(node)
                        CpuInfo(node)
                        ActivityInfo(node, loadFirst = true)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        ResourceBars(node, trafficLimitUsage, 10.dp)
                    }
                }
            } else {
                PlatformInfo(node)
                InfoDivider()
                CpuInfo(node)
                ResourceBars(node, trafficLimitUsage, 6.dp)
                InfoDivider()
                ActivityInfo(node)
            }
        }
    }
}

@Composable
private fun PlatformInfo(node: Node) {
    if (node.os.isNotBlank()) InfoRow(stringResource(R.string.node_detail_os), node.os)
    if (node.kernelVersion.isNotBlank()) InfoRow(stringResource(R.string.node_detail_kernel), node.kernelVersion)
    if (node.arch.isNotBlank()) {
        val platform = listOf(node.virtualization, node.arch).filter(String::isNotBlank).joinToString(" / ")
        InfoRow(stringResource(R.string.node_detail_platform), platform)
    }
}

@Composable
private fun CpuInfo(node: Node) {
    val cores = if (node.cpuCores >= 0) "${node.cpuCores} ${stringResource(R.string.node_detail_cores)}" else ""
    val cpu = when {
        node.cpuName.isBlank() -> cores
        cores.isBlank() -> node.cpuName
        else -> "${node.cpuName} ($cores)"
    }
    if (cpu.isNotBlank()) InfoRow(stringResource(R.string.node_detail_cpu), cpu)
}

@Composable
private fun ActivityInfo(node: Node, loadFirst: Boolean = false) {
    val load = if (node.load1 >= 0 && node.load5 >= 0 && node.load15 >= 0) {
        "%.2f / %.2f / %.2f".format(node.load1, node.load5, node.load15)
    } else null
    if (loadFirst && load != null) InfoRow(stringResource(R.string.node_detail_load), load)
    if (node.netTotalUp >= 0 || node.netTotalDown >= 0) {
        val up = node.netTotalUp.takeIf { it >= 0 }?.let(::formatBytes) ?: "—"
        val down = node.netTotalDown.takeIf { it >= 0 }?.let(::formatBytes) ?: "—"
        InfoRow(stringResource(R.string.node_detail_net_traffic), "↑ $up  ↓ $down")
    }
    if (!loadFirst && load != null) InfoRow(stringResource(R.string.node_detail_load), load)
    if (node.uptime >= 0) InfoRow(stringResource(R.string.node_detail_uptime), formatUptime(node.uptime))
}

@Composable
private fun ResourceBars(node: Node, limit: TrafficLimitUsage?, spacing: Dp) {
    Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
        if (node.cpuUsage >= 0) {
            UsageBar(stringResource(R.string.node_detail_cpu_usage), node.cpuUsage, "%.1f%%".format(node.cpuUsage))
        }
        CapacityBar(stringResource(R.string.node_detail_ram), node.memUsed, node.memTotal)
        if (node.swapTotal > 0) CapacityBar("Swap", node.swapUsed, node.swapTotal)
        CapacityBar(stringResource(R.string.node_detail_disk), node.diskUsed, node.diskTotal)
        if (limit != null) {
            UsageBar(
                    label = "${stringResource(R.string.node_detail_traffic_limit)} · ${formatTrafficLimitTypeLabel(limit.type)}",
                    percent = limit.usagePercent,
                    detail = formatTrafficLimitDetail(limit)
            )
        }
    }
}

@Composable
private fun CapacityBar(label: String, used: Long, total: Long) {
    if (used < 0 || total < 0) return
    val percent = if (total > 0) used.toDouble() / total * 100 else 0.0
    UsageBar(label, percent, "${formatBytes(used)} / ${formatBytes(total)}")
}

@Composable
private fun InfoDivider() {
    Spacer(modifier = Modifier.height(8.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
    Spacer(modifier = Modifier.height(8.dp))
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(0.35f)
        )
        Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(0.65f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End
        )
    }
}

@Composable
internal fun UsageBar(label: String, percent: Double, detail: String) {
    val animatedProgress by animateFloatAsState(
            targetValue = (percent / 100).toFloat().coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 600),
            label = "progress"
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = getUsageColor(percent),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
    }
}

@Composable
private fun StatusChip(isOnline: Boolean) {
    Surface(
            shape = RoundedCornerShape(12.dp),
            color =
                    if (isOnline) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.errorContainer
    ) {
        Text(
                text =
                        if (isOnline) stringResource(R.string.node_status_online)
                        else stringResource(R.string.node_status_offline),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color =
                        if (isOnline) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun getUsageColor(percent: Double): Color = when {
    percent < 60 -> MaterialTheme.colorScheme.primary
    percent < 85 -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.error
}
