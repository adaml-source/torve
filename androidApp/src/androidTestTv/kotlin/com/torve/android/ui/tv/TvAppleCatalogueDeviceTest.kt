package com.torve.android.ui.tv

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.TorveApp
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.tv.screens.TvSeeAllScreen
import com.torve.data.auth.AuthClient
import com.torve.data.metadata.tmdbExtensionSelection
import com.torve.data.metadata.KEY_TMDB_CATALOGUE_ENABLED
import com.torve.data.metadata.KEY_TMDB_ENRICHMENT_ENABLED
import com.torve.domain.repository.PreferencesRepository
import com.torve.domain.repository.MetadataRepository
import com.torve.data.metadata.TmdbApiClient
import com.torve.data.ratings.CinemetaImdbRatingsApi
import com.torve.domain.model.StreamingProviderCandidate
import com.torve.domain.model.resolveStreamingProviderIds
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.core.context.GlobalContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/** Explicit spare-device probe: real provider data, no playback or library mutations. */
@OptIn(ExperimentalTestApi::class)
class TvAppleCatalogueDeviceTest {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun appleProviderLoadsVisibleRatingsAndKeepsRemoteFocusDuringLateResources() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("torveCatalogueProbe") == "true")
        assertTrue((rule.activity.application as TorveApp).koinReady.await(20, TimeUnit.SECONDS))
        rule.runOnUiThread { rule.activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val folder = rule.activity.getExternalFilesDir(null)!!
        val report = File(folder, "apple-catalogue-observations.json")
        // Match TvMainActivity's local account bootstrap before constructing
        // profile-scoped repositories or checking optional catalogue permissions.
        val graph = GlobalContext.get()
        val bootstrap = runBlocking(Dispatchers.IO) {
            withTimeout(30_000) {
                val account = graph.get<AuthClient>().restoreCachedSessionUser()
                graph.get<SettingsViewModel>().awaitPlaybackSettings()
                val permission = graph.get<PreferencesRepository>().tmdbExtensionSelection()
                JSONObject().put("accountRestored", account != null)
                    .put("catalogueAllowed", permission.catalogue)
                    .put("enrichmentAllowed", permission.enrichment)
            }
        }
        report.writeText(bootstrap.toString(2))
        // The memory-test debug sandbox is deliberately signed out. Configure
        // only its guest namespace; never change a signed-in account's choices.
        val prefs = graph.get<PreferencesRepository>()
        val temporaryGuestCatalogue = !bootstrap.getBoolean("catalogueAllowed")
        val savedChoices = runBlocking(Dispatchers.IO) {
            listOf(KEY_TMDB_CATALOGUE_ENABLED, KEY_TMDB_ENRICHMENT_ENABLED).associateWith { prefs.getString(it) }
        }
        val uiPrefs = rule.activity.getSharedPreferences("tv_ui_prefs", android.content.Context.MODE_PRIVATE)
        val columnsKey = com.torve.android.tv.settings.TV_SEE_ALL_POSTER_COLUMNS_KEY
        val savedColumns = uiPrefs.all[columnsKey] as? Int
        if (temporaryGuestCatalogue) {
            assertTrue(rule.activity.packageName.endsWith(".debug"))
            assertFalse("Do not override a saved account's catalogue choices", bootstrap.getBoolean("accountRestored"))
        }
        var show by mutableStateOf(true)
        fun title(node: androidx.compose.ui.semantics.SemanticsNode) =
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
                ?: node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        fun posters() = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { node ->
            title(node)?.isNotBlank() == true &&
                node.boundsInRoot.height >= 100 && node.boundsInRoot.width >= 50
        }
        fun imdbCount() = rule.onAllNodesWithTag("rating_chip_IMDB", useUnmergedTree = true).fetchSemanticsNodes()
            .count { it.boundsInRoot.height > 0 && it.boundsInRoot.width > 0 }
        fun descendants(node: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> =
            listOf(node) + node.children.flatMap(::descendants)
        fun posterHasImdb(name: String) = rule.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes().any { node ->
            val tree = descendants(node)
            tree.any { name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() } &&
                tree.any { it.config.getOrNull(SemanticsProperties.TestTag) == "rating_chip_IMDB" }
        }
        fun focusedTitle(): String? = posters().firstOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }?.let(::title)
        val started = SystemClock.elapsedRealtime()
        val receipt = bootstrap.put("provider", "Apple TV+").put("providerId", 350)
            .put("temporaryGuestCatalogue", temporaryGuestCatalogue)
        try {
            if (temporaryGuestCatalogue) runBlocking(Dispatchers.IO) {
                savedChoices.keys.forEach { prefs.setString(it, "true") }
            }
            uiPrefs.edit().putInt(columnsKey, 6).commit()
            rule.setContent { MaterialTheme { Box(Modifier.fillMaxSize()) {
                if (show) TvSeeAllScreen("provider_movie_350", "movie", "Apple TV+", remember { FocusRequester() },
                    onMediaClick = {}, onBack = {}, onFirstContentRequester = {}, onContentFocused = {})
            } } }
            rule.waitUntil(45_000) { posters().size >= 6 }
            rule.onNodeWithText("Posters: 6").assertIsDisplayed()
            receipt.put("firstPostersMs", SystemClock.elapsedRealtime() - started)
            android.util.Log.i("TvCatalogueProbe", "first_posters_ms=${SystemClock.elapsedRealtime() - started} count=${posters().size}")
            rule.waitUntil(60_000) { imdbCount() >= 3 }
            receipt.put("primaryRatingsReadyMs", SystemClock.elapsedRealtime() - started)
                .put("visiblePosters", posters().size).put("visibleImdbChips", imdbCount())
            android.util.Log.i("TvCatalogueProbe", "ratings_ready_ms=${SystemClock.elapsedRealtime() - started} imdb=${imdbCount()} posters=${posters().size}")
            // Cropped posters can have badges below the viewport, and future
            // releases may have no published IMDb score. Audit every fully
            // visible title against the live provider, then require its badge.
            // This reads metadata only; it never publishes ratings into the UI.
            val visibleTitles = posters().filter { it.boundsInRoot.height >= it.boundsInRoot.width * 1.45f }
                .mapNotNull(::title).toSet()
            val available = runBlocking(Dispatchers.IO) { withTimeout(60_000) {
                val metadata = graph.get<MetadataRepository>()
                val providers = metadata.getWatchProviderNames("movie", "US")
                val ids = resolveStreamingProviderIds("Apple TV+", 350, "US",
                    providers.map { (id, name) -> StreamingProviderCandidate(id, name) }).joinToString("|")
                val catalogue = metadata.discover("movie", withWatchProviders = ids, watchRegion = "US").items
                val visible = catalogue.filter { it.title in visibleTitles }
                assertEquals("Every audited poster must belong to this provider page", visibleTitles.size, visible.size)
                visible.associate { item ->
                    val imdb = item.imdbId ?: graph.get<TmdbApiClient>().getMovieExternalIds(item.tmdbId!!).imdbId
                    item.title to imdb?.let { graph.get<CinemetaImdbRatingsApi>().fetch(it, item.type)?.score }
                }
            } }
            val expected = available.filterValues { it != null }.keys
            assertTrue("At least three independently available scores are required", expected.size >= 3)
            receipt.put("fullyVisiblePostersAudited", available.size)
                .put("publishedImdbScores", expected.size)
                .put("withoutPublishedImdb", JSONArray(available.filterValues { it == null }.keys.toList()))
            rule.waitUntil(30_000) { expected.all(::posterHasImdb) }
            receipt.put("allAvailableVisibleImdbBadgesVerified", true)
            rule.onAllNodes(hasClickAction()).filter(SemanticsMatcher("poster") { node ->
                title(node)?.isNotBlank() == true && node.boundsInRoot.height >= 100 && node.boundsInRoot.width >= 50
            })[0].performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            rule.waitUntil(5_000) { focusedTitle() != null }
            val moves = JSONArray()
            for (key in listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_LEFT)) {
                val before = focusedTitle()
                instrumentation.sendKeyDownUpSync(key)
                rule.waitUntil(5_000) { focusedTitle() != null && focusedTitle() != before }
                val selected = focusedTitle()!!
                val until = SystemClock.elapsedRealtime() + 2_000
                while (SystemClock.elapsedRealtime() < until) {
                    Thread.sleep(100)
                    assertEquals("Late artwork/ratings stole focus", selected, focusedTitle())
                }
                moves.put(JSONObject().put("key", key).put("selected", selected))
            }
            receipt.put("navigation", moves).put("stableRemoteMoves", moves.length())
            rule.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
                File(folder, "apple-catalogue-verified.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            rule.runOnIdle { show = false }
            val warmStarted = SystemClock.elapsedRealtime()
            rule.runOnIdle { show = true }
            rule.waitUntil(10_000) { posters().size >= 6 }
            val warmMs = SystemClock.elapsedRealtime() - warmStarted
            receipt.put("warmReentryPostersMs", warmMs).put("warmVisibleImdbChips", imdbCount())
            assertTrue("Warm provider re-entry was slow: $warmMs ms", warmMs < 5_000)
            receipt.put("passed", true)
        } finally {
            try {
                rule.onRoot(useUnmergedTree = true).printToString().let { File(folder, "apple-catalogue-semantics.txt").writeText(it) }
                rule.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
                    File(folder, "apple-catalogue-final.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                receipt.put("totalMs", SystemClock.elapsedRealtime() - started)
                    .put("finalVisiblePosters", posters().size).put("finalVisibleImdbChips", imdbCount())
            } finally {
                if (temporaryGuestCatalogue) runBlocking(Dispatchers.IO) {
                    savedChoices.forEach { (key, value) -> if (value == null) prefs.remove(key) else prefs.setString(key, value) }
                    receipt.put("guestChoicesRestored", savedChoices.all { (key, value) -> prefs.getString(key) == value })
                }
                uiPrefs.edit().apply { if (savedColumns == null) remove(columnsKey) else putInt(columnsKey, savedColumns) }.commit()
                receipt.put("posterColumnsRestored", uiPrefs.all[columnsKey] == savedColumns)
                report.writeText(receipt.toString(2))
            }
        }
    }
}
