package com.torve.data.integrations

import com.torve.domain.model.Genre
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.player.MediaIdentityFactory
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Jellyfin and Emby speak the same item protocol; credentials remain server/user bound. */
internal class RestServerLibrary(client: HttpClient) {
    private val http = client.config {
        followRedirects = false; expectSuccess = false
        install(Logging) { level = LogLevel.NONE }
    }
    private fun ServerLibraryApiConnection.path(path: String) = apiBase + path
    private fun ServerLibraryApiConnection.configure(request: HttpRequestBuilder) {
        requestHeaders().forEach { (key, value) -> request.header(key, value) }
        request.header(HttpHeaders.Accept, ContentType.Application.Json)
    }
    private suspend inline fun <reified T> get(connection: ServerLibraryApiConnection, path: String,
        crossinline configure: HttpRequestBuilder.() -> Unit = {}): T {
        val response = http.get(connection.path(path)) { connection.configure(this); configure() }
        check(response.status.isSuccess()) { "The server could not load this library item." }
        return response.body()
    }

    suspend fun sections(c: ServerLibraryApiConnection): List<ServerLibrarySection> =
        get<RestItems>(c, "/Users/${c.userId.id()}/Views").items.filter {
            it.collectionType in setOf("movies", "tvshows", "boxsets", "mixed", null, "")
        }.map { ServerLibrarySection(it.id, it.name, if (it.collectionType == "tvshows") "show" else "movie") }

    suspend fun filterOptions(c: ServerLibraryApiConnection, parent: String?, type: String): ServerLibraryFilterOptions {
        val values = get<JsonObject>(c, "/Items/Filters") {
            parameter("UserId", c.userId.id())
            parent?.let { parameter("ParentId", it.id()) }
            parameter("IncludeItemTypes", when (type) { "movie" -> "Movie"; "show" -> "Series"; else -> "Movie,Series" })
        }
        return ServerLibraryFilterOptions(values["Years"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.intOrNull }
            .filter { it in 1800..2200 }.distinct().sortedDescending(),
            values["Genres"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                .filter { it.isNotEmpty() && it.length <= 160 && it.none(Char::isISOControl) }
                .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }.map { ServerLibraryGenre(it, it) })
    }

    suspend fun page(c: ServerLibraryApiConnection, parent: String?, children: Boolean, offset: Int,
        query: ServerLibraryQuery): ServerLibraryPage {
        require(offset >= 0)
        val serverSearch = !children && query.personId == null && query.text.isNotBlank()
        val page = get<RestItems>(c, "/Users/${c.userId.id()}/Items") {
            parent?.takeUnless { serverSearch }?.let { parameter("ParentId", it.id()) }
            parameter("StartIndex", offset); parameter("Limit", 60)
            parameter("Recursive", !children || query.text.isNotBlank() || query.personId != null)
            parameter("Fields", "ParentId,Overview,ChildCount,ProviderIds,MediaSources,MediaStreams,UserData")
            parameter("EnableImages", true); parameter("EnableUserData", true)
            parameter("IsMissing", false); parameter("IsPlaceHolder", false)
            query.text.trim().take(200).takeIf { it.isNotEmpty() }?.let { parameter("SearchTerm", it) }
            query.personId?.let { parameter("PersonIds", it.id()) }
            if (!children || query.personId != null) parameter("IncludeItemTypes", when (query.type) {
                "movie" -> "Movie"; "show" -> "Series"; else -> if (query.personId != null || serverSearch) "Movie,Series" else "Movie,Series,BoxSet"
            })
            if (query.watched != "all") parameter("IsPlayed", query.watched == "watched")
            val filters = query.filters.normalized()
            if (filters.fromYear != null || filters.throughYear != null)
                parameter("Years", ((filters.fromYear ?: 1800)..(filters.throughYear ?: 2200)).joinToString(","))
            filters.genre?.let { parameter("Genres", it) }
            parameter("SortBy", when (query.sort) { "added" -> "DateCreated"; "year" -> "ProductionYear"
                "rating" -> "CommunityRating"; else -> if (children) "ParentIndexNumber,IndexNumber,SortName" else "SortName" })
            parameter("SortOrder", if (query.sort in setOf("title_desc", "added", "year", "rating")) "Descending" else "Ascending")
        }
        val entries = page.items.filter { it.valid() }.map { it.entry(c) }
        val end = offset + page.items.size
        return ServerLibraryPage(entries, end.takeIf { page.items.isNotEmpty() && (page.total?.let { end < it } ?: (page.items.size == 60)) }, page.total)
    }

