package com.torve.android.tv.components

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.detail.SourceLanguagePicker
import com.torve.android.ui.detail.rememberSourceLanguagePicker
import com.torve.android.ui.theme.TorveTheme
import com.torve.data.addon.ParsedStream
import com.torve.data.addon.StreamSortMode
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class TvSourceSessionRecoveryTest {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()
    private val english = ParsedStream("Fixture", "1080p", "Slow.Horses.S03E03.English.1080p",
        directUrl = "https://fixture.invalid/english.mkv", languages = listOf("EN"))

    @Test fun manualLanguageSurvivesEmptyResultsAndRefreshWithoutAutomaticTrackReaders() {
        var streams by mutableStateOf(listOf(english))
        var loading by mutableStateOf(false)
        lateinit var picker: SourceLanguagePicker
        rule.setContent {
            val current = rememberSourceLanguagePicker(streams, sessionKey = "show:3:3", autoInspect = false)
            current.preferredLanguage = "EN"
            SideEffect { picker = current }
            TorveTheme { TvStreamBrowser("Slow Horses · S03E03", current, StreamSortMode.DEFAULT, {}, loading,
                { tvStreamPresentation(it) }, {}, { _, _ -> }, {}) }
        }
        rule.runOnIdle { picker.language = "DE" }
        rule.onNodeWithTag("source_language_picker").assertTextContains("German")
        val initial = picker
        repeat(12) { index ->
            rule.runOnIdle { loading = true; streams = emptyList() }
            rule.runOnIdle { loading = false; streams = listOf(english.copy(directUrl = "https://fixture.invalid/$index.mkv")) }
            rule.runOnIdle {
                assertSame(initial, picker)
                assertEquals("DE", picker.effectiveLanguage)
                assertTrue(picker.visible.isEmpty())
                assertFalse(picker.checking)
                assertEquals(0, picker.unavailable)
            }
        }
        rule.onNodeWithTag("source_language_picker").assertTextContains("German")
        rule.onNodeWithText("Slow Horses · S03E03").assertIsDisplayed()
        rule.onNodeWithTag("tv.sources").captureToImage().asAndroidBitmap().let { bitmap ->
            File(rule.activity.cacheDir, "source-session-recovery.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}
