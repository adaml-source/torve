package com.torve.data.ai

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Installed by Apple hosts. Missing UI or declined permission prevents the request. */
interface AppleAiConsentReply { fun complete(allowed: Boolean) }
interface AppleAiConsentPresenter { fun request(provider: String, reply: AppleAiConsentReply) }

object AppleAiConsent {
    internal var required: Boolean = false
    var presenter: AppleAiConsentPresenter? = null

    suspend fun request(provider: String): Boolean = suspendCancellableCoroutine { continuation ->
        val show = presenter
        if (show == null) {
            continuation.resume(false)
        } else {
            show.request(provider, object : AppleAiConsentReply {
                override fun complete(allowed: Boolean) {
                    if (continuation.isActive) continuation.resume(allowed)
                }
            })
        }
    }
}
