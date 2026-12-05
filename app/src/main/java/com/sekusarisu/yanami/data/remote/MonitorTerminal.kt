package com.sekusarisu.yanami.data.remote

import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener

internal object MonitorTerminal {
    enum class Status { Waiting, Opening, Ready, Ended, Error, Expired }

    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build()

    class Connection(val socket: WebSocket, val expiresAtMillis: Long)

    suspend fun toggle(nodeId: String, enabled: Boolean, post: suspend (JsonObject) -> JsonObject) {
        require(nodeId.isNotBlank() && nodeId == nodeId.trim())
        val result = post(buildJsonObject { put("id", nodeId); put("enabled", enabled) })
        if (result["success"] != JsonPrimitive(true) || result.text("id") != nodeId ||
            result.text("terminal_enabled") != if (enabled) "1" else "0"
        ) throw IOException("Invalid CF-Monitor terminal toggle response")
    }

    suspend fun <T> withTemporaryEnable(
        readEnabled: suspend () -> Boolean,
        checkCanEnable: () -> Unit,
        setEnabled: suspend (Boolean) -> Unit,
        onCleanupFailure: (Exception) -> Unit,
        runTerminal: suspend () -> T
    ): T {
        if (readEnabled()) return runTerminal()
        checkCanEnable()
        currentCoroutineContext().ensureActive()
        try {
            // Wait for the bounded HTTP write to settle before attempting to restore it.
            withContext(NonCancellable) { setEnabled(true) }
            currentCoroutineContext().ensureActive()
            return runTerminal()
        } finally {
            withContext(NonCancellable) {
                try {
                    setEnabled(false)
                } catch (e: Exception) {
                    onCleanupFailure(e)
                }
            }
        }
    }

    /** Called from the authenticated session owner at connect time. The token is never a navigation argument. */
    fun connect(
        base: HttpUrl, nodeId: String, bearer: String, listener: WebSocketListener, proofDeadline: Long? = null
    ): Connection {
        val accountExpiry = expiryMillis(bearer) ?: throw IOException("Missing CF-Monitor session expiry")
        val expires = minOf(accountExpiry, proofDeadline ?: accountExpiry)
        if (expires <= System.currentTimeMillis()) throw IOException("CF-Monitor session expired")
        return Connection(http.newWebSocket(request(base, nodeId, bearer), listener), expires)
    }

    fun request(base: HttpUrl, nodeId: String, bearer: String): Request {
        require(base.isHttps && base.username.isEmpty() && base.password.isEmpty() &&
            base.query == null && base.fragment == null && base.encodedPath.endsWith('/'))
        require(nodeId.isNotBlank() && nodeId == nodeId.trim())
        require(bearer.isNotEmpty() && bearer.all { it in '!'..'~' })
        val url = checkNotNull(base.resolve("api/term")).newBuilder().addQueryParameter("id", nodeId).build()
        return Request.Builder().url(url).header("Authorization", "Bearer $bearer").build()
    }

    // The server verifies the signature at upgrade. The unverified claim is only used to stop earlier.
    private const val CLEANUP_RESERVE_MS = 30_000L

    fun sessionTimeMillis(expiresAt: Long, now: Long): Long =
        (expiresAt - now - CLEANUP_RESERVE_MS).coerceAtLeast(0)

    fun requireTimeForEnable(bearer: String, now: Long = System.currentTimeMillis()) {
        val expiresAt = expiryMillis(bearer) ?: throw IOException("Missing CF-Monitor session expiry")
        if (sessionTimeMillis(expiresAt, now) <= CLEANUP_RESERVE_MS) {
            throw IOException("CF-Monitor session expires too soon. Sign in again.")
        }
    }

    fun expiryMillis(bearer: String): Long? {
        val parts = bearer.split('.')
        if (parts.size != 3 || parts[1].length > 4096) return null
        val payload = try {
            Base64.getDecoder().decode(parts[1]).decodeToString()
        } catch (_: IllegalArgumentException) {
            return null
        }
        val expires = (objectFrom(payload)?.get("exp") as? JsonPrimitive)?.longOrNull ?: return null
        return expires.takeIf { it in 1..Long.MAX_VALUE / 1000 }?.times(1000)
    }

    class Protocol(private val send: (String) -> Boolean, private val output: (String) -> Unit) {
        var status = Status.Waiting
            private set
        private var columns = 80
        private var rows = 24

        fun receive(raw: String) {
            if (status in listOf(Status.Ended, Status.Error, Status.Expired) || raw.length > MAX_FRAME) return
            val frame = objectFrom(raw) ?: return
            when (frame.text("type")) {
                "agent_online", "ready" -> when (status) {
                    Status.Waiting -> {
                        status = Status.Opening
                        dimensions("open")
                    }
                    Status.Opening -> if (frame.text("type") == "ready" && frame["message"] == null) {
                        status = Status.Ready
                        dimensions("resize")
                    }
                    else -> Unit
                }
                "data" -> if (status == Status.Ready || status == Status.Opening) frame.text("data")?.let(output)
                "agent_offline", "exit" -> status = Status.Ended
                "waiting" -> if (status == Status.Opening || status == Status.Ready) status = Status.Ended
                "error" -> status = Status.Error
            }
        }

        fun input(text: String) {
            if (status != Status.Ready || text.isEmpty() || text.length > 4096) return
            sendFrame(buildJsonObject { put("type", "input"); put("data", text) })
        }

        fun resize(cols: Int, lines: Int) {
            val width = cols.coerceIn(2, 512)
            val height = lines.coerceIn(2, 512)
            if (width == columns && height == rows) return
            columns = width
            rows = height
            if (status == Status.Ready) dimensions("resize")
        }

        private fun dimensions(type: String) = sendFrame(buildJsonObject {
            put("type", type); put("cols", columns); put("rows", rows)
        })

        private fun sendFrame(frame: JsonObject) {
            if (!send(frame.toString())) status = Status.Error
        }
    }

    const val MAX_FRAME = 96 * 1024

    private fun objectFrom(raw: String) = try {
        Json.parseToJsonElement(raw) as? JsonObject
    } catch (_: SerializationException) {
        null
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
}
