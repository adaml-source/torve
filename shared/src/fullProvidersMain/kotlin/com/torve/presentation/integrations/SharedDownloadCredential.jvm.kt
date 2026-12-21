package com.torve.presentation.integrations

import com.torve.domain.integrations.IntegrationSecretKey
import com.torve.domain.integrations.IntegrationSecretStore
import com.torve.domain.integrations.IntegrationStorageMode

internal actual suspend fun IntegrationSecretStore.findSharedCredential() = findTorBoxCredential()
internal actual suspend fun IntegrationSecretStore.syncSharedCredential(value: String?) = syncTorBoxCredentialPair(value)
internal actual suspend fun IntegrationSecretStore.setSharedCredentialStorageMode(mode: IntegrationStorageMode) = setTorBoxCredentialStorageMode(mode)
