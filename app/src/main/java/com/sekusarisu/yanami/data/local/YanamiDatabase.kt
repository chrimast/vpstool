package com.sekusarisu.yanami.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.sekusarisu.yanami.data.local.dao.ServerInstanceDao
import com.sekusarisu.yanami.data.local.entity.ServerInstanceEntity

/** v2→v3 迁移：添加 API Key 认证支持（历史遗留，v5 迁移中已移除相关列） */
val MIGRATION_2_3 =
        object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                        "ALTER TABLE server_instances ADD COLUMN auth_type TEXT NOT NULL DEFAULT 'PASSWORD'"
                )
                db.execSQL("ALTER TABLE server_instances ADD COLUMN encrypted_api_key TEXT")
            }
        }

val MIGRATION_3_4 =
        object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                        "ALTER TABLE server_instances ADD COLUMN server_type TEXT NOT NULL DEFAULT 'KOMARI'"
                )
            }
        }

/**
 * v4→v5 迁移：精简为仅支持 CF-Monitor 公开面板。
 *
 * 砍掉 Komari/Komari Lite 支持后，不再需要用户名/密码/session_token/2FA/API Key 等字段。
 * 仅保留原先 server_type = 'CF_MONITOR_PUBLIC' 的行（其余 Komari 行因协议移除而不可用，予以丢弃）。
 */
val MIGRATION_4_5 =
        object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS server_instances_new (
                            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            name TEXT NOT NULL,
                            base_url TEXT NOT NULL,
                            is_active INTEGER NOT NULL DEFAULT 0,
                            created_at INTEGER NOT NULL
                        )
                        """.trimIndent()
                )
                db.execSQL(
                        """
                        INSERT INTO server_instances_new (id, name, base_url, is_active, created_at)
                        SELECT id, name, base_url, is_active, created_at FROM server_instances
                        WHERE server_type = 'CF_MONITOR_PUBLIC'
                        """.trimIndent()
                )
                db.execSQL("DROP TABLE server_instances")
                db.execSQL("ALTER TABLE server_instances_new RENAME TO server_instances")
            }
        }

@Database(entities = [ServerInstanceEntity::class], version = 5, exportSchema = false)
abstract class YanamiDatabase : RoomDatabase() {
    abstract fun serverInstanceDao(): ServerInstanceDao
}
