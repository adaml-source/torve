package com.torve.android.player

import android.content.Context
import android.graphics.ImageFormat
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExoAudioDelayContinuityTest {
    @Test fun rapidAudioDelayChangesKeepMoviePlaying() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val movie = File.createTempFile("sync-", ".mp4", context.cacheDir)
        test.context.assets.open("fixtures/mpv_tuning_25fps.mp4").use { input ->
            movie.outputStream().use { input.copyTo(it) }
        }
        val frames = ImageReader.newInstance(1280, 720, ImageFormat.PRIVATE, 3)
        frames.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(Looper.getMainLooper()))
        val ready = CountDownLatch(1)
        val interruptions = mutableListOf<Int>()
        lateinit var engine: ExoPlayerEngine
        try {
            test.runOnMainSync {
                engine = ExoPlayerEngine(context)
                engine.initialize()
                val player = requireNotNull(engine.getExoPlayer())
                player.setVideoSurface(frames.surface)
                player.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) ready.countDown()
                    }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (ready.count == 0L && playbackState != Player.STATE_READY) interruptions += playbackState
                    }
                })
                engine.play(Uri.fromFile(movie).toString())
            }
            assertTrue("Fixture never started", ready.await(15, TimeUnit.SECONDS))
            Thread.sleep(800)
            var start = 0L
            var end = 0L
            var initialVideo = 0
            var finalVideo = 0
            var initialAudio = 0
            var finalAudio = 0
            val observed = mutableListOf<Int>()
            val offsets = listOf(50, 100, 150, 100, 50, 0, -50, -100, -150, -100, -50, 0)
            test.runOnMainSync {
                val player = requireNotNull(engine.getExoPlayer())
                start = player.currentPosition
                initialVideo = player.videoDecoderCounters?.renderedOutputBufferCount ?: 0
                initialAudio = player.audioDecoderCounters?.renderedOutputBufferCount ?: 0
            }
            for (offset in offsets) {
                test.runOnMainSync {
                    engine.setAudioDelay(offset)
                    observed += engine.getAudioDelay()
                }
                Thread.sleep(150)
            }
            test.runOnMainSync {
                val player = requireNotNull(engine.getExoPlayer())
                end = player.currentPosition
                finalVideo = player.videoDecoderCounters?.renderedOutputBufferCount ?: 0
                finalAudio = player.audioDecoderCounters?.renderedOutputBufferCount ?: 0
            }
            assertEquals(offsets, observed)
            assertTrue("Playback interrupted $interruptions", interruptions.isEmpty())
            assertTrue("Clock moved from $start to $end", end - start >= 1000)
            assertTrue("Video stopped at frame $finalVideo", finalVideo > initialVideo)
            assertTrue("Audio stopped at buffer $finalAudio", finalAudio > initialAudio)
        } finally {
            test.runOnMainSync { engine.release() }
            frames.close()
            movie.delete()
        }
    }
}
