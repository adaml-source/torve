package com.torve.presentation.panda

import com.torve.data.panda.PandaProvider

internal actual val additionalPandaProviders: List<PandaProvider> = listOf(
        PandaProvider("premiumize", "Premiumize", listOf("oauth", "apikey"), helpUrl = "https://www.premiumize.me/account"),
        PandaProvider("torbox", "TorBox", listOf("apikey"), helpUrl = "https://torbox.app/settings"),
)
