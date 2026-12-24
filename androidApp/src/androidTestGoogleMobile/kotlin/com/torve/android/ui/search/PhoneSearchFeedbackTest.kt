package com.torve.android.ui.search

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PhoneSearchFeedbackTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun failedSearchUsesLocalizedMessageAndKeepsRetry() {
        var retries = 0
        compose.setContent {
            TorveTheme { PhoneSearchFeedback("error_search_failed", { retries++ }) }
        }
        compose.onNodeWithText("error_search_failed").assertDoesNotExist()
        compose.onNodeWithText(compose.activity.getString(R.string.error_search_failed)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.flow_try_again)).performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test fun keepsActionableProviderFeedback() {
        val message = "Connect a provider in Settings."
        compose.setContent { TorveTheme { PhoneSearchFeedback(message, {}) } }
        compose.onNodeWithText(message).assertIsDisplayed()
    }
}
