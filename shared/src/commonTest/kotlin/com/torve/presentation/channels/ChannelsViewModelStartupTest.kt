package com.torve.presentation.channels

import com.torve.data.channels.M3uParser
import com.torve.data.channels.requireValidSnapshot
import com.torve.domain.model.Channel
import com.torve.domain.model.ChannelContentType
import com.torve.domain.model.ChannelPlaylist
import com.torve.domain.model.EnrichedChannel
import com.torve.domain.model.EpgData
import com.torve.domain.model.EpgProgramme
import com.torve.domain.model.PlaylistType
import com.torve.domain.model.stableChannelId
import com.torve.domain.repository.ChannelRepository
import com.torve.domain.repository.PreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelsViewModelStartupTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun playerReadsTheSameShiftedScheduleWithAndWithoutGuideCache() = runTest(dispatcher) {
        val original = sampleChannel("A", "One", "news")
        val delayed = original.copy(tvgShift = 1, url = "https://unit.invalid/delayed")
        val raw = EpgProgramme("A::news", 1_000L, 2_000L, "News")
        val schedules = mapOf(raw.channelId to listOf(raw))
        val repo = FakeChannelRepository(
            listOf(samplePlaylist("A").copy(lastUpdated = kotlinx.datetime.Clock.System.now().toEpochMilliseconds())),
            mutableMapOf("A" to listOf(original, delayed)), mutableMapOf(), schedules = schedules,
        )
        val vm = ChannelsViewModel(repo, FakePreferencesRepository(), backgroundDispatcher = dispatcher)
        advanceUntilIdle()
        val cached = vm.state.value.copy(guideProgrammes = schedules)
        val expected = listOf(raw.copy(startTime = 3_601_000L, endTime = 3_602_000L))
        assertEquals(expected, programmesForGuideChannel(cached, delayed))
        assertEquals(expected, vm.playbackSchedule(delayed))
        assertEquals(3_601_000L, vm.playbackSlots(delayed).single().startTime)
        assertEquals(listOf(raw), vm.playbackSchedule(original))
        assertTrue(vm.playbackSchedule(original.copy(playlistId = "B")).isEmpty())
    }

    @Test
    fun switchingDuringFirstReadKeepsTheNewPlaylistAndItsLoadingFlags() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val first = sampleChannel("A", "First", "first")
        val second = sampleChannel("B", "Second", "second").copy(groupTitle = "Sports")
        val playlists = listOf("A", "B").map { samplePlaylist(it).copy(lastUpdated = kotlinx.datetime.Clock.System.now().toEpochMilliseconds()) }
        val repo = FakeChannelRepository(
            playlists, mutableMapOf("A" to listOf(first), "B" to listOf(second)), mutableMapOf(),
            beforeLiveRead = { if (it == "A") gate.await() },
        )
        val vm = ChannelsViewModel(repo, FakePreferencesRepository(), backgroundDispatcher = dispatcher)
        runCurrent()
        assertEquals("A", vm.state.value.selectedPlaylistId)
        assertTrue(vm.state.value.isLoadingChannels)
        vm.selectPlaylist("B")
        advanceUntilIdle()
        assertEquals("B", vm.state.value.selectedPlaylistId)
        gate.complete(Unit)
        advanceUntilIdle()
        val state = vm.state.value
        assertEquals("B", state.selectedPlaylistId)
        assertEquals("Sports", state.selectedGroup)
        assertEquals("Second", state.selectedChannel?.name)
        assertFalse(state.isLoadingChannels)
    }

    @Test
    fun lateReadCannotRepopulateSignedOutCatalog() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val channel = sampleChannel("A", "First", "first")
        val repo = FakeChannelRepository(
            listOf(samplePlaylist("A")), mutableMapOf("A" to listOf(channel)), mutableMapOf(),
            beforeLiveRead = { gate.await() },
        )
        val vm = ChannelsViewModel(repo, FakePreferencesRepository(), backgroundDispatcher = dispatcher)
        runCurrent()
        assertTrue(vm.state.value.isLoadingChannels)
        vm.clearInMemoryCatalogForAccountTransition()
        gate.complete(Unit)
        advanceUntilIdle()
        val state = vm.state.value
        assertEquals(null, state.selectedPlaylistId)
        assertTrue(state.categoryChannels.isEmpty())
        assertTrue(state.categories.isEmpty())
        assertTrue(state.playlists.isEmpty())
        assertFalse(state.isLoadingChannels)
    }

    @Test
    fun badImportKeepsInputAndCancellingClearsErrorsAndPassword() = runTest(dispatcher) {
        val repo = FakeChannelRepository(emptyList(), mutableMapOf(), mutableMapOf())
        val vm = ChannelsViewModel(repo, FakePreferencesRepository(), backgroundDispatcher = dispatcher)
        advanceUntilIdle()
        vm.showAddPlaylistDialog()
        vm.setNewPlaylistName("Fixture")
        vm.setNewPlaylistUrl("https://unit.invalid/feed")
        vm.setNewXtreamPassword("EXAMPLE")
        vm.addPlaylist()
        advanceUntilIdle()
        assertEquals("error_playlist_too_large", vm.state.value.error)
        assertTrue(vm.state.value.showAddPlaylist)
        assertFalse(vm.state.value.isAddingPlaylist)
        assertEquals("Fixture", vm.state.value.newPlaylistName)
        assertEquals(null, vm.state.value.selectedPlaylistId)
        vm.dismissAddPlaylistDialog()
        vm.showAddPlaylistDialog()
        assertEquals(null, vm.state.value.error)
        assertEquals("", vm.state.value.newXtreamPassword)
    }

    @Test
    fun rejectedRefreshKeepsTheOpenAddSheetsOwnError() = checkAddDuringRefresh(rejectRefresh = true)

    @Test
    fun successfulRefreshKeepsTheOpenAddSheetsOwnError() = checkAddDuringRefresh(rejectRefresh = false)

    private fun checkAddDuringRefresh(rejectRefresh: Boolean) = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val west = sampleChannel("A", "West", "west")
        val base = FakeChannelRepository(
            listOf(samplePlaylist("A").copy(lastUpdated = kotlinx.datetime.Clock.System.now().toEpochMilliseconds())),
            mutableMapOf("A" to listOf(west)), mutableMapOf("A" to listOf(west.copy(name = "West HD"))),
        )
        val repo = object : ChannelRepository by base {
            override suspend fun refreshPlaylist(playlistId: String) {
                gate.await()
                if (rejectRefresh) {
                    M3uParser().parse("#EXTM3U\n#EXTINF:-1,Missing").requireValidSnapshot()
                }
                base.refreshPlaylist(playlistId)
            }
        }
        val vm = ChannelsViewModel(repo, FakePreferencesRepository(), backgroundDispatcher = dispatcher)
        advanceUntilIdle()
        vm.refreshPlaylist()
        runCurrent()
        assertTrue(vm.state.value.isLoadingChannels)
        vm.showAddPlaylistDialog()
        vm.setNewPlaylistName("New")
        vm.setNewPlaylistUrl("https://unit.invalid/feed")
        vm.addPlaylist()
        runCurrent()
        assertEquals("error_playlist_too_large", vm.state.value.error)
        val addMessage = vm.playlistImportErrorMessage()
        assertTrue(!addMessage.isNullOrBlank())

        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.state.value.isLoadingChannels)
        assertTrue(vm.state.value.showAddPlaylist)
        assertEquals(if (rejectRefresh) "West" else "West HD", vm.state.value.categoryChannels.single().channel.name)
        assertEquals("error_playlist_too_large", vm.state.value.error)
        assertEquals(addMessage, vm.playlistImportErrorMessage())
        vm.dismissAddPlaylistDialog()
        assertEquals(null, vm.playlistImportErrorMessage())
        vm.refreshPlaylist()
        advanceUntilIdle()
        assertEquals(if (rejectRefresh) "error_playlist_invalid" else null, vm.state.value.error)
    }

    @Test
    fun lateFailureCannotReplaceASuccessfulGroupRefreshRetry() = runTest(dispatcher) {
        val firstRead = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val playlist = samplePlaylist("A").copy(
            lastUpdated = kotlinx.datetime.Clock.System.now().toEpochMilliseconds(), channelCount = 2,
        )
        val initial = listOf(sampleChannel("A", "West", "west"), sampleChannel("A", "East", "east").copy(groupTitle = "Sports"))
        val remote = mutableMapOf("A" to initial)
        val base = FakeChannelRepository(listOf(playlist), mutableMapOf("A" to initial), remote)
        val repo = object : ChannelRepository by base {
            override suspend fun getPlaylists(): List<ChannelPlaylist> {
                // Metadata is read after refreshPlaylist releases the per-playlist lock.
                val result = listOf(playlist.copy(channelCount = base.getChannels("A").size))
                if (base.refreshCalls == 1 && firstRead.complete(Unit)) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        release.await()
                        error("late network failure")
                    }
                }
                return result
            }
        }
        val vm = ChannelsViewModel(repo, FakePreferencesRepository(), backgroundDispatcher = dispatcher)
        advanceUntilIdle()
        vm.refreshPlaylist()
        runCurrent()
        assertTrue(firstRead.isCompleted)
        assertTrue(vm.state.value.isLoadingChannels)
        // Opening another group finishes the channel load and enables Refresh again.
        vm.loadCategoryChannels(vm.state.value.categories.first { it.name != vm.state.value.selectedGroup }.name)
        advanceUntilIdle()
        assertFalse(vm.state.value.isLoadingChannels)
        remote["A"] = initial + sampleChannel("A", "South", "south")
        vm.refreshPlaylist()
        advanceUntilIdle()
        assertEquals(2, base.refreshCalls)
        assertEquals(3, vm.state.value.playlists.single().channelCount)
        release.complete(Unit)
        advanceUntilIdle()
        assertEquals(3, vm.state.value.playlists.single().channelCount)
        assertEquals(null, vm.state.value.error)
        assertFalse(vm.state.value.isLoadingChannels)
    }

    @Test
    fun failedStartupRefreshKeepsTheAddError() = checkAddDuringStartup(failRefresh = true)

    @Test
    fun successfulStartupRefreshKeepsTheAddError() = checkAddDuringStartup(failRefresh = false)

    @Test
    fun startupRefreshWithoutCategoryCountsKeepsTheAddError() =
        checkAddDuringStartup(failRefresh = false, emptyCounts = true)

    private fun checkAddDuringStartup(failRefresh: Boolean, emptyCounts: Boolean = false) = runTest(dispatcher) {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val stored = sampleChannel("A", "Stored", "news")
        val base = FakeChannelRepository(
            listOf(samplePlaylist("A").copy(lastUpdated = 0L)),
            mutableMapOf("A" to listOf(stored)), mutableMapOf("A" to listOf(stored.copy(name = "Imported"))),
        )
        val repo = object : ChannelRepository by base {
            override suspend fun refreshPlaylistCatalog(playlistId: String) {
                entered.complete(Unit)
                release.await()
                if (failRefresh) error("offline")
                base.refreshPlaylistCatalog(playlistId)
            }

            override suspend fun getLiveCategoryCounts(playlistId: String): List<Pair<String, Long>> =
                if (emptyCounts && release.isCompleted) emptyList() else base.getLiveCategoryCounts(playlistId)
        }
        val vm = ChannelsViewModel(repo, FakePreferencesRepository(), backgroundDispatcher = dispatcher)
        advanceUntilIdle()
        assertTrue(entered.isCompleted)
        assertEquals("Stored", vm.state.value.categoryChannels.single().channel.name)
        vm.showAddPlaylistDialog()
        vm.setNewPlaylistName("Draft")
        vm.setNewPlaylistUrl("https://unit.invalid/feed")
        vm.addPlaylist()
        advanceUntilIdle()
        assertEquals("error_playlist_too_large", vm.state.value.error)

        release.complete(Unit)
        advanceUntilIdle()
        val state = vm.state.value
        val rows = if (emptyCounts) state.channels else state.categoryChannels
        assertEquals(if (failRefresh) "Stored" else "Imported", rows.single().channel.name)
        assertFalse(state.isLoadingChannels)
        assertEquals("Draft", state.newPlaylistName)
        assertEquals(true, state.showAddPlaylist)
        assertEquals("error_playlist_too_large", state.error)
        vm.dismissAddPlaylistDialog()
        assertEquals(null, vm.state.value.error)
    }

    @Test
    fun startup_with_stale_persisted_catalog_refreshes_in_background() = runTest(dispatcher) {
        val channel = sampleChannel("playlist-1", "News One", tvgId = "news.one")
        val repo = FakeChannelRepository(
            playlists = listOf(samplePlaylist("playlist-1")),
            persistedChannels = mutableMapOf("playlist-1" to listOf(channel)),
            remoteChannels = mutableMapOf("playlist-1" to listOf(channel.copy(name = "News One HD"))),
        )
        val prefs = FakePreferencesRepository(
            mutableMapOf(
                "channels_selected_playlist" to "playlist-1",
                "channels_selected_group_playlist-1" to "News",
                "channels_selected_channel_playlist-1" to stableChannelId(channel),
            ),
        )

        val viewModel = ChannelsViewModel(repo, prefs, backgroundDispatcher = dispatcher)
        advanceUntilIdle()

        assertEquals("playlist-1", viewModel.state.value.selectedPlaylistId)
        assertEquals(1, viewModel.state.value.categoryChannels.size)
        assertEquals("News One HD", viewModel.state.value.categoryChannels.first().channel.name)
        assertEquals("News", viewModel.state.value.selectedGroup)
        assertEquals(stableChannelId(channel), stableChannelId(viewModel.state.value.selectedChannel!!))
        assertEquals(0, repo.refreshCalls)
        assertEquals(1, repo.catalogRefreshCalls)
    }

    @Test
    fun failed_background_refresh_keeps_last_known_good_catalog() = runTest(dispatcher) {
        val localChannel = sampleChannel("playlist-1", "Sports One", tvgId = "sports.one")
        val repo = FakeChannelRepository(
            playlists = listOf(samplePlaylist("playlist-1")),
            persistedChannels = mutableMapOf("playlist-1" to listOf(localChannel)),
            remoteChannels = mutableMapOf("playlist-1" to listOf(localChannel.copy(name = "Sports One Remote"))),
            refreshFailures = mutableSetOf("playlist-1"),
        )
        val prefs = FakePreferencesRepository(
            mutableMapOf("channels_selected_playlist" to "playlist-1"),
        )

        val viewModel = ChannelsViewModel(repo, prefs, backgroundDispatcher = dispatcher)
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.categoryChannels.size)
        assertEquals("Sports One", viewModel.state.value.categoryChannels.first().channel.name)
        assertFalse(viewModel.state.value.isLoadingChannels)
        assertEquals(0, repo.refreshCalls)
        assertEquals(1, repo.catalogRefreshCalls)
    }

    @Test
    fun startup_without_persisted_catalog_populates_after_background_refresh() = runTest(dispatcher) {
        val remoteChannel = sampleChannel("playlist-1", "Movie Max", tvgId = "movie.max")
        val repo = FakeChannelRepository(
            playlists = listOf(samplePlaylist("playlist-1")),
            persistedChannels = mutableMapOf("playlist-1" to emptyList()),
            remoteChannels = mutableMapOf("playlist-1" to listOf(remoteChannel)),
        )
        val prefs = FakePreferencesRepository(
            mutableMapOf("channels_selected_playlist" to "playlist-1"),
        )

        val viewModel = ChannelsViewModel(repo, prefs, backgroundDispatcher = dispatcher)
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.categoryChannels.size)
        assertEquals("Movie Max", viewModel.state.value.categoryChannels.first().channel.name)
        assertFalse(viewModel.state.value.isLoadingChannels)
        assertEquals(0, repo.refreshCalls)
        assertEquals(1, repo.catalogRefreshCalls)
    }

    @Test
    fun selected_channel_and_recent_channel_survive_restart() = runTest(dispatcher) {
        val channel = sampleChannel("playlist-1", "Cinema One", tvgId = "cinema.one")
        val repo = FakeChannelRepository(
            playlists = listOf(samplePlaylist("playlist-1")),
            persistedChannels = mutableMapOf("playlist-1" to listOf(channel)),
            remoteChannels = mutableMapOf("playlist-1" to listOf(channel)),
        )
        val prefs = FakePreferencesRepository(
            mutableMapOf("channels_selected_playlist" to "playlist-1"),
        )

        val firstViewModel = ChannelsViewModel(repo, prefs, backgroundDispatcher = dispatcher)
        advanceUntilIdle()
        firstViewModel.selectChannel(channel)
        firstViewModel.recordChannelViewed(channel)
        advanceUntilIdle()

        val secondViewModel = ChannelsViewModel(repo, prefs, backgroundDispatcher = dispatcher)
        advanceUntilIdle()

        assertEquals(stableChannelId(channel), stableChannelId(secondViewModel.state.value.selectedChannel!!))
        assertTrue(secondViewModel.state.value.recentlyViewedChannels.any { stableChannelId(it) == stableChannelId(channel) })
    }

    @Test
    fun favorite_state_survives_restart_and_rebinds_to_restored_catalog() = runTest(dispatcher) {
        val channel = sampleChannel("playlist-1", "Docs One", tvgId = "docs.one")
        val repo = FakeChannelRepository(
            playlists = listOf(samplePlaylist("playlist-1")),
            persistedChannels = mutableMapOf("playlist-1" to listOf(channel)),
            remoteChannels = mutableMapOf("playlist-1" to listOf(channel)),
        )
        val prefs = FakePreferencesRepository(
            mutableMapOf("channels_selected_playlist" to "playlist-1"),
        )

        val firstViewModel = ChannelsViewModel(repo, prefs, backgroundDispatcher = dispatcher)
        advanceUntilIdle()
        firstViewModel.toggleFavorite(channel)
        advanceUntilIdle()

        val secondViewModel = ChannelsViewModel(repo, prefs, backgroundDispatcher = dispatcher)
        advanceUntilIdle()

        assertTrue(secondViewModel.state.value.favorites.any { stableChannelId(it) == stableChannelId(channel) })
        assertTrue(secondViewModel.state.value.categoryChannels.first().channel.isFavorite)
    }

    @Test
    fun last_watched_channel_restores_when_selected_channel_key_is_missing() = runTest(dispatcher) {
        val channel = sampleChannel("playlist-1", "Kids One", tvgId = "kids.one")
        val repo = FakeChannelRepository(
            playlists = listOf(samplePlaylist("playlist-1")),
            persistedChannels = mutableMapOf("playlist-1" to listOf(channel)),
            remoteChannels = mutableMapOf("playlist-1" to listOf(channel)),
        )
        val prefs = FakePreferencesRepository(
            mutableMapOf("channels_selected_playlist" to "playlist-1"),
        )

        val firstViewModel = ChannelsViewModel(repo, prefs, backgroundDispatcher = dispatcher)
        advanceUntilIdle()
        firstViewModel.recordChannelViewed(channel)
        advanceUntilIdle()
        prefs.remove("channels_selected_channel_playlist-1")

        val secondViewModel = ChannelsViewModel(repo, prefs, backgroundDispatcher = dispatcher)
        advanceUntilIdle()

        assertEquals(stableChannelId(channel), stableChannelId(secondViewModel.state.value.selectedChannel!!))
    }

    @Test
    fun changing_search_query_clears_results_until_new_debounced_results_arrive() = runTest(dispatcher) {
        val channel = sampleChannel("playlist-1", "News One", tvgId = "news.one")
        val repo = FakeChannelRepository(
            playlists = listOf(samplePlaylist("playlist-1")),
            persistedChannels = mutableMapOf("playlist-1" to listOf(channel)),
            remoteChannels = mutableMapOf("playlist-1" to listOf(channel)),
        )
        val viewModel = ChannelsViewModel(repo, FakePreferencesRepository(), backgroundDispatcher = dispatcher)
        advanceUntilIdle()

        viewModel.updateSearchQuery("News")
        advanceTimeBy(301)
        runCurrent()
        assertEquals(listOf("News One"), viewModel.state.value.searchResults.map { it.name })

        viewModel.updateSearchQuery("Sports")

        assertTrue(viewModel.state.value.searchResults.isEmpty())
    }

    private fun samplePlaylist(id: String) = ChannelPlaylist(
        id = id,
        name = "Playlist $id",
        url = "https://example.com/$id.m3u",
        type = PlaylistType.M3U,
    )

    private fun sampleChannel(
        playlistId: String,
        name: String,
        tvgId: String,
    ) = Channel(
        name = name,
        url = "https://example.com/live/$tvgId.m3u8",
        tvgId = tvgId,
        groupTitle = "News",
        playlistId = playlistId,
        contentType = ChannelContentType.LIVE,
    )
}

