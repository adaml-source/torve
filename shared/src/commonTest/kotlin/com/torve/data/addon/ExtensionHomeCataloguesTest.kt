package com.torve.data.addon

import com.torve.domain.model.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class ExtensionHomeCataloguesTest {
    @BeforeTest fun enableExtensionOnly() { ExtensionRuntimePolicy.userMetadataOnly = true }
    @AfterTest fun restorePolicy() { ExtensionRuntimePolicy.userMetadataOnly = false }
    private val config = HomeSectionConfig(HomeSection.ADDON_SHELVES, true, 17)
    private fun source(path: String = "de", count: Int = 18) = InstalledAddon(
        "https://source.test/$path/manifest.json",
        AddonManifest("provider", "Provider", "1", catalogs = (0 until count).map {
            AddonCatalog(if (it % 2 == 0) "movie" else "series", "list-$it", "List $it", extra = listOf(AddonExtra("skip")))
        }))

    @Test fun latestOnlyTmdbInstallationCanBrowseOlderMoviesOnTheSameConfiguredHost() = runTest {
        val latest = AddonCatalog("movie", "tmdb.latest", "Latest Releases", listOf(
            AddonExtra("genre", options = listOf("Documentary", "Drama")), AddonExtra("skip")))
        val installed = source().copy(manifest = AddonManifest("tmdb-addon", "TMDB", "3.1.7", catalogs = listOf(latest)))
        val plan = homeCatalogPlan(listOf(installed), config, emptyMap())
        assertEquals(listOf("tmdb.top", "tmdb.latest"), plan.map { it.catalog.id })
        assertEquals(listOf(latest), installed.manifest.catalogs)
        assertEquals(listOf(latest), homeCatalogPlan(listOf(installed), config,
            mapOf(plan.first().shelfId to false)).map { it.catalog })
        assertEquals(listOf(latest), homeCatalogPlan(listOf(installed.copy(manifest = installed.manifest.copy(id = "other"))),
            config, emptyMap()).map { it.catalog })
        val http = HttpClient(MockEngine { request ->
            assertEquals("source.test", request.url.host)
            val path = request.url.encodedPath
            assertTrue(path.startsWith("/de/catalog/movie/"))
            val recent = "tmdb.latest" in path
            val count = if (recent) 3 else 20
            val year = if (recent) 2026 else if ("skip=20" in path) 1984 else 2009
            respond("""{"metas":[${(1..count).joinToString(",") { """{"id":"tt$year$it","name":"Film $it","releaseInfo":"$year"}""" }}]}""")
        })
        try {
            val aggregator = CatalogAggregator(StremioAddonClient(http, Json))
            val shelves = aggregator.fetchHomeCatalogs(plan)
            assertEquals(listOf(20, 3), shelves.map { it.items.size })
            assertEquals(2009, shelves.first().items.first().year)
            val more = aggregator.shelfPage(listOf(installed), shelves.first().id, 20)
            assertEquals(1984, more.items.first().year)
            val filtered = aggregator.shelfPage(listOf(installed), shelves.last().id, 0, 99)
            assertTrue(filtered.genreFilteredBySource)
            assertEquals(20, filtered.items.size)
            assertEquals(2009, filtered.items.first().year)
            val last = aggregator.shelfPage(listOf(installed), shelves.last().id, filtered.nextOffset, 99)
            assertEquals(1984, last.items.first().year)
            assertTrue((http.engine as MockEngine).requestHistory.last().url.encodedPath.endsWith("tmdb.top/genre=Documentary&skip=20.json"))
        } finally { http.close() }
    }

    @Test fun seeAllUsesLocalizedGenreNamesFromTheSameInstalledCatalogue() = runTest {
        val options = listOf(AddonExtra("genre", options = listOf("Dokumentarfilm", "Komödie")), AddonExtra("skip"))
        val latest = AddonCatalog("movie", "tmdb.latest", extra = options)
        val popular = AddonCatalog("movie", "tmdb.top", extra = options)
        val de = source().copy(manifest = AddonManifest("example", "Example", "1", catalogs = listOf(latest, popular)))
        val http = HttpClient(MockEngine { request ->
            assertEquals("/de/catalog/movie/tmdb.top/genre=Dokumentarfilm&skip=20.json", request.url.encodedPath)
            respond("""{"metas":[{"id":"tt1234567","name":"Film","releaseInfo":"1984"}]}""")
        })
        try {
            val aggregator = CatalogAggregator(StremioAddonClient(http, Json))
            val shelf = de.catalogueShelfId(latest)
            val genres = aggregator.shelfGenres(listOf(de), shelf)
            assertEquals(listOf("Dokumentarfilm", "Komödie"), genres.map { it.name })
            val page = aggregator.shelfPage(listOf(de), shelf, 20, genres.first().id)
            assertTrue(page.genreFilteredBySource)
            assertEquals(1984, page.items.single().year)
        } finally { http.close() }
    }

    @Test fun legacyManifestKeepsPaginationSearchAndRequiredGenres() {
        val extras = StremioCatalog("movie", "browse", extra = listOf(StremioCatalogExtra("genre", options = listOf("Drama"))),
            extraSupported = listOf("genre", "search", "skip"), extraRequired = listOf("genre")).catalogueExtras()
        assertEquals(listOf(AddonExtra("genre", true, listOf("Drama")), AddonExtra("search"), AddonExtra("skip")), extras)
    }

    @Test fun allSelectedRowsSurviveBeyondTheOldEightRowLimit() {
        val addon = source()
        val extra = listOf(AddonCatalog("movie", "search", extra = listOf(AddonExtra("search", true))),
            AddonCatalog("series", "requires-genre", extra = listOf(AddonExtra("genre", true))))
        val plan = homeCatalogPlan(listOf(addon.copy(manifest = addon.manifest.copy(catalogs = addon.manifest.catalogs + extra))), config, emptyMap())
        assertEquals(18, plan.size)
        assertEquals(addon.manifest.catalogs.map { it.id }.toSet(), plan.map { it.catalog.id }.toSet())
        assertTrue(homeCatalogPlan(listOf(addon), config.copy(enabled = false), emptyMap()).isEmpty())
    }

    @Test fun configuredLanguagesHaveDistinctKeysAndLegacyHiddenSettingsStillApply() {
        val de = source("de"); val en = source("en")
        val plan = homeCatalogPlan(listOf(de, en), config.copy(catalogueRows = mapOf(
            "provider-list-2" to HomeCatalogueRowConfig(enabled = false))), emptyMap())
        assertEquals(34, plan.size)
        assertEquals(34, plan.map { it.shelfId }.toSet().size)
        assertTrue(plan.none { it.catalog.id == "list-2" })
        assertTrue(plan.all { it.shelfId.startsWith("provider-") && "https" !in it.shelfId })
        val last = en.catalogueShelfId(en.manifest.catalogs.last())
        assertEquals(last, homeCatalogPlan(listOf(de, en), config, emptyMap(), listOf("addon:$last")).first().shelfId)
    }

    @Test fun legacyTypeSpecificVisibilityDoesNotHideTheOtherMediaType() {
        val original = source(count = 0)
        val addon = original.copy(manifest = original.manifest.copy(catalogs = listOf(
            AddonCatalog("movie", "popular"), AddonCatalog("series", "popular"))))
        val plan = homeCatalogPlan(listOf(addon), config, mapOf("provider-popular::type=series" to false))
        assertEquals(listOf("movie"), plan.map { it.catalog.type })
    }

    @Test fun everySelectedRowLoadsWithBoundedRequestsAndProgressivePublication() = runTest {
        val lock = Mutex(); var calls = 0; var active = 0; var peak = 0
        val snapshots = mutableListOf<List<String>>()
        val http = HttpClient(MockEngine { request ->
            assertEquals("source.test", request.url.host)
            lock.withLock { calls++; active++; peak = maxOf(peak, active) }
            try { delay(5); respond("""{"metas":[${(1..30).joinToString(",") { """{"id":"tt$it","name":"Title $it"}""" }}]}""") }
            finally { lock.withLock { active-- } }
        })
        try {
            val plan = homeCatalogPlan(listOf(source()), config, emptyMap())
            val rows = CatalogAggregator(StremioAddonClient(http, Json)).fetchHomeCatalogs(plan) { ready ->
                snapshots += ready.map { it.id }
            }
            assertEquals(18, calls); assertEquals(18, rows.size); assertTrue(peak in 1..2)
            assertEquals((1..18).toList(), snapshots.map { it.size })
            assertTrue(rows.all { it.items.size == 20 })
            assertEquals(plan.map { it.shelfId }, rows.map { it.id })
        } finally { http.close() }
    }

    @Test fun slowOrFailedRowsDoNotHoldBackOtherCatalogues() = runTest {
        val slow = CompletableDeferred<Unit>(); val fast = CompletableDeferred<Unit>()
        val http = HttpClient(MockEngine { request ->
            when {
                "list-0" in request.url.encodedPath -> { slow.await(); respond("""{"metas":[{"id":"slow","name":"Slow"}]}""") }
                "list-1" in request.url.encodedPath -> respond("unavailable", HttpStatusCode.ServiceUnavailable)
                else -> respond("""{"metas":[{"id":"ready","name":"Ready"}]}""")
            }
        })
        try {
            val plan = homeCatalogPlan(listOf(source(count = 3)), config, emptyMap())
            val task = async { CatalogAggregator(StremioAddonClient(http, Json)).fetchHomeCatalogs(plan) {
                if (it.any { row -> row.items.any { media -> media.id == "ready" } }) fast.complete(Unit)
            } }
            withContext(Dispatchers.Default) { withTimeout(3_000) { fast.await() } }
            assertFalse(task.isCompleted)
            slow.complete(Unit)
            assertEquals(2, task.await().size)
        } finally { slow.complete(Unit); http.close() }
    }

    @Test fun seeAllUsesTheSelectedLanguageInstanceAfterBothAreInstalled() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(MockEngine { request -> paths += request.url.encodedPath
            respond("""{"metas":[{"id":"tt1234567","name":"Next"}]}""") })
        try {
            val de = source("de", 2); val en = source("en", 2)
            val shelf = en.catalogueShelfId(en.manifest.catalogs.last())
            val result = CatalogAggregator(StremioAddonClient(http, Json)).shelfPage(listOf(de, en), shelf, 20)
            assertEquals(listOf("/en/catalog/series/list-1/skip=20.json"), paths)
            assertEquals(MediaType.SERIES, result.items.single().type)
        } finally { http.close() }
    }

    @Test fun failedRefreshRetainsOnlyStillConfiguredRows() = runTest {
        val http = HttpClient(MockEngine { respond("unavailable", HttpStatusCode.ServiceUnavailable) })
        try {
            val plan = homeCatalogPlan(listOf(source(count = 1)), config, emptyMap())
            val saved = CatalogShelf(plan.single().shelfId, "Saved", listOf(MediaItem("old", type = MediaType.MOVIE, title = "Saved")))
            val rows = CatalogAggregator(StremioAddonClient(http, Json)).fetchHomeCatalogs(plan, retained = listOf(saved, saved.copy(id = "removed-source")))
            assertEquals(listOf(saved), rows)
        } finally { http.close() }
    }

    @Test fun successfulEmptyResponseClearsItsPreviouslyCachedRow() = runTest {
        val http = HttpClient(MockEngine { respond("""{"metas":[]}""") })
        try {
            val plan = homeCatalogPlan(listOf(source(count = 1)), config, emptyMap())
            val saved = CatalogShelf(plan.single().shelfId, "Saved", listOf(MediaItem("old", type = MediaType.MOVIE, title = "Saved")))
            assertTrue(CatalogAggregator(StremioAddonClient(http, Json)).fetchHomeCatalogs(plan, retained = listOf(saved)).isEmpty())
        } finally { http.close() }
    }

    @Test fun partialRefreshKeepsTheOtherSavedRowVisible() = runTest {
        val http = HttpClient(MockEngine { request ->
            if ("list-0" in request.url.encodedPath) respond("""{"metas":[{"id":"new","name":"Fresh"}]}""")
            else respond("unavailable", HttpStatusCode.ServiceUnavailable)
        })
        try {
            val plan = homeCatalogPlan(listOf(source(count = 2)), config, emptyMap())
            val saved = plan.map { CatalogShelf(it.shelfId, "Saved", listOf(MediaItem("old", type = MediaType.MOVIE, title = "Saved"))) }
            val snapshots = mutableListOf<List<CatalogShelf>>()
            val rows = CatalogAggregator(StremioAddonClient(http, Json)).fetchHomeCatalogs(plan, retained = saved) { snapshots += it }
            assertTrue(snapshots.all { it.size == 2 })
            assertEquals(listOf("new", "old"), rows.map { it.items.single().id })
        } finally { http.close() }
    }

    @Test fun disabledOrReconfiguredProvidersCannotRestoreOldRows() = runTest {
        val http = HttpClient(MockEngine { respond("unavailable", HttpStatusCode.ServiceUnavailable) })
        try {
            val addon = source("old", 1); val plan = homeCatalogPlan(listOf(addon), config, emptyMap())
            val saved = listOf(CatalogShelf(plan.single().shelfId, "Saved", listOf(MediaItem("old", type = MediaType.MOVIE, title = "Saved"))))
            val aggregator = CatalogAggregator(StremioAddonClient(http, Json))
            assertTrue(aggregator.fetchHomeCatalogs(homeCatalogPlan(listOf(addon.copy(isEnabled = false)), config, emptyMap()), retained = saved).isEmpty())
            assertTrue(aggregator.fetchHomeCatalogs(homeCatalogPlan(listOf(source("new", 1)), config, emptyMap()), retained = saved).isEmpty())
        } finally { http.close() }
    }
}
