package com.torve.domain.model

import com.torve.data.addon.ParsedStream
import com.torve.data.addon.isTorrentOrDebridStream
import com.torve.data.addon.parseStreamSizeBytes
import kotlinx.serialization.Serializable

/** Soft resolution targets, hard file bounds for automatic playback only. Zero means no override. */
@Serializable
data class WatchNowQuality(
    val preferred: Int = 0,
    val torrent: Int = 0,
    val minMb: Int = 0,
    val maxMb: Int = 0,
) {
    val valid: Boolean get() = preferred in heights && torrent in heights &&
        minMb in 0..1048576 && maxMb in 0..1048576 && (maxMb == 0 || minMb <= maxMb)

    fun encoded() = listOf(preferred, torrent, minMb, maxMb).joinToString(",")

    /** Prefer the requested tier, then the closest smaller one. Preserve server order for ties. */
    fun rank(description: String?, target: Int = preferred): Int {
        if (target == 0) return 0
        val match = resolution.find(description.orEmpty())?.value?.uppercase() ?: return 10000
        val height = when (match) {
            "4K", "UHD", "3840", "2160" -> 2160
            "FHD", "1920", "1080" -> 1080
            "1280", "720" -> 720
            else -> 480
        }
        return if (height <= target) target - height else 3000 + height - target
    }

    fun targetFor(stream: ParsedStream): Int =
        if (torrent > 0 && stream.isTorrentOrDebridStream()) torrent else preferred

    fun priority(stream: ParsedStream) = rank(stream.quality, targetFor(stream))

    fun withinSizeRange(stream: ParsedStream): Boolean {
        if ((minMb == 0 && maxMb == 0) || !stream.isTorrentOrDebridStream()) return true
        val bytes = parseStreamSizeBytes(stream.size?.replace(',', '.'))?.takeIf { it > 0 } ?: return false
        return bytes >= minMb * 1048576L && (maxMb == 0 || bytes <= maxMb * 1048576L)
    }

    companion object {
        private val heights = setOf(0, 720, 1080, 2160)
        private val resolution = Regex("""(?i)(?<![a-z0-9])(?:4k|uhd|fhd|3840|2160|1920|1080|1280|720|480)(?![0-9])""")
        fun decode(text: String?): WatchNowQuality {
            val values = text?.split(',')?.map { it.toIntOrNull() ?: return WatchNowQuality() }
            if (values?.size != 4) return WatchNowQuality()
            return WatchNowQuality(values[0], values[1], values[2], values[3]).takeIf { it.valid } ?: WatchNowQuality()
        }
    }
}
