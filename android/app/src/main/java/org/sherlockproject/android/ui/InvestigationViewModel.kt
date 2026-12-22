package org.sherlockproject.android.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.sherlockproject.android.SherlockApplication
import org.sherlockproject.android.data.InvestigationEntity
import org.sherlockproject.android.data.SearchSettings
import org.sherlockproject.android.worker.SearchWorker
import java.util.UUID

class InvestigationViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SherlockApplication
    private val dao = app.database.historyDao()
    private val workManager = WorkManager.getInstance(application)
    private val selectedId = MutableStateFlow<String?>(null)

    val investigations = dao.observeInvestigations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    @OptIn(ExperimentalCoroutinesApi::class)
    val results = selectedId.flatMapLatest { id ->
        if (id == null) kotlinx.coroutines.flow.flowOf(emptyList())
        else dao.observeResults(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val preferences = application.getSharedPreferences("settings", 0)
    val settings: SearchSettings
        get() = SearchSettings(
            timeoutSeconds = preferences.getInt("timeout", 15),
            maxConcurrentRequests = preferences.getInt("concurrency", 8),
            delayMillis = preferences.getLong("delay", 100)
        )
    private val _darkTheme = MutableStateFlow(preferences.getBoolean("dark_theme", true))
    val darkTheme = _darkTheme.asStateFlow()
    val siteCount: Int get() = app.searchEngine.siteCount
    val selectedInvestigationId: String? get() = selectedId.value

    fun select(id: String) {
        selectedId.value = id
    }

    fun startSearch(input: String): String? {
        val usernames = input.split(Regex("[,\\s]+")).map(String::trim).filter(String::isNotEmpty).distinct()
        if (usernames.isEmpty()) return "Enter one or more usernames."
        if (usernames.size > 50) return "Search up to 50 usernames per investigation."
        if (usernames.any { it.length > 100 }) return "Each username must be 100 characters or fewer."
        val currentSettings = settings
        if (currentSettings.timeoutSeconds !in 1..120 ||
            currentSettings.maxConcurrentRequests !in 1..20 ||
            currentSettings.delayMillis !in 0L..10_000L
        ) return "Check the timeout, concurrency, and delay settings."

        val id = UUID.randomUUID().toString()
        viewModelScope.launch {
            dao.insertInvestigation(
                InvestigationEntity(id, JSONArray(usernames).toString(), System.currentTimeMillis())
            )
            val data = Data.Builder()
                .putString(SearchWorker.KEY_INVESTIGATION_ID, id)
                .putString(SearchWorker.KEY_USERNAMES, JSONArray(usernames).toString())
                .putInt(SearchWorker.KEY_TIMEOUT, currentSettings.timeoutSeconds)
                .putInt(SearchWorker.KEY_CONCURRENCY, currentSettings.maxConcurrentRequests)
                .putLong(SearchWorker.KEY_DELAY, currentSettings.delayMillis)
                .build()
            val request = OneTimeWorkRequestBuilder<SearchWorker>()
                .setInputData(data)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(id)
                .build()
            workManager.enqueueUniqueWork(id, androidx.work.ExistingWorkPolicy.KEEP, request)
            selectedId.value = id
        }
        return null
    }

    fun cancel(id: String) {
        workManager.cancelUniqueWork(id)
        viewModelScope.launch {
            dao.finish(id, System.currentTimeMillis(), "CANCELLED")
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            investigations.value.forEach { workManager.cancelUniqueWork(it.id) }
            dao.clearResults()
            dao.clearInvestigations()
            selectedId.value = null
        }
    }

    fun updateSetting(key: String, value: Int) {
        preferences.edit().putInt(key, value).apply()
    }

    fun updateDelay(value: Long) {
        preferences.edit().putLong("delay", value).apply()
    }

    fun toggleTheme() {
        val updated = !_darkTheme.value
        preferences.edit().putBoolean("dark_theme", updated).apply()
        _darkTheme.value = updated
    }
}
