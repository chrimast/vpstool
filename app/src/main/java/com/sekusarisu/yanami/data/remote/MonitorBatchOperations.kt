package com.sekusarisu.yanami.data.remote

import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal enum class MonitorBatchField(val key: String, val flag: Boolean = false) {
    GROUP("server_group"), REGION("region"), TAGS("tags"),
    HIDDEN("is_hidden", true), AUTO_UPDATE("auto_update", true),
    OFFLINE_NOTIFY_DISABLED("offline_notify_disabled", true);

    fun accepts(value: String): Boolean = when (this) {
        GROUP -> value.isNotBlank() && value.length <= 100
        REGION -> value.length <= 100
        TAGS -> value.length <= 400
        else -> value == "0" || value == "1"
    }
}

internal data class MonitorBatchResult(val updated: Int, val failedId: String? = null)

internal suspend fun MonitorAdminApi.batchEdit(
    ids: Set<String>, changes: Map<MonitorBatchField, String>
): MonitorBatchResult {
    require(ids.isNotEmpty() && changes.isNotEmpty())
    require(changes.all { (field, value) -> field.accepts(value) })
    val fresh = clients().associateBy { it.id }
    ids.firstOrNull { it !in fresh }?.let { return MonitorBatchResult(0, it) }
    val values = changes.mapKeys { it.key.key }.mapValues { JsonPrimitive(it.value.trim()) }
    var updated = 0
    for (id in ids) {
        currentCoroutineContext().ensureActive()
        val client = fresh.getValue(id)
        val complete = MonitorServerConfig.from(client).fields() + client.cfSettings + values
        try {
            cf("edit", JsonObject(complete + ("id" to JsonPrimitive(id))))
            updated++
        } catch (_: IOException) {
            return MonitorBatchResult(updated, id)
        }
    }
    return MonitorBatchResult(updated)
}
