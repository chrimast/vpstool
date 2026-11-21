package com.sekusarisu.yanami.data.remote

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocketListener
import okhttp3.RequestBody.Companion.toRequestBody

internal class MonitorAdminException(
    val status: Int? = null,
    val reason: Reason? = null,
    cause: IOException? = null
) : IOException(if (status == null) "Invalid monitor admin response" else "HTTP $status", cause) {
    enum class Reason { TWO_FACTOR, TURNSTILE, EDGE_CHALLENGE, HTML_CHALLENGE, CLIENT_LIST }
}

internal class MonitorClient(
    val id: String,
    val name: String,
    val group: String,
    val hidden: Boolean,
    internal val cfSettings: JsonObject
)

/** CF-Monitor 公开面板的管理 API（action-dispatch 风格，`admin/api` 端点）。 */
internal class MonitorAdminApi(endpoint: String, interceptor: Interceptor? = null) {
    private val base = requireNotNull(parseBase(endpoint))
    private val http = interceptor?.let { transport.newBuilder().addInterceptor(it).build() } ?: transport
    private var token: String? = null
    private var turnstileVerified: String? = null
    val signedIn: Boolean get() = token != null

    suspend fun signIn(
        username: String, password: String,
        verify: (suspend (MonitorTurnstile.Challenge) -> String)? = null
    ): List<MonitorClient> {
        clear()
        var verified = false
        try {
            val config = if (verify != null) turnstileConfig() else null
            val global = config?.text("turnstile_enabled") == "true"
            val loginProof = if (verify != null && (global || config?.text("turnstile_login_enabled") == "true")) {
                if (config.text("turnstile_site_key").isNullOrBlank()) throw MonitorTurnstile.rejected()
                verify(MonitorTurnstile.Challenge(base, MonitorTurnstile.Purpose.LOGIN))
                    .takeIf(MonitorTurnstile::isToken) ?: throw MonitorTurnstile.rejected()
            } else null
            token = loginToken(username, password, loginProof)
            if (global && verify != null) {
                val proof = verify(MonitorTurnstile.Challenge(base, MonitorTurnstile.Purpose.GLOBAL))
                if (!MonitorTurnstile.isToken(proof) || proof == loginProof) throw MonitorTurnstile.rejected()
                val exchanged = turnstileConfig(proof)
                turnstileVerified = exchanged.text("turnstile_verified")
                    ?.takeIf { exchanged["verified"] == JsonPrimitive(true) && MonitorTurnstile.isToken(it) }
                    ?: throw MonitorTurnstile.rejected()
            }
            val result = try {
                clients()
            } catch (e: IOException) {
                val failure = e as? MonitorAdminException
                val reason = when (failure?.reason) {
                    MonitorAdminException.Reason.TURNSTILE -> MonitorAdminException.Reason.TURNSTILE
                    MonitorAdminException.Reason.EDGE_CHALLENGE -> MonitorAdminException.Reason.EDGE_CHALLENGE
                    else -> MonitorAdminException.Reason.CLIENT_LIST
                }
                throw MonitorAdminException(failure?.status, reason, e)
            }
            verified = true
            return result
        } finally {
            if (!verified) clear()
        }
    }

    private suspend fun turnstileConfig(proof: String? = null): JsonObject =
        request("api/config", anonymous = true, turnstileToken = proof).body as? JsonObject ?: invalid()

    private suspend fun loginToken(username: String, password: String, proof: String? = null): String {
        val data = buildJsonObject {
            put("action", "login")
            put("username", username)
            put("password", password)
        }
        return checkSuccess(request("admin/api", data, login = true, turnstileToken = proof).body).text("token")
            ?.takeIf { it.isNotBlank() && it.all { c -> c in '!'..'~' } } ?: invalid()
    }

    internal suspend fun accountStatus(): MonitorAccountStatus = MonitorAccountStatus.from(cf("get_settings"))

    internal suspend fun changeAccountSecurity(
        baseline: MonitorAccountStatus, currentUsername: String, currentPassword: String, change: MonitorAccountChange,
        verify: (suspend (MonitorTurnstile.Challenge) -> String)? = null
    ) {
        require(currentUsername.isNotBlank() && currentPassword.isNotEmpty())
        val fresh = accountStatus()
        if (baseline != fresh) throw MonitorAccountStaleException()
        val needsProof = fresh.turnstile != MonitorTurnstileMode.OFF
        if (needsProof && verify == null) throw MonitorTurnstile.rejected(403)
        val patch = change.patch(fresh, currentUsername)
        val proof = if (needsProof && verify != null) {
            val verified = try {
                verify(MonitorTurnstile.Challenge(base, MonitorTurnstile.Purpose.LOGIN))
                    .takeIf(MonitorTurnstile::isToken) ?: throw MonitorTurnstile.rejected()
            } catch (e: IOException) {
                throw MonitorAccountReauthException(e)
            }
            // The user can spend several minutes in the widget.
            if (fresh != accountStatus()) throw MonitorAccountStaleException()
            verified
        } else null
        try {
            loginToken(currentUsername, currentPassword, proof)
        } catch (e: IOException) {
            throw MonitorAccountReauthException(e)
        }
        try {
            cf("save_settings", buildJsonObject { put("settings", patch) })
        } finally {
            // These writes can succeed even if the connection drops before the reply.
            if (change != MonitorAccountChange.MakePrivate) clear()
        }
    }

