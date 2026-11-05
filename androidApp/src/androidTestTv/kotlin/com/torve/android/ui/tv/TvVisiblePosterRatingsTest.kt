package com.torve.android.ui.tv

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.TorveApp
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.tv.components.TvVisiblePosterRatingsEffect
import com.torve.android.tv.components.tvVisiblePosterRatingTargets
import com.torve.android.tv.components.tvRailLazyItemKeys
import com.torve.android.tv.screens.preferSeeAllRichRatings
import com.torve.android.tv.screens.seeAllStableKey
import com.torve.domain.model.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.TimeUnit

class TvVisiblePosterRatingsTest {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()
    @Before fun ready() { assertTrue((rule.activity.application as TorveApp).koinReady.await(15, TimeUnit.SECONDS)) }
    private fun item(id: Int) = MediaItem("viewport-test-$id", tmdbId = 800000 + id, imdbId = "tt99000$id",
        title = "Card $id", type = MediaType.MOVIE, ratings = MediaRatings(tmdbScore = 6.4f, traktScore = 70f))

    @Test fun secondaryScoresDoNotSkipAnyVisiblePosterAndOffscreenTitlesAreNotFetched() {
        val items = (1..40).map(::item)
        val keys = items.take(18).map { it.id }
        assertEquals(keys, tvVisiblePosterRatingTargets(items, keys, emptyMap(), 100000, MediaItem::id).map { it.id })
        assertEquals(keys.drop(1), tvVisiblePosterRatingTargets(items, keys, mapOf(keys.first() to 99999L), 100000, MediaItem::id).map { it.id })
    }

    @Test fun aPartialRichRatingMergesWithImdbRatherThanDiscardingIt() {
        val current = MediaRatings(tmdbScore = 6.9f, traktScore = 75f, metacriticScore = 60)
        val merged = current.preferSeeAllRichRatings(MediaRatings(imdbScore = 7.8f, rottenTomatoesScore = 91))
        assertEquals(7.8f, merged?.imdbScore)
        assertEquals(91, merged?.rottenTomatoesScore)
        assertEquals(60, merged?.metacriticScore)
        assertEquals(6.9f, merged?.tmdbScore)
        assertEquals(7.8f, current.copy(imdbScore = 0f).preferSeeAllRichRatings(MediaRatings(imdbScore = 7.8f))?.imdbScore)
    }

    @Test fun discoveringMetadataIdsDoesNotReplaceTheFocusedHomeOrCatalogueNode() {
        val original = item(20).copy(id = "provider:stable-row", tmdbId = null, imdbId = null)
        val hydrated = original.copy(tmdbId = 800020, imdbId = "tt9900020", ratings = MediaRatings(imdbScore = 8.1f))
        assertEquals(tvRailLazyItemKeys(listOf(original)), tvRailLazyItemKeys(listOf(hydrated)))
        assertEquals(original.seeAllStableKey(), hydrated.seeAllStableKey())
    }

    @Test fun allEighteenVisiblePostersPublishInSmallBatches() {
        val items = (1..40).map(::item)
        val loaded = mutableListOf<String>()
        val batches = mutableListOf<Int>()
        rule.setContent { MaterialTheme {
            TvVisiblePosterRatingsEffect(items, items.take(18).map { it.id }, "visible-fixture", MediaItem::id,
                onEnriched = { batch -> loaded += batch.map { it.id } }, load = { batch ->
                    batches += batch.size
                    batch.map { it.copy(ratings = it.ratings!!.copy(imdbScore = 8.1f)) }
                })
        } }
        rule.waitUntil(5000) { loaded.size == 18 }
        rule.runOnIdle {
            assertEquals(items.take(18).map { it.id }, loaded)
            assertEquals(listOf(4, 4, 4, 4, 2), batches)
        }
    }

    @Test fun movingToAnotherViewportCancelsTheOldRequestsAndNeverPublishesStaleResults() {
        var keys by mutableStateOf(listOf(item(1).id))
        var started = false
        var cancelled = false
        val loaded = mutableListOf<String>()
        rule.setContent { MaterialTheme {
            TvVisiblePosterRatingsEffect(listOf(item(1), item(2)), keys, "cancel-fixture", MediaItem::id,
                onEnriched = { loaded += it.map { card -> card.id } }, load = { batch ->
                    if (batch.single().id == item(1).id) {
                        started = true
                        try { awaitCancellation() } finally { cancelled = true }
                    } else batch
                })
        } }
        rule.waitUntil(5000) { started }
        rule.runOnIdle { keys = listOf(item(2).id) }
        rule.waitUntil(5000) { cancelled && loaded == listOf(item(2).id) }
    }

    @Test fun resolvingAnIdentityOnAnAlreadyVisiblePosterStartsItsRatingLookup() {
        var poster by mutableStateOf(item(1).copy(id = "source:late-identity", tmdbId = null, imdbId = null))
        val loaded = mutableListOf<String>()
        rule.setContent { MaterialTheme {
            TvVisiblePosterRatingsEffect(listOf(poster), listOf(poster.id), "late-identity", MediaItem::id,
                onEnriched = { loaded += it.map(MediaItem::id) }, load = { it })
        } }
        Thread.sleep(500)
        rule.runOnIdle {
            assertTrue(loaded.isEmpty())
            poster = poster.copy(tmdbId = 800001, imdbId = "tt990001")
        }
        rule.waitUntil(5000) { loaded == listOf(poster.id) }
    }
}
