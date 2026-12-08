package com.torve.presentation.detail

import com.torve.data.addon.ParsedStream
import com.torve.domain.player.MediaIdentityFactory

data class PairedPlaybackSourceSelection(val key: String, val season: Int?, val episode: Int?)

/** A TV resolves the source using its own providers. The handoff carries no playback URL. */
object PairedPlaybackSource {
    private const val PREFIX = "source-v1"
    private val keyFormat = Regex("[a-f0-9]{16}")
    private val imdbIdFormat = Regex("tt[0-9]{1,20}")

    fun acceptsContentId(value: String): Boolean =
        value.toIntOrNull()?.let { it > 0 } == true || imdbIdFormat.matches(value)

    fun key(stream: ParsedStream): String {
        val release = stream.infoHash?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
            ?.let { "$it:${stream.fileIdx ?: -1}" }
            ?: listOf(stream.title, stream.quality, stream.size.orEmpty()).joinToString("\n") { it.trim().lowercase() }
        return MediaIdentityFactory.stableHash("${stream.addonName.trim().lowercase()}\n$release")
    }

    fun encode(stream: ParsedStream, mediaType: String, season: Int?, episode: Int?): String? = when {
        mediaType == "movie" -> "$PREFIX:${key(stream)}:-1:-1"
        mediaType == "tv" && season != null && season >= 0 && episode != null && episode > 0 ->
            "$PREFIX:${key(stream)}:$season:$episode"
        else -> null
    }

    fun decode(value: String, mediaType: String?): PairedPlaybackSourceSelection? {
        val parts = value.split(':', limit = 5)
        if (parts.size != 4 || parts[0] != PREFIX || !keyFormat.matches(parts[1])) return null
        val season = parts[2].toIntOrNull() ?: return null
        val episode = parts[3].toIntOrNull() ?: return null
        return when {
            mediaType == "movie" && season == -1 && episode == -1 -> PairedPlaybackSourceSelection(parts[1], null, null)
            mediaType == "tv" && season >= 0 && episode > 0 -> PairedPlaybackSourceSelection(parts[1], season, episode)
            else -> null
        }
    }
}
