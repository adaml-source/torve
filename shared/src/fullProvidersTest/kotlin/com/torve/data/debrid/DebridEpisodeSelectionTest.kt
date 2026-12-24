package com.torve.data.debrid

import com.torve.domain.model.DebridServiceType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DebridEpisodeSelectionTest {
    private val hash = "a".repeat(40)
    private val magnet = "magnet:?xt=urn:btih:$hash"
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun realDebridCorrectsTheIndexAndUsesTheMatchingLinkInAnExistingPack() = runTest {
        val firstFile = """{"id":4,"path":"Show.S01E01.mkv","bytes":900,"selected":1}"""
        val secondFile = """{"id":9,"path":"Show.S01E02.mkv","bytes":100,"selected":1}"""
        val http = client { request ->
            when (request.url.encodedPath.substringAfterLast('/')) {
                "addMagnet" -> """{"id":"pack"}"""
                "pack" -> if (request.url.encodedPath.contains("/selectFiles/")) {
                    assertEquals("9", (request.body as FormDataContent).formData["files"])
                    "{}"
                } else {
                    """{"status":"downloaded","files":[$firstFile,$secondFile],"links":["first","second"]}"""
                }
                "link" -> {
                    assertEquals("second", (request.body as FormDataContent).formData["link"])
                    """{"filename":"Show.S01E02.mkv","download":"https://cdn.example/second"}"""
                }
                else -> error("Unexpected request ${request.url.encodedPath}")
            }
        }
        try {
            val resolved = DebridClient(http, json).resolveStream(
                DebridServiceType.REAL_DEBRID, "fixture", hash, fileIdx = 0,
                magnetUrl = magnet, season = 1, episode = 2,
            )
            assertEquals("https://cdn.example/second", resolved.url)
        } finally {
            http.close()
        }
    }

    @Test
    fun noProviderGuessesWhenThePackHasNoMatchingEpisode() = runTest {
        val other = "Show.S01E03.mkv"
        val opaque = "unlabelled.mkv"
        for (service in DebridServiceType.entries) {
            val http = client { request ->
                when (val operation = request.url.encodedPath.substringAfterLast('/')) {
                    "addMagnet" -> """{"id":"pack"}"""
                    "pack" -> {
                        check(request.url.encodedPath.contains("/info/"))
                        """{"status":"waiting_files_selection","files":[{"id":1,"path":"$other","bytes":999},{"id":2,"path":"$opaque","bytes":100}]}"""
                    }
                    "upload" -> """{"status":"success","data":{"magnets":[{"id":7}]}}"""
                    "status" -> """{"status":"success","data":{"magnets":{"status":"Ready","links":[{"filename":"$other","link":"first"},{"filename":"$opaque","link":"second"}]}}}"""
                    "directdl" -> """{"status":"success","content":[{"path":"$other","link":"first","size":999},{"path":"$opaque","link":"second","size":100}]}"""
                    "createtorrent" -> """{"success":true,"data":{"torrent_id":7}}"""
                    "mylist" -> """{"success":true,"data":{"id":7,"download_finished":true,"files":[{"id":1,"name":"$other","size":999},{"id":2,"name":"$opaque","size":100}]}}"""
                    else -> error("$service tried to play a guessed file via $operation")
                }
            }
            try {
                val error = assertFailsWith<IllegalStateException> {
                    DebridClient(http, json).resolveStream(service, "fixture", hash, magnetUrl = magnet, season = 1, episode = 2)
                }
                assertContains(error.message.orEmpty(), "season 1, episode 2", message = service.name)
            } finally {
                http.close()
            }
        }
    }

    @Test
    fun premiumizeUsesEpisodeIdentityForSeriesAndSizeForMovies() = runTest {
        val http = client {
            """{"status":"success","content":[{"path":"Show.S01E01.mkv","link":"https://cdn.example/first","size":900},{"path":"Show.1x02.mkv","link":"https://cdn.example/second","size":100}]}"""
        }
        try {
            val debrid = DebridClient(http, json)
            val movie = debrid.resolveStream(DebridServiceType.PREMIUMIZE, "fixture", hash, magnetUrl = magnet)
            val episode = debrid.resolveStream(
                DebridServiceType.PREMIUMIZE, "fixture", hash, magnetUrl = magnet, season = 1, episode = 2,
            )
            assertEquals("https://cdn.example/first", movie.url)
            assertEquals("https://cdn.example/second", episode.url)
        } finally {
            http.close()
        }
    }

    private fun client(body: (HttpRequestData) -> String): HttpClient = HttpClient(MockEngine { request ->
        respond(body(request), headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }) { install(ContentNegotiation) { json(json) } }
}
