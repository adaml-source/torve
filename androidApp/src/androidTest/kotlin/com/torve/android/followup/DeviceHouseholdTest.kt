package com.torve.android.followup

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.torve.android.sync.forTarget
import com.torve.android.sync.wireKey
import com.torve.android.sync.network.TorveSyncApiClient
import org.junit.Test
import org.junit.runner.RunWith
import com.torve.android.ui.player.PlayerViewingSession
import com.torve.data.account.*
import com.torve.data.auth.*
import com.torve.data.metadata.TmdbApiClient
import com.torve.data.network.HttpClientFactory
import com.torve.data.profile.*
import com.torve.data.progress.*
import com.torve.data.simkl.SimklClient
import com.torve.data.trakt.TraktClient
import com.torve.data.trakt.api.TraktAuthorizedApi
import com.torve.data.trakt.auth.TraktTokenStore
import com.torve.data.trakt.repo.TraktSyncRepositoryImpl
import com.torve.db.TorveDatabase
import com.torve.domain.integrations.*
import com.torve.domain.model.*
import com.torve.domain.security.SecureStorage
import com.torve.presentation.home.latestHomeResume
import com.torve.presentation.settings.SettingsRefreshNotifier
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

// Three independent files and mock transports per scenario. No dependency injection or real endpoint.
private const val length = 180000L
private const val film = "film"
private const val posterMovie = "901"
private const val stepKey = "seek_step_seconds"
private const val endpoint = "https://fixture.invalid"
private fun account(id: Int) = UUID(0, id.toLong()).toString()
private val jsonHeader = headersOf(HttpHeaders.ContentType, "application/json")

private object Synthetic : SecureStorage, IntegrationSecretStore {
    override suspend fun getString(key: String) = if (key == AuthClient.KEY_AUTH_ACCESS_TOKEN) "fixture" else null
    override suspend fun putString(key: String, value: String) = Unit
    override suspend fun remove(key: String) = Unit
    override suspend fun get(key: IntegrationSecretKey, subKey: String?): String? = null
    override suspend fun put(key: IntegrationSecretKey, value: String, subKey: String?) = error("Unexpected integration")
    override suspend fun remove(key: IntegrationSecretKey, subKey: String?) = Unit
    override suspend fun setStorageMode(key: IntegrationSecretKey, mode: IntegrationStorageMode) = Unit
    override suspend fun getStorageMode(key: IntegrationSecretKey) = IntegrationStorageMode.DEVICE_ONLY
    override suspend fun clearAllSecrets() = Unit
}


