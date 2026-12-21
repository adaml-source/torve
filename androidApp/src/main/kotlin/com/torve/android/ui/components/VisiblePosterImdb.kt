package com.torve.android.ui.components

import androidx.compose.runtime.*
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.mdblist.RatingsEnricher
import com.torve.domain.model.MediaItem
import com.torve.domain.model.RatingSource
import com.torve.domain.model.extractImdbIdOrNull
import com.torve.domain.model.hasValueFor
import com.torve.domain.model.withSelectedImdbRating
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koin.compose.koinInject

// Only Home opts shared mobile cards in. Search already owns its viewport requests.
internal val LocalHomePosterImdb = staticCompositionLocalOf<VisiblePosterImdb?> { null }

@Composable
internal fun rememberVisiblePosterImdb(owner: String?): VisiblePosterImdb {
    val ratings: RatingsEnricher = koinInject()
    val ids: UserIdProvider = koinInject()
    return remember(owner, ratings, ids) {
        VisiblePosterImdb { item ->
            ids.withPersonalDataScope {
                if (owner != ids.currentDataUserIdOrNull()) null
                else ratings.enrichVisibleImdbList(listOf(item)).singleOrNull()
            }
        }
    }
}

/** Leave room for focused titles and playback. The shared resolver checks its persistent cache
 * again after acquiring a slot, so a late batch response can satisfy this request offline. */
internal class VisiblePosterImdb(private val resolve: suspend (MediaItem) -> MediaItem?) {
    private val slots = Semaphore(3)

    suspend fun load(item: MediaItem): MediaItem? {
        if (!item.needsPosterImdb()) return null
        // A server or Trakt id ending in digits isn't a TMDB id.
        val tmdb = (item.tmdbId ?: item.id.removePrefix("tmdb:").toIntOrNull())?.takeIf { it > 0 }
        val imdb = item.imdbId?.extractImdbIdOrNull() ?: item.id.extractImdbIdOrNull()
        if (tmdb == null && imdb == null) return null
        val request = if (tmdb != null) item.copy(tmdbId = tmdb) else item.copy(id = imdb!!, imdbId = imdb)
        val result = try {
            slots.withPermit { withTimeoutOrNull(10_000) { resolve(request) } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return null
        currentCoroutineContext().ensureActive()
        return item.withSelectedImdbRating(result).takeIf { it.ratings?.hasValueFor(RatingSource.IMDB) == true }
    }
}

private fun MediaItem.needsPosterImdb() =
    ratings?.hasValueFor(RatingSource.IMDB) != true && catalogueNotice == null && !isContentPlaceholder &&
        !id.startsWith("person:") && !id.startsWith("web-replay") && familySourceKey != "web-replays"

/** Key work to the lazy card itself. Moving focus or receiving artwork on another card should
 * never cancel a visible title's lookup. Leaving composition cancels queued and running work. */
@Composable
internal fun rememberRatedPoster(item: MediaItem, loader: VisiblePosterImdb?,
    onResolved: (MediaItem) -> Unit = {}): MediaItem {
    if (loader == null || !item.needsPosterImdb()) return item
    val latest by rememberUpdatedState(item)
    val publish by rememberUpdatedState(onResolved)
    var match by remember(loader, item.type, item.id, item.tmdbId, item.imdbId) { mutableStateOf<MediaItem?>(null) }
    LaunchedEffect(loader, item.type, item.id, item.tmdbId, item.imdbId) {
        // Give the normal batched ratings and cache hydration first chance.
        delay(1_100)
        val result = loader.load(latest) ?: return@LaunchedEffect
        match = result
        publish(result)
    }
    return item.withSelectedImdbRating(match)
}
