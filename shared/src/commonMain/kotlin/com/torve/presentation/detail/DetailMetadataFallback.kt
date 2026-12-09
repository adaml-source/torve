package com.torve.presentation.detail

import com.torve.domain.model.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun loadDetailWithExtensionFallback(
    seed: MediaItem,
    loadNative: suspend () -> MediaItem,
    loadFromExtensions: (suspend (MediaItem) -> MediaItem)? = null,
): MediaItem = try {
    loadNative()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (nativeFailure: Exception) {
    if (loadFromExtensions == null) throw nativeFailure
    val candidate = try {
        withTimeoutOrNull(12_000) { loadFromExtensions(seed) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    candidate?.takeIf {
        it != seed && it.id == seed.id && it.tmdbId == seed.tmdbId && it.type == seed.type &&
            it.title.isNotBlank() && !it.metadataSourceKey.isNullOrBlank()
    } ?: throw nativeFailure
}