    private suspend fun item(c: ServerLibraryApiConnection, id: String): RestItem =
        get<RestItem>(c, "/Users/${c.userId.id()}/Items/${id.id()}") {
            parameter("Fields", "ParentId,Overview,ProviderIds,Genres,People,MediaSources,MediaStreams,UserData,Taglines")
        }.also { check(it.id == id && it.valid()) { "This title is no longer available on this server." } }

    suspend fun detail(c: ServerLibraryApiConnection, id: String): ServerLibraryDetail {
        val item = item(c, id)
        val source = item.sources.firstOrNull()
        val streams = source?.streams?.takeIf { it.isNotEmpty() } ?: item.streams
        val audio = streams.tracks("Audio", source?.defaultAudio)
        val subtitles = streams.tracks("Subtitle", source?.defaultSubtitle)
        return ServerLibraryDetail(item.entry(c), item.overview.orEmpty(), item.taglines.firstOrNull().orEmpty(),
            item.ticks?.div(10_000), item.certification.orEmpty(), item.rating?.takeIf { it in 0.0..10.0 }, null,
            item.genres, item.people.filter { it.type == "Director" }.map { it.name },
            item.people.filter { it.type in setOf("Actor", "GuestStar") }.map {
                ServerLibraryPerson(it.name, it.role.orEmpty(), it.id?.let { id -> c.image(id, "Primary", it.imageTag) }, it.id)
            }, streams.videoDescription(), audio.map { it.title }, subtitles.map { it.title },
            audio, subtitles, item.tags["Logo"]?.let { c.image(id, "Logo", it) }, item.media(c),
            userRating = null, watched = item.userData?.played == true,
            trailers = item.trailers.mapNotNull { trailer -> trailer.url.youtubeKey()?.let {
                ServerLibraryTrailer("youtube:$it", trailer.name ?: "Watch trailer", null, it)
            } }, supportsServerRating = false, versions = item.sources.mapNotNull { version ->
                if (version.id.isBlank()) return@mapNotNull null
                val versionStreams = version.streams.takeIf { it.isNotEmpty() } ?: item.streams
                val label = listOfNotNull(versionStreams.videoDescription(), version.name?.takeIf { it.isNotBlank() })
                    .joinToString(" · ").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                ServerLibraryVersion(version.id, label, versionStreams.tracks("Audio", version.defaultAudio),
                    versionStreams.tracks("Subtitle", version.defaultSubtitle))
            }.distinctBy { it.id })
    }

    suspend fun extras(c: ServerLibraryApiConnection, id: String): List<ServerLibraryTrailer> {
        val path = if (c.provider == "emby") "/Users/${c.userId.id()}/Items/${id.id()}/LocalTrailers" else "/Items/${id.id()}/LocalTrailers"
        return get<List<RestItem>>(c, path) { parameter("UserId", c.userId) }.filter { it.valid() }.map {
            ServerLibraryTrailer(it.id, it.name, it.entry(c).backdrop ?: it.entry(c).poster)
        }
    }
    suspend fun related(c: ServerLibraryApiConnection, id: String): List<ServerLibraryShelf> {
        val result = get<RestItems>(c, "/Items/${id.id()}/Similar") {
            parameter("UserId", c.userId); parameter("Limit", 12); parameter("Fields", "ProviderIds,MediaSources,MediaStreams")
        }.items.filter { it.valid() }.map { it.entry(c) }
        return listOf(ServerLibraryShelf("Related titles", result)).filter { it.entries.isNotEmpty() }
    }

