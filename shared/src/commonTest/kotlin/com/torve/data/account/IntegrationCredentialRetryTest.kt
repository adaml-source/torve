package com.torve.data.account

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class IntegrationCredentialRetryTest {
    @Test
    fun permanentRefusalStopsWithoutDelayingTheNextConnection() = runTest {
        var requests = 0
        val api = AccountSettingsApi(HttpClient(MockEngine {
            requests++
            respondError(HttpStatusCode.Forbidden)
        }), { "https://fixture.invalid" })

        val failure = assertFailsWith<AccountApiException> { api.getIntegrationCredentials("token", "TRAKT_TOKENS") }

        assertEquals(403, failure.statusCode)
        assertEquals(1, requests)
        assertEquals(0L, currentTime)
    }

    @Test
    fun temporaryServerFailureIsStillRetried() = runTest {
        var requests = 0
        val api = AccountSettingsApi(HttpClient(MockEngine {
            if (++requests < 3) respondError(HttpStatusCode.ServiceUnavailable)
            else respond("""{"integration_type":"TRAKT_TOKENS","credentials":{"token":"fixture"}}""")
        }), { "https://fixture.invalid" })

        assertEquals(mapOf("token" to "fixture"), api.getIntegrationCredentials("token", "TRAKT_TOKENS"))
        assertEquals(3, requests)
    }
}
