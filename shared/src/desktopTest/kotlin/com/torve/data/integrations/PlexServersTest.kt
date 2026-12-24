package com.torve.data.integrations

import com.torve.data.PersonalDeviceFixture
import com.torve.domain.integrations.ConnectionProbeResult
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlexServersTest {
    @Test
    fun catalogTrackChoiceFollowsTheSelectedCopyAfterPlexReordersVersions() = runTest {
        val first = """{"videoResolution":"4k","Part":[{"id":10,"key":"/library/parts/10/file.mkv"}]}"""
        val second = """{"videoResolution":"1080","Part":[{"id":22,"key":"/library/parts/22/file.mkv","Stream":[
            {"id":31,"streamType":2,"languageCode":"eng"},{"id":32,"streamType":2,"languageCode":"deu"},
            {"id":41,"streamType":3,"languageCode":"deu","key":"/library/streams/41"}]}]}"""
        var versions = "$first,$second"
        var trackRequests = 0
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("token", request.headers["X-Plex-Token"])
            val response = when (val path = request.url.encodedPath) {
                "/hubs/search" -> """{"Hub":[{"Metadata":[{"ratingKey":"7","type":"movie","Guid":[{"id":"tmdb://7"}]}]}]}"""
                "/library/metadata/7" -> """{"Metadata":[{"ratingKey":"7","type":"movie","Media":[$versions]}]}"""
                "/library/parts/10/file.mkv", "/library/parts/22/file.mkv" ->
                    return@plexMockEngine respond("!", HttpStatusCode.PartialContent)
                "/library/parts/22" -> {
                    assertEquals(HttpMethod.Put, request.method)
                    assertEquals("32", request.url.parameters["audioStreamID"])
                    assertEquals("41", request.url.parameters["subtitleStreamID"])
                    trackRequests++
                    return@plexMockEngine respond("", HttpStatusCode.OK)
                }
                else -> error("Unexpected Plex path: $path")
            }
            respond("""{"MediaContainer":$response}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val plex = PlexLibraryOverlayService(http, device.preferences, device.secrets)
            plex.saveServer("https://plex.test", "Home", "token")
            val movie = MediaItem(id = "7", tmdbId = 7, title = "Film", type = MediaType.MOVIE)
            val selectedCopy = plex.catalogPlaybackOptions(movie, null, null, null, "device").single { it.sourceLabel.startsWith("1080p") }
            assertEquals(listOf("31", "32"), selectedCopy.audioOptions.map { it.id })
            assertEquals(listOf("41"), selectedCopy.subtitleOptions.map { it.id })

            versions = "$second,$first"
            val launch = assertNotNull(plex.catalogPlaybackWithTracks(selectedCopy, "device", "32", "41"))
            assertEquals("0", Url(launch.url).parameters["mediaIndex"])
            assertEquals("burn", Url(launch.url).parameters["subtitles"])
            assertEquals(0, launch.initialAudioIndex)
            assertEquals(false, launch.subtitlesEnabled)

            versions = first
            assertNull(plex.catalogPlaybackWithTracks(selectedCopy, "device", "32", "41"))
            assertEquals(1, trackRequests)
        }
    }

    @Test
    fun catalogListsVerifiedPlexVersionsAndPrefersNativeHdr10BeforeCompatibilityConversion() = runTest {
        val hdr = """{"videoResolution":"4k","container":"mkv","videoCodec":"hevc","Part":[
            {"key":"/library/parts/10/file.mkv","Stream":[{"streamType":1,"colorTrc":"smpte2084"},
            {"streamType":2,"id":43,"languageCode":"eng","displayTitle":"English"},{"streamType":3,"id":89,"languageCode":"deu","displayTitle":"German"}]}]}"""
        val sdr = """{"videoResolution":"1080","container":"mp4","videoCodec":"h264","Part":[{"key":"/library/parts/11/file.mp4"}]}"""
        val hdrMp4 = hdr.replace("\"mkv\"", "\"mp4\"").replace("/10/file.mkv", "/12/file.mp4")
        val duplicate = """{"videoResolution":"720","container":"mp4","videoCodec":"h264","Part":[{"key":"/library/parts/20/file.mp4"}]}"""
        val http = HttpClient(plexMockEngine { request ->
            assertEquals("token", request.headers["X-Plex-Token"])
            val response = when (val path = request.url.encodedPath) {
                "/hubs/search" -> """{"Hub":[{"Metadata":[
                    {"ratingKey":"1","type":"movie","Guid":[{"id":"tmdb://7"}]},
                    {"ratingKey":"2","type":"movie","Guid":[{"id":"tmdb://7"}]},
                    {"ratingKey":"9","type":"movie","Guid":[{"id":"tmdb://99"}]}]}]}"""
                "/library/metadata/1" -> """{"Metadata":[{"ratingKey":"1","type":"movie","Media":[$hdr,$sdr,$hdrMp4]}]}"""
                "/library/metadata/2" -> """{"Metadata":[{"ratingKey":"2","type":"movie","Media":[$duplicate]}]}"""
                "/library/parts/10/file.mkv", "/library/parts/11/file.mp4", "/library/parts/12/file.mp4", "/library/parts/20/file.mp4" ->
                    return@plexMockEngine respond("!", HttpStatusCode.PartialContent)
                else -> error("Unexpected Plex path: $path")
            }
            respond("""{"MediaContainer":$response}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val plex = PlexLibraryOverlayService(http, device.preferences, device.secrets)
            plex.saveServer("https://plex.test", "Home", "token")
            val movie = MediaItem(id = "7", tmdbId = 7, title = "Film", type = MediaType.MOVIE)
            val match = assertNotNull(plex.catalogMatch(movie))
            val originals = plex.catalogPlaybackOptions(movie, match, null, null, "device")
            assertEquals(listOf("/library/parts/10/file.mkv", "/library/parts/11/file.mp4", "/library/parts/12/file.mp4", "/library/parts/20/file.mp4"),
                originals.map { Url(it.url).encodedPath })
            assertEquals(listOf("4K · HDR10 · HEVC · MKV · Home", "1080p · H264 · MP4 · Home",
                "4K · HDR10 · HEVC · MP4 · Home", "720p · H264 · MP4 · Home"),
                originals.map { it.sourceLabel })
            val hd = com.torve.domain.model.WatchNowQuality(1080)
            val uhd = com.torve.domain.model.WatchNowQuality(2160)
            assertEquals(originals[1], originals.minBy { hd.rank(it.sourceLabel) })
            assertEquals(originals[0], originals.minBy { uhd.rank(it.sourceLabel) })
            assertEquals("English", originals.first().audioDescription)
            assertEquals("German", originals.first().subtitleDescription)

            assertEquals(listOf(null, null, null, null), originals.map { it.nativeFallback })
            val iphone = plex.catalogPlaybackOptions(movie, match, null, null, "device", preferNativeHdr10 = true)
            assertEquals(listOf(true, false, true, false), originals.map { it.isUhd })
            assertEquals(originals.map { it.isUhd }, iphone.map { it.isUhd })
            assertTrue(originals.first().withLabel("Renamed source").isUhd)
            val plan = assertNotNull(iphone.first().withLabel("Renamed").qualityPlan)
            val androidPlan = assertNotNull(originals.first().qualityPlan)
            assertEquals(2160, androidPlan.initialHeight)
            assertEquals(listOf(2160, 1080, 720), androidPlan.options.map { it.height })
            assertEquals(originals[1].url, androidPlan.options[1].request(null, null, false).url)
            assertEquals("token", androidPlan.options[1].request(null, null, false).headers["X-Plex-Token"])
            assertEquals(plan.options.map { it.transcoded }, androidPlan.options.map { it.transcoded })
            assertEquals(2160, plan.initialHeight)
            assertEquals(listOf(2160, 1080, 720), plan.options.map { it.height })
            assertEquals(listOf(false, false, true), plan.options.map { it.transcoded })
            assertEquals(originals[1].url, plan.options[1].request(null, null, false).url)
            assertEquals(originals[2].url, iphone[2].qualityPlan!!.options.first().request(null, null, false).url)
            assertEquals(1080, iphone[1].qualityPlan!!.initialHeight)
            // The 720p copy has a different rating key. Convert this item's own part instead.
            val low = plan.options.last().request("en", "de", false)
            val convertedLow = Url(low.url)
            assertEquals("/library/metadata/1", convertedLow.parameters["path"])
            assertEquals("0", convertedLow.parameters["mediaIndex"])
            assertEquals("1280x720", convertedLow.parameters["videoResolution"])
            assertEquals("4000", convertedLow.parameters["maxVideoBitrate"])
            assertEquals("43", convertedLow.parameters["audioStreamID"])
            assertEquals("89", convertedLow.parameters["subtitleStreamID"])
            assertEquals("burn", convertedLow.parameters["subtitles"])
            assertNull(convertedLow.parameters["X-Plex-Token"])
            assertEquals("token", low.headers["X-Plex-Token"])
            val off = Url(plan.options.last().request(null, "de", true).url)
            assertEquals("none", off.parameters["subtitles"])
            assertNull(off.parameters["subtitleStreamID"])
            assertNotEquals(convertedLow.parameters["session"], off.parameters["session"])
            assertNull(iphone.last().qualityPlan)
            val native = Url(iphone.first().url)
            assertEquals("/video/:/transcode/universal/start.m3u8", native.encodedPath)
            assertEquals("1", native.parameters["directStream"])
            assertNull(native.parameters["videoResolution"])
            val profile = assertNotNull(native.parameters["X-Plex-Client-Profile-Extra"])
            assertTrue(profile.contains("container=mp4&videoCodec=hevc"))
            val fallback = assertNotNull(iphone.first().nativeFallback)
            assertEquals(originals.first().url, fallback.originalUrl)
            assertEquals(originals[2].url, iphone[2].nativeFallback?.originalUrl)
            assertNull(Url(assertNotNull(fallback.originalUrl)).parameters["X-Plex-Token"])
            val converted = Url(fallback.url)
            assertEquals("/video/:/transcode/universal/start.m3u8", converted.encodedPath)
            assertEquals("/library/metadata/1", converted.parameters["path"])
            assertEquals("0", converted.parameters["mediaIndex"])
            assertEquals("0", converted.parameters["directPlay"])
            assertEquals("0", converted.parameters["directStream"])
            assertEquals("1920x1080", converted.parameters["videoResolution"])
            assertNull(converted.parameters["X-Plex-Token"])
            assertEquals("token", fallback.headers["X-Plex-Token"])
            assertEquals(converted.parameters["session"], fallback.headers["X-Plex-Session-Identifier"])
            assertNotEquals(native.parameters["session"], converted.parameters["session"])
            assertEquals(originals.drop(1).map { it.url }, iphone.drop(1).map { it.url })
            assertEquals("2", Url(assertNotNull(iphone[2].nativeFallback).url).parameters["mediaIndex"])
            assertNull(iphone[1].nativeFallback)
        }
    }

    @Test
    fun localAndRemoteServersKeepTheirOwnRatingKeysAndCredentials() = runTest {
        val local = "http://local.test:32400"
        val remote = "https://remote.test"
        var localOffline = false
        val http = HttpClient(plexMockEngine { request ->
            val home = request.url.host == "local.test"
            val token = if (home) "local-token" else "remote-token"
            val language = if (home) "eng" else "deu"
            val file = if (home) "10" else "20"
            val title = if (home) "Home copy" else "Remote copy"
            assertEquals(token, request.headers["X-Plex-Token"])
            assertNull(request.url.parameters["X-Plex-Token"])
            if (home && localOffline) return@plexMockEngine respond("", HttpStatusCode.ServiceUnavailable)
            val body = when (request.url.encodedPath) {
                "/library/sections" -> """{"Directory":[{"key":"1","type":"movie","title":"$title"}]}"""
                "/hubs/search" -> if (request.url.parameters["query"] == "Missing") """{"Hub":[]}""" else
                    """{"Hub":[{"Metadata":[{"ratingKey":"11","type":"movie","Guid":[{"id":"tmdb://7"}]}]}]}"""
                "/library/metadata/11" -> """{"Metadata":[{"ratingKey":"11","type":"movie","title":"$title",
                    "Media":[{"Part":[{"key":"/library/parts/$file/file.mkv","Stream":[{"streamType":2,"languageCode":"$language"}]}]}]}]}"""
                "/library/parts/$file/file.mkv" -> {
                    assertEquals("bytes=0-0", request.headers[HttpHeaders.Range])
                    return@plexMockEngine respond("!", HttpStatusCode.PartialContent)
                }
                else -> error("Unexpected Plex path: ${request.url.encodedPath}")
            }
            respond("""{"MediaContainer":$body}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

        PersonalDeviceFixture(http).use { device ->
            device.signIn()
            val plex = PlexLibraryOverlayService(http, device.preferences, device.secrets)
            val item = MediaItem(id = "7", tmdbId = 7, title = "Film", type = MediaType.MOVIE)
            assertNull(plex.catalogAvailability(item, 1, emptyList()))
            device.preferences.setString("plex_server_url", local)
            device.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "local-token")
            plex.saveServer(remote, "Friends’ Plex", "remote-token")
            assertEquals(listOf(local, remote), plex.servers().map { it.url })
            val match = assertNotNull(plex.catalogMatch(item))
            assertEquals(listOf("en", "de"), plex.catalogAudioLanguages(item, match, null, null))
            assertEquals(true, plex.catalogAvailability(item, 1, emptyList())?.titleAvailable)
            assertEquals(listOf("Remote copy"), plex.librarySections(remote)?.map { it.title })
            val copies = plex.catalogPlaybackOptions(item, match, null, null, "device")
            assertEquals(listOf(local, remote), copies.map { it.server.url })
            assertEquals(listOf("local-token", "remote-token"), copies.map { it.requestHeadersForPlayer()["X-Plex-Token"] })
            assertEquals("$remote/library/parts/20/file.mkv", plex.catalogPlaybackOnServer(item, match, null, null, "device", remote)?.url)

            localOffline = true
            assertEquals(remote, plex.catalogPlayback(item, match, null, null, "device")?.server?.url)
            assertEquals(ConnectionProbeResult.CONNECTED, plex.probeSavedServers())
            assertFailsWith<IllegalStateException> { plex.catalogMatch(item.copy(title = "Missing")) }
            localOffline = false
            assertEquals(false, plex.catalogAvailability(item.copy(title = "Missing"), 1, emptyList())?.titleAvailable)

            device.database.torveQueries.insertProfile(PersonalDeviceFixture.ACCOUNT, "other", "Other", 0, 1, null, null, 1)
            device.select("other")
            assertEquals(emptyList(), plex.servers())
            device.select("default")
            plex.removeServer(local)
            device.preferences.setString("plex_server_url", local)
            device.secrets.put(IntegrationSecretKey.PLEX_ACCESS_TOKEN, "local-token")
            assertEquals(listOf(PlexServer(remote, "Friends’ Plex")), plex.servers())
            plex.removeServer(remote)
            assertNull(plex.catalogAvailability(item, 1, emptyList()))
        }
    }
}
