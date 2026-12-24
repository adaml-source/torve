package com.torve.android.followup

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.os.SystemClock
import java.io.File
import com.torve.data.channels.EpgParser
import com.torve.data.channels.M3uParser
import com.torve.domain.model.stableChannelId
import com.torve.domain.model.channelIdentityCandidates
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.*

@RunWith(AndroidJUnit4::class)
class GuidePacketTest {
    @Test fun packetSplitInsideTitle() = runBlocking {
        val title = "Köln – Fußball ⚽ 🎬"
        val src = """<tv><channel id="sport"><display-name>Sport</display-name></channel><programme start="20261025023000 +0200" stop="20261025023000 +0100" channel="sport"><title>$title</title></programme></tv>"""
        val bytes = src.encodeToByteArray()
        for (split in listOf(bytes.size,src.indexOf('ö')+1,1,3)) {
            var offset=0
            val result=EpgParser().parseXmlTvStreaming(readChunk={ b ->
                if(offset>=bytes.size) -1 else {
                    val n=minOf(bytes.size-offset,b.size,split)
                    bytes.copyInto(b,0,offset,offset+n);offset+=n;n
                }
            },windowStartMs=0,windowEndMs=Long.MAX_VALUE)
            assertEquals(1,result.programmes.size)
            val item=result.programmes.single()
            assertEquals("chunk $split",title,item.title)
            assertEquals(3600000L,item.endTime-item.startTime)
        }
    }
    @Test fun stationNamesAndQuotedValuesStayIntact() {
        val text = """#EXTM3U tvg-shift="2" x-tvg-url="guide,2" refresh="7200"
#EXTINF:-1 x-tvg-id="unrelated" tvg-id="sport" tvg-name="News, Europe" tvg-language="de" tvg-country="DE" tvg-shift="-1" channel-number="7" group-title="A, B" catchup="append" catchup-days="3" catchup-source="?date={utc}" user-agent="Test",Köln, Studio 1
https://unit.invalid/1.ts
#EXTINF:60 tvg-id="two" tvg-logo="img,2" group-title="Group, B",Second
https://unit.invalid/2.ts"""
        val playlist = M3uParser().parse(text, "Demo")
        assertEquals("guide,2", playlist.epgUrl)
        assertEquals(7200, playlist.refreshSeconds)
        val (first, second) = playlist.channels
        assertEquals(2, second.tvgShift)
        assertEquals("Köln, Studio 1",first.name)
        assertEquals("sport",first.tvgId)
        assertEquals("News, Europe",first.tvgName)
        assertEquals("A, B",first.groupTitle)
        assertEquals("de",first.tvgLanguage)
        assertEquals("DE",first.tvgCountry)
        assertEquals(-1,first.tvgShift)
        assertEquals(7,first.channelNumber)
        assertEquals("append",first.catchupType)
        assertEquals(3,first.catchupDays)
        assertEquals("?date={utc}",first.catchupSource)
        assertEquals("Test",first.userAgent)
        assertEquals("Second",second.name)
        assertEquals(60,second.duration)
        assertEquals("img,2",second.tvgLogo)
        assertEquals("Group, B",second.groupTitle)
        val legacy = """#EXTM3U
#EXTINF:-1 group-title='A, B',Station
https://unit.invalid/3.ts"""
        assertEquals("Station", M3uParser().parse(legacy).channels.single().name)
    }

    @Test fun channelTablesAndClippedImport() {
        val result=File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir,"ingest.csv")
        result.writeText("channels,parsed,elapsed_ms\n")
        val parser=M3uParser()
        val missing=parser.parse("#EXTM3U\n#EXTINF:-1,Missing\n#EXTVLCOPT:bad=X\n#EXTINF:-1,Good\nhttps://unit.invalid/good.ts","P1").channels.single()
        assertEquals("Good",missing.name)
        assertTrue(missing.vlcOptions.isEmpty())
        assertTrue(channelIdentityCandidates(missing).intersect(channelIdentityCandidates(missing.copy(playlistId="P2"))).isEmpty())
        val prefix="#EXTM3U\n#EXTINF:-1,Good\nhttps://unit.invalid/1.ts\n#EXTINF:-1,Missing\n"
        assertTrue(parser.parse(prefix+"https:/","P1").channels.isEmpty())
        for(size in listOf(500,5000,10000,24999,25000)){
            val text=buildString{
                append("#EXTM3U")
                for(i in 0 until size)append("\n#EXTINF:-1 tvg-id=\"c$i\" group-title=\"S"+(i%90)+"\",Studio $i\nhttps://unit.invalid/live/$i.ts")
            }
            val start=SystemClock.elapsedRealtime()
            val res=parser.parse(text,"P1")
            val elapsed=SystemClock.elapsedRealtime()-start
            result.appendText("$size,"+res.channels.size+",$elapsed\n")
            if(size==25000) {
                assertTrue(res.channels.isEmpty())
                assertNotNull(res.error)
            } else {
                assertEquals(size,res.channels.size)
                assertEquals("Studio "+(size-1),res.channels.last().name)
                assertNotEquals(stableChannelId(res.channels.first()),stableChannelId(res.channels.last()))
            }
        }
    }
}