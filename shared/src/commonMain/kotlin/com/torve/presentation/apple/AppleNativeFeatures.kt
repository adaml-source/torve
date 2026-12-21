package com.torve.presentation.apple

import com.torve.data.addon.*
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.integrations.PlexCatalogMatch
import com.torve.data.integrations.PlexLibraryOverlayService
import com.torve.data.pairing.resolvePairedDevicePeers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import com.torve.data.ai.AiProvider
import com.torve.domain.model.*
import com.torve.domain.repository.MetadataRepository
import com.torve.domain.repository.MediaFavoritesRepository
import com.torve.domain.repository.MediaFavoritesState
import com.torve.presentation.catalog.SortOption
import com.torve.presentation.search.matches
import com.torve.presentation.search.order
import com.torve.presentation.search.SearchFilter
import com.torve.presentation.search.SearchViewModel
import com.torve.presentation.settings.SettingsViewModel
import com.torve.presentation.settings.SettingsUiState
import com.torve.presentation.settings.OpenSubtitlesKeySaveResult
import com.torve.presentation.settings.ThemeMode
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.Koin
import org.koin.core.qualifier.named
import kotlinx.datetime.*
import com.torve.presentation.detail.primaryPlaybackTarget

data class AppleSubtitleResult(val id: String, val title: String, val language: String, val provider: String,
    val fileId: Int?, val url: String?, val forced: Boolean)
data class AppleSubtitlePage(val results: List<AppleSubtitleResult>, val message: String?)
data class AppleOpenSubtitlesSetupResult(val storageMessage: String, val testMessage: String?)

/** Typed adapters keep default arguments and enum policy in shared code. */
class AppleNativeFeatures(private val koin: Koin) {
    @Throws(Exception::class)
    suspend fun saveAndTestOpenSubtitles(model: SettingsViewModel, apiKey: String, expectedOwner: String): AppleOpenSubtitlesSetupResult =
        koin.get<UserIdProvider>().withPersonalDataScope {
            check(owner() == expectedOwner) { "The active profile changed." }
            val outcome = model.saveOpenSubtitlesApiKey(apiKey)
            val message = when (outcome) {
                OpenSubtitlesKeySaveResult.DEVICE_ONLY -> "API key saved on this device."
                OpenSubtitlesKeySaveResult.SYNCED -> "API key saved and synced to this profile."
                OpenSubtitlesKeySaveResult.SYNC_FAILED -> "API key saved on this device. Account sync failed. Try saving again."
                OpenSubtitlesKeySaveResult.REMOVED -> "API key removed."
                OpenSubtitlesKeySaveResult.REMOVE_SYNC_FAILED -> "Couldn’t remove the synced key. Try again."
            }
            val test = if (outcome == OpenSubtitlesKeySaveResult.REMOVED || outcome == OpenSubtitlesKeySaveResult.REMOVE_SYNC_FAILED) null
            else testOpenSubtitles(expectedOwner)
            AppleOpenSubtitlesSetupResult(message, test)
        }

    @Throws(Exception::class)
    suspend fun testOpenSubtitles(expectedOwner: String): String = koin.get<UserIdProvider>().withPersonalDataScope {
        check(owner() == expectedOwner) { "The active profile changed." }
        val client = koin.get<com.torve.data.subtitles.OpenSubtitlesClient>()
        val test = withTimeoutOrNull(12_000) { client.searchSubtitlesPage(imdbId = "tt0111161", languages = "en") }
        when {
            test == null -> "OpenSubtitles didn’t respond. Try again."
            test.failure == null -> "OpenSubtitles subtitle search works."
            test.failure == "Not configured" -> "No OpenSubtitles API key saved."
            test.failure == "HTTP 401" || test.failure == "HTTP 403" -> "OpenSubtitles rejected the API key."
            test.failure == "HTTP 429" -> "OpenSubtitles is rate limiting requests. Try again later."
            else -> "Couldn’t test OpenSubtitles. Check the connection and try again."
        }
    }

    @Throws(Exception::class)
    suspend fun extensionGenreCatalogues(type: String): List<com.torve.data.metadata.ExtensionGenreCatalogue> =
        koin.get<UserIdProvider>().withPersonalDataScope { koin.get<com.torve.data.metadata.ExtensionMetadataRepository>().genreCatalogues(type) }
    @Throws(Exception::class)
    suspend fun extensionShelfGenres(section: String): List<com.torve.domain.model.Genre> =
        koin.get<UserIdProvider>().withPersonalDataScope {
            koin.get<com.torve.data.addon.CatalogAggregator>().shelfGenres(
                koin.get<com.torve.domain.repository.AddonRepository>().getEnabledAddons(), section.removePrefix("addon:"))
        }
    @Throws(Exception::class)
    suspend fun extensionGenreItems(type: String, key: String): List<MediaItem> =
        koin.get<UserIdProvider>().withPersonalDataScope { koin.get<com.torve.data.metadata.ExtensionMetadataRepository>().genreItems(type, key) }
    /** One adjacent discovery row shares the repository's language/profile cache. */
    @Throws(Exception::class)
    suspend fun prefetchDiscoveryRail(section: String): List<MediaItem> {
        val type = when {
            section.startsWith("MOVIE_GENRE_") -> "movie"
            section.startsWith("TV_GENRE_") -> "tv"
            else -> return emptyList()
        }
        val genre = section.substringAfter("_GENRE_").toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
        return koin.get<MetadataRepository>().discover(type = type, withGenres = genre.toString()).items
    }
    @Throws(Exception::class)
    suspend fun contentFacts(item: MediaItem): List<com.torve.presentation.detail.ContentFact> = koin.get<com.torve.presentation.detail.ContentCommunity>().facts(item)
    @Throws(Exception::class)
    suspend fun contentComments(item: MediaItem, page: Int): com.torve.presentation.detail.ContentCommentPage = koin.get<com.torve.presentation.detail.ContentCommunity>().comments(item, page)

    @Throws(Exception::class)
    suspend fun moderatedComments(item: MediaItem, page: Int, expectedOwner: String): com.torve.presentation.detail.ContentCommentPage =
        koin.get<UserIdProvider>().withPersonalDataScope {
            val family = koin.get<com.torve.data.profile.FamilyControls>()
            family.initialize(); family.updateSession()
            check(family.state.value.loaded && !family.state.value.isKids && !family.state.value.contentRestricted) { "Community comments are unavailable in restricted profiles." }
            check(owner() == expectedOwner) { "The active profile changed" }
            val result = contentComments(item, page)
            result.copy(items = koin.get<com.torve.presentation.detail.CommunityModeration>().filter(result.items, expectedOwner))
        }
    @Throws(Exception::class)
    suspend fun communitySafety(expectedOwner: String): com.torve.presentation.detail.CommunitySafetyState =
        koin.get<com.torve.presentation.detail.CommunityModeration>().state(expectedOwner)
    @Throws(Exception::class)
    suspend fun filterCommunityComments(comments: List<com.torve.presentation.detail.ContentComment>, expectedOwner: String): List<com.torve.presentation.detail.ContentComment> =
        koin.get<com.torve.presentation.detail.CommunityModeration>().filter(comments, expectedOwner)
    @Throws(Exception::class)
    suspend fun blockCommunityAuthor(author: String, blocked: Boolean, expectedOwner: String) =
        koin.get<com.torve.presentation.detail.CommunityModeration>().block(author, blocked, expectedOwner)
    @Throws(Exception::class)
    suspend fun hideCommunityComment(id: Long, expectedOwner: String) =
        koin.get<com.torve.presentation.detail.CommunityModeration>().hide(id, expectedOwner)
    @Throws(Exception::class)
    suspend fun reportCommunityComment(comment: com.torve.presentation.detail.ContentComment, reason: String, expectedOwner: String): String =
        koin.get<com.torve.presentation.detail.CommunityModeration>().report(comment, reason, expectedOwner)