private class FakePreferencesRepository(
    private val store: MutableMap<String, String> = mutableMapOf(),
) : PreferencesRepository {
    override suspend fun getString(key: String): String? = store[key]

    override suspend fun setString(key: String, value: String) {
        store[key] = value
    }

    override suspend fun remove(key: String) {
        store.remove(key)
    }
}

private class FakeChannelRepository(
    private val playlists: List<ChannelPlaylist>,
    private val persistedChannels: MutableMap<String, List<Channel>>,
    private val remoteChannels: MutableMap<String, List<Channel>>,
    private val refreshFailures: MutableSet<String> = mutableSetOf(),
    private val beforeLiveRead: suspend (String) -> Unit = {},
    private val schedules: Map<String, List<EpgProgramme>> = emptyMap(),
) : ChannelRepository {
    private val favorites = linkedMapOf<String, Channel>()
    private val recents = linkedMapOf<String, Channel>()
    var refreshCalls: Int = 0
        private set
    var catalogRefreshCalls: Int = 0
        private set

    override suspend fun addPlaylist(
        name: String,
        url: String,
        epgUrl: String?,
        id: String?,
        onProgress: ((com.torve.domain.repository.PlaylistAddProgress) -> Unit)?,
    ): ChannelPlaylist {
        throw com.torve.data.channels.PlaylistImportException(tooLarge = true)
    }

    override suspend fun addXtreamPlaylist(
        name: String,
        server: String,
        username: String,
        password: String,
        id: String?,
        epgUrl: String?,
    ): ChannelPlaylist {
        error("Not used")
    }

    override suspend fun removePlaylist(id: String) {
        persistedChannels.remove(id)
    }

    override suspend fun updatePlaylistEpgUrl(playlistId: String, epgUrl: String?) = Unit

    override suspend fun getPlaylists(): List<ChannelPlaylist> = playlists

    override suspend fun refreshPlaylist(playlistId: String) {
        refreshCalls++
        refreshFromRemote(playlistId)
    }

    override suspend fun refreshPlaylistCatalog(playlistId: String) {
        catalogRefreshCalls++
        refreshFromRemote(playlistId)
    }

    private fun refreshFromRemote(playlistId: String) {
        if (playlistId in refreshFailures) {
            throw IllegalStateException("refresh failed")
        }
        persistedChannels[playlistId] = remoteChannels[playlistId].orEmpty()
    }

    override suspend fun refreshEpg(playlistId: String, hiddenChannelIds: Set<String>) = Unit

    override suspend fun getChannels(playlistId: String): List<Channel> = persistedChannels[playlistId].orEmpty()

    override suspend fun getChannelsByGroup(playlistId: String): Map<String, List<Channel>> {
        return getChannels(playlistId).groupBy { it.groupTitle ?: "Ungrouped" }
    }

    override suspend fun getEnrichedChannels(playlistId: String): List<EnrichedChannel> {
        return getChannels(playlistId).map { channel ->
            EnrichedChannel(channel = favorites[stableChannelId(channel)]?.copy(isFavorite = true) ?: channel)
        }
    }

    override suspend fun searchChannels(query: String): List<Channel> {
        return persistedChannels.values.flatten().filter { it.name.contains(query, ignoreCase = true) }
    }

    override suspend fun getEpg(playlistId: String): EpgData = EpgData()

    override suspend fun getEpgLoadError(playlistId: String): String? = null

    override suspend fun getProgrammes(channelId: String): List<EpgProgramme> = schedules[channelId].orEmpty()

    override suspend fun addFavorite(channel: Channel) {
        favorites[stableChannelId(channel)] = channel
    }

    override suspend fun removeFavorite(channelId: String) {
        favorites.remove(channelId)
    }

    override suspend fun getFavorites(): List<Channel> = favorites.values.toList()

    override suspend fun isFavorite(channelId: String): Boolean = favorites.containsKey(channelId)

    override suspend fun recordChannelViewed(channel: Channel) {
        recents[stableChannelId(channel)] = channel
    }

    override suspend fun getRecentlyViewedChannels(limit: Long): List<Channel> {
        return recents.values.toList().takeLast(limit.toInt()).reversed()
    }

    override suspend fun clearRecentlyViewedChannels() {
        recents.clear()
    }

    override suspend fun clearAll() {
        persistedChannels.clear()
        favorites.clear()
        recents.clear()
    }

    override suspend fun getChannelsByContentType(
        playlistId: String,
        type: ChannelContentType,
    ): List<EnrichedChannel> {
        return getEnrichedChannels(playlistId).filter { it.channel.contentType == type }
    }

    override suspend fun getCategoryCounts(playlistId: String): List<Pair<String, Long>> {
        return getChannelsByGroup(playlistId).map { (group, channels) -> group to channels.size.toLong() }
    }

    override suspend fun getLiveCategoryCounts(playlistId: String): List<Pair<String, Long>> {
        beforeLiveRead(playlistId)
        return getChannelsByGroup(playlistId)
            .mapValues { (_, channels) ->
                channels.filter { it.contentType == ChannelContentType.LIVE || it.contentType == ChannelContentType.UNKNOWN }
            }
            .filter { (group, channels) ->
                channels.isNotEmpty() &&
                    !group.startsWith("VOD:", ignoreCase = true) &&
                    !group.equals("VOD", ignoreCase = true)
            }
            .map { (group, channels) -> group to channels.size.toLong() }
    }

    override suspend fun getVodCategoryCounts(playlistId: String): List<Pair<String, Long>> {
        return getChannelsByGroup(playlistId).mapNotNull { (group, channels) ->
            val isVodGroup = group.startsWith("VOD:", ignoreCase = true) || group.equals("VOD", ignoreCase = true)
            val vodChannels = if (isVodGroup) {
                channels
            } else {
                channels.filter {
                    it.contentType == ChannelContentType.VOD_MOVIE || it.contentType == ChannelContentType.VOD_SERIES
                }
            }
            if (vodChannels.isEmpty()) null else group to vodChannels.size.toLong()
        }
    }

    override suspend fun getChannelsForCategory(playlistId: String, categoryName: String): List<Channel> {
        return getChannelsByGroup(playlistId)[categoryName].orEmpty()
    }

    override suspend fun getTotalChannelCount(playlistId: String): Long {
        return getChannels(playlistId).size.toLong()
    }

    override fun syncHiddenChannelsToDb(hiddenIds: Set<String>) = Unit

    override fun getHiddenChannelIds(): Set<String> = emptySet()
}
