package com.torve.android.tv.screens

import androidx.compose.runtime.*
import com.torve.android.tv.components.tvSettingsLabel

private enum class LibraryGroup { LISTS, FILES }

/** Keep the collection and its focus mounted behind the same drawer as Live TV. */
@Composable
internal fun TvLibraryMore(filesAvailable: Boolean, onBack: () -> Unit, onOpen: (String) -> Unit) {
    var group by remember { mutableStateOf<LibraryGroup?>(null) }
    var restore by remember { mutableIntStateOf(0) }
    val entries = when (group) {
        LibraryGroup.LISTS -> listOf(
            BrowseItem("Trakt lists") { onOpen("trakt") },
            BrowseItem("MDBList") { onOpen("mdblist") },
            BrowseItem("Saved collections") { onOpen("collections") },
            BrowseItem("Catalog groups") { onOpen("groups") },
        )
        LibraryGroup.FILES -> buildList {
            if (filesAvailable) add(BrowseItem("Files") { onOpen("files") })
            add(BrowseItem("Cloud files") { onOpen("cloud") })
        }
        null -> listOf(
            BrowseItem("Lists", page = LibraryGroup.LISTS) { restore = 0; group = LibraryGroup.LISTS },
            BrowseItem("Files", page = LibraryGroup.FILES) { restore = 1; group = LibraryGroup.FILES },
            BrowseItem("Requests") { onOpen("requests") },
            BrowseItem("Profiles", divider = true) { onOpen("profiles") },
            BrowseItem("Receive connections") { onOpen("receive") },
        )
    }
    val title = when (group) {
        LibraryGroup.LISTS -> "Lists"
        LibraryGroup.FILES -> "Files"
        null -> "More"
    }
    BrowsePanel(title, tvSettingsLabel("Library"), entries, root = group == null,
        initial = if (group == null) restore else 0) {
        if (group != null) group = null else onBack()
    }
}
