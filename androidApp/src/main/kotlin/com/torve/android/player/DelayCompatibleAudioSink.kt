package com.torve.android.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

/** Nonzero audio delay requires PCM; keep normal HDMI capabilities at zero. */
@UnstableApi
internal class DelayCompatibleAudioSink(
    sink: AudioSink,
    private val onPcm: (Boolean) -> Unit,
    private val closeGate: OutputCloseGate? = null,
    private val forcePcm: () -> Boolean,
) : ForwardingAudioSink(sink) {
    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        super.configure(inputFormat, specifiedBufferSize, outputChannels)
        closeGate?.direct = inputFormat.sampleMimeType != MimeTypes.AUDIO_RAW || inputFormat.channelCount > 2
        onPcm(inputFormat.sampleMimeType == MimeTypes.AUDIO_RAW)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        // Returning false makes the renderer offer the same buffer again.
        if (closeGate?.isClosing() == true) return false
        closeGate?.opened()
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun flush() {
        super.flush()
        closeGate?.closed()
    }

    override fun reset() {
        onPcm(false)
        super.reset()
        closeGate?.closed()
    }

    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int =
        if (forcePcm() && format.sampleMimeType != MimeTypes.AUDIO_RAW) AudioSink.SINK_FORMAT_UNSUPPORTED
        else super.getFormatSupport(format)

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
        if (forcePcm()) AudioOffloadSupport.DEFAULT_UNSUPPORTED else super.getFormatOffloadSupport(format)
}
