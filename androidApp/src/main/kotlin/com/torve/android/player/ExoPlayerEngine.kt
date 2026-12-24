package com.torve.android.player

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import com.torve.android.tv.settings.supportsTvSubtitlePosition
import com.torve.android.tv.settings.tvSubtitlePosition
import com.torve.domain.model.Channel
import com.torve.domain.player.ExternalSubtitle
import com.torve.domain.player.LiveAudioOutputMode
import com.torve.domain.player.LiveAudioRecoveryMode
import com.torve.domain.player.LiveTuneState
import com.torve.domain.player.PlayerEngine
import com.torve.domain.player.PlayerListener
import com.torve.domain.player.PlayerState
import com.torve.domain.player.TrackDescription
import java.io.IOException
import java.util.Locale

internal fun inferExternalSubtitleMimeType(url: String): String = when {
    url.contains(".vtt", ignoreCase = true) -> MimeTypes.TEXT_VTT
    url.contains(".ttml", ignoreCase = true) || url.contains(".xml", ignoreCase = true) -> MimeTypes.APPLICATION_TTML
    else -> MimeTypes.APPLICATION_SUBRIP
}

/**
 * PlayerEngine backed by ExoPlayer (Media3 1.5.1).
 * Used as fallback when libmpv .so files are not available.
 *
 * Resilience:
 * - On audio codec error, silently falls back to a compatible track or disables audio
 * - On video codec error, notifies via onCodecError callback so the stream selection
 *   layer can retry with a safer variant
 * - Video quality filtering is handled upstream by StreamSelector (not at TrackSelector level)
 */
