package com.torve.presentation.mdblist

import com.torve.data.mdblist.MdbListApi
import com.torve.data.mdblist.MdbListHttpFailure
import com.torve.data.mdblist.MdbListRepository
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.model.MdbListInfo
import com.torve.domain.model.MdbListShelfConfig
import com.torve.domain.repository.PreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException
import com.torve.data.auth.withPersonalDataScope

enum class MdbListTab { POPULAR, SEARCH }

enum class MdbListFailure {
    KEY_REJECTED, FORBIDDEN, RATE_LIMIT, TIMEOUT, NETWORK, SERVER, BAD_RESPONSE,
    NOT_FOUND, REQUEST, LOAD_SETTINGS, SAVE_SETTINGS, UPDATE_LIST,
}

private fun Exception.failure(fallback: MdbListFailure = MdbListFailure.REQUEST): MdbListFailure {
    val code = when (this) {
        is MdbListHttpFailure -> status
        is io.ktor.client.plugins.ResponseException -> response.status.value
        is io.ktor.client.plugins.HttpRequestTimeoutException,
        is io.ktor.client.network.sockets.ConnectTimeoutException,
        is io.ktor.client.network.sockets.SocketTimeoutException -> return MdbListFailure.TIMEOUT
        is kotlinx.serialization.SerializationException -> return MdbListFailure.BAD_RESPONSE
        is io.ktor.utils.io.errors.IOException -> return MdbListFailure.NETWORK
        else -> return fallback
    }
    return when (code) {
        401 -> MdbListFailure.KEY_REJECTED
        403 -> MdbListFailure.FORBIDDEN
        404 -> MdbListFailure.NOT_FOUND
        429 -> MdbListFailure.RATE_LIMIT
        408, 504 -> MdbListFailure.TIMEOUT
        in 500..599 -> MdbListFailure.SERVER
        else -> MdbListFailure.REQUEST
    }
}

data class MdbListUiState(
    val apiKey: String = "",
    val savedLists: List<MdbListShelfConfig> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<MdbListInfo> = emptyList(),
    val isSearching: Boolean = false,
    val actionFailure: MdbListFailure? = null,
    val ownFailure: MdbListFailure? = null,
    val popularFailure: MdbListFailure? = null,
    val searchFailure: MdbListFailure? = null,
    val ownVerified: Boolean = false,
    val topLists: List<MdbListInfo> = emptyList(),
    val isLoadingTop: Boolean = false,
    val ownLists: List<MdbListInfo> = emptyList(),
    val isSaving: Boolean = false,
    val activeTab: MdbListTab = MdbListTab.POPULAR,
) {
    // Older clients read one message. Android shows the failure for the active section.
    val error: String? get() = when (actionFailure ?: searchFailure ?: ownFailure ?: popularFailure) {
        null -> null
        MdbListFailure.KEY_REJECTED -> "MDBList rejected the API key. Replace it and save the connection."
        MdbListFailure.FORBIDDEN -> "MDBList denied access. Check your account permissions."
        MdbListFailure.RATE_LIMIT -> "MDBList request limit reached. Try again later."
        MdbListFailure.TIMEOUT -> "MDBList took too long to respond. Try again."
        MdbListFailure.NETWORK -> "Could not reach MDBList. Check your connection."
        MdbListFailure.SERVER -> "MDBList is temporarily unavailable. Try again later."
        MdbListFailure.BAD_RESPONSE -> "Torve could not read the list data returned by MDBList."
        MdbListFailure.NOT_FOUND -> "MDBList could not find the requested resource."
        MdbListFailure.LOAD_SETTINGS -> "Could not load the saved MDBList connection."
        MdbListFailure.SAVE_SETTINGS -> "Could not save the MDBList connection."
        MdbListFailure.UPDATE_LIST -> "Could not update this MDBList. Try again."
        MdbListFailure.REQUEST -> "MDBList request failed. Try again."
    }
}

