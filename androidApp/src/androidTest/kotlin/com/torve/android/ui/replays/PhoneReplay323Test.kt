package com.torve.android.ui.replays

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.android.test.TorveTestHostActivity
import com.torve.android.ui.theme.TorveTheme
import com.torve.data.replays.*
import com.torve.presentation.settings.ThemeMode
import org.junit.Rule
import org.junit.Test

class PhoneReplay323Test {
    @get:Rule val rule = createAndroidComposeRule<TorveTestHostActivity>()
    @Test fun replayCardsAndDetail() {
        val site = ReplayWebsite("one", "Sport", "https://example.org/")
        fun event(id: String, title: String, date: String) = ReplayEvent(id,site.id,title,"https://example.org/$id",
            sport = WebReplayParser.sport(title), date = date)
        val items = listOf(
            event("monday", "New England Patriots vs. Kansas City Chiefs - Full Game Replay - NFL Week 15 - December 21, 2026", "2026-12-21"),
            event("redzone", "NFL RedZone 2026 - Week 15 - Full Show Replay", "2026-12-20"),
            event("nfl", "NFL Week 13 collection", "2026-12-06"),
            event("kick", "GLORY Collision 10", "2026-12-12"),
            event("fight", "UFC 335 - Oliveira vs Lopes", "2026-12-12"),
            event("race", "Formula 2 Monza - Feature Race", "2026-09-06")
        )
        var opened by mutableStateOf<ReplayEvent?>(null)
        val state = WebReplayState(loaded=true, enabled=true, websites=listOf(site),events=items)
        rule.setContent { TorveTheme(ThemeMode.DARK) {
            val current = opened
            if (current == null) MobileReplayBrowserContent(state, "", "", "", {}, {}, {}, {}, {}, {},
                { id -> opened = items.single { it.id == id } }, {})
            else {
                val option = ReplaySourceOption("1", "English 1080p", "https://example.org/video.mp4", current.pageUrl)
                val games = ReplayPresentation.games(current, listOf(option))
                ReplayDetailContent(current, false, games, games.first(), option, items.filterNot { it == current },
                    false, false, null, null, { opened = null }, {}, {}, {}, {}, {}, {}, {})
            }
        } }
        fun capture(key: String) {
            rule.waitForIdle()
            val test = InstrumentationRegistry.getInstrumentation()
            val shot = test.uiAutomation.takeScreenshot()
            test.targetContext.openFileOutput(key+".png",0).use { shot.compress(Bitmap.CompressFormat.PNG,100,it) }
            shot.recycle()
        }
        rule.onNodeWithTag("replays.grid").assertIsDisplayed()
        rule.waitUntil(16000) { rule.onAllNodesWithTag("replay.card.crests",true).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(2400)
        capture("ReplayGrid")
        rule.onAllNodesWithTag("replay.art.NFL",true).assertCountEquals(2)
        rule.onNodeWithTag("replay.card.crests",true).performTouchInput { click() }
        rule.onNodeWithTag("replay.play").assertIsDisplayed()
        rule.waitUntil(9000){rule.onAllNodesWithTag("replay.crests",true).fetchSemanticsNodes().isNotEmpty()}
        Thread.sleep(900)
        capture("ReplayDetails")
        rule.onNodeWithTag("replay.back").performClick()
        rule.onNodeWithTag("replay.art.GLORY Kickboxing",true).performTouchInput { click() }
        rule.onNodeWithTag("replay.fighters",true).assertIsDisplayed()
        Thread.sleep(1400)
        capture("ReplayFighters")
    }
}