internal class Replica(
    context: android.content.Context,
    name: String,
    private val shared: MutableMap<String, JsonElement>
) {
    private val driver = AndroidSqliteDriver(TorveDatabase.Schema, context, name)
    private val db = TorveDatabase(driver)
    private val q = db.torveQueries
    @Volatile var rejectPatch = false
    @Volatile var beforeGetReply: (suspend () -> Unit)? = null
    @Volatile var beforePatchCommit: (suspend () -> Unit)? = null
    @Volatile var beforePatchReply: (suspend () -> Unit)? = null
    @Volatile var serverReply: ((Boolean) -> JsonObject)? = null
    @Volatile var lastPatchBody: ByteArray? = null
        private set
    val patches = AtomicInteger()
    val failedPatches = AtomicInteger()
    private val artCalls = AtomicInteger()
    private val wire = HttpClient(MockEngine { request ->
        check(request.url.host == "fixture.invalid" && request.url.encodedPath == "/me/account-settings")
        val patch = request.method == HttpMethod.Patch
        if (patch) {
            if (rejectPatch) {
                failedPatches.incrementAndGet()
                throw IOException("Fixture offline")
            }
            val bytes = request.body.toByteArray()
            val body = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
            lastPatchBody = bytes
            beforePatchCommit?.invoke()
            shared.putAll(body.getValue("settings").jsonObject)
            patches.incrementAndGet()
        } else check(request.method == HttpMethod.Get)
        val snapshot = (serverReply?.invoke(patch) ?: buildJsonObject { put("settings", JsonObject(shared)) }).toString()
        if (patch) beforePatchReply?.invoke() else beforeGetReply?.invoke()
        respond(snapshot, headers = jsonHeader)
    }) { install(ContentNegotiation) { json(HttpClientFactory.json) } }
    private val media = HttpClient(MockEngine { request ->
        check(request.url.host == "fixture.invalid" && request.url.encodedPath == "/movie/901")
        artCalls.incrementAndGet()
        respond("""{"id":901,"title":"Fixture","poster_path":"/fixture-art","backdrop_path":"/fixture-bg"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }) { install(ContentNegotiation) { json(HttpClientFactory.json) } }
    private lateinit var auth: AuthClient
    private val ids = UserIdProvider({ id -> q.getActiveProfile(id).executeAsOneOrNull()?.id }) { auth }
    private val prefs = PreferencesRepositoryImpl(db, ids)
    private val api = AccountSettingsApi(wire, { endpoint }, profileIdProvider = ids::currentProfileId)
    private val notifier = SettingsRefreshNotifier()
    init {
        auth = AuthClient(prefs, Synthetic, wire, { error("Unexpected login") }, { error("Unexpected registration") })
    }
    val service = HouseholdSyncService(db, auth, api, ids, notifier, automatic = false)
    val settings = AccountSettingsRepositoryImpl(auth, api, prefs, notifier, db, ids::currentProfileId)
    val preferences = AccountAwarePreferencesRepository(prefs, settings, ids)
    private val tokens = TraktTokenStore(Synthetic, HttpClientFactory.json)
    private val trakt = TraktAuthorizedApi(TraktClient(media, HttpClientFactory.json), tokens)
    val progress = WatchProgressRepositoryImpl(
        db, trakt,
        TmdbApiClient(media, apiKeyProvider = { error("No key") }, resolvedHostProvider = { emptyList() },
                      baseUrl = "https://fixture.invalid"),
        TraktSyncRepositoryImpl(db, trakt, tokens, HttpClientFactory.json), SimklClient(media), Synthetic, ids,
    )


    suspend fun restore(n: Int = 1) {
        prefs.setString(AuthClient.KEY_AUTH_USER_ID, account(n))
        prefs.setString(AuthClient.KEY_AUTH_EMAIL, "fixture$n@example.invalid")
        check(auth.restoreCachedSessionUser()?.id == account(n))
    }
    fun profiles() {
        q.insertProfile(account(1),"default","Default",0,1,null,null,100L)
        q.insertProfile(account(1),"child","Child",1,0,null,"PG",101L)
    }
    fun choose(id: String) {
        q.setActiveProfile(id,account(1))
        check(ids.currentProfileId() == id)
    }
    suspend fun refresh() { check(service.refresh(true)) { "household refresh failed" } }
    suspend fun pullPreferences() { check(settings.refreshIfStale(true).error == null) }
    suspend fun sent() {
        val result = withTimeout(8000) { settings.state.first { !it.hasPendingPush || it.lastError != null } }
        check(result.lastError == null)
    }
    suspend fun read(id: String = film) = progress.getProgress(id)
    suspend fun offer(id: String = film): Long? =
        latestHomeResume(progress.getInProgress(30).filter { it.mediaId == id })?.positionMs
    suspend fun artwork() = coroutineScope {
        val before = checkNotNull(read(posterMovie))
        check(before.posterUrl == null)
        val signal = async(start = CoroutineStart.UNDISPATCHED) { progress.progressChanges.first() }
        check(offer(posterMovie) == before.positionMs)
        withTimeout(5000) { signal.await() }
        val after = checkNotNull(read(posterMovie))
        check(artCalls.get() == 1 && after.posterUrl?.endsWith("fixture-art") == true)
        check(after.updatedAt == before.updatedAt && after.positionMs == before.positionMs)
    }

    fun queued(key: String) = q.getPreference(account(1), "account_settings_pending_v1:" + key).executeAsOneOrNull()
    // Real tracker and Android disposal save sink. Synthetic decoder samples, no native rendering.
    suspend fun play(stop: Long, id: String = film, start: Long = 0L,
                     seek: Boolean = false, episode: Int? = null) {
        val session = PlayerViewingSession(length)
        var elapsed = 0L
        fun sample(position: Long) {
            session.observe(position, length, elapsed, true, true, 1.0)
            elapsed += 1000
        }
        sample(start)
        read(id)?.let { progress.playbackCoverage(it) }?.let(session::restore)
        val from = if (seek) {
            sample(start + 1000)
            session.discontinuity()
            stop - 2000L
        } else start + 1000
        for (pos in from..stop step 1000) sample(pos)
        val coverage = checkNotNull(session.coverage(length))
        check(coverage.ranges.last().endMs >= stop)
        val row = WatchProgress(id, if (episode == null) MediaType.MOVIE else MediaType.SERIES, "Fixture",
                                positionMs = stop, durationMs = length, seasonNumber = episode?.let { 1 },
                                episodeNumber = episode, showTitle = episode?.let { "Series" })
        progress.savePlaybackProgress(row, coverage)
        check(read(id)?.positionMs == stop)
    }
    fun close() {
        service.clear()
        wire.close()
        media.close()
        driver.close()
    }
}


private class Scenario {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "sync-test-" + UUID.randomUUID().toString()
    private val replicas = mutableMapOf<String, Replica>()
    val shared = java.util.concurrent.ConcurrentHashMap<String, JsonElement>()

    suspend fun open(id: String): Replica {
        val name = "$prefix-$id.db"
        replicas[name]?.close()
        val instance = Replica(context, name, shared)
        replicas[name] = instance
        instance.restore()
        return instance
    }

    fun close() {
        for ((file, replica) in replicas) {
            replica.close()
            check(context.deleteDatabase(file))
        }
    }
}

private fun scenario(test: suspend Scenario.() -> Unit) = runBlocking {
    val scenario = Scenario()
    try {
        withTimeout(45000) { scenario.test() }
    } finally {
        scenario.close()
    }
}
@RunWith(AndroidJUnit4::class)
class DeviceHouseholdTest {
    @Test fun artworkCannotOutrankPlayback() {
        for (intent in listOf(105000L, 45000L, null, 75000L)) {
            for (artFirst in listOf(false, true)) scenario {
                val a = open("writer")
                val b = open("stale")
                a.play(75000, posterMovie)
                a.refresh()
                b.refresh()
                val uploads = b.patches.get()
                when (intent) {
                    null -> a.progress.deleteProgress(posterMovie)
                    75000L -> Unit
                    else -> a.play(intent, posterMovie, 75000, seek = intent < 75000)
                }
                if (!artFirst) a.refresh()
                b.artwork()
                b.refresh()
                if (artFirst) {
                    a.refresh()
                    b.refresh()
                }
                val c = open("clean")
                check(c.read(posterMovie) == null)
                c.refresh()
                check(b.patches.get() == uploads) { "Artwork triggered a PATCH" }
                check(b.read(posterMovie)?.positionMs == intent && c.read(posterMovie)?.positionMs == intent) {
                    "Unexpected progress after intent=$intent artFirst=$artFirst"
                }
                if (intent != null) check(b.read(posterMovie)?.posterUrl?.endsWith("fixture-art") == true)
                else {
                    val raw = shared.getValue("household_v1:default:progress:$posterMovie").jsonPrimitive.content
                    check(Json.parseToJsonElement(raw).jsonObject.getValue("deleted").jsonPrimitive.boolean)
                }
            }
        }
    }

    @Test fun editsDuringStaleReadSurviveFailedPatchAndReopen() {
        for (remove in listOf(true, false)) scenario {
            val a = open("writer")
            val b = open("stale")
            a.play(75000)
            a.refresh()
            b.refresh()
            a.play(105000, start = 75000)
            a.refresh()
            b.beforeGetReply = {
                if (remove) b.progress.deleteProgress(film)
                else b.play(37000, start = 75000, seek = true)
            }
            b.rejectPatch = true
            check(!b.service.refresh(true))
            check(b.failedPatches.get() == 1 && b.service.state.value.pendingChanges == 1)
            val expected = if (remove) null else 37000L
            val reopened = open("stale")
            check(reopened.read()?.positionMs == expected)
            reopened.refresh()
            check(reopened.patches.get() == 1 && reopened.service.state.value.pendingChanges == 0)
            val c = open("clean")
            c.refresh()
            check(c.read()?.positionMs == expected && c.offer() == expected)
            a.refresh()
            check(a.read()?.positionMs == expected)
        }
    }

    @Test fun seekCompletionAndReplayRemainDistinct() = scenario {
        val a = open("writer")
        val b = open("reader")
        a.play(161000, seek = true)
        a.refresh()
        b.refresh()
        check(b.offer() == 161000L && b.read()?.verifiedWatched == false)
        a.play(165000)
        check(a.read()?.isWatched() == true)
        a.refresh()
        b.refresh()
        check(b.read()?.isWatched() == true && b.offer() == null)
        b.progress.deleteProgress(film)
        b.refresh()
        a.refresh()
        check(a.read() == null)
        b.play(33000)
        b.refresh()
        a.refresh()
        val c = open("clean")
        c.refresh()
        check(a.offer() == 33000L && c.offer() == 33000L)
    }

    @Test fun offlineProfileEditsRetryAndOldAcknowledgmentCannotClearNewValue() = scenario {
        val a = open("writer")
        val key = "profilepref_v1:child:$stepKey"
        a.profiles()
        a.choose("child")
        a.rejectPatch = true
        for (value in listOf("10", "20")) {
            a.preferences.setString(stepKey, value)
            withTimeout(6000) { a.settings.state.first { it.lastError != null } }
            check(a.queued(key) == JsonPrimitive(value).toString())
        }
        check(a.failedPatches.get() == 2 && shared.isEmpty())
        val restarted = open("writer")
        check(restarted.preferences.getString(stepKey) == "20")
        restarted.restore(2)
        check(restarted.preferences.getString(stepKey) == null)
        restarted.restore()
        restarted.pullPreferences()
        check(restarted.queued(key) == null && shared[key] == JsonPrimitive("20"))
        restarted.beforePatchReply = {
            restarted.beforePatchReply = null
            restarted.preferences.setString(stepKey, "30")
            check(restarted.queued(key) == JsonPrimitive("30").toString())
        }
        restarted.preferences.setString(stepKey, "10")
        restarted.sent()
        check(restarted.queued(key) == null && shared[key] == JsonPrimitive("30"))
        val b = open("clean")
        b.profiles()
        b.pullPreferences()
        check(b.preferences.getString(stepKey) == null)
        b.choose("child")
        check(b.preferences.getString(stepKey) == "30")
        b.rejectPatch = true
        b.preferences.remove(stepKey)
        withTimeout(6000) { b.settings.state.first { it.lastError != null } }
        check(b.queued(key) == "null")
        val fresh = open("clean")
        fresh.pullPreferences()
        restarted.pullPreferences()
        check(fresh.queued(key) == null && restarted.preferences.getString(stepKey) == null)
        check(shared[key] == JsonNull)
    }

    @Test fun optionalDeviceAttributionAndStaleEpisodeGuards() = scenario {
        val a = open("writer")
        a.profiles()
        a.play(75000, "series", episode = 2)
        val original = checkNotNull(a.read("series"))
        val target = checkNotNull(WatchStateTarget.from(account(1), original))
        var extra = ""
        var echo = target.wireKey()
        var revision = original.updatedAt + 1000
        val transport = HttpClient(MockEngine { request ->
            check(request.url.host == "fixture.invalid" && request.url.encodedPath == "/me/watch_state/latest")
            check(request.url.parameters["content_id"] == target.wireKey())
            val timestamp = java.time.Instant.ofEpochMilli(revision)
            respond("""{"provider":"torve-v2","content_id":"$echo","position_ms":43000,"reported_at":"$timestamp"$extra}""",
                headers = jsonHeader)
        }) { install(ContentNegotiation) { json(HttpClientFactory.json) } }
        try {
            val api = TorveSyncApiClient(transport, endpoint)
            suspend fun load() = checkNotNull(api.getLatestWatchState("fixture", target.wireKey())).forTarget(target)
            for (shape in listOf("", ""","device_id":null""", ""","device_id":"synthetic"""")) {
                extra = shape
                val report = checkNotNull(load())
                val expected = checkNotNull(a.read("series"))
                check(a.progress.applyRemoteBookmark(expected, report))
                val stored = checkNotNull(a.read("series"))
                check(stored.positionMs == 43000L && stored.updatedAt == revision)
                check(!a.progress.applyRemoteBookmark(stored, report))
                revision += 1000
            }
            val current = checkNotNull(a.read("series"))
            echo = checkNotNull(WatchStateTarget.from(account(1), current.copy(episodeNumber = 3))).wireKey()
            check(load() == null)
            echo = checkNotNull(WatchStateTarget.from(account(1) + "::profile:child", current)).wireKey()
            check(load() == null)
            echo = target.wireKey()
            val delayed = checkNotNull(load())
            a.choose("child")
            a.play(27000, "series", episode = 2)
            check(!a.progress.applyRemoteBookmark(checkNotNull(a.read("series")), delayed))
            check(a.read("series")?.positionMs == 27000L)
            a.choose("default")
            a.play(32000, "series", episode = 3)
            check(!a.progress.applyRemoteBookmark(current, delayed))
            check(a.read("series")?.episodeNumber == 3 && a.read("series")?.positionMs == 32000L)
            a.progress.deleteProgress("series")
            check(!a.progress.applyRemoteBookmark(current, delayed) && a.read("series") == null)
        } finally {
            transport.close()
        }
    }
}
