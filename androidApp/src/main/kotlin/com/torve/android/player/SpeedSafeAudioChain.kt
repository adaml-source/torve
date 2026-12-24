package com.torve.android.player

import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * Lets Sonic finish a stream below normal speed, which live playback uses to hold its
 * distance from the live edge.
 *
 * In Media3 1.5.1 ending such a stream can leave Sonic with a negative output size. It then
 * never reports that it has ended, and the pipeline's next queueEndOfStream crashes it, which
 * stops the player with error 1000. So the end is passed on once, and the processor counts as
 * ended when it has nothing more to give.
 */
@UnstableApi
internal class CleanEndAudioProcessor(private val delegate: AudioProcessor) : AudioProcessor by delegate {
    private var endQueued = false
    private var drained = false

    override fun queueEndOfStream() {
        if (endQueued) return
        endQueued = true
        delegate.queueEndOfStream()
    }

    override fun getOutput(): ByteBuffer = delegate.output.also {
        if (endQueued && !it.hasRemaining()) drained = true
    }

    override fun isEnded(): Boolean = drained || delegate.isEnded

    override fun flush() {
        endQueued = false
        drained = false
        delegate.flush()
    }

    override fun reset() {
        endQueued = false
        drained = false
        delegate.reset()
    }

    // Kotlin delegation skips Java default methods.
    override fun getDurationAfterProcessorApplied(durationUs: Long): Long =
        delegate.getDurationAfterProcessorApplied(durationUs)
}

/** The given chain with its last processor, which changes the speed, guarded. */
@UnstableApi
internal class SpeedSafeAudioChain(private val chain: AudioProcessorChain) : AudioProcessorChain {
    private val processors = chain.audioProcessors.let { all ->
        Array(all.size) { i -> if (i == all.lastIndex) CleanEndAudioProcessor(all[i]) else all[i] }
    }

    override fun getAudioProcessors(): Array<AudioProcessor> = processors
    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters =
        chain.applyPlaybackParameters(playbackParameters)
    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean =
        chain.applySkipSilenceEnabled(skipSilenceEnabled)
    override fun getMediaDuration(playoutDuration: Long): Long = chain.getMediaDuration(playoutDuration)
    override fun getSkippedOutputFrameCount(): Long = chain.skippedOutputFrameCount
}
