package org.sherlockproject.android

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.sherlockproject.android.data.HistoryDatabase
import org.sherlockproject.android.data.InvestigationEntity
import org.sherlockproject.android.data.ProbeResultEntity
import org.sherlockproject.android.data.ResultStatus
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryDatabaseTest {
    @Test
    fun historyProgressResultsAndDeletionRemainDeviceLocal() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, HistoryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = database.historyDao()
            val investigation = InvestigationEntity(
                id = "test-investigation",
                usernames = "[\"alice\",\"bob\"]",
                startedAt = 10L
            )
            dao.insertInvestigation(investigation)
            dao.saveResult(
                ProbeResultEntity(
                    investigationId = investigation.id,
                    username = "alice",
                    siteName = "Example",
                    profileUrl = "https://example.test/alice",
                    status = ResultStatus.FOUND.name,
                    httpStatus = 200,
                    searchedAt = 20L,
                    details = null
                )
            )
            dao.updateProgress(investigation.id, checked = 1, found = 1, errors = 0, inconclusive = 0)
            dao.finish(investigation.id, finishedAt = 30L, state = "COMPLETED")

            val savedHistory = dao.observeInvestigations().first().single()
            assertEquals(1, savedHistory.checkedCount)
            assertEquals(1, savedHistory.foundCount)
            assertEquals("COMPLETED", savedHistory.state)
            assertEquals(1, dao.getResults(investigation.id).size)

            dao.clearHistory()

            assertEquals(emptyList<ProbeResultEntity>(), dao.getResults(investigation.id))
            assertEquals(emptyList<InvestigationEntity>(), dao.observeInvestigations().first())
            assertEquals(
                false,
                dao.recordResultIfInvestigationExists(
                    result = ProbeResultEntity(
                        investigationId = investigation.id,
                        username = "alice",
                        siteName = "Example",
                        profileUrl = "https://example.test/alice",
                        status = ResultStatus.FOUND.name,
                        httpStatus = 200,
                        searchedAt = 40L,
                        details = null
                    ),
                    checked = 2,
                    found = 2,
                    errors = 0,
                    inconclusive = 0
                )
            )
            assertEquals(emptyList<ProbeResultEntity>(), dao.getResults(investigation.id))
        } finally {
            database.close()
        }
    }
}
