package com.sekusarisu.yanami.data.remote

import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocketListener

/** One CF-Monitor endpoint and its in-memory login session. */
internal class CfMonitorApi(
    endpoint: String,
    internal val appPassword: String? = null,
    client: OkHttpClient = PublicMonitorTransport.defaultClient,
    elapsedMillis: () -> Long = SystemClock::elapsedRealtime
) {
    private val base = requireNotNull(parseBase(endpoint)) { "Expected an HTTPS CF-Monitor endpoint" }
    private val transport = PublicMonitorTransport(client)
    private class Session(val bearer: String? = null)
    private val session = AtomicReference(Session())
    private val monitor = PublicMonitorApi(::get, System::currentTimeMillis, elapsedMillis)

    init {
        require(appPassword == null || appPasswordPattern.matches(appPassword)) { "Invalid CF-Monitor app password format" }
    }

    val signedIn: Boolean get() = session.get().bearer != null

    fun clearSession() {
        session.set(Session())
    }

    suspend fun nodes(verify: (suspend (MonitorTurnstile.Challenge) -> String)? = null): List<PublicMonitorNode> =
        monitor.nodes(base, verify)

    suspend fun history(id: String, verify: (suspend (MonitorTurnstile.Challenge) -> String)? = null): List<PublicMonitorSample> =
        monitor.history(base, id, verify)

    suspend fun signIn(username: String, password: String, verify: (suspend (MonitorTurnstile.Challenge) -> String)? = null) {
        require(username.isNotBlank() && password.isNotEmpty()) { "Missing CF-Monitor credentials" }
        val pending = Session()
        session.set(pending)
        val config = loginConfig()
        val proof = if (config.text("turnstile_enabled") == "true" || config.text("turnstile_login_enabled") == "true") {
            if (verify == null || config.text("turnstile_site_key").isNullOrBlank()) {
                throw PublicMonitorVerificationException()
            }
            verify(MonitorTurnstile.Challenge(base, MonitorTurnstile.Purpose.LOGIN))
                .takeIf(MonitorTurnstile::isToken) ?: throw PublicMonitorVerificationException()
        } else null
        val body = buildJsonObject {
            put("action", "login")
            put("username", username)
            put("password", password)
        }
        val request = Request.Builder().url(base.resolve("admin/api")!!)
            .header("Accept", "application/json")
            .cacheControl(noStore)
            .apply { proof?.let { header("X-Turnstile-Token", it) } }
            .post(body.toString().toRequestBody(jsonType))
            .build()
        val reply = jsonObject(transport.get(request))
        val token = reply.text("token")?.takeIf(MonitorTurnstile::isToken)
        if (reply["success"] != JsonPrimitive(true) || token == null) {
            throw IOException("Invalid CF-Monitor login response")
        }
        session.compareAndSet(pending, Session(token))
    }

    val admin = MonitorAdminApi { body -> adminPost("admin/api", body, accountSession()) }

    suspend fun terminal(
        id: String,
        verify: suspend (MonitorTurnstile.Challenge) -> String
    ): TerminalAccess {
        val account = accountSession()
        val bearer = checkNotNull(account.bearer)
        return monitor.withGlobalProof(base, verify, minimumRemainingMillis = 90_000) { proof, remaining ->
            val proofDeadline = remaining?.let { System.currentTimeMillis() + it }
            TerminalAccess(
                readEnabled = { readTerminalEnabled(id, account) },
                checkCanEnable = { MonitorTerminal.requireTimeForEnable(bearer) },
                setEnabled = { enabled ->
                    MonitorTerminal.toggle(id, enabled) { body -> adminPost("admin/api/terminal", body, account, proof) }
                },
                connect = { listener -> MonitorTerminal.connect(base, id, bearer, listener, proofDeadline) }
            )
        }
    }

    private suspend fun readTerminalEnabled(id: String, account: Session): Boolean {
        val list = adminPost("admin/api", buildJsonObject {
            put("action", "list")
            put("refresh", true)
        }, account)
        val rows = list["servers"] as? JsonArray
        if (list["success"] != JsonPrimitive(true) || rows == null) {
            throw IOException("Invalid CF-Monitor client list")
        }
        val client = rows.filterIsInstance<JsonObject>().singleOrNull { it.text("id") == id }
            ?: throw IOException("CF-Monitor terminal client not found")
        return when (client.text("terminal_enabled")) {
            "1", "true" -> true
            "0", "false" -> false
            else -> throw IOException("Missing CF-Monitor terminal enabled state")
        }
    }

    class TerminalAccess(
        val readEnabled: suspend () -> Boolean,
        val checkCanEnable: () -> Unit,
        val setEnabled: suspend (Boolean) -> Unit,
        val connect: (WebSocketListener) -> MonitorTerminal.Connection
    )

    private fun accountSession(): Session = session.get().also {
        if (it.bearer == null) throw PublicMonitorHttpException(401)
    }

    private suspend fun adminPost(
        path: String,
        body: JsonObject,
        account: Session,
        proof: String? = null
    ): JsonObject {
        val request = Request.Builder().url(base.resolve(path)!!)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer ${account.bearer!!}")
            .cacheControl(noStore)
            .apply { proof?.let { header("X-Turnstile-Verified", it) } }
            .post(body.toString().toRequestBody(jsonType)).build()
        return try {
            jsonObject(transport.get(request))
        } catch (e: PublicMonitorHttpException) {
            if (e.statusCode == 401) session.compareAndSet(account, Session())
            throw e
        }
    }

    private suspend fun loginConfig(): JsonObject {
        val request = Request.Builder().url(base.resolve("api/config")!!)
            .cacheControl(noStore).build()
        return try {
            jsonObject(transport.get(request))
        } catch (e: PublicMonitorHttpException) {
            if (e.statusCode !in listOf(404, 405)) throw e
            JsonObject(emptyMap())
        } catch (_: PublicMonitorLoginException) {
            // Older installs can serve the frontend at an unknown API route.
            JsonObject(emptyMap())
        }
    }

    private suspend fun get(request: Request): String {
        val path = request.url.encodedPath
        if (path != base.encodedPath + "api/servers" && path != base.encodedPath + "api/history/all") {
            return transport.get(request)
        }
        val snapshot = session.get()
        val authenticated = request.newBuilder().cacheControl(noStore).apply {
            if (snapshot.bearer != null) header("Authorization", "Bearer ${snapshot.bearer}")
            else appPassword?.let { header("X-App-Password", it) }
        }.build()
        return try {
            transport.get(authenticated)
        } catch (e: PublicMonitorHttpException) {
            if (e.statusCode == 401 && snapshot.bearer != null) session.compareAndSet(snapshot, Session())
            throw e
        }
    }

    companion object {
        private val appPasswordPattern = Regex("[0-9a-f]{64}")
        private val jsonType = "application/json".toMediaType()
        private val noStore = CacheControl.Builder().noCache().noStore().build()

        fun parseBase(input: String): HttpUrl? {
            val url = input.trim().toHttpUrlOrNull() ?: return null
            if (url.query != null || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
            val path = url.encodedPath.removeSuffix("/")
            if (path.endsWith("/admin") && url.fragment in listOf(null, "/admin", "admin")) {
                return PublicMonitorApi.parseBase(url.newBuilder()
                    .encodedPath(path.removeSuffix("/admin") + "/").fragment(null).build().toString())
            }
            return PublicMonitorApi.parseBase(input)
        }

        private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

        private fun jsonObject(raw: String): JsonObject {
            if (raw.trimStart().startsWith("<")) throw PublicMonitorLoginException()
            val value = try {
                Json.parseToJsonElement(raw)
            } catch (_: SerializationException) {
                throw IOException("Invalid CF-Monitor response")
            }
            return value as? JsonObject ?: throw IOException("Invalid CF-Monitor response")
        }
    }
}
