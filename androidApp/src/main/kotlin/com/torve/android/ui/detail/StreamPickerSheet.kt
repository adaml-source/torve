package com.torve.android.ui.detail

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.torve.android.ui.system.TorveModalBottomSheet as ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Charcoal
import com.torve.android.ui.theme.Emerald
import com.torve.android.ui.theme.Graphite
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Silver
import com.torve.android.ui.theme.Snow
import com.torve.android.ui.theme.Steel
import com.torve.data.addon.ParsedStream
import com.torve.data.addon.StreamSortMode
import com.torve.data.addon.parseStreamSizeBytes
import com.torve.data.addon.sortStreamResults
import com.torve.data.usenet.model.UsenetCandidateStates
import com.torve.data.usenet.model.UsenetCandidateUiModel
import com.torve.data.usenet.model.UsenetUserMessageKey
import com.torve.domain.model.CandidateProvenanceKind
import com.torve.domain.model.ReadinessState
import com.torve.domain.model.StartupCandidate
import com.torve.domain.model.StartupConfidenceReasonCode
import com.torve.domain.player.StartupPlaybackPolicy
import com.torve.presentation.detail.StreamFilterUiText

private val filenameBreaks = Regex("_(?=\\w)|\\.(?=\\p{L})")

private fun ParsedStream.sizeBytes(): Long = parseStreamSizeBytes(size) ?: -1L

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun StreamPickerSheet(
    streams: List<ParsedStream>,
    startupCandidates: List<StartupCandidate> = emptyList(),
    isResolving: Boolean,
    isLoadingMoreSources: Boolean = false,
    isInspectingSourceLanguages: Boolean = false,
    sourceSessionKey: String = "",
    sourceStatistics: List<com.torve.domain.model.ProviderSourceStat> = emptyList(),
    playbackStartupStatus: com.torve.presentation.detail.PlaybackStartupStatus? = null,
    hiddenByFiltersCount: Int = 0,
    onStreamSelected: (ParsedStream) -> Unit,
    /**
     * Sidecar Usenet-row state keyed by backend candidate id. The sheet
     * reads this as a read-only overlay for rows whose
     * `accelerationProvenanceKind == USENET_NZBDAV`; the underlying
     * [ParsedStream] list remains the visible row surface and ranking is
     * untouched. Default empty is the no-Usenet case.
     */
    usenetCandidates: UsenetCandidateStates = emptyMap(),
    onRefresh: (() -> Unit)? = null,
    onDownload: ((ParsedStream) -> Unit)? = null,
    downloadOnly: Boolean = false,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeSortMode by remember { mutableStateOf(StreamSortMode.DEFAULT) }
    val languagePicker = rememberSourceLanguagePicker(streams, enabled = !isResolving,
        sessionKey = sourceSessionKey, externalChecking = isInspectingSourceLanguages)

    val filteredStreams = languagePicker.visible
    val sortedStreams = remember(filteredStreams, activeSortMode) {
        sortStreamResults(filteredStreams, activeSortMode)
    }
    val groups = remember(filteredStreams, startupCandidates, languagePicker) {
        groupPlaybackOptionStreams(filteredStreams, startupCandidates, languagePicker::canRecommend)
    }
    val startupCandidateMap = remember(startupCandidates) {
        startupCandidates.associateBy { it.streamKey }
    }
    val recommended = filteredStreams.firstOrNull(languagePicker::canRecommend)?.takeUnless { downloadOnly }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Charcoal,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(
                        Steel,
                        RoundedCornerShape(2.dp),
                    ),
            )
        },
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(if (downloadOnly) R.string.detail_download_source else R.string.picker_select_stream),
                        style = MaterialTheme.typography.titleLarge,
                        color = Snow,
                    )
                    if (filteredStreams.isNotEmpty()) Text(
                        text = stringResource(R.string.picker_streams_found, filteredStreams.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = Silver,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.common_close),
                        tint = Silver,
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            ) {
                if (filteredStreams.isEmpty() && streams.isNotEmpty() && !isResolving &&
                    !languagePicker.checking && !isLoadingMoreSources) {
                    val languageOnly = languagePicker.effectiveLanguage.isNotBlank() && languagePicker.provider == "ALL"
                    val notice = com.torve.presentation.detail.SourceLookupPresentation.notice(
                        streams.size, 0, false, 0, null, sourceStatistics, false)
                    if (notice != null) item {
                        Text(localizedUiText(notice.title), style = MaterialTheme.typography.titleMedium, color = Snow)
                        Text(if (languageOnly) stringResource(R.string.picker_language_unconfirmed) else localizedUiText(notice.detail),
                            color = Silver, modifier = Modifier.padding(vertical = 10.dp))
                        Button(onClick = {
                            languagePicker.language = ""
                            languagePicker.provider = "ALL"
                        }, colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Obsidian)) {
                            Text(if (languageOnly) stringResource(R.string.picker_language_once) else localizedUiText(notice.action))
                        }
                    }
                }
                if (streams.isNotEmpty()) item {
                    SourceLanguageControls(languagePicker, textColor = Silver, extraFilter = {
                        SourceFilterButton(
                            onClick = {
                                activeSortMode = when (activeSortMode) {
                                    StreamSortMode.DEFAULT -> StreamSortMode.SIZE_DESC
                                    StreamSortMode.SIZE_DESC -> StreamSortMode.SIZE_ASC
                                    StreamSortMode.SIZE_ASC -> StreamSortMode.DEFAULT
                                }
                            },
                            selected = activeSortMode != StreamSortMode.DEFAULT,
                        ) {
                            Text(localizedUiText(when (activeSortMode) {
                                StreamSortMode.DEFAULT -> "Size"
                                StreamSortMode.SIZE_DESC -> "Size ↓"
                                StreamSortMode.SIZE_ASC -> "Size ↑"
                            }))
                        }
                    })
                }

                item {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        if (sourceStatistics.isNotEmpty()) com.torve.android.ui.community.SourceStatisticsButton(sourceStatistics, isLoadingMoreSources)
                        onRefresh?.let { refresh ->
                            TextButton(onClick = refresh, enabled = !isResolving && !isLoadingMoreSources) {
                                Text(localizedUiText("Refresh"))
                            }
                        }
                    }
                }

                if (sourceStatistics.any { it.failed } && filteredStreams.isNotEmpty()) item {
                    Text(localizedUiText("Some providers couldn’t finish. Available results are shown."),
                        style = MaterialTheme.typography.bodySmall, color = Silver)
                }
                if (recommended != null && !isResolving) {
                    item {
                        Button(
                            onClick = { languagePicker.select(recommended, onStreamSelected) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Amber,
                                contentColor = Obsidian,
                            ),
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(localizedUiText("Play recommended"), fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (isResolving || isLoadingMoreSources) {
                    item {
                        DetailPlaybackReadinessCard(
                            streams = filteredStreams,
                            startupCandidates = startupCandidates,
                            startupStatus = playbackStartupStatus,
                            isLoadingStreams = false,
                            isResolving = isResolving,
                            isLoadingMoreSources = isLoadingMoreSources,
                        )
                    }
                }
                StreamFilterUiText.hiddenCountMessage(hiddenByFiltersCount)?.let { message ->
                    item {
                        Surface(
                            color = Amber.copy(alpha = 0.12f),
                            contentColor = Amber,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = localizedUiText(message),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                }

                when {
                    isResolving -> item {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(32.dp),
                                color = Amber,
                                strokeWidth = 3.dp,
                            )
                            Text(
                                stringResource(R.string.stream_resolving),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Silver,
                            )
                        }
                    }
                    downloadOnly && filteredStreams.isEmpty() -> item {
                        Text(
                            stringResource(if (isLoadingMoreSources) R.string.detail_finding_streams else R.string.detail_download_no_sources),
                            color = Silver,
                        )
                    }
                    activeSortMode != StreamSortMode.DEFAULT && sortedStreams.isNotEmpty() -> {
                        item {
                            GroupHeader(
                                title = localizedUiText(when (activeSortMode) {
                                    StreamSortMode.SIZE_DESC -> "Largest first"
                                    StreamSortMode.SIZE_ASC -> "Smallest first"
                                    else -> "By size"
                                }),
                                subtitle = if (sortedStreams.any { it.sizeBytes() < 0 }) {
                                    localizedUiText("Sources without size info at end")
                                } else null,
                            )
                        }
                        items(sortedStreams) { stream ->
                            StreamItem(
                                stream = stream,
                                startupCandidate = startupCandidateMap[stream.streamUiKey()]?.takeIf { languagePicker.canRecommend(stream) },
                                usenetRowState = stream.accelerationSourceKey?.let(usenetCandidates::get),
                                onClick = { languagePicker.select(stream, onStreamSelected) },
                                onDownload = onDownload?.takeUnless { downloadOnly }?.let { action -> { action(stream) } },
                            )
                        }
                    }
                    else -> groups.forEach { group ->
                        item { GroupHeader(stringResource(group.titleRes)) }
                        items(group.items) { stream ->
                            StreamItem(
                                stream = stream,
                                startupCandidate = startupCandidateMap[stream.streamUiKey()]?.takeIf { languagePicker.canRecommend(stream) },
                                usenetRowState = stream.accelerationSourceKey?.let(usenetCandidates::get),
                                onClick = { languagePicker.select(stream, onStreamSelected) },
                                onDownload = onDownload?.takeUnless { downloadOnly }?.let { action -> { action(stream) } },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(title: String, subtitle: String? = null) {
    Column(modifier = Modifier.padding(top = 4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = Snow,
            fontWeight = FontWeight.SemiBold,
        )
        subtitle?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = Silver,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StreamItem(
    stream: ParsedStream,
    startupCandidate: StartupCandidate?,
    usenetRowState: UsenetCandidateUiModel?,
    onClick: () -> Unit,
    onDownload: (() -> Unit)?,
) {
    val title = stream.title.substringBefore('\n')
    // Let dotted release names wrap at separators while preserving the filename.
    val displayTitle = if (title.any(Char::isWhitespace)) title else {
        filenameBreaks.replace(title) { it.value + "\u200B" }
    }
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Graphite,
        contentColor = Snow,
    ) {
        Column(modifier = Modifier.padding(top = 12.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = displayTitle,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    StreamMetadata(stream.quality, emphasized = true)
                    stream.size?.let { StreamMetadata(it) }
                    stream.codec?.takeIf { it.isNotBlank() }?.let { StreamMetadata(it) }
                    stream.hdr?.let { StreamMetadata(it) }
                    stream.audioCodec?.let { StreamMetadata(it) }
                    stream.seeds?.let { StreamMetadata(stringResource(R.string.stream_seed_count, it)) }
                }
                SourceTrackLabels(stream, color = Silver)
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = if (onDownload == null) 14.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    StreamMetadata(stream.addonName)
                    StreamAvailabilityLabel(stream, startupCandidate, usenetRowState)
                    StreamMetadata(stringResource(R.string.picker_source_score, stream.score))
                }
                onDownload?.let { download ->
                    IconButton(onClick = download, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Rounded.Download,
                            contentDescription = stringResource(R.string.picker_download_result, title),
                            modifier = Modifier.size(20.dp),
                            tint = Silver,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamMetadata(text: String, emphasized: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (emphasized) Snow else Silver,
        fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
    )
}

@Composable
private fun StreamAvailabilityLabel(
    stream: ParsedStream,
    candidate: StartupCandidate?,
    usenet: UsenetCandidateUiModel?,
) {
    val reasons = candidate?.confidenceReasons.orEmpty()
    val label = when (usenet?.displayMessageKey) {
        UsenetUserMessageKey.READY_NOW -> R.string.usenet_row_ready_now
        UsenetUserMessageKey.PREPARING -> R.string.usenet_row_preparing
        UsenetUserMessageKey.UNAVAILABLE -> R.string.usenet_row_unavailable
        UsenetUserMessageKey.TRYING_NEXT_SOURCE -> R.string.usenet_trying_next_source
        UsenetUserMessageKey.PLAYBACK_LINK_EXPIRED -> R.string.usenet_playback_link_expired
        else -> when {
            candidate != null && StartupPlaybackPolicy.isHighConfidenceAutoplayCandidate(candidate) ->
                R.string.detail_fast_start
            candidate?.provenance?.kind == CandidateProvenanceKind.INVENTORY_MATCH ||
                StartupConfidenceReasonCode.CONNECTED_SERVICE_MATCH in reasons ->
                R.string.detail_in_your_cloud
            stream.isCached || StartupConfidenceReasonCode.HASH_CACHED in reasons ->
                R.string.detail_cached
            stream.directUrl != null || StartupConfidenceReasonCode.DIRECT_PLAYABLE_URL in reasons ->
                R.string.detail_direct
            candidate?.readinessState == ReadinessState.READY_WITH_RESOLVE -> R.string.detail_ready_when_picked
            candidate?.readinessState == ReadinessState.LOOKUP_ONLY -> R.string.detail_additional_option
            else -> return
        }
    }
    Text(
        text = stringResource(label),
        style = MaterialTheme.typography.labelMedium,
        color = when (label) {
            R.string.usenet_row_ready_now, R.string.detail_in_your_cloud,
            R.string.detail_cached, R.string.detail_direct -> Emerald
            R.string.usenet_row_preparing, R.string.usenet_trying_next_source,
            R.string.detail_fast_start -> Amber
            else -> Silver
        },
    )
}
