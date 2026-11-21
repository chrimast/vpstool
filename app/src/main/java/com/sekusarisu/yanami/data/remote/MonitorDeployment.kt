package com.sekusarisu.yanami.data.remote

import kotlinx.serialization.json.*

/** Session-only deployment material. Never persist or log this object. */
internal class MonitorDeployment(
    private val base: String, private val id: String, private val secret: String,
    private val config: MonitorServerConfig, private val preserved: JsonObject,
    private val pingDefaults: JsonObject
) {
    fun linuxCommand(): String {
        val params = linkedMapOf(
            "id" to id, "secret" to secret, "url" to "${base}update",
            "collect_interval" to config.collectInterval.toString(), "interval" to config.reportInterval.toString(),
            "connection_mode" to config.connectionMode, "ping_mode" to config.pingMode,
            "reset_day" to config.resetDay.toString(), "auto_update" to if (config.autoUpdate) "1" else "0"
        )
        if (config.networkInterface.isNotBlank()) params["interface"] = config.networkInterface
        for ((key, flag) in pingFields) {
            val value = preserved.text(key)
            if (value == "0") {
                params[flag] = ""
            } else {
                (value?.takeIf { it.isNotEmpty() } ?: pingDefaults.text(key))
                    ?.takeIf { it.isNotEmpty() }?.let { params[flag] = it }
            }
        }
        for (key in listOf("rx_correction", "tx_correction")) {
            preserved.text(key)?.takeIf { it.isNotEmpty() }?.let { params[key] = it }
        }
        return "curl -fsSL 'https://raw.githubusercontent.com/chrimast/cfm-agent/main/install.sh' | sudo sh -s -- install " +
            params.entries.joinToString(" ") { (key, value) -> "-$key=${quote(value)}" }
    }

    fun dockerCommand(): String = "docker run -d --name cf-probe --restart=unless-stopped --network=host " +
        "-v cf-probe-data:/data -e SERVER_ID=${quote(id)} -e SECRET=${quote(secret)} " +
        "-e WORKER_URL=${quote("${base}update")} ghcr.io/chrimast/cfm-agent:latest"

    override fun toString(): String = "MonitorDeployment(redacted)"
    private fun quote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"
    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        val pingFields = mapOf("custom_ct" to "ct", "custom_cu" to "cu", "custom_cm" to "cm", "custom_bd" to "bd",
            "node_1" to "node_1", "node_2" to "node_2", "node_3" to "node_3", "node_4" to "node_4")
    }
}
