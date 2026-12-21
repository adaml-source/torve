package com.torve.android.tv.screens

import com.torve.domain.model.Channel
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgProgramme
import org.junit.Assert.*
import org.junit.Test

class TvLiveGuideTest {
    private val station = Channel("DE: DAS ERSTE HD (LOW BIT)", "https://example.test/1", tvgId = "station", playlistId = "a")

    @Test fun playerCombinesPartialSchedulesAndDropsExpiredEntries() {
        val key = requireNotNull(com.torve.domain.model.canonicalEpgChannelKey("a",station))
        val one = EpgProgramme("station",10,20,"One")
        val two = EpgProgramme("station",20,30,"Two")
        val cached = mapOf(key to listOf(one,two.copy(title="Old"),one.copy(startTime=7,endTime=6)))
        val schedule = playingSchedule(station,"a",mapOf(key to listOf(two)),cached)
        assertEquals(listOf(one,two),schedule)
        val current = EnrichedChannel(station).atTime(schedule,19)
        assertEquals(one,current.currentProgramme)
        assertEquals(two,current.nextProgramme)
        assertEquals(two,current.atTime(schedule,20).currentProgramme)
        assertNull(current.atTime(emptyList(),30).currentProgramme)
        assertNull(current.atTime(emptyList(),30).nextProgramme)
    }

    @Test fun largeListsKeepAllStationsButReadOnlyTheNearbySchedule() {
        assertTrue(listingRange(0, 0).isEmpty())
        assertEquals(0..98, listingRange(99, 0))
        assertEquals(0..47, listingRange(2379, 0))
        assertEquals(24..95, listingRange(2379, 2))
        assertEquals(2378, listingRange(2379, 99).last)
        val names = listOf("News HD", "END | Game", "Upcoming | Next", "Live | Now", "Raw")
        val rows = names.mapIndexed { i, label -> EnrichedChannel(station.copy(name = label, url = "https://example.test/" + i)) }
        assertEquals(listOf(3, 0, 4, 2).map { rows[it] }, tvBrowseChannels(rows))
        assertEquals(listOf(rows[1]), tvBrowseChannels(rows, eventFilter = TvChannelEventFilter.FINISHED))
        assertEquals(rows, tvBrowseChannels(rows, eventFilter = TvChannelEventFilter.ALL, preserveOrder = true))
    }

    @Test fun rendersStationAndStreamFormatSeparately() {
        val info = tvChannelPresentation(station)
        assertEquals("DAS ERSTE", info.title)
        assertEquals("HD · Low bitrate", info.format)
        val ultra = tvChannelPresentation(station.copy(name = "RTL ᵁᴴᴰ 3840P"))
        assertEquals(ultra, tvChannelPresentation(station.copy(name = "RTL ᵁᴴᴰ ³⁸⁴⁰ᴾ")))
        assertEquals("RTL", ultra.title)
        assertEquals("UHD · 3840P", ultra.format)
        assertEquals("ZDF", tvChannelPresentation(station.copy(name = "ZDF ᴿᴬᵂ")).title)
        assertEquals("ZDF NEO", tvChannelPresentation(station.copy(name = "ZDF NEO HD")).title)
        assertEquals("RAW", tvChannelPresentation(station.copy(name = "RAW")).title)
    }

    @Test fun distinctStreamsWithSharedListingsSurviveFilteringAndReturnToCorrectRow() {
        val second = station.copy(name = "DAS ERSTE RAW", url = "https://example.test/2")
        val rows = tvBrowseChannels(listOf(station, second, station).map { EnrichedChannel(it) })
        assertEquals(2, rows.size)
        assertEquals(1, tvPlaybackReturnRow(rows, second))
        assertEquals(-1, tvPlaybackReturnRow(rows, second.copy(url = "https://example.test/3")))
    }

    @Test fun timelineHasNoOverlappingTargetsAndKeepsSourceTimesForReplay() {
        val a = EpgProgramme("one", 10, 50, "News")
        val b = EpgProgramme("one", 45, 70, "Weather")
        val visible = buildWindowCells(listOf(b, a, a), 20, 90)
        assertEquals(listOf(20L, 45L, 70L), visible.map { it.startMs })
        assertEquals(listOf(45L, 70L, 90L), visible.map { it.endMs })
        assertEquals(a, visible.first().programme)
        assertEquals(b, visible[1].programme)
        assertNull(visible.last().programme)
        assertTrue(tvProgrammeNeedsDetails(b, 30))
        assertFalse(tvProgrammeNeedsDetails(a, 30))
    }

    @Test fun missingListingsStillLeaveOneReachableChannel() {
        val slot = buildWindowCells(emptyList(), 50L, 90L).single()
        assertEquals(40L, slot.endMs - slot.startMs)
        assertNull(slot.programme)
        assertFalse(tvProgrammeNeedsDetails(slot.programme, 75L))
    }
}
