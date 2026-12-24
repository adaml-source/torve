package com.torve.data.addon

import com.torve.domain.model.AutoSourceMode
import com.torve.domain.model.DeviceCodecCaps
import com.torve.domain.model.StreamPreferences
import com.torve.domain.model.StreamQuality

/**
 * Single source of truth for playback stream selection.
 *
 * Auto mode means "best playable" stream on TV:
 * compatibility + stability + throughput + quality.
 */
class StreamSelector(
    private val scorer: StreamScorer,
    private val continuationSelector: StreamContinuationSelector = StreamContinuationSelector(),
) {
    fun rankWithPresetFallback(streams: List<ParsedStream>, preferences: StreamPreferences,
        deviceCaps: DeviceCodecCaps, context: StreamSelectionContext = StreamSelectionContext()): List<ParsedStream> {
        val matching = rankPlayableVariants(streams, preferences, deviceCaps, selectionContext = context)
        // A cinema recording often claims a high resolution. It must not hide proper copies below the preferred limits.
        if (matching.any { !it.isCinemaRecording() } ||
            preferences.sourceFallbackPolicy != com.torve.domain.model.SourceFallbackPolicy.BEST_AVAILABLE) return matching
        // An explicit Best available preference can relax content rules, never the decoder or quality cap.
        return rankPlayableVariants(streams, preferences.copy(minQuality = StreamQuality.SD_480P,
            minSourceSizePerHourBytes = 0, sourceLanguageMatchMode = com.torve.domain.model.SourceLanguageMatchMode.PREFER,
            unknownSourceLanguagePolicy = com.torve.domain.model.UnknownSourceMetadataPolicy.ALLOW_WITH_PENALTY,
            unknownSourceSizePolicy = com.torve.domain.model.UnknownSourceMetadataPolicy.ALLOW_WITH_PENALTY),
            deviceCaps, selectionContext = context)
    }

    /**
     * Applies the normal compatibility/policy gate first, then ranks the viable result set using
     * the active source as a continuity reference. This keeps autoplay heuristics out of UI code.
     */
    fun rankPlayableVariantsForContinuation(
        streams: List<ParsedStream>,
        reference: SourceProfile,
        preferences: StreamPreferences,
        deviceCaps: DeviceCodecCaps,
        h264Only: Boolean = false,
        selectionContext: StreamSelectionContext = StreamSelectionContext(),
    ): List<RankedContinuationSource> {
        val viable = rankPlayableVariants(
            streams = streams,
            preferences = preferences,
            deviceCaps = deviceCaps,
            h264Only = h264Only,
            selectionContext = selectionContext,
        )
        return continuationSelector.rankSourcesForContinuation(
            candidates = viable,
            reference = reference,
            candidateDurationMs = selectionContext.durationMs,
        )
    }

    fun selectBestPlayableVariant(
        streams: List<ParsedStream>,
        preferences: StreamPreferences,
        deviceCaps: DeviceCodecCaps,
        h264Only: Boolean = false,
    ): ParsedStream? {
        return rankPlayableVariants(
            streams = streams,
            preferences = preferences,
            deviceCaps = deviceCaps,
            h264Only = h264Only,
        ).firstOrNull()
    }

    fun rankPlayableVariants(
        streams: List<ParsedStream>,
        preferences: StreamPreferences,
        deviceCaps: DeviceCodecCaps,
        h264Only: Boolean = false,
        selectionContext: StreamSelectionContext = StreamSelectionContext(),
    ): List<ParsedStream> {
        if (streams.isEmpty()) return emptyList()

        val maxHeight = effectiveMaxHeight(preferences)
        val policyDecisions = streams.associateWith { stream ->
            StreamAutoSelectionPolicy.evaluate(stream, preferences, selectionContext)
        }
        val eligible = streams.filter { stream ->
            policyDecisions.getValue(stream).eligible &&
                passesQualityCap(stream, maxHeight) &&
                passesCodecFilter(stream, deviceCaps) &&
                passesH264OnlyFilter(stream, h264Only)
        }

        if (eligible.isEmpty()) return emptyList()

        val stablePreferred = eligible.filterNot { stream ->
            val hostKey = StreamRuntimeTelemetry.keyForStream(stream)
            StreamRuntimeTelemetry.isHostUnstable(hostKey)
        }
        val pool = if (stablePreferred.isNotEmpty()) stablePreferred else eligible

        return pool
            .map { stream ->
                val base = scorer.score(stream, preferences)
                val qualityBias = modeQualityBias(stream, preferences)
                val hostAdj = StreamRuntimeTelemetry.reliabilityAdjustment(StreamRuntimeTelemetry.keyForStream(stream)) / 2
                val directPlayableBonus = when {
                    stream.isAddonHostedUrl() -> 12
                    stream.directUrl != null -> 14
                    else -> 0
                }
                val policyAdjustment = policyDecisions.getValue(stream).scoreAdjustment
                stream.copy(score = (base + qualityBias + hostAdj + directPlayableBonus + policyAdjustment).coerceIn(0, 100))
            }
            .sortedWith(compareBy<ParsedStream> { preferences.watchNowQuality.priority(it) }
                .thenByDescending { it.score }
                .thenBy { stream ->
                    // Scores can saturate at 100. Keep preferred audio ahead of equivalent alternatives.
                    preferences.preferredAudioLanguages.indexOfFirst { language ->
                        SourceLanguages.normalize(language)?.let { it in SourceLanguages.codes(stream) } == true
                    }.takeIf { it >= 0 } ?: Int.MAX_VALUE
                })
            .cinemaRecordingsLast()
    }

    /**
     * Filters to currently playable streams while preserving rank order.
     * Used by manual picker and auto fallback controller.
     */
    fun filterPlayableStreams(
        streams: List<ParsedStream>,
        preferences: StreamPreferences,
        deviceCaps: DeviceCodecCaps,
    ): List<ParsedStream> {
        return rankPlayableVariants(
            streams = streams,
            preferences = preferences,
            deviceCaps = deviceCaps,
        )
    }

    fun selectFallbackAfterCodecError(
        failedStream: ParsedStream,
        allStreams: List<ParsedStream>,
        preferences: StreamPreferences,
        deviceCaps: DeviceCodecCaps,
        lowerCapTo: StreamQuality? = null,
    ): ParsedStream? {
        val failedHost = StreamRuntimeTelemetry.keyForStream(failedStream)
        StreamRuntimeTelemetry.recordFatalError(failedHost)

        val failedKey = failedStream.playbackFileKey()
        val remaining = allStreams.filter { it.playbackFileKey() != failedKey }
        if (remaining.isEmpty()) return null

        fun StreamPreferences.cappedAt(limit: StreamQuality?): StreamPreferences = when {
            limit == null || limit == StreamQuality.UNKNOWN -> this
            maxQuality != StreamQuality.UNKNOWN && maxQuality.rank >= limit.rank -> this
            else -> copy(maxQuality = limit)
        }
        val effectivePrefs = preferences.cappedAt(lowerCapTo)

        // First: force H.264-safe variant.
        val h264Fallback = selectBestPlayableVariant(
            streams = remaining,
            preferences = effectivePrefs,
            deviceCaps = deviceCaps,
            h264Only = true,
        )
        if (h264Fallback != null) return h264Fallback

        // Second: lower quality one tier when available.
        val failedQuality = StreamQuality.fromString(failedStream.quality)
        val lowerQuality = StreamQuality.entries
            .filter { it.rank > failedQuality.rank && it != StreamQuality.UNKNOWN }
            .minByOrNull { it.rank }

        return selectBestPlayableVariant(
            streams = remaining,
            preferences = effectivePrefs.cappedAt(lowerQuality),
            deviceCaps = deviceCaps,
        )
    }

    private fun effectiveMaxHeight(preferences: StreamPreferences): Int? {
        val cappedByMode = when (preferences.autoSourceMode) {
            AutoSourceMode.MAX_720P -> StreamQuality.HD_720P
            AutoSourceMode.MAX_1080P -> StreamQuality.FHD_1080P
            AutoSourceMode.BALANCED,
            AutoSourceMode.STABILITY_FIRST,
            AutoSourceMode.QUALITY_FIRST
            -> if (preferences.allow4kAuto) preferences.maxQuality else {
                minQuality(preferences.maxQuality, StreamQuality.FHD_1080P)
            }
        }
        return cappedByMode.heightPx
    }

    private fun minQuality(a: StreamQuality, b: StreamQuality): StreamQuality {
        return if (a.rank > b.rank) a else b
    }

    private fun passesQualityCap(stream: ParsedStream, maxHeight: Int?): Boolean {
        if (maxHeight == null) return true
        val quality = StreamQuality.fromString(stream.quality)
        val streamHeight = quality.heightPx ?: return true
        return streamHeight <= maxHeight
    }

    private fun passesCodecFilter(stream: ParsedStream, deviceCaps: DeviceCodecCaps): Boolean {
        val titleUpper = stream.title.uppercase()
        val bitDepth = if (
            titleUpper.contains("10BIT") ||
            titleUpper.contains("10-BIT") ||
            titleUpper.contains("10 BIT") ||
            titleUpper.contains("MAIN10") ||
            titleUpper.contains("MAIN 10")
        ) {
            "10"
        } else {
            null
        }
        return deviceCaps.canDecode(stream.codec, bitDepth, stream.title)
    }

    private fun passesH264OnlyFilter(stream: ParsedStream, h264Only: Boolean): Boolean {
        if (!h264Only) return true
        val codec = stream.codec?.uppercase().orEmpty()
        return codec.isBlank() ||
            codec.contains("H.264") || codec.contains("H264") ||
            codec.contains("X264") || codec.contains("AVC")
    }

    private fun modeQualityBias(stream: ParsedStream, preferences: StreamPreferences): Int {
        val quality = StreamQuality.fromString(stream.quality)
        return when (preferences.autoSourceMode) {
            AutoSourceMode.STABILITY_FIRST -> when (quality) {
                StreamQuality.HD_720P -> 8
                StreamQuality.FHD_1080P -> 5
                StreamQuality.SD_480P -> 2
                StreamQuality.UHD_4K, StreamQuality.REMUX_4K -> -10
                StreamQuality.UNKNOWN -> 0
            }
            AutoSourceMode.BALANCED -> when (quality) {
                StreamQuality.FHD_1080P -> 6
                StreamQuality.HD_720P -> 4
                StreamQuality.SD_480P -> 1
                StreamQuality.UHD_4K, StreamQuality.REMUX_4K -> if (preferences.allow4kAuto) 1 else -8
                StreamQuality.UNKNOWN -> 0
            }
            AutoSourceMode.QUALITY_FIRST -> when (quality) {
                StreamQuality.REMUX_4K, StreamQuality.UHD_4K -> if (preferences.allow4kAuto) 8 else -4
                StreamQuality.FHD_1080P -> 5
                StreamQuality.HD_720P -> 2
                StreamQuality.SD_480P -> -2
                StreamQuality.UNKNOWN -> 0
            }
            AutoSourceMode.MAX_1080P -> when (quality) {
                StreamQuality.FHD_1080P -> 8
                StreamQuality.HD_720P -> 4
                StreamQuality.SD_480P -> 2
                StreamQuality.UHD_4K, StreamQuality.REMUX_4K -> -10
                StreamQuality.UNKNOWN -> 0
            }
            AutoSourceMode.MAX_720P -> when (quality) {
                StreamQuality.HD_720P -> 8
                StreamQuality.SD_480P -> 4
                StreamQuality.FHD_1080P, StreamQuality.UHD_4K, StreamQuality.REMUX_4K -> -12
                StreamQuality.UNKNOWN -> 0
            }
        }
    }

    companion object {
        /** Resolution step-down sequence for error recovery. */
        val FALLBACK_QUALITY_STEPS = listOf(
            StreamQuality.FHD_1080P,
            StreamQuality.HD_720P,
            StreamQuality.SD_480P,
        )
    }
}
