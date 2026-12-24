package com.torve.android.ui.channels

import com.torve.android.ui.community.parityLabel as localizedUiText

import android.content.res.Configuration

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import com.torve.android.ui.components.MobileGlassButton as Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import com.torve.android.ui.components.MobileGlassIconButton as IconButton
import com.torve.android.ui.components.mobileGlassSurface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.torve.android.R
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.torve.android.error.resolvePlaylistError
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.AmberSubtle
import com.torve.android.ui.theme.Gunmetal
import com.torve.android.ui.theme.Obsidian
import com.torve.android.ui.theme.Snow
import com.torve.android.ui.theme.Torve
import com.torve.android.ui.theme.Charcoal
import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelCategory
import com.torve.domain.model.EnrichedChannel
import com.torve.presentation.channels.ChannelsSubTab
import com.torve.presentation.channels.ChannelsViewModel
import com.torve.presentation.error.UserFacingError
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelsScreen(
    onChannelPlay: (Channel) -> Unit,
    viewModel: ChannelsViewModel = koinInject(),
) {
    val state by viewModel.state.collectAsState()
    val guideMemory = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val availableCountries = remember(state.availableCountries, state.selectedCountries, state.allCategories,
        state.categories, state.groupedChannels) { MobileChannelCountryFilter.available(state) }
    val countryCategories = remember(state.categories, state.selectedCountries) {
        MobileChannelCountryFilter.categories(state.categories, state.selectedCountries)
    }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Settings can switch playlists while this tab's saved state is detached.
    // Only an explicit collapse should suppress opening a playlist's first group.
    var collapsedPlaylists by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf(emptySet<String>())
    }
    val playlistId = state.selectedPlaylistId
    androidx.compose.runtime.LaunchedEffect(playlistId, state.selectedSubTab, countryCategories, state.selectedGroup) {
        val current = viewModel.state.value
        if (current.selectedPlaylistId == playlistId) {
            current.initialMobileLiveGroup(countryCategories, collapsedPlaylists)?.let(viewModel::toggleCategoryExpanded)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // NavGraph already clears the bottom bar. Only a side navigation bar is left to avoid.
            .then(if (isLandscape) Modifier.windowInsetsPadding(
                WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)) else Modifier)
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (state.playlists.isEmpty() && !state.isLoading) {
            // ── Empty State ──
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .statusBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    Icons.Rounded.LiveTv,
                    contentDescription = null,
                    modifier = Modifier.size(56.dp),
                    tint = Torve.colors.textHint,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.channels_no_playlists),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Torve.colors.textPrimary,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.channels_add_playlist_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Torve.colors.textTertiary,
                )
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { viewModel.showAddPlaylistDialog() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber,
                        contentColor = Obsidian,
                    ),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.channels_add_playlist), fontWeight = FontWeight.SemiBold)
                }
            }
        } else {
            val configuration = LocalConfiguration.current
            // A phone in landscape can have less than 250 dp left above the dock.
            // Keep the existing controls reachable beside the list instead of stacking
            // them above the programme timeline. Tablets retain their split browser.
            val compactWide = isLandscape && configuration.screenHeightDp < 540 &&
                configuration.screenWidthDp >= 600
            val controls: @Composable () -> Unit = {
                // ── Playlist Selector Row (only shown if multiple playlists) ──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.playlists.size > 1) {
                        LazyRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(state.playlists, key = { it.id }) { playlist ->
                                val selected = state.selectedPlaylistId == playlist.id
                                FilterChip(
                                    modifier = Modifier.mobileGlassSurface(RoundedCornerShape(16.dp), selected = selected, quiet = !selected),
                                    selected = selected,
                                    onClick = { viewModel.selectPlaylist(playlist.id) },
                                    label = {
                                        Text(
                                            playlist.name,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                        selectedLabelColor = Amber,
                                        containerColor = androidx.compose.ui.graphics.Color.Transparent,
                                        labelColor = Snow,
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        borderColor = androidx.compose.ui.graphics.Color.Transparent,
                                        selectedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                                        enabled = true,
                                        selected = selected,
                                    ),
                                    shape = RoundedCornerShape(16.dp),
                                )
                            }
                        }
                    } else {
                        val playlist = state.playlists.firstOrNull()
                        if (playlist != null) {
                            Icon(
                                Icons.Rounded.LiveTv,
                                contentDescription = null,
                                tint = Amber,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                playlist.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = Torve.colors.textPrimary,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.selectedSubTab == ChannelsSubTab.LIVE || state.selectedSubTab == ChannelsSubTab.GUIDE) {
                        ChannelCountryChip(state.selectedCountries, Modifier.weight(1f)) { viewModel.setCountryFilterVisible(true) }
                        androidx.compose.material3.IconButton(onClick = { viewModel.setFilterSheetVisible(true) }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Rounded.FilterList,
                                contentDescription = stringResource(R.string.channels_filter_sort_cd),
                                tint = Torve.colors.textSecondary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    if (state.selectedSubTab != ChannelsSubTab.LIVE && state.selectedSubTab != ChannelsSubTab.GUIDE) Spacer(Modifier.weight(1f))
                    androidx.compose.material3.IconButton(onClick = { viewModel.toggleCategoryManager() }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Rounded.Tune,
                            contentDescription = stringResource(R.string.channels_manage_categories),
                            tint = Torve.colors.textSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    androidx.compose.material3.IconButton(onClick = { viewModel.refreshPlaylist() }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.channels_refresh),
                            tint = Torve.colors.textSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                state.manualRefreshError?.let { failure ->
                    if (!state.showAddPlaylist && state.playlists.any { it.id == playlistId }) {
                        PlaylistRefreshNotice(failure, viewModel::retryRefresh, viewModel::dismissRefreshError)
                    }
                }

                if (state.countrySetupPending && !state.isLoadingChannels) {
                    PlaylistCountriesPending(viewModel::openCountrySetup)
                }

                // ── Sub-Tab Bar ──
                ChannelsSubTabBar(
                    selectedTab = state.selectedSubTab,
                    onTabSelected = { viewModel.selectSubTab(it) },
                )
            }
            val content: @Composable () -> Unit = {
                // ── Content ──
                when (state.selectedSubTab) {
                    ChannelsSubTab.LIVE -> ChannelsLiveContent(
                        categories = countryCategories,
                        expandedCategories = state.expandedCategories,
                        compactWide = compactWide,
                        guideProgrammes = state.guideProgrammes,
                        playlistId = playlistId,
                        searchQuery = state.searchQuery,
                        searchResults = state.searchResults.filter { MobileChannelCountryFilter.matches(it, state.selectedCountries) },
                        recentChannels = state.recentlyViewedChannels.filter { MobileChannelCountryFilter.matches(it, state.selectedCountries) },
                        favoriteChannels = state.favorites.filter { MobileChannelCountryFilter.matches(it, state.selectedCountries) },
                        isLoading = state.isLoadingChannels,
                        viewMode = state.viewMode,
                        onToggleCategory = { group ->
                            viewModel.toggleCategoryExpanded(group)
                            if (playlistId != null) {
                                collapsedPlaylists = if (viewModel.state.value.expandedCategories.isEmpty()) {
                                    collapsedPlaylists + playlistId
                                } else {
                                    collapsedPlaylists - playlistId
                                }
                            }
                        },
                        onSearchQueryChange = { viewModel.updateSearchQuery(it) },
                        onClearSearch = { viewModel.clearSearch() },
                        onToggleViewMode = { viewModel.toggleViewMode() },
                        onChannelPlay = { channel ->
                            viewModel.recordChannelViewed(channel)
                            onChannelPlay(channel)
                        },
                        onChannelFavorite = { viewModel.toggleFavorite(it) },
                    )

                    ChannelsSubTab.FAVOURITES -> ChannelsFavouritesContent(
                        favorites = state.favorites,
                        onChannelPlay = { channel ->
                            viewModel.recordChannelViewed(channel)
                            onChannelPlay(channel)
                        },
                        onChannelFavorite = { viewModel.toggleFavorite(it) },
                    )

                    ChannelsSubTab.GUIDE -> guideMemory.SaveableStateProvider("guide:" + state.selectedPlaylistId) {
                        MobileChannelsGuide(
                            state = state,
                            categories = countryCategories,
                            onGroupSelected = viewModel::loadCategoryChannels,
                            onRetry = viewModel::retryGuideLoad,
                            compactWide = compactWide,
                            onChannelPlay = { channel ->
                                viewModel.recordChannelViewed(channel)
                                onChannelPlay(channel)
                            },
                        )
                    }

                    ChannelsSubTab.MOVIES -> VodMoviesContent(
                        categories = state.vodCategories,
                        expandedCategories = state.expandedVodCategories,
                        onToggleCategory = { viewModel.toggleVodCategoryExpanded(it) },
                        onChannelPlay = { channel ->
                            viewModel.recordChannelViewed(channel)
                            onChannelPlay(channel)
                        },
                    )
                }
            }
            val surface = Modifier.fillMaxSize().statusBarsPadding()
            if (compactWide) {
                Row(surface) {
                    Column(Modifier.width(324.dp).verticalScroll(rememberScrollState())) { controls() }
                    Box(Modifier.weight(1f)) { content() }
                }
            } else {
                Column(surface) {
                    controls()
                    content()
                }
            }
        }

        // ── Add Playlist Dialog ──
        if (state.showAddPlaylist) {
            AddPlaylistDialog(
                name = state.newPlaylistName,
                url = state.newPlaylistUrl,
                epgUrl = state.newPlaylistEpgUrl,
                playlistType = state.newPlaylistType,
                xtreamServer = state.newXtreamServer,
                xtreamUsername = state.newXtreamUsername,
                xtreamPassword = state.newXtreamPassword,
                isLoading = state.isAddingPlaylist,
                isCheckingEpg = state.isCheckingEpg,
                epgCheckMessage = state.epgCheckMessage,
                epgCheckSuccess = state.epgCheckSuccess,
                importErrorKey = state.error,
                onNameChange = { viewModel.setNewPlaylistName(it) },
                onUrlChange = { viewModel.setNewPlaylistUrl(it) },
                onEpgUrlChange = { viewModel.setNewPlaylistEpgUrl(it) },
                onTypeChange = { viewModel.setNewPlaylistType(it) },
                onXtreamServerChange = { viewModel.setNewXtreamServer(it) },
                onXtreamUsernameChange = { viewModel.setNewXtreamUsername(it) },
                onXtreamPasswordChange = { viewModel.setNewXtreamPassword(it) },
                onCheckEpg = { viewModel.checkNewPlaylistEpgUrl() },
                onConfirm = { viewModel.addPlaylist() },
                onDismiss = { viewModel.dismissAddPlaylistDialog() },
            )
        }

        // ── Filter Sheet ──
        if (state.showFilterSheet) {
            FilterBottomSheet(
                activeFilter = state.activeFilter,
                activeSort = state.activeSort,
                onFilterSelected = { viewModel.setFilter(it) },
                onSortSelected = { viewModel.setSort(it) },
                onDismiss = { viewModel.setFilterSheetVisible(false) },
            )
        }

        if (state.showCountryFilter) {
            ChannelCountryDialog(
                availableCountries = availableCountries,
                selectedCountries = state.selectedCountries.map(com.torve.presentation.channels.CategoryNameCleaner::normalizeCountryCode).toSet(),
                onCountryToggle = { country ->
                    val selected = state.selectedCountries.map(com.torve.presentation.channels.CategoryNameCleaner::normalizeCountryCode).toSet()
                    viewModel.setCountryFilter(if (country in selected) selected - country else selected + country)
                },
                onClearCountries = { viewModel.clearCountryFilter() },
                onDismiss = { viewModel.setCountryFilterVisible(false) },
                onChooseImport = if (state.playlists.any {
                        it.id == state.selectedPlaylistId && it.type == com.torve.domain.model.PlaylistType.XTREAM
                    }) ({
                    viewModel.setCountryFilterVisible(false)
                    viewModel.openCountrySetup()
                }) else null,
            )
        }

        // ── Category Manager Sheet ──
        if (state.showCategoryManager) {
            CategoryManagerSheet(
                categories = state.allCategories,
                hiddenCategories = state.hiddenCategories,
                onToggleCategory = { viewModel.toggleHiddenCategory(it) },
                onHideAll = { viewModel.hideAllCategories() },
                onShowAll = { viewModel.showAllCategories() },
                onHideCountry = { viewModel.hideCountryCategories(it) },
                onShowCountry = { viewModel.showCountryCategories(it) },
                onDismiss = { viewModel.toggleCategoryManager() },
            )
        }
    }
}

@Composable
private fun PlaylistRefreshNotice(error: UserFacingError, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val message = stringResource(when (error) {
        UserFacingError.PLAYLIST_INVALID -> R.string.playlist_refresh_invalid
        UserFacingError.PLAYLIST_TOO_LARGE -> R.string.error_playlist_too_large
        UserFacingError.NETWORK_FAILURE -> R.string.error_network_failure
        UserFacingError.TIMEOUT -> R.string.error_timeout
        UserFacingError.INTEGRATION_INVALID_KEY -> R.string.error_integration_invalid_key
        UserFacingError.INTEGRATION_AUTH_DENIED -> R.string.error_integration_auth_denied
        else -> R.string.playlist_refresh_failed
    })
    val label: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            text = message,
            modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = Torve.colors.textPrimary,
        )
    }
    val actions: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onRetry, contentPadding = PaddingValues(horizontal = 12.dp), accented = true) {
                Text(stringResource(R.string.common_retry))
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_close))
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        if (maxWidth < 320.dp * LocalDensity.current.fontScale) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                label(Modifier.fillMaxWidth())
                Row(Modifier.align(Alignment.End)) { actions() }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                label(Modifier.weight(1f))
                actions()
            }
        }
    }
}

// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
// Add Playlist Dialog
// ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddPlaylistDialog(
    name: String,
    url: String,
    epgUrl: String,
    playlistType: String,
    xtreamServer: String,
    xtreamUsername: String,
    xtreamPassword: String,
    isLoading: Boolean,
    isCheckingEpg: Boolean,
    epgCheckMessage: String?,
    epgCheckSuccess: Boolean?,
    importErrorKey: String?,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onEpgUrlChange: (String) -> Unit,
    onTypeChange: (String) -> Unit,
    onXtreamServerChange: (String) -> Unit,
    onXtreamUsernameChange: (String) -> Unit,
    onXtreamPasswordChange: (String) -> Unit,
    onCheckEpg: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isXtream = playlistType == "xtream"
    val canConfirm = !isLoading && name.isNotBlank() && if (isXtream) {
        xtreamServer.isNotBlank() && xtreamUsername.isNotBlank() && xtreamPassword.isNotBlank()
    } else {
        url.isNotBlank()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.channels_add_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                resolvePlaylistError(LocalContext.current, importErrorKey)?.let { message ->
                    Text(
                        text = message,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = !isXtream,
                        onClick = { onTypeChange("m3u") },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    ) { Text(localizedUiText("URL"), color = MaterialTheme.colorScheme.onSurface) }
                    SegmentedButton(
                        selected = isXtream,
                        onClick = { onTypeChange("xtream") },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    ) { Text(stringResource(R.string.setup_provider_login), color = MaterialTheme.colorScheme.onSurface) }
                }

                StyledTextField(value = name, onValueChange = onNameChange, label = stringResource(R.string.channels_playlist_name))

                if (isXtream) {
                    StyledTextField(value = xtreamServer, onValueChange = onXtreamServerChange, label = stringResource(R.string.channels_server_url), placeholder = "http://example.com:8080")
                    StyledTextField(value = xtreamUsername, onValueChange = onXtreamUsernameChange, label = stringResource(R.string.channels_username))
                    StyledTextField(value = xtreamPassword, onValueChange = onXtreamPasswordChange, label = stringResource(R.string.channels_password), isSensitive = true)
                    StyledTextField(value = epgUrl, onValueChange = onEpgUrlChange, label = stringResource(R.string.channels_epg_optional))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onCheckEpg,
                            enabled = !isCheckingEpg && epgUrl.isNotBlank(),
                        ) {
                            Text(
                                if (isCheckingEpg) stringResource(R.string.channels_check_epg_checking)
                                else stringResource(R.string.channels_check_epg),
                            )
                        }
                        if (isCheckingEpg) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Amber,
                            )
                        }
                    }
                    epgCheckMessage?.let { message ->
                        Text(
                            text = localizedUiText(message),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (epgCheckSuccess == true) Amber else MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    StyledTextField(value = url, onValueChange = onUrlChange, label = stringResource(R.string.channels_m3u_url))
                    StyledTextField(value = epgUrl, onValueChange = onEpgUrlChange, label = stringResource(R.string.channels_epg_optional))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onCheckEpg,
                            enabled = !isCheckingEpg && epgUrl.isNotBlank(),
                        ) {
                            Text(
                                if (isCheckingEpg) stringResource(R.string.channels_check_epg_checking)
                                else stringResource(R.string.channels_check_epg),
                            )
                        }
                        if (isCheckingEpg) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Amber,
                            )
                        }
                    }
                    epgCheckMessage?.let { message ->
                        Text(
                            text = localizedUiText(message),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (epgCheckSuccess == true) Amber else MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = canConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Amber,
                    contentColor = MaterialTheme.colorScheme.background,
                    disabledContainerColor = Amber.copy(alpha = 0.3f),
                ),
                shape = RoundedCornerShape(8.dp),
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.background,
                    )
                } else {
                    Text(stringResource(R.string.common_add), fontWeight = FontWeight.SemiBold)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel), color = Torve.colors.textTertiary)
            }
        },
    )
}

