package com.sekusarisu.yanami.domain.repository

import com.sekusarisu.yanami.domain.model.ServerInstance
import kotlinx.coroutines.flow.Flow

/** 服务端实例仓库接口（CF-Monitor 公开面板） */
interface ServerRepository {

    /** 获取所有实例（一次性） */
    suspend fun getAll(): List<ServerInstance>

    /** 获取所有实例（Flow，实时更新） */
    fun getAllFlow(): Flow<List<ServerInstance>>

    /** 获取当前选中的实例，用于导航 */
    suspend fun getSelected(): ServerInstance?

    /** 观察当前选中的实例 */
    fun getSelectedFlow(): Flow<ServerInstance?>

    /** 根据 ID 获取实例 */
    suspend fun getById(id: Long): ServerInstance?

    /**
     * 添加新实例
     *
     * @return 新实例的 ID
     */
    suspend fun add(instance: ServerInstance): Long

    /** 更新实例 */
    suspend fun update(instance: ServerInstance)

    /** 删除实例 */
    suspend fun remove(id: Long)

    /** 设置指定实例为活跃 */
    suspend fun setActive(id: Long)
}
