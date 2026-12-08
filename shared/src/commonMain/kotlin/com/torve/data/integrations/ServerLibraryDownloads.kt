package com.torve.data.integrations

import com.torve.domain.model.Download
import com.torve.domain.model.DownloadStatus
import com.torve.domain.model.MediaType
import com.torve.domain.player.MediaIdentityFactory
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A durable source identity. Credentials are resolved only when a transfer starts. */
@Serializable
internal data class ServerDownloadReference(val provider: String, val server: String, val item: String) {
    fun encode(): String = PREFIX + Json.encodeToString(serializer(), this).encodeToByteArray()
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    companion object {
        const val PREFIX = "torve-server-download:"
        fun decode(value: String): ServerDownloadReference {
            require(value.startsWith(PREFIX) && value.length <= 32768)
            val hex = value.removePrefix(PREFIX)
            require(hex.length % 2 == 0)
            val result = Json.decodeFromString(serializer(), hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray().decodeToString())
            require(result.provider in setOf("plex", "jellyfin", "emby"))
            val server = Url(result.server)
            require(server.protocol.name in setOf("http", "https") && server.user == null && server.password == null && server.parameters.isEmpty())
            require(result.item.isNotBlank())
            return result
        }
    }
}

data class ServerDownloadPlan(val title: String, val downloads: List<Download>, val poster: ServerLibraryArtwork?) {
    /** Failed transfers can be retried; completed, active and paused transfers are preserved. */
    fun missing(existing: List<Download>): List<Download> {
        val saved = existing.filter { it.status != DownloadStatus.FAILED }.map { it.id }.toSet()
        return downloads.filter { it.id !in saved }
    }
}

data class ServerDownloadSize(val knownBytes: Long, val unknownFiles: Int) {
    val totalBytes: Long? get() = knownBytes.takeIf { unknownFiles == 0 }
}

object ServerDownloads {
    fun size(downloads: List<Download>): ServerDownloadSize {
        var known = 0L
        var unknown = 0
        downloads.forEach { download ->
            val bytes = download.fileSizeBytes?.takeIf { it > 0 }
            if (bytes == null || bytes > Long.MAX_VALUE - known) unknown++ else known += bytes
        }
        return ServerDownloadSize(known, unknown)
    }
    fun isReference(value: String) = value.startsWith(ServerDownloadReference.PREFIX)
    fun mediaId(provider: String, server: String, entry: ServerLibraryEntry): String =
        "server:${ServerLibraryConnection(provider, server, "").key}:${entry.showEntry()?.id ?: entry.id}"

    internal suspend fun plan(browser: ServerLibraryBrowser, provider: String, server: String,
        target: ServerLibraryEntry, root: ServerLibraryEntry): ServerDownloadPlan {
        require(target.type in setOf("movie", "episode", "season", "show"))
        suspend fun children(parent: ServerLibraryEntry): List<ServerLibraryEntry> {
            val entries = mutableListOf<ServerLibraryEntry>()
            var offset = 0
            val visited = mutableSetOf<Int>()
            while (true) {
                check(visited.add(offset)) { "The server returned an invalid download page. Try again." }
                val page = browser.page(provider, server, null, parent.id, offset, ServerLibraryQuery())
                    ?: error("The server connection changed. Reopen the title and try again.")
                entries += page.entries.map { it.withParent(parent) }
                val next = page.nextOffset ?: break
                check(next > offset) { "The server returned an invalid download page. Try again." }
                offset = next
            }
            return entries.distinctBy { it.id }
        }
        val entries = when (target.type) {
            "show" -> children(root).filter { it.type == "season" }.sortedBy { it.index ?: 0 }
                .flatMap { children(it).filter { child -> child.type == "episode" } }
            "season" -> children(target.withNavigationFrom(target.copy(showId = root.id, showTitle = root.title)))
                .filter { it.type == "episode" }
            else -> listOf(target)
        }.distinctBy { it.id }.sortedWith(compareBy({ it.seasonNumber ?: 0 }, { it.index ?: 0 }))
        val group = mediaId(provider, server, root)
        val downloads = entries.map { entry ->
            val reference = ServerDownloadReference(provider, server, entry.id).encode()
            Download(id = "server-${MediaIdentityFactory.stableHash(reference)}", mediaId = group,
                mediaType = if (target.type == "movie") MediaType.MOVIE else MediaType.SERIES,
                title = root.title, streamUrl = reference, fileSizeBytes = entry.fileSizeBytes?.takeIf { it > 0 }, seasonNumber = entry.seasonNumber,
                episodeNumber = entry.index.takeIf { entry.type == "episode" }, bulkGroupId = group)
        }
        return ServerDownloadPlan(root.title, downloads, root.poster)
    }
}

/** Swift cannot call Kotlin data-class copy with default arguments. */
object ServerDownloadCopies {
    fun withPoster(download: Download, poster: String?) = download.copy(posterUrl = poster ?: download.posterUrl)
}
