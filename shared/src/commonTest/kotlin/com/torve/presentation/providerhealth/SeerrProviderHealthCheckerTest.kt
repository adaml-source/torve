package com.torve.presentation.providerhealth

import com.torve.domain.integrations.ConnectionProbeResult
import com.torve.domain.integrations.MediaLifecycleRequest
import com.torve.domain.integrations.MediaLifecycleService
import com.torve.domain.integrations.MediaLifecycleState
import com.torve.domain.integrations.MediaLifecycleStatus
import com.torve.domain.model.MediaType
import com.torve.domain.providerhealth.ProviderHealthCategory
import com.torve.domain.providerhealth.ProviderHealthFailure
import com.torve.domain.providerhealth.ProviderHealthStatus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SeerrProviderHealthCheckerTest {
    @Test
    fun `missing credentials are unconfigured without a network call`() = runTest {
        val service = FakeLifecycleService(true)
        val entry = SeerrProviderHealthChecker({ null }, { null }, service).check()

        assertEquals(ProviderHealthStatus.UNCONFIGURED, entry.status)
        assertEquals(ProviderHealthCategory.REQUEST_MANAGER, entry.category)
        assertEquals(0, service.testCalls)
    }

    @Test
    fun `partial credentials are actionable but not marked connected`() = runTest {
        val entry = SeerrProviderHealthChecker(
            serverUrlSource = { "https://seerr.example.test" },
            apiKeySource = { null },
            service = FakeLifecycleService(true),
        ).check()

        assertEquals(ProviderHealthStatus.YELLOW, entry.status)
        assertEquals("Finish setup", entry.nextAction)
    }

    @Test
    fun `successful probe is connected`() = runTest {
        val entry = checker(connectionResult = true).check()
        assertEquals(ProviderHealthStatus.GREEN, entry.status)
    }

    @Test
    fun `a reachable Seerr without request routes needs setup rather than claiming readiness`() = runTest {
        val entry = SeerrProviderHealthChecker({ "https://seerr.example.test" }, { "key" },
            FakeLifecycleService(true, emptySet())).check()
        assertEquals(ProviderHealthStatus.YELLOW, entry.status)
        assertEquals("Finish library setup", entry.nextAction)
    }

    @Test
    fun `a movie-only route identifies the missing season connection`() = runTest {
        val entry = SeerrProviderHealthChecker({ "https://seerr.example.test" }, { "key" },
            FakeLifecycleService(true, setOf(MediaType.MOVIE))).check()
        assertEquals(ProviderHealthStatus.GREEN, entry.status)
        assertEquals("Movie requests are ready; seasons need a default Sonarr route in Seerr", entry.message)
    }

    @Test
    fun `failed or throwing probe is red and sanitized`() = runTest {
        val entry = checker(connectionResult = false).check()
        assertEquals(ProviderHealthStatus.RED, entry.status)
        assertEquals("Could not verify Seerr. Check its server connection or API key.", entry.message)
    }

    @Test
    fun `verified Plex session needs no API key`() = runTest {
        val service = FakeLifecycleService(false)
        val entry = SeerrProviderHealthChecker({ null }, { null }, service,
            requestSiteProbe = { ConnectionProbeResult.CONNECTED }).check()

        assertEquals(ProviderHealthStatus.GREEN, entry.status)
        assertEquals(0, service.testCalls)
    }

    @Test
    fun `verified Plex session keeps Seerr available with a stale API connection`() = runTest {
        val entry = checker(connectionResult = false, requestSiteResult = ConnectionProbeResult.CONNECTED).check()

        assertEquals(ProviderHealthStatus.GREEN, entry.status)
        assertEquals("Signed in to a Seerr request site with Plex", entry.message)
        assertEquals(null, entry.failure)
    }

    @Test
    fun `rejected Plex session reports that sign-in needs attention when there is no API connection`() = runTest {
        val entry = SeerrProviderHealthChecker({ null }, { null }, FakeLifecycleService(false),
            requestSiteProbe = { ConnectionProbeResult.AUTH_REJECTED }).check()

        assertEquals(ProviderHealthStatus.RED, entry.status)
        assertEquals(ProviderHealthFailure.AUTH_REJECTED, entry.failure)
    }

    @Test
    fun `working API still makes Seerr available when the Plex session is rejected`() = runTest {
        val entry = checker(connectionResult = true, requestSiteResult = ConnectionProbeResult.AUTH_REJECTED).check()

        assertEquals(ProviderHealthStatus.GREEN, entry.status)
        assertEquals("Movie and season requests are ready", entry.message)
    }

    private fun checker(connectionResult: Boolean, requestSiteResult: ConnectionProbeResult? = null) = SeerrProviderHealthChecker(
        serverUrlSource = { "https://seerr.example.test" },
        apiKeySource = { "secret-that-must-not-appear" },
        service = FakeLifecycleService(connectionResult),
        requestSiteProbe = { requestSiteResult },
    )

    private class FakeLifecycleService(private val connectionResult: Boolean,
        private val readyTypes: Set<MediaType> = setOf(MediaType.MOVIE, MediaType.SERIES)) : MediaLifecycleService {
        var testCalls: Int = 0

        override suspend fun isConfigured(): Boolean = true
        override suspend fun canAutomaticallyCheckStatus(mediaType: MediaType): Boolean = mediaType in readyTypes

        override suspend fun testConnection(serverUrl: String, apiKey: String): Boolean {
            testCalls++
            return connectionResult
        }

        override suspend fun getStatus(
            tmdbId: Int,
            mediaType: MediaType,
            seasons: List<Int>,
            is4k: Boolean,
        ) = MediaLifecycleStatus(tmdbId, mediaType, MediaLifecycleState.NOT_REQUESTED)

        override suspend fun request(request: MediaLifecycleRequest) =
            MediaLifecycleStatus(request.tmdbId, request.mediaType, MediaLifecycleState.PENDING_APPROVAL)

        override suspend fun retry(requestId: Int) =
            MediaLifecycleStatus(0, MediaType.MOVIE, MediaLifecycleState.PROCESSING, requestId)
    }
}
