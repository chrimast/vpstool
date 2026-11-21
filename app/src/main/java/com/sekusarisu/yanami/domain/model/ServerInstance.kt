package com.sekusarisu.yanami.domain.model

/**
 * 领域模型 — 服务端实例（CF-Monitor 公开监控面板）
 *
 * CF-Monitor 面板是只读公开面板，不需要保存用户名/密码/session，仅需 baseUrl。
 * 管理操作（增删改客户端）通过 MonitorAdminApi 在内存中临时登录完成，不持久化凭据。
 */
data class ServerInstance(
        val id: Long = 0,
        val name: String,
        val baseUrl: String,
        val isActive: Boolean = false,
        val createdAt: Long = System.currentTimeMillis()
)
