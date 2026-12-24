package com.torve.presentation.apple

import com.torve.data.PersonalDeviceFixture
import com.torve.data.addon.*
import com.torve.domain.model.*
import com.torve.domain.repository.*
import com.torve.presentation.detail.DetailUiState
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.*

class AppleSourceRecoveryTest {
    private val original = ParsedStream("Fixture", "1080p", "Episode.1080p.H264.A", directUrl = "https://fixture.example/original.mkv")
    private val second = original.copy(title = "Episode.1080p.H264.B", directUrl = "https://fixture.example/second.mkv")
    private val third = original.copy(title = "Episode.1080p.H264.C", directUrl = "https://fixture.example/third.mkv")
    private suspend fun fixture(prefs: StreamPreferences = StreamPreferences(), fail: Boolean = false, switchProfile: Boolean = false,
                                initial: ParsedStream = original, alternatives: List<ParsedStream> = listOf(second, second, third),
                                episode: Boolean = false, resolvedName: String? = null, check: suspend (AppleSourceRecovery, MutableList<ParsedStream>) -> Unit) {
        PersonalDeviceFixture(HttpClient(MockEngine { respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json")) })).use { device ->
            device.signIn()
            device.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "other", "Other", 1, 0, null, null, 2)
            val progress = Proxy.newProxyInstance(WatchProgressRepository::class.java.classLoader,
                arrayOf(WatchProgressRepository::class.java)) { _, _, _ -> Unit } as WatchProgressRepository
            val sessions = ApplePlaybackSessions(device.ids, progress)
            val type = if (episode) MediaType.SERIES else MediaType.MOVIE
            val state = DetailUiState(mediaItem = MediaItem("42", type = type, title = "Fixture"),
                streamContextSeason = if (episode) 1 else null, streamContextEpisode = if (episode) 3 else null,
                watchProgress = WatchProgress("42", type, "Fixture", positionMs = 62_000, durationMs = 600_000,
                    seasonNumber = if (episode) 1 else null, episodeNumber = if (episode) 3 else null),
                streams = listOf(initial) + alternatives, resolvedStream = ResolvedStream(initial.directUrl!!))
            val token = assertNotNull(sessions.begin(state))
            val identity = sessions.identity(token)
            val preference = sessions.preferenceKey(token)
            val attempted = mutableListOf<ParsedStream>()
            val streams = Proxy.newProxyInstance(StreamRepository::class.java.classLoader, arrayOf(StreamRepository::class.java)) { _, method, args ->
                when (method.name) {
                    "resolveStreamWithFallback" -> {
                        val candidate = args[0] as ParsedStream; attempted += candidate
                        if (switchProfile) device.select("other")
                        if (fail) throw IllegalStateException("fixture unavailable")
                        ResolvedStream(candidate.directUrl!!, fileName = resolvedName)
                    }
                    "probeStreamReadiness" -> StreamReadiness.Ready(args[0] as String)
                    else -> Unit
                }
            } as StreamRepository
            val continuation = SourceContinuationSession().apply {
                stageResolvedSource(initial, initial.directUrl!!, origin = ContinuationSelectionOrigin.MANUAL)
            }
            check(AppleSourceRecovery(device.ids, sessions, token, streams, { prefs }, { emptyMap() }, continuation), attempted)
            if (!switchProfile) {
                assertEquals(identity, sessions.identity(token))
                assertEquals(preference, sessions.preferenceKey(token))
                if (episode) assertEquals(62_000L, sessions.startPositionMs(token))
            }
        }
    }
    @Test fun askPolicyRequiresUserChoiceAndEachFallbackIsAttemptedOnlyOnce() = runTest {
        fixture { recovery, attempted ->
            assertNull(recovery.recover(original.directUrl!!, 600_000, automatic = true))
            assertTrue(attempted.isEmpty())
            val first = assertNotNull(recovery.recover(original.directUrl!!, 600_000, automatic = false))
            assertNotNull(recovery.recover(first.url, 600_000, automatic = false))
            assertNull(recovery.recover(first.url, 600_000, automatic = false))
            assertEquals(2, attempted.size)
            assertEquals(setOf(second, third), attempted.toSet())
        }
    }
    @Test fun configuredRetryLimitBoundsUnavailableSources() = runTest {
        fixture(StreamPreferences(sourceFallbackPolicy = SourceFallbackPolicy.BEST_AVAILABLE, maxFallbackAttempts = 1), fail = true) { recovery, attempted ->
            assertNull(recovery.recover(original.directUrl!!, 600_000, automatic = true))
            assertFalse(recovery.available())
            assertEquals(1, attempted.size)
        }
    }
    @Test fun profileSwitchDuringResolutionCannotHandThePreviousProfilesSourceToThePlayer() = runTest {
        fixture(switchProfile = true) { recovery, attempted ->
            assertFailsWith<kotlinx.coroutines.CancellationException> {
                recovery.recover(original.directUrl!!, 600_000, automatic = false)
            }
            assertFalse(recovery.available())
            assertEquals(1, attempted.size)
        }
    }

    @Test fun automaticAndManualRecoveryKeepTheEpisodeAndResumePoint() = runTest {
        val first = original.copy(title = "Show.S01E03.1080p.A")
        val replacement = second.copy(title = "Show.S01E03.1080p.B")
        for (auto in listOf(false, true)) {
            fixture(StreamPreferences(sourceFallbackPolicy = SourceFallbackPolicy.BEST_AVAILABLE),
                initial = first, alternatives = listOf(replacement), episode = true) { recovery, _ ->
                recovery.started(first.directUrl!!, 600_000)
                val result = assertNotNull(recovery.recover(first.directUrl!!, 600_000, auto))
                assertEquals(replacement.directUrl, result.url)
                recovery.started(result.url, 600_000)
            }
        }
    }

    @Test fun neverCarryPositionIntoAnExplicitlyDifferentCut() = runTest {
        val movie = original.copy(title = "Movie.Theatrical.1080p")
        fixture(initial = movie, alternatives = listOf(second.copy(title = "Movie.Extended.1080p"))) { recovery, _ ->
            recovery.started(movie.directUrl!!, 600_000)
            assertNull(recovery.recover(movie.directUrl!!, 600_000, false))
        }
    }

    @Test fun neverCarryPositionIntoAnExplicitlyDifferentEpisode() = runTest {
        val episode = original.copy(title = "Show.S01E03.1080p")
        fixture(StreamPreferences(sourceFallbackPolicy = SourceFallbackPolicy.BEST_AVAILABLE), initial = episode,
            alternatives = listOf(second.copy(title = "Show.S01E04.1080p")), episode = true) { recovery, _ ->
            recovery.started(episode.directUrl!!, 600_000)
            assertNull(recovery.recover(episode.directUrl!!, 600_000, true))
        }
    }

    @Test fun wrongFileInsideResolvedPackIsNotResumed() = runTest {
        fixture(episode = true, resolvedName = "Show.S01E04.1080p.mkv") { recovery, attempted ->
            assertNull(recovery.recover(original.directUrl!!, 600_000, false))
            assertTrue(attempted.isNotEmpty())
        }
    }
}
