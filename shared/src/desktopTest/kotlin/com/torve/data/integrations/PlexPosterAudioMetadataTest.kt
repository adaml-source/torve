package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.domain.integrations.IntegrationSecretKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.json.Json
import kotlin.test.*

class PlexPosterAudioMetadataTest {
    @Test fun browsePresentationIncludesServerRatingsAndOnlyAudioLanguages() = runTest {
        check("""{"videoResolution":"1080","Part":[{"key":"/library/parts/55/file.mkv","Stream":[{"streamType":2,"languageCode":"eng"},{"streamType":2,"languageCode":"deu"},{"streamType":3,"languageCode":"jpn"}]}]}""") { entry ->
            assertEquals(listOf("en", "de"), entry.presentation?.audioLanguages)
            assertEquals(6.5f, entry.presentation?.mediaItem?.ratings?.imdbScore)
        }
    }
    @Test fun browseMetadataWithoutPartsRemainsUsableWithoutInventingAudioLanguages() = runTest {
        check("""{"videoResolution":"1080"}""") { entry ->
            assertEquals("Film", entry.title); assertTrue(entry.presentation?.audioLanguages.orEmpty().isEmpty())
        }
    }
    private suspend fun TestScope.check(media: String, inspect: (ServerLibraryEntry) -> Unit) {
        var calls = 0
        val http = HttpClient(plexMockEngine {
            calls++; respond("""{"MediaContainer":{"Metadata":[{"ratingKey":"10","type":"movie","title":"Film","rating":6.5,"ratingImage":"imdb://image.rating","Media":[$media]}]}}""",
                headers = headersOf(HttpHeaders.ContentType,"application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { f ->
            f.signIn(); f.preferences.setString("plex_server_url","https://plex.test"); f.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN,"token")
            inspect(assertNotNull(PlexLibraryOverlayService(http,f.preferences,f.secrets).libraryPage("4",0)).entries.single())
            assertEquals(1,calls)
        }
    }
}