    suspend fun watched(c: ServerLibraryApiConnection, id: String, value: Boolean) {
        val url = c.path("/Users/${c.userId.id()}/PlayedItems/${id.id()}")
        val result = if (value) http.post(url) { c.configure(this) } else http.delete(url) { c.configure(this) }
        check(result.status.isSuccess()) { "Couldn’t save the watched state to this server." }
    }

    suspend fun download(c: ServerLibraryApiConnection, connection: ServerLibraryConnection, id: String): ServerLibraryPlayback {
        val item = item(c, id)
        check(item.valid() && item.type in setOf("Movie", "Episode", "Video")) { "This file is unavailable for download." }
        check(item.canDownload != false) { "This server does not allow downloading this title." }
        return ServerLibraryPlayback(connection, c.path("/Items/${id.id()}/Download"), item.name, c.requestHeaders())
    }

    suspend fun playback(c: ServerLibraryApiConnection, connection: ServerLibraryConnection, id: String,
        audioId: String?, subtitleId: String?, versionId: String? = null): ServerLibraryPlayback {
        val item = item(c, id)
        check(item.type in setOf("Movie", "Episode", "Video", "Trailer")) { "Open the seasons or episodes to play this title." }
        val original = if (versionId == null) item.sources.firstOrNull() else
            item.sources.firstOrNull { it.id == versionId }
                ?: error("The video version changed. Reopen the title and choose its tracks again.")
        val streams = original?.streams?.takeIf { it.isNotEmpty() } ?: item.streams
        val audio = audioId?.let { value -> streams.tracks("Audio", null).firstOrNull { it.id == value }
            ?: error("The selected audio track is no longer available.") }
        val subtitle = subtitleId?.takeUnless { it == "off" }?.let { value -> streams.tracks("Subtitle", null).firstOrNull { it.id == value }
            ?: error("The selected subtitle track is no longer available.") }
        val burn = subtitle != null && subtitle.playbackIndex == null
        val body = buildJsonObject {
            put("UserId", c.userId); put("IsPlayback", true); put("StartTimeTicks", 0)
            put("EnableDirectPlay", !burn); put("EnableDirectStream", !burn); put("EnableTranscoding", true)
            original?.id?.takeIf { it.isNotBlank() }?.let { put("MediaSourceId", it) }
            audio?.let { put("AudioStreamIndex", it.id.toInt()) }
            subtitleId?.let { put("SubtitleStreamIndex", subtitle?.id?.toInt() ?: -1) }
            putJsonObject("DeviceProfile") {
                put("Name", "Torve"); put("MaxStreamingBitrate", 120_000_000)
                putJsonArray("DirectPlayProfiles") { add(buildJsonObject {
                    put("Container", "mkv,mp4,m4v,mov,webm,ts,m2ts,avi"); put("Type", "Video")
                }) }
                putJsonArray("TranscodingProfiles") { add(buildJsonObject {
                    put("Container", "ts"); put("Type", "Video"); put("Protocol", "hls")
                    put("VideoCodec", "h264"); put("AudioCodec", "aac"); put("Context", "Streaming")
                }) }
                putJsonArray("SubtitleProfiles") { listOf("srt", "ass", "ssa", "subrip", "pgssub", "dvdsub", "vtt").forEach { format ->
                    add(buildJsonObject { put("Format", format); put("Method", "Encode") })
                } }
            }
        }
        val response = http.post(c.path("/Items/${id.id()}/PlaybackInfo")) {
            c.configure(this); contentType(ContentType.Application.Json); setBody(body)
            parameter("UserId", c.userId)
            versionId?.let { parameter("MediaSourceId", it) }
            audio?.let { parameter("AudioStreamIndex", it.id) }
            subtitleId?.let { parameter("SubtitleStreamIndex", subtitle?.id ?: "-1") }
        }
        check(response.status.isSuccess()) { "The server could not prepare this video." }
        val info = response.body<RestPlaybackInfo>()
        val version = info.sources.firstOrNull { original?.id.isNullOrBlank() || it.id == original?.id }
            ?: error("The video version changed. Reopen the title and choose its tracks again.")
        if (version.direct && !burn) {
            val url = URLBuilder(c.path("/Videos/${id.id()}/stream")).apply {
                parameters.append("Static", "true"); parameters.append("MediaSourceId", version.id)
                info.session?.let { parameters.append("PlaySessionId", it) }
            }.buildString()
            return ServerLibraryPlayback(connection, url, item.name, c.requestHeaders(), audio?.playbackIndex,
                subtitle?.playbackIndex, subtitleId?.let { it != "off" })
        }
        val transcode = version.transcodingUrl ?: error("This server did not provide a compatible stream for the selected tracks.")
        val base = Url(c.apiBase)
        val absolute = when {
            transcode.startsWith("/") -> "${base.protocol.name}://${base.hostWithPort}$transcode"
            transcode.startsWith("http://") || transcode.startsWith("https://") -> transcode
            else -> c.apiBase + "/" + transcode
        }
        val target = Url(absolute)
        check(target.protocol == base.protocol && target.host == base.host && target.port == base.port &&
            target.user == null && target.password == null &&
            (target.encodedPath.startsWith(base.encodedPath.trimEnd('/') + "/Videos/", ignoreCase = true) || target.encodedPath.startsWith("/Videos/", ignoreCase = true))) {
            "The server returned an invalid playback location."
        }
        val url = URLBuilder(target).apply {
            parameters.names().filter { it.lowercase() in setOf("api_key", "x-emby-token", "accesstoken") }.forEach { parameters.remove(it) }
            audio?.let { parameters["AudioStreamIndex"] = it.id }
            subtitleId?.let { parameters["SubtitleStreamIndex"] = subtitle?.id ?: "-1"; parameters["SubtitleMethod"] = "Encode" }
        }.buildString()
        return ServerLibraryPlayback(connection, url, item.name, c.requestHeaders(), if (audio != null) 0 else null,
            null, if (subtitleId != null) false else null)
    }
}

