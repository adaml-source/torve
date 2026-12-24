package com.torve.android.ui.channels

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.torve.android.player.ExoPlayerEngine
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.navigation.PersistentPlaybackBar
import com.torve.android.ui.player.ActivePlaybackSession
import com.torve.android.ui.player.ActivePlaybackState
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.*
import com.torve.presentation.channels.ChannelsUiState
import com.torve.presentation.channels.ChannelsViewMode
import com.torve.presentation.channels.EpgState
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MobilePlaybackDockTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    private val density = Density(2.625f, 1f)
    private val calls = mutableListOf<String>()
    private val dock = ActivePlaybackSession("fixture", title = "Dock", mediaType = "live")
    private lateinit var toggle: String
    private lateinit var stop: String

    @Composable
    private fun Phone(height: Dp = 454.dp, content: @Composable () -> Unit) {
        val portrait = Configuration(LocalConfiguration.current).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
        }
        CompositionLocalProvider(LocalConfiguration provides portrait, LocalDensity provides density) {
            TorveTheme { Column(Modifier.requiredSize(411.dp, height)) { content() } }
        }
    }

    @Composable
    private fun Bar(session: ActivePlaybackSession, onStop: () -> Unit = {}) {
        val action = parityLabel(if (session.isPlaying) "Pause" else "Play")
        val close = parityLabel("Stop playback")
        SideEffect { toggle = action; stop = close }
        Box(Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 24.dp)) {
            PersistentPlaybackBar(session, isTv = false,
                onResume = { calls += "resume" },
                onTogglePlayback = { calls += "toggle" },
                onStop = { calls += "stop"; onStop() })
        }
    }

    private fun target(text: String) = compose.onNode(hasClickAction() and hasText(text))

    private fun button(label: String) =
        compose.onNodeWithContentDescription(label, useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center

    // Real pointer dispatch also exercises the parent Resume clickable and expanded touch bounds.
    private fun tap(point: Offset, expected: String) {
        compose.onRoot().performTouchInput { click(point) }
        compose.runOnIdle {
            assertEquals("Touch at $point", listOf(expected), calls)
            calls.clear()
        }
    }

    @Test fun playingButtonsOwnTheirEdges() = checkActions(true)

    @Test fun pausedButtonsOwnTheirEdges() = checkActions(false)

    private fun checkActions(playing: Boolean) {
        compose.setContent { Phone { Bar(dock.copy(isPlaying = playing)) } }
        compose.waitForIdle()
        tap(target(dock.title).fetchSemanticsNode().boundsInRoot.center, "resume")
        val a = button(toggle)
        val b = button(stop)
        assertTrue("Independent control centres", a != b)
        // 1 dp inside each nominal 48 dp target. Never probe an ambiguous shared edge.
        val inset = with(density) { 23.dp.toPx() }
        val offsets = listOf(Offset.Zero, Offset(inset, 0f), Offset(-inset, 0f),
            Offset(0f, inset), Offset(0f, -inset))
        for (offset in offsets) {
            tap(a + offset, "toggle")
            tap(b + offset, "stop")
        }
    }

    @Test fun stopClearsRetainedLiveOwnerWithoutOpeningPlayer() {
        val engine = compose.runOnIdle {
            check(ActivePlaybackState.session == null)
            ExoPlayerEngine(compose.activity)
        }
        try {
            compose.runOnIdle {
                engine.initialize()
                ActivePlaybackState.retain(engine, dock, live = true)
                assertSame(requireNotNull(engine.getExoPlayer()), ActivePlaybackState.retainedLivePlayer())
            }
            compose.setContent {
                Phone { ActivePlaybackState.session?.let { Bar(it, ActivePlaybackState::stopAndClear) } }
            }
            target(dock.title).assertIsDisplayed()
            tap(button(stop), "stop")
            target(dock.title).assertDoesNotExist()
            compose.runOnIdle {
                assertNull(ActivePlaybackState.session)
                assertNull(ActivePlaybackState.retainedLivePlayer())
                assertFalse(ActivePlaybackState.isLiveSession)
                assertNull(engine.getExoPlayer())
            }
        } finally {
            compose.runOnIdle {
                if (ActivePlaybackState.retainedLivePlayer() === engine.getExoPlayer() &&
                    ActivePlaybackState.session?.url == dock.url) ActivePlaybackState.stopAndClear()
                if (engine.getExoPlayer() != null) engine.release()
            }
        }
    }

    private val now = System.currentTimeMillis()
    private val rows = (0..5).map { n ->
        val id = "s$n"
        val boundary = now + 42 * 60_000L
        EnrichedChannel(
            Channel("Signal $n", "fixture$n", tvgId = id, playlistId = "Study"),
            EpgProgramme(id, now - 20 * 60_000L, boundary, "Current $n"),
            EpgProgramme(id, boundary, boundary + 45 * 60_000L, "Next $n"),
        )
    }
    private val group = ChannelCategory("Signal Lab", rows.size, channels = rows)
    private val state = ChannelsUiState(
        selectedPlaylistId = "Study", selectedGroup = group.name,
        guideChannels = rows, epgState = EpgState.Loaded("fixture", 6, 12, 6, 0),
        guideProgrammes = rows.associate {
            requireNotNull(canonicalEpgChannelKey(it.channel)) to listOfNotNull(it.currentProgramme, it.nextProgramme)
        },
    )
    private val onPlay: (Channel) -> Unit = { calls += it.url }

    @Composable
    private fun Guide() {
        MobileChannelsGuide(state, listOf(group), {}, {}, onPlay)
    }

    private fun scrollToEnd(index: Int) {
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(index)
    }

    private fun fullyVisible(label: String, aboveBar: Boolean = true): Rect {
        val viewport = compose.onNode(hasScrollToIndexAction()).fetchSemanticsNode().boundsInRoot
        val node = target(label).assertIsDisplayed().fetchSemanticsNode()
        val bounds = node.boundsInRoot
        assertTrue("$label clipped in $viewport at $bounds, size ${node.size}",
            bounds.height == node.size.height.toFloat() &&
                bounds.top >= viewport.top && bounds.bottom <= viewport.bottom)
        if (aboveBar) {
            val bar = target(dock.title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("$label overlaps $bar", bounds.bottom <= bar.top)
        }
        return bounds
    }

    @Test fun liveLastRowWithBothListingsRoutesAbovePausedBar() {
        compose.setContent {
            Phone {
                Column(Modifier.fillMaxSize()) {
                    ChannelsLiveContent(listOf(group), setOf(group.name), "", emptyList(), false,
                        ChannelsViewMode.LIST, {}, {}, {}, {}, onPlay, { calls += "favorite" },
                        modifier = Modifier.weight(1f))
                    Bar(dock.copy(isPlaying = false))
                }
            }
        }
        scrollToEnd(rows.size) // Category header precedes the rows.
        val row = fullyVisible("Signal 5")
        compose.onNodeWithText("Current 5", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Next 5", substring = true, useUnmergedTree = true).assertIsDisplayed()
        tap(Offset(row.center.x, row.bottom - 2f), rows.last().channel.url)
        tap(button(toggle), "toggle")
        tap(button(stop), "stop")
    }

    @Test fun guideLastStationCurrentAndNextRouteAbovePlayingBar() {
        compose.setContent {
            Phone {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) { Guide() }
                    Bar(dock)
                }
            }
        }
        scrollToEnd(rows.lastIndex)
        for (label in listOf("Signal 5", "Current 5", "Next 5")) {
            val cell = fullyVisible(label)
            tap(Offset(cell.center.x, cell.bottom - 2f), rows.last().channel.url)
        }
        tap(fullyVisible("Signal 4").center, rows[4].channel.url)
        tap(button(stop), "stop")
    }

    @Test fun guideFirstStationRemainsReachableAfterReturnAndManualScrolling() {
        var inPlayer by mutableStateOf(false)
        var showBar by mutableStateOf(false)
        compose.setContent {
            Phone {
                val guideMemory = rememberSaveableStateHolder()
                if (!inPlayer) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            guideMemory.SaveableStateProvider("guide:Study") { Guide() }
                        }
                        if (showBar) Bar(dock)
                    }
                }
            }
        }
        tap(fullyVisible("Signal 0", aboveBar = false).center, rows.first().channel.url)
        compose.runOnIdle { inPlayer = true }
        target("Signal 0").assertDoesNotExist()
        compose.runOnIdle { showBar = true; inPlayer = false }
        fullyVisible("Signal 0")
        scrollToEnd(rows.lastIndex)
        fullyVisible("Signal 5")
        scrollToEnd(0)
        tap(fullyVisible("Current 0").center, rows.first().channel.url)
    }

    @Test fun restoredSelectionDoesNotScrollDifferentGroupToPriorLastStation() {
        var inPlayer by mutableStateOf(false)
        var changed by mutableStateOf(false)
        compose.setContent {
            Phone {
                val guideMemory = rememberSaveableStateHolder()
                if (!inPlayer) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            guideMemory.SaveableStateProvider("guide:Study") {
                                val category = if (changed) group.copy(name = "Other") else group
                                MobileChannelsGuide(state.copy(selectedGroup = category.name), listOf(category), {}, {}, onPlay)
                            }
                        }
                        if (changed) Bar(dock)
                    }
                }
            }
        }
        scrollToEnd(rows.lastIndex)
        val previousTop = fullyVisible("Signal 4", aboveBar = false).top
        tap(fullyVisible("Signal 5", aboveBar = false).center, rows.last().channel.url)
        compose.runOnIdle { inPlayer = true }
        target("Signal 5").assertDoesNotExist()
        compose.runOnIdle { changed = true; inPlayer = false }
        // Keep the remembered offset. A stale correction would move it down by 33 px.
        assertEquals(previousTop, fullyVisible("Signal 4").top)
        scrollToEnd(rows.lastIndex)
        tap(fullyVisible("Signal 5").center, rows.last().channel.url)
    }

    // NavGraph measures the overlay separately. Its first visible layout still has a zero height
    // reservation, unlike a bar placed below the list in a Column.
    @Composable
    private fun MeasuredGuide(inPlayer: Boolean, showBar: Boolean, onContentHeight: (Int) -> Unit) {
        val guideMemory = rememberSaveableStateHolder()
        var playbackBarHeightPx by remember { mutableIntStateOf(0) }
        val navBarInsetBottom = 24.dp
        val bottom = if (showBar) with(LocalDensity.current) {
            playbackBarHeightPx.toDp() + 100.dp + navBarInsetBottom
        } else 68.dp + navBarInsetBottom
        Box(Modifier.fillMaxSize()) {
            if (!inPlayer) {
                Box(Modifier.fillMaxSize().padding(bottom = bottom).onSizeChanged { onContentHeight(it.height) }) {
                    guideMemory.SaveableStateProvider("guide:Study") { Guide() }
                }
            }
            AnimatedVisibility(
                visible = showBar,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(start = 8.dp, end = 8.dp, bottom = 92.dp + navBarInsetBottom)
                    .onSizeChanged { playbackBarHeightPx = it.height }.zIndex(4f),
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                PersistentPlaybackBar(dock, false, { calls += "resume" }, { calls += "toggle" }, { calls += "stop" })
            }
        }
    }

    @Test fun guideKeepsLastStationAfterOverlayReportsMeasuredHeight() {
        var inPlayer by mutableStateOf(false)
        var showBar by mutableStateOf(false)
        val heights = mutableListOf<Int>()
        compose.setContent {
            // Same initial guide height as the other cases, plus bottom navigation and inset.
            Phone(height = 454.dp + 68.dp + 24.dp) {
                MeasuredGuide(inPlayer, showBar) { heights += it }
            }
        }
        scrollToEnd(rows.lastIndex)
        tap(fullyVisible("Current 5", aboveBar = false).center, rows.last().channel.url)
        compose.runOnIdle { inPlayer = true }
        target("Signal 5").assertDoesNotExist()
        compose.runOnIdle {
            heights.clear()
            showBar = true
            inPlayer = false
        }
        target(dock.title).assertIsDisplayed()
        compose.runOnIdle {
            assertTrue("Expected measured second layout, saw $heights", heights.first() > heights.last())
        }
        fullyVisible("Signal 5")
        tap(fullyVisible("Current 5").center, rows.last().channel.url)
        scrollToEnd(0)
        tap(fullyVisible("Signal 0").center, rows.first().channel.url)
    }

    @Test fun guideKeepsSelectedLastStationWhenPlayerReturnsWithDock() {
        var inPlayer by mutableStateOf(false)
        var showBar by mutableStateOf(false)
        compose.setContent {
            Phone {
                val guideMemory = rememberSaveableStateHolder()
                if (!inPlayer) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            guideMemory.SaveableStateProvider("guide:Study") { Guide() }
                        }
                        if (showBar) Bar(dock)
                    }
                }
            }
        }
        scrollToEnd(rows.lastIndex)
        tap(fullyVisible("Current 5", aboveBar = false).center, rows.last().channel.url)
        compose.runOnIdle { inPlayer = true }
        target("Signal 5").assertDoesNotExist()
        compose.runOnIdle { showBar = true; inPlayer = false }
        fullyVisible("Signal 5")
        tap(fullyVisible("Current 5").center, rows.last().channel.url)
    }
}
