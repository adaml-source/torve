package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.domain.integrations.IntegrationSecretKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class PlexLibraryProgressiveDetailTest {
    private val headers = headersOf(HttpHeaders.ContentType, "application/json")
    private suspend fun configured(f: PersonalDeviceFixture): PlexLibraryOverlayService {
        f.signIn()
        f.preferences.setString("plex_server_url", "https://plex.test")
        f.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "token")
        return PlexLibraryOverlayService(f.http, f.preferences, f.secrets)
    }
    @Test fun browsingPreviewIsAvailableWhileServerDetailIsStillPending() = runTest {
        val requested = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val http = HttpClient(plexMockEngine { request ->
            calls++
            when(request.url.encodedPath) {
                "/library/sections/4/all" -> {
                    assertEquals("1", request.url.parameters["includeGuids"])
                    respond("""{"MediaContainer":{"Metadata":[{"ratingKey":"10","type":"movie","title":"Film","summary":"Ready immediately","year":2026,
                        "thumb":"/library/metadata/10/thumb/1","art":"/library/metadata/10/art/1","duration":7200000,"rating":9.1,"ratingImage":"imdb://image.rating",
                        "Genre":[{"tag":"Drama"}],"Guid":[{"id":"imdb://tt1234567"},{"id":"tmdb://42"}]}]}}""", headers = headers)
                }
                "/library/metadata/10" -> {
                    assertNull(request.url.parameters["includeExtras"])
                    assertNull(request.url.parameters["includeRelated"])
                    requested.complete(Unit); release.await()
                    respond("""{"MediaContainer":{"Metadata":[{"ratingKey":"10","type":"movie","title":"Film","duration":7200000}]}}""", headers = headers)
                }
                else -> error("Unexpected request")
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { f ->
            val plex = configured(f)
            val selection = assertNotNull(plex.libraryQueryPage("4", null, 0, ServerLibraryQuery(), "https://plex.test")).entries.single()
            val presentation = assertNotNull(selection.presentation)
            assertEquals("Ready immediately", presentation.mediaItem.overview)
            assertEquals("tt1234567", presentation.mediaItem.imdbId)
            assertEquals(42, presentation.mediaItem.tmdbId)
            assertEquals(9.1f, presentation.mediaItem.ratings?.imdbScore)
            assertEquals(listOf("Drama"), presentation.mediaItem.genres.map { it.name })
            assertNotNull(selection.poster); assertNotNull(selection.backdrop)
            val pending = async { plex.libraryCoreDetail("10", "https://plex.test") }
            requested.await()
            val preview = assertNotNull(plex.libraryPreview("10", "https://plex.test"))
            assertEquals("Ready immediately", preview.summary)
            assertEquals("Film", preview.entry.title)
            assertFalse(pending.isCompleted)
            assertEquals("Ready immediately", selection.presentation?.mediaItem?.overview,
                "The tapped row carries presentation synchronously while the server request is blocked")
            assertEquals(2, calls, "Preview must not issue a network request")
            release.complete(Unit)
            assertEquals(7200000L, assertNotNull(pending.await()).durationMs)
        }
    }
    @Test fun previewsAreBoundedAndCannotSurviveCredentialReplacementOrRemoval() = runTest {
        val metadata = (1..100).joinToString(",") { """{"ratingKey":"$it","type":"movie","title":"Film $it"}""" }
        var calls = 0
        val http = HttpClient(plexMockEngine {
            calls++; respond("""{"MediaContainer":{"Metadata":[$metadata]}}""", headers = headers)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { f ->
            val plex = configured(f)
            plex.libraryPage("4", 0)
            assertNull(plex.libraryPreview("1", "https://plex.test"))
            assertNotNull(plex.libraryPreview("100", "https://plex.test"))
            f.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "replacement")
            assertNull(plex.libraryPreview("100", "https://plex.test"))
            assertNull(plex.libraryPreview("100", "https://other.test"))
            plex.removeServer("https://plex.test")
            assertNull(plex.libraryPreview("100", "https://plex.test"))
            assertEquals(1, calls)
        }
    }
    @Test fun fullDetailStillRequestsExtrasForExistingNativeClients() = runTest {
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("1", request.url.parameters["includeGuids"])
            assertEquals("1", request.url.parameters["includeExtras"])
            assertEquals("1", request.url.parameters["includeRelated"])
            respond("""{"MediaContainer":{"Metadata":[{"ratingKey":"10","type":"movie","title":"Film","Extras":{"Metadata":[{"ratingKey":"11","extraType":1,"title":"Trailer"}]}}]}}""", headers = headers)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { f ->
            assertEquals("Trailer", assertNotNull(configured(f).libraryDetail("10")).trailers.single().title)
        }
    }
}
