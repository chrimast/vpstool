package com.sekusarisu.yanami.data.remote

import java.io.IOException
import java.net.URLEncoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Returns the raw successful HTTP response, using the active CF-Monitor session. */
internal typealias MonitorFeatureRequest = suspend (path: String, method: String, body: JsonElement?) -> JsonElement

internal class MonitorFeatureProtocolException : IOException("Invalid or unsuccessful management response")
internal fun featureInvalid(): Nothing = throw MonitorFeatureProtocolException()
internal fun JsonElement?.featureObject(): JsonObject = this as? JsonObject ?: featureInvalid()
internal fun JsonElement?.featureList(): List<JsonObject> =
    (this as? JsonArray ?: featureInvalid()).map { it.featureObject() }
internal fun JsonObject.featureText(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.featureRequired(key: String): String = featureText(key)?.takeIf(String::isNotBlank) ?: featureInvalid()
internal fun JsonElement.featureEnvelope(): JsonElement? = featureObject().let {
    if (it["success"] != JsonPrimitive(true)) featureInvalid()
    it["data"]
}

internal fun featureQuery(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

// Restrict interpolated route IDs to the UUID/provider ID character set.
internal fun featureId(value: String): String {
    require(value != "." && value != ".." && value.matches(Regex("[A-Za-z0-9._~-]+")))
    return value
}

internal data class DnsHubAccount(val id: String, val name: String, val provider: String) {
    val supportsStatus get() = provider in setOf("cloudflare", "aliyun", "dnspod", "dnsla")
    val supportsAddDomain get() = provider in setOf("cloudflare", "aliyun")
    fun supportsType(type: String) = provider != "dnsla" || type.trim().uppercase() in setOf("A", "AAAA", "CNAME", "MX", "NS", "TXT")
}
internal data class DnsHubCredentialField(val id: String, val label: String, val secret: Boolean, val placeholder: String)
internal data class DnsHubProvider(val id: String, val name: String, val fields: List<DnsHubCredentialField>)
internal data class DnsHubDomain(val name: String, val id: String)
internal data class DnsHubLine(val id: String, val name: String)
internal data class DnsHubPage<T>(val rows: List<T>, val hasNext: Boolean)
internal data class DnsHubRecord(val id: String, val draft: DnsHubRecordDraft, val status: Boolean?)
internal data class DnsHubRecordDraft(
    val name: String = "",
    val type: String = "A",
    val value: String = "",
    val line: String = "0",
    val ttl: String = "600",
    val mx: String = "",
    val remark: String = ""
) {
    val valid: Boolean get() = name.isNotBlank() && type.trim().matches(Regex("[A-Za-z][A-Za-z0-9]*")) &&
        value.isNotBlank() && (ttl.trim().toIntOrNull() ?: 0) > 0 &&
        (mx.isBlank() || mx.trim().toIntOrNull() in 0..65535)
}

internal class NativeDnsHubApi(private val request: MonitorFeatureRequest) {
    private val root = "/api/dnshub"
    private fun accountPath(id: String) = "$root/accounts/${featureId(id)}"
    private fun domainQuery(domain: DnsHubDomain) = "domain=${featureQuery(domain.name)}&domainId=${featureQuery(domain.id)}"

    private suspend fun call(path: String, method: String = "GET", body: JsonObject? = null) =
        request(path, method, body).featureEnvelope()

    suspend fun accounts() = call("$root/accounts").featureList().map {
        DnsHubAccount(it.featureRequired("id"), it.featureRequired("name"), it.featureRequired("provider"))
    }

    suspend fun providers() = call("$root/providers").featureList().map { row ->
        DnsHubProvider(row.featureRequired("id"), row.featureRequired("name"), row["fields"].featureList().map {
            DnsHubCredentialField(it.featureRequired("id"), it.featureRequired("label"),
                it.featureText("type") == "password", it.featureText("placeholder").orEmpty())
        })
    }

    suspend fun saveAccount(name: String, provider: DnsHubProvider, credentials: Map<String, String>, id: String? = null) {
        require(name.isNotBlank())
        call(if (id == null) "$root/accounts" else accountPath(id), if (id == null) "POST" else "PATCH", buildJsonObject {
            put("name", name.trim())
            put("provider", provider.id)
            put("credentials", buildJsonObject {
                provider.fields.forEach { field ->
                    credentials[field.id]?.trim()?.takeIf(String::isNotEmpty)?.let { put(field.id, it) }
                }
            })
        })
    }

    suspend fun deleteAccount(id: String) { call(accountPath(id), "DELETE") }

    suspend fun domains(account: DnsHubAccount, page: Int, query: String = ""): DnsHubPage<DnsHubDomain> {
        require(page > 0)
        val filter = query.trim().takeIf(String::isNotEmpty)?.let { "&q=${featureQuery(it)}" }.orEmpty()
        return page(call("${accountPath(account.id)}/domains?page=$page$filter"), page, account.provider != "namesilo") {
            DnsHubDomain(it.featureRequired("Domain"), it.featureText("DomainId").orEmpty())
        }
    }

    suspend fun addDomain(account: DnsHubAccount, name: String) {
        require(account.supportsAddDomain && name.isNotBlank())
        call("${accountPath(account.id)}/domains", "POST", buildJsonObject { put("Domain", name.trim()) })
    }

    suspend fun lines(account: DnsHubAccount, domain: DnsHubDomain) =
        call("${accountPath(account.id)}/lines?${domainQuery(domain)}").featureList().map {
            DnsHubLine(it.featureRequired("id"), it.featureRequired("name"))
        }

    suspend fun records(account: DnsHubAccount, domain: DnsHubDomain, page: Int): DnsHubPage<DnsHubRecord> {
        require(page > 0)
        val path = "${accountPath(account.id)}/records?${domainQuery(domain)}&page=$page&pageSize=$pageSize"
        return page(call(path), page, account.provider !in setOf("namesilo", "dnsla", "west")) {
            DnsHubRecord(it.featureRequired("RecordId"), DnsHubRecordDraft(
                name = it.featureRequired("Name"), type = it.featureRequired("Type"), value = it.featureText("Value") ?: featureInvalid(),
                line = it.featureText("Line") ?: "0", ttl = it.featureRequired("TTL"),
                mx = it.featureText("MX").orEmpty(), remark = it.featureText("Remark").orEmpty()
            ), when (it.featureText("Status")) { "1" -> true; "0" -> false; else -> null })
        }
    }

    suspend fun saveRecord(account: DnsHubAccount, domain: DnsHubDomain, record: DnsHubRecordDraft, previous: DnsHubRecord? = null) {
        require(record.valid && account.supportsType(record.type))
        val id = previous?.id
        val name = record.name.trim()
        val providerName = if (account.provider == "cloudflare" && previous?.status == false) {
            if (name == "@") "__root___pause" else "${name}_pause"
        } else name
        val path = "${accountPath(account.id)}/records"
        call(if (id == null) path else "$path/${featureId(id)}", if (id == null) "POST" else "PATCH", buildJsonObject {
            put("domain", domain.name)
            put("domainId", domain.id)
            put("Name", providerName)
            put("Type", record.type.trim().uppercase())
            put("Value", record.value)
            put("Line", record.line)
            put("TTL", record.ttl.trim().toInt())
            put("MX", record.mx.trim().toIntOrNull())
            put("Remark", record.remark.takeIf { it.isNotEmpty() || previous?.draft?.remark?.isNotEmpty() == true })
        })
    }

    suspend fun setRecordStatus(account: DnsHubAccount, domain: DnsHubDomain, id: String, enabled: Boolean) {
        require(account.supportsStatus)
        call("${accountPath(account.id)}/records/${featureId(id)}", "PATCH", buildJsonObject {
            put("domain", domain.name)
            put("domainId", domain.id)
            put("Status", if (enabled) "1" else "0")
        })
    }

    suspend fun deleteRecord(account: DnsHubAccount, domain: DnsHubDomain, id: String) {
        call("${accountPath(account.id)}/records/${featureId(id)}?${domainQuery(domain)}", "DELETE")
    }

    private fun <T> page(data: JsonElement?, page: Int, supportsPaging: Boolean, map: (JsonObject) -> T): DnsHubPage<T> {
        val result = data.featureObject()
        val rows = result["list"].featureList().map(map)
        val total = result.featureText("total")?.toLongOrNull() ?: featureInvalid()
        return DnsHubPage(rows, supportsPaging && rows.isNotEmpty() && page.toLong() * pageSize < total)
    }

    private companion object { const val pageSize = 50 }
}
