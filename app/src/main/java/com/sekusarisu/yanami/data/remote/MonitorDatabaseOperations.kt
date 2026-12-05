package com.sekusarisu.yanami.data.remote

import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

internal enum class MonitorDatabaseOperation(val path: String) {
    UPGRADE("updateDatabase"), CLEAR_HISTORY("clearHistory")
}

internal suspend fun MonitorAdminApi.upgradeDatabase(): Int {
    val results = databaseOperation(MonitorDatabaseOperation.UPGRADE)["results"] as? JsonArray
        ?: throw MonitorAdminException()
    return results.count { (it as? JsonObject)?.get("success") != JsonPrimitive(true) }
}

internal suspend fun MonitorAdminApi.clearHistory() {
    databaseOperation(MonitorDatabaseOperation.CLEAR_HISTORY)
}

internal object MonitorServerBackup {
    private const val maxBytes = 5 * 1024 * 1024
    private val uuid = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

    fun read(input: InputStream): JsonArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val length = input.read(buffer)
            if (length == -1) break
            require(output.size() + length <= maxBytes)
            output.write(buffer, 0, length)
        }
        return parse(output.toByteArray().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF"))
    }

    fun parse(text: String): JsonArray {
        val rows = try {
            Json.parseToJsonElement(text) as? JsonArray
        } catch (_: SerializationException) {
            null
        }
        requireNotNull(rows)
        validate(rows)
        return rows
    }

    fun validate(rows: JsonArray) {
        require(rows.isNotEmpty() && rows.all { entry ->
            val id = (entry as? JsonObject)?.get("id") as? JsonPrimitive
            id != null && id.isString && uuid.matches(id.content)
        })
    }
}

internal data class MonitorImportResult(val imported: Int, val skipped: Int, val skippedIds: List<String>)

internal suspend fun MonitorAdminApi.exportServers(): JsonArray {
    val rows = cf("export_servers")["servers"] as? JsonArray ?: throw MonitorAdminException()
    if (rows.any { it !is JsonObject }) throw MonitorAdminException()
    return rows
}

internal suspend fun MonitorAdminApi.importServers(rows: JsonArray): MonitorImportResult {
    MonitorServerBackup.validate(rows)
    val response = cf("import_servers", buildJsonObject { put("servers", rows) })
    fun count(key: String) = (response[key] as? JsonPrimitive)?.intOrNull?.takeIf { it in 0..rows.size }
        ?: throw MonitorAdminException()
    val imported = count("imported")
    val skipped = count("skipped")
    val ids = (response["skippedIds"] as? JsonArray)?.map {
        (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: throw MonitorAdminException()
    } ?: throw MonitorAdminException()
    if (imported + skipped != rows.size || ids.size != skipped) throw MonitorAdminException()
    return MonitorImportResult(imported, skipped, ids)
}