private fun String.id(): String = also { require(isNotEmpty() && all { it.isLetterOrDigit() || it in "-_" }) { "Invalid library item." } }
private fun String.youtubeKey(): String? = runCatching {
    val url = Url(this)
    if (url.protocol.name != "https") return null
    val key = when (url.host.lowercase()) {
        "youtube.com", "www.youtube.com", "m.youtube.com" -> url.parameters["v"] ?: url.encodedPath.removePrefix("/embed/")
        "youtu.be", "www.youtu.be" -> url.encodedPath.removePrefix("/")
        else -> return null
    }
    key.takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) }
}.getOrNull()

private fun ServerLibraryApiConnection.image(item: String, type: String, tag: String?, landscape: Boolean = false): ServerLibraryArtwork =
    ServerLibraryArtwork(URLBuilder("$apiBase/Items/${item.id()}/Images/$type").apply {
        parameters.append("maxWidth", if (type == "Primary" && !landscape) "400" else "1280")
        parameters.append("quality", "90"); tag?.takeIf { it.isNotBlank() }?.let { parameters.append("tag", it) }
    }.buildString(), requestHeaders())

@Serializable private data class RestItems(@SerialName("Items") val items: List<RestItem> = emptyList(), @SerialName("TotalRecordCount") val total: Int? = null)
@Serializable private data class RestItem(
    @SerialName("Id") val id: String, @SerialName("Name") val name: String = "", @SerialName("Type") val type: String = "",
    @SerialName("CollectionType") val collectionType: String? = null, @SerialName("ProductionYear") val year: Int? = null,
    @SerialName("Overview") val overview: String? = null, @SerialName("Taglines") val taglines: List<String> = emptyList(),
    @SerialName("OfficialRating") val certification: String? = null, @SerialName("RunTimeTicks") val ticks: Long? = null,
    @SerialName("ImageTags") val tags: Map<String, String> = emptyMap(), @SerialName("PrimaryImageTag") val primaryTag: String? = null,
    @SerialName("BackdropImageTags") val backdrops: List<String> = emptyList(), @SerialName("ParentBackdropItemId") val parentBackdrop: String? = null,
    @SerialName("ParentBackdropImageTags") val parentBackdrops: List<String> = emptyList(),
    @SerialName("ProviderIds") val providers: Map<String, String> = emptyMap(), @SerialName("Genres") val genres: List<String> = emptyList(),
    @SerialName("People") val people: List<RestPerson> = emptyList(), @SerialName("CommunityRating") val rating: Double? = null,
    @SerialName("MediaSources") val sources: List<RestMediaSource> = emptyList(), @SerialName("MediaStreams") val streams: List<RestStream> = emptyList(),
    @SerialName("UserData") val userData: RestUserData? = null, @SerialName("RemoteTrailers") val trailers: List<RestTrailer> = emptyList(),
    @SerialName("IndexNumber") val index: Int? = null, @SerialName("IsMissing") val missing: Boolean = false,
    @SerialName("ChildCount") val childCount: Int? = null, @SerialName("SeasonCount") val seasonCount: Int? = null,
    @SerialName("PremiereDate") val premiereDate: String? = null,
    @SerialName("ParentId") val parentId: String? = null, @SerialName("SeriesId") val seriesId: String? = null,
    @SerialName("SeriesName") val seriesName: String? = null, @SerialName("SeasonId") val seasonId: String? = null,
    @SerialName("SeasonName") val seasonName: String? = null, @SerialName("ParentIndexNumber") val parentIndex: Int? = null,
    @SerialName("IsPlaceHolder") val placeholder: Boolean = false,
    @SerialName("CanDownload") val canDownload: Boolean? = null,
    @SerialName("Size") val size: Long? = null,
) {
    fun valid() = !missing && !placeholder && name.isNotBlank() && id.isNotBlank()
    fun quality(): String? = (sources.firstOrNull()?.streams?.takeIf { it.isNotEmpty() } ?: streams)
        .firstOrNull { it.type == "Video" }?.quality()
    fun entry(c: ServerLibraryApiConnection) = ServerLibraryEntry(id, name, when (type) {
        "Movie", "Video", "Trailer" -> "movie"; "Series" -> "show"; "Season" -> "season"; "Episode" -> "episode"; else -> "folder"
    }, year, (tags["Primary"] ?: primaryTag)?.let { c.image(id, "Primary", it, landscape = type == "Episode") },
        backdrops.firstOrNull()?.let { c.image(id, "Backdrop/0", it) }
            ?: parentBackdrops.firstOrNull()?.let { c.image(parentBackdrop ?: id, "Backdrop/0", it) }, quality(), index, userData?.played == true,
        if (type == "Series") seasonCount ?: childCount else childCount, overview.orEmpty(), premiereDate?.take(10),
        parentId = if (type == "Season") seriesId ?: parentId else seasonId ?: parentId,
        parentTitle = if (type == "Season") seriesName else seasonName,
        showId = seriesId ?: parentId?.takeIf { type == "Season" }, showTitle = seriesName,
        seasonNumber = if (type == "Season") index else parentIndex,
        presentation = ServerLibraryPresentation(media(c), certification.orEmpty(), rating?.takeIf { it in 0.0..10.0 },
            audioLanguages = (sources.firstOrNull()?.streams?.takeIf { it.isNotEmpty() } ?: streams)
                .filter { it.type == "Audio" }.mapNotNull { it.language?.let(com.torve.data.addon.SourceLanguages::normalize) }.distinct()),
        fileSizeBytes = sources.firstOrNull()?.size?.takeIf { it > 0 } ?: size?.takeIf { it > 0 })
    fun media(c: ServerLibraryApiConnection): MediaItem {
        val ids = if (type in setOf("Movie", "Series")) providers.mapKeys { it.key.lowercase() } else emptyMap()
        val tmdb = ids["tmdb"]?.toIntOrNull()?.takeIf { it > 0 }
        val imdb = ids["imdb"]?.takeIf { Regex("tt[0-9]+").matches(it) }
        val source = "${c.provider}:${MediaIdentityFactory.stableHash(c.serverUrl)}"
        return MediaItem(tmdb?.toString() ?: imdb ?: "$source:$id", tmdbId = tmdb, imdbId = imdb,
            type = if (type == "Movie") MediaType.MOVIE else MediaType.SERIES,
            title = name, year = year, overview = overview, tagline = taglines.firstOrNull(), runtime = ticks?.div(600_000_000)?.toInt(),
            genres = genres.mapIndexed { index, genre -> Genre(-index - 1, genre) }, metadataSourceKey = source)
    }
}
@Serializable private data class RestPerson(@SerialName("Id") val id: String? = null, @SerialName("Name") val name: String,
    @SerialName("Role") val role: String? = null, @SerialName("Type") val type: String = "Actor", @SerialName("PrimaryImageTag") val imageTag: String? = null)
