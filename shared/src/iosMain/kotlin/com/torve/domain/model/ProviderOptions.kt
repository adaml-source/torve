package com.torve.domain.model

import com.torve.domain.integrations.IntegrationSecretKey

internal actual val sharedDownloadService: DebridServiceType? = null
internal actual val localClientOptions: Set<String>? = setOf("none", "sabnzbd", "nzbget", "nzbvortex", "alldebrid")
internal actual val providerAliases: Map<String, IntegrationSecretKey> = emptyMap()
internal actual val additionalServiceLabels: Map<DebridServiceType, String> = emptyMap()
