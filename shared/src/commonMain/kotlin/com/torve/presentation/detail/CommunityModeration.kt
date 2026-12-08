package com.torve.presentation.detail

import com.torve.data.auth.AuthClient
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.support.SupportApi
import com.torve.data.support.SupportBugReportSubmitResult
import com.torve.domain.repository.PreferencesRepository
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable data class CommunitySafetyState(val blockedAuthors: List<String> = emptyList(), val hiddenComments: List<Long> = emptyList())
@Serializable private data class ModerationComment(val id: Long, val author: String,
    @SerialName("display_name") val displayName: String, val text: String)
@Serializable private data class ModerationBatch(val comments: List<ModerationComment>)
@Serializable private data class ModerationResult(@SerialName("allowed_ids") val allowedIds: List<Long>)

/** Account/profile-owned hides are immediate; server filtering can suppress a violation for everyone. */
class CommunityModeration(private val preferences: PreferencesRepository, private val ids: UserIdProvider,
    private val http: HttpClient, private val auth: AuthClient, private val support: SupportApi,
    private val baseUrl: String = AuthClient.DEFAULT_BASE_URL) {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private fun key(owner: String) = "community_safety_v1_$owner"
    private fun checkOwner(owner: String) { if (owner != ids.currentDataUserId()) throw CancellationException("The active profile changed") }

    suspend fun state(owner: String): CommunitySafetyState = ids.withPersonalDataScope {
        checkOwner(owner)
        preferences.getString(key(owner))?.let { json.decodeFromString<CommunitySafetyState>(it) } ?: CommunitySafetyState()
    }
    suspend fun block(author: String, blocked: Boolean, owner: String) = ids.withPersonalDataScope {
        lock.withLock {
            checkOwner(owner)
            require(author.isNotBlank())
            val value = author.trim().lowercase()
            val current = state(owner)
            val authors = if (blocked) (current.blockedAuthors + value).distinct() else current.blockedAuthors - value
            preferences.setString(key(owner), json.encodeToString(current.copy(blockedAuthors = authors)))
        }
    }
    suspend fun hide(id: Long, owner: String) = ids.withPersonalDataScope {
        lock.withLock {
            checkOwner(owner)
            val current = state(owner)
            preferences.setString(key(owner), json.encodeToString(current.copy(hiddenComments = (current.hiddenComments + id).distinct())))
        }
    }
    suspend fun filter(comments: List<ContentComment>, owner: String): List<ContentComment> = ids.withPersonalDataScope {
        checkOwner(owner)
        val current = state(owner)
        val candidates = comments.filter { it.id !in current.hiddenComments && it.user.username.trim().lowercase() !in current.blockedAuthors && it.user.username.isNotBlank() }
        if (candidates.isEmpty()) return@withPersonalDataScope emptyList()
        val token = auth.getValidAccessTokenForUser(owner.substringBefore("::profile:")) ?: error("Sign in to load moderated comments.")
        checkOwner(owner)
        val allowed = candidates.chunked(50).flatMap { batch ->
            val response = http.post("${baseUrl.trimEnd('/')}/me/community/moderate") {
                bearerAuth(token); contentType(ContentType.Application.Json)
                setBody(ModerationBatch(batch.map { ModerationComment(it.id, it.user.username, it.author, it.comment) }))
            }
            check(response.status.isSuccess()) { "Comment safety checks are unavailable. No comments were displayed." }
            response.body<ModerationResult>().allowedIds
        }.toSet()
        checkOwner(owner)
        val latest = state(owner)
        candidates.filter { it.id in allowed && it.id !in latest.hiddenComments && it.user.username.trim().lowercase() !in latest.blockedAuthors }
    }
    suspend fun report(comment: ContentComment, reason: String, owner: String): String = ids.withPersonalDataScope {
        checkOwner(owner)
        require(reason in setOf("Harassment or hate", "Sexual or violent content", "Spam or scam", "Other objectionable content"))
        hide(comment.id, owner)
        checkOwner(owner)
        // No diagnostics, viewing history, provider keys or copied comment body are included.
        when (val result = support.submitBugReport("Community content report",
            "Provider: Trakt\nComment: ${comment.id}\nAuthor: ${comment.user.username.take(128)}\nLink: ${comment.permalink}\nReason: $reason",
            "Apple", "Torve 1.7.0", expectedUserId = owner.substringBefore("::profile:"))) {
            is SupportBugReportSubmitResult.Sent -> result.reportId
            is SupportBugReportSubmitResult.Error -> error(result.message)
        }
    }
}
