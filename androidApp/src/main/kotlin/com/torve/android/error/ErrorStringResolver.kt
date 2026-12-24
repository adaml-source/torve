package com.torve.android.error

import android.content.Context
import com.torve.android.R
import com.torve.presentation.error.UserFacingError
import com.torve.presentation.error.defaultMessage

internal fun resolvePlaylistError(context: Context, key: String?): String? =
    if (key == UserFacingError.CHANNEL_LOAD_FAILED.messageKey) context.getString(R.string.playlist_check_url)
    else resolveErrorKey(context, key)

/**
 * Resolves a [UserFacingError] to a localized Android string resource.
 * Falls back to the built-in default English message when the resource
 * is not available.
 */
fun UserFacingError.resolve(context: Context): String {
    val resId = context.resources.getIdentifier(messageKey, "string", context.packageName)
    return if (resId != 0) context.getString(resId) else defaultMessage()
}

/**
 * Resolves a [UserFacingError.messageKey] string to its localized message.
 * Use this when the UI state stores the messageKey rather than the enum.
 */
fun resolveErrorKey(context: Context, messageKey: String?): String? {
    when (messageKey) {
        null -> return null
        "error_playlist_too_large" -> return context.getString(com.torve.android.R.string.error_playlist_too_large)
        "error_playlist_invalid" -> return context.getString(com.torve.android.R.string.error_playlist_invalid)
    }
    val resId = context.resources.getIdentifier(messageKey, "string", context.packageName)
    return if (resId != 0) {
        context.getString(resId)
    } else {
        com.torve.presentation.error.defaultUserFacingMessages[messageKey]
            ?: com.torve.presentation.error.defaultUserFacingMessages["error_unknown"]
    }
}
