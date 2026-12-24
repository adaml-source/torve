package com.torve.android.ui.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import org.junit.Rule
import org.junit.Test

class MobileErrorOverlayTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun terminalErrorNeverExposesTransportOverRecovery() {
        val title = compose.activity.getString(R.string.player_playback_error)
        val retry = compose.activity.getString(R.string.player_retry)
        val play = compose.activity.getString(R.string.common_play)
        val pause = compose.activity.getString(R.string.common_pause)
        compose.setContent {
            PlayerScreen(url = "", title = "Offline movie", mediaType = "movie", onBack = {})
        }
        fun checkRecovery() {
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithText(retry).assertIsDisplayed()
            compose.onNodeWithContentDescription(play).assertDoesNotExist()
            compose.onNodeWithContentDescription(pause).assertDoesNotExist()
        }
        checkRecovery()
        compose.onNodeWithText(retry).performClick()
        checkRecovery()
    }
}
