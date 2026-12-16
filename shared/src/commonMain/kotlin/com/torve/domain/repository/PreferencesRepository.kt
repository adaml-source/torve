package com.torve.domain.repository

interface PreferenceReader {
    suspend fun getString(key: String): String?
    suspend fun getStrings(keys: Collection<String>): Map<String, String?> = keys.associateWith { getString(it) }
}

interface PreferencesRepository : PreferenceReader {
    suspend fun setString(key: String, value: String)
    suspend fun remove(key: String)
}
