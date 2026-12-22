package org.sherlockproject.android

import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DashboardUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun dashboardExplainsUsernameMatchLimitations() {
        composeRule.onNodeWithText("Username investigation").assertExists()
        composeRule.onNodeWithText(
            "A username match does not establish that profiles belong to the same person."
        ).assertExists()
    }
}
