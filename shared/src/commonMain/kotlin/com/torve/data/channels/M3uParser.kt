package com.torve.data.channels

import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelContentType
import com.torve.domain.model.M3uPlaylist
import com.torve.domain.model.m3uVodEpisode
import com.torve.domain.model.stableChannelId
import com.torve.domain.model.markLiteralM3uRoute

internal class PlaylistImportException(val tooLarge: Boolean = false) : IllegalArgumentException(
    if (tooLarge) "Playlist exceeds import limits" else "Invalid or incomplete playlist",
)

private const val TOO_LARGE = "Playlist exceeds import limits"
internal fun M3uPlaylist.requireValidSnapshot(): M3uPlaylist {
    if (error != null || channels.isEmpty()) throw PlaylistImportException(error == TOO_LARGE)
    return this
}

class M3uParser {

    companion object {
        private const val MAX_CHANNELS = 50_000
        private val attribute = Regex("""(?:^|\s)([\w-]+)="([^"]*)"""")
        private const val MAX_LINES = 50_000
        private const val UTF8_BOM = "﻿"
    }

    fun parse(content: String, playlistId: String = ""): M3uPlaylist {
        fun rejected(reason: String) = M3uPlaylist(channels = emptyList(), error = reason)

        // Count before allocating a list of lines, including blank lines and comments.
        val normalized = content.removePrefix(UTF8_BOM)
        if (normalized.lineSequence().take(MAX_LINES + 1).count() > MAX_LINES) return rejected(TOO_LARGE)
        val lines = normalized.lineSequence().map { it.trim() }.dropWhile { it.isEmpty() }.iterator()
        val header = if (lines.hasNext()) lines.next() else ""
        if (header != "#EXTM3U" && !header.startsWith("#EXTM3U ") && !header.startsWith("#EXTM3U\t")) {
            return rejected("Missing M3U header")
        }
        val headerAttributes = parseAttributes(header)
        val defaultShift = headerAttributes["tvg-shift"]?.toIntOrNull()
        val channels = linkedMapOf<String, Channel>()
        var pending: ChannelBuilder? = null
        var skippedEntries = 0
        var invalidTail = false
        while (lines.hasNext()) {
            val line = lines.next()
            if (line.startsWith("#EXT-X-TARGETDURATION:") || line.startsWith("#EXT-X-STREAM-INF:")) {
                return rejected("Expected a channel list instead of a media manifest")
            }
            if (line.startsWith("#EXTINF:")) {
                if (pending != null) skippedEntries++
                pending = parseExtInf(line, playlistId)
                continue
            }
            val builder = pending ?: continue
            when {
                line.startsWith("#EXTVLCOPT:") -> builder.vlcOptions.add(line.removePrefix("#EXTVLCOPT:"))
                line.startsWith("#KODIPROP:") -> {
                    val parts = line.removePrefix("#KODIPROP:").split("=", limit = 2)
                    if (parts.size == 2) builder.kodiProps[parts[0]] = parts[1]
                }
                line.isBlank() || line.startsWith("#") -> continue
                else -> {
                    pending = null
                    invalidTail = builder.name.isBlank() || !streamUrl.matches(line)
                    if (invalidTail) {
                        skippedEntries++
                        continue
                    }
                    markLiteralM3uRoute(line, builder.kodiProps)
                    builder.url = line
                    builder.tvgShift = builder.tvgShift ?: defaultShift
                    val channel = builder.build()
                    channels[stableChannelId(channel)] = channel
                    if (channels.size > MAX_CHANNELS) return rejected(TOO_LARGE)
                }
            }
        }
        // A missing final locator can be a truncated transfer. Never publish its prefix.
        if (pending != null || invalidTail || channels.isEmpty()) return rejected("Incomplete or empty M3U playlist")
        return M3uPlaylist(
            epgUrl = headerAttributes["url-tvg"] ?: headerAttributes["x-tvg-url"],
            refreshSeconds = headerAttributes["refresh"]?.toIntOrNull(),
            channels = channels.values.toList(),
            skippedEntries = skippedEntries,
        )
    }

    private val streamUrl = Regex("""(?:https?|rtmps?|rtsp|udp|rtp|srt|mms)://[^\s/?#]+.*""", RegexOption.IGNORE_CASE)

    private fun parseAttributes(text: String): Map<String, String> {
        val attributes = mutableMapOf<String, String>()
        for (match in attribute.findAll(text)) {
            val key = match.groupValues[1]
            if (key !in attributes) attributes[key] = match.groupValues[2]
        }
        return attributes
    }

    private fun parseExtInf(line: String, playlistId: String): ChannelBuilder {
        val builder = ChannelBuilder(playlistId)
        val afterPrefix = line.removePrefix("#EXTINF:")

        builder.duration = afterPrefix.takeWhile { it != ' ' && it != ',' }.toIntOrNull() ?: -1

        // Only the first comma outside a quoted attribute separates the title.
        var quote: Char? = null
        var commaIdx = -1
        for ((i, c) in afterPrefix.withIndex()) {
            if (quote != null) {
                if (c == quote) quote = null
            } else if ((c == '"' || c == '\'') && i > 0 && afterPrefix[i - 1] == '=') {
                quote = c
            } else if (c == ',') {
                commaIdx = i
                break
            }
        }
        // Preserve the best-effort fallback for a feed with an unterminated quote.
        if (commaIdx < 0 && quote != null) commaIdx = afterPrefix.lastIndexOf(',')
        if (commaIdx > 0) {
            builder.name = afterPrefix.substring(commaIdx + 1).trim()
            val attributes = parseAttributes(afterPrefix.substring(0, commaIdx))

            builder.tvgId = attributes["tvg-id"]
            builder.tvgName = attributes["tvg-name"]
            builder.tvgLogo = attributes["tvg-logo"]
            builder.groupTitle = attributes["group-title"]
            builder.tvgLanguage = attributes["tvg-language"]
            builder.tvgCountry = attributes["tvg-country"]
            builder.tvgShift = attributes["tvg-shift"]?.toIntOrNull()
            builder.channelNumber = attributes["channel-number"]?.toIntOrNull()
            builder.catchupType = attributes["catchup"]
            builder.catchupDays = attributes["catchup-days"]?.toIntOrNull()
            builder.catchupSource = attributes["catchup-source"]
            builder.userAgent = attributes["user-agent"]
        }
        return builder
    }
}

private class ChannelBuilder(val playlistId: String) {
    var name = ""
    var url = ""
    var tvgId: String? = null
    var tvgName: String? = null
    var tvgLogo: String? = null
    var groupTitle: String? = null
    var tvgLanguage: String? = null
    var tvgCountry: String? = null
    var tvgShift: Int? = null
    var channelNumber: Int? = null
    var duration = -1
    var catchupType: String? = null
    var catchupDays: Int? = null
    var catchupSource: String? = null
    var userAgent: String? = null
    val vlcOptions = mutableListOf<String>()
    val kodiProps = mutableMapOf<String, String>()

