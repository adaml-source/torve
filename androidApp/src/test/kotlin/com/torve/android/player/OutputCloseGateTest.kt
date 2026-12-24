package com.torve.android.player

import android.annotation.SuppressLint
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@SuppressLint("UnsafeOptInUsageError")
class OutputCloseGateTest {
    private var now = 1_000L
    private var written = 0
    private val output = Proxy.newProxyInstance(
        AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java),
    ) { _, method, _ ->
        if (method.name == "handleBuffer") { written++; true } else null
    } as AudioSink
    private val sink = DelayCompatibleAudioSink(output, {}, OutputCloseGate { now }) { false }
    private fun write() = sink.handleBuffer(ByteBuffer.allocate(8), 0L, 1)
    private fun play(channels: Int, mime: String = MimeTypes.AUDIO_RAW) = sink.configure(
        Format.Builder().setSampleMimeType(mime).setChannelCount(channels).setSampleRate(48_000).build(), 0, null,
    )

    @Test
    fun surroundWaitsForTheOldOutputAfterASkip() {
        for (mime in listOf(MimeTypes.AUDIO_RAW, MimeTypes.AUDIO_E_AC3)) {
            written = 0
            play(6, mime)
            assertTrue("The first start does not wait", write())
            sink.flush()
            now += 40
            assertFalse(write())
            now += 159
            assertFalse(write())
            assertEquals(1, written)
            now += 1
            assertTrue(write())
            assertTrue(write())
            sink.flush()
            now += 500
        }
    }

    @Test
    fun repeatedFlushDoesNotExtendTheWaitAndStereoNeverWaits() {
        play(6)
        write()
        sink.flush()
        now += 150
        sink.flush()
        now += 50
        assertTrue(write())
        play(2)
        write()
        sink.flush()
        assertTrue(write())
    }

    @Test
    fun aFrozenClockIsWokenTwiceThenLeftToTheStallCheck() {
        val clock = FrozenClock(1_500, 2)
        assertFalse(clock.sample(0, true, 463_264))
        assertFalse(clock.sample(1_000, true, 463_264))
        assertTrue(clock.sample(1_500, true, 463_264))
        assertFalse(clock.sample(2_000, false, 463_264))
        assertTrue(clock.sample(3_500, true, 463_264))
        assertFalse(clock.sample(9_000, true, 463_264))
        assertFalse(clock.sample(9_500, true, 464_000))
        assertTrue(clock.sample(11_000, true, 464_000))
    }

    @Test
    fun pausedAndMovingPlaybackIsNeverWoken() {
        val clock = FrozenClock(1_500, 2)
        repeat(20) { assertFalse(clock.sample(it * 500L, false, 10)) }
        repeat(20) { assertFalse(clock.sample(20_000 + it * 500L, true, it * 500L)) }
    }
}
