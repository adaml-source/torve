package com.torve.data.addon

import com.torve.domain.model.SourceLanguageMatchMode
import com.torve.domain.model.StreamPreferences
import com.torve.domain.model.StreamQuality
import com.torve.domain.model.UnknownSourceMetadataPolicy
import kotlin.math.roundToLong

data class StreamSelectionContext(
    val durationMs: Long? = null,
    val activeAudioLanguage: String? = null,
    val automatic: Boolean = true,
)

enum class StreamRejectionReason {
    BELOW_MINIMUM_QUALITY,
    ABOVE_MAXIMUM_QUALITY,
    BELOW_MINIMUM_SIZE_PER_HOUR,
    OUTSIDE_AUTOPLAY_SIZE_RANGE,
    UNKNOWN_SIZE,
    LANGUAGE_MISMATCH,
    UNKNOWN_LANGUAGE,
    NOT_CACHED,
    SEASON_PACK,
    EPISODE_MISMATCH,
    UNKNOWN_QUALITY,
    CODEC_PREFERENCE,
    HDR_PREFERENCE,
}

data class StreamPolicyDecision(
    val eligible: Boolean,
    val scoreAdjustment: Int = 0,
    val rejectionReason: StreamRejectionReason? = null,
    val explanation: String? = null,
)

/**
 * Shared automatic-source gate used by Play Best, autoplay, fallback and next-episode preparation.
 * Manual source lists may still display rejected rows together with [StreamPolicyDecision.explanation].
 */
object StreamAutoSelectionPolicy {
    fun evaluate(
        stream: ParsedStream,
        preferences: StreamPreferences,
        context: StreamSelectionContext = StreamSelectionContext(),
    ): StreamPolicyDecision {
        if (context.automatic && !preferences.watchNowQuality.withinSizeRange(stream)) {
            return rejected(StreamRejectionReason.OUTSIDE_AUTOPLAY_SIZE_RANGE, "Outside autoplay size range or file size unknown")
        }
        if (preferences.excludeSeasonPacks && stream.isSeasonPack()) {
            return rejected(StreamRejectionReason.SEASON_PACK, "Season packs are excluded")
        }
        val target = stream.episodeTarget
        if (target != null && context.automatic && !target.allowsAutomaticSelection(stream)) {
            return rejected(StreamRejectionReason.EPISODE_MISMATCH, "Episode could not be verified")
        }
        val quality = StreamQuality.fromString(stream.quality)
        if (quality == StreamQuality.UNKNOWN && context.automatic &&
            preferences.minQuality.rank < StreamQuality.SD_480P.rank) {
            return rejected(StreamRejectionReason.UNKNOWN_QUALITY, "Source resolution is unknown")
        }
        if (quality != StreamQuality.UNKNOWN) {
            if (preferences.maxQuality != StreamQuality.UNKNOWN && quality.rank < preferences.maxQuality.rank) {
                return rejected(StreamRejectionReason.ABOVE_MAXIMUM_QUALITY, "Above maximum quality")
            }
            if (quality.rank > preferences.minQuality.rank) {
                return rejected(StreamRejectionReason.BELOW_MINIMUM_QUALITY, "Below minimum quality")
            }
        }

        if (preferences.cachedOnly && stream.requiresDebridVerification() && !stream.isCached) {
            return rejected(StreamRejectionReason.NOT_CACHED, "Not cached")
        }

        val format = "${stream.codec.orEmpty()} ${stream.title}".uppercase()
        if (preferences.codecPreference == com.torve.domain.model.CodecPreference.H264_ONLY &&
            Regex("HEVC|H[.]?265|X265|AV1|VP9|DOLBY[ ._-]*VISION|\\bDV\\b").containsMatchIn(format))
            return rejected(StreamRejectionReason.CODEC_PREFERENCE, "Outside H.264-only preference")
        val dynamicRange = "${stream.hdr.orEmpty()} ${stream.title}".uppercase()
        if (preferences.hdrMode == com.torve.domain.model.HdrMode.SDR_ONLY &&
            Regex("\\bHDR(?:10\\+?)?\\b|DOLBY[ ._-]*VISION|\\bDV\\b").containsMatchIn(dynamicRange))
            return rejected(StreamRejectionReason.HDR_PREFERENCE, "Outside SDR-only preference")

        var adjustment = 0
        val minimumPerHour = preferences.minSourceSizePerHourBytes.coerceAtLeast(0L)
        if (minimumPerHour > 0L && context.durationMs != null && context.durationMs > 0L) {
            val actualBytes = parseStreamSizeBytes(stream.size)
            if (actualBytes == null) {
                if (context.automatic && preferences.unknownSourceSizePolicy == UnknownSourceMetadataPolicy.REJECT) {
                    return rejected(StreamRejectionReason.UNKNOWN_SIZE, "Source size is unknown")
                }
                adjustment -= 8
            } else {
                val requiredBytes = minimumSourceBytes(minimumPerHour, context.durationMs)
                if (actualBytes < requiredBytes) {
                    return rejected(
                        StreamRejectionReason.BELOW_MINIMUM_SIZE_PER_HOUR,
                        "Below configured size-per-hour floor",
                    )
                }
                adjustment += 5
            }
        }

        val preferredLanguages = buildList {
            if (preferences.sourceLanguageMatchMode != SourceLanguageMatchMode.REQUIRE || preferences.preferredAudioLanguages.isEmpty()) {
                context.activeAudioLanguage?.let(::normalizeLanguageCode)?.let(::add)
            }
            preferences.preferredAudioLanguages.mapNotNullTo(this, ::normalizeLanguageCode)
        }.distinct()
        if (preferredLanguages.isNotEmpty()) {
            val sourceLanguages = SourceLanguages.codes(stream).mapNotNull(::normalizeLanguageCode).toSet()
            val matchingSubtitles = preferences.allowSubtitleLanguageFallback &&
                SourceLanguages.subtitleCodes(stream).mapNotNull(::normalizeLanguageCode).any { it in preferredLanguages }
            if (sourceLanguages.isEmpty() && !matchingSubtitles) {
                if (
                    context.automatic &&
                    (preferences.sourceLanguageMatchMode == SourceLanguageMatchMode.REQUIRE ||
                        preferences.unknownSourceLanguagePolicy == UnknownSourceMetadataPolicy.REJECT)
                ) {
                    return rejected(StreamRejectionReason.UNKNOWN_LANGUAGE, "Source language is unknown")
                }
                adjustment -= 6
            } else {
                val preferredIndex = preferredLanguages.indexOfFirst(sourceLanguages::contains)
                if (preferredIndex < 0) {
                    if (matchingSubtitles) {
                        adjustment += 3 // Prefer matching audio over a subtitle fallback.
                    } else if (context.automatic && preferences.sourceLanguageMatchMode == SourceLanguageMatchMode.REQUIRE) {
                        return rejected(StreamRejectionReason.LANGUAGE_MISMATCH, "Preferred audio language unavailable")
                    } else {
                        adjustment -= 10
                    }
                } else {
                    adjustment += (12 - preferredIndex * 3).coerceAtLeast(3)
                }
            }
        }

        return StreamPolicyDecision(eligible = true, scoreAdjustment = adjustment)
    }

