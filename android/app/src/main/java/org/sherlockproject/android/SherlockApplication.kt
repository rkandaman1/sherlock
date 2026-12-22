package org.sherlockproject.android

import android.app.Application
import androidx.room.Room
import androidx.work.Configuration
import org.sherlockproject.android.data.HistoryDatabase
import org.sherlockproject.android.data.SherlockSearchEngine
import org.sherlockproject.android.data.SiteCatalog
import org.sherlockproject.android.worker.SearchWorker

class SherlockApplication : Application(), Configuration.Provider {
    val database: HistoryDatabase by lazy {
        Room.databaseBuilder(this, HistoryDatabase::class.java, "sherlock-history.db").build()
    }
    val catalog: SiteCatalog by lazy { SiteCatalog(this) }
    val searchEngine: SherlockSearchEngine by lazy { SherlockSearchEngine(catalog.load()) }

    override fun onCreate() {
        super.onCreate()
        SearchWorker.initialize { database.historyDao() to searchEngine }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(SearchWorker.factory()).build()
}
