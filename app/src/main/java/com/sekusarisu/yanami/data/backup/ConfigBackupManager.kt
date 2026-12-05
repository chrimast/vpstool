package com.sekusarisu.yanami.data.backup

import android.content.Context
import android.net.Uri
import com.sekusarisu.yanami.data.remote.PublicMonitorApi
import com.sekusarisu.yanami.domain.model.ServerInstance
import com.sekusarisu.yanami.domain.model.ServerType
import com.sekusarisu.yanami.domain.repository.ServerRepository
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ConfigBackupManager(
        private val context: Context,
        private val serverRepository: ServerRepository
) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    suspend fun exportToUri(uri: Uri): ConfigExportSummary {
        val servers = serverRepository.getAll()
        val backup = ConfigBackup(servers = servers.map { it.toBackupServer() })

        val content = json.encodeToString(backup)
        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
            writer.write(content)
        } ?: throw IllegalStateException("Unable to open output stream")

        return ConfigExportSummary(serverCount = servers.size)
    }

    suspend fun importFromUri(uri: Uri): ConfigImportSummary {
        val content =
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                    reader.readText()
                } ?: throw IllegalStateException("Unable to open input stream")

        val backup = json.decodeFromString<ConfigBackup>(content)
        require(backup.version <= ConfigBackup.CURRENT_VERSION) {
            "Unsupported backup version: ${backup.version}"
        }

        val existingServers = serverRepository.getAll()

        var addedServerCount = 0
        var updatedServerCount = 0
        var skippedServerCount = 0
        var activeServerIdToRestore: Long? = null

        val existingServersByKey = existingServers.associateBy { it.mergeKey() }.toMutableMap()

        backup.servers.forEach { backupServer ->
            val normalizedServer = backupServer.toValidatedServerOrNull(backup.version)
            if (normalizedServer == null) {
                skippedServerCount++
                return@forEach
            }

            val existing = existingServersByKey[normalizedServer.mergeKey()]
            if (existing != null) {
                val updated =
                        existing.copy(
                                name = normalizedServer.name,
                                baseUrl = normalizedServer.baseUrl
                        )
                serverRepository.update(updated)
                existingServersByKey[updated.mergeKey()] = updated
                updatedServerCount++
                if (backupServer.isActive) {
                    activeServerIdToRestore = updated.id
                }
            } else {
                val newId = serverRepository.add(normalizedServer.copy(isActive = false))
                val inserted = normalizedServer.copy(id = newId, isActive = false)
                existingServersByKey[inserted.mergeKey()] = inserted
                addedServerCount++
                if (backupServer.isActive) {
                    activeServerIdToRestore = newId
                }
            }
        }

        activeServerIdToRestore?.let { activeServerId ->
            serverRepository.setActive(activeServerId)
        }

        return ConfigImportSummary(
                addedServerCount = addedServerCount,
                updatedServerCount = updatedServerCount,
                skippedServerCount = skippedServerCount,
                restoredActiveServer = activeServerIdToRestore != null
        )
    }

    private fun ServerInstance.toBackupServer(): BackupServer {
        return BackupServer(
                name = name,
                baseUrl = baseUrl.trim().trimEnd('/'),
                isActive = isActive,
                createdAt = createdAt,
                serverType = serverType.name
        )
    }

    private fun BackupServer.toValidatedServerOrNull(version: Int): ServerInstance? {
        val normalizedName = name.trim()
        if (normalizedName.isBlank()) return null
        val type = when (serverType) {
            "KOMARI" -> ServerType.KOMARI
            "CF_MONITOR", "CF_MONITOR_PUBLIC" -> ServerType.CF_MONITOR
            null -> if (version == 1) ServerType.KOMARI else ServerType.CF_MONITOR
            else -> return null
        }
        val url = PublicMonitorApi.parseBase(baseUrl) ?: return null
        // Backups carry panel metadata only. Re-enter private Komari credentials in the editor.
        return ServerInstance(
                name = normalizedName,
                baseUrl = url.toString(),
                createdAt = createdAt,
                serverType = type
        )
    }

    private fun ServerInstance.mergeKey(): Pair<ServerType, String> =
            serverType to baseUrl.trim().trimEnd('/')
}
