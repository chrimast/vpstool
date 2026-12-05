package com.sekusarisu.yanami.data.remote

import android.os.SystemClock
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class PublicMonitorMetrics(
    val cpu: Double? = null,
    val memory: Double? = null,
    val disk: Double? = null,
    val ram: MonitorCapacity? = null,
    val storage: MonitorCapacity? = null,
    val swap: MonitorCapacity? = null,
    val netIn: Double? = null,
    val netOut: Double? = null,
    val received: Long? = null,
    val sent: Long? = null,
    val tcp: Int? = null,
    val udp: Int? = null,
    val processes: Int? = null
)

internal data class MonitorCapacity(val used: Long, val total: Long) {
    val percent: Double get() = used.toDouble() / total * 100
}

internal data class PublicMonitorNode(
    val id: String,
    val name: String,
    val region: String,
    val os: String,
    val online: Boolean,
    val metrics: PublicMonitorMetrics,
    val latency: Map<String, PublicLatencyRoute> = emptyMap(),
    val latencyHistoryEnabled: Boolean = false,
    val group: String = "",
    val cpuName: String = "",
    val cpuCores: Int? = null,
    val arch: String = "",
    val kernel: String = "",
    val gpu: String = "",
    val uptime: Long? = null,
    val load: List<Double> = emptyList(),
    val expiresOn: String? = null
)

internal enum class PublicProbeState { MISSING, TIMEOUT, VALUE }
internal data class PublicProbeValue(val state: PublicProbeState, val value: Double? = null)
internal data class PublicLatencyPoint(val time: Instant, val ping: PublicProbeValue, val loss: PublicProbeValue)
internal data class PublicLatencyRoute(
    val key: String,
    val label: String,
    val ping: PublicProbeValue,
    val loss: PublicProbeValue,
    val history: List<PublicLatencyPoint> = emptyList()
)
internal data class PublicMonitorSample(
    val time: Instant,
    val metrics: PublicMonitorMetrics,
    val latency: Map<String, PublicLatencyRoute> = emptyMap()
)

internal class PublicMonitorHttpException(val statusCode: Int) : IOException("HTTP $statusCode")
internal class PublicMonitorLoginException : IOException("Monitor returned an HTML login page; sign in or use the public API URL")

internal class PublicMonitorEdgeChallengeException : IOException("Cloudflare edge challenge")

internal class PublicMonitorVerificationException : IOException("Public monitor Turnstile verification required")

