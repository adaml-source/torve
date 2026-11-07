package com.torve.android.ui.home

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.*
import com.torve.presentation.watching.ContinueWatchingEntry
import com.torve.presentation.watching.WatchingEpisode
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MobileContinueWatchingManagementTest {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()
    private val show = MediaItem("tt5875444", tmdbId = 95480, type = MediaType.SERIES, title = "Slow Horses")
    private val next = ContinueWatchingEntry(show, season = 3, episode = 3, remainingAired = 4)

    @Test fun phoneOverflowRemovesAndTheDetailActionRestoresTheTitle() {
        var hidden by mutableStateOf(false)
        var sheet by mutableStateOf(false)
        rule.setContent {
            TorveTheme {
                Column {
                    ContinueWatchingCard(next, {}, onManage = { sheet = true })
                    TextButton(onClick = { sheet = true }, modifier = Modifier.testTag("details_manage")) { Text("Manage Continue Watching") }
                    if (sheet) ContinueWatchingManagementSheet(show, hidden, onChange = { hidden = !hidden; sheet = false }, onDismiss = { sheet = false })
                }
            }
        }
        rule.onNodeWithText("S3E3").assertIsDisplayed()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.continue_watching_manage)).performClick()
        rule.onNodeWithTag("continue_watching_visibility").assertTextContains(rule.activity.getString(R.string.tv_action_remove_continue)).performClick()
        rule.runOnIdle { assertTrue(hidden) }
        rule.onNodeWithTag("details_manage").performClick()
        rule.onNodeWithTag("continue_watching_visibility").assertTextContains(rule.activity.getString(R.string.tv_action_restore_continue)).performClick()
        rule.runOnIdle { assertFalse(hidden) }
        rule.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
            File(rule.activity.cacheDir, "phone-continue-watching.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun tappingThePhoneCardTargetsTheDisplayedEpisode() {
        var selected: WatchingEpisode? = null
        rule.setContent { TorveTheme { ContinueWatchingCard(next, { selected = next.asWatchingEpisodeOrNull() }) } }
        rule.onNodeWithTag("continue_watching_card:tt5875444").performClick()
        rule.runOnIdle {
            assertEquals(3, selected?.season); assertEquals(3, selected?.episode?.episodeNumber)
            assertFalse(requireNotNull(selected).resume)
            assertNull(requireNotNull(selected).positionMs)
        }
    }
}
