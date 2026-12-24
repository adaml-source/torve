package com.torve.android.tv.screens

import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.community.MdbListManager
import com.torve.android.ui.theme.TorveTheme
import com.torve.data.auth.UserIdProvider
import com.torve.data.mdblist.MdbListApi
import com.torve.data.mdblist.MdbListRepository
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.integrations.IntegrationStorageMode
import com.torve.domain.repository.PreferencesRepository
import com.torve.presentation.mdblist.*
import com.torve.presentation.settings.SettingsRefreshNotifier
import com.torve.presentation.settings.ThemeMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.koin.mp.KoinPlatform
import java.util.concurrent.atomic.AtomicInteger

class TvMdbListFailureTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun ownAndPopularRecoverIndependently() {
        val own = AtomicInteger(403)
        val top = AtomicInteger(200)
        val popularCalls = AtomicInteger()
        val prefs = object : PreferencesRepository {
            override suspend fun getString(key: String): String? = null
            override suspend fun setString(key: String, value: String) = Unit
            override suspend fun remove(key: String) = Unit
        }
        val store = object : IntegrationSecretStore {
            override suspend fun get(key: IntegrationSecretKey, subKey: String?) = "test-key"
            override suspend fun put(key: IntegrationSecretKey, value: String, subKey: String?) = Unit
            override suspend fun remove(key: IntegrationSecretKey, subKey: String?) = Unit
            override suspend fun setStorageMode(key: IntegrationSecretKey, mode: IntegrationStorageMode) = Unit
            override suspend fun getStorageMode(key: IntegrationSecretKey) = IntegrationStorageMode.DEVICE_ONLY
            override suspend fun clearAllSecrets() = Unit
        }
        val client = HttpClient(MockEngine { request ->
            val code = when (request.url.encodedPath) {
                "/lists/user" -> own.get()
                "/lists/top" -> { popularCalls.incrementAndGet(); top.get() }
                else -> 429
            }
            if (code == -1) throw java.io.IOException("test-key")
            respond(when (code) {
                200 -> """[{"id":42,"name":"Cinema","description":null,"extra":1}]"""
                201 -> "malformed"
                else -> "private response test-key"
            }, HttpStatusCode.fromValue(code))
        })
        val api = MdbListApi(client)
        val model = MdbListViewModel(api, MdbListRepository(api, prefs), prefs, store,
            KoinPlatform.getKoin().get<UserIdProvider>(), SettingsRefreshNotifier())
        try {
            compose.setContent {
                TorveTheme(themeMode = ThemeMode.DARK) {
                    TvEmbeddedSettings(remember { FocusRequester() }, {}) {
                        MdbListManager(onBack = {}, model = model)
                    }
                }
            }
            fun settled(check: (MdbListUiState) -> Boolean) {
                compose.waitUntil(5000) { model.state.value.let { !it.isLoadingTop && check(it) } }
                assertFalse(model.state.value.error.orEmpty().contains("test-key"))
            }
            settled { it.ownFailure == MdbListFailure.FORBIDDEN && it.topLists.size == 1 }
            compose.onNodeWithText(compose.activity.getString(R.string.mdb_forbidden), substring = true).assertExists()
            val calls = popularCalls.get()
            own.set(200)
            compose.onNodeWithText("Retry").performClick()
            settled { it.ownVerified && it.error == null }
            assertEquals(calls, popularCalls.get())
            assertEquals("Cinema", model.state.value.ownLists.single().name)
            for ((code, problem) in listOf(
                401 to MdbListFailure.KEY_REJECTED, 429 to MdbListFailure.RATE_LIMIT,
                503 to MdbListFailure.SERVER, 504 to MdbListFailure.TIMEOUT,
                201 to MdbListFailure.BAD_RESPONSE, -1 to MdbListFailure.NETWORK,
            )) {
                top.set(code)
                compose.runOnIdle { model.retryLists(popular = true) }
                settled { it.popularFailure == problem }
                assertTrue(model.state.value.ownVerified)
                assertEquals(1, model.state.value.topLists.size)
            }
            top.set(200)
            compose.runOnIdle { model.retryLists(popular = true) }
            settled { it.error == null }
            compose.runOnIdle { model.setSearchQuery("film"); model.search() }
            settled { it.searchFailure == MdbListFailure.RATE_LIMIT }
            compose.runOnIdle { model.setSearchQuery("new query") }
            assertNull(model.state.value.searchFailure)
        } finally {
            model.close()
            client.close()
        }
    }
}
