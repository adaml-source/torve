package com.torve.data.integrations

import com.torve.domain.model.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

data class LibraryServer(val url: String, val name: String)

data class LibraryServerAvailability(val playableKeys: Set<String>, val complete: Boolean) {
    fun contains(key: String): Boolean? = if (key in playableKeys) true else false.takeIf { complete }
    val titleAvailable: Boolean? get() = if (playableKeys.isNotEmpty()) true else false.takeIf { complete }
}

class LibraryServerPlayback internal constructor(
    val server: LibraryServer,
    val url: String,
    val headers: Map<String, String>,
    val provider: String,
)

internal fun libraryServerName(url: String, name: String) =
    name.trim().take(80).ifBlank { url.substringAfter("://") }

internal suspend fun <Server, Result> List<Server>.checkLibraryServers(
    check: suspend (Server) -> Result?,
): List<Result?> = coroutineScope {
    map { server ->
        async {
            try {
                withTimeoutOrNull(8_000L) { check(server) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }.awaitAll()
}

private val imdbPattern = Regex("tt[0-9]+")

internal fun MediaItem.libraryImdbId(): String? = (imdbId ?: id).takeIf(imdbPattern::matches)

internal fun MediaItem.canCheckPersonalLibrary() = !isContentPlaceholder && !isStubDetail && catalogueNotice == null &&
    ((tmdbId ?: 0) > 0 || libraryImdbId() != null)
