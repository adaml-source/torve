package com.torve.data.ratings

import com.torve.data.PersonalDeviceFixture
import com.torve.data.mdblist.*
import com.torve.data.metadata.TmdbApiClient
import com.torve.data.trakt.TraktClient
import com.torve.domain.model.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

class VisiblePosterRatingsTest {
    @Test fun imdbWithoutVotesSurvivesCacheHydrationAndAvoidsAnotherLookup() = runTest {
        var calls = 0
        val client = HttpClient(MockEngine {
            calls++
            respond("""{"meta":{"id":"tt900001111","imdbRating":"7.8"}}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        try { PersonalDeviceFixture(client).use { device ->
            device.signIn()
            val cache = RatingsCacheRepository(device.database)
            val ratings = enricher(client, device, cache)
            val item = MediaItem("1111", tmdbId = 1111, imdbId = "tt900001111", title = "Visible", type = MediaType.MOVIE)
            val loaded = ratings.enrichVisibleImdbList(listOf(item)).single()
            assertEquals(7.8f, loaded.ratings?.imdbScore)
            assertNull(loaded.ratings?.imdbVotes)
            repeat(3) {
                assertEquals(7.8f, cache.getCached("MOVIE:1111")?.imdbScore)
                assertEquals(7.8f, ratings.hydrateFromCache(item).ratings?.imdbScore)
            }
            assertEquals(7.8f, ratings.enrichVisibleImdbList(listOf(item)).single().ratings?.imdbScore)
            assertEquals(1, calls)
        } } finally { client.close() }
    }

    @Test fun aVisibleImdbScoreDoesNotWaitForSixSlowFullProviderRequests() = runTest {
        val started = CountDownLatch(6)
        val release = CompletableDeferred<Unit>()
        val client = HttpClient(MockEngine { request ->
            if (request.url.host == "v3-cinemeta.strem.io") {
                respond("""{"meta":{"id":"tt900002222","imdbRating":"8.2"}}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                started.countDown()
                release.await()
                respond("Unavailable", HttpStatusCode.ServiceUnavailable)
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        try { PersonalDeviceFixture(client).use { device ->
            device.signIn()
            val ratings = enricher(client, device, RatingsCacheRepository(device.database))
            val slow = CoroutineScope(Dispatchers.Default).async {
                ratings.enrichList((1..6).map { id -> MediaItem("$id", tmdbId = id,
                    imdbId = "tt90000000$id", title = "Slow $id", type = MediaType.MOVIE) }, "configured-mdb-key")
            }
            try {
                assertTrue(withContext(Dispatchers.IO) { started.await(5, TimeUnit.SECONDS) }, "Full-provider requests must occupy their budget first")
                val visible = withContext(Dispatchers.Default) { withTimeout(2_000) {
                    ratings.enrichVisibleImdbList(listOf(MediaItem("2222", tmdbId = 2222,
                        imdbId = "tt900002222", title = "Visible", type = MediaType.MOVIE))).single()
                } }
                assertEquals(8.2f, visible.ratings?.imdbScore)
                assertFalse(release.isCompleted, "Visible work must finish before the background providers are released")
            } finally { release.complete(Unit); slow.cancelAndJoin() }
        } } finally { client.close() }
    }

    private fun enricher(client: HttpClient, device: PersonalDeviceFixture, cache: RatingsCacheRepository) =
        RatingsEnricher(MdbListApi(client), TmdbApiClient(client), TraktClient(client, Json), cache,
            OmdbClient(client, device.preferences, device.secrets), detailImdbApi = CinemetaImdbRatingsApi(client))
}
