package com.torve.domain.model

private val episodeMarker = Regex(
    """(?i)(?<![\p{L}\p{N}])(?:s(?:eason)?[ ._-]*(\d{1,3})[ ._-]*e(?:p(?:isode)?)?[ ._-]*(\d{1,4})|(\d{1,3})x(\d{1,4}))(?!\d)""",
)
private val titleSeparators = Regex("""[\s._]+""")

data class M3uVodEpisode(val show: String, val season: Int, val number: Int, val title: String) {
    val showKey: String get() = show.replace(titleSeparators, " ").lowercase()
    val label: String get() = "S${season}E$number" + title.takeIf(String::isNotEmpty)?.let { " - $it" }.orEmpty()
}

fun m3uVodEpisode(name: String, tvgName: String? = null): M3uVodEpisode? =
    sequenceOf(name, tvgName).filterNotNull().firstNotNullOfOrNull { value ->
        val match = episodeMarker.find(value) ?: return@firstNotNullOfOrNull null
        val show = value.substring(0, match.range.first).trim(' ', '-', '.', '_', ':', '|', '(', '[')
        val season = (match.groups[1] ?: match.groups[3])?.value?.toIntOrNull()
        val number = (match.groups[2] ?: match.groups[4])?.value?.toIntOrNull()
        if (show.isEmpty() || season == null || number == null) return@firstNotNullOfOrNull null
        val title = value.substring(match.range.last + 1).trim(' ', '-', '.', '_', ':', '|', ')', ']')
        M3uVodEpisode(show, season, number, title)
    }

/** The URL in an M3U episode entry is already the playback source. */
internal fun Channel.asM3uVodEpisode(episode: M3uVodEpisode?): Channel = copy(
    contentType = ChannelContentType.VOD_SERIES,
    tvgName = episode?.label ?: tvgName ?: name,
    kodiProps = kodiProps + buildMap {
        put("vod_episode_id", episode?.let { "m3u:${it.season}:${it.number}" }
            ?: "m3u:${url.substringBefore('?').hashCode().toUInt().toString(16)}")
        episode?.let {
            put("vod_season_number", it.season.toString())
            put("vod_episode_number", it.number.toString())
        }
    },
)
