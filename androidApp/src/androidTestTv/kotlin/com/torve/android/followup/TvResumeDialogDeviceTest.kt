package com.torve.android.followup

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.R
import com.torve.android.cast.CastService
import com.torve.android.player.AndroidSourceTrackInspector
import com.torve.android.player.TorvePlayerView
import com.torve.android.sync.SyncCoordinator
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.player.PlayerScreen
import com.torve.data.addon.StreamSelector
import com.torve.data.auth.UserIdProvider
import com.torve.data.replays.ReplayPlaybackStore
import com.torve.data.stats.WatchSessionRecorder
import com.torve.data.stats.WatchStatsRepositoryImpl
import com.torve.data.subtitles.OpenSubtitlesClient
import com.torve.db.TorveDatabase
import com.torve.domain.model.WatchProgress
import com.torve.domain.player.PlaybackSegmentEngine
import com.torve.domain.player.PlaybackViewingCoverage
import com.torve.domain.repository.*
import com.torve.domain.telemetry.NoOpTelemetryEmitter
import com.torve.domain.telemetry.TelemetryEmitter
import com.torve.platform.NetworkMonitor
import com.torve.presentation.channels.ChannelsViewModel
import com.torve.presentation.player.TraktScrobbler
import com.torve.presentation.settings.SettingsViewModel
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.mp.KoinPlatform