    fun watchlistCard(item: WatchlistItem): MediaItem = MediaItem(
        id = item.mediaId, tmdbId = item.tmdbId, imdbId = item.imdbId,
        title = item.title, posterUrl = item.posterUrl, backdropUrl = item.backdropUrl,
        rating = item.rating, year = item.year, type = item.mediaType,
    )
    fun mediaFavorites(): MediaFavoritesRepository = koin.get()
    fun isMediaFavorite(item: MediaItem, state: MediaFavoritesState): Boolean =
        item.favoriteMediaKey() in state.favoriteKeys || state.items.any { it.matchesMediaItemFavorite(item) }
    @Throws(Exception::class)
    suspend fun watchlistRatings(items: List<WatchlistItem>): List<MediaItem> =
        AppleCollections(koin).enrich(items.map(::watchlistCard))
    /** Lookup runs after presentation and never blocks playback or replaces an exact episode with its show. */
    @Throws(Exception::class)
    suspend fun fullSynopsis(item: MediaItem, season: Int?, episode: Int?, fallback: String): ApplePlaybackSynopsis =
        koin.get<UserIdProvider>().withPersonalDataScope {
            if (ExtensionRuntimePolicy.userMetadataOnly) return@withPersonalDataScope ApplePlaybackSynopsis(item.title, fallback)
            val isEpisode = item.type == MediaType.SERIES && (season != null || episode != null)
            var story = ApplePlaybackSynopsis(if (isEpisode) "${item.title} · S$season E$episode" else item.title, fallback)
            if (isEpisode && (season == null || episode == null)) return@withPersonalDataScope story
            suspend fun <T> safely(block: suspend () -> T): T? = try {
                kotlinx.coroutines.withTimeoutOrNull(6_000) { block() }
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            var imdb = item.imdbId
            if (item.tmdbId != null) {
                val metadata = koin.get<MetadataRepository>()
                val detail = safely { metadata.getPresentation(if (item.type == MediaType.SERIES) "tv" else "movie", item.tmdbId) }
                imdb = imdb ?: detail?.imdbId
                val overview = if (isEpisode) safely { metadata.getSeasonDetail(item.tmdbId, season!!).episodes.firstOrNull { it.episodeNumber == episode }?.overview }
                    else detail?.overview
                val api = koin.get<com.torve.data.metadata.TmdbApiClient>()
                val source = if (api.usesTorveBackend) "TheTVDB / Trakt" else "TMDB"
                story = if (api.resolvedContentLanguage().startsWith("en", true))
                    ApplePlaybackSynopsisPolicy.preferFull(story, overview, source)
                else ApplePlaybackSynopsisPolicy.preferCurrentLanguage(story, overview, source)
            }
            if (imdb != null && koin.get<com.torve.data.metadata.TmdbApiClient>().resolvedContentLanguage().startsWith("en", true)) {
                val plot = safely { koin.get<com.torve.data.ratings.OmdbClient>().fetchFullPlot(imdb,
                    if (isEpisode) "episode" else if (item.type == MediaType.SERIES) "series" else "movie", season, episode) }
                story = ApplePlaybackSynopsisPolicy.preferFull(story, plot, "OMDb")
            }
            story
        }

    @Throws(Exception::class)
    suspend fun playbackSynopsis(sessions: ApplePlaybackSessions, token: String): ApplePlaybackSynopsis? {
        val identity = sessions.identity(token) ?: return null
        val item = sessions.sourceSnapshot(token)?.mediaItem ?: return sessions.synopsis(token)
        val base = sessions.synopsis(token) ?: return null
        val result = fullSynopsis(item, identity.season, identity.episode, base.overview)
        return result.takeIf { sessions.identity(token) == identity }
    }
    @Throws(Exception::class)
    suspend fun playbackSpoilersHidden(): Boolean = koin.get<UserIdProvider>().withPersonalDataScope {
        koin.get<com.torve.domain.repository.PreferencesRepository>().getString(
            com.torve.presentation.watching.KEY_HIDE_UNWATCHED_SPOILERS) == "true"
    }
    @Throws(Exception::class)
    suspend fun hasPersonalTmdbKey(): Boolean = koin.get<com.torve.data.metadata.TmdbUserCredentials>().read() != null

    @Throws(Exception::class)
    suspend fun savePersonalTmdbKey(value: String) = koin.get<UserIdProvider>().withPersonalDataScope {
        koin.get<com.torve.data.metadata.TmdbUserCredentials>().save(value)
        koin.get<com.torve.presentation.search.SearchViewModel>().refreshAiCatalogue()
    }

    @Throws(Exception::class)
    suspend fun removePersonalTmdbKey() = koin.get<UserIdProvider>().withPersonalDataScope {
        koin.get<com.torve.data.metadata.TmdbUserCredentials>().clear()
        koin.get<com.torve.presentation.search.SearchViewModel>().refreshAiCatalogue()
    }

    /** A fresh Apple installation starts in Torve's dark appearance; saved choices win. */
    @Throws(Exception::class)
    suspend fun initializeAppearance(fallbackMode: ThemeMode): ThemeMode {
        val prefs = koin.get<com.torve.domain.repository.PreferencesRepository>()
        val saved = prefs.getString(SettingsViewModel.KEY_THEME_MODE)
        val mode = resolveAppleAppearance(saved, fallbackMode)
        if (saved == null) prefs.setString(SettingsViewModel.KEY_THEME_MODE, mode.name)
        koin.get<SettingsViewModel>().setThemeMode(mode)
        return mode
    }
    /** Public artwork lookup only; never opens a request service or changes library state. */
    @Throws(Exception::class)
    suspend fun titleArtwork(mediaId: String, type: String): String? {
        val id = mediaId.toIntOrNull()?.takeIf { it > 0 } ?: return null
        if (type != "movie" && type != "tv") return null
        return koin.get<MetadataRepository>().getLogoUrl(type, id)
    }
    @Throws(Exception::class)
    suspend fun localizedMedia(mediaId: String, type: String, language: String): MediaItem? =
        if (ExtensionRuntimePolicy.userMetadataOnly) koin.get<com.torve.data.metadata.ExtensionMetadataRepository>().presentation(mediaId, type, language)
        else koin.get<com.torve.data.metadata.LocalizedMediaRepository>().presentation(mediaId, type, language)
    @Throws(Exception::class)
    suspend fun cachedPresentations(mediaIds: List<String>, type: String, language: String): List<MediaItem> =
        if (ExtensionRuntimePolicy.userMetadataOnly) koin.get<com.torve.data.metadata.ExtensionMetadataRepository>().cached(mediaIds,type,language)
        else koin.get<com.torve.data.metadata.LocalizedMediaRepository>().cachedPresentations(mediaIds,type,language)
    @Throws(Exception::class)
    suspend fun extensionMetadata(mediaId: String, type: String, language: String): MediaItem? =
        if (ExtensionRuntimePolicy.userMetadataOnly) koin.get<com.torve.data.metadata.ExtensionMetadataRepository>().presentation(mediaId, type, language)
        else koin.get<com.torve.data.metadata.LocalizedMediaRepository>().presentation(mediaId, type, language, includeCast = true)
    @Throws(Exception::class)
    suspend fun selectedPresentation(mediaId: String, type: String, language: String): MediaItem? =
        if (ExtensionRuntimePolicy.userMetadataOnly) koin.get<com.torve.data.metadata.ExtensionMetadataRepository>().presentation(mediaId, type, language)
        else koin.get<com.torve.data.metadata.LocalizedMediaRepository>().presentation(mediaId, type, language, includeCast = true, refresh = true)
    @Throws(Exception::class)
    suspend fun personalCatalogueTrailer(item: MediaItem, language: String): String? =
        koin.get<UserIdProvider>().withPersonalDataScope {
            if (!ExtensionRuntimePolicy.userMetadataOnly || item.isContentPlaceholder || item.catalogueNotice != null ||
                koin.get<com.torve.data.metadata.TmdbUserCredentials>().read() == null) return@withPersonalDataScope null
            val expectedOwner = owner()
            withTimeoutOrNull(6_000) {
                koin.get<com.torve.data.metadata.TmdbApiClient>(named("personalAiTmdbApi")).personalTrailer(item, language)
            }?.takeIf { expectedOwner == owner() }
        }
    @Throws(Exception::class)
    suspend fun catalogueRatings(seedJSON: String, language: String): String =
        koin.get<UserIdProvider>().withPersonalDataScope {
            val seed = AppleCatalogueDetail.decode(seedJSON)
            if (ExtensionRuntimePolicy.userMetadataOnly) AppleCatalogueDetail.encode(
                koin.get<com.torve.data.metadata.ExtensionMetadataRepository>().ratings(seed, language))
            else seedJSON
        }
    @Throws(Exception::class)
    suspend fun catalogueDetail(seedJSON: String, language: String): String =
        koin.get<UserIdProvider>().withPersonalDataScope {
            val seed = AppleCatalogueDetail.decode(seedJSON)
            if (ExtensionRuntimePolicy.userMetadataOnly) return@withPersonalDataScope AppleCatalogueDetail.encode(
                koin.get<com.torve.data.metadata.ExtensionMetadataRepository>().resolve(seed, language))
            val item = kotlinx.coroutines.withTimeoutOrNull(30_000) {
                AppleCatalogueDetail.resolve(seed, koin.get<com.torve.domain.repository.AddonRepository>().getEnabledAddons(),
                    fetchMeta = { addon, type, id ->
                        kotlinx.coroutines.withTimeoutOrNull(8_000) {
                            koin.get<StremioAddonClient>().fetchMeta(addon.manifestUrl.removeSuffix("/manifest.json").trimEnd('/'), type, id).meta
                        }
                    }, enrich = { supplied ->
                        val type = if (supplied.type == MediaType.SERIES) "tv" else "movie"
                        // Publish the detail as soon as it arrives. The detail
                        // model independently loads the user's selected season.
                        if (ExtensionRuntimePolicy.userMetadataOnly) null else extensionMetadata(supplied.tmdbId?.toString() ?: supplied.id, type, language)
                    }, nativeFirst = koin.get<com.torve.data.metadata.TmdbApiClient>().usesTorveBackend)
            } ?: seed
            AppleCatalogueDetail.encode(item)
        }
    /** Public cast metadata for the focused Search preview; does not open a detail page. */
    @Throws(Exception::class)
    suspend fun previewCast(mediaId: String, type: String): List<CastMember> {
        val id = AppleDetailNavigation.catalogId(mediaId) ?: return emptyList()
        if (type != "movie" && type != "tv") return emptyList()
        return koin.get<MetadataRepository>().getDetail(type, id).cast.distinctBy { it.id }.take(4)
    }
    @Throws(Exception::class)
    suspend fun mediaArtwork(mediaId: String, type: String, landscape: Boolean, language: String): List<String> {
        if (type != "movie" && type != "tv") return emptyList()
        val metadata = koin.get<MetadataRepository>()
        val id = AppleDetailNavigation.catalogId(mediaId)
            ?: mediaId.extractImdbIdOrNull()?.let { metadata.findByImdbId(it, type)?.tmdbId }
            ?: return emptyList()
        val item = try { metadata.getPresentation(type, id, language) }
            catch (e: com.torve.data.metadata.MetadataHttpException) { if (e.statusCode == 404) return emptyList() else throw e }
        val primary = if (landscape) item?.backdropUrl else item?.posterUrl
        val secondary = if (landscape) item?.posterUrl else item?.backdropUrl
        val alternatives = metadata.getArtworkCandidates(type, id, landscape, language)
        return (listOfNotNull(primary) + alternatives + listOfNotNull(secondary)).filter { it.isNotBlank() }.distinct()
    }
    private companion object { val traktLock = Mutex(); val alertLock = Mutex() }
    val settingsChanges get() = koin.get<com.torve.presentation.settings.SettingsRefreshNotifier>().events
    @Throws(Exception::class)
    suspend fun connectionAlerts(): AppleConnectionAlertPreferences = koin.get<UserIdProvider>().withPersonalDataScope {
        val prefs = koin.get<com.torve.domain.repository.PreferencesRepository>()
        decodeConnectionAlertPreferences(prefs.getString(KEY_CONNECTION_ALERTS_ENABLED), prefs.getString(KEY_CONNECTION_ALERT_MUTED_CATEGORIES))
    }
    @Throws(Exception::class)
    suspend fun setConnectionAlertsEnabled(enabled: Boolean) = koin.get<UserIdProvider>().withPersonalDataScope {
        koin.get<com.torve.domain.repository.PreferencesRepository>().setString(KEY_CONNECTION_ALERTS_ENABLED, enabled.toString())
    }
    @Throws(Exception::class)
    suspend fun setConnectionAlert(category: String, enabled: Boolean) = koin.get<UserIdProvider>().withPersonalDataScope { alertLock.withLock {
        require(com.torve.domain.providerhealth.ProviderHealthCategory.entries.any { it.name == category })
        val prefs = koin.get<com.torve.domain.repository.PreferencesRepository>()
        val current = decodeConnectionAlertPreferences(null, prefs.getString(KEY_CONNECTION_ALERT_MUTED_CATEGORIES)).mutedCategories.toSet()
        val muted = if (enabled) current - category else current + category
        prefs.setString(KEY_CONNECTION_ALERT_MUTED_CATEGORIES, kotlinx.serialization.json.Json.encodeToString(muted.sorted()))
    } }
    fun cardStyle(state: SettingsUiState): CardStyle = resolveAppleCardStyle(state)
    fun editCardPreset(presetId: String, field: String, value: String) {
        val settings = koin.get<SettingsViewModel>()
        val style = settings.state.value.cardStylePresets.firstOrNull { it.presetId == presetId }?.cardStyle ?: return
        settings.updateCardStylePreset(presetId, editAppleCardStyle(style, field, value))
    }
    fun setHomeRowPreset(key: String, presetId: String) {
        val home = koin.get<com.torve.presentation.home.HomeViewModel>()
        val id = presetId.takeUnless { it.isBlank() || it == "global" }
        if (key.startsWith("custom:")) home.updateCustomSectionPreset(key.removePrefix("custom:"), id)
        else HomeSection.entries.firstOrNull { "section:${it.name}" == key }?.let { home.updateSectionPreset(it, id) }
    }
    fun moveHomeRow(key: String, direction: Int) {
        val home = koin.get<com.torve.presentation.home.HomeViewModel>()
        val keys = (home.homeLayoutOrder.value + home.sectionConfigs.value.sortedBy { it.order }.map { "section:${it.section.name}" } +
            home.customSections.value.sortedBy { it.order }.map { "custom:${it.id}" }).distinct().toMutableList()
        val index = keys.indexOf(key); val target = index + direction.coerceIn(-1, 1)
        if (index < 0 || target !in keys.indices) return
        keys.add(target, keys.removeAt(index)); home.updateHomeLayoutOrder(keys)
    }
    fun saveCustomHomeRow(id: String, title: String, type: String, sort: String, genres: List<Int>, minimum: Float, from: Int, to: Int, presetId: String, generated: CustomSectionFilters?) {
        val home = koin.get<com.torve.presentation.home.HomeViewModel>()
        if (title.isBlank() || type !in listOf("movie", "tv", "both") || (from > 0 && to > 0 && from > to)) return
        val existing = home.customSections.value.firstOrNull { it.id == id }
        val filters = (generated ?: existing?.filters ?: CustomSectionFilters()).copy(genreIds = genres.filter { it > 0 }.distinct(), sortBy = if (type == "tv" && sort == "primary_release_date.desc") "first_air_date.desc" else sort,
            minRating = minimum.takeIf { it in 0.1f..10f }, yearFrom = from.takeIf { it > 0 }, yearTo = to.takeIf { it > 0 })
        val row = CustomSection(id, title.trim(), type, filters, existing?.order ?: home.customSections.value.size, existing?.enabled ?: true,
            presetId.takeUnless { it.isBlank() || it == "global" })
        if (existing == null) home.addCustomSection(row) else home.updateCustomSection(row)
    }
    fun cardStyleForPreset(state: SettingsUiState, presetId: String?): CardStyle =
        resolveAppleCardStyle(state, presetId)
    fun presetWidth(state: com.torve.presentation.settings.SettingsUiState, presetId: String?): Int =
        cardStyleForPreset(state, presetId).size.resolvedWidthDp()
    fun presetAspect(state: com.torve.presentation.settings.SettingsUiState, presetId: String?): Float =
        cardStyleForPreset(state, presetId).size.resolvedAspectRatio()
    // The card checks its resolved style before requesting IMDb. Use that
    // exact snapshot when rendering, even while a profile is changing.
    fun ratingsForStyle(item: MediaItem, style: CardStyle): List<AppleTvRating> =
        displayAppleRatings(item, style.ratingPrefs, false)
    fun retainHomeShelf(key: String, title: String, items: List<MediaItem>) {
        com.torve.presentation.seeall.SeeAllViewModel.pendingItems[key] = title to items
    }
    fun cardWidth(state: com.torve.presentation.settings.SettingsUiState): Int = cardStyle(state).size.resolvedWidthDp()
    fun cardAspect(state: com.torve.presentation.settings.SettingsUiState): Float = cardStyle(state).size.resolvedAspectRatio()
    fun ratings(item: MediaItem, detail: Boolean): List<AppleTvRating> = displayAppleRatings(item,
        appleRatingPreferences(koin.get<SettingsViewModel>().state.value, detail), detail)
    @Throws(Exception::class)
    suspend fun upcomingNotifications() = koin.get<UserIdProvider>().withPersonalDataScope {
        if (koin.get<com.torve.domain.repository.PreferencesRepository>().getString(com.torve.presentation.calendar.CalendarViewModel.KEY_EPISODE_NOTIFICATIONS_ENABLED) != "true") emptyList()
        else koin.get<com.torve.data.trakt.api.TraktAuthorizedApi>().getCalendarCached(7).episodes
    }
    fun owner(): String = koin.get<UserIdProvider>().currentDataUserId()
    /** Stable across refresh spinners, but changes with profile rules or access policy. */
    fun catalogueContentBoundary(): String {
        val filter = koin.get<com.torve.presentation.contentpolicy.ContentPolicyFilter>()
        val policy = koin.get<com.torve.data.contentpolicy.ContentPolicyRepository>().state.value
        return filter.profileOwnerKey() + "|" + policy.copy(isLoading = false, lastError = null).hashCode()
    }
    fun canManageContinueWatching(): Boolean = koin.get<UserIdProvider>().isSignedIn()
    fun continueWatchingBoundaries(): kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.merge(
        koin.get<com.torve.presentation.contentpolicy.ContentPolicyFilter>().profileOwners().distinctUntilChanged().map { Unit },
        koin.get<com.torve.data.contentpolicy.ContentPolicyRepository>().state.map { Unit },
    )
    @Throws(Exception::class)
    suspend fun continueWatchingProgress(expectedOwner: String): List<WatchProgress> =
        koin.get<UserIdProvider>().withPersonalDataScope {
            check(owner() == expectedOwner) { "The active profile changed" }
            val filter = koin.get<com.torve.presentation.contentpolicy.ContentPolicyFilter>()
            filter.awaitProfileBoundary()
            val local = koin.get<com.torve.domain.repository.WatchProgressRepository>().getInProgress(100)
            val overlay = try {
                koin.get<com.torve.domain.integrations.LibraryOverlayService>().getContinueWatching(100)
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { emptyList() }
            check(owner() == expectedOwner) { "The active profile changed" }
            filter.filterWatchProgress(
                policy = koin.get<com.torve.data.contentpolicy.ContentPolicyRepository>().state.value,
                context = ContentAccessContext.HISTORY_DERIVED,
                items = (local + overlay).sortedByDescending { it.updatedAt }
                    .distinctBy { "${it.mediaType.name}:${it.mediaId}" },
            ).items
        }
    @Throws(Exception::class)
    suspend fun continueWatchingHidden(item: MediaItem, expectedOwner: String): Boolean =
        koin.get<UserIdProvider>().withPersonalDataScope {
            check(owner() == expectedOwner) { "The active profile changed" }
            item.isHiddenFromContinueWatching(koin.get<com.torve.domain.repository.WatchProgressRepository>().getContinueWatchingHiddenKeys())
        }
    @Throws(Exception::class)
    suspend fun setContinueWatchingHidden(item: MediaItem, hidden: Boolean, expectedOwner: String) =
        koin.get<UserIdProvider>().withPersonalDataScope {
            check(owner() == expectedOwner) { "The active profile changed" }
            koin.get<com.torve.domain.repository.WatchProgressRepository>().setContinueWatchingHidden(item, hidden)
        }
    /** Read installed providers only in the account that opened the connection page. */
    @Throws(Exception::class)
    suspend fun playbackExtensions(expectedOwner: String): List<InstalledAddon> =
        koin.get<UserIdProvider>().withPersonalDataScope {
            if (owner() != expectedOwner) emptyList()
            else koin.get<com.torve.domain.repository.AddonRepository>().getEnabledAddons()
        }
    /** Local identity and catalogue choices are ready without waiting for backend health/auth. */
    @Throws(Exception::class)
    suspend fun prepareLocalSession(): com.torve.data.auth.AuthUser? {
        val user = koin.get<com.torve.data.auth.AuthClient>().restoreCachedSessionUser()
        koin.get<SettingsViewModel>().refreshSettings()
        return user
    }
    @Throws(Exception::class)
    suspend fun hasPlaybackSources(): Boolean = koin.get<com.torve.domain.repository.AddonRepository>()
        .getEnabledAddons().any { it.canResolveStreams() } ||
        koin.getOrNull<com.torve.data.usenet.NativeUsenetSources>()?.hasSources() == true
    @Throws(Exception::class)
    suspend fun catalogLibraryAvailability(item: MediaItem): AppleCatalogLibraryAvailability? {
        val ids = koin.get<UserIdProvider>()
        val owner = ids.currentDataUserId()
        return ids.withPersonalDataScope {
            val copies = jellyfinAvailability(item)
            if (ids.currentDataUserId() != owner) return@withPersonalDataScope null
            AppleCatalogLibraryAvailability(copies?.playableKeys.orEmpty(), hasPlaybackSources(), copies?.complete == true)
        }
    }

    @Throws(Exception::class)
    suspend fun jellyfinAvailability(item: MediaItem) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (!canOpenExternalLibrary()) null
        else koin.get<com.torve.data.integrations.JellyfinLibraryOverlayService>().catalogAvailability(item)
            .takeIf { canOpenExternalLibrary() }
    }

    @Throws(Exception::class)
    suspend fun libraryServerPlaybackOptions(item: MediaItem, season: Int?, episode: Int?,
        provider: String, serverUrl: String?) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (!canOpenExternalLibrary()) return@withPersonalDataScope emptyList()
        val routes = when (provider) {
            "Jellyfin" -> koin.get<com.torve.data.integrations.JellyfinLibraryOverlayService>().serverPlaybackOptions(item, season, episode, serverUrl)
            "Emby" -> koin.get<com.torve.data.integrations.EmbyLibrary>().serverPlaybackOptions(item, season, episode, serverUrl)
            else -> emptyList()
        }
        routes.takeIf { canOpenExternalLibrary() }.orEmpty()
    }

