package com.torve.data.watchlist

import com.torve.data.PersonalDeviceFixture
import com.torve.data.metadata.TmdbApiClient
import com.torve.data.simkl.SimklClient
import com.torve.data.trakt.TraktClient
import com.torve.data.trakt.TraktTokens
import com.torve.data.trakt.api.TraktAuthorizedApi
import com.torve.data.trakt.auth.TraktTokenStore
import com.torve.data.trakt.repo.TraktSyncRepositoryImpl
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchlistItem
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TraktWatchlistImportTest {
    @Test
    fun allPagesMergeTogetherAndAFailedLaterPageLeavesTheSavedListIntact() = runTest {
        val json = Json { ignoreUnknownKeys = true }
        var failSecondPage = false
        val http = HttpClient(MockEngine { request ->
            if (request.url.encodedPath != "/sync/watchlist") return@MockEngine respond("{}")
            val page = request.url.parameters["page"]?.toInt()
            val body = when (page) {
                1 -> """[{"type":"movie","listed_at":"2026-03-01T10:00:00Z",
                    "movie":{"title":"Film","ids":{"tmdb":${if (failSecondPage) 555 else 42}}}}]"""
                2 -> if (failSecondPage) return@MockEngine respond("{}", HttpStatusCode.BadRequest)
                    else """[{"type":"show","listed_at":"2026-04-01T10:00:00Z",
                        "show":{"title":"Series","ids":{"imdb":"tt0000043"}}}]"""
                else -> error("Unexpected watchlist page")
            }
            respond(body, headers = headersOf(
                HttpHeaders.ContentType to listOf("application/json"),
                "X-Pagination-Page-Count" to listOf("2"),
            ))
        })
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val tokens = TraktTokenStore(device.secrets, json)
            tokens.write(TraktTokens("test-access", "test-refresh", 0, 0))
            val api = TraktAuthorizedApi(TraktClient(http, json), tokens)
            val repo = WatchlistRepositoryImpl(
                device.database, api, TraktSyncRepositoryImpl(device.database, api, tokens, json),
                device.preferences, TmdbApiClient(http), SimklClient(http), device.secrets, device.ids,
            )
            repo.add(WatchlistItem("7", MediaType.MOVIE, 7, title = "Local", addedAt = 1L, posterUrl = "local"),
                syncTrakt = false, syncSimkl = false)
            val changed = async(start = CoroutineStart.UNDISPATCHED) { repo.watchlistChanges.first() }
            repo.syncFromTrakt()
            val expected = listOf("tt0000043", "42", "7")
            assertEquals(expected, repo.getAll().map { it.mediaId })
            changed.await()
            assertEquals(MediaType.SERIES, repo.getAll().first().mediaType)
            failSecondPage = true
            repo.syncFromTrakt()
            assertEquals(expected, repo.getAll().map { it.mediaId })
            device.database.torveQueries.insertProfile(device.ids.currentUserId(), "second", "Second", 0, 0, null, null, 2)
            device.select("second")
            assertTrue(repo.getAll().isEmpty())
        }
    }
}
