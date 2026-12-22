package org.sherlockproject.android

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import org.sherlockproject.android.data.ProbeResultEntity
import org.sherlockproject.android.ui.InvestigationViewModel
import org.sherlockproject.android.ui.ProfileDetailScreen

@RunWith(AndroidJUnit4::class)
class DashboardUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun dashboardExplainsUsernameMatchLimitations() {
        composeRule.onNodeWithText("Username investigation").assertIsDisplayed()
        composeRule.onNodeWithText(
            "A username match does not establish that profiles belong to the same person."
        ).assertIsDisplayed()
    }

    @Test
    fun profileDetailScreenShowsProbeInformation() {
        composeRule.setContent {
            ProfileDetailScreen(
                result = ProbeResultEntity(
                    investigationId = "test",
                    username = "alice",
                    siteName = "Example",
                    profileUrl = "https://example.test/alice",
                    status = "INCONCLUSIVE",
                    httpStatus = 429,
                    searchedAt = 1234L,
                    details = "Rate limited"
                ),
                onBack = {}
            )
        }

        composeRule.onNodeWithText("Profile details").assertIsDisplayed()
        composeRule.onNodeWithText("Username searched: alice").assertIsDisplayed()
        composeRule.onNodeWithText("Result: INCONCLUSIVE").assertIsDisplayed()
        composeRule.onNodeWithText("HTTP response: 429").assertIsDisplayed()
        composeRule.onNodeWithText("Rate limited").assertIsDisplayed()
    }

    @Test
    fun settingsExposeLimitsAndUpstreamSiteDatabaseManagement() {
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.onNodeWithText("Timeout (seconds)").assertIsDisplayed()
        composeRule.onNodeWithText("Concurrent requests (max 20)").assertIsDisplayed()
        composeRule.onNodeWithText("Delay between requests (ms)").assertIsDisplayed()
        composeRule.onNodeWithText("Update site definitions").assertIsDisplayed()

        composeRule.onNodeWithTag("setting-timeout")
            .performTextReplacement("121")
        composeRule.onNodeWithText("Timeout must be between 1 and 120 seconds.").assertIsDisplayed()

        composeRule.onNodeWithText("JSON").performClick()
        composeRule.onNodeWithText("Preferred export format: JSON").assertIsDisplayed()
    }

    @Test
    fun persistedSettingsRejectInvalidValues() {
        val viewModel = InvestigationViewModel(composeRule.activity.application as Application)
        val originalSettings = viewModel.settings
        val originalFormat = viewModel.preferredExportFormat.value
        val originalTheme = viewModel.darkTheme.value

        viewModel.updateSetting("timeout", 45)
        viewModel.updateSetting("timeout", 121)
        viewModel.updateSetting("concurrency", 21)
        viewModel.updateDelay(10_001)
        viewModel.updateExportFormat("json")
        viewModel.updateExportFormat("exe")
        viewModel.toggleTheme()

        val reloaded = InvestigationViewModel(composeRule.activity.application as Application)
        assertEquals(45, reloaded.settings.timeoutSeconds)
        assertEquals(originalSettings.maxConcurrentRequests, reloaded.settings.maxConcurrentRequests)
        assertEquals(originalSettings.delayMillis, reloaded.settings.delayMillis)
        assertEquals("json", reloaded.preferredExportFormat.value)
        assertEquals(!originalTheme, reloaded.darkTheme.value)

        viewModel.updateSetting("timeout", originalSettings.timeoutSeconds)
        viewModel.updateExportFormat(originalFormat)
        viewModel.toggleTheme()
    }
}