    suspend fun clients(): List<MonitorClient> {
        val body = cf("list")["servers"]
        return (body as? JsonArray ?: invalid()).map { entry ->
            val row = entry as? JsonObject ?: invalid()
            val id = row.text("id")?.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: invalid()
            val hidden = row.text("is_hidden") in setOf("true", "1")
            val settings = JsonObject(
                row.filterKeys { it in cfEditFields } +
                    ("region" to JsonPrimitive(row.text("region_override") ?: row.text("region").orEmpty()))
            )
            MonitorClient(id, row.text("name").orEmpty(), row.text("server_group").orEmpty(), hidden, settings)
        }
    }

    suspend fun add(config: MonitorServerConfig): String {
        require(config.isValid)
        return cf("add", buildJsonObject {
            put("name", config.name.trim()); put("server_group", config.group.trim())
            put("region", config.region.trim()); put("interface", config.networkInterface)
        }).text("id")?.takeIf { it.isNotBlank() } ?: invalid()
    }

    suspend fun edit(client: MonitorClient, config: MonitorServerConfig) {
        require(config.isValid)
        val fresh = clients().firstOrNull { it.id == client.id } ?: invalid()
        val baseline = MonitorServerConfig.from(client).fields()
        val changed = config.fields().filter { (key, value) -> baseline[key] != value }
        cf("edit", JsonObject(fresh.cfSettings + MonitorServerConfig.from(fresh).fields() + changed +
            ("id" to JsonPrimitive(client.id))))
    }

    suspend fun saveOrder(ids: List<String>) {
        require(ids.isNotEmpty() && ids.distinct().size == ids.size)
        cf("save_order", buildJsonObject { put("orders", JsonArray(ids.map(::JsonPrimitive))) })
    }

    suspend fun deployment(client: MonitorClient): MonitorDeployment {
        val fresh = clients().firstOrNull { it.id == client.id } ?: invalid()
        val reply = cf("get_settings")
        val secret = reply.text("api_secret")?.takeIf { it.isNotBlank() } ?: invalid()
        val settings = reply["settings"] as? JsonObject ?: invalid()
        val enabled = settings.text("wss_report_enabled") in listOf("true", "1")
        val config = MonitorServerConfig.from(fresh)
        return MonitorDeployment(base.toString(), client.id, secret,
            if (enabled) config else config.copy(connectionMode = "http"), fresh.cfSettings,
            JsonObject(settings.filterKeys { it in MonitorDeployment.pingFields }))
    }

    suspend fun delete(client: MonitorClient) {
        cf("delete", buildJsonObject { put("id", client.id) })
    }

    suspend fun deleteBatch(ids: Set<String>) {
        require(ids.isNotEmpty())
        cf("batch_delete", buildJsonObject { put("ids", JsonArray(ids.map { JsonPrimitive(it) })) })
    }

    suspend fun signOut() {
        try {
            if (!signedIn) return
            cf("logout")
        } finally {
            clear()
        }
    }

    private fun clear() {
        token = null
        turnstileVerified = null
    }

    internal suspend fun cf(action: String, body: JsonObject = JsonObject(emptyMap())): JsonObject =
        checkSuccess(request("admin/api", JsonObject(body + ("action" to JsonPrimitive(action)))).body)

    internal suspend fun databaseOperation(operation: MonitorDatabaseOperation): JsonObject =
        checkSuccess(request(operation.path, JsonObject(emptyMap())).body)

    internal suspend fun featureRequest(path: String, method: String, body: JsonElement?): JsonElement {
        require(path.startsWith("/api/dnshub/") || path.startsWith("/api/wafpanel/"))
        val relative = path.removePrefix("/")
        val url = requireNotNull(base.resolve(relative))
        require(url.scheme == base.scheme && url.host == base.host && url.port == base.port &&
            (url.encodedPath.startsWith(base.encodedPath + "api/dnshub/") ||
                url.encodedPath.startsWith(base.encodedPath + "api/wafpanel/")))
        require(method in setOf("GET", "POST", "PATCH", "DELETE"))
        return request(relative, body, method = method, clearOnDenial = false).body ?: invalid()
    }

