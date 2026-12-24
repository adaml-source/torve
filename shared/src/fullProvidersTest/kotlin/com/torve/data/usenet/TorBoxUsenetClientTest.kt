package com.torve.data.usenet

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.*
import kotlin.test.*

class TorBoxUsenetClientTest {
    private val files = """[{"id":7,"name":"movie.mkv","size":1234}]"""
    private fun status(state: String, progress: Double, flags: String = "", fileList: String = "[]") =
        """{"success":true,"data":{"id":42,"download_state":"$state","progress":$progress,"files":$fileList$flags}}"""

    private fun TestScope.client(
        poll: suspend MockRequestHandleScope.(Int) -> io.ktor.client.request.HttpResponseData,
    ): HttpClient {
        var polls = 0
        return HttpClient(MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                when {
                    request.url.host == "indexer.example" -> respond("<nzb></nzb>")
                    request.url.encodedPath.endsWith("createusenetdownload") ->
                        respond("""{"success":true,"data":{"usenetdownload_id":42}}""")
                    request.url.encodedPath.endsWith("mylist") -> {
                        assertEquals("42", request.url.parameters["id"])
                        assertEquals("true", request.url.parameters["bypass_cache"])
                        poll(++polls)
                    }
                    request.url.encodedPath.endsWith("requestdl") -> {
                        assertEquals("7", request.url.parameters["file_id"])
                        respond("""{"success":true,"data":"https://cdn.example/movie.mkv"}""")
                    }
                    else -> error("Unexpected endpoint")
                }
            }
        }))
    }

    @Test fun fractionalProgressAndProcessingStateAreReportedBeforeCachedFilesResolve() = runTest {
        val updates = mutableListOf<String>()
        val http = client { tick ->
            respond(when (tick) {
                1 -> status("downloading", 0.42)
                2 -> status("downloading", 1.0)
                3 -> status("processing", 1.0, ",\"download_finished\":true,\"download_present\":false", files)
                else -> status("cached", 1.0, ",\"download_finished\":true,\"download_present\":true", files)
            })
        }
        try {
            val result = TorBoxUsenetClient(http).resolve("https://indexer.example/item.nzb", "test-key", updates::add)
            assertEquals("https://cdn.example/movie.mkv", result.getOrThrow().streamUrl)
            assertTrue(updates.any { "downloading · 42%" in it })
            assertTrue(updates.any { "downloading · 100%" in it })
            assertTrue(updates.any { "processing · 100%" in it })
            assertEquals(15_000L, testScheduler.currentTime)
        } finally { http.close() }
    }

    @Test fun failedNzbWithoutFilesSurfacesItsActualReasonImmediately() = runTest {
        val http = client { respond(status("failed (Repair failed, not enough repair blocks)", 1.0)) }
        try {
            val result = TorBoxUsenetClient(http).resolve("https://indexer.example/item.nzb", "test-key") {}
            assertContains(result.exceptionOrNull()?.message.orEmpty(), "not enough repair blocks")
            assertEquals(0L, testScheduler.currentTime)
        } finally { http.close() }
    }

    @Test fun apiErrorsAndHttpFailuresDoNotBecomeFiveMinuteWaits() = runTest {
        for (httpError in listOf(false, true)) {
            val http = client {
                if (httpError) respond("denied", HttpStatusCode.Unauthorized)
                else respond("""{"success":false,"error":"BAD_TOKEN","detail":"Invalid token","data":null}""")
            }
            try {
                val result = TorBoxUsenetClient(http).resolve("https://indexer.example/item.nzb", "test-key") {}
                assertTrue(result.isFailure)
                assertTrue(TorBoxUsenetClient(http).isAuthError(result.exceptionOrNull()?.message))
                assertEquals(0L, testScheduler.currentTime)
            } finally { http.close() }
        }
    }

    @Test fun genuinelyStuckProcessingEndsWithARetryableError() = runTest {
        val http = client { respond(status("processing", 1.0, ",\"download_present\":false")) }
        try {
            val result = TorBoxUsenetClient(http).resolve("https://indexer.example/item.nzb", "test-key") {}
            assertContains(result.exceptionOrNull()?.message.orEmpty(), "You can retry")
            assertEquals(300_000L, testScheduler.currentTime)
        } finally { http.close() }
    }

    @Test fun callerCancellationIsNotConvertedIntoADownloadFailure() = runTest {
        val http = client { throw CancellationException("leaving page") }
        try {
            assertFailsWith<CancellationException> {
                TorBoxUsenetClient(http).resolve("https://indexer.example/item.nzb", "test-key") {}
            }
        } finally { http.close() }
    }

    @Test fun listResponsesSelectTheRequestedJobRatherThanTheFirstItem() {
        val body = """{"success":true,"data":[{"id":99,"download_state":"failed"},{"id":42,"download_state":"cached","progress":1,"files":$files}]}"""
        val result = TorBoxUsenetStatus.parse(body, "42")!!
        assertTrue(result.ready)
        assertEquals(100, result.progress)
        assertNull(result.failure)
        assertNull(TorBoxUsenetStatus.parse(body, "123"))
    }

    @Test fun availabilityFlagsAreAuthoritativeAndPercentageAloneNeverMakesFilesReady() {
        assertFalse(TorBoxUsenetStatus.parse(status("completed", 1.0, ",\"download_present\":false", files), "42")!!.ready)
        assertFalse(TorBoxUsenetStatus.parse(status("cached", 1.0, ",\"download_finished\":false", files), "42")!!.ready)
        assertFalse(TorBoxUsenetStatus.parse(status("downloading", 1.0, fileList = files), "42")!!.ready)
        assertTrue(TorBoxUsenetStatus.parse(status("unknown", 1.0, ",\"download_finished\":true,\"download_present\":true", files), "42")!!.ready)
    }

    @Test fun absentFileListDoesNotHideATerminalFailure() {
        val result = TorBoxUsenetStatus.parse("""{"success":true,"data":{"id":42,"download_state":"failed (missing articles)","files":null}}""", "42")!!
        assertContains(result.failure.orEmpty(), "missing articles")
        assertFalse(result.ready)
    }
}
