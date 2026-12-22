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
import kotlinx.coroutines.CancellationException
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
import org.sherlockproject.android.data.SiteDatabaseInfo
import org.sherlockproject.android.data.SiteUpdateResult
import org.sherlockproject.android.worker.SearchWorker
import java.util.UUID

data class SiteUpdateUiState(
    val updating: Boolean = false,
    val message: String? = null,
    val error: Boolean = false
)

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
    private val _siteUpdateState = MutableStateFlow(SiteUpdateUiState())
    val siteUpdateState = _siteUpdateState.asStateFlow()
    private val _preferredExportFormat = MutableStateFlow(
        preferences.getString("export_format", "csv") ?: "csv"
    )
    val preferredExportFormat = _preferredExportFormat.asStateFlow()
    val settings: SearchSettings
        get() = SearchSettings(
            timeoutSeconds = preferences.getInt("timeout", 15),
            maxConcurrentRequests = preferences.getInt("concurrency", 8),
            delayMillis = preferences.getLong("delay", 100)
        )
    private val _darkTheme = MutableStateFlow(preferences.getBoolean("dark_theme", true))
    val darkTheme = _darkTheme.asStateFlow()
    val siteCount: Int get() = app.searchEngine.siteCount
    val siteDatabaseInfo: SiteDatabaseInfo get() = app.catalog.currentInfo()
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
        currentSettings.validationError()?.let { return it }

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
            dao.clearHistory()
            selectedId.value = null
        }
    }

    fun updateSetting(key: String, value: Int) {
        val valid = when (key) {
            "timeout" -> value in 1..120
            "concurrency" -> value in 1..20
            else -> false
        }
        if (valid) preferences.edit().putInt(key, value).apply()
    }

    fun updateDelay(value: Long) {
        if (value in 0L..10_000L) preferences.edit().putLong("delay", value).apply()
    }

    fun updateExportFormat(format: String) {
        if (format in EXPORT_FORMATS) {
            preferences.edit().putString("export_format", format).apply()
            _preferredExportFormat.value = format
        }
    }

    fun toggleTheme() {
        val updated = !_darkTheme.value
        preferences.edit().putBoolean("dark_theme", updated).apply()
        _darkTheme.value = updated
    }

    fun updateSiteDefinitions() {
        if (_siteUpdateState.value.updating) return
        viewModelScope.launch {
            _siteUpdateState.value = SiteUpdateUiState(updating = true)
            try {
                val result: SiteUpdateResult = app.updateSiteDefinitions()
                _siteUpdateState.value = SiteUpdateUiState(
                    message = if (result.changed) {
                        "Updated to ${result.info.version} (${result.info.siteCount} sites)."
                    } else {
                        "Site definitions are already current (${result.info.version})."
                    }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _siteUpdateState.value = SiteUpdateUiState(
                    message = "Site update failed: ${error.message ?: "Network or database error."}",
                    error = true
                )
            }
        }

        companion object {
            private val EXPORT_FORMATS = setOf("txt", "csv", "json", "html")
        }
    }
}
