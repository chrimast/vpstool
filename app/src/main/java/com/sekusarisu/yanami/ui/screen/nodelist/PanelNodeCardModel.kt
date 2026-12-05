package com.sekusarisu.yanami.ui.screen.nodelist

import com.sekusarisu.yanami.data.remote.PublicMonitorNode

internal data class PanelNodeCardModel(
    val id: String,
    val name: String,
    val region: String,
    val os: String,
    val online: Boolean,
    val usage: List<PanelNodeUsage>
)

internal enum class PanelNodeMetric { CPU, MEMORY, DISK }

internal data class PanelNodeUsage(val metric: PanelNodeMetric, val percent: Double)

internal fun PublicMonitorNode.toPanelNodeCardModel() = PanelNodeCardModel(
    id = id,
    name = name,
    region = region,
    os = os,
    online = online,
    usage = buildList {
        metrics.cpu?.let { add(PanelNodeUsage(PanelNodeMetric.CPU, it)) }
        metrics.memory?.let { add(PanelNodeUsage(PanelNodeMetric.MEMORY, it)) }
        metrics.disk?.let { add(PanelNodeUsage(PanelNodeMetric.DISK, it)) }
    }
)