    fun stageLibraryServerPlayback(route: com.torve.data.integrations.LibraryServerPlayback, expectedOwner: String): Boolean {
        if (owner() != expectedOwner || !canOpenExternalLibrary()) return false
        val settings = koin.get<SettingsViewModel>().state.value
        val current = when (route.provider) {
            "Jellyfin" -> settings.jellyfinConfigured &&
                (settings.jellyfinServers.any { it.url == route.server.url } ||
                    com.torve.data.integrations.normalizeLibraryServerUrl(settings.jellyfinServerUrl) == route.server.url)
            "Emby" -> settings.embyServers.any { it.url == route.server.url }
            else -> false
        }
        if (!current) return false
        com.torve.presentation.lanlibrary.PendingLanPlaybackHandoff.stageExact(route.url, route.headers)
        return true
    }

    private suspend fun preferredVersionUrl(item: MediaItem, season: Int?, episode: Int?, provider: String): String? {
        val owner = owner()
        val state = koin.get<SettingsViewModel>().state.value
        if (state.personalDataUserId != owner || state.watchNowQuality.preferred == 0 || !canOpenExternalLibrary()) return null
        val route = koin.get<com.torve.data.integrations.ServerLibrary>()
            .preferredPlayback(item, season, episode, provider, state.watchNowQuality, true) ?: return null
        return route.url.takeIf { stageServerLibraryPlayback(route, owner) }
    }

