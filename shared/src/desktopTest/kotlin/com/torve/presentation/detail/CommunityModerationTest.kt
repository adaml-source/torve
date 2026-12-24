package com.torve.presentation.detail

import com.torve.data.auth.AuthClient
import com.torve.data.auth.UserIdProvider
import com.torve.data.support.SupportApi
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.security.SecureStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CommunityModerationTest {
    private class Memory : PreferencesRepository, DeviceLocalSettingsRepository, SecureStorage {
        val values = mutableMapOf<String, String>()
        override suspend fun getString(key: String) = values[key]
        override suspend fun setString(key: String, value: String) { values[key] = value }
        override suspend fun putString(key: String, value: String) { values[key] = value }
        override suspend fun remove(key: String) { values.remove(key) }
    }
    private class Fixture : AutoCloseable {
        val memory = Memory()
        var profile = "default"
        var filterFails = false
        var reportFails = false
        var duringFilter: () -> Unit = {}
        var requests = 0
        val http = HttpClient(MockEngine { request ->
            requests++
            assertEquals("Bearer fixture-token", request.headers[HttpHeaders.Authorization])
            val result = when (request.url.encodedPath) {
                "/me/community/moderate" -> {
                    duringFilter()
                    if (filterFails) respond("{}", HttpStatusCode.ServiceUnavailable)
                    else respond("""{"allowed_ids":[1,2]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
                "/me/support/bug-report" -> if (reportFails) respond("{}", HttpStatusCode.ServiceUnavailable)
                    else respond("""{"report_id":"TEST-REPORT","status":"sent","support_email":"support@example.test"}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                else -> error("Unexpected external request")
            }
            result
        }) { install(ContentNegotiation) { json() } }
        val auth = AuthClient(memory, memory, http, { "https://fixture.invalid" }, { error("Unused") })
        val ids = UserIdProvider({ profile }) { auth }
        val safety = CommunityModeration(memory, ids, http, auth, SupportApi(http, auth, { "https://fixture.invalid" }), "https://fixture.invalid")
        suspend fun initialize() {
            memory.values.putAll(mapOf(AuthClient.KEY_AUTH_USER_ID to "account-a", AuthClient.KEY_AUTH_EMAIL to "fixture@example.test",
                AuthClient.KEY_AUTH_IS_VERIFIED to "true", AuthClient.KEY_AUTH_ACCESS_TOKEN to "fixture-token",
                "auth_token_expires_at" to "4102444800000"))
            auth.restoreCachedSessionUser()
        }
        override fun close() = http.close()
    }
    private fun comment(id: Long, author: String) = ContentComment(id, comment = "A thoughtful film review", user = ContentCommentUser(username = author))

    @Test fun authorBlocksAndReportHidesPersistAndStayInTheirProfile() = runTest {
        Fixture().use { f ->
            f.initialize()
            val owner = f.ids.currentDataUserId()
            f.safety.block("Author_A", true, owner)
            assertEquals(listOf("author_a"), f.safety.state(owner).blockedAuthors)
            assertEquals(listOf(2L), f.safety.filter(listOf(comment(1, "author_a"), comment(2, "author_b")), owner).map { it.id })
            assertEquals("TEST-REPORT", f.safety.report(comment(2, "author_b"), "Spam or scam", owner))
            assertEquals(emptyList(), f.safety.filter(listOf(comment(1, "author_a"), comment(2, "author_b")), owner))
            f.profile = "another"
            assertEquals(CommunitySafetyState(), f.safety.state(f.ids.currentDataUserId()))
            assertFailsWith<CancellationException> { f.safety.block("someone", true, owner) }
            f.profile = "default"
            assertEquals(listOf(2L), f.safety.state(owner).hiddenComments)
            f.safety.block("author_a", false, owner)
            assertEquals(listOf(1L), f.safety.filter(listOf(comment(1, "author_a"), comment(2, "author_b")), owner).map { it.id })
        }
    }
    @Test fun unavailableFilteringNeverReturnsUncheckedCommentsAndFailedReportStaysHidden() = runTest {
        Fixture().use { f ->
            f.initialize(); val owner = f.ids.currentDataUserId()
            f.filterFails = true
            assertFailsWith<IllegalStateException> { f.safety.filter(listOf(comment(1, "author_a")), owner) }
            f.reportFails = true
            assertFailsWith<IllegalStateException> { f.safety.report(comment(1, "author_a"), "Harassment or hate", owner) }
            assertEquals(listOf(1L), f.safety.state(owner).hiddenComments)
        }
    }
    @Test fun profileSwitchDuringSafetyCheckDiscardsTheResult() = runTest {
        Fixture().use { f ->
            f.initialize(); val owner = f.ids.currentDataUserId()
            f.duringFilter = { f.profile = "other" }
            assertFailsWith<CancellationException> { f.safety.filter(listOf(comment(1, "author_a")), owner) }
            assertEquals(CommunitySafetyState(), f.safety.state(f.ids.currentDataUserId()))
        }
    }
}