internal class PublicMonitorApi(
    private val get: suspend (Request) -> String,
    private val now: () -> Long,
    private val elapsedMillis: () -> Long
) {
    constructor(
        client: OkHttpClient = PublicMonitorTransport.defaultClient,
        elapsedMillis: () -> Long = SystemClock::elapsedRealtime
    ) : this(PublicMonitorTransport(client)::get, System::currentTimeMillis, elapsedMillis)

    internal constructor(get: suspend (HttpUrl) -> String, now: () -> Long = System::currentTimeMillis) :
        this({ request -> get(request.url) }, now, SystemClock::elapsedRealtime)

    private class Proof(val base: HttpUrl, val value: String, val issuedAt: Long)

    private val verification = Mutex()
    private var proof: Proof? = null

    suspend fun nodes(base: HttpUrl, verify: (suspend (MonitorTurnstile.Challenge) -> String)? = null): List<PublicMonitorNode> =
        withContext(Dispatchers.IO) {
            val data = read(base, "api/servers", verify).obj()
            val config = data["sysConfig"] as? JsonObject
            val historyEnabled = config?.get("show_three_net_details") == JsonPrimitive(true)
            val cutoff = now() - 300_000
            data.getValueOrFail("servers").array().map { entry ->
                val node = entry.obj()
                val updated = node["last_updated"]?.text()?.toLongOrNull() ?: 0L
                node.toNode(node.requiredText("id"), updated, cutoff, config).copy(
                    latency = node.latencyRoutes(config, historyEnabled),
                    latencyHistoryEnabled = historyEnabled
                )
            }
        }

    suspend fun history(base: HttpUrl, id: String, verify: (suspend (MonitorTurnstile.Challenge) -> String)? = null): List<PublicMonitorSample> =
        withContext(Dispatchers.IO) {
            val response = read(base, "api/history/all", verify) {
                addQueryParameter("id", id)
                addQueryParameter("hours", "1")
            }
            response.array().mapNotNull { entry ->
                val row = entry.obj()
                val time = row["timestamp"]?.text()?.toLongOrNull()?.takeIf { it > 0 }?.let(Instant::ofEpochMilli)
                time?.let { PublicMonitorSample(it, row.flatMetrics(), row.latencyRoutes()) }
            }.sortedBy { it.time }
        }

    private suspend fun read(
        base: HttpUrl,
        path: String,
        verify: (suspend (MonitorTurnstile.Challenge) -> String)?,
        query: HttpUrl.Builder.() -> Unit = {}
    ): JsonElement {
        require(base == parseBase(base.toString())) { "Expected a normalized HTTPS monitor base" }
        return withGlobalProof(base, verify) { token, _ ->
            val request = Request.Builder().url(base.endpoint(path, query)).apply {
                token?.let { header("X-Turnstile-Verified", it) }
            }.build()
            parse(get(request), detectHtml = true)
        }
    }

    suspend fun <T> withGlobalProof(
        base: HttpUrl,
        verify: (suspend (MonitorTurnstile.Challenge) -> String)?,
        minimumRemainingMillis: Long = 0L,
        block: suspend (token: String?, remainingMillis: Long?) -> T
    ): T {
        val current = verification.withLock {
            val cached = proof
            val maxAge = PROOF_TTL_MS - minimumRemainingMillis
            if (cached != null && cached.base == base && elapsedMillis() - cached.issuedAt in 0 until maxAge) {
                cached
            } else {
                proof = null
                verifyGlobal(base, verify)?.also { proof = it }
            }
        }
        return try {
            block(current?.value, current?.let { PROOF_TTL_MS - (elapsedMillis() - it.issuedAt) })
        } catch (e: PublicMonitorVerificationException) {
            verification.withLock { if (proof === current) proof = null }
            throw e
        }
    }

    private suspend fun verifyGlobal(
        base: HttpUrl,
        verify: (suspend (MonitorTurnstile.Challenge) -> String)?
    ): Proof? {
        val request = Request.Builder().url(base.endpoint("api/config"))
            .cacheControl(CacheControl.FORCE_NETWORK)
        val body = try {
            get(request.build())
        } catch (e: PublicMonitorHttpException) {
            if (e.statusCode in listOf(404, 405)) return null
            throw e
        }
        // Older installs can serve their frontend at unknown GET paths.
        if (body.trimStart().startsWith("<")) return null
        val config = parse(body).obj()
        if (config["turnstile_enabled"]?.text() != "true") return null
        if (verify == null || config.string("turnstile_site_key").isNullOrBlank()) {
            throw PublicMonitorVerificationException()
        }
        val token = verify(MonitorTurnstile.Challenge(base, MonitorTurnstile.Purpose.GLOBAL))
        if (!MonitorTurnstile.isToken(token)) throw PublicMonitorVerificationException()
        val issuedAt = elapsedMillis()
        val exchanged = parse(get(request.header("X-Turnstile-Token", token)
            .cacheControl(CacheControl.Builder().noCache().noStore().build()).build()), detectHtml = true) as? JsonObject
        val value = exchanged?.string("turnstile_verified")
        if (exchanged?.get("verified") != JsonPrimitive(true) || value == null || !MonitorTurnstile.isToken(value)) {
            throw PublicMonitorVerificationException()
        }
        return Proof(base, value, issuedAt)
    }

    companion object {
        private const val PROOF_TTL_MS = 3_600_000L

        fun parseBase(input: String): HttpUrl? {
            val url = input.trim().toHttpUrlOrNull() ?: return null
            val isAdminRoute = url.encodedPath.endsWith("/admin")
            if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null ||
                (url.fragment != null && !(isAdminRoute && url.fragment == "/admin"))
            ) return null
            val path = if (isAdminRoute) url.encodedPath.removeSuffix("admin") else url.encodedPath
            val normalized = url.newBuilder().encodedPath(path).fragment(null).build()
            return if (normalized.encodedPath.endsWith('/')) normalized else normalized.newBuilder().addPathSegment("").build()
        }
    }
}

