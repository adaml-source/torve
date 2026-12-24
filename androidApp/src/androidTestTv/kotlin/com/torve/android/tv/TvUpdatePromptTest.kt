package com.torve.android.tv

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.R
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.android.update.AvailableAppUpdate
import com.torve.presentation.settings.ThemeMode
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** V22. Foreground UI only. Never fetch a manifest, post system notifications or start an installer. */
class TvUpdatePromptTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun oneModalPerCodeAndLaterSurvivesRestoration() = runBlocking {
        val first = AvailableAppUpdate("9.8.7", "", "", 0L, versionCode = 987L)
        val next = first.copy(versionCode = 988L) // Reissued build with the same public version.
        val title = compose.activity.getString(R.string.app_update_notification_title, first.version)
        val body = compose.activity.getString(R.string.app_update_notification_body)
        val later = compose.activity.getString(R.string.app_update_later)
        val download = compose.activity.getString(R.string.app_update_download_install)
        val records = mutableListOf<Long>()
        val downloads = mutableListOf<Long>()
        val banners = AtomicInteger()
        lateinit var state: TvUpdatePromptState
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            TorveTheme(themeMode = ThemeMode.DARK) {
                val prompt = rememberTvUpdatePrompt()
                SideEffect { state = prompt }
                TvUpdateDialog(prompt) { downloads.add(it.versionCode) }
            }
        }
        // Subscribe before delivery. The original eight-second banner could otherwise disappear
        // before a screenshot or a semantics assertion.
        val observer = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            TvNotificationQueue.events.collect {
                if (!it.clear && (it.tag?.startsWith("app_update_") == true ||
                    first.version in it.message || body in it.message)) banners.incrementAndGet()
            }
        }
        suspend fun deliver(update: AvailableAppUpdate?) {
            withContext(Dispatchers.Main) {
                state.offer(update) { records.add(it.versionCode) }
            }
            compose.waitForIdle()
            assertEquals("Unexpected update banner", 0, banners.get())
        }
        fun assertOneDialog() {
            compose.onAllNodes(isDialog()).assertCountEquals(1)
            for (label in listOf(title, body, later, download)) {
                compose.onAllNodesWithText(label, useUnmergedTree = true).assertCountEquals(1)
                compose.onNodeWithText(label, useUnmergedTree = true)
                    .assert(hasAnyAncestor(isDialog())).assertIsDisplayed()
            }
        }
        try {
            deliver(null)
            compose.onNode(isDialog()).assertDoesNotExist()
            deliver(first)
            deliver(first)
            assertOneDialog()
            assertEquals(listOf(987L), records)
            if (InstrumentationRegistry.getArguments().getString("screenshots") == "yes") {
                val bitmap = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
                compose.activity.openFileOutput("check-v22-dialog.png", Context.MODE_PRIVATE).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            compose.onNodeWithText(later).performClick()
            compose.onNode(isDialog()).assertDoesNotExist()
            deliver(first)
            compose.onNode(isDialog()).assertDoesNotExist()
            restoration.emulateSavedInstanceStateRestore()
            deliver(first)
            compose.onNode(isDialog()).assertDoesNotExist()
            assertEquals(listOf(987L), records)
            assertTrue(downloads.isEmpty())

            deliver(next)
            assertOneDialog()
            compose.onNodeWithText(download).performClick()
            compose.onNode(isDialog()).assertDoesNotExist()
            deliver(next)
            compose.onNode(isDialog()).assertDoesNotExist()
            assertEquals(listOf(987L, 988L), records)
            assertEquals(listOf(988L), downloads)
        } finally {
            observer.cancelAndJoin()
        }
    }
}
