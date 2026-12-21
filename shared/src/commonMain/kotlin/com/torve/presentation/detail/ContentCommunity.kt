package com.torve.presentation.detail

import com.torve.data.metadata.*
import com.torve.data.trakt.TraktClient
import com.torve.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class ContentFact(val label: String, val value: String)
@Serializable data class ContentCommentUser(val username: String = "", val name: String? = null)
@Serializable data class ContentComment(
    val id: Long, val comment: String = "", val spoiler: Boolean = false,
    @SerialName("created_at") val createdAt: String = "", val likes: Int = 0,
    @SerialName("user_rating") val userRating: Int? = null,
    val user: ContentCommentUser = ContentCommentUser(),
) {
    val containsSpoilers: Boolean get() = spoiler || comment.contains("[spoiler]", ignoreCase = true)
    val author: String get() = user.name?.takeIf { it.isNotBlank() } ?: user.username.ifBlank { "Trakt member" }
    val permalink: String get() = "https://trakt.tv/comments/$id"
}
data class ContentCommentPage(val items: List<ContentComment>, val page: Int, val hasMore: Boolean)

/** Read-only community data; extension-only hosts require the user's connected Trakt account. */
class ContentCommunity(private val tmdb: TmdbApiClient, private val trakt: TraktClient,
    private val authorized: com.torve.data.trakt.api.TraktAuthorizedApi? = null,
    private val omdb: com.torve.data.ratings.OmdbClient? = null) {
    private suspend fun <T> optional(block: suspend () -> T?): T? = try {
        withTimeoutOrNull(5_000) { block() }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { null }

    // Only the connected account and the profile's own OMDb key can supplement an installed catalogue.
    private suspend fun connectedFacts(item: MediaItem): List<ContentFact> = coroutineScope {
        val imdb = (item.imdbId ?: item.id.removePrefix("imdb:")).takeIf { it.matches(Regex("tt[0-9]+")) }
            ?: return@coroutineScope baseFacts(item)
        val series = item.type == MediaType.SERIES
        val summary = async { optional {
            if (authorized?.hasConnection() == true) authorized.titleFacts(imdb, series)?.takeIf {
                item.tmdbId == null || it.ids.tmdb == null || item.tmdbId == it.ids.tmdb
            } else null
        } }
        val boxOffice = if (series) null else optional { omdb?.movieBoxOfficeUsd(imdb) }
        return@coroutineScope baseFacts(item, summary.await(), boxOffice)
    }

    @Throws(Exception::class)
    suspend fun facts(item: MediaItem): List<ContentFact> {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) return connectedFacts(item)
        val id = item.tmdbId ?: return baseFacts(item)
        return if (item.type == MediaType.SERIES) tvFacts(tmdb.getTvDetail(id)) else movieFacts(tmdb.getMovieDetail(id))
    }

    @Throws(Exception::class)
    suspend fun comments(item: MediaItem, page: Int): ContentCommentPage {
        if (com.torve.data.addon.ExtensionRuntimePolicy.userMetadataOnly) {
            // Never restore the retired public-provider fallback or resolve IDs through it.
            val imdb = (item.imdbId ?: item.id).takeIf { Regex("tt[0-9]+").matches(it) }
            val connection = authorized
            if (imdb == null || connection == null || !connection.hasConnection()) return ContentCommentPage(emptyList(), 1, false)
            return connection.getContentComments(imdb, item.type == MediaType.SERIES, page.coerceAtLeast(1))
        }
        var imdb = item.imdbId
        if (imdb.isNullOrBlank() && item.tmdbId != null) {
            imdb = if (item.type == MediaType.SERIES) tmdb.getTvDetail(item.tmdbId).externalIds?.imdbId
                else tmdb.getMovieDetail(item.tmdbId).let { it.imdbId ?: it.externalIds?.imdbId }
        }
        if (imdb.isNullOrBlank() || !Regex("tt[0-9]+").matches(imdb)) return ContentCommentPage(emptyList(), 1, false)
        return trakt.getContentComments(imdb, item.type == MediaType.SERIES, page.coerceAtLeast(1))
    }
}

internal fun baseFacts(item: MediaItem, summary: com.torve.data.trakt.TraktTitleFacts? = null,
    boxOffice: Long? = null): List<ContentFact> = buildList {
    val series = item.type == MediaType.SERIES
    val date = (if (series) summary?.firstAired else summary?.released)?.take(10)
        ?: item.releaseDate?.takeIf { it.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}.*")) }?.take(10)
    if (date != null) fact(if (series) "First aired" else "Release date", date)
    else fact("Year", item.year?.toString())
    fact("Status", item.status ?: summary?.status?.replaceFirstChar { it.uppercase() })
    (item.runtime ?: summary?.runtime)?.takeIf { it > 0 }?.let {
        fact(if (series) "Episode duration" else "Runtime", "$it min")
    }
    fact("Original language", summary?.language?.uppercase())
    fact("Origin country", summary?.country?.uppercase())
    fact("Studios", item.studios.joinToString(", ") { it.name })
    if (series) {
        fact("Network", summary?.network)
    } else {
        summary?.budget?.takeIf { it > 0 }?.let { fact("Budget (USD)", it.toString()) }
        summary?.revenue?.takeIf { it > 0 }?.let { fact("Revenue (USD)", it.toString()) }
        boxOffice?.takeIf { it > 0 }?.let { fact("Box office (USD)", it.toString()) }
    }
}
private fun MutableList<ContentFact>.fact(label: String, value: String?) {
    value?.trim()?.takeIf { it.isNotEmpty() }?.let { add(ContentFact(label, it)) }
}
internal fun movieFacts(movie: TmdbMovie): List<ContentFact> = buildList {
    fact("Tagline", movie.tagline); fact("Status", movie.status); fact("Release date", movie.releaseDate)
    fact("Original title", movie.originalTitle); fact("Studios", movie.productionCompanies.joinToString(", ") { it.name })
    movie.budget?.takeIf { it > 0 }?.let { fact("Budget (USD)", it.toString()) }
    movie.revenue?.takeIf { it > 0 }?.let { fact("Revenue (USD)", it.toString()) }
    fact("Original language", movie.originalLanguage?.uppercase())
    fact("Origin country", movie.productionCountries.joinToString(", ") { it.name.ifBlank { it.code } })
}
internal fun tvFacts(show: TmdbTv): List<ContentFact> = buildList {
    fact("Tagline", show.tagline); fact("Status", show.status); fact("First aired", show.firstAirDate)
    fact("Original title", show.originalName)
    fact("Studios", show.productionCompanies.joinToString(", ") { it.name })
    fact("Networks", show.networks.joinToString(", ") { it.name })
    fact("Original language", show.originalLanguage?.uppercase())
    fact("Origin country", show.productionCountries.joinToString(", ") { it.name.ifBlank { it.code } }.ifBlank { show.originCountry.joinToString(", ") })
}
