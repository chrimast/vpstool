package com.sekusarisu.yanami.data.repository

import com.sekusarisu.yanami.data.local.crypto.CryptoManager
import com.sekusarisu.yanami.data.local.entity.ServerInstanceEntity
import com.sekusarisu.yanami.domain.model.AuthType
import com.sekusarisu.yanami.domain.model.ServerInstance
import com.sekusarisu.yanami.domain.model.ServerType

internal fun ServerInstance.toCfMonitorEntity(encrypt: (String) -> String): ServerInstanceEntity {
    val passwordLogin = authType == AuthType.PASSWORD
    return ServerInstanceEntity(
        id = id,
        name = name,
        baseUrl = baseUrl,
        encryptedUsername = username.takeIf { passwordLogin }?.let(encrypt).orEmpty(),
        encryptedPassword = password.takeIf { passwordLogin }?.let(encrypt).orEmpty(),
        isActive = isActive,
        createdAt = createdAt,
        authType = authType.name,
        encryptedApiKey = apiKey?.takeIf { authType == AuthType.API_KEY }?.let(encrypt),
        serverType = ServerType.CF_MONITOR.name
    )
}

internal fun ServerInstanceEntity.toCfMonitorDomain(decrypt: (String) -> String): ServerInstance {
    val storedAuthType = runCatching { AuthType.valueOf(authType) }.getOrDefault(AuthType.GUEST)
    return ServerInstance(
        id = id,
        name = name,
        baseUrl = baseUrl,
        username = if (storedAuthType == AuthType.PASSWORD) decrypt(encryptedUsername) else "",
        password = if (storedAuthType == AuthType.PASSWORD) decrypt(encryptedPassword) else "",
        isActive = isActive,
        createdAt = createdAt,
        authType = storedAuthType,
        apiKey = if (storedAuthType == AuthType.API_KEY) encryptedApiKey?.let(decrypt) else null,
        serverType = ServerType.CF_MONITOR
    )
}
