package com.torve.desktop.ui.v2.home

import com.torve.presentation.watching.forPresentation
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import com.torve.domain.model.withFallbackTmdbScore
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.VerticalScrollbar
import com.torve.desktop.ui.components.TorveGhostButton
import com.torve.desktop.ui.components.TorvePrimaryButton
import com.torve.desktop.ui.l10n.ds
import com.torve.desktop.ui.theme.TorveDesktopThemeTokens
import com.torve.desktop.ui.v2.components.V2PosterCard
import com.torve.desktop.ui.v2.components.V2Shelf
import com.torve.desktop.ui.v2.components.rememberCachedBitmap
import com.torve.desktop.ui.v2.discovery.resolveBrandLogoUrl
import com.torve.desktop.ui.v2.movies.DESKTOP_WATCH_PROVIDERS
import com.torve.desktop.ui.v2.seeall.SeeAllRequest
import androidx.compose.foundation.rememberScrollbarAdapter
import com.torve.domain.model.CatalogShelf
import com.torve.domain.model.CardStyle
import com.torve.domain.model.HomeSection
import com.torve.domain.model.HomeSectionConfig
import com.torve.domain.model.MediaItem
import com.torve.domain.model.resolvedWidthDp
import com.torve.domain.model.extractTmdbIdOrNull
import com.torve.presentation.home.HomeUiState
import com.torve.presentation.home.FeaturedDiscovery
import kotlin.math.absoluteValue