    fun build() = Channel(
        name = name,
        url = url,
        tvgId = tvgId,
        tvgName = tvgName,
        tvgLogo = tvgLogo,
        groupTitle = groupTitle,
        tvgLanguage = tvgLanguage,
        tvgCountry = tvgCountry,
        tvgShift = tvgShift,
        channelNumber = channelNumber,
        duration = duration,
        catchupType = catchupType,
        catchupDays = catchupDays,
        catchupSource = catchupSource,
        userAgent = userAgent,
        vlcOptions = vlcOptions.toList(),
        kodiProps = kodiProps.toMap(),
        playlistId = playlistId,
        contentType = inferContentType(url, groupTitle),
    )

    private fun inferContentType(url: String, groupTitle: String?): ChannelContentType {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.contains("/movie/") || path.contains("/vod/movies") -> ChannelContentType.VOD_MOVIE
            path.contains("/series/") || path.contains("/vod/series") -> ChannelContentType.VOD_SERIES
            path.endsWith(".mkv") || path.endsWith(".mp4") || path.endsWith(".avi") ||
                path.endsWith(".m4v") || path.endsWith(".mov") || path.endsWith(".wmv") ||
                path.endsWith(".webm") || groupTitle?.startsWith("VOD:", ignoreCase = true) == true ->
                if (m3uVodEpisode(name, tvgName) != null) ChannelContentType.VOD_SERIES else ChannelContentType.VOD_MOVIE
            else -> ChannelContentType.UNKNOWN
        }
    }
}
