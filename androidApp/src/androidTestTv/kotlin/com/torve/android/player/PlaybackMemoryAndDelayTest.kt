package com.torve.android.player

import android.os.Debug
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.data.replays.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

@UnstableApi
class PlaybackMemoryAndDelayTest {
    private fun processor(delay: Int, rate: Int = 1000, channels: Int = 1) = DelayAudioProcessor().apply {
        setDelayMs(delay); configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT)); flush()
    }
    private fun DelayAudioProcessor.feed(vararg samples: Int): List<Int> {
        val bytes = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { bytes.putShort(it.toShort()) }; bytes.flip(); queueInput(bytes)
        assertFalse(bytes.hasRemaining())
        return output.order(ByteOrder.nativeOrder()).let { out -> buildList { while (out.hasRemaining()) add(out.short.toInt()) } }
    }
    @Test fun positiveDelayMovesSamplesAcrossChunksAndDrainsTheTail() {
        val p = processor(3)
        assertEquals(listOf(0, 0), p.feed(1, 2))
        assertEquals(listOf(0, 1, 2, 3, 4, 5), p.feed(3, 4, 5, 6, 7, 8))
        p.queueEndOfStream()
        val tail = p.output.order(ByteOrder.nativeOrder())
        assertEquals(listOf(6, 7, 8), buildList { while (tail.hasRemaining()) add(tail.short.toInt()) })
        assertTrue(p.isEnded)
        val short = processor(3)
        assertEquals(listOf(0), short.feed(7))
        short.queueEndOfStream()
        val end = short.output.order(ByteOrder.nativeOrder())
        assertEquals(listOf(0, 0, 7), buildList { while (end.hasRemaining()) add(end.short.toInt()) })
    }
    @Test fun negativeDelayReallyAdvancesAudioInsteadOfReplacingItWithSilence() {
        val p = processor(-3)
        assertEquals(emptyList<Int>(), p.feed(1, 2))
        assertEquals(listOf(4, 5, 6, 7, 8), p.feed(3, 4, 5, 6, 7, 8))
        p.setDelayMs(-1); p.flush()
        assertEquals(listOf(11, 12), p.feed(10, 11, 12))
        p.setDelayMs(0); p.flush()
        assertEquals(listOf(20, 21), p.feed(20, 21))
    }
    @Test fun fractionalSampleRatesKeepStereoFramesAlignedAfterSeeking() {
        val p = processor(-1, 44100, 2) // 44 complete frames, not 176.4 bytes.
        assertEquals(listOf(89, 90), p.feed(*(1..90).toList().toIntArray()))
        p.flush()
        assertEquals(listOf(89, 90), p.feed(*(1..90).toList().toIntArray()))
    }
    @Test fun delayForcesDecodeEvenWhenTheReceiverSupportsEncodedSurround() {
        val delegate = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, method, _ ->
            when (method.name) { "getFormatSupport" -> AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY; "supportsFormat" -> true; else -> null }
        } as AudioSink
        var delay = 0
        val sink = DelayCompatibleAudioSink(delegate) { delay != 0 }
        val surround = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_E_AC3).build()
        val pcm = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT).build()
        assertTrue(sink.supportsFormat(surround))
        for (offset in listOf(-500, 500)) {
            delay = offset
            assertFalse(sink.supportsFormat(surround)); assertTrue(sink.supportsFormat(pcm))
            assertFalse(sink.getFormatOffloadSupport(surround).isFormatSupported)
        }
        delay = 0; assertTrue(sink.supportsFormat(surround))
    }
    @Test fun nearLimitHtmlOnFireOsHasBoundedNativeMemory() = runBlocking {
        val html = "<article><h2><a href='/game'>NBA replay</a></h2><img src='/a.jpg'></article>".repeat(25000)
        assertTrue(html.length < 2_000_000)
        val client = HttpClient(MockEngine { respond(html) })
        val repo = WebReplayRepository(client)
        val start = Debug.getNativeHeapAllocatedSize()
        val peak = AtomicLong(start)
        val sampler = launch(Dispatchers.Default) {
            while (isActive) { peak.updateAndGet { maxOf(it, Debug.getNativeHeapAllocatedSize()) }; delay(5) }
        }
        try {
            withTimeout(30_000) { repeat(3) {
                assertTrue(repo.catalogue(ReplayWebsite("stress", "Stress", "https://sports.example/")).events.isNotEmpty())
            } }
            val growth = peak.get() - start
            println("REPLAY_NATIVE_HEAP_GROWTH_BYTES=$growth")
            assertTrue("Native heap grew by $growth", growth < 40L * 1024 * 1024)
        } finally { sampler.cancelAndJoin(); repo.close(); client.close() }
    }
    @Test fun changingDelayKeepsTheNativePlayerAndPausedPosition() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // Local deterministic PCM input: no account, provider or network dependency.
        val file = java.io.File(context.cacheDir, "delay-test.wav")
        val frames = 48000 * 8
        val wav = ByteBuffer.allocate(44 + frames * 2).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(36 + frames * 2).put("WAVEfmt ".toByteArray())
        wav.putInt(16).putShort(1).putShort(1).putInt(48000).putInt(96000).putShort(2).putShort(16)
        wav.put("data".toByteArray()).putInt(frames * 2)
        repeat(frames) { wav.putShort(0) }; file.writeBytes(wav.array())
        lateinit var engine: ExoPlayerEngine
        var created = false
        try {
            instrumentation.runOnMainSync { engine = ExoPlayerEngine(context); created = true; engine.initialize(); engine.play(file.toURI().toString()) }
            fun awaitReady() {
                val deadline = SystemClock.elapsedRealtime() + 10_000
                var ready = false
                while (!ready && SystemClock.elapsedRealtime() < deadline) {
                    instrumentation.runOnMainSync {
                        assertNull(engine.getExoPlayer()!!.playerError)
                        ready = engine.getExoPlayer()!!.playbackState == Player.STATE_READY
                    }
                    if (!ready) Thread.sleep(30)
                }
                assertTrue("Player did not become ready", ready)
            }
            awaitReady()
            instrumentation.runOnMainSync { engine.pause(); engine.seekTo(3000) }; awaitReady()
            val player = engine.getExoPlayer()
            for (offset in listOf(500, 1000, -500, -1000, 0)) {
                instrumentation.runOnMainSync { engine.setAudioDelay(offset) }; awaitReady()
                instrumentation.runOnMainSync {
                    assertSame(player, engine.getExoPlayer())
                    assertFalse(player!!.playWhenReady)
                    assertEquals(3000L, player.currentPosition)
                    assertEquals(offset, engine.getAudioDelay())
                    val processor = ExoPlayerEngine::class.java.getDeclaredField("delayProcessor").apply { isAccessible = true }.get(engine)
                    val ring = DelayAudioProcessor::class.java.getDeclaredField("ring").apply { isAccessible = true }.get(processor) as ByteArray
                    if (offset > 0) assertEquals(48000 * offset / 1000 * 2, ring.size)
                    else assertEquals(0, ring.size)
                    assertTrue(ReplayPlaybackActivity.isActive)
                }
            }
            instrumentation.runOnMainSync { engine.resume() }; awaitReady()
            Thread.sleep(200)
            instrumentation.runOnMainSync {
                assertTrue(player!!.playWhenReady)
                engine.setAudioDelay(500)
            }
            awaitReady()
            instrumentation.runOnMainSync { assertTrue(player!!.playWhenReady); assertEquals(500, engine.getAudioDelay()) }
        } finally {
            instrumentation.runOnMainSync { if (created) engine.release() }
            file.delete()
        }
    }
}
