package com.torve.android.ui.tv

import android.view.KeyEvent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.tv.TvAppStartupGate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TvAppStartupGateTest {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun theWholeMenuIsHiddenWhileItsLayoutCanPrepareBehindTheIndicator() {
        var prepared = false
        rule.setContent { MaterialTheme {
            TvAppStartupGate(false, {}, {}) {
                SideEffect { prepared = true }
                Text("Home Movies Settings", Modifier.testTag("fixture_menu"))
            }
        } }
        rule.onNodeWithTag("tv_app_loading").assertIsDisplayed()
        rule.onNodeWithTag("fixture_menu").assertDoesNotExist()
        rule.runOnIdle { assertTrue(prepared) }
        assertEquals(rule.onRoot().fetchSemanticsNode().boundsInRoot,
            rule.onNodeWithTag("tv_app_loading").fetchSemanticsNode().boundsInRoot)
    }

    @Test fun coveredMenuCannotReceiveRemoteOrTouchActionsAndRevealedContentWorks() {
        var ready by mutableStateOf(false)
        var keys = 0
        var clicks = 0
        val focus = FocusRequester()
        rule.setContent { MaterialTheme {
            TvAppStartupGate(ready, {}, {}) {
                Button(onClick = { clicks++ }, modifier = Modifier.testTag("entry").focusRequester(focus)
                    .onPreviewKeyEvent {
                        if (it.key == Key.DirectionRight && it.type == KeyEventType.KeyDown) { keys++; true } else false
                    }) { Text("First Home row") }
                LaunchedEffect(Unit) { withFrameNanos { }; focus.requestFocus() }
            }
        } }
        rule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        rule.onRoot().performTouchInput { click(center) }
        rule.runOnIdle { assertEquals(0, keys); assertEquals(0, clicks); ready = true }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("entry").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("entry").assertIsDisplayed().assertIsFocused()
        rule.onNodeWithTag("tv_app_loading").assertDoesNotExist()
        rule.onNodeWithTag("entry").performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithTag("entry").performClick()
        rule.runOnIdle { assertEquals(1, keys); assertEquals(1, clicks) }
    }

    @Test fun ordinaryBackgroundRefreshDoesNotBringTheStartupCoverBack() {
        var ready by mutableStateOf(true)
        rule.setContent { MaterialTheme {
            TvAppStartupGate(ready, {}, {}) { Text("Menu", Modifier.testTag("fixture_menu")) }
        } }
        rule.runOnIdle { ready = false }
        rule.onNodeWithTag("fixture_menu").assertIsDisplayed()
        rule.onNodeWithTag("tv_app_loading").assertDoesNotExist()
    }

    @Test fun aSlowStartupOffersAnActionableRetry() {
        var retries = 0
        rule.mainClock.autoAdvance = false
        rule.setContent { MaterialTheme {
            TvAppStartupGate(false, { retries++ }, {}, slowLoadingDelayMs = 1_000) { }
        } }
        rule.onNodeWithTag("tv_app_startup_retry").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(1_200)
        rule.onNodeWithTag("tv_app_startup_retry").assertIsDisplayed().performClick()
        assertEquals(1, retries)
    }

    @Test fun backCanExitWhileTheWholeAppIsStillLoading() {
        var cancelled = 0
        rule.setContent { MaterialTheme { TvAppStartupGate(false, {}, { cancelled++ }) { } } }
        rule.onNodeWithTag("tv_app_loading").assertIsDisplayed()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.waitUntil(5_000) { cancelled == 1 }
    }
}
