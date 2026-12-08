package com.torve.data.integrations

import io.ktor.client.HttpClient
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.request.header
import io.ktor.client.request.head
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Read only headers; a server ignoring Range never causes a full movie to be buffered. */
internal class ServerDownloadSizeProbe(http: HttpClient) {
    private val client = http.config {
        followRedirects = false; expectSuccess = false
        install(Logging) { level = LogLevel.NONE }
    }
    suspend fun size(route: ServerLibraryPlayback): Long? = withTimeoutOrNull(10_000) {
        try {
            val head = client.head(route.url) {
                route.requestHeadersForPlayer().forEach { (key, value) -> header(key, value) }
                header(HttpHeaders.AcceptEncoding, "identity")
            }
            if (head.status.isSuccess()) head.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.takeIf { it > 0 }?.let { return@withTimeoutOrNull it }
            if (!head.status.isSuccess() && head.status.value !in setOf(405, 501)) return@withTimeoutOrNull null
            client.prepareGet(route.url) {
                route.requestHeadersForPlayer().forEach { (key, value) -> header(key, value) }
                header(HttpHeaders.Range, "bytes=0-0")
                header(HttpHeaders.AcceptEncoding, "identity")
            }.execute { response ->
                try {
                    when (response.status) {
                        HttpStatusCode.PartialContent -> Regex("^bytes [0-9]+-[0-9]+/([0-9]+)$")
                            .matchEntire(response.headers[HttpHeaders.ContentRange].orEmpty())?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
                        HttpStatusCode.OK -> response.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.takeIf { it > 0 }
                        else -> null
                    }
                } finally { response.bodyAsChannel().cancel(null) }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }
    fun close() = client.close()
}
