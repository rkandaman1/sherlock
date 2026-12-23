package org.sherlockproject.android

import android.app.Application
import androidx.room.Room
import androidx.work.Configuration
import org.sherlockproject.android.data.HistoryDatabase
import org.sherlockproject.android.data.SherlockSearchEngine
import org.sherlockproject.android.data.SiteCatalog
import org.sherlockproject.android.data.SiteDefinitionUpdater
import org.sherlockproject.android.data.SiteUpdateResult
import org.sherlockproject.android.worker.SearchWorker

class SherlockApplication : Application(), Configuration.Provider {
    val database: HistoryDatabase by lazy {
        Room.databaseBuilder(this, HistoryDatabase::class.java, "sherlock-history.db")
            .addMigrations(HistoryDatabase.MIGRATION_1_2)
            .build()
    }
    val catalog: SiteCatalog by lazy { SiteCatalog(this) }
    private val siteDefinitionUpdater: SiteDefinitionUpdater by lazy { SiteDefinitionUpdater(catalog) }
    @Volatile
    private var currentSearchEngine: SherlockSearchEngine? = null
    val searchEngine: SherlockSearchEngine
        get() = currentSearchEngine ?: synchronized(this) {
            currentSearchEngine ?: SherlockSearchEngine(catalog.load()).also { currentSearchEngine = it }
        }

    suspend fun updateSiteDefinitions(): SiteUpdateResult {
        val result = siteDefinitionUpdater.update()
        if (result.changed) {
            synchronized(this) {
                currentSearchEngine = SherlockSearchEngine(catalog.load())
            }
        }
        return result
    }

    override fun onCreate() {
        super.onCreate()
        SearchWorker.initialize { database.historyDao() to searchEngine }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(SearchWorker.factory()).build()
}
