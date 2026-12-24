package com.torve.data.account

import com.torve.data.auth.AuthClient
import com.torve.data.auth.PersonalDataScope
import com.torve.db.TorveDatabase
import com.torve.domain.repository.DeviceLocalSettingsRepository
import com.torve.presentation.error.UserFacingError
import com.torve.presentation.settings.SettingsRefreshNotifier
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock

data class AccountSettingsSyncState(
    val isRefreshing: Boolean = false,
    val hasPendingPush: Boolean = false,
    val lastFetchedAt: Long? = null,
    val lastRemoteUpdatedAt: String? = null,
    val lastError: String? = null,
)

data class AccountSettingsRefreshResult(
    val appliedChanges: Boolean = false,
    val skipped: Boolean = false,
    val error: String? = null,
)

interface AccountSettingsRepository {
    val state: StateFlow<AccountSettingsSyncState>

    suspend fun syncAfterSignIn(): AccountSettingsRefreshResult
    suspend fun refreshIfStale(force: Boolean = false): AccountSettingsRefreshResult
    suspend fun saveSharedSetting(account: String, key: String, value: String?)
    suspend fun clearSessionState()
}

class AccountSettingsRepositoryImpl(
    private val authClient: AuthClient,
    private val accountSettingsApi: AccountSettingsApi,
    private val localSettingsRepository: DeviceLocalSettingsRepository,
    private val settingsRefreshNotifier: SettingsRefreshNotifier,
    database: TorveDatabase,
    private val profileIdProvider: () -> String = { "default" },
) : AccountSettingsRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val outbox = SharedSettingOutbox(database)
    private val network = Mutex()
    private val localChanges = Mutex()
    private val _state = MutableStateFlow(AccountSettingsSyncState())
    override val state: StateFlow<AccountSettingsSyncState> = _state.asStateFlow()

    override suspend fun syncAfterSignIn(): AccountSettingsRefreshResult {
        return refreshInternal(force = true, allowMigration = true)
    }

    override suspend fun refreshIfStale(force: Boolean): AccountSettingsRefreshResult {
        return refreshInternal(force = force, allowMigration = false)
    }

    private fun currentAccount() = authClient.authUserFlow.value?.id?.takeIf { it.isNotBlank() }

    override suspend fun saveSharedSetting(account: String, key: String, value: String?) {
        localChanges.withLock {
            if (account != currentAccount()) return
            outbox.stage(account, key, value)
            _state.update { it.copy(hasPendingPush = true, lastError = null) }
        }
        // Never hold the write lock across network I/O. A newer edit must be
        // durable immediately, including while an old acknowledgment is in flight.
        scope.launch {
            network.withLock {
                if (account != currentAccount()) return@withLock
                try {
                    val token = checkNotNull(authClient.getValidAccessTokenForUser(account))
                    flushPending(account, token)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (account == currentAccount()) _state.update {
                        it.copy(hasPendingPush = true, lastError = UserFacingError.SYNC_FAILED.messageKey)
                    }
                }
            }
        }
    }

    private suspend fun flushPending(account: String, token: String) {
        val sent = outbox.pending(account)
        if (sent.isEmpty()) return
        _state.update { it.copy(hasPendingPush = true) }
        val patch = sent.flatMap { (key, value) ->
            AccountSettingsSyncPolicy.outgoingRemoteSettings(key, value).entries
        }.associate { it.key to it.value }
        val response = accountSettingsApi.patchAccountSettings(token, patch)
        check(account == currentAccount())
        check(patch.all { (key, value) ->
            if (value == null) key in response.removedKeys else response.settings[key] == value
        }) { "Shared settings were not acknowledged" }
        localChanges.withLock {
            outbox.acknowledge(account, sent)
            val remaining = outbox.pending(account).isNotEmpty()
            if (account == currentAccount()) _state.update {
                it.copy(hasPendingPush = remaining, lastRemoteUpdatedAt = response.updatedAt, lastError = null)
            }
        }
    }

    override suspend fun clearSessionState() {
        localSettingsRepository.remove(KEY_LAST_FETCHED_AT)
        localSettingsRepository.remove(KEY_REMOTE_UPDATED_AT)
        localSettingsRepository.remove(KEY_MIGRATION_DONE)
        _state.value = AccountSettingsSyncState()
    }

    private suspend fun refreshInternal(
        force: Boolean,
        allowMigration: Boolean,
    ): AccountSettingsRefreshResult = network.withLock {
        val account = currentAccount() ?: return@withLock AccountSettingsRefreshResult(skipped = true)
        val profile = profileIdProvider()
        withContext(PersonalDataScope(account, profile)) {
            val pending = outbox.pending(account).isNotEmpty()
            if (!force && !pending && !isStale()) {
                return@withContext AccountSettingsRefreshResult(skipped = true)
            }
            _state.update { it.copy(isRefreshing = true, hasPendingPush = pending, lastError = null) }
            try {
                val token = authClient.getValidAccessTokenForUser(account)
                if (token == null && !pending) return@withContext AccountSettingsRefreshResult(skipped = true)
                checkNotNull(token)
                if (pending) flushPending(account, token)
                val response = accountSettingsApi.getAccountSettings(token)
                check(account == currentAccount() && profile == profileIdProvider())
                val applied = localChanges.withLock {
                    // Ignore a GET taken before an edit, even if it carries an explicit removal.
                    val protected = outbox.pending(account).keys
                    val values = AccountSettingsSyncPolicy.normalizeRemoteSettings(response.settings) - protected
                    val removed = response.removedKeys.mapTo(mutableSetOf()) {
                        if (it == AccountSettingsSyncPolicy.KEY_LANGUAGE) SettingsViewModel.KEY_APP_LANGUAGE else it
                    } - protected
                    applyRemoteSettings(values - removed, removed)
                }
                if (allowMigration && outbox.pending(account).isEmpty()) {
                    reconcileLocalToRemote(token, response.settings, response.removedKeys)
                }
                localSettingsRepository.setString(KEY_MIGRATION_DONE, TRUE)
                localSettingsRepository.setString(KEY_LAST_FETCHED_AT, nowMs().toString())
                response.updatedAt?.let { localSettingsRepository.setString(KEY_REMOTE_UPDATED_AT, it) }
                _state.update { it.copy(lastFetchedAt = nowMs(), lastRemoteUpdatedAt = response.updatedAt) }
                AccountSettingsRefreshResult(appliedChanges = applied)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (account == currentAccount()) _state.update { it.copy(lastError = UserFacingError.SYNC_FAILED.messageKey) }
                AccountSettingsRefreshResult(error = UserFacingError.SYNC_FAILED.messageKey)
            } finally {
                _state.update { it.copy(isRefreshing = false) }
            }
        }
    }

    private suspend fun applyRemoteSettings(
        normalized: Map<String, String>,
        removedKeys: Set<String>,
    ): Boolean {
        var changed = false
        for (key in removedKeys.filter(AccountSettingsSyncPolicy::isSharedKey)) {
            val scopedKey = if (key.startsWith("profilepref_v1:")) key else "profilepref_v1:default:$key"
            if (localSettingsRepository.getString(scopedKey) != null) {
                localSettingsRepository.remove(scopedKey); changed = true
            }
        }
        fun scoped(key: String) = if (key.startsWith("profilepref_v1:")) key else "profilepref_v1:default:$key"
        val local = localSettingsRepository.getStrings(normalized.keys.map(::scoped)).toMutableMap()
        for ((key, value) in normalized) {
            val scopedKey = scoped(key)
            val localValue = local.put(scopedKey, value)
            if (localValue != value) {
                localSettingsRepository.setString(scopedKey, value)
                changed = true
            }
        }
        // Security: _sync_payload is no longer imported. Secrets are device-local only.
        if (changed) {
            settingsRefreshNotifier.notifyRefresh(nowMs())
        }
        return changed
    }

    private suspend fun reconcileLocalToRemote(
        token: String,
        remoteSettings: Map<String, String>,
        removedKeys: Set<String>,
    ) {
        // Find local shared keys that the backend doesn't have yet and push them.
        val patch = mutableMapOf<String, String?>()
        val keys = AccountSettingsSyncPolicy.sharedKeys()
        val local = localSettingsRepository.getStrings(keys.map { "profilepref_v1:default:$it" })
        for (key in keys) {
            val localValue = local["profilepref_v1:default:$key"] ?: continue
            val outgoing = AccountSettingsSyncPolicy.outgoingRemoteSettings(key, localValue)
            for ((remoteKey, remoteValue) in outgoing) {
                if (remoteValue != null && !remoteSettings.containsKey(remoteKey) && remoteKey !in removedKeys) {
                    patch[remoteKey] = remoteValue
                }
            }
        }
        // Request sites existed as device-local preferences before they were synced.
        val profile = profileIdProvider()
        if (profile != "default") {
            val key = "profilepref_v1:$profile:${SettingsViewModel.KEY_SEERR_REQUEST_SITE_URLS}"
            if (key !in remoteSettings && key !in removedKeys) {
                localSettingsRepository.getString(key)?.let { patch[key] = it }
            }
        }
        // Security: sync payloads with secrets are no longer pushed to the backend.
        // Only non-sensitive preference keys are synced via account settings.
        if (patch.isNotEmpty()) {
            val response = accountSettingsApi.patchAccountSettings(token, patch)
            response.updatedAt?.let { localSettingsRepository.setString(KEY_REMOTE_UPDATED_AT, it) }
        }
    }

    private suspend fun isStale(): Boolean {
        val lastFetchedAt = localSettingsRepository.getString(KEY_LAST_FETCHED_AT)?.toLongOrNull()
            ?: return true
        return nowMs() - lastFetchedAt >= STALE_AFTER_MS
    }

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    private companion object {
        const val KEY_LAST_FETCHED_AT = "account_settings_last_fetched_at"
        const val KEY_REMOTE_UPDATED_AT = "account_settings_remote_updated_at"
        const val KEY_MIGRATION_DONE = "account_settings_migration_done"

        const val TRUE = "true"
        const val STALE_AFTER_MS = 5 * 60 * 1000L
    }
}
