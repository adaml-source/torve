package com.torve.data.panda

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class PandaConfigSecretCacheTest {
    private fun secrets(id: String = "one") = PandaConfigSecrets(configId = id, nzbIndexerApiKey = "fixture")

    @Test fun repeatedAndConcurrentReadsConsumeOneCredentialRead() = runTest {
        val cache = PandaConfigSecretCache { testScheduler.currentTime }
        var reads = 0
        val results = List(50) { async {
            cache.get("one", "owner") { reads++; delay(10); secrets() }
        } }.awaitAll()
        assertEquals(1, reads)
        assertEquals(50, results.size)
        assertTrue(results.all { it.nzbIndexerApiKey == "fixture" })
    }

    @Test fun configurationsAndBearerSessionsNeverShareCredentials() = runTest {
        val cache = PandaConfigSecretCache()
        var reads = 0
        cache.get("one", "alice") { reads++; secrets() }
        cache.get("one", "bob") { reads++; secrets() }
        cache.get("two", "alice") { reads++; secrets("two") }
        assertEquals(3, reads)
    }

    @Test fun changedSettingsInvalidateSecretsButUnchangedReadsDoNot() = runTest {
        val cache = PandaConfigSecretCache()
        var reads = 0
        cache.observe(PandaConfigRecord(configId = "one", updatedAt = "revision-1"))
        cache.get("one", "owner") { reads++; secrets() }
        cache.observe(PandaConfigRecord(configId = "one", updatedAt = "revision-1"))
        cache.get("one", "owner") { reads++; secrets() }
        assertEquals(1, reads)
        cache.observe(PandaConfigRecord(configId = "one", updatedAt = "revision-2"))
        cache.get("one", "owner") { reads++; secrets() }
        assertEquals(2, reads)
    }

    @Test fun secretsExpireAndExplicitInvalidationForcesAFreshRead() = runTest {
        var time = 0L
        val cache = PandaConfigSecretCache { time }
        var reads = 0
        suspend fun read() = cache.get("one", "owner") { reads++; secrets() }
        read()
        time = PandaConfigSecretCache.LIFETIME_MS - 1
        read()
        assertEquals(1, reads)
        time++
        read()
        assertEquals(2, reads)
        cache.invalidate("one")
        read()
        assertEquals(3, reads)
    }

    @Test fun failuresAreNotCachedAndDifferentConfigResponsesAreRejected() = runTest {
        val cache = PandaConfigSecretCache()
        assertFailsWith<PandaApiException> {
            cache.get("one", "owner") { throw PandaApiException("rate_limited", "Try later", 429) }
        }
        assertFailsWith<IllegalStateException> { cache.get("one", "owner") { secrets("wrong") } }
        assertEquals("one", cache.get("one", "owner") { secrets() }.configId)
    }

    @Test fun apiSharesRuntimeReadsAndRefreshesAfterWebChangesAndLocalWrites() = runTest {
        var revision = "first"
        var reveals = 0
        val json = Json { ignoreUnknownKeys = true }
        val client = HttpClient(MockEngine { request ->
            val body = if (request.url.encodedPath.endsWith("/secrets")) {
                reveals++
                """{"config_id":"one","nzb_indexer_api_key":"fixture"}"""
            } else """{"config_id":"one","updated_at":"$revision"}"""
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(json) } }
        try {
            val api = PandaApiClient(client, json)
            api.getConfigAsManager("one", "owner")
            repeat(40) { api.getConfigSecrets("one", "owner") }
            assertEquals(1, reveals)
            api.getConfigAsManager("one", "owner")
            api.getConfigSecrets("one", "owner")
            assertEquals(1, reveals)
            revision = "changed-on-web"
            api.getConfigAsManager("one", "owner")
            api.getConfigSecrets("one", "owner")
            assertEquals(2, reveals)
            api.updateConfig("one", "owner", PandaConfigPatch())
            api.getConfigSecrets("one", "owner")
            assertEquals(3, reveals)
            api.deleteConfig("one", "owner")
            api.getConfigSecrets("one", "owner")
            assertEquals(4, reveals)
        } finally { client.close() }
    }
}
