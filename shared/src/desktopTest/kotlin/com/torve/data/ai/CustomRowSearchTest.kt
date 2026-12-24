package com.torve.data.ai

import com.torve.data.addon.ExtensionRuntimePolicy
import com.torve.data.metadata.TmdbKeyword
import com.torve.data.metadata.loadCustomRowCatalogue
import com.torve.data.metadata.loadCustomSectionPage
import com.torve.domain.model.CustomSection
import com.torve.domain.model.CustomSectionFilters
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.PagedResult
import com.torve.domain.repository.MetadataRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CustomRowSearchTest {
    @Test fun catalogueAiSearchUsesExactThemeGenreAndOptionalRankedCount() = runTest {
        service("", expectAi = false) { method, query ->
            assertEquals("searchKeywords", method)
            assertEquals("christmas", query)
            listOf(TmdbKeyword(8, "christmas horror"), TmdbKeyword(42, "christmas"))
        }.use { fixture ->
            val broad = fixture.search.searchWithAi(AiProvider.CHATGPT, "fixture", "christmas themed comedies")
            assertEquals(listOf(35), broad.genreIds)
            assertEquals(listOf(42), broad.keywordIds)
            assertEquals(null, broad.mediaType)
            assertEquals(null, broad.requestedResultCount)
            val ranked = fixture.search.searchWithAi(AiProvider.CHATGPT, "fixture", "christmas top 100 films")
            assertEquals("movie", ranked.mediaType)
            assertEquals("vote_average.desc", ranked.sortBy)
            assertEquals(100, ranked.requestedResultCount)
            assertEquals(null, ranked.minRating)
        }
    }

    @Test fun personalAppleCatalogueUsesAndroidKeywordSearchWithoutWaitingForAi() = runTest {
        val original = ExtensionRuntimePolicy.userMetadataOnly
        ExtensionRuntimePolicy.userMetadataOnly = true
        try {
            service("", expectAi = false) { method, term ->
                assertEquals("searchKeywords", method)
                assertEquals("Christmas", term)
                listOf(TmdbKeyword(65, "christmas"))
            }.use { fixture ->
                val result = fixture.search.searchIndexedCatalogue(AiProvider.CHATGPT, "fixture", "Christmas themed comedies")
                assertEquals(listOf(65), result.keywordIds)
                assertEquals(listOf(35), result.genreIds)
                assertEquals(null, result.mediaType)
                assertEquals(null, result.requestedResultCount)
            }
        } finally {
            ExtensionRuntimePolicy.userMetadataOnly = original
        }
    }

    @Test fun broadAppleAiSearchKeepsVerifiedChristmasComediesAcrossMediaTypes() = runTest {
        val movies = listOf(
            "Home Alone" to 1990,
            "Elf" to 2003,
            "Scrooged" to 1988,
            "Jingle All the Way" to 1996,
            "The Santa Clause" to 1994,
            "Bad Santa" to 2003,
            "National Lampoon’s Christmas Vacation" to 1989,
            "The Muppet Christmas Carol" to 1992,
            "Trading Places" to 1983,
            "Spirited" to 2022,
            "Arthur Christmas" to 2011,
            "The Night Before" to 2015,
        ).mapIndexed { index, (title, year) -> movie("fixture:$index", title, year) }
        val shows = listOf(
            movie("fixture:series-1", "Dash & Lily", 2020).copy(type = MediaType.SERIES),
            movie("fixture:series-2", "Home for Christmas", 2019).copy(type = MediaType.SERIES),
        )
        val titles = movies + shows
        val candidates = movies.map { AiSpecificTitle(it.title, it.year, "movie") } +
            shows.map { AiSpecificTitle(it.title, it.year, "tv") }
        val response = Json.encodeToString(AiSuggestResult.serializer(), AiSuggestResult(
            mode = "specific", title = "Christmas Comedies", specificTitles = candidates + candidates.first(),
        ))
        val catalogue = titles.associate { item ->
            item.title to when (item.title) {
                "Scrooged" -> item.copy(year = 1970)
                "Bad Santa" -> item.copy(type = MediaType.SERIES)
                else -> item.copy(title = item.title.replace('’', '\''))
            }
        }
        val queries = mutableListOf<String>()
        val query = "Christmas themed comedies"
        val original = ExtensionRuntimePolicy.userMetadataOnly
        ExtensionRuntimePolicy.userMetadataOnly = true
        try {
            service(response, inspectRequest = { request ->
                assertEquals(query, request.messages.last().content)
                assertTrue(request.messages.first().content.contains("a substantial list of confident matches"))
                assertTrue(request.messages.first().content.contains("include both types"))
                assertTrue(request.maxTokens > 500)
            }) { method, title ->
                assertEquals("searchMulti", method)
                queries += title
                listOf(catalogue.getValue(title))
            }.use { fixture ->
                val result = fixture.search.searchWithAi(AiProvider.CHATGPT, "fixture", query)

                assertEquals("specific", result.mode)
                assertEquals(catalogue.filterKeys { it !in setOf("Scrooged", "Bad Santa") }.values.toList(), result.resolvedItems)
                assertEquals(titles.map { it.title }, queries)
            }
        } finally {
            ExtensionRuntimePolicy.userMetadataOnly = original
        }
    }

    @Test fun aiSelectsTheChristmasTitlesWithoutAKeywordLookup() = runTest {
        val klaus = movie("provider:klaus", "Klaus", 2019)
        val response = """{"title":"Christmas movies","keywordTerms":["winter"],"specificTitles":[{"title":"Klaus","year":2019,"mediaType":"movie"}]}"""
        service(response) { method, query ->
            assertEquals("searchMulti", method)
            assertEquals("Klaus", query)
            listOf(klaus.copy(id = "wrong-year", year = 1990), klaus)
        }.use { fixture ->
            val result = fixture.search.searchForCustomRow(AiProvider.CHATGPT, "fixture", "Christmas movies")
            assertEquals(listOf(klaus.id), result.catalogueTitles.map { it.id })
            assertEquals(emptyList(), result.keywordIds)
            assertEquals("ai", result.sortBy)
        }
    }

    @Test fun appleThemeSearchPublishesCatalogueMatchesBeforeTheAiCompletes() = runTest {
        val homeAlone = movie("tt0099785", "Kevin – Allein zu Haus", 1990)
        val elf = movie("tt0319343", "Elf", 2003).copy(genreIds = listOf(35), overview = "A comedy set at Christmas.")
        val christmasVacation = movie("tt0097958", "National Lampoon's Christmas Vacation", 1989)
        val vacationDetail = christmasVacation.copy(genreIds = listOf(35))
        val unrelated = elf.copy(id = "other", title = "Unrelated", overview = "")
        val response = """{"title":"Christmas Comedies","specificTitles":[["Home Alone",1990,"movie","tt0099785"]]}"""
        val providerGate = CompletableDeferred<Unit>()
        val first = CompletableDeferred<List<MediaItem>>()
        val original = ExtensionRuntimePolicy.userMetadataOnly
        ExtensionRuntimePolicy.userMetadataOnly = true
        try {
            service(response, beforeResponse = { providerGate.await() }) { method, query ->
                when (method) {
                    "searchMultiPaged" -> {
                        assertEquals("Christmas", query)
                        PagedResult(listOf(elf, christmasVacation, unrelated), 1, 1, 3)
                    }
                    "findByImdbId" -> {
                        when (query) {
                            homeAlone.id -> homeAlone
                            vacationDetail.id -> vacationDetail
                            else -> error("Unexpected identity: $query")
                        }
                    }
                    else -> error("Unexpected lookup: $method")
                }
            }.use { fixture ->
                val search = async {
                    fixture.search.searchWithAi(AiProvider.CHATGPT, "fixture", "Christmas themed comedies") {
                        first.complete(it.resolvedItems)
                    }
                }
                assertEquals(listOf(elf, vacationDetail), first.await())
                assertTrue(!search.isCompleted)
                providerGate.complete(Unit)
                assertEquals(listOf(homeAlone, elf, vacationDetail), search.await().resolvedItems)
            }
        } finally {
            providerGate.complete(Unit)
            ExtensionRuntimePolicy.userMetadataOnly = original
        }
    }

    @Test fun rankedXmasCustomSectionVerifiesOneHundredAndRejectsHorror() = runTest {
        val query = "top 100 xmas movies, no horror, feel good only"
        val candidates = (0..101).map { index ->
            movie("fixture:$index", "Fixture $index", 2000).copy(genreIds = listOf(if (index == 0) 27 else 35))
        }
        val titles = candidates.joinToString(",") { """["${it.title}",${it.year},"movie"]""" }
        val response = """{"title":"Feel-good Christmas movies","specificTitles":[$titles]}"""
        val catalogue = candidates.associateBy { it.title }
        service(response, inspectRequest = { request ->
            assertEquals(query, request.messages.last().content)
            assertTrue(request.messages.first().content.contains("Honor an explicit result count"))
        }, expectedTimeoutMs = 60_000L) { method, title ->
            assertEquals("searchMulti", method)
            listOf(catalogue.getValue(title))
        }.use { fixture ->
            val result = fixture.search.searchForCustomRow(AiProvider.CHATGPT, "fixture", query)
            assertEquals(candidates.drop(1).take(100).map { it.id }, result.catalogueTitles.map { it.id })
            val section = CustomSection("winter", "Viky Xmas", filters = result.customRowFilters())
            val page = fixture.repo.loadCustomSectionPage(section, 1)
            assertEquals(candidates.drop(1).take(100), page.items)
            assertEquals(100, page.totalResults)
            assertEquals(1, page.totalPages)
        }
    }

    @Test fun chronologicalOrderSurvivesLookupCompletionOrderSavingAndReloading() = runTest {
        val captainAmerica = movie("tt0458339", "Captain America: The First Avenger", 2011, rating = 6.9)
        val captainMarvel = movie("tmdb:299537", "Captain Marvel", 2019, rating = 6.8)
        val ironMan = movie("tt0371746", "Iron Man", 2008, rating = 7.9)
        val response = """{"title":"MCU chronology","specificTitles":[
            {"title":"Captain America: The First Avenger","year":2011,"mediaType":"movie"},
            {"title":"Captain Marvel","year":2019,"mediaType":"movie"},
            {"title":"Iron Man","year":2008,"mediaType":"movie"},
            {"title":"Iron Man","year":2008,"mediaType":"movie"}
        ]}"""
        val original = ExtensionRuntimePolicy.userMetadataOnly
        ExtensionRuntimePolicy.userMetadataOnly = true
        try {
            service(response) { method, query ->
                assertEquals("searchMulti", method)
                when (query) {
                    captainAmerica.title -> {
                        delay(500)
                        listOf(captainAmerica)
                    }
                    captainMarvel.title -> listOf(captainMarvel.copy(type = MediaType.SERIES), captainMarvel)
                    ironMan.title -> listOf(ironMan)
                    else -> error("Unexpected lookup $query")
                }
            }.use { fixture ->
                val result = fixture.search.searchForCustomRow(AiProvider.CHATGPT, "fixture", "Marvel cinematic universe movies in story order")
                val expected = listOf(captainAmerica.id, captainMarvel.id, ironMan.id)
                assertEquals(expected, result.catalogueTitles.map { it.id })
                val json = Json { ignoreUnknownKeys = true }
                val section = CustomSection("marvel", "My Marvel watch order", "movie", result.customRowFilters())
                val restored = json.decodeFromString<CustomSection>(json.encodeToString(CustomSection.serializer(), section))
                assertEquals(section, restored)
                assertEquals(expected, fixture.repo.loadCustomRowCatalogue(restored).map { it.id })
                assertEquals(emptyList(), json.decodeFromString<CustomSectionFilters>("""{"genreIds":[35]}""").catalogueTitles)
            }
        } finally {
            ExtensionRuntimePolicy.userMetadataOnly = original
        }
    }

    @Test fun providerErrorNeverSwitchesAnAiRequestToCatalogueSearch() = runTest {
        service("{}", status = HttpStatusCode.ServiceUnavailable) { _, _ -> error("AI failed before any catalogue lookup") }.use { fixture ->
            assertFailsWith<AiSuggestionException> {
                fixture.search.searchForCustomRow(AiProvider.CHATGPT, "fixture", "Christmas movies")
            }
        }
    }

    @Test fun aiTitlesWithoutVerifiedMatchesAreNotReplaced() = runTest {
        val response = """{"specificTitles":[{"title":"Batman Begins","year":2005,"mediaType":"movie"}]}"""
        service(response) { method, query ->
            assertEquals("searchMulti", method)
            assertEquals("Batman Begins", query)
            listOf(movie("999", "Batman Returns", 1992))
        }.use { fixture ->
            assertFailsWith<IllegalStateException> {
                fixture.search.searchForCustomRow(AiProvider.CHATGPT, "fixture", "Batman movies")
            }
        }
    }

    @Test fun catalogueModeUsesTheExactTmdbThemeWithNoAiRequest() = runTest {
        service("", expectAi = false) { method, query ->
            assertEquals("searchKeywords", method)
            assertEquals("Christmas", query)
            listOf(TmdbKeyword(8, "christmas horror"), TmdbKeyword(42, "christmas"))
        }.use { fixture ->
            val result = fixture.search.searchCatalogueForCustomRow("Christmas movies", "both")
            assertEquals("movie", result.mediaType)
            assertEquals(listOf(42), result.keywordIds)
            assertEquals(emptyList(), result.catalogueTitles)
        }
    }

    @Test fun catalogueModeOnAppleSearchesInstalledTitlesWithNoAiRequest() = runTest {
        val original = ExtensionRuntimePolicy.userMetadataOnly
        ExtensionRuntimePolicy.userMetadataOnly = true
        val arthur = movie("tt1430607", "Arthur Christmas", 2011)
        try {
            service("", expectAi = false) { method, query ->
                assertEquals("searchMulti", method)
                assertEquals("Christmas", query)
                listOf(arthur, arthur.copy(id = "wrong-type", type = MediaType.SERIES))
            }.use { fixture ->
                val result = fixture.search.searchCatalogueForCustomRow("Christmas movies", "both")
                assertEquals(listOf(arthur.id), result.catalogueTitles.map { it.id })
            }
        } finally {
            ExtensionRuntimePolicy.userMetadataOnly = original
        }
    }

    private fun movie(id: String, title: String, year: Int, rating: Double? = null) =
        MediaItem(
            id = id, tmdbId = id.removePrefix("tmdb:").toIntOrNull(), title = title, type = MediaType.MOVIE,
            rating = rating, year = year, metadataSourceKey = "installed-extension",
        )

    private fun service(
        response: String,
        status: HttpStatusCode = HttpStatusCode.OK,
        expectAi: Boolean = true,
        inspectRequest: ((OpenAiChatRequest) -> Unit)? = null,
        expectedTimeoutMs: Long? = null,
        beforeResponse: suspend () -> Unit = {},
        metadata: suspend (String, String) -> Any,
    ): Fixture {
        val http = HttpClient(MockEngine { request ->
            check(expectAi) { "Catalogue mode contacted AI" }
            if (inspectRequest != null) {
                inspectRequest(Json.decodeFromString<OpenAiChatRequest>(request.body.toByteArray().decodeToString()))
            }
            expectedTimeoutMs?.let { assertEquals(it, request.getCapabilityOrNull(HttpTimeoutCapability)?.requestTimeoutMillis) }
            beforeResponse()
            respond("""{"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(response)}}}]}""",
                status = status, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            install(ContentNegotiation) { json() }
            install(HttpTimeout) { requestTimeoutMillis = 30_000 }
        }
        val type = MetadataRepository::class.java
        val repo = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            @Suppress("UNCHECKED_CAST")
            val continuation = args.last() as Continuation<Any>
            val lookup: suspend () -> Any = { metadata(method.name, args.first() as String) }
            lookup.startCoroutineUninterceptedOrReturn(continuation)
        } as MetadataRepository
        return Fixture(http, KeywordSearchService(AiSuggestClient(http), repo), repo)
    }

    private class Fixture(val http: HttpClient, val search: KeywordSearchService, val repo: MetadataRepository) : AutoCloseable {
        override fun close() = http.close()
    }
}
