package com.torve.android.tv.screens

import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelContentType
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgProgramme
import com.torve.domain.model.stableChannelId
import com.torve.presentation.channels.CategoryNameCleaner
import com.torve.presentation.channels.ChannelsFilterType
import com.torve.util.DisplayTextDecoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

internal enum class TvChannelEventStatus(val label: String) {
    LIVE("Live"), UPCOMING("Upcoming"), FINISHED("Finished"), CHANNEL("")
}

internal enum class TvChannelEventFilter(val label: String) {
    ACTIVE("Live & upcoming"), ALL("All events"), FINISHED("Finished events")
}

internal enum class TvChannelBrowseSort(val label: String) {
    RECOMMENDED("Live first"), NAME("Name A–Z")
}

internal enum class TvChannelGuideMode { AUTO, LIST, GUIDE }

internal data class TvChannelPresentation(
    val title: String,
    val detail: String? = null,
    val status: TvChannelEventStatus = TvChannelEventStatus.CHANNEL,
    val startMs: Long? = null,
    val quality: String? = null,
    val format: String? = quality,
)

private val providerDate = Regex("\\b(\\d{4}-\\d{2}-\\d{2})\\b")
private val providerTime = Regex("^(\\d{1,2}:\\d{2})\\s*(?:\\((GMT|UTC|CET|CEST)\\))?$", RegexOption.IGNORE_CASE)
private val providerQuality = Regex("(?:^|[^\\p{L}\\p{N}])(8K|4K|UHD|2160P|FHD|1080P|HD|720P|SD)(?=$|[^\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
private val decorativeEdge = Regex("^[#*=~_\\-]{3,}|[#*=~_\\-]{3,}$")
private val superscriptHd = Regex("[ᴴʰ][ᴰᵈ]")
private val countryPrefix = Regex("^([A-Z]{2,3})\\s*[:|]\\s*")
private val qualityAtStart = Regex("^(8K|4K|UHD|2160P|FHD|1080P|HD|720P|SD)(?=$|[\\s|:·\\[\\]()\\-])", RegexOption.IGNORE_CASE)
private val qualityAtEnd = Regex("[\\s|:·\\[\\]()\\-](8K|4K|UHD|2160P|FHD|1080P|HD|720P|SD)[\\s|:·\\[\\]()\\-]*$", RegexOption.IGNORE_CASE)
// Strip only a suffix, never a station identifier or a provider's programme name.
private val formatTail = Regex("""(?i)[\s|:·\[\](\)-]+(LOW[ _-]?BIT(?:RATE)?|RAW|3840P|2160P|1080P|720P|480P|8K|4K|FHD|UHD|HD|SD|(?:25|30|50|60)\s*FPS)[\s|:·\[\]()\-]*$""")
private val raised = mapOf('ᴿ' to 'R', 'ᴬ' to 'A', 'ᵂ' to 'W', 'ᵁ' to 'U', 'ᴴ' to 'H', 'ᴰ' to 'D', 'ᶠ' to 'F',
    'ᴾ' to 'P', '⁰' to '0', '¹' to '1', '²' to '2', '³' to '3', '⁴' to '4', '⁵' to '5', '⁶' to '6', '⁷' to '7', '⁸' to '8', '⁹' to '9')
private fun channelFormat(title: String): Pair<String, String?> {
    var name = title
    if (name.any { it in raised }) name = buildString {
        var superscript = false
        for (c in title) {
            if (c in raised && !superscript) append(' ')
            superscript = c in raised
            append(raised[c] ?: c)
        }
    }
    val formats = mutableListOf<String>()
    while (true) {
        val token = formatTail.find(name) ?: break
        val base = name.take(token.range.first).trimEnd()
        if (base.isBlank()) break
        val label = token.groupValues[1].uppercase(Locale.ROOT)
        formats += if (label.startsWith("LOW")) "Low bitrate" else label
        name = base
    }
    return cleanChannelTitle(name) to formats.asReversed().distinct().joinToString(" · ").ifBlank { null }
}

private val countryCodes = Locale.getISOCountries().toSet() + setOf("UK", "XK")

private fun canonicalChannelQuality(name: String): String? =
    providerQuality.find(name.replace(superscriptHd, " HD "))?.groupValues?.get(1)?.uppercase(Locale.ROOT)?.let {
        when (it) { "2160P", "UHD" -> "4K"; "1080P" -> "FHD"; "720P" -> "HD"; else -> it }
    }

private fun cleanChannelTitle(name: String): String {
    fun String.trimDecoration() = trim().trim('•', '●', '○', '◉', '|', ':', '·', '[', ']', '(', ')').trim()
    var title = name.replace(superscriptHd, "").trimDecoration()
    countryPrefix.find(title)?.let { prefix ->
        if (tvNormalizeCountry(prefix.groupValues[1]) in countryCodes) title = title.removePrefix(prefix.value)
    }
    title = title.replace(qualityAtStart, "").trimDecoration()
    title = title.replace(qualityAtEnd, "").trimDecoration()
    return title.ifBlank { name }
}

internal fun tvShouldShowChannelGuide(
    mode: TvChannelGuideMode,
    channelCount: Int,
    guideCoverageCount: Int,
    isLoading: Boolean,
): Boolean = channelCount > 0 && when (mode) {
    TvChannelGuideMode.LIST -> false
    TvChannelGuideMode.GUIDE -> guideCoverageCount > 0 || isLoading
    TvChannelGuideMode.AUTO -> guideCoverageCount > 0 && guideCoverageCount * 5 >= channelCount
}

private fun eventStatus(prefix: String?) = when (prefix?.lowercase(Locale.ROOT)) {
    "live" -> TvChannelEventStatus.LIVE
    "upcoming", "soon", "scheduled" -> TvChannelEventStatus.UPCOMING
    "end", "ended", "finished" -> TvChannelEventStatus.FINISHED
    else -> TvChannelEventStatus.CHANNEL
}

/** Display-only normalization: the provider name, URL and EPG identity stay intact. */
internal fun tvChannelPresentation(channel: Channel): TvChannelPresentation {
    val name = DisplayTextDecoder.decode(channel.name).trim()
    val parts = name.split('|').map(String::trim).filter(String::isNotBlank)
    val status = eventStatus(parts.firstOrNull())
    val quality = canonicalChannelQuality(name) ?: canonicalChannelQuality(channel.groupTitle.orEmpty())
    if (status == TvChannelEventStatus.CHANNEL) {
        val (title, format) = channelFormat(name)
        return TvChannelPresentation(title, quality = canonicalChannelQuality(format.orEmpty()) ?: quality, format = format ?: quality)
    }

    val content = parts.drop(1)
    val datePart = content.firstNotNullOfOrNull { providerDate.find(it)?.groupValues?.get(1) }
    val timePart = content.firstNotNullOfOrNull { providerTime.matchEntire(it) }
    val start = if (datePart != null && timePart != null) {
        runCatching {
            SimpleDateFormat("yyyy-MM-dd H:mm", Locale.ROOT).apply {
                isLenient = false
                timeZone = when (timePart.groupValues[2].uppercase(Locale.ROOT)) {
                    "GMT", "UTC" -> TimeZone.getTimeZone("UTC")
                    "CET" -> TimeZone.getTimeZone("GMT+01:00")
                    "CEST" -> TimeZone.getTimeZone("GMT+02:00")
                    else -> TimeZone.getDefault()
                }
            }.parse("$datePart ${timePart.groupValues[1]}")?.time
        }.getOrNull()
    } else null
    val title = content.firstOrNull().orEmpty().ifBlank { name }
    val detail = content.drop(1).firstOrNull { part ->
        !providerDate.containsMatchIn(part) && providerTime.matchEntire(part) == null &&
            !providerQuality.containsMatchIn(part) && !part.contains("exclusive", ignoreCase = true) &&
            !part.matches(Regex("^[A-Z]{2,3}\\s*[:|].*"))
    }
    return TvChannelPresentation(title, detail, status, start, quality)
}

internal fun isPlayableTvBrowseChannel(channel: Channel): Boolean =
    playableChannel(channel, DisplayTextDecoder.decode(channel.name))

private fun playableChannel(channel: Channel, decoded: String): Boolean {
    val url = channel.url.trim()
    if (url.isBlank() || url == "#" || url.equals("about:blank", true)) return false
    if (channel.contentType == ChannelContentType.VOD_MOVIE || channel.contentType == ChannelContentType.VOD_SERIES) return false
    val name = decoded
        .filterNot { Character.getType(it) == Character.FORMAT.toInt() }
        .trim()
    if (name.isBlank() || name.none(Char::isLetterOrDigit)) return false
    // Some feeds append a country/group after a decorated header, or include
    // invisible formatting characters. Check each edge of its first segment.
    val firstSegment = name.substringBefore('|').trim()
    return !decorativeEdge.containsMatchIn(firstSegment)
}

internal fun tvChannelCountry(channel: Channel, categoryCountry: String? = null): String? =
    CategoryNameCleaner.countryCodes(channel, categoryCountry).firstOrNull()?.let(::tvNormalizeCountry)

internal fun tvNormalizeCountry(country: String): String {
    val code = CategoryNameCleaner.normalizeCountryCode(country)
    return ISO3_TO_ISO2[code] ?: code
}

internal fun tvChannelMatchesCountry(channel: Channel, country: String, categoryCountry: String? = null): Boolean {
    val selected = tvNormalizeCountry(country)
    return CategoryNameCleaner.countryCodes(channel, categoryCountry).any { tvNormalizeCountry(it) == selected }
}

/** EPG identifiers can be shared by HD/4K variants and event feeds. */
internal fun tvChannelBrowseKey(channel: Channel): String = "${channel.playlistId}|${channel.url}"

internal fun tvPlaybackReturnRow(channels: List<EnrichedChannel>, watched: Channel): Int {
    val exactRow = channels.indexOfFirst { (channel) ->
        channel.url == watched.url && (watched.playlistId.isBlank() || channel.playlistId == watched.playlistId)
    }
    if (exactRow >= 0) return exactRow

    val stableId = stableChannelId(watched)
    return channels.indices.singleOrNull { stableChannelId(channels[it].channel) == stableId } ?: -1
}

internal fun tvChannelMatchesQuality(channel: Channel, filter: ChannelsFilterType): Boolean {
    if (filter == ChannelsFilterType.ALL) return true
    if (filter == ChannelsFilterType.FAVORITES) return channel.isFavorite
    val quality = tvChannelPresentation(channel).quality
        ?: providerQuality.find(channel.groupTitle.orEmpty())?.groupValues?.get(1)?.uppercase(Locale.ROOT)
    return when (filter) {
        ChannelsFilterType.UHD -> quality in setOf("4K", "8K", "UHD", "2160P")
        ChannelsFilterType.FHD -> quality in setOf("FHD", "1080P")
        ChannelsFilterType.HD -> quality in setOf("HD", "720P")
        else -> true
    }
}

internal fun tvBrowseChannels(
    channels: List<EnrichedChannel>,
    eventFilter: TvChannelEventFilter = TvChannelEventFilter.ACTIVE,
    quality: ChannelsFilterType = ChannelsFilterType.ALL,
    country: String? = null,
    categoryCountry: String? = null,
    sort: TvChannelBrowseSort = TvChannelBrowseSort.RECOMMENDED,
    preserveOrder: Boolean = false,
): List<EnrichedChannel> {
    // Default ordering only needs the provider's event prefix. Avoid parsing
    // thousands of quality labels and building titles before the first paint.
    val entries = channels.asSequence().mapNotNull { entry ->
        val channel = entry.channel
        val decoded = DisplayTextDecoder.decode(channel.name)
        if (!playableChannel(channel, decoded) || !tvChannelMatchesQuality(channel, quality) ||
            (country != null && !tvChannelMatchesCountry(channel, country, categoryCountry))) return@mapNotNull null
        val prefix = decoded.trimStart { it.isWhitespace() || it == '|' }.substringBefore('|').trimEnd()
        val status = eventStatus(prefix)
        val finished = status == TvChannelEventStatus.FINISHED
        if ((eventFilter == TvChannelEventFilter.ACTIVE && finished) ||
            (eventFilter == TvChannelEventFilter.FINISHED && !finished)) return@mapNotNull null
        val info = if (sort == TvChannelBrowseSort.NAME || (!preserveOrder && status == TvChannelEventStatus.UPCOMING))
            tvChannelPresentation(channel)
        else TvChannelPresentation(decoded, status = status)
        entry to info
    }.distinctBy { (entry, _) -> tvChannelBrowseKey(entry.channel) }.toList()
    val sorted = when {
        sort == TvChannelBrowseSort.NAME -> entries.sortedBy { it.second.title.lowercase(Locale.ROOT) }
        preserveOrder -> entries
        else -> entries.sortedWith(compareBy<Pair<EnrichedChannel, TvChannelPresentation>> {
            when (it.second.status) {
                TvChannelEventStatus.LIVE -> 0
                TvChannelEventStatus.CHANNEL -> 1
                TvChannelEventStatus.UPCOMING -> 2
                TvChannelEventStatus.FINISHED -> 3
            }
        }.thenBy { if (it.second.status == TvChannelEventStatus.UPCOMING) it.second.startMs ?: Long.MAX_VALUE else 0L })
    }
    return sorted.map { it.first }
}

internal fun tvProgrammeNeedsDetails(programme: EpgProgramme?, nowMs: Long): Boolean =
    programme != null && (programme.startTime > nowMs || programme.endTime <= nowMs)

internal fun tvGuideDayStart(nowMs: Long, dayOffset: Int, hour: Int = 18): Long =
    Calendar.getInstance().apply {
        timeInMillis = nowMs
        add(Calendar.DATE, dayOffset)
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

internal fun tvGuideTonightStart(nowMs: Long): Long =
    tvGuideDayStart(nowMs, if (Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY) >= 22) 1 else 0, 20)