/** A TV resume decision must precede decoder creation, session tracking and bookmark persistence. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class TvResumeDialogDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val main = Handler(Looper.getMainLooper())
    private val prefs = object : PreferencesRepository {
        override suspend fun getString(key: String): String? = null
        override suspend fun setString(key: String, value: String) = Unit
        override suspend fun remove(key: String) = Unit
    }

    @Test fun changedProfileCancelsBeforeOpening() = exercise(true, changeOwner = true)
    @Test fun resumeOpensAtBookmark() = exercise(true)
    @Test fun startOverOpensAtBeginning() = exercise(false)
    @Test fun backLeavesMovieUnopened() = exercise(null)
    @Test fun episodeResumesAtBookmark() = exercise(true, episode = true)

    // Both packaged clips have identical AVC configuration and one keyframe per second.
    // Repeat the 12 s video tracks to make a local seekable movie, red until 96 s then green.
    private fun movie(out: File) {
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val data = ByteBuffer.allocateDirect(128 * 1024)
        val info = MediaCodec.BufferInfo()
        var target = -1
        try {
            for (color in listOf("red", "lime")) {
                val part = File.createTempFile("bookmark-", ".mp4", out.parentFile)
                try {
                    inst.context.assets.open("$color.mp4").use { src -> part.outputStream().use { src.copyTo(it) } }
                    repeat(8) { index ->
                        val extractor = MediaExtractor()
                        try {
                            extractor.setDataSource(part.absolutePath)
                            val track = (0 until extractor.trackCount).first {
                                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc"
                            }
                            extractor.selectTrack(track)
                            if (target < 0) {
                                target = muxer.addTrack(extractor.getTrackFormat(track))
                                muxer.start()
                            }
                            val baseUs = index * 12_000_000L + if (color == "red") 0L else 96_000_000L
                            while (extractor.sampleTime >= 0L) {
                                data.clear()
                                val size = extractor.readSampleData(data, 0)
                                if (size < 0) break
                                val sync = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                                info.set(0, size, baseUs + extractor.sampleTime,
                                    if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                                muxer.writeSampleData(target, data, info)
                                if (!extractor.advance()) break
                            }
                        } finally { extractor.release() }
                    }
                } finally { part.delete() }
            }
            muxer.stop()
        } finally { muxer.release() }
    }

    private fun playerView(view: View): TorvePlayerView? {
        if (view is TorvePlayerView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) playerView(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun exercise(resume: Boolean?, changeOwner: Boolean = false, episode: Boolean = false) {
        val context = inst.targetContext
        check(context.packageName in setOf("com.torve.app.amazon.labdec", "com.torve.app.labdec"))
        check(com.torve.android.device.DeviceFormFactor.isTv(context))
        val host = KoinPlatform.getKoin()
        check(!host.get<UserIdProvider>().isSignedIn())
        val name = "bookmark-${UUID.randomUUID()}.db"
        val replica = Replica(context, name, mutableMapOf())
        val file = File.createTempFile("movie-", ".mp4", context.cacheDir)
        try {
            runBlocking { replica.restore() }
            // Read only the test replica's private fixtures. Never replace global Koin bindings.
            fun fixture(key: String) = Replica::class.java.getDeclaredField(key)
                .apply { isAccessible = true }.get(replica)
            val ids = fixture("ids") as UserIdProvider
            check(ids.isSignedIn())
            if (changeOwner) replica.profiles()
            val stats = WatchStatsRepositoryImpl(fixture("db") as TorveDatabase, prefs, ids)
            val writes = AtomicInteger()
            val progress = object : WatchProgressRepository by replica.progress {
                override suspend fun savePlaybackProgress(progress: WatchProgress, coverage: PlaybackViewingCoverage) {
                    writes.incrementAndGet()
                }
            }
            movie(file)
            val graph = koinApplication {
                modules(module {
                    single<UserIdProvider> { ids }
                    single<WatchSessionRecorder> { WatchSessionRecorder(stats, ids::currentDataUserId) }
                    single<WatchProgressRepository> { progress }
                    single<PreferencesRepository> { prefs }
                    single<TelemetryEmitter> { NoOpTelemetryEmitter() }
                    single<ReplayPlaybackStore> { host.get() }
                    single<MetadataRepository> { host.get() }
                    single<StreamRepository> { host.get() }
                    single<StreamSelector> { host.get() }
                    single<AddonRepository> { host.get() }
                    single<ChannelsViewModel> { host.get() }
                    single<SettingsViewModel> { host.get() }
                    single<SyncCoordinator> { host.get() }
                    single<TraktScrobbler> { host.get() }
                    single<NetworkMonitor> { host.get() }
                    single<OpenSubtitlesClient> { host.get() }
                    single<PlaybackSegmentEngine> { host.get() }
                    single<CastService> { host.get() }
                    single<AndroidSourceTrackInspector> { host.get() }
                })
            }
            val opens = AtomicInteger()
            @Suppress("DEPRECATION")
            val observer = object : FileObserver(file.absolutePath, FileObserver.OPEN) {
                override fun onEvent(event: Int, path: String?) { opens.incrementAndGet() }
            }
            val visible = mutableStateOf(true)
            val returns = AtomicInteger()
            val decor = compose.activity.window.decorView
            val media = "synthetic-bookmark"
            val uri = Uri.fromFile(file)
            val first = CompletableFuture<Long>()
            val sample = object : Runnable {
                override fun run() {
                    val player = playerView(decor)?.player as? ExoPlayer
                    if (player != null && (player.videoDecoderCounters?.renderedOutputBufferCount ?: 0) > 0) {
                        first.complete(player.currentPosition)
                    } else main.postDelayed(this, 12L)
                }
            }
            observer.startWatching()
            try {
                compose.setContent {
                    if (visible.value) KoinIsolatedContext(graph) {
                        PlayerScreen(
                            url = uri.toString(), title = "Synthetic bookmark", mediaId = media,
                            mediaType = if (episode) "tv" else "movie",
                            seasonNumber = if (episode) 1 else null, episodeNumber = if (episode) 2 else null,
                            startPositionMs = 107_000L,
                            onBack = { returns.incrementAndGet(); visible.value = false },
                        )
                    }
                }
                val play = compose.onNodeWithText(compose.activity.getString(R.string.player_resume)).assertIsDisplayed()
                val restart = compose.onNodeWithText(compose.activity.getString(R.string.player_start_over)).assertIsDisplayed()
                // Hold one decision past the ordinary ten-second progress save interval.
                SystemClock.sleep(if (resume == true && !changeOwner && !episode) 12_500L else 850L)
                var connected = false
                var rendered = 0
                var positionBefore = 0L
                inst.runOnMainSync {
                    val exo = playerView(decor)?.player as? ExoPlayer
                    connected = exo != null
                    rendered = exo?.videoDecoderCounters?.renderedOutputBufferCount ?: 0
                    positionBefore = exo?.currentPosition ?: 0L
                }
                val session = runBlocking { stats.getLatestPlayerSession(media) } != null
                check(!connected && !session && opens.get() == 0 && writes.get() == 0) {
                    "Before TV choice connected=$connected opens=${opens.get()} frames=$rendered position=$positionBefore session=$session saves=${writes.get()}"
                }
                play.assertIsFocused()
                if (changeOwner) replica.choose("child")
                if (resume == null) {
                    pressBack()
                    compose.waitForIdle()
                    check(returns.get() == 1 && opens.get() == 0 && writes.get() == 0)
                    check(runBlocking { stats.getLatestPlayerSession(media) } == null)
                    return
                }
                // Use D-pad events through the Activity, including the actual focus move.
                val activity = compose.activity
                fun key(code: Int) = inst.runOnMainSync {
                    activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
                    activity.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
                }
                if (!resume) {
                    key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
                    restart.assertIsFocused()
                }
                key(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
                if (!changeOwner) main.post(sample)
                if (changeOwner) {
                    compose.waitUntil(5_000L) { returns.get() == 1 }
                    check(opens.get() == 0 && writes.get() == 0)
                    return
                }
                val until = SystemClock.elapsedRealtime() + 10000L
                while (!first.isDone && SystemClock.elapsedRealtime() < until) {
                    compose.mainClock.advanceTimeByFrame()
                    SystemClock.sleep(15)
                }
                if (!first.isDone) {
                    var detail = ""
                    inst.runOnMainSync {
                        val view = playerView(decor)
                        val player = view?.player
                        detail = "visible=${visible.value} opens=${opens.get()} returns=${returns.get()} view=${view != null} player=${player?.javaClass?.simpleName} state=${player?.playbackState} play=${player?.playWhenReady} error=${player?.playerError?.errorCode} pos=${player?.currentPosition}"
                    }
                    error(detail)
                }
                val position = first.get(1, TimeUnit.SECONDS)
                check(position in (if (resume) 106_500L..108_500L else 0L..1_500L)) { "First rendered position $position ms" }
                val copied = CompletableFuture<Int>()
                val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
                try {
                    compose.waitUntil(8_000L) {
                        var ready = false
                        inst.runOnMainSync {
                            val view = playerView(decor) ?: return@runOnMainSync
                            val player = view.player as? ExoPlayer ?: return@runOnMainSync
                            if (player.currentPosition < position + 500L || !player.isPlaying) return@runOnMainSync
                            check(player.currentMediaItem?.localConfiguration?.uri == uri)
                            check(player.isCurrentMediaItemSeekable && player.duration in 191_000L..193_000L)
                            check((player.videoDecoderCounters?.renderedOutputBufferCount ?: 0) >= 3)
                            PixelCopy.request(view.videoSurfaceView as SurfaceView, bitmap, { copied.complete(it) }, main)
                            ready = true
                        }
                        ready
                    }
                    check(copied.get(3, TimeUnit.SECONDS) == PixelCopy.SUCCESS)
                    val color = bitmap.getPixel(6, 6)
                    check(if (resume) Color.green(color) > 140 && Color.red(color) < 100
                          else Color.red(color) > 140 && Color.green(color) < 100)
                    check(returns.get() == 0 && opens.get() > 0)
                } finally { bitmap.recycle() }
            } finally {
                inst.runOnMainSync { main.removeCallbacks(sample); visible.value = false }
                compose.waitForIdle()
                observer.stopWatching()
                graph.close()
            }
        } finally {
            replica.close()
            check(file.delete())
            check(context.deleteDatabase(name))
            check(!host.get<UserIdProvider>().isSignedIn())
        }
    }
}
