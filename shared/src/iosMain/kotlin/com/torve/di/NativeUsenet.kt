package com.torve.di

import com.torve.data.auth.UserIdProvider
import com.torve.data.usenet.*
import com.torve.domain.model.ResolvedStream
import com.torve.domain.nzb.BackendNzbResolver
import com.torve.presentation.session.AccountSessionCoordinator
import kotlinx.coroutines.*
import kotlin.coroutines.resume

/** The Apple player reads only the NZB selected on this device. The indexer never sees news credentials. */
interface AppleNewsPlayer {
    fun start(request: NewsPlaybackRequest)
}

class NewsPlaybackRequest internal constructor(
    val server: NewsServerSettings,
    val nzbUrl: String,
    val owner: String,
    val season: Int,
    val episode: Int,
    private val callback: CancellableContinuation<String>,
) {
    val active: Boolean get() = callback.isActive
    fun finish(result: String) {
        if (callback.isActive) callback.resume(result)
    }
}

object AppleNewsPlayback {
    var player: AppleNewsPlayer? = null

    internal suspend fun open(config: UsenetSourceConfiguration, reference: ConfiguredNzbSource,
        url: String, repository: UsenetRepository, checkOwner: () -> Unit): ResolvedStream {
        val server = config.newsServer
        val response = if (server == null) "unconfigured" else withContext(Dispatchers.Main) {
            checkOwner()
            val device = player ?: throw NewsPlaybackException("News server playback is unavailable.")
            suspendCancellableCoroutine { continuation ->
                device.start(NewsPlaybackRequest(server, url, reference.owner, reference.season ?: -1,
                    reference.episode ?: -1, continuation))
            }
        }
        checkOwner()
        when {
            response.startsWith("http://127.0.0.1:") -> return ResolvedStream(response, null)
            response == "login" -> throw NewsPlaybackException("Check the news server username and password in Usenet & NZB indexers.")
            response == "missing" -> throw NewsPlaybackException("The news server is missing part of this release. Choose another source.")
            response == "nzb" -> throw NewsPlaybackException("The indexer did not return a readable NZB. Check the indexer key or try another release.")
            response == "connection" -> throw NewsPlaybackException("Could not connect to the news server. Check the host, port and SSL setting.")
            response != "archive" && response != "unconfigured" ->
                throw NewsPlaybackException("Could not open this Usenet video. Try another release.")
        }
        // Only an explicitly connected NzbDAV server can prepare archived releases.
        val dav = try { repository.getNzbdavStatus() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        checkOwner()
        if (dav?.configured != true || dav.isEnabled == false) {
            throw NewsPlaybackException(if (response == "archive")
                "This release needs unpacking. Choose an unpacked video or connect NzbDAV."
                else "Set up a news server or connect NzbDAV in Usenet & NZB indexers to play this release.")
        }
        val playable = BackendNzbResolver(repository).resolve(url) { checkOwner() }.getOrThrow()
        checkOwner()
        return ResolvedStream(playable.streamUrl, null)
    }
}

internal actual fun org.koin.core.module.Module.registerNativeUsenet() {
    single { AccountUsenetSourceSettings(session = { get<AccountSessionCoordinator>() }, api = get(), ids = get()) }
    single<NativeUsenetSources> {
        val settings = get<AccountUsenetSourceSettings>()
        val ids = get<UserIdProvider>()
        val repository = get<UsenetRepository>()
        IndexedUsenetSources(newznab = get(), readSettings = { settings.read(includeDisabled = true) },
            playbackSettings = { settings.read(forNewsPlayback = true) },
            currentOwner = { ids.currentDataUserId() }, showDisabledHint = true,
            playback = { config, reference, url, checkOwner ->
                AppleNewsPlayback.open(config, reference, url, repository, checkOwner)
            })
    }
}
