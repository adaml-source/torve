package com.torve.presentation.detail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel

/** Only permanent destination release ends the owner. Covering Details with a player does not. */
internal fun CoroutineScope.releaseDetailSession() = cancel()