    internal fun checkCanEnableTerminal() = MonitorTerminal.requireTimeForEnable(token ?: throw MonitorAdminException(401))

    internal suspend fun setTerminalEnabled(nodeId: String, enabled: Boolean) {
        MonitorTerminal.toggle(nodeId, enabled) { body ->
            checkSuccess(request("admin/api/terminal", body, timeoutMillis = 15_000).body)
        }
    }

    internal fun connectTerminal(nodeId: String, listener: WebSocketListener): MonitorTerminal.Connection =
        MonitorTerminal.connect(base, nodeId, token ?: throw MonitorAdminException(401), listener)

    private fun checkSuccess(element: JsonElement?): JsonObject {
        val body = element as? JsonObject ?: invalid()
        return body.takeIf { it["success"] == JsonPrimitive(true) } ?: invalid()
    }

    private data class Reply(val body: JsonElement?)

    private suspend fun request(
        path: String, body: JsonElement? = null, login: Boolean = false,
        method: String = if (body == null) "GET" else "POST", clearOnDenial: Boolean = true,
        anonymous: Boolean = login, turnstileToken: String? = null, timeoutMillis: Long? = null
    ): Reply {
        val url = base.resolve(path)!!
        val request = Request.Builder().url(url).header("Accept", "application/json")
        turnstileToken?.let { request.header("X-Turnstile-Token", it) }
        if (!anonymous) {
            val bearer = token
            if (bearer != null) {
                request.header("Authorization", "Bearer $bearer")
            } else {
                clear()
                throw MonitorAdminException(401)
            }
            if (path != "admin/api") turnstileVerified?.let { request.header("X-Turnstile-Verified", it) }
        }
        request.method(method, body?.toString()?.toRequestBody(jsonType))
        return withContext(Dispatchers.IO) {
            val call = http.newCall(request.build())
            timeoutMillis?.let { call.timeout().timeout(it, java.util.concurrent.TimeUnit.MILLISECONDS) }
            call.execute().use { response ->
                if (response.header("cf-mitigated").equals("challenge", ignoreCase = true)) {
                    throw MonitorAdminException(response.code, MonitorAdminException.Reason.EDGE_CHALLENGE)
                }
                val raw = response.body.string()
                val contentType = response.header("Content-Type").orEmpty()
                if (anonymous && (
                    contentType.contains("text/html", ignoreCase = true) ||
                        contentType.contains("text/plain", ignoreCase = true) ||
                        raw.trimStart().startsWith("<!doctype html", ignoreCase = true) ||
                        raw.trimStart().startsWith("<html", ignoreCase = true)
                    )
                ) {
                    throw MonitorAdminException(reason = MonitorAdminException.Reason.HTML_CHALLENGE)
                }
                if (!response.isSuccessful) {
                    val error = if (response.code == 403) parse(raw) as? JsonObject else null
                    val reason = when {
                        login && error?.text("error") == "verificationFailed" ->
                            MonitorAdminException.Reason.TURNSTILE
                        error?.text("error") == "Turnstile verification failed" ->
                            MonitorAdminException.Reason.TURNSTILE
                        else -> null
                    }
                    if (!anonymous && clearOnDenial && response.code in listOf(401, 403)) clear()
                    throw MonitorAdminException(response.code, reason)
                }
                val parsed = parse(raw) ?: invalid()
                if (login && (parsed !is JsonObject || parsed["success"] != JsonPrimitive(true))) invalid()
                Reply(parsed)
            }
        }
    }

    companion object {
        fun parseBase(input: String): HttpUrl? {
            val url = input.trim().toHttpUrlOrNull() ?: return null
            val path = url.encodedPath.removeSuffix("/")
            if (!path.endsWith("/admin") || url.fragment !in listOf(null, "/admin", "admin")) {
                return PublicMonitorApi.parseBase(input)
            }
            val base = url.newBuilder().encodedPath(path.removeSuffix("/admin") + "/").fragment(null).build()
            return PublicMonitorApi.parseBase(base.toString())
        }

        private val jsonType = "application/json".toMediaType()
        private val transport = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
        private val cfEditFields = setOf(
            "tags", "note", "price", "billing_cycle", "auto_renewal", "currency", "expire_date", "traffic_limit",
            "traffic_calc_type", "traffic_alert_percent", "interface", "reset_day", "collect_interval", "report_interval",
            "wss_report_interval", "connection_mode", "ping_mode", "auto_update", "custom_ct", "custom_cu", "custom_cm",
            "custom_bd", "node_1", "node_2", "node_3", "node_4", "rx_correction", "tx_correction", "offline_notify_disabled"
        )
        private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
        private fun parse(raw: String): JsonElement? = try {
            Json.parseToJsonElement(raw)
        } catch (_: SerializationException) {
            null
        }
        private fun invalid(): Nothing = throw MonitorAdminException()
    }
}
