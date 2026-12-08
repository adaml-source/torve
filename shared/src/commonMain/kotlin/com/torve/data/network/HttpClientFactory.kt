package com.torve.data.network

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

object HttpClientFactory {
    const val DEFAULT_REQUEST_TIMEOUT_MS = 30_000L
    const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000L
    const val DEFAULT_SOCKET_TIMEOUT_MS = 30_000L

    const val EPG_REQUEST_TIMEOUT_MS = 120_000L
    const val EPG_CONNECT_TIMEOUT_MS = 20_000L
    const val EPG_SOCKET_TIMEOUT_MS = 120_000L

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    fun create(): HttpClient = HttpClient(platformHttpEngine()) {
        install(ContentNegotiation) {
            json(json)
        }

        install(HttpTimeout) {
            requestTimeoutMillis = DEFAULT_REQUEST_TIMEOUT_MS
            connectTimeoutMillis = DEFAULT_CONNECT_TIMEOUT_MS
            socketTimeoutMillis = DEFAULT_SOCKET_TIMEOUT_MS
        }

        install(Logging) {
            level = LogLevel.HEADERS
            // Authorization carries Bearer tokens for every integration
            // (Panda manifest + management, Trakt, Simkl, debrid, Torve
            // backend). Redact so HEADERS logging never leaks raw secrets
            // into logcat / stdout / crash reports.
            sanitizeHeader { name -> isSensitiveHeader(name) }
        }

        defaultRequest {
            contentType(ContentType.Application.Json)
        }
    }

    fun createTmdb(logRequests: Boolean = true): HttpClient = HttpClient(platformTmdbHttpEngine()) {
        install(ContentNegotiation) {
            json(json)
        }

        install(HttpTimeout) {
            requestTimeoutMillis = if (com.torve.data.metadata.platformMetadataBackendBaseUrl() != null) 90_000L else DEFAULT_REQUEST_TIMEOUT_MS
            connectTimeoutMillis = DEFAULT_CONNECT_TIMEOUT_MS
            socketTimeoutMillis = if (com.torve.data.metadata.platformMetadataBackendBaseUrl() != null) 90_000L else DEFAULT_SOCKET_TIMEOUT_MS
        }

        if (logRequests) install(Logging) {
            level = LogLevel.HEADERS
            // Authorization carries Bearer tokens for every integration
            // (Panda manifest + management, Trakt, Simkl, debrid, Torve
            // backend). Redact so HEADERS logging never leaks raw secrets
            // into logcat / stdout / crash reports.
            sanitizeHeader { name -> isSensitiveHeader(name) }
        }

        defaultRequest {
            contentType(ContentType.Application.Json)
        }
    }

    fun createEpgStreamingClient(
        forceIdentityEncoding: Boolean,
    ): HttpClient = HttpClient(createEpgStreamingEngineFactory(forceIdentityEncoding)) {
        configureEpgStreamingClient()
    }

    private fun isSensitiveHeader(name: String): Boolean =
        name.equals("Authorization", ignoreCase = true) ||
            name.equals("X-Api-Key", ignoreCase = true) ||
            name.equals("Api-Key", ignoreCase = true) ||
            name.equals("X-Plex-Token", ignoreCase = true) ||
            name.equals("Cookie", ignoreCase = true) ||
            name.equals("Set-Cookie", ignoreCase = true)
}

internal fun HttpClientConfig<*>.configureEpgStreamingClient() {
    expectSuccess = false
    // Ktor follows 301/302/303/307/308 and bounds redirect sends through
    // its HttpSend limit. Keep this explicit because XMLTV download links
    // commonly redirect to CDN object storage.
    followRedirects = true

    install(HttpTimeout) {
        requestTimeoutMillis = HttpClientFactory.EPG_REQUEST_TIMEOUT_MS
        connectTimeoutMillis = HttpClientFactory.EPG_CONNECT_TIMEOUT_MS
        socketTimeoutMillis = HttpClientFactory.EPG_SOCKET_TIMEOUT_MS
    }

    install(Logging) {
        level = LogLevel.NONE
    }
}
