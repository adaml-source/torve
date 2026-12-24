package com.torve.android.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.upstream.ParsingLoadable

/**
 * Media3 fetches the first variant before adaptive selection. On a return visit
 * start with the last working rendition to avoid a serial playlist round trip.
 * Only format attributes survive the switch, never a URL, key or live playlist.
 */
@UnstableApi
internal class LiveHlsRenditions {
    companion object {
        fun marginMs(playlist: HlsMediaPlaylist): Long {
            if (playlist.hasEndTag || playlist.partTargetDurationUs != C.TIME_UNSET) return 0L
            return (playlist.targetDurationUs / 1_000L).coerceIn(0L, 4_000L)
        }

        // Audio identity intentionally normalizes URLs. HLS choices also need the exact input.
        fun key(session: String, url: String): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            return session + "|" + android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP)
        }
    }

    private data class Hint(val width: Int, val height: Int, val bitrate: Int, val codecs: String?)

    private data class Visit(val hint: Hint, val marginMs: Long)
    private val recent = linkedMapOf<String, Visit>()

    fun hasVisited(key: String) = key in recent
    fun marginFor(key: String) = recent[key]?.marginMs ?: 0L

    private fun HlsMultivariantPlaylist.Variant.sameGroups(other: HlsMultivariantPlaylist.Variant) =
        audioGroupId == other.audioGroupId && videoGroupId == other.videoGroupId &&
            subtitleGroupId == other.subtitleGroupId && captionGroupId == other.captionGroupId

    private fun Format.hint() = Hint(width, height, bitrate, codecs)
    private fun Format.isVideo() = width > 0 && height > 0 && bitrate > 0 &&
        roleFlags and C.ROLE_FLAG_TRICK_PLAY == 0

    fun remember(key: String, master: HlsMultivariantPlaylist, video: Format, marginMs: Long = 0L) {
        val variant = master.variants.singleOrNull { it.format.id == video.id } ?: return
        val format = variant.format
        if (!format.isVideo() || video.width != format.width || video.height != format.height) return
        if (!variant.sameGroups(master.variants.first()) || master.sessionKeyDrmInitData.isNotEmpty()) return
        recent.remove(key)
        recent[key] = Visit(format.hint(), marginMs)
        if (recent.size > 16) recent.remove(recent.keys.first())
    }

    // Consume on the player thread. A retry or decoder rebuild uses the ordinary parser.
    fun take(key: String): HlsPlaylistParserFactory? {
        val hint = recent.remove(key)?.hint ?: return null
        val delegate = DefaultHlsPlaylistParserFactory()
        val firstParse = java.util.concurrent.atomic.AtomicBoolean(true)
        return object : HlsPlaylistParserFactory by delegate {
            override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> {
                val parser = delegate.createPlaylistParser()
                return ParsingLoadable.Parser { uri, stream ->
                    val fresh = parser.parse(uri, stream)
                    if (firstParse.getAndSet(false) && fresh is HlsMultivariantPlaylist) {
                        fresh.prioritize(hint)
                    } else fresh
                }
            }
        }
    }

    private fun HlsMultivariantPlaylist.prioritize(hint: Hint): HlsMultivariantPlaylist {
        if (variants.size < 2 || sessionKeyDrmInitData.isNotEmpty()) return this
        val first = variants.first()
        val match = variants.singleOrNull {
            it.sameGroups(first) && it.format.isVideo() && it.format.hint() == hint
        } ?: return this
        if (first === match || !first.format.isVideo()) return this
        val ordered = variants.toMutableList().apply { remove(match); add(0, match) }
        return HlsMultivariantPlaylist(
            baseUri, tags, ordered, videos, audios, subtitles, closedCaptions, muxedAudioFormat,
            muxedCaptionFormats, hasIndependentSegments, variableDefinitions, sessionKeyDrmInitData,
        )
    }
}
