package org.sherlockproject.android.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "investigations")
data class InvestigationEntity(
    @PrimaryKey val id: String,
    val usernames: String,
    val startedAt: Long,
    val completedAt: Long? = null,
    val checkedCount: Int = 0,
    val foundCount: Int = 0,
    val errorCount: Int = 0,
    val state: String = "RUNNING"
)

@Entity(
    tableName = "probe_results",
    primaryKeys = ["investigationId", "username", "siteName"]
)
data class ProbeResultEntity(
    val investigationId: String,
    val username: String,
    val siteName: String,
    val profileUrl: String,
    val status: String,
    val httpStatus: Int?,
    val searchedAt: Long,
    val details: String?
)

@Dao
interface HistoryDao {
    @Insert
    suspend fun insertInvestigation(investigation: InvestigationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveResult(result: ProbeResultEntity)

    @Query("UPDATE investigations SET checkedCount = :checked, foundCount = :found, errorCount = :errors WHERE id = :id")
    suspend fun updateProgress(id: String, checked: Int, found: Int, errors: Int)

    @Query("UPDATE investigations SET completedAt = :finishedAt, state = :state WHERE id = :id")
    suspend fun finish(id: String, finishedAt: Long, state: String)

    @Query("SELECT * FROM investigations ORDER BY startedAt DESC")
    fun observeInvestigations(): Flow<List<InvestigationEntity>>

    @Query("SELECT * FROM probe_results WHERE investigationId = :id ORDER BY username, siteName")
    fun observeResults(id: String): Flow<List<ProbeResultEntity>>

    @Query("SELECT * FROM probe_results WHERE investigationId = :id ORDER BY username, siteName")
    suspend fun getResults(id: String): List<ProbeResultEntity>

    @Query("DELETE FROM investigations")
    suspend fun clearInvestigations()

    @Query("DELETE FROM probe_results")
    suspend fun clearResults()
}

@Database(
    entities = [InvestigationEntity::class, ProbeResultEntity::class],
    version = 1,
    exportSchema = false
)
abstract class HistoryDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
}