@UnstableApi
class ExoPlayerEngine(
    private val context: Context,
) : PlayerEngine {

    private var _state = PlayerState()
    override val state: PlayerState get() = _state

    private val listeners = mutableListOf<PlayerListener>()
    // A renderer rebuild changes the object owned by AndroidView and MediaSession.
    @get:JvmName("getObservedPlayer")
    private var exoPlayer by mutableStateOf<ExoPlayer?>(null)
    private var appliedBufferDurationMs = 0
    private var activeInput = PlaybackInput()
    private var tvRenditions: LiveHlsRenditions? = null

    internal fun enableLiveRenditionHints() {
        tvRenditions = LiveHlsRenditions()
    }

    private var itemGeneration = 0L
    private var terminal = false
    private var outputRetries = OutputRetryBudget(1, 15_000)
    private val outputHealth = OutputWatchdog()
    private val frozenClock = FrozenClock()
    private var waking = false

    private var configuredLiveChannel: Channel? = null

    private class PlaybackInput(
        val headers: Map<String, String> = emptyMap(),
        val subtitles: List<ExternalSubtitle> = emptyList(),
        val liveChannel: Channel? = null,
        var hlsKey: String? = null,
        var extraLiveMarginMs: Long = 0L,
        val firstLiveVisit: Boolean = false,
    )

    // The configuration may already describe another selection. Only play commits an input.
    internal fun activeLiveChannel(url: String): Channel? =
        activeInput.liveChannel?.takeIf { !terminal && it.url == url }

    internal fun matchesActiveInput(url: String, headers: Map<String, String>): Boolean =
        !terminal && currentUrl == url && activeInput.headers == headers

    internal fun canRetain(): Boolean = exoPlayer?.let { player ->
        state.canRetainPlayback(terminal || player.playerError != null)
    } == true

    private val outputWatchdog = object : Runnable {
        var posted = false

        override fun run() {
            posted = false
            val player = exoPlayer ?: return
            if (terminal || currentUrl == null || player.playbackState == Player.STATE_ENDED) return
            val snapshot = liveTuneStateMachine.snapshot()
            val active = player.playWhenReady && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
            val missingDecoder = snapshot.videoExpected && !snapshot.videoSupported &&
                !snapshot.videoSelected && player.currentTracks.containsType(C.TRACK_TYPE_VIDEO)
            val attached = player.surfaceSize.width != 0 && player.surfaceSize.height != 0
            val stalled = outputHealth.sample(
                now = SystemClock.elapsedRealtime(),
                playIntent = active,
                confirmed = state.hasConfirmedOutput(),
                position = player.currentPosition,
                videoRequired = attached && snapshot.videoExpected,
                renderedFrames = player.videoDecoderCounters?.renderedOutputBufferCount,
            )
            val frozen = frozenClock.sample(
                nowMs = SystemClock.elapsedRealtime(),
                playing = active && player.playbackState == Player.STATE_READY,
                positionMs = player.currentPosition,
            )
            if (frozen && !stalled && !missingDecoder) wakeOutput(player)
            if ((active && missingDecoder) || stalled) {
                val failure = if (missingDecoder) PlaybackFailure.UNSUPPORTED else PlaybackFailure.STALLED
                Log.w(TAG, "Playback output failed category=$failure")
                terminal = true
                player.stop()
                _state = _state.copy(isPlaying = false, isBuffering = false, isIdle = true)
                applyTuneSnapshot(liveTuneStateMachine.onFailure(false))
                notifyStateChanged()
                val alternate = onCodecError
                if (missingDecoder && alternate != null) {
                    alternate(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
                } else {
                    listeners.toList().forEach { it.onError(failure.name) }
                }
                return
            }
            startOutputWatchdog()
        }
    }

    /** Pausing and resuming restarts a sound output that Fire OS left paused. */
    private fun wakeOutput(player: ExoPlayer) {
        Log.w(TAG, "Playback clock stands still; restarting the output")
        waking = true
        player.playWhenReady = false
        mainHandler.postDelayed({
            if (waking && exoPlayer === player) player.playWhenReady = true
            waking = false
        }, 150L)
    }

    private fun startOutputWatchdog() {
        // A BUFFERING / READY burst must not move an already scheduled sample.
        if (!outputWatchdog.posted) {
            outputWatchdog.posted = mainHandler.postDelayed(outputWatchdog, 500L)
        }
    }

    private fun cancelOutputWatchdog() {
        mainHandler.removeCallbacks(outputWatchdog)
        outputWatchdog.posted = false
    }
    private var trackSelector: DefaultTrackSelector? = null

    private var currentSubtitleTracks = listOf<TrackDescription>()
    private var currentAudioTracks = listOf<TrackDescription>()
    private var trackGroups = listOf<Tracks.Group>()

    /**
     * Side-loaded subtitle tracks supplied by the caller for the next
     * [play] invocation. Consumed by [setPlaybackSource] when it builds
     * the MediaItem. Cleared on each play() call so the list never
     * carries across unrelated streams.
     */
    private var pendingExternalSubtitles: List<ExternalSubtitle> = emptyList()

    /**
     * One-shot HTTP request headers staged via
     * [setNextRequestHeaders]. Consumed by [setPlaybackSource] when it
     * builds the next MediaSource and cleared immediately after, so the
     * headers never leak to an unrelated stream the next time the user
     * picks a provider URL. Used by the LAN-library route to attach
     * `X-Torve-Lan-Auth` to the desktop hub's stream URL.
     */
    internal val playbackRequestAuthentication = com.torve.android.files.PlaybackRequestAuthentication()
    private var pendingRequestHeaders: Map<String, String> = emptyMap()
    /** Test-only accessor — the Android instrumentation test reads this. */
    @androidx.annotation.VisibleForTesting
    internal fun pendingRequestHeadersForTest(): Map<String, String> = pendingRequestHeaders
    private val delayProcessor = DelayAudioProcessor()
    private var changingAudioDelay = false
    @Volatile private var sinkIsPcm = false
    private val delayRoute = AudioDelayRoute()
    val equalizerProcessor = EqualizerAudioProcessor()

    /** Set by the player screen to enable codec-error fallback at the stream level. */
    var onCodecError: ((errorCode: Int) -> Unit)? = null

    /**
     * Set by the player screen to recover from a malformed or incorrectly labelled
     * media container at the stream-selection layer. ExoPlayer reports some MKV
     * parser failures as ERROR_CODE_UNSPECIFIED, so classification also inspects
     * the exception chain instead of relying on the numeric error code alone.
     */
    var onRecoverableSourceError: ((errorCode: Int) -> Unit)? = null

    /**
     * Gives the live TV screen one last chance to move playback to the alternate engine before
     * ExoPlayer declares the channel audio-incompatible and disables audio.
     */
    internal var onLiveAudioCompatibilityFailure: ((LiveAudioCompatibilityFailureReport) -> Boolean)? = null
    internal var testMediaSourceFactory: ((Context, String) -> MediaSource)? = null

    private var audioPassthroughEnabled = false
    private var preferSurroundCodecs = true
    private var liveAudioOutputMode = LiveAudioOutputMode.PREFER_COMPATIBLE
    private var userAudioPassthroughEnabled = false
    private var userPreferSurroundCodecs = true
    private var userLiveAudioOutputMode = LiveAudioOutputMode.PREFER_COMPATIBLE
    private var compatibleModeFallbackAttempted = false
    private var alternateTrackFallbackAttempted = false
    private var softwareAudioFallbackAttempted = false
    private var stereoPcmFallbackAttempted = false
    private var liveAudioRecoveryAttempts = 0
    private var currentPlaybackContext: LiveAudioPlaybackContext? = null
    private var rememberedCompatibilityHint: LiveAudioCompatibilityHint? = null
    private var rememberedTrackHintApplied = false
    private var currentAudioSignature: String? = null
    private var pendingSuccessfulRecoveryKind: LiveAudioRecoveryKind? = null
    private var sessionIncompatibleRecoverySkipped = false
    private var persistedTerminalFailureHint: LiveAudioTerminalFailureHint? = null
    private var pendingTrackRecoveryAfterReprepare: PendingTrackRecoveryAfterReprepare? = null
    private val attemptedAudioRecoveryKeys = mutableSetOf<String>()
    private var honorRememberedCompatibilityHint = true
    private var videoDecoderName: String? = null
    private var audioDecoderName: String? = null
    private var currentUrl: String? = null
    private var audioSinkErrorCount = 0
    private var lastAudioSinkErrorElapsedMs = 0L
    private var lastAudioSinkErrorSummary: String? = null
    internal var liveBufferDurationMs: Int = DEFAULT_LIVE_BUFFER_MS
    private var preferSoftwareAudioDecoding = false
    private var currentRendererPrefersSoftwareAudio = false
    private val liveTuneStateMachine = LiveTuneStateMachine(AUDIO_READINESS_TIMEOUT_MS)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var subtitleDelayMs = 0
    private val subtitleDelayState = SubtitleDelayState()
    private val audioReadinessTimeoutRunnable = Runnable {
        handleAudioReadinessTimeout("bounded_readiness_timeout")
    }

    private enum class PendingTrackRecoveryAfterReprepare {
        COMPATIBLE_MODE,
        SOFTWARE_AUDIO,
        STEREO_PCM,
    }

    private data class SelectedAudioTrackSnapshot(
        val group: Tracks.Group,
        val groupIndex: Int,
        val trackIndex: Int,
        val mime: String?,
        val language: String?,
        val channelCount: Int,
        val bitrate: Int,
        val label: String?,
    )

    private val exoListener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            _state = _state.copy(isPlaying = playing && !terminal)
            maybeConfirmTune("is_playing_changed")
            notifyStateChanged()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                cancelAudioReadinessTimeout()
                outputHealth.reset()
            } else {
                maybeConfirmTune("play_intent")
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            // Seeking or jumping to live can also empty the buffer. Do not
            // learn a new tune preference from a time-shifted visit.
            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                activeInput.hlsKey = null
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // The intentional stop/prepare below is neither completion nor a
            // failed live tune. Do not trigger episode/fallback handling for it.
            if (changingAudioDelay && playbackState == Player.STATE_IDLE) return
            // A confirmed channel can run dry waiting for the next playlist refresh.
            // Remember one segment of headroom for its next visit, never seek the current one.
            if (playbackState == Player.STATE_BUFFERING && activeInput.hlsKey != null &&
                _state.liveTuneState == LiveTuneState.PLAYING_CONFIRMED && !changingAudioDelay
            ) {
                val player = exoPlayer
                val manifest = player?.currentManifest as? androidx.media3.exoplayer.hls.HlsManifest
                if (manifest != null && player != null && player.playWhenReady && player.totalBufferedDuration in 0L..1_500L &&
                    player.currentMediaItem?.mediaId == "tune-$itemGeneration"
                ) {
                    activeInput.extraLiveMarginMs = LiveHlsRenditions.marginMs(manifest.mediaPlaylist)
                }
            }
            _state = _state.copy(
                isBuffering = playbackState == Player.STATE_BUFFERING,
                isIdle = playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED,
            )
            when (playbackState) {
                Player.STATE_BUFFERING -> applyTuneSnapshot(
                    liveTuneStateMachine.onPlaybackBuffering(SystemClock.elapsedRealtime()),
                )
                Player.STATE_READY -> {
                    if (!terminal) startOutputWatchdog()
                    exoPlayer?.let(::refreshPlaybackWindowState)
                    if (!_state.isEngineFallbackAllowed) {
                        applyTuneSnapshot(
                            liveTuneStateMachine.onPlaybackReady(SystemClock.elapsedRealtime()),
                        )
                    }
                    maybeConfirmTune("playback_ready")
                }
                Player.STATE_IDLE,
                Player.STATE_ENDED -> {
                    cancelAudioReadinessTimeout()
                    applyTuneSnapshot(liveTuneStateMachine.onFailure(fallbackAllowed = _state.isEngineFallbackAllowed))
                }
            }
            notifyStateChanged()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Playback failure ${error.playbackFailureSummary()}")
            val causeChain = error.buildCauseChainSummary()
            val isCodecError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED

            // Source selection and the optional live compatibility hook are independent.
            val alternate = when {
                currentPlaybackContext != null -> null
                isRecoverableContainerFailure(error.errorCode, causeChain) -> onRecoverableSourceError
                isCodecError || isDecoderAcquisitionFailure(error.errorCode) -> onCodecError
                else -> null
            }
            if (alternate != null) {
                terminal = true
                alternate(error.errorCode)
                return
            }
            if (onLiveAudioCompatibilityFailure == null) {
                val player = exoPlayer
                val writeFailed = error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
                val liveEdge = player?.isCurrentMediaItemLive == true
                val behind = error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && liveEdge
                if (player != null && (writeFailed || behind) && outputRetries.take(SystemClock.elapsedRealtime())) {
                    if (liveEdge) player.seekToDefaultPosition()
                    player.prepare()
                    return
                }
                if (error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED &&
                    player != null && !preferSoftwareAudioDecoding && outputRetries.take(SystemClock.elapsedRealtime())
                ) {
                    liveAudioOutputMode = LiveAudioOutputMode.FORCE_STEREO_PCM
                    audioPassthroughEnabled = false
                    preferSoftwareAudioDecoding = true
                    rebuildPlayerForAudioProfile("audio_track_init_failed")
                    trackSelector?.let { selector ->
                        selector.setParameters(
                            selector.parameters.buildUpon()
                                .setExceedAudioConstraintsIfNecessary(false)
                                .setMaxAudioChannelCount(2)
                                .build(),
                        )
                    }
                    return
                }
            } else if (isCodecError) {
                val player = exoPlayer
                val msg = error.message.orEmpty()
                val selectedAudio = player?.selectedAudioTrackSnapshot()
                val isAudioCodecError = msg.contains("AudioRenderer", ignoreCase = true) ||
                    msg.contains("AudioSink", ignoreCase = true) ||
                    causeChain.contains("AudioRenderer", ignoreCase = true) ||
                    causeChain.contains("AudioSink", ignoreCase = true) ||
                    causeChain.contains("AudioTrack", ignoreCase = true) ||
                    causeChain.contains("audio/eac3", ignoreCase = true) ||
                    causeChain.contains("audio/ac3", ignoreCase = true) ||
                    causeChain.contains("audio/aac", ignoreCase = true) ||
                    causeChain.contains("audio/mp4a-latm", ignoreCase = true) ||
                    causeChain.contains("audio/dts", ignoreCase = true) ||
                    causeChain.contains("audio/truehd", ignoreCase = true) ||
                    causeChain.contains("audio/mlp", ignoreCase = true) ||
                    isAc3FamilyMime(selectedAudio?.mime)

                if (isAudioCodecError) {
                    if (player != null && attemptLiveAudioRecovery(player, error, selectedAudio, error.playbackFailureSummary())) {
                        return
                    }
                    if (player != null) {
                        disableAudioAfterCompatibilityFailure(
                            player = player,
                            error = error,
                            selectedAudio = selectedAudio,
                            diagnostics = error.playbackFailureSummary(),
                        )
                        return
                    }
                }

            }
            terminal = true
            val failure = when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> PlaybackFailure.NETWORK
                else -> if (isCodecError) PlaybackFailure.UNSUPPORTED else PlaybackFailure.PLAYBACK
            }
            listeners.toList().forEach { it.onError(failure.name) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            val subs = mutableListOf<TrackDescription>()
            val audios = mutableListOf<TrackDescription>()
            val groups = mutableListOf<Tracks.Group>()

            for (group in tracks.groups) {
                groups.add(group)
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    val isSelected = group.isTrackSelected(i)
                    val label = format.label
                        ?: format.language?.let { Locale(it).displayLanguage }
                        ?: "Track ${i + 1}"

                    when (group.type) {
                        C.TRACK_TYPE_TEXT -> subs.add(
                            TrackDescription(
                                id = subs.size,
                                label = label,
                                language = format.language,
                                isSelected = isSelected,
                                formatHint = format.sampleMimeType,
                            ),
                        )
                        C.TRACK_TYPE_AUDIO -> audios.add(
                            TrackDescription(
                                id = audios.size,
                                label = label,
                                language = format.language,
                                isSelected = isSelected,
                                formatHint = format.sampleMimeType,
                                channelCount = format.channelCount.takeIf { it > 0 },
                            ),
                        )
                    }
                }
            }

            trackGroups = groups
            currentSubtitleTracks = subs
            currentAudioTracks = audios
            currentAudioSignature = tracks.buildAudioSignature()
            val selected = exoPlayer?.selectedAudioTrackSnapshot()
            applyTuneSnapshot(
                liveTuneStateMachine.onTracksDiscovered(
                    audioTrackCount = audios.size,
                    selectedAudioTrack = selected != null,
                    audioId = selected?.let { "${it.group.mediaTrackGroup.id}/${it.groupIndex}/${it.trackIndex}/${it.language}/${it.mime}" },
                    videoPresent = tracks.containsType(C.TRACK_TYPE_VIDEO),
                    videoSelected = tracks.isTypeSelected(C.TRACK_TYPE_VIDEO),
                    videoSupported = tracks.isTypeSupported(C.TRACK_TYPE_VIDEO),
                    nowElapsedMs = SystemClock.elapsedRealtime(),
                ),
            )
            logAudioInventory("tracks_changed", tracks)
            invalidateRememberedHintIfTrackMetadataChanged()
            invalidateTerminalFailureIfTrackMetadataChanged()
            applyRememberedCompatibleTrackIfNeeded()
            applyPendingTrackRecoveryIfNeeded()
            ensureAudioTrackSelectedIfNeeded()
            maybeConfirmTune("tracks_changed")
            listeners.forEach { it.onTracksChanged(audios, subs) }
            notifyStateChanged()
        }

    }

    private fun AnalyticsListener.EventTime.belongsToCurrentItem(): Boolean {
        val player = exoPlayer ?: return false
        if (terminal || currentUrl == null || timeline.isEmpty || windowIndex !in 0 until timeline.windowCount) return false
        val window = timeline.getWindow(windowIndex, androidx.media3.common.Timeline.Window())
        return window.mediaItem == player.currentMediaItem
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMsMs: Long,
        ) {
            videoDecoderName = decoderName
            // Decoder creation does not establish a rendered frame.
            notifyStateChanged()
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMsMs: Long,
        ) {
            audioDecoderName = decoderName
            maybeConfirmTune("audio_decoder_initialized")
            notifyStateChanged()
        }

        override fun onAudioPositionAdvancing(
            eventTime: AnalyticsListener.EventTime,
            playoutStartSystemTimeMs: Long,
        ) {
            if (!eventTime.belongsToCurrentItem()) return
            applyTuneSnapshot(liveTuneStateMachine.onAudioReady())
            maybeConfirmTune("audio_position_advancing")
            notifyStateChanged()
        }

        override fun onRenderedFirstFrame(
            eventTime: AnalyticsListener.EventTime,
            output: Any,
            renderTimeMs: Long,
        ) {
            if (!eventTime.belongsToCurrentItem()) return
            applyTuneSnapshot(liveTuneStateMachine.onVideoReady(SystemClock.elapsedRealtime()))
            maybeConfirmTune("rendered_first_frame")
            notifyStateChanged()
        }

        override fun onTimelineChanged(eventTime: AnalyticsListener.EventTime, reason: Int) {
            exoPlayer?.let(::refreshPlaybackWindowState)
            notifyStateChanged()
        }

        override fun onAudioSinkError(
            eventTime: AnalyticsListener.EventTime,
            audioSinkError: Exception,
        ) {
            recordAudioSinkError(audioSinkError)
        }

        override fun onAudioCodecError(
            eventTime: AnalyticsListener.EventTime,
            audioCodecError: Exception,
        ) {
            if (audioCodecError.buildCauseChainSummary().contains("AudioSink", ignoreCase = true)) {
                recordAudioSinkError(audioCodecError)
            }
        }
    }

    fun initialize() {
        createPlayer(preferSoftwareAudioDecoding = false)
        com.torve.data.replays.ReplayPlaybackActivity.retain(this)
        setAudioOutputPreferences(audioPassthroughEnabled, preferSurroundCodecs, liveAudioOutputMode)
    }

    private fun createPlayer(preferSoftwareAudioDecoding: Boolean) {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildImageRenderers(out: java.util.ArrayList<Renderer>) {
                // Torve playback does not use Media3 image tracks. Leaving the
                // renderer out avoids a Media3 duplicate ImageOutputBuffer
                // release crash seen during rapid TV focus/navigation churn.
            }

            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink {
                val sink = DefaultAudioSink.Builder(context)
                    .setAudioProcessorChain(
                        SpeedSafeAudioChain(
                            DefaultAudioSink.DefaultAudioProcessorChain(delayProcessor, equalizerProcessor),
                        ),
                    )
                    .build()
                val closeGate = if (com.torve.android.BuildConfig.FLAVOR.startsWith("amazon", ignoreCase = true)) {
                    OutputCloseGate(clock = SystemClock::elapsedRealtime)
                } else {
                    null
                }
                return DelayCompatibleAudioSink(sink, { sinkIsPcm = it }, closeGate) { delayProcessor.getDelayMs() != 0 }
            }

            override fun buildTextRenderers(
                context: Context,
                output: TextOutput,
                outputLooper: Looper,
                extensionRendererMode: Int,
                out: java.util.ArrayList<Renderer>,
            ) {
                val subtitleOutput = if (supportsTvSubtitlePosition) {
                    PositionedSubtitleOutput(output) { tvSubtitlePosition(context) }
                } else {
                    output
                }
                out.add(
                    SubtitleDelayRenderer(
                        delegate = TextRenderer(subtitleOutput, outputLooper),
                        delayState = subtitleDelayState,
                    ),
                )
            }
        }
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(
                if (preferSoftwareAudioDecoding) {
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                } else {
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                },
            )

        val selector = DefaultTrackSelector(context).also { defaultTrackSelector ->
            defaultTrackSelector.setParameters(
                defaultTrackSelector.parameters
                    .buildUpon()
                    .setExceedAudioConstraintsIfNecessary(true)
                    .build(),
            )
        }
        trackSelector = selector

        // Buffer size is user-configurable via the live playback menu.
        // Default is 50s (TiviMate baseline); lower values reduce live-edge
        // drift at the cost of less network-jitter absorption.
        // Floor at 2500ms — video decoders need at least one full GOP to render.
        val bufMs = liveBufferDurationMs.coerceAtLeast(2_500)
        appliedBufferDurationMs = bufMs
        val playbackStart = if (bufMs <= 5_000) bufMs else 1_000
        val playbackAfterRebuffer = if (bufMs <= 5_000) bufMs else 2_000
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(bufMs, bufMs, playbackStart, playbackAfterRebuffer)
            .build()
        // TiviMate uses default extractor flags — no FLAG_ALLOW_NON_IDR_KEYFRAMES
        // which can cause decoding artifacts and frame timing instability.
        val extractorsFactory = DefaultExtractorsFactory()
            .setTsExtractorFlags(
                DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS,
            )
        val mediaSourceFactory = DefaultMediaSourceFactory(context, extractorsFactory)

        exoPlayer = ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(selector)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()
            .also {
                it.addListener(exoListener)
                it.addAnalyticsListener(analyticsListener)
            }
        trackSelector = selector
        currentRendererPrefersSoftwareAudio = preferSoftwareAudioDecoding
    }

    private fun rebuildPlayerForAudioProfile(reason: String, restoreMedia: Boolean = true) {
        val previousPlayer = exoPlayer
        val mediaUri = currentUrl ?: previousPlayer?.currentMediaItem?.localConfiguration?.uri?.toString()
        val resumePositionMs = previousPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val playIntent = previousPlayer?.playWhenReady ?: true
        val volume = previousPlayer?.volume ?: 1f
        val playbackParameters = previousPlayer?.playbackParameters
        val selection = previousPlayer?.trackSelectionParameters
        cancelAudioReadinessTimeout()

        runCatching {
            previousPlayer?.removeListener(exoListener)
            previousPlayer?.removeAnalyticsListener(analyticsListener)
            previousPlayer?.stop()
            previousPlayer?.release()
        }.onFailure { error ->
            Log.w(TAG, "Ignoring late ExoPlayer rebuild release during $reason")
        }

        createPlayer(preferSoftwareAudioDecoding = preferSoftwareAudioDecoding)
        exoPlayer?.let { replacement ->
            replacement.volume = volume
            playbackParameters?.let { replacement.playbackParameters = it }
            if (restoreMedia && selection != null) replacement.trackSelectionParameters = selection
        }
        applyEffectiveAudioOutputPreferences(
            passthroughEnabled = audioPassthroughEnabled,
            preferSurround = preferSurroundCodecs,
            outputMode = liveAudioOutputMode,
        )
        Log.i(
            TAG,
            "LiveTune rebuild: " +
                "reason=$reason softwareAudio=$preferSoftwareAudioDecoding",
        )
        mediaUri?.takeIf { restoreMedia }?.let { uri ->
            exoPlayer?.apply {
                itemGeneration++
                applyTuneSnapshot(liveTuneStateMachine.begin(SystemClock.elapsedRealtime()))
                setPlaybackSource(uri, activeInput)
                this.playWhenReady = playIntent
                prepare()
                if (resumePositionMs > 0L) {
                    runCatching {
                        if (isCurrentMediaItemSeekable || !isCurrentMediaItemLive) {
                            seekTo(resumePositionMs)
                        } else {
                            seekToDefaultPosition()
                        }
                    }
                }
                startOutputWatchdog()
            }
        }
    }

    fun setLivePlaybackContext(channel: Channel?, honorRememberedHint: Boolean = true) {
        honorRememberedCompatibilityHint = honorRememberedHint
        configuredLiveChannel = channel
        currentPlaybackContext = channel?.let(LiveAudioPlaybackContext::fromChannel)
        rememberedCompatibilityHint = if (honorRememberedHint) {
            currentPlaybackContext?.let {
                LiveAudioCompatibilityStore.resolveHint(context, it)
            }
        } else {
            null
        }
        rememberedTrackHintApplied = false
        currentAudioSignature = null
        persistedTerminalFailureHint = null
    }

    private fun currentPreferenceKey(): String {
        return buildLiveAudioPreferencesKey(
            passthroughEnabled = userAudioPassthroughEnabled,
            preferSurround = userPreferSurroundCodecs,
            outputMode = userLiveAudioOutputMode,
        )
    }

    private fun applyRememberedCompatibilityHintIfAvailable() {
        rememberedCompatibilityHint = if (honorRememberedCompatibilityHint) {
            currentPlaybackContext?.let {
                LiveAudioCompatibilityStore.resolveHint(context, it)
            }
        } else {
            null
        }
        rememberedTrackHintApplied = false
        val hint = rememberedCompatibilityHint
        if (hint != null) {
            preferSoftwareAudioDecoding = hint.softwareAudioRequired
            Log.d(
                TAG,
                "Applying remembered live audio hint kind=${hint.recoveryKind} mode=${hint.outputMode} " +
                    "softwareAudio=${hint.softwareAudioRequired}",
            )
            applyEffectiveAudioOutputPreferences(
                passthroughEnabled = hint.passthroughEnabled,
                preferSurround = hint.preferSurround,
                outputMode = hint.liveAudioOutputMode(),
            )
        } else {
            preferSoftwareAudioDecoding = false
            applyEffectiveAudioOutputPreferences(
                passthroughEnabled = userAudioPassthroughEnabled,
                preferSurround = userPreferSurroundCodecs,
                outputMode = userLiveAudioOutputMode,
            )
        }
    }

    override fun play(url: String, externalSubtitles: List<ExternalSubtitle>) {
        // Stage subs for the next MediaItem build, then delegate to the
        // single-arg form so all the existing setup stays in one place.
        pendingExternalSubtitles = externalSubtitles
        play(url)
    }

    /** Set the initial offset before prepare, so no frame or progress at zero precedes it. */
    internal fun playAtBookmark(url: String, subtitles: List<ExternalSubtitle>, positionMs: Long) {
        pendingExternalSubtitles = subtitles
        play(url, positionMs.coerceAtLeast(0L), startPlaying = true)
    }

    /** Change only the media item. Keep the existing surface, playback session and pause state. */
    internal fun playPlexVersion(url: String, headers: Map<String, String>, positionMs: Long,
        startPlaying: Boolean, subtitles: List<ExternalSubtitle>) {
        setNextRequestHeaders(headers + ("Torve-Internal-Origin-Scope" to url))
        pendingExternalSubtitles = subtitles
        play(url, positionMs.coerceAtLeast(0L), startPlaying)
    }

    internal fun reloadWithSubtitles(url: String, externalSubtitles: List<ExternalSubtitle>) {
        val player = exoPlayer ?: return
        val positionMs = player.currentPosition.takeIf { player.isCurrentMediaItemSeekable }
        pendingExternalSubtitles = externalSubtitles
        play(url, positionMs, player.playWhenReady)
    }

    override fun setNextRequestHeaders(headers: Map<String, String>) {
        // Defensive copy — caller can reuse / mutate their map after
        // staging without affecting the captured value.
        pendingRequestHeaders = if (headers.isEmpty()) emptyMap() else headers.toMap()
    }

    // ExoPlayer attaches the staged headers via DefaultHttpDataSource —
    // see line ~1257 where they're consumed before MediaSource build.
    override val supportsRequestHeaders: Boolean = true

    override fun play(url: String) = play(url, positionMs = null, startPlaying = true)

    private fun rememberLiveRendition() {
        val history = tvRenditions ?: return
        val key = activeInput.hlsKey ?: return
        val player = exoPlayer ?: return
        if (terminal || !player.isPlaying || !player.isCurrentMediaItemLive ||
            _state.liveTuneState != LiveTuneState.PLAYING_CONFIRMED ||
            player.currentMediaItem?.mediaId != "tune-$itemGeneration"
        ) return
        val manifest = player.currentManifest as? androidx.media3.exoplayer.hls.HlsManifest ?: return
        history.remember(key, manifest.multivariantPlaylist, player.videoFormat ?: return, activeInput.extraLiveMarginMs)
    }

    private fun play(url: String, positionMs: Long?, startPlaying: Boolean) {
        if (currentUrl != url) rememberLiveRendition()
        delayRoute.reset()
        terminal = false
        itemGeneration++
        outputHealth.reset()
        outputRetries = OutputRetryBudget(1, 15_000)
        currentUrl = url
        val hlsKey = if (tvRenditions != null && pendingRequestHeaders.isEmpty() &&
            pendingExternalSubtitles.isEmpty() && configuredLiveChannel?.url == url &&
            (url.startsWith("https://") || url.startsWith("http://")) &&
            url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
        ) currentPlaybackContext?.let { LiveHlsRenditions.key(it.sessionKey, url) } else null
        activeInput = PlaybackInput(
            pendingRequestHeaders, pendingExternalSubtitles.toList(), configuredLiveChannel, hlsKey,
            extraLiveMarginMs = hlsKey?.let { tvRenditions?.marginFor(it) } ?: 0L,
            firstLiveVisit = hlsKey != null && tvRenditions?.hasVisited(hlsKey) == false,
        )
        pendingRequestHeaders = emptyMap()
        pendingExternalSubtitles = emptyList()
        compatibleModeFallbackAttempted = false
        alternateTrackFallbackAttempted = false
        softwareAudioFallbackAttempted = false
        stereoPcmFallbackAttempted = false
        liveAudioRecoveryAttempts = 0
        currentAudioSignature = null
        pendingSuccessfulRecoveryKind = null
        pendingTrackRecoveryAfterReprepare = null
        attemptedAudioRecoveryKeys.clear()
        sessionIncompatibleRecoverySkipped = currentPlaybackContext?.let {
            LiveAudioCompatibilityStore.isSessionIncompatible(it, currentPreferenceKey())
        } == true
        persistedTerminalFailureHint = currentPlaybackContext?.let {
            LiveAudioCompatibilityStore.resolveTerminalFailure(
                context = context,
                playbackContext = it,
                preferencesKey = currentPreferenceKey(),
            )
        }
        if (persistedTerminalFailureHint != null) {
            sessionIncompatibleRecoverySkipped = true
            Log.i(
                TAG,
                "Short-circuiting Exo live audio recovery for known terminal failure " +
                    "mime=${persistedTerminalFailureHint?.selectedMime ?: "unknown"} " +
                    "recovery=${persistedTerminalFailureHint?.finalRecoveryMode ?: "unknown"}",
            )
        }
        applyRememberedCompatibilityHintIfAvailable()
        if (currentRendererPrefersSoftwareAudio != preferSoftwareAudioDecoding ||
            appliedBufferDurationMs != liveBufferDurationMs.coerceAtLeast(2_500)
        ) {
            rebuildPlayerForAudioProfile("apply_playback_profile", restoreMedia = false)
        }
        cancelAudioReadinessTimeout()
        Log.i(
            "LiveTune",
            "Starting live tune engine=${LivePlayerEngineId.EXOPLAYER.storageValue} " +
                "passthrough=$audioPassthroughEnabled " +
                "audioMode=${liveAudioOutputMode.storageValue} " +
                "preferSurround=$preferSurroundCodecs " +
                "softwareAudio=$preferSoftwareAudioDecoding " +
                "sessionRecoverySkipped=$sessionIncompatibleRecoverySkipped",
        )
        resetAudioSinkErrorTelemetry()
        exoPlayer?.apply {
            stop()
            clearMediaItems()
            _state = PlayerState(isIdle = false, isBuffering = true)
            applyTuneSnapshot(liveTuneStateMachine.begin(SystemClock.elapsedRealtime()))
            setPlaybackSource(url, activeInput)
            positionMs?.let { seekTo(it) }
            playWhenReady = startPlaying
            prepare()
        }
        _state = _state.copy(isIdle = false, isBuffering = true)
        startOutputWatchdog()
        notifyStateChanged()
    }

    override fun pause() {
        waking = false
        exoPlayer?.playWhenReady = false
    }

    override fun resume() {
        exoPlayer?.playWhenReady = true
    }

    override fun stop() {
        waking = false
        cancelOutputWatchdog()
        currentUrl = null
        activeInput = PlaybackInput()
        configuredLiveChannel = null
        cancelAudioReadinessTimeout()
        exoPlayer?.stop()
        persistedTerminalFailureHint = null
        _state = PlayerState()
        notifyStateChanged()
    }

    override fun seekTo(positionMs: Long) {
        exoPlayer?.seekTo(positionMs)
    }

    override fun seekRelative(deltaMs: Long) {
        val player = exoPlayer ?: return
        player.seekTo(player.currentPosition + deltaMs)
    }

    override fun setSpeed(speed: Float) {
        exoPlayer?.setPlaybackSpeed(speed)
    }

    override fun getSubtitleTracks(): List<TrackDescription> = currentSubtitleTracks
    override fun getAudioTracks(): List<TrackDescription> = currentAudioTracks

    override fun selectSubtitleTrack(id: Int) {
        val player = exoPlayer ?: return
        val textGroups = trackGroups.filter { it.type == C.TRACK_TYPE_TEXT }
        selectTrackInGroup(player, textGroups, id, C.TRACK_TYPE_TEXT)
    }

    override fun selectAudioTrack(id: Int) {
        val player = exoPlayer ?: return
        val audioGroups = trackGroups.filter { it.type == C.TRACK_TYPE_AUDIO }
        selectTrackInGroup(
            player = player,
            groups = audioGroups,
            trackIndex = id,
            trackType = C.TRACK_TYPE_AUDIO,
            restartPlayback = true,
            exceedRendererCapabilitiesIfNecessary = true,
        )
    }

    private fun selectTrackInGroup(
        player: ExoPlayer,
        groups: List<Tracks.Group>,
        trackIndex: Int,
        trackType: Int,
        restartPlayback: Boolean = false,
        exceedRendererCapabilitiesIfNecessary: Boolean = false,
    ) {
        var idx = 0
        for (group in groups) {
            for (i in 0 until group.length) {
                if (idx == trackIndex) {
                    applyTrackSelectionOverride(
                        player = player,
                        trackType = trackType,
                        group = group,
                        trackIndex = i,
                        exceedRendererCapabilitiesIfNecessary = exceedRendererCapabilitiesIfNecessary,
                    )
                    if (restartPlayback) {
                        restartPlaybackAfterAudioFallback(player, player.currentPosition)
                    }
                    return
                }
                idx++
            }
        }
    }

    override fun disableSubtitles() {
        val player = exoPlayer ?: return
        val selector = trackSelector
        if (selector != null) {
            selector.setParameters(
                selector.parameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build(),
            )
        } else {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        }
    }

    private fun attemptLiveAudioRecovery(
        player: ExoPlayer,
        error: PlaybackException,
        selectedAudio: SelectedAudioTrackSnapshot?,
        diagnostics: String,
    ): Boolean {
        val bestCandidate = player.findBestAudioRecoveryCandidate()
        if (sessionIncompatibleRecoverySkipped || liveAudioRecoveryAttempts >= MAX_LIVE_AUDIO_RECOVERY_ATTEMPTS) {
            logAudioFailureDiagnostics(
                player = player,
                error = error,
                selectedAudio = selectedAudio,
                diagnostics = diagnostics,
                fallbackPath = "recovery_skipped",
                alternateTrackExists = bestCandidate != null,
                alternateTrack = bestCandidate,
            )
            return false
        }

        val resumePositionMs = player.currentPosition.coerceAtLeast(0L)
        when (
            AudioTrackRecoveryPlanner.nextAction(
                AudioRecoveryPlanInput(
                    alternateTrackAvailable = bestCandidate != null,
                    alternateTrackAttempted = alternateTrackFallbackAttempted,
                    compatibleModeAttempted = compatibleModeFallbackAttempted,
                    softwareAudioAttempted = softwareAudioFallbackAttempted,
                    stereoPcmAttempted = stereoPcmFallbackAttempted,
                    passthroughEnabled = audioPassthroughEnabled,
                    preferSurround = preferSurroundCodecs,
                    outputMode = liveAudioOutputMode,
                ),
            )
        ) {
            ExoAudioRecoveryAction.SWITCH_TRACK -> {
                val candidate = bestCandidate ?: return false
                alternateTrackFallbackAttempted = true
                liveAudioRecoveryAttempts += 1
                pendingSuccessfulRecoveryKind = LiveAudioRecoveryKind.COMPATIBLE_TRACK
                applyTuneSnapshot(
                    liveTuneStateMachine.onRecoveryStarted(
                        LiveAudioRecoveryMode.TRACK_RESELECT,
                        SystemClock.elapsedRealtime(),
                    ),
                )
                selectAudioRecoveryCandidate(player, candidate)
                restartPlaybackAfterAudioFallback(player, resumePositionMs)
                logAudioFailureDiagnostics(
                    player = player,
                    error = error,
                    selectedAudio = selectedAudio,
                    diagnostics = diagnostics,
                    fallbackPath = "switch_track:${candidate.mime ?: "unknown"}",
                    alternateTrackExists = true,
                    alternateTrack = candidate,
                )
                return true
            }
            ExoAudioRecoveryAction.DISABLE_PASSTHROUGH -> {
                compatibleModeFallbackAttempted = true
                liveAudioRecoveryAttempts += 1
                pendingSuccessfulRecoveryKind = LiveAudioRecoveryKind.COMPATIBLE_MODE
                pendingTrackRecoveryAfterReprepare = PendingTrackRecoveryAfterReprepare.COMPATIBLE_MODE
                applyTuneSnapshot(
                    liveTuneStateMachine.onRecoveryStarted(
                        LiveAudioRecoveryMode.PASSTHROUGH_OFF,
                        SystemClock.elapsedRealtime(),
                    ),
                )
                applyEffectiveAudioOutputPreferences(
                    passthroughEnabled = false,
                    preferSurround = false,
                    outputMode = LiveAudioOutputMode.PREFER_COMPATIBLE,
                )
                restartPlaybackAfterAudioFallback(player, resumePositionMs)
                logAudioFailureDiagnostics(
                    player = player,
                    error = error,
                    selectedAudio = selectedAudio,
                    diagnostics = diagnostics,
                    fallbackPath = "disable_passthrough_and_prefer_compatible",
                    alternateTrackExists = bestCandidate != null,
                    alternateTrack = bestCandidate,
                )
                return true
            }
            ExoAudioRecoveryAction.PREFER_SOFTWARE_AUDIO -> {
                softwareAudioFallbackAttempted = true
                liveAudioRecoveryAttempts += 1
                pendingSuccessfulRecoveryKind = LiveAudioRecoveryKind.SOFTWARE_AUDIO
                pendingTrackRecoveryAfterReprepare = PendingTrackRecoveryAfterReprepare.SOFTWARE_AUDIO
                preferSoftwareAudioDecoding = true
                applyTuneSnapshot(
                    liveTuneStateMachine.onRecoveryStarted(
                        LiveAudioRecoveryMode.SOFTWARE_AUDIO,
                        SystemClock.elapsedRealtime(),
                    ),
                )
                rebuildPlayerForAudioProfile("software_audio_recovery")
                logAudioFailureDiagnostics(
                    player = player,
                    error = error,
                    selectedAudio = selectedAudio,
                    diagnostics = diagnostics,
                    fallbackPath = "prefer_software_audio",
                    alternateTrackExists = bestCandidate != null,
                    alternateTrack = bestCandidate,
                )
                return true
            }
            ExoAudioRecoveryAction.FORCE_STEREO_PCM -> {
                stereoPcmFallbackAttempted = true
                liveAudioRecoveryAttempts += 1
                pendingSuccessfulRecoveryKind = LiveAudioRecoveryKind.STEREO_PCM
                pendingTrackRecoveryAfterReprepare = PendingTrackRecoveryAfterReprepare.STEREO_PCM
                applyTuneSnapshot(
                    liveTuneStateMachine.onRecoveryStarted(
                        LiveAudioRecoveryMode.STEREO_PCM,
                        SystemClock.elapsedRealtime(),
                    ),
                )
                applyEffectiveAudioOutputPreferences(
                    passthroughEnabled = false,
                    preferSurround = false,
                    outputMode = LiveAudioOutputMode.FORCE_STEREO_PCM,
                )
                restartPlaybackAfterAudioFallback(player, resumePositionMs)
                logAudioFailureDiagnostics(
                    player = player,
                    error = error,
                    selectedAudio = selectedAudio,
                    diagnostics = diagnostics,
                    fallbackPath = "force_stereo_pcm",
                    alternateTrackExists = bestCandidate != null,
                    alternateTrack = bestCandidate,
                )
                return true
            }
            ExoAudioRecoveryAction.MARK_FAILED -> Unit
        }

        logAudioFailureDiagnostics(
            player = player,
            error = error,
            selectedAudio = selectedAudio,
            diagnostics = diagnostics,
            fallbackPath = "exhausted",
            alternateTrackExists = bestCandidate != null,
            alternateTrack = bestCandidate,
        )
        return false
    }

    private fun shouldAttemptCompatibleModeFallback(): Boolean {
        return audioPassthroughEnabled ||
            preferSurroundCodecs ||
            liveAudioOutputMode == LiveAudioOutputMode.AUTO
    }

    private fun applyPendingTrackRecoveryIfNeeded() {
        val player = exoPlayer ?: return
        val pending = pendingTrackRecoveryAfterReprepare ?: return
        val candidate = player.findBestAudioRecoveryCandidate(includeCurrent = true)
        pendingTrackRecoveryAfterReprepare = null
        if (candidate == null) {
            Log.d(
                TAG,
                "No post-reprepare audio candidate found after $pending",
            )
            return
        }

        val selected = player.selectedAudioTrackSnapshot()
        val candidateKey = candidate.recoveryKey()
        if (selected != null && selected.recoveryKey() == candidateKey) {
            return
        }

        selectAudioRecoveryCandidate(player, candidate)
        Log.i(
            TAG,
            "Post-reprepare audio reselection picked ${candidate.mime ?: "unknown"} " +
            "after $pending",
        )
    }

    private fun ensureAudioTrackSelectedIfNeeded() {
        val player = exoPlayer ?: return
        if (currentAudioTracks.isEmpty() || currentAudioTracks.any { it.isSelected }) {
            return
        }
        val selectedSnapshot = player.selectedAudioTrackSnapshot()
        val candidate = player.findBestAudioRecoveryCandidate(includeCurrent = true)
            ?: player.findSoleAudioTrackFallback()
            ?: return
        if (candidate.recoveryKey() in attemptedAudioRecoveryKeys) {
            return
        }
        pendingSuccessfulRecoveryKind = LiveAudioRecoveryKind.COMPATIBLE_TRACK
        applyTuneSnapshot(
            liveTuneStateMachine.onSelectingAudio(SystemClock.elapsedRealtime()),
        )
        selectAudioRecoveryCandidate(player, candidate)
        restartPlaybackAfterAudioFallback(player, player.currentPosition)
        Log.i(
            "AudioSelect",
            "Auto-selecting live audio track ${candidate.mime ?: "unknown"} " +
                "current=${selectedSnapshot?.debugSummary() ?: "none"}",
        )
    }

    /**
     * When [findBestAudioRecoveryCandidate] rejects the only audio track (e.g. MPEG-L2
     * on Fire TV where isTrackSupported returns false), force-select it anyway.
     * ExoPlayer's decoder fallback (setEnableDecoderFallback=true) and its built-in
     * software MP2 decoder can still play the track.
     */
    private fun ExoPlayer.findSoleAudioTrackFallback(): SelectedAudioTrackSnapshot? {
        val snapshots = currentTracks.collectAudioSnapshots()
        if (snapshots.size != 1) return null
        val sole = snapshots.first()
        val knownMime = normalizeFormatKey(sole.mime) in KNOWN_LIVE_AUDIO_MIMES
        if (!knownMime) return null
        Log.i(
            TAG,
            "Sole audio track fallback: ${sole.mime ?: "unknown"} " +
                "" +
                "(track unsupported by platform but known mime)",
        )
        return sole
    }

    private fun confirmSuccessfulRecoveryIfNeeded() {
        if (_state.liveTuneState != LiveTuneState.PLAYING_CONFIRMED) {
            return
        }
        if (_state.isAudioExpected && !_state.isAudioReady) {
            return
        }
        val recoveryKind = pendingSuccessfulRecoveryKind ?: return
        val playbackContext = currentPlaybackContext
        val selectedTrackHint = exoPlayer?.selectedAudioTrackSnapshot()?.toTrackHint()
        if (playbackContext != null) {
            rememberedCompatibilityHint = LiveAudioCompatibilityStore.rememberSuccessfulRecovery(
                context = context,
                playbackContext = playbackContext,
                passthroughEnabled = audioPassthroughEnabled,
                preferSurround = preferSurroundCodecs,
                outputMode = liveAudioOutputMode,
                recoveryKind = recoveryKind,
                engineId = LivePlayerEngineId.EXOPLAYER,
                preferredTrack = selectedTrackHint,
                audioSignature = currentAudioSignature,
                softwareAudioRequired = preferSoftwareAudioDecoding,
            )
            LiveAudioCompatibilityStore.clearSessionIncompatible(playbackContext)
            persistedTerminalFailureHint = null
        }
        pendingSuccessfulRecoveryKind = null
        pendingTrackRecoveryAfterReprepare = null
        rememberedTrackHintApplied = selectedTrackHint != null
        listeners.forEach { it.onError(recoveryMessageFor(recoveryKind)) }
    }

    private fun invalidateRememberedHintIfTrackMetadataChanged() {
        val playbackContext = currentPlaybackContext ?: return
        val hint = rememberedCompatibilityHint ?: return
        val signature = currentAudioSignature ?: return
        val storedSignature = hint.audioSignature ?: return
        if (storedSignature == signature) return

        Log.i(TAG, "Invalidating live audio hint because track metadata changed")
        LiveAudioCompatibilityStore.invalidateHint(context, playbackContext)
        rememberedCompatibilityHint = null
        rememberedTrackHintApplied = false
        applyEffectiveAudioOutputPreferences(
            passthroughEnabled = userAudioPassthroughEnabled,
            preferSurround = userPreferSurroundCodecs,
            outputMode = userLiveAudioOutputMode,
        )
    }

    private fun invalidateTerminalFailureIfTrackMetadataChanged() {
        val playbackContext = currentPlaybackContext ?: return
        val terminalFailure = persistedTerminalFailureHint ?: return
        if (_state.liveTuneState == LiveTuneState.FALLBACK_ALLOWED) {
            return
        }
        val signature = currentAudioSignature ?: return
        val storedSignature = terminalFailure.audioSignature ?: return
        if (storedSignature == signature) return

        Log.i(
            TAG,
            "Clearing terminal live audio failure because track metadata changed",
        )
        LiveAudioCompatibilityStore.clearTerminalFailure(context, playbackContext)
        persistedTerminalFailureHint = null
        sessionIncompatibleRecoverySkipped = LiveAudioCompatibilityStore.isSessionIncompatible(
            playbackContext,
            currentPreferenceKey(),
        )
    }

    private fun applyRememberedCompatibleTrackIfNeeded() {
        val player = exoPlayer ?: return
        val hint = rememberedCompatibilityHint ?: return
        val preferredTrack = hint.preferredTrack ?: return
        if (rememberedTrackHintApplied) {
            return
        }

        val currentlySelected = player.selectedAudioTrackSnapshot()
        if (currentlySelected != null && currentlySelected.matches(preferredTrack)) {
            rememberedTrackHintApplied = true
            return
        }

        val candidate = player.findTrackMatchingHint(preferredTrack) ?: return
        rememberedTrackHintApplied = true
        applyTuneSnapshot(liveTuneStateMachine.onSelectingAudio(SystemClock.elapsedRealtime()))
        applyTrackSelectionOverride(
            player = player,
            trackType = C.TRACK_TYPE_AUDIO,
            group = candidate.group,
            trackIndex = candidate.trackIndex,
            exceedRendererCapabilitiesIfNecessary = true,
        )
        Log.d(
            TAG,
            "Applying remembered compatible audio track ${candidate.mime ?: "unknown"}",
        )
    }

    private fun disableAudioAfterCompatibilityFailure(
        player: ExoPlayer,
        error: PlaybackException,
        selectedAudio: SelectedAudioTrackSnapshot?,
        diagnostics: String,
    ) {
        cancelAudioReadinessTimeout()
        pendingSuccessfulRecoveryKind = null
        pendingTrackRecoveryAfterReprepare = null
        val playbackContext = currentPlaybackContext
        val failureReport = LiveAudioCompatibilityFailureReport(
            selectedEngine = LivePlayerEngineId.EXOPLAYER,
            playbackContext = playbackContext,
            selectedMime = selectedAudio?.mime,
            trackCount = currentAudioTracks.size,
            selectedTrack = selectedAudio?.toTrackHint(),
            passthroughEnabled = audioPassthroughEnabled,
            outputMode = liveAudioOutputMode,
            preferSurround = preferSurroundCodecs,
            recoveryAttempts = liveAudioRecoveryAttempts,
            diagnostics = diagnostics,
            fallbackAllowed = true,
            recoveryMode = _state.audioRecoveryMode,
            tuneState = _state.liveTuneState,
        )
        if (playbackContext != null) {
            if (rememberedCompatibilityHint != null) {
                LiveAudioCompatibilityStore.invalidateHint(context, playbackContext)
                rememberedCompatibilityHint = null
                rememberedTrackHintApplied = false
            }
            LiveAudioCompatibilityStore.markSessionIncompatible(playbackContext, currentPreferenceKey())
            LiveAudioCompatibilityStore.recordFailure(
                context = context,
                playbackContext = playbackContext,
                reason = diagnostics,
            )
            persistedTerminalFailureHint = LiveAudioCompatibilityStore.rememberTerminalFailure(
                context = context,
                playbackContext = playbackContext,
                preferencesKey = currentPreferenceKey(),
                selectedMime = selectedAudio?.mime,
                audioSignature = currentAudioSignature,
                finalRecoveryMode = _state.audioRecoveryMode.name,
                finalTuneState = _state.liveTuneState.name,
                reason = diagnostics,
            )
            sessionIncompatibleRecoverySkipped = true
        }
        applyTuneSnapshot(liveTuneStateMachine.onFailure(fallbackAllowed = true))
        logAudioFailureDiagnostics(
            player = player,
            error = error,
            selectedAudio = selectedAudio,
            diagnostics = diagnostics,
            fallbackPath = "disable_audio",
            alternateTrackExists = player.findBestAudioRecoveryCandidate() != null,
            alternateTrack = player.findBestAudioRecoveryCandidate(),
        )
        Log.w(TAG, "Audio incompatible after recovery attempts - disabling audio for video continuity")
        val selector = trackSelector
        if (selector != null) {
            selector.setParameters(
                selector.parameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .build(),
            )
        } else {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
        }
        restartPlaybackAfterAudioFallback(player, player.currentPosition)
        onLiveAudioCompatibilityFailure?.invoke(failureReport)
        listeners.forEach { it.onError(INCOMPATIBLE_LIVE_AUDIO_MESSAGE) }
    }

    private fun recoveryMessageFor(kind: LiveAudioRecoveryKind): String {
        return when (kind) {
            LiveAudioRecoveryKind.MOBILE_REFERENCE_FIRST_PASS -> "Audio confirmed with the mobile-reference playback path."
            LiveAudioRecoveryKind.COMPATIBLE_MODE,
            LiveAudioRecoveryKind.STEREO_PCM -> COMPATIBLE_AUDIO_MODE_MESSAGE
            LiveAudioRecoveryKind.COMPATIBLE_TRACK -> COMPATIBLE_AUDIO_TRACK_MESSAGE
            LiveAudioRecoveryKind.SOFTWARE_AUDIO -> "Audio recovered with software decoding."
            LiveAudioRecoveryKind.ENGINE_FALLBACK -> COMPATIBLE_AUDIO_ENGINE_MESSAGE
        }
    }

    private fun restartPlaybackAfterAudioFallback(player: ExoPlayer, requestedPositionMs: Long) {
        player.prepare()
        val positionMs = requestedPositionMs.coerceAtLeast(0L)
        if (positionMs > 0L) {
            runCatching {
                if (player.isCurrentMediaItemSeekable || !player.isCurrentMediaItemLive) {
                    player.seekTo(positionMs)
                } else {
                    player.seekToDefaultPosition()
                }
            }
        }
    }

    private fun logAudioFailureDiagnostics(
        player: ExoPlayer,
        error: PlaybackException,
        selectedAudio: SelectedAudioTrackSnapshot?,
        diagnostics: String,
        fallbackPath: String,
        alternateTrackExists: Boolean,
        alternateTrack: SelectedAudioTrackSnapshot?,
    ) {
        val androidVersion = "${Build.VERSION.RELEASE ?: "?"} (SDK ${Build.VERSION.SDK_INT})"
        Log.w(
            TAG,
            "Live audio recovery: engine=${LivePlayerEngineId.EXOPLAYER.storageValue} " +
                "model=${Build.MODEL} android=$androidVersion " +
                "trackCount=${currentAudioTracks.size} " +
                "selectedMime=${selectedAudio?.mime ?: "unknown"} " +
                "selectedChannels=${selectedAudio?.channelCount ?: -1} " +
                "selectedBitrate=${selectedAudio?.bitrate ?: -1} " +
                "passthrough=$audioPassthroughEnabled " +
                "audioMode=${liveAudioOutputMode.storageValue} " +
                "preferSurround=$preferSurroundCodecs " +
                "recoveryAttempts=$liveAudioRecoveryAttempts " +
                "alternateTrackExists=$alternateTrackExists " +
                "alternateTrack=${alternateTrack?.debugSummary() ?: "none"} " +
                "inventory=${player.audioInventorySummary()} " +
                "fallbackPath=$fallbackPath " +
                "errorCode=${error.errorCode}",
        )
    }

    private fun logAudioInventory(event: String, tracks: Tracks) {
        if (currentPlaybackContext == null) return
        Log.d(
            TAG,
            "Live audio inventory: engine=${LivePlayerEngineId.EXOPLAYER.storageValue} " +
                "event=$event " +
                "passthrough=$audioPassthroughEnabled mode=${liveAudioOutputMode.storageValue} " +
                "preferSurround=$preferSurroundCodecs inventory=${tracks.audioInventorySummary()}",
        )
    }

    private fun Throwable.buildCauseChainSummary(maxDepth: Int = 8): String {
        val parts = mutableListOf<String>()
        var current: Throwable? = this
        var depth = 0
        while (current != null && depth < maxDepth) {
            val type = current::class.simpleName ?: current::class.java.simpleName
            val msg = current.message?.replace('\n', ' ')?.take(160).orEmpty()
            parts += "$type:$msg"
            current = current.cause
            depth++
        }
        return parts.joinToString(" <- ")
    }

    private fun PlaybackException.playbackFailureSummary(maxDepth: Int = 8): String {
        val causes = mutableListOf<String>()
        var current: Throwable? = this
        var depth = 0
        var httpStatus: Int? = null
        while (current != null && depth < maxDepth) {
            causes += current::class.simpleName ?: current::class.java.simpleName
            if (current is HttpDataSource.InvalidResponseCodeException) {
                httpStatus = current.responseCode
            }
            current = current.cause
            depth++
        }
        return buildString {
            append("code=")
            append(errorCode)
            append(" name=")
            append(errorCodeName)
            httpStatus?.let {
                append(" http=")
                append(it)
            }
            append(" causes=")
            append(causes.joinToString("<-"))
        }
    }

    private fun ExoPlayer.setPlaybackSource(url: String, input: PlaybackInput) {
        val overriddenMediaSource = testMediaSourceFactory?.invoke(context, url)
        if (overriddenMediaSource != null) {
            // Test path — don't attach external subs so the fixture stays
            // reproducible. Tests targeting side-load behavior should build
            // the fixture MediaSource themselves.
            setMediaSource(overriddenMediaSource)
            return
        }
        val subtitleConfigs = buildExternalSubtitleConfigurations(input.subtitles)
        val scopedOrigin = input.headers["Torve-Internal-Origin-Scope"]
        val headers = input.headers.filterKeys { it != "Torve-Internal-Origin-Scope" }
        val builder = MediaItem.Builder().setUri(url).setMediaId("tune-$itemGeneration")
        if (subtitleConfigs.isNotEmpty()) {
            builder.setSubtitleConfigurations(subtitleConfigs)
        }
        if (currentPlaybackContext != null) {
            // Live IPTV: configure speed control so the player stays at the
            // live edge instead of drifting behind and triggering periodic
            // BEHIND_LIVE_WINDOW resyncs (visible as 5-second repeats).
            val liveConfig = MediaItem.LiveConfiguration.Builder()
                .setMaxPlaybackSpeed(1.04f)
                .setMinPlaybackSpeed(0.96f)
                // The first visit loads a second playlist to pick the quality, and it can be a
                // segment behind the first. Five seconds back may then not be listed yet and the
                // player waits for a refresh. Unset lets HLS start three segments back instead.
                .setTargetOffsetMs(if (input.firstLiveVisit) C.TIME_UNSET else 5_000L + input.extraLiveMarginMs)
                .setMinOffsetMs(2_000)
                .setMaxOffsetMs(12_000)
                .build()
            builder.setLiveConfiguration(liveConfig)
        }
        if (headers.isNotEmpty()) {
            // Custom HTTP data source so `X-Torve-Lan-Auth` (and any
            // other staged header) is attached to every request the
            // player issues for this URL.
            val httpFactory: DataSource.Factory = if (scopedOrigin == url) {
                com.torve.android.files.OriginBoundDataSource.Factory(url, headers)
            } else DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers).setAllowCrossProtocolRedirects(false)
            val localSubtitles = subtitleConfigs.map { it.uri }.filter { it.scheme == "file" }.toSet()
            val dataSourceFactory = if (localSubtitles.isEmpty()) httpFactory else {
                // Media3 uses one factory for the stream and its sidecars. Only
                // the explicitly attached subtitle files may bypass HTTP.
                ResolvingDataSource.Factory(
                    DefaultDataSource.Factory(context, httpFactory),
                    object : ResolvingDataSource.Resolver {
                        override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
                            val uri = dataSpec.uri
                            if (uri.scheme != "http" && uri.scheme != "https" && uri !in localSubtitles) {
                                throw IOException("Unsupported playback URI")
                            }
                            return dataSpec
                        }
                    },
                )
            }
            val mediaSourceFactory = DefaultMediaSourceFactory(context)
                .setDataSourceFactory(dataSourceFactory)
            setMediaSource(mediaSourceFactory.createMediaSource(builder.build()))
        } else {
            val parser = input.hlsKey?.let { tvRenditions?.take(it) }
            if (parser == null) {
                setMediaItem(builder.build())
            } else {
                val source = androidx.media3.exoplayer.hls.HlsMediaSource.Factory(
                    androidx.media3.datasource.DefaultDataSource.Factory(context),
                ).setPlaylistParserFactory(parser).createMediaSource(builder.build())
                setMediaSource(source)
            }
        }
    }

    /**
     * Convert side-loaded [ExternalSubtitle] tracks into Media3's
     * [MediaItem.SubtitleConfiguration] format. Invalid/unparseable entries
     * are skipped rather than failing the whole play() call.
     */
    private fun buildExternalSubtitleConfigurations(
        subs: List<ExternalSubtitle>,
    ): List<MediaItem.SubtitleConfiguration> {
        if (subs.isEmpty()) return emptyList()
        return subs.mapNotNull { sub ->
            val parsedUri = runCatching { Uri.parse(sub.url) }.getOrNull() ?: return@mapNotNull null
            val mime = sub.mimeType ?: inferExternalSubtitleMimeType(sub.url)
            MediaItem.SubtitleConfiguration.Builder(parsedUri)
                .setMimeType(mime)
                .apply {
                    sub.languageCode?.takeIf { it.isNotBlank() }?.let { setLanguage(it) }
                    sub.label?.takeIf { it.isNotBlank() }?.let { setLabel(it) }
                    setSelectionFlags(C.SELECTION_FLAG_DEFAULT.inv().and(0))
                }
                .build()
        }
    }

    private fun ExoPlayer.selectedAudioTrackSnapshot(): SelectedAudioTrackSnapshot? {
        var audioGroupIndex = 0
        currentTracks.groups.forEach { group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@forEach
            for (trackIndex in 0 until group.length) {
                if (!group.isTrackSelected(trackIndex)) continue
                val format = group.getTrackFormat(trackIndex)
                return SelectedAudioTrackSnapshot(
                    group = group,
                    groupIndex = audioGroupIndex,
                    trackIndex = trackIndex,
                    mime = format.sampleMimeType,
                    language = format.language,
                    channelCount = format.channelCount,
                    bitrate = format.bitrate,
                    label = format.label,
                )
            }
            audioGroupIndex++
        }
        return null
    }

    private fun SelectedAudioTrackSnapshot.toTrackHint(): LiveAudioTrackHint {
        return LiveAudioTrackHint(
            label = label,
            language = language,
            formatKey = normalizeFormatKey(mime),
            channelCount = channelCount.takeIf { it > 0 },
            groupIndex = groupIndex,
            trackIndex = trackIndex,
        )
    }

    private fun SelectedAudioTrackSnapshot.matches(trackHint: LiveAudioTrackHint): Boolean {
        if (trackHint.groupIndex != null && trackHint.trackIndex != null) {
            return trackHint.groupIndex == groupIndex && trackHint.trackIndex == trackIndex
        }
        val normalizedMime = normalizeFormatKey(mime)
        return normalizedMime == trackHint.formatKey &&
            language.equals(trackHint.language, ignoreCase = true) &&
            label.equals(trackHint.label, ignoreCase = true) &&
            (trackHint.channelCount == null || trackHint.channelCount == channelCount)
    }

    private fun SelectedAudioTrackSnapshot.recoveryKey(): String {
        return listOf(
            groupIndex.toString(),
            trackIndex.toString(),
            normalizeFormatKey(mime).orEmpty(),
            audioPassthroughEnabled.toString(),
            liveAudioOutputMode.storageValue,
        ).joinToString(separator = ":")
    }

    private fun SelectedAudioTrackSnapshot.debugSummary(): String {
        return listOf(
            "channels=$channelCount",
            "bitrate=$bitrate",
            "group=$groupIndex",
            "track=$trackIndex",
        ).joinToString(separator = ",")
    }

    private fun selectAudioRecoveryCandidate(
        player: ExoPlayer,
        candidate: SelectedAudioTrackSnapshot,
    ) {
        attemptedAudioRecoveryKeys += candidate.recoveryKey()
        applyTrackSelectionOverride(
            player = player,
            trackType = C.TRACK_TYPE_AUDIO,
            group = candidate.group,
            trackIndex = candidate.trackIndex,
            exceedRendererCapabilitiesIfNecessary = true,
            preferredAudioMime = candidate.mime,
            maxAudioChannelCount = candidate.channelCount.takeIf { it > 0 },
        )
    }

    private fun applyTrackSelectionOverride(
        player: ExoPlayer,
        trackType: Int,
        group: Tracks.Group,
        trackIndex: Int,
        exceedRendererCapabilitiesIfNecessary: Boolean = false,
        preferredAudioMime: String? = null,
        maxAudioChannelCount: Int? = null,
    ) {
        val selector = trackSelector
        if (selector != null) {
            val builder = selector.parameters
                .buildUpon()
                .setTrackTypeDisabled(trackType, false)
                .setOverrideForType(
                    TrackSelectionOverride(group.mediaTrackGroup, trackIndex),
                )
            if (exceedRendererCapabilitiesIfNecessary) {
                builder.setExceedRendererCapabilitiesIfNecessary(true)
            }
            if (trackType == C.TRACK_TYPE_AUDIO) {
                builder.setExceedAudioConstraintsIfNecessary(true)
                preferredAudioMime?.let { mime -> builder.setPreferredAudioMimeTypes(mime) }
                maxAudioChannelCount?.let { channelCount -> builder.setMaxAudioChannelCount(channelCount) }
            }
            selector.setParameters(builder.build())
            return
        }

        val builder = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(trackType, false)
            .setOverrideForType(
                TrackSelectionOverride(group.mediaTrackGroup, trackIndex),
            )
        preferredAudioMime?.let { mime -> builder.setPreferredAudioMimeTypes(mime) }
        maxAudioChannelCount?.let { channelCount -> builder.setMaxAudioChannelCount(channelCount) }
        player.trackSelectionParameters = builder.build()
    }

    private fun ExoPlayer.findBestAudioRecoveryCandidate(
        includeCurrent: Boolean = false,
    ): SelectedAudioTrackSnapshot? {
        val selected = selectedAudioTrackSnapshot()
        val snapshots = currentTracks.collectAudioSnapshots()
        val candidates = snapshots.map { snapshot -> snapshot.toSelectionCandidate() }
        val excludedIds = if (includeCurrent) {
            emptySet()
        } else {
            attemptedAudioRecoveryKeys.toSet()
        }
        val bestCandidate = LiveTrackSelectionPolicy.selectBestCandidate(
            candidates = candidates,
            cachedTrack = rememberedCompatibilityHint?.preferredTrack,
            currentSelectionId = selected?.recoveryKey(),
            passthroughEnabled = audioPassthroughEnabled,
            preferSurround = preferSurroundCodecs,
            outputMode = liveAudioOutputMode,
            excludeIds = excludedIds,
        ) ?: return null
        return snapshots.firstOrNull { it.recoveryKey() == bestCandidate.id }
            ?.takeIf { includeCurrent || it.recoveryKey() !in attemptedAudioRecoveryKeys }
    }

    private fun ExoPlayer.findTrackMatchingHint(trackHint: LiveAudioTrackHint): SelectedAudioTrackSnapshot? {
        var bestCandidate: SelectedAudioTrackSnapshot? = null
        var bestScore = 0
        var audioGroupIndex = 0
        currentTracks.groups.forEach { group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@forEach
            for (trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(trackIndex)
                val candidate = SelectedAudioTrackSnapshot(
                    group = group,
                    groupIndex = audioGroupIndex,
                    trackIndex = trackIndex,
                    mime = format.sampleMimeType,
                    language = format.language,
                    channelCount = format.channelCount,
                    bitrate = format.bitrate,
                    label = format.label,
                )
                val score = candidate.matchScore(trackHint)
                if (score > bestScore) {
                    bestCandidate = candidate
                    bestScore = score
                }
            }
            audioGroupIndex++
        }
        return bestCandidate.takeIf { bestScore >= 3 }
    }

    private fun SelectedAudioTrackSnapshot.matchScore(trackHint: LiveAudioTrackHint): Int {
        var score = 0
        if (trackHint.groupIndex == groupIndex && trackHint.trackIndex == trackIndex) score += 12
        if (normalizeFormatKey(mime) == trackHint.formatKey) score += 6
        if (language.equals(trackHint.language, ignoreCase = true)) score += 3
        if (label.equals(trackHint.label, ignoreCase = true)) score += 2
        if (trackHint.channelCount != null && channelCount == trackHint.channelCount) score += 1
        return score
    }

    private fun SelectedAudioTrackSnapshot.recoveryScore(
        currentSelection: SelectedAudioTrackSnapshot?,
    ): Int {
        val normalizedMime = normalizeFormatKey(mime)
        var score = 0
        when {
            group.isTrackSupported(trackIndex) -> score += 500
            group.isTrackSupported(trackIndex, true) -> score += 320
            else -> score -= 280
        }
        score += mimePreferenceScore(normalizedMime)

        if (channelCount in 1..2) {
            score += when (liveAudioOutputMode) {
                LiveAudioOutputMode.FORCE_STEREO_PCM -> 90
                LiveAudioOutputMode.PREFER_COMPATIBLE -> 45
                LiveAudioOutputMode.AUTO -> if (audioPassthroughEnabled || preferSurroundCodecs) 6 else 28
            }
        } else if (channelCount > 2) {
            score += when (liveAudioOutputMode) {
                LiveAudioOutputMode.FORCE_STEREO_PCM -> -140
                LiveAudioOutputMode.PREFER_COMPATIBLE -> -50
                LiveAudioOutputMode.AUTO -> if (audioPassthroughEnabled || preferSurroundCodecs) 40 else -18
            }
        }

        if (bitrate in 1..320_000) score += 8
        if (bitrate > 640_000) score -= 8
        if (label.isNullOrBlank()) score -= 2
        if (language.isNullOrBlank()) score -= 1

        val isCurrentSelection = currentSelection != null &&
            currentSelection.groupIndex == groupIndex &&
            currentSelection.trackIndex == trackIndex
        if (isCurrentSelection) score -= 60

        return score
    }

    private fun mimePreferenceScore(normalizedMime: String?): Int {
        return when (normalizedMime) {
            "audio/mp4a-latm",
            "audio/aac" -> 180
            "audio/opus" -> 170
            "audio/mpeg-l2",
            "audio/mp2",
            "mp2",
            "mpeg-l2" -> 167
            "audio/mpeg" -> 165
            "audio/raw" -> 160
            "audio/flac" -> 150
            "audio/vorbis" -> 145
            "audio/ac4" -> if (audioPassthroughEnabled) 138 else 120
            "audio/eac3",
            "audio/eac3-joc" -> when (liveAudioOutputMode) {
                LiveAudioOutputMode.FORCE_STEREO_PCM -> 26
                LiveAudioOutputMode.PREFER_COMPATIBLE -> 72
                LiveAudioOutputMode.AUTO -> if (audioPassthroughEnabled || preferSurroundCodecs) 156 else 92
            }
            "audio/ac3" -> when (liveAudioOutputMode) {
                LiveAudioOutputMode.FORCE_STEREO_PCM -> 22
                LiveAudioOutputMode.PREFER_COMPATIBLE -> 68
                LiveAudioOutputMode.AUTO -> if (audioPassthroughEnabled || preferSurroundCodecs) 150 else 84
            }
            "audio/vnd.dts",
            "audio/vnd.dts.hd",
            "audio/true-hd",
            "audio/mlp" -> when (liveAudioOutputMode) {
                LiveAudioOutputMode.FORCE_STEREO_PCM -> -40
                LiveAudioOutputMode.PREFER_COMPATIBLE -> 18
                LiveAudioOutputMode.AUTO -> if (audioPassthroughEnabled || preferSurroundCodecs) 170 else 24
            }
            null -> -12
            else -> if (isCompatibleAudioMime(normalizedMime)) 96 else 8
        }
    }

    private fun Tracks.buildAudioSignature(): String {
        val signatures = mutableListOf<String>()
        groups.forEach { group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@forEach
            for (trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(trackIndex)
                signatures += listOf(
                    normalizeFormatKey(format.sampleMimeType).orEmpty(),
                    format.language?.trim()?.lowercase(Locale.ROOT).orEmpty(),
                    format.channelCount.toString(),
                    format.label?.trim()?.lowercase(Locale.ROOT).orEmpty(),
                ).joinToString(separator = ":")
            }
        }
        return signatures.sorted().joinToString(separator = "|").take(512)
    }

    private fun Tracks.audioInventorySummary(): String {
        return collectAudioSnapshots()
            .joinToString(separator = " | ") { snapshot ->
                val selectedMarker = if (snapshot.group.isTrackSelected(snapshot.trackIndex)) "*" else ""
                "$selectedMarker${snapshot.debugSummary()}"
            }
            .take(1024)
    }

    private fun ExoPlayer.audioInventorySummary(): String = currentTracks.audioInventorySummary()

    private fun Tracks.collectAudioSnapshots(): List<SelectedAudioTrackSnapshot> {
        val snapshots = mutableListOf<SelectedAudioTrackSnapshot>()
        var audioGroupIndex = 0
        groups.forEach { group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@forEach
            for (trackIndex in 0 until group.length) {
                val format = group.getTrackFormat(trackIndex)
                snapshots += SelectedAudioTrackSnapshot(
                    group = group,
                    groupIndex = audioGroupIndex,
                    trackIndex = trackIndex,
                    mime = format.sampleMimeType,
                    language = format.language,
                    channelCount = format.channelCount,
                    bitrate = format.bitrate,
                    label = format.label,
                )
            }
            audioGroupIndex++
        }
        return snapshots
    }

    private fun SelectedAudioTrackSnapshot.toSelectionCandidate(): LiveAudioTrackCandidate {
        return LiveAudioTrackCandidate(
            id = recoveryKey(),
            language = language,
            label = label,
            formatKey = normalizeFormatKey(mime),
            channelCount = channelCount.takeIf { it > 0 },
            bitrate = bitrate.takeIf { it > 0 },
            supported = group.isTrackSupported(trackIndex, true) ||
                normalizeFormatKey(mime) in KNOWN_LIVE_AUDIO_MIMES,
            selected = group.isTrackSelected(trackIndex),
            isDefault = group.getTrackFormat(trackIndex).selectionFlags and C.SELECTION_FLAG_DEFAULT != 0,
            groupIndex = groupIndex,
            trackIndex = trackIndex,
        )
    }

    private fun normalizeFormatKey(value: String?): String? {
        return value?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
    }

    private fun isCompatibleAudioMime(mime: String): Boolean {
        val normalized = mime.lowercase(Locale.ROOT)
        return normalized in COMPATIBLE_AUDIO_MIMES
    }

    private fun isAc3FamilyMime(mime: String?): Boolean {
        val normalized = mime?.lowercase(Locale.ROOT) ?: return false
        return normalized in AC3_FAMILY_MIMES
    }

    override fun release() {
        cancelOutputWatchdog()
        currentUrl = null
        activeInput = PlaybackInput()
        configuredLiveChannel = null
        pendingExternalSubtitles = emptyList()
        onRecoverableSourceError = null
        playbackRequestAuthentication.clear()
        pendingRequestHeaders = emptyMap()
        cancelAudioReadinessTimeout()
        val player = exoPlayer ?: run {
            com.torve.data.replays.ReplayPlaybackActivity.release(this)
            return
        }
        exoPlayer = null
        runCatching {
            player.removeListener(exoListener)
            player.removeAnalyticsListener(analyticsListener)
            player.stop()
            player.release()
        }.onFailure { error ->
            Log.w(TAG, "Ignoring duplicate or late ExoPlayer release")
        }
        trackSelector = null
        onCodecError = null
        onLiveAudioCompatibilityFailure = null
        persistedTerminalFailureHint = null
        com.torve.data.replays.ReplayPlaybackActivity.release(this)
    }

    override fun addListener(listener: PlayerListener) {
        listeners.add(listener)
    }

    override fun removeListener(listener: PlayerListener) {
        listeners.remove(listener)
    }

    override fun setSubtitleDelay(delayMs: Int) {
        val boundedDelayMs = delayMs.coerceIn(-10_000, 10_000)
        if (subtitleDelayMs == boundedDelayMs) return
        subtitleDelayMs = boundedDelayMs
        subtitleDelayState.delayMs = boundedDelayMs

        // Reposition only the current seekable timeline so Media3 rebuilds its
        // active cue window immediately. This does not replace the MediaItem,
        // re-prepare the source, or restart playback.
        exoPlayer?.let { player ->
            if (
                player.currentMediaItem != null &&
                (!player.isCurrentMediaItemLive || player.isCurrentMediaItemSeekable)
            ) {
                player.seekTo(player.currentPosition.coerceAtLeast(0L))
            }
        }
    }

    override fun getSubtitleDelay(): Int = subtitleDelayMs

    override fun setAudioDelay(delayMs: Int) {
        val previous = delayProcessor.getDelayMs()
        delayProcessor.setDelayMs(delayMs)
        val target = delayProcessor.getDelayMs()
        if (previous == target) return
        val player = exoPlayer ?: return
        if (player.currentMediaItem == null) return
        // The PCM processor can adjust a running stream. Reopening the movie on every
        // key press empties the 4K video buffer and looks like a connection failure.
        if (com.torve.android.BuildConfig.FLAVOR.equals("amazonTv", ignoreCase = true)) {
            if (delayRoute.needsReconfigure(previous, target, sinkIsPcm, player.playbackState == Player.STATE_READY)) {
                reselectAudioRenderer(player)
            }
            return
        }
        // Retain the existing re-prime for other playback targets.
        val position = player.currentPosition.coerceAtLeast(0L)
        val playWhenReady = player.playWhenReady
        val seekable = !player.isCurrentMediaItemLive || player.isCurrentMediaItemSeekable
        changingAudioDelay = true
        try {
            player.stop()
            if (seekable) player.seekTo(position) else player.seekToDefaultPosition()
            player.prepare()
            player.playWhenReady = playWhenReady
        } finally { changingAudioDelay = false }
    }

    /** Encoded passthrough bypasses PCM processing. Re-select only audio, preserving video,
     * the media item, buffered bytes, selection overrides, playback state and the clock. */
    private fun reselectAudioRenderer(player: ExoPlayer) {
        val selector = trackSelector ?: return
        val params = selector.parameters
        if (C.TRACK_TYPE_AUDIO in params.disabledTrackTypes) return
        selector.setParameters(params.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build())
        // Put the second selection after the renderer has consumed its first invalidation.
        // Two consecutive changes on the UI thread can otherwise be merged by Media3.
        Handler(player.playbackLooper).post {
            mainHandler.post {
                if (exoPlayer === player && trackSelector === selector &&
                    C.TRACK_TYPE_AUDIO in selector.parameters.disabledTrackTypes) {
                    selector.setParameters(selector.parameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).build())
                }
            }
        }
    }

    override fun getAudioDelay(): Int = delayProcessor.getDelayMs()

    override fun getAudioSessionId(): Int = exoPlayer?.audioSessionId ?: 0

    fun setAudioOutputPreferences(
        passthroughEnabled: Boolean,
        preferSurround: Boolean,
        outputMode: LiveAudioOutputMode = userLiveAudioOutputMode,
    ) {
        userAudioPassthroughEnabled = passthroughEnabled
        userPreferSurroundCodecs = preferSurround
        userLiveAudioOutputMode = outputMode
        rememberedCompatibilityHint = null
        rememberedTrackHintApplied = false
        pendingSuccessfulRecoveryKind = null
        pendingTrackRecoveryAfterReprepare = null
        preferSoftwareAudioDecoding = false
        persistedTerminalFailureHint = null
        currentPlaybackContext?.let { LiveAudioCompatibilityStore.clearSessionIncompatible(it) }
        applyEffectiveAudioOutputPreferences(
            passthroughEnabled = passthroughEnabled,
            preferSurround = preferSurround,
            outputMode = outputMode,
        )
    }

    private fun applyEffectiveAudioOutputPreferences(
        passthroughEnabled: Boolean,
        preferSurround: Boolean,
        outputMode: LiveAudioOutputMode = liveAudioOutputMode,
    ) {
        audioPassthroughEnabled = passthroughEnabled
        preferSurroundCodecs = preferSurround
        liveAudioOutputMode = outputMode

        val player = exoPlayer ?: return
        val surroundPreferredMimes = arrayOf(
            "audio/true-hd",
            "audio/vnd.dts.hd",
            "audio/vnd.dts",
            "audio/eac3-joc",
            "audio/eac3",
            "audio/ac3",
            "audio/ac4",
            "audio/mp4a-latm",
            "audio/aac",
            "audio/opus",
            "audio/mpeg-L2",
            "audio/mpeg",
        )
        val stereoFirstMimes = arrayOf(
            "audio/mp4a-latm",
            "audio/aac",
            "audio/opus",
            "audio/mpeg-L2",
            "audio/mpeg",
            "audio/ac4",
            "audio/eac3",
            "audio/ac3",
            "audio/vnd.dts",
            "audio/vnd.dts.hd",
            "audio/true-hd",
        )
        val compatibleFirstMimes = arrayOf(
            "audio/mp4a-latm",
            "audio/aac",
            "audio/opus",
            "audio/mpeg-L2",
            "audio/mpeg",
            "audio/raw",
            "audio/flac",
            "audio/vorbis",
            "audio/ac4",
            "audio/eac3",
            "audio/ac3",
            "audio/vnd.dts",
            "audio/vnd.dts.hd",
            "audio/true-hd",
        )

        val forceStereoMimes = arrayOf(
            "audio/mp4a-latm",
            "audio/aac",
            "audio/opus",
            "audio/mpeg-L2",
            "audio/mpeg",
            "audio/raw",
            "audio/flac",
            "audio/vorbis",
        )

        val preferredMimes = when (outputMode) {
            LiveAudioOutputMode.AUTO -> {
                if (passthroughEnabled || preferSurround) surroundPreferredMimes else stereoFirstMimes
            }
            LiveAudioOutputMode.PREFER_COMPATIBLE -> compatibleFirstMimes
            LiveAudioOutputMode.FORCE_STEREO_PCM -> forceStereoMimes
        }

        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setPreferredAudioMimeTypes(
                *preferredMimes,
            )
            .setMaxAudioChannelCount(
                when (outputMode) {
                    LiveAudioOutputMode.AUTO -> if (passthroughEnabled || preferSurround) Int.MAX_VALUE else 2
                    LiveAudioOutputMode.PREFER_COMPATIBLE -> 2
                    LiveAudioOutputMode.FORCE_STEREO_PCM -> 2
                },
            )
            .build()
    }

    fun getExoPlayer(): ExoPlayer? = exoPlayer

    internal fun getPlaybackRuntimeInfo(): PlaybackRuntimeInfo {
        val player = exoPlayer
        val videoFormat = player?.videoFormat
        val audioFormat = player?.audioFormat
        val selectedAudioTrack = currentAudioTracks.firstOrNull { it.isSelected }
        val selectedSubtitleTrack = currentSubtitleTracks.firstOrNull { it.isSelected }
        return PlaybackRuntimeInfo(
            engineId = LivePlayerEngineId.EXOPLAYER,
            videoCodec = normalizeFormatKey(videoFormat?.sampleMimeType) ?: videoFormat?.codecs,
            audioCodec = normalizeFormatKey(audioFormat?.sampleMimeType) ?: audioFormat?.codecs,
            videoDecoderName = videoDecoderName,
            audioDecoderName = audioDecoderName,
            videoDecoderKind = inferDecoderKind(videoDecoderName),
            audioDecoderKind = inferDecoderKind(audioDecoderName),
            resolutionLabel = videoFormat?.let { format ->
                val width = format.width.takeIf { it > 0 } ?: return@let null
                val height = format.height.takeIf { it > 0 } ?: return@let null
                "${width}x${height}"
            },
            frameRate = videoFormat?.frameRate?.takeIf { it > 0f },
            videoDynamicRange = when {
                videoFormat?.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
                videoFormat?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
                videoFormat?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 ->
                    if (videoFormat.colorInfo?.hdrStaticInfo != null) "HDR10" else "HDR"
                else -> null
            },
            audioChannelCount = audioFormat?.channelCount?.takeIf { it > 0 },
            selectedAudioTrack = selectedAudioTrack,
            selectedSubtitleTrack = selectedSubtitleTrack,
            outputMode = liveAudioOutputMode,
            passthroughEnabled = audioPassthroughEnabled,
            preferSurround = preferSurroundCodecs,
            liveTuneState = _state.liveTuneState,
            audioRecoveryMode = _state.audioRecoveryMode,
            engineFallbackAllowed = _state.isEngineFallbackAllowed,
            fallbackFromHardwareDefault = liveAudioRecoveryAttempts > 0 ||
                inferDecoderKind(videoDecoderName) == DecoderKind.SOFTWARE ||
                inferDecoderKind(audioDecoderName) == DecoderKind.SOFTWARE,
            audioSinkErrorCount = audioSinkErrorCount,
            lastAudioSinkErrorElapsedMs = lastAudioSinkErrorElapsedMs,
            lastAudioSinkErrorSummary = lastAudioSinkErrorSummary,
        )
    }

    fun updatePosition() {
        val player = exoPlayer ?: return
        refreshPlaybackWindowState(player)
        _state = _state.copy(positionMs = player.currentPosition.coerceAtLeast(0L))
        notifyStateChanged()
    }

    /**
     * Copies Media3's active-window facts into the platform-neutral state. A
     * seekable live window is the capability gate for provider-backed
     * timeshift; a normal IPTV stream must never advertise controls that its
     * manifest cannot support.
     */
    private fun refreshPlaybackWindowState(player: Player) {
        val safeDuration = player.duration
            .takeUnless { it == C.TIME_UNSET || it < 0L }
            ?: 0L
        val safeLiveOffset = player.currentLiveOffset
            .takeUnless { it == C.TIME_UNSET || it < 0L }
            ?: 0L
        _state = _state.copy(
            durationMs = safeDuration,
            isLive = player.isCurrentMediaItemLive,
            isSeekable = player.isCurrentMediaItemSeekable,
            liveOffsetMs = safeLiveOffset,
        )
    }

    private fun applyTuneSnapshot(snapshot: LiveTuneSnapshot) {
        _state = _state.copy(
            liveTuneState = snapshot.state,
            audioRecoveryMode = snapshot.recoveryMode,
            isAudioExpected = snapshot.audioExpected,
            isAudioReady = snapshot.audioReady,
            isVideoReady = snapshot.videoReady,
            isEngineFallbackAllowed = snapshot.fallbackAllowed,
        )
    }

    private fun resetAudioSinkErrorTelemetry() {
        audioSinkErrorCount = 0
        lastAudioSinkErrorElapsedMs = 0L
        lastAudioSinkErrorSummary = null
    }

    private fun recordAudioSinkError(error: Exception) {
        audioSinkErrorCount += 1
        lastAudioSinkErrorElapsedMs = SystemClock.elapsedRealtime()
        lastAudioSinkErrorSummary = error::class.simpleName
        Log.w(
            "LiveTune",
            "Audio sink error count=$audioSinkErrorCount " +
                "summary=$lastAudioSinkErrorSummary",
        )
    }

    private fun maybeConfirmTune(trigger: String) {
        val player = exoPlayer ?: return
        if (_state.isEngineFallbackAllowed) return
        if (player.playbackState != Player.STATE_READY) return
        val snapshot = liveTuneStateMachine.snapshot()
        if (liveTuneStateMachine.isConfirmed()) {
            cancelAudioReadinessTimeout()
            applyTuneSnapshot(liveTuneStateMachine.onPlaybackReady(SystemClock.elapsedRealtime()))
            Log.d(
                "LiveTune",
                "Confirmed live tune " +
                    "trigger=$trigger " +
                    "audioExpected=${snapshot.audioExpected} audioReady=${snapshot.audioReady}",
            )
            confirmSuccessfulRecoveryIfNeeded()
            return
        }
        if (player.playWhenReady && snapshot.videoReady && snapshot.audioExpected && !snapshot.audioReady) {
            scheduleAudioReadinessTimeout()
        }
    }

    private fun scheduleAudioReadinessTimeout() {
        cancelAudioReadinessTimeout()
        val remaining = liveTuneStateMachine.remainingAudioMs(SystemClock.elapsedRealtime()) ?: return
        mainHandler.postDelayed(audioReadinessTimeoutRunnable, remaining)
    }

    private fun cancelAudioReadinessTimeout() {
        mainHandler.removeCallbacks(audioReadinessTimeoutRunnable)
    }

    private fun handleAudioReadinessTimeout(reason: String) {
        val player = exoPlayer ?: return
        val now = SystemClock.elapsedRealtime()
        if (terminal || !player.playWhenReady || player.playbackState != Player.STATE_READY ||
            player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
        ) return
        if (!liveTuneStateMachine.isAudioReadinessTimedOut(now)) return
        val selectedAudio = player.selectedAudioTrackSnapshot()
        val diagnostics = reason
        Log.w("AudioRecover", "Bounded audio readiness expired")
        val timeoutError = PlaybackException(
            "Bounded live audio readiness timeout",
            null,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
        )
        if (!attemptLiveAudioRecovery(player, timeoutError, selectedAudio, diagnostics)) {
            disableAudioAfterCompatibilityFailure(
                player = player,
                error = timeoutError,
                selectedAudio = selectedAudio,
                diagnostics = diagnostics,
            )
        }
    }

    private fun notifyStateChanged() {
        listeners.forEach { it.onStateChanged(_state) }
    }

    /**
     * Change the live buffer size.  The new value takes effect on the next
     * channel tune — we intentionally do NOT rebuild the player mid-stream
     * because that tears down the video surface and causes a visible glitch.
     */
    fun setLiveBufferSize(durationMs: Int) {
        liveBufferDurationMs = durationMs
        Log.i(TAG, "Buffer size updated to ${durationMs}ms — will apply on next tune")
    }

    companion object {
        internal const val DEFAULT_LIVE_BUFFER_MS = 50_000
        private const val TAG = "ExoPlayerEngine"
        private const val MAX_LIVE_AUDIO_RECOVERY_ATTEMPTS = 4
        private const val AUDIO_READINESS_TIMEOUT_MS = 900L
        private const val MIN_AUDIO_RECOVERY_SCORE = 40
        private const val COMPATIBLE_AUDIO_MODE_MESSAGE =
            "Audio recovered by changing the audio mode."
        private const val COMPATIBLE_AUDIO_TRACK_MESSAGE =
            "Switched to a compatible audio track."
        private const val COMPATIBLE_AUDIO_ENGINE_MESSAGE =
            "Audio recovered by changing the playback engine."
        private const val INCOMPATIBLE_LIVE_AUDIO_MESSAGE =
            "Audio unavailable on this device for this channel."
        private val AC3_FAMILY_MIMES = setOf(
            "audio/ac3",
            "audio/eac3",
            "audio/eac3-joc",
        )
        private val COMPATIBLE_AUDIO_MIMES = setOf(
            "audio/mp4a-latm",
            "audio/aac",
            "audio/mpeg-l2",
            "audio/mp2",
            "audio/mpeg",
            "audio/opus",
            "audio/vorbis",
            "audio/raw",
            "audio/flac",
            "audio/ac4",
            "audio/amr-nb",
            "audio/amr-wb",
        )
        private val KNOWN_LIVE_AUDIO_MIMES = COMPATIBLE_AUDIO_MIMES + AC3_FAMILY_MIMES + setOf(
            "audio/vnd.dts",
            "audio/vnd.dts.hd",
            "audio/true-hd",
            "audio/mlp",
        )
    }

    private fun inferDecoderKind(decoderName: String?): DecoderKind {
        val normalized = decoderName?.trim()?.lowercase(Locale.ROOT) ?: return DecoderKind.UNKNOWN
        return when {
            normalized.contains("omx.google") ||
                normalized.contains("c2.android") ||
                normalized.contains("ffmpeg") ||
                normalized.contains("sw") ||
                normalized.contains("software") -> DecoderKind.SOFTWARE
            else -> DecoderKind.HARDWARE
        }
    }
}
