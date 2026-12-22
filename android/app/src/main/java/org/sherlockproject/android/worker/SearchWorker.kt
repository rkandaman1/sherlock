package org.sherlockproject.android.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.sherlockproject.android.data.HistoryDao
import org.sherlockproject.android.data.ProbeResultEntity
import org.sherlockproject.android.data.ResultStatus
import org.sherlockproject.android.data.SearchSettings
import org.sherlockproject.android.data.SherlockSearchEngine

class SearchWorker(
    context: Context,
    params: WorkerParameters,
    private val dao: HistoryDao,
    private val engine: SherlockSearchEngine
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val investigationId = inputData.getString(KEY_INVESTIGATION_ID)
            ?: return Result.failure(workDataOf(KEY_ERROR to "Missing investigation ID."))
        val usernames = runCatching { JSONArray(inputData.getString(KEY_USERNAMES).orEmpty()) }
            .getOrElse {
                dao.finish(investigationId, System.currentTimeMillis(), "FAILED")
                return Result.failure(workDataOf(KEY_ERROR to "Invalid username list."))
            }
        val settings = SearchSettings(
            timeoutSeconds = inputData.getInt(KEY_TIMEOUT, 15),
            maxConcurrentRequests = inputData.getInt(KEY_CONCURRENCY, 8),
            delayMillis = inputData.getLong(KEY_DELAY, 100)
        )
        var checked = 0
        var found = 0
        var errors = 0
        var inconclusive = 0
        val usernameList = (0 until usernames.length()).map(usernames::getString)

        return try {
            engine.searchBulk(usernameList, settings) { _, usernameIndex, result, completed, total ->
                if (isStopped) throw CancellationException("Search cancelled.")
                checked = completed
                if (result.status == ResultStatus.FOUND) found++
                if (result.status == ResultStatus.ERROR) errors++
                if (result.status == ResultStatus.INCONCLUSIVE) inconclusive++
                dao.recordResultIfInvestigationExists(
                    result = ProbeResultEntity(
                        investigationId = investigationId,
                        username = result.username,
                        siteName = result.siteName,
                        profileUrl = result.profileUrl,
                        status = result.status.name,
                        httpStatus = result.httpStatus,
                        searchedAt = result.searchedAt,
                        details = result.details
                    ),
                    checked = checked,
                    found = found,
                    errors = errors,
                    inconclusive = inconclusive
                )
                setProgress(
                    workDataOf(
                        KEY_CHECKED to checked,
                        KEY_TOTAL to total,
                        KEY_USERNAME_INDEX to usernameIndex,
                        KEY_USERNAME_COUNT to usernameList.size
                    )
                )
            }
            dao.finish(investigationId, System.currentTimeMillis(), "COMPLETED")
            Result.success()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                dao.finish(investigationId, System.currentTimeMillis(), "CANCELLED")
            }
            throw cancelled
        } catch (error: Exception) {
            dao.finish(investigationId, System.currentTimeMillis(), "FAILED")
            Result.failure(workDataOf(KEY_ERROR to (error.message ?: "Search failed.")))
        }
    }

    companion object {
        const val KEY_INVESTIGATION_ID = "investigation_id"
        const val KEY_USERNAMES = "usernames"
        const val KEY_TIMEOUT = "timeout"
        const val KEY_CONCURRENCY = "concurrency"
        const val KEY_DELAY = "delay"
        const val KEY_CHECKED = "checked"
        const val KEY_TOTAL = "total"
        const val KEY_USERNAME_INDEX = "username_index"
        const val KEY_USERNAME_COUNT = "username_count"
        const val KEY_ERROR = "error"

        @Volatile
        private var dependencies: (() -> Pair<HistoryDao, SherlockSearchEngine>)? = null

        fun initialize(provider: () -> Pair<HistoryDao, SherlockSearchEngine>) {
            dependencies = provider
        }

        fun factory(): androidx.work.WorkerFactory = object : androidx.work.WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters
            ): androidx.work.ListenableWorker? {
                if (workerClassName != SearchWorker::class.java.name) return null
                val (dao, engine) = dependencies?.invoke()
                    ?: error("SearchWorker dependencies were not initialized.")
                return SearchWorker(appContext, workerParameters, dao, engine)
            }
        }
    }
}
