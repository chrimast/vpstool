package com.sekusarisu.yanami.data.remote

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal enum class MonitorSetting(
    val key: String,
    val appearance: Boolean = false,
    val choices: List<String> = emptyList(),
    val flag: Boolean = false
) {
    SITE_TITLE("site_title", appearance = true),
    DISPLAY_MODE("display_mode", true, listOf("ring", "bar", "table")),
    THEME("preferred_theme", true, listOf("auto", "light", "dark")),
    LANGUAGE("default_language", true, listOf("auto", "zh", "en")),
    SHOW_PRICE("show_price", flag = true),
    SHOW_EXPIRE("show_expire", flag = true),
    SHOW_TRAFFIC("show_tf", flag = true),
    SHOW_NETWORK("show_three_net_details", flag = true),
    WSS_REPORT("wss_report_enabled", flag = true),
    WS_TIMEOUT("frontend_ws_timeout_minutes"),
    HISTORY_POINTS("long_history_points", choices = listOf("60", "120", "180", "240")),
    TRAFFIC_ALERT("traffic_alert_threshold");

    fun accepts(value: String): Boolean = when {
        flag -> value in listOf("true", "false")
        choices.isNotEmpty() -> value in choices
        this == WS_TIMEOUT -> value.toIntOrNull() in 0..1440
        this == TRAFFIC_ALERT -> value.toIntOrNull() in 0..100
        else -> value.isNotBlank()
    }

    fun read(settings: JsonObject): String? {
        val value = (settings[key] as? JsonPrimitive)?.contentOrNull ?: return null
        if (!flag) return value
        return when (value) {
            "true", "1" -> "true"
            "false", "0" -> "false"
            else -> null
        }
    }
}

private suspend fun MonitorAdminApi.readSettings(): JsonObject =
    cf("get_settings")["settings"] as? JsonObject ?: throw MonitorAdminException()

internal suspend fun MonitorAdminApi.globalSettings(): Map<MonitorSetting, String> {
    val settings = readSettings()
    return MonitorSetting.entries.mapNotNull { field -> field.read(settings)?.let { field to it } }.toMap()
}

private val appearanceKeys = setOf(
    "site_title", "custom_bg", "custom_bg_mobile", "favicon", "custom_head", "custom_script",
    "csp_static", "csp_api", "display_mode", "preferred_theme", "default_language"
)

internal suspend fun MonitorAdminApi.saveGlobalSettings(
    original: Map<MonitorSetting, String>,
    edited: Map<MonitorSetting, String>
) {
    require(original.keys.containsAll(edited.keys))
    val changed = edited.filter { (field, value) -> original[field] != value }
    if (changed.isEmpty()) return
    require(changed.all { (field, value) -> field.accepts(value) })
    val appearance = if (changed.keys.any { it.appearance }) {
        // The backend replaces this block, so carry forward every appearance field from a fresh read.
        val fresh = readSettings()
        val theme = fresh["theme_options"] as? JsonObject ?: throw MonitorAdminException()
        if (appearanceKeys.any { (fresh[it] as? JsonPrimitive)?.isString != true }) throw MonitorAdminException()
        fresh.filterKeys { it in appearanceKeys } + ("appearance_options" to buildJsonObject {
            put("theme_options", theme)
        })
    } else emptyMap()
    val updates = changed.mapKeys { it.key.key }.mapValues { JsonPrimitive(it.value) }
    cf("save_settings", buildJsonObject { put("settings", JsonObject(appearance + updates)) })
}
