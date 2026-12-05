package com.sekusarisu.yanami.data.remote

import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal class MonitorClient(
    val id: String,
    val name: String,
    val group: String,
    val hidden: Boolean,
    val online: Boolean,
    val terminalEnabled: Boolean,
    internal val cfSettings: JsonObject,
    internal val displayFields: JsonObject
)

/** CF-Monitor client actions. The edit endpoint replaces the entire editable row. */
internal class MonitorAdminApi(private val post: suspend (JsonObject) -> JsonObject) {
    suspend fun clients(): List<MonitorClient> {
        val rows = action("list", buildJsonObject { put("refresh", true) })["servers"] as? JsonArray ?: invalid()
        return rows.map { entry ->
            val row = entry as? JsonObject ?: invalid()
            val id = row.text("id")?.takeIf { it.isNotBlank() && it == it.trim() } ?: invalid()
            val settings = JsonObject(row.filterKeys { it in editFields } +
                ("region" to JsonPrimitive(row.text("region_override") ?: row.text("region").orEmpty())))
            MonitorClient(id, row.text("name").orEmpty(), row.text("server_group").orEmpty(),
                row.flag("is_hidden"), row.flag("is_online"), row.flag("terminal_enabled"), settings, JsonObject(row.filterKeys { it in displayKeys }))
        }
    }

    suspend fun add(config: MonitorServerConfig): String {
        require(config.isValid)
        return action("add", buildJsonObject {
            put("name", config.name.trim())
            put("server_group", config.group.trim())
            put("region", config.region.trim())
            put("interface", config.networkInterface)
        }).text("id")?.takeIf(String::isNotBlank) ?: invalid()
    }

    suspend fun edit(
        client: MonitorClient,
        config: MonitorServerConfig,
        billingAndTrafficChanges: JsonObject = JsonObject(emptyMap())
    ) {
        require(config.isValid)
        val original = MonitorServerConfig.from(client).fields()
        require(billingAndTrafficChanges.keys.all { it in billingAndTrafficKeys })
        val changes = config.fields().filter { (key, value) -> value != original[key] } + billingAndTrafficChanges
        if (changes.isEmpty()) return
        val latest = clients().firstOrNull { it.id == client.id }
            ?: throw PublicMonitorHttpException(404)
        // Merge only fields the user changed into the current row. Keep all other editable fields.
        val fields = latest.cfSettings + MonitorServerConfig.from(latest).fields() + changes
        action("edit", JsonObject(fields + ("id" to JsonPrimitive(client.id))))
    }

    suspend fun delete(client: MonitorClient) {
        delete(client.id)
    }

    suspend fun delete(id: String) {
        action("delete", buildJsonObject { put("id", id) })
    }

    suspend fun deploymentSecret(): String = action("get_settings", JsonObject(emptyMap()))
        .text("api_secret")?.takeIf { it.isNotBlank() } ?: invalid()

    suspend fun saveOrder(ids: List<String>) {
        action("save_order", buildJsonObject { put("orders", JsonArray(ids.map(::JsonPrimitive))) })
    }

    private suspend fun action(name: String, fields: JsonObject): JsonObject =
        post(JsonObject(fields + ("action" to JsonPrimitive(name)))).also {
            if (it["success"] != JsonPrimitive(true)) invalid()
        }

    private companion object {
        val displayKeys = setOf("region", "ip_v4", "ip_v6", "cpu_info", "cpu_cores", "os", "arch",
            "kernel_version", "gpu_info", "agent_version", "ram_total", "swap_total", "disk_total", "sort_order")
        val billingAndTrafficKeys = setOf("price", "billing_cycle", "auto_renewal", "currency", "expire_date", "traffic_limit", "traffic_calc_type")
        val editFields = setOf(
            "name", "server_group", "tags", "note", "price", "billing_cycle", "auto_renewal", "currency",
            "expire_date", "traffic_limit", "traffic_calc_type", "traffic_alert_percent", "interface", "reset_day",
            "collect_interval", "report_interval", "wss_report_interval", "connection_mode", "ping_mode",
            "auto_update", "custom_ct", "custom_cu", "custom_cm", "custom_bd", "node_1", "node_2", "node_3",
            "node_4", "rx_correction", "tx_correction", "offline_notify_disabled", "is_hidden"
        )
        fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
        fun JsonObject.flag(key: String) = text(key) in setOf("1", "true")
        fun invalid(): Nothing = throw IOException("Invalid CF-Monitor admin response")
    }
}
