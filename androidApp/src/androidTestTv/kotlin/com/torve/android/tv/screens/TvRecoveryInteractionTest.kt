package com.torve.android.tv.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.player.LivePlayerEngineId
import com.torve.android.player.PlaybackRuntimeInfo
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.tv.components.TvExpandedPosterMetadata
import com.torve.android.tv.components.TvNavRail
import com.torve.android.tv.focus.TvSettingsItemIds
import com.torve.android.tv.focus.rememberTvSettingsFocusStateMachine
import com.torve.android.tv.nav.TvRoutes
import com.torve.android.tv.nav.tvTopDestinations
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.RatingDisplayPrefs
import com.torve.presentation.settings.OptionalAppFeatures
import com.torve.presentation.settings.ThemeMode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Only on an empty isolated test profile. No sign-in, submission or live playback. */
@OptIn(ExperimentalTestApi::class)
class TvRecoveryInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    private fun press(tag: String, key: Key) {
        compose.onNodeWithTag(tag).assertIsFocused().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test fun allDestinationsKeepTheRemoteTargetAndAccessibleMediaServerName() {
        var activated: String? = null
        compose.setContent {
            val rail = remember { FocusRequester() }
            TvNavRail(tvTopDestinations, selectedRoute = TvRoutes.HOME, isExpanded = false,
                railFocusRequester = rail, preferredEntryRoute = TvRoutes.HOME,
                onRailFocusChanged = {}, onMoveToContent = { activated = it }, onNavigate = {})
        }
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.nav_media_servers))
            .assertIsDisplayed()
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val home = "tv_nav_item_${TvRoutes.HOME}"
        val bounds = compose.onNodeWithTag(home).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.top >= .05f * root.height - 1f)
        assertTrue(bounds.left >= .05f * root.width - 1f)
        press(home, Key.DirectionRight)
        compose.onAllNodes(isFocused()).assertCountEquals(1)
        press("tv_nav_item_${TvRoutes.MOVIES}", Key.Enter)
        assertEquals(TvRoutes.MOVIES, activated)
    }

    @Test fun initialSetupDoesNotRefreshAndConfiguredRetryFiresOnce() {
        var configured by mutableStateOf(false)
        var refresh = 0
        val selected = mutableListOf<TvSetupAction>()
        compose.setContent {
            TorveTheme(themeMode = ThemeMode.DARK) {
                TvHomeSetup(OptionalAppFeatures(), configured, failed = configured,
                    rail = remember { FocusRequester() }, requestEntry = true,
                    onFirstContentRequester = {}, onContentFocused = {},
                    onOpenSetup = { selected.add(it) }, onRefresh = { refresh++ }, onSkip = {})
            }
        }
        compose.onNodeWithTag("home.setup.REFRESH").assertDoesNotExist()
        press("home.setup.PLAYLIST", Key.Enter)
        assertEquals(listOf(TvSetupAction.PLAYLIST), selected)
        compose.runOnIdle { configured = true }
        compose.onNodeWithText(compose.activity.getString(R.string.tv_catalogue_failed)).assertIsDisplayed()
        compose.onNodeWithTag("home.setup.REFRESH").performClick()
        compose.runOnIdle { assertEquals(1, refresh) }
    }

    @Test fun emptyGuestLiveOpensTheLocalEditorAndBackReturnsToAdd() {
        var editing by mutableStateOf(false)
        var accountRequests = 0
        val add = compose.activity.getString(R.string.tv_settings_add_playlist_action)
        val restore = compose.activity.getString(R.string.tv_iptv_sign_in_action)
        val name = compose.activity.getString(R.string.tv_settings_playlist_name)
        compose.setContent {
            TorveTheme(themeMode = ThemeMode.DARK) {
                val rail = remember { FocusRequester() }
                if (!editing) {
                    TvIptvScreen(railFocusRequester = rail, onChannelPlay = {},
                        onProgrammePlayFromBeginning = { _, _, _ -> }, isSignedIn = false,
                        onAddPlaylist = { editing = true }, onOpenAccountSettings = { accountRequests++ },
                        onFirstContentRequester = {}, onContentFocused = {})
                } else {
                    TvSettingsScreen(railFocusRequester = rail, onFirstContentRequester = {}, onContentFocused = {},
                        settingsFocusController = rememberTvSettingsFocusStateMachine("local_add", TvSettingsCategory.LIBRARY),
                        openToChannelsTab = true, channelSettingsEntryItemId = TvSettingsItemIds.LIBRARY_ADD_PLAYLIST,
                        onChannelSettingsBack = { editing = false })
                }
            }
        }
        compose.waitUntil(timeoutMillis = 5_000L) { compose.onAllNodesWithText(add).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(restore).assertIsDisplayed()
        compose.onNodeWithText(add).assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithText(name).assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(add).assertIsFocused()
        assertEquals(0, accountRequests)
    }

    @Test fun episodeIdentityLivesOutsideTheMovingPlot() {
        val series = MediaItem(id = "s", type = MediaType.SERIES, title = "Station",
            overview = "Long synopsis ".repeat(100))
        compose.setContent {
            TorveTheme(themeMode = ThemeMode.DARK) {
                Box(Modifier.width(360.dp)) {
                    TvExpandedPosterMetadata(series, RatingDisplayPrefs(), showRatings = false,
                        pinTitle = true, episodeCode = "S2 E9")
                }
            }
        }
        val fixedRow = hasAnyAncestor(hasTestTag("catalog_preview_title:s"))
        compose.onNode(hasText("Station") and fixedRow).assertIsDisplayed()
        compose.onNode(hasText("S2 E9") and fixedRow).assertIsDisplayed()
        compose.onNodeWithTag("catalog_expanded_synopsis:s").assert(fixedRow.not())
    }

    @Test fun audioAndSubtitleDelaysAreIndependentAndBackRestoresTheOwner() {
        var audio by mutableIntStateOf(0)
        var subtitles by mutableIntStateOf(100)
        var dismissed = false
        compose.setContent {
            TorveTheme(themeMode = ThemeMode.DARK) {
                Box(Modifier.fillMaxSize().background(Color.Yellow)) {
                    LivePlaybackMenuOverlay(currentChannel = null, channelNumber = 1, currentProgramme = null,
                        videoResolution = "", audioCodec = "", isFavorite = false, pictureFormats = emptyList(),
                        selectedPictureFormatKey = "", audioTracks = emptyList(), subtitleTracks = emptyList(),
                        playbackRuntimeInfo = PlaybackRuntimeInfo(LivePlayerEngineId.EXOPLAYER),
                        sleepTimerMinutes = null, sleepTimerRemainingLabel = null, pipSupported = false,
                        multiviewAvailable = false, timeshiftAvailable = false, replayTimeshiftActive = false,
                        timeshiftPaused = false, liveOffsetMs = 0L, timeshiftPositionMs = 0L, timeshiftDurationMs = 0L,
                        selectedBufferPreset = LiveBufferPreset.MEDIUM, canStartFromBeginning = false, isPlaying = true,
                        subtitleDelayMs = subtitles, audioDelayMs = audio, externalInteractionId = 0L,
                        onDismiss = { dismissed = true }, onOpenChannelList = {}, onOpenGuide = {},
                        onOpenChannelInfo = {}, onToggleFavorite = {}, onReloadStream = {}, onEnterPip = {},
                        onToggleMultiview = {}, onToggleTimeshiftPause = {}, onGoLive = {}, onSeekTimeshift = {},
                        onStartFromBeginning = {}, onTogglePlayPause = {}, onStopPlayback = {},
                        onSetSubtitleDelay = { subtitles = it }, onSetAudioDelay = { audio = it },
                        onSelectPictureFormat = {}, onSelectAudioTrack = {}, onSelectSubtitleTrack = {},
                        onDisableSubtitles = {}, onSelectAudioOutputMode = {}, onSelectBufferSize = {},
                        onSelectSleepTimer = {}, onLock = {})
                }
            }
        }
        val control = "live-osd-control-"
        listOf("play_pause", "stop", "channels", "guide").forEach { press(control + it, Key.DirectionRight) }
        press(control + "audio", Key.Enter)
        press("live-osd-option-audio_delay", Key.Enter)
        press("tv_delay_value", Key.DirectionRight)
        assertEquals(50, audio)
        assertEquals(100, subtitles)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        press(control + "audio", Key.DirectionRight)
        press(control + "subtitles", Key.DirectionRight)
        press(control + "sync", Key.Enter)
        press("tv_delay_value", Key.DirectionLeft)
        assertEquals(50, audio)
        assertEquals(50, subtitles)
        val pixels = compose.onNodeWithTag("tv_delay_value").captureToImage().toPixelMap()
        val luminance = (0 until pixels.width).map { x -> pixels[x, pixels.height / 2].luminance() }.sorted()
        assertTrue((luminance.last() + .05f) / (luminance[luminance.size / 2] + .05f) >= 4.5f)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag(control + "sync").assertIsFocused()
        assertFalse(dismissed)
    }
}
