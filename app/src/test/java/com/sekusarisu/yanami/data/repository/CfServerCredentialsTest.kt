package com.sekusarisu.yanami.data.repository

import com.sekusarisu.yanami.data.local.entity.ServerInstanceEntity
import com.sekusarisu.yanami.domain.model.AuthType
import com.sekusarisu.yanami.domain.model.ServerInstance
import com.sekusarisu.yanami.domain.model.ServerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CfServerCredentialsTest {
    @Test
    fun usernamePasswordRoundTripUsesEncryptedEntityColumns() {
        val original = ServerInstance(
            id = 3,
            name = "Private panel",
            baseUrl = "https://cf.example/",
            username = "alice",
            password = "secret",
            authType = AuthType.PASSWORD,
            serverType = ServerType.CF_MONITOR
        )
        val entity = original.toCfMonitorEntity(::encrypt)
        val restored = entity.toCfMonitorDomain(::decrypt)
        assertEquals("enc:alice", entity.encryptedUsername)
        assertEquals("enc:secret", entity.encryptedPassword)
        assertEquals(AuthType.PASSWORD, restored.authType)
        assertEquals("alice", restored.username)
        assertEquals("secret", restored.password)
        assertNull(restored.sessionToken)
    }

    @Test
    fun appPasswordRoundTripUsesEncryptedApiKeyColumn() {
        val key = "a".repeat(64)
        val original = ServerInstance(
            id = 4,
            name = "Private panel",
            baseUrl = "https://cf.example/",
            username = "",
            password = "",
            authType = AuthType.API_KEY,
            apiKey = key,
            serverType = ServerType.CF_MONITOR
        )
        val entity = original.toCfMonitorEntity(::encrypt)
        val restored = entity.toCfMonitorDomain(::decrypt)
        assertEquals("enc:$key", entity.encryptedApiKey)
        assertEquals(AuthType.API_KEY, restored.authType)
        assertEquals(key, restored.apiKey)
        assertEquals("", restored.password)
    }

    private fun encrypt(value: String) = "enc:$value"
    private fun decrypt(value: String) = value.removePrefix("enc:")
}