    @Throws(Exception::class)
    suspend fun prepareLibraryServerPlayback(item: MediaItem, season: Int?, episode: Int?, provider: String, serverUrl: String?): String? {
        val owner = owner()
        if (serverUrl == null) preferredVersionUrl(item, season, episode, provider)?.let { return it }
        val route = libraryServerPlaybackOptions(item, season, episode, provider, serverUrl).firstOrNull() ?: return null
        return route.url.takeIf { stageLibraryServerPlayback(route, owner) }
    }

    fun canOpenExternalLibrary(): Boolean {
        val state = koin.get<com.torve.data.profile.FamilyControls>().state.value
        // The external service applies its own permissions after the handoff.
        return state.loaded && !state.needsUnlock && !state.isKids
    }
    @Throws(Exception::class)
    suspend fun plexLibrarySections(serverUrl: String?) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (canOpenExternalLibrary()) koin.get<PlexLibraryOverlayService>().librarySections(serverUrl) else null
    }
    @Throws(Exception::class)
    suspend fun embyLibraryPage(serverUrl: String, parentId: String?, offset: Int) =
        koin.get<com.torve.data.integrations.EmbyLibrary>().libraryPage(serverUrl, parentId, offset)
    @Throws(Exception::class)
    suspend fun embyLibraryPlayback(serverUrl: String, itemId: String) =
        koin.get<com.torve.data.integrations.EmbyLibrary>().libraryPlayback(serverUrl, itemId)
    @Throws(Exception::class)
    suspend fun plexLibraryPage(section: String, offset: Int, serverUrl: String?) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (canOpenExternalLibrary()) koin.get<PlexLibraryOverlayService>().libraryPage(section, offset, serverUrl) else null
    }
    @Throws(Exception::class)
    suspend fun plexLibraryChildren(parentId: String, offset: Int, serverUrl: String?) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (canOpenExternalLibrary()) koin.get<PlexLibraryOverlayService>().libraryChildren(parentId, offset, serverUrl) else null
    }
    @Throws(Exception::class)
    suspend fun plexLibraryDetail(ratingKey: String, serverUrl: String?) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (!canOpenExternalLibrary()) return@withPersonalDataScope null
        koin.get<PlexLibraryOverlayService>().libraryDetail(ratingKey, serverUrl).takeIf { canOpenExternalLibrary() }
    }
    @Throws(Exception::class)
    suspend fun plexLibraryEnrichment(seed: MediaItem, language: String): MediaItem? = koin.get<UserIdProvider>().withPersonalDataScope {
        if (!canOpenExternalLibrary() || seed.imdbId == null && seed.tmdbId == null) return@withPersonalDataScope null
        val result = AppleCatalogueDetail.decode(catalogueDetail(AppleCatalogueDetail.encode(seed), language))
        result.takeIf { canOpenExternalLibrary() && it.id == seed.id && it.type == seed.type &&
            (seed.imdbId == null || it.imdbId == null || seed.imdbId == it.imdbId) &&
            (seed.tmdbId == null || it.tmdbId == null || seed.tmdbId == it.tmdbId) }
    }
    @Throws(Exception::class)
    suspend fun plexLibraryRate(ratingKey: String, rating: Int?, serverUrl: String?) = koin.get<UserIdProvider>().withPersonalDataScope {
        check(canOpenExternalLibrary()) { "Plex is unavailable for this profile." }
        check(koin.get<PlexLibraryOverlayService>().setLibraryRating(ratingKey, rating, serverUrl)) { "Plex is unavailable." }
    }
    @Throws(Exception::class)
    suspend fun plexLibraryWatched(ratingKey: String, watched: Boolean, serverUrl: String?) = koin.get<UserIdProvider>().withPersonalDataScope {
        check(canOpenExternalLibrary()) { "Plex is unavailable for this profile." }
        check(koin.get<PlexLibraryOverlayService>().setLibraryWatched(ratingKey, watched, serverUrl)) { "Plex is unavailable." }
    }
    @Throws(Exception::class)
    suspend fun plexAvailability(item: MediaItem, season: Int, episodes: List<Int>) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (canOpenExternalLibrary()) koin.get<PlexLibraryOverlayService>().catalogAvailability(item, season, episodes) else null
    }
    @Throws(Exception::class)
    suspend fun plexCatalogMatch(item: MediaItem) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (!canOpenExternalLibrary() || item.isContentPlaceholder || item.isStubDetail || item.catalogueNotice != null) return@withPersonalDataScope null
        koin.get<PlexLibraryOverlayService>().catalogMatch(item).takeIf { canOpenExternalLibrary() }
    }
    @Throws(Exception::class)
    suspend fun plexMovieAudioLanguages(item: MediaItem, match: PlexCatalogMatch): List<String>? =
        koin.get<UserIdProvider>().withPersonalDataScope {
            if (!canOpenExternalLibrary() || item.type != MediaType.MOVIE) return@withPersonalDataScope null
            koin.get<PlexLibraryOverlayService>().catalogAudioLanguages(item, match, null, null)
                .takeIf { canOpenExternalLibrary() }
        }
    @Throws(Exception::class)
    suspend fun plexSeasonAvailability(
        item: MediaItem, match: PlexCatalogMatch, season: Int, episodeNumbers: List<Int>,
    ): List<ApplePlexEpisodeAvailability> = koin.get<UserIdProvider>().withPersonalDataScope {
        if (!canOpenExternalLibrary()) return@withPersonalDataScope emptyList()
        val verified = koin.get<PlexLibraryOverlayService>().catalogSeasonAudioLanguages(
            item, match, season, episodeNumbers.toSet(),
        )
        if (!canOpenExternalLibrary()) return@withPersonalDataScope emptyList()
        verified.orEmpty().map { (number, audioLanguages) -> ApplePlexEpisodeAvailability(number, audioLanguages) }
    }
    @Throws(Exception::class)
    suspend fun plexCatalogPlayback(item: MediaItem, match: com.torve.data.integrations.PlexCatalogMatch?, season: Int?, episode: Int?) =
        koin.get<UserIdProvider>().withPersonalDataScope {
            if (!canOpenExternalLibrary() || item.isContentPlaceholder || item.isStubDetail || item.catalogueNotice != null) return@withPersonalDataScope null
            val client = koin.get<com.torve.domain.device.DeviceIdProvider>().getDeviceId()
            koin.get<com.torve.data.integrations.PlexLibraryOverlayService>().catalogPlayback(item, match, season, episode, client)
                .takeIf { canOpenExternalLibrary() }
        }
    @Throws(Exception::class)
    suspend fun plexLibraryPlayback(ratingKey: String, serverUrl: String?) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (!canOpenExternalLibrary()) return@withPersonalDataScope null
        val client = koin.get<com.torve.domain.device.DeviceIdProvider>().getDeviceId()
        koin.get<PlexLibraryOverlayService>().libraryPlayback(ratingKey, client, serverUrl).takeIf { canOpenExternalLibrary() }
    }
    @Throws(Exception::class)
    suspend fun plexLibraryPlaybackWithTracks(ratingKey: String, serverUrl: String?, audioId: String?, subtitleId: String?) =
        koin.get<UserIdProvider>().withPersonalDataScope {
            if (!canOpenExternalLibrary()) return@withPersonalDataScope null
            val client = koin.get<com.torve.domain.device.DeviceIdProvider>().getDeviceId()
            koin.get<PlexLibraryOverlayService>().libraryPlaybackWithTracks(ratingKey, client, serverUrl, audioId, subtitleId)
                .takeIf { canOpenExternalLibrary() }
        }
    @Throws(Exception::class)
    suspend fun plexPlaybackOptions(item: MediaItem, match: PlexCatalogMatch?, season: Int?, episode: Int?, preferNativeHdr10: Boolean) =
        koin.get<UserIdProvider>().withPersonalDataScope {
            if (!canOpenExternalLibrary() || item.isContentPlaceholder || item.isStubDetail || item.catalogueNotice != null) return@withPersonalDataScope emptyList()
            val client = koin.get<com.torve.domain.device.DeviceIdProvider>().getDeviceId()
            koin.get<PlexLibraryOverlayService>().catalogPlaybackOptions(item, match, season, episode, client, preferNativeHdr10)
                .takeIf { canOpenExternalLibrary() }.orEmpty()
        }

    @Throws(Exception::class)
    suspend fun preparePlexPlayback(item: MediaItem, season: Int?, episode: Int?, serverUrl: String?): String? =
        koin.get<UserIdProvider>().withPersonalDataScope {
            if (!canOpenExternalLibrary() || item.isContentPlaceholder || item.isStubDetail || item.catalogueNotice != null) return@withPersonalDataScope null
            val owner = owner()
            val service = koin.get<PlexLibraryOverlayService>()
            val client = koin.get<com.torve.domain.device.DeviceIdProvider>().getDeviceId()
            if (serverUrl == null) preferredVersionUrl(item, season, episode, "plex")?.let { return@withPersonalDataScope it }
            val route = if (serverUrl == null) service.catalogPlayback(item, null, season, episode, client)
            else service.catalogPlaybackOnServer(item, null, season, episode, client, serverUrl)
            route?.url?.takeIf { stagePlexPlayback(route, owner) }
        }
    fun stageServerLibraryPlayback(route: com.torve.data.integrations.ServerLibraryPlayback, expectedOwner: String): Boolean {
        if (owner() != expectedOwner || !canOpenExternalLibrary()) return false
        val settings = koin.get<SettingsViewModel>().state.value
        val current = when (route.connection.provider) {
            "plex" -> settings.plexServers.any { it.url == route.connection.url }
            "jellyfin" -> settings.jellyfinConfigured && (settings.jellyfinServers.any { it.url == route.connection.url } ||
                com.torve.data.integrations.normalizeLibraryServerUrl(settings.jellyfinServerUrl) == route.connection.url)
            "emby" -> settings.embyServers.any { it.url == route.connection.url }
            else -> false
        }
        if (!current) return false
        com.torve.presentation.lanlibrary.PendingLanPlaybackHandoff.stageExact(route.url, route.requestHeadersForPlayer(),
            route.nativeFallback, isPlexUhd = route.isPlexUhd, qualityPlan = route.qualityPlan)
        return true
    }
    fun stagePlexPlayback(route: com.torve.data.integrations.PlexMediaPlayback, expectedOwner: String): Boolean {
        if (owner() != expectedOwner || !canOpenExternalLibrary() ||
            koin.get<SettingsViewModel>().state.value.plexServers.none { it.url == route.server.url }) return false
        com.torve.presentation.lanlibrary.PendingLanPlaybackHandoff.stageExact(route.url, route.headers,
            route.nativeFallback, isPlexUhd = route.isUhd, qualityPlan = route.qualityPlan)
        return true
    }
    private val seerrGuests get() = koin.get<com.torve.data.integrations.SeerrGuestRequests>()
    @Throws(Exception::class)
    suspend fun seerrGuestProvider(site: String): com.torve.data.integrations.SeerrGuestProvider {
        check(canOpenExternalLibrary()) { "Seerr is unavailable for this profile." }
        return seerrGuests.provider(site)
    }

    @Throws(Exception::class)
    suspend fun seerrGuestSignInMethod(site: String): com.torve.data.integrations.SeerrGuestSignInMethod {
        check(canOpenExternalLibrary()) { "Seerr is unavailable for this profile." }
        return seerrGuests.preferredSignInMethod(site)
    }

    @Throws(Exception::class)
    suspend fun signInToSeerrWithJellyfin(site: String, username: String, password: String, expectedOwner: String) {
        koin.get<UserIdProvider>().withPersonalDataScope {
            check(owner() == expectedOwner && canOpenExternalLibrary()) { "Seerr is unavailable for this profile." }
            seerrGuests.signInWithJellyfin(site, username, password)
        }
    }

    @Throws(Exception::class)
    suspend fun signInToSeerrWithCredentials(site: String, provider: com.torve.data.integrations.SeerrGuestProvider,
        username: String, password: String, expectedOwner: String) {
        koin.get<UserIdProvider>().withPersonalDataScope {
            check(owner() == expectedOwner && canOpenExternalLibrary()) { "Seerr is unavailable for this profile." }
            seerrGuests.signInWithCredentials(site, provider, username, password)
        }
    }

    @Throws(Exception::class)
    suspend fun signInToSeerrWithPassword(site: String, method: com.torve.data.integrations.SeerrGuestSignInMethod,
        account: String, password: String, expectedOwner: String) {
        koin.get<UserIdProvider>().withPersonalDataScope {
            check(owner() == expectedOwner && canOpenExternalLibrary()) { "Seerr is unavailable for this profile." }
            seerrGuests.signInWithPassword(site, method, account, password)
        }
    }

    @Throws(Exception::class)
    suspend fun embyAvailability(item: MediaItem) = koin.get<com.torve.data.integrations.EmbyLibrary>().availability(item)

    @Throws(Exception::class)
    suspend fun beginSeerrGuestSignIn(site: String): com.torve.data.integrations.SeerrGuestSignIn {
        check(canOpenExternalLibrary()) { "Seerr is unavailable for this profile." }
        return seerrGuests.startSignIn(site, koin.get<com.torve.domain.device.DeviceIdProvider>().getDeviceId())
    }
    @Throws(Exception::class)
    suspend fun finishSeerrGuestSignIn(attempt: com.torve.data.integrations.SeerrGuestSignIn) {
        check(canOpenExternalLibrary()) { "Seerr is unavailable for this profile." }
        seerrGuests.finishSignIn(attempt)
    }
    @Throws(Exception::class)
    suspend fun seerrGuestSignedIn(site: String): Boolean = canOpenExternalLibrary() && seerrGuests.signedIn(site)
    @Throws(Exception::class)
    suspend fun seerrGuestSignOut(site: String) = seerrGuests.signOut(site)
    @Throws(Exception::class)
    suspend fun submitSeerrGuestRequest(site: String, item: MediaItem, season: Int): com.torve.data.integrations.SeerrGuestRequest {
        check(canOpenExternalLibrary() && !item.isContentPlaceholder && !item.isStubDetail && item.catalogueNotice == null) {
            "This title can’t be requested on this profile."
        }
        return seerrGuests.submit(site, item, season)
    }
    @Throws(Exception::class)
    suspend fun seerrGuestRequests() = if (canOpenExternalLibrary()) seerrGuests.requests() else emptyList()
    @Throws(Exception::class)
    suspend fun checkSeerrGuestRequests(expectedOwner: String) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (owner() == expectedOwner && canOpenExternalLibrary()) seerrGuests.checkPending() else emptyList()
    }
    @Throws(Exception::class)
    suspend fun acknowledgeSeerrGuestRequest(key: String, expectedOwner: String) = koin.get<UserIdProvider>().withPersonalDataScope {
        if (owner() == expectedOwner) seerrGuests.acknowledge(key)
    }
    @Throws(Exception::class)
    suspend fun playbackPreferences(key: String, expectedOwner: String): AppleContentPlaybackPreferences? {
        val ids = koin.get<UserIdProvider>()
        if (ids.currentDataUserId() != expectedOwner || !ApplePlaybackPreferencePolicy.validKey(key)) return null
        return ids.withPersonalDataScope {
            val prefs = koin.get<com.torve.domain.repository.PreferencesRepository>()
            ApplePlaybackPreferencePolicy.read(prefs.getString(key), prefs.getString("${key}_tracks"))
        }
    }
    @Throws(Exception::class)
    suspend fun savePlaybackPreferences(key: String, expectedOwner: String, delay: Int, speed: Double, picture: String,
                                        audio: String?, subtitle: String?, subtitlesEnabled: Boolean) {
        val ids = koin.get<UserIdProvider>()
        if (ids.currentDataUserId() != expectedOwner || !ApplePlaybackPreferencePolicy.validKey(key)) return
        ids.withPersonalDataScope {
            val prefs = koin.get<com.torve.domain.repository.PreferencesRepository>()
            prefs.setString(key, ApplePlaybackPreferencePolicy.playbackValue(delay, speed, picture))
            prefs.setString("${key}_tracks", ApplePlaybackPreferencePolicy.tracksValue(audio, subtitle, subtitlesEnabled))
        }
    }
    fun consumePlaybackSource(url: String): com.torve.presentation.lanlibrary.LanPlaybackSource? =
        com.torve.data.replays.PendingReplayHeaders.value.consume(owner(), url)?.let { com.torve.presentation.lanlibrary.LanPlaybackSource(it) }
            ?: com.torve.presentation.lanlibrary.PendingLanPlaybackHandoff.consumeSource(url)
    fun peekPlaybackHeaders(url: String): Map<String, String> =
        com.torve.data.replays.PendingReplayHeaders.value.peek(owner(), url)
            ?: com.torve.presentation.lanlibrary.PendingLanPlaybackHandoff.peekFor(url).orEmpty()
    fun channelPlaybackRequest(channel: Channel) = com.torve.domain.player.ChannelPlaybackRequestPolicy.request(channel)
    @Throws(Exception::class)
    suspend fun vodCategories(playlistId: String, type: ChannelContentType): List<ChannelCategory> {
        require(type == ChannelContentType.VOD_MOVIE || type == ChannelContentType.VOD_SERIES)
        return koin.get<UserIdProvider>().withPersonalDataScope {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                AppleVodCatalogPolicy.categories(
                    koin.get<com.torve.domain.repository.ChannelRepository>().getVodCategoryTypeCounts(playlistId), type)
            }
        }
    }
    @Throws(Exception::class)
    suspend fun vodItems(playlistId: String, category: String, type: ChannelContentType, limit: Int): List<Channel> {
        require(type == ChannelContentType.VOD_MOVIE || type == ChannelContentType.VOD_SERIES)
        return koin.get<UserIdProvider>().withPersonalDataScope {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                koin.get<com.torve.domain.repository.ChannelRepository>()
                    .getChannelsForCategoryContentType(playlistId, category, type, limit.coerceAtLeast(1))
            }
        }
    }
    @Throws(Exception::class)
    suspend fun vodEpisodes(series: Channel): List<Channel> = koin.get<UserIdProvider>().withPersonalDataScope {
        require(series.contentType == ChannelContentType.VOD_SERIES)
        koin.get<com.torve.domain.repository.ChannelRepository>().getVodSeriesEpisodes(series)
    }
    @Throws(Exception::class)
    suspend fun jellyfinPlayback(itemId: String): String? {
        val ids = koin.get<UserIdProvider>()
        val owner = ids.currentDataUserId()
        return ids.withPersonalDataScope {
            val route = koin.get<com.torve.data.integrations.JellyfinLibraryOverlayService>().buildAuthenticatedStream(itemId)
                ?: return@withPersonalDataScope null
            if (ids.currentDataUserId() != owner) return@withPersonalDataScope null
            com.torve.presentation.lanlibrary.PendingLanPlaybackHandoff.stage(route)
            route.url
        }
    }
    fun playbackSegments(sessions: ApplePlaybackSessions, token: String): ApplePlaybackSegments =
        ApplePlaybackSegments(koin.get(), sessions, token, koin.get()) { koin.get<SettingsViewModel>().state.value }
    fun sourceRecovery(sessions: ApplePlaybackSessions, token: String): AppleSourceRecovery =
        AppleSourceRecovery(koin.get(), sessions, token, koin.get(),
            { koin.get<SettingsViewModel>().buildStreamPreferences() }, { koin.get<SettingsViewModel>().getDebridAccounts() })
    @Throws(Exception::class)
    suspend fun pairings(): List<com.torve.data.pairing.PairedDeviceDto> {
        val auth = koin.get<com.torve.data.auth.AuthClient>()
        val token = auth.getValidAccessToken() ?: return emptyList()
        val pairings = koin.get<com.torve.data.pairing.PairingApi>().listPairings(token).pairings
        val devices = koin.get<com.torve.data.device.DeviceApi>().getDevices(token).devices
        return resolvePairedDevicePeers(pairings, devices, auth.currentDeviceRegistration().installation_id, auth.getServerDeviceId())
    }
    @Throws(Exception::class)
    suspend fun claimPair(code: String, signIn: Boolean): String {
        val auth = koin.get<com.torve.data.auth.AuthClient>()
        val token = auth.getValidAccessToken() ?: error("Sign in to Torve before pairing devices.")
        val api = koin.get<com.torve.data.pairing.PairingApi>()
        return if (signIn) api.claimSigninCode(token, code).status
        else api.claimPairingCode(token, code, auth.currentDeviceRegistration()).status
    }
    @Throws(Exception::class)
    suspend fun revokePair(id: String) {
        val token = koin.get<com.torve.data.auth.AuthClient>().getValidAccessToken() ?: error("Sign in first.")
        koin.get<com.torve.data.pairing.PairingApi>().revokePairing(token, id)
    }
    @Throws(Exception::class)
    suspend fun notificationsEnabled(): Boolean = koin.get<com.torve.domain.repository.PreferencesRepository>()
        .getString(com.torve.presentation.calendar.CalendarViewModel.KEY_EPISODE_NOTIFICATIONS_ENABLED) == "true"
    @Throws(Exception::class)
    suspend fun setNotifications(enabled: Boolean) = koin.get<com.torve.domain.repository.PreferencesRepository>()
        .setString(com.torve.presentation.calendar.CalendarViewModel.KEY_EPISODE_NOTIFICATIONS_ENABLED, enabled.toString())
    fun searchFilteredItems(items: List<com.torve.domain.model.MediaItem>, filter: SearchFilter): List<com.torve.domain.model.MediaItem> =
        filter.order(items.filter { filter.matches(it) })
    fun searchCertifications(type: String, country: String): List<String> = when (country) {
        "DE" -> listOf("0", "6", "12", "16", "18")
        "GB" -> listOf("U", "PG", "12", "12A", "15", "18")
        "FR" -> listOf("U", "10", "12", "16", "18")
        "AU" -> listOf("G", "PG", "M", "MA15+", "R18+")
        else -> if (type == "tv") listOf("TV-Y", "TV-Y7", "TV-G", "TV-PG", "TV-14", "TV-MA")
            else if (type == "movie") listOf("G", "PG", "PG-13", "R", "NC-17")
            else listOf("G", "PG", "PG-13", "R", "NC-17", "TV-Y", "TV-Y7", "TV-G", "TV-PG", "TV-14", "TV-MA")
    }
    fun searchGenres(type: String): List<com.torve.domain.model.Genre> = when (type) {
        "tv" -> com.torve.data.metadata.TmdbGenres.TV_GENRES
        "movie" -> com.torve.data.metadata.TmdbGenres.MOVIE_GENRES
        else -> com.torve.data.metadata.TmdbGenres.MOVIE_GENRES + com.torve.data.metadata.TmdbGenres.TV_GENRES
    }.map { com.torve.domain.model.Genre(it.key, it.value) }.sortedBy { it.name }
    fun searchFilterAdvanced(vm: SearchViewModel, type: String, imdb: Float, tmdb: Float, from: Int, to: Int, sort: String, genres: String, runtime: String, certification: String, country: String) {
        vm.applyFilter(SearchFilter(mediaType = type.takeIf { it == "movie" || it == "tv" },
            certification = certification.takeIf { it.isNotBlank() }, certificationCountry = country.takeIf { it in setOf("US", "DE", "GB", "FR", "AU") } ?: "US",
            genreIds = genres.split(',').mapNotNull { it.trim().toIntOrNull() }.distinct(),
            minImdbScore = imdb.takeIf { it > 0 }, minTmdbScore = tmdb.takeIf { it > 0 },
            yearFrom = from.takeIf { it > 0 }, yearTo = to.takeIf { it > 0 },
            runtimeFilter = com.torve.presentation.catalog.RuntimeFilter.entries.firstOrNull { it.name == runtime },
            sortBy = SortOption.entries.firstOrNull { it.name == sort } ?: SortOption.IMDB_SCORE_DESC))
    }
    fun searchFilter(vm: SearchViewModel, type: String, minimum: Float, from: Int, to: Int, sort: String) {
        vm.applyFilter(SearchFilter(mediaType = type.takeIf { it == "movie" || it == "tv" },
            minImdbScore = minimum.takeIf { it > 0 }, yearFrom = from.takeIf { it > 0 }, yearTo = to.takeIf { it > 0 },
            sortBy = SortOption.entries.firstOrNull { it.name == sort } ?: SortOption.IMDB_SCORE_DESC))
    }
    fun sortedSources(sources: List<ParsedStream>, mode: String, quality: String, cachedOnly: Boolean): List<ParsedStream> =
        sortStreamResults(sources.filter { (quality.isEmpty() || normalizedQuality(it.quality) == normalizedQuality(quality)) && (!cachedOnly || it.isCached) },
            StreamSortMode.entries.firstOrNull { it.name == mode } ?: StreamSortMode.DEFAULT)
    private fun normalizedQuality(value: String?) = when (value?.lowercase()?.trim()) {
        "4k", "uhd", "2160p" -> "2160p"
        "full hd", "fhd", "1080p" -> "1080p"
        "hd", "720p" -> "720p"
        else -> value?.lowercase()?.trim().orEmpty()
    }
    fun setAiProvider(name: String) {
        AiProvider.entries.firstOrNull { it.name == name }?.let { koin.get<SettingsViewModel>().setAiProvider(it) }
    }
    fun quality(maximum: Boolean, name: String) {
        val value = StreamQuality.entries.firstOrNull { it.name == name } ?: return
        if (maximum) koin.get<SettingsViewModel>().setMaxQuality(value) else koin.get<SettingsViewModel>().setMinQuality(value)
    }
    fun connectStreamProvider(name: String, key: String) {
        DebridServiceType.entries.firstOrNull { it.name == name }?.let { koin.get<SettingsViewModel>().connectDebridProviderWithApiKey(it, key) }
    }
    fun disconnectStreamProvider(name: String) {
        DebridServiceType.entries.firstOrNull { it.name == name }?.let { provider ->
            koin.get<SettingsViewModel>().apply { setDebridProvider(provider); disconnectDebrid() }
        }
    }
    fun saveProfile(vm: com.torve.presentation.profile.ProfileViewModel, id: String, name: String, rating: String, pin: String, changePin: Boolean) =
        vm.saveProfile(id, name, ContentRating.entries.firstOrNull { it.name == rating }, pin.takeIf { it.isNotBlank() }, changePin)
    fun seeAllSort(vm: com.torve.presentation.seeall.SeeAllViewModel, mode: String) {
        com.torve.presentation.seeall.SeeAllSortMode.entries.firstOrNull { it.name == mode }?.let(vm::setSortMode)
    }
    @Throws(Exception::class)
    suspend fun restore() = koin.get<com.torve.presentation.session.AccountSessionCoordinator>().restoreSession()
    @Throws(Exception::class)
    suspend fun foreground() = koin.get<com.torve.presentation.session.AccountSessionCoordinator>().onAppForeground()
    @Throws(Exception::class)
    suspend fun bootstrap() = koin.get<com.torve.presentation.session.AccountSessionCoordinator>().bootstrapAfterSignIn()
    @Throws(Exception::class)
    suspend fun syncTrakt(): Boolean = koin.get<UserIdProvider>().withPersonalDataScope { traktLock.withLock {
        if (!koin.get<SettingsViewModel>().isTraktConnected()) return@withLock false
        koin.get<com.torve.domain.repository.WatchlistRepository>().syncFromTrakt()
        koin.get<com.torve.domain.repository.WatchHistoryRepository>().syncFromTrakt()
        koin.get<com.torve.domain.repository.WatchProgressRepository>().syncFromTrakt()
        koin.get<com.torve.data.trakt.repo.TraktSyncRepository>().apply { syncRatingsFromTrakt(); flushPendingWrites() }
        true
    } }
    fun continueEpisode(sessions: ApplePlaybackSessions, token: String,
        detail: com.torve.presentation.detail.DetailViewModel, season: Int, episode: Int): Boolean {
        val item = detail.state.value.mediaItem ?: return false
        if (item.type != MediaType.SERIES) return false
        val request = sessions.consumeContinuation(token, item.id, season, episode) ?: return false
        detail.fetchStreamsForContinuation(season, episode, request.source)
        return true
    }

    @Throws(Exception::class)
    suspend fun nextEpisode(sessions: ApplePlaybackSessions, token: String): ApplePlaybackIdentity? {
        val identity = sessions.identity(token) ?: return null
        val season = identity.season ?: return null
        val episode = identity.episode ?: return null
        val id = identity.mediaId.extractTmdbIdOrNull() ?: return null
        val repo = koin.get<com.torve.domain.repository.MetadataRepository>()
        val item = repo.getDetail("tv", id) ?: return null
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
        for (number in item.seasons.filter { it.seasonNumber >= season }.sortedBy { it.seasonNumber }) {
            val detail = repo.getSeasonDetail(id, number.seasonNumber) ?: continue
            val next = detail.episodes.filter { it.episodeNumber > (if (number.seasonNumber == season) episode else 0) }
                .sortedBy { it.episodeNumber }.firstOrNull { !it.airDate.isNullOrBlank() && it.airDate!! <= today } ?: continue
            if (sessions.identity(token) == null) return null
            return identity.copy(season = number.seasonNumber, episode = next.episodeNumber)
        }
        return null
    }
    @Throws(Exception::class)
    suspend fun subtitles(sessions: ApplePlaybackSessions, token: String, language: String): List<com.torve.data.subtitles.OsSubtitleResult> {
        val identity = sessions.identity(token) ?: return emptyList()
        val client = koin.get<com.torve.data.subtitles.OpenSubtitlesClient>()
        if (!client.isConfiguredAsync()) return emptyList()
        val result = client.searchSubtitles(identity.imdbId, identity.season, identity.episode, language.takeIf { it.isNotBlank() }, identity.title)
        return result.takeIf { sessions.identity(token) != null }.orEmpty()
    }
    @Throws(Exception::class)
    suspend fun subtitleURL(fileId: Int) = koin.get<com.torve.data.subtitles.OpenSubtitlesClient>().getDownloadUrl(fileId)

    @Throws(Exception::class)
    suspend fun subtitleResults(sessions: ApplePlaybackSessions, token: String, language: String): AppleSubtitlePage =
        AppleSubtitlePage(subtitles(sessions, token, language).map {
            AppleSubtitleResult("os:${it.fileId}", it.fileName, it.languageName, "OpenSubtitles", it.fileId, null, it.forced == true)
        }, null)

    /** Library playback has no catalogue/progress token, but retains an exact search identity. */
    @Throws(Exception::class)
    suspend fun librarySubtitles(identity: ApplePlaybackIdentity, language: String, expectedOwner: String): AppleSubtitlePage =
        koin.get<UserIdProvider>().withPersonalDataScope {
            if (owner() != expectedOwner || !canOpenExternalLibrary()) return@withPersonalDataScope AppleSubtitlePage(emptyList(), null)
            var imdb = (identity.imdbId ?: identity.mediaId).takeIf { it.matches(Regex("tt[0-9]+")) }.orEmpty()
            if (identity.mediaType == MediaType.SERIES && (identity.season == null || identity.episode == null))
                return@withPersonalDataScope AppleSubtitlePage(emptyList(), "Select an episode to find its subtitles.")
            val languageCode = com.torve.data.subtitles.normalizeSubtitleLanguageCode(language)
            val addons = koin.get<com.torve.domain.repository.AddonRepository>().getEnabledAddons()
            val hasSubtitleExtension = addons.any { it.isEnabled && "subtitles" in it.manifest.resources }
            val hasOpenSubtitlesKey = koin.get<com.torve.data.subtitles.OpenSubtitlesClient>().isConfiguredAsync()
            if (!hasSubtitleExtension && !hasOpenSubtitlesKey) return@withPersonalDataScope AppleSubtitlePage(emptyList(),
                "Connect OpenSubtitles or enable a subtitle extension in Settings.")
            if (imdb.isEmpty() && hasSubtitleExtension) {
                var seed = MediaItem(identity.mediaId, tmdbId = identity.tmdbId, type = identity.mediaType,
                    title = identity.title, year = identity.year)
                if (seed.tmdbId == null && identity.libraryProvider != null && identity.libraryServerUrl != null && identity.libraryEntryId != null) {
                    val library = koin.get<com.torve.data.integrations.ServerLibrary>()
                    val serverSeed = kotlinx.coroutines.withTimeoutOrNull(8_000) {
                        val preview = library.preview(identity.libraryProvider, identity.libraryServerUrl, identity.libraryEntryId)?.mediaItem
                        preview?.takeIf { it.imdbId != null || it.tmdbId != null }
                            ?: library.coreDetail(identity.libraryProvider, identity.libraryServerUrl, identity.libraryEntryId)?.mediaItem
                    }
                    if (serverSeed?.type == identity.mediaType) seed = serverSeed
                }
                if (seed.tmdbId != null && seed.imdbId == null) seed = koin.get<com.torve.data.metadata.ExtensionMetadataRepository>().identity(seed)
                imdb = seed.imdbId?.takeIf { it.matches(Regex("tt[0-9]+")) }.orEmpty()
            }
            if (owner() != expectedOwner || !canOpenExternalLibrary()) return@withPersonalDataScope AppleSubtitlePage(emptyList(), null)
            if (imdb.isEmpty() && hasSubtitleExtension && !hasOpenSubtitlesKey) return@withPersonalDataScope AppleSubtitlePage(emptyList(),
                "Your subtitle extension is connected, but this Plex title has no IMDb match yet. Refresh the title’s metadata and try again.")
            val fingerprint = SourceProfile.from(ParsedStream("Library", "", identity.title),
                seasonNumber = identity.season, episodeNumber = identity.episode)
            val providerScope = com.torve.domain.player.MediaIdentityFactory.stableHash(addons.joinToString("\n") { it.manifestUrl } + "|$hasOpenSubtitlesKey")
            val result = koin.get<com.torve.data.subtitles.SubtitleDiscoveryService>().discover(
                com.torve.data.subtitles.SubtitleDiscoveryRequest(
                    contentId = "$expectedOwner:${identity.mediaId}:$imdb:$providerScope", imdbId = imdb, mediaType = identity.mediaType,
                    seasonNumber = identity.season, episodeNumber = identity.episode,
                    languages = setOfNotNull(languageCode), preferredLanguage = languageCode,
                    fingerprint = fingerprint, contentTitle = identity.title, addons = addons, openSubtitlesPageLimit = 1))
            if (owner() != expectedOwner || !canOpenExternalLibrary()) return@withPersonalDataScope AppleSubtitlePage(emptyList(), null)
            val items = result.ranked.filter { it.tier != com.torve.data.subtitles.SubtitleMatchTier.REJECTED }.map { it.subtitle }.filter {
                languageCode == null || com.torve.data.subtitles.normalizeSubtitleLanguageCode(it.language) == languageCode
            }.mapNotNull { subtitle ->
                val fileId = subtitle.subtitleFileId
                val url = subtitle.directUrl?.takeIf { value ->
                    runCatching { io.ktor.http.Url(value).protocol.name in setOf("http", "https") }.getOrDefault(false)
                }
                if (fileId == null && url == null) null else AppleSubtitleResult(
                    fileId?.let { "os:$it" } ?: url!!, subtitle.subtitleFilename ?: subtitle.releaseName ?: "Subtitle",
                    subtitle.language, subtitle.provider, fileId, url, subtitle.forced == true)
            }.distinctBy { it.id }.take(100)
            AppleSubtitlePage(items, if (result.providerReports.none { it.configured })
                "Connect OpenSubtitles or enable a subtitle extension in Settings."
                else if (items.isEmpty()) "No matching subtitles returned. Check your language and subtitle provider connection in Settings." else null)
        }
    fun makeDownload(state: com.torve.presentation.detail.DetailUiState, url: String): Download? {
        val item = state.mediaItem ?: return null
        val target = state.primaryPlaybackTarget
        return Download(id = "apple-${kotlin.random.Random.nextLong().toString(16)}", mediaId = item.id, mediaType = item.type,
            title = item.title, posterUrl = item.posterUrl, streamUrl = url, seasonNumber = target.season, episodeNumber = target.episode)
    }
}

