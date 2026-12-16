package com.torve.domain.repository

interface DeviceLocalSettingsRepository : PreferenceReader {
    suspend fun setString(key: String, value: String)
    suspend fun remove(key: String)
}
