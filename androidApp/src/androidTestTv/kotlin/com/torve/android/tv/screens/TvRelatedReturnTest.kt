package com.torve.android.tv.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.presentation.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TvRelatedReturnTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun delayedMovieActionReceivesFocusOnce() {
        val progress = mutableStateOf("Watch now")
        compose.setContent {
            val play = remember { FocusRequester() }
            var attached by remember { mutableStateOf(false) }
            TvDetailsPrimaryEntryFocus("movie", false, false, play)
            LaunchedEffect(Unit) {
                repeat(2) { withFrameNanos { } }
                attached = true
            }
            if (attached) {
                Column {
                    Button({}, Modifier.focusRequester(play)) { Text(progress.value) }
                    Button({}) { Text("Watchlist") }
                }
            }
        }
        compose.onNodeWithText("Watch now").assertIsDisplayed().assertIsFocused()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("Watchlist").assertIsFocused()
        compose.runOnIdle { progress.value = "Resume" }
        compose.onNodeWithText("Resume").assertIsDisplayed()
        compose.onNodeWithText("Watchlist").assertIsFocused()
    }

    @Test fun posters() = reopen(preview = false)
    @Test fun expandedPreview() = reopen(preview = true)

    private fun reopen(preview: Boolean) {
        val original = (1..10).map { MediaItem("item-$it", tmdbId = it, type = MediaType.MOVIE, title = "Film $it") }
        val opened = mutableListOf<String>()
        compose.setContent {
            TorveTheme(themeMode = ThemeMode.DARK) {
                val holder = rememberSaveableStateHolder()
                var child by remember { mutableStateOf(false) }
                if (child) {
                    BackHandler { child = false }
                    Text("Child details")
                } else holder.SaveableStateProvider("parent") {
                    val primary = remember { FocusRequester() }
                    val rail = remember { FocusRequester() }
                    val parent = rememberLazyListState()
                    val target = rememberRelatedReturn("details:movie:99")
                    val items = remember { if (opened.isEmpty()) original else original.reversed() }
                    TvDetailsPrimaryEntryFocus("99", target.pending != null, false, primary)
                    RestoreRelatedRow(target, true, parent, 1, items, false, primary)
                    LazyColumn(Modifier.fillMaxSize(), state = parent) {
                        item(key = "hero") {
                            Button(onClick = {}, modifier = Modifier.focusRequester(primary)) { Text("Watch now") }
                        }
                        item(key = "similar") {
                            TvDetailsRelatedRow(items, "details:movie:99", preview, true,
                                target, rail, {}, {}) {
                                opened.add(it.id)
                                child = true
                            }
                        }
                    }
                }
            }
        }
        fun key(key: Key) = compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.onNodeWithText("Watch now").assertIsFocused()
        key(Key.DirectionDown)
        repeat(7) { key(Key.DirectionRight) }
        key(Key.DirectionCenter)
        compose.onNodeWithText("Child details").assertIsDisplayed()
        assertEquals("item-8", opened.single())
        Espresso.pressBack()
        compose.waitForIdle()
        compose.onNode(isFocused()).assertIsDisplayed()
        key(Key.DirectionCenter)
        compose.onNodeWithText("Child details").assertIsDisplayed()
        assertEquals(listOf("item-8", "item-8"), opened)
    }
}
