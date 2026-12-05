package com.sekusarisu.yanami.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.sekusarisu.yanami.data.local.dao.ServerInstanceDao
import com.sekusarisu.yanami.data.local.entity.ServerInstanceEntity

/** v2→v3 迁移：添加 API Key 认证支持 */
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

// Bypass the CF-only v4→v5 migration, which dropped Komari rows.
val MIGRATION_4_6 =
        object : Migration(4, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                        "UPDATE server_instances SET server_type = 'CF_MONITOR' WHERE server_type = 'CF_MONITOR_PUBLIC'"
                )
                db.execSQL(
                        "UPDATE server_instances SET server_type = 'KOMARI' WHERE server_type = 'KOMARI_LITE'"
                )
            }
        }

val MIGRATION_5_6 =
        object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // v5 only stored CF-Monitor panels, without credentials.
                db.execSQL("ALTER TABLE server_instances ADD COLUMN encrypted_username TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE server_instances ADD COLUMN encrypted_password TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE server_instances ADD COLUMN encrypted_session_token TEXT")
                db.execSQL("ALTER TABLE server_instances ADD COLUMN requires_2fa INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE server_instances ADD COLUMN auth_type TEXT NOT NULL DEFAULT 'PASSWORD'")
                db.execSQL("ALTER TABLE server_instances ADD COLUMN encrypted_api_key TEXT")
                db.execSQL("ALTER TABLE server_instances ADD COLUMN server_type TEXT NOT NULL DEFAULT 'KOMARI'")
                db.execSQL("UPDATE server_instances SET server_type = 'CF_MONITOR', auth_type = 'GUEST'")
            }
        }

// Rebuild both historical layouts to the same Room schema; never route Lite as Komari.
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE server_instances_new (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                name TEXT NOT NULL,
                base_url TEXT NOT NULL,
                encrypted_username TEXT NOT NULL,
                encrypted_password TEXT NOT NULL,
                encrypted_session_token TEXT,
                requires_2fa INTEGER NOT NULL,
                is_active INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                auth_type TEXT NOT NULL,
                encrypted_api_key TEXT,
                server_type TEXT NOT NULL DEFAULT 'KOMARI'
            )
        """.trimIndent())
        db.execSQL("""
            INSERT INTO server_instances_new (
                id, name, base_url, encrypted_username, encrypted_password,
                encrypted_session_token, requires_2fa, is_active, created_at,
                auth_type, encrypted_api_key, server_type
            )
            SELECT id, name, base_url, encrypted_username, encrypted_password,
                   encrypted_session_token, requires_2fa, is_active, created_at,
                   auth_type, encrypted_api_key, server_type
            FROM server_instances WHERE server_type IN ('KOMARI', 'CF_MONITOR')
        """.trimIndent())
        db.execSQL("DROP TABLE server_instances")
        db.execSQL("ALTER TABLE server_instances_new RENAME TO server_instances")
    }
}

@Database(entities = [ServerInstanceEntity::class], version = 7, exportSchema = false)
abstract class YanamiDatabase : RoomDatabase() {
    abstract fun serverInstanceDao(): ServerInstanceDao
}
