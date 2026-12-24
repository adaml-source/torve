package com.torve.data.ai

import com.torve.data.addon.ExtensionRuntimePolicy
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AppleAiConsentTest {
    @Test fun androidKeyValidationAndSearchReachTheProviderWithUserManagedExtensions() = runTest {
        val originalRequired = AppleAiConsent.required
        val originalExtensions = ExtensionRuntimePolicy.userManagedOnly
        var requests = 0
        val http = HttpClient(MockEngine {
            requests++
            respond("""{"choices":[{"message":{"role":"assistant","content":"{\"title\":\"Example\"}"}}]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json() } }
        try {
            AppleAiConsent.required = false
            AppleAiConsent.presenter = null
            ExtensionRuntimePolicy.userManagedOnly = true
            val client = AiSuggestClient(http)
            assertEquals("Example", client.suggest(AiProvider.CHATGPT, "fixture", "best sci-fi movies").title)
            assertEquals("Example", client.suggest(AiProvider.CHATGPT, "fixture", "christmas themed comedies").title)
            assertEquals(2, requests)
        } finally {
            http.close()
            AppleAiConsent.required = originalRequired
            ExtensionRuntimePolicy.userManagedOnly = originalExtensions
        }
    }

    @Test fun missingOrDeclinedConsentMakesNoProviderRequest() = runTest {
        val original = AppleAiConsent.required
        var requests = 0
        val client = HttpClient(MockEngine { requests++; error("Must not contact a provider") })
        try {
            AppleAiConsent.required = true
            AppleAiConsent.presenter = null
            assertFailsWith<IllegalStateException> { AiSuggestClient(client).suggest(AiProvider.CHATGPT, "fixture", "my text") }
            AppleAiConsent.presenter = object : AppleAiConsentPresenter {
                override fun request(provider: String, reply: AppleAiConsentReply) = reply.complete(false)
            }
            assertFailsWith<IllegalStateException> { AiSuggestClient(client).suggest(AiProvider.GEMINI, "fixture", "my text") }
            assertEquals(0, requests)
        } finally {
            client.close(); AppleAiConsent.presenter = null; AppleAiConsent.required = original
        }
    }

    @Test fun everyRequestWaitsForItsNamedProviderAndCancellationCannotSend() = runTest {
        val original = AppleAiConsent.required
        val prompts = mutableListOf<String>()
        var pendingReply: AppleAiConsentReply? = null
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respond("""{"choices":[{"message":{"role":"assistant","content":"{\"title\":\"Example\"}"}}]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json() } }
        try {
            AppleAiConsent.required = true
            AppleAiConsent.presenter = object : AppleAiConsentPresenter {
                override fun request(provider: String, reply: AppleAiConsentReply) { prompts += provider; pendingReply = reply }
            }
            val first = async { AiSuggestClient(client).suggest(AiProvider.CHATGPT, "fixture", "my text") }
            runCurrent()
            assertEquals(listOf("CHATGPT"), prompts)
            assertEquals(0, requests)
            pendingReply!!.complete(true)
            assertEquals("Example", first.await().title)
            assertEquals(1, requests)
            val second = async { AiSuggestClient(client).suggest(AiProvider.CHATGPT, "fixture", "another text") }
            runCurrent()
            assertEquals(2, prompts.size)
            second.cancel()
            pendingReply!!.complete(true)
            runCurrent()
            assertEquals(1, requests)
        } finally {
            client.close(); AppleAiConsent.presenter = null; AppleAiConsent.required = original
        }
    }
}
