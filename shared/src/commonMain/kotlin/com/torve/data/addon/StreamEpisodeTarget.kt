package com.torve.data.addon

import com.torve.domain.model.StartupConfidenceReasonCode
import io.ktor.http.decodeURLPart

data class StreamEpisodeTarget(val season: Int, val episode: Int) {
    internal fun matchesFile(path: String?): Boolean? {
        val filename = path?.substringAfterLast('/')?.substringAfterLast('\\')
        // A multi-episode file can include the requested episode even if the first tag differs.
        val multi = multiEpisode.find(filename.orEmpty())
        if (multi != null) {
            return multi.groupValues[1].toInt() == season &&
                episodeTag.findAll(multi.groupValues[2]).any { it.groupValues[1].toInt() == episode }
        }
        val fileSeason = parseSeasonNumber(filename)
        val fileEpisode = parseEpisodeNumber(filename)
        if (fileSeason != null && fileSeason != season || fileEpisode != null && fileEpisode != episode) return false
        if (fileSeason == null || fileEpisode == null) return null
        return true
    }

    // A provider can omit the filename or attach a signed query to a plain media
    // path. Routing tokens, hostnames and query parameters are not episode labels.
    internal fun matchesSource(stream: ParsedStream): Boolean? {
        val leaf = stream.directUrl?.substringBefore('#')?.substringBefore('?')
            ?.substringAfter("://")?.takeIf { '/' in it }?.substringAfterLast('/')
            ?.let { runCatching { it.decodeURLPart() }.getOrNull() }
        val pathMatch = leaf?.takeIf { mediaFilename.containsMatchIn(it) }?.let(::matchesFile)
        val fileMatch = matchesFile(stream.fileName)
        if (fileMatch == false || pathMatch == false) return false
        return fileMatch ?: pathMatch ?: matchesFile(stream.title)
    }

    internal fun allowsAutomaticSelection(stream: ParsedStream): Boolean {
        matchesSource(stream)?.let { return it }
        if ((stream.fileIdx ?: -1) >= 0) return true
        if (stream.isSeasonPack()) return false
        // Raw torrents still undergo inventory selection. A direct URL has no such
        // verification step, so an unidentified file belongs in the manual picker.
        return stream.directUrl == null ||
            StartupConfidenceReasonCode.EXACT_EPISODE_MATCH in stream.accelerationConfidenceReasons
    }

    private companion object {
        val multiEpisode = Regex("""(?i)(?:^|[^a-z0-9])S(\d{1,2})(E\d{1,3}(?:[ ._-]*E\d{1,3})+)(?:$|[^a-z0-9])""")
        val mediaFilename = Regex("""(?i)\.(?:mkv|mp4|m4v|avi|webm|mov|ts|m2ts|m3u8|mpd|mpg|mpeg)$""")
        val episodeTag = Regex("""(?i)E(\d{1,3})""")
    }

    internal fun requireCompatibleFile(path: String?) {
        if (matchesFile(path) == false) throw unavailable()
    }

    internal fun unavailable() = IllegalStateException(
        "This source could not identify season $season, episode $episode. Try another source.",
    )
}
