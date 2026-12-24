package com.torve.android.ui.search

/** Null keeps the public route. A draft is only sent after choosing a catalogue and submitting. */
internal fun extensionSearchDraft(publicEnabled: Boolean, useExtensions: Boolean, query: String): String? =
    when {
        !publicEnabled -> ""
        useExtensions -> query
        else -> null
    }
