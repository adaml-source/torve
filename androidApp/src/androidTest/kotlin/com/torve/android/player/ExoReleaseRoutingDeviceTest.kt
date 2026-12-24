package com.torve.android.player

import android.graphics.ImageFormat
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.domain.model.Channel
import com.torve.domain.player.ExternalSubtitle
import com.torve.domain.player.LiveTuneState
import com.torve.domain.player.PlayerListener
import com.torve.domain.player.PlayerState
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Engine boundary, not a PlayerScreen UI test. Throw on the real playback
 * thread, with no synthetic MediaSource or replacement error listener.
 * The controlled VOD host opens the alternate only on a source callback.
 * A terminal outcome is allowed only for a case without an eligible backup.
 */
@RunWith(AndroidJUnit4::class)
class ExoReleaseRoutingDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val main = Handler(Looper.getMainLooper())

    private enum class Host { VOD, TV_LIVE, INJECTED_VOD }
    private enum class Fault(val code: Int) {
        PARSER(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED),
        DECODER(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED),
        QUERY(PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED),
        RECLAIMED(PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED),
        AUDIO_INIT(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED),
    }
    private enum class Outcome { ALTERNATE, TERMINAL, REBUILT }

    @Test fun vodParserWithBackup() = exercise(Host.VOD, Fault.PARSER, Outcome.ALTERNATE, hasBackup = true)
    @Test fun vodDecoderWithBackup() = exercise(Host.VOD, Fault.DECODER, Outcome.ALTERNATE, hasBackup = true)
    @Test fun vodQueryWithBackup() = exercise(Host.VOD, Fault.QUERY, Outcome.ALTERNATE, hasBackup = true)
    @Test fun vodReclaimedWithBackup() = exercise(Host.VOD, Fault.RECLAIMED, Outcome.ALTERNATE, hasBackup = true)
    @Test fun liveQuery() = exercise(Host.TV_LIVE, Fault.QUERY, Outcome.TERMINAL)
    @Test fun liveReclaimed() = exercise(Host.TV_LIVE, Fault.RECLAIMED, Outcome.TERMINAL)
    @Test fun vodDecoderWithoutBackup() = exercise(Host.VOD, Fault.DECODER, Outcome.TERMINAL)
    @Test fun vodAudioInit() = exercise(Host.VOD, Fault.AUDIO_INIT, Outcome.REBUILT)

    @Test fun liveParser() = exercise(Host.TV_LIVE, Fault.PARSER, Outcome.TERMINAL)
    @Test fun liveDecoder() = exercise(Host.TV_LIVE, Fault.DECODER, Outcome.TERMINAL)
    @Test fun liveAudioInit() = exercise(Host.TV_LIVE, Fault.AUDIO_INIT, Outcome.REBUILT)

    @Test fun injectedParserWithBackup() = exercise(Host.INJECTED_VOD, Fault.PARSER, Outcome.ALTERNATE, hasBackup = true)
    @Test fun injectedDecoderWithBackup() = exercise(Host.INJECTED_VOD, Fault.DECODER, Outcome.ALTERNATE, hasBackup = true)
    @Test fun injectedAudioInit() = exercise(Host.INJECTED_VOD, Fault.AUDIO_INIT, Outcome.TERMINAL)

    /**
     * AndroidView.update in PlayerScreen and TvLivePlayerScreen reads
     * getExoPlayer() inside a Compose snapshot observer. This headless
     * ImageReader fixture needs the same invalidation on *every* replacement,
     * including the next healthy tune restoring the ordinary decoder profile.
     * With a plain unobservable player field the rendered-frame checks fail.
     */
    private inner class OutputBinding(
        private val engine: ExoPlayerEngine,
        private val frames: ImageReader,
    ) {
        private var closed = false
        private val observer = SnapshotStateObserver { apply -> main.post { if (!closed) apply() } }
        private val onChange: (OutputBinding) -> Unit = { it.bind() }
        // The fixture has no Activity to drive Compose's global snapshot manager.
        private val writes = Snapshot.registerGlobalWriteObserver {
            main.post { if (!closed) Snapshot.sendApplyNotifications() }
        }

        init {
            observer.start()
            bind()
        }

        private fun bind() {
            if (closed) return
            observer.observeReads(this, onChange) { engine.getExoPlayer()?.setVideoSurface(frames.surface) }
        }

        fun close() {
            closed = true
            writes.dispose()
            observer.stop()
            observer.clear()
        }
    }

    @Test
    fun mutedPausedRebuildRestoresScopedRequestAndSidecar() {
        val ctx = instrumentation.targetContext
        val engine = onMain { ExoPlayerEngine(ctx).also { it.initialize() } }
        fun player() = requireNotNull(engine.getExoPlayer())
        val media = instrumentation.context.assets.open("fixtures/mpv_tuning_25fps.mp4").use { it.readBytes() }
        val cue = File.createTempFile("recovery", ".srt", ctx.cacheDir)
        cue.writeText("1\n00:00:01,000 --> 00:00:12,000\nTest\n")
        val frames = ImageReader.newInstance(1280, 720, ImageFormat.PRIVATE, 3)
        val signal = Semaphore(0)
        frames.setOnImageAvailableListener({ reader ->
            reader.acquireLatestImage()?.close()
            signal.release()
        }, main)
        fun await(stage: String, condition: () -> Boolean) {
            val end = SystemClock.elapsedRealtime() + 10_000L
            while (true) {
                signal.drainPermits()
                if (onMain(condition)) return
                val left = end - SystemClock.elapsedRealtime()
                assertTrue("Timeout in $stage", left > 0 && signal.tryAcquire(left, TimeUnit.MILLISECONDS))
            }
        }
        val binding = onMain { OutputBinding(engine, frames) }
        val requests = AtomicInteger()
        val invalidHeaders = AtomicInteger()
        val nextRequests = AtomicInteger()
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                try {
                    socket.use { client ->
                        client.soTimeout = 4000
                        val input = client.getInputStream().bufferedReader()
                        val lines = generateSequence { input.readLine() }.takeWhile { it.isNotBlank() }.toList()
                        if (lines.isEmpty()) return@use
                        val needsHeader = lines.first().contains("/first.mp4")
                        val sent = lines.any { it.equals("X-Test-Recovery: inert", true) }
                        if (needsHeader) requests.incrementAndGet() else nextRequests.incrementAndGet()
                        if (needsHeader != sent) {
                            invalidHeaders.incrementAndGet()
                            client.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".toByteArray())
                            return@use
                        }
                        val output = client.getOutputStream()
                        output.write(("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: " +
                            media.size + "\r\nConnection: close\r\n\r\n").toByteArray())
                        output.write(media)
                    }
                } catch (_: IOException) {
                    // A seek or renderer replacement may cancel an in-flight read.
                }
            }
        }
        try {
            val origin = "http://127.0.0.1:${server.localPort}"
            val original = onMain {
                engine.addListener(object : PlayerListener {
                    override fun onStateChanged(state: PlayerState) { signal.release() }
                })
                engine.setLiveBufferSize(5_000)
                val before = player()
                engine.playPlexVersion(
                    "$origin/first.mp4", mapOf("X-Test-Recovery" to "inert"), 4_000L, false,
                    listOf(ExternalSubtitle(Uri.fromFile(cue).toString(), "en", "Test")),
                )
                assertTrue("Next tune must apply new load control", player() !== before)
                player().volume = 0f
                engine.setSpeed(1.25f)
                player()
            }
            await("first paused frame") {
                original.playbackState == Player.STATE_READY && engine.state.isVideoReady
            }
            val beforeRebuild = requests.get()
            assertTrue(beforeRebuild > 0)
            onMain {
                assertTrue(!player().playWhenReady)
                engine.selectAudioTrack(0)
                assertTrue(!player().playWhenReady)
                original.createMessage { _, _ ->
                    throw ExoPlaybackException.createForRenderer(
                        IllegalStateException("fixture"), "AudioRenderer", 0, null,
                        C.FORMAT_HANDLED, false, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
                    )
                }.send()
            }
            await("replacement created") { player() !== original }
            await("replacement frame") {
                player().playbackState == Player.STATE_READY && engine.state.isVideoReady
            }
            assertTrue(requests.get() > beforeRebuild)
            onMain {
                assertTrue(!player().playWhenReady && player().volume == 0f)
                assertEquals(1.25f, player().playbackParameters.speed, 0.001f)
                assertTrue(player().currentPosition in 3950L..4050L)
                assertEquals(1, player().currentMediaItem?.localConfiguration?.subtitleConfigurations?.size)
                engine.play("$origin/next.mp4")
            }
            await("next item") { player().isPlaying && engine.state.hasConfirmedOutput() }
            assertEquals(0, onMain { player().currentMediaItem?.localConfiguration?.subtitleConfigurations?.size })
            assertTrue(nextRequests.get() > 0)
            assertEquals(0, invalidHeaders.get())
        } finally {
            onMain {
                binding.close()
                engine.release()
                frames.setOnImageAvailableListener(null, null)
                frames.close()
            }
            server.close()
            worker.join(5_000)
            cue.delete()
        }
    }

    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask { block() }
        main.post(task)
        return task.get(5, TimeUnit.SECONDS)
    }

    private fun exercise(host: Host, fault: Fault, outcome: Outcome, hasBackup: Boolean = false) {
        val context = instrumentation.targetContext
        val source = File.createTempFile("primary", ".mp4", context.cacheDir)
        val backup = File.createTempFile("alternate", ".mp4", context.cacheDir)
        val healthy = File.createTempFile("next", ".mp4", context.cacheDir)
        val frames = ImageReader.newInstance(1280, 720, ImageFormat.PRIVATE, 3)
        val signal = Semaphore(0)
        var rendered = 0
        frames.setOnImageAvailableListener({ reader ->
            reader.acquireLatestImage()?.use { rendered++ }
            signal.release()
        }, main)
        val engine = onMain { ExoPlayerEngine(context).also { it.initialize() } }
        val binding = onMain { OutputBinding(engine, frames) }
        fun player(): ExoPlayer = requireNotNull(engine.getExoPlayer())
        fun await(stage: String, condition: () -> Boolean) {
            val end = SystemClock.elapsedRealtime() + 10_000L
            while (true) {
                signal.drainPermits()
                if (onMain(condition)) return
                val left = end - SystemClock.elapsedRealtime()
                assertTrue("Timeout in $stage for $host $fault", left > 0 && signal.tryAcquire(left, TimeUnit.MILLISECONDS))
            }
        }
        fun expectOutput(uri: String, start: Int) {
            await("rendered output") {
                val p = player()
                p.isPlaying && p.playerError == null && p.currentMediaItem?.localConfiguration?.uri.toString() == uri &&
                    rendered >= start + 3 && p.currentPosition > 0 &&
                    (p.videoDecoderCounters?.renderedOutputBufferCount ?: 0) > 0 &&
                    (p.audioDecoderCounters?.renderedOutputBufferCount ?: 0) > 0
            }
        }

        try {
            instrumentation.context.assets.open("fixtures/mpv_tuning_25fps.mp4").use { input ->
                source.outputStream().use { input.copyTo(it) }
            }
            val primary = Uri.fromFile(source).toString()
            val alternate = Uri.fromFile(source.copyTo(backup, overwrite = true)).toString()
            val next = Uri.fromFile(source.copyTo(healthy, overwrite = true)).toString()
            val routes = mutableListOf<String>()
            var backupStart: Int? = null
            fun route(name: String) {
                routes += name
                signal.release()
            }
            fun sourceError(name: String, code: Int) {
                // Production PlayerScreen receives decoder callbacks even when
                // no alternate is available. The engine is still terminal.
                route(name)
                if (hasBackup && fault.code == code && routes.size == 1) {
                    // Finish the error notification before opening a new item.
                    main.post {
                        backupStart = rendered
                        engine.play(alternate)
                        signal.release()
                    }
                }
            }
            val original = onMain {
                // Both released paths start with the compatibility handler absent.
                check(engine.onLiveAudioCompatibilityFailure == null)
                check(engine.onCodecError == null && engine.onRecoverableSourceError == null)
                if (host == Host.INJECTED_VOD) {
                    engine.onLiveAudioCompatibilityFailure = { route("compatibility"); false }
                }
                if (host == Host.TV_LIVE) {
                    engine.setLivePlaybackContext(
                        Channel(name = "Routing", url = primary, playlistId = "fixture", tvgId = "fixture"),
                        honorRememberedHint = false,
                    )
                } else {
                    engine.onCodecError = { sourceError("decoder", it) }
                    engine.onRecoverableSourceError = { sourceError("parser", it) }
                }
                engine.addListener(object : PlayerListener {
                    override fun onError(message: String) = route("terminal")
                    override fun onStateChanged(state: PlayerState) { signal.release() }
                })
                engine.play(primary)
                player()
            }
            expectOutput(primary, 0)
            onMain {
                check(routes.isEmpty())
                original.createMessage { _, _ ->
                    if (fault == Fault.PARSER) {
                        throw ExoPlaybackException.createForSource(IOException("fixture"), fault.code)
                    }
                    val renderer = if (fault == Fault.AUDIO_INIT) "AudioRenderer" else "VideoRenderer"
                    throw ExoPlaybackException.createForRenderer(
                        IllegalStateException("fixture"), renderer, 0, null, C.FORMAT_HANDLED, false, fault.code,
                    )
                }.send()
            }
            when (outcome) {
                Outcome.REBUILT -> {
                    await("audio recovery") { player() !== original }
                    val before = onMain { rendered }
                    expectOutput(primary, before)
                    assertTrue(onMain { routes.isEmpty() })
                }
                Outcome.ALTERNATE -> {
                    await("alternate opened by host") { backupStart != null }
                    expectOutput(alternate, onMain { requireNotNull(backupStart) })
                    val expected = if (fault == Fault.PARSER) "parser" else "decoder"
                    assertEquals(listOf(expected), onMain { routes.toList() })
                }
                Outcome.TERMINAL -> {
                    await("failed item stopped") {
                        routes.isNotEmpty() && player().playerError?.errorCode == fault.code &&
                            player().playbackState == Player.STATE_IDLE && !player().isPlaying &&
                            !engine.state.isPlaying && !engine.state.isBuffering &&
                            engine.state.liveTuneState == LiveTuneState.FAILED_EXOPLAYER
                    }
                    val expected = if (host == Host.VOD && fault == Fault.DECODER) "decoder" else "terminal"
                    assertEquals(listOf(expected), onMain { routes.toList() })
                }
            }
            val before = onMain { engine.play(next); rendered }
            expectOutput(next, before)
            assertEquals(if (outcome == Outcome.REBUILT) 0 else 1, onMain { routes.size })
            val handler = if (host == Host.INJECTED_VOD) "injected" else "null"
            Log.i("RoutingControl", "host=$host compatibility=$handler fault=$fault outcome=$outcome next=rendered")
        } finally {
            onMain {
                binding.close()
                engine.release()
                frames.setOnImageAvailableListener(null, null)
                frames.close()
            }
            listOf(source, backup, healthy).forEach { it.delete() }
        }
    }
}