class MdbListViewModel(
    private val mdbListApi: MdbListApi,
    private val mdbListRepo: MdbListRepository,
    private val prefsRepo: PreferencesRepository,
    private val integrationSecretStore: IntegrationSecretStore,
    private val ids: com.torve.data.auth.UserIdProvider,
    private val refreshNotifier: com.torve.presentation.settings.SettingsRefreshNotifier,
) {
    private var generation = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(MdbListUiState())
    val state: StateFlow<MdbListUiState> = _state.asStateFlow()

    companion object {
        private const val KEY_MDBLIST_API_KEY = "mdblist_api_key"
    }

    init {
        loadSaved()
    }

    fun reload() { generation++; _state.value = MdbListUiState(); loadSaved() }
    fun close() { scope.cancel() }

    fun saveApiKey(value: String) {
        if (value.isBlank()) return
        generation++; val request = generation; val owner = ids.currentDataUserIdOrNull()
        _state.update { it.copy(isSaving = true, actionFailure = null) }
        scope.launch {
            if (request != generation || owner != ids.currentDataUserIdOrNull()) return@launch
            try { ids.withPersonalDataScope {
            integrationSecretStore.put(IntegrationSecretKey.MDBLIST_API_KEY, value.trim())
            prefsRepo.remove(KEY_MDBLIST_API_KEY)
            val saved = mdbListRepo.getSavedLists()
            if (request != generation || owner != ids.currentDataUserIdOrNull()) return@withPersonalDataScope
            _state.value = MdbListUiState(apiKey = value.trim(), savedLists = saved)
            refreshNotifier.notifyRefresh(kotlinx.datetime.Clock.System.now().toEpochMilliseconds())
            if (value.isNotBlank()) loadTopLists()
        } } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (request == generation && owner == ids.currentDataUserIdOrNull()) _state.update { it.copy(isSaving = false, actionFailure = MdbListFailure.SAVE_SETTINGS) }
        } }
    }

    private fun loadSaved() {
        val request = generation; val owner = ids.currentDataUserIdOrNull()
        scope.launch {
            if (request != generation || owner != ids.currentDataUserIdOrNull()) return@launch
            try { ids.withPersonalDataScope {
            val apiKey = integrationSecretStore.get(IntegrationSecretKey.MDBLIST_API_KEY)
                ?: prefsRepo.getString(KEY_MDBLIST_API_KEY)
                ?: ""
            val saved = mdbListRepo.getSavedLists()
            if (request != generation || owner != ids.currentDataUserIdOrNull()) return@withPersonalDataScope
            _state.update { it.copy(apiKey = apiKey, savedLists = saved) }
            if (apiKey.isNotBlank()) {
                loadTopLists()
            }
        } } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (request == generation && owner == ids.currentDataUserIdOrNull()) _state.update { it.copy(actionFailure = MdbListFailure.LOAD_SETTINGS) }
        } }
    }

    /** Reloading also discards results belonging to the previous service key. */
    fun refreshApiKey() = reload()

    fun setActiveTab(tab: MdbListTab) {
        _state.update { it.copy(activeTab = tab) }
    }

    fun setSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query, isSearching = false, searchFailure = null, searchResults = emptyList()) }
    }

    fun search() {
        val query = _state.value.searchQuery.trim()
        val apiKey = _state.value.apiKey
        if (query.isBlank() || apiKey.isBlank()) return

        val request = generation; val owner = ids.currentDataUserIdOrNull()
        scope.launch {
            if (request != generation || owner != ids.currentDataUserIdOrNull()) return@launch
            ids.withPersonalDataScope {
            _state.update { it.copy(isSearching = true, searchFailure = null) }
            try {
                val searchResults = mdbListApi.searchLists(query, apiKey)
                if (request == generation && owner == ids.currentDataUserIdOrNull() && _state.value.apiKey == apiKey && _state.value.searchQuery.trim() == query) _state.update { it.copy(searchResults = searchResults, isSearching = false) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (request == generation && owner == ids.currentDataUserIdOrNull() && _state.value.searchQuery.trim() == query) _state.update { it.copy(isSearching = false, searchFailure = e.failure()) }
            }
        } }
    }

    fun addList(listId: Int, name: String) {
        val apiKey = _state.value.apiKey
        if (apiKey.isNotBlank()) mutate { mdbListRepo.addList(listId, name, apiKey) }
    }

    fun removeList(listId: Int) = mutate { mdbListRepo.removeList(listId) }

    fun toggleList(listId: Int, enabled: Boolean) = mutate { mdbListRepo.toggleList(listId, enabled) }

    private fun mutate(action: suspend () -> Unit) {
        if (_state.value.isSaving) return
        val request = generation; val owner = ids.currentDataUserIdOrNull()
        _state.update { it.copy(isSaving = true, actionFailure = null) }
        scope.launch {
            if (request != generation || owner != ids.currentDataUserIdOrNull()) return@launch
            ids.withPersonalDataScope {
            try {
                action()
                val saved = mdbListRepo.getSavedLists()
                if (request == generation && owner == ids.currentDataUserIdOrNull()) _state.update { it.copy(savedLists = saved) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (request == generation && owner == ids.currentDataUserIdOrNull()) _state.update { it.copy(actionFailure = e.failure(MdbListFailure.UPDATE_LIST)) }
            } finally { if (request == generation && owner == ids.currentDataUserIdOrNull()) _state.update { it.copy(isSaving = false) } }
        } }
    }

    fun loadTopLists() = loadLists(own = true, popular = true)
    fun retryLists(popular: Boolean) = loadLists(own = !popular, popular = popular)

    private fun loadLists(own: Boolean, popular: Boolean) {
        val apiKey = _state.value.apiKey
        if (apiKey.isBlank() || _state.value.isLoadingTop) return
        val request = generation
        val owner = ids.currentDataUserIdOrNull()
        fun current() = request == generation && owner == ids.currentDataUserIdOrNull() && _state.value.apiKey == apiKey
        _state.update {
            it.copy(isLoadingTop = true, ownFailure = if (own) null else it.ownFailure,
                popularFailure = if (popular) null else it.popularFailure)
        }
        scope.launch {
            if (!current()) return@launch
            ids.withPersonalDataScope {
                try {
                    if (own) {
                        try {
                            val lists = mdbListApi.getUserLists(apiKey)
                            if (current()) _state.update { it.copy(ownLists = lists, ownVerified = true) }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            if (!current()) return@withPersonalDataScope
                            val problem = e.failure()
                            _state.update { it.copy(ownFailure = problem, ownVerified = false) }
                            // Do not immediately send another request with a rejected or throttled key.
                            if (problem == MdbListFailure.KEY_REJECTED || problem == MdbListFailure.RATE_LIMIT) {
                                if (popular) _state.update { it.copy(popularFailure = problem) }
                                return@withPersonalDataScope
                            }
                        }
                    }
                    if (popular && current()) {
                        try {
                            val lists = mdbListApi.getTopLists(apiKey, limit = 20)
                            if (current()) _state.update { it.copy(topLists = lists) }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            if (current()) _state.update { it.copy(popularFailure = e.failure()) }
                        }
                    }
                } finally {
                    if (current()) _state.update { it.copy(isLoadingTop = false) }
                }
            }
        }
    }
}
