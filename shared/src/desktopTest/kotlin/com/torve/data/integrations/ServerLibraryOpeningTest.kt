package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.data.addon.*
import com.torve.data.metadata.ExtensionMetadataRepository
import com.torve.data.profile.FamilyControls
import com.torve.data.subtitles.*
import com.torve.data.trakt.repo.TraktSyncRepository
import com.torve.domain.device.DeviceIdProvider
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.model.*
import com.torve.domain.repository.*
import com.torve.presentation.apple.*
import com.torve.presentation.settings.SettingsRefreshNotifier
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.Json
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.lang.reflect.Proxy
import kotlin.test.*

class ServerLibraryOpeningTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val headers = headersOf(HttpHeaders.ContentType, "application/json")
    private inline fun <reified T> unused(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) {
        _, method, _ -> error("Unexpected ${T::class.simpleName}.${method.name}")
    } as T
    private fun TestScope.http(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(plexMockEngine(handler)) { install(ContentNegotiation) { json(json) } }
    private suspend fun TestScope.family(f: PersonalDeviceFixture) = FamilyControls(f.preferences, f.secure, f.ids,
        SettingsRefreshNotifier(), lookup = { emptyList() }, scope = backgroundScope).also { it.initialize() }

    @Test fun selectedServerDetailsDoNotWaitForAccountDiscovery() = runTest {
        val calls = mutableListOf<String>()
        val client = http { request ->
            calls += "${request.url.host}${request.url.encodedPath}"
            assertEquals("plex.test", request.url.host, "A detail request must never probe Plex account resources or other servers")
            assertEquals("/library/metadata/10", request.url.encodedPath)
            respond("""{"MediaContainer":{"Metadata":[{"ratingKey":"10","type":"movie","title":"Film"}]}}""", headers = headers)
        }
        PersonalDeviceFixture(client).use { f ->
            f.signIn(); val family = family(f)
            f.preferences.setString("plex_server_url", "https://plex.test")
            f.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "server-token")
            f.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "account-token", PlexAccountConnection.ACCOUNT_SLOT)
            val plex = PlexLibraryOverlayService(client, f.preferences, f.secrets)
            val device = object : DeviceIdProvider { override fun getDeviceId() = "fixture" }
            val extensions = ExtensionMetadataRepository(unused(), StremioAddonClient(client, json), { "fixture" }, { "en" })
            val service = ServerLibrary(plex, JellyfinLibraryOverlayService(client, f.preferences, f.secrets),
                EmbyLibrary(client, f.secure, f.ids, family, device), client, f.ids, family, device, extensions,
                unused<MetadataRepository>(), unused<TraktSyncRepository>(),
                PlexAccountConnection(client, f.secrets, f.ids, device, plex, SettingsRefreshNotifier()))
            assertEquals("Film", service.detail("plex", "https://plex.test", "10")?.entry?.title)
            assertEquals(listOf("plex.test/library/metadata/10"), calls)
            assertNull(service.detail("plex", "https://removed.test", "10"))
            assertEquals(1, calls.size)
        }
    }

    private suspend fun TestScope.withSearch(client: HttpClient, addons: List<InstalledAddon> = emptyList(), configured: Boolean = true,
        check: suspend (PersonalDeviceFixture, AppleNativeFeatures) -> Unit) {
        PersonalDeviceFixture(client).use { f ->
            f.signIn(); val family = family(f)
            if (configured) f.secrets.put(IntegrationSecretKey.OPENSUBTITLES_API_KEY, "subtitle-key")
            val repo = Proxy.newProxyInstance(AddonRepository::class.java.classLoader, arrayOf(AddonRepository::class.java)) {
                _, method, _ -> if (method.name == "getEnabledAddons") addons else error("Unexpected addon operation")
            } as AddonRepository
            val openSubtitles = OpenSubtitlesClient(client, f.secrets)
            val extensions = ExtensionMetadataRepository(repo, StremioAddonClient(client, json), { f.ids.currentDataUserId() }, { "en" })
            val discovery = SubtitleDiscoveryService(openSubtitles,
                SubtitleAggregator(StremioAddonClient(client, json)), OpenSubtitlesHashService(client), SubtitleIntelligence(), SubtitleSearchCache())
            val device = object : DeviceIdProvider { override fun getDeviceId() = "fixture" }
            val library = ServerLibrary(PlexLibraryOverlayService(client, f.preferences, f.secrets),
                JellyfinLibraryOverlayService(client, f.preferences, f.secrets), EmbyLibrary(client, f.secure, f.ids, family, device),
                client, f.ids, family, device, extensions, unused<MetadataRepository>(), unused<TraktSyncRepository>())
            val app = koinApplication { modules(module {
                single { f.ids }; single { family }; single<AddonRepository> { repo }; single { discovery }
                single { openSubtitles }; single { extensions }
                single { library }
            }) }
            try { check(f, AppleNativeFeatures(app.koin)) } finally { app.close() }
        }
    }

    @Test fun plexPlaybackWithoutACatalogueTokenUsesConfiguredOpenSubtitles() = runTest {
        var calls = 0
        val client = http { request ->
            calls++
            assertEquals("api.opensubtitles.com", request.url.host)
            assertEquals("subtitle-key", request.headers["Api-Key"])
            assertNull(request.headers["X-Plex-Token"])
            assertEquals("de", request.url.parameters["languages"])
            request.url.parameters["imdb_id"]?.let { assertEquals("1234567", it) }
            respond("""{"data":[{"id":"one","attributes":{"language":"de","release":"Original Film","feature_details":{"imdb_id":1234567,"movie_name":"Original Film"},"files":[{"file_id":101,"file_name":"Original Film.srt"}]}}]}""", headers = headers)
        }
        withSearch(client) { _, features ->
            val identity = ApplePlaybackIdentity("plex:10", "Original Film", "tt1234567", MediaType.MOVIE, null, null)
            val result = features.librarySubtitles(identity, "de", features.owner())
            assertEquals(listOf(101), result.results.map { it.fileId })
            assertNull(result.message); assertTrue(calls > 0)
            val previous = calls
            assertTrue(features.librarySubtitles(identity, "de", "another-profile").results.isEmpty())
            assertEquals(previous, calls, "A stale player must not use the active profile's provider")
        }
    }

    @Test fun subtitleExtensionsReceiveTheShowIdentityAndExactEpisode() = runTest {
        val addon = InstalledAddon("https://subtitles.test/manifest.json", AddonManifest("subs", "My Subtitles", "1",
            resources = listOf("subtitles"), types = listOf("series")))
        val client = http { request ->
            assertEquals("subtitles.test", request.url.host)
            assertEquals("/subtitles/series/tt1234567:2:3.json", request.url.encodedPath)
            assertNull(request.headers["X-Plex-Token"])
            respond("""{"subtitles":[{"id":"good","lang":"de","label":"Fixture.Show.S02E03","url":"https://files.test/good.srt"},
                {"id":"wrong","lang":"de","label":"Fixture.Show.S02E04","url":"https://files.test/wrong.srt"},
                {"id":"english","lang":"en","label":"Fixture.Show.S02E03","url":"https://files.test/en.srt"}]}""", headers = headers)
        }
        withSearch(client, listOf(addon), configured = false) { _, features ->
            val result = features.librarySubtitles(ApplePlaybackIdentity("show", "Fixture Show", "tt1234567", MediaType.SERIES, 2, 3), "de", features.owner())
            assertEquals(listOf("https://files.test/good.srt"), result.results.map { it.url })
            assertEquals("My Subtitles", result.results.single().provider)
        }
    }

    @Test fun missingProviderShowsSetupGuidanceWithoutTryingToFetchMedia() = runTest {
        withSearch(http { error("No provider or media request is expected") }, configured = false) { _, features ->
            val result = features.librarySubtitles(ApplePlaybackIdentity("film", "Film", null, MediaType.MOVIE, null, null), "en", features.owner())
            assertTrue(result.results.isEmpty())
            assertTrue(assertNotNull(result.message).contains("Connect OpenSubtitles"))
        }
    }

    @Test fun installedProviderWithoutAMatchedTitleNeverReportsItselfAsDisconnected() = runTest {
        val addon = InstalledAddon("https://subtitles.test/manifest.json", AddonManifest("subs", "OpenSubtitles v3", "1",
            resources = listOf("subtitles"), types = listOf("movie")))
        withSearch(http { error("An unknown Plex key must never be sent to a subtitle provider") }, listOf(addon), configured = false) { _, features ->
            val result = features.librarySubtitles(ApplePlaybackIdentity("plex:server:10", "Unmatched Film", null, MediaType.MOVIE, null, null), "en", features.owner())
            assertTrue(result.results.isEmpty())
            assertTrue(assertNotNull(result.message).contains("connected"))
            assertFalse(result.message.orEmpty().contains("Connect OpenSubtitles"))
        }
    }

    @Test fun plexTmdbIdentityFindsSubtitleExtensionWithoutWaitingForRatingsEnrichment() = runTest {
        val subtitle = InstalledAddon("https://subtitles.test/manifest.json", AddonManifest("subs", "OpenSubtitles v3", "1",
            resources = listOf("subtitles"), types = listOf("movie")))
        val metadata = InstalledAddon("https://metadata.test/manifest.json", AddonManifest("meta", "The Movie Database Addon", "1",
            resources = listOf("meta"), types = listOf("movie"), idPrefixes = listOf("tmdb:")))
        val ratings = InstalledAddon("https://ratings.test/manifest.json", AddonManifest("ratings", "Ratings", "1", resources = listOf("stream")))
        val calls = mutableListOf<String>()
        val client = http { request ->
            assertNull(request.headers["X-Plex-Token"])
            calls += request.url.host + request.url.encodedPath
            when (request.url.host) {
                "metadata.test" -> {
                    assertEquals("/meta/movie/tmdb:42.json", request.url.encodedPath)
                    respond("""{"meta":{"id":"tmdb:42","imdb_id":"tt1234567","type":"movie","name":"Original Film","year":"2026"}}""", headers = headers)
                }
                "subtitles.test" -> {
                    assertEquals("/subtitles/movie/tt1234567.json", request.url.encodedPath)
                    respond("""{"subtitles":[{"id":"one","lang":"en","label":"Original Film","url":"https://files.test/subtitle.srt"}]}""", headers = headers)
                }
                else -> error("Cross-ID lookup must not wait for optional ratings or the Plex server")
            }
        }
        withSearch(client, listOf(subtitle, metadata, ratings), configured = false) { _, features ->
            val identity = ApplePlaybackIdentity("42", "Original Film", null, MediaType.MOVIE, null, null, tmdbId = 42, year = 2026)
            val result = features.librarySubtitles(identity, "en", features.owner())
            assertEquals("https://files.test/subtitle.srt", result.results.single().url)
            assertNull(result.message)
            assertEquals(listOf("metadata.test/meta/movie/tmdb:42.json", "subtitles.test/subtitles/movie/tt1234567.json"), calls)
        }
    }

    @Test fun earlyEpisodePlaybackResolvesTheParentShowInsteadOfUsingItsPlexEpisodeKey() = runTest {
        val subtitle = InstalledAddon("https://subtitles.test/manifest.json", AddonManifest("subs", "OpenSubtitles v3", "1",
            resources = listOf("subtitles"), types = listOf("series")))
        val metadata = InstalledAddon("https://metadata.test/manifest.json", AddonManifest("meta", "Metadata", "1",
            resources = listOf("meta"), types = listOf("series"), idPrefixes = listOf("tmdb:")))
        val calls = mutableListOf<String>()
        val client = http { request ->
            calls += request.url.host + request.url.encodedPath
            when (request.url.host) {
                "plex.test" -> {
                    assertEquals("server-token", request.headers["X-Plex-Token"])
                    assertEquals("/library/metadata/10", request.url.encodedPath)
                    assertNull(request.url.parameters["includeExtras"])
                    respond("""{"MediaContainer":{"Metadata":[{"ratingKey":"10","type":"show","title":"Fixture Show","Guid":[{"id":"tmdb://42"}]}]}}""", headers = headers)
                }
                "metadata.test" -> {
                    assertNull(request.headers["X-Plex-Token"])
                    assertEquals("/meta/series/tmdb:42.json", request.url.encodedPath)
                    respond("""{"meta":{"id":"tmdb:42","imdb_id":"tt1234567","type":"series","name":"Fixture Show"}}""", headers = headers)
                }
                "subtitles.test" -> {
                    assertNull(request.headers["X-Plex-Token"])
                    assertEquals("/subtitles/series/tt1234567:2:3.json", request.url.encodedPath)
                    respond("""{"subtitles":[{"id":"one","lang":"en","label":"Fixture.Show.S02E03","url":"https://files.test/episode.srt"}]}""", headers = headers)
                }
                else -> error("Unexpected request")
            }
        }
        withSearch(client, listOf(subtitle, metadata), configured = false) { f, features ->
            f.preferences.setString("plex_server_url", "https://plex.test")
            f.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "server-token")
            val identity = ApplePlaybackIdentity("plex:episode:345", "Fixture Show", null, MediaType.SERIES, 2, 3,
                libraryProvider = "plex", libraryServerUrl = "https://plex.test", libraryEntryId = "10")
            // The repository uses real SQLite IO. Keep its bounded server lookup
            // on real time rather than auto-skipping eight seconds in runTest.
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                features.librarySubtitles(identity, "en", features.owner())
            }
            assertTrue(result.results.isNotEmpty(), "Subtitle lookup: ${result.message}; requests=$calls")
            assertEquals("https://files.test/episode.srt", result.results.single().url)
            assertEquals(3, calls.size)
        }
    }
}
