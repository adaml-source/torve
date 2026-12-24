package com.torve.android.tv.screens

import android.content.Context
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.test.TorveTestHostActivity
import com.torve.domain.repository.PlaylistCountry
import com.torve.presentation.channels.PlaylistCountrySetup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TvPlaylistCountriesTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var setup by mutableStateOf(PlaylistCountrySetup("A", listOf(
        PlaylistCountry("AT", 12, 4, 2), PlaylistCountry("DE", 48, 30, 21), PlaylistCountry("FR", 60, 33, 18),
        PlaylistCountry("GB", 55, 40, 25), PlaylistCountry("OTHER", 9, 6, 0), PlaylistCountry("TR", 31, 12, 9),
    ), setOf("DE"), firstImport = true))
    private val confirmed = mutableListOf<Boolean>()
    private var dismissed = 0

    private fun key(code: Int) {
        instrumentation.sendKeyDownUpSync(code)
        compose.waitForIdle()
    }

    private fun show() {
        // Test runs start in touch mode, where nothing can be highlighted; a TV remote never does.
        instrumentation.setInTouchMode(false)
        compose.setContent {
            TvPlaylistCountriesDialog(setup, onToggle = { code ->
                setup = setup.copy(selected = if (code in setup.selected) setup.selected - code else setup.selected + code)
            }, onConfirm = { confirmed += it }, onDismiss = { dismissed++ })
        }
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun oneOkLoadsTheTickedCountryAndTheListIsReachableByRemote() {
        show()
        compose.onNodeWithTag("playlist_countries_load").assertIsFocused()
        if (InstrumentationRegistry.getArguments().getString("screenshots") == "yes") {
            Thread.sleep(700)
            instrumentation.targetContext.openFileOutput("check-countries.png", Context.MODE_PRIVATE).use {
                instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithTag("playlist_country_DE").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(setOf("DE", "AT"), setup.selected)
        compose.onNodeWithTag("playlist_country_AT").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag("playlist_countries_load").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf(false), confirmed)
    }

    @Test fun fromTheBottomOfALongListBackAndRightReachTheButton() {
        setup = setup.copy(countries = java.util.Locale.getISOCountries().filter { it != "DE" }.take(80).map { PlaylistCountry(it, 3, 1, 1) } +
            PlaylistCountry("DE", 48, 30, 21))
        show()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        repeat(40) { key(KeyEvent.KEYCODE_DPAD_DOWN) }
        val row = compose.onNode(androidx.compose.ui.test.isFocused()).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.TestTag]
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag("playlist_countries_load").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithTag(row).assertIsFocused()
        key(KeyEvent.KEYCODE_BACK)
        compose.onNodeWithTag("playlist_countries_load").assertIsFocused()
        assertEquals(0, dismissed)
        key(KeyEvent.KEYCODE_BACK)
        assertEquals(1, dismissed)
    }

    @Test fun withoutAMatchTheRemoteStartsInTheList() {
        setup = setup.copy(selected = emptySet())
        show()
        compose.onNodeWithTag("playlist_country_FR").assertDoesNotOwnFocus()
        compose.onNodeWithTag("playlist_country_${firstCode()}").assertIsFocused()
    }

    private fun firstCode() = com.torve.android.ui.channels.playlistCountryOrder(setup, java.util.Locale.getDefault(), "Other").first().code

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertDoesNotOwnFocus() =
        assertFalse(fetchSemanticsNode().config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Focused) { false })

    @Test fun onlyAFocusedNameThatIsCutScrolls() {
        var focused by mutableStateOf(false)
        var name by mutableStateOf("DE: Bayerisches Fernsehen Süd Ultra HD HEVC Reserve 2")
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.width(130.dp).background(Color.Black).testTag("name")) { LiveName(name, 13, Color.White, focused, lines = 1) }
        }
        fun moves(): Boolean {
            compose.mainClock.advanceTimeBy(1_500)
            val before = compose.onNodeWithTag("name").captureToImage().asAndroidBitmap()
            compose.mainClock.advanceTimeBy(900)
            return !before.sameAs(compose.onNodeWithTag("name").captureToImage().asAndroidBitmap())
        }
        assertFalse("An unfocused name must stay still", moves())
        focused = true
        assertTrue("A focused long name must scroll", moves())
        name = "ZDF"
        assertFalse("A name that fits must stay still", moves())
    }
}
