package com.torve.android.tv.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.test.TorveTestHostActivity
import com.torve.domain.model.*
import com.torve.presentation.channels.ChannelsUiState
import com.torve.presentation.channels.ChannelsViewModel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.koin.java.KoinJavaComponent.getKoin

@OptIn(ExperimentalTestApi::class)
class LivePlayerNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun browseGuideAndReturnWithoutRetuning() {
        val now = System.currentTimeMillis()
        val vm = getKoin().get<ChannelsViewModel>()
        val shows = listOf("Morning news", "City streets", "City streets", "Taste of home", "Hidden worlds", "People today", "People today")
        val names = listOf("DE: DAS ERSTE HD (LOW BIT)","ZDF RAW","ZDF HD (LOW BIT)","ZDFneo HD","ZDFinfo HD","RTL HD","RTL UHD 3840P")
        val rows = names.mapIndexed { i,name ->
            EnrichedChannel(Channel(name,"https://example.test/$i",tvgId="station$i",playlistId="fixture",channelNumber=4600+i))
        }
        val programs = rows.mapIndexed { i,station ->
            val start = now - (8+i)*60_000
            val key = requireNotNull(canonicalEpgChannelKey("fixture",station.channel))
            key to listOf(EpgProgramme(key,start,start+2700000,shows[i],"Episode 41"),
                EpgProgramme(key,start+2700000,start+8100000,"Afternoon special"))
        }.toMap()
        val snapshot = ChannelsUiState(selectedPlaylistId="fixture",selectedGroup="General",guideProgrammes=programs,
            categories=listOf(ChannelCategory("General",rows.size,channels=rows)))
        val playing = rows[0].atTime(programs.values.first(),now)
        var tuned:Channel? = null
        var grid by mutableStateOf(false)
        var banner by mutableStateOf(false)
        compose.setContent {
            Box(Modifier.fillMaxSize().background(liveBase)) {
                if (banner) PlayerStationBanner(playing,1,now,false,false)
                else PlayerBrowser(vm,snapshot,playing,"General",rows,emptyMap(),now,grid,
                    changePage={grid=it},close={},tune={ch,_->tuned=ch},replay={_,_->},canReplay={_,_->false},singleStation={})
            }
        }
        fun capture(label:String) {
            if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("screenshots") != "yes") return
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            compose.activity.openFileOutput("check-$label.png",0).use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            }
        }
        fun press(key: Key) {
            compose.onRoot().performKeyInput { pressKey(key) }
            compose.waitForIdle()
        }
        compose.waitUntil(8000) {compose.onAllNodesWithText("City streets",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
        press(Key.DirectionDown)
        capture("channels")
        press(Key.DirectionRight)
        assertTrue(grid)
        compose.onNodeWithTag("channels-row-viewport",useUnmergedTree=true).assertIsDisplayed()
        capture("guide")
        press(Key.DirectionRight)
        press(Key.Back)
        assertFalse(grid)
        assertNull(tuned)
        press(Key.DirectionCenter)
        assertEquals(rows[1].channel.url,tuned?.url)
        compose.runOnIdle {banner=true}
        compose.onNodeWithText("Afternoon special",useUnmergedTree=true).assertIsDisplayed()
        capture("switch")
    }
}
