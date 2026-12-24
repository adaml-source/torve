package com.torve.data.addon

import com.torve.domain.model.MediaType
import com.torve.domain.providerhealth.ProviderHealthStatus
import com.torve.presentation.providerhealth.AddonProbeTarget
import com.torve.presentation.providerhealth.AddonProviderHealthChecker
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.*

class AddonManifestHealthTest {
    private val base = "https://extension.example/secret-config"
    private val valid = """{"name":"Sample","id":"app.sample","version":"1.0.0"}"""
    private val streams = """{"streams":[{"title":"Test","url":"https://cdn.example/video.mp4"}]}"""
    private fun checker(client: StremioAddonClient, address: String = base) =
        AddonProviderHealthChecker({ listOf(AddonProbeTarget("Sample", address)) }, client)

    @Test fun endpointPreservesTheConfigurationAndAddsThePathOnlyOnce() {
        assertEquals("$base/manifest.json", addonManifestEndpoint("$base/manifest.json/"))
        assertEquals("$base/manifest.json?option=x", addonManifestEndpoint("$base?option=x#fragment"))
        assertEquals("$base/manifest.json?option=x", addonManifestEndpoint("$base/manifest.json?option=x"))
    }

    @Test fun oneIncompleteReplyRevalidatesWithoutChangingConfiguration() = runBlocking {
        var calls = 0
        val http = HttpClient(MockEngine { request ->
            assertEquals("$base/manifest.json", request.url.toString())
            if (++calls == 1) respond("{}") else {
                assertEquals("no-cache", request.headers[HttpHeaders.CacheControl])
                respond(valid)
            }
        })
        try {
            val result = checker(StremioAddonClient(http, Json)).check()
            assertEquals(ProviderHealthStatus.GREEN, result.status)
            assertEquals(2, calls)
        } finally { http.close() }
    }

    @Test fun successfulSourcesAreOnlyEvidenceForThatSameConfiguration() = runBlocking {
        val http = HttpClient(MockEngine { request ->
            respond(if ("/stream/" in request.url.encodedPath) streams else "{}")
        })
        try {
            val client = StremioAddonClient(http, Json)
            assertEquals(1, client.getStreams(base, MediaType.MOVIE, "tt1234567").size)
            val result = checker(client).check()
            assertEquals(ProviderHealthStatus.GREEN, result.status)
            assertTrue(result.message.orEmpty().contains("Sources returned recently"))
            assertEquals(ProviderHealthStatus.YELLOW, checker(client, "$base-other").check().status)
            assertFailsWith<ManifestCheckFailure> { client.getManifest(base) }
            Unit
        } finally { http.close() }
    }

    @Test fun httpErrorsTakePriorityOverRecentResultsWithoutLeakingSecretsOrRetrying() = runBlocking {
        for (code in listOf(401, 403, 404, 429, 503)) {
            var requests = 0
            val http = HttpClient(MockEngine { request ->
                if ("/stream/" in request.url.encodedPath) respond(streams)
                else {
                    requests++
                    respond("""{"error":"secret-config"}""", HttpStatusCode.fromValue(code))
                }
            }) { expectSuccess = true }
            try {
                val client = StremioAddonClient(http, Json)
                client.getStreams(base, MediaType.MOVIE, "tt1234567")
                val result = checker(client).check()
                assertEquals(ProviderHealthStatus.RED, result.status)
                assertTrue(code.toString() in result.message.orEmpty())
                assertFalse("secret-config" in result.toString())
                assertEquals(1, requests)
            } finally { http.close() }
        }
    }

    @Test fun malformedErrorAndEmptyStreamsNeverCountAsSuccess() = runBlocking {
        for (reply in listOf("{}", """{"error":"secret-config"}""", "<html>secret-config</html>",
            """{"id":"only.an.id"}""", """{"streams":[]}""")) {
            val http = HttpClient(MockEngine { request ->
                respond(if ("/stream/" in request.url.encodedPath) """{"streams":[]}""" else reply)
            })
            try {
                val client = StremioAddonClient(http, Json { ignoreUnknownKeys = true })
                assertTrue(client.getStreams(base, MediaType.MOVIE, "tt1234567").isEmpty())
                val result = checker(client).check()
                assertEquals(ProviderHealthStatus.YELLOW, result.status)
                assertFalse("is required" in result.message.orEmpty())
                assertFalse("secret-config" in result.toString())
            } finally { http.close() }
        }
    }

    @Test fun timeoutKeepsOtherExtensionsAvailableAndDoesNotDiscloseTheRequest() = runBlocking {
        val http = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.contains("secret-config")) throw HttpRequestTimeoutException(request)
            respond(valid)
        })
        try {
            val result = AddonProviderHealthChecker({
                listOf(AddonProbeTarget("Configured", base), AddonProbeTarget("Other", "https://other.example"))
            }, StremioAddonClient(http, Json)).check()
            assertEquals(ProviderHealthStatus.YELLOW, result.status)
            assertTrue(result.message.orEmpty().contains("1 of 2"))
            assertTrue(result.message.orEmpty().contains("timed out"))
            assertFalse("secret-config" in result.toString())
        } finally { http.close() }
    }

    @Test fun cancellingTheCheckDoesNotSaveAFailure() = runBlocking {
        val http = HttpClient(MockEngine { throw CancellationException("stopped") })
        try {
            assertFailsWith<CancellationException> { checker(StremioAddonClient(http, Json)).check() }
            Unit
        } finally { http.close() }
    }
}
