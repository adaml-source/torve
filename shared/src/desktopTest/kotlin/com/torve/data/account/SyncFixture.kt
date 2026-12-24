package com.torve.data.account

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.data.auth.AuthClient
import com.torve.data.auth.UserIdProvider
import com.torve.data.network.HttpClientFactory
import com.torve.data.profile.HouseholdSyncService
import com.torve.data.progress.PreferencesRepositoryImpl
import com.torve.db.TorveDatabase
import com.torve.domain.security.SecureStorage
import com.torve.presentation.settings.SettingsRefreshNotifier
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.*

/** Only the server is simulated. Each reader has its own SQLDelight connection and ledger. */
internal class SyncEndpoint {
    var values = emptyMap<String, String?>()
    var offline = false
    @Volatile var writes = 0
    var beforeReply: suspend () -> Unit = {}
    val client = HttpClient(MockEngine { request ->
        check(request.url.encodedPath == "/me/account-settings")
        if (request.method == HttpMethod.Patch) {
            writes++
            if (offline) return@MockEngine respondError(HttpStatusCode.ServiceUnavailable)
            val patch = Json.parseToJsonElement(request.body.toByteArray().decodeToString())
                .jsonObject.getValue("settings").jsonObject
            values = values + patch.mapValues { it.value.jsonPrimitive.contentOrNull }
        } else check(request.method == HttpMethod.Get)
        val reply = buildJsonObject { put("settings", Json.encodeToJsonElement(values)) }
        beforeReply()
        respond(reply.toString(), headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
    }) {
        install(ContentNegotiation) { json(HttpClientFactory.json) }
    }
}

internal class SyncFixture(
    endpoint: SyncEndpoint,
    private val restartFile: java.nio.file.Path? = null,
    create: Boolean = true,
) : AutoCloseable {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    val db = TorveDatabase(driver)
    private lateinit var auth: AuthClient
    var profile = "default"
    private val ids = UserIdProvider({ profile }) { auth }
    private val local = PreferencesRepositoryImpl(db, ids)
    private val api = AccountSettingsApi(endpoint.client, { "https://fixture.invalid" })
    private val notifier = SettingsRefreshNotifier()
    private val storage = object : SecureStorage {
        override suspend fun getString(key: String) = if (key == AuthClient.KEY_AUTH_ACCESS_TOKEN) "fixture" else null
        override suspend fun putString(key: String, value: String) = Unit
        override suspend fun remove(key: String) = Unit
    }
    init {
        if (create) TorveDatabase.Schema.create(driver)
        else transferDatabase("restore from")
        auth = AuthClient(local, storage, endpoint.client, { error("Unexpected call") }, { error("Unexpected registration") })
    }
    val household = HouseholdSyncService(db, auth, api, ids, notifier, automatic = false)
    /** The app's own setting: edits are announced, so an unchanged account needs no library read. */
    fun trackedHousehold() = HouseholdSyncService(db, auth, api, ids, notifier, automatic = false,
        tracksChanges = true, fetchIntervalMs = 0L)
    val settings = AccountSettingsRepositoryImpl(auth, api, local, notifier, db, ids::currentProfileId)
    val preferences = AccountAwarePreferencesRepository(local, settings, ids)

    suspend fun signIn(id: String = "alice") {
        local.setString(AuthClient.KEY_AUTH_USER_ID, id)
        local.setString(AuthClient.KEY_AUTH_EMAIL, "fixture@example.invalid")
        check(auth.restoreCachedSessionUser()?.id == id)
    }

    // One connection per simulated device. Save/load a real SQLite image so the
    // process restart has no shared driver, observers or repository state.
    private fun transferDatabase(command: String) {
        val path = checkNotNull(restartFile).toAbsolutePath().toString()
        driver.getConnection().createStatement().use { it.executeUpdate("$command '$path'") }
    }

    override fun close() {
        household.clear()
        if (restartFile != null) transferDatabase("backup to")
        driver.close()
    }
}
