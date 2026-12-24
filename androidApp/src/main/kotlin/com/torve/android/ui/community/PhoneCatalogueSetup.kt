package com.torve.android.ui.community

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.data.addon.ExtensionRuntimePolicy
import com.torve.data.auth.UserIdProvider
import com.torve.data.auth.withPersonalDataScope
import com.torve.domain.model.AddonCatalog
import com.torve.domain.model.AiRecommendationCatalogPolicy
import com.torve.domain.repository.AddonRepository
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

internal fun AddonCatalog.supportsPhoneSearch(mediaType: String): Boolean =
    (mediaType == "all" || type == mediaType || (mediaType == "tv" && type == "series")) &&
        extra.any { it.name == "search" } && !AiRecommendationCatalogPolicy.isRemoved(id, name.orEmpty())

// Empty shelves do not imply a missing extension. Only inspect the active profile’s
// local manifests on a visible empty page. Never probe a provider to decide the hint.
@Composable
internal fun PhoneCataloguePrompt(
    settings: SettingsViewModel, mediaType: String, isActive: Boolean,
    onManage: () -> Unit, modifier: Modifier = Modifier,
    repository: AddonRepository = koinInject(), ids: UserIdProvider = koinInject(),
) {
    val preferences by settings.state.collectAsState()
    if (!preferences.tmdbExtensionsLoaded || preferences.tmdbCatalogueEnabled) return
    val owner = preferences.personalDataUserId
    var hasSearch by remember(owner, mediaType) { mutableStateOf(false) }
    LaunchedEffect(owner, mediaType, isActive) {
        if (!isActive) return@LaunchedEffect
        hasSearch = try {
            ids.withPersonalDataScope {
                withContext(Dispatchers.IO) {
                    repository.getEnabledAddons().any { addon ->
                        addon.manifest.catalogs.any { it.supportsPhoneSearch(mediaType) }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }
    PhoneCatalogueSetup(
        hasSearch = hasSearch,
        onEnable = if (ExtensionRuntimePolicy.userMetadataOnly) null else ({ settings.setTmdbCatalogueEnabled(true) }),
        onManage = onManage, modifier = modifier,
    )
}

@Composable
internal fun PhoneCatalogueSetup(
    hasSearch: Boolean, onEnable: (() -> Unit)?, onManage: () -> Unit, modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.phone_setup_title), style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() })
        if (hasSearch) Text(stringResource(R.string.phone_setup_search_hint),
            modifier = Modifier.testTag("extensions.search.hint"))
        if (onEnable != null) {
            Text(stringResource(R.string.phone_setup_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onEnable, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("extensions.enable.catalogue")) { Text(stringResource(R.string.phone_setup_enable)) }
        }
        OutlinedButton(onClick = onManage, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .testTag("extensions.manage")) { Text(parityLabel("Manage extensions")) }
    }
}

@Composable
internal fun PhoneCatalogueSearch(query: String, onChange: (String) -> Unit, busy: Boolean, onSubmit: (String) -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val canSearch = !busy && query.trim().length >= 2
    fun submit() {
        if (canSearch) {
            keyboard?.hide()
            onSubmit(query.trim())
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(query, onChange, singleLine = true,
            placeholder = { Text(parityLabel("Search this catalogue")) },
            modifier = Modifier.weight(1f).localizedUiDescription("Search this catalogue").testTag("extensions.query"),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }))
        Button(onClick = ::submit, enabled = canSearch, modifier = Modifier.testTag("extensions.submit")) {
            Text(parityLabel("Search"))
        }
    }
}
