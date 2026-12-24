package com.torve.data.stats

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.data.auth.AuthClient
import com.torve.data.auth.UserIdProvider
import com.torve.db.TorveDatabase
import com.torve.domain.model.MediaType
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.security.SecureStorage
import com.torve.domain.stats.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class WatchSessionOwnershipTest {
    @Test
    fun queuedSessionCannotMoveToAnotherProfile() = runBlocking {
        val storage = object : SecureStorage, PreferencesRepository, DeviceLocalSettingsRepository {
            override suspend fun getString(key: String): String? = null
            override suspend fun setString(key: String, value: String) = Unit
            override suspend fun putString(key: String, value: String) = Unit
            override suspend fun remove(key: String) = Unit
        }
        val client = HttpClient(MockEngine { error("Offline fixture") })
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            TorveDatabase.Schema.create(driver)
            val db = TorveDatabase(driver)
            val auth = AuthClient(storage, storage, client, { error("account") }, { error("registration") })
            var profile = "default"
            val users = UserIdProvider({ profile }) { auth }
            val repo = WatchStatsRepositoryImpl(db, storage, users)
            val owner = users.currentDataUserId()
            val session = WatchSession(
                id = "primary-film", userId = owner, mediaId = "film", mediaType = MediaType.MOVIE,
                title = "Film", startedAt = 1L, source = WatchSessionSource.TORVE_PLAYER,
                status = WatchSessionStatus.COMPLETED, countedWatchMs = 1000L,
                runtimeConfidence = RuntimeConfidence.MEASURED, createdAt = 1L, updatedAt = 1L,
            )
            repo.upsertSession(session)
            profile = "child"
            val child = users.currentDataUserId()
            repo.upsertSession(session.copy(id = "delayed"))
            repo.upsertSession(session.copy(id = "child-film", userId = child))
            fun ids(user: String) = db.torveQueries.selectWatchSessionsForUser(user).executeAsList().map { it.id }
            assertEquals(listOf("child-film"), ids(child))
            assertEquals(listOf("primary-film"), ids(owner))
        } finally {
            driver.close()
            client.close()
        }
    }
}