/** Account appearance wins when present; signed-out devices retain their local choice. */
internal fun resolveAppleAppearance(saved: String?, fallbackMode: ThemeMode): ThemeMode =
    ThemeMode.entries.firstOrNull { it.name == saved } ?: fallbackMode

data class AppleCatalogLibraryAvailability(
    val playableKeys: Set<String>,
    val canSearchSources: Boolean,
    val jellyfinChecked: Boolean,
)

data class ApplePlexEpisodeAvailability(val episodeNumber: Int, val audioLanguages: List<String>?)

/** Built-in presets may have a stale provider list from when they were first
 * created. Resolve the current selection before deciding which scores to fetch.
 * The preset still owns presentation, including a zero badge count. */
internal fun resolveAppleCardStyle(state: SettingsUiState, presetId: String? = null): CardStyle {
    val selectedId = presetId ?: state.globalDefaultPresetId
    val preset = selectedId?.let { id ->
        state.cardStylePresets.lastOrNull { it.presetId == id } ?: state.cardStylePresets.firstOrNull()
    } ?: return CardStyle(ratingPrefs = state.ratingPrefs)
    val style = preset.cardStyle
    val prefs = style.ratingPrefs
    val global = state.ratingPrefs
    val builtIn = preset.isBuiltIn || preset.presetId == "portrait-default" || preset.presetId == "landscape-default"
    if (!builtIn) {
        if (RatingSource.IMDB in global.enabledProviders || RatingSource.IMDB !in prefs.enabledProviders) return style
        return style.copy(ratingPrefs = prefs.copy(enabledProviders = prefs.enabledProviders.filterNot { it == RatingSource.IMDB }))
    }
    if (prefs.enabledProviders == global.enabledProviders && prefs.providerOrder == global.providerOrder) return style
    return style.copy(ratingPrefs = prefs.copy(enabledProviders = global.enabledProviders, providerOrder = global.providerOrder))
}

