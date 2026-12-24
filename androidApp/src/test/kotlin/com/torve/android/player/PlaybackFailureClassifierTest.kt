package com.torve.android.player

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFailureClassifierTest {
    @Test
    fun decoderAcquisitionIsDistinctFromUnsupportedFormatAndNetworkErrors() {
        assertTrue(isDecoderAcquisitionFailure(PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED))
        assertTrue(isDecoderAcquisitionFailure(PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED))
        assertFalse(isDecoderAcquisitionFailure(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertFalse(isDecoderAcquisitionFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertFalse(isDecoderAcquisitionFailure(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED))
    }

    @Test
    fun `recognizes matroska varint failure even when media3 reports unspecified`() {
        assertTrue(
            isRecoverableContainerFailure(
                errorCode = PlaybackException.ERROR_CODE_UNSPECIFIED,
                causeChain = "UnexpectedLoaderException <- IllegalStateException:" +
                    "No valid varint length mask found",
            ),
        )
    }

    @Test
    fun `recognizes media3 malformed container code`() {
        assertTrue(
            isRecoverableContainerFailure(
                errorCode = PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                causeChain = "ParserException",
            ),
        )
    }

    @Test
    fun `does not turn ordinary network failures into container fallback`() {
        assertFalse(
            isRecoverableContainerFailure(
                errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                causeChain = "HttpDataSourceException: connection reset",
            ),
        )
    }
}
