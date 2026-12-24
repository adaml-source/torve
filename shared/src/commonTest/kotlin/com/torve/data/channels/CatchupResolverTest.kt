package com.torve.data.channels

import com.torve.domain.model.Channel
import com.torve.domain.model.LiveTvEpgResolver
import com.torve.domain.model.EpgProgramme
import io.ktor.client.HttpClient
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatchupResolverTest {

    private val resolver = CatchupResolver()

    @Test
    fun providerShiftOverridesHeaderAndReplayUsesTheDisplayedDstWindow() {
        val channels = M3uParser().parse(
            "#EXTM3U tvg-shift=\"1\"\n#EXTINF:-1 tvg-id=\"guide\",East\nhttps://unit.invalid/a\n" +
                "#EXTINF:-1 tvg-id=\"guide\" tvg-shift=\"-1\",West\nhttps://unit.invalid/b", "A",
        ).channels
        assertEquals(listOf(1, -1), channels.map { it.tvgShift })
        val xml = EpgParser()
        val start = xml.parseXmltvTimestamp("20261025023000 +0200")
        val end = xml.parseXmltvTimestamp("20261025023000 +0100")
        val show = EpgProgramme("A::guide", start, end, "Show")
        for (stream in channels) {
            val shift = requireNotNull(stream.tvgShift) * 3_600_000L
            val shifted = LiveTvEpgResolver.resolveProgrammes(stream, "A", mapOf(show.channelId to listOf(show))).single()
            assertEquals(3_600_000L, shifted.endTime - shifted.startTime)
            val url = CatchupResolver().resolveAt(stream.copy(catchupDays = 1, catchupType = "default"), shifted, (end + shift) / 1000)
            assertEquals("${stream.url}?utc=${(start + shift) / 1000}&lutc=${(end + shift) / 1000}", url)
        }
    }

    @Test
    fun xtreamReplay_buildsTimeshiftUrlFromStandardLiveUrl() {
        val channel = Channel(
            name = "WOW SKY SPORT F1 HD",
            url = "https://iptv.example.com/live/user123/pass456/98765.ts",
            catchupType = "xc",
            catchupDays = 7,
            playlistId = "pl-1",
        )
        val programme = EpgProgramme(
            channelId = "pl-1::wowskysportf1hd",
            startTime = 1_711_722_000_000L,
            endTime = 1_711_725_600_000L,
            title = "Race Replay",
        )

        val replayUrl = resolver.resolveAt(channel, programme, nowSec = programme.endTime / 1000)

        assertEquals(
            "https://iptv.example.com/timeshift/user123/pass456/60/2024-03-29:14-20/98765.ts",
            replayUrl,
        )
    }

    @Test
    fun xtreamReplay_channelImportedWithArchiveMetadataIsReplayable() {
        val client = XtreamClient(HttpClient(), Json { ignoreUnknownKeys = true })
        val channels = client.mapLiveToChannels(
            streams = listOf(
                XtreamLiveStream(
                    name = "WOW SKY SPORT F1 HD",
                    streamId = "98765",
                    epgChannelId = "wow.sky.sport.f1.hd",
                    tvArchive = 1,
                    tvArchiveDuration = 7,
                ),
            ),
            categories = listOf(XtreamCategory(categoryId = "5", categoryName = "DE")),
            server = "https://iptv.example.com",
            username = "user123",
            password = "pass456",
            playlistId = "pl-1",
        )

        val channel = channels.single()

        assertEquals("xc", channel.catchupType)
        assertEquals(7, channel.catchupDays)
        assertTrue(resolver.canCatchup(channel))
    }

    @Test
    fun xtreamReplay_shiftedProgrammeBuildsAForwardArchiveWindow() {
        val channel = Channel(
            name = "Channel",
            url = "https://iptv.example.com/live/user123/pass456/98765.ts",
            catchupType = "xc",
            catchupDays = 7,
            playlistId = "pl-1",
        )
        val original = EpgProgramme(
            channelId = "channel",
            startTime = 1_711_722_000_000L,
            endTime = 1_711_725_600_000L,
            title = "Replay",
        )

        val shiftedUrl = resolver.resolveAt(
            nowSec = original.endTime / 1000,
            channel = channel,
            programme = original.copy(startTime = original.startTime + 60_000L),
        )

        assertEquals(
            "https://iptv.example.com/timeshift/user123/pass456/59/2024-03-29:14-21/98765.ts",
            shiftedUrl,
        )
    }
}
