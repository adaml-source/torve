package com.torve.android.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedSafeAudioChainTest {
    private val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
    private val lengths = (1..200).map { 9_000 + it * 977 }

    /** Frames played, or null when the processor never finishes. The end is repeated as the pipeline does. */
    private fun play(processor: AudioProcessor, frames: Int, ends: Int): Int? {
        var bytes = 0
        var frame = 0
        while (frame < frames) {
            val input = ByteBuffer.allocateDirect(1_024 * 4).order(ByteOrder.nativeOrder())
            repeat(1_024) {
                val sample = (9_000 * sin(2 * PI * 220 * frame++ / 48_000)).toInt().toShort()
                input.putShort(sample).putShort(sample)
            }
            input.flip()
            processor.queueInput(input)
            bytes += processor.output.remaining()
        }
        repeat(ends) { processor.queueEndOfStream() }
        repeat(100) {
            if (processor.isEnded) return bytes / 4
            bytes += processor.output.remaining()
        }
        return null
    }

    private fun sonic(speed: Float) = SonicAudioProcessor().apply { setSpeed(speed) }

    private fun AudioProcessor.ready() = apply {
        configure(format)
        flush()
    }

    /** When these counts reach zero after a Media3 update, the library is fixed and the guard can go. */
    @Test(timeout = 60_000)
    fun libraryStillFailsToFinishBelowNormalSpeed() {
        val stuck = lengths.count { play(sonic(0.96f).ready(), it, ends = 1) == null }
        val crashed = lengths.count {
            runCatching { play(sonic(0.96f).ready(), it, ends = 2) }.exceptionOrNull() is IndexOutOfBoundsException
        }
        assertTrue("stuck=$stuck", stuck > 0)
        assertTrue("crashed=$crashed", crashed > 0)
    }

    @Test(timeout = 60_000)
    fun guardedStreamAlwaysFinishesWithoutLosingAudio() {
        for (speed in listOf(0.96f, 0.98f, 0.995f, 1.04f)) {
            for (length in lengths) {
                val played = play(CleanEndAudioProcessor(sonic(speed)).ready(), length, ends = 4)
                assertNotNull("speed=$speed length=$length never finished", played)
                val fed = (length + 1_023) / 1_024 * 1_024
                assertTrue("speed=$speed length=$length played=$played", abs(played!! - fed / speed) < 48 * 10)
            }
        }
    }

    @Test(timeout = 60_000)
    fun guardedStreamCanBeUsedAgainAfterAFlush() {
        val processor = CleanEndAudioProcessor(sonic(0.96f)).ready()
        for (length in lengths) {
            processor.flush()
            assertFalse(processor.isEnded)
            assertNotNull("length=$length", play(processor, length, ends = 2))
        }
    }

    @Test
    fun onlyTheSpeedProcessorIsGuarded() {
        val delay = SonicAudioProcessor()
        val speed = SonicAudioProcessor()
        val chain = SpeedSafeAudioChain(object : androidx.media3.common.audio.AudioProcessorChain {
            override fun getAudioProcessors() = arrayOf<AudioProcessor>(delay, speed)
            override fun applyPlaybackParameters(playbackParameters: androidx.media3.common.PlaybackParameters) = playbackParameters
            override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean) = skipSilenceEnabled
            override fun getMediaDuration(playoutDuration: Long) = playoutDuration * 2
            override fun getSkippedOutputFrameCount() = 7L
        })
        assertEquals(2, chain.audioProcessors.size)
        assertTrue(chain.audioProcessors[0] === delay)
        assertTrue(chain.audioProcessors[1] is CleanEndAudioProcessor)
        assertTrue(chain.audioProcessors === chain.audioProcessors)
        assertEquals(200L, chain.getMediaDuration(100L))
        assertEquals(7L, chain.skippedOutputFrameCount)
    }
}
