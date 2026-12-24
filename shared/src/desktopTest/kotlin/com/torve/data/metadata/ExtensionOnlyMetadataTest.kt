package com.torve.data.metadata

import com.torve.data.addon.*
import com.torve.data.ai.AiSuggestClient
import com.torve.data.ai.KeywordSearchService
import com.torve.data.network.HttpClientFactory
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.integrations.IntegrationStorageMode
import com.torve.domain.model.*
import com.torve.domain.repository.*
import com.torve.presentation.apple.AppleCatalogueDetail
import com.torve.presentation.search.ConfiguredSearchAiResolver
import com.torve.presentation.search.SearchFilter
import com.torve.presentation.search.searchAiPage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json
import kotlin.test.*

class ExtensionOnlyMetadataTest {
    @Test fun personalTrailerUsesTheMatchedMediaTypeAndFallsBackToEnglishTrailers() = runTest {
        val previous = ExtensionRuntimePolicy.userMetadataOnly
        ExtensionRuntimePolicy.userMetadataOnly = true
        val calls = mutableListOf<Pair<String, String?>>()
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            val language = request.url.parameters["language"]
            calls += path to language
            assertEquals("api.themoviedb.org", request.url.host)
            assertEquals("personal-fixture-key", request.url.parameters["api_key"])
            val payload = when {
                path == "/3/find/tt1234567" -> """{"movie_results":[{"id":55}],"tv_results":[{"id":42}]}"""
                path == "/3/tv/42/videos" && language == "de" ->
                    """{"results":[{"key":"Teaser00001","site":"YouTube","type":"Teaser"}]}"""
                path == "/3/tv/42/videos" && language == "en" ->
                    """{"results":[{"key":"invalid","site":"YouTube","type":"Trailer","official":true},
                       {"key":"Trailer0001","site":"YouTube","type":"Trailer","official":true}]}"""
                else -> error("Unexpected trailer lookup: $path")
            }
            respond(payload, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(HttpClientFactory.json) } }
        try {
            val api = TmdbApiClient(http, apiKeyProvider = { "personal-fixture-key" },
                resolvedHostProvider = { null }, allowPersonalCatalogueOnApple = true)
            val title = MediaItem("tt1234567", type = MediaType.SERIES, title = "Same name as a movie")
            assertEquals("Trailer0001", api.personalTrailer(title, "de-DE"))
            val expected = listOf<Pair<String, String?>>(
                "/3/find/tt1234567" to "de-DE", "/3/tv/42/videos" to "de", "/3/tv/42/videos" to "en",
            )
            assertEquals(expected, calls)
        } finally {
            http.close()
            ExtensionRuntimePolicy.userMetadataOnly = previous
        }
    }
    @Test fun documentaryUsesTheFullCatalogueEvenWhenSelectorsAndLatestComeFirst() = runTest {
        fun feed(id: String, vararg options: String, required: Boolean = false) =
            AddonCatalog("movie", "abcdef0.tmdb.$id", extra = listOf(AddonExtra("genre", required, options.toList()), AddonExtra("skip")))
        val installed = addon().let { it.copy(manifest = it.manifest.copy(catalogs = listOf(
            feed("year", "2026", "2025"), feed("language", "German"), feed("trending", "Week", "Day"),
            feed("latest", "Documentary", "Drama"), feed("top", "Top", "Documentary", "Comedy", required = true)))) }
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            assertTrue(path.contains("abcdef0.tmdb.top/genre=Documentary"))
            val year = if ("skip=20" in path) 1984 else 2012
            respond("""{"metas":[${(1..20).joinToString(",") { """{"id":"tt$year$it","name":"Doc $it","releaseInfo":"$year"}""" }}]}""")
        })
        try {
            val repo = ExtensionMetadataRepository(StubAddonRepository(listOf(installed)), StremioAddonClient(http, json), { "profile" }, { "en" })
            val genres = repo.genreCatalogues("movie")
            assertEquals(listOf("Documentary", "Comedy", "Drama"), genres.map { it.name })
            val first = repo.genrePage("movie", genres.first().id, 0)
            assertEquals(20, first.items.size)
            assertEquals(2012, first.items.first().year)
            val next = repo.genrePage("movie", genres.first().id, first.nextOffset)
            assertEquals(1984, next.items.first().year)
        } finally { http.close() }
    }

    @Test fun genreContinuationKeepsTheGenreAndUsesTheProvidersRawCursor() = runTest {
        val source = addon().let { it.copy(manifest = it.manifest.copy(catalogs = listOf(
            AddonCatalog("series", "browse", extra = listOf(AddonExtra("genre", options = listOf("Mystery")), AddonExtra("skip")))))) }
        val requests = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            requests += request.url.encodedPath
            val suffix = if (request.url.encodedPath.contains("skip=3")) "2" else "1"
            // A duplicate still counts toward the upstream cursor.
            respond("""{"metas":[{"id":"tt123456$suffix","type":"series","name":"Title $suffix"},{"id":"tt123456$suffix","type":"series","name":"Title $suffix"},{"id":"tt765432$suffix","type":"series","name":"Other $suffix"}]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val repo = ExtensionMetadataRepository(StubAddonRepository(listOf(source)), StremioAddonClient(http, json), { "profile" }, { "en" })
            val key = repo.genreCatalogues("tv").single().id
            val first = repo.genrePage("tv", key, 0)
            assertEquals(2, first.items.size); assertEquals(3, first.nextOffset); assertTrue(first.hasMore)
            val next = repo.genrePage("tv", key, first.nextOffset)
            assertEquals(6, next.nextOffset)
            assertTrue(next.items.none { later -> first.items.any { it.id == later.id } })
            assertTrue(requests.all { it.contains("genre=Mystery") })
            assertTrue(requests.last().contains("skip=3"))
        } finally { http.close() }
    }
    @Test fun genreRowsUseProviderDeclaredGenresAndFetchTheActualGenreCatalogue() = runTest {
        val manifest = addon().manifest.copy(catalogs = listOf(
            AddonCatalog("movie", "browse", extra = listOf(AddonExtra("genre", options = listOf("All", "Comedy", "Drama")))),
            AddonCatalog("series", "shows", genres = listOf("Mystery"))))
        val source = addon().copy(manifest = manifest)
        val installed = StubAddonRepository(listOf(source))
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        val http = HttpClient(MockEngine { request ->
            assertEquals("configured-tmdb-addon.baby-beamup.club", request.url.host)
            seen += request.url.encodedPath
            respond("""{"metas":[{"id":"tt1234567","type":"movie","name":"Provider comedy","genres":["Comedy"]}]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val repo = ExtensionMetadataRepository(installed, StremioAddonClient(http,json), { "profile" }, { "en" })
            val genres = repo.genreCatalogues("movie")
            assertEquals(listOf("Comedy", "Drama"), genres.map { it.name })
            assertEquals(listOf("Mystery"), repo.genreCatalogues("tv").map { it.name })
            val items = repo.genreItems("movie", genres.first().id)
            assertEquals("Provider comedy", items.single().title)
            assertTrue(35 in items.single().genreIds)
            assertTrue(seen.single().contains("genre=Comedy"))
            installed.enabled = emptyList()
            assertTrue(repo.genreCatalogues("movie").isEmpty())
            assertTrue(repo.genreItems("movie", genres.first().id).isEmpty())
            assertEquals(1, seen.size)
        } finally { http.close() }
    }
    @Test fun castIdentitiesSurviveOrderChangesWithoutAliasingAnotherActor() {
        fun members(names: List<String>) = StremioMeta("tt1234567", "movie", "Film", cast = names).toMediaItem().cast
        val original = members(listOf("Avery Rivers", "Blair Lake"))
        val reordered = members(listOf("Blair Lake", "Avery Rivers"))
        assertNotEquals(original[0].id, original[1].id)
        assertEquals(original[0].id, reordered[1].id)
        assertEquals(original[1].id, reordered[0].id)
        assertTrue(original.all { it.id < 0 })
    }

    @Test fun actorPagesUseOnlyTheSelectedInstalledProviderAndClearAcrossProfiles() = kotlinx.coroutines.runBlocking<Unit> {
        var owner = "first-profile"
        val provider = addon().let { it.copy(manifest = it.manifest.copy(id = "tmdb-addon", catalogs = listOf(
            AddonCatalog("movie", "tmdb.search", extra = listOf(AddonExtra("search"))),
            AddonCatalog("series", "tmdb.search", extra = listOf(AddonExtra("search")))))) }
        val installed = StubAddonRepository(listOf(provider))
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        val http = HttpClient(MockEngine { req ->
            assertEquals("configured-tmdb-addon.baby-beamup.club", req.url.host)
            seen += req.url.encodedPath
            val data = if (req.url.encodedPath.contains("/meta/"))
                """{"meta":{"id":"tmdb:42","type":"series","name":"Film","app_extras":{"cast":[{"name":"Avery Rivers","photo":"https://portrait.invalid/avery.jpg"}]}}}"""
            else if (req.url.encodedPath.contains("/catalog/movie/"))
                """{"metas":[{"id":"tt1234567","type":"movie","name":"Original Film"}]}"""
            else """{"metas":[{"id":"tt7654321","type":"series","name":"Original Show"}]}"""
            respond(data, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val repo = ExtensionMetadataRepository(installed, StremioAddonClient(http,json), { owner }, { "en" })
            val detail = repo.resolve(seed())
            val actor = detail.cast.single()
            assertEquals("Avery Rivers", repo.getPersonDetail(actor.id).name)
            assertEquals("https://portrait.invalid/avery.jpg", repo.getPersonDetail(actor.id).profilePath)
            assertEquals(setOf("Original Film", "Original Show"), repo.getPersonCredits(actor.id).map { it.title }.toSet())
            assertEquals(3, seen.size)
            owner = "second-profile"
            assertFailsWith<IllegalStateException> { repo.getPersonDetail(actor.id) }
            assertEquals(3, seen.size)
            installed.enabled = emptyList()
            assertFailsWith<IllegalStateException> { repo.getPersonCredits(actor.id) }
        } finally { http.close() }
    }
    private val json = Json { ignoreUnknownKeys = true }
    private fun addon(url: String = "https://configured-tmdb-addon.baby-beamup.club/german/manifest.json") = InstalledAddon(url,
        AddonManifest("user-meta", "User metadata", "1", resources = listOf("catalog", "meta"),
            types = listOf("movie", "series"), idPrefixes = listOf("tmdb:", "tt"),
            catalogs = listOf(AddonCatalog("movie", "tmdb.search", extra = listOf(AddonExtra("search"), AddonExtra("skip"))))))
    private fun seed(id: String = "tmdb:42") = MediaItem(id, tmdbId = 42, type = MediaType.SERIES,
        title = "Old English title", overview = "Old English plot", posterUrl = "https://old.invalid/poster")

    @Test fun legacyConsentAndAgeLookupCannotEnableAnyOperatorRequest() = runTest {
        val old = ExtensionRuntimePolicy.userMetadataOnly
        ExtensionRuntimePolicy.userMetadataOnly = true
        var requests = 0; var dns = 0
        val http = HttpClient(MockEngine { requests++; error("Operator request must never execute") })
        val prefs = object : PreferencesRepository {
            override suspend fun getString(key: String) = "true"
            override suspend fun setString(key: String, value: String) {}
            override suspend fun remove(key: String) {}
        }
        try {
            assertEquals(TmdbExtensionSelection(), prefs.tmdbExtensionSelection())
            val api = TmdbApiClient(http, { "legacy-key" }, { dns++; null }, requestAllowed = { true })
            assertFailsWith<TmdbExtensionDisabledException> { api.searchMulti("film") }
            assertFailsWith<TmdbExtensionDisabledException> { api.getMovieDetail(42) }
            assertFailsWith<TmdbExtensionDisabledException> { api.titleCompletions("film") }
            assertFailsWith<TmdbExtensionDisabledException> { api.getWatchProviderLogosFromBackend("https://api.torve.app", "movie", "US") }
            assertEquals(0, requests); assertEquals(0, dns)
        } finally { http.close(); ExtensionRuntimePolicy.userMetadataOnly = old }
    }

    @Test fun personalAppleKeyRunsRankedSearchThroughTheRealTmdbTransport() = runTest {
        val old = ExtensionRuntimePolicy.userMetadataOnly
        ExtensionRuntimePolicy.userMetadataOnly = true
        var configured = true
        val requests = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            requests += path
            assertEquals("api.themoviedb.org", request.url.host)
            assertEquals("personal-fixture-key", request.url.parameters["api_key"])
            val body = when (path) {
                "/3/search/keyword" -> {
                    assertEquals("christmas", request.url.parameters["query"])
                    """{"page":1,"total_pages":1,"total_results":1,"results":[{"id":207, "name":"christmas"}]}"""
                }
                "/3/discover/movie" -> {
                    val page = request.url.parameters["page"]!!.toInt()
                    assertEquals("207", request.url.parameters["with_keywords"])
                    assertEquals("vote_average.desc", request.url.parameters["sort_by"])
                    """{"page":$page,"total_pages":5,"total_results":100,"results":[{"id":$page,"title":"Fixture $page","adult":false}]}"""
                }
                else -> error("Unexpected request to $path")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            install(ContentNegotiation) { json(HttpClientFactory.json) }
        }
        try {
            val api = TmdbApiClient(
                http, apiKeyProvider = { "personal-fixture-key" },
                resolvedHostProvider = { null }, requestAllowed = { configured },
                allowPersonalCatalogueOnApple = true,
            )
            val repo = MetadataRepositoryImpl(api)
            val service = KeywordSearchService(AiSuggestClient(http), repo)
            val prefs = object : PreferencesRepository {
                override suspend fun getString(key: String): String? = null
                override suspend fun setString(key: String, value: String) = Unit
                override suspend fun remove(key: String) = Unit
            }
            val secrets = object : IntegrationSecretStore {
                override suspend fun get(key: IntegrationSecretKey, subKey: String?): String? =
                    error("A catalogue-only query must not look up an AI provider key")
                override suspend fun put(key: IntegrationSecretKey, value: String, subKey: String?) = Unit
                override suspend fun remove(key: IntegrationSecretKey, subKey: String?) = Unit
                override suspend fun setStorageMode(key: IntegrationSecretKey, mode: IntegrationStorageMode) = Unit
                override suspend fun getStorageMode(key: IntegrationSecretKey) = IntegrationStorageMode.DEVICE_ONLY
                override suspend fun clearAllSecrets() = Unit
            }
            val resolver = ConfiguredSearchAiResolver(service, prefs, secrets,
                personalCatalogueSearch = service, personalCatalogueConfigured = { configured })
            val plan = resolver.resolve("top 100 christmas movies")
            assertEquals(100, plan.requestedResultCount)
            assertTrue(plan.usesPersonalTmdbCatalogue)
            assertEquals("movie", plan.mediaType)
            val first = repo.searchAiPage(plan, SearchFilter(), 1)
            val second = repo.searchAiPage(plan, SearchFilter(), 2)
            assertEquals(listOf("Fixture 1", "Fixture 2"), (first.items + second.items).map { it.title })
            assertEquals(5, first.totalPages)
            configured = false
            assertFailsWith<TmdbExtensionDisabledException> { api.searchKeywords("winter") }
            assertEquals(listOf("/3/search/keyword", "/3/discover/movie", "/3/discover/movie"), requests)
        } finally { http.close(); ExtensionRuntimePolicy.userMetadataOnly = old }
    }

    @Test fun configuredCatalogueAndPaginationUseOnlyTheUsersExactUrl() = runTest {
        val old = ExtensionRuntimePolicy.userMetadataOnly
        ExtensionRuntimePolicy.userMetadataOnly = true
        val urls = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            urls += request.url.toString()
            val offset = if (request.url.encodedPath.contains("skip=100")) 100 else 0
            respond(json.encodeToString(StremioCatalogResponse.serializer(), StremioCatalogResponse((offset until offset+100).map {
                StremioMeta("tmdb:$it", "movie", "Title $it", poster = "https://image.tmdb.org/t/p/w342/$it.jpg", imdbRating = "8.2") })))
        })
        try {
            val client = StremioAddonClient(http, json, nativeCatalogueBaseUrl = "https://api.torve.app/apple-metadata/v1")
            val rows = listOf(0,100).flatMap { offset -> client.fetchCatalog("https://configured-tmdb-addon.baby-beamup.club/german", "movie", "tmdb.language", skip = offset).metas }
            assertEquals(200, rows.size); assertEquals(200, rows.map { it.id }.distinct().size)
            assertTrue(rows.all { it.toMediaItem().ratings?.imdbScore == 8.2f })
            assertTrue(urls.all { it.startsWith("https://configured-tmdb-addon.baby-beamup.club/german/catalog/") })
            assertTrue(urls.last().endsWith("skip=100.json"))
            assertNull(nativeCatalogueId("https://aiostreams.example/config", "78de3b0.tmdb.language"))
        } finally { http.close(); ExtensionRuntimePolicy.userMetadataOnly = old }
    }

    @Test fun metadataProviderOwnsLocalizedTextArtworkRatingsAndLongSeasons() = runTest {
        val http = HttpClient(MockEngine { request ->
            assertEquals("/german/meta/series/tmdb:42.json", request.url.encodedPath)
            val meta = StremioMeta("tmdb:42", "series", "Deutscher Titel", description = "Deutsche Handlung",
                poster = "https://image.tmdb.org/poster.jpg", logo = "https://image.tmdb.org/logo.png", imdbRating = "8.7",
                cast = listOf("Actor"), videos = (1..134).map { StremioVideo("tmdb:42:31:$it", "Episode $it", 31, it, overview = "Story $it") })
            respond(json.encodeToString(StremioMetaResponse.serializer(), StremioMetaResponse(meta)))
        })
        try {
            val repo = ExtensionMetadataRepository(StubAddonRepository(listOf(addon())), StremioAddonClient(http,json), { "profile-a" }, { "de" })
            val detail = repo.resolve(seed())
            assertEquals("Deutscher Titel", detail.title); assertEquals("Deutsche Handlung", detail.overview)
            assertEquals("https://image.tmdb.org/poster.jpg", detail.posterUrl)
            assertEquals("https://image.tmdb.org/logo.png", detail.logoUrl); assertEquals(8.7f, detail.ratings?.imdbScore)
            assertEquals("Actor",detail.cast.single().name); assertEquals(134, detail.seasons.single().episodes.size)
            assertEquals("Story 134", repo.getSeasonDetail(42,31).episodes.last().overview)
            assertEquals(1,http.engine.let { (it as MockEngine).requestHistory.size })
        } finally { http.close() }
    }

    @Test fun cachesAreScopedToAccountLanguageAndInstalledConfigurationAndDisableImmediately() = runTest {
        var owner = "one"; var locale = "en"; var requests = 0
        val installed = StubAddonRepository(listOf(addon()))
        val http = HttpClient(MockEngine { request -> requests++
            respond("""{"meta":{"id":"tmdb:42","type":"series","name":"Provider title","description":"Provider plot"}}""") })
        try {
            val repo = ExtensionMetadataRepository(installed,StremioAddonClient(http,json),{ owner },{ locale })
            repo.resolve(seed()); repo.resolve(seed()); assertEquals(1,requests)
            locale="de"; repo.resolve(seed()); assertEquals(2,requests)
            owner="two"; repo.resolve(seed()); assertEquals(3,requests)
            installed.enabled=listOf(addon("https://configured-tmdb-addon.baby-beamup.club/changed/manifest.json"))
            repo.resolve(seed()); assertEquals(4,requests)
            installed.enabled=emptyList(); assertEquals(seed(),repo.resolve(seed())); assertTrue(repo.cached(listOf("42"),"tv",locale).isEmpty())
            assertNull(repo.presentation("tt1234567","movie")); assertTrue(repo.getHomeShelves().isEmpty())
            assertTrue(repo.searchMulti("film").isEmpty()); assertEquals(4,requests)
        } finally { http.close() }
    }

    @Test fun knownImdbAliasesAreAcceptedButArbitraryRedirectsAreRejected() = runTest {
        val selected=seed().copy(imdbId="tt1234567")
        val provider=addon().copy(manifest=addon().manifest.copy(idPrefixes=listOf("tt")))
        val good=AppleCatalogueDetail.resolve(selected,listOf(provider), { _,_,id ->
            assertEquals("tt1234567",id); StremioMeta(id,"series","German") },{ error("No operator enrichment") },extensionAuthoritative=true)
        assertEquals(selected.id,good.id);assertEquals("German",good.title)
        val bad=AppleCatalogueDetail.resolve(selected,listOf(provider),{ _,_,_ -> StremioMeta("tt9999999","series","Wrong") },{ null },extensionAuthoritative=true)
        assertEquals(selected,bad)
    }

    @Test fun realTmdbExtensionResponseKeepsAllEpisodesAndAcceptsOnlyVerifiedImdbMapping() = runTest {
        // This is the public provider's actual response shape: IMDb request, TMDB result ID, videos named `name`.
        val payload = java.io.File("../build/apple-metadata-deploy/user-tmdb-daily-show.json").readText()
        assertTrue(payload.toByteArray().size > 2_000_000)
        val parsed = json.decodeFromString<StremioMetaResponse>(payload).meta!!
        assertEquals("tmdb:2224", parsed.id); assertEquals("tt0115147", parsed.imdbId)
        val http = HttpClient(MockEngine { request ->
            respond(if (request.url.encodedPath.contains("/catalog/")) "{\"metas\":[" + json.parseToJsonElement(payload).let { (it as kotlinx.serialization.json.JsonObject)["meta"].toString() } + "]}" else payload)
        })
        try {
            val installed = addon().copy(manifest=addon().manifest.copy(idPrefixes=listOf("tt")))
            val repo=ExtensionMetadataRepository(StubAddonRepository(listOf(installed)),StremioAddonClient(http,json),{"one"},{"en"})
            val item=repo.presentation("tt0115147","tv")!!
            assertEquals("tt0115147",item.id); assertEquals(2224,item.tmdbId)
            assertTrue(item.seasons.sumOf { it.episodes.size } > 4000)
            assertTrue(item.seasons.flatMap { it.episodes }.all { it.name.isNotBlank() })
            assertNotNull(item.logoUrl); assertNotNull(item.ratings?.imdbScore)
            val catalogue=StremioAddonClient(http,json).fetchCatalog("https://configured.example/en", "series", "tmdb.search", search="The Daily Show", failOnError=true)
            assertEquals(1,catalogue.metas.size)
            assertTrue(catalogue.metas.single().videos.size > 4000)
        } finally { http.close() }
    }

    @Test fun sparseSavedNumericTitleUsesTheExtensionsTmdbPrefix() = runTest {
        val requests = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            requests += request.url.encodedPath
            respond("""{"meta":{"id":"tmdb:334541","type":"movie","name":"Manchester by the Sea","description":"Provider synopsis","background":"https://images.example/backdrop.jpg"}}""")
        })
        try {
            val repo = ExtensionMetadataRepository(StubAddonRepository(listOf(addon())), StremioAddonClient(http,json), { "one" }, { "en" })
            val sparse = MediaItem("334541", type = MediaType.MOVIE, title = "Manchester by the Sea")
            val detail = repo.resolve(sparse)
            assertEquals(sparse.id, detail.id)
            assertEquals("Provider synopsis", detail.overview)
            assertEquals("https://images.example/backdrop.jpg", detail.backdropUrl)
            assertEquals(listOf("/german/meta/movie/tmdb:334541.json"), requests)
        } finally { http.close() }
    }

    @Test fun slowTitleDoesNotBlockAnotherTitleOrCachedReadsAndDuplicateRequestsCoalesce() = runTest {
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val http = HttpClient(MockEngine { request ->
            val id = request.url.encodedPath.substringAfterLast('/').removeSuffix(".json")
            if (id == "tt1000001") { calls.incrementAndGet(); entered.complete(Unit); release.await() }
            respond("""{"meta":{"id":"$id","type":"movie","name":"Provider $id","description":"Plot $id"}}""")
        })
        try {
            val repo = ExtensionMetadataRepository(StubAddonRepository(listOf(addon())), StremioAddonClient(http,json), { "one" }, { "en" })
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val cached = repo.presentation("tt1000003", "movie")
                val slow = async { repo.presentation("tt1000001", "movie") }
                entered.await()
                val duplicate = async { repo.presentation("tt1000001", "movie") }
                try {
                    val fast = kotlinx.coroutines.withTimeoutOrNull(1000) { repo.presentation("tt1000002", "movie") }
                    assertNotNull(fast, "An unrelated extension request must not queue behind the slow title")
                    assertEquals(cached, kotlinx.coroutines.withTimeoutOrNull(1000) { repo.cached(listOf("tt1000003"), "movie", "en").single() })
                } finally { release.complete(Unit) }
                assertEquals(slow.await(), duplicate.await())
                assertEquals(1, calls.get(), "Concurrent consumers of one title share its request")
            }
        } finally { release.complete(Unit); http.close() }
    }

    @Test fun pendingResponseCannotSurviveAnUninstallAndCancelledConsumerDoesNotCancelAnother() = runTest {
        val installed = StubAddonRepository(listOf(addon()))
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val http = HttpClient(MockEngine {
            entered.complete(Unit); release.await()
            respond("""{"meta":{"id":"tt1000001","type":"movie","name":"Provider title","description":"Provider synopsis"}}""")
        })
        try {
            val repo = ExtensionMetadataRepository(installed, StremioAddonClient(http,json), { "one" }, { "en" })
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val first = async { repo.presentation("tt1000001", "movie") }
                entered.await()
                val second = async { repo.resolve(MediaItem("tt1000001", type=MediaType.MOVIE, title="Saved title")) }
                first.cancel()
                // One caller leaving must not cancel the shared request. Uninstall still invalidates it.
                installed.enabled = emptyList()
                release.complete(Unit)
                assertEquals("Saved title", second.await().title)
                assertTrue(repo.cached(listOf("tt1000001"), "movie", "en").isEmpty())
            }
        } finally { release.complete(Unit); http.close() }
    }

    @Test fun selectedCatalogueSourceBypassesASlowProxyAndLanguageInstancesNeverShareDetails() = runTest {
        val english = addon("https://configured.example/en/manifest.json").copy(priority=0)
        val german = addon("https://configured.example/de/manifest.json").copy(priority=2)
        val proxy = addon("https://slow-proxy.example/manifest.json").copy(priority=1)
        val urls = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            urls += request.url.toString()
            assertNotEquals("slow-proxy.example",request.url.host)
            val locale = request.url.encodedPath.substringBefore("/meta").removePrefix("/")
            respond("""{"meta":{"id":"tmdb:42","type":"series","name":"Title $locale","description":"Plot $locale","videos":[{"id":"tmdb:42:1:1","season":1,"episode":1,"name":"Episode $locale"}]}}""")
        })
        try {
            val repo = ExtensionMetadataRepository(StubAddonRepository(listOf(english,proxy,german)),StremioAddonClient(http,json),{"one"},{"de"})
            fun selected(addon:InstalledAddon) = seed().copy(metadataSourceKey=com.torve.domain.player.MediaIdentityFactory.stableHash(addon.manifestUrl))
            val de=repo.resolve(selected(german));val en=repo.resolve(selected(english));val again=repo.resolve(selected(german))
            assertEquals("Title de",de.title);assertEquals("Title en",en.title);assertEquals(de,again)
            assertEquals("Episode de",de.seasons.single().episodes.single().name)
            assertEquals(2,urls.size)
            assertTrue(urls[0].contains("/de/meta/"));assertTrue(urls[1].contains("/en/meta/"))
        } finally { http.close() }
    }

    @Test fun configuredReturnImdbIdNormalizesATmdbRequestWithoutLosingItsPlaybackIdentity() = runTest {
        val payload = checkNotNull(javaClass.getResourceAsStream("/metadata/manchester-return-imdb.json")).bufferedReader().use { it.readText() }
        val meta=json.decodeFromString<StremioMetaResponse>(payload).meta!!
        assertEquals("tt4034228",meta.id);assertEquals(meta.id,meta.imdbId)
        val urls=mutableListOf<String>()
        val http=HttpClient(MockEngine { request -> urls+=request.url.encodedPath;respond(payload) })
        try {
            val repo=ExtensionMetadataRepository(StubAddonRepository(listOf(addon())),StremioAddonClient(http,json),{"one"},{"en"})
            val sparse=MediaItem("334541",type=MediaType.MOVIE,title="Manchester by the Sea")
            val detail=repo.resolve(sparse)
            assertEquals("334541",detail.id);assertEquals(334541,detail.tmdbId);assertEquals("tt4034228",detail.imdbId)
            assertEquals(meta.description,detail.overview);assertEquals(meta.background,detail.backdropUrl)
            assertEquals("Casey Affleck",detail.cast.first().name)
            assertEquals(listOf("/german/meta/movie/tmdb:334541.json"),urls)
            assertEquals(meta.description,repo.presentation("tt4034228","movie")?.overview)
            assertEquals(1,urls.size)
        } finally { http.close() }
    }

    @Test fun tmdbDetailFallbackCannotBecomeAnImdbBadgeOnThePosterOrDetail() = runTest {
        val old = ExtensionRuntimePolicy.userMetadataOnly
        ExtensionRuntimePolicy.userMetadataOnly = true
        val provider = addon().let { it.copy(manifest = it.manifest.copy(id = "tmdb-addon")) }
        val installed = StubAddonRepository(listOf(provider))
        val http = HttpClient(MockEngine { request ->
            if (request.url.host == "installed.example") {
                respond("""{"meta":{"id":"tt34691287","type":"movie","name":"In a Holidaze","imdbRating":"5.6"}}""")
            } else respond("""{"meta":{"id":"tt34691287","imdb_id":"tt34691287","type":"movie","name":"In a Holidaze","imdbRating":"6.2"}}""")
        })
        try {
            val seed = StremioMeta("tt34691287", "movie", "In a Holidaze", imdbRating = "6.3")
                .toCatalogueMediaItem(provider.manifest.id).copy(metadataSourceKey =
                    com.torve.domain.player.MediaIdentityFactory.stableHash(provider.manifestUrl))
            val repo = ExtensionMetadataRepository(installed, StremioAddonClient(http,json), { "one" }, { "en" })
            assertNull(repo.ratings(seed).ratings?.imdbScore)
            assertNull(repo.resolve(seed.copy(ratings = MediaRatings(imdbScore = 6.2f))).ratings?.imdbScore)
            assertEquals(6.3f, repo.resolve(seed).ratings?.tmdbScore)
            var requests = 0
            val personal = ExtensionMetadataRepository(installed, StremioAddonClient(http,json), { "one" }, { "en" },
                personalImdbRating = { imdb, type ->
                    requests++
                    assertEquals("tt34691287", imdb); assertEquals(MediaType.MOVIE, type)
                    MediaRatings(imdbScore = 5.6f, imdbVotes = 8554)
                })
            val card = personal.ratings(seed)
            val detail = personal.resolve(seed)
            assertEquals(card.ratings, detail.ratings)
            assertEquals(5.6f, detail.ratings?.imdbScore)
            assertEquals(8554, detail.ratings?.imdbVotes)
            assertEquals(1, requests)
            installed.enabled = listOf(provider, addon("https://installed.example/my/config/manifest.json").let {
                it.copy(manifest = it.manifest.copy(id = "com.linvo.cinemeta")) })
            assertEquals(5.6f, repo.ratings(seed).ratings?.imdbScore)
        } finally { http.close(); ExtensionRuntimePolicy.userMetadataOnly = old }
    }

    @Test fun ratingOnlyExtensionOverridesMetadataUsingOnlyItsInstalledConfiguredUrl() = runTest {
        val calls = mutableListOf<String>()
        val rating = InstalledAddon("https://ratings-user.example/config/manifest.json", AddonManifest("imdb.ratings.local", "IMDb Ratings", "1",
            resources=listOf("stream"), types=listOf("movie","series")))
        val installed = StubAddonRepository(listOf(addon(), rating))
        val http = HttpClient(MockEngine { req ->
            calls += req.url.toString()
            if (req.url.host == "ratings-user.example") respond("""{"streams":[{"name":"IMDb Rating","description":"IMDb: 9.2/10 (21,386 votes)","externalUrl":"https://www.imdb.com/title/tt45368240/"}]}""")
            else respond("""{"meta":{"id":"tmdb:42","imdb_id":"tt45368240","type":"movie","name":"Deutscher Titel","imdbRating":"7.9"}}""")
        })
        try {
            val repo = ExtensionMetadataRepository(installed, StremioAddonClient(http,json), { "one" }, { "de" })
            val selected = seed().copy(type=MediaType.MOVIE)
            val detail = repo.resolve(selected)
            assertEquals(9.2f,detail.ratings?.imdbScore); assertEquals(21386,detail.ratings?.imdbVotes)
            assertEquals("Deutscher Titel",detail.title); assertEquals(selected.id,detail.id)
            assertTrue(calls.contains("https://ratings-user.example/config/stream/movie/tt45368240.json"))
            assertEquals(2,calls.size)
            repo.resolve(selected); assertEquals(2,calls.size)
            installed.enabled=listOf(addon())
            assertEquals(7.9f,repo.resolve(selected).ratings?.imdbScore)
            assertEquals(3,calls.size)
        } finally { http.close() }
    }

    @Test fun knownImdbCardUsesOnlyRatingsFeedAndScopesItsCacheToProfileLanguageAndConfiguration() = runTest {
        var owner="one";var locale="en";var count=0
        val rating = InstalledAddon("https://ratings-user.example/config/manifest.json", AddonManifest("imdb.ratings.local", "IMDb Ratings", "1",resources=listOf("stream")))
        val installed=StubAddonRepository(listOf(rating))
        val http=HttpClient(MockEngine { req ->
            assertTrue(req.url.encodedPath.startsWith("/config/stream/"));count++
            respond("""{"streams":[{"description":"IMDb: 9.2/10","externalUrl":"https://www.imdb.com/title/tt45368240/"}]}""")
        })
        try {
            val repo=ExtensionMetadataRepository(installed,StremioAddonClient(http,json),{owner},{locale})
            val item=MediaItem("tt45368240",type=MediaType.MOVIE,title="Seed",ratings=MediaRatings(imdbScore=7.9f))
            assertEquals(9.2f,repo.ratings(item).ratings?.imdbScore);repo.ratings(item);assertEquals(1,count)
            owner="two";repo.ratings(item);assertEquals(2,count)
            locale="de";repo.ratings(item);assertEquals(3,count)
            installed.enabled=listOf(rating.copy(manifest=rating.manifest.copy(version="2")));repo.ratings(item);assertEquals(4,count)
            installed.enabled=emptyList();assertEquals(item,repo.ratings(item));assertEquals(4,count)
        } finally { http.close() }
    }

    @Test fun personalTmdbSearchCardsPreserveTmdbScoreAndUseTheConfiguredImdbFeed() = runTest {
        var linked = 0
        val rating = InstalledAddon("https://ratings-user.example/config/manifest.json",
            AddonManifest("imdb.ratings.local", "IMDb Ratings", "1", resources = listOf("stream")))
        val installed = StubAddonRepository(listOf(rating))
        val http = HttpClient(MockEngine { request ->
            assertEquals("ratings-user.example", request.url.host)
            assertEquals("/config/stream/movie/tt45368240.json", request.url.encodedPath)
            respond("""{"streams":[{"description":"IMDb: 9.2/10","externalUrl":"https://www.imdb.com/title/tt45368240/"}]}""")
        })
        try {
            val repo = ExtensionMetadataRepository(installed, StremioAddonClient(http, json), { "one" }, { "en" },
                personalTmdbImdbId = { item -> assertEquals(42, item.tmdbId); linked++; "tt45368240" })
            val seed = MediaItem("42", tmdbId = 42, type = MediaType.MOVIE, title = "Search title", ratings = MediaRatings(tmdbScore = 6.1f))
            val result = repo.ratings(seed)
            assertEquals("tt45368240", result.imdbId)
            assertEquals(6.1f, result.ratings?.tmdbScore)
            assertEquals(9.2f, result.ratings?.imdbScore)
            assertEquals(seed.copy(imdbId = result.imdbId, ratings = result.ratings), result)
            installed.enabled = emptyList()
            assertEquals(seed, repo.ratings(seed))
            assertEquals(1, linked)
        } finally { http.close() }
    }

    private class StubAddonRepository(var enabled: List<InstalledAddon>) : AddonRepository {
        override suspend fun installAddon(
            url: String, enabled: Boolean, priority: Int?, serverId: String?,
            syncedAt: Long?, installedFrom: String,
        ): InstalledAddon = error("not used")
        override suspend fun removeAddon(manifestUrl: String) {}
        override suspend fun getInstalledAddons(): List<InstalledAddon> = enabled
        override suspend fun getEnabledAddons(): List<InstalledAddon> = enabled
        override suspend fun toggleAddon(manifestUrl: String, enabled: Boolean) {}
        override suspend fun reorderAddons(orderedUrls: List<String>) {}
        override suspend fun getManifest(url: String) = error("not used")
        override suspend fun getAddon(manifestUrl: String): InstalledAddon? = null
        override suspend fun markAddonSynced(
            manifestUrl: String, serverId: String, syncedAt: Long?, installedFrom: String,
        ) {}
        override suspend fun syncRemoteState(
            manifestUrl: String, serverId: String, enabled: Boolean,
            priority: Int, syncedAt: Long, installedFrom: String,
        ) {}
        override suspend fun clearSyncMetadata() {}
        override suspend fun setAddonConfigId(manifestUrl: String, configId: String?) {}
    }

}
