package com.sekusarisu.yanami.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Room Entity — 服务端实例
 *
 * 存储用户添加的 CF-Monitor 公开面板连接信息。CF-Monitor 为只读公开面板，无需保存凭据。
 */
@Entity(tableName = "server_instances")
data class ServerInstanceEntity(
        @PrimaryKey(autoGenerate = true) val id: Long = 0,
        @ColumnInfo(name = "name") val name: String,
        @ColumnInfo(name = "base_url") val baseUrl: String,
        @ColumnInfo(name = "is_active") val isActive: Boolean = false,
        @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis()
)
