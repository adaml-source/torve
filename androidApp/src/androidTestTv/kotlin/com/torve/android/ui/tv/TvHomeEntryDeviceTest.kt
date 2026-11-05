package com.torve.android.ui.tv

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.TorveApp
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.tv.screens.TvHomeScreen
import com.torve.data.auth.AuthClient
import com.torve.data.metadata.KEY_TMDB_CATALOGUE_ENABLED
import com.torve.data.metadata.KEY_TMDB_ENRICHMENT_ENABLED
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.WatchProgressRepository
import com.torve.presentation.home.HomeViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Opt-in real Home bootstrap with a delayed local read in the spare's guest debug sandbox. */
class TvHomeEntryDeviceTest {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun homeDoesNotEnterNetflixBeforeItsLocalResumeRowIsReady() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("torveHomeEntryProbe") == "true")
        assertTrue(rule.activity.packageName.endsWith(".debug"))
        assertTrue((rule.activity.application as TorveApp).koinReady.await(20, TimeUnit.SECONDS))
        val graph = GlobalContext.get()
        assertNull("Use the isolated guest sandbox only", runBlocking(Dispatchers.IO) { graph.get<AuthClient>().restoreCachedSessionUser() })
        val originalPrefs = graph.get<PreferencesRepository>()
        val originalProgress = graph.get<WatchProgressRepository>()
        // All preference writes, including startup snapshots, stay in memory.
        val values = ConcurrentHashMap<String, String>().apply {
            put(KEY_TMDB_CATALOGUE_ENABLED, "true")
            put(KEY_TMDB_ENRICHMENT_ENABLED, "true")
            put("enabled_streaming_services", "[8,350]")
        }
        val removed = ConcurrentHashMap.newKeySet<String>()
        val fixturePrefs = object : PreferencesRepository {
            override suspend fun getString(key: String): String? = when {
                key in removed -> null
                values.containsKey(key) -> values[key]
                key.contains("home_startup_snapshot_v1") || key.contains("home_snapshot_v5") -> null
                else -> originalPrefs.getString(key)
            }
            override suspend fun setString(key: String, value: String) { removed.remove(key); values[key] = value }
            override suspend fun remove(key: String) { values.remove(key); removed.add(key) }
        }
        val localReadStarted = CompletableDeferred<Unit>()
        val releaseLocalRead = CompletableDeferred<Unit>()
        val fixtureProgress = object : WatchProgressRepository by originalProgress {
            override suspend fun getInProgress(limit: Long): List<WatchProgress> {
                localReadStarted.complete(Unit)
                releaseLocalRead.await()
                return listOf(WatchProgress("155", MediaType.MOVIE, "The Dark Knight",
                    positionMs = 120_000, durationMs = 9_120_000, updatedAt = System.currentTimeMillis()))
            }
        }
        graph.declare<PreferencesRepository>(fixturePrefs, allowOverride = true)
        graph.declare<WatchProgressRepository>(fixtureProgress, allowOverride = true)
        val report = JSONObject()
        val started = SystemClock.elapsedRealtime()
        var entryRegistrations = 0
        val folder = rule.activity.getExternalFilesDir(null)!!
        try {
            rule.setContent { MaterialTheme {
                TvHomeScreen(railFocusRequester = remember { FocusRequester() }, headerFocusRequester = null,
                    onMediaClick = {}, onFirstContentRequester = { entryRegistrations++ }, onContentFocused = {})
            } }
            rule.waitUntil(20_000) { localReadStarted.isCompleted && 8 in graph.get<HomeViewModel>().enabledServiceIds.value }
            rule.onNodeWithTag("tv_initial_content_pending").assertIsDisplayed()
            assertEquals("Root must not receive a premature provider or loading target", 0, entryRegistrations)
            report.put("providerReadyWhileLocalReadPending", true).put("prematureEntryRegistrations", entryRegistrations)
            releaseLocalRead.complete(Unit)
            val top = rule.onNode((hasText("The Dark Knight") or hasContentDescription("The Dark Knight")) and hasClickAction())
            rule.waitUntil(20_000) { runCatching { top.assertIsFocused().assertIsDisplayed() }.isSuccess }
            report.put("topRowFocusedMs", SystemClock.elapsedRealtime() - started)
                .put("localRowsMarkedReady", graph.get<HomeViewModel>().state.value.initialPersonalRowsLoaded)
            val until = SystemClock.elapsedRealtime() + 3_000
            while (SystemClock.elapsedRealtime() < until) {
                Thread.sleep(100)
                top.assertIsFocused().assertIsDisplayed()
            }
            rule.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
                File(folder, "home-entry-verified.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            report.put("passed", true).put("focusStableDuringLateDataMs", 3_000)
        } finally {
            releaseLocalRead.complete(Unit)
            graph.declare<PreferencesRepository>(originalPrefs, allowOverride = true)
            graph.declare<WatchProgressRepository>(originalProgress, allowOverride = true)
            report.put("totalMs", SystemClock.elapsedRealtime() - started)
                .put("persistentProgressWrites", false).put("homePreferencesHeldInMemory", true)
            File(folder, "home-entry-observations.json").writeText(report.toString(2))
        }
    }
}
