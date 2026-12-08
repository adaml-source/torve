package com.torve.android.ui.detail

import com.torve.android.ui.community.parityLabel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.data.integrations.SeerrGuestRequests
import com.torve.data.profile.FamilyControls
import com.torve.domain.integrations.MediaLifecycleState
import com.torve.domain.model.MediaItem
import com.torve.domain.model.MediaType
import com.torve.domain.repository.MetadataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
internal fun SeerrGuestRequestDialog(
    item: MediaItem,
    season: Int,
    sites: List<String>,
    names: Map<String, String>,
    onSetup: (() -> Unit)? = null,
    onResult: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val requests: SeerrGuestRequests = koinInject()
    val users: UserIdProvider = koinInject()
    val family: FamilyControls = koinInject()
    val metadata: MetadataRepository = koinInject()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var needsSignIn by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selection by remember { mutableStateOf<String?>(null) }
    val isSeries = item.type == MediaType.SERIES
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(parityLabel("Request from Seerr")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (isSeries) stringResource(com.torve.android.R.string.l10n_series_season, item.title, season) else item.title)
                Text(stringResource(R.string.seerr_guest_request_details))
                if (busy) Text(parityLabel("Sending request…"))
                error?.let { Text(it) }
                for (site in sites) {
                    val name = names[site]
                    val address = site.removePrefix("https://")
                    val label = if (name != null) "$name · $address" else address
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                        onClick = {
                            selection = site
                            error = null
                            needsSignIn = false
                        },
                    ) { Text(if (selection == site) "✓ $label" else label) }
                }
            }
        },
        confirmButton = {
            val site = selection?.takeIf { it in sites }
            if (needsSignIn && onSetup != null) {
                TextButton(onClick = onSetup) { Text(parityLabel("Open Seerr setup")) }
            } else if (site != null) {
                Button(enabled = !busy && !needsSignIn, onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val request = users.withPersonalDataScope {
                                check(family.state.value.let { it.loaded && !it.isKids && !it.needsUnlock }) {
                                    "Seerr is unavailable for this profile."
                                }
                                if (!requests.signedIn(site)) {
                                    needsSignIn = true
                                    error = "Sign in to this Seerr site first."
                                    return@withPersonalDataScope null
                                }
                                val imdb = item.imdbId ?: item.id.takeIf { it.matches(Regex("tt[0-9]+")) }
                                val tmdb = item.tmdbId ?: imdb?.let {
                                    metadata.findByImdbId(it, if (isSeries) "tv" else "movie")?.tmdbId
                                }
                                requests.submit(site, item.copy(tmdbId = tmdb), season)
                            } ?: return@launch
                            val text = if (request.state == MediaLifecycleState.AVAILABLE) "Already available on this server."
                            else "Request sent to ${names[site] ?: site.removePrefix("https://")}."
                            onResult(text)
                            onDismiss()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message?.takeIf { it.length < 170 } ?: "Couldn’t send the Seerr request."
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(parityLabel("Send request")) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(parityLabel("Close")) } },
    )
}
