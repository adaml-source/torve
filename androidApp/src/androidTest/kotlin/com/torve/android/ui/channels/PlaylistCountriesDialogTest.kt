package com.torve.android.ui.channels

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.repository.PlaylistCountry
import com.torve.presentation.channels.PlaylistCountrySetup
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PlaylistCountriesDialogTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun countriesAreTickedAndConfirmedByTouch() {
        var setup by mutableStateOf(PlaylistCountrySetup("A", listOf(
            PlaylistCountry("AT", 12, 4, 2), PlaylistCountry("DE", 48, 30, 21), PlaylistCountry("FR", 60, 33, 18),
            PlaylistCountry("OTHER", 9, 6, 0),
        ), setOf("DE"), firstImport = true))
        val confirmed = mutableListOf<Boolean>()
        compose.setContent {
            TorveTheme {
                PlaylistCountriesDialog(setup, onToggle = { code ->
                    setup = setup.copy(selected = if (code in setup.selected) setup.selected - code else setup.selected + code)
                }, onConfirm = { confirmed += it }, onDismiss = {})
            }
        }
        compose.onNodeWithTag("playlist_country_DE").assertIsOn()
        compose.onNodeWithTag("playlist_country_FR").assertIsOff().performClick().assertIsOn()
        compose.onNodeWithTag("playlist_countries_load").assertIsDisplayed()
        compose.onNodeWithTag("playlist_countries_everything").assertIsDisplayed()
        if (InstrumentationRegistry.getArguments().getString("screenshots") == "yes") {
            compose.waitForIdle()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.targetContext.openFileOutput("check-countries.png", Context.MODE_PRIVATE).use {
                instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.onNodeWithTag("playlist_countries_load").performClick()
        assertEquals(listOf(false), confirmed)
        compose.onNodeWithTag("playlist_country_DE").performClick()
        compose.onNodeWithTag("playlist_country_FR").performClick()
        compose.onNodeWithTag("playlist_countries_load").assertIsNotEnabled()
    }
}
