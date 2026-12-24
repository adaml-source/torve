package com.torve.data.account

import com.torve.data.auth.profileDataUserId
import com.torve.data.progress.readPreferenceSafely
import com.torve.db.TorveDatabase
import com.torve.util.ioDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One pending value per shared key. The account owns the queue, the profile owns the visible value. */
internal class SharedSettingOutbox(private val db: TorveDatabase) {
    private val queries get() = db.torveQueries
    private val prefix = "account_settings_pending_v1:"

    suspend fun stage(account: String, key: String, value: String?) = withContext(ioDispatcher) {
        require(AccountSettingsSyncPolicy.isSharedKey(key))
        val profile = if (key.startsWith("profilepref_v1:"))
            key.removePrefix("profilepref_v1:").substringBefore(':') else "default"
        val owner = profileDataUserId(account, profile)
        val localKey = key.substringAfterLast(':')
        db.transaction {
            if (value == null) queries.deletePreference(owner, localKey)
            else queries.setPreference(owner, localKey, value)
            queries.setPreference(account, prefix + key, Json.encodeToString(value))
        }
    }

    suspend fun pending(account: String): Map<String, String?> = withContext(ioDispatcher) {
        db.transactionWithResult {
            val result = mutableMapOf<String, String?>()
            for (stored in queries.matchingPreferenceKeys(account, prefix + "*").executeAsList()) {
                val key = stored.removePrefix(prefix)
                if (!AccountSettingsSyncPolicy.isSharedKey(key)) continue
                val raw = checkNotNull(queries.readPreferenceSafely(account, stored))
                result[key] = Json.decodeFromString<String?>(raw)
            }
            result
        }
    }

    suspend fun acknowledge(account: String, sent: Map<String, String?>) = withContext(ioDispatcher) {
        db.transaction {
            for ((key, value) in sent) {
                val stored = prefix + key
                // The user can edit again while PATCH is in flight.
                if (queries.readPreferenceSafely(account, stored) == Json.encodeToString(value)) {
                    queries.deletePreference(account, stored)
                }
            }
        }
    }
}
