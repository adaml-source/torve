package com.torve.android.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.torve.android.ui.community.parityLabel
import com.torve.android.ui.watchlist.ServerLibraryChoiceDialog
import com.torve.android.ui.watchlist.ServerLibraryDetailInfo
import com.torve.data.integrations.PlexMediaPlayback
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchNowQuality

internal data class PlexPlaybackTarget(val itemId: String, val season: Int?, val episode: Int?)

internal fun MediaItem.plexPlaybackTarget(season: Int?, episode: Int?): PlexPlaybackTarget? =
    when (type) {
        MediaType.MOVIE -> PlexPlaybackTarget(id, null, null)
        MediaType.SERIES -> if (season != null && episode != null) PlexPlaybackTarget(id, season, episode) else null
    }

internal data class PlexPlaybackChoice(val source: PlexMediaPlayback, val audioId: String?, val subtitleId: String?)

@Stable
internal class PlexPlaybackSelection(
    private val target: PlexPlaybackTarget?,
    private val quality: WatchNowQuality = WatchNowQuality(),
) {
    var sources by mutableStateOf<List<PlexMediaPlayback>>(emptyList())
        private set
    private var chosenUrl by mutableStateOf<String?>(null)
    var audioId by mutableStateOf<String?>(null)
    var subtitleId by mutableStateOf<String?>(null)

    val source: PlexMediaPlayback? get() = sources.firstOrNull { it.url == chosenUrl } ?: sources.firstOrNull()
    val hasSelectableControls: Boolean get() = selectableControls().isNotEmpty()

    fun chooseVersion(source: PlexMediaPlayback?) {
        if (source?.url != this.source?.url || source == null) {
            audioId = null
            subtitleId = null
        }
        chosenUrl = source?.url
    }

    fun matches(candidate: PlexPlaybackTarget?): Boolean = target != null && target == candidate

    fun updateSources(candidate: PlexPlaybackTarget?, routes: List<PlexMediaPlayback>) {
        if (matches(candidate) && sources.isEmpty()) {
            // Mirror Watch Now's stable ranking without turning the suggestion into a manual choice.
            sources = if (quality.preferred == 0) routes else routes.sortedBy { quality.rank(it.sourceLabel) }
        }
    }

    fun choiceFor(candidate: PlexPlaybackTarget?): PlexPlaybackChoice? {
        if (!matches(candidate) || (chosenUrl == null && audioId == null && subtitleId == null)) return null
        return source?.let { PlexPlaybackChoice(it, audioId, subtitleId) }
    }
}

@Composable
internal fun rememberPlexPlaybackSelection(connection: Any?, target: PlexPlaybackTarget?,
    available: Boolean, quality: WatchNowQuality, load: suspend () -> List<PlexMediaPlayback>): PlexPlaybackSelection {
    val state = remember(connection, target, quality.preferred) { PlexPlaybackSelection(target, quality) }
    LaunchedEffect(state, available) {
        if (target != null && available && state.sources.isEmpty()) state.updateSources(target, load())
    }
    return state
}

private enum class PlexPlaybackPicker { Video, Audio, Subtitles }

private fun PlexPlaybackSelection.selectableControls(): List<PlexPlaybackPicker> = buildList {
    val version = source ?: return@buildList
    if (sources.size > 1) add(PlexPlaybackPicker.Video)
    if (version.audioOptions.isNotEmpty()) add(PlexPlaybackPicker.Audio)
    if (version.subtitleOptions.isNotEmpty()) add(PlexPlaybackPicker.Subtitles)
}

@Composable
internal fun PlexPlaybackControls(
    selection: PlexPlaybackSelection,
    tv: Boolean,
    modifier: Modifier = Modifier,
    firstActionModifier: Modifier = Modifier,
    lastActionModifier: Modifier = Modifier,
    onActionFocused: (FocusRequester) -> Unit = {},
) {
    val source = selection.source ?: return
    var picker by remember(selection) { mutableStateOf<PlexPlaybackPicker?>(null) }
    val audio = source.audioOptions
    val subtitles = source.subtitleOptions
    val actions = selection.selectableControls()
    val requesters = remember { PlexPlaybackPicker.entries.associateWith { FocusRequester() } }
    fun actionModifier(action: PlexPlaybackPicker): Modifier {
        if (!tv || action !in actions) return Modifier
        val index = actions.indexOf(action)
        val requester = requesters.getValue(action)
        return Modifier
            .then(if (index == 0) firstActionModifier else Modifier)
            .then(if (index == actions.lastIndex) lastActionModifier else Modifier)
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onActionFocused(requester) }
            .focusProperties {
                actions.getOrNull(index - 1)?.let { up = requesters.getValue(it) }
                actions.getOrNull(index + 1)?.let { down = requesters.getValue(it) }
            }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ServerLibraryDetailInfo(parityLabel("Video"), source.sourceLabel, tv, "detail.plex.video",
            actionModifier(PlexPlaybackPicker.Video),
            if (PlexPlaybackPicker.Video in actions) ({ picker = PlexPlaybackPicker.Video }) else null)
        if (audio.isNotEmpty()) {
            val selected = audio.firstOrNull { it.id == selection.audioId }?.title ?: parityLabel("Default")
            ServerLibraryDetailInfo(parityLabel("Audio"), selected, tv, "detail.plex.audio",
                actionModifier(PlexPlaybackPicker.Audio)) { picker = PlexPlaybackPicker.Audio }
        }
        if (subtitles.isNotEmpty()) {
            val selected = when (val id = selection.subtitleId) {
                "off" -> parityLabel("Off")
                else -> subtitles.firstOrNull { it.id == id }?.title ?: parityLabel("Default")
            }
            ServerLibraryDetailInfo(parityLabel("Subtitles"), selected, tv, "detail.plex.subtitles",
                actionModifier(PlexPlaybackPicker.Subtitles)) { picker = PlexPlaybackPicker.Subtitles }
        }
    }

    when (picker) {
        PlexPlaybackPicker.Video -> ServerLibraryChoiceDialog(parityLabel("Choose Plex version"),
            selection.sources.mapIndexed { index, version -> index.toString() to version.sourceLabel },
            selection.sources.indexOf(source).toString(), tv, { picker = null },
            onSelect = { id -> selection.chooseVersion(selection.sources[id.toInt()]); picker = null }, tagPrefix = "detail.plex.version")
        PlexPlaybackPicker.Audio -> ServerLibraryChoiceDialog(parityLabel("Audio Stream"),
            listOf("default" to parityLabel("Default")) + audio.map { it.id to it.title },
            selection.audioId ?: "default", tv, { picker = null },
            onSelect = { id -> selection.audioId = id.takeUnless { it == "default" }; picker = null }, tagPrefix = "detail.plex.audio.track")
        PlexPlaybackPicker.Subtitles -> ServerLibraryChoiceDialog(parityLabel("Subtitles"),
            listOf("default" to parityLabel("Default"), "off" to parityLabel("Off")) + subtitles.map { it.id to it.title },
            selection.subtitleId ?: "default", tv, { picker = null },
            onSelect = { id -> selection.subtitleId = id.takeUnless { it == "default" }; picker = null }, tagPrefix = "detail.plex.subtitle.track")
        null -> Unit
    }
}
