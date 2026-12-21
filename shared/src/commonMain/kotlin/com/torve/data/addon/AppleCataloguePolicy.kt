package com.torve.data.addon

import com.torve.domain.model.AddonCatalog
import com.torve.domain.model.Genre
import com.torve.domain.model.InstalledAddon
import com.torve.data.metadata.TmdbGenres

internal fun InstalledAddon.forBrowsing(): InstalledAddon =
    if (ExtensionRuntimePolicy.userMetadataOnly) AppleCataloguePolicy.browsing(this) else this

/** The same installed extension can offer a general catalogue and several narrow views. */
object AppleCataloguePolicy {
    private fun kind(catalog: AddonCatalog) = catalog.id.substringAfterLast('.').lowercase()

    // Keep explicit Home layout positions. For unpositioned rows and genre shortcuts,
    // prefer a general feed over a provider's recent releases or single-year selector.
    fun rank(catalog: AddonCatalog): Int = when (kind(catalog)) {
        "top", "popular" -> 0
        "latest", "recent", "new", "year", "language", "trending" -> 3
        else -> if (catalog.extra.any { it.name == "skip" }) 1 else 2
    }

    fun genres(catalog: AddonCatalog): List<String> {
        // These use the genre transport field for years, languages, periods or sort orders.
        if (kind(catalog) in setOf("year", "language", "trending", "search", "aisearch", "watchlist", "favorites") ||
            catalog.extra.any { it.isRequired && it.name != "genre" }) return emptyList()
        return (catalog.genres + catalog.extra.filter { it.name == "genre" }.flatMap { it.options })
            .map { it.trim() }.filterNot { it.isEmpty() || it.equals("all", true) || it.equals("top", true) ||
                (it.length == 4 && it.all(Char::isDigit)) }
            .distinctBy { it.lowercase() }
    }

    /** A required genre can only be omitted from the UI if the provider offers an all-genres value. */
    fun defaultGenre(catalog: AddonCatalog): String? =
        catalog.extra.firstOrNull { it.name == "genre" && it.isRequired }?.options?.firstOrNull {
            it.equals("all", true) || (kind(catalog) == "top" && it.equals("top", true))
        }

    internal fun canPreview(catalog: AddonCatalog): Boolean = catalog.extra.none {
        it.isRequired && (it.name != "genre" || defaultGenre(catalog) == null)
    }

    /** Change time windows only within the selected extension instance and catalogue namespace. */
    internal fun genreChoices(addon: InstalledAddon, shelf: AddonCatalog): List<Pair<AddonCatalog, Genre>> {
        val names = if (shelf.type == "series") TmdbGenres.TV_GENRES else TmdbGenres.MOVIE_GENRES
        val generalId = shelf.id.dropLastWhile { it != '.' } + "top"
        val window = kind(shelf) in setOf("latest", "year", "trending", "new", "recent")
        return addon.manifest.catalogs.filter {
            it.type == shelf.type && (it == shelf || (window && it.id == generalId))
        }.flatMap { candidate ->
            genres(candidate).map { label ->
                // Match StremioMetaMapper for provider-specific and localized names.
                val id = names.entries.firstOrNull { it.value.equals(label, true) }?.key ?: label.hashCode()
                candidate to Genre(id, label)
            }
        }.distinctBy { it.second.id }
    }

    fun browsing(addon: InstalledAddon): InstalledAddon {
        val manifest = addon.manifest
        val catalogs = manifest.catalogs.toMutableList()
        // TMDB Addon 3.x's configured list controls its Home rows. Its general
        // browse route accepts the same genres and skip as the last-month route,
        // even on installations configured to show only Latest Releases.
        if (manifest.id == "tmdb-addon" && manifest.version.startsWith("3.")) {
            for (latest in manifest.catalogs.filter { it.id == "tmdb.latest" }) {
                if (latest.type !in setOf("movie", "series") || genres(latest).isEmpty() ||
                    catalogs.any { it.type == latest.type && it.id == "tmdb.top" }) continue
                catalogs += latest.copy(id = "tmdb.top", name = "Popular",
                    extra = latest.extra.map { if (it.name == "genre") it.copy(isRequired = false) else it })
            }
        }
        return addon.copy(manifest = manifest.copy(catalogs = catalogs.sortedBy(::rank)))
    }
}