@Serializable private data class RestUserData(@SerialName("Played") val played: Boolean = false)
@Serializable private data class RestTrailer(@SerialName("Url") val url: String, @SerialName("Name") val name: String? = null)
@Serializable private data class RestPlaybackInfo(@SerialName("MediaSources") val sources: List<RestMediaSource> = emptyList(), @SerialName("PlaySessionId") val session: String? = null)
@Serializable private data class RestMediaSource(@SerialName("Id") val id: String = "", @SerialName("SupportsDirectPlay") val direct: Boolean = false,
    @SerialName("Name") val name: String? = null,
    @SerialName("Size") val size: Long? = null,
    @SerialName("TranscodingUrl") val transcodingUrl: String? = null, @SerialName("DefaultAudioStreamIndex") val defaultAudio: Int? = null,
    @SerialName("DefaultSubtitleStreamIndex") val defaultSubtitle: Int? = null, @SerialName("MediaStreams") val streams: List<RestStream> = emptyList())
@Serializable private data class RestStream(@SerialName("Index") val index: Int, @SerialName("Type") val type: String,
    @SerialName("DisplayTitle") val title: String? = null, @SerialName("Language") val language: String? = null,
    @SerialName("Codec") val codec: String? = null, @SerialName("Channels") val channels: Int? = null,
    @SerialName("IsExternal") val external: Boolean = false, @SerialName("Width") val width: Int? = null,
    @SerialName("Height") val height: Int? = null, @SerialName("VideoRangeType") val range: String? = null,
    @SerialName("Profile") val profile: String? = null)
