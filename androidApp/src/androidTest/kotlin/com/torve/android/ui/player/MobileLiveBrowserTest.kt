package com.torve.android.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.torve.android.test.TorveTestHostActivity
import com.torve.domain.model.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MobileLiveBrowserTest {
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>()

    @Test fun guideAndListKeepPlaybackAndOnlyTuneOnChoice() {
        val now = System.currentTimeMillis()
        val names = listOf("Das Erste", "ZDF RAW", "ZDF HD", "ZDFneo", "ZDFinfo", "RTL", "RTL UHD")
        val rows = names.mapIndexed { i,name ->
            EnrichedChannel(Channel(name,"https://example.test/$i",tvgId="station$i",playlistId="fixture",channelNumber=4600+i))
        }
        val programs = rows.mapIndexed { i,station ->
            val start = now - (8+i)*60_000
            val key = requireNotNull(canonicalEpgChannelKey("fixture",station.channel))
            val title = listOf("Morning news","City streets","City streets","Frau Holle","Hidden worlds","People today","People today")[i]
            key to listOf(EpgProgramme(key,start,start+2700000,title),
                EpgProgramme(key,start+2700000,start+8100000,"Afternoon special"))
        }.toMap()
        var tuned:Channel? = null
        var grid by mutableStateOf(false)
        var playing by mutableStateOf(true)
        var mounts=0
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                MobileLiveViewport(true,grid) { DisposableEffect(Unit) { mounts++; onDispose {} } }
                MobileLiveBrowser(grid,listOf("General"),"General","fixture",{},rows.first().channel,
                    programs.values.first()[0],programs.values.first()[1],now,playing,rows,programs,false,null,
                    {grid=it},{},{playing=!playing},{},{tuned=it},{},{_,_->false},{_,_->})
            }
        }
        fun capture(label:String) {
            if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("screenshots") != "yes") return
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            compose.activity.openFileOutput("check-$label.png",0).use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            }
        }
        compose.onNodeWithText("ZDF RAW",useUnmergedTree=true).assertIsDisplayed()
        capture("channels")
        compose.onNodeWithText("Guide").performClick()
        compose.waitForIdle()
        assertTrue(grid)
        capture("guide")
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.waitForIdle()
        assertFalse(playing)
        compose.onNodeWithText("Channels").performClick()
        compose.waitForIdle()
        assertNull(tuned)
        assertEquals(1,mounts)
        compose.onNodeWithText("ZDF RAW").performClick()
        compose.waitForIdle()
        assertEquals(rows[1].channel.url,tuned?.url)
    }
}
