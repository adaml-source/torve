package com.torve.data.account

import com.torve.presentation.settings.SettingsViewModel
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlin.test.*

class PendingSettingsTest {
    private val theme = SettingsViewModel.KEY_THEME_MODE

    private suspend fun SyncFixture.waitForFailure() {
        withTimeout(5000) { settings.state.first { it.lastError != null } }
    }

    private fun exercise(profile: String, remove: Boolean) = runBlocking {
        val path = Files.createTempFile("settings-sync", ".db")
        val remote = if (profile == "default") theme else "profilepref_v1:$profile:$theme"
        val endpoint = SyncEndpoint()
        try {
            endpoint.values = mapOf(remote to "LIGHT")
            SyncFixture(endpoint, path).use { writer ->
                writer.profile = profile
                writer.signIn()
                assertTrue(writer.settings.syncAfterSignIn().appliedChanges)
                endpoint.offline = true
                writer.preferences.setString(theme, "SYSTEM")
                writer.waitForFailure()
                if (remove) writer.preferences.remove(theme) else writer.preferences.setString(theme, "DARK")
                withTimeout(5000) {
                    writer.settings.state.first { endpoint.writes >= 2 && it.lastError != null }
                }
            }

            endpoint.offline = false
            SyncFixture(endpoint, path, create = false).use { reader ->
                reader.profile = profile
                reader.signIn("bob")
                val writes = endpoint.writes
                assertNull(reader.settings.syncAfterSignIn().error)
                assertEquals(writes, endpoint.writes)
                assertEquals("LIGHT", reader.preferences.getString(theme))
                reader.signIn()
                assertNull(reader.settings.syncAfterSignIn().error)
                val expected = if (remove) null else "DARK"
                assertEquals(expected, reader.preferences.getString(theme))
                assertEquals(expected, endpoint.values[remote])
                assertFalse(reader.settings.state.value.hasPendingPush)
                assertNull(reader.settings.refreshIfStale(force = true).error)
                assertEquals(writes + 1, endpoint.writes)
            }
        } finally {
            endpoint.client.close()
            Files.deleteIfExists(path)
        }
    }

    @Test fun reconnectAfterRestart() = exercise("default", false)
    @Test fun childProfileAfterRestart() = exercise("child", false)
    @Test fun deletionAfterRestart() = exercise("default", true)

    @Test fun anOlderAcknowledgmentCannotClearANewerEdit() = runBlocking {
        val endpoint = SyncEndpoint()
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        endpoint.beforeReply = {
            arrived.complete(Unit)
            release.await()
        }
        try {
            SyncFixture(endpoint).use { writer ->
                writer.signIn()
                withTimeout(5000) {
                    writer.preferences.setString(theme, "LIGHT")
                    arrived.await()
                    writer.preferences.setString(theme, "DARK")
                    release.complete(Unit)
                    writer.settings.state.first { !it.hasPendingPush && endpoint.writes == 2 }
                    assertEquals("DARK", endpoint.values[theme])
                    assertEquals("DARK", writer.preferences.getString(theme))
                }
            }
        } finally {
            release.complete(Unit)
            endpoint.client.close()
        }
    }

    @Test fun delayedRemovalDoesNotUndoANewLocalEdit() = runBlocking {
        val endpoint = SyncEndpoint()
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        endpoint.values = mapOf(theme to null)
        endpoint.beforeReply = {
            arrived.complete(Unit)
            release.await()
        }
        try {
            SyncFixture(endpoint).use { writer ->
                writer.signIn()
                withTimeout(5000) {
                    val read = async { writer.settings.refreshIfStale(force = true) }
                    arrived.await()
                    writer.preferences.setString(theme, "DARK")
                    release.complete(Unit)
                    assertNull(read.await().error)
                    writer.settings.state.first { !it.hasPendingPush }
                    assertEquals("DARK", writer.preferences.getString(theme))
                    assertEquals("DARK", endpoint.values[theme])
                }
            }
        } finally {
            release.complete(Unit)
            endpoint.client.close()
        }
    }

    @Test fun retryCannotCrossAccountOrProfile() = runBlocking {
        val endpoint = SyncEndpoint()
        try {
            SyncFixture(endpoint).use { writer ->
                writer.signIn()
                writer.profile = "child"
                endpoint.offline = true
                writer.preferences.setString(theme, "DARK")
                writer.waitForFailure()
                writer.profile = "default"
                writer.signIn("bob")
                endpoint.offline = false
                assertNull(writer.settings.refreshIfStale(force = true).error)
                assertTrue(endpoint.values.isEmpty())
                writer.signIn()
                assertNull(writer.settings.refreshIfStale().error)
                assertEquals(mapOf<String, String?>("profilepref_v1:child:$theme" to "DARK"), endpoint.values)
                assertNull(writer.preferences.getString(theme))
                writer.profile = "child"
                assertEquals("DARK", writer.preferences.getString(theme))
            }
        } finally { endpoint.client.close() }
    }
}
