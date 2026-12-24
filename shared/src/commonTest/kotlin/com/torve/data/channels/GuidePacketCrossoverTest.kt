package com.torve.data.channels

import kotlinx.coroutines.test.runTest
import kotlin.test.*

class GuidePacketCrossoverTest {
    @Test fun packetSplitInsideTitle() = runTest {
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
            assertEquals(title, item.title, "chunk $split")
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
        assertEquals(2, second.tvgShift) // The header shift applies to stations without their own.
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


    @Test fun exactAttributeBoundariesAndFirstMatch() {
        val content = """#EXTM3U url-tvg="main" x-tvg-url="backup"
#EXTINF:-1 x-tvg-id="wrong" tvg-id="channel" tvg-id="duplicate",News
https://unit.invalid/3.ts"""
        val result = M3uParser().parse(content)
        assertEquals("main", result.epgUrl)
        assertEquals("channel", result.channels.single().tvgId)
    }

    private fun packets(input: ByteArray, step: Int): suspend (ByteArray) -> Int {
        var offset = 0
        return { target ->
            val count = minOf(target.size, input.size - offset, step)
            if (count == 0) -1 else {
                input.copyInto(target, 0, offset, offset + count)
                offset += count
                count
            }
        }
    }

    @Test fun strictReaderKeepsUnicodeAndRejectsBrokenTrailingCharacters() = runTest {
        val parser = EpgParser()
        val src = """<tv><channel id="球"><display-name>Köln 🎬</display-name></channel></tv>""".encodeToByteArray()
        val seen = mutableListOf<String>()
        readXmlTvRecords(packets(src, 1), parser::parseXmltvTimestamp, { c, _ -> seen += c.id + c.displayName }, {})
        assertEquals(listOf("球Köln 🎬"), seen)
        for (tail in listOf(byteArrayOf(-16, -97), byteArrayOf(-1))) {
            assertFails {
                readXmlTvRecords(packets(src + tail, 3), parser::parseXmltvTimestamp, { _, _ -> }, {})
            }
        }
    }

    @Test fun tolerantReaderKeepsGoodRecordsOnInvalidBytes() = runTest {
        val prefix = """<tv><channel id="ok"><display-name>abc""".encodeToByteArray()
        val suffix = """def</display-name></channel></tv>""".encodeToByteArray()
        val raw = prefix + byteArrayOf(-1) + suffix + byteArrayOf(-16, -97)
        val result = EpgParser().parseXmlTvStreaming(packets(raw, 1), 0L, Long.MAX_VALUE)
        assertEquals("abc\uFFFDdef", result.channels.getValue("ok").displayName)
    }

    @Test fun preservesDesktopOrderAndDirectives() {
        val rows = M3uParser().parse("""#EXTM3U
#EXTINF:-1,One
#EXTVLCOPT:example=ok
#KODIPROP:example=retained
https://unit.invalid/same
#EXTINF:-1,Two
https://unit.invalid/other""").channels
        assertEquals(listOf("One", "Two"), rows.map { it.name })
        assertEquals(listOf("example=ok"), rows.first().vlcOptions)
        assertEquals("retained", rows.first().kodiProps["example"])
    }
}
