package com.torve.android.ui.detail


import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.Composable
import androidx.annotation.StringRes
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.ui.theme.Torve
import com.torve.android.player.AndroidSourceTrackInspector
import com.torve.data.addon.ParsedStream
import com.torve.data.addon.SourceTrackLanguagePolicy
import com.torve.data.addon.playbackFileKey
import com.torve.domain.model.MediaRatings
import com.torve.domain.model.RatingDisplayPrefs
import com.torve.domain.model.RatingSource
import com.torve.domain.model.hasValueFor
import com.torve.domain.model.StartupCandidate
import com.torve.domain.player.StartupPlaybackPolicy
import com.torve.presentation.detail.PlaybackStartupPhase
import com.torve.presentation.detail.PlaybackStartupStatus
import org.koin.compose.koinInject

internal data class DetailPlaybackOptionGroup(
    @StringRes val titleRes: Int,
    val items: List<ParsedStream>,
)

internal data class DetailPlaybackSummary(
    val total: Int,
    val readyNow: Int,
    val fastStart: Int,
    val cached: Int,
    val direct: Int,
    val recommended: Int,
    val more: Int,
)

internal fun groupPlaybackOptionStreams(
    streams: List<ParsedStream>,
    startupCandidates: List<StartupCandidate> = emptyList(),
    canRecommend: (ParsedStream) -> Boolean = { true },
): List<DetailPlaybackOptionGroup> {
    val startupCandidateMap = startupCandidates.associateBy { it.streamKey }
    val fastStartKeys = StartupPlaybackPolicy.highConfidenceCandidateKeys(startupCandidates)
    val fastStart = streams.filter { it.streamUiKey() in fastStartKeys && canRecommend(it) }
    val fastStartKeySet = fastStart.mapTo(linkedSetOf()) { it.streamUiKey() }

    val bestFit = streams
        .filterNot { it.streamUiKey() in fastStartKeySet }
        .filter { stream ->
            canRecommend(stream) && (stream.score >= 70 || startupCandidateMap[stream.streamUiKey()] != null)
        }
    val bestFitKeys = bestFit.mapTo(linkedSetOf()) { it.streamUiKey() }

    val more = streams.filterNot { stream ->
        val key = stream.streamUiKey()
        key in fastStartKeySet || key in bestFitKeys
    }

    return buildList {
        if (fastStart.isNotEmpty()) {
            add(
                DetailPlaybackOptionGroup(
                    titleRes = R.string.stream_group_fast_start,
                    items = fastStart,
                ),
            )
        }
        if (bestFit.isNotEmpty()) {
            add(
                DetailPlaybackOptionGroup(
                    titleRes = if (fastStart.isEmpty()) R.string.stream_group_best_fit else R.string.stream_group_more_great_matches,
                    items = bestFit,
                ),
            )
        }
        if (more.isNotEmpty()) {
            add(
                DetailPlaybackOptionGroup(
                    titleRes = R.string.stream_group_more_options,
                    items = more,
                ),
            )
        }
    }
}

