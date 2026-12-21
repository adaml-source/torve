package com.torve.android.tv.screens

import com.torve.android.tv.components.tvSettingsLabel as localizedUiText

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.res.stringResource
import com.torve.android.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.torve.android.remote.TorveRemotePopup as Popup
import com.torve.android.tv.focus.TvFocusTargetId
import com.torve.android.tv.focus.rememberRegisteredTvFocusRequester
import com.torve.android.tv.focus.rememberTvModalFocusRestoreController
import com.torve.presentation.detail.DetailUiState

internal data class TvDetailsMenuAction(val id: String, val label: String, val onClick: () -> Unit)

/** Own the modal origin so both Back and action selection restore the More button. */
@Composable
internal fun TvDetailsMoreActions(
    screenId: String,
    title: String,
    actions: List<TvDetailsMenuAction>,
    listState: LazyListState,
    onContentFocused: (FocusRequester) -> Unit,
    requestOpen: Boolean,
    onOpened: () -> Unit,
    libraryStatusText: String? = null,
    librarySupportingText: String? = null,
    libraryState: DetailUiState? = null,
) {
    val controller = rememberTvModalFocusRestoreController("$screenId:more")
    val target = remember(screenId) {
        TvFocusTargetId(screenId, "hero_actions", "more", rowIndex = 0, itemIndex = 3, targetType = "button")
    }
    val requester = rememberRegisteredTvFocusRequester(controller, target)
    var open by remember { mutableStateOf(false) }
    val windowInfo = LocalWindowInfo.current
    val dismiss = {
        open = false
        controller.requestRestore(reason = "more_dismiss")
        Unit
    }
    LaunchedEffect(open, controller.pendingRestore?.restoreToken, windowInfo.isWindowFocused) {
        if (!open && windowInfo.isWindowFocused) {
            controller.restorePendingFocus(screenId, outerListState = listState)
        }
    }
    fun show() {
        controller.captureOrigin(target, outerListState = listState, reason = "more_open")
        open = true
    }
    LaunchedEffect(requestOpen) {
        if (requestOpen) {
            show()
            onOpened()
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DetailAction(stringResource(R.string.nav_more), Icons.Rounded.MoreHoriz,
            modifier = Modifier.focusRequester(requester),
            onFocused = {
                controller.markFocused(target)
                onContentFocused(requester)
            }, onClick = ::show)
        libraryState?.let { TvDetailsLibraryBadge(it) }
    }
    if (open) {
        val rows = actions.sortedBy { it.id != "choose_source" }.map { action ->
            val icon = when (action.id) {
                "choose_source" -> Icons.Rounded.SwapHoriz
                "favorites" -> Icons.Rounded.FavoriteBorder
                "watched" -> Icons.Rounded.CheckCircleOutline
                "rating" -> Icons.Rounded.StarBorder
                "synopsis" -> Icons.Rounded.Subject
                "trakt_lists", "collections" -> Icons.Rounded.List
                else -> Icons.Rounded.Add
            }
            val extra = if (action.id.startsWith("library_")) {
                listOfNotNull(libraryStatusText, librarySupportingText).joinToString(" · ")
            } else null
            DetailChoice(localizedUiText(action.label), extra, icon, groupStart = action.id == "trakt_lists",
                select = action.onClick)
        }
        DetailDrawer(stringResource(R.string.nav_more), title, rows, close = dismiss)
    }
}
