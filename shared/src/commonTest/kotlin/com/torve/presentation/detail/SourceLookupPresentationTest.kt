package com.torve.presentation.detail

import com.torve.domain.model.*
import com.torve.data.addon.*
import kotlin.test.*

class SourceLookupPresentationTest {
    private val row = ProviderSourceStat("Local sample", 0, 0, 10)
    private fun notice(error: String? = null, rows: List<ProviderSourceStat> = listOf(row),
        returned: Int = 0, visible: Int = 0, loading: Boolean = false, hidden: Int = 0, offline: Boolean = false) =
        SourceLookupPresentation.notice(returned, visible, loading, hidden, error, rows, offline)

    @Test fun noDeadEndWhilePendingOrWhenUsableRowsRemain() {
        assertNull(notice(loading = true))
        assertNull(notice(rows = listOf(row.copy(failed = true)), returned = 5, visible = 2))
    }
    @Test fun pickerFiltersCanClearLocallyEvenAfterPartialFailure() {
        val n = assertNotNull(notice(rows = listOf(row.copy(failed = true)), returned = 127))
        assertEquals("clear", n.target)
        assertTrue("127" in n.detail)
        assertEquals("playback", notice(hidden = 4)?.target)
    }
    @Test fun emptyResponseIsNotAConfigurationOrAccessError() {
        assertEquals("No sources returned",notice()?.title)
        assertEquals("connections", notice(SourceLookupPresentation.MISSING, emptyList())?.target)
        assertEquals("extensions", notice(rows = listOf(row.copy(requiresService = true)))?.target)
        assertEquals("Search incomplete", notice(rows = listOf(row.copy(failed = true)))?.title)
        assertEquals("retry", notice(error = "401", rows = emptyList())?.target)
    }
    @Test fun distinguishConfirmedFailuresAndNeverReconnectFromAnOldResponse() {
        fun failed(status: Int) = row.copy(failed = true, failure = sourceLookupFailure(StreamLookupHttpFailure(status)))
        assertEquals("Reconnect", notice(rows = listOf(failed(401)))?.action)
        assertEquals("indexers", notice(rows = listOf(failed(401).copy(indexer = true)))?.target)
        assertEquals("retry", notice(rows = listOf(failed(401).copy(fromCache = true)))?.target)
        assertEquals("Search incomplete", notice(rows = listOf(failed(403)))?.title)
        assertEquals("Service unavailable", notice(rows = listOf(failed(503)))?.title)
        assertEquals("Search timed out", notice(rows = listOf(failed(504)))?.title)
        assertEquals("You’re offline", notice(offline = true)?.title)
        assertEquals("Search timed out", notice("error_streams_search_timeout")?.title)
    }
    @Test fun privateEndpointsNeverBecomeDiagnosticLabels() {
        assertEquals("Provider 1", row.copy(provider = "private.example").displayName(1))
        assertEquals("Indexer 2", row.copy(indexer = true).displayName(2))
        assertEquals("Provider 3", row.copy(provider = "user/config").displayName(3))
    }
}
