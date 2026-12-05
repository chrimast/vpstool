package com.sekusarisu.yanami.data.remote

import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.Request

internal sealed interface DetectedPanel {
    val baseUrl: String
    val version: String

    data class Cf(override val baseUrl: String, override val version: String, val isPublic: Boolean) : DetectedPanel
    data class Komari(override val baseUrl: String, override val version: String) : DetectedPanel
}

internal class InvalidPanelUrlException : IOException()
internal class UnsupportedPanelException : IOException()

internal class PanelDetector(
    private val get: suspend (Request) -> String = PublicMonitorTransport(PublicMonitorTransport.defaultClient)::get
) {
    suspend fun detect(endpoint: String): DetectedPanel {
        val base = CfMonitorApi.parseBase(endpoint) ?: throw InvalidPanelUrlException()
        val config = probe(base, "api/config")
        val version = config?.nonBlankString("version")
        val isPublic = when (config?.get("is_public")) {
            JsonPrimitive(true) -> true
            JsonPrimitive(false) -> false
            else -> null
        }
        // CF-Monitor returns this flat config for both public and private panels.
        if (version != null && isPublic != null &&
            config["turnstile_enabled"] in listOf(JsonPrimitive(true), JsonPrimitive(false)) &&
            (config["turnstile_site_key"] as? JsonPrimitive)?.isString == true &&
            config.nonBlankString("custom_ct_name") != null
        ) {
            return DetectedPanel.Cf(base.toString(), version, isPublic)
        }

        // Komari's public version endpoint stays available even on private panels.
        val reply = probe(base, "api/version")
        val data = reply?.get("data") as? JsonObject
        val komariVersion = data?.nonBlankString("version")
        if (reply?.get("status") == JsonPrimitive("success") && komariVersion != null &&
            (data["hash"] as? JsonPrimitive)?.isString == true
        ) {
            return DetectedPanel.Komari(base.toString().trimEnd('/'), komariVersion)
        }
        throw UnsupportedPanelException()
    }

    private suspend fun probe(base: HttpUrl, path: String): JsonObject? {
        val request = Request.Builder().url(checkNotNull(base.resolve(path)))
            .header("Accept", "application/json")
            .cacheControl(CacheControl.FORCE_NETWORK)
            .build()
        val raw = try {
            get(request)
        } catch (e: PublicMonitorHttpException) {
            if (e.statusCode == 404 || e.statusCode == 405) return null
            throw e
        }
        return try {
            Json.parseToJsonElement(raw) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
    }

    private fun JsonObject.nonBlankString(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
}
