package com.sekusarisu.yanami.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun buildKomariTerminalEndpoint(baseUrl: String, uuid: String): KomariWebSocketEndpoint {
    require(uuid.matches(Regex("[A-Za-z0-9_-]+"))) { "节点 ID 无效" }
    return buildKomariWebSocketEndpoint(baseUrl, "/api/admin/client/$uuid/terminal")
}

internal enum class KomariTerminalControl { READY, ABORT, TERMINATE, IGNORE }

internal fun komariTerminalControl(text: String): KomariTerminalControl {
    val frame = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
    return when ((frame?.get("type") as? JsonPrimitive)?.content) {
        "ready" -> KomariTerminalControl.READY
        "abort" -> KomariTerminalControl.ABORT
        "terminate" -> KomariTerminalControl.TERMINATE
        else -> KomariTerminalControl.IGNORE
    }
}
