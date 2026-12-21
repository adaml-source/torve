package com.torve.data.replays

import com.torve.domain.model.Download
import com.torve.domain.model.MediaType
import io.ktor.http.Url

/** Queue a source reference only. Signed URLs and request headers expire and stay out of the database. */
object ReplayDownloads {
    private const val PREFIX = "replay-download:"

    fun isReplay(download: Download) = download.mediaId.startsWith("web-replay:") && download.streamUrl.startsWith(PREFIX)

    fun plan(owner: String, event: ReplayEvent, option: ReplaySourceOption): Download {
        val game = option.gameTitle?.trim()?.takeIf { it.isNotEmpty() }
        val mediaId = event.id + (game?.let { ":" + WebReplayUrls.identity(it) } ?: "")
        return Download(
            id = PREFIX + WebReplayUrls.identity("$owner|$mediaId"),
            mediaId = mediaId,
            mediaType = MediaType.MOVIE,
            title = if (game == null || event.title == game) event.title else "$game · ${event.title}",
            posterUrl = event.artwork,
            streamUrl = PREFIX + WebReplayUrls.identity(option.id) + ":" + fingerprint(option),
        )
    }

    private fun fingerprint(option: ReplaySourceOption) = WebReplayUrls.identity(
        listOf(option.gameTitle.orEmpty(), option.title, option.url.substringBefore('?').substringBefore('#')).joinToString("|")
    )

    internal fun match(download: Download, options: List<ReplaySourceOption>): ReplaySourceOption? {
        if (!isReplay(download)) return null
        val reference = download.streamUrl.removePrefix(PREFIX)
        // A rotating query signature is safe to refresh only for an unambiguous source of the same game.
        return options.firstOrNull { WebReplayUrls.identity(it.id) == reference.substringBefore(':') }
            ?: options.singleOrNull { fingerprint(it) == reference.substringAfter(':') }
    }

    fun supports(stream: ResolvedReplay, allowHls: Boolean): Boolean {
        if (WebReplayUrls.normalize(stream.url) == null) return false
        // Some hosts supply a signed, extensionless media endpoint in player metadata.
        // The native transfer must still check the response before keeping the file.
        return when (Url(stream.url).encodedPath.substringAfterLast('/').substringAfterLast('.', "").lowercase()) {
            "", "mp4", "m4v", "mov", "mkv", "webm", "ts" -> true
            "m3u8" -> allowHls
            else -> false
        }
    }
}