    fun minimumSourceBytes(minimumPerHourBytes: Long, durationMs: Long): Long {
        if (minimumPerHourBytes <= 0L || durationMs <= 0L) return 0L
        return ((minimumPerHourBytes.toDouble() * durationMs.toDouble()) / 3_600_000.0).toLong()
    }

    private fun rejected(reason: StreamRejectionReason, explanation: String) =
        StreamPolicyDecision(eligible = false, rejectionReason = reason, explanation = explanation)
}

private val streamSize = Regex("""(?<![\d.,])(\d+(?:[.,]\d+)?)\s*([TGMK]I?B)\b""", RegexOption.IGNORE_CASE)

/** A provider's byte count in the units [parseStreamSizeBytes] reads back, such as "715 MB" or "4.2 GB". */
internal fun streamSizeLabel(bytes: Long): String {
    val megabytes = bytes / 1_048_576.0
    if (megabytes < 1_024) return "${megabytes.roundToLong().coerceAtLeast(1)} MB"
    val tenths = (megabytes / 102.4).roundToLong()
    return "${tenths / 10}.${tenths % 10} GB"
}

internal fun extractStreamSize(text: String): String? =
    streamSize.find(text, text.indexOf("💾").coerceAtLeast(0))?.value ?: streamSize.find(text)?.value

fun parseStreamSizeBytes(size: String?): Long? {
    val match = streamSize.find(size?.uppercase() ?: return null) ?: return null
    val value = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
    val multiplier = when (match.groupValues[2]) {
        "TIB", "TB" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
        "GIB", "GB" -> 1024.0 * 1024.0 * 1024.0
        "MIB", "MB" -> 1024.0 * 1024.0
        "KIB", "KB" -> 1024.0
        else -> return null
    }
    return (value * multiplier).toLong()
}

fun normalizeLanguageCode(value: String?): String? {
    val normalized = value?.trim()?.lowercase()?.substringBefore('-')?.takeIf { it.isNotBlank() } ?: return null
    return when (normalized) {
        "english", "eng" -> "en"
        "german", "deu", "ger" -> "de"
        "spanish", "spa" -> "es"
        "french", "fra", "fre" -> "fr"
        "italian", "ita" -> "it"
        "portuguese", "por" -> "pt"
        "turkish", "tur" -> "tr"
        else -> normalized.takeIf { it.length in 2..3 }
    }
}