private fun HttpUrl.endpoint(path: String, query: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
    resolve(path)!!.newBuilder().apply(query).build()

private fun parse(body: String, detectHtml: Boolean = false): JsonElement {
    if (detectHtml && body.trimStart().startsWith("<")) throw PublicMonitorLoginException()
    return try {
        Json.parseToJsonElement(body)
    } catch (e: SerializationException) {
        if (detectHtml && Regex("(?is)<html\\b|<title[^>]*>[^<]*(?:login|sign in|cloudflare monitor)").containsMatchIn(body)) {
            throw PublicMonitorLoginException()
        }
        throw IOException("Invalid monitor response", e)
    }
}

private fun invalidResponse(): Nothing = throw IOException("Invalid monitor response")
private fun JsonElement.obj(): JsonObject = this as? JsonObject ?: invalidResponse()
private fun JsonElement.array(): JsonArray = this as? JsonArray ?: invalidResponse()
private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.contentOrNull
private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.getValueOrFail(key: String): JsonElement = this[key] ?: invalidResponse()
private fun JsonObject.requiredText(key: String): String = this[key]?.text()?.takeIf { it.isNotBlank() } ?: invalidResponse()
private fun JsonObject.number(key: String): Double? = this[key]?.text()?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }

private fun JsonObject.nonNegativeLong(key: String): Long? {
    val text = this[key]?.text() ?: return null
    text.toLongOrNull()?.let { return it.takeIf { value -> value >= 0 } }
    // D1 REAL columns may encode byte counts with a decimal point.
    return number(key)?.takeIf { it < Long.MAX_VALUE.toDouble() }?.toLong()
}

private fun JsonObject.count(key: String): Int? =
    nonNegativeLong(key)?.takeIf { it <= Int.MAX_VALUE }?.toInt()

private fun JsonObject.capacity(prefix: String): MonitorCapacity? {
    val used = nonNegativeLong("${prefix}_used") ?: return null
    val total = nonNegativeLong("${prefix}_total")?.takeIf { it > 0 } ?: return null
    return MonitorCapacity(used, total)
}

private fun JsonObject.flatMetrics(): PublicMonitorMetrics {
    val ram = capacity("ram")
    val disk = capacity("disk")
    return PublicMonitorMetrics(
        cpu = number("cpu"),
        memory = ram?.percent,
        disk = disk?.percent,
        ram = ram,
        storage = disk,
        swap = capacity("swap"),
        netIn = number("net_in_speed"),
        netOut = number("net_out_speed"),
        received = nonNegativeLong("net_rx"),
        sent = nonNegativeLong("net_tx"),
        tcp = count("tcp_conn"),
        udp = count("udp_conn"),
        processes = count("processes")
    )
}

