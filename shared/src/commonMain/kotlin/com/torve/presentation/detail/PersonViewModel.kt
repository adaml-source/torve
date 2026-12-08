package com.torve.presentation.detail

import com.torve.data.mdblist.MdbListApi
import com.torve.data.mdblist.RatingsEnricher
import com.torve.data.metadata.TmdbMappers
import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.model.MediaItem
import com.torve.domain.repository.MetadataRepository
import com.torve.domain.repository.PreferencesRepository
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import com.torve.domain.repository.ProgressivePersonCredits

data class PersonUiState(
    val isLoading: Boolean = true,
    val personName: String = "",
    val profileUrl: String? = null,
    val biography: String = "",
    val knownFor: String = "",
    val credits: List<MediaItem> = emptyList(),
    val error: String? = null,
    val isCreditsLoading: Boolean = false,
    val creditsError: String? = null,
)

class PersonViewModel(
    private val metadataRepo: MetadataRepository,
    private val ratingsEnricher: RatingsEnricher? = null,
    private val prefsRepo: PreferencesRepository? = null,
    private val integrationSecretStore: IntegrationSecretStore? = null,
    private val family: com.torve.data.profile.FamilyControls? = null,
) {
    private var generation = 0
    private var loadJob: Job? = null
    private var enrichmentJob: Job? = null
    private var loadedKey: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = family?.let { com.torve.data.profile.ProfilePolicyStateFlow(it, PersonUiState()) } ?: MutableStateFlow(PersonUiState())
    val state: StateFlow<PersonUiState> = _state.asStateFlow()

    fun close() { generation++; scope.cancel() }

    fun loadPerson(personId: Int) = loadPerson(personId, false)
    fun retryPerson(personId: Int) = loadPerson(personId, true)

    private fun loadPerson(personId: Int, force: Boolean) {
        val owner = family?.contentSessionKey()
        val key = "$owner:$personId"
        if (!force && loadedKey == key && (loadJob?.isActive == true ||
                !_state.value.isLoading && _state.value.error == null && _state.value.creditsError == null)) return
        loadJob?.cancel(); enrichmentJob?.cancel()
        val request = ++generation
        loadedKey = key
        fun current() = request == generation && owner == family?.contentSessionKey()
        loadJob = scope.launch {
            _state.value = PersonUiState()
            val person = try {
                withTimeoutOrNull(8_000) { metadataRepo.getPersonDetail(personId) }
                    ?.takeIf { it.name.isNotBlank() } ?: error("Actor detail unavailable")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (current()) _state.update { it.copy(isLoading = false,
                    error = com.torve.presentation.error.UserFacingError.CONTENT_LOAD_FAILED.messageKey) }
                return@launch
            }
            if (!current()) return@launch
            // The identity is useful immediately; a slow filmography never hides it.
            _state.value = PersonUiState(isLoading = false, isCreditsLoading = true,
                personName = person.name, profileUrl = TmdbMappers.profileUrl(person.profilePath),
                biography = person.biography, knownFor = person.knownForDepartment.orEmpty())
            try {
                val complete = withTimeoutOrNull(12_000) {
                    if (metadataRepo is ProgressivePersonCredits) {
                        metadataRepo.personCreditsUpdates(personId).collect { credits ->
                            val hydrated = ratingsEnricher?.hydrateListFromCache(credits) ?: credits
                            if (current()) _state.update { it.copy(credits = hydrated) }
                        }
                    } else {
                        val credits = metadataRepo.getPersonCredits(personId)
                        val hydrated = ratingsEnricher?.hydrateListFromCache(credits) ?: credits
                        if (current()) _state.update { it.copy(credits = hydrated) }
                    }
                    true
                } == true
                if (!current()) return@launch
                _state.update { it.copy(isCreditsLoading = false,
                    creditsError = if (complete) null else com.torve.presentation.error.UserFacingError.CONTENT_LOAD_FAILED.messageKey) }
                enrichCredits(_state.value.credits, request, owner)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (current()) _state.update { it.copy(isCreditsLoading = false,
                    creditsError = com.torve.presentation.error.UserFacingError.CONTENT_LOAD_FAILED.messageKey) }
            }
        }
    }

    private fun enrichCredits(credits: List<MediaItem>, request: Int, owner: String?) {
        val enricher = ratingsEnricher ?: return
        if (credits.isEmpty()) return
        enrichmentJob = scope.launch {
            val apiKey = try {
                integrationSecretStore?.get(IntegrationSecretKey.MDBLIST_API_KEY)
                    ?: prefsRepo?.getString(SettingsViewModel.KEY_MDBLIST_API_KEY)
                    ?: MdbListApi.DEFAULT_API_KEY
            } catch (_: Exception) {
                MdbListApi.DEFAULT_API_KEY
            }
            for (batch in credits.chunked(12)) {
                if (request != generation || owner != family?.contentSessionKey()) return@launch
                val enriched = try { enricher.enrichList(batch, apiKey) }
                    catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { continue }
                if (request != generation || owner != family?.contentSessionKey()) return@launch
                _state.update { state -> state.copy(credits = mergeCreditRatings(state.credits, enriched)) }
            }
        }
    }

    private fun mergeCreditRatings(
        current: List<MediaItem>,
        enriched: List<MediaItem>,
    ): List<MediaItem> {
        val byStableId = enriched.associateBy { "${it.type.name}:${it.tmdbId ?: it.id}" }
        return current.map { item ->
            byStableId["${item.type.name}:${item.tmdbId ?: item.id}"]?.copy(creditCharacter = item.creditCharacter, creditJob = item.creditJob, creditIsCrew = item.creditIsCrew, genreIds = item.genreIds) ?: item
        }
    }
}
