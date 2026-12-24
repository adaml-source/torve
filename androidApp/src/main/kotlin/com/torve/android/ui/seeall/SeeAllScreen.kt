package com.torve.android.ui.seeall

import com.torve.android.ui.community.parityLabel as localizedUiText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import com.torve.android.ui.community.adaptiveColumns
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.res.stringResource
import com.torve.android.R
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.torve.android.ui.components.BackButton
import com.torve.android.ui.components.CardSize
import com.torve.android.ui.components.LocalCardStyle
import com.torve.android.ui.components.LocalRatingPrefs
import com.torve.android.ui.components.MediaSortFilterBar
import com.torve.android.ui.components.PosterCard
import com.torve.android.ui.components.SortOption
import com.torve.android.ui.components.mediaItemLazyKey
import com.torve.domain.model.MediaItem
import com.torve.domain.model.resolveCardStyle
import com.torve.presentation.seeall.SeeAllSortMode
import com.torve.presentation.seeall.SeeAllViewModel
import com.torve.presentation.settings.SettingsViewModel
import org.koin.compose.koinInject

private val sortOptions = listOf(
    SortOption(SeeAllSortMode.DEFAULT.name, "Recently watched"),
    SortOption(SeeAllSortMode.A_Z.name, "A → Z"),
    SortOption(SeeAllSortMode.Z_A.name, "Z → A"),
    SortOption(SeeAllSortMode.IMDB_DESC.name, "Highest IMDB Rating"),
    SortOption(SeeAllSortMode.TMDB_DESC.name, "Highest TMDB Rating"),
    SortOption(SeeAllSortMode.YEAR_DESC.name, "Newest"),
    SortOption(SeeAllSortMode.YEAR_ASC.name, "Oldest"),
)

@Composable
fun SeeAllScreen(
    sectionId: String,
    onBack: () -> Unit,
    onMediaClick: (MediaItem) -> Unit,
    viewModel: SeeAllViewModel = koinInject(),
    settingsViewModel: SettingsViewModel = koinInject(),
) {
    val state by viewModel.state.collectAsState()
    val settingsState by settingsViewModel.state.collectAsState()
    val defaultCardStyle = resolveCardStyle(
        presets = settingsState.cardStylePresets,
        presetId = null,
        globalDefaultPresetId = settingsState.globalDefaultPresetId,
    )
    val density = com.torve.android.ui.community.rememberPageGrid("seeall_$sectionId")
    val gridState = rememberLazyGridState()

    LaunchedEffect(sectionId) { viewModel.loadSection(sectionId) }

    // Infinite scroll trigger
    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisibleItem = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisibleItem >= state.items.size - 6 && state.hasMore && !state.isLoading
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) viewModel.loadMore()
    }

    CompositionLocalProvider(
        LocalCardStyle provides defaultCardStyle,
        LocalRatingPrefs provides settingsState.ratingPrefs,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding(),
        ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackButton(onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Text(
                state.title.ifBlank { stringResource(R.string.nav_browse) },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            com.torve.android.ui.community.PageGridMenu(density)
        }

        // Sort + filter strip — only show once items have loaded so genres/year
        // ranges are derivable.
        if (state.items.isNotEmpty()) {
            val currentSort = sortOptions.first { it.key == state.sortMode.name }
            MediaSortFilterBar(
                currentSort = currentSort,
                availableSorts = sortOptions,
                onSortSelected = { opt ->
                    viewModel.setSortMode(SeeAllSortMode.valueOf(opt.key))
                },
                availableGenres = state.availableGenres,
                selectedGenreIds = state.filterGenreIds,
                onGenreToggled = viewModel::toggleGenre,
                availableYearRange = state.availableYearRange,
                selectedYearFrom = state.filterYearFrom,
                selectedYearTo = state.filterYearTo,
                onYearRangeChanged = viewModel::setYearRange,
                onClearFilters = viewModel::clearFilters,
                compact = true,
                additionalFilterCount = if (state.filterMinImdb != null) 1 else 0,
                additionalFilters = {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                        Text(localizedUiText("Minimum IMDb · ${state.filterMinImdb?.let { "%.1f".format(it) } ?: "Any"}"))
                        androidx.compose.material3.Slider(value = state.filterMinImdb ?: 0f,
                            onValueChange = { viewModel.setMinimumImdb(it.takeIf { value -> value > 0f }) },
                            valueRange = 0f..10f, steps = 19)
                    }
                },
            )
        }

        val displayed = state.displayedItems
        if (displayed.isEmpty() && (state.isLoading || state.sectionId != sectionId)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
            }
        } else if (displayed.isEmpty()) {
            val filtered = state.filterMinImdb != null || state.filterRuntime != null ||
                state.filterGenreIds.isNotEmpty() || state.filterStudioIds.isNotEmpty() ||
                state.filterYearFrom != null || state.filterYearTo != null
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                Text(stringResource(if (filtered) R.string.catalog_no_results else R.string.flow_titles_empty),
                    color = MaterialTheme.colorScheme.onSurface)
                OutlinedButton(onClick = {
                    if (filtered) viewModel.clearFilters() else viewModel.loadSection(sectionId, force = true)
                }) {
                    Text(stringResource(if (filtered) R.string.server_library_clear_filters else R.string.common_retry))
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(density.adaptiveColumns()),
                state = gridState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(displayed, key = { index, item -> mediaItemLazyKey(item, index) }) { _, item ->
                    PosterCard(
                        item = item,
                        sizeOverride = CardSize.SMALL,
                        onClick = { onMediaClick(item) },
                    )
                }

                if (state.isLoading && displayed.isNotEmpty()) {
                    item {
                        Box(
                            Modifier.fillMaxWidth().padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                        }
                    }
                }
            }
        }
    }
    }
}
