package com.torve.android.ui.player

import com.torve.android.ui.community.parityLabel as localizedUiText

import com.torve.domain.model.extractTmdbIdOrNull
import com.torve.domain.model.extractImdbIdOrNull
import androidx.compose.ui.platform.LocalAccessibilityManager
import android.app.Activity
import android.util.Log
import android.os.SystemClock
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.annotation.OptIn
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.torve.android.R
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import com.torve.android.BuildConfig
import com.torve.android.player.AudioEqualizer
import com.torve.android.device.DeviceFormFactor
import com.torve.android.cast.CastService
import com.torve.android.player.DeviceCodecProbe
import com.torve.android.player.ExoPlayerEngine
import com.torve.android.player.OutputRetryBudget
import com.torve.android.player.PlaybackFailure
import com.torve.android.player.isDecoderAcquisitionFailure
import com.torve.android.player.hasConfirmedOutput
import com.torve.android.ui.navigation.playerMediaType
import com.torve.android.player.LiveAudioClientSurface
import com.torve.android.player.LiveAudioPathSnapshot
import com.torve.android.player.LivePlayerEngineId
import com.torve.android.player.MPVPlayerEngine
import com.torve.android.player.MPVView
import com.torve.android.player.TorvePlayerView
import com.torve.android.player.buildLiveAudioPathLog
import com.torve.android.player.clearPlayerSafely
import com.torve.android.player.setPlayerSafely
import com.torve.android.sync.SyncCoordinator
import com.torve.android.tv.settings.rememberTvReduceMotionPreference
import com.torve.android.voice.PlayerVoiceCommand
import com.torve.android.voice.PlayerVoiceCommandParser
import com.torve.android.voice.VoiceInputPhase
import com.torve.android.voice.rememberVoiceInputController
import com.torve.android.ui.sync.SyncDevicePickerDialog
import com.torve.android.ui.system.configureTorveEdgeToEdge
import com.torve.data.addon.ParsedStream
import com.torve.data.addon.playbackFileKey
import com.torve.data.addon.ContinuationPlaybackOutcome
import com.torve.data.addon.ContinuationRetryPlan
import com.torve.data.addon.ContinuationSelectionOrigin
import com.torve.data.addon.RankedContinuationSource
import com.torve.data.addon.SourceProfile
import com.torve.data.addon.SourceContinuationSession
import com.torve.data.addon.SourceContinuationSessionStore
import com.torve.data.addon.StreamRuntimeTelemetry
import com.torve.data.addon.StreamSelector
import com.torve.data.addon.StreamSelectionContext
import com.torve.data.addon.isAddonHostedUrl
import com.torve.data.stats.WatchSessionMediaIdentity
import com.torve.data.stats.WatchSessionRecorder
import com.torve.domain.model.DebridServiceType
import com.torve.domain.model.MediaType
import com.torve.domain.model.NextEpisodeMode
import com.torve.domain.model.Season
import com.torve.domain.model.SourceAccelerationContext
import com.torve.domain.model.SourceAccelerationRequest
import com.torve.domain.model.StartupCandidatesSnapshot
import com.torve.domain.model.StreamFetchPolicy
import com.torve.domain.model.WatchProgress
import com.torve.domain.model.extractImdbIdOrNull
import com.torve.domain.model.extractTmdbIdOrNull
import com.torve.data.subtitles.OpenSubtitlesClient
import com.torve.data.subtitles.RankedSubtitle
import com.torve.data.subtitles.SubtitleDiscoveryRequest
import com.torve.data.subtitles.SubtitleDiscoveryService
import com.torve.data.subtitles.SubtitleDownloadValidator
import com.torve.data.subtitles.INITIAL_PAGE_LIMIT
import com.torve.data.subtitles.MAX_PAGE_LIMIT
import com.torve.data.subtitles.languageInfo
import com.torve.data.subtitles.parseSubtitleRelease
import com.torve.domain.player.ExternalSubtitle
import com.torve.domain.player.NextEpisodeInfo
import com.torve.domain.player.PlayerEngine
import com.torve.domain.player.StartupPlaybackPolicy
import com.torve.domain.player.PlaybackSegmentEngine
import com.torve.domain.player.SegmentActionMode
import com.torve.domain.player.PlayerListener
import com.torve.domain.player.PlayerState
import com.torve.domain.player.TrackDescription
import com.torve.domain.repository.AddonRepository
import com.torve.domain.repository.MetadataRepository
import com.torve.domain.repository.StreamRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.WatchProgressRepository
import com.torve.domain.telemetry.StreamPathDiagnostics
import com.torve.domain.telemetry.StreamPathTelemetryContext
import com.torve.domain.telemetry.StreamPlaybackPath
import com.torve.domain.telemetry.TelemetryEmitter
import com.torve.presentation.channels.ChannelsViewModel
import com.torve.presentation.player.TraktScrobbler
import com.torve.presentation.settings.SettingsViewModel
import com.torve.presentation.streampicker.StreamFallbackOrdering
import com.torve.platform.NetworkMonitor
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject
import kotlin.math.absoluteValue

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    url: String,
    fallbackUrl: String = "",
    autoSourceSelection: Boolean = false,
    title: String = "",
    mediaId: String = "",
    mediaType: String = "movie",
    posterUrl: String = "",
    backdropUrl: String = "",
    seasonNumber: Int? = null,
    episodeNumber: Int? = null,
    episodeName: String = "",
    showTmdbId: Int? = null,
    showImdbId: String? = null,
    startPositionMs: Long = 0L,
    onVoiceSearchCommand: ((String) -> Unit)? = null,
    onBack: () -> Unit,
    onStop: (() -> Unit)? = null,
    watchProgressRepo: WatchProgressRepository = koinInject(),
    metadataRepo: MetadataRepository = koinInject(),
    streamRepo: StreamRepository = koinInject(),
    streamSelector: StreamSelector = koinInject(),
    addonRepo: AddonRepository = koinInject(),
    channelsViewModel: ChannelsViewModel = koinInject(),
    settingsViewModel: SettingsViewModel = koinInject(),
    syncCoordinator: SyncCoordinator = koinInject(),
    traktScrobbler: TraktScrobbler = koinInject(),
    prefsRepo: PreferencesRepository = koinInject(),
    openSubtitlesClient: OpenSubtitlesClient = koinInject(),
    telemetry: TelemetryEmitter = koinInject(),
    watchSessionRecorder: WatchSessionRecorder = koinInject(),
    networkMonitor: NetworkMonitor = koinInject(),
    guestExtension: Boolean = false,
    detailMovieBookmarkOwner: String? = null,
) {
    // Titles/channels are restricted before source selection. FamilyAppGate
    // stops the active player when the profile or its restrictions change.

    val isReplayPlayback = mediaId.startsWith("web-replay:")
    val replayStore: com.torve.data.replays.ReplayPlaybackStore = koinInject()
    val replayIds: com.torve.data.auth.UserIdProvider = koinInject()
    val replayOwner = remember(url, mediaId) { replayIds.currentDataUserId() }
    val replayRequestHeaders = remember(url, replayOwner) { if (isReplayPlayback) replayStore.consumeHeaders(url) else null }
    var replayOutputObserved by remember(url, mediaId) { mutableStateOf(false) }
    val context = LocalContext.current
    val playbackSegmentEngine: PlaybackSegmentEngine = koinInject()
    val voiceInputUnavailableFallback = context.getString(R.string.voice_input_unavailable)
    val configuration = LocalConfiguration.current
    val isTv = remember(context) { DeviceFormFactor.isTv(context) }
    val enablePhoneAutoRotation = !isTv && configuration.smallestScreenWidthDp < 600
    // MPV remains unstable on Samsung/Android mobile teardown paths and can still
    // SIGABRT inside vo_mediacodec_embed when the window surface disappears.
    // Prefer ExoPlayer on phones/tablets to avoid the native WinID crash class.
    val forceExoPlayerOnMobile = !isTv
    // Wait for the Details bookmark choice before opening a movie. Starting the
    // decoder here can leave a moving clock behind a black surface on re-entry.
    val guestBookmark = guestExtension && !isTv && mediaType == "movie" &&
        replayIds.currentUserIdOrNull() == null && startPositionMs > 0L
    val detailMovieBookmark = detailMovieBookmarkOwner != null
    val signedMovieBookmark = detailMovieBookmark && !guestExtension && !isTv && !isReplayPlayback &&
        mediaType == "movie" && seasonNumber == null && episodeNumber == null && startPositionMs > 0L &&
        detailMovieBookmarkOwner == replayOwner && replayIds.currentDataUserIdOrNull() == replayOwner
    // A profile change during the prompt must never become an implicit Start Over.
    if (detailMovieBookmark && !signedMovieBookmark) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    // TV VOD must wait for an explicit choice before creating the engine or a watch session.
    val tvBookmark = isTv && !isReplayPlayback && startPositionMs >= 20_000L &&
        (mediaType == "movie" || mediaType == "tv" || mediaType == "series")
    val chooseBeforeOpen = guestBookmark || signedMovieBookmark || tvBookmark
    var movieChoice by remember(url, mediaId, startPositionMs, replayOwner) {
        mutableStateOf<Long?>(if (startPositionMs < 20_000L) startPositionMs else null)
    }
    if (chooseBeforeOpen && movieChoice == null) {
        if (tvBookmark) {
            // The retained card is hidden on this route. Do not leave its audio playing.
            LaunchedEffect(url, mediaId) { ActivePlaybackState.stopAndClear() }
        }
        fun choose(positionMs: Long) {
            if (tvBookmark && replayIds.currentDataUserId() != replayOwner) onBack()
            else movieChoice = positionMs
        }
        ResumePlaybackPrompt(
            isTv = isTv, title = title, resumeTargetMs = startPositionMs,
            onResume = { choose(startPositionMs) },
            onStartOver = { choose(0L) },
            onDismiss = onBack,
        )
        return
    }
    val isLiveChannelPlayback = mediaType.equals("live", ignoreCase = true)

    // Google Cast (injected; no-op on Amazon builds)
    val castService: CastService = koinInject()
    val castAvailable = castService.isAvailable

    // Keep playback immersive, but let phones start in portrait and follow user rotation.
    DisposableEffect(enablePhoneAutoRotation) {
        val activity = context as? Activity ?: return@DisposableEffect onDispose {}
        val window = activity.window
        val controller = configureTorveEdgeToEdge(window, window.decorView)

        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            WindowCompat.setDecorFitsSystemWindows(window, true)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val scope = rememberCoroutineScope()
    val syncState by syncCoordinator.state.collectAsState()
    var isPlaying by remember { mutableStateOf(false) }
    var playedVideo by remember { mutableStateOf(false) }
    var waitingForOutput by remember { mutableStateOf(true) }
    var currentPosition by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var activeItemIsSeekable by remember { mutableStateOf(false) }
    // isInPipMode is a Compose mutableStateOf — reads trigger recomposition automatically.
    val isInPip = ActivePlaybackState.isInPipMode
    var showControls by remember { mutableStateOf(!tvBookmark) }
    val controlsReveal = remember { TvControlsReveal() }
    val mobileOrientation = rememberMobilePlaybackOrientation(isTv, enablePhoneAutoRotation)
    // Hide controls in PiP; restore when leaving PiP.
    LaunchedEffect(isInPip) {
        if (isInPip) {
            showControls = false
        } else {
            // Re-apply immersive mode when exiting PiP back to fullscreen.
            val activity = context as? Activity
            if (activity != null) {
                val window = activity.window
                val controller = configureTorveEdgeToEdge(window, window.decorView)
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }
    var sliderPosition by remember { mutableFloatStateOf(0f) }
    var isSeeking by remember { mutableStateOf(false) }
    var showSynopsis by remember { mutableStateOf(false) }
    var synopsis by remember { mutableStateOf<com.torve.presentation.apple.ApplePlaybackSynopsis?>(null) }
    var synopsisLoading by remember { mutableStateOf(false) }
    var synopsisSpoilersHidden by remember { mutableStateOf(false) }
    var showTrackDialog by remember { mutableStateOf(false) }
    var trackDialogSubtitlesOnly by remember { mutableStateOf(true) }
    var subtitleFetchState by remember { mutableStateOf<SubtitleFetchState>(SubtitleFetchState.Idle) }
    var showSubtitleSearch by remember { mutableStateOf(false) }
    var pendingSubtitleAutoSelect by remember { mutableStateOf(false) }
    var backKeyDownAtMs by remember { mutableLongStateOf(0L) }
    val backLongPressJob = remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var showAudioDelayDialog by remember { mutableStateOf(false) }
    var showSubtitleDelayDialog by remember { mutableStateOf(false) }
    var showPictureFormatPicker by remember { mutableStateOf(false) }
    var subtitleTracks by remember { mutableStateOf<List<TrackDescription>>(emptyList()) }
    var audioTracks by remember { mutableStateOf<List<TrackDescription>>(emptyList()) }
    var useMpv by remember { mutableStateOf(false) }
    var mpvSurfaceReady by remember { mutableStateOf(false) }
    var mpvView by remember { mutableStateOf<MPVView?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var codecFallbackUsed by remember { mutableStateOf(false) }
    var automaticRetries by remember { mutableStateOf(OutputRetryBudget(2, 30_000)) }
    var codecFallbackInProgress by remember { mutableStateOf(false) }
    var playerExitInFlight by remember { mutableStateOf(false) }
    var retainPlaybackOnExit by remember { mutableStateOf(false) }
    var exitSnapshotPositionMs by remember { mutableLongStateOf(-1L) }
    var exitSnapshotDurationMs by remember { mutableLongStateOf(-1L) }
    var audioDelayMs by remember { mutableIntStateOf(0) }
    var subtitleDelayMs by remember { mutableIntStateOf(0) }
    var showEqualizerSheet by remember { mutableStateOf(false) }
    var showDevicePicker by remember { mutableStateOf(false) }
    var mobileSheetStack by remember { mutableStateOf<List<MobilePlaybackSheet>>(emptyList()) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var pictureFormat by remember { mutableStateOf(PlayerPictureFormat.SOURCE) }
    var activeReplayProgramme by remember { mutableStateOf<com.torve.domain.model.EpgProgramme?>(null) }
    var liveBufferDurationMs by remember { mutableIntStateOf(ExoPlayerEngine.DEFAULT_LIVE_BUFFER_MS) }
    var audioEqualizer by remember { mutableStateOf<AudioEqualizer?>(null) }
    var exoPlayerView by remember { mutableStateOf<TorvePlayerView?>(null) }
    fun detachExoPlayerView() {
        exoPlayerView?.clearPlayerSafely("mobile_player_detach")
        exoPlayerView = null
    }
    var topMenuFocusTick by remember { mutableIntStateOf(0) }
    var lastTopMenuFocusTarget by remember { mutableStateOf(TopMenuFocusTarget.BACK) }
    var seekRepeatDirection by remember { mutableIntStateOf(0) }
    var seekRepeatCount by remember { mutableIntStateOf(0) }
    var seekRepeatLastAtMs by remember { mutableLongStateOf(0L) }
    var seekRepeatTargetMs by remember { mutableLongStateOf(-1L) }
    var tvSeekFeedbackVisible by remember { mutableStateOf(false) }
    var tvSeekFeedbackDeltaMs by remember { mutableLongStateOf(0L) }
    var tvSeekFeedbackTargetMs by remember { mutableLongStateOf(0L) }
    var tvSeekFeedbackCurrentMs by remember { mutableLongStateOf(0L) }
    var tvSeekFeedbackInteractionAtMs by remember { mutableLongStateOf(0L) }
    val resumePromptInitialPositionMs = remember(url, mediaId, startPositionMs) {
        if (guestExtension || detailMovieBookmark || tvBookmark) 0L else startPositionMs.coerceAtLeast(0L)
    }
    var pendingStartPositionMs by remember(url, mediaId, startPositionMs) { mutableLongStateOf(0L) }
    var showResumePrompt by remember(url, mediaId, startPositionMs) {
        mutableStateOf(resumePromptInitialPositionMs >= 20_000L)
    }
    var initialStartPositionConsumed by remember(url, mediaId, startPositionMs) { mutableStateOf(false) }
    // Focus coordinator: state-driven focus management for TV playback.
    // Each region owns its own FocusRequesters; the coordinator mediates
    // inter-region navigation so no cross-tree requester references exist.
    val focusCoordinator = rememberPlaybackFocusCoordinator()
    val playerRootFocusRequester = remember { FocusRequester() }

    // Mutable episode state — updated when swapping to next episode
    var currentSeasonNumber by remember { mutableStateOf(seasonNumber) }
    var currentEpisodeNumber by remember { mutableStateOf(episodeNumber) }
    var currentUrl by remember { mutableStateOf(url) }
    var currentTitle by remember { mutableStateOf(title) }
    var currentPosterUrl by remember { mutableStateOf(posterUrl) }
    var currentWatchSessionId by remember { mutableStateOf<String?>(null) }
    val mobileActiveSheet = mobileSheetStack.lastOrNull()
    val inLiveBrowser = !isTv && (mobileActiveSheet == MobilePlaybackSheet.Guide || mobileActiveSheet == MobilePlaybackSheet.ChannelList)
    val inGuide = mobileActiveSheet == MobilePlaybackSheet.Guide
    var autoFallbackInProgress by remember { mutableStateOf(false) }
    var currentStreamHostKey by remember { mutableStateOf(StreamRuntimeTelemetry.keyForUrl(url)) }
    // These holders must remain stable for the lifetime of the engine listener.
    // Re-keying them by URL leaves DisposableEffect(engine)'s listener writing
    // into the previous holder after an in-player episode rollover.
    var healthWindowStartedAtMs by remember { mutableLongStateOf(0L) }
    var firstFrameAtMs by remember { mutableLongStateOf(0L) }
    var earlyRebufferCount by remember { mutableIntStateOf(0) }
    var earlyRebufferDurationMs by remember { mutableLongStateOf(0L) }
    var inBufferingWindow by remember { mutableStateOf(false) }
    var bufferStartedAtMs by remember { mutableLongStateOf(0L) }
    var bufferingAttributedToUserSeek by remember { mutableStateOf(false) }
    var earlyFallbackTriggered by remember { mutableStateOf(false) }
    var seekSuppressionUntilMs by remember { mutableLongStateOf(0L) }
    var pendingAutoFallbackResumePositionMs by remember { mutableLongStateOf(-1L) }
    var pendingAutoFallbackResumeDeadlineMs by remember { mutableLongStateOf(0L) }
    var attemptedAutoStreamKeys by remember(mediaId, seasonNumber, episodeNumber, url) {
        mutableStateOf<Set<String>>(emptySet())
    }
    var continuationAutoplayActive by remember { mutableStateOf(false) }
    var continuationRetryPlan by remember { mutableStateOf<ContinuationRetryPlan?>(null) }

    val earlyHealthWindowMs = 35_000L
    val earlyStartupTimeoutMs = 9_000L
    val earlyRebufferCountThreshold = 2
    val earlyRebufferDurationThresholdMs = 6_000L

    fun streamKey(stream: ParsedStream): String {
        return playerStreamKey(stream)
    }

    fun resetPlaybackHealthWindow() {
        healthWindowStartedAtMs = SystemClock.elapsedRealtime()
        firstFrameAtMs = 0L
        earlyRebufferCount = 0
        earlyRebufferDurationMs = 0L
        inBufferingWindow = false
        bufferStartedAtMs = 0L
        bufferingAttributedToUserSeek = false
        earlyFallbackTriggered = false
        seekSuppressionUntilMs = 0L
    }

    fun seekSuppressionWindowFor(deltaMs: Long? = null): Long {
        val absoluteDelta = deltaMs?.absoluteValue ?: 0L
        return when {
            absoluteDelta >= 10 * 60_000L -> 13_000L
            absoluteDelta >= 5 * 60_000L -> 11_000L
            absoluteDelta >= 60_000L -> 9_000L
            else -> 7_000L
        }
    }

    fun markUserSeekActivity(deltaMs: Long? = null) {
        val nowMs = SystemClock.elapsedRealtime()
        val extensionMs = seekSuppressionWindowFor(deltaMs)
        seekSuppressionUntilMs = maxOf(seekSuppressionUntilMs, nowMs + extensionMs)
    }

    fun adjustingAudioDelay() = showAudioDelayDialog ||
        (mobileSheetStack.lastOrNull() as? MobilePlaybackSheet.Picker)?.type == MobilePlaybackPicker.AUDIO_DELAY

    fun isSeekSuppressionActive(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        return nowMs <= seekSuppressionUntilMs
    }

    // Season data for next-episode calculation
    var loadedSeasons by remember { mutableStateOf<List<Season>>(emptyList()) }

    // Next episode overlay state
    var nextEpisodeInfo by remember { mutableStateOf<NextEpisodeInfo?>(null) }
    var showNextEpisodeOverlay by remember { mutableStateOf(false) }
    var nextEpisodeCountdown by remember { mutableIntStateOf(15) }
    var nextEpisodeCancelled by remember { mutableStateOf(false) }
    var isResolvingNextEpisode by remember { mutableStateOf(false) }
    var completionDetected by remember { mutableStateOf(false) }

    // Source-specific structural timeline. Session intent lives in the state machine.
    val segmentController = remember { PlaybackSegmentRuntimeController() }
    val skipSegments = segmentController.segments
    val activeSkipSegment = segmentController.activeSkipSegment
    val segmentUiState = segmentController.uiState

    // Trakt scrobble state
    val channelsState by channelsViewModel.state.collectAsState()
    val settingsState by settingsViewModel.state.collectAsState()
    LaunchedEffect(showSynopsis, mediaId, currentSeasonNumber, currentEpisodeNumber, settingsState.personalDataUserId, settingsState.appLanguage) {
        synopsis = null
        if (showSynopsis) {
            synopsisLoading = true
            try {
                synopsisSpoilersHidden = prefsRepo.getString(com.torve.presentation.watching.KEY_HIDE_UNWATCHED_SPOILERS) == "true"
                val dataOwner = org.koin.java.KoinJavaComponent.getKoin().get<com.torve.data.auth.UserIdProvider>().currentDataUserId()
                val kind = if (mediaType == "tv" || mediaType == "series") com.torve.domain.model.MediaType.SERIES else com.torve.domain.model.MediaType.MOVIE
                val cached = PlaybackMetadataStore.snapshot(dataOwner, mediaId, kind)
                val seed = cached?.mediaItem ?: com.torve.domain.model.MediaItem(id = mediaId, title = if (kind == com.torve.domain.model.MediaType.SERIES) title else currentTitle,
                    type = kind, tmdbId = showTmdbId ?: mediaId.extractTmdbIdOrNull(), imdbId = showImdbId ?: mediaId.extractImdbIdOrNull())
                val fallback = PlaybackMetadataStore.synopsis(dataOwner, mediaId, kind, currentSeasonNumber, currentEpisodeNumber)
                synopsis = fallback
                synopsis = com.torve.presentation.apple.AppleNativeFeatures(org.koin.java.KoinJavaComponent.getKoin())
                    .fullSynopsis(seed, currentSeasonNumber, currentEpisodeNumber, fallback?.overview.orEmpty())
            } finally { synopsisLoading = false }
        }
    }

    val traktAccessToken = settingsState.traktAccessToken
    val traktScrobbleEnabled = settingsState.traktScrobbleEnabled
    // Resolve the TMDB id for this play session. For IMDB-only addons the
    // mediaId is e.g. "tt31810018" which has no embedded TMDB id — without
    // resolution, Trakt scrobble would silently no-op (canScrobble stays false)
    // and the title never appears in Trakt history. We call TMDB /find and
    // patch the tmdb id as soon as it lands.
    val rawTmdbFromMediaId = mediaId.extractTmdbIdOrNull() ?: 0
    var resolvedTmdbId by remember(mediaId, showTmdbId, showImdbId) {
        mutableStateOf(showTmdbId?.takeIf { it > 0 } ?: rawTmdbFromMediaId)
    }
    LaunchedEffect(mediaId, showTmdbId, showImdbId, mediaType) {
        if (resolvedTmdbId > 0) return@LaunchedEffect
        val imdb = showImdbId?.takeIf { it.startsWith("tt") }
            ?: mediaId.extractImdbIdOrNull()
            ?: return@LaunchedEffect
        runCatching {
            val preferredType = if (mediaType.equals("series", true) || mediaType.equals("tv", true)) "tv" else "movie"
            metadataRepo.findByImdbId(imdb, preferredType)
        }.getOrNull()?.tmdbId?.takeIf { it > 0 }?.let { resolvedTmdbId = it }
    }
    val tmdbId = resolvedTmdbId
    val parsedMediaType = MediaType.fromString(mediaType)
    fun currentWatchSessionIdentity(): WatchSessionMediaIdentity? {
        if (isReplayPlayback) return null
        val isSeries = parsedMediaType == MediaType.SERIES
        val resolvedMediaId = if (isSeries) {
            showTmdbId?.takeIf { it > 0 }?.toString()
                ?: showImdbId?.takeIf { it.isNotBlank() }
                ?: mediaId.takeIf { it.isNotBlank() }
                ?: tmdbId.takeIf { it > 0 }?.toString()
        } else {
            mediaId.takeIf { it.isNotBlank() }
                ?: tmdbId.takeIf { it > 0 }?.toString()
                ?: showImdbId?.takeIf { it.isNotBlank() }
        } ?: return null
        return WatchSessionMediaIdentity(
            mediaId = resolvedMediaId,
            mediaType = parsedMediaType,
            title = currentTitle.ifBlank { title },
            showId = if (isSeries) resolvedMediaId else null,
            showTitle = if (isSeries) title.ifBlank { currentTitle } else null,
            seasonNumber = currentSeasonNumber,
            episodeNumber = currentEpisodeNumber,
            posterUrl = currentPosterUrl.takeIf { it.isNotBlank() } ?: posterUrl.takeIf { it.isNotBlank() },
            backdropUrl = backdropUrl.takeIf { it.isNotBlank() },
            tmdbId = tmdbId.takeIf { it > 0 },
            imdbId = showImdbId?.takeIf { it.isNotBlank() } ?: mediaId.extractImdbIdOrNull(),
        )
    }
    val voiceCommandNotRecognizedLabel = "Voice command not recognized"
    val voiceCommandPlayLabel = "Play"
    val voiceCommandPauseLabel = "Pause"
    val voiceCommandForwardLabel = "Forward 10 seconds"
    val voiceCommandRewindLabel = "Rewind 10 seconds"
    val voiceCommandSearchLabel: (String) -> String = { query ->
        "Search: $query"
    }
    val playbackPrefsKey = remember(mediaType, mediaId, showTmdbId, showImdbId, title, url) {
        buildPlayerPlaybackPrefsKey(
            mediaType = mediaType,
            mediaId = mediaId,
            showTmdbId = showTmdbId,
            showImdbId = showImdbId,
            title = title,
            url = url,
        )
    }
    var playbackPrefsLoaded by remember(playbackPrefsKey) { mutableStateOf(false) }
    val trackPrefsKey = remember(playbackPrefsKey) { "${playbackPrefsKey}_tracks" }
    var trackPrefsLoaded by remember(trackPrefsKey) { mutableStateOf(false) }
    var preferredAudioTrackTag by remember(trackPrefsKey) { mutableStateOf<String?>(null) }
    var preferredSubtitleTrackTag by remember(trackPrefsKey) { mutableStateOf<String?>(null) }
    var subtitlesPreferredEnabled by remember(trackPrefsKey) { mutableStateOf(true) }
    var audioChosenManually by remember(currentUrl) { mutableStateOf(false) }
    var subtitleChosenManually by remember(currentUrl) { mutableStateOf(false) }
    var serverInitialTracks by remember { mutableStateOf<com.torve.android.files.ServerInitialTracks?>(null) }
    var serverInitialUrl by remember { mutableStateOf<String?>(null) }
    var serverAudioApplied by remember { mutableStateOf(false) }
    var serverSubtitleApplied by remember { mutableStateOf(false) }
    val sourceTrackInspector = org.koin.compose.koinInject<com.torve.android.player.AndroidSourceTrackInspector>()
    val playbackTrackOwner = remember(currentUrl) { sourceTrackInspector.owner() }
    val selectedSourceLanguage = remember(currentUrl) { sourceTrackInspector.languageFor(currentUrl) }

    // Helper to check if scrobbling should fire
    val canScrobble = !isReplayPlayback && traktScrobbleEnabled && traktAccessToken.isNotBlank() && tmdbId > 0

    var plexQuality by remember(url, mediaId) { mutableStateOf<PlexQualitySession?>(null) }
    val visibleTopMenuTargets = buildList {
        add(TopMenuFocusTarget.BACK)
        if (!isLiveChannelPlayback) add(TopMenuFocusTarget.SYNOPSIS)
        if (castAvailable) add(TopMenuFocusTarget.CAST)
        if (!isTv) add(TopMenuFocusTarget.HANDOFF)
        if (!isTv) add(TopMenuFocusTarget.VOICE)
        add(TopMenuFocusTarget.SUBTITLE_TRACKS)
        add(TopMenuFocusTarget.AUDIO_TRACKS)
        add(TopMenuFocusTarget.AUDIO_DELAY)
        if (audioEqualizer != null) add(TopMenuFocusTarget.EQUALIZER)
        if (isTv && plexQuality != null) add(TopMenuFocusTarget.QUALITY)
        if (isTv) add(TopMenuFocusTarget.PICTURE_FORMAT)
        add(TopMenuFocusTarget.SPEED)
    }

    fun topMenuNeighbor(target: TopMenuFocusTarget, delta: Int): TopMenuFocusTarget {
        val size = visibleTopMenuTargets.size
        if (size <= 0) return TopMenuFocusTarget.BACK
        val index = visibleTopMenuTargets.indexOf(target).takeIf { it >= 0 } ?: 0
        val neighborIndex = PlayerNavigationMath.cyclicIndex(index, size, delta)
        return visibleTopMenuTargets[neighborIndex]
    }

    // Create the player engine once (not keyed on URL for in-place swaps).
    // On TV: always use ExoPlayer — MPV's vo_mediacodec_embed SIGABRTs when
    // the Compose AndroidView hasn't attached a surface yet (WinID == 0).
    val retainedEngine = remember(url) {
        if (chooseBeforeOpen) {
            // An explicit choice from Details must also win for the same URL.
            ActivePlaybackState.stopAndClear()
            null
        } else ActivePlaybackState.takeRetainedEngine(url)
    }
    val restoredRetainedPlayback = retainedEngine != null
    val engine = remember(forceExoPlayerOnMobile, retainedEngine) {
        if (retainedEngine != null) {
            retainedEngine as PlayerEngine
        } else if (isTv || forceExoPlayerOnMobile || mediaId.startsWith("webdav:")) {
            val exoEngine = ExoPlayerEngine(context)
            exoEngine.initialize()
            exoEngine as PlayerEngine
        } else {
            try {
                val mpvEngine = MPVPlayerEngine(context)
                if (mpvEngine.initialize()) {
                    useMpv = true
                    mpvEngine as PlayerEngine
                } else {
                    val exoEngine = ExoPlayerEngine(context)
                    exoEngine.initialize()
                    exoEngine as PlayerEngine
                }
            } catch (e: Exception) {
                android.util.Log.e("Player", "MPV init failed, falling back to ExoPlayer", e)
                val exoEngine = ExoPlayerEngine(context)
                exoEngine.initialize()
                exoEngine as PlayerEngine
            }
        }
    }

    val playbackAuthentication = remember(engine) {
        (engine as? ExoPlayerEngine)?.playbackRequestAuthentication
            ?: com.torve.android.files.PlaybackRequestAuthentication()
    }

    // The source-aware browser attaches only a validated candidate. The list
    // is cleared whenever the active source fingerprint or episode changes.
    var externalSubtitles by remember { mutableStateOf<List<ExternalSubtitle>>(emptyList()) }
    var downloadedSubtitleFile by remember { mutableStateOf<File?>(null) }
    var subtitleDownloadJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(downloadedSubtitleFile) {
        val file = downloadedSubtitleFile
        onDispose { file?.delete() }
    }

    val playbackMetadata = PlaybackMetadataStore.snapshot(replayOwner, mediaId, parsedMediaType)
    val runtimeMinutes = when (parsedMediaType) {
        MediaType.MOVIE -> playbackMetadata?.mediaItem?.runtime
        MediaType.SERIES -> sequenceOf(
            playbackMetadata?.seasonDetail,
            loadedSeasons.firstOrNull { it.seasonNumber == currentSeasonNumber },
        ).filterNotNull().filter { it.seasonNumber == currentSeasonNumber }
            .flatMap { it.episodes.asSequence() }
            .firstNotNullOfOrNull { episode ->
                episode.runtime?.takeIf { episode.episodeNumber == currentEpisodeNumber && it > 0 }
            }
    }
    val expectedRuntimeMs = runtimeMinutes?.takeIf { it > 0 }?.times(60_000L)
    val viewingSession = remember(engine, mediaId, currentSeasonNumber, currentEpisodeNumber, expectedRuntimeMs) {
        PlayerViewingSession(expectedRuntimeMs)
    }
    val activeViewingSession by rememberUpdatedState(viewingSession)

    fun playerProgress(positionMs: Long, durationMs: Long) = WatchProgress(
        mediaId = mediaId,
        mediaType = parsedMediaType,
        title = currentTitle,
        posterUrl = posterUrl.takeIf { it.isNotBlank() },
        backdropUrl = backdropUrl.takeIf { it.isNotBlank() },
        positionMs = positionMs,
        durationMs = durationMs,
        seasonNumber = currentSeasonNumber,
        episodeNumber = currentEpisodeNumber,
        showTitle = title.takeIf { parsedMediaType == MediaType.SERIES && it.isNotBlank() },
    )

    suspend fun savePlayerProgress(progress: WatchProgress) {
        val coverage = activeViewingSession.coverage(progress.durationMs) ?: return
        watchProgressRepo.savePlaybackProgress(progress, coverage)
    }
    fun attachReplayHeaders(target: String) {
        if (target == url) replayRequestHeaders?.let { engine.setNextRequestHeaders(it) }
    }
    // Keep the logical URL stable so the title, progress and subtitle sidecars stay with this item.
    fun activatePlex(input: PlexInput, position: Long, playing: Boolean) {
        if (engine !is ExoPlayerEngine) return
        activeViewingSession.discontinuity()
        errorMessage = null
        pendingAutoFallbackResumePositionMs = -1L
        pendingStartPositionMs = 0L
        audioTracks = emptyList()
        subtitleTracks = emptyList()
        serverInitialTracks = input.tracks
        serverAudioApplied = false
        serverSubtitleApplied = externalSubtitles.isNotEmpty()
        playedVideo = false
        waitingForOutput = true
        resetPlaybackHealthWindow()
        engine.playPlexVersion(input.url, input.headers, position, playing, externalSubtitles)
    }

    fun restorePlex(): Boolean {
        val session = plexQuality ?: return false
        if (engine !is ExoPlayerEngine || playerExitInFlight || session.owner != replayIds.currentDataUserId() ||
            session.original.url != currentUrl) return false
        val (input, position) = session.rollback() ?: return false
        val playing = engine.getExoPlayer()?.playWhenReady == true
        scope.launch {
            kotlinx.coroutines.yield()
            if (plexQuality === session && !playerExitInFlight && session.owner == replayIds.currentDataUserId() &&
                session.original.url == currentUrl) activatePlex(input, position, playing)
        }
        return true
    }

    fun previewAudioDelay(delayMs: Int) {
        if (engine.getAudioDelay() == delayMs) return
        // Exclude audio route transitions from stall detection and any pending Plex downshift.
        markUserSeekActivity()
        engine.setAudioDelay(delayMs)
    }

    fun choosePlex(height: Int, locked: Boolean, stalled: Boolean) {
        val session = plexQuality ?: return
        val player = (engine as? ExoPlayerEngine)?.getExoPlayer() ?: return
        val season = currentSeasonNumber
        val episode = currentEpisodeNumber
        val seekMark = seekSuppressionUntilMs
        fun valid() = !playerExitInFlight && !isSeeking && !showResumePrompt && plexQuality === session &&
            currentSeasonNumber == season && currentEpisodeNumber == episode && currentUrl == session.original.url &&
            replayIds.currentDataUserId() == session.owner && seekMark == seekSuppressionUntilMs &&
            playbackAuthentication.qualityFor(currentUrl, session.owner) === session.plan &&
            (!stalled || (session.autoReduce && player.playWhenReady && !adjustingAudioDelay() && !isSeekSuppressionActive() &&
                session.stalled && !session.policy.manual))
        if (!valid()) return
        session.capture(audioTracks, subtitleTracks)
        scope.launch {
            val input = session.prepare(height, locked, stalled, ::valid) ?: return@launch
            val point = if (stalled) session.lastVideoPosition ?: player.currentPosition else player.currentPosition
            val target = maxOf(0L, point, pendingStartPositionMs)
            session.startedAt(target)
            activatePlex(input, target, player.playWhenReady)
        }
    }

    plexQuality?.let { session ->
        if (engine is ExoPlayerEngine) {
            MonitorPlexQuality(session, engine, allowed = {
                !playerExitInFlight && !isSeeking && !showResumePrompt && !adjustingAudioDelay() && !isSeekSuppressionActive() &&
                    errorMessage == null && replayIds.currentDataUserId() == session.owner &&
                    currentUrl == session.original.url
            }, reduce = { choosePlex(it, false, true) }, restore = { restorePlex() })
        }
    }
    fun requestPlayback(url: String, reloadingSubtitles: Boolean = false, initialOffsetMs: Long = 0L) {
        if (url.isBlank()) return
        activeViewingSession.discontinuity()
        if (currentUrl != url) {
            externalSubtitles = emptyList()
            downloadedSubtitleFile = null
            pendingSubtitleAutoSelect = false
            subtitleFetchState = SubtitleFetchState.Idle
            showSubtitleSearch = false
            subtitleDelayMs = 0
            engine.setSubtitleDelay(0)
        }
        if (isLiveChannelPlayback) {
            StreamPathDiagnostics.record(
                path = StreamPlaybackPath.IPTV_DIRECT,
                telemetry = telemetry,
                context = StreamPathTelemetryContext(
                    contentType = "live_tv",
                    providerCategory = "iptv",
                ),
            )
        }
        playedVideo = false
        waitingForOutput = true
        currentUrl = url
        // Reset synchronously before play(). A LaunchedEffect(currentUrl)
        // reset can run after the engine already reported its first frame and
        // would make the cinematic loading layer visible forever.
        resetPlaybackHealthWindow()
        // Initial playback and retries use the same profile-scoped handoff.
        val owner = replayIds.currentDataUserId()
        val authenticatedHeaders = playbackAuthentication.headersFor(url, owner)
        serverInitialTracks = playbackAuthentication.initialTracksFor(url, owner)
        serverInitialUrl = url
        if (!reloadingSubtitles) serverAudioApplied = false
        serverSubtitleApplied = externalSubtitles.isNotEmpty()
        val plan = playbackAuthentication.qualityFor(url, owner)
        if (plan == null || authenticatedHeaders == null || owner.isBlank() || isLiveChannelPlayback || isReplayPlayback) {
            plexQuality = null
        } else if (plexQuality?.plan !== plan || plexQuality?.owner != owner || plexQuality?.original?.url != url) {
            plexQuality = PlexQualitySession(plan, owner,
                PlexInput(url, authenticatedHeaders, serverInitialTracks, plan.initialHeight, false),
                PlexAutoReduction.read(context, owner))
        }
        // A retry or sidecar reload must stay on the selected version of this item.
        plexQuality?.let { session ->
            if (session.active !== session.original && engine is ExoPlayerEngine) {
                val input = session.active
                serverInitialTracks = input.tracks
                if (reloadingSubtitles) {
                    engine.setNextRequestHeaders(input.headers + ("Torve-Internal-Origin-Scope" to input.url))
                    engine.reloadWithSubtitles(input.url, externalSubtitles)
                } else {
                    engine.playPlexVersion(input.url, input.headers, pendingAutoFallbackResumePositionMs.coerceAtLeast(0L),
                        true, externalSubtitles)
                }
                return
            }
        }
        val lanHeaders = com.torve.presentation.lanlibrary.PendingLanPlaybackHandoff.consumeFor(url)
        when {
            authenticatedHeaders != null -> engine.setNextRequestHeaders(authenticatedHeaders + ("Torve-Internal-Origin-Scope" to url))
            lanHeaders != null -> engine.setNextRequestHeaders(lanHeaders)
            else -> attachReplayHeaders(url)
        }
        when {
            reloadingSubtitles && engine is ExoPlayerEngine -> engine.reloadWithSubtitles(url, externalSubtitles)
            initialOffsetMs > 0L && engine is ExoPlayerEngine -> engine.playAtBookmark(url, externalSubtitles, initialOffsetMs)
            !useMpv || mpvSurfaceReady -> engine.play(url, externalSubtitles)
        }
    }

    fun performSeekTo(
        targetMs: Long,
        userInitiated: Boolean,
        sourceDeltaMs: Long? = null,
        showTvFeedback: Boolean = false,
    ) {
        val maxPosition = duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val clampedTarget = targetMs.coerceIn(0L, maxPosition)
        if (userInitiated) {
            markUserSeekActivity(sourceDeltaMs)
            segmentController.onManualSeek(currentPosition, clampedTarget)
            if (clampedTarget < currentPosition && showNextEpisodeOverlay) {
                showNextEpisodeOverlay = false
            }
        }
        activeViewingSession.discontinuity()
        engine.seekTo(clampedTarget)
        if (showTvFeedback && isTv) {
            val currentSnapshot = currentPosition.coerceAtLeast(0L)
            tvSeekFeedbackCurrentMs = currentSnapshot
            tvSeekFeedbackTargetMs = clampedTarget
            tvSeekFeedbackDeltaMs = sourceDeltaMs ?: (clampedTarget - currentSnapshot)
            tvSeekFeedbackVisible = true
            tvSeekFeedbackInteractionAtMs = SystemClock.elapsedRealtime()
        }
    }

    suspend fun trySwitchToStableSource(
        reason: String,
        force: Boolean = false,
        failedStream: ParsedStream? = null,
    ): Boolean {
        if ((!autoSourceSelection && !continuationAutoplayActive && !force) || autoFallbackInProgress) return false
        val imdbId = showImdbId?.trim().takeIf { !it.isNullOrBlank() } ?: return false
        if (!force && (engine as? ExoPlayerEngine)?.getExoPlayer()?.playWhenReady == false) return false
        if (!force && !automaticRetries.take(SystemClock.elapsedRealtime())) return false
        if (failedStream != null && !force) {
            attemptedAutoStreamKeys = includeFailedPlaybackSource(
                failedStream, attemptedAutoStreamKeys, continuationRetryPlan,
            )
        }
        val source = currentUrl
        Log.w("Player", "Auto stability fallback requested: $reason")
        autoFallbackInProgress = true
        try {
            val queuedCandidates = listOfNotNull(continuationRetryPlan?.nextCandidate())
            val result = withTimeoutOrNull(15_000L) { findContinuationFallback(
                parsedMediaType = parsedMediaType,
                imdbId = imdbId,
                showTmdbId = showTmdbId,
                title = title,
                seasonNumber = currentSeasonNumber,
                episodeNumber = currentEpisodeNumber,
                durationMs = duration,
                activeAudioLanguage = audioTracks.firstOrNull { it.isSelected }?.language,
                currentUrl = currentUrl,
                attemptedKeys = attemptedAutoStreamKeys,
                queuedCandidates = queuedCandidates,
                streamRepo = streamRepo,
                streamSelector = streamSelector,
                addonRepo = addonRepo,
                settingsViewModel = settingsViewModel,
            ) } ?: return false
            if (playerExitInFlight || currentUrl != source) return false
            // A transport pause may arrive while the provider resolves.
            if (!force && (engine as? ExoPlayerEngine)?.getExoPlayer()?.playWhenReady == false) return false
            attemptedAutoStreamKeys = result.attemptedKeys
            val winner = result.winner ?: return false
            stagePlayerCandidate(winner, ContinuationSelectionOrigin.RETRY)
            val resumePositionMs = maxOf(engine.state.positionMs, currentPosition).coerceAtLeast(0L)
            currentStreamHostKey = StreamRuntimeTelemetry.keyForUrl(winner.playbackUrl)
            continuationAutoplayActive = true
            errorMessage = null
            currentUrl = winner.playbackUrl
            resetPlaybackHealthWindow()
            if (resumePositionMs > 0L) {
                pendingAutoFallbackResumePositionMs = resumePositionMs
                pendingAutoFallbackResumeDeadlineMs = SystemClock.elapsedRealtime() + 30_000L
            }
            engine.stop()
            requestPlayback(winner.playbackUrl)
            Log.i(
                "Player",
                "continuation_retry_started",
            )
            Toast.makeText(context, context.getString(R.string.player_switched_source), Toast.LENGTH_SHORT).show()
            return true
        } catch (error: Exception) {
            Log.w("Player", "continuation_retry_exhausted reason=${error::class.simpleName}")
            return false
        } finally {
            autoFallbackInProgress = false
        }
    }

    // Apply global audio output preferences for all playback (not only live TV).
    LaunchedEffect(
        useMpv,
        channelsState.audioPassthroughEnabled,
        channelsState.preferSurroundCodecs,
        channelsState.liveAudioOutputMode,
    ) {
        if (useMpv) {
            (engine as? MPVPlayerEngine)?.setAudioOutputPreferences(
                passthroughEnabled = channelsState.audioPassthroughEnabled,
                preferSurround = channelsState.preferSurroundCodecs,
                outputMode = channelsState.liveAudioOutputMode,
            )
        } else {
            (engine as? ExoPlayerEngine)?.setAudioOutputPreferences(
                passthroughEnabled = channelsState.audioPassthroughEnabled,
                preferSurround = channelsState.preferSurroundCodecs,
                outputMode = channelsState.liveAudioOutputMode,
            )
        }
    }

    LaunchedEffect(
        currentUrl,
        useMpv,
        isLiveChannelPlayback,
        channelsState.audioPassthroughEnabled,
        channelsState.preferSurroundCodecs,
        channelsState.liveAudioOutputMode,
    ) {
        if (!isLiveChannelPlayback) return@LaunchedEffect
        android.util.Log.i(
            "Player",
            buildLiveAudioPathLog(
                LiveAudioPathSnapshot(
                    surface = LiveAudioClientSurface.MOBILE,
                    engineId = if (useMpv) LivePlayerEngineId.MPV else LivePlayerEngineId.EXOPLAYER,
                    channelName = title.ifBlank { currentUrl },
                    trackCount = audioTracks.size,
                    selectedTrack = audioTracks.firstOrNull { it.isSelected },
                    audioTracks = audioTracks,
                    passthroughEnabled = channelsState.audioPassthroughEnabled,
                    preferSurround = channelsState.preferSurroundCodecs,
                    outputMode = channelsState.liveAudioOutputMode,
                    rememberedHint = null,
                    note = "play_start",
                ),
            ),
        )
    }

    LaunchedEffect(
        isLiveChannelPlayback,
        currentUrl,
        useMpv,
        audioTracks,
        isPlaying,
        channelsState.audioPassthroughEnabled,
        channelsState.preferSurroundCodecs,
        channelsState.liveAudioOutputMode,
    ) {
        if (!isLiveChannelPlayback || !isPlaying) return@LaunchedEffect
        android.util.Log.i(
            "Player",
            buildLiveAudioPathLog(
                LiveAudioPathSnapshot(
                    surface = LiveAudioClientSurface.MOBILE,
                    engineId = if (useMpv) LivePlayerEngineId.MPV else LivePlayerEngineId.EXOPLAYER,
                    channelName = title.ifBlank { currentUrl },
                    trackCount = audioTracks.size,
                    selectedTrack = audioTracks.firstOrNull { it.isSelected },
                    audioTracks = audioTracks,
                    passthroughEnabled = channelsState.audioPassthroughEnabled,
                    preferSurround = channelsState.preferSurroundCodecs,
                    outputMode = channelsState.liveAudioOutputMode,
                    rememberedHint = null,
                    note = "steady_state",
                ),
            ),
        )
    }

    LaunchedEffect(useMpv, pictureFormat) {
        if (useMpv) {
            (engine as? MPVPlayerEngine)?.setPictureFormat(
                aspectRatio = pictureFormat.aspectRatio,
                fill = pictureFormat.fill,
            )
        }
    }

    fun retryPlaybackAfterError() {
        val failedUrl = currentUrl
        val resumePositionMs = maxOf(engine.state.positionMs, currentPosition).coerceAtLeast(0L)
        errorMessage = null
        attemptedAutoStreamKeys = emptySet()
        automaticRetries = OutputRetryBudget(2, 30_000)
        scope.launch {
            if (!playbackAuthentication.isPlex(failedUrl, replayIds.currentDataUserId()) &&
                trySwitchToStableSource(reason = "user_retry", force = true)
            ) return@launch
            if (failedUrl.isBlank()) {
                errorMessage = "No playback URL available"
                return@launch
            }
            if (resumePositionMs > 0L) {
                pendingAutoFallbackResumePositionMs = resumePositionMs
                pendingAutoFallbackResumeDeadlineMs = SystemClock.elapsedRealtime() + 30_000L
            }
            currentUrl = failedUrl
            currentStreamHostKey = StreamRuntimeTelemetry.keyForUrl(failedUrl)
            codecFallbackUsed = false
            resetPlaybackHealthWindow()
            requestPlayback(failedUrl)
        }
    }

    val togglePlayback: () -> Unit = {
        if (isPlaying) {
            engine.pause()
            if (canScrobble) {
                val progress = if (duration > 0) {
                    (currentPosition.toDouble() / duration * 100).coerceIn(0.0, 100.0)
                } else 0.0
                scope.launch {
                    traktScrobbler.pause(
                        traktAccessToken,
                        tmdbId,
                        parsedMediaType,
                        progress,
                        season = currentSeasonNumber,
                        episode = currentEpisodeNumber,
                    )
                }
            }
        } else {
            engine.resume()
            if (canScrobble) {
                val progress = if (duration > 0) {
                    (currentPosition.toDouble() / duration * 100).coerceIn(0.0, 100.0)
                } else 0.0
                scope.launch {
                    traktScrobbler.start(
                        traktAccessToken,
                        tmdbId,
                        parsedMediaType,
                        progress,
                        season = currentSeasonNumber,
                        episode = currentEpisodeNumber,
                    )
                }
            }
        }
        showControls = true
    }

    fun seekBy(
        deltaMs: Long,
        userInitiated: Boolean = true,
        showTvFeedback: Boolean = false,
    ) {
        val basePosition = engine.state.positionMs.coerceAtLeast(0L)
        performSeekTo(
            targetMs = basePosition + deltaMs,
            userInitiated = userInitiated,
            sourceDeltaMs = deltaMs,
            showTvFeedback = showTvFeedback,
        )
    }

    fun resetSeekAcceleration() {
        seekRepeatDirection = 0
        seekRepeatCount = 0
        seekRepeatLastAtMs = 0L
        seekRepeatTargetMs = -1L
    }

    fun acceleratedSeekDelta(direction: Int): Long {
        val nowMs = SystemClock.uptimeMillis()
        val resetWindowMs = settingsState.tvSkipResetWindowMs.coerceIn(600, 4_000).toLong()
        val nextStepIndex = if (settingsState.tvProgressiveSkipEnabled) {
            PlayerNavigationMath.nextProgressiveSkipStepIndex(
                previousDirection = seekRepeatDirection,
                newDirection = direction,
                previousStepIndex = seekRepeatCount,
                previousPressAtMs = seekRepeatLastAtMs,
                nowMs = nowMs,
                resetWindowMs = resetWindowMs,
            )
        } else {
            0
        }
        seekRepeatCount = nextStepIndex
        seekRepeatDirection = direction
        seekRepeatLastAtMs = nowMs
        val stepMs = PlayerNavigationMath.progressiveSkipStepMs(nextStepIndex)
        return direction * stepMs
    }

    fun handleTvTransportSeek(direction: Int, hideControls: Boolean = true) {
        if (!settingsState.tvTransportSkipEnabled) {
            resetSeekAcceleration()
            if (settingsState.tvExplicitTimelineScrubEnabled) {
                showControls = true
                topMenuFocusTick++
            }
            return
        }

        val nowMs = SystemClock.uptimeMillis()
        val resetWindowMs = settingsState.tvSkipResetWindowMs.coerceIn(600, 4_000).toLong()
        val inBurst = seekRepeatDirection == direction &&
            seekRepeatDirection != 0 &&
            (nowMs - seekRepeatLastAtMs).coerceAtLeast(0L) <= resetWindowMs
        val basePosition = if (inBurst && seekRepeatTargetMs >= 0L) {
            seekRepeatTargetMs
        } else {
            engine.state.positionMs.coerceAtLeast(0L)
        }
        val deltaMs = acceleratedSeekDelta(direction)
        val maxPosition = duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val targetPosition = (basePosition + deltaMs).coerceIn(0L, maxPosition)
        seekRepeatTargetMs = targetPosition
        if (hideControls) showControls = false
        performSeekTo(
            targetMs = targetPosition,
            userInitiated = true,
            sourceDeltaMs = deltaMs,
            showTvFeedback = true,
        )
    }

    var voiceFeedbackMessage by remember { mutableStateOf<String?>(null) }
    val voiceController = rememberVoiceInputController(
        prompt = "Control playback or say search for a title",
        onTranscript = { transcript ->
            when (val command = PlayerVoiceCommandParser.parse(transcript)) {
                PlayerVoiceCommand.Play -> {
                    if (!isPlaying) {
                        togglePlayback()
                    } else {
                        showControls = true
                    }
                    voiceFeedbackMessage = voiceCommandPlayLabel
                }

                PlayerVoiceCommand.Pause -> {
                    if (isPlaying) {
                        togglePlayback()
                    } else {
                        showControls = true
                    }
                    voiceFeedbackMessage = voiceCommandPauseLabel
                }

                is PlayerVoiceCommand.Seek -> {
                    seekBy(command.deltaMs)
                    voiceFeedbackMessage = if (command.deltaMs > 0) {
                        voiceCommandForwardLabel
                    } else {
                        voiceCommandRewindLabel
                    }
                }

                is PlayerVoiceCommand.Search -> {
                    val query = command.query.trim()
                    if (query.isNotBlank() && onVoiceSearchCommand != null) {
                        onVoiceSearchCommand.invoke(query)
                        voiceFeedbackMessage = voiceCommandSearchLabel(query)
                    } else {
                        voiceFeedbackMessage = voiceCommandNotRecognizedLabel
                    }
                }

                null -> {
                    voiceFeedbackMessage = voiceCommandNotRecognizedLabel
                }
            }
        },
    )

    val handleBackAction: () -> Boolean = {
        when {
            showSynopsis -> { showSynopsis = false; showControls = true; topMenuFocusTick++; true }
            showResumePrompt -> {
                showResumePrompt = false
                initialStartPositionConsumed = true
                pendingStartPositionMs = 0L
                showControls = true
                topMenuFocusTick++
                true
            }
            showTrackDialog -> {
                showTrackDialog = false
                showControls = true
                topMenuFocusTick++
                true
            }
            showAudioDelayDialog -> {
                previewAudioDelay(audioDelayMs)
                showAudioDelayDialog = false
                showControls = true
                topMenuFocusTick++
                true
            }
            showSubtitleDelayDialog -> {
                showSubtitleDelayDialog = false
                showControls = true
                topMenuFocusTick++
                true
            }
            showPictureFormatPicker -> {
                showPictureFormatPicker = false
                showControls = true
                topMenuFocusTick++
                true
            }
            showEqualizerSheet -> {
                showEqualizerSheet = false
                showControls = true
                topMenuFocusTick++
                true
            }
            showDevicePicker -> {
                showDevicePicker = false
                showControls = true
                topMenuFocusTick++
                true
            }
            !isTv && mobileActiveSheet != null -> {
                when (val result = reduceMobilePlaybackBack(showControls, mobileSheetStack)) {
                    is MobilePlaybackBackResult.Update -> {
                        showControls = result.controlsVisible
                        mobileSheetStack = result.sheetStack
                        true
                    }

                    MobilePlaybackBackResult.ExitPlayer -> false
                }
            }
            showNextEpisodeOverlay -> {
                showNextEpisodeOverlay = false
                nextEpisodeCancelled = true
                true
            }
            showControls -> false
            else -> false
        }
    }

    fun requestExitPlayer() {
        if (playerExitInFlight) return
        playerExitInFlight = true
        exitSnapshotPositionMs = ((engine as? ExoPlayerEngine)?.getExoPlayer()?.currentPosition
            ?: engine.state.positionMs).coerceAtLeast(0L)
        exitSnapshotDurationMs = duration.coerceAtLeast(0L)
        if (!useMpv && !isReplayPlayback) {
            (engine as? ExoPlayerEngine)?.let { exoEngine ->
                if (errorMessage != null || !exoEngine.canRetain()) {
                    retainPlaybackOnExit = false
                    return@let
                }
                retainPlaybackOnExit = true
                ActivePlaybackState.retain(
                    engine = exoEngine,
                    descriptor = ActivePlaybackSession(
                        url = currentUrl,
                        fallbackUrl = fallbackUrl,
                        autoSourceSelection = autoSourceSelection,
                        title = currentTitle,
                        mediaId = mediaId,
                        mediaType = mediaType,
                        posterUrl = posterUrl,
                        backdropUrl = backdropUrl,
                        seasonNumber = currentSeasonNumber,
                        episodeNumber = currentEpisodeNumber,
                        showTmdbId = showTmdbId,
                        showImdbId = showImdbId,
                        positionMs = exitSnapshotPositionMs,
                        durationMs = exitSnapshotDurationMs,
                        isPlaying = engine.state.isPlaying,
                    ),
                )
            }
            onBack()
            return
        }
        scope.launch {
            runCatching { engine.stop() }
            delay(80)
            mpvSurfaceReady = false
            mpvView?.releaseSurface("player_back_exit")
            withFrameNanos { }
            onBack()
        }
    }

    fun stopAndExitPlayer() {
        if (playerExitInFlight) return
        playerExitInFlight = true
        retainPlaybackOnExit = false
        exitSnapshotPositionMs = ((engine as? ExoPlayerEngine)?.getExoPlayer()?.currentPosition
            ?: engine.state.positionMs).coerceAtLeast(0L)
        exitSnapshotDurationMs = duration.coerceAtLeast(0L)
        ActivePlaybackState.stopAndClear()
        runCatching { engine.stop() }
        (onStop ?: onBack)()
    }

    com.torve.android.remote.TorveRemoteTransportSurface(com.torve.android.remote.TorveRemoteTransport(
        playPause = togglePlayback, stop = ::stopAndExitPlayer, seek = { delta -> seekBy(delta) },
    ))

    // The alternate belongs to the launch source, not a later in-place source or episode.
    fun ownsLaunchBackup(): Boolean = currentUrl == url &&
        currentSeasonNumber == seasonNumber && currentEpisodeNumber == episodeNumber

    fun recoverFromPlaybackFailure(reason: String, errorCode: Int? = null, stalledAtMs: Long = 0L) {
        if (restorePlex()) return
        if (codecFallbackInProgress || playerExitInFlight) return
        val failedSeason = currentSeasonNumber
        val failedEpisode = currentEpisodeNumber
        val failedUrl = currentUrl
        val allowPlay = (engine as? ExoPlayerEngine)?.getExoPlayer()?.playWhenReady != false
        android.util.Log.w(
            "Player",
            "$reason error ($errorCode) - attempting silent source fallback",
        )
        currentStreamHostKey?.let { StreamRuntimeTelemetry.recordFatalError(it) }
        codecFallbackInProgress = true
        scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            if (playerExitInFlight || currentUrl != failedUrl ||
                failedSeason != currentSeasonNumber || failedEpisode != currentEpisodeNumber
            ) {
                codecFallbackInProgress = false
                return@launch
            }
            errorMessage = null
            val switched = if (!allowPlay || (engine as? ExoPlayerEngine)?.getExoPlayer()?.playWhenReady == false) {
                false
            } else if (ownsLaunchBackup() && fallbackUrl.isNotBlank() && fallbackUrl != failedUrl && !codecFallbackUsed &&
                automaticRetries.take(SystemClock.elapsedRealtime())
            ) {
                val resumePositionMs = stalledAtMs.takeIf { it > 0L }
                    ?: maxOf(engine.state.positionMs, currentPosition, 0L)
                codecFallbackUsed = true
                currentUrl = fallbackUrl
                resetPlaybackHealthWindow()
                engine.stop()
                if (resumePositionMs > 0L) {
                    pendingAutoFallbackResumePositionMs = resumePositionMs
                    pendingAutoFallbackResumeDeadlineMs =
                        SystemClock.elapsedRealtime() + 30_000L
                }
                // Open a stalled VOD replacement at the saved position. A late seek alone
                // can be lost when the old player reports its final state during handoff.
                requestPlayback(fallbackUrl, initialOffsetMs = if (stalledAtMs > 0L) resumePositionMs else 0L)
                true
            } else if (autoSourceSelection || continuationAutoplayActive) {
                // A backup URL still belongs to the pending selection. Only abandon it on source change.
                attemptedAutoStreamKeys = SourceContinuationSessionStore.session.abandonPlaybackSource(
                    failedUrl, attemptedAutoStreamKeys, continuationRetryPlan,
                )
                trySwitchToStableSource(reason)
            } else {
                false
            }
            codecFallbackInProgress = false
            if (!switched && !playerExitInFlight && currentUrl == failedUrl) {
                errorMessage = when {
                    errorCode == null -> PlaybackFailure.STALLED.name
                    isDecoderAcquisitionFailure(errorCode) -> PlaybackFailure.PLAYBACK.name
                    else -> PlaybackFailure.UNSUPPORTED.name
                }
            }
        }
    }

    // The full-screen phone recovery view owns Back and touch. Keep a live
    // browser available so the viewer can still switch away from a bad channel.
    val mobileRecoveryVisible = !isTv && errorMessage != null && !inLiveBrowser
    BackHandler {
        if (mobileRecoveryVisible) {
            stopAndExitPlayer()
        } else if (!handleBackAction()) {
            requestExitPlayer()
        }
    }

    LaunchedEffect(engine, playbackPrefsKey) {
        val persisted = prefsRepo.getString(playbackPrefsKey)?.let(::parsePlayerPlaybackPrefs)
        if (persisted != null) {
            audioDelayMs = persisted.audioDelayMs
            playbackSpeed = persisted.playbackSpeed
            pictureFormat = persisted.pictureFormat
            engine.setAudioDelay(audioDelayMs)
            engine.setSpeed(playbackSpeed)
        } else {
            audioDelayMs = engine.getAudioDelay()
            engine.setSpeed(playbackSpeed)
        }
        val trackPrefs = prefsRepo.getString(trackPrefsKey)?.let(::parsePlayerTrackPrefs)
        if (trackPrefs != null) {
            preferredAudioTrackTag = trackPrefs.audioTrackTag
            preferredSubtitleTrackTag = trackPrefs.subtitleTrackTag
            subtitlesPreferredEnabled = trackPrefs.subtitlesEnabled
        } else {
            preferredAudioTrackTag = null
            preferredSubtitleTrackTag = null
            subtitlesPreferredEnabled = true
        }
        playbackPrefsLoaded = true
        trackPrefsLoaded = true
        // Initialize software EQ via ExoPlayer audio processor pipeline
        val eqProcessor = (engine as? ExoPlayerEngine)?.equalizerProcessor
        if (eqProcessor != null) {
            val eq = AudioEqualizer(eqProcessor)
            val savedState = prefsRepo.getString("eq_state")
            if (savedState != null) eq.restoreFromState(savedState)
            audioEqualizer = eq
        }
    }

    LaunchedEffect(playbackPrefsLoaded, playbackPrefsKey, audioDelayMs, playbackSpeed, pictureFormat) {
        if (!playbackPrefsLoaded) return@LaunchedEffect
        prefsRepo.setString(
            playbackPrefsKey,
            serializePlayerPlaybackPrefs(
                PlayerPlaybackPrefs(
                    audioDelayMs = audioDelayMs,
                    playbackSpeed = playbackSpeed,
                    pictureFormat = pictureFormat,
                ),
            ),
        )
    }

    LaunchedEffect(trackPrefsLoaded, trackPrefsKey, preferredAudioTrackTag, preferredSubtitleTrackTag, subtitlesPreferredEnabled) {
        if (!trackPrefsLoaded) return@LaunchedEffect
        prefsRepo.setString(
            trackPrefsKey,
            serializePlayerTrackPrefs(
                PlayerTrackPrefs(
                    audioTrackTag = preferredAudioTrackTag,
                    subtitleTrackTag = preferredSubtitleTrackTag,
                    subtitlesEnabled = subtitlesPreferredEnabled,
                ),
            ),
        )
    }

    LaunchedEffect(currentUrl, currentSeasonNumber, currentEpisodeNumber) {
        currentStreamHostKey = StreamRuntimeTelemetry.keyForUrl(currentUrl)
        currentStreamHostKey?.let { StreamRuntimeTelemetry.recordPlayAttempt(it) }
        resetSeekAcceleration()
        tvSeekFeedbackVisible = false
        externalSubtitles = emptyList()
        downloadedSubtitleFile = null
        pendingSubtitleAutoSelect = false
        subtitleFetchState = SubtitleFetchState.Idle
        showSubtitleSearch = false
        subtitleDelayMs = 0
        engine.setSubtitleDelay(0)
    }

    LaunchedEffect(currentUrl, serverInitialTracks, audioTracks, subtitleTracks) {
        val choice = serverInitialTracks?.takeIf { serverInitialUrl == currentUrl } ?: return@LaunchedEffect
        if (!serverAudioApplied && choice.audioIndex != null) {
            audioTracks.getOrNull(choice.audioIndex)?.let { track ->
                audioChosenManually = true; serverAudioApplied = true
                if (!track.isSelected) engine.selectAudioTrack(track.id)
            }
        }
        if (!serverSubtitleApplied && choice.subtitlesEnabled != null) {
            if (choice.subtitlesEnabled == false) {
                if (subtitleTracks.isNotEmpty()) {
                    subtitleChosenManually = true; serverSubtitleApplied = true; engine.disableSubtitles()
                }
            } else choice.subtitleIndex?.let { index -> subtitleTracks.getOrNull(index)?.let { track ->
                subtitleChosenManually = true; serverSubtitleApplied = true
                if (!track.isSelected) engine.selectSubtitleTrack(track.id)
            } }
        }
    }

    LaunchedEffect(trackPrefsLoaded, serverInitialTracks, audioTracks, subtitleTracks, currentUrl,
        settingsState.preferredAudioLanguage, settingsState.appLanguage, settingsState.allowSubtitleLanguageFallback,
        settingsState.preferredSubtitleLanguage) {
        if (!trackPrefsLoaded || audioTracks.isEmpty()) return@LaunchedEffect
        val language = selectedSourceLanguage?.language ?: com.torve.domain.player.PlaybackLanguagePolicy.preferredLanguage(
            settingsState.preferredAudioLanguage, settingsState.appLanguage.code)
        val selection = com.torve.android.player.playbackLanguageSelection(
            audio = audioTracks, subtitles = subtitleTracks, language = language,
            allowSubtitleFallback = selectedSourceLanguage?.allowSubtitles ?: settingsState.allowSubtitleLanguageFallback,
            rememberedAudio = preferredAudioTrackTag, rememberedSubtitle = preferredSubtitleTrackTag,
            preferredSubtitle = settingsState.preferredSubtitleLanguage.trim().takeIf { it.isNotBlank() },
            subtitlesEnabled = subtitlesPreferredEnabled, audioChosenManually = audioChosenManually || (serverInitialUrl == currentUrl && serverInitialTracks?.audioIndex != null),
            subtitleChosenManually = subtitleChosenManually || (serverInitialUrl == currentUrl && serverInitialTracks?.subtitlesEnabled != null))
        selection.audioId?.let { id -> if (audioTracks.none { it.id == id && it.isSelected }) engine.selectAudioTrack(id) }
        selection.subtitleId?.let { id -> if (subtitleTracks.none { it.id == id && it.isSelected }) engine.selectSubtitleTrack(id) }
        if (selection.disableSubtitles && subtitleTracks.any { it.isSelected }) engine.disableSubtitles()
    }

    LaunchedEffect(currentUrl, audioTracks, subtitleTracks, isPlaying, externalSubtitles, pendingSubtitleAutoSelect) {
        if (!isPlaying || audioTracks.isEmpty() || externalSubtitles.isNotEmpty() || pendingSubtitleAutoSelect) return@LaunchedEffect
        // Wait for initial track enumeration to settle; player metadata updates replace old hints.
        kotlinx.coroutines.delay(750)
        sourceTrackInspector.recordPlayback(currentUrl, playbackTrackOwner, audioTracks, subtitleTracks)
    }

    // After a downloaded subtitle is added, select it as soon as tracks are available.
    LaunchedEffect(subtitleTracks, externalSubtitles, pendingSubtitleAutoSelect) {
        if (!pendingSubtitleAutoSelect) return@LaunchedEffect
        val label = externalSubtitles.singleOrNull()?.label ?: return@LaunchedEffect
        val track = subtitleTracks.firstOrNull { it.label == label } ?: return@LaunchedEffect
        engine.selectSubtitleTrack(track.id)
        pendingSubtitleAutoSelect = false
    }

    // Load only the current and following season for next-episode calculation.
    PlaybackSeasonLoadEffect(
        input = PlaybackSeasonLoadInput(showTmdbId, currentSeasonNumber, mediaType),
        metadataRepository = metadataRepo,
        onLoaded = { loadedSeasons = it },
    )

    // Discover the next episode early enough to warm source candidates, but keep
    // the interactive prompt out of the way until playback is genuinely ending.
    PlaybackNextEpisodePromptEffect(
        input = PlaybackNextEpisodePromptInput(
            currentSeasonNumber = currentSeasonNumber,
            currentEpisodeNumber = currentEpisodeNumber,
            currentPositionMs = currentPosition,
            durationMs = duration,
            completionDetected = completionDetected,
            nextEpisodeCancelled = nextEpisodeCancelled,
            nextEpisodeInfo = nextEpisodeInfo,
            loadedSeasons = loadedSeasons,
            segmentUiState = segmentUiState,
            hasSegments = skipSegments.isNotEmpty(),
            settingsState = settingsState,
        ),
        settingsViewModel = settingsViewModel,
        onNextEpisodeResolved = { nextEpisodeInfo = it },
        onShowPrompt = { countdown ->
            showNextEpisodeOverlay = true
            completionDetected = true
            nextEpisodeCountdown = countdown
        },
    )

    PlaybackNextEpisodeWarmupEffect(
        input = PlaybackNextEpisodeWarmupInput(
            nextEpisodeInfo = nextEpisodeInfo,
            showImdbId = showImdbId,
            showTmdbId = showTmdbId,
            seriesTitle = title,
        ),
        streamRepository = streamRepo,
        addonRepository = addonRepo,
        settingsViewModel = settingsViewModel,
        networkMonitor = networkMonitor,
    )

    // Capture the active programme before launching the asynchronous lookup.
    // Back, a profile change, retune or seek can invalidate the pending transition.
    fun nextEpisodeGate(trigger: EpisodeTrigger): () -> Boolean {
        val source = currentUrl
        val season = currentSeasonNumber
        val episode = currentEpisodeNumber
        val target = nextEpisodeInfo
        val seekMark = seekSuppressionUntilMs
        return {
            val player = (engine as? ExoPlayerEngine)?.getExoPlayer()
            val ended = if (useMpv) engine.state.isIdle && !engine.state.isBuffering &&
                duration > 0 && currentPosition >= duration - 1_000 else player?.playbackState == Player.STATE_ENDED
            trigger.permits(
                sameItem = source == currentUrl && season == currentSeasonNumber &&
                    episode == currentEpisodeNumber && nextEpisodeInfo == target &&
                    seekMark == seekSuppressionUntilMs && replayIds.currentDataUserId() == replayOwner,
                active = showNextEpisodeOverlay && !nextEpisodeCancelled && !playerExitInFlight && errorMessage == null,
                playing = isPlaying && !waitingForOutput && player?.playWhenReady != false,
                ended = ended && completionDetected,
                mode = settingsViewModel.state.value.nextEpisodeMode,
            )
        }
    }

    fun ownsEpisode(target: NextEpisodeInfo, source: String): Boolean =
        !playerExitInFlight && replayOwner == replayIds.currentDataUserId() && currentUrl == source &&
            currentSeasonNumber == target.seasonNumber && currentEpisodeNumber == target.episodeNumber

    fun attachEpisodeSession(target: NextEpisodeInfo, source: String, sessionId: String?) {
        if (ownsEpisode(target, source)) currentWatchSessionId = sessionId
    }

    // Countdown timer for next episode overlay
    val allowCreditsCountdown = allowDetectedCreditsCountdown(
        segmentAllowsCountdown = segmentUiState.allowNextCountdown,
        nextEpisodeMode = settingsState.nextEpisodeMode,
    )
    val runningCountdown = allowCreditsCountdown && isPlaying && !waitingForOutput && errorMessage == null
    LaunchedEffect(showNextEpisodeOverlay, runningCountdown) {
        if (!showNextEpisodeOverlay || !runningCountdown) return@LaunchedEffect
        val initialCountdown = nextEpisodeCountdown.coerceIn(1, 15)
        for (i in initialCountdown downTo 1) {
            nextEpisodeCountdown = i
            delay(1000)
            if (!showNextEpisodeOverlay || !isPlaying || waitingForOutput || errorMessage != null) return@LaunchedEffect
        }
        nextEpisodeCountdown = 0
        val nextEpisodePrefs = settingsViewModel.buildStreamPreferences()
        // AT_END waits for ExoPlayer's ended state. Credits mode may advance at
        // the end of the short, bounded countdown once credits are detected.
        if (nextEpisodePrefs.nextEpisodeMode != NextEpisodeMode.AT_CREDITS ||
            isResolvingNextEpisode || playerExitInFlight || !isPlaying || waitingForOutput || errorMessage != null
        ) {
            return@LaunchedEffect
        }
        isResolvingNextEpisode = true
        val canAdvance = nextEpisodeGate(EpisodeTrigger.CREDITS)
        // Resolving must survive the end of the credits countdown effect.
        scope.launch {
            resolveAndPlayNextEpisode(
                canAdvance = canAdvance,
                ownsEpisode = ::ownsEpisode,
                attachSession = ::attachEpisodeSession,
                nextEpisodeInfo = nextEpisodeInfo,
                showTmdbId = showTmdbId,
                showImdbId = showImdbId,
                seriesTitle = title,
                engine = engine,
                streamRepo = streamRepo,
                streamSelector = streamSelector,
                addonRepo = addonRepo,
                settingsViewModel = settingsViewModel,
                saveProgress = ::savePlayerProgress,
                scrobbleStopProgress = { position, length -> activeViewingSession.scrobbleStopProgress(position, length) },
                watchSessionRecorder = watchSessionRecorder,
                currentWatchSessionId = currentWatchSessionId,
                mediaId = mediaId,
                mediaType = mediaType,
                posterUrl = posterUrl,
                backdropUrl = backdropUrl,
                currentTitle = currentTitle,
                currentPosition = currentPosition,
                duration = duration,
                activeAudioLanguage = audioTracks.firstOrNull { it.isSelected }?.language,
                currentSeasonNumber = currentSeasonNumber,
                currentEpisodeNumber = currentEpisodeNumber,
                requestPlayback = { source -> requestPlayback(source) },
                onStateUpdate = { newSeason, newEpisode, newUrl, newTitle, newWatchSessionId ->
                    currentSeasonNumber = newSeason
                    currentEpisodeNumber = newEpisode
                    currentUrl = newUrl
                    currentTitle = newTitle
                    currentWatchSessionId = newWatchSessionId
                    currentPosition = 0L
                    duration = 0L
                    sliderPosition = 0f
                    showNextEpisodeOverlay = false
                    nextEpisodeCancelled = false
                    completionDetected = false
                    isResolvingNextEpisode = false
                    nextEpisodeInfo = null
                },
                onAutoplaySelection = { selected, rankedCandidates ->
                    continuationAutoplayActive = true
                    attemptedAutoStreamKeys = setOf(playerStreamKey(selected))
                    continuationRetryPlan = ContinuationRetryPlan(rankedCandidates).also {
                        it.markAttempted(selected)
                    }
                },
                onResolvingChange = { isResolvingNextEpisode = it },
                onFailed = {
                    isResolvingNextEpisode = false
                    showNextEpisodeOverlay = false
                },
                traktScrobbler = if (canScrobble) traktScrobbler else null,
                traktAccessToken = traktAccessToken,
                tmdbId = tmdbId,
            )
        }
    }

    // MediaSession for notification bar / lock screen controls.
    // ID must be unique per instance — reusing "" crashes when re-entering player
    // before the previous session's onDispose has released it.
    val sessionPlayer = (engine as? ExoPlayerEngine)?.getExoPlayer()
    val mediaSession = remember(sessionPlayer) {
        val exo = sessionPlayer ?: return@remember null
        MediaSession.Builder(context, exo)
            .setId("torve-${System.nanoTime()}")
            .build()
    }

    DisposableEffect(mediaSession) {
        onDispose {
            mediaSession?.release()
        }
    }

    // Track player state via listener
    DisposableEffect(engine) {
        val listener = object : PlayerListener {
            override fun onStateChanged(state: PlayerState) {
                val outputConfirmed = useMpv || state.hasConfirmedOutput()
                isPlaying = state.isPlaying && outputConfirmed
                waitingForOutput = state.isBuffering || state.isIdle || !outputConfirmed
                if ((state.isPlaying || plexQuality != null) && !waitingForOutput && state.isVideoReady) playedVideo = true
                ActivePlaybackState.isPlaying = isPlaying
                duration = state.durationMs
                activeItemIsSeekable = state.isSeekable
                if (!isSeeking) {
                    currentPosition = state.positionMs
                    sliderPosition = if (state.durationMs > 0) {
                        state.positionMs.toFloat() / state.durationMs
                    } else 0f
                }

                val segmentPreferences = settingsViewModel.state.value
                if (isReplayPlayback && (if (useMpv) state.isVideoReady || (state.isAudioExpected && state.isAudioReady) else outputConfirmed)) replayOutputObserved = true
                if (!isReplayPlayback) segmentController.onPlaybackState(
                    input = playbackSegmentRuntimeInput(
                        durationMs = state.durationMs,
                        positionMs = state.positionMs,
                        mediaId = mediaId,
                        mediaType = parsedMediaType,
                        seasonNumber = currentSeasonNumber,
                        episodeNumber = currentEpisodeNumber,
                        showTmdbId = showTmdbId,
                        resolvedTmdbId = tmdbId,
                        showImdbId = showImdbId,
                        currentUrl = currentUrl,
                        title = currentTitle,
                        posterUrl = posterUrl,
                        backdropUrl = backdropUrl,
                        chapters = engine.getMediaChapters(),
                    ),
                    settings = segmentPreferences.toPlaybackSegmentSettings(),
                    engine = playbackSegmentEngine,
                    scope = scope,
                    onAutomaticSeek = { target ->
                        activeViewingSession.discontinuity()
                        engine.seekTo(target)
                    },
                )

                val nowMs = SystemClock.elapsedRealtime()
                if (healthWindowStartedAtMs == 0L) {
                    healthWindowStartedAtMs = nowMs
                }

                if (pendingAutoFallbackResumePositionMs > 0L) {
                    val resumeExpired = pendingAutoFallbackResumeDeadlineMs > 0L &&
                        nowMs > pendingAutoFallbackResumeDeadlineMs
                    if (resumeExpired) {
                        pendingAutoFallbackResumePositionMs = -1L
                        pendingAutoFallbackResumeDeadlineMs = 0L
                    } else if (!state.isBuffering && !state.isIdle) {
                        val targetPosition = if (state.durationMs > 0L) {
                            pendingAutoFallbackResumePositionMs
                                .coerceIn(0L, (state.durationMs - 1_000L).coerceAtLeast(0L))
                        } else {
                            pendingAutoFallbackResumePositionMs.coerceAtLeast(0L)
                        }
                        if ((state.positionMs - targetPosition).absoluteValue > 2_500L) {
                            performSeekTo(
                                targetMs = targetPosition,
                                userInitiated = false,
                            )
                        }
                        pendingAutoFallbackResumePositionMs = -1L
                        pendingAutoFallbackResumeDeadlineMs = 0L
                    }
                }

                if (state.isBuffering && !inBufferingWindow) {
                    inBufferingWindow = true
                    bufferStartedAtMs = nowMs
                    bufferingAttributedToUserSeek = isSeekSuppressionActive(nowMs)
                } else if (!state.isBuffering && inBufferingWindow) {
                    val bufferedMs = (nowMs - bufferStartedAtMs).coerceAtLeast(0L)
                    val withinEarlyWindow = nowMs - healthWindowStartedAtMs <= earlyHealthWindowMs
                    val ignoreAsUserSeek = bufferingAttributedToUserSeek || isSeekSuppressionActive(nowMs)
                    if (withinEarlyWindow && firstFrameAtMs > 0L && !ignoreAsUserSeek) {
                        earlyRebufferCount += 1
                        earlyRebufferDurationMs += bufferedMs
                        currentStreamHostKey?.let { host ->
                            StreamRuntimeTelemetry.recordEarlyRebuffer(host, bufferedMs)
                        }
                    }
                    inBufferingWindow = false
                    bufferStartedAtMs = 0L
                    bufferingAttributedToUserSeek = false
                }

                if (firstFrameAtMs == 0L && state.isPlaying && !state.isBuffering && outputConfirmed) {
                    firstFrameAtMs = nowMs
                    val startupMs = (firstFrameAtMs - healthWindowStartedAtMs).coerceAtLeast(0L)
                    currentStreamHostKey?.let { host ->
                        StreamRuntimeTelemetry.recordStartupSuccess(host, startupMs)
                    }
                    val activeProfile = SourceContinuationSessionStore.session.recordPlaybackStarted(
                        playbackUrl = currentUrl,
                        durationMs = state.durationMs.takeIf { it > 0L },
                        seasonNumber = currentSeasonNumber,
                        episodeNumber = currentEpisodeNumber,
                    )
                    if (BuildConfig.DEBUG && activeProfile != null) {
                        Log.d("SourceContinuity", "playback_started")
                    }
                }

                if (plexQuality == null && (autoSourceSelection || continuationAutoplayActive) && !earlyFallbackTriggered && !autoFallbackInProgress) {
                    val elapsedMs = nowMs - healthWindowStartedAtMs
                    val seekSuppressed = isSeekSuppressionActive(nowMs)
                    if (elapsedMs <= earlyHealthWindowMs && !seekSuppressed) {
                        val startupTimeout = firstFrameAtMs == 0L &&
                            state.isBuffering &&
                            elapsedMs >= earlyStartupTimeoutMs
                        val unstableRebuffer = firstFrameAtMs > 0L && (
                            earlyRebufferCount >= earlyRebufferCountThreshold ||
                                earlyRebufferDurationMs >= earlyRebufferDurationThresholdMs
                            )
                        if (startupTimeout || unstableRebuffer) {
                            earlyFallbackTriggered = true
                            val reason = if (startupTimeout) "startup_timeout" else "early_rebuffer"
                            val failedUrl = currentUrl
                            val failedStream = SourceContinuationSessionStore.session.recordPlaybackFailure(
                                failedUrl,
                                if (startupTimeout) {
                                    ContinuationPlaybackOutcome.STARTUP_TIMEOUT
                                } else {
                                    ContinuationPlaybackOutcome.EARLY_BUFFERING_FAILURE
                                },
                            )
                            scope.launch {
                                if (playerExitInFlight || currentUrl != failedUrl) return@launch
                                val switched = trySwitchToStableSource(reason, failedStream = failedStream)
                                if (!switched && startupTimeout) {
                                    currentStreamHostKey?.let { host ->
                                        StreamRuntimeTelemetry.recordStartupTimeout(host, elapsedMs)
                                    }
                                }
                            }
                        }
                    }
                }

                // Content ended while countdown was active — trigger immediately
                val player = (engine as? ExoPlayerEngine)?.getExoPlayer()
                val ended = if (useMpv) state.isIdle && !state.isBuffering && duration > 0 &&
                    currentPosition >= duration - 1_000 else player?.playbackState == Player.STATE_ENDED
                if (ended && completionDetected && !playerExitInFlight && errorMessage == null &&
                    segmentPreferences.nextEpisodeMode != NextEpisodeMode.OFF &&
                    showNextEpisodeOverlay && !isResolvingNextEpisode
                ) {
                    isResolvingNextEpisode = true
                    val canAdvance = nextEpisodeGate(EpisodeTrigger.END)
                    scope.launch {
                        resolveAndPlayNextEpisode(
                            canAdvance = canAdvance,
                            ownsEpisode = ::ownsEpisode,
                            attachSession = ::attachEpisodeSession,
                            nextEpisodeInfo = nextEpisodeInfo,
                            showTmdbId = showTmdbId,
                            showImdbId = showImdbId,
                            seriesTitle = title,
                            engine = engine,
                            streamRepo = streamRepo,
                            streamSelector = streamSelector,
                            addonRepo = addonRepo,
                            settingsViewModel = settingsViewModel,
                            saveProgress = ::savePlayerProgress,
                            scrobbleStopProgress = { position, length -> activeViewingSession.scrobbleStopProgress(position, length) },
                            watchSessionRecorder = watchSessionRecorder,
                            currentWatchSessionId = currentWatchSessionId,
                            mediaId = mediaId,
                            mediaType = mediaType,
                            posterUrl = posterUrl,
                            backdropUrl = backdropUrl,
                            currentTitle = currentTitle,
                            currentPosition = currentPosition,
                            duration = duration,
                            activeAudioLanguage = audioTracks.firstOrNull { it.isSelected }?.language,
                            currentSeasonNumber = currentSeasonNumber,
                            currentEpisodeNumber = currentEpisodeNumber,
                            requestPlayback = { source -> requestPlayback(source) },
                            onStateUpdate = { newSeason, newEpisode, newUrl, newTitle, newWatchSessionId ->
                                currentSeasonNumber = newSeason
                                currentEpisodeNumber = newEpisode
                                currentUrl = newUrl
                                currentTitle = newTitle
                                currentWatchSessionId = newWatchSessionId
                                currentPosition = 0L
                                this@DisposableEffect.run { duration = 0L }
                                sliderPosition = 0f
                                showNextEpisodeOverlay = false
                                nextEpisodeCancelled = false
                                completionDetected = false
                                isResolvingNextEpisode = false
                                nextEpisodeInfo = null
                                            },
                            onAutoplaySelection = { selected, rankedCandidates ->
                                continuationAutoplayActive = true
                                attemptedAutoStreamKeys = setOf(playerStreamKey(selected))
                                continuationRetryPlan = ContinuationRetryPlan(rankedCandidates).also {
                                    it.markAttempted(selected)
                                }
                            },
                            onResolvingChange = { isResolvingNextEpisode = it },
                            onFailed = {
                                isResolvingNextEpisode = false
                                showNextEpisodeOverlay = false
                            },
                            traktScrobbler = if (canScrobble) traktScrobbler else null,
                            traktAccessToken = traktAccessToken,
                            tmdbId = tmdbId,
                        )
                    }
                }
            }

            override fun onTracksChanged(audio: List<TrackDescription>, subtitles: List<TrackDescription>) {
                audioTracks = audio
                subtitleTracks = subtitles
            }

            override fun onError(message: String) {
                if (playerExitInFlight || message.isNonFatalRecoveryMessage()) return
                val failure = PlaybackFailure.from(message)
                Log.e("Player", "Playback failed category=$failure")
                // A frozen VOD picture can have a paired backup even with discovery disabled.
                // Keep its saved position and consume the same retry budget as codec recovery.
                if (!autoFallbackInProgress && ownsLaunchBackup() && shouldTryStalledVodBackup(
                        failure, currentUrl, fallbackUrl, codecFallbackUsed, isLiveChannelPlayback || isReplayPlayback,
                    )
                ) {
                    recoverFromPlaybackFailure(
                        "output_stalled",
                        stalledAtMs = stalledResumePositionMs(
                            (engine as? ExoPlayerEngine)?.getExoPlayer()?.currentPosition,
                            engine.state.positionMs,
                            currentPosition,
                        ),
                    )
                    return
                }
                if (restorePlex()) return
                // Seek suppression is for rebuffer telemetry. A terminal engine
                // failure must still provide a retry or exit during a seek.
                val failedUrl = currentUrl
                currentStreamHostKey?.let { StreamRuntimeTelemetry.recordFatalError(it) }
                val failedStream = SourceContinuationSessionStore.session.recordPlaybackFailure(
                    failedUrl,
                    ContinuationPlaybackOutcome.PLAYBACK_ERROR,
                )
                val allowPlay = (engine as? ExoPlayerEngine)?.getExoPlayer()?.playWhenReady != false
                if (allowPlay && (autoSourceSelection || continuationAutoplayActive) &&
                    !codecFallbackInProgress && !autoFallbackInProgress
                ) {
                    scope.launch {
                        if (playerExitInFlight || currentUrl != failedUrl) return@launch
                        if (!trySwitchToStableSource("playback_error", failedStream = failedStream) &&
                            !playerExitInFlight && currentUrl == failedUrl
                        ) errorMessage = failure.name
                    }
                } else {
                    errorMessage = failure.name
                }
            }
        }
        engine.addListener(listener)
        if (restoredRetainedPlayback) {
            // Surface reattachment can leave Media3's track groups unchanged.
            listener.onTracksChanged(engine.getAudioTracks(), engine.getSubtitleTracks())
        }

        // Wire decoder and malformed-container recovery through the same
        // source-level fallback path.
        if (engine is ExoPlayerEngine) {
            engine.onCodecError = { errorCode ->
                // Keep generic recovery for transient failures outside an explicit VOD backup.
                if (isDecoderAcquisitionFailure(errorCode) &&
                    (isLiveChannelPlayback || isReplayPlayback || !ownsLaunchBackup() || fallbackUrl.isBlank() ||
                        fallbackUrl == currentUrl || codecFallbackUsed || autoFallbackInProgress ||
                        engine.getExoPlayer()?.playWhenReady != true)
                ) {
                    listener.onError(PlaybackFailure.PLAYBACK.name)
                } else {
                    recoverFromPlaybackFailure("codec_error", errorCode)
                }
            }
            engine.onRecoverableSourceError = { errorCode ->
                recoverFromPlaybackFailure("container_error", errorCode)
            }
        }

        resetPlaybackHealthWindow()
        if (currentUrl.isBlank()) {
            errorMessage = "No playback URL available"
        } else if (!useMpv && !restoredRetainedPlayback) {
            requestPlayback(currentUrl, initialOffsetMs = if (chooseBeforeOpen) movieChoice ?: 0L else 0L)
        }
        // mpv playback is started by the LaunchedEffect(mpvSurfaceReady) below
        if (!initialStartPositionConsumed && !showResumePrompt && resumePromptInitialPositionMs > 0L) {
            pendingStartPositionMs = resumePromptInitialPositionMs
            initialStartPositionConsumed = true
        }

        val playbackSessionStartedAt = System.currentTimeMillis()
        currentWatchSessionIdentity()?.let { identity ->
            scope.launch {
                runCatching {
                    currentWatchSessionId = watchSessionRecorder.startPlayerSession(
                        identity = identity,
                        startedAt = playbackSessionStartedAt,
                    )
                }
            }
        }

        // Scrobble start on initial playback
        if (canScrobble) {
            scope.launch {
                traktScrobbler.start(
                    traktAccessToken, tmdbId, parsedMediaType, 0.0,
                    season = currentSeasonNumber, episode = currentEpisodeNumber,
                )
            }
        }

        onDispose {
            val finalPosition = exitSnapshotPositionMs.takeIf { it >= 0L } ?: engine.state.positionMs
            val finalDuration = exitSnapshotDurationMs.takeIf { it >= 0L } ?: duration
            if (useMpv) {
                mpvSurfaceReady = false
                if (!playerExitInFlight) {
                    runCatching { engine.stop() }
                }
                mpvView?.releaseSurface("player_dispose")
            }
            // Save final progress on dispose
            if (finalDuration > 0 && finalPosition >= (finalDuration * 0.9f).toLong()) {
                currentStreamHostKey?.let { StreamRuntimeTelemetry.recordCompletion(it) }
            }
            if (isReplayPlayback) replayStore.record(replayOwner, mediaId, finalPosition, finalDuration, replayOutputObserved)
            if (!isReplayPlayback && !isLiveChannelPlayback && mediaId.isNotBlank()) {
                activeViewingSession.coverage(finalDuration)?.let { coverage ->
                    val progress = playerProgress(finalPosition, finalDuration)
                    val application = context.applicationContext as com.torve.android.TorveApp
                    application.appScope.launch {
                        if (replayIds.currentDataUserId() == replayOwner) {
                            watchProgressRepo.savePlaybackProgress(progress, coverage)
                        }
                    }
                }
            }
            scope.launch {
                runCatching {
                    watchSessionRecorder.finishPlayerSession(
                        sessionId = currentWatchSessionId,
                        positionMs = finalPosition,
                        durationMs = finalDuration.takeIf { it > 0L },
                        endedAt = System.currentTimeMillis(),
                    )
                }
            }
            if (!isReplayPlayback && !isLiveChannelPlayback && mediaId.isNotBlank() && finalPosition > 0L) {
                val finalProgress = playerProgress(finalPosition, finalDuration)
                scope.launch { syncCoordinator.reportWatchState(replayOwner, finalProgress) }
            }
            // Scrobble stop on dispose
            if (canScrobble) {
                val progress = activeViewingSession.scrobbleStopProgress(finalPosition, finalDuration)
                scope.launch {
                    traktScrobbler.stop(
                        traktAccessToken, tmdbId, parsedMediaType, progress,
                        season = currentSeasonNumber, episode = currentEpisodeNumber,
                    )
                }
            }
            if (!retainPlaybackOnExit) {
                ActivePlaybackState.isPlaying = false
            }
            engine.removeListener(listener)
            mpvView = null
            if (engine is ExoPlayerEngine) {
                engine.onCodecError = null
                engine.onRecoverableSourceError = null
                detachExoPlayerView()
            }
            if (!retainPlaybackOnExit) {
                audioEqualizer?.release()
                engine.release()
            }
        }
    }

    // Start mpv playback only after its surface is attached
    LaunchedEffect(mpvSurfaceReady) {
        if (useMpv && mpvSurfaceReady && currentUrl.isNotBlank()) {
            requestPlayback(currentUrl)
        }
    }

    // Position updates for ExoPlayer (MPV uses property observers)
    LaunchedEffect(isPlaying, useMpv, isTv, showControls) {
        if (useMpv) return@LaunchedEffect // MPV updates via callbacks
        // The monolithic player tree is expensive to recompose on first-generation
        // Fire TV hardware. Keep progress fluid while controls are visible, but
        // avoid rebuilding it every second when only the video surface is shown.
        val positionUpdateIntervalMs = when {
            isTv && showControls -> 1_000L
            isTv -> 3_000L
            showControls -> 500L
            else -> 2_000L
        }
        while (isPlaying) {
            if (!isSeeking && engine is ExoPlayerEngine) {
                engine.updatePosition()
                currentPosition = engine.state.positionMs
                sliderPosition = if (duration > 0) currentPosition.toFloat() / duration else 0f
            }
            delay(positionUpdateIntervalMs)
        }
    }

    // Sample the engine clock independently of the TV controls and their slower refresh rate.
    LaunchedEffect(engine, viewingSession, isLiveChannelPlayback, isReplayPlayback) {
        if (mediaId.isBlank() || (isLiveChannelPlayback && !isReplayPlayback)) return@LaunchedEffect
        var lastSavedAt = 0L
        var restored = false
        var savedComplete = false
        while (isActive) {
            val state = engine.state
            val exo = (engine as? ExoPlayerEngine)?.getExoPlayer()
            val position = exo?.currentPosition ?: state.positionMs
            val length = exo?.duration ?: state.durationMs
            val now = SystemClock.elapsedRealtime()
            val playing = (exo?.isPlaying ?: state.isPlaying) && !isSeeking && !playerExitInFlight &&
                (useMpv || state.hasConfirmedOutput())
            if (isReplayPlayback) {
                if (playing && length > 0 && now - lastSavedAt >= 10_000) {
                    replayStore.save(replayOwner, mediaId, position, length, replayOutputObserved)
                    lastSavedAt = now
                }
            } else {
                val ready = !state.isIdle && !state.isBuffering && (
                    if (exo != null) {
                        exo.playbackState == Player.STATE_READY && state.hasConfirmedOutput()
                    } else {
                        useMpv
                    }
                )
                viewingSession.observe(position, length, now, playing, ready, playbackSpeed.toDouble())
                val coverage = viewingSession.coverage(length)
                if (coverage != null) {
                    val progress = playerProgress(position, length)
                    if (!restored) {
                        restored = true
                        watchProgressRepo.playbackCoverage(progress)?.let(viewingSession::restore)
                    }
                    val complete = viewingSession.coverage(length)?.complete == true
                    if (playing && ready && (now - lastSavedAt >= 10_000 || complete && !savedComplete)) {
                        savePlayerProgress(progress)
                        savedComplete = complete
                        lastSavedAt = now
                        runCatching {
                            watchSessionRecorder.updatePlayerSessionProgress(
                                sessionId = currentWatchSessionId,
                                positionMs = position,
                                durationMs = length,
                                updatedAt = System.currentTimeMillis(),
                            )
                        }
                    }
                }
            }
            delay(500)
        }
    }

    LaunchedEffect(mediaId, mediaType) {
        if (isReplayPlayback || isLiveChannelPlayback || mediaId.isBlank()) return@LaunchedEffect
        while (isActive) {
            delay(30_000)
            if (!isPlaying || currentPosition <= 0L) continue
            syncCoordinator.reportWatchState(replayOwner, playerProgress(currentPosition, duration))
        }
    }

    LaunchedEffect(showResumePrompt) {
        if (showResumePrompt) {
            showControls = false
        }
    }

    // Auto-hide controls after inactivity: 4s on TV, 5s on mobile.
    var controlsInteractionTick by remember { mutableLongStateOf(0L) }
    val accessibilityManager = LocalAccessibilityManager.current
    // Removing the touch slider mid-drag can detach it before its completion callback.
    val mobileSeekActive = !isTv && isSeeking
    LaunchedEffect(plexQuality?.visible, showControls, controlsInteractionTick, mobileSeekActive, isTv, isPlaying, showTrackDialog, showAudioDelayDialog, showPictureFormatPicker, showEqualizerSheet, showDevicePicker, showResumePrompt, mobileActiveSheet, showSubtitleSearch) {
        if (!showControls || !isPlaying || mobileSeekActive || plexQuality?.visible == true) return@LaunchedEffect
        if (showTrackDialog || showAudioDelayDialog || showPictureFormatPicker || showEqualizerSheet || showDevicePicker || showResumePrompt || mobileActiveSheet != null || showSubtitleSearch) return@LaunchedEffect
        val timeout = if (isTv) 4000L else 5000L
        delay(accessibilityManager?.calculateRecommendedTimeoutMillis(timeout, containsIcons = true, containsText = true, containsControls = true) ?: timeout)
        // A gesture may start in the last frame before recomposition cancels this timer.
        if (isTv || !isSeeking) showControls = false
    }

    // Hide controls when subtitle search opens.
    LaunchedEffect(showSubtitleSearch) {
        if (showSubtitleSearch) showControls = false
    }

    LaunchedEffect(currentUrl, pendingStartPositionMs, showResumePrompt) {
        val seekTarget = pendingStartPositionMs
        if (seekTarget <= 0L || showResumePrompt) return@LaunchedEffect
        delay(450)
        performSeekTo(
            targetMs = seekTarget,
            userInitiated = false,
        )
        pendingStartPositionMs = 0L
    }

    LaunchedEffect(voiceFeedbackMessage) {
        if (voiceFeedbackMessage != null) {
            delay(2200)
            voiceFeedbackMessage = null
        }
    }

    LaunchedEffect(
        tvSeekFeedbackVisible,
        tvSeekFeedbackInteractionAtMs,
        settingsState.tvSkipResetWindowMs,
    ) {
        if (!tvSeekFeedbackVisible) return@LaunchedEffect
        // Persist for at least 1.2s, then let the burst window clear it
        val minShowMs = 1_200L
        val timeoutMs = settingsState.tvSkipResetWindowMs.coerceIn(600, 4_000).toLong() + 650L
        val waitMs = maxOf(minShowMs, timeoutMs)
        delay(waitMs)
        val elapsed = SystemClock.elapsedRealtime() - tvSeekFeedbackInteractionAtMs
        if (elapsed >= waitMs - 40L) {
            tvSeekFeedbackVisible = false
            if (elapsed >= settingsState.tvSkipResetWindowMs.coerceIn(600, 4_000).toLong()) {
                resetSeekAcceleration()
            }
        }
    }

    LaunchedEffect(Unit) {
        playerRootFocusRequester.requestFocus()
    }

    PlaybackFocusModeEffect(
        showResumePrompt = showResumePrompt,
        showTrackDialog = showTrackDialog,
        showAudioDelayDialog = showAudioDelayDialog,
        showSubtitleDelayDialog = showSubtitleDelayDialog,
        showSubtitleSearch = showSubtitleSearch,
        showPictureFormatPicker = showPictureFormatPicker,
        showEqualizerSheet = showEqualizerSheet,
        showDevicePicker = showDevicePicker,
        showNextEpisodeOverlay = showNextEpisodeOverlay,
        showControls = showControls,
        topMenuFocusTick = topMenuFocusTick,
        isTv = isTv,
        coordinator = focusCoordinator,
        playerSurfaceFocusRequester = playerRootFocusRequester,
    )

    val handoffTargets = syncCoordinator.targetDevices()
        .filter { it.deviceType.contains("tv", ignoreCase = true) }
    val handoffContentId = mediaId.ifBlank { showTmdbId?.toString().orEmpty() }
    var mobileCategoryChannels by remember(currentUrl, channelsState.selectedPlaylistId) {
        mutableStateOf<List<com.torve.domain.model.EnrichedChannel>>(emptyList())
    }
    var mobileGuideProgrammes by remember(currentUrl, channelsState.selectedPlaylistId) {
        mutableStateOf<Map<String, List<com.torve.domain.model.EpgProgramme>>>(emptyMap())
    }
    var mobileSheetLoading by remember(currentUrl, channelsState.selectedPlaylistId) {
        mutableStateOf(false)
    }
    var mobileSheetError by remember(currentUrl, channelsState.selectedPlaylistId) {
        mutableStateOf<String?>(null)
    }
    val livePlaybackContext = if (isLiveChannelPlayback) {
        resolveLivePlaybackContext(
            url = currentUrl,
            title = currentTitle,
            channelsState = channelsState,
        )
    } else {
        ResolvedLivePlaybackContext()
    }
    val playbackRuntimeInfo = when {
        useMpv -> (engine as? MPVPlayerEngine)?.getPlaybackRuntimeInfo()
        else -> (engine as? ExoPlayerEngine)?.getPlaybackRuntimeInfo()
    }
    val supportsLiveBufferControl = isLiveChannelPlayback && engine is ExoPlayerEngine
    val mobileStation = livePlaybackContext.currentChannel
    val currentListings by androidx.compose.runtime.key(mobileStation,channelsState.selectedPlaylistId) { androidx.compose.runtime.produceState<List<com.torve.domain.model.EpgProgramme>>(
        emptyList(), mobileStation, channelsState.selectedPlaylistId, channelsState.guideProgrammes, channelsState.epgState,
    ) {
        value = emptyList()
        if (!isTv && mobileStation != null && isLiveChannelPlayback) {
            val owner = mobileStation.playlistId.ifBlank { channelsState.selectedPlaylistId.orEmpty() }
            if (owner.isBlank() || owner != channelsState.selectedPlaylistId) return@produceState
            val cached = channelsViewModel.guideProgrammesForChannel(mobileStation)
            value = cached
            val direct = channelsViewModel.getProgrammesForChannelsDirect(owner,listOf(com.torve.domain.model.EnrichedChannel(mobileStation)))
            value = (com.torve.domain.model.programmesForEpgChannel(direct,owner,mobileStation) + cached)
                .distinctBy { it.startTime }.sortedBy { it.startTime }
        }
    }
    }
    val liveTime by androidx.compose.runtime.produceState(System.currentTimeMillis(), mobileStation, isLiveChannelPlayback) {
        while(isLiveChannelPlayback) {
            value=System.currentTimeMillis()
            kotlinx.coroutines.delay(30_000L - value % 30_000L)
        }
    }
    val displayedCurrentProgramme = activeReplayProgramme ?: currentListings.firstOrNull { liveTime in it.startTime until it.endTime }
        ?: livePlaybackContext.currentProgramme?.takeIf { liveTime in it.startTime until it.endTime }
    val displayedNextProgramme = if (activeReplayProgramme == null) {
        currentListings.firstOrNull { it.startTime > liveTime } ?: livePlaybackContext.nextProgramme?.takeIf { it.startTime > liveTime }
    } else {
        null
    }

    LaunchedEffect(engine, supportsLiveBufferControl) {
        liveBufferDurationMs = when {
            supportsLiveBufferControl -> engine.liveBufferDurationMs
            else -> ExoPlayerEngine.DEFAULT_LIVE_BUFFER_MS
        }
    }

    LaunchedEffect(showControls, mobileActiveSheet, isInPip) {
        if (isInPip) return@LaunchedEffect
        val activity = context as? Activity ?: return@LaunchedEffect
        val controller = configureTorveEdgeToEdge(activity.window, activity.window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    fun showMobileSheet(sheet: MobilePlaybackSheet) {
        mobileSheetStack = listOf(sheet)
        showControls = true
    }

    fun pushMobileSheet(sheet: MobilePlaybackSheet) {
        mobileSheetStack = mobileSheetStack + sheet
        showControls = true
    }

    fun popMobileSheet() {
        mobileSheetStack = mobileSheetStack.dropLast(1)
        showControls = true
    }

    fun switchToLiveChannel(channel: com.torve.domain.model.Channel) {
        if (!isLiveChannelPlayback || channel.contentType.playerMediaType() != "live" || channel.url.isBlank()) return
        channelsViewModel.recordChannelViewed(channel)
        channelsViewModel.selectChannel(channel)
        currentUrl = channel.url
        currentTitle = channel.name
        currentPosterUrl = channel.tvgLogo ?: ""
        activeReplayProgramme = null
        currentPosition = 0L
        duration = 0L
        sliderPosition = 0f
        errorMessage = null
        codecFallbackUsed = false
        mobileSheetStack = emptyList()
        showControls = true
        pendingAutoFallbackResumePositionMs = -1L
        pendingAutoFallbackResumeDeadlineMs = 0L
        resetPlaybackHealthWindow()
        resetSeekAcceleration()
        currentStreamHostKey = StreamRuntimeTelemetry.keyForUrl(channel.url)
        (engine as? ExoPlayerEngine)?.setLiveBufferSize(liveBufferDurationMs)
        engine.stop()
        requestPlayback(channel.url)
    }

    fun canReplayProgramme(channel: com.torve.domain.model.Channel, programme: com.torve.domain.model.EpgProgramme): Boolean {
        if (!channelsViewModel.canCatchup(channel)) return false
        if (programme.endTime > System.currentTimeMillis()) return false
        return channelsViewModel.resolveCatchupUrl(channel, programme) != null
    }

    fun replayProgramme(
        channel: com.torve.domain.model.Channel,
        programme: com.torve.domain.model.EpgProgramme,
    ) {
        if (!isLiveChannelPlayback) return
        val replayUrl = channelsViewModel.resolveCatchupUrl(channel, programme)
        if (replayUrl.isNullOrBlank()) {
            Toast.makeText(context, context.getString(R.string.player_replay_unavailable), Toast.LENGTH_SHORT).show()
            return
        }
        channelsViewModel.recordChannelViewed(channel)
        channelsViewModel.selectChannel(channel)
        currentUrl = replayUrl
        currentTitle = channel.name
        currentPosterUrl = channel.tvgLogo ?: ""
        activeReplayProgramme = programme
        currentPosition = 0L
        duration = 0L
        sliderPosition = 0f
        errorMessage = null
        codecFallbackUsed = false
        mobileSheetStack = emptyList()
        showControls = true
        pendingAutoFallbackResumePositionMs = -1L
        pendingAutoFallbackResumeDeadlineMs = 0L
        resetPlaybackHealthWindow()
        resetSeekAcceleration()
        currentStreamHostKey = StreamRuntimeTelemetry.keyForUrl(replayUrl)
        (engine as? ExoPlayerEngine)?.setLiveBufferSize(liveBufferDurationMs)
        engine.stop()
        requestPlayback(replayUrl)
    }

    var browsedGroup by remember(currentUrl,channelsState.selectedPlaylistId) { mutableStateOf<String?>(null) }
    val mobileGroup = browsedGroup ?: livePlaybackContext.currentCategoryName.orEmpty()
    val mobileGroups = remember(channelsState.categories, channelsState.hiddenCategories) {
        channelsState.categories.map { it.name }.filterNot { it in channelsState.hiddenCategories || it.startsWith("VOD:") }.distinct()
    }
    LaunchedEffect(
        inLiveBrowser, mobileActiveSheet == MobilePlaybackSheet.CurrentChannelGuide,
        isLiveChannelPlayback, channelsState.selectedPlaylistId, mobileGroup, channelsState.epgState,
        channelsState.isLoadingGuide, channelsState.xxxEnabled, channelsState.hiddenCategories,
    ) {
        if (isTv) return@LaunchedEffect
        val sheet = mobileActiveSheet
        if (
            sheet != MobilePlaybackSheet.ChannelList &&
            sheet != MobilePlaybackSheet.Guide &&
            sheet != MobilePlaybackSheet.CurrentChannelGuide
        ) {
            mobileSheetLoading = false
            mobileSheetError = null
            return@LaunchedEffect
        }
        if (!isLiveChannelPlayback) {
            mobileCategoryChannels = emptyList()
            mobileGuideProgrammes = emptyMap()
            mobileSheetLoading = false
            mobileSheetError = null
            return@LaunchedEffect
        }
        val playlistId = channelsState.selectedPlaylistId
        val categoryName = mobileGroup
        if (playlistId.isNullOrBlank()) {
            mobileCategoryChannels = emptyList()
            mobileGuideProgrammes = emptyMap()
            mobileSheetLoading = false
            mobileSheetError = "Guide data is unavailable for this channel."
            return@LaunchedEffect
        }
        mobileSheetLoading = true
        mobileSheetError = null
        try {
            val channels = withContext(Dispatchers.IO) {
                val rows = if (categoryName.isBlank()) channelsViewModel.getDisplayChannels()
                    else channelsViewModel.getCategoryBrowseChannels(playlistId, categoryName)
                rows.filter { it.channel.playlistId.isBlank() || it.channel.playlistId == playlistId }
                    .filter { it.channel.contentType.playerMediaType() == "live" }
                    .distinctBy { it.channel.url }
            }.ifEmpty {
                if (browsedGroup == null) listOfNotNull(livePlaybackContext.currentEnrichedChannel) else emptyList()
            }
            mobileCategoryChannels = channels
            val cached = channelsState.guideProgrammes
            val direct = mutableMapOf<String,List<com.torve.domain.model.EpgProgramme>>()
            val first = channels.filter { it.channel.url==currentUrl }.plus(channels.take(32)).distinct()
            val remaining = channels - first.toSet()
            for (batch in listOf(first, remaining)) {
                if (batch.isEmpty()) continue
                direct.putAll(channelsViewModel.getProgrammesForChannelsDirect(playlistId,batch))
                val snapshot = withContext(Dispatchers.Default) {
                    val now=System.currentTimeMillis()
                    val map = cached.toMutableMap()
                    for ((key, entries) in direct) {
                        val previous = cached[key].orEmpty()
                        map[key] = if (previous.isEmpty()) entries else (entries + previous)
                            .distinctBy { it.startTime }.sortedBy { it.startTime }
                    }
                    val items = channels.map { item ->
                        val entries = com.torve.domain.model.programmesForEpgChannel(map,playlistId,item.channel)
                        item.copy(currentProgramme=entries.firstOrNull { now in it.startTime until it.endTime }
                            ?: item.currentProgramme?.takeIf { now in it.startTime until it.endTime },
                            nextProgramme=entries.firstOrNull { it.startTime > now } ?: item.nextProgramme?.takeIf { it.startTime > now })
                    }
                    items to map
                }
                mobileCategoryChannels=snapshot.first
                mobileGuideProgrammes=snapshot.second
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            mobileCategoryChannels = emptyList()
            mobileGuideProgrammes = emptyMap()
            mobileSheetError = e.message ?: "Unable to load channel data."
        } finally {
            mobileSheetLoading = false
        }
    }

    // PlayerSurface region: always in composition (the root video surface)
    RegisterFocusRegion(
        coordinator = focusCoordinator,
        region = PlaybackFocusRegion.PlayerSurface,
        requestFocus = {
            runCatching { playerRootFocusRequester.requestFocus(); true }.getOrDefault(false)
        },
    )

    val playerModalVisible = errorMessage != null ||
        showTrackDialog ||
        showAudioDelayDialog ||
        showSubtitleDelayDialog ||
        showPictureFormatPicker ||
        showEqualizerSheet ||
        showDevicePicker ||
        showResumePrompt ||
        showNextEpisodeOverlay ||
        showSubtitleSearch

    PlayerSurfaceFrame(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(playerRootFocusRequester)
            .onFocusChanged {
                if (it.isFocused) {
                    focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.PlayerSurface)
                }
            }
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (mobileRecoveryVisible) return@onPreviewKeyEvent false
                // Subtitle search intercepts Back before the player's own handler.
                if (showSubtitleSearch && keyEvent.key == Key.Back) {
                    if (keyEvent.type == KeyEventType.KeyUp) {
                        showSubtitleSearch = false
                        subtitleFetchState = SubtitleFetchState.Idle
                        scope.launch {
                            kotlinx.coroutines.delay(100)
                            runCatching { playerRootFocusRequester.requestFocus() }
                        }
                    }
                    return@onPreviewKeyEvent true // consume both KeyDown and KeyUp
                }

                if (isTv && (keyEvent.key == Key.DirectionCenter || keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter)) {
                    val native = keyEvent.nativeKeyEvent
                    val canReveal = !showControls && !playerModalVisible &&
                        !segmentActionOwnsActivationKey(isTv, focusCoordinator.currentRegion, keyEvent.key)
                    if (controlsReveal.consume(
                            keyCode = native.keyCode,
                            down = keyEvent.type == KeyEventType.KeyDown,
                            repeated = native.repeatCount > 0,
                            canReveal = canReveal,
                        ) {
                            resetSeekAcceleration()
                            showControls = true
                            controlsInteractionTick++
                        }
                    ) return@onPreviewKeyEvent true
                }

                // Back key: on TV, KeyDown starts a long-press coroutine (800ms → exit).
                // KeyUp cancels the coroutine and does short-press behavior if still active.
                if (keyEvent.type == KeyEventType.KeyUp) {
                    if (isTv && keyEvent.key == Key.Back) {
                        val job = backLongPressJob.value
                        backLongPressJob.value = null
                        if (job != null && job.isActive) {
                            // Released before long-press triggered → short press
                            job.cancel()
                            resetSeekAcceleration()
                            when (
                                PlayerNavigationMath.tvBackAction(
                                    overlayConsumed = handleBackAction(),
                                    controlsVisible = showControls,
                                )
                            ) {
                                PlayerNavigationMath.TvBackAction.CONSUMED -> Unit
                                PlayerNavigationMath.TvBackAction.HIDE_CONTROLS -> showControls = false
                                PlayerNavigationMath.TvBackAction.EXIT_PLAYER -> requestExitPlayer()
                            }
                        }
                        return@onPreviewKeyEvent true
                    }
                    return@onPreviewKeyEvent false
                }
                if (keyEvent.type != KeyEventType.KeyDown) {
                    return@onPreviewKeyEvent false
                }
                // The remote Menu key must always expose the full, focusable playback
                // controls for movies and episodes. Keep modal ownership intact so Menu
                // cannot steal focus from a dialog that is already on screen.
                if (isTv && keyEvent.key == Key.Menu && !playerModalVisible) {
                    resetSeekAcceleration()
                    showControls = true
                    controlsInteractionTick++
                    topMenuFocusTick++
                    return@onPreviewKeyEvent true
                }

                if (playerModalVisible && keyEvent.key != Key.Back) {
                    return@onPreviewKeyEvent false
                }

                // The root owns hidden-chrome shortcuts, but a visible segment
                // action must receive OK/Enter itself or the button cannot click.
                if (
                    segmentActionOwnsActivationKey(
                        isTv = isTv,
                        currentRegion = focusCoordinator.currentRegion,
                        key = keyEvent.key,
                    )
                ) {
                    controlsInteractionTick++
                    return@onPreviewKeyEvent false
                }

                // When controls are visible, let D-pad navigate between buttons.
                // Only intercept Back and media keys at root level.
                if (showControls && !showNextEpisodeOverlay) {
                    return@onPreviewKeyEvent when (keyEvent.key) {
                        Key.Back -> {
                            if (isTv) {
                                // Long-press detection: Fire TV sends repeated KeyDown events
                                // while the button is held (~50ms apart). Exit after ~20 repeats (~1s).
                                if (keyEvent.nativeKeyEvent.repeatCount >= 20) {
                                    backLongPressJob.value?.cancel()
                                    backLongPressJob.value = null
                                    resetSeekAcceleration()
                                    requestExitPlayer()
                                } else if (keyEvent.nativeKeyEvent.repeatCount == 0) {
                                    backLongPressJob.value?.cancel()
                                    backLongPressJob.value = scope.launch {
                                        kotlinx.coroutines.delay(2_000)
                                        resetSeekAcceleration()
                                        requestExitPlayer()
                                    }
                                }
                            } else {
                                resetSeekAcceleration()
                                if (!handleBackAction()) showControls = false
                            }
                            true
                        }
                        Key.Spacebar, Key.MediaPlayPause -> {
                            resetSeekAcceleration()
                            togglePlayback()
                            true
                        }
                        Key.DirectionUp -> {
                            resetSeekAcceleration()
                            controlsInteractionTick++
                            if (isTv) {
                                val target = focusCoordinator.resolveDirectionalMove(FocusDirection.Up)
                                target != null && focusCoordinator.requestFocusToRegion(target)
                            } else {
                                false
                            }
                        }
                        Key.DirectionDown -> {
                            resetSeekAcceleration()
                            controlsInteractionTick++
                            if (isTv) {
                                val target = focusCoordinator.resolveDirectionalMove(FocusDirection.Down)
                                target != null && focusCoordinator.requestFocusToRegion(target)
                            } else {
                                false
                            }
                        }
                        Key.DirectionLeft, Key.DirectionRight -> {
                            val activeRegion = focusCoordinator.currentRegion
                            val controlRowOwnsDirection = isTv && activeRegion in setOf(
                                PlaybackFocusRegion.TopActions,
                                PlaybackFocusRegion.TransportControls,
                            )
                            val timelineActive = isTv && activeRegion == PlaybackFocusRegion.Timeline
                            if (controlRowOwnsDirection) {
                                // Controls are visible and a button row owns focus. Let Compose
                                // move between buttons; hidden controls still retain quick-seek.
                                resetSeekAcceleration()
                                controlsInteractionTick++
                                false
                            } else if (isTv && !settingsState.tvExplicitTimelineScrubEnabled && !timelineActive) {
                                val direction = if (keyEvent.key == Key.DirectionLeft) -1 else 1
                                handleTvTransportSeek(direction)
                                true
                            } else {
                                resetSeekAcceleration()
                                controlsInteractionTick++
                                false
                            }
                        }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            controlsInteractionTick++
                            false
                        }
                        else -> {
                            resetSeekAcceleration()
                            false
                        }
                    }
                }

                // When next episode popup is showing, block all navigation keys
                // from opening the playback menu — let the popup handle focus internally.
                if (showNextEpisodeOverlay) {
                    return@onPreviewKeyEvent false
                }

                // Controls hidden — handle all D-pad keys for media shortcuts
                when (keyEvent.key) {
                    Key.Back -> {
                        if (isTv) {
                            if (keyEvent.nativeKeyEvent.repeatCount >= 20) {
                                backLongPressJob.value?.cancel()
                                backLongPressJob.value = null
                                resetSeekAcceleration()
                                requestExitPlayer()
                            } else if (keyEvent.nativeKeyEvent.repeatCount == 0) {
                                backLongPressJob.value?.cancel()
                                backLongPressJob.value = scope.launch {
                                    kotlinx.coroutines.delay(2_000)
                                    resetSeekAcceleration()
                                    requestExitPlayer()
                                }
                            }
                        } else {
                            resetSeekAcceleration()
                            if (!handleBackAction()) requestExitPlayer()
                        }
                        true
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        resetSeekAcceleration()
                        if (!isTv) togglePlayback()
                        true
                    }
                    Key.Spacebar, Key.MediaPlayPause -> {
                        resetSeekAcceleration()
                        togglePlayback()
                        true
                    }
                    Key.DirectionLeft -> {
                        if (isTv) {
                            handleTvTransportSeek(direction = -1)
                        } else {
                            seekBy(-10_000L)
                        }
                        true
                    }
                    Key.DirectionRight -> {
                        if (isTv) {
                            handleTvTransportSeek(direction = 1)
                        } else {
                            seekBy(10_000L)
                        }
                        true
                    }
                    Key.DirectionUp -> {
                        resetSeekAcceleration()
                        showControls = true
                        true
                    }
                    Key.DirectionDown -> {
                        resetSeekAcceleration()
                        showControls = true
                        true
                    }
                    else -> {
                        resetSeekAcceleration()
                        false
                    }
                }
            }
            .background(Color.Black)
            .then(
                if (!isTv && !mobileRecoveryVisible) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        showControls = !showControls
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        MobileLiveViewport(inLiveBrowser, inGuide) {
        PlayerVideoSurface(
            useMpv = useMpv,
            engine = engine,
            pictureFormat = pictureFormat,
            matchFrameRate = settingsState.matchFrameRate,
            subtitleClearancePx = with(androidx.compose.ui.platform.LocalDensity.current) {
                if (settingsState.keepSubtitlesAboveControls && showControls) 170.dp.roundToPx() else 0
            },
            onMpvViewCreated = { view ->
                mpvView = view
                view.onSurfaceAttachedStateChanged = { attached ->
                    mpvSurfaceReady = attached
                }
            },
            onMpvViewReleased = { view ->
                mpvSurfaceReady = false
                if (mpvView === view) {
                    mpvView = null
                }
            },
            onExoPlayerViewCreated = { view -> exoPlayerView = view },
            onExoPlayerViewReleased = { view ->
                if (exoPlayerView === view) exoPlayerView = null
            },
        )
        }
        if (shouldShowPlayerCinematicLoading(currentUrl, firstFrameAtMs, errorMessage) && !inLiveBrowser) {
            PlayerCinematicLoading(
                title = currentTitle.ifBlank { title },
                backdropUrl = backdropUrl,
                posterUrl = posterUrl,
                tmdbId = tmdbId,
                mediaType = mediaType,
                modifier = Modifier.fillMaxSize(),
            )
        }
        PlaybackErrorOverlay(
            message = errorMessage,
            isTv = isTv,
            live = isLiveChannelPlayback,
            onRetry = ::retryPlaybackAfterError,
            onDismiss = {
                errorMessage = null
                scope.launch {
                    withFrameNanos { }
                    runCatching { playerRootFocusRequester.requestFocus() }
                }
            },
            onExit = ::stopAndExitPlayer,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 72.dp),
        )

        if (mobileRecoveryVisible) return@PlayerSurfaceFrame

        // Subtitle search overlay (TV only)
        if (showSubtitleSearch && isTv) {
            TvSubtitleSearchOverlay(
                state = subtitleFetchState,
                preferredLanguage = settingsState.preferredSubtitleLanguage,
                onSelect = { candidate ->
                    showSubtitleSearch = false
                    subtitleFetchState = SubtitleFetchState.Idle
                    val sourceUrl = currentUrl
                    val sourceSeason = currentSeasonNumber
                    val sourceEpisode = currentEpisodeNumber
                    val sourceOwner = replayIds.currentDataUserId()
                    subtitleDownloadJob?.cancel()
                    subtitleDownloadJob = scope.launch {
                        when (val prepared = preparePlayerSubtitle(
                            candidate = candidate,
                            openSubtitlesClient = openSubtitlesClient,
                            videoDurationMs = duration.takeIf { it > 0L },
                            cacheDir = context.cacheDir,
                        )) {
                            is PlayerSubtitlePreparation.Failed -> Toast.makeText(
                                context,
                                "Subtitle was not attached: ${prepared.message}",
                                Toast.LENGTH_LONG,
                            ).show()
                            is PlayerSubtitlePreparation.Ready -> {
                                if (playerExitInFlight || currentUrl != sourceUrl || currentSeasonNumber != sourceSeason ||
                                    currentEpisodeNumber != sourceEpisode || replayIds.currentDataUserId() != sourceOwner
                                ) {
                                    prepared.file.delete()
                                    return@launch
                                }
                                if (prepared.runtimeSuspicious) {
                                    Toast.makeText(context, "Subtitle timing may not cover this video's full runtime.", Toast.LENGTH_LONG).show()
                                }
                                externalSubtitles = listOf(prepared.subtitle)
                                downloadedSubtitleFile = prepared.file
                                subtitleChosenManually = true
                                subtitlesPreferredEnabled = true
                                pendingSubtitleAutoSelect = true
                                subtitleDelayMs = 0
                                engine.setSubtitleDelay(0)
                                requestPlayback(sourceUrl, reloadingSubtitles = true)
                            }
                        }
                        kotlinx.coroutines.delay(100)
                        runCatching { playerRootFocusRequester.requestFocus() }
                    }
                },
                onLoadMore = loadMore@{
                    val currentResults = subtitleFetchState as? SubtitleFetchState.Results ?: return@loadMore
                    if (!currentResults.canLoadMore || currentResults.isLoadingMore) return@loadMore
                    val subtitleMediaType = if (
                        mediaType.equals("tv", ignoreCase = true) ||
                        mediaType.equals("series", ignoreCase = true)
                    ) MediaType.SERIES else MediaType.MOVIE
                    val catalogTitle = if (subtitleMediaType == MediaType.SERIES) {
                        title.ifBlank { currentTitle }
                    } else {
                        currentTitle.ifBlank { title }
                    }
                    subtitleFetchState = currentResults.copy(isLoadingMore = true)
                    scope.launch {
                        subtitleFetchState = discoverPlayerSubtitleState(
                            openSubtitlesClient = openSubtitlesClient,
                            addonRepository = addonRepo,
                            metadataRepository = metadataRepo,
                            mediaId = mediaId,
                            showImdbId = showImdbId,
                            resolvedTmdbId = resolvedTmdbId,
                            mediaType = subtitleMediaType,
                            seasonNumber = currentSeasonNumber,
                            episodeNumber = currentEpisodeNumber,
                            currentTitle = currentTitle,
                            catalogTitle = catalogTitle,
                            playbackUrl = currentUrl,
                            openSubtitlesPageLimit = (currentResults.openSubtitlesPageLimit + 3).coerceAtMost(MAX_PAGE_LIMIT),
                            forceRefresh = true,
                            preferredSubtitleLanguage = settingsState.preferredSubtitleLanguage,
                        )
                    }
                },
                onDismiss = {
                    showSubtitleSearch = false
                    subtitleFetchState = SubtitleFetchState.Idle
                    scope.launch {
                        kotlinx.coroutines.delay(100)
                        runCatching { playerRootFocusRequester.requestFocus() }
                    }
                },
            )
        }

        // Track selection dialog
        if (showTrackDialog) {
            if (isTv) {
                // Region registration: unregisters when overlay leaves composition
                RegisterFocusRegion(focusCoordinator, PlaybackFocusRegion.TrackSelectionOverlay) { true }
                TvTrackSelectionOverlay(
                    subtitleTracks = subtitleTracks,
                    audioTracks = audioTracks,
                    showSubtitlesOnly = trackDialogSubtitlesOnly,
                    onSelectSubtitle = { track ->
                        if (track == null) {
                            engine.disableSubtitles()
                            subtitleChosenManually = true
                            subtitlesPreferredEnabled = false
                            preferredSubtitleTrackTag = null
                        } else {
                            engine.selectSubtitleTrack(track.id)
                            subtitleChosenManually = true
                            subtitlesPreferredEnabled = true
                            preferredSubtitleTrackTag = trackPreferenceTag(track)
                        }
                        showTrackDialog = false
                        topMenuFocusTick++
                    },
                    onSelectAudio = { track ->
                        audioChosenManually = true
                        engine.selectAudioTrack(track.id)
                        preferredAudioTrackTag = trackPreferenceTag(track)
                        showTrackDialog = false
                        topMenuFocusTick++
                    },
                    onDismiss = {
                        showTrackDialog = false
                        topMenuFocusTick++
                    },
                    onSubtitleDelay = {
                        showTrackDialog = false
                        showSubtitleDelayDialog = true
                    },
                    onDownloadSubtitles = {
                        showTrackDialog = false
                        showSubtitleSearch = true
                        subtitleFetchState = SubtitleFetchState.Loading
                        scope.launch {
                            subtitleFetchState = discoverPlayerSubtitleState(
                                openSubtitlesClient = openSubtitlesClient,
                                addonRepository = addonRepo,
                                metadataRepository = metadataRepo,
                                mediaId = mediaId,
                                showImdbId = showImdbId,
                                resolvedTmdbId = resolvedTmdbId,
                                mediaType = if (
                                    mediaType.equals("tv", ignoreCase = true) ||
                                    mediaType.equals("series", ignoreCase = true)
                                ) MediaType.SERIES else MediaType.MOVIE,
                                seasonNumber = currentSeasonNumber,
                                episodeNumber = currentEpisodeNumber,
                                currentTitle = currentTitle,
                                catalogTitle = if (
                                    mediaType.equals("tv", ignoreCase = true) ||
                                    mediaType.equals("series", ignoreCase = true)
                                ) title.ifBlank { currentTitle } else currentTitle.ifBlank { title },
                                playbackUrl = currentUrl,
                                preferredSubtitleLanguage = settingsState.preferredSubtitleLanguage,
                            )
                        }
                    },
                )
            } else {
                TrackSelectionDialog(
                    subtitleTracks = subtitleTracks,
                    audioTracks = audioTracks,
                    onSelectSubtitle = { track ->
                        if (track == null) {
                            engine.disableSubtitles()
                            subtitleChosenManually = true
                            subtitlesPreferredEnabled = false
                            preferredSubtitleTrackTag = null
                        } else {
                            engine.selectSubtitleTrack(track.id)
                            subtitleChosenManually = true
                            subtitlesPreferredEnabled = true
                            preferredSubtitleTrackTag = trackPreferenceTag(track)
                        }
                        showTrackDialog = false
                    },
                    onSelectAudio = { track ->
                        audioChosenManually = true
                        engine.selectAudioTrack(track.id)
                        preferredAudioTrackTag = trackPreferenceTag(track)
                        showTrackDialog = false
                    },
                    onDismiss = { showTrackDialog = false },
                )
            }
        }

        if (showSynopsis) {
            com.torve.android.ui.community.SynopsisDialog(synopsis, synopsisLoading, synopsisSpoilersHidden) {
                showSynopsis = false; showControls = true; topMenuFocusTick++
            }
        }

        if (showAudioDelayDialog) {
            if (isTv) {
                RegisterFocusRegion(focusCoordinator, PlaybackFocusRegion.AudioDelayOverlay) { true }
                TvAudioDelayOverlay(
                    currentDelayMs = audioDelayMs,
                    onPreviewDelay = { previewAudioDelay(it) },
                    onSave = { newDelay ->
                        audioDelayMs = newDelay
                        previewAudioDelay(newDelay)
                        showAudioDelayDialog = false
                        topMenuFocusTick++
                    },
                    onReset = {
                        audioDelayMs = 0
                        previewAudioDelay(0)
                    },
                    onDismiss = {
                        previewAudioDelay(audioDelayMs) // restore to last saved value
                        showAudioDelayDialog = false
                        topMenuFocusTick++
                    },
                )
            } else {
                AudioDelayDialog(
                    currentDelayMs = audioDelayMs,
                    onDelayChange = { newDelay ->
                        audioDelayMs = newDelay
                        previewAudioDelay(newDelay)
                    },
                    onReset = {
                        audioDelayMs = 0
                        previewAudioDelay(0)
                    },
                    onDismiss = { showAudioDelayDialog = false },
                )
            }
        }

        if (showSubtitleDelayDialog && isTv) {
            RegisterFocusRegion(focusCoordinator, PlaybackFocusRegion.SubtitleDelayOverlay) { true }
            TvSubtitleDelayOverlay(
                currentDelayMs = subtitleDelayMs,
                onPreviewDelay = { engine.setSubtitleDelay(it) },
                onSave = { newDelay ->
                    subtitleDelayMs = newDelay
                    engine.setSubtitleDelay(newDelay)
                    showSubtitleDelayDialog = false
                    topMenuFocusTick++
                },
                onReset = {
                    subtitleDelayMs = 0
                    engine.setSubtitleDelay(0)
                },
                onDismiss = {
                    engine.setSubtitleDelay(subtitleDelayMs) // restore to last saved value
                    showSubtitleDelayDialog = false
                    topMenuFocusTick++
                },
            )
        }

        if (showPictureFormatPicker && isTv) {
            RegisterFocusRegion(focusCoordinator, PlaybackFocusRegion.PictureFormatOverlay) { true }
            TvPictureFormatOverlay(
                currentFormat = pictureFormat,
                onSelect = { selected ->
                    pictureFormat = selected
                    showControls = true
                    showPictureFormatPicker = false
                    topMenuFocusTick++
                },
                onDismiss = {
                    showPictureFormatPicker = false
                    topMenuFocusTick++
                },
            )
        }

        // Equalizer sheet
        if (showEqualizerSheet) {
            if (isTv) {
                RegisterFocusRegion(focusCoordinator, PlaybackFocusRegion.EqualizerOverlay) { true }
                audioEqualizer?.let { eq ->
                    TvEqualizerOverlay(
                        equalizer = eq,
                        onDismiss = {
                            showEqualizerSheet = false
                            topMenuFocusTick++
                        },
                        onStateChanged = { state ->
                            scope.launch { prefsRepo.setString("eq_state", state) }
                        },
                    )
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    audioEqualizer?.let { eq ->
                        EqualizerSheet(
                            equalizer = eq,
                            onDismiss = { showEqualizerSheet = false },
                            onStateChanged = { state ->
                                scope.launch { prefsRepo.setString("eq_state", state) }
                            },
                        )
                    }
                }
            }
        }

        // Skip Intro/Credits button — mobile only (TV uses D-pad seek)
        Box(modifier = Modifier.align(Alignment.BottomEnd)) {
            PlaybackSegmentOverlay(
                activeSegment = activeSkipSegment,
                segments = skipSegments,
                positionMs = currentPosition,
                focusCoordinator = focusCoordinator,
                autoFocus = shouldAutoFocusSegmentAction(
                    isTv = isTv,
                    currentRegion = focusCoordinator.currentRegion,
                    blockingOverlayVisible = playerModalVisible,
                ),
                onSkip = { segment ->
                    segmentController.stateMachine.manualSkipTarget(segment)?.let { target ->
                        performSeekTo(targetMs = target, userInitiated = false)
                        segmentController.dismissActiveAfterManualSkip()
                    }
                },
            )
        }

        // Next Episode overlay — hide controls so the popup can be reached via D-pad
        LaunchedEffect(showNextEpisodeOverlay) {
            if (showNextEpisodeOverlay) showControls = false
        }
        if (showNextEpisodeOverlay && nextEpisodeInfo != null) {
            RegisterFocusRegion(focusCoordinator, PlaybackFocusRegion.NextEpisodeOverlay) { true }
            NextEpisodeOverlay(
                nextEpisodeInfo = nextEpisodeInfo!!,
                countdown = nextEpisodeCountdown,
                countdownActive = runningCountdown,
                extraSceneRemains = segmentUiState.extraSceneRemains,
                isResolving = isResolvingNextEpisode,
                onPlayNow = {
                    if (!isResolvingNextEpisode && !playerExitInFlight) {
                        isResolvingNextEpisode = true
                        val canAdvance = nextEpisodeGate(EpisodeTrigger.MANUAL)
                        scope.launch {
                            resolveAndPlayNextEpisode(
                                canAdvance = canAdvance,
                                ownsEpisode = ::ownsEpisode,
                                attachSession = ::attachEpisodeSession,
                                nextEpisodeInfo = nextEpisodeInfo,
                                showTmdbId = showTmdbId,
                                showImdbId = showImdbId,
                                seriesTitle = title,
                                engine = engine,
                                streamRepo = streamRepo,
                                streamSelector = streamSelector,
                                addonRepo = addonRepo,
                                settingsViewModel = settingsViewModel,
                                saveProgress = ::savePlayerProgress,
                                scrobbleStopProgress = { position, length -> activeViewingSession.scrobbleStopProgress(position, length) },
                                watchSessionRecorder = watchSessionRecorder,
                                currentWatchSessionId = currentWatchSessionId,
                                mediaId = mediaId,
                                mediaType = mediaType,
                                posterUrl = posterUrl,
                                backdropUrl = backdropUrl,
                                currentTitle = currentTitle,
                                currentPosition = currentPosition,
                                duration = duration,
                                activeAudioLanguage = audioTracks.firstOrNull { it.isSelected }?.language,
                                currentSeasonNumber = currentSeasonNumber,
                                currentEpisodeNumber = currentEpisodeNumber,
                                requestPlayback = { source -> requestPlayback(source) },
                                onStateUpdate = { newSeason, newEpisode, newUrl, newTitle, newWatchSessionId ->
                                    currentSeasonNumber = newSeason
                                    currentEpisodeNumber = newEpisode
                                    currentUrl = newUrl
                                    currentTitle = newTitle
                                    currentWatchSessionId = newWatchSessionId
                                    currentPosition = 0L
                                    duration = 0L
                                    sliderPosition = 0f
                                    showNextEpisodeOverlay = false
                                    nextEpisodeCancelled = false
                                    completionDetected = false
                                    isResolvingNextEpisode = false
                                    nextEpisodeInfo = null
                                                },
                                onAutoplaySelection = { selected, rankedCandidates ->
                                    continuationAutoplayActive = true
                                    attemptedAutoStreamKeys = setOf(playerStreamKey(selected))
                                    continuationRetryPlan = ContinuationRetryPlan(rankedCandidates).also {
                                        it.markAttempted(selected)
                                    }
                                },
                                onResolvingChange = { isResolvingNextEpisode = it },
                                onFailed = {
                                    isResolvingNextEpisode = false
                                    showNextEpisodeOverlay = false
                                },
                                traktScrobbler = if (canScrobble) traktScrobbler else null,
                                traktAccessToken = traktAccessToken,
                                tmdbId = tmdbId,
                            )
                        }
                    }
                },
                onCancel = {
                    showNextEpisodeOverlay = false
                    nextEpisodeCancelled = true
                    segmentController.stateMachine.cancelNextPrompt()
                },
            )
        }

        if (showResumePrompt) {
            RegisterFocusRegion(focusCoordinator, PlaybackFocusRegion.ResumePromptOverlay) { true }
            val resumeTarget = if (duration > 0L) {
                resumePromptInitialPositionMs.coerceAtMost((duration - 1_000L).coerceAtLeast(0L))
            } else {
                resumePromptInitialPositionMs
            }
            ResumePlaybackPrompt(
                isTv = isTv,
                title = currentTitle,
                resumeTargetMs = resumeTarget,
                onResume = {
                    pendingStartPositionMs = resumeTarget
                    initialStartPositionConsumed = true
                    showResumePrompt = false
                    if (isTv) showControls = false
                },
                onStartOver = {
                    pendingStartPositionMs = 0L
                    initialStartPositionConsumed = true
                    showResumePrompt = false
                    if (isTv) showControls = false
                },
            )
        }

        plexQuality?.let { session ->
            if (session.visible) {
                PlexQualityDialog(session, isTv, sameOwner = { session.owner == replayIds.currentDataUserId() },
                    choose = { height, lock -> choosePlex(height, lock, false) },
                    dismiss = {
                        session.visible = false
                        showControls = true
                        controlsInteractionTick++
                    })
            }
            LaunchedEffect(session.notice) {
                if (!session.visible) session.notice?.let {
                    android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        val tvModalOverlayOpen = isTv && (
            showSynopsis || showTrackDialog ||
                showAudioDelayDialog ||
                showSubtitleDelayDialog ||
                showPictureFormatPicker ||
                showEqualizerSheet ||
                showResumePrompt ||
                showDevicePicker ||
                showSubtitleSearch
            )

        if (isTv && tvSeekFeedbackVisible && !tvModalOverlayOpen) {
            TvSeekFeedbackOverlay(
                deltaMs = tvSeekFeedbackDeltaMs,
                currentPositionMs = tvSeekFeedbackCurrentMs,
                targetPositionMs = tvSeekFeedbackTargetMs,
                durationMs = duration,
            )
        }

        val pausedStory = showControls && playedVideo && !isPlaying && !waitingForOutput &&
            !isLiveChannelPlayback && !isReplayPlayback && !isSeeking && !showNextEpisodeOverlay &&
            !tvModalOverlayOpen && !showResumePrompt && mobileActiveSheet == null && !showSynopsis &&
            !showTrackDialog && !showSubtitleSearch && !isInPip && errorMessage == null && !playerExitInFlight &&
            replayOwner == replayIds.currentDataUserId()
        if (pausedStory) {
            var showOverview by remember(replayOwner, mediaId, currentSeasonNumber, currentEpisodeNumber) { mutableStateOf(false) }
            LaunchedEffect(replayOwner, mediaId, currentSeasonNumber, currentEpisodeNumber) {
                showOverview = prefsRepo.getString(com.torve.presentation.watching.KEY_HIDE_UNWATCHED_SPOILERS) != "true"
            }
            PausedVideoDetails(playbackMetadata?.mediaItem, currentTitle, currentSeasonNumber, currentEpisodeNumber,
                if (showOverview) PlaybackMetadataStore.synopsis(replayOwner, mediaId, parsedMediaType,
                    currentSeasonNumber, currentEpisodeNumber)?.overview else null,
                currentPosition, duration, playbackSpeed, isTv, settingsState.ratingPrefs, replayOwner)
        }
        // Controls overlay
        if (showControls && !tvModalOverlayOpen && isTv) {
            // Region-local requesters — scoped to this conditional block.
            // They live and die with the controls overlay; no cross-tree references.
            val topMenuRequesters = remember(visibleTopMenuTargets) {
                visibleTopMenuTargets.associateWith { FocusRequester() }
            }
            val playButtonFocusRequester = remember { FocusRequester() }
            val rewindButtonFocusRequester = remember { FocusRequester() }
            val forwardButtonFocusRequester = remember { FocusRequester() }
            val stopButtonFocusRequester = remember { FocusRequester() }
            val timelineFocusRequester = remember { FocusRequester() }

            // Build region-local modifier for top menu items: left/right cycle
            // within the region, no cross-region focusProperties references.
            fun topMenuItemModifier(target: TopMenuFocusTarget): Modifier {
                val requester = topMenuRequesters[target] ?: return Modifier
                val leftTarget = topMenuNeighbor(target, -1)
                val rightTarget = topMenuNeighbor(target, 1)
                val leftRequester = topMenuRequesters[leftTarget]
                val rightRequester = topMenuRequesters[rightTarget]
                return Modifier
                    .focusRequester(requester)
                    .focusProperties {
                        if (leftRequester != null) left = leftRequester
                        if (rightRequester != null) right = rightRequester
                        // down navigates to transport controls via coordinator, not a raw requester
                        down = playButtonFocusRequester
                    }
            }

            // Register TopActions region with the coordinator
            RegisterFocusRegion(
                coordinator = focusCoordinator,
                region = PlaybackFocusRegion.TopActions,
                requestFocus = { preferredItemKey ->
                    val preferredTarget = preferredItemKey?.let {
                        runCatching { TopMenuFocusTarget.valueOf(it) }.getOrNull()
                    }
                    val targets = (
                        listOfNotNull(preferredTarget, lastTopMenuFocusTarget, TopMenuFocusTarget.BACK) +
                            visibleTopMenuTargets
                        ).distinct()
                    for (target in targets) {
                        val requester = topMenuRequesters[target] ?: continue
                        val ok = runCatching { requester.requestFocus(); true }.getOrDefault(false)
                        if (ok) {
                            lastTopMenuFocusTarget = target
                            return@RegisterFocusRegion true
                        }
                    }
                    false
                },
            )

            // Register TransportControls region
            RegisterFocusRegion(
                coordinator = focusCoordinator,
                region = PlaybackFocusRegion.TransportControls,
                requestFocus = {
                    runCatching { playButtonFocusRequester.requestFocus(); true }.getOrDefault(false)
                },
            )

            // Register Timeline region
            RegisterFocusRegion(
                coordinator = focusCoordinator,
                region = PlaybackFocusRegion.Timeline,
                requestFocus = {
                    runCatching { timelineFocusRequester.requestFocus(); true }.getOrDefault(false)
                },
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (pausedStory) 0.06f else 0.4f)),
            ) {
                // Top bar: back + title + settings
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.torve.android.ui.components.BackButton(onClick = ::requestExitPlayer, modifier = topMenuItemModifier(TopMenuFocusTarget.BACK), onFocused = {
                            lastTopMenuFocusTarget = TopMenuFocusTarget.BACK
                            focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.BACK.name)
                        })
                    if (currentTitle.isNotBlank() || (seasonNumber != null && episodeNumber != null)) {
                        Column(modifier = Modifier.weight(1f)) {
                            if (currentTitle.isNotBlank()) {
                                Text(
                                    text = currentTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (seasonNumber != null && episodeNumber != null) {
                                Text(
                                    text = buildString {
                                        append("S${seasonNumber.toString().padStart(2, '0')}")
                                        append("E${episodeNumber.toString().padStart(2, '0')}")
                                        if (episodeName.isNotBlank()) append(" · $episodeName")
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = com.torve.android.ui.theme.Amber,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (!isLiveChannelPlayback) {
                        FocusableIconButton(onClick = { showSynopsis = true }, modifier = topMenuItemModifier(TopMenuFocusTarget.SYNOPSIS),
                            onFocused = {
                                lastTopMenuFocusTarget = TopMenuFocusTarget.SYNOPSIS
                                focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.SYNOPSIS.name)
                            }) { Text(localizedUiText("Synopsis"), color = Color.White, style = MaterialTheme.typography.labelMedium) }
                    }
                    // Cast button
                    if (castAvailable) {
                        FocusableIconButton(
                            onClick = {
                                if (currentUrl.isNotBlank()) {
                                    castService.requestCast(
                                        url = currentUrl,
                                        title = currentTitle,
                                        posterUrl = currentPosterUrl.ifBlank { null },
                                    )
                                }
                                castService.showCastDialog()
                            },
                            modifier = topMenuItemModifier(TopMenuFocusTarget.CAST),
                            onFocused = {
                                lastTopMenuFocusTarget = TopMenuFocusTarget.CAST
                                focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.CAST.name)
                            },
                        ) {
                            Icon(
                                if (castService.isCasting) Icons.Default.CastConnected else Icons.Default.Cast,
                                contentDescription = stringResource(R.string.player_cast_cd),
                                tint = if (castService.isCasting) com.torve.android.ui.theme.Amber else Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }

                    // Hide handoff (TV icon) and mic buttons on TV — not useful on leanback devices.
                    val isTvDevice = remember {
                        context.packageManager.hasSystemFeature("android.software.leanback")
                    }
                    if (!isTvDevice) {
                        FocusableIconButton(
                            onClick = {
                                when {
                                    !syncState.isAuthenticated -> {
                                        Toast.makeText(context, context.getString(R.string.player_create_profile_first), Toast.LENGTH_SHORT).show()
                                    }
                                    handoffTargets.isEmpty() -> {
                                        syncCoordinator.refreshDevices()
                                        Toast.makeText(context, context.getString(R.string.player_no_paired_tv), Toast.LENGTH_SHORT).show()
                                    }
                                    else -> showDevicePicker = true
                                }
                            },
                            modifier = topMenuItemModifier(TopMenuFocusTarget.HANDOFF),
                            onFocused = {
                                lastTopMenuFocusTarget = TopMenuFocusTarget.HANDOFF
                                focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.HANDOFF.name)
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tv,
                                contentDescription = stringResource(R.string.player_play_on_device_cd),
                                tint = if (syncState.isAuthenticated) com.torve.android.ui.theme.Amber else Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    if (!isTvDevice) {
                        FocusableIconButton(
                            onClick = {
                                if (
                                    voiceController.uiState.value.phase == VoiceInputPhase.Error ||
                                    voiceController.uiState.value.phase == VoiceInputPhase.Unsupported
                                ) {
                                    voiceController.clearState()
                                }
                                voiceController.launch()
                            },
                            modifier = topMenuItemModifier(TopMenuFocusTarget.VOICE),
                            onFocused = {
                                lastTopMenuFocusTarget = TopMenuFocusTarget.VOICE
                                focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.VOICE.name)
                            },
                        ) {
                            val voiceTint = when (voiceController.uiState.value.phase) {
                                VoiceInputPhase.Listening,
                                VoiceInputPhase.Processing,
                                -> com.torve.android.ui.theme.Amber

                                VoiceInputPhase.Error,
                                VoiceInputPhase.Unsupported,
                                -> Color(0xFFFFB8B8)

                                VoiceInputPhase.Idle -> Color.White
                            }
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = stringResource(R.string.player_voice_cd),
                                tint = voiceTint,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }

                    // Subtitle track button
                    FocusableIconButton(
                        onClick = { trackDialogSubtitlesOnly = true; showTrackDialog = true },
                        modifier = topMenuItemModifier(TopMenuFocusTarget.SUBTITLE_TRACKS),
                        onFocused = {
                            lastTopMenuFocusTarget = TopMenuFocusTarget.SUBTITLE_TRACKS
                            focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.SUBTITLE_TRACKS.name)
                        },
                    ) {
                        Icon(
                            Icons.Default.ClosedCaption,
                            contentDescription = stringResource(R.string.player_track_selection),
                            tint = if (subtitleTracks.isNotEmpty()) Color.White else Color.White.copy(alpha = 0.5f),
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    // Audio track button
                    FocusableIconButton(
                        onClick = { trackDialogSubtitlesOnly = false; showTrackDialog = true },
                        modifier = topMenuItemModifier(TopMenuFocusTarget.AUDIO_TRACKS),
                        onFocused = {
                            lastTopMenuFocusTarget = TopMenuFocusTarget.AUDIO_TRACKS
                            focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.AUDIO_TRACKS.name)
                        },
                    ) {
                        Icon(
                            Icons.Default.Headphones,
                            contentDescription = stringResource(R.string.player_track_selection),
                            tint = if (audioTracks.isNotEmpty()) Color.White else Color.White.copy(alpha = 0.5f),
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    FocusableIconButton(
                        onClick = { showAudioDelayDialog = true },
                        modifier = topMenuItemModifier(TopMenuFocusTarget.AUDIO_DELAY),
                        onFocused = {
                            lastTopMenuFocusTarget = TopMenuFocusTarget.AUDIO_DELAY
                            focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.AUDIO_DELAY.name)
                        },
                    ) {
                        Icon(
                            Icons.Default.Timer,
                            contentDescription = stringResource(R.string.player_audio_delay_cd),
                            tint = if (audioDelayMs != 0) com.torve.android.ui.theme.Amber else Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    if (audioEqualizer != null) {
                        FocusableIconButton(
                            onClick = {
                                showEqualizerSheet = !showEqualizerSheet
                                showControls = true
                            },
                            modifier = topMenuItemModifier(TopMenuFocusTarget.EQUALIZER),
                            onFocused = {
                                lastTopMenuFocusTarget = TopMenuFocusTarget.EQUALIZER
                                focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.EQUALIZER.name)
                            },
                        ) {
                            Icon(
                                Icons.Default.GraphicEq,
                                contentDescription = stringResource(R.string.player_equalizer_cd),
                                tint = if (audioEqualizer?.enabled == true) com.torve.android.ui.theme.Amber else Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }

                    plexQuality?.let { session ->
                        FocusableIconButton(
                            onClick = { session.visible = true },
                            modifier = topMenuItemModifier(TopMenuFocusTarget.QUALITY),
                            onFocused = {
                                lastTopMenuFocusTarget = TopMenuFocusTarget.QUALITY
                                focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.QUALITY.name)
                            },
                        ) {
                            Text(session.current.display, color = Color.White, style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.semantics { contentDescription = "Playback quality, ${session.label}" })
                        }
                    }
                    if (isTv) {
                        FocusableIconButton(
                            onClick = {
                                showPictureFormatPicker = true
                                showControls = true
                            },
                            modifier = topMenuItemModifier(TopMenuFocusTarget.PICTURE_FORMAT),
                            onFocused = {
                                lastTopMenuFocusTarget = TopMenuFocusTarget.PICTURE_FORMAT
                                focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.PICTURE_FORMAT.name)
                            },
                        ) {
                            Icon(
                                Icons.Default.AspectRatio,
                                contentDescription = localizedUiText("Picture format"),
                                tint = if (pictureFormat == PlayerPictureFormat.SOURCE) Color.White else com.torve.android.ui.theme.Amber,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }

                    // Playback speed
                    FocusableIconButton(
                        onClick = {
                            val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                            val currentIndex = speeds.indexOf(playbackSpeed).takeIf { it >= 0 } ?: 2
                            val nextIndex = (currentIndex + 1) % speeds.size
                            playbackSpeed = speeds[nextIndex]
                            engine.setSpeed(playbackSpeed)
                            showControls = true
                        },
                        modifier = topMenuItemModifier(TopMenuFocusTarget.SPEED),
                        onFocused = {
                            lastTopMenuFocusTarget = TopMenuFocusTarget.SPEED
                            focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TopActions, TopMenuFocusTarget.SPEED.name)
                        },
                    ) {
                        Text(
                            text = "${playbackSpeed}x",
                            color = if (playbackSpeed != 1.0f) com.torve.android.ui.theme.Amber else Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        )
                    }
                }

                val voiceOverlayMessage = when (voiceController.uiState.value.phase) {
                    VoiceInputPhase.Listening -> "Listening"
                    VoiceInputPhase.Processing -> "Processing voice input"
                    VoiceInputPhase.Error,
                    VoiceInputPhase.Unsupported,
                    -> voiceController.uiState.value.message ?: voiceInputUnavailableFallback

                    VoiceInputPhase.Idle -> voiceFeedbackMessage
                }
                if (!voiceOverlayMessage.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 68.dp)
                            .background(Color(0xC0121B2B), RoundedCornerShape(10.dp))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = localizedUiText(voiceOverlayMessage),
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                // Keep remote focus on the same buttons when playback pauses.
                Row(
                    modifier = if (pausedStory) Modifier.align(Alignment.BottomCenter).padding(bottom = 122.dp)
                        else Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FocusableIconButton(
                        onClick = {
                            if (isTv) {
                                handleTvTransportSeek(-1, hideControls = false)
                                runCatching { rewindButtonFocusRequester.requestFocus() }
                            } else {
                                seekBy(-10_000)
                            }
                        },
                        modifier = Modifier
                            .focusRequester(rewindButtonFocusRequester)
                            .focusProperties { down = timelineFocusRequester }
                            .onFocusChanged {
                                if (it.isFocused) {
                                    controlsInteractionTick++
                                    focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TransportControls)
                                }
                            },
                    ) {
                        Icon(
                            Icons.Default.Replay10,
                            contentDescription = stringResource(R.string.player_rewind),
                            tint = Color.White,
                            modifier = Modifier.size(40.dp),
                        )
                    }

                    Spacer(Modifier.width(24.dp))

                    FocusableIconButton(
                        onClick = togglePlayback,
                        modifier = Modifier
                            .focusRequester(playButtonFocusRequester)
                            .focusProperties {
                                up = topMenuRequesters[lastTopMenuFocusTarget]
                                    ?: topMenuRequesters[TopMenuFocusTarget.BACK]
                                    ?: FocusRequester.Default
                                down = timelineFocusRequester
                            }
                            .onFocusChanged {
                                if (it.isFocused) focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TransportControls)
                            },
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) stringResource(R.string.common_pause) else stringResource(R.string.common_play),
                            tint = Color.White,
                            modifier = Modifier.size(56.dp),
                        )
                    }

                    Spacer(Modifier.width(24.dp))

                    FocusableIconButton(
                        onClick = {
                            if (isTv) {
                                handleTvTransportSeek(1, hideControls = false)
                                runCatching { forwardButtonFocusRequester.requestFocus() }
                            } else {
                                seekBy(10_000)
                            }
                        },
                        modifier = Modifier
                            .focusRequester(forwardButtonFocusRequester)
                            .focusProperties {
                                left = playButtonFocusRequester
                                right = stopButtonFocusRequester
                                down = timelineFocusRequester
                            }
                            .onFocusChanged {
                                if (it.isFocused) {
                                    controlsInteractionTick++
                                    focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TransportControls)
                                }
                            },
                    ) {
                        Icon(
                            Icons.Default.Forward10,
                            contentDescription = stringResource(R.string.player_forward),
                            tint = Color.White,
                            modifier = Modifier.size(40.dp),
                        )
                    }

                    Spacer(Modifier.width(24.dp))

                    FocusableIconButton(
                        onClick = ::stopAndExitPlayer,
                        modifier = Modifier
                            .focusRequester(stopButtonFocusRequester)
                            .focusProperties {
                                left = forwardButtonFocusRequester
                                down = timelineFocusRequester
                            }
                            .onFocusChanged {
                                if (it.isFocused) {
                                    controlsInteractionTick++
                                    focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.TransportControls)
                                }
                            },
                    ) {
                        Icon(
                            Icons.Default.Stop,
                            contentDescription = stringResource(R.string.player_background_stop),
                            tint = Color.White,
                            modifier = Modifier.size(40.dp),
                        )
                    }
                }

                // Bottom seekbar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    val seekPreviewPositionMs = if (isSeeking && duration > 0L) {
                        (sliderPosition * duration).toLong().coerceIn(0L, duration)
                    } else {
                        currentPosition
                    }
                    var isSliderFocused by remember { mutableStateOf(false) }
                    Slider(
                        value = sliderPosition,
                        onValueChange = {
                            isSeeking = true
                            sliderPosition = it
                        },
                        onValueChangeFinished = {
                            val target = (sliderPosition * duration).toLong()
                            val delta = target - currentPosition
                            performSeekTo(
                                targetMs = target,
                                userInitiated = true,
                                sourceDeltaMs = delta,
                                showTvFeedback = false,
                            )
                            isSeeking = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(timelineFocusRequester)
                            .focusProperties { up = playButtonFocusRequester }
                            .onFocusChanged { fs ->
                                isSliderFocused = fs.isFocused
                                if (fs.isFocused) {
                                    focusCoordinator.reportFocusedRegion(PlaybackFocusRegion.Timeline)
                                    controlsInteractionTick++
                                } else if (isSeeking) {
                                    // Commit seek when focus leaves the slider
                                    val target = (sliderPosition * duration).toLong()
                                    val delta = target - currentPosition
                                    performSeekTo(target, userInitiated = true, sourceDeltaMs = delta, showTvFeedback = false)
                                    isSeeking = false
                                }
                            }
                            .onPreviewKeyEvent { e ->
                                if (!isTv || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                if (focusCoordinator.currentRegion != PlaybackFocusRegion.Timeline) return@onPreviewKeyEvent false
                                val stepFraction = if (duration > 0L) 10_000f / duration.toFloat() else 0.01f
                                when (e.key) {
                                    Key.DirectionLeft -> {
                                        sliderPosition = (sliderPosition - stepFraction).coerceAtLeast(0f)
                                        isSeeking = true
                                        controlsInteractionTick++
                                        true
                                    }
                                    Key.DirectionRight -> {
                                        sliderPosition = (sliderPosition + stepFraction).coerceAtMost(1f)
                                        isSeeking = true
                                        controlsInteractionTick++
                                        true
                                    }
                                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                        if (isSeeking) {
                                            val target = (sliderPosition * duration).toLong()
                                            val delta = target - currentPosition
                                            performSeekTo(target, userInitiated = true, sourceDeltaMs = delta, showTvFeedback = false)
                                            isSeeking = false
                                        }
                                        true
                                    }
                                    else -> false
                                }
                            },
                    )
                    if (duration > 0L && skipSegments.isNotEmpty()) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp),
                        ) {
                            skipSegments.forEach { segment ->
                                val startFraction = (segment.startMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                                val endFraction = (segment.endMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                                val segmentWidthFraction = (endFraction - startFraction).coerceAtLeast(0.004f)
                                Box(
                                    modifier = Modifier
                                        .padding(start = maxWidth * startFraction)
                                        .width((maxWidth * segmentWidthFraction).coerceAtLeast(2.dp))
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color(0xB3E8A838)),
                                )
                            }
                        }
                    }
                    // Slider focus indicator
                    if (isTv && isSliderFocused) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(com.torve.android.ui.theme.Amber),
                        )
                    }
                    if (isSeeking) {
                        Text(
                            text = formatTime(seekPreviewPositionMs),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                            color = com.torve.android.ui.theme.Amber,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = formatTime(currentPosition),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = formatTime(duration),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                        )
                    }
                }
            }
        }

        if (showControls && !isTv && mobileActiveSheet == null) {
            val seekPreviewPositionMs = if (isSeeking && duration > 0L) {
                (sliderPosition * duration).toLong().coerceIn(0L, duration)
            } else {
                currentPosition
            }
            val showGuideAction = isLiveChannelPlayback
            val showChannelListAction = isLiveChannelPlayback
            val showFavoriteAction = isLiveChannelPlayback && livePlaybackContext.currentChannel != null
            val showPlaybackTransport = !isLiveChannelPlayback ||
                activeReplayProgramme != null ||
                activeItemIsSeekable
            val availableMobileSettings = supportedMobilePlaybackSettings(
                isLivePlayback = isLiveChannelPlayback,
                supportsLiveBufferControl = supportsLiveBufferControl,
            )
            val voiceOverlayMessage = when (voiceController.uiState.value.phase) {
                VoiceInputPhase.Listening -> "Listening"
                VoiceInputPhase.Processing -> "Processing voice input"
                VoiceInputPhase.Error,
                VoiceInputPhase.Unsupported,
                -> voiceController.uiState.value.message ?: voiceInputUnavailableFallback

                VoiceInputPhase.Idle -> voiceFeedbackMessage
            }

            MobilePlayerControlsOverlay(
                pausedStory = pausedStory,
                currentShow = displayedCurrentProgramme,
                nextShow = displayedNextProgramme,
                guideClock = liveTime,
                title = currentTitle,
                badgeUrl = livePlaybackContext.currentChannel?.tvgLogo ?: currentPosterUrl.ifBlank { null },
                subtitle = buildPlayerProgrammeLine(
                    currentProgramme = displayedCurrentProgramme,
                    nextProgramme = displayedNextProgramme,
                ),
                isLivePlayback = isLiveChannelPlayback && activeReplayProgramme == null,
                isFavorite = livePlaybackContext.isFavorite,
                pictureFormatLabel = pictureFormat.phoneLabel(),
                showPictureFormatAction = true,
                showOrientationAction = enablePhoneAutoRotation,
                showGuideAction = showGuideAction,
                showChannelListAction = showChannelListAction,
                castAvailable = castAvailable,
                isCasting = castService.isCasting,
                showSubtitleAction = isLiveChannelPlayback || subtitleTracks.isNotEmpty(),
                showAudioAction = isLiveChannelPlayback || audioTracks.isNotEmpty(),
                showFavoriteAction = showFavoriteAction,
                showSettingsAction = availableMobileSettings.isNotEmpty(),
                showPlaybackTransport = showPlaybackTransport,
                isPlaying = isPlaying,
                currentPosition = currentPosition,
                duration = duration,
                sliderPosition = sliderPosition,
                isSeeking = isSeeking,
                seekPreviewPositionMs = seekPreviewPositionMs,
                skipSegments = skipSegments,
                voiceOverlayMessage = voiceOverlayMessage,
                onBack = ::requestExitPlayer,
                onOpenPictureFormat = { showMobileSheet(MobilePlaybackSheet.Picker(MobilePlaybackPicker.PICTURE_FORMAT)) },
                orientation = mobileOrientation,
                onOrientationInteraction = { controlsInteractionTick++ },
                onRotateOrientation = {
                    mobileOrientation?.rotate(configuration.orientation)
                    controlsInteractionTick++
                },
                onOpenGuide = { showMobileSheet(MobilePlaybackSheet.Guide) },
                onOpenChannelList = { showMobileSheet(MobilePlaybackSheet.ChannelList) },
                onOpenMenu = { showMobileSheet(MobilePlaybackSheet.QuickActions) },
                onOpenSynopsis = { showSynopsis = true },
                onToggleFavorite = {
                    livePlaybackContext.currentChannel?.let(channelsViewModel::toggleFavorite)
                },
                onTogglePlayback = togglePlayback,
                onSeekBack = { seekBy(-10_000L) },
                onSeekForward = { seekBy(10_000L) },
                onOpenCast = {
                    if (currentUrl.isNotBlank()) {
                        castService.requestCast(
                            url = currentUrl,
                            title = currentTitle,
                            posterUrl = currentPosterUrl.ifBlank { null },
                        )
                    }
                    castService.showCastDialog()
                },
                onOpenSubtitlePicker = { showMobileSheet(MobilePlaybackSheet.Picker(MobilePlaybackPicker.SUBTITLE_TRACK)) },
                onOpenAudioPicker = { showMobileSheet(MobilePlaybackSheet.Picker(MobilePlaybackPicker.AUDIO_TRACK)) },
                onSliderValueChange = {
                    isSeeking = true
                    sliderPosition = it
                },
                onSliderValueChangeFinished = {
                    val target = (sliderPosition * duration).toLong()
                    val delta = target - currentPosition
                    performSeekTo(
                        targetMs = target,
                        userInitiated = true,
                        sourceDeltaMs = delta,
                        showTvFeedback = false,
                    )
                    isSeeking = false
                },
            )
        }

        if (inLiveBrowser) {
            MobileLiveBrowser(
                grid=inGuide, groups=mobileGroups, group=mobileGroup, playlist=channelsState.selectedPlaylistId.orEmpty(),
                selectGroup={ name ->
                    if (name != mobileGroup) {
                        mobileCategoryChannels=emptyList()
                        mobileGuideProgrammes=emptyMap()
                        browsedGroup=name
                    }
                },
                station=mobileStation,current=displayedCurrentProgramme,next=displayedNextProgramme,time=liveTime,playing=isPlaying,
                rows=mobileCategoryChannels,schedules=mobileGuideProgrammes,loading=mobileSheetLoading,error=mobileSheetError,
                switch={ guide ->
                    mobileSheetStack=mobileSheetStack.dropLast(1) + if(guide) MobilePlaybackSheet.Guide else MobilePlaybackSheet.ChannelList
                },
                close={ mobileSheetStack=emptyList();showControls=true },toggle=togglePlayback,
                retry={ channelsViewModel.ensureEpgLoaded(forceRefresh=true) },
                tune={ channel ->
                    if (channel.url == currentUrl) { mobileSheetStack=emptyList();showControls=true }
                    else {
                        browsedGroup?.let {channelsViewModel.loadCategoryChannels(it)}
                        switchToLiveChannel(channel)
                    }
                },
                favorite={ station ->
                    channelsViewModel.toggleFavorite(station)
                    mobileCategoryChannels=mobileCategoryChannels.map {
                        if(it.channel.url==station.url) it.copy(channel=it.channel.copy(isFavorite=!station.isFavorite)) else it
                    }
                },
                canReplay=::canReplayProgramme, replay=::replayProgramme,
            )
        } else if (!isTv && mobileActiveSheet != null) {
            MobilePlaybackSheetHost(
                plexQuality = plexQuality,
                activeSheet = mobileActiveSheet,
                canNavigateBack = mobileSheetStack.size > 1,
                sheetLoading = mobileSheetLoading,
                sheetError = mobileSheetError,
                isLivePlayback = isLiveChannelPlayback,
                isFavorite = livePlaybackContext.isFavorite,
                currentTitle = currentTitle,
                currentChannel = livePlaybackContext.currentChannel,
                currentProgramme = displayedCurrentProgramme,
                nextProgramme = displayedNextProgramme,
                playbackRuntimeInfo = playbackRuntimeInfo,
                subtitleTracks = subtitleTracks,
                audioTracks = audioTracks,
                audioDelayMs = audioDelayMs,
                subtitleDelayMs = subtitleDelayMs,
                onPreviewAudioDelay = ::previewAudioDelay,
                onPreviewSubtitleDelay = engine::setSubtitleDelay,
                onApplySubtitleDelay = { delayMs ->
                    subtitleDelayMs = delayMs
                    engine.setSubtitleDelay(delayMs)
                    mobileSheetStack = mobileSheetStack.dropLast(1)
                },
                playbackSpeed = playbackSpeed,
                pictureFormat = pictureFormat,
                liveBufferDurationMs = liveBufferDurationMs,
                liveAudioMode = channelsState.liveAudioOutputMode,
                availableSettings = supportedMobilePlaybackSettings(
                    isLivePlayback = isLiveChannelPlayback,
                    supportsLiveBufferControl = supportsLiveBufferControl,
                ),
                categoryChannels = mobileCategoryChannels,
                guideProgrammes = mobileGuideProgrammes,
                showEqualizerAction = audioEqualizer != null,
                handoffAvailable = handoffTargets.isNotEmpty() || !syncState.isAuthenticated,
                voiceState = voiceController.uiState.value.phase,
                onDismiss = {
                    mobileSheetStack = mobileSheetStack.dropLast(1)
                    showControls = true
                },
                onNavigateBack = { popMobileSheet() },
                onPushSheet = { pushMobileSheet(it) },
                onToggleFavorite = {
                    livePlaybackContext.currentChannel?.let(channelsViewModel::toggleFavorite)
                    mobileSheetStack = emptyList()
                },
                onOpenDevicePicker = {
                    when {
                        !syncState.isAuthenticated -> {
                            Toast.makeText(context, context.getString(R.string.player_create_profile_first), Toast.LENGTH_SHORT).show()
                        }
                        handoffTargets.isEmpty() -> {
                            syncCoordinator.refreshDevices()
                            Toast.makeText(context, context.getString(R.string.player_no_paired_tv), Toast.LENGTH_SHORT).show()
                        }
                        else -> {
                            showDevicePicker = true
                            mobileSheetStack = emptyList()
                        }
                    }
                },
                onLaunchVoice = {
                    if (
                        voiceController.uiState.value.phase == VoiceInputPhase.Error ||
                        voiceController.uiState.value.phase == VoiceInputPhase.Unsupported
                    ) {
                        voiceController.clearState()
                    }
                    voiceController.launch()
                    mobileSheetStack = emptyList()
                },
                onOpenEqualizer = {
                    showEqualizerSheet = true
                    mobileSheetStack = emptyList()
                },
                onSelectSubtitle = { track ->
                    if (track == null) {
                        engine.disableSubtitles()
                        subtitleChosenManually = true
                            subtitlesPreferredEnabled = false
                        preferredSubtitleTrackTag = null
                    } else {
                        engine.selectSubtitleTrack(track.id)
                        subtitleChosenManually = true
                        subtitlesPreferredEnabled = true
                        preferredSubtitleTrackTag = trackPreferenceTag(track)
                    }
                    mobileSheetStack = mobileSheetStack.dropLast(1)
                },
                onSelectAudio = { track ->
                    audioChosenManually = true
                        engine.selectAudioTrack(track.id)
                    preferredAudioTrackTag = trackPreferenceTag(track)
                    mobileSheetStack = mobileSheetStack.dropLast(1)
                },
                onApplyAudioDelay = { delayMs ->
                    audioDelayMs = delayMs
                    previewAudioDelay(delayMs)
                    mobileSheetStack = mobileSheetStack.dropLast(1)
                },
                onApplyPlaybackSpeed = { speed ->
                    playbackSpeed = speed
                    engine.setSpeed(speed)
                    mobileSheetStack = mobileSheetStack.dropLast(1)
                },
                onApplyPictureFormat = { selected ->
                    pictureFormat = selected
                    mobileSheetStack = mobileSheetStack.dropLast(1)
                },
                onApplyLiveAudioMode = { mode ->
                    channelsViewModel.setLiveAudioOutputMode(mode)
                    mobileSheetStack = mobileSheetStack.dropLast(1)
                },
                onApplyLiveBuffer = { durationMs ->
                    liveBufferDurationMs = durationMs
                    (engine as? ExoPlayerEngine)?.setLiveBufferSize(durationMs)
                    mobileSheetStack = mobileSheetStack.dropLast(1)
                },
                onPlayChannel = { channel ->
                    switchToLiveChannel(channel)
                },
                canReplayProgramme = { channel, programme ->
                    canReplayProgramme(channel, programme)
                },
                onReplayProgramme = { channel, programme ->
                    replayProgramme(channel, programme)
                },
                onToggleChannelFavorite = { channel ->
                    channelsViewModel.toggleFavorite(channel)
                },
            )
        }
    }

    if (showDevicePicker) {
        RegisterFocusRegion(focusCoordinator, PlaybackFocusRegion.DevicePickerOverlay) { true }
        SyncDevicePickerDialog(
            title = stringResource(R.string.player_play_on_device_title),
            devices = handoffTargets,
            onSelectDevice = { device ->
                showDevicePicker = false
                topMenuFocusTick++
                if (handoffContentId.isBlank()) {
                    Toast.makeText(context, context.getString(R.string.player_cannot_handoff), Toast.LENGTH_SHORT).show()
                    return@SyncDevicePickerDialog
                }
                scope.launch {
                    val result = syncCoordinator.sendPlaybackIntent(
                        targetDeviceId = device.id,
                        contentId = handoffContentId,
                        providerTarget = "torve",
                        positionMs = currentPosition,
                        mediaType = mediaType,
                    )
                    if (result.isSuccess) {
                        Toast.makeText(context, context.getString(R.string.player_sent_to, device.deviceName), Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(
                            context,
                            result.exceptionOrNull()?.message ?: "Failed to transfer playback",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
            onDismiss = {
                showDevicePicker = false
                topMenuFocusTick++
            },
        )
    }
}

@Composable
private fun ResumePlaybackPrompt(
    isTv: Boolean,
    title: String,
    resumeTargetMs: Long,
    onResume: () -> Unit,
    onStartOver: () -> Unit,
    onDismiss: () -> Unit = onStartOver,
) {
    if (isTv) {
        TvResumePlaybackOverlay(
            title = title.ifBlank { stringResource(R.string.player_resume_title) },
            resumeFromMs = resumeTargetMs,
            onResume = onResume,
            onStartOver = onStartOver,
            onDismiss = onDismiss,
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_resume_title)) },
        text = { Text(stringResource(R.string.player_resume_message, formatTime(resumeTargetMs))) },
        confirmButton = {
            TextButton(onClick = onResume) {
                Text(stringResource(R.string.player_resume))
            }
        },
        dismissButton = {
            TextButton(onClick = onStartOver) {
                Text(stringResource(R.string.player_start_over))
            }
        },
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun PlayerVideoSurface(
    useMpv: Boolean,
    engine: PlayerEngine,
    pictureFormat: PlayerPictureFormat,
    matchFrameRate: Boolean,
    subtitleClearancePx: Int,
    onMpvViewCreated: (MPVView) -> Unit,
    onMpvViewReleased: (MPVView) -> Unit,
    onExoPlayerViewCreated: (TorvePlayerView) -> Unit,
    onExoPlayerViewReleased: (TorvePlayerView) -> Unit,
) {
    if (useMpv) {
        val mpvBindingToken = remember { System.identityHashCode(engine) }
        AndroidView(
            factory = { ctx ->
                MPVView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    onMpvViewCreated(this)
                }
            },
            update = { view ->
                view.bindSurface(mpvBindingToken, "mobile_compose_update")
                view.configurePresentation(matchFrameRate, subtitleClearancePx, engine.state.isPlaying)
            },
            onRelease = { view ->
                view.releaseSurface("mobile_compose_release")
                onMpvViewReleased(view)
            },
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        AndroidView(
            factory = { ctx ->
                TorvePlayerView(ctx).apply {
                    useController = false
                    resizeMode = pictureFormat.exoResizeMode
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    onExoPlayerViewCreated(this)
                }
            },
            update = { view ->
                view.useController = false
                view.resizeMode = pictureFormat.exoResizeMode
                view.setPlayerSafely((engine as? ExoPlayerEngine)?.getExoPlayer(), "mobile_player_update")
                view.configurePresentation(matchFrameRate, subtitleClearancePx)
                onExoPlayerViewCreated(view)
            },
            onRelease = { view ->
                view.clearPlayerSafely("mobile_player_release")
                onExoPlayerViewReleased(view)
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** IconButton wrapper that shows an Amber border when focused (for D-pad / TV navigation). */
@Composable
private fun FocusableIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val reduceMotion = rememberTvReduceMotionPreference()
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    var activationKey by remember { mutableStateOf<Key?>(null) }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = when {
            reduceMotion -> 1f
            isPressed -> 0.9f
            focused -> 1.15f
            else -> 1f
        },
        label = "iconBtnScale",
    )
    val bgAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = when {
            isPressed -> 0.3f
            focused -> 0.15f
            else -> 0f
        },
        label = "iconBtnBg",
    )
    Box(
        modifier = modifier
            .scale(scale)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = bgAlpha), RoundedCornerShape(8.dp))
            .border(
                width = if (focused) 2.dp else 0.dp,
                color = if (focused) com.torve.android.ui.theme.Amber else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
            )
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) activationKey = null
                if (it.isFocused) {
                    onFocused?.invoke()
                }
            }
            // Keep a focus target even after touch input. The focused node must
            // also own Center, instead of relying on an inner clickable target.
            .onPreviewKeyEvent { event ->
                when (event.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                            activationKey = event.key
                        } else if (event.type == KeyEventType.KeyUp && activationKey == event.key) {
                            activationKey = null
                            onClick()
                        }
                        true
                    }
                    else -> false
                }
            }
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null, // custom feedback via scale + background
                onClick = onClick,
            )
            // 12dp padding ensures 24dp icon + 24dp padding = 48dp minimum touch target
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

internal sealed interface PlayerSubtitlePreparation {
    data class Ready(val subtitle: ExternalSubtitle, val file: File, val runtimeSuspicious: Boolean) : PlayerSubtitlePreparation
    data class Failed(val message: String) : PlayerSubtitlePreparation
}

internal suspend fun preparePlayerSubtitle(
    candidate: SubtitleCandidate,
    openSubtitlesClient: OpenSubtitlesClient,
    videoDurationMs: Long?,
    cacheDir: File,
): PlayerSubtitlePreparation {
    val validator = org.koin.core.context.GlobalContext.get().get<SubtitleDownloadValidator>()
    val url = when {
        candidate.directUrl != null -> candidate.directUrl
        candidate.osFileId != null -> openSubtitlesClient.getDownloadUrl(candidate.osFileId)
        else -> null
    } ?: return PlayerSubtitlePreparation.Failed("Subtitle download failed")
    val download = when (val result = validator.download(url, videoDurationMs, candidate.forced)) {
        is SubtitleDownloadValidator.Result.Failed -> return PlayerSubtitlePreparation.Failed(result.reason)
        is SubtitleDownloadValidator.Result.Ready -> result
    }
    var temporaryFile: File? = null
    try {
        val file = withContext(Dispatchers.IO) {
            File.createTempFile("player-subtitle-", ".tmp", cacheDir).also {
                temporaryFile = it
                it.writeBytes(download.bytes)
            }
        }
        val subtitle = ExternalSubtitle(
            url = android.net.Uri.fromFile(file).toString(),
            languageCode = candidate.languageCode.takeIf(String::isNotBlank),
            label = "${candidate.flagEmoji} ${candidate.languageName} - ${candidate.displayLabel}",
            mimeType = candidate.mimeType ?: com.torve.android.player.inferExternalSubtitleMimeType(url),
        )
        temporaryFile = null
        return PlayerSubtitlePreparation.Ready(subtitle, file, download.runtimeSuspicious)
    } catch (_: IOException) {
        return PlayerSubtitlePreparation.Failed("Could not save subtitle")
    } finally {
        temporaryFile?.delete()
    }
}

private suspend fun discoverPlayerSubtitleState(
    openSubtitlesClient: OpenSubtitlesClient,
    addonRepository: AddonRepository,
    metadataRepository: MetadataRepository,
    mediaId: String,
    showImdbId: String?,
    resolvedTmdbId: Int,
    mediaType: MediaType,
    seasonNumber: Int?,
    episodeNumber: Int?,
    currentTitle: String,
    catalogTitle: String,
    playbackUrl: String,
    openSubtitlesPageLimit: Int = INITIAL_PAGE_LIMIT,
    forceRefresh: Boolean = false,
    preferredSubtitleLanguage: String? = null,
): SubtitleFetchState {
    val discoveryService = org.koin.core.context.GlobalContext.get().get<SubtitleDiscoveryService>()
    var imdbId = showImdbId?.trim()?.takeIf(String::isNotBlank)
        ?: mediaId.extractImdbIdOrNull()
    if (imdbId == null && resolvedTmdbId > 0) {
        val type = if (mediaType == MediaType.SERIES) "tv" else "movie"
        imdbId = runCatching { metadataRepository.getDetail(type, resolvedTmdbId).imdbId }.getOrNull()
    }
    if (imdbId == null) return SubtitleFetchState.Empty
    val addons = runCatching { addonRepository.getInstalledAddons() }.getOrNull().orEmpty()
    val hasSubtitleAddon = addons.any { addon ->
        addon.isEnabled && addon.manifest.resources.any { it == "subtitles" }
    }
    if (!hasSubtitleAddon && !openSubtitlesClient.isConfiguredAsync()) return SubtitleFetchState.NoKey

    val fingerprint = SourceContinuationSessionStore.session.currentProfile()
        ?: SourceProfile.from(
            stream = ParsedStream(
                addonName = "Current playback",
                quality = "",
                title = currentTitle,
                directUrl = playbackUrl,
            ),
            resolvedUrl = playbackUrl,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
        )
    val discovery = runCatching {
        discoveryService.discover(
            SubtitleDiscoveryRequest(
                contentId = mediaId.ifBlank { imdbId },
                imdbId = imdbId,
                mediaType = mediaType,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                preferredLanguage = preferredSubtitleLanguage,
                fingerprint = fingerprint,
                contentTitle = catalogTitle,
                playbackUrl = playbackUrl,
                addons = addons,
                openSubtitlesPageLimit = openSubtitlesPageLimit,
                forceRefresh = forceRefresh,
            ),
        )
    }.onFailure { error ->
        Log.w("SubtitleMatch", "Source-aware subtitle discovery failed")
    }.getOrNull() ?: return SubtitleFetchState.Error

    Log.d(
        "SubtitleMatch",
        "candidates=${discovery.ranked.size} cached=${discovery.fromCache}",
    )
    return SubtitleFetchState.Results(
        subtitles = discovery.ranked.map(::toPlayerSubtitleCandidate),
        matchingRelease = discovery.fingerprint.releaseName
            ?: discovery.fingerprint.filename
            ?: currentTitle.ifBlank { "Current playback source" },
        movieHashAvailable = discovery.movieHashAvailable,
        hasStrongMatch = discovery.hasStrongMatch,
        providerStatus = discovery.providerReports.joinToString(" · ") { report ->
            "${report.provider}: ${report.status}"
        },
        openSubtitlesPageLimit = discovery.openSubtitlesPageLimit,
        canLoadMore = discovery.canLoadMore,
    )
}

private fun toPlayerSubtitleCandidate(ranked: RankedSubtitle): SubtitleCandidate {
    val subtitle = ranked.subtitle
    val (flag, languageName) = languageInfo(subtitle.language)
    val parsedRelease = parseSubtitleRelease(subtitle.releaseName ?: subtitle.subtitleFilename)
    return SubtitleCandidate(
        flagEmoji = flag,
        languageName = languageName,
        languageCode = subtitle.language.ifBlank { "?" },
        displayLabel = subtitle.subtitleFilename?.takeIf(String::isNotBlank)
            ?: subtitle.releaseName?.takeIf(String::isNotBlank)
            ?: languageName,
        directUrl = subtitle.directUrl,
        mimeType = subtitle.mimeType,
        osFileId = subtitle.subtitleFileId,
        releaseName = subtitle.releaseName,
        provider = subtitle.provider,
        fps = subtitle.fps,
        downloadCount = subtitle.downloadCount,
        recentDownloadCount = subtitle.recentDownloadCount,
        fromTrusted = subtitle.trustedUploader,
        uploaderName = subtitle.uploaderName,
        uploaderRank = subtitle.uploaderRank,
        hearingImpaired = subtitle.hearingImpaired,
        forced = subtitle.forced,
        aiTranslated = subtitle.aiTranslated,
        machineTranslated = subtitle.machineTranslated,
        ratings = subtitle.rating,
        voteCount = subtitle.voteCount,
        uploadDate = subtitle.uploadDate,
        matchTier = ranked.tier,
        matchScore = ranked.subtitleMatchScore,
        qualityScore = ranked.subtitleQualityScore,
        rankingReasons = ranked.reasons.map { reason ->
            "${if (reason.points >= 0) "+" else ""}${reason.points} ${reason.description}"
        },
        contentIdentityScore = ranked.contentIdentityScore,
        releaseMatchScore = ranked.releaseMatchScore,
        syncConfidenceScore = ranked.syncConfidenceScore,
        matchQuality = ranked.matchQuality,
        matchExplanation = ranked.matchExplanation,
        evidence = ranked.evidence,
        subtitleFormat = subtitle.format,
        sourceType = parsedRelease.sourceType,
        resolutionHeight = parsedRelease.resolutionHeight,
        videoCodec = parsedRelease.videoCodec,
        releaseGroup = parsedRelease.releaseGroup,
    )
}

private data class ResolvedPlayerCandidate(
    val stream: ParsedStream,
    val resolved: com.torve.domain.model.ResolvedStream,
    val playbackUrl: String,
)

private data class PlayerFallbackResolution(
    val winner: ResolvedPlayerCandidate?,
    val attemptedKeys: Set<String>,
)

private suspend fun resolveCandidateBatch(
    candidates: List<ParsedStream>,
    attemptedKeys: Set<String>,
    currentUrl: String,
    streamRepo: StreamRepository,
    provider: DebridServiceType?,
    apiKey: String,
    contextLabel: String,
): PlayerFallbackResolution {
    var attempted = attemptedKeys
    for (candidate in candidates.distinctBy(::playerStreamKey)) {
        val key = playerStreamKey(candidate)
        if (key in attempted) continue
        attempted = attempted + key
        val hostKey = StreamRuntimeTelemetry.keyForStream(candidate)
        StreamRuntimeTelemetry.recordPlayAttempt(hostKey)
        var resolved = try {
            withTimeoutOrNull(45_000L) { streamRepo.resolveStream(candidate, provider, apiKey) }
        } catch (_: Exception) {
            null
        }
        if (resolved == null) {
            StreamRuntimeTelemetry.recordStartupTimeout(hostKey, 45_000L)
            SourceContinuationSessionStore.session.recordOutcome(candidate, ContinuationPlaybackOutcome.STARTUP_TIMEOUT)
            streamRepo.reportPlaybackOutcome(candidate, provider, success = false)
            Log.w("Player", "continuation_candidate_failed context=$contextLabel reason=resolve_timeout")
            continue
        }
        if (candidate.isAddonHostedUrl()) {
            val readiness = runCatching { streamRepo.probeStreamReadiness(resolved.url.orEmpty()) }.getOrNull()
            if (readiness !is com.torve.domain.repository.StreamReadiness.Ready) {
                SourceContinuationSessionStore.session.recordOutcome(candidate, ContinuationPlaybackOutcome.RESOLVE_FAILURE)
                streamRepo.reportPlaybackOutcome(candidate, provider, success = false)
                Log.i("Player", "continuation_candidate_failed context=$contextLabel reason=not_ready")
                continue
            }
            resolved = resolved.copy(url = readiness.finalUrl)
        }
        val playbackUrl = resolved.transcodeUrls?.mp4 ?: resolved.transcodeUrls?.hls ?: resolved.url
        if (playbackUrl.isBlank() || playbackUrl == currentUrl) {
            SourceContinuationSessionStore.session.recordOutcome(candidate, ContinuationPlaybackOutcome.RESOLVE_FAILURE)
            streamRepo.reportPlaybackOutcome(candidate, provider, success = false)
            continue
        }
        return PlayerFallbackResolution(
            winner = ResolvedPlayerCandidate(candidate, resolved, playbackUrl),
            attemptedKeys = attempted,
        )
    }
    return PlayerFallbackResolution(winner = null, attemptedKeys = attempted)
}

private suspend fun findContinuationFallback(
    parsedMediaType: MediaType,
    imdbId: String,
    showTmdbId: Int?,
    title: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    durationMs: Long?,
    activeAudioLanguage: String?,
    currentUrl: String,
    attemptedKeys: Set<String>,
    queuedCandidates: List<ParsedStream>,
    streamRepo: StreamRepository,
    streamSelector: StreamSelector,
    addonRepo: AddonRepository,
    settingsViewModel: SettingsViewModel,
): PlayerFallbackResolution {
    val preferences = settingsViewModel.buildStreamPreferences()
    val addons = runCatching { addonRepo.getInstalledAddons() }.getOrDefault(emptyList())
    val debridAccounts = settingsViewModel.getDebridAccounts()
    val apiKey = settingsViewModel.getDebridApiKey()
    val provider = if (apiKey.isBlank()) null else settingsViewModel.getDebridProvider()
    val deviceCaps = DeviceCodecProbe.probe()
    val selectionContext = StreamSelectionContext(
        durationMs = durationMs?.takeIf { it > 0L },
        activeAudioLanguage = activeAudioLanguage,
        automatic = true,
    )
    val reference = SourceContinuationSessionStore.session.currentProfile()
    val startup = loadStartupPlaybackSelection(
        type = parsedMediaType,
        imdbId = imdbId,
        tmdbId = showTmdbId,
        contentTitle = title,
        season = seasonNumber,
        episode = episodeNumber,
        streamRepo = streamRepo,
        streamSelector = streamSelector,
        addons = addons,
        debridAccounts = debridAccounts,
        preferences = preferences,
        deviceCaps = deviceCaps,
        selectionContext = selectionContext,
    )
    val startupDecisions = reference?.let {
        streamSelector.rankPlayableVariantsForContinuation(
            startup.startupCandidates,
            it,
            preferences,
            deviceCaps,
            selectionContext = selectionContext,
        )
    }.orEmpty()
    if (reference != null) logContinuationRanking(reference, startupDecisions, "stability_startup")
    val startupCandidates = (queuedCandidates + startupDecisions.map(RankedContinuationSource::stream) +
        startup.autoplayCandidates).distinctBy(::playerStreamKey)
    val startupResult = resolveCandidateBatch(
        startupCandidates,
        attemptedKeys,
        currentUrl,
        streamRepo,
        provider,
        apiKey,
        "stability_startup",
    )
    if (startupResult.winner != null) return startupResult

    val fullStreams = streamRepo.fetchStreams(
        type = parsedMediaType,
        imdbId = imdbId,
        contentId = showTmdbId?.let { "tmdb:$it" },
        title = title,
        season = seasonNumber,
        episode = episodeNumber,
        addons = addons,
        debridAccounts = debridAccounts,
        preferences = preferences,
        fetchPolicy = StreamFetchPolicy.FULL,
    )
    val fullDecisions = reference?.let {
        streamSelector.rankPlayableVariantsForContinuation(
            fullStreams,
            it,
            preferences,
            deviceCaps,
            selectionContext = selectionContext,
        )
    }.orEmpty()
    if (reference != null) logContinuationRanking(reference, fullDecisions, "stability_full")
    val fullRanked = if (fullDecisions.isNotEmpty()) {
        fullDecisions.map(RankedContinuationSource::stream)
    } else {
        StreamFallbackOrdering.streamsInTryOrder(
            streams = streamSelector.rankPlayableVariants(
                fullStreams,
                preferences,
                deviceCaps,
                selectionContext = selectionContext,
            ),
            startupCandidates = startup.snapshot.candidates,
            keyOf = ::playerStreamKey,
        )
    }
    return resolveCandidateBatch(
        fullRanked,
        startupResult.attemptedKeys,
        currentUrl,
        streamRepo,
        provider,
        apiKey,
        "stability_full",
    )
}

private fun stagePlayerCandidate(candidate: ResolvedPlayerCandidate, origin: ContinuationSelectionOrigin) {
    val resolved = candidate.resolved
    SourceContinuationSessionStore.session.stageResolvedSource(
        stream = candidate.stream,
        playbackUrl = candidate.playbackUrl,
        alternatePlaybackUrls = listOfNotNull(
            resolved.url,
            resolved.transcodeUrls?.mp4,
            resolved.transcodeUrls?.hls,
            resolved.transcodeUrls?.webm,
        ),
        resolvedFileName = resolved.fileName,
        resolvedFileSize = resolved.fileSize,
        origin = origin,
    )
}

private data class PlayerStartupSelection(
    val snapshot: StartupCandidatesSnapshot,
    val startupCandidates: List<ParsedStream>,
    val autoplayCandidates: List<ParsedStream>,
) {
    val autoplayKeys: Set<String>
        get() = autoplayCandidates.mapTo(linkedSetOf()) { playerStreamKey(it) }
}

private suspend fun loadStartupPlaybackSelection(
    type: MediaType,
    imdbId: String,
    tmdbId: Int? = null,
    contentTitle: String? = null,
    season: Int?,
    episode: Int?,
    streamRepo: StreamRepository,
    streamSelector: StreamSelector,
    addons: List<com.torve.domain.model.InstalledAddon>,
    debridAccounts: Map<com.torve.domain.model.DebridServiceType, String>,
    preferences: com.torve.domain.model.StreamPreferences,
    deviceCaps: com.torve.domain.model.DeviceCodecCaps,
    selectionContext: StreamSelectionContext = StreamSelectionContext(),
): PlayerStartupSelection {
    val request = SourceAccelerationRequest(
        mediaType = type,
        imdbId = imdbId,
        contentId = tmdbId?.let { "tmdb:$it" },
        title = contentTitle,
        seasonNumber = season,
        episodeNumber = episode,
        context = SourceAccelerationContext(
            addons = addons,
            debridAccounts = debridAccounts,
            preferences = preferences,
            startupFetchPolicy = StreamFetchPolicy.PLAYBACK_STARTUP,
        ),
    )
    val snapshot = runCatching {
        streamRepo.getWarmStartupCandidates(request)
            ?: streamRepo.getStartupCandidates(request)
    }.getOrDefault(
        StartupCandidatesSnapshot(
            request = request,
            readinessState = com.torve.domain.model.ReadinessState.EMPTY,
            candidates = emptyList(),
        ),
    )
    val startupStreams = runCatching {
        streamRepo.fetchStreams(
            type = type,
            imdbId = imdbId,
            contentId = request.resolvedContentId,
            title = request.title,
            season = season,
            episode = episode,
            addons = addons,
            debridAccounts = debridAccounts,
            preferences = preferences,
            fetchPolicy = StreamFetchPolicy.PLAYBACK_STARTUP,
        )
    }.getOrDefault(emptyList())
    if (startupStreams.isEmpty()) {
        return PlayerStartupSelection(
            snapshot = snapshot,
            startupCandidates = emptyList(),
            autoplayCandidates = emptyList(),
        )
    }

    val rankedStartup = streamSelector.rankPlayableVariants(
        streams = startupStreams,
        preferences = preferences,
        deviceCaps = deviceCaps,
        selectionContext = selectionContext,
    )
    val highConfidenceKeys = StartupPlaybackPolicy.highConfidenceCandidateKeys(snapshot.candidates)
    val autoplayCandidates = if (highConfidenceKeys.isEmpty()) {
        emptyList()
    } else {
        rankedStartup.filter { playerStreamKey(it) in highConfidenceKeys }
    }
    return PlayerStartupSelection(
        snapshot = snapshot,
        startupCandidates = rankedStartup,
        autoplayCandidates = autoplayCandidates,
    )
}

@Composable
private fun PlayerCinematicLoading(
    title: String,
    backdropUrl: String?,
    posterUrl: String?,
    tmdbId: Int,
    mediaType: String,
    modifier: Modifier = Modifier,
) {
    com.torve.android.ui.components.CinematicContentLoading(
        title = title,
        backdropUrl = backdropUrl,
        posterUrl = posterUrl,
        tmdbId = tmdbId.takeIf { it > 0 },
        mediaType = MediaType.fromString(mediaType),
        modifier = modifier,
    )
}

private suspend fun List<ParsedStream>.firstResolvedOrNull(
    streamRepo: StreamRepository,
    provider: com.torve.domain.model.DebridServiceType?,
    apiKey: String,
    timeoutMs: Long,
    contextLabel: String,
    eventLabel: String,
    onCandidateUsed: (ParsedStream) -> Unit = {},
): com.torve.domain.model.ResolvedStream? {
    for (candidate in this) {
        val key = playerStreamKey(candidate)
        val hostKey = StreamRuntimeTelemetry.keyForStream(candidate)
        StreamRuntimeTelemetry.recordPlayAttempt(hostKey)
        val resolved = try {
            withTimeoutOrNull(timeoutMs) {
                streamRepo.resolveStream(candidate, provider, apiKey)
            }
        } catch (_: Exception) {
            null
        }
        var playableResolved = resolved
        if (resolved != null && candidate.isAddonHostedUrl()) {
            // Next-episode auto-resolve can't host the preparing overlay;
            // skip any candidate that isn't serving right now rather than
            // waiting on the cloud client.
            val readiness = streamRepo.probeStreamReadiness(resolved.url.orEmpty())
            if (readiness !is com.torve.domain.repository.StreamReadiness.Ready) {
                SourceContinuationSessionStore.session.recordOutcome(
                    candidate,
                    ContinuationPlaybackOutcome.RESOLVE_FAILURE,
                )
                android.util.Log.i(
                    "Player",
                    "${eventLabel}_skip context=$contextLabel reason=${readiness::class.simpleName}",
                )
                continue
            }
            playableResolved = resolved.copy(url = readiness.finalUrl)
        }
        if (resolved == null) {
            android.util.Log.w(
                "Player",
                "${eventLabel}_failed context=$contextLabel reason=resolve_failed",
            )
            StreamRuntimeTelemetry.recordStartupTimeout(hostKey, timeoutMs)
            SourceContinuationSessionStore.session.recordOutcome(
                candidate,
                ContinuationPlaybackOutcome.STARTUP_TIMEOUT,
            )
            streamRepo.reportPlaybackOutcome(candidate, provider, success = false)
            continue
        }
        val confirmedResolved = playableResolved ?: continue
        val nextUrl = confirmedResolved.transcodeUrls?.mp4
            ?: confirmedResolved.transcodeUrls?.hls
            ?: confirmedResolved.url
        if (nextUrl.isBlank()) {
            android.util.Log.w(
                "Player",
                "${eventLabel}_failed context=$contextLabel reason=blank_url",
            )
            streamRepo.reportPlaybackOutcome(candidate, provider, success = false)
            SourceContinuationSessionStore.session.recordOutcome(
                candidate,
                ContinuationPlaybackOutcome.RESOLVE_FAILURE,
            )
            continue
        }
        onCandidateUsed(candidate)
        return confirmedResolved
    }
    return null
}

private fun playerStreamKey(stream: ParsedStream): String = stream.playbackFileKey()

internal fun SourceContinuationSession.abandonPlaybackSource(
    playbackUrl: String,
    attemptedKeys: Set<String>,
    retryPlan: ContinuationRetryPlan?,
): Set<String> {
    val failed = recordPlaybackFailure(playbackUrl, ContinuationPlaybackOutcome.PLAYBACK_ERROR)
        ?: return attemptedKeys
    return includeFailedPlaybackSource(failed, attemptedKeys, retryPlan)
}

internal fun includeFailedPlaybackSource(
    failed: ParsedStream,
    attemptedKeys: Set<String>,
    retryPlan: ContinuationRetryPlan?,
): Set<String> {
    retryPlan?.markFailed(failed)
    return attemptedKeys + playerStreamKey(failed)
}

private fun logContinuationRanking(
    reference: com.torve.data.addon.SourceProfile,
    ranked: List<RankedContinuationSource>,
    context: String,
) {
    if (!BuildConfig.DEBUG) return
    Log.d("SourceContinuity", "event=$context candidateCount=${ranked.size}")
}

private suspend fun resolveAndPlayNextEpisode(
    canAdvance: () -> Boolean,
    ownsEpisode: (NextEpisodeInfo, String) -> Boolean,
    attachSession: (NextEpisodeInfo, String, String?) -> Unit,
    nextEpisodeInfo: NextEpisodeInfo?,
    showTmdbId: Int?,
    showImdbId: String?,
    seriesTitle: String,
    engine: PlayerEngine,
    streamRepo: StreamRepository,
    streamSelector: StreamSelector,
    addonRepo: AddonRepository,
    settingsViewModel: SettingsViewModel,
    saveProgress: suspend (WatchProgress) -> Unit,
    scrobbleStopProgress: (Long, Long) -> Double,
    watchSessionRecorder: WatchSessionRecorder,
    currentWatchSessionId: String?,
    mediaId: String,
    mediaType: String,
    posterUrl: String,
    backdropUrl: String,
    currentTitle: String,
    currentPosition: Long,
    duration: Long,
    activeAudioLanguage: String?,
    currentSeasonNumber: Int?,
    currentEpisodeNumber: Int?,
    requestPlayback: (String) -> Unit,
    onStateUpdate: (newSeason: Int, newEpisode: Int, newUrl: String, newTitle: String, newWatchSessionId: String?) -> Unit,
    onAutoplaySelection: (selected: ParsedStream, rankedCandidates: List<ParsedStream>) -> Unit,
    onResolvingChange: (Boolean) -> Unit,
    onFailed: () -> Unit,
    traktScrobbler: TraktScrobbler? = null,
    traktAccessToken: String = "",
    tmdbId: Int = 0,
) {
    var handedOff = false
    fun failIfCurrent() {
        if (handedOff) return
        if (canAdvance()) onFailed() else onResolvingChange(false)
    }
    suspend fun stillWanted(): Boolean {
        if (!kotlinx.coroutines.currentCoroutineContext().isActive || !canAdvance()) {
            onResolvingChange(false)
            return false
        }
        return true
    }
    if (!stillWanted()) return
    val nextEp = nextEpisodeInfo ?: run { failIfCurrent(); return }
    val imdbId = showImdbId ?: run { failIfCurrent(); return }

    onResolvingChange(true)
    try {
        val preferences = settingsViewModel.buildStreamPreferences()
        val addons = try { addonRepo.getInstalledAddons() } catch (_: Exception) { emptyList() }
        val debridAccounts = settingsViewModel.getDebridAccounts()
        val apiKey = settingsViewModel.getDebridApiKey()
        // Nullable provider: addon-hosted streams resolve without a local key.
        val provider: DebridServiceType? =
            if (apiKey.isBlank()) null else settingsViewModel.getDebridProvider()
        val deviceCaps = DeviceCodecProbe.probe()
        val continuityReference = SourceContinuationSessionStore.session.currentProfile()
        val selectionContext = StreamSelectionContext(
            durationMs = duration.takeIf { it > 0L },
            activeAudioLanguage = activeAudioLanguage,
            automatic = true,
        )
        val startupSelection = loadStartupPlaybackSelection(
            type = MediaType.SERIES,
            imdbId = imdbId,
            tmdbId = showTmdbId,
            contentTitle = seriesTitle,
            season = nextEp.seasonNumber,
            episode = nextEp.episodeNumber,
            streamRepo = streamRepo,
            streamSelector = streamSelector,
            addons = addons,
            debridAccounts = debridAccounts,
            preferences = preferences,
            deviceCaps = deviceCaps,
            selectionContext = selectionContext,
        )
        val startupContinuationRanking = continuityReference?.let { reference ->
            streamSelector.rankPlayableVariantsForContinuation(
                streams = startupSelection.startupCandidates,
                reference = reference,
                preferences = preferences,
                deviceCaps = deviceCaps,
                selectionContext = selectionContext,
            )
        }.orEmpty()
        if (continuityReference != null) {
            logContinuationRanking(continuityReference, startupContinuationRanking, "next_episode_startup")
        }
        val rankedStartupCandidates = startupContinuationRanking
            .map(RankedContinuationSource::stream)
            .ifEmpty { startupSelection.autoplayCandidates }
        if (rankedStartupCandidates.isNotEmpty()) {
            android.util.Log.i(
                "Player",
                "startup_autoplay_candidates_available context=next_episode count=${rankedStartupCandidates.size}",
            )
        }

        var selected: ParsedStream? = null
        var rankedCandidates = rankedStartupCandidates
        var resolved = rankedStartupCandidates.firstResolvedOrNull(
            streamRepo = streamRepo,
            provider = provider,
            apiKey = apiKey,
            timeoutMs = 45_000L,
            contextLabel = "next_episode",
            eventLabel = "startup_candidate",
            onCandidateUsed = { candidate ->
                selected = candidate
            },
        )

        if (resolved == null) {
            android.util.Log.i(
                "Player",
                "fallback_to_full_fetch context=next_episode startupCount=${rankedStartupCandidates.size}",
            )
            val fullStreams = streamRepo.fetchStreams(
                type = MediaType.SERIES,
                imdbId = imdbId,
                contentId = showTmdbId?.let { "tmdb:$it" },
                title = seriesTitle,
                season = nextEp.seasonNumber,
                episode = nextEp.episodeNumber,
                addons = addons,
                debridAccounts = debridAccounts,
                preferences = preferences,
                fetchPolicy = StreamFetchPolicy.FULL,
            )
            if (fullStreams.isEmpty()) {
                failIfCurrent()
                return
            }
            val fullContinuationRanking = continuityReference?.let { reference ->
                streamSelector.rankPlayableVariantsForContinuation(
                    streams = fullStreams,
                    reference = reference,
                    preferences = preferences,
                    deviceCaps = deviceCaps,
                    selectionContext = selectionContext,
                )
            }.orEmpty()
            if (continuityReference != null) {
                logContinuationRanking(continuityReference, fullContinuationRanking, "next_episode_full")
            }
            val ranked = if (fullContinuationRanking.isNotEmpty()) {
                fullContinuationRanking.map(RankedContinuationSource::stream)
            } else {
                val rankedBySelector = streamSelector.rankPlayableVariants(
                    streams = fullStreams,
                    preferences = preferences,
                    deviceCaps = deviceCaps,
                    selectionContext = selectionContext,
                )
                StreamFallbackOrdering.streamsInTryOrder(
                    streams = rankedBySelector,
                    startupCandidates = startupSelection.snapshot.candidates,
                    keyOf = ::playerStreamKey,
                )
            }
            if (ranked.isEmpty()) {
                failIfCurrent()
                return
            }
            rankedCandidates = ranked
            resolved = ranked.firstResolvedOrNull(
                streamRepo = streamRepo,
                provider = provider,
                apiKey = apiKey,
                timeoutMs = 45_000L,
                contextLabel = "next_episode_full",
                eventLabel = "continuation_candidate",
                onCandidateUsed = { candidate -> selected = candidate },
            )
            if (resolved == null) {
                failIfCurrent()
                return
            }
            android.util.Log.i(
                "Player",
                "full_fetch_winner_used context=next_episode",
            )
        }

        val selectedStream = selected ?: run {
            failIfCurrent()
            return
        }
        val playUrl = resolved.transcodeUrls?.mp4
            ?: resolved.transcodeUrls?.hls
            ?: resolved.url
        if (!stillWanted()) return

        // Save progress for the current episode before switching
        if (mediaId.isNotBlank() && duration > 0) {
            val progress = WatchProgress(
                mediaId = mediaId,
                mediaType = MediaType.fromString(mediaType),
                title = currentTitle,
                posterUrl = posterUrl.takeIf { it.isNotBlank() },
                backdropUrl = backdropUrl.takeIf { it.isNotBlank() },
                positionMs = currentPosition,
                durationMs = duration,
                seasonNumber = currentSeasonNumber,
                episodeNumber = currentEpisodeNumber,
                showTitle = seriesTitle.takeIf { it.isNotBlank() },
            )
            saveProgress(progress)
            if (!stillWanted()) return
            val showLevelId = showTmdbId?.takeIf { it > 0 }?.toString()
                ?: imdbId.takeIf { it.isNotBlank() }
                ?: tmdbId.takeIf { it > 0 }?.toString()
            if (!showLevelId.isNullOrBlank() && showLevelId != mediaId) {
                saveProgress(
                    progress.copy(
                        mediaId = showLevelId,
                        title = seriesTitle.ifBlank { currentTitle },
                    ),
                )
            }
        }

        // Build new title
        val sNum = nextEp.seasonNumber.toString().padStart(2, '0')
        val eNum = nextEp.episodeNumber.toString().padStart(2, '0')
        val newTitle = if (nextEp.episodeName.isNotBlank()) {
            "S${sNum}E${eNum} - ${nextEp.episodeName}"
        } else {
            "S${sNum}E${eNum}"
        }
        val rolloverAt = System.currentTimeMillis()

        val stopProgress = if (traktScrobbler != null && traktAccessToken.isNotBlank() && tmdbId > 0)
            scrobbleStopProgress(currentPosition, duration) else null
        // No suspension between the final check and transfer. In particular,
        // never create a zero-position next session for a rejected transition.
        if (!stillWanted()) return
        SourceContinuationSessionStore.session.stageResolvedSource(
            stream = selectedStream,
            playbackUrl = playUrl,
            alternatePlaybackUrls = listOfNotNull(
                resolved.url,
                resolved.transcodeUrls?.mp4,
                resolved.transcodeUrls?.hls,
                resolved.transcodeUrls?.webm,
            ),
            resolvedFileName = resolved.fileName,
            resolvedFileSize = resolved.fileSize,
            origin = ContinuationSelectionOrigin.AUTOMATIC,
        )
        onAutoplaySelection(selectedStream, rankedCandidates)

        engine.stop()
        onStateUpdate(nextEp.seasonNumber, nextEp.episodeNumber, playUrl, newTitle, null)
        handedOff = true
        requestPlayback(playUrl)

        // Finish the captured outgoing session after accepting the switch.
        if (traktScrobbler != null && stopProgress != null) {
            try {
                traktScrobbler.stop(
                    traktAccessToken, tmdbId, MediaType.SERIES, stopProgress,
                    season = currentSeasonNumber, episode = currentEpisodeNumber,
                )
            } catch (_: Exception) {}
        }
        runCatching {
            watchSessionRecorder.finishPlayerSession(
                sessionId = currentWatchSessionId,
                positionMs = currentPosition,
                durationMs = duration.takeIf { it > 0L },
                endedAt = rolloverAt,
            )
        }
        val nextShowId = showTmdbId?.takeIf { it > 0 }?.toString()
            ?: imdbId.takeIf { it.isNotBlank() }
            ?: mediaId.takeIf { it.isNotBlank() }
        // The outgoing session may have suspended during a profile change.
        // Never start the new episode under the owner that replaced it.
        if (!kotlinx.coroutines.currentCoroutineContext().isActive || !ownsEpisode(nextEp, playUrl)) return
        val nextWatchSessionId = nextShowId?.let { showId ->
            runCatching {
                watchSessionRecorder.startPlayerSession(
                    identity = WatchSessionMediaIdentity(
                        mediaId = showId,
                        mediaType = MediaType.SERIES,
                        title = newTitle,
                        showId = showId,
                        showTitle = seriesTitle,
                        seasonNumber = nextEp.seasonNumber,
                        episodeNumber = nextEp.episodeNumber,
                        posterUrl = posterUrl.takeIf { it.isNotBlank() },
                        backdropUrl = backdropUrl.takeIf { it.isNotBlank() },
                        tmdbId = showTmdbId?.takeIf { it > 0 } ?: tmdbId.takeIf { it > 0 },
                        imdbId = imdbId.takeIf { it.isNotBlank() },
                    ),
                    startedAt = rolloverAt,
                )
            }.getOrNull()
        }

        if (!kotlinx.coroutines.currentCoroutineContext().isActive || !ownsEpisode(nextEp, playUrl)) return
        attachSession(nextEp, playUrl, nextWatchSessionId)
        if (startupSelection.autoplayKeys.contains(playerStreamKey(selectedStream))) {
            android.util.Log.i(
                "Player",
                "startup_candidate_used context=next_episode",
            )
        }

        // Scrobble start for new episode
        if (traktScrobbler != null && traktAccessToken.isNotBlank() && tmdbId > 0) {
            try {
                traktScrobbler.start(
                    traktAccessToken, tmdbId, MediaType.SERIES, 0.0,
                    season = nextEp.seasonNumber, episode = nextEp.episodeNumber,
                )
            } catch (_: Exception) {}
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        if (!handedOff) onResolvingChange(false)
        throw cancelled
    } catch (_: Exception) {
        failIfCurrent()
    }
}


private enum class TopMenuFocusTarget {
    BACK,
    SYNOPSIS,
    CAST,
    HANDOFF,
    VOICE,
    SUBTITLE_TRACKS,
    AUDIO_TRACKS,
    AUDIO_DELAY,
    EQUALIZER,
    QUALITY,
    PICTURE_FORMAT,
    SPEED,
}


internal enum class PlayerPictureFormat(
    val shortLabel: String,
    val label: String,
    val aspectRatio: Float?,
    val fill: Boolean,
    val exoResizeMode: Int,
) {
    SOURCE("SRC", "Source", null, false, AspectRatioFrameLayout.RESIZE_MODE_FIT),
    FULLSCREEN("FILL", "Fullscreen", null, true, AspectRatioFrameLayout.RESIZE_MODE_FILL),
    RATIO_16_9("16:9", "16:9", 16f / 9f, false, AspectRatioFrameLayout.RESIZE_MODE_FIT),
    RATIO_4_3("4:3", "4:3", 4f / 3f, false, AspectRatioFrameLayout.RESIZE_MODE_FIT),
    RATIO_21_9("21:9", "21:9", 21f / 9f, false, AspectRatioFrameLayout.RESIZE_MODE_FIT),
    ;

    fun next(): PlayerPictureFormat {
        val all = entries
        val index = all.indexOf(this)
        return all[(index + 1) % all.size]
    }
}

private data class PlayerPlaybackPrefs(
    val audioDelayMs: Int,
    val playbackSpeed: Float,
    val pictureFormat: PlayerPictureFormat,
)

private data class PlayerTrackPrefs(
    val audioTrackTag: String?,
    val subtitleTrackTag: String?,
    val subtitlesEnabled: Boolean,
)

private fun buildPlayerPlaybackPrefsKey(
    mediaType: String,
    mediaId: String,
    showTmdbId: Int?,
    showImdbId: String?,
    title: String,
    url: String,
): String {
    val id = when {
        mediaId.isNotBlank() -> "${mediaType}:media:$mediaId"
        showTmdbId != null && showTmdbId > 0 -> "${mediaType}:tmdb:$showTmdbId"
        !showImdbId.isNullOrBlank() -> "${mediaType}:imdb:$showImdbId"
        title.isNotBlank() -> "${mediaType}:title:${title.lowercase()}"
        else -> "${mediaType}:url:${url.take(180)}"
    }
    return "player_playback_prefs_${id.hashCode().toUInt().toString(16)}"
}

private fun serializePlayerPlaybackPrefs(prefs: PlayerPlaybackPrefs): String {
    return "${prefs.audioDelayMs}|${prefs.playbackSpeed}|${prefs.pictureFormat.name}"
}

private fun parsePlayerPlaybackPrefs(raw: String): PlayerPlaybackPrefs? {
    val parts = raw.split('|')
    if (parts.size < 3) return null
    val delay = parts[0].toIntOrNull() ?: return null
    val speed = parts[1].toFloatOrNull() ?: return null
    val format = runCatching { PlayerPictureFormat.valueOf(parts[2]) }
        .getOrElse { PlayerPictureFormat.SOURCE }
    return PlayerPlaybackPrefs(
        audioDelayMs = delay.coerceIn(-2000, 2000),
        playbackSpeed = speed.coerceIn(0.25f, 3.0f),
        pictureFormat = format,
    )
}

private fun serializePlayerTrackPrefs(prefs: PlayerTrackPrefs): String {
    val audio = prefs.audioTrackTag.orEmpty()
    val subtitle = prefs.subtitleTrackTag.orEmpty()
    return "$audio|$subtitle|${if (prefs.subtitlesEnabled) "1" else "0"}"
}

private fun parsePlayerTrackPrefs(raw: String): PlayerTrackPrefs? {
    val parts = raw.split('|')
    if (parts.size < 3) return null
    return PlayerTrackPrefs(
        audioTrackTag = parts[0].ifBlank { null },
        subtitleTrackTag = parts[1].ifBlank { null },
        subtitlesEnabled = parts[2] == "1",
    )
}

private fun trackPreferenceTag(track: TrackDescription): String {
    return track.language
        ?.trim()
        ?.lowercase()
        ?.takeIf { it.isNotEmpty() }
        ?: track.label.trim().lowercase().take(48)
}

/**
 * Thin delegate to the module-level [com.torve.android.player.subtitleLanguageMatches].
 * Kept as a file-local name so the composable's LaunchedEffect reads cleanly.
 */
private fun languageMatches(trackLanguage: String?, preferredLowercased: String): Boolean =
    com.torve.android.player.subtitleLanguageMatches(trackLanguage, preferredLowercased)

/**
 * Thin delegate to the module-level [com.torve.android.player.selectPreferredSubtitle].
 */
private fun applyPreferredSubtitle(
    subtitleTracks: List<TrackDescription>,
    perContentTag: String?,
    preferredSubtitleLanguage: String?,
    audioFallbackLanguage: String?,
    selectTrack: (Int) -> Unit,
): Boolean = com.torve.android.player.selectPreferredSubtitle(
    subtitleTracks = subtitleTracks,
    perContentTag = perContentTag,
    preferredSubtitleLanguage = preferredSubtitleLanguage,
    audioFallbackLanguage = audioFallbackLanguage,
    selectTrack = selectTrack,
)

internal fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

private fun formatSkipDeltaLabel(deltaMs: Long): String {
    val sign = if (deltaMs >= 0L) "+" else "-"
    val totalSeconds = (deltaMs.absoluteValue / 1000L).coerceAtLeast(1L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return when {
        minutes > 0L && seconds > 0L -> "$sign${minutes}m ${seconds}s"
        minutes > 0L -> "$sign${minutes}m"
        else -> "$sign${seconds}s"
    }
}

internal fun stalledResumePositionMs(playerMs: Long?, stateMs: Long, controlsMs: Long): Long {
    // The controls and published state can be many seconds behind a stalled picture.
    // Prefer the actual media clock, including after a backward seek.
    return playerMs?.takeIf { it > 0L } ?: maxOf(stateMs, controlsMs, 0L)
}

internal fun shouldTryStalledVodBackup(
    failure: PlaybackFailure,
    currentUrl: String,
    fallbackUrl: String,
    backupUsed: Boolean,
    liveOrReplay: Boolean,
): Boolean {
    return failure == PlaybackFailure.STALLED && !liveOrReplay && !backupUsed &&
        fallbackUrl.isNotBlank() && fallbackUrl != currentUrl
}

internal fun String.isNonFatalRecoveryMessage(): Boolean {
    return this == "Audio recovered by changing the audio mode." ||
        this == "Switched to a compatible audio track." ||
        this == "Audio recovered by changing the playback engine." ||
        this == "Audio recovered with software decoding." ||
        this == "Audio confirmed with the mobile-reference playback path."
}

@Composable
private fun TvSeekFeedbackOverlay(
    deltaMs: Long,
    currentPositionMs: Long,
    targetPositionMs: Long,
    durationMs: Long,
) {
    val progressFraction = if (durationMs > 0L) {
        (targetPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val totalDurationLabel = if (durationMs > 0L) formatTime(durationMs) else "--:--"
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .padding(bottom = 46.dp)
                .fillMaxWidth(0.68f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xD9161D2A))
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatSkipDeltaLabel(deltaMs),
                    style = MaterialTheme.typography.titleLarge,
                    color = com.torve.android.ui.theme.Amber,
                )
                Text(
                    text = "${formatTime(targetPositionMs)} / $totalDurationLabel",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.9f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.22f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progressFraction)
                        .clip(RoundedCornerShape(999.dp))
                        .background(com.torve.android.ui.theme.Amber),
                )
            }
            Text(
                text = "${formatTime(currentPositionMs)} -> ${formatTime(targetPositionMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.75f),
            )
        }
    }
}

@Composable
private fun TvPictureFormatOverlay(
    currentFormat: PlayerPictureFormat,
    onSelect: (PlayerPictureFormat) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val options = PlayerPictureFormat.entries
    val itemRequesters = remember(options) { List(options.size) { FocusRequester() } }

    LaunchedEffect(currentFormat, options) {
        val index = options.indexOf(currentFormat).takeIf { it >= 0 } ?: 0
        val requester = itemRequesters.getOrNull(index) ?: return@LaunchedEffect
        repeat(8) {
            val requested = runCatching { requester.requestFocus(); true }.getOrDefault(false)
            if (requested) return@LaunchedEffect
            delay(40)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE0121620)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.62f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF111827))
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.player_picture_format),
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
            )
            Text(
                text = stringResource(R.string.player_enter_applies),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f),
            )

            options.forEachIndexed { index, option ->
                var focused by remember(option) { mutableStateOf(false) }
                val selected = option == currentFormat
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(itemRequesters[index])
                        .onFocusChanged { focused = it.isFocused }
                        .focusable()
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown &&
                                (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)
                            ) {
                                onSelect(option)
                                true
                            } else {
                                false
                            }
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelect(option) },
                        )
                        .border(
                            width = if (focused) 2.dp else 1.dp,
                            color = when {
                                focused -> com.torve.android.ui.theme.Amber
                                selected -> com.torve.android.ui.theme.Amber.copy(alpha = 0.6f)
                                else -> Color.White.copy(alpha = 0.15f)
                            },
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            when {
                                focused -> Color(0xFF22304A)
                                selected -> Color(0x332C3E62)
                                else -> Color(0x221B2438)
                            },
                        )
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = localizedUiText(option.label),
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color.White,
                    )
                    if (selected) {
                        Text(
                            text = localizedUiText("Active"),
                            style = MaterialTheme.typography.labelMedium,
                            color = com.torve.android.ui.theme.Amber,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackSelectionDialog(
    subtitleTracks: List<TrackDescription>,
    audioTracks: List<TrackDescription>,
    onSelectSubtitle: (TrackDescription?) -> Unit,
    onSelectAudio: (TrackDescription) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val subtitlesLabel = stringResource(R.string.player_subtitles)
    val audioLabel = stringResource(R.string.player_audio)
    val tabs = buildList {
        if (subtitleTracks.isNotEmpty()) add(subtitlesLabel)
        if (audioTracks.isNotEmpty()) add(audioLabel)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
        title = { Text(stringResource(R.string.player_track_selection)) },
        text = {
            Column {
                if (tabs.size > 1) {
                    TabRow(selectedTabIndex = selectedTab) {
                        tabs.forEachIndexed { index, tabTitle ->
                            Tab(
                                selected = selectedTab == index,
                                onClick = { selectedTab = index },
                                text = { Text(tabTitle) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                val showSubtitles = tabs.getOrNull(selectedTab) == subtitlesLabel

                LazyColumn {
                    if (showSubtitles) {
                        val allOff = subtitleTracks.none { it.isSelected }
                        item {
                            TrackRow(
                                label = stringResource(R.string.common_off),
                                isSelected = allOff,
                                onClick = { onSelectSubtitle(null) },
                            )
                        }
                        items(subtitleTracks) { track ->
                            TrackRow(
                                label = track.label,
                                isSelected = track.isSelected,
                                onClick = { onSelectSubtitle(track) },
                            )
                        }
                    } else {
                        items(audioTracks) { track ->
                            TrackRow(
                                label = track.label,
                                isSelected = track.isSelected,
                                onClick = { onSelectAudio(track) },
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun TrackRow(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = localizedUiText(label),
            style = MaterialTheme.typography.bodyLarge,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        if (isSelected) {
            Icon(
                Icons.Default.Check,
                contentDescription = stringResource(R.string.player_selected),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun AudioDelayDialog(
    currentDelayMs: Int,
    onDelayChange: (Int) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var localDelay by remember { mutableIntStateOf(currentDelayMs) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
        dismissButton = {
            TextButton(onClick = {
                localDelay = 0
                onReset()
            }) { Text(stringResource(R.string.common_reset)) }
        },
        title = { Text(stringResource(R.string.player_audio_delay)) },
        text = {
            Column {
                Text(stringResource(R.string.player_audio_delay_value, localDelay))
                Slider(
                    value = localDelay.toFloat(),
                    onValueChange = {
                        val v = (kotlin.math.round(it / 50f).toInt() * 50).coerceIn(-2000, 2000)
                        localDelay = v
                        onDelayChange(v)
                    },
                    valueRange = -2000f..2000f,
                    steps = 79,
                )
                Text(
                    localizedUiText("Use positive values if audio is ahead, negative if audio is behind."),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
    )
}

internal fun PlaybackFailure.recoveryMessage(): Int = when (this) {
    PlaybackFailure.UNSUPPORTED -> R.string.player_format_unsupported
    PlaybackFailure.STALLED -> R.string.player_output_stalled
    PlaybackFailure.NETWORK -> R.string.player_network_unavailable
    PlaybackFailure.PLAYBACK -> R.string.player_playback_failed
}

@Composable
private fun PlaybackErrorOverlay(
    message: String?,
    isTv: Boolean,
    live: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val failure = PlaybackFailure.from(message ?: return)
    val source = stringResource(if (live) R.string.nav_live_tv else R.string.player_video_source)
    val msg = stringResource(failure.recoveryMessage(), source)
    if (isTv) {
        TvPlaybackErrorBanner(
            message = msg,
            onRetry = onRetry,
            onDismiss = onDismiss,
            modifier = modifier,
        )
        return
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(32.dp),
        ) {
            Icon(
                Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = Color(0xFFE8A838),
                modifier = Modifier.size(48.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.player_playback_error),
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.7f),
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFE8A838),
                        contentColor = Color.Black,
                    ),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(stringResource(R.string.player_retry))
                }
                com.torve.android.ui.components.BackButton(onClick = onExit)
            }
        }
    }
}

@Composable
private fun TvPlaybackErrorBanner(
    message: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retryFocusRequester = remember(message) { FocusRequester() }
    val closeFocusRequester = remember(message) { FocusRequester() }
    var retryFocused by remember(message) { mutableStateOf(false) }
    var closeFocused by remember(message) { mutableStateOf(false) }

    LaunchedEffect(message) {
        withFrameNanos { }
        repeat(8) {
            val focused = runCatching {
                retryFocusRequester.requestFocus()
                true
            }.getOrDefault(false)
            if (focused) return@LaunchedEffect
            delay(40)
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth(0.88f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xE0151A22))
            .border(1.dp, Color(0x77E8A838), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Default.ErrorOutline,
            contentDescription = null,
            tint = Color(0xFFE8A838),
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = localizedUiText(message),
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onRetry,
            modifier = Modifier
                .focusRequester(retryFocusRequester)
                .focusProperties { right = closeFocusRequester }
                .onFocusChanged { retryFocused = it.isFocused },
            colors = ButtonDefaults.textButtonColors(
                containerColor = if (retryFocused) Color(0xFFE8A838) else Color.Transparent,
                contentColor = if (retryFocused) Color.Black else Color(0xFFE8A838),
            ),
        ) {
            Text(stringResource(R.string.player_retry))
        }
        TextButton(
            onClick = onDismiss,
            modifier = Modifier
                .focusRequester(closeFocusRequester)
                .focusProperties { left = retryFocusRequester }
                .onFocusChanged { closeFocused = it.isFocused },
            colors = ButtonDefaults.textButtonColors(
                containerColor = if (closeFocused) Color(0xFFE8A838) else Color.Transparent,
                contentColor = if (closeFocused) Color.Black else Color(0xFFE8A838),
            ),
        ) {
            Text(stringResource(R.string.common_close))
        }
    }
}

@Composable
private fun TvResumePlaybackOverlay(
    title: String,
    resumeFromMs: Long,
    onResume: () -> Unit,
    onStartOver: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val resumeRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        repeat(8) {
            val requested = runCatching { resumeRequester.requestFocus(); true }.getOrDefault(false)
            if (requested) return@LaunchedEffect
            delay(40)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xA6000000)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.64f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF101621))
                .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(18.dp))
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                maxLines = 1,
            )
            Text(
                text = stringResource(R.string.player_resume_message, formatTime(resumeFromMs)),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.84f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FocusableIconButton(
                    onClick = onResume,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(resumeRequester),
                ) {
                    Text(
                        text = stringResource(R.string.player_resume),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                FocusableIconButton(
                    onClick = onStartOver,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.player_start_over),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}
