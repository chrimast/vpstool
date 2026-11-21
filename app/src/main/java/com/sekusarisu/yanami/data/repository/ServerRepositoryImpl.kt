package com.sekusarisu.yanami.data.repository

import com.sekusarisu.yanami.data.local.dao.ServerInstanceDao
import com.sekusarisu.yanami.data.local.entity.ServerInstanceEntity
import com.sekusarisu.yanami.domain.model.ServerInstance
import com.sekusarisu.yanami.domain.repository.ServerRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 服务端实例仓库实现（CF-Monitor 公开面板）
 *
 * CF-Monitor 为只读公开面板，无需保存认证信息，仅负责 Entity ↔ Domain Model 转换与激活态管理。
 */
class ServerRepositoryImpl(private val dao: ServerInstanceDao) : ServerRepository {

    override suspend fun getAll(): List<ServerInstance> {
        return dao.getAll().map { it.toDomain() }
    }

    override fun getAllFlow(): Flow<List<ServerInstance>> {
        return dao.getAllFlow().map { entities -> entities.map { it.toDomain() } }
    }

    override suspend fun getSelected(): ServerInstance? = dao.getActive()?.toDomain()

    override fun getSelectedFlow(): Flow<ServerInstance?> = dao.getActiveFlow().map { it?.toDomain() }

    override suspend fun getById(id: Long): ServerInstance? {
        return dao.getById(id)?.toDomain()
    }

    override suspend fun add(instance: ServerInstance): Long {
        return dao.insert(instance.toEntity())
    }

    override suspend fun update(instance: ServerInstance) {
        dao.update(instance.toEntity())
    }

    override suspend fun remove(id: Long) {
        val entity = dao.getById(id) ?: return
        dao.delete(entity)
    }

    override suspend fun setActive(id: Long) {
        dao.deactivateAll()
        dao.activateById(id)
    }

    // ─── Entity ↔ Domain 转换 ───

    private fun ServerInstanceEntity.toDomain(): ServerInstance = ServerInstance(
            id = id,
            name = name,
            baseUrl = baseUrl,
            isActive = isActive,
            createdAt = createdAt
    )

    private fun ServerInstance.toEntity(): ServerInstanceEntity = ServerInstanceEntity(
            id = id,
            name = name,
            baseUrl = baseUrl,
            isActive = isActive,
            createdAt = createdAt
    )
}
