package com.sekusarisu.yanami.data.remote

import java.io.IOException
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class MonitorStoreTheme(
    val title: String,
    val description: String?,
    val versions: List<MonitorThemeVersion>
)

internal data class MonitorThemeVersion(val label: String, val url: String)

/** The caller binds both callbacks to the currently selected monitor. GET theme is public. */
internal class MonitorThemeStore(
    private val fetchCatalog: suspend () -> JsonObject,
    private val adminAction: suspend (action: String, body: JsonObject) -> JsonObject
) {
    suspend fun list(): List<MonitorStoreTheme> {
        val catalog = fetchCatalog()
        val themes = catalog["themes"] as? JsonArray ?: invalidReply()
        return themes.mapNotNull { (it as? JsonObject)?.toTheme() }
    }

    suspend fun apply(url: String) = save(requireNotNull(themeUrl(url)))

    suspend fun reset() = save("")

    private suspend fun save(url: String) {
        val result = adminAction("save_settings", buildJsonObject {
            put("settings", buildJsonObject { put("theme_url", url) })
        })
        if (result["success"] != JsonPrimitive(true)) invalidReply()
    }

    private fun JsonObject.toTheme(): MonitorStoreTheme? {
        val title = text("title") ?: text("id") ?: return null
        val description = (this["description"] as? JsonObject)?.let { it.text("zh-CN") ?: it.text("en") }
        val repo = githubParts(text("url"))?.takeIf {
            it.size == 2 || (it.size >= 4 && it[2] == "tree")
        }
        val repoBase = repo?.let { "https://github.com/${it[0]}/${it[1].removeSuffix(".git")}" }
        val listedVersions = (this["versions"] as? JsonArray).orEmpty().mapNotNull { entry ->
            val version = entry as? JsonObject ?: return@mapNotNull null
            val sha = version.text("commitId")?.takeIf { commit.matches(it) }
            val url = themeUrl(version.text("theme_url"))
                ?: (if (sha != null && repoBase != null) themeUrl("$repoBase/tree/$sha") else null)
                ?: return@mapNotNull null
            MonitorThemeVersion(version.text("label") ?: sha?.take(7) ?: url.substringAfter("/tree/"), url)
        }
        val versions = listedVersions.ifEmpty {
            val branch = text("branch")
            val url = themeUrl(text("url"))
                ?: (if (branch != null && repoBase != null && segment.matches(branch)) {
                    themeUrl("$repoBase/tree/$branch")
                } else null)
                ?: return null
            listOf(MonitorThemeVersion(url.substringAfter("/tree/"), url))
        }
        return MonitorStoreTheme(title, description, versions.distinctBy { it.url })
    }

    companion object {
        private val segment = Regex("[A-Za-z0-9._-]+")
        private val commit = Regex("[A-Fa-f0-9]{40}")
        private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()

        fun forEndpoint(
            base: HttpUrl,
            adminAction: suspend (String, JsonObject) -> JsonObject,
            interceptor: Interceptor? = null
        ): MonitorThemeStore {
            require(base.isHttps && base.username.isEmpty() && base.password.isEmpty() &&
                base.query == null && base.fragment == null && base.encodedPath.endsWith('/'))
            val url = checkNotNull(base.resolve("theme"))
            val client = interceptor?.let { http.newBuilder().addInterceptor(it).build() } ?: http
            return MonitorThemeStore({
                withContext(Dispatchers.IO) {
                    val request = Request.Builder().url(url).header("Accept", "application/json").build()
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        val source = response.body.source()
                        if (source.request(1_048_577L)) invalidReply()
                        try {
                            Json.parseToJsonElement(source.readUtf8()) as? JsonObject ?: invalidReply()
                        } catch (_: SerializationException) {
                            invalidReply()
                        }
                    }
                }
            }, adminAction)
        }

        private fun githubParts(value: String?): List<String>? {
            val uri = value?.let { runCatching { URI(it) }.getOrNull() } ?: return null
            if (!uri.scheme.equals("https", true) || !uri.host.equals("github.com", true) ||
                uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null ||
                uri.port !in listOf(-1, 443)
            ) return null
            val parts = uri.rawPath.split('/').filter(String::isNotEmpty)
            return parts.takeIf { it.size >= 2 && it.all { part -> segment.matches(part) && part !in listOf(".", "..") } }
        }

        private fun themeUrl(value: String?): String? = githubParts(value)
            ?.takeIf { it.size >= 4 && it[2] == "tree" }
            ?.joinToString("/", prefix = "https://github.com/")

        private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)
            ?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

        private fun invalidReply(): Nothing = throw IOException("Invalid CF-Monitor theme response")
    }
}