private fun JsonObject.toNode(id: String, updated: Long, cutoff: Long, config: JsonObject?): PublicMonitorNode {
    val bootTime = this["boot_time"]?.text()?.let { value ->
        value.toLongOrNull()?.let { if (it in 1..9_999_999_999) it * 1000 else it }
            ?: runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
    }
    val load = this["load_avg"]?.text()?.trim()?.split(Regex("\\s+"))
        ?.takeIf { it.size == 3 }
        ?.mapNotNull { it.toDoubleOrNull()?.takeIf { number -> number.isFinite() && number >= 0 } }
        ?.takeIf { it.size == 3 }.orEmpty()
    return PublicMonitorNode(
        id = id,
        name = this["name"]?.text()?.takeIf { it.isNotBlank() } ?: id,
        region = this["region"]?.text().orEmpty(),
        os = string("os").orEmpty(),
        online = updated > 0 && updated > cutoff,
        metrics = flatMetrics(),
        group = string("server_group").orEmpty(),
        cpuName = string("cpu_info").orEmpty(),
        cpuCores = count("cpu_cores")?.takeIf { it > 0 },
        arch = string("arch").orEmpty(),
        kernel = string("kernel_version").orEmpty(),
        gpu = string("gpu_info").orEmpty(),
        uptime = bootTime?.takeIf { it in 1..updated }?.let { (updated - it) / 1000 },
        load = load,
        expiresOn = string("expire_date")?.takeUnless { config?.get("show_expire") == JsonPrimitive(false) }
    )
}

private fun JsonObject?.probe(key: String, loss: Boolean = false): PublicProbeValue {
    val raw = this?.get(key)
    if (raw == JsonNull && !loss) return PublicProbeValue(PublicProbeState.TIMEOUT)
    val value = raw?.text()?.toDoubleOrNull()?.takeIf {
        it.isFinite() && (if (loss) it in 0.0..100.0 else it > 0)
    }
    return if (value == null) PublicProbeValue(PublicProbeState.MISSING)
        else PublicProbeValue(PublicProbeState.VALUE, value)
}

private val latencyLabels = mapOf(
    "ct" to "CT", "cu" to "CU", "cm" to "CM", "bd" to "BGP",
    "node_1" to "Node 1", "node_2" to "Node 2", "node_3" to "Node 3", "node_4" to "Node 4"
)

private fun JsonObject.latencyRoutes(
    config: JsonObject? = null,
    includeWindow: Boolean = false
): Map<String, PublicLatencyRoute> {
    fun window(field: String): Map<Long, JsonObject> =
        if (!includeWindow) emptyMap() else (this[field] as? JsonArray).orEmpty().mapNotNull { entry ->
            val row = entry as? JsonObject ?: return@mapNotNull null
            val ts = (row["ts"] ?: row["timestamp"])?.text()?.toLongOrNull()?.takeIf { it > 0 }
            ts?.let { it to row }
        }.toMap()
    val pingWindow = window("ping")
    val lossWindow = window("loss")
    val timestamps = (pingWindow.keys + lossWindow.keys).sorted()
    return latencyLabels.mapValues { (key, fallback) ->
        val labelKey = if (key.startsWith("node_")) "${key}_name" else "custom_${key}_name"
        val label = this[labelKey]?.text()?.takeIf { it.isNotBlank() }
            ?: config?.get(labelKey)?.text()?.takeIf { it.isNotBlank() }
            ?: fallback
        PublicLatencyRoute(
            key, label, probe("ping_$key"), probe("loss_$key", loss = true),
            timestamps.map { ts ->
                PublicLatencyPoint(Instant.ofEpochMilli(ts), pingWindow[ts].probe(key), lossWindow[ts].probe(key, loss = true))
            }
        )
    }
}

internal class PublicMonitorTransport(client: OkHttpClient) {
    private val http = client.newBuilder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    companion object {
        val defaultClient = OkHttpClient.Builder()
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    suspend fun get(request: Request): String = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { response ->
            if (response.header("cf-mitigated").equals("challenge", ignoreCase = true)) {
                throw PublicMonitorEdgeChallengeException()
            }
            if (!response.isSuccessful) {
                if (response.code == 403) {
                    val body = response.peekBody(4096).string()
                    val error = try {
                        (Json.parseToJsonElement(body) as? JsonObject)?.string("error")
                    } catch (_: SerializationException) {
                        null
                    }
                    if (error == "Turnstile verification failed" || error == "verificationFailed") throw PublicMonitorVerificationException()
                }
                throw PublicMonitorHttpException(response.code)
            }
            response.body.string()
        }
    }
}
