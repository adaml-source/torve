package com.torve.android.ui.player

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.espresso.Espresso.pressBack
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Isolated signed-out phone fixture. Dismissing a decision is not a Start Over action. */
class GuestResumeCancellationTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun backReturnsToDetailsWithoutStartingTheGuestMovie() {
        val visible = mutableStateOf(true)
        var returns = 0
        compose.setContent {
            if (visible.value) PlayerScreen(
                url = "http://127.0.0.1:1/unused.mp4",
                title = "Local trial",
                mediaId = "test-guest",
                mediaType = "movie",
                startPositionMs = 75_000L,
                guestExtension = true,
                onBack = { returns++; visible.value = false },
            )
        }
        compose.onNodeWithText(compose.activity.getString(R.string.player_resume)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.player_start_over)).assertIsDisplayed()
        pressBack()
        compose.runOnIdle { assertEquals(1, returns) }
    }
}
