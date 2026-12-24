package com.torve.data.channels

import com.torve.domain.model.Channel
import com.torve.domain.model.EpgProgramme
import com.torve.domain.model.LiveTvEpgResolver
import com.torve.domain.model.canonicalEpgChannelKey
import com.torve.domain.model.channelIdentityCandidates
import com.torve.domain.model.stableChannelId
import kotlinx.datetime.Clock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelImportRegressionTest {
    private val parser = M3uParser()

    @Test fun genericProviderShapedPathsKeepBothRegions() {
        val rows = parser.parse("#EXTM3U\n#EXTINF:-1,East\nhttps://unit.invalid/live/east/hd/99.ts\n" +
            "#EXTINF:-1,West\nhttps://unit.invalid/live/west/hd/99.ts\n", "A").channels
        assertEquals(2, rows.size)
        assertNotEquals(stableChannelId(rows.first()), stableChannelId(rows.last()))
    }

    @Test fun truncatedFinalLocatorDoesNotPublishEvenAValidPrefix() {
        val prefix = "#EXTM3U\n#EXTINF:-1,Good\nhttps://unit.invalid/1.ts\n#EXTINF:-1,Incomplete\n"
        for (tail in listOf("https:/", "https://", "rtsp:")) {
            assertTrue(parser.parse(prefix + tail, "A").channels.isEmpty())
        }
    }
    private val channel = Channel("News", "https://unit.invalid/feed.ts?quality=hd", "guide",
        playlistId = "A", channelNumber = 1, catchupType = "default", catchupDays = 1)

    @Test
    fun selectorRowsSurviveStorageKeysAndExactDuplicatesCollapse() {
        val result = parser.parse(
            "\uFEFF#EXTM3U\n\n#EXTINF:-1,West\nhttps://unit.invalid/live0.ts?channel=1\n" +
                "#EXTINF:-1,East\nhttps://unit.invalid/live0.ts?channel=2\n" +
                "#EXTINF:-1,Plain\nhttps://unit.invalid/live1.ts\n" +
                "#EXTINF:-1,Plain\nhttps://unit.invalid/live1.ts\n", "A",
        )
        val rows = result.channels.associateBy(::stableChannelId)
        assertEquals(listOf("West", "East", "Plain"), rows.values.map { it.name })
        assertEquals(listOf("live0.ts?channel=1", "live0.ts?channel=2", "live1.ts"), rows.values.map { it.url.substringAfterLast('/') })
        assertEquals(3, result.channels.size)
    }

    @Test
    fun guideIdentityIsIndependentOfStreamAndSpelling() {
        for (alternate in listOf("feed.ts?quality=sd", "Feed.ts?quality=hd", "alternate.ts")) {
            val other = channel.copy(url = "https://unit.invalid/$alternate")
            assertEquals(canonicalEpgChannelKey(channel), canonicalEpgChannelKey(other))
            assertNotEquals(stableChannelId(channel), stableChannelId(other))
        }
    }

    @Test
    fun temporaryAccessAndQueryOrderAreNotIdentity() {
        val first = channel.copy(tvgId = null, url = "https://EXAMPLE@unit.invalid/Live.ts?channel=1&token=TEMP&quality=hd&sig=EXAMPLE")
        val renewed = channel.copy(tvgId = null, url = "https://unit.invalid/Live.ts?quality=hd&channel=1&token=NEXT&expires=123")
        assertEquals(stableChannelId(first), stableChannelId(renewed))
        assertNotEquals(stableChannelId(renewed), stableChannelId(renewed.copy(url = renewed.url.replace("channel=1", "channel=2"))))
        assertFalse(stableChannelId(first).contains("example", ignoreCase = true))
        val xc = first.copy(url = "https://unit.invalid/live/EXAMPLE/TEMP/21.ts")
        assertFalse(stableChannelId(xc).contains("temp", ignoreCase = true))
        assertEquals(stableChannelId(xc), stableChannelId(xc.copy(url = xc.url.replace("TEMP", "NEXT"))))
    }

    @Test
    fun equalGuideIdsAndNumbersInOtherPlaylistsDoNotShareFavoriteOrPlaybackIdentity() {
        val second = channel.copy(playlistId = "B")
        assertTrue(channelIdentityCandidates(second).intersect(channelIdentityCandidates(channel)).isEmpty())
    }

    @Test
    fun missingUrlDoesNotStealTheNextChannelOrItsDirectives() {
        val result = parser.parse(
            "#EXTM3U\n#EXTINF:-1 tvg-id=\"missing\",Missing\n#EXTVLCOPT:private=EXAMPLE\n\n" +
                "#EXTINF:-1 tvg-id=\"good\" group-title=\"B\",Good\n#EXTVLCOPT:option=B\nhttps://unit.invalid/good.ts",
        )
        val good = result.channels.single()
        assertEquals("Good", good.name)
        assertEquals("B", good.groupTitle)
        assertEquals("good", good.tvgId)
        assertEquals(listOf("option=B"), good.vlcOptions)
        assertEquals("https://unit.invalid/good.ts", good.url)
    }

    @Test
    fun missingFinalUrlFailsTheWholeSnapshot() {
        val truncated = parser.parse("#EXTM3U\n#EXTINF:-1,Good\nhttps://unit.invalid/a\n#EXTINF:-1,Unfinished\n")
        assertNotNull(truncated.error)
        assertTrue(truncated.channels.isEmpty())
    }

    @Test
    fun emptyUnsupportedOrWrongBodiesFailWithoutRows() {
        for (content in listOf("<html>Sorry</html>", "#EXTM3U\n\n", "#EXTM3U\n#EXTINF:-1,Station\nnot a link",
                "#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,Segment\nhttps://unit.invalid/segment.ts")) {
            val result = parser.parse(content)
            assertNotNull(result.error)
            assertTrue(result.channels.isEmpty())
        }
    }

    @Test
    fun limitsCountAllLinesIncludingHeaderAndComments() {
        val atLimit = "#EXTM3U\n#EXTINF:-1,One\nhttps://unit.invalid/a" + "\n# comment".repeat(49_997)
        assertEquals(1, parser.parse(atLimit).channels.size)
        assertNotNull(parser.parse("$atLimit\n# over").error)
    }

    @Test
    fun replayPreservesEncodedParametersAndFragmentWithoutDuplicateTimes() {
        val end = Clock.System.now().epochSeconds - 60
        val start = end - 120
        val show = EpgProgramme("guide", start * 1000, end * 1000, "Show")
        val url = "https://unit.invalid/feed?quality=hd%2B1&utc=0&utc=2#section"
        for (type in listOf("default", "append")) {
            assertEquals("https://unit.invalid/feed?quality=hd%2B1&utc=$start&lutc=$end#section",
                CatchupResolver().resolve(channel.copy(url = url, catchupType = type), show))
        }
    }

    @Test
    fun archiveWindowIsRequiredForReplay() {
        val now = Clock.System.now().toEpochMilliseconds()
        val show = EpgProgramme("guide", now - 60_000, now, "Show")
        assertNotNull(CatchupResolver().resolve(channel, show))
        assertNull(CatchupResolver().resolve(channel.copy(catchupDays = 0), show))
        assertNull(CatchupResolver().resolve(channel, show.copy(startTime = now - 86_460_000)))
        assertNull(CatchupResolver().resolve(channel, show.copy(startTime = now + 60_000, endTime = now + 120_000)))
    }

    @Test
    fun guideShiftIsPerStreamWithoutMutatingSharedSchedule() {
        val show = EpgProgramme("A::guide", 1_000L, 301_000L, "Show")
        val schedules = mapOf(show.channelId to listOf(show))
        for (hours in listOf(1, -2, 0)) {
            val shift = hours * 3_600_000L
            val now = LiveTvEpgResolver.resolveNowNext(channel.copy(tvgShift = hours), "A", schedules, 60_000L + shift)
            assertEquals(show.copy(startTime = show.startTime + shift, endTime = show.endTime + shift), now.now)
        }
    }
}
