package com.sekusarisu.yanami.data.remote

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class WafNode(val id: String, val name: String, val url: String, val online: Boolean, val status: String?)
internal data class WafDashboard(
    val enabled: Boolean?, val mode: String?, val requests: String?, val attacks: String?,
    val clientErrors: String?, val serverErrors: String?, val recent: List<WafEvent>
)
internal data class WafEvent(val time: String?, val ip: String?, val rule: String?, val blocked: Boolean?)
internal data class WafHistoryRow(val ip: String?, val count: Long, val rule: String?, val firstSeen: String?, val lastSeen: String?)
internal data class WafHistoryPage(val page: Int, val pages: Int, val rows: List<WafHistoryRow>)
internal data class WafGeoPolicy(val enabled: Boolean, val action: String, val countries: List<String>)

internal class NativeWafApi(private val request: MonitorFeatureRequest) {
    private val root = "/api/wafpanel/nodes"
    private fun nodePath(id: String) = "$root/${featureId(id)}"
    private val fail2ban = NativeWafFail2ban(::agent)

    suspend fun fail2banConfig(id: String) = fail2ban.config(id)
    suspend fun fail2banFilters(id: String) = fail2ban.filters(id)
    suspend fun fail2banJailStatus(id: String, jail: String) = fail2ban.jailStatus(id, jail)
    suspend fun applyFail2banPolicy(id: String, jail: String, previous: WafJailPolicy, next: WafJailPolicy) =
        fail2ban.applyPolicy(id, jail, previous, next)

    suspend fun nodes(): List<WafNode> = request("$root?probe=1", "GET", null).featureEnvelope().featureList().map {
        WafNode(it.featureRequired("id"), it.featureRequired("name"),
            it.featureText("url")?.let(::safeAgentUrl).orEmpty(),
            it["online"] == JsonPrimitive(true), it.featureText("status")?.takeIf { status -> status in nodeStatuses })
    }

    suspend fun saveNode(name: String, url: String, token: String, existing: WafNode? = null) {
        val safeUrl = requireNotNull(safeAgentUrl(url))
        require(name.isNotBlank() && (!requiresAgentToken(url, existing) || token.isNotBlank()))
        request(if (existing == null) root else nodePath(existing.id), if (existing == null) "POST" else "PATCH", buildJsonObject {
            put("name", name.trim())
            if (token.isNotBlank()) {
                put("url", safeUrl)
                put("token", token.trim())
            }
        }).featureEnvelope()
    }

    suspend fun deleteNode(id: String) { request(nodePath(id), "DELETE", null).featureEnvelope() }

    private suspend fun agent(id: String, endpoint: String, body: JsonObject? = null): JsonObject {
        val result = request("${nodePath(id)}/$endpoint", if (body == null) "GET" else "POST", body).featureObject()
        if (result["success"] == JsonPrimitive(false) || result["error"] == JsonPrimitive(true) ||
            result.featureText("detail") != null || result.featureText("raw") != null ||
            (body != null && (result["ok"] == JsonPrimitive(false) || result["reloaded"] == JsonPrimitive(false) ||
                (result["ok"] != JsonPrimitive(true) && result["reloaded"] != JsonPrimitive(true))))) featureInvalid()
        return result
    }

    suspend fun dashboard(id: String): WafDashboard {
        val data = agent(id, "dashboard")
        val stat = data["waf_stat"].featureList().firstOrNull()
        return WafDashboard(
            enabled = data.state("waf_state"), mode = data.featureText("waf_mode"),
            requests = stat?.featureText("req_count"), attacks = stat?.featureText("attack_count"),
            clientErrors = stat?.featureText("count4xx"), serverErrors = stat?.featureText("count5xx"),
            recent = data["recent"].featureList().map {
                WafEvent(it.featureText("localtime"), it.featureText("ip"), it.featureText("rule"),
                    when (it.featureText("is_block")) { "1", "true" -> true; "0", "false" -> false; else -> null })
            }
        )
    }

    suspend fun history(id: String, page: Int): WafHistoryPage {
        require(page > 0)
        val limit = 20
        val data = agent(id, "logs_history?page=$page&limit=$limit")
        val actualPage = (data["page"] as? JsonPrimitive)?.intOrNull ?: featureInvalid()
        val pages = (data["pages"] as? JsonPrimitive)?.intOrNull ?: featureInvalid()
        val actualLimit = (data["limit"] as? JsonPrimitive)?.intOrNull ?: featureInvalid()
        val total = (data["total"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 } ?: featureInvalid()
        val expectedPages = if (total == 0L) 1L else (total - 1) / limit + 1
        if (actualLimit != limit || pages.toLong() != expectedPages || actualPage != page.coerceAtMost(pages)) {
            featureInvalid()
        }
        val rows = data["data"].featureList()
        val expectedSize = (total - (actualPage - 1L) * limit).coerceIn(0L, limit.toLong())
        if (rows.size.toLong() != expectedSize) featureInvalid()
        return WafHistoryPage(actualPage, pages, rows.map { row ->
            val count = (row["count"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 } ?: featureInvalid()
            WafHistoryRow(row.featureText("ip"), count, row.featureText("rule"),
                row.featureText("first_seen"), row.featureText("last_seen"))
        })
    }

    suspend fun rules(id: String): Map<String, Boolean> {
        val data = agent(id, "rules")
        return ruleKeys.mapNotNull { key -> (data[key] as? JsonObject)?.state("state")?.let { key to it } }.toMap()
    }

    suspend fun toggleRule(id: String, rule: String, enabled: Boolean) {
        require(rule in ruleKeys)
        agent(id, "rule_toggle", buildJsonObject { put("rule", rule); put("state", stateValue(enabled)) })
    }

    suspend fun geo(id: String): WafGeoPolicy? {
        val data = agent(id, "geo_config")
        if (data.isEmpty()) return null
        val enabled = data.state("state") ?: featureInvalid()
        val action = data.featureRequired("action").takeIf { it in geoActions } ?: featureInvalid()
        val countries = (data["rules"] as? JsonArray ?: featureInvalid()).map {
            (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: featureInvalid()
        }
        return WafGeoPolicy(enabled, action, countries)
    }

    suspend fun saveGeo(id: String, policy: WafGeoPolicy) {
        require(policy.action in geoActions && policy.countries.all { it.matches(Regex("[A-Z]{2}")) })
        agent(id, "geo_config", buildJsonObject {
            put("state", stateValue(policy.enabled))
            put("action", policy.action)
            put("rules", JsonArray(policy.countries.map(::JsonPrimitive)))
        })
    }

    suspend fun reload(id: String) { agent(id, "reload", buildJsonObject {}) }

    companion object {
        val ruleKeys = listOf("waf", "xss", "sql", "cc", "urlcc", "attackCount", "notFoundCount", "bot", "geoRestrict", "strict")
        private val geoActions = setOf("allow", "deny")
        private val nodeStatuses = setOf("ok", "auth", "offline", "error", "unknown")

        fun requiresAgentToken(url: String, existing: WafNode?): Boolean =
            existing == null || safeAgentUrl(url) != safeAgentUrl(existing.url)

        fun safeAgentUrl(value: String): String? = value.trim().toHttpUrlOrNull()?.takeIf {
            it.username.isEmpty() && it.password.isEmpty() && it.encodedQuery == null && it.fragment == null
        }?.toString()?.trimEnd('/')

        private fun JsonObject.state(key: String) = when (featureText(key)) { "on" -> true; "off" -> false; else -> null }
        private fun stateValue(enabled: Boolean) = if (enabled) "on" else "off"
    }
}
