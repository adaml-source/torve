package com.torve.android.tv.components

import androidx.compose.runtime.*
import com.torve.data.mdblist.RatingsEnricher
import com.torve.domain.model.MediaItem
import com.torve.domain.model.hasExternalRatingLookupIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

internal fun tvVisiblePosterRatingTargets(
    items: List<MediaItem>, visibleKeys: List<String>, attemptedAt: Map<String, Long>, now: Long,
    keyForItem: (MediaItem) -> String,
): List<MediaItem> {
    val visible = visibleKeys.toSet()
    return items.filter { item ->
        val key = keyForItem(item)
        key in visible && item.hasExternalRatingLookupIdentity() &&
            item.ratings?.imdbScore?.let { it.isFinite() && it > 0f && it <= 10f } != true &&
            attemptedAt[key]?.let { now - it < 60_000L } != true
    }.distinctBy(keyForItem)
}

/** A settled viewport gets primary scores independently of slower full-provider sweeps. */
@Composable
internal fun TvVisiblePosterRatingsEffect(
    items: List<MediaItem>, visibleKeys: List<String>, scopeKey: Any?,
    keyForItem: (MediaItem) -> String, onEnriched: (List<MediaItem>) -> Unit,
    load: (suspend (List<MediaItem>) -> List<MediaItem>)? = null,
) {
    val ratings: RatingsEnricher = koinInject()
    val currentItems by rememberUpdatedState(items)
    val currentKey by rememberUpdatedState(keyForItem)
    val updated by rememberUpdatedState(onEnriched)
    val loader by rememberUpdatedState(load)
    val attempts = remember(scopeKey) { mutableMapOf<String, Long>() }
    // A source may resolve its external identity after the poster is already
    // visible. Start its lookup without replacing that poster's stable node.
    val eligibleKeys = items.filter { keyForItem(it) in visibleKeys && it.hasExternalRatingLookupIdentity() }.map(keyForItem)
    LaunchedEffect(scopeKey, visibleKeys, eligibleKeys) {
        delay(300)
        val candidates = tvVisiblePosterRatingTargets(currentItems, visibleKeys, attempts, System.currentTimeMillis(), currentKey)
        for (batch in candidates.chunked(4)) {
            try {
                updated(loader?.invoke(batch) ?: ratings.enrichVisibleImdbList(batch))
                batch.forEach { attempts[currentKey(it)] = System.currentTimeMillis() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { batch.forEach { attempts[currentKey(it)] = System.currentTimeMillis() } }
        }
    }
}
