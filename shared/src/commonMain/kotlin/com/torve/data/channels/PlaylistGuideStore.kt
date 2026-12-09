package com.torve.data.channels

import com.torve.data.account.AccountSettingsApi
import com.torve.data.account.RemotePlaylistDto
import com.torve.data.auth.AuthClient
import com.torve.data.auth.UserIdProvider
import com.torve.domain.model.PlaylistGuideSelection
import com.torve.domain.model.SavedPlaylistGuides
import com.torve.domain.security.SecureStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class PlaylistGuideStore(
    private val api: AccountSettingsApi,
    private val auth: AuthClient,
    private val users: UserIdProvider,
    private val storage: SecureStorage,
) {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun snapshot(): SavedPlaylistGuides = lock.withLock {
        users.currentUserIdOrNull()?.let { read(it) } ?: SavedPlaylistGuides()
    }

    suspend fun sync(
        owner: String, token: String, loadPlaylists: suspend () -> List<RemotePlaylistDto>,
    ): Pair<List<RemotePlaylistDto>, Set<String>> = lock.withLock {
        requireOwner(owner)
        val remotePlaylists = loadPlaylists()
        val sources = try {
            api.getEpgSources(token)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Older servers and offline guide errors must not block playlist restore.
            requireOwner(owner)
            return@withLock remotePlaylists to emptySet()
        }
        val assignments = remotePlaylists.mapNotNull { playlist ->
            val id = playlist.playlistId.ifBlank { playlist.id }
            playlist.guide?.takeIf { id.isNotBlank() }?.let { id to it }
        }.toMap()
        val next = SavedPlaylistGuides(sources, assignments)
        remotePlaylists to write(owner, next, read(owner))
    }

    suspend fun saveSource(id: String?, name: String, url: String): Set<String> = update { token, current ->
        val source = api.saveEpgSource(token, id, name.trim(), url.trim())
        val sources = (current.sources.filterNot { it.id == source.id } + source).sortedBy { it.name.lowercase() }
        current.copy(sources = sources)
    }

    suspend fun removeSource(id: String): Set<String> = update { token, current ->
        api.removeEpgSource(token, id)
        current.copy(
            sources = current.sources.filterNot { it.id == id },
            playlists = current.playlists.mapValues { (_, guide) -> guide.copy(sourceIds = guide.sourceIds - id) },
        )
    }

    suspend fun saveGuide(playlistId: String, guide: PlaylistGuideSelection): Set<String> = update { token, current ->
        val saved = api.savePlaylistGuide(token, playlistId, guide)
        current.copy(playlists = current.playlists + (playlistId to saved))
    }

    private suspend fun update(
        change: suspend (String, SavedPlaylistGuides) -> SavedPlaylistGuides,
    ): Set<String> = lock.withLock {
        val owner = users.currentUserIdOrNull() ?: error("Sign in to manage saved EPG sources.")
        val token = auth.getValidAccessTokenForUser(owner) ?: error("Sign in to manage saved EPG sources.")
        requireOwner(owner)
        val previous = read(owner)
        write(owner, change(token, previous), previous)
    }

    private suspend fun read(owner: String): SavedPlaylistGuides {
        val value = storage.getString("playlist-guides:$owner") ?: return SavedPlaylistGuides()
        return try {
            json.decodeFromString<SavedPlaylistGuides>(value)
        } catch (_: IllegalArgumentException) {
            SavedPlaylistGuides()
        }
    }

    private suspend fun write(
        owner: String, value: SavedPlaylistGuides, previous: SavedPlaylistGuides,
    ): Set<String> {
        requireOwner(owner)
        if (value != previous) storage.putString("playlist-guides:$owner", json.encodeToString(value))
        requireOwner(owner)
        return value.changedPlaylists(previous)
    }

    private fun requireOwner(expected: String) {
        if (expected != users.currentUserIdOrNull()) throw CancellationException("The active account changed")
    }
}