@Composable
fun V2HomePage(
    homeState: HomeUiState,
    scrollState: ScrollState,
    onPlay: (MediaItem) -> Unit = {},
    onResumeItem: (MediaItem, Int?, Int?) -> Unit = { item, _, _ -> onPlay(item) },
    onOpenDetail: (MediaItem) -> Unit = {},
    onSeeAll: (SeeAllRequest) -> Unit = {},
    sectionConfigs: List<HomeSectionConfig> = emptyList(),
    enabledServiceIds: Set<Int> = emptySet(),
    providerLogos: Map<Int, String> = emptyMap(),
    cardStyleFor: (HomeSection?) -> CardStyle = { CardStyle() },
    onOpenPerson: (Int) -> Unit = {},
    // Optional CTA hooks for the zero-source empty state. When the
    // user skipped onboarding without configuring any source, Home
    // has nothing to render — these callbacks let the empty-state
    // route to Panda setup or Settings → Integrations. Default to
    // no-ops; V2App is expected to wire them up. Added for the
    // onboarding simplification (Fix B in
    // docs/onboarding-simplification-plan.md).
    onSetUpSources: () -> Unit = {},
    onConnectTrakt: () -> Unit = {},
    onOpenShows: () -> Unit = {},
    onOpenEpisode: (com.torve.presentation.watching.WatchingEpisode) -> Unit = {},
    customSections: List<com.torve.domain.model.CustomSection> = emptyList(),
    catalogueEnabled: Boolean = true,
) {
    val colors = TorveDesktopThemeTokens.colors

    // Stage 2A: respect mobile's section visibility choices when sectionConfigs
    // is supplied. When empty (or section missing), default to visible.
    val configBySection = remember(sectionConfigs) {
        sectionConfigs.associateBy { it.section }
    }
    fun isSectionVisible(section: HomeSection): Boolean =
        configBySection[section]?.enabled ?: section.defaultEnabled
    @Composable
    fun titleFor(section: HomeSection, fallback: String = section.defaultTitle): String =
        configBySection[section]?.customTitle?.takeIf { it.isNotBlank() } ?: ds(fallback)

    // Resolve CardStyle and width per section. Falls back to a non-null default
    // when no preset is configured (CardStyle() defaults render the legacy look).
    val defaultCardStyle = remember { CardStyle() }
    fun cardStyleForOrDefault(section: HomeSection?): CardStyle =
        cardStyleFor(section)
            .let { if (it == defaultCardStyle) defaultCardStyle else it }
            .couchFirstHomeStyle()
    fun widthFor(section: HomeSection?): androidx.compose.ui.unit.Dp {
        val style = cardStyleForOrDefault(section)
        // When the user hasn't customized, keep the historical 150dp shelf card
        // width to avoid disrupting the default home look.
        val resolved = style.size.resolvedWidthDp()
        return if (resolved == CardStyle().size.resolvedWidthDp()) 150.dp else resolved.dp
    }
    val resume = remember(homeState.continueWatching, sectionConfigs) {
        com.torve.presentation.home.latestHomeResume(homeState.continueWatching)
            ?.takeIf { isSectionVisible(HomeSection.CONTINUE_WATCHING) }
    }
    val heroes = remember(homeState, resume, catalogueEnabled) {
        val discovery = FeaturedDiscovery.home(homeState, catalogueEnabled, null)
        val current = resume?.let { wp ->
            val saved = (discovery + homeState.shelves.flatMap { it.items } + homeState.watchlistItems +
                homeState.recentlyWatched).firstOrNull { it.id == wp.mediaId && it.type == wp.mediaType }
            saved ?: MediaItem(id = wp.mediaId, tmdbId = wp.mediaId.extractTmdbIdOrNull(), type = wp.mediaType,
                title = wp.showTitle ?: wp.title, posterUrl = wp.posterUrl, backdropUrl = wp.backdropUrl)
        }
        (listOfNotNull(current) + discovery + homeState.recommendedItems.map { it.item } +
            homeState.watchlistItems + homeState.recentlyWatched)
            .distinctBy { it.type to it.id }.take(5)
    }
    var page by remember(heroes.firstOrNull()?.id, heroes.firstOrNull()?.type) { mutableIntStateOf(0) }
    val showing = heroes.getOrNull(page) ?: heroes.firstOrNull()
    val heroItem = showing
    val inView = scrollState.value == 0 && isSectionVisible(HomeSection.HERO)
    val heroInteraction = remember { MutableInteractionSource() }
    val hovered by heroInteraction.collectIsHoveredAsState()
    LaunchedEffect(heroes.size, page, inView, hovered) {
        if (inView && !hovered && heroes.size > 1) {
            kotlinx.coroutines.delay(12000)
            page = (page + 1) % heroes.size
        }
    }

    val logo = rememberCachedBitmap(heroItem?.logoUrl)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val vpH = maxHeight
        val compact = maxWidth < 960.dp
        val showArtwork = com.torve.desktop.ui.v2.components.usesArtwork()
        val scene = heroItem?.backdropUrl?.takeIf { it.isNotBlank() && isSectionVisible(HomeSection.HERO) && showArtwork }
        val heroHeight = if (scene == null) 360.dp else (vpH * 0.52f).coerceIn(360.dp, 512.dp)

        Box(Modifier.fillMaxSize()) {
            com.torve.desktop.ui.v2.components.CatalogueBackdrop(scene, true,
                Modifier.fillMaxWidth().height(heroHeight + 156.dp))
            Column(Modifier.fillMaxWidth().height(vpH).verticalScroll(scrollState)) {
                val watching = remember { org.koin.mp.KoinPlatform.getKoin().get<com.torve.presentation.watching.WatchingHubViewModel>() }
                val watchingState by watching.state.collectAsState()
                // ── Hero area ──
                if (isSectionVisible(HomeSection.HERO) && heroItem != null) {
                Box(Modifier.fillMaxWidth().height(heroHeight).hoverable(heroInteraction)) {
                    if (heroItem != null) {
                        Column(
                            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(if (compact) .82f else .55f)
                                .padding(start = 72.dp, bottom = 28.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val progress = resume?.takeIf { it.mediaId == heroItem.id && it.mediaType == heroItem.type }
                            val isResume = progress != null
                            val episode = progress?.let { wp ->
                                if (wp.seasonNumber != null && wp.episodeNumber != null) "S${wp.seasonNumber} E${wp.episodeNumber}" else null
                            }
                            if (isResume) Text(ds("Continue Watching"), color = colors.accent, style = MaterialTheme.typography.labelLarge)
                            Box(Modifier.height(80.dp).fillMaxWidth(), contentAlignment = Alignment.BottomStart) {
                                Crossfade(logo, label = "heroLogo") { art ->
                                    if (art != null) Image(bitmap = art, contentDescription = heroItem.title, modifier = Modifier.height(80.dp).fillMaxWidth(0.85f), contentScale = ContentScale.Fit, alignment = Alignment.BottomStart)
                                    else Text(heroItem.title, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.textPrimary)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                val meta = listOfNotNull(heroItem.year?.toString(), episode, heroItem.runtime?.let { "$it min" })
                                if (meta.isNotEmpty()) Text(meta.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                                com.torve.desktop.ui.v2.components.DesktopRatingPills(
                                    ratings = (heroItem.ratings ?: homeState.continueWatchingRatings[heroItem.id]).withFallbackTmdbScore(heroItem.rating),
                                    showBackground = false,
                                )
                            }
                            if (progress != null && progress.durationMs > progress.positionMs) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.width(172.dp).height(4.dp).background(colors.textSecondary.copy(alpha = .22f))) {
                                        Box(Modifier.fillMaxWidth(progress.progressPercent.coerceIn(0f,1f)).height(4.dp).background(colors.accent))
                                    }
                                    Text(((progress.durationMs - progress.positionMs + 59999) / 60000).toString() + " " + ds("min left"), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            heroItem.overview?.let { desc ->
                                if (desc.isNotBlank()) Text(desc, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TorvePrimaryButton(text = if (isResume) ds("Resume") else ds("Play"), onClick = { if (progress != null) onResumeItem(heroItem, progress.seasonNumber, progress.episodeNumber) else onPlay(heroItem) })
                                TorveGhostButton(text = ds("Details"), onClick = { onOpenDetail(heroItem) })
                                if (heroes.size > 1) {
                                    TorveGhostButton(text = "‹", onClick = { page = (page + heroes.size - 1) % heroes.size })
                                    TorveGhostButton(text = "›", onClick = { page = (page + 1) % heroes.size })
                                }
                            }
                        }
                    }
                }
                } else {
                    Spacer(Modifier.height(96.dp))
                }

                if (isSectionVisible(HomeSection.CONTINUE_WATCHING)) {
                    val current = remember(homeState.continueWatching) {
                        homeState.continueWatching.sortedByDescending { it.updatedAt }
                            .distinctBy { it.mediaType to it.mediaId }
                    }
                    val upcoming = remember(watchingState.upNext, current) {
                        watchingState.upNext.filterNot { row ->
                            current.any { it.mediaId == row.show.id && it.mediaType == row.show.type &&
                                it.seasonNumber == row.season && it.episodeNumber == row.episode.episodeNumber }
                        }
                    }
                    if (current.isNotEmpty()) V2Shelf(
                        titleFor(HomeSection.CONTINUE_WATCHING, "Continue Watching"),
                        Modifier.padding(start = 72.dp, bottom = 20.dp),
                        onSeeAll = { onSeeAll(SeeAllRequest("continue_watching", "Continue Watching")) },
                    ) {
                        current.take(15).forEach { wp ->
                            com.torve.desktop.ui.v2.components.ContinueWatchingTile(wp,
                                homeState.continueWatchingRatings[wp.mediaId], onResumeItem, onOpenDetail,
                                cardStyleForOrDefault(HomeSection.CONTINUE_WATCHING))
                        }
                    }
                    if (upcoming.isNotEmpty()) V2Shelf(ds("Up Next"),
                        Modifier.padding(start = 72.dp, bottom = 20.dp), onSeeAll = onOpenShows) {
                        upcoming.take(15).forEach { row ->
                            val ep = row.episode.forPresentation(watchingState.hideSpoilers, row.watched)
                            com.torve.desktop.ui.v2.components.ResumeTile(
                                title = row.show.title, artwork = ep.stillUrl ?: row.show.backdropUrl,
                                poster = row.show.posterUrl, subtitle = "S${row.season} E${ep.episodeNumber}  ·  ${ep.name}",
                                fraction = row.progressPercent, action = ds(if (row.resume) "Resume" else "Play"),
                                open = { onResumeItem(row.show, row.season, ep.episodeNumber) },
                                details = { onOpenEpisode(row) },
                            )
                        }
                    } else if (watchingState.upNext.isNotEmpty()) {
                        TorveGhostButton(ds("Your shows"), onOpenShows, modifier = Modifier.padding(start = 72.dp))
                    }
                }

                // ── Zero-source empty state ──
                // When the user skipped onboarding (no sources
                // configured) and the home data is genuinely empty,
                // surface CTAs instead of a silent blank stage. The
                // emptiness check uses heroItem because heroItem
                // resolves from any of: shelves, recommended,
                // watchlist, recentlyWatched, continueWatching — so
                // null heroItem means none of those are populated.
                val isHomeEmpty = heroItem == null &&
                    homeState.shelves.isEmpty() &&
                    homeState.watchlistItems.isEmpty() &&
                    homeState.upcomingSchedule.isEmpty() &&
                    homeState.continueWatching.isEmpty() &&
                    homeState.recommendedItems.isEmpty() &&
                    homeState.recentlyWatched.isEmpty()
                if (isHomeEmpty) {
                    HomeZeroSourceEmptyState(
                        onSetUpSources = onSetUpSources,
                        onConnectTrakt = onConnectTrakt,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 72.dp, vertical = 32.dp),
                    )
                }

                // ── Shelves - continuous stage ──
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val groupRepo = remember { org.koin.mp.KoinPlatform.getKoin().get<com.torve.data.catalog.CatalogGroupRepository>() }
                    val groups by groupRepo.groups.collectAsState()
                    val groupSources = com.torve.presentation.home.catalogGroupSources(homeState, customSections)
                    groups.filter { it.pinned }.forEach { group ->
                        val items = com.torve.domain.model.mergeCatalogGroup(group, groupSources)
                        if (items.isNotEmpty()) V2Shelf(group.name, Modifier.padding(start = 72.dp)) {
                            items.take(30).forEach { item ->
                                val landscape = group.presentation == com.torve.domain.model.CatalogGroupPresentation.LANDSCAPE
                                V2PosterCard(item.title, if (landscape) item.backdropUrl ?: item.posterUrl else item.posterUrl,
                                    Modifier.width(if (landscape) 240.dp else 150.dp),
                                    year = item.year?.toString(), ratings = item.ratings,
                                    backdropUrl = item.backdropUrl, overview = item.overview,
                                    cardStyle = CardStyle(size = com.torve.domain.model.CardSizePrefs(orientation = if (landscape) com.torve.domain.model.CardOrientation.LANDSCAPE else com.torve.domain.model.CardOrientation.PORTRAIT)),
                                    onClick = { onOpenDetail(item) })
                            }
                        }
                    }
                    if (homeState.watchlistItems.isNotEmpty() && isSectionVisible(HomeSection.WATCHLIST)) {
                        val wlStyle = cardStyleForOrDefault(HomeSection.WATCHLIST)
                        val wlWidth = widthFor(HomeSection.WATCHLIST)
                        V2Shelf(
                            ds("Watchlist"),
                            modifier = Modifier.padding(start = 72.dp),
                            onSeeAll = { onSeeAll(SeeAllRequest("watchlist", "Watchlist")) },
                        ) {
                            homeState.watchlistItems.take(20).forEach { item ->
                                val heatBadge = watchlistHeatBadge(item.releaseDate)
                                androidx.compose.foundation.layout.Box {
                                    V2PosterCard(item.title, item.posterUrl, Modifier.width(wlWidth),
                                        year = item.year?.toString(), rating = item.rating?.let { String.format("%.1f", it) },
                                        ratings = item.ratings, backdropUrl = item.backdropUrl, overview = item.overview,
                                        cardStyle = wlStyle,
                                        onClick = { onOpenDetail(item) })
                                    if (heatBadge != null) {
                                        androidx.compose.foundation.layout.Box(
                                            Modifier
                                                .align(androidx.compose.ui.Alignment.TopStart)
                                                .padding(6.dp),
                                        ) {
                                            com.torve.desktop.ui.components.TorveBadge(
                                                text = ds(heatBadge.label),
                                                tone = heatBadge.tone,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (homeState.upcomingSchedule.isNotEmpty() && isSectionVisible(HomeSection.UPCOMING_SCHEDULE)) {
                        val scheduleStyle = cardStyleForOrDefault(HomeSection.UPCOMING_SCHEDULE)
                        val scheduleWidth = widthFor(HomeSection.UPCOMING_SCHEDULE)
                        V2Shelf(
                            ds("Upcoming Schedule"),
                            modifier = Modifier.padding(start = 72.dp),
                            onSeeAll = {
                                onSeeAll(
                                    SeeAllRequest(
                                        "upcoming_schedule",
                                        "Upcoming Schedule",
                                        homeState.upcomingSchedule,
                                    ),
                                )
                            },
                        ) {
                            homeState.upcomingSchedule.take(20).forEach { item ->
                                V2PosterCard(
                                    item.title,
                                    item.posterUrl,
                                    Modifier.width(scheduleWidth),
                                    upcomingScheduleDateTime(item.releaseDate),
                                    item.rating?.let { String.format("%.1f", it) },
                                    ratings = item.ratings,
                                    backdropUrl = item.backdropUrl,
                                    overview = item.overview,
                                    cardStyle = scheduleStyle,
                                    onClick = { onOpenDetail(item) },
                                )
                            }
                        }
                    }

                    homeState.becauseYouWatched.forEach { shelf ->
                        val watchedSection = when (shelf.id) {
                            "because_you_watched_movies" -> HomeSection.BECAUSE_YOU_WATCHED_MOVIES
                            "because_you_watched_tv" -> HomeSection.BECAUSE_YOU_WATCHED_TV
                            else -> null
                        }
                        if (watchedSection != null && shelf.items.isNotEmpty() && isSectionVisible(watchedSection)) {
                            val watchedTitle = titleFor(watchedSection, shelf.title)
                            val watchedStyle = cardStyleForOrDefault(watchedSection)
                            val watchedWidth = widthFor(watchedSection)
                            V2Shelf(
                                watchedTitle,
                                modifier = Modifier.padding(start = 72.dp),
                            ) {
                                shelf.items.forEach { item ->
                                    V2PosterCard(
                                        item.title,
                                        item.posterUrl,
                                        Modifier.width(watchedWidth),
                                        year = item.year?.toString(),
                                        rating = item.rating?.let { String.format("%.1f", it) },
                                        ratings = item.ratings,
                                        backdropUrl = item.backdropUrl,
                                        overview = item.overview,
                                        cardStyle = watchedStyle,
                                        onClick = {
                                            val tmdbId = item.tmdbId ?: return@V2PosterCard
                                            val type = if (item.type == com.torve.domain.model.MediaType.SERIES) "tv" else "movie"
                                            onSeeAll(
                                                SeeAllRequest(
                                                    "more_like_${type}_$tmdbId",
                                                    "Because You Watched ${item.title}",
                                                ),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }

                    val curatedItems = homeState.recommendedItems.map { it.item }
                    val curatedSection = HomeSection.RECOMMENDED
                    if (curatedItems.isNotEmpty() && isSectionVisible(curatedSection)) {
                        val curatedTitle = ds("Recommended")
                        val curatedShelfKey = "shelf:recommended_${curatedTitle.hashCode()}"
                        val curatedStyle = cardStyleForOrDefault(curatedSection)
                        val curatedWidth = widthFor(curatedSection)
                        V2Shelf(
                            curatedTitle,
                            modifier = Modifier.padding(start = 72.dp),
                            onSeeAll = { onSeeAll(SeeAllRequest(curatedShelfKey, curatedTitle, curatedItems)) },
                        ) {
                            curatedItems.take(15).forEach { item ->
                                V2PosterCard(item.title, item.posterUrl, Modifier.width(curatedWidth),
                                    year = item.year?.toString(), rating = item.rating?.let { String.format("%.1f", it) },
                                    ratings = item.ratings, backdropUrl = item.backdropUrl, overview = item.overview,
                                    cardStyle = curatedStyle,
                                    onClick = { onOpenDetail(item) })
                            }
                        }
                    }

                    val allShelves = homeState.shelves +
                        homeState.addonShelves +
                        homeState.mdbListShelves +
                        listOfNotNull(homeState.hiddenGemsShelf)
                    // Skeleton placeholders while the home state is
                    // still loading and no shelves have arrived yet.
                    // Once any shelf shows up, real cards take over.
                    if (homeState.isLoading && allShelves.all { it.items.isEmpty() } &&
                        homeState.continueWatching.isEmpty() && homeState.recentlyWatched.isEmpty()
                    ) {
                        repeat(3) {
                            com.torve.desktop.ui.v2.components.V2ShelfSkeleton(
                                modifier = Modifier.padding(start = 72.dp),
                            )
                        }
                    }
                    allShelves.forEach { shelf ->
                        val mappedSection = sectionForHomeShelf(
                            shelf = shelf,
                            addonShelves = homeState.addonShelves,
                            mdbListShelves = homeState.mdbListShelves,
                        )
                        val visible = mappedSection?.let { isSectionVisible(it) } ?: false
                        if (shelf.items.isNotEmpty() && visible) {
                            val request = shelfToSeeAllRequest(shelf.id, shelf.title, shelf.items)
                            val shelfStyle = cardStyleForOrDefault(mappedSection)
                            val shelfWidth = widthFor(mappedSection)
                            V2Shelf(
                                shelf.title,
                                modifier = Modifier.padding(start = 72.dp),
                                onSeeAll = { onSeeAll(request) },
                            ) {
                                shelf.items.take(20).forEach { item ->
                                    V2PosterCard(item.title, item.posterUrl, Modifier.width(shelfWidth),
                                        year = item.year?.toString(), rating = item.rating?.let { String.format("%.1f", it) },
                                        ratings = item.ratings, backdropUrl = item.backdropUrl, overview = item.overview,
                                        cardStyle = shelfStyle,
                                        onClick = { onOpenDetail(item) })
                                }
                            }
                        }
                    }

                    if (homeState.recentlyWatched.isNotEmpty() && isSectionVisible(HomeSection.RECENTLY_WATCHED)) {
                        val rwStyle = cardStyleForOrDefault(HomeSection.RECENTLY_WATCHED)
                        val rwWidth = widthFor(HomeSection.RECENTLY_WATCHED)
                        V2Shelf(
                            titleFor(HomeSection.RECENTLY_WATCHED, "Recently Watched"),
                            modifier = Modifier.padding(start = 72.dp),
                            onSeeAll = { onSeeAll(SeeAllRequest("recently_watched", "Recently Watched")) },
                        ) {
                            homeState.recentlyWatched.take(15).forEach { item ->
                                V2PosterCard(item.title, item.posterUrl, Modifier.width(rwWidth),
                                    year = item.year?.toString(), rating = item.rating?.let { String.format("%.1f", it) },
                                    ratings = item.ratings, backdropUrl = item.backdropUrl, overview = item.overview,
                                    cardStyle = rwStyle,
                                    onClick = { onOpenDetail(item) })
                            }
                        }
                    }

                    if (enabledServiceIds.isNotEmpty() && isSectionVisible(HomeSection.STREAMING_SERVICES)) {
                        val services = DESKTOP_WATCH_PROVIDERS.filter { it.id in enabledServiceIds }
                        if (services.isNotEmpty()) {
                            val serviceWidth = widthFor(HomeSection.STREAMING_SERVICES).coerceAtLeast(132.dp)
                            V2Shelf(
                                titleFor(HomeSection.STREAMING_SERVICES, "Streaming Services"),
                                modifier = Modifier.padding(start = 72.dp),
                            ) {
                                services.forEach { provider ->
                                    StreamingServiceLogoTile(
                                        label = provider.label,
                                        logoUrl = providerLogos[provider.id],
                                        modifier = Modifier.width(serviceWidth),
                                    )
                                }
                            }
                        }
                    }

                    if (homeState.popularActors.isNotEmpty() && isSectionVisible(HomeSection.ACTORS)) {
                        val actorStyle = cardStyleForOrDefault(HomeSection.ACTORS)
                        val actorWidth = widthFor(HomeSection.ACTORS)
                        V2Shelf(
                            titleFor(HomeSection.ACTORS, "Popular Actors"),
                            modifier = Modifier.padding(start = 72.dp),
                        ) {
                            homeState.popularActors.take(20).forEach { person ->
                                V2PosterCard(
                                    person.name,
                                    person.profileUrl,
                                    Modifier.width(actorWidth),
                                    cardStyle = actorStyle,
                                    onClick = { onOpenPerson(person.id) },
                                )
                            }
                        }
                    }

                    if (homeState.popularDirectors.isNotEmpty() && isSectionVisible(HomeSection.DIRECTORS)) {
                        val directorStyle = cardStyleForOrDefault(HomeSection.DIRECTORS)
                        val directorWidth = widthFor(HomeSection.DIRECTORS)
                        V2Shelf(
                            titleFor(HomeSection.DIRECTORS, "Popular Directors"),
                            modifier = Modifier.padding(start = 72.dp),
                        ) {
                            homeState.popularDirectors.take(20).forEach { person ->
                                V2PosterCard(
                                    person.name,
                                    person.profileUrl,
                                    Modifier.width(directorWidth),
                                    cardStyle = directorStyle,
                                    onClick = { onOpenPerson(person.id) },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(32.dp))
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(scrollState),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(end = 4.dp),
            )
        }
    }
}

private fun CardStyle.couchFirstHomeStyle(): CardStyle =
    copy(
        hover = hover.copy(
            scalePercent = hover.scalePercent.coerceAtMost(103),
            animationDurationMs = hover.animationDurationMs.coerceAtMost(180),
        ),
        appearance = appearance.copy(
            cornerRadiusDp = appearance.cornerRadiusDp.coerceAtLeast(14),
        ),
    )

@Composable
private fun StreamingServiceLogoTile(
    label: String,
    logoUrl: String?,
    modifier: Modifier = Modifier,
) {
    val colors = TorveDesktopThemeTokens.colors
    val resolvedLogoUrl = remember(logoUrl, label) { resolveDesktopProviderLogoUrl(label, logoUrl) }
    val logo = rememberCachedBitmap(resolvedLogoUrl)
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.58f),
            color = Color(0xFF07101C).copy(alpha = 0.88f),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.07f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.12f),
                            ),
                        ),
                    )
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (logo != null) {
                    Image(
                        bitmap = logo,
                        contentDescription = "$label logo",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Text(
                        text = label,
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Text(
            text = label,
            color = colors.textPrimary.copy(alpha = 0.92f),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun resolveDesktopProviderLogoUrl(label: String, logoUrl: String?): String? {
    val resolved = resolveBrandLogoUrl(
        absoluteLogoUrl = logoUrl,
        tmdbLogoPath = logoUrl,
        size = "w300",
    )
    if (resolved == null && !logoUrl.isNullOrBlank() && isDesktopDebugLoggingEnabled()) {
        println("[TorveDesktop] Provider logo source could not be resolved for $label")
    }
    return resolved
}

private fun isDesktopDebugLoggingEnabled(): Boolean =
    System.getProperty("torve.desktop.debug")?.toBooleanStrictOrNull() == true

internal data class WatchlistHeatBadge(
    val label: String,
    val tone: com.torve.desktop.ui.components.TorveBadgeTone,
)

private fun watchlistHeatBadge(releaseDate: String?): WatchlistHeatBadge? =
    classifyWatchlistHeat(releaseDate, java.time.LocalDate.now())

private fun upcomingScheduleDateTime(releaseDate: String?): String? {
    val raw = releaseDate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching {
        java.time.ZonedDateTime.parse(raw)
            .withZoneSameInstant(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }.getOrElse {
        raw.take(16)
            .replace('T', ' ')
            .removeSuffix("Z")
            .takeIf { it.isNotBlank() }
    }
}

/**
 * Pure classifier for watchlist heat-map badging. Injects [today] so unit
 * tests don't depend on `LocalDate.now()`.
 *
 * Behaviour:
 *  - blank / null / unparseable date → null
 *  - date is today or up to 7 days ago → "Out now" (Success)
 *  - 8 to 30 days ago → "New" (Accent)
 *  - older than 30 days → null
 *  - 1 to 30 days in the future → "Soon" (Accent)
 *  - more than 30 days in the future → null
 */
internal fun classifyWatchlistHeat(
    releaseDate: String?,
    today: java.time.LocalDate,
): WatchlistHeatBadge? {
    if (releaseDate.isNullOrBlank()) return null
    val date = runCatching {
        java.time.LocalDate.parse(releaseDate.take(10))
    }.getOrNull() ?: return null
    val daysSince = java.time.temporal.ChronoUnit.DAYS.between(date, today)
    if (daysSince < 0) {
        return if (daysSince >= -30) WatchlistHeatBadge("Soon", com.torve.desktop.ui.components.TorveBadgeTone.Accent) else null
    }
    return when {
        daysSince <= 7 -> WatchlistHeatBadge("Out now", com.torve.desktop.ui.components.TorveBadgeTone.Success)
        daysSince <= 30 -> WatchlistHeatBadge("New", com.torve.desktop.ui.components.TorveBadgeTone.Accent)
        else -> null
    }
}

private fun shelfToSeeAllRequest(shelfId: String, title: String, items: List<MediaItem>): SeeAllRequest {
    val sectionId = when (shelfId) {
        "trending-movies" -> "TRENDING_MOVIES"
        "trending-tv" -> "TRENDING_TV"
        "popular-movies" -> "POPULAR_MOVIES"
        "popular-tv" -> "POPULAR_TV"
        "top-rated" -> "TOP_RATED_MOVIES"
        "now-playing" -> "NOW_PLAYING"
        "upcoming" -> "NEW_RELEASES"
        else -> "shelf:$shelfId"
    }
    return SeeAllRequest(sectionId, title, items)
}

private fun sectionForHomeShelf(
    shelf: CatalogShelf,
    addonShelves: List<CatalogShelf>,
    mdbListShelves: List<CatalogShelf>,
): HomeSection? =
    HomeSection.entries.firstOrNull { it.shelfId == shelf.id }
        ?: when {
            shelf.id == "hidden_gems" -> HomeSection.HIDDEN_GEMS
            addonShelves.any { it.id == shelf.id } -> HomeSection.ADDON_SHELVES
            mdbListShelves.any { it.id == shelf.id } -> HomeSection.MDBLIST_SHELVES
            else -> null
        }

/**
 * Empty state shown on Home when the user skipped source setup
 * during onboarding and there's nothing to render — no shelves, no
 * watchlist, no continue-watching, no recommendations, no hero. The
 * post-Fix-A onboarding allows zero-source admission, so we have to
 * surface a useful next-step here instead of a blank stage.
 *
 * Two CTAs:
 *   1. **Set up sources** — primary, routes to Panda setup (or
 *      Settings → Integrations if Panda is unavailable). Wired by
 *      the V2App caller via `onSetUpSources`.
 *   2. **Sync your watchlist with Trakt** — secondary, routes to
 *      Trakt OAuth in Settings → Integrations. Wired via
 *      `onConnectTrakt`.
 *
 * If the callbacks are no-ops (default) the buttons render but
 * clicking does nothing — that's a temporary state until V2App
 * passes real navigation hooks. The messaging itself still helps.
 */
@Composable
private fun HomeZeroSourceEmptyState(
    onSetUpSources: () -> Unit,
    onConnectTrakt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = TorveDesktopThemeTokens.colors
    Surface(
        modifier = modifier,
        color = colors.cardSurface,
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier.padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = ds("Welcome to Torve"),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Text(
                text = ds("You're signed in, but no streaming source is connected yet. Built-in addons + Plex/Jellyfin auto-discovery will populate Home as soon as they find content. To enable debrid, Newznab, or Usenet sources, open streaming-source setup from Settings → Connections."),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TorvePrimaryButton(
                    text = "Set up sources",
                    onClick = onSetUpSources,
                )
                TorveGhostButton(
                    text = "Sync with Trakt",
                    onClick = onConnectTrakt,
                )
            }
        }
    }
}
