package com.sekusarisu.yanami.data.remote

import com.sekusarisu.yanami.domain.model.Node
import java.time.Instant

/** The shared Node stores primitives. Negative readings mark unavailable CF values. */
internal fun PublicMonitorNode.toPanelNode(): Node = Node(
    uuid = id,
    name = name,
    region = regionFlag(region),
    group = group,
    isOnline = online,
    cpuUsage = metrics.cpu ?: -1.0,
    memUsed = metrics.ram?.used ?: -1L,
    memTotal = metrics.ram?.total ?: -1L,
    swapUsed = metrics.swap?.used ?: -1L,
    swapTotal = metrics.swap?.total ?: -1L,
    diskUsed = metrics.storage?.used ?: -1L,
    diskTotal = metrics.storage?.total ?: -1L,
    netIn = metrics.netIn?.toLong() ?: -1L,
    netOut = metrics.netOut?.toLong() ?: -1L,
    netTotalUp = metrics.sent ?: -1L,
    netTotalDown = metrics.received ?: -1L,
    uptime = uptime ?: -1L,
    os = os,
    cpuName = cpuName,
    cpuCores = cpuCores ?: -1,
    weight = 0,
    load1 = load.getOrNull(0) ?: -1.0,
    load5 = load.getOrNull(1) ?: -1.0,
    load15 = load.getOrNull(2) ?: -1.0,
    process = metrics.processes ?: -1,
    connectionsTcp = metrics.tcp ?: -1,
    connectionsUdp = metrics.udp ?: -1,
    kernelVersion = kernel,
    arch = arch,
    gpuName = gpu,
    expiredAt = expiresOn
)

private fun regionFlag(region: String): String {
    val code = region.trim().uppercase()
    if (code.length != 2 || code.any { it !in 'A'..'Z' }) return region
    return buildString {
        code.forEach { appendCodePoint(0x1F1E6 + (it - 'A')) }
    }
}

internal data class CfPanelSample(
    val time: Instant,
    val cpu: Double?,
    val ramPercent: Double?,
    val netIn: Double?,
    val netOut: Double?,
    val tcp: Int?,
    val udp: Int?,
    val processes: Int?,
    val latency: Map<String, PublicLatencyRoute>
)

internal fun PublicMonitorSample.toPanelSample() = CfPanelSample(
    time = time,
    cpu = metrics.cpu,
    ramPercent = metrics.memory,
    netIn = metrics.netIn,
    netOut = metrics.netOut,
    tcp = metrics.tcp,
    udp = metrics.udp,
    processes = metrics.processes,
    latency = latency
)
