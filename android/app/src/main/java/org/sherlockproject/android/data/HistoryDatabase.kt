package org.sherlockproject.android.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.ColumnInfo
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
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
    @ColumnInfo(defaultValue = "0")
    val inconclusiveCount: Int = 0,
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

    @Query("UPDATE investigations SET checkedCount = :checked, foundCount = :found, errorCount = :errors, inconclusiveCount = :inconclusive WHERE id = :id")
    suspend fun updateProgress(id: String, checked: Int, found: Int, errors: Int, inconclusive: Int)

    @Query("UPDATE investigations SET completedAt = :finishedAt, state = :state WHERE id = :id")
    suspend fun finish(id: String, finishedAt: Long, state: String)

    @Query("SELECT * FROM investigations ORDER BY startedAt DESC")
    fun observeInvestigations(): Flow<List<InvestigationEntity>>

    @Query("SELECT * FROM probe_results WHERE investigationId = :id ORDER BY username, siteName")
    fun observeResults(id: String): Flow<List<ProbeResultEntity>>

    @Query("SELECT * FROM probe_results WHERE investigationId = :id ORDER BY username, siteName")
    suspend fun getResults(id: String): List<ProbeResultEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM investigations WHERE id = :id)")
    suspend fun hasInvestigation(id: String): Boolean

    @Transaction
    suspend fun recordResultIfInvestigationExists(
        result: ProbeResultEntity,
        checked: Int,
        found: Int,
        errors: Int,
        inconclusive: Int
    ): Boolean {
        if (!hasInvestigation(result.investigationId)) return false
        saveResult(result)
        updateProgress(result.investigationId, checked, found, errors, inconclusive)
        return true
    }

    @Query("DELETE FROM investigations")
    suspend fun clearInvestigations()

    @Query("DELETE FROM probe_results")
    suspend fun clearResults()

    @Transaction
    suspend fun clearHistory() {
        clearResults()
        clearInvestigations()
    }
}

@Database(
    entities = [InvestigationEntity::class, ProbeResultEntity::class],
    version = 2,
    exportSchema = false
)
abstract class HistoryDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao

    companion object {
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(database: androidx.sqlite.db.SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE investigations ADD COLUMN inconclusiveCount INTEGER NOT NULL DEFAULT 0"
                )
            }
        }
    }
}
