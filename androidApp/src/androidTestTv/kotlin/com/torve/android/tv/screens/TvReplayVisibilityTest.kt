package com.torve.android.tv.screens

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import coil3.asImage
import coil3.imageLoader
import coil3.memory.MemoryCache
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.tv.components.TvBrowseLayout
import com.torve.android.tv.components.TvCardStyle
import com.torve.android.tv.components.TvContentRail
import com.torve.android.tv.components.TvMediaRails
import com.torve.android.ui.theme.AmberLight
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.TorveTheme
import com.torve.data.replays.ReplayEvent
import com.torve.presentation.settings.ThemeMode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

/** V08. Render Home's actual web_replays row in an isolated TV guest profile. */
@OptIn(ExperimentalTestApi::class)
class TvReplayVisibilityTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun bothOpponentsAndOnlyTheActiveRimSurviveRightRightLeft() {
        val colors = linkedMapOf("orange" to Color(0xFFFF6501), "white" to Color.White, "black" to Color.Black)
        val cache = checkNotNull(compose.activity.imageLoader.memoryCache)
        val activated = mutableListOf<String>()
        val items = colors.map { (name, color) ->
            // stableArtwork accepts HTTP(S) only. Seed Coil before composition, with no server.
            val url = "http://127.0.0.1:0/replay-visibility/$name.png"
            val bitmap = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color.toArgb())
            cache[MemoryCache.Key(url)] = MemoryCache.Value(bitmap.asImage())
            ReplayEvent("web-replay-$name", "fixture", "Northbridge United vs Southport Athletic",
                pageUrl = "", artwork = url).mediaItem()
        }
        val row = TvContentRail("web_replays", "Sports replays", items, cardStyle = TvCardStyle.BACKDROP,
            showSeeAllCard = false)
        try {
            compose.setContent {
                TorveTheme(themeMode = ThemeMode.DARK) {
                    Box(Modifier.fillMaxSize().background(Obsidian)) {
                        TvMediaRails(listOf(row), remember { FocusRequester() },
                            onMediaClick = { activated.add(it.id) }, onFirstContentRequester = {},
                            onContentFocused = {}, screenId = "home", browseLayout = TvBrowseLayout.POSTER_ONLY)
                    }
                }
            }
            val order = listOf(0, 1, 2, 1)
            val cardSizes = mutableSetOf<androidx.compose.ui.unit.IntSize>()
            order.forEachIndexed { step, active ->
                val tag = "catalog_backdrop_card:${items[active].id}"
                compose.waitUntil(5_000L) {
                    compose.onAllNodes(hasTestTag(tag) and isFocused()).fetchSemanticsNodes().size == 1
                }
                compose.onAllNodes(isFocused()).assertCountEquals(1)
                compose.recordTvFixture("v08-$step-${colors.keys.elementAt(active)}")
                items.forEachIndexed { index, item ->
                    val card = hasTestTag("catalog_backdrop_card:${item.id}")
                    cardSizes.add(compose.onNode(card).assertIsDisplayed().fetchSemanticsNode().size)
                    // A merged title or an image description can still contain an ellipsized opponent.
                    val caption = hasAnyAncestor(hasTestTag("backdrop_caption:${item.id}"))
                    val layouts = mutableListOf<TextLayoutResult>()
                    compose.onNode(hasText(item.title) and caption, useUnmergedTree = true)
                        .assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
                            assertTrue(it(layouts))
                        }
                    val layout = layouts.single()
                    assertEquals(2, layout.lineCount)
                    assertFalse(layout.hasVisualOverflow)
                    assertFalse(layout.isLineEllipsized(1))
                    assertEquals(item.title.length, layout.getLineEnd(1, visibleEnd = true))
                    val image = compose.onNode(hasContentDescription(item.title) and hasAnyAncestor(card),
                        useUnmergedTree = true).assertIsDisplayed()
                    assertArtwork(image, colors.values.elementAt(index), index == active)
                }
                compose.onNodeWithTag(tag).assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                compose.runOnIdle { assertEquals(order.take(step + 1).map { items[it].id }, activated) }
                val next = order.getOrNull(step + 1) ?: return@forEachIndexed
                compose.onNodeWithTag(tag).assertIsFocused().performKeyInput {
                    pressKey(if (next > active) Key.DirectionRight else Key.DirectionLeft)
                }
            }
            assertEquals("Focus must not reflow adjacent cards", 1, cardSizes.size)
        } finally {
            items.forEach { cache.remove(MemoryCache.Key(checkNotNull(it.backdropUrl))) }
        }
    }

    private fun assertArtwork(image: SemanticsNodeInteraction, paint: Color, focused: Boolean) {
        val pixels = image.captureToImage().toPixelMap()
        val pxPerDp = pixels.width / 230f // Home backdrop width, including any focus scale.
        for (x in listOf(pixels.width / 3, 2 * pixels.width / 3)) {
            assertTrue("Fixture art missing: $paint", pixels[x, pixels.height / 2].near(paint))
            val edge = (0..(pxPerDp * 7).roundToInt()).map { pixels[x, it] }
            val rim = edge.indexOfFirst { it.near(AmberLight) }
            assertEquals("Only the remote target should have an amber rim", focused, rim >= 0)
            if (focused) {
                val inner = (rim + 1..edge.lastIndex).firstOrNull { edge[it].near(Obsidian) }
                    ?: throw AssertionError("Expected a dark separator inside the focus stroke")
                val contrast = (edge[rim].luminance() + .05f) / (edge[inner].luminance() + .05f)
                assertTrue("Focus edge contrast $contrast on $paint", contrast >= 3f)
            }
            assertTrue("Artwork should immediately follow the focus border", edge.last().near(paint))
        }
    }

    private fun Color.near(other: Color) =
        abs(red - other.red) < .08f && abs(green - other.green) < .08f && abs(blue - other.blue) < .08f
}