internal fun appleRatingPreferences(state: SettingsUiState, detail: Boolean): RatingDisplayPrefs =
    if (detail) state.ratingPrefs else resolveAppleCardStyle(state).ratingPrefs

internal fun displayAppleRatings(item: MediaItem, prefs: RatingDisplayPrefs, detail: Boolean): List<AppleTvRating> {
    if (detail && !prefs.showRatingsOnDetailPage) return emptyList()
    // An extension's `imdbRating` is not a second TMDB score.
    val ratings = (if (ExtensionRuntimePolicy.userMetadataOnly) item.ratings
        else item.ratings.withFallbackTmdbScore(item.rating)) ?: return emptyList()
    val torve = if (if (detail) prefs.showTorveScoreOnDetailPage && RatingSource.TORVE in prefs.enabledProviders else prefs.showTorveScoreOnCards)
        calculateTorveScore(ratings, prefs.torveWeights)?.let { AppleTvRating("TORVE", "${(it * 10).toInt() / 10.0}%") } else null
    val available = buildList {
        deriveProvidersToRender(prefs.enabledProviders, prefs.providerOrder, RatingSource.entries.size,
            fallbackToTmdbWhenNoneSelected = !detail)
            .filter { ratings.hasValueFor(it) }.forEach { source ->
                val normalized = ratings.valueForTorve(source) ?: return@forEach
                val value = when (source) {
                    RatingSource.ROTTEN_TOMATOES, RatingSource.RT_AUDIENCE, RatingSource.METACRITIC -> "${normalized.toInt()}%"
                    RatingSource.LETTERBOXD -> ((normalized / 20f * 10).toInt() / 10.0).toString()
                    else -> ((normalized / 10f * 10).toInt() / 10.0).toString()
                }
                add(AppleTvRating(source.name, value))
            }
        torve?.let(::add)
    }
    if (detail) return available
    val hasExternal = available.any { it.provider != "TMDB" && it.provider != "TORVE" }
    return available.filter { it.provider != "TMDB" || !hasExternal }
        .sortedBy { when (it.provider) { "IMDB" -> 0; "ROTTEN_TOMATOES" -> 1; else -> 2 } }
        .take(prefs.maxRatingsOnCard.coerceAtLeast(0))
}