@Composable
internal fun DetailPlaybackReadinessCard(
    streams: List<ParsedStream>,
    startupCandidates: List<StartupCandidate> = emptyList(),
    startupStatus: PlaybackStartupStatus? = null,
    isLoadingStreams: Boolean,
    isResolving: Boolean,
    isLoadingMoreSources: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val inspector = koinInject<AndroidSourceTrackInspector>()
    val revision by inspector.revision.collectAsState()
    val summary = remember(streams, startupCandidates, revision, inspector.owner(), inspector.scanningEnabled()) {
        summarizePlaybackOptions(streams.map(inspector::cached), startupCandidates) {
            SourceTrackLanguagePolicy.canRecommend(it, inspector.canInspect(it))
        }
    }
    val summaryParts = listOfNotNull(
        if (summary.fastStart > 0) stringResource(R.string.detail_fast_badge, summary.fastStart) else null,
        if (summary.cached > 0) stringResource(R.string.detail_cached_count, summary.cached) else null,
        if (summary.direct > 0) stringResource(R.string.detail_direct_count, summary.direct) else null,
        if (summary.recommended > 0 && summary.total > 1)
            stringResource(R.string.detail_best_fit_count, summary.recommended) else null,
    ).joinToString(" \u00b7 ")
    val primary = when {
        isResolving -> stringResource(R.string.detail_opening_best_option)
        startupStatus?.phase == PlaybackStartupPhase.LOADING_STARTUP_CANDIDATES -> stringResource(R.string.detail_preparing_quick_start)
        startupStatus?.phase == PlaybackStartupPhase.ATTEMPTING_STARTUP_AUTOPLAY -> stringResource(R.string.detail_trying_fastest_option)
        startupStatus?.phase == PlaybackStartupPhase.STARTUP_CANDIDATE_FAILED -> stringResource(R.string.detail_checking_more_options)
        startupStatus?.phase == PlaybackStartupPhase.FALLING_BACK_TO_FULL_FETCH -> stringResource(R.string.detail_loading_more_options)
        isLoadingStreams && streams.isEmpty() -> stringResource(R.string.detail_checking_services)
        summary.total > 0 && summary.fastStart > 0 && isLoadingMoreSources ->
            stringResource(R.string.detail_fast_start_ready_checking_more, summary.fastStart)
        summary.total > 0 ->
            if (summary.readyNow > 0)
                stringResource(R.string.detail_ready_badge, summary.readyNow)
            else stringResource(R.string.detail_total_count, summary.total)
        else -> null
    } ?: return

    val secondary = when {
        isResolving -> stringResource(R.string.detail_ranked_fallbacks_ready)
        startupStatus?.phase == PlaybackStartupPhase.STARTUP_CANDIDATE_FAILED ->
            stringResource(R.string.detail_quickest_option_failed)
        startupStatus?.phase == PlaybackStartupPhase.FALLING_BACK_TO_FULL_FETCH || isLoadingMoreSources ->
            stringResource(R.string.detail_quick_start_stays_visible)
        isLoadingStreams -> stringResource(R.string.detail_immediate_options_first)
        else -> if (summary.total > 1 && summary.readyNow > 0 && summary.readyNow < summary.total)
            listOf(summaryParts, stringResource(R.string.detail_total_count, summary.total))
                .filter { it.isNotBlank() }.joinToString(" \u00b7 ")
        else summaryParts
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = primary,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
        if (secondary.isNotBlank()) Text(
            text = secondary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun DetailRatingsAttribution(
    ratings: MediaRatings,
    prefs: RatingDisplayPrefs,
    modifier: Modifier = Modifier,
) {
    val activeProviders = activeRatingProviders(ratings, prefs)
    val torveInputs = prefs.torveWeights
        .filterValues { it > 0 }
        .keys
        .filter { hasRatingValue(it, ratings) }
    if (activeProviders.isEmpty() && (!prefs.showTorveScoreOnDetailPage || torveInputs.isEmpty())) return

    var expanded by remember { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }, modifier = modifier.size(48.dp).testTag("ratings_about")) {
        Icon(Icons.Rounded.Info, stringResource(R.string.flow_about_ratings), Modifier.size(18.dp),
            tint = Torve.colors.textTertiary)
    }
    if (expanded) AlertDialog(onDismissRequest = { expanded = false },
        title = { Text(stringResource(R.string.flow_about_ratings)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (activeProviders.isNotEmpty()) {
            Text(
                text = stringResource(
                    R.string.detail_ratings_shown_from,
                    activeProviders.joinToString(", ") { it.displayName },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (prefs.showTorveScoreOnDetailPage && torveInputs.isNotEmpty()) {
            Text(
                text = stringResource(
                    R.string.detail_torve_score_blends,
                    torveInputs.joinToString(", ") { it.displayName },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
        }
        }
    }, confirmButton = { TextButton(onClick = { expanded = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_close)) } })
}

internal fun summarizePlaybackOptions(
    streams: List<ParsedStream>,
    startupCandidates: List<StartupCandidate>,
    canRecommend: (ParsedStream) -> Boolean,
): DetailPlaybackSummary {
    val eligible = streams.filter(canRecommend)
    val groups = groupPlaybackOptionStreams(eligible, startupCandidates)
    val fastStart = groups.firstOrNull { it.titleRes == R.string.stream_group_fast_start }?.items?.size ?: 0
    val recommended = groups.firstOrNull {
        it.titleRes == R.string.stream_group_best_fit || it.titleRes == R.string.stream_group_more_great_matches
    }?.items?.size ?: 0
    return DetailPlaybackSummary(
        total = streams.size,
        readyNow = eligible.count { it.isReadyNow() },
        fastStart = fastStart,
        cached = streams.count { it.isCached },
        direct = streams.count { it.isDirectCandidate() },
        recommended = recommended,
        more = streams.size - fastStart - recommended,
    )
}

private fun activeRatingProviders(
    ratings: MediaRatings,
    prefs: RatingDisplayPrefs,
): List<RatingSource> {
    val providers = prefs.enabledProviders.ifEmpty { listOf(RatingSource.TMDB) }
    return (prefs.providerOrder + providers).distinct().filter { it in providers && hasRatingValue(it, ratings) }
}

private fun hasRatingValue(
    source: RatingSource,
    ratings: MediaRatings,
): Boolean {
    return ratings.hasValueFor(source)
}

private fun ParsedStream.isDirectCandidate(): Boolean = directUrl != null

private fun ParsedStream.isReadyNow(): Boolean = isCached || isDirectCandidate()

internal fun ParsedStream.streamUiKey(): String = playbackFileKey()

// Compose can persist row keys or expose test tags. Never include a direct locator.
internal fun ParsedStream.streamRowId(): String =
    java.util.UUID.nameUUIDFromBytes(streamUiKey().toByteArray()).toString()
