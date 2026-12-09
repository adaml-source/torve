package com.torve.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SavedEpgSource(val id: String, val name: String, val url: String)

@Serializable
data class PlaylistGuideSelection(
    @SerialName("use_default") val useDefault: Boolean = true,
    @SerialName("source_ids") val sourceIds: List<String> = emptyList(),
)

@Serializable
data class SavedPlaylistGuides(
    val sources: List<SavedEpgSource> = emptyList(),
    val playlists: Map<String, PlaylistGuideSelection> = emptyMap(),
) {
    fun sourceUrls(playlistId: String, defaultUrl: String?): List<String> {
        val selection = playlists[playlistId] ?: PlaylistGuideSelection()
        val byId = sources.associateBy { it.id }
        return (listOfNotNull(defaultUrl.takeIf { selection.useDefault }) +
            selection.sourceIds.mapNotNull { byId[it]?.url })
            .map(String::trim).filter(String::isNotEmpty).distinct()
    }

    fun changedPlaylists(previous: SavedPlaylistGuides): Set<String> =
        (playlists.keys + previous.playlists.keys).filterTo(mutableSetOf()) { id ->
            val currentSelection = playlists[id] ?: PlaylistGuideSelection()
            val previousSelection = previous.playlists[id] ?: PlaylistGuideSelection()
            currentSelection.useDefault != previousSelection.useDefault ||
                sourceUrls(id, null) != previous.sourceUrls(id, null)
        }
}
