package com.torve.presentation.integrations

import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.integrations.IntegrationStorageMode
import com.torve.domain.model.credentialKey
import com.torve.domain.model.sharedDownloadService

internal val sharedCredentialKeys = sharedDownloadService?.let {
    setOf(it.credentialKey, IntegrationSecretKey.PANDA_DOWNLOAD_CLIENT_API_KEY)
}.orEmpty()

internal expect suspend fun IntegrationSecretStore.findSharedCredential(): String?
internal expect suspend fun IntegrationSecretStore.syncSharedCredential(value: String? = null): Boolean
internal expect suspend fun IntegrationSecretStore.setSharedCredentialStorageMode(mode: IntegrationStorageMode)
