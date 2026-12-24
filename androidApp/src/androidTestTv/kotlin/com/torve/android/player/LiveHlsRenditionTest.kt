package com.torve.android.player

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import org.junit.Assert.*
import org.junit.Test

@UnstableApi
class LiveHlsRenditionTest {
    private val url = Uri.parse("https://example.invalid/live.m3u8")
    private val low = "#EXT-X-STREAM-INF:BANDWIDTH=400000,RESOLUTION=640x360\nsmall.m3u8\n"
    private val high = "#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720\nlarge.m3u8\n"
    private val master = "#EXTM3U\n#EXT-X-INDEPENDENT-SEGMENTS\n$low$high"

    private fun parse(text: String, factory: HlsPlaylistParserFactory = DefaultHlsPlaylistParserFactory()) =
        factory.createPlaylistParser().parse(url, text.byteInputStream()) as HlsMultivariantPlaylist

    private fun warmed(): LiveHlsRenditions {
        val fresh = parse(master)
        return LiveHlsRenditions().apply { remember("one", fresh, fresh.variants.last().format) }
    }

    @Test fun returnVisitUsesFreshUrisRetainsAlternativesAndLeavesRetryCold() {
        val history = warmed()
        assertNull(history.take("two"))
        val factory = history.take("one")!!
        val next = parse(master.replace("large", "new"), factory)
        assertEquals(listOf("new.m3u8", "small.m3u8"), next.variants.map { it.url.lastPathSegment })
        assertTrue(next.hasIndependentSegments)
        assertEquals("small.m3u8", parse(master, factory).variants.first().url.lastPathSegment)
        assertNull(history.take("one"))
    }

    @Test fun changedAmbiguousOrDifferentAudioUsesOriginalOrder() {
        for (next in listOf(
            master.replace("2000000", "1800000"),
            master + high.replace("large", "another"),
            master.replace("1280x720", "1280x720,AUDIO=\"different\""),
        )) {
            assertEquals("small.m3u8", parse(next, warmed().take("one")!!).variants.first().url.lastPathSegment)
        }
    }

    @Test fun identicalVideoInADifferentSubtitleGroupIsNotAnAlternativeMatch() {
        val alternate = high.replace("large", "another").replace("1280x720", "1280x720,SUBTITLES=\"other\"")
        val fresh = parse(master + alternate, warmed().take("one")!!)
        assertEquals(listOf("large.m3u8", "small.m3u8", "another.m3u8"), fresh.variants.map { it.url.lastPathSegment })
    }

    @Test fun extraMarginIsBoundedToOneSegmentAndOnlyTheStalledChannel() {
        fun margin(seconds: Int, extra: String = ""): Long {
            val text = "#EXTM3U\n#EXT-X-TARGETDURATION:$seconds\n#EXTINF:$seconds,\npart.ts\n$extra"
            val playlist = DefaultHlsPlaylistParserFactory().createPlaylistParser().parse(url, text.byteInputStream())
            return LiveHlsRenditions.marginMs(playlist as androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist)
        }
        assertEquals(2_000L, margin(2))
        assertEquals(4_000L, margin(8))
        assertEquals(0L, margin(4, "#EXT-X-ENDLIST\n"))
        val history = warmed()
        val playlist = parse(master)
        assertEquals(0L, history.marginFor("one"))
        history.remember("one", playlist, playlist.variants.last().format, margin(4))
        assertEquals(0L, history.marginFor("two"))
        assertEquals(4_000L, history.marginFor("one"))
        history.take("one")
        assertEquals(0L, history.marginFor("one"))
    }

    @Test fun differentInputPathsAndQueriesStayIndependent() {
        val key = LiveHlsRenditions.key("one", "live.m3u8?id=A")
        assertNotEquals(key, LiveHlsRenditions.key("one", "live.m3u8?id=B"))
        assertNotEquals(key, LiveHlsRenditions.key("one", "Live.m3u8?id=A"))
        assertNotEquals(key, LiveHlsRenditions.key("two", "live.m3u8?id=A"))
    }

    @Test fun unrelatedVideoCannotSeedAHint() {
        val original = parse(master)
        val history = LiveHlsRenditions()
        history.remember("one", original, original.variants.last().format.buildUpon().setHeight(540).build())
        assertNull(history.take("one"))
    }
}
