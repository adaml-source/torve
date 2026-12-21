package com.torve.android.tv.screens

import com.torve.domain.model.MediaItem

internal fun distinguishTracks(labels: List<String>): List<String> {
    val counts = labels.groupingBy { it }.eachCount()
    val seen = mutableMapOf<String, Int>()
    return labels.map { title ->
        if (counts[title] == 1) title else {
            val position = (seen[title] ?: 0) + 1
            seen[title] = position
            "$title · $position"
        }
    }
}

private val qualityPart = Regex("(?i)^(?:[0-9]{3,4}[pi]|[248]k|uhd|fhd|hd|sd|dolby vision.*|hdr.*|hlg|dv)$")
private val bitratePart = Regex("(?i)^([0-9]+) kbps$")

internal fun detailVersion(label: String): Pair<String, String> {
    val parts = label.split("·").map { it.trim() }.filter { it.isNotBlank() }
    val main = parts.filter { qualityPart.matches(it) }.ifEmpty { parts.take(1) }
    val info = parts.filterNot { it in main }.joinToString(" · ") { value ->
        val rate = bitratePart.matchEntire(value)?.groupValues?.get(1)?.toDoubleOrNull()
        if (rate == null || rate < 1000) value else String.format(java.util.Locale.getDefault(), "%.1f Mbps", rate / 1000)
    }
    return main.joinToString(" ").ifBlank { "Plex" } to info
}

/** Rerank only the provider's suggestions. Equal scores retain provider order. */
internal fun relatedByAffinity(item: MediaItem, candidates: List<MediaItem>): List<MediaItem> {
    val genres = item.genres.mapNotNull { it.id.takeIf { id -> id > 0 } }.toSet()
    return candidates.filterNot { it.id == item.id || (item.tmdbId != null && item.tmdbId == it.tmdbId) }
        .sortedByDescending { other ->
            val sameCollection = item.collectionId?.takeIf { it > 0 }?.let { it == other.collectionId } == true
            val sameDirector = item.directorId?.takeIf { it > 0 }?.let { it == other.directorId } == true
            (if (sameCollection) 100 else 0) + (if (sameDirector) 20 else 0) + other.genres.count { it.id in genres }
        }
}
