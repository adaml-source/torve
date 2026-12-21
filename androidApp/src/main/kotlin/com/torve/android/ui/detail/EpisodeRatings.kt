package com.torve.android.ui.detail

import androidx.compose.runtime.*
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.mdblist.RatingsEnricher
import com.torve.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koin.compose.koinInject

/** Share results across recycled cards only within this profile, show and season. */
@Composable
internal fun rememberEpisodeRatingsLoader(
    show: MediaItem,
    season: Int,
    owner: String?,
    prefs: RatingDisplayPrefs,
): (suspend (Int) -> MediaRatings?)? {
    if (show.type != MediaType.SERIES || show.isStubDetail || show.isContentPlaceholder ||
        !prefs.showRatingsOnDetailPage || prefs.maxRatingsOnCard <= 0 ||
        prefs.enabledProviders.none { it == RatingSource.IMDB || it == RatingSource.ROTTEN_TOMATOES }) return null
    val imdb = show.imdbId?.extractImdbIdOrNull() ?: show.id.extractImdbIdOrNull() ?: return null
    val resolver: RatingsEnricher = koinInject()
    val ids: UserIdProvider = koinInject()
    return remember(owner, imdb, season, resolver, ids) {
        val saved = mutableMapOf<Int, MediaRatings>()
        val slots = Semaphore(2)
        val load: suspend (Int) -> MediaRatings? = { number ->
            saved[number] ?: slots.withPermit {
                ids.withPersonalDataScope {
                    if (owner == ids.currentDataUserIdOrNull()) resolver.episodeRatings(imdb, season, number) else null
                }?.also { saved[number] = it }
            }
        }
        load
    }
}

@Composable
internal fun rememberEpisodeRatings(episode: Episode, visible: Boolean,
    load: (suspend (Int) -> MediaRatings?)?): MediaRatings? {
    var scores by remember(load, episode.episodeNumber) { mutableStateOf<MediaRatings?>(null) }
    LaunchedEffect(load, episode.episodeNumber, visible) {
        if (!visible || load == null || scores != null) return@LaunchedEffect
        delay(400)
        try {
            val result = load(episode.episodeNumber)
            ensureActive()
            scores = result
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Keep this episode's own TMDB rating. */ }
    }
    return scores.withFallbackTmdbScore(episode.rating)
}

internal fun RatingDisplayPrefs.forEpisode(ratings: MediaRatings): RatingDisplayPrefs =
    forAvailableCardRatings(ratings).let { it.copy(maxRatingsOnCard = it.enabledProviders.size.coerceAtMost(2)) }
