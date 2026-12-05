package com.sekusarisu.yanami.data.remote

import kotlinx.serialization.json.*

/** Editable subset; billing, traffic corrections and ping targets survive fresh-row merges. */
internal data class MonitorServerConfig(
    val name: String = "", val group: String = "Default", val region: String = "",
    val tags: String = "", val note: String = "", val networkInterface: String = "",
    val hidden: Boolean = false, val offlineNotifyDisabled: Boolean = false,
    val collectInterval: Int = 0, val reportInterval: Int = 60, val wssReportInterval: Int = 2,
    val resetDay: Int = 1, val connectionMode: String = "auto", val pingMode: String = "tcp",
    val autoUpdate: Boolean = false
) {
    val isValid: Boolean get() = name.trim().length in 1..100 && note.length <= 500 &&
        collectInterval in listOf(0, 1, 2, 5, 10) && reportInterval in listOf(30, 60, 120, 180) &&
        wssReportInterval in 1..5 && resetDay in 0..31 && connectionMode in listOf("auto", "http") &&
        pingMode in listOf("icmp", "tcp") && (networkInterface.isBlank() ||
        networkInterface.split(',').all { it.trim().matches(Regex("[A-Za-z0-9_.:-]+")) })

    fun fields(): JsonObject = buildJsonObject {
        put("name", name.trim()); put("server_group", group.trim()); put("region", region.trim())
        put("tags", tags); put("note", note); put("interface", networkInterface)
        put("is_hidden", if (hidden) "1" else "0")
        put("offline_notify_disabled", if (offlineNotifyDisabled) "1" else "0")
        put("auto_update", if (autoUpdate) "1" else "0")
        put("collect_interval", collectInterval); put("report_interval", reportInterval)
        put("wss_report_interval", wssReportInterval); put("reset_day", resetDay)
        put("connection_mode", connectionMode); put("ping_mode", pingMode)
    }

    companion object {
        fun from(client: MonitorClient): MonitorServerConfig {
            val row = client.cfSettings
            fun text(key: String, default: String = "") = (row[key] as? JsonPrimitive)?.contentOrNull ?: default
            fun number(key: String, default: Int) = text(key).toIntOrNull() ?: default
            fun flag(key: String) = text(key) in listOf("1", "true")
            return MonitorServerConfig(client.name, client.group, text("region"), text("tags"), text("note"),
                text("interface"), client.hidden, flag("offline_notify_disabled"), number("collect_interval", 0),
                number("report_interval", 60), number("wss_report_interval", 2), number("reset_day", 1),
                if (text("connection_mode") == "http") "http" else "auto",
                if (text("ping_mode") == "icmp") "icmp" else "tcp", flag("auto_update"))
        }
    }
}
