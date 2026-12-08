package com.torve.android.ui.watchlist

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import com.torve.data.integrations.ServerLibraryConnection
import com.torve.presentation.library.ServerLibraryViewModel

/** Lives with the navigation entry, including while a player or person route covers it. */
internal class ServerLibraryNavigationState : ViewModel() {
    private var owner = ""
    private var active: ServerLibraryNavigationSession? = null
    fun session(identity: String, initial: () -> ServerLocation): ServerLibraryNavigationSession {
        if (active == null || owner != identity) {
            active?.close(); owner = identity; active = ServerLibraryNavigationSession(initial())
        }
        return active!!
    }
    override fun onCleared() { active?.close() }
}

internal class ServerLibraryNavigationSession(initial: ServerLocation) {
    var pages by mutableStateOf(listOf(initial))
    val controllers = mutableMapOf<String, ServerLibraryViewModel>()
    private val roots = linkedMapOf<String, ServerLocation>()
    fun rememberRoot(connection: ServerLibraryConnection) { roots[connection.key] = pages.first() }
    fun switchServer(connection: ServerLibraryConnection, provider: String) {
        pages = listOf(roots.getOrPut(connection.key) { ServerLocation(provider = provider, server = connection.url) })
    }
    fun back(fallback: () -> Unit) {
        if (pages.size <= 1) fallback()
        else {
            val leaving = pages.last()
            controllers.remove(leaving.id)?.close()
            pages = pages.dropLast(1)
        }
    }
    fun close() { controllers.values.forEach { it.close() }; controllers.clear(); roots.clear() }
}