private fun RestStream.quality(): String? = when {
    (width ?: 0) >= 3000 || (height ?: 0) >= 2000 -> "4K"
    (height ?: 0) >= 900 || (width ?: 0) >= 1700 -> "1080p"
    (height ?: 0) >= 650 || (width ?: 0) >= 1200 -> "720p"
    (width ?: 0) > 0 -> "SD"
    else -> null
}
private fun List<RestStream>.videoDescription(): String? = firstOrNull { it.type == "Video" }?.let { video ->
    listOfNotNull(video.quality(), video.range?.takeUnless { it.equals("SDR", true) }, video.codec?.uppercase(), video.profile)
        .joinToString(" · ").takeIf { it.isNotEmpty() }
}
private fun List<RestStream>.tracks(type: String, selected: Int?): List<ServerLibraryTrack> {
    var embedded = 0
    return filter { it.type == type }.map { stream ->
        val index = if (stream.external) null else embedded++
        ServerLibraryTrack(stream.index.toString(), stream.title?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(stream.language, stream.codec?.uppercase(), stream.channels?.let { "$it ch" }).joinToString(" · ").ifBlank { "Track ${embedded.coerceAtLeast(1)}" },
            stream.language, index, stream.index == selected || selected == null && type == "Audio" && index == 0)
    }
}
