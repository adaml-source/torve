package com.torve.android.ui.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.player.PausedVideoDetails
import com.torve.android.ui.player.MobilePlayerControlsOverlay
import com.torve.android.ui.theme.TorveTheme
import com.torve.presentation.settings.ThemeMode
import com.torve.domain.model.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PauseOverlayDeviceTest {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun titleArtworkAndTextFallbackKeepAnAccessibleTransport() {
        val file = File(rule.activity.cacheDir, "title-art.png")
        val logo = Bitmap.createBitmap(720, 135, Bitmap.Config.ARGB_8888)
        Canvas(logo).drawText("NORTHSTAR", 4f, 115f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(255, 202, 81)
            typeface = Typeface.create("sans-serif-black", Typeface.ITALIC)
            textSize = 108f
        })
        file.outputStream().use { logo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        var art by mutableStateOf<String?>(file.toURI().toString())
        var resumed = false
        rule.setContent {
            TorveTheme(ThemeMode.DARK) {
                val item = MediaItem(id = "movie-qa", type = MediaType.MOVIE, title = "Northstar",
                    year = 2026, rating = 7.5, logoUrl = art)
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF17445F), Color(0xFF885432))))) {
                    PausedVideoDetails(item, item.title, null, null, "A pilot returns to her island after a winter at sea.",
                        240000L, 6180000L, 1f, false, com.torve.domain.model.RatingDisplayPrefs(), "test")
                    MobilePlayerControlsOverlay(title = item.title, badgeUrl = null, subtitle = null, isLivePlayback = false,
                        isFavorite = false, pictureFormatLabel = "Fit", showPictureFormatAction = true, showOrientationAction = true,
                        showGuideAction = false, showChannelListAction = false, castAvailable = false, isCasting = false,
                        showSubtitleAction = true, showAudioAction = true, showFavoriteAction = false, showSettingsAction = true,
                        showPlaybackTransport = true, isPlaying = false, currentPosition = 240000L, duration = 6180000L,
                        sliderPosition = .039f, isSeeking = false, seekPreviewPositionMs = 240000L, skipSegments = emptyList(),
                        voiceOverlayMessage = null, onBack = {}, onOpenPictureFormat = {}, onRotateOrientation = {},
                        onOpenGuide = {}, onOpenChannelList = {}, onOpenMenu = {}, onToggleFavorite = {},
                        onTogglePlayback = { resumed = true }, onSeekBack = {}, onSeekForward = {}, onOpenCast = {},
                        onOpenSubtitlePicker = {}, onOpenAudioPicker = {}, onSliderValueChange = {},
                        onSliderValueChangeFinished = {}, pausedStory = true)
                }
            }
        }
        rule.waitUntil(8000) { rule.onAllNodesWithContentDescription("Northstar").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("1h 39m", substring = true).assertIsDisplayed()
        val button = rule.onNodeWithContentDescription("Play").getUnclippedBoundsInRoot()
        val timeline = rule.onNode(SemanticsMatcher.keyIsDefined(
            androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo
        )).getUnclippedBoundsInRoot()
        check(button.bottom < timeline.top) { "Play button ends at " + button.bottom + ", seek bar starts at " + timeline.top }
        rule.captureGuide("phone-pause")
        rule.onNodeWithContentDescription("Play").performClick()
        rule.runOnIdle { check(resumed); art = null }
        rule.onAllNodesWithText("Northstar").assertCountEquals(2)
        file.delete()
    }
}
