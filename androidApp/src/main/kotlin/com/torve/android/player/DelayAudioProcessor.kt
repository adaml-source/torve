package com.torve.android.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/** Positive delays the sound; negative drops leading PCM frames to advance it. */
@UnstableApi
class DelayAudioProcessor : BaseAudioProcessor() {
    @Volatile private var targetDelayMs = 0
    private val sync = PcmSync()
    private val silence = ByteArray(8192)

    fun setDelayMs(ms: Int) { targetDelayMs = ms.coerceIn(-MAX_DELAY_MS, MAX_DELAY_MS) }
    fun getDelayMs(): Int = targetDelayMs

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (format.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(format)
        return format
    }

    override fun queueInput(input: ByteBuffer) {
        if (!input.hasRemaining()) return
        val stride = inputAudioFormat.bytesPerFrame
        val frames = sync.adjust(targetDelayMs, inputAudioFormat.sampleRate, input.remaining() / stride)
        if (frames < 0) input.position(input.position() - frames * stride)
        // Emit padding once. The sink owns the queue, so no delayed audio is lost on the next press
        // and there is no tail to drain at the end of a movie.
        var padding = frames.coerceAtLeast(0) * stride
        val output = replaceOutputBuffer(padding + input.remaining())
        while (padding > 0) {
            val chunk = minOf(padding, silence.size)
            output.put(silence, 0, chunk)
            padding -= chunk
        }
        output.put(input)
        output.flip()
    }

    override fun onFlush() = sync.reset()
    override fun onReset() = sync.reset()

    companion object { const val MAX_DELAY_MS = 2000 }
}
