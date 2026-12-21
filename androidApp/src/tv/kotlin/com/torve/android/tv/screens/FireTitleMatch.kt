package com.torve.android.tv.screens

import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

private val marks = Regex("\\p{M}+")
private val boundaries = Regex("[^\\p{L}\\p{N}]+")
private fun words(raw: String): List<String> {
    val folded = Normalizer.normalize(raw.take(160).lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        .replace(marks, "").replace("ß", "ss").replace("'", "").replace("’", "")
    return folded.split(boundaries).filter(String::isNotBlank)
}

// Optimal string alignment with a narrow band. An adjacent swap costs one remote typo.
private fun edits(a: String, b: String, limit: Int): Int {
    val miss = limit + 1
    if (abs(a.length - b.length) > limit || a.length > 64 || b.length > 64) return miss
    var prev2 = IntArray(b.length + 1) { miss }
    var prev = IntArray(b.length + 1) { it }
    var row = IntArray(b.length + 1)
    for (i in 1..a.length) {
        row.fill(miss)
        row[0] = i
        for (j in maxOf(1, i - limit)..minOf(b.length, i + limit)) {
            row[j] = minOf(prev[j] + 1, row[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1])
                row[j] = minOf(row[j], prev2[j - 2] + 1)
        }
        val tmp = prev2
        prev2 = prev
        prev = row
        row = tmp
    }
    return prev[b.length]
}

internal class FireTitleMatch(query: String) {
    private val parts = words(query)
    private val joined = parts.joinToString("")
    private val limit = when { joined.length >= 9 -> 2; joined.length >= 4 -> 1; else -> 0 }

    // Only try one shorter lookup on a miss. Never fan out a catalogue query into spelling permutations.
    fun anchor(): String? {
        if (limit == 0 || parts.any { word -> word.any(Char::isDigit) }) return null
        if (parts.size > 1) return parts.dropLast(1).joinToString(" ").takeIf { it.length >= 3 }
            ?: parts.last().takeIf { it.length >= 3 }
        return joined.take((joined.length - 2).coerceIn(2, 6))
    }

    /** Lower is stronger. Null excludes unrelated completions, never a provider's actual result. */
    fun rank(title: String): Int? {
        if (joined.isEmpty()) return null
        val tokens = words(title)
        val candidate = tokens.joinToString("")
        if (candidate == joined) return 0
        if (candidate.startsWith(joined) &&
            !(joined.last().isDigit() && candidate.getOrNull(joined.length)?.isDigit() == true)) return 1
        if (limit > 0 && joined.none(Char::isDigit) && candidate.none(Char::isDigit)) {
            val distance = edits(joined, candidate, limit)
            if (distance <= limit) return 1 + distance
        }
        val remaining = tokens.toMutableList()
        var cost = 0
        for (part in parts.sortedByDescending { it.length }) {
            val numeric = part.any(Char::isDigit)
            val index = remaining.indexOfFirst { if (numeric) it == part else it.startsWith(part) }
            if (index >= 0) { remaining.removeAt(index); continue }
            if (numeric || part.length < 3 || cost >= limit) return null
            val allowed = minOf(limit - cost, if (part.length >= 8) 2 else 1)
            var best = allowed + 1
            var bestIndex = -1
            remaining.forEachIndexed { at, word ->
                if (word.length >= 3 && word.none(Char::isDigit)) {
                    // The last word may still be in progress, e.g. "Harry Pottre" or "Interstelr".
                    val distance = if (part == parts.last() && part.length >= 5 && word.length > part.length)
                        (part.length - 1..minOf(part.length + 1, word.length)).minOf {
                            edits(part, word.take(it), allowed)
                        }
                    else edits(part, word, allowed)
                    if (distance < best) { best = distance; bestIndex = at }
                }
            }
            if (bestIndex < 0) return null
            cost += best
            remaining.removeAt(bestIndex)
        }
        return 4 + cost
    }

    fun ranked(results: List<MediaItem>, candidates: List<MediaItem>, type: String? = null): List<MediaItem> {
        val scope = when (type) { "tv" -> MediaType.SERIES; "movie" -> MediaType.MOVIE; else -> null }
        val seen = hashSetOf<String>()
        val scores = ArrayList<Pair<Int, MediaItem>>()
        fun add(item: MediaItem, direct: Boolean) {
            if (scope != null && item.type != scope) return
            val score = rank(item.title) ?: if (direct) Int.MAX_VALUE else return
            if (seen.add(item.tvSearchStableKey())) scores.add(score to item)
        }
        results.forEach { add(it, true) }
        candidates.forEach { add(it, false) }
        return scores.sortedWith(compareBy<Pair<Int, MediaItem>> { it.first }
            .thenByDescending { it.second.voteCount ?: 0 }
            .thenByDescending { it.second.popularity ?: 0.0 }).map { it.second }
    }
}

