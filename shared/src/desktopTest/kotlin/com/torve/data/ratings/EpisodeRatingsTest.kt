package com.torve.data.ratings

import com.torve.data.PersonalDeviceFixture
import com.torve.data.mdblist.MdbListApi
import com.torve.data.mdblist.RatingsCacheRepository
import com.torve.data.mdblist.RatingsEnricher
import com.torve.data.metadata.TmdbApiClient
import com.torve.data.trakt.TraktClient
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.MediaType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class EpisodeRatingsTest {
    @Test fun exactEpisodesKeepTheirOwnScoresAndNeverBorrowSeriesOrAudienceRatings() = runTest {
        val json = Json { ignoreUnknownKeys = true }
        val paths = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            assertEquals("all", request.url.parameters["extended"])
            paths += request.url.encodedPath
            val data = when (request.url.encodedPath) {
                "/shows/tt0944947/ratings" ->
                    """{"imdb":{"rating":9.2,"votes":10000},"rotten_tomatoes":{"rating":89,"user_rating":85}}"""
                "/shows/tt0944947/seasons/1/episodes/1/ratings" ->
                    """{"imdb":{"rating":8.9,"votes":500},"rotten_tomatoes":{"rating":null,"user_rating":99}}"""
                "/shows/tt0944947/seasons/1/episodes/2/ratings" ->
                    """{"imdb":{"rating":8.5,"votes":400},"rotten_tomatoes":{"rating":93,"user_rating":80}}"""
                "/shows/tt0944947/seasons/2/episodes/1/ratings" ->
                    """{"imdb":{"rating":null,"votes":null},"rotten_tomatoes":{"rating":95}}"""
                "/movies/tt0099785/ratings" ->
                    """{"imdb":{"rating":7.8,"votes":1100},"rotten_tomatoes":{"rating":66}}"""
                else -> """{"trakt":{"rating":8.7},"imdb":{"rating":11,"votes":4},"rotten_tomatoes":{"rating":101}}"""
            }
            respond(data, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(json) } }
        PersonalDeviceFixture(client).use { device ->
            device.signIn()
            val trakt = TraktClient(client, json)
            val cache = RatingsCacheRepository(device.database)
            val enricher = RatingsEnricher(MdbListApi(client), TmdbApiClient(client), trakt, cache,
                OmdbClient(client, device.preferences, device.secrets), externalTitleRatings = trakt::getExternalTitleRatings)
            val show = MediaItem("1399", tmdbId = 1399, imdbId = "tt0944947", title = "Series", type = MediaType.SERIES)
            val detail = enricher.enrichDetail(show, "")
            assertEquals(MediaRatings(9.2f, 10000, 89), detail.ratings)
            assertEquals(MediaRatings(8.9f, 500), enricher.episodeRatings("tt0944947", 1, 1))
            assertEquals(MediaRatings(8.5f, 400, 93), enricher.episodeRatings("tt0944947", 1, 2))
            assertEquals(MediaRatings(rottenTomatoesScore = 95), enricher.episodeRatings("tt0944947", 2, 1))
            assertNull(enricher.episodeRatings("tt0944947", 2, 2))
            assertNull(enricher.episodeRatings("tt0944947", 1, 0))
            assertNull(enricher.episodeRatings("invalid", 1, 2))
            assertEquals(detail.ratings, cache.getCached("SERIES:1399"))
            val movie = MediaItem("771", tmdbId = 771, imdbId = "tt0099785", title = "Movie", type = MediaType.MOVIE)
            assertEquals(MediaRatings(7.8f, 1100, 66), enricher.enrichDetail(movie, "").ratings)
            assertEquals(6, paths.size)
        }
    }
}
