package com.torve.android.ui.transfer

import com.torve.presentation.pairing.TvPairingSignInViewModel

private val signInCode = Regex("[A-Za-z0-9]{6}")

// The claim API consumes six characters. Never send a truncated QR payload.
internal fun decodeTvSignInQr(payload: String): String? =
    TvPairingSignInViewModel.extractCodeFromQrPayload(payload)?.takeIf(signInCode::matches)

/** ML Kit delivers success callbacks on main. The analyzer can read [closed] off main. */
internal class QrDelivery {
    @Volatile
    var closed = false
        private set

    fun cancel() {
        closed = true
    }

    fun offer(
        values: List<String>,
        decode: (String) -> String?,
        onRejected: () -> Unit,
        onAccepted: (String) -> Unit,
    ) {
        if (closed || values.isEmpty()) return
        val accepted = values.firstNotNullOfOrNull(decode) ?: return onRejected()
        closed = true
        onAccepted(accepted)
    }
}
