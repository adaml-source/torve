package com.torve.domain.model

/** Type-scoped aliases keep a movie and show with the same numeric ID independent. */
fun MediaItem.continueWatchingIdentityKeys(): Set<String> = buildSet {
    add("${type.name}:$id")
    (tmdbId ?: id.extractTmdbIdOrNull())?.let { add("${type.name}:$it"); add("${type.name}:tmdb:$it") }
    (imdbId ?: id.extractImdbIdOrNull())?.let { add("${type.name}:$it"); add("${type.name}:imdb:$it") }
}

fun MediaItem.isHiddenFromContinueWatching(hiddenKeys: Set<String>): Boolean =
    continueWatchingIdentityKeys().any(hiddenKeys::contains)
