package com.torve.android.ui.tv

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.TorveApp
import com.torve.android.TvMainActivity
import com.torve.data.auth.AuthClient
import com.torve.data.metadata.KEY_TMDB_CATALOGUE_ENABLED
import com.torve.data.metadata.KEY_TMDB_ENRICHMENT_ENABLED
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.WatchProgressRepository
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

/** Real activity/menu integration; only the spare debug guest may run this probe. */
class TvAppStartupActivityTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun fullScreenIndicatorPrecedesTheActualMenuAndHomeIsAccessibleOnReveal() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("torveStartupProbe") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertTrue(context.packageName.endsWith(".debug"))
        assertTrue((context.applicationContext as TorveApp).koinReady.await(20, TimeUnit.SECONDS))
        val graph = GlobalContext.get()
        assertNull(runBlocking(Dispatchers.IO) { graph.get<AuthClient>().restoreCachedSessionUser() })
        val originalPrefs = graph.get<PreferencesRepository>()
        val originalProgress = graph.get<WatchProgressRepository>()
        val values = ConcurrentHashMap<String, String>().apply {
            put(KEY_TMDB_CATALOGUE_ENABLED, "true"); put(KEY_TMDB_ENRICHMENT_ENABLED, "true")
            put("enabled_streaming_services", "[8,350]")
        }
        val removed = ConcurrentHashMap.newKeySet<String>()
        val prefs = object : PreferencesRepository {
            override suspend fun getString(key: String): String? = when {
                key in removed -> null
                values.containsKey(key) -> values[key]
                key.contains("home_startup_snapshot_v1") || key.contains("home_snapshot_v5") -> null
                else -> originalPrefs.getString(key)
            }
            override suspend fun setString(key: String, value: String) { removed.remove(key); values[key] = value }
            override suspend fun remove(key: String) { values.remove(key); removed.add(key) }
        }
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val progress = object : WatchProgressRepository by originalProgress {
            override suspend fun getInProgress(limit: Long): List<WatchProgress> {
                started.complete(Unit); release.await()
                return listOf(WatchProgress("155", MediaType.MOVIE, "The Dark Knight",
                    positionMs = 120_000, durationMs = 9_120_000, updatedAt = System.currentTimeMillis()))
            }
        }
        graph.declare<PreferencesRepository>(prefs, allowOverride = true)
        graph.declare<WatchProgressRepository>(progress, allowOverride = true)
        val folder = context.getExternalFilesDir(null)!!
        val report = JSONObject()
        var scenario: ActivityScenario<TvMainActivity>? = null
        fun screenshot(name: String) {
            rule.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
                File(folder, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        try {
            scenario = ActivityScenario.launch(TvMainActivity::class.java)
            scenario.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            rule.waitUntil(30_000) { started.isCompleted }
            rule.onNodeWithTag("tv_app_loading").assertIsDisplayed()
            rule.onNodeWithTag("tv_nav_rail_panel").assertDoesNotExist()
            rule.onNodeWithText("Continue Watching").assertDoesNotExist()
            screenshot("app-startup-loading.png")
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            report.put("menuAbsentWhileHomePending", true).put("fullScreenIndicatorVisible", true)
            release.complete(Unit)
            rule.waitUntil(30_000) {
                runCatching { rule.onNodeWithTag("tv_nav_rail_panel").assertIsDisplayed() }.isSuccess
            }
            val top = rule.onNode((hasText("The Dark Knight") or hasContentDescription("The Dark Knight")) and hasClickAction())
            rule.waitUntil(15_000) { runCatching { top.assertIsFocused().assertIsDisplayed() }.isSuccess }
            rule.onNodeWithTag("tv_app_loading").assertDoesNotExist()
            screenshot("app-startup-ready.png")
            report.put("menuAppearedAfterLocalRows", true).put("topHomePosterFocusedOnReveal", true).put("passed", true)
        } finally {
            release.complete(Unit)
            scenario?.close()
            graph.declare<PreferencesRepository>(originalPrefs, allowOverride = true)
            graph.declare<WatchProgressRepository>(originalProgress, allowOverride = true)
            report.put("persistentProgressWrites", false).put("homePreferencesHeldInMemory", true)
            File(folder, "app-startup-observations.json").writeText(report.toString(2))
        }
    }
}
