package com.torve.domain.model

/** Type-scoped aliases keep a movie and show with the same numeric ID independent. */
fun MediaItem.continueWatchingIdentityKeys(): Set<String> = buildSet {
    add("${type.name}:$id")
    (tmdbId ?: id.extractTmdbIdOrNull())?.let { add("${type.name}:$it"); add("${type.name}:tmdb:$it") }
    (imdbId ?: id.extractImdbIdOrNull())?.let { add("${type.name}:$it"); add("${type.name}:imdb:$it") }
}

fun MediaItem.isHiddenFromContinueWatching(hiddenKeys: Set<String>): Boolean =
    continueWatchingIdentityKeys().any(hiddenKeys::contains)

/** Metadata can link an IMDb bookmark to a TMDB schedule after the removal was saved. */
fun expandContinueWatchingHiddenKeys(hiddenKeys: Set<String>, knownItems: List<MediaItem>): Set<String> {
    if (hiddenKeys.isEmpty()) return hiddenKeys
    val expanded = hiddenKeys.toMutableSet()
    val aliases = knownItems.map { it.continueWatchingIdentityKeys() }
    do {
        var changed = false
        aliases.forEach { keys ->
            if (keys.any(expanded::contains) && expanded.addAll(keys)) changed = true
        }
    } while (changed)
    return expanded
}
