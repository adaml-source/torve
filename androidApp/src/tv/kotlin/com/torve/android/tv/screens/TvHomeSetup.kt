package com.torve.android.tv.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.ui.theme.Silver
import com.torve.android.ui.theme.Snow
import com.torve.domain.repository.ChannelPlaylistSummary
import com.torve.presentation.settings.OptionalAppFeatures

internal enum class TvSetupAction(val label: Int, val settingsAction: String? = null) {
    LIVE(R.string.nav_live_tv),
    PLAYLIST(R.string.tv_settings_add_playlist_action, "Channels"),
    SERVERS(R.string.nav_media_servers, "servers"),
    EXTENSION(R.string.tv_add_extension, "manifest"),
    CATALOGUE(R.string.tv_browse_tmdb, "catalogue"),
    REFRESH(R.string.tv_refresh_catalogues),
    SKIP(R.string.tv_setup_skip),
}

internal suspend fun tvHomeHasLiveChannels(
    playlists: List<ChannelPlaylistSummary>,
    liveGroups: suspend (String) -> List<Pair<String, Long>>,
): Boolean = playlists.any { playlist ->
    playlist.channelCount > 0 && liveGroups(playlist.id).any { (name, count) ->
        count > 0 && !name.equals("VOD", true) && !name.startsWith("VOD:", true)
    }
}

internal fun tvSetupActions(features: OptionalAppFeatures, configured: Boolean, hasLive: Boolean = false) = buildList {
    if (configured) add(TvSetupAction.REFRESH)
    if (features.channels && hasLive) add(TvSetupAction.LIVE)
    if (features.channels) add(TvSetupAction.PLAYLIST)
    if (features.jellyfin) add(TvSetupAction.SERVERS)
    add(TvSetupAction.EXTENSION)
    add(TvSetupAction.CATALOGUE)
    add(TvSetupAction.SKIP)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TvHomeSetup(
    features: OptionalAppFeatures,
    configured: Boolean,
    failed: Boolean,
    rail: FocusRequester,
    requestEntry: Boolean,
    onFirstContentRequester: (FocusRequester) -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
    onOpenSetup: (TvSetupAction) -> Unit,
    onRefresh: () -> Unit,
    onSkip: () -> Unit,
    hasLive: Boolean = false,
) {
    val actions = remember(features, configured, hasLive) { tvSetupActions(features, configured, hasLive) }
    val showLive = TvSetupAction.LIVE in actions
    // Keep the first playlist button mounted if focus returns before the local read finishes.
    fun TvSetupAction.focusSlot() = if (this == TvSetupAction.PLAYLIST && !showLive) TvSetupAction.LIVE else this
    val requesters = remember { TvSetupAction.entries.associateWith { FocusRequester() } }
    var previous by rememberSaveable(showLive) { mutableStateOf<TvSetupAction?>(null) }
    val entry = requesters.getValue((previous?.takeIf { it in actions } ?: actions.first()).focusSlot())
    LaunchedEffect(entry, requestEntry) {
        onFirstContentRequester(entry)
        if (requestEntry) entry.requestFocus()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(when {
            failed -> R.string.tv_catalogue_failed
            configured -> R.string.tv_no_data
            showLive -> R.string.tv_hero_subtitle_iptv
            else -> R.string.tv_choose_source
        }), style = MaterialTheme.typography.headlineMedium, color = Snow)
        Text(stringResource(when {
            !showLive -> R.string.tv_choose_source_hint
            configured || failed -> R.string.tv_hero_subtitle_iptv
            else -> R.string.ui_text_234ffaff7ccb
        }),
            style = MaterialTheme.typography.bodyLarge, color = Silver)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            actions.forEachIndexed { index, action ->
                val slot = action.focusSlot()
                key(slot) {
                    val requester = requesters.getValue(slot)
                    TvActionButton(stringResource(action.label),
                        modifier = Modifier.testTag("home.setup.${action.name}").focusRequester(requester)
                            .focusProperties { if (index == 0) { up = rail; left = rail } },
                        isPrimary = index == 0,
                        onFocused = { onContentFocused(requester) },
                        onClick = {
                            previous = action
                            when (action) {
                                TvSetupAction.SKIP -> onSkip()
                                TvSetupAction.REFRESH -> { onSkip(); onRefresh() }
                                else -> onOpenSetup(action)
                            }
                        })
                }
            }
        }
    }
}
