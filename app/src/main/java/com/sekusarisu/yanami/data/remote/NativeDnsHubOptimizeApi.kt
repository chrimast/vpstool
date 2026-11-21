package com.sekusarisu.yanami.data.remote

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal val dnsHubCdnChoices = listOf("1" to "Cloudflare", "2" to "CloudFront", "3" to "Gcore", "4" to "EdgeOne")
internal val dnsHubIpChoices = listOf("v4" to "IPv4 (A)", "v6" to "IPv6 (AAAA)")

// Mirrors the Worker optimizer's provider line map. Provider metadata does not expose this capability.
internal val DnsHubAccount.supportsOptimize: Boolean
    get() = provider in setOf("aliyun", "dnspod", "huawei", "west", "dnsla", "namesilo", "cloudflare")

internal data class DnsHubOptimizeInput(
    val name: String = "@",
    val cdnType: String = "1",
    val ipType: String = "v4",
    val recordNum: String = "1",
    val ttl: String = "600"
) {
    val valid: Boolean get() = name.isNotBlank() && hasOptimizeChoices(cdnType, ipType) &&
        recordNum.trim().toIntOrNull() in 1..5 && (ttl.trim().toIntOrNull() ?: 0) > 0
}

internal data class DnsHubOptimizeResult(val added: Int, val changed: Int, val deleted: Int)

internal data class DnsHubOptimizeJob(
    val id: String,
    val accountId: String,
    val domain: DnsHubDomain,
    val input: DnsHubOptimizeInput,
    val intervalHours: Int,
    val enabled: Boolean,
    val lastRunAt: String,
    val lastCounts: DnsHubOptimizeResult?,
    val lastFailed: Boolean
)

private fun hasOptimizeChoices(cdnType: String, ipType: String) =
    dnsHubCdnChoices.any { it.first == cdnType } && dnsHubIpChoices.any { it.first == ipType }

internal class NativeDnsHubOptimizeApi(private val request: MonitorFeatureRequest) {
    private val root = "/api/dnshub/optimize"
    private fun jobPath(id: String) = "$root/jobs/${featureId(id)}"

    private suspend fun call(path: String, method: String = "GET", body: JsonObject? = null) =
        request(path, method, body).featureEnvelope()

    suspend fun preview(cdnType: String, ipType: String): Map<String, List<String>> {
        require(hasOptimizeChoices(cdnType, ipType))
        val data = call("$root/preview?cdnType=$cdnType&ipType=$ipType").featureObject()
        return buildMap {
            for ((group, rows) in data) {
                val ips = rows.featureList().map { it.featureRequired("ip") }
                if (ips.isNotEmpty()) put(group, ips)
            }
        }
    }

    suspend fun apply(account: DnsHubAccount, domain: DnsHubDomain, input: DnsHubOptimizeInput): DnsHubOptimizeResult =
        call("$root/apply", "POST", targetBody(account, domain, input)).featureObject().counts()

    suspend fun jobs(): List<DnsHubOptimizeJob> = call("$root/jobs").featureList().map { it.job() }

    suspend fun saveJob(
        account: DnsHubAccount, domain: DnsHubDomain, input: DnsHubOptimizeInput,
        intervalHours: Int, enabled: Boolean, existing: DnsHubOptimizeJob? = null
    ): DnsHubOptimizeJob {
        require(intervalHours in 1..168)
        // The current Worker PATCH keeps IPv6 when the existing job is IPv6, even if sent v4.
        require(existing?.input?.ipType != "v6" || input.ipType == "v6")
        val body = buildJsonObject {
            targetBody(account, domain, input).forEach { (key, value) -> put(key, value) }
            put("intervalHours", intervalHours)
            put("enabled", enabled)
        }
        return if (existing == null) call("$root/jobs", "POST", body).featureObject().job()
        else call(jobPath(existing.id), "PATCH", body).featureObject().job()
    }

    suspend fun setEnabled(id: String, enabled: Boolean): DnsHubOptimizeJob =
        call(jobPath(id), "PATCH", buildJsonObject { put("enabled", enabled) }).featureObject().job()

    suspend fun runJob(id: String): DnsHubOptimizeResult =
        call("${jobPath(id)}/run", "POST", buildJsonObject {}).featureObject()["result"].featureObject().counts()

    suspend fun deleteJob(id: String) { call(jobPath(id), "DELETE") }

    private fun targetBody(account: DnsHubAccount, domain: DnsHubDomain, input: DnsHubOptimizeInput): JsonObject {
        require(account.supportsOptimize && account.id.isNotBlank() && domain.name.isNotBlank() && input.valid)
        return buildJsonObject {
            put("accountId", account.id)
            put("domain", domain.name)
            put("domainId", domain.id)
            put("name", input.name.trim())
            put("cdnType", input.cdnType)
            put("ipType", input.ipType)
            put("recordNum", input.recordNum.trim().toInt())
            put("ttl", input.ttl.trim().toInt())
        }
    }

    private fun JsonObject.counts(): DnsHubOptimizeResult {
        fun count(key: String) = featureText(key)?.toIntOrNull()?.takeIf { it >= 0 } ?: featureInvalid()
        return DnsHubOptimizeResult(count("added"), count("changed"), count("deleted"))
    }

    private fun JsonObject.job(): DnsHubOptimizeJob {
        val status = featureText("lastResult").orEmpty()
        val counts = successResult.matchEntire(status)?.destructured?.let { (added, changed, deleted) ->
            DnsHubOptimizeResult(added.toIntOrNull() ?: featureInvalid(), changed.toIntOrNull() ?: featureInvalid(),
                deleted.toIntOrNull() ?: featureInvalid())
        }
        return DnsHubOptimizeJob(
            featureRequired("id"), featureRequired("accountId"),
            DnsHubDomain(featureRequired("domain"), featureText("domainId").orEmpty()),
            DnsHubOptimizeInput(featureRequired("name"), featureRequired("cdnType"), featureRequired("ipType"),
                featureRequired("recordNum"), featureRequired("ttl")),
            featureRequired("intervalHours").toIntOrNull() ?: featureInvalid(),
            when (get("enabled")) {
                JsonPrimitive(true) -> true
                JsonPrimitive(false) -> false
                else -> featureInvalid()
            },
            featureText("lastRunAt").orEmpty(), counts, status.startsWith("error ")
        )
    }

    private companion object {
        val successResult = Regex("ok added=([0-9]+) changed=([0-9]+) deleted=([0-9]+)")
    }
}
