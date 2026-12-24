package com.torve.android.ui.channels

import com.torve.android.ui.community.parityLabel as localizedUiText

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.ui.theme.Amber
import com.torve.android.ui.theme.Torve
import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelCategory
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgProgramme
import com.torve.domain.model.LiveTvEpgResolver
import com.torve.presentation.channels.ChannelsViewMode

@Composable
fun ChannelsLiveContent(
    categories: List<ChannelCategory>,
    expandedCategories: Set<String>,
    searchQuery: String,
    searchResults: List<Channel>,
    isLoading: Boolean,
    viewMode: ChannelsViewMode,
    onToggleCategory: (String) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onToggleViewMode: () -> Unit,
    onChannelPlay: (Channel) -> Unit,
    onChannelFavorite: (Channel) -> Unit,
    modifier: Modifier = Modifier,
    recentChannels: List<Channel> = emptyList(),
    favoriteChannels: List<Channel> = emptyList(),
    compactWide: Boolean = false,
    guideProgrammes: Map<String, List<EpgProgramme>> = emptyMap(),
    playlistId: String? = null,
) {
    if (isLoading && categories.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                modifier = Modifier.size(40.dp),
                color = Amber,
                strokeWidth = 3.dp,
            )
        }
        return
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // The local guide arrives separately from the live category. Resolve only
    // composed rows, never the entire playlist, and share one clock across them.
    val clock = androidx.compose.runtime.produceState(System.currentTimeMillis(), guideProgrammes.isNotEmpty()) {
        while (guideProgrammes.isNotEmpty()) {
            kotlinx.coroutines.delay(30_000L)
            value = System.currentTimeMillis()
        }
    }
    val withGuide: (EnrichedChannel) -> EnrichedChannel = { item ->
        if (guideProgrammes.isEmpty() || playlistId.isNullOrBlank() ||
            item.channel.playlistId != playlistId || item.currentProgramme != null) {
            item
        } else {
            val shows = LiveTvEpgResolver.resolveNowNext(item.channel, playlistId, guideProgrammes, clock.value)
            item.copy(currentProgramme = shows.now, nextProgramme = shows.next ?: item.nextProgramme)
        }
    }
    Column(modifier = modifier.fillMaxSize()) {
        ChannelsSearchActions(
            searchQuery = searchQuery,
            viewMode = viewMode,
            onSearchQueryChange = onSearchQueryChange,
            onClearSearch = onClearSearch,
            onToggleViewMode = onToggleViewMode,
        )
        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = Amber,
                trackColor = Torve.colors.inputBackground,
            )
        }

        if (searchQuery.length >= 2) {
            ChannelsSearchResults(
                channels = searchResults.filter { it.isDisplayableIptvChannel() },
                onChannelPlay = onChannelPlay,
                onChannelFavorite = onChannelFavorite,
                modifier = Modifier.weight(1f),
            )
        } else if (isLandscape && !compactWide) {
            ChannelsLandscapeBrowser(
                withGuide = withGuide,
                categories = categories,
                expandedCategories = expandedCategories,
                recentChannels = recentChannels,
                favoriteChannels = favoriteChannels,
                viewMode = viewMode,
                onToggleCategory = onToggleCategory,
                onChannelPlay = onChannelPlay,
                onChannelFavorite = onChannelFavorite,
                modifier = Modifier.weight(1f),
            )
        } else {
            ChannelsPortraitBrowser(
                withGuide = withGuide,
                categories = categories,
                expandedCategories = expandedCategories,
                recentChannels = recentChannels,
                favoriteChannels = favoriteChannels,
                viewMode = viewMode,
                onToggleCategory = onToggleCategory,
                onChannelPlay = onChannelPlay,
                onChannelFavorite = onChannelFavorite,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ChannelsSearchActions(
    searchQuery: String,
    viewMode: ChannelsViewMode,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onToggleViewMode: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.torve.android.ui.product.MobileSearchField(searchQuery, onSearchQueryChange, onClearSearch,
            {}, emptyList(), {}, modifier = Modifier.weight(1f), placeholder = localizedUiText("Search channels"))
        IconButton(onClick = onToggleViewMode, modifier = Modifier.size(48.dp)) {
            Icon(
                if (viewMode == ChannelsViewMode.LIST) {
                    Icons.Rounded.GridView
                } else {
                    Icons.AutoMirrored.Rounded.ViewList
                },
                contentDescription = stringResource(if (viewMode == ChannelsViewMode.LIST) R.string.live_use_grid else R.string.live_use_list),
                tint = Torve.colors.textSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ChannelsSearchResults(
    channels: List<Channel>,
    onChannelPlay: (Channel) -> Unit,
    onChannelFavorite: (Channel) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        if (channels.isEmpty()) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        localizedUiText("No channels found"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Torve.colors.textTertiary,
                    )
                }
            }
        } else {
            items(channels, key = { "search_${it.playlistId}_${it.url}" }) { channel ->
                ChannelRow(
                    enriched = EnrichedChannel(channel),
                    onPlay = { onChannelPlay(channel) },
                    onFavorite = { onChannelFavorite(channel) },
                )
            }
        }
    }
}

@Composable
private fun ChannelsPortraitBrowser(
    withGuide: (EnrichedChannel) -> EnrichedChannel,
    categories: List<ChannelCategory>,
    expandedCategories: Set<String>,
    recentChannels: List<Channel>,
    favoriteChannels: List<Channel>,
    viewMode: ChannelsViewMode,
    onToggleCategory: (String) -> Unit,
    onChannelPlay: (Channel) -> Unit,
    onChannelFavorite: (Channel) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        if (recentChannels.isNotEmpty()) {
            item(key = "recent_channels") {
                QuickChannelRail(localizedUiText("Recently watched"), recentChannels, onChannelPlay, onChannelFavorite)
            }
        }
        if (favoriteChannels.isNotEmpty()) {
            item(key = "favorite_channels") {
                QuickChannelRail(localizedUiText("Favourites"), favoriteChannels, onChannelPlay, onChannelFavorite)
            }
        }
        categories.forEach { category ->
            val isExpanded = category.name in expandedCategories
            item(key = "header_${category.name}") {
                CategoryHeader(
                    name = category.name,
                    channelCount = category.channelCount,
                    qualityTags = category.qualityTags,
                    isExpanded = isExpanded,
                    onToggle = { onToggleCategory(category.name) },
                    countryCode = category.countryCode,
                )
                HorizontalDivider(
                    color = Torve.colors.border.copy(alpha = 0.3f),
                    thickness = 0.5.dp,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (isExpanded) {
                val visibleChannels = category.channels.filter { it.channel.isDisplayableIptvChannel() }
                if (viewMode == ChannelsViewMode.LIST) {
                    items(
                        visibleChannels,
                        key = { "ch_${category.name}_${it.channel.playlistId}_${it.channel.url}" },
                    ) { enriched ->
                        ChannelRow(
                            enriched = withGuide(enriched),
                            compact = true,
                            onPlay = { onChannelPlay(enriched.channel) },
                            onFavorite = { onChannelFavorite(enriched.channel) },
                        )
                    }
                } else {
                    item(key = "row_${category.name}") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(
                                visibleChannels,
                                key = { "grid_${category.name}_${it.channel.playlistId}_${it.channel.url}" },
                            ) { enriched ->
                                ChannelGridCard(
                                    enriched = enriched,
                                    onPlay = { onChannelPlay(enriched.channel) },
                                    onFavorite = { onChannelFavorite(enriched.channel) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelsLandscapeBrowser(
    withGuide: (EnrichedChannel) -> EnrichedChannel,
    viewMode: ChannelsViewMode,
    categories: List<ChannelCategory>,
    expandedCategories: Set<String>,
    recentChannels: List<Channel>,
    favoriteChannels: List<Channel>,
    onToggleCategory: (String) -> Unit,
    onChannelPlay: (Channel) -> Unit,
    onChannelFavorite: (Channel) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth()) {
        LazyColumn(modifier = Modifier.width(300.dp).fillMaxSize()) {
            categories.forEach { category ->
                item(key = "wide_header_${category.name}") {
                    CategoryHeader(
                        name = category.name,
                        channelCount = category.channelCount,
                        qualityTags = category.qualityTags,
                        isExpanded = category.name in expandedCategories,
                        onToggle = { onToggleCategory(category.name) },
                        countryCode = category.countryCode,
                    )
                    HorizontalDivider(
                        color = Torve.colors.border.copy(alpha = 0.3f),
                        thickness = 0.5.dp,
                    )
                }
            }
        }
        VerticalDivider(color = Torve.colors.border.copy(alpha = 0.5f), thickness = 1.dp)
        LazyColumn(modifier = Modifier.weight(1f).fillMaxSize()) {
            if (recentChannels.isNotEmpty()) {
                item(key = "wide_recent") {
                    QuickChannelRail(localizedUiText("Recently watched"), recentChannels, onChannelPlay, onChannelFavorite)
                }
            }
            if (favoriteChannels.isNotEmpty()) {
                item(key = "wide_favorites") {
                    QuickChannelRail(localizedUiText("Favourites"), favoriteChannels, onChannelPlay, onChannelFavorite)
                }
            }
            val expanded = categories.filter { it.name in expandedCategories }
            if (expanded.isEmpty() && recentChannels.isEmpty() && favoriteChannels.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            localizedUiText("Choose a category"),
                            style = MaterialTheme.typography.titleMedium,
                            color = Torve.colors.textTertiary,
                        )
                    }
                }
            }
            expanded.forEach { category ->
                item(key = "wide_title_${category.name}") {
                    Text(
                        category.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = Torve.colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
                val channels = category.channels.filter { it.channel.isDisplayableIptvChannel() }
                if (viewMode == ChannelsViewMode.GRID) {
                    item(key = "wide_row_${category.name}") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(channels, key = { "${it.channel.playlistId}_${it.channel.url}" }) { enriched ->
                                ChannelGridCard(enriched, { onChannelPlay(enriched.channel) }, { onChannelFavorite(enriched.channel) })
                            }
                        }
                    }
                } else {
                    items(channels, key = { "wide_ch_${category.name}_${it.channel.playlistId}_${it.channel.url}" }) { enriched ->
                        ChannelRow(
                            enriched = withGuide(enriched),
                            onPlay = { onChannelPlay(enriched.channel) },
                            onFavorite = { onChannelFavorite(enriched.channel) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickChannelRail(
    title: String,
    channels: List<Channel>,
    onChannelPlay: (Channel) -> Unit,
    onChannelFavorite: (Channel) -> Unit,
) {
    val visible = channels.filter { it.isDisplayableIptvChannel() }.take(20)
    if (visible.isEmpty()) return
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = Torve.colors.textPrimary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(visible, key = { "quick_${title}_${it.playlistId}_${it.url}" }) { channel ->
                ChannelGridCard(
                    enriched = EnrichedChannel(channel),
                    onPlay = { onChannelPlay(channel) },
                    onFavorite = { onChannelFavorite(channel) },
                    compact = true,
                )
            }
        }
    }
}

private fun Channel.isDisplayableIptvChannel(): Boolean {
    val markerCount = name.count { it == '#' || it == '=' || it == '_' }
    return name.isNotBlank() && markerCount < 4
}
