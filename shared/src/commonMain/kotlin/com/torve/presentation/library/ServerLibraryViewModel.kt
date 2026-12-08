package com.torve.presentation.library

import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.integrations.*
import com.torve.data.profile.FamilyControls
import com.torve.data.profile.ProfilePolicyStateFlow
import com.torve.domain.repository.PreferencesRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class ServerLibraryUiState(
    val connections: List<ServerLibraryConnection> = emptyList(), val connection: ServerLibraryConnection? = null,
    val sections: List<ServerLibrarySection> = emptyList(), val section: String? = null,
    val entries: List<ServerLibraryEntry> = emptyList(), val nextOffset: Int? = null, val totalCount: Int? = null,
    val query: ServerLibraryQuery = ServerLibraryQuery(), val isLoading: Boolean = true, val error: String? = null,
    val filterOptions: ServerLibraryFilterOptions = ServerLibraryFilterOptions(),
    val isLoadingFilters: Boolean = false, val filterOptionsError: String? = null,
    val imdbChecked: Int = 0, val imdbUnrated: Int = 0,
)

/** Paged results, debounced server search and stale-response rejection are identical on every device. */
class ServerLibraryViewModel(private val library: ServerLibraryBrowser, private val users: UserIdProvider,
    private val family: FamilyControls, private val prefs: PreferencesRepository) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mutable = ProfilePolicyStateFlow(family, ServerLibraryUiState())
    val state: StateFlow<ServerLibraryUiState> = mutable.asStateFlow()
    private var job: Job? = null
    private var filterJob: Job? = null
    private var filterGeneration = 0
    private var loadedFilters: String? = null
    private var generation = 0
    private var opened: String? = null
    private var configuration = ""
    private var provider = ""
    private var forcedServer: String? = null
    private var parent: String? = null
    private var person: String? = null
    private fun owner() = users.currentDataUserIdOrNull().orEmpty() + "|" + family.contentSessionKey()
    private fun requestedSection(state: ServerLibraryUiState): String? =
        if (parent == null && person == null && state.query.text.isNotBlank()) null else state.section

    fun close() { generation++; scope.cancel() }
    fun open(provider: String, serverUrl: String?, parentId: String?, personId: String?, configurationRevision: String = "") {
        val key = "${owner()}|$provider|$serverUrl|$parentId|$personId"
        if (opened == key) {
            if (configuration != configurationRevision) {
                configuration = configurationRevision
                invalidateFilters()
                mutable.update { it.copy(entries = emptyList(), nextOffset = null, totalCount = null,
                    filterOptions = ServerLibraryFilterOptions(), isLoadingFilters = false, filterOptionsError = null) }
                reload()
            }
            return
        }
        configuration = configurationRevision
        opened = key; this.provider = provider; forcedServer = serverUrl; parent = parentId; person = personId
        invalidateFilters()
        mutable.value = ServerLibraryUiState(query = ServerLibraryQuery(type = "all",
            sort = if (parentId == null) "title" else "index", personId = personId))
        reload()
    }
    fun reload() {
        job?.cancel(); val request = ++generation; val identity = owner()
        mutable.update { it.copy(isLoading = true, error = null) }
        job = scope.launch {
            try {
                val connections = library.connections().filter { provider.isBlank() || it.provider == provider }
                if (!current(request, identity)) return@launch
                val saved = users.withPersonalDataScope { prefs.getString("server_library_selected_${provider.ifBlank { "all" }}") }
                val previous = mutable.value.connection
                val selected = when {
                    forcedServer != null -> connections.firstOrNull { it.url == forcedServer }
                    previous != null -> connections.firstOrNull { it.key == previous.key } ?: connections.firstOrNull()
                    else -> connections.firstOrNull { it.key == saved } ?: connections.firstOrNull()
                }
                if (previous?.key != selected?.key) {
                    invalidateFilters()
                    mutable.update { it.copy(filterOptions = ServerLibraryFilterOptions(), isLoadingFilters = false,
                        filterOptionsError = null, query = it.query.copy(filters = ServerLibraryFilters())) }
                }
                mutable.update { it.copy(connections = connections, connection = selected) }
                if (selected == null) { mutable.update { it.copy(isLoading = false, entries = emptyList(), nextOffset = null,
                    error = if (forcedServer == null) "No media servers are configured for this profile." else "This server has been removed.") }; return@launch }
                val sections = if (parent == null && person == null) library.sections(selected.provider, selected.url) else emptyList()
                if (!current(request, identity)) return@launch
                val section = sections.firstOrNull { it.key == mutable.value.section }?.key ?: sections.firstOrNull()?.key
                mutable.update { it.copy(sections = sections, section = section, entries = emptyList(), nextOffset = null, totalCount = null) }
                if (section == null && parent == null && person == null) mutable.update { it.copy(isLoading = false) }
                else readPage(request, identity, 0)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { fail(request, identity) }
        }
    }
    fun selectConnection(connection: ServerLibraryConnection) {
        if (parent != null || person != null || mutable.value.connections.none { it.key == connection.key }) return
        job?.cancel(); generation++
        invalidateFilters()
        mutable.update { it.copy(connection = connection, sections = emptyList(), section = null, entries = emptyList(), nextOffset = null, totalCount = null,
            query = ServerLibraryQuery(), filterOptions = ServerLibraryFilterOptions(), isLoadingFilters = false, filterOptionsError = null) }
        val selectedOwner = owner()
        scope.launch { users.withPersonalDataScope {
            if (selectedOwner == owner()) prefs.setString("server_library_selected_${provider.ifBlank { "all" }}", connection.key)
        } }
        reload()
    }
    fun selectSection(key: String) {
        if (mutable.value.sections.none { it.key == key } || mutable.value.section == key) return
        invalidateFilters()
        mutable.update { it.copy(section = key, filterOptions = ServerLibraryFilterOptions(), isLoadingFilters = false, filterOptionsError = null,
            query = it.query.copy(type = "all", filters = ServerLibraryFilters())) }; refreshPage()
    }
    fun setSearch(text: String) = updateQuery(mutable.value.query.copy(text = text.take(200)), true)
    fun setSort(sort: String) = updateQuery(mutable.value.query.copy(sort = sort.takeIf { it in setOf("title", "title_desc", "added", "year", "rating") } ?: "title"))
    fun setWatched(filter: String) = updateQuery(mutable.value.query.copy(watched = filter.takeIf { it in setOf("all", "watched", "unwatched") } ?: "all"))
    fun setType(type: String) = updateQuery(mutable.value.query.copy(type = type.takeIf { it in setOf("all", "movie", "show") } ?: "all"))
    fun setFilters(filters: ServerLibraryFilters, watched: String, type: String) = updateQuery(mutable.value.query.copy(
        filters = filters.normalized(), watched = watched.takeIf { it in setOf("all", "watched", "unwatched") } ?: "all",
        type = type.takeIf { it in setOf("all", "movie", "show") } ?: "all"))
    fun clearFilters() = setFilters(ServerLibraryFilters(), "all", "all")
    private fun invalidateFilters() { filterJob?.cancel(); filterGeneration++; loadedFilters = null }
    fun loadFilterOptions() {
        val state = mutable.value
        val server = state.connection ?: return
        val identity = owner()
        val section = requestedSection(state)
        val key = "$identity|$configuration|${server.key}|$section|$parent|${state.query.type}"
        if (loadedFilters == key) return
        invalidateFilters()
        val request = filterGeneration
        mutable.update { it.copy(isLoadingFilters = true, filterOptionsError = null) }
        filterJob = scope.launch {
            try {
                val options = library.filterOptions(server.provider, server.url, section, parent, state.query.type)
                if (request != filterGeneration || identity != owner()) return@launch
                loadedFilters = key
                mutable.update { it.copy(filterOptions = options, isLoadingFilters = false, filterOptionsError = null) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (request == filterGeneration && identity == owner()) mutable.update { it.copy(isLoadingFilters = false,
                    filterOptionsError = "Couldn’t load filter options. Try again.") }
            }
        }
    }
    private fun updateQuery(query: ServerLibraryQuery, debounce: Boolean = false) {
        if (mutable.value.query == query) return
        if (mutable.value.query.type != query.type || mutable.value.query.text.isBlank() != query.text.isBlank()) {
            invalidateFilters()
            mutable.update { it.copy(filterOptions = ServerLibraryFilterOptions(), isLoadingFilters = false) }
        }
        mutable.update { it.copy(query = query) }; refreshPage(debounce)
    }
    private fun refreshPage(debounce: Boolean = false) {
        job?.cancel(); val request = ++generation; val identity = owner()
        mutable.update { it.copy(entries = emptyList(), nextOffset = null, totalCount = null, isLoading = true, error = null,
            imdbChecked = 0, imdbUnrated = 0) }
        job = scope.launch {
            if (debounce) delay(300)
            try { readPage(request, identity, 0) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { fail(request, identity) }
        }
    }
    fun loadMore() {
        val state = mutable.value
        if (state.isLoading) return
        val next = state.nextOffset ?: return
        job?.cancel(); val request = ++generation; val identity = owner()
        mutable.update { it.copy(isLoading = true, error = null) }
        job = scope.launch {
            try { readPage(request, identity, next) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { fail(request, identity) }
        }
    }
    private suspend fun readPage(request: Int, identity: String, offset: Int) {
        val state = mutable.value
        val connection = state.connection ?: return
        var cursor = offset
        var attempts = 0
        var checked = 0
        var unrated = 0
        while (true) {
            val page = library.page(connection.provider, connection.url, requestedSection(state), parent, cursor, state.query)
                ?: error("The server connection changed.")
            if (!current(request, identity)) return
            checked += page.imdbChecked; unrated += page.imdbUnrated; attempts++
            val next = page.nextOffset?.takeIf { it > cursor }
            val entries = if (state.query.personId != null) page.entries.filter { it.type == "movie" || it.type == "show" } else page.entries
            // Skip empty IMDb pages, but keep each remote action bounded. Load more
            // resumes at the real server cursor; unseen titles are never declared absent.
            if (state.query.filters.minImdbScore != null && entries.isEmpty() && next != null && attempts < 3) {
                cursor = next; continue
            }
            mutable.update { latest ->
                val combined = (if (offset == 0) entries else latest.entries + entries).distinctBy { it.id }
                latest.copy(entries = combined, nextOffset = next,
                    totalCount = if (state.query.filters.minImdbScore != null) combined.size.takeIf { next == null } else page.totalCount,
                    imdbChecked = (if (offset == 0) 0 else latest.imdbChecked) + checked,
                    imdbUnrated = (if (offset == 0) 0 else latest.imdbUnrated) + unrated, isLoading = false, error = null)
            }
            return
        }
    }
    private fun current(request: Int, identity: String) = request == generation && identity == owner()
    private fun fail(request: Int, identity: String) {
        if (current(request, identity)) mutable.update { it.copy(isLoading = false, error = "Couldn’t load server titles. Check the connection and try again.") }
    }
}
