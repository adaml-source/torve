package com.torve.desktop.adult

import com.sun.net.httpserver.HttpServer
import com.torve.data.metadata.TmdbApiClient
import io.ktor.client.HttpClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class IndexerRecoveryTest {
    @Test fun rejectedCredentialsDoNotCancelTheWindowOrLoopAndCanBeRetried() = runBlocking {
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api") { exchange ->
            val count = requests.incrementAndGet()
            val body = if (count < 3) """<error code="100" description="Incorrect user credentials"/>"""
                else "<rss><channel/></rss>"
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val http = HttpClient()
        try {
            val url = "http://127.0.0.1:" + server.address.port
            val cache = NzbPosterCache(TmdbApiClient(http))
            val shows = NzbTvCatalogService(NewznabClient(), cache)
            val movies = NzbCatalogService(NewznabClient(), cache)
            val source = "test-" + server.address.port
            shows.ensureLoaded(this, source, url, "fixture")
            movies.ensureLoaded(this, source, url, "fixture")
            withTimeout(8000) {
                assertEquals(IndexerIssue.CREDENTIALS, shows.issue.first { it != null })
                assertEquals(IndexerIssue.CREDENTIALS, movies.issue.first { it != null })
            }
            assertFalse(shows.loading.value || movies.loading.value)
            assertFalse(shows.hasMore.value || movies.hasMore.value)
            shows.ensureLoaded(this, source, url, "fixture")
            movies.loadMore(this, source, url, "fixture")
            yield()
            assertEquals(2, requests.get())
            shows.retry(this)
            yield()
            withTimeout(8000) { shows.loading.first { !it } }
            assertNull(shows.issue.value)
            assertEquals(4, requests.get())
            assertTrue(isActive)
        } finally {
            http.close()
            server.stop(0)
        }
    }
}
