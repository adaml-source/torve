package com.torve.data.integrations

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class ServerDownloadSizeProbeTest {
    private fun route() = ServerLibraryPlayback(ServerLibraryConnection("plex", "https://server.test", "Server"),
        "https://server.test/library/parts/1/file.mkv", "Film", mapOf("X-Plex-Token" to "test-private"))
    @Test fun headReadsLargeFileSizesWithoutFetchingTheVideo() = runBlocking {
        var calls = 0
        val http = HttpClient(MockEngine { request ->
            calls++; assertEquals(HttpMethod.Head, request.method)
            assertEquals("test-private", request.headers["X-Plex-Token"])
            respond("", headers = headersOf(HttpHeaders.ContentLength, "9876543210"))
        })
        val probe = ServerDownloadSizeProbe(http)
        try { assertEquals(9876543210L, probe.size(route())); assertEquals(1, calls) }
        finally { probe.close(); http.close() }
    }
    @Test fun unsupportedHeadUsesTheRangeTotalRatherThanTheOneByteResponseLength() = runBlocking {
        val methods = mutableListOf<HttpMethod>()
        val http = HttpClient(MockEngine { request ->
            methods += request.method
            if (request.method == HttpMethod.Head) respond("", HttpStatusCode.MethodNotAllowed)
            else {
                assertEquals("bytes=0-0", request.headers[HttpHeaders.Range])
                assertEquals("identity", request.headers[HttpHeaders.AcceptEncoding])
                assertEquals("test-private", request.headers["X-Plex-Token"])
                respond("v", HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange to listOf("bytes 0-0/6000000000"), HttpHeaders.ContentLength to listOf("1")))
            }
        })
        val probe = ServerDownloadSizeProbe(http)
        try { assertEquals(6000000000L, probe.size(route())); assertEquals(listOf(HttpMethod.Head, HttpMethod.Get), methods) }
        finally { probe.close(); http.close() }
    }
    @Test fun aServerIgnoringRangeStillUsesTheCompleteContentLength() = runBlocking {
        val http = HttpClient(MockEngine { request -> if (request.method == HttpMethod.Head) respond("", HttpStatusCode.MethodNotAllowed)
            else respond("video", headers = headersOf(HttpHeaders.ContentLength, "4000000000")) })
        val probe = ServerDownloadSizeProbe(http)
        try { assertEquals(4000000000L, probe.size(route())) } finally { probe.close(); http.close() }
    }
    @Test fun redirectsNeverForwardServerCredentials() = runBlocking {
        var calls = 0
        val http = HttpClient(MockEngine { request ->
            calls++; assertEquals("server.test", request.url.host)
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.test/video"))
        }) { followRedirects = true }
        val probe = ServerDownloadSizeProbe(http)
        try { assertNull(probe.size(route())); assertEquals(1, calls) } finally { probe.close(); http.close() }
    }
    @Test fun inaccessibleAndUnknownSizesRemainUnknown() = runBlocking {
        for (status in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden, HttpStatusCode.NotFound)) {
            val http = HttpClient(MockEngine { respond("", status) }); val probe = ServerDownloadSizeProbe(http)
            try { assertNull(probe.size(route())) } finally { probe.close(); http.close() }
        }
        val http = HttpClient(MockEngine { request -> if (request.method == HttpMethod.Head) respond("")
            else respond("v", HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, "bytes 0-0/*")) })
        val probe = ServerDownloadSizeProbe(http)
        try { assertNull(probe.size(route())) } finally { probe.close(); http.close() }
    }
}

