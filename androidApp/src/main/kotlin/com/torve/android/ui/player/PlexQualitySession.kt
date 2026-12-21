package com.torve.android.ui.player

import android.content.Context
import androidx.compose.runtime.*
import com.torve.android.files.ServerInitialTracks
import com.torve.android.player.PlexQualityPolicy
import com.torve.android.player.PlexTier
import com.torve.android.player.indexForLanguage
import com.torve.android.player.plexSameOrigin
import com.torve.data.integrations.PlexPlaybackQuality
import com.torve.data.integrations.PlexQualityOption
import com.torve.domain.player.TrackDescription
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

internal object PlexAutoReduction {
    private fun prefs(context: Context) = context.getSharedPreferences("plex_quality", Context.MODE_PRIVATE)
    fun read(context: Context, owner: String) = owner.isNotBlank() && prefs(context).getBoolean(owner, true)
    fun write(context: Context, owner: String, enabled: Boolean) {
        if (owner.isNotBlank()) prefs(context).edit().putBoolean(owner, enabled).apply()
    }
}

// Intentionally not serializable or a data class. URLs and headers live only in this player.
internal class PlexInput(val url: String, val headers: Map<String, String>, val tracks: ServerInitialTracks?,
    val height: Int, val locked: Boolean)

internal class PlexQualitySession(
    val plan: PlexPlaybackQuality,
    val owner: String,
    val original: PlexInput,
    enabled: Boolean,
) {
    val policy = PlexQualityPolicy(plan.initialHeight, plan.options.map { PlexTier(it.height, it.transcoded) })
    var active by mutableStateOf(original)
        private set
    var pending by mutableStateOf<Int?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var autoReduce by mutableStateOf(enabled)
    var visible by mutableStateOf(false)
    private var previous by mutableStateOf<PlexInput?>(null)
    var stalled = false
    var lastVideoPosition: Long? = null
    private var previousPosition = 0L
    private var audioLanguage: String? = null
    private var subtitleLanguage: String? = null
    private var subtitlesOff = false
    val current get() = plan.options.first { it.height == active.height }
    val label get() = if (active.locked) current.display else "Automatic · ${current.display}"
    val switching get() = previous != null

    /** Preserve choices when an intermediate conversion has only one audio language. */
    fun capture(audio: List<TrackDescription>, subs: List<TrackDescription>) {
        val choice = active.tracks
        if (!current.transcoded) {
            if (audioLanguage == null || current.audio.indexForLanguage(audioLanguage) != null) {
                audioLanguage = audio.firstOrNull { it.isSelected }?.language
                    ?: current.audio.firstOrNull { it.playbackIndex == choice?.audioIndex }?.language ?: audioLanguage
            }
            if (subtitleLanguage == null || current.subtitles.indexForLanguage(subtitleLanguage) != null) {
                val selected = subs.firstOrNull { it.isSelected }
                subtitlesOff = if (subs.isEmpty()) choice?.subtitlesEnabled != true else selected == null
                subtitleLanguage = if (subtitlesOff) null else selected?.language
                    ?: current.subtitles.firstOrNull { it.playbackIndex == choice?.subtitleIndex }?.language
            }
        }
    }

    /** Keep the working stream until the selected file or HLS manifest is accepted. */
    suspend fun prepare(height: Int, locked: Boolean, automaticStep: Boolean,
        stillValid: () -> Boolean): PlexInput? {
        if (pending != null || switching) return null
        val option = plan.options.firstOrNull { it.height == height } ?: return null
        notice = null
        if (height == active.height) {
            policy.selected(height, locked)
            active = PlexInput(active.url, active.headers, active.tracks, height, locked)
            return null
        }
        pending = height
        try {
            val request = option.request(audioLanguage, subtitleLanguage, subtitlesOff)
            val first = height == original.height
            val url = if (first) original.url else request.url
            val headers = if (first) original.headers else request.headers
            val input = PlexInput(url, headers, if (option.transcoded) ServerInitialTracks(0, null, false)
                else ServerInitialTracks(option.audio.indexForLanguage(audioLanguage),
                    option.subtitles.indexForLanguage(subtitleLanguage),
                    if (subtitlesOff) false else subtitleLanguage?.let { true }), height, locked)
            val ready = withContext(Dispatchers.IO) { probe(original.url, input, option.transcoded) }
            if (!stillValid()) return null
            if (!ready) {
                policy.rejected(height)
                notice = "Plex couldn’t open ${option.display}. Your current version is still selected."
                return null
            }
            previous = active
            active = input
            policy.selected(height, locked, automaticStep)
            if (automaticStep) notice = "Reduced to ${option.display} after buffering."
            return input
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            pending = null
        }
    }

    fun startedAt(position: Long) { previousPosition = position }
    fun confirmed() { previous = null }

    fun rollback(): Pair<PlexInput, Long>? {
        val restore = previous ?: return null
        previous = null
        val failed = current
        active = restore
        policy.selected(restore.height, restore.locked, automaticStep = true)
        policy.rejected(failed.height)
        notice = "Plex couldn’t play ${failed.display}. Returned to ${current.display}."
        return restore to previousPosition
    }
}

internal val PlexQualityOption.display: String get() = PlexTier(height, transcoded).label

// Probe on the authenticated origin only. Never send Plex credentials through a redirect.
private fun probe(origin: String, input: PlexInput, hls: Boolean): Boolean {
    if (!plexSameOrigin(origin, input.url)) return false
    return runCatching {
        val connection = URL(input.url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 5_000
            connection.readTimeout = if (hls) 12_000 else 5_000
            input.headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            if (!hls) connection.setRequestProperty("Range", "bytes=0-31")
            if (connection.responseCode !in 200..299) return false
            val type = connection.contentType.orEmpty().lowercase()
            if ("html" in type || "json" in type || "xml" in type) return false
            connection.inputStream.use { stream ->
                if (!hls) stream.read() >= 0
                else "#EXTM3U".all { stream.read() == it.code }
            }
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(false)
}
