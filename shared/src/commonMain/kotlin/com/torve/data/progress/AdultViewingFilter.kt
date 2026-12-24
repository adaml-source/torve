package com.torve.data.progress

import com.torve.db.TorveDatabase
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import com.torve.domain.model.extractTmdbIdOrNull
import com.torve.presentation.channels.CategoryNameCleaner
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Adult films stay playable and keep their saved position, but are never offered as something to continue.
 *
 * A film from a provider is judged by the category it is listed under, because its title rarely says anything.
 * A title that the provider also lists in an ordinary category is not adult. A catalogue title follows TMDB's flag.
 */
internal class AdultViewingFilter(private val database: TorveDatabase) {
    private class Library(val id: String, val generation: Long, val adultGroups: Set<String>)
    private class Index(val owner: String, val stamp: List<Pair<String, Long>>, val libraries: List<Library>, val titles: LongArray) {
        val elsewhere = mutableMapOf<String, Boolean>()
    }

    private val lock = Mutex()
    private var index: Index? = null
    private val flags = mutableMapOf<String, Boolean>()

    suspend fun keep(owner: String, items: List<WatchProgress>): List<WatchProgress> {
        if (items.isEmpty()) return items
        return lock.withLock {
            val current = index(owner)
            items.filterNot { isAdult(current, it) }
        }
    }

    /** Catalogue titles whose TMDB flag has not been read yet. */
    suspend fun unchecked(items: List<WatchProgress>): List<WatchProgress> = lock.withLock {
        items.filter { flagKey(it) != null && flag(it) == null }
    }

    suspend fun remember(item: WatchProgress, adult: Boolean) = lock.withLock {
        val key = flagKey(item) ?: return@withLock
        flags[key] = adult
        database.torveQueries.setPreference("", key, if (adult) "1" else "0")
    }

    private fun isAdult(index: Index, item: WatchProgress): Boolean {
        flag(item)?.let { return it }
        val title = item.showTitle?.takeIf(String::isNotBlank) ?: item.title
        val key = viewingTitleKey(title).ifEmpty { return false }
        val fromProvider = item.mediaId.startsWith("vod:") || item.mediaId.startsWith("vod_source:")
        val suspected = index.titles.contains(key) || (fromProvider && CategoryNameCleaner.isAdultCategory(title))
        return suspected && !index.elsewhere.getOrPut(key) { listedElsewhere(index, title, key) }
    }

    private fun flagKey(item: WatchProgress): String? {
        if (item.mediaId.startsWith("vod")) return null
        val id = item.mediaId.extractTmdbIdOrNull() ?: return null
        return "adult_title_v1:" + (if (item.mediaType == MediaType.MOVIE) "movie:" else "tv:") + id
    }

    private fun flag(item: WatchProgress): Boolean? {
        val key = flagKey(item) ?: return null
        flags[key]?.let { return it }
        return database.torveQueries.getPreference("", key).executeAsOneOrNull()?.let { it == "1" }?.also { flags[key] = it }
    }

    private fun index(owner: String): Index {
        val stamp = database.torveQueries.getPlaylistSummaries(owner).executeAsList().mapNotNull { playlist ->
            database.torveQueries.getPreference(owner, "iptv_channel_active_generation_" + playlist.id)
                .executeAsOneOrNull()?.toLongOrNull()?.let { playlist.id to it }
        }
        index?.takeIf { it.owner == owner && it.stamp == stamp }?.let { return it }
        val libraries = stamp.map { (id, generation) ->
            Library(id, generation, database.torveQueries.getVodCategoryCountsForPlaylistUnfiltered(owner, id, generation)
                .executeAsList().mapNotNullTo(mutableSetOf()) { row -> row.group_title?.takeIf(CategoryNameCleaner::isAdultCategory) })
        }
        // Hashes, not titles: an adult section can hold tens of thousands of films and a TV box has little memory.
        val hashes = HashSet<Long>()
        libraries.forEach { library ->
            library.adultGroups.forEach { group ->
                database.torveQueries.getVodNamesForGroup(owner, library.id, library.generation, group).executeAsList().forEach {
                    hashes += viewingTitleKey(it.name).hash()
                    it.tvg_name?.let { name -> hashes += viewingTitleKey(name).hash() }
                }
            }
        }
        hashes -= "".hash()
        return Index(owner, stamp, libraries, hashes.toLongArray().also { it.sort() }).also { index = it }
    }

    private fun listedElsewhere(index: Index, title: String, key: String): Boolean {
        val word = title.split(NOT_WORD).maxByOrNull(String::length)?.takeIf(String::isNotEmpty) ?: return false
        return index.libraries.any { library ->
            database.torveQueries.findVodNames(index.owner, library.id, library.generation, "%$word%").executeAsList().any { row ->
                row.group_title.orEmpty() !in library.adultGroups &&
                    (viewingTitleKey(row.name) == key || row.tvg_name?.let(::viewingTitleKey) == key)
            }
        }
    }

    private fun LongArray.contains(key: String): Boolean {
        val wanted = key.hash()
        var low = 0
        var high = size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            when {
                this[middle] < wanted -> low = middle + 1
                this[middle] > wanted -> high = middle - 1
                else -> return true
            }
        }
        return false
    }

    /** 64-bit FNV-1a. A 32-bit hash would confuse a few titles in a large library. */
    private fun String.hash(): Long = fold(-3750763034362895579L) { value, char -> (value xor char.code.toLong()) * 1099511628211L }
}

private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")
private val BRACKETS = Regex("""\[[^\]]*]|\([^)]*\)""")
private val EXTENSION = Regex("""(?i)\.(mkv|mp4|avi|m4v|mov|wmv|webm)$""")
private val LIST_PREFIX = Regex("""^\s*[\p{L}\p{N}+]{2,4}\s*[|:-]\s+""")
private val EPISODE = Regex("""^(s\d{1,2}e\d{1,3}|\d{1,2}x\d{1,3}|(19|20)\d{2})$""")
private val NOISE = setOf("480p", "720p", "1080p", "2160p", "4k", "uhd", "hdr", "hdr10", "dv", "x264", "x265", "hevc", "web", "dl",
    "bluray", "brrip", "webrip", "hdtv", "multi", "dual", "en", "eng", "english", "de", "ger", "german", "deutsch", "es", "spa",
    "spanish", "fr", "fre", "french", "it", "ita", "italian", "tr", "tur", "turkish", "proper", "repack", "extended", "unrated",
    "remux", "xxx", "vod")

/** The same film as a provider lists it ("DE - Title (2020) 1080p") and as the player saved it ("Title"). */
internal fun viewingTitleKey(value: String): String {
    val plain = value.replace(EXTENSION, "").replace(BRACKETS, " ").replace(LIST_PREFIX, "")
    val words = plain.lowercase().split(NOT_WORD).filter(String::isNotEmpty)
    // "It" and "1917" are titles too: when only noise is left, keep it.
    return words.filterNot { it in NOISE || EPISODE.matches(it) }.ifEmpty { words }.joinToString("")
}
