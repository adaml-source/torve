package com.torve.data.channels

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.torve.db.TorveDatabase
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class AppleEpgStreamingParserTest {
    private fun db(): TorveDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        TorveDatabase.Schema.create(driver)
        return TorveDatabase(driver)
    }
    private fun reader(xml: String, chunkSize: Int = 3): suspend (ByteArray) -> Int {
        val bytes = xml.encodeToByteArray(); var cursor = 0
        return { target ->
            if (cursor == bytes.size) -1 else {
                val count = minOf(chunkSize, target.size, bytes.size - cursor)
                bytes.copyInto(target, 0, cursor, cursor + count); cursor += count; count
            }
        }
    }
    private fun xml(programmes: String = "<programme channel='news' start='20261010060000 +0000' stop='20261010070000 +0000'><title>München &amp; Berlin &#x1F4FA;</title></programme>") =
        "<?xml version='1.0'?><!DOCTYPE tv SYSTEM 'xmltv.dtd'><tv><channel id='news'><display-name><![CDATA[News & Culture]]></display-name><icon src='https://example.com/icon.png'/></channel>$programmes</tv>"

    @Test fun splitUtf8EntitiesAndCdataKeepArtworkAndTitlesAndMapCanonicalKeys() = runTest {
        val database = db()
        val stats = EpgParser().parseXmlTvToDbStreaming(reader(xml(), 1), database, "user", "playlist", 2,
            0, Long.MAX_VALUE, setOf("playlist::news"), { _, name -> if (name == "News & Culture") "playlist::news" else null }, 75)
        assertEquals(1, stats.programmesKept)
        val programme = database.torveQueries.getAllEpgProgrammeRowsForPlaylistGeneration("user", "playlist", 2).executeAsOne()
        assertEquals("playlist::news", programme.epg_channel_key)
        assertEquals("München & Berlin 📺", programme.title)
        assertEquals(1, stats.channelsMatched)
    }
    @Test fun appleGuideMatchesRegionalVariantsAndAliasesWithoutOverridingExactIds() = runTest {
        val channels = linkedMapOf(
            "cnn.uk" to listOf("CNN"),
            "cnn.us" to listOf("CNN"),
            "CNN.us" to listOf("CNN US", "Cnn"),
            "bbcworldnews.us" to listOf("BBC WORLD NEWS", "US: BBC World News HD"),
            "TheFirst.us" to listOf("US - The First"),
            "rtnews.us" to listOf("RT NEWS"),
            "provider" to listOf("Provider station", "Other title"),
        )
        val xml = buildString {
            append("<tv>")
            channels.forEach { (id, names) ->
                append("<channel id='$id'>")
                names.forEach { append("<display-name>$it</display-name>") }
                append("</channel>")
            }
            channels.keys.forEach { id ->
                append("<programme channel='$id' start='20261217050000 +0000' stop='20261217060000 +0000'><title>$id</title></programme>")
            }
            append("</tv>")
        }
        val labels = mapOf("4k" to "US: CNN 4K", "hd" to "US: CNN HD", "exact" to "US: CNN FHD",
            "first" to "US: THE FIRST HD", "rt" to "US: RT NEWS HD", "foreign" to "CA: CNN UHD")
        val matcher = EpgChannelMatcher("playlist", mapOf("provider" to "exact"),
            mapOf("usbbcworldnewshd" to "bbc", "cnn" to "ambiguous", "othertitle" to "alias"),
            labels.keys.groupBy { regionalEpgId(labels.getValue(it))!! }.mapValues { it.value.toSet() })
        val db = db()
        val stats = EpgParser().parseXmlTvToDbStreaming(reader(xml), db, "user", "playlist", 1,
            0, Long.MAX_VALUE, labels.keys + setOf("bbc", "ambiguous", "alias"), null, 50, channelMatcher = matcher)
        fun schedule(key: String) = db.torveQueries.getEpgProgrammesForChannelWindowLimited(
            "user", "playlist", 1, key, 0, Long.MAX_VALUE, 240).executeAsList().map { it.title }
        assertEquals(7, stats.channelsMatched)
        assertEquals(listOf("cnn.us"), schedule("4k"))
        assertEquals(schedule("4k"), schedule("hd"))
        assertEquals(listOf("provider"), schedule("exact"))
        assertEquals(listOf("provider"), schedule("alias"))
        assertEquals(listOf("bbcworldnews.us"), schedule("bbc"))
        assertEquals(listOf("TheFirst.us"), schedule("first"))
        assertEquals(listOf("rtnews.us"), schedule("rt"))
        assertTrue(schedule("foreign").isEmpty())
        assertTrue(schedule("ambiguous").isEmpty())
        assertNull(regionalEpgId("US: CNN +1 HD"))
        assertNull(regionalEpgId("CNN 4K"))
    }
    @Test fun qualityVariantsShareOnlyTheSameStationAndKeepEveningAndNextDayProgrammes() = runTest {
        val variants = EpgVariants().apply {
            add("first", "DE: DAS ERSTE HD (LOW BIT)")
            add("raw", "ZDF RAW", group = "DE| General")
            add("low", "ZDF HD (LOW BIT)", "DE")
            add("joyn", "DE: JOYN: ZDF ᴿᴬᵂ")
            add("ultra", "DE: ZDF Ultra HD")
            add("neo", "DE: ZDF NEO HD")
            add("primary", "DE: RTL HD")
            add("720", "DE: RTL HD (720P)")
            add("3840", "DE: RTL ᵁᴴᴰ 3840P")
            add("full", "RTL ᴴᴰ [50 FPS]", "DE")
            add("living", "DE: RTL Living HD")
            add("shift", "DE: RTL +1 HD")
            add("second", "DE: RTL 2 HD")
            add("at", "AT: RTL HD")
        }
        val matcher = EpgChannelMatcher("playlist", mapOf("station157" to "primary", "zdf.de" to "raw"),
            mapOf("rtl" to "720"), variants.regionalIds, variants)
        val channels = mapOf("DasErste.de" to "Das Erste", "zdf.de" to "ZDF", "station157" to "RTL Television", "rtl.at" to "RTL")
        val times = listOf("201900" to "202225", "202225" to "202300", "212100" to "212200", "221500" to "221600")
        val feed = buildString {
            append("<tv>")
            for ((id, name) in channels) append("<channel id='$id'><display-name>$name</display-name></channel>")
            for (id in channels.keys) for ((start, stop) in times) {
                append("<programme channel='$id' start='202612${start}00 +0000' stop='202612${stop}00 +0000'><title>$id-$start</title></programme>")
            }
            append("</tv>")
        }
        val db = db()
        val parser = EpgParser()
        val now = parser.parseXmltvTimestamp("20261220131400 +0000")
        val end = now + ChannelRepositoryImpl.DEFAULT_EPG_WINDOW_HOURS_AHEAD * 3_600_000L
        val stats = parser.parseXmlTvToDbStreaming(reader(feed), db, "user", "playlist", 1, now, end, null, null, 50,
            channelMatcher = matcher)
        fun schedule(key: String) = db.torveQueries.getEpgProgrammesForChannelWindowLimited(
            "user", "playlist", 1, key, now, end, 240).executeAsList().map { it.title }
        assertEquals(12, stats.programmesKept)
        assertEquals(4, stats.programmesSkippedByWindow)
        assertEquals("DasErste.de-201900", schedule("first").first())
        for (key in listOf("720", "3840", "full", "primary")) {
            assertEquals(listOf("station157-201900", "station157-202225", "station157-212100"), schedule(key), key)
        }
        assertEquals("rtl.at-201900", schedule("at").first())
        for (key in listOf("raw", "low", "ultra", "joyn")) assertEquals("zdf.de-212100", schedule(key).last(), key)
        for (key in listOf("living", "shift", "neo", "second")) assertTrue(schedule(key).isEmpty(), key)
    }

    @Test fun providerLabelsPreserveStationIdentityAndMarket() {
        val variants = EpgVariants().apply {
            add("main", "JOYN: ZDF ᴿᴬᵂ", group = "DE| Joyn")
            add("info", "DE: JOYN: ZDF INFO RAW")
            add("neo", "joyn | DE: ZDF NEO ᴿᴬᵂ")
            add("sat", "JOIN: 3SAT RAW", "DE")
            add("other", "JOYN: ZDF +1 RAW", "DE")
            add("unknown", "Unrelated: ZDF RAW", "DE")
            add("brand", "Joyn Primetime", "DE")
            add("ambiguous", "JOYN: News RAW", "DE")
            add("explicit", "JOYN: ZDF ᴿᴬᵂ", "DE")
        }
        val matcher = EpgChannelMatcher("playlist", mapOf("override" to "explicit"), emptyMap(),
            variants.regionalIds, variants)
        for ((id, title) in listOf("zdf.at" to "ZDF", "zdf.de" to "ZDF", "station2" to "ZDFinfo",
            "station3" to "ZDFneo HD", "3sat.de" to "3sat", "station4" to "Primetime",
            "news1" to "News", "news2" to "News", "override" to "Special feed")) {
            matcher.register(id, listOf(title), null)
        }
        assertEquals(mapOf("main" to "zdf.de", "info" to "station2", "neo" to "station3",
            "sat" to "3sat.de", "explicit" to "override"), matcher.matches().mapValues { it.value.id })
    }

    @Test fun providerLabelsUseIndependentEvidenceAndKeepAmbiguousNamesIntact() {
        val variants = EpgVariants().apply {
            add("group", "DE: Media Hub: ZDF ᴿᴬᵂ", group = "DE| Media Hub")
            add("alias", "NewTV | ZDF NEO 720P", "DE", tvgName = "ZDFneo")
            add("domain", "web.tv - 3sat HD", "DE", group = "web.tv")
            add("repeat1", "Other: ZDF HD", "DE")
            add("repeat2", "Other: 3sat HD", "DE")
            add("unknown", "Other: Living RAW", "DE")
            add("brand", "RTL: Living", "DE")
            add("one", "Cinema: ZDF HD", "DE")
            add("oneAgain", "Cinema: ZDF SD", "DE")
            add("regional", "AT: Media Hub: ZDF", group = "AT| Media Hub")
            add("base", "ZDF", "DE")
            add("third", "3sat", "DE")
        }
        val matcher = EpgChannelMatcher("playlist", emptyMap(), emptyMap(), variants.regionalIds, variants)
        for (name in listOf("ZDF", "ZDFneo", "3sat", "Living")) matcher.register("$name.de", listOf(name), null)
        val matches = matcher.matches()
        for (key in listOf("base", "group", "repeat1")) assertEquals("ZDF.de", matches[key]?.id)
        for (key in listOf("third", "domain", "repeat2")) assertEquals("3sat.de", matches[key]?.id)
        assertEquals("ZDFneo.de", matches["alias"]?.id)
        for (key in listOf("brand", "unknown", "one", "oneAgain", "regional")) assertNull(matches[key], key)
    }

    @Test fun disagreeingIdsDoNotSpreadAndUnknownMarketsDoNotBreakTies() {
        val variants = EpgVariants().apply {
            add("one", "DE: Sport 1 RAW")
            add("two", "DE: Sport 1 HD")
            add("unknown", "DE: Sport 1 4K")
            add("other", "DE: Sport 2 UHD")
            add("bare", "News HD (720p)")
            add("only", "Movies FHD 50FPS")
        }
        val matcher = EpgChannelMatcher("playlist", mapOf("x" to "one", "y" to "two"), emptyMap(),
            variants.regionalIds, variants)
        matcher.registerProgrammeId("x")
        matcher.registerProgrammeId("y")
        matcher.registerProgrammeId("sport2.de")
        matcher.register("news.de", listOf("News"), null)
        matcher.register("news.at", listOf("News"), null)
        matcher.register("moviechannel.de", listOf("Movies"), null)
        assertEquals(mapOf("one" to "x", "two" to "y", "other" to "sport2.de", "only" to "moviechannel.de"),
            matcher.matches().mapValues { it.value.id })
    }

    @Test fun storageLimitRetriesFromTheSameFeedWithoutLeavingPartialSchedules() = runTest {
        val db = db()
        val parser = EpgParser()
        val now = parser.parseXmltvTimestamp("20261010050000 +0000")
        val hour = 3_600_000L
        val attempts = mutableListOf<Long>()
        val feed = xml(listOf("1006", "1112", "1113").joinToString("") {
            "<programme channel='news' start='202610${it}0000 +0000' stop='202610${it}3000 +0000'><title>$it</title></programme>"
        })
        val result = parseWithEpgWindowFallback(now + 48 * hour, now, 2) { end ->
            attempts += (end - now) / hour
            val stats = parser.parseXmlTvToDbStreaming(reader(feed), db, "user", "playlist", 1, now, end,
                null, null, 50, maxProgrammesTotal = 2)
            EpgStreamIngestResult(stats, false, true, 0, 0, 0)
        }
        assertEquals(listOf(48L, 24L), attempts)
        assertFalse(assertNotNull(result).stats.abortedByGlobalCap)
        assertEquals(listOf("1006"), db.torveQueries.getEpgProgrammesForChannelWindowLimited(
            "user", "playlist", 1, "news", now, now + 48 * hour, 240).executeAsList().map { it.title })
    }

    @Test fun anEmptyProviderIdDoesNotHideTheRegionalSchedule() = runTest {
        val db = db()
        val matcher = EpgChannelMatcher("playlist", mapOf("old" to "key"), emptyMap(), mapOf("cnn.us" to setOf("key")))
        val feed = """
            <tv>
                <channel id="old"><display-name>CNN</display-name></channel>
                <channel id="cnn.us"><display-name>CNN</display-name></channel>
                <channel id="CNN.us"><display-name>CNN</display-name></channel>
                <programme start="20261216070000 +0000" stop="20261216080000 +0000" channel="old"><title>Yesterday</title></programme>
                <programme channel="CNN.us" start = '20261217060000 +0000' stop="20261217070000 +0000"><title>Current</title></programme>
                <programme start="20261217070000 +0000" channel="CNN.us" stop="20261217080000 +0000"><title>Next</title></programme>
            </tv>
        """.trimIndent()
        val parser = EpgParser()
        val start = parser.parseXmltvTimestamp("20261217050000 +0000")
        parser.parseXmlTvToDbStreaming(reader(feed, 7), db, "user", "playlist", 1, start,
            Long.MAX_VALUE, setOf("key"), null, 50, channelMatcher = matcher)
        val rows = db.torveQueries.getEpgProgrammesForChannelWindowLimited(
            "user", "playlist", 1, "key", start, Long.MAX_VALUE, 240).executeAsList()
        assertEquals(listOf("Current", "Next"), rows.map { it.title })
    }

    @Test fun truncatedFeedRollsBackOnlyItsStagedGeneration() = runTest {
        val database = db()
        EpgParser().parseXmlTvToDbStreaming(reader(xml()), database, "user", "playlist", 1, 0, Long.MAX_VALUE, null, null, 75)
        val failure = runCatching {
            EpgParser().parseXmlTvToDbStreaming(reader(xml().dropLast(5)), database, "user", "playlist", 2, 0, Long.MAX_VALUE, null, null, 75)
        }
        assertTrue(failure.isFailure)
        assertEquals(1L, database.torveQueries.countEpgProgrammesForPlaylistGeneration("user", "playlist", 1).executeAsOne())
        assertEquals(0L, database.torveQueries.countEpgProgrammesForPlaylistGeneration("user", "playlist", 2).executeAsOne())
    }
    @Test fun programmeWindowChannelFilterAndPerChannelCapAreEnforced() = runTest {
        val database = db()
        val programme = "<programme channel='news' start='20261010060000 +0000' stop='20261010070000 +0000'><title>News</title></programme>"
        val stats = EpgParser().parseXmlTvToDbStreaming(reader(xml(programme.repeat(4)), 512), database, "user", "playlist", 1,
            0, Long.MAX_VALUE, setOf("news"), null, 50, maxProgrammesPerChannel = 2)
        assertEquals(2, stats.programmesKept); assertEquals(2, stats.programmesSkippedByCap)
        val filtered = EpgParser().parseXmlTvToDbStreaming(reader(xml()), database, "user", "playlist", 2,
            0, Long.MAX_VALUE, setOf("other"), null, 50)
        assertEquals(0, filtered.programmesKept); assertEquals(1, filtered.programmesSkippedByChannelFilter)
        val outside = EpgParser().parseXmlTvToDbStreaming(reader(xml()), database, "user", "playlist", 3,
            0, 1, null, null, 50)
        assertEquals(1, outside.programmesSkippedByWindow)
    }
    @Test fun declaredEntitiesAndHtmlAreRejectedWithoutNetworkResolution() = runTest {
        for (document in listOf("<html></html>", "<!DOCTYPE tv [<!ENTITY x SYSTEM 'file:///secret'>]><tv></tv>", "<tv><channel id='x'></tv>")) {
            assertTrue(runCatching { EpgParser().parseXmlTvToDbStreaming(reader(document), db(), "user", "playlist", 1,
                0, Long.MAX_VALUE, null, null, 75) }.isFailure)
        }
    }
    @Test fun totalCapStopsScanningWithoutMaterializingTheFeed() = runTest {
        val stats = EpgParser().parseXmlTvToDbStreaming(reader(xml("<programme channel='news' start='20261010060000 +0000' stop='20261010070000 +0000'><title>News</title></programme>".repeat(50))),
            db(), "user", "playlist", 1, 0, Long.MAX_VALUE, null, null, 75, maxProgrammesTotal = 3)
        assertTrue(stats.abortedByGlobalCap); assertEquals(3, stats.programmesKept)
    }

    @Test fun programmeDetailsSurviveChunkedXmlAndWindowedSqlReads() = runTest {
        val database = db()
        val programme = "<programme channel='news' start='20261010060000 +0000' stop='20261010070000 +0000'>" +
            "<title>Local guide programme</title><sub-title><![CDATA[München & Berlin]]></sub-title>" +
            "<desc>Original programme details &amp; café &#x1F4FA;.</desc></programme>"
        EpgParser().parseXmlTvToDbStreaming(reader(xml(programme), 1), database, "user", "playlist", 2,
            0, Long.MAX_VALUE, null, null, 75)
        val row = database.torveQueries.getEpgProgrammesForChannelWindowLimited(
            "user", "playlist", 2, "news", 0, Long.MAX_VALUE, 240).executeAsOne()
        assertEquals("München & Berlin", row.sub_title)
        assertEquals("Original programme details & café 📺.", row.description)
        assertEquals(row.description, database.torveQueries.getEpgProgrammesForPlaylistWindowLimited(
            "user", "playlist", 2, 0, Long.MAX_VALUE, 240).executeAsOne().description)
    }

    @Test fun descriptionMemoryIsBoundedAndDoesNotLeakIntoTheNextProgramme() = runTest {
        val database = db()
        val first = "<programme channel='news' start='20261010060000 +0000' stop='20261010070000 +0000'>" +
            "<title>First</title><desc>${"x".repeat(20_000)}</desc></programme>"
        val second = "<programme channel='news' start='20261010070000 +0000' stop='20261010080000 +0000'>" +
            "<title>Second</title></programme>"
        EpgParser().parseXmlTvToDbStreaming(reader(xml(first + second), 7), database, "user", "playlist", 2,
            0, Long.MAX_VALUE, null, null, 75)
        val rows = database.torveQueries.getAllEpgProgrammeRowsForPlaylistGeneration("user", "playlist", 2).executeAsList()
        assertEquals(2048, rows.first().description?.length)
        assertNull(rows.last().description)
        assertNull(rows.last().sub_title)
    }

    @Test fun detailsMigrationKeepsSchedulesAndPreferencesAndRefreshesOldGuideData() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.execute(null, """CREATE TABLE iptv_epg_programme (
                id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, user_id TEXT NOT NULL DEFAULT '',
                playlist_id TEXT NOT NULL, generation_id INTEGER NOT NULL, channel_id TEXT NOT NULL,
                epg_channel_key TEXT NOT NULL, xmltv_channel_id TEXT, start_time INTEGER NOT NULL,
                end_time INTEGER NOT NULL, title TEXT NOT NULL)""", 0)
            driver.execute(null, "CREATE TABLE preference (user_id TEXT NOT NULL, key TEXT NOT NULL, value TEXT NOT NULL, PRIMARY KEY (user_id, key))", 0)
            driver.execute(null, "INSERT INTO iptv_epg_programme VALUES (1,'user','playlist',2,'news','news','news',1,2,'Retained')", 0)
            driver.execute(null, "INSERT INTO preference VALUES ('user','appearance','dark'),('user','epg_active_generation_playlist','2'),('user','epg_load_state_playlist','old')", 0)
            // This fixture represents the title-only schema immediately before 11.sqm.
            TorveDatabase.Schema.migrate(driver, 11, 12)
            val database = TorveDatabase(driver)
            val row = database.torveQueries.getAllEpgProgrammeRowsForPlaylistGeneration("user", "playlist", 2).executeAsOne()
            assertEquals("Retained", row.title)
            assertNull(row.description)
            assertEquals("dark", database.torveQueries.getPreference("user", "appearance").executeAsOne())
            assertEquals("2", database.torveQueries.getPreference("user", "epg_active_generation_playlist").executeAsOne())
            assertNull(database.torveQueries.getPreference("user", "epg_load_state_playlist").executeAsOneOrNull())
        } finally { driver.close() }
    }
}
