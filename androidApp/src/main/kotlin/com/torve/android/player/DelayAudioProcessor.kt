package com.torve.android.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs

/** Positive delays the sound; negative drops leading PCM frames to advance it. */
@UnstableApi
class DelayAudioProcessor : BaseAudioProcessor() {
    @Volatile private var targetDelayMs = 0
    private var activeDelayMs = 0
    private var sampleRate = 0
    private var frameSize = 0
    private var ring = ByteArray(0)
    private var writePos = 0
    private var filled = 0
    private var skipBytes = 0

    fun setDelayMs(ms: Int) { targetDelayMs = ms.coerceIn(-MAX_DELAY_MS, MAX_DELAY_MS) }
    fun getDelayMs(): Int = targetDelayMs

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (format.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(format)
        return format // Always active, so changing from zero can take effect.
    }

    private fun prime() {
        activeDelayMs = targetDelayMs
        val bytes = ((sampleRate.toLong() * abs(activeDelayMs) / 1000) * frameSize).toInt()
        ring = if (activeDelayMs > 0) ByteArray(bytes) else ByteArray(0)
        skipBytes = if (activeDelayMs < 0) bytes else 0
        writePos = 0; filled = 0
    }

    override fun queueInput(input: ByteBuffer) {
        if (targetDelayMs != activeDelayMs) prime()
        if (!input.hasRemaining()) return
        if (skipBytes > 0) {
            val skip = minOf(skipBytes, input.remaining())
            input.position(input.position() + skip); skipBytes -= skip
        }
        val output = replaceOutputBuffer(input.remaining())
        if (ring.isEmpty()) output.put(input)
        else while (input.hasRemaining()) {
            val count = minOf(input.remaining(), ring.size - writePos)
            if (filled == ring.size) output.put(ring, writePos, count)
            else repeat(count) { output.put(0) }
            input.get(ring, writePos, count)
            writePos = (writePos + count) % ring.size
            filled = minOf(ring.size, filled + count)
        }
        // Fully skipped negative-delay chunks produce no output, never silence.
        output.flip()
    }

    override fun onQueueEndOfStream() {
        if (filled == 0) return
        val output = replaceOutputBuffer(ring.size)
        repeat(ring.size - filled) { output.put(0) }
        val start = if (filled == ring.size) writePos else 0
        val first = minOf(filled, ring.size - start)
        output.put(ring, start, first)
        if (filled > first) output.put(ring, 0, filled - first)
        output.flip(); filled = 0
    }

    override fun onFlush() {
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(0)
        frameSize = inputAudioFormat.bytesPerFrame.coerceAtLeast(0)
        prime()
    }
    override fun onReset() {
        ring = ByteArray(0); writePos = 0; filled = 0; skipBytes = 0
        sampleRate = 0; frameSize = 0; activeDelayMs = 0
    }
    companion object { const val MAX_DELAY_MS = 2000 }
}
