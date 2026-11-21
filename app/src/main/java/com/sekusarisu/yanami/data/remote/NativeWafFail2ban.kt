package com.sekusarisu.yanami.data.remote

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class WafJailPolicy(val enabled: Boolean, val maxRetry: Int, val findTime: Int, val banTime: Int) {
    val valid get() = maxRetry > 0 && findTime > 0 && banTime > 0
}

internal data class WafJail(val name: String, val filter: String, val policy: WafJailPolicy)
internal data class WafFail2banConfig(val mainAvailable: Boolean, val jails: List<WafJail>, val missingFilters: List<String>)
internal data class WafFilter(val name: String, val owner: String, val usedBy: List<String>)
internal data class WafJailRuntime(val running: Boolean, val currentlyBanned: Int, val totalBanned: Int, val bannedIps: List<String>)

internal class NativeWafFail2ban(private val agent: suspend (String, String, JsonObject?) -> JsonObject) {
    suspend fun config(id: String): WafFail2banConfig {
        val result = agent(id, "autoban_config", null)
        val config = result["config"].featureObject()
        return WafFail2banConfig(
            mainAvailable = result["status"].featureObject().bool("ok"),
            jails = listOf(config.jail("jail_name", "filter_name")) + config["jails"].featureList().map { it.jail("name", "filter") },
            missingFilters = result["missing_filters"].strings()
        )
    }

    suspend fun filters(id: String): List<WafFilter> = agent(id, "autoban_catalog", null)["filters"].featureList().map {
        WafFilter(it.featureRequired("name"), it.featureRequired("owner").takeIf { owner -> owner == "panel" || owner == "system" }
            ?: featureInvalid(), it["used_by"].strings())
    }

    suspend fun jailStatus(id: String, jail: String): WafJailRuntime {
        val result = agent(id, "autoban_jails/${featureId(jail)}/status", null)
        if (result.featureText("name") != jail) featureInvalid()
        val running = result.bool("running")
        if (running != result.bool("ok")) featureInvalid()
        return WafJailRuntime(running, result.count("currently_banned"), result.count("total_banned"), result["banned_ips"].strings())
    }

    suspend fun applyPolicy(id: String, jail: String, previous: WafJailPolicy, next: WafJailPolicy): WafFail2banConfig {
        require(next.valid && previous != next)
        val fresh = agent(id, "autoban_config", null)["config"].featureObject()
        val main = fresh.featureRequired("jail_name") == jail
        val additionalJails = fresh["jails"].featureList()
        val target = if (main) fresh else additionalJails.singleOrNull { it.featureText("name") == jail } ?: featureInvalid()
        if (target.policy() != previous) featureInvalid()
        val changed = JsonObject(target + buildJsonObject {
            put("enabled", next.enabled)
            put("maxretry", next.maxRetry)
            put("findtime", next.findTime)
            put("bantime", next.banTime)
        })
        // The Agent takes a full config, not a patch. Keep opaque settings out of UI state.
        val payload = if (main) changed else JsonObject(fresh + ("jails" to JsonArray(additionalJails.map {
            if (it === target) changed else it
        })))
        if (!agent(id, "autoban_validate", payload).bool("ok")) featureInvalid()
        if (!agent(id, "autoban_config", payload).bool("ok")) featureInvalid()
        val updated = config(id)
        if (updated.jails.singleOrNull { it.name == jail }?.policy != next) featureInvalid()
        return updated
    }

    private fun JsonObject.jail(nameKey: String, filterKey: String) = WafJail(featureRequired(nameKey), featureRequired(filterKey), policy())

    private fun JsonObject.policy() = WafJailPolicy(bool("enabled"), count("maxretry"), count("findtime"), count("bantime"))

    private fun JsonObject.bool(key: String): Boolean = when (get(key)) {
        JsonPrimitive(true) -> true
        JsonPrimitive(false) -> false
        else -> featureInvalid()
    }

    private fun JsonObject.count(key: String): Int = featureText(key)?.toIntOrNull()?.takeIf { it >= 0 } ?: featureInvalid()

    private fun JsonElement?.strings(): List<String> = (this as? JsonArray ?: featureInvalid()).map {
        (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: featureInvalid()
    }
}
