package com.torve.data.integrations

import com.torve.domain.model.DownloadStatus
import com.torve.domain.model.MediaType
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ServerDownloadsTest {
    @Test fun seasonSizeIncludesOnlyMissingFilesAndPreservesUnknownSizes() = runTest {
        val browser = Browser { _, _ -> ServerLibraryPage(listOf(episode("a", 1).copy(fileSizeBytes = 1_000_000_000),
            episode("b", 2).copy(fileSizeBytes = 2_000_000_000), episode("c", 3).copy(fileSizeBytes = 3_000_000_000)), null) }
        val plan = ServerDownloads.plan(browser, "plex", "https://server.test", season("s1", 1), show)
        val missing = plan.missing(listOf(plan.downloads.first().copy(status = DownloadStatus.COMPLETED)))
        assertEquals(5_000_000_000L, ServerDownloads.size(missing).totalBytes)
        val partial = ServerDownloads.size(missing.mapIndexed { index, download -> if (index == 1) download.copy(fileSizeBytes = null) else download })
        assertEquals(2_000_000_000L, partial.knownBytes); assertEquals(1, partial.unknownFiles); assertNull(partial.totalBytes)
        assertEquals(0L, ServerDownloads.size(emptyList()).totalBytes)
    }
    private val show = ServerLibraryEntry("show", "A Show", "show", 2025)
    private fun season(id: String, index: Int) = ServerLibraryEntry(id, "Season $index", "season", 2025, index = index).withParent(show)
    private fun episode(id: String, index: Int) = ServerLibraryEntry(id, "Episode $index", "episode", 2025, index = index)
    private class Browser(val response: (String, Int) -> ServerLibraryPage?) : ServerLibraryBrowser {
        val calls = mutableListOf<Pair<String, Int>>()
        override suspend fun connections() = emptyList<ServerLibraryConnection>()
        override suspend fun sections(provider: String, serverUrl: String) = emptyList<ServerLibrarySection>()
        override suspend fun page(provider: String, serverUrl: String, section: String?, parentId: String?, offset: Int, query: ServerLibraryQuery): ServerLibraryPage? {
            assertEquals("plex", provider); assertEquals("https://server.test", serverUrl)
            assertEquals("all", query.watched); assertTrue(query.text.isEmpty())
            calls += parentId!! to offset
            return response(parentId, offset)
        }
    }
    @Test fun entireShowTraversesEveryPageAndKeepsEpisodesUnderTheShow() = runTest {
        val browser = Browser { parent, offset -> when (parent to offset) {
            "show" to 0 -> ServerLibraryPage(listOf(season("s1", 1)), 60)
            "show" to 60 -> ServerLibraryPage(listOf(season("s2", 2)), null)
            "s1" to 0 -> ServerLibraryPage(listOf(episode("e1", 1)), 60)
            "s1" to 60 -> ServerLibraryPage(listOf(episode("e2", 2)), null)
            "s2" to 0 -> ServerLibraryPage(listOf(episode("e3", 1)), null)
            else -> error("Unexpected page")
        } }
        val plan = ServerDownloads.plan(browser, "plex", "https://server.test", show, show)
        assertEquals(3, plan.downloads.size)
        assertEquals(listOf(1, 1, 2), plan.downloads.map { it.seasonNumber })
        assertEquals(listOf(1, 2, 1), plan.downloads.map { it.episodeNumber })
        assertEquals(1, plan.downloads.map { it.mediaId }.distinct().size)
        assertTrue(plan.downloads.all { it.title == "A Show" && it.mediaType == MediaType.SERIES })
        assertEquals(5, browser.calls.size)
    }
    @Test fun singleEpisodeAndSeasonUseTheSameIdentityAsTheWholeShow() = runTest {
        val s1 = season("s1", 1)
        val e1 = episode("e1", 1).withParent(s1)
        val browser = Browser { parent, _ -> ServerLibraryPage(if (parent == "show") listOf(s1) else listOf(e1), null) }
        val episodePlan = ServerDownloads.plan(browser, "plex", "https://server.test", e1, show)
        val seasonPlan = ServerDownloads.plan(browser, "plex", "https://server.test", s1, show)
        val showPlan = ServerDownloads.plan(browser, "plex", "https://server.test", show, show)
        assertEquals(showPlan.downloads.single(), episodePlan.downloads.single())
        assertEquals(showPlan.downloads.single(), seasonPlan.downloads.single())
    }
    @Test fun existingCompletedPendingPausedAndDownloadingItemsAreSkippedButFailuresCanRetry() = runTest {
        val s1 = season("s1", 1)
        val browser = Browser { _, _ -> ServerLibraryPage((1..5).map { episode("e$it", it) }, null) }
        val plan = ServerDownloads.plan(browser, "plex", "https://server.test", s1, show)
        val existing = plan.downloads.zip(DownloadStatus.entries).map { (download, status) -> download.copy(status = status) }
        assertEquals(listOf(5), plan.missing(existing).map { it.episodeNumber })
    }
    @Test fun duplicatedPagesDoNotCreateDuplicateDownloads() = runTest {
        val browser = Browser { _, offset -> ServerLibraryPage(listOf(episode("e1", 1)), if (offset == 0) 60 else null) }
        assertEquals(1, ServerDownloads.plan(browser, "plex", "https://server.test", season("s1", 1), show).downloads.size)
    }
    @Test fun failedOrInvalidPaginationNeverSilentlyDownloadsAnIncompleteSeason() = runTest {
        assertFailsWith<IllegalStateException> { ServerDownloads.plan(Browser { _, _ -> null }, "plex", "https://server.test", season("s1", 1), show) }
        assertFailsWith<IllegalStateException> { ServerDownloads.plan(Browser { _, _ -> ServerLibraryPage(emptyList(), 0) }, "plex", "https://server.test", season("s1", 1), show) }
    }
    @Test fun moviesStayMoviesAndDistinctServerVersionsStaySeparate() = runTest {
        val movie = ServerLibraryEntry("movie", "A Movie", "movie", 2025)
        val browser = Browser { _, _ -> error("Movies need no child request") }
        val plan = ServerDownloads.plan(browser, "plex", "https://server.test", movie, movie)
        assertEquals(MediaType.MOVIE, plan.downloads.single().mediaType)
        assertNull(plan.downloads.single().episodeNumber)
        assertNotEquals(ServerDownloads.mediaId("plex", "https://server.test", movie), ServerDownloads.mediaId("plex", "https://other.test", movie))
    }
    @Test fun durableReferencesContainIdentityAndNoCredentials() {
        val source = ServerDownloadReference("emby", "https://server.test/emby", "episode1")
        assertEquals(source, ServerDownloadReference.decode(source.encode()))
        assertTrue(ServerDownloads.isReference(source.encode()))
        assertFalse(ServerDownloads.isReference("https://public.test/movie.mp4"))
        assertFailsWith<IllegalArgumentException> { ServerDownloadReference.decode(ServerDownloadReference("plex", "https://user:password@server.test", "1").encode()) }
        assertFailsWith<IllegalArgumentException> { ServerDownloadReference.decode(ServerDownloadReference("plex", "https://server.test?token=secret", "1").encode()) }
    }
}
