package com.sekusarisu.yanami.data.backup

import kotlinx.serialization.Serializable

@Serializable
data class ConfigBackup(
        val version: Int = CURRENT_VERSION,
        val exportedAt: Long = System.currentTimeMillis(),
        val servers: List<BackupServer> = emptyList()
) {
    companion object {
        const val CURRENT_VERSION = 3
    }
}

@Serializable
data class BackupServer(
        val name: String,
        val baseUrl: String,
        val isActive: Boolean = false,
        val createdAt: Long = System.currentTimeMillis(),
        val serverType: String? = null
)

data class ConfigExportSummary(val serverCount: Int)

data class ConfigImportSummary(
        val addedServerCount: Int,
        val updatedServerCount: Int,
        val skippedServerCount: Int,
        val restoredActiveServer: Boolean
)