@Composable
private fun StyledTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String? = null,
    isSensitive: Boolean = false,
) {
    var revealed by remember { mutableStateOf(false) }
    val peekTransformation = com.torve.android.ui.components.rememberPeekPasswordTransformation(value)
    Column {
        Text(
            text = localizedUiText(label),
            style = MaterialTheme.typography.labelMedium,
            color = Torve.colors.textSecondary,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp).mobileGlassSurface(RoundedCornerShape(16.dp), quiet = true)
                .padding(start = 14.dp, end = if (isSensitive) 2.dp else 14.dp, top = if (isSensitive) 2.dp else 14.dp, bottom = if (isSensitive) 2.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(Amber),
                visualTransformation = if (isSensitive && !revealed) peekTransformation else VisualTransformation.None,
                keyboardOptions = if (isSensitive) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
                modifier = Modifier.weight(1f),
                decorationBox = { innerTextField ->
                    Box {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder ?: label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Torve.colors.textHint,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            if (isSensitive && value.isNotEmpty()) {
                androidx.compose.material3.IconButton(onClick = { revealed = !revealed }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = localizedUiText(if (revealed) "Hide" else "Show"),
                        tint = Torve.colors.textTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun VodMoviesContent(
    categories: List<ChannelCategory>,
    expandedCategories: Set<String>,
    onToggleCategory: (String) -> Unit,
    onChannelPlay: (Channel) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (categories.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
            androidx.compose.material3.CircularProgressIndicator(color = Amber)
        }
        return
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val columnCount = when {
            maxWidth >= 900.dp -> 6
            maxWidth >= 600.dp -> 5
            maxWidth >= 430.dp -> 4
            else -> 3
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            categories.forEach { category ->
                val expanded = category.name in expandedCategories
                item(key = "header_${category.name}") {
                    CategoryHeader(
                        name = category.name,
                        channelCount = category.channelCount,
                        qualityTags = emptySet(),
                        isExpanded = expanded,
                        onToggle = { onToggleCategory(category.name) },
                    )
                }
                if (expanded) {
                    if (category.channels.isEmpty()) {
                        item(key = "loading_${category.name}") {
                            Box(
                                modifier = Modifier.fillMaxWidth().height(160.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    color = Amber,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    } else {
                        val rows = category.channels.chunked(columnCount)
                            .mapIndexed { index, channels -> index to channels }
                        items(
                            rows,
                            key = { (index, _) -> "vod_row_${category.name}_$index" },
                        ) { (_, channels) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                channels.forEach { enriched ->
                                    VodPosterCard(
                                        channel = enriched.channel,
                                        onClick = { onChannelPlay(enriched.channel) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(columnCount - channels.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VodPosterCard(
    channel: Channel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayName = channel.iptvDisplayName()
    androidx.compose.material3.Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Charcoal),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    ) {
        Column {
            AsyncImage(
                model = channel.tvgLogo,
                contentDescription = displayName,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f),
                contentScale = ContentScale.Crop,
                error = null,
            )
            androidx.compose.material3.Text(
                text = displayName,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = Snow,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}
