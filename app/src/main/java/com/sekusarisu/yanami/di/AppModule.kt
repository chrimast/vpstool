package com.sekusarisu.yanami.di

import androidx.room.Room
import com.sekusarisu.yanami.BuildConfig
import com.sekusarisu.yanami.data.backup.ConfigBackupManager
import com.sekusarisu.yanami.data.local.MIGRATION_2_3
import com.sekusarisu.yanami.data.local.MIGRATION_3_4
import com.sekusarisu.yanami.data.local.MIGRATION_4_5
import com.sekusarisu.yanami.data.local.YanamiDatabase
import com.sekusarisu.yanami.data.local.preferences.UserPreferencesRepository
import com.sekusarisu.yanami.data.remote.UpdateCheckService
import com.sekusarisu.yanami.data.repository.ServerRepositoryImpl
import com.sekusarisu.yanami.domain.repository.ServerRepository
import com.sekusarisu.yanami.ui.screen.server.AddServerViewModel
import com.sekusarisu.yanami.ui.screen.server.ServerListViewModel
import com.sekusarisu.yanami.ui.screen.settings.AboutViewModel
import com.sekusarisu.yanami.ui.screen.settings.SettingsViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val appModule = module {

    // ─── Database ───
    single {
        Room.databaseBuilder(androidContext(), YanamiDatabase::class.java, "yanami_database")
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()
    }

    single { get<YanamiDatabase>().serverInstanceDao() }

    // ─── Preferences ───
    single { UserPreferencesRepository(androidContext()) }
    single { ConfigBackupManager(androidContext(), get()) }

    // ─── Remote Service ───
    single { UpdateCheckService() }

    // ─── Repository ───
    single<ServerRepository> { ServerRepositoryImpl(dao = get()) }

    // ─── ScreenModels (Voyager) ───
    factory { ServerListViewModel(get(), androidContext()) }
    factory { (editServerId: Long?) -> AddServerViewModel(editServerId, get(), androidContext()) }
    factory { SettingsViewModel(get(), get(), androidContext()) }
    factory { AboutViewModel(get(), androidContext()) }
}
