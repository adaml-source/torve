package com.torve.android.tv.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torve.android.R
import com.torve.android.tv.components.TvClickToEditOutlinedTextField
import com.torve.android.tv.components.TvWorkflowAction
import com.torve.android.tv.components.TvWorkflowDialog
import com.torve.android.ui.theme.*
import com.torve.data.ai.KeywordSearchService
import com.torve.domain.model.CustomSection
import com.torve.domain.model.CustomSectionFilters
import com.torve.domain.model.HomeSectionConfig
import com.torve.domain.model.HomeSection
import com.torve.presentation.home.HomeViewModel
import com.torve.presentation.settings.SettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.koin.compose.koinInject
import java.util.UUID

@Composable
fun TvHomeLayoutScreen(
    railFocusRequester: FocusRequester,
    onBack: () -> Unit,
    onFirstContentRequester: (FocusRequester) -> Unit,
    onContentFocused: (FocusRequester) -> Unit,
    entryFocusRequester: FocusRequester,
    onEntryFocusReadyChanged: (Boolean) -> Unit = {},
    onEntryFocusFocused: () -> Unit = {},
    homeViewModel: HomeViewModel = koinInject(),
    settingsViewModel: SettingsViewModel = koinInject(),
    keywordSearchService: KeywordSearchService = koinInject(),
    embedded: Boolean = false,
) {
    BackHandler { onBack() }
    val configs by homeViewModel.sectionConfigs.collectAsState()
    val customSections by homeViewModel.customSections.collectAsState()
    val homeLayoutOrder by homeViewModel.homeLayoutOrder.collectAsState()
    val settingsState by settingsViewModel.state.collectAsState()
    val rows = remember(configs, customSections, homeLayoutOrder) {
        val positions = homeLayoutOrder.withIndex().associate { it.value to it.index }
        (configs.map { TvHomeLayoutEntry.BuiltIn(it) } + customSections.map { TvHomeLayoutEntry.Custom(it) })
            .sortedWith(compareBy<TvHomeLayoutEntry> { positions[it.key] ?: (10_000 + it.order) }.thenBy { it.order })
    }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    // The settings browser restores this list's viewport. Its first button can
    // be off screen (and disposed) after a reorder. Restore by identity, not index.
    var lastControl by rememberSaveable { mutableStateOf("create_custom") }
    val entryKey = remember(entryFocusRequester) {
        lastControl.takeIf { key ->
            key == "reset" || key == "hero_movie" || key == "hero_tv" || rows.any { it.key == key }
        } ?: "create_custom"
    }
    fun focused(key: String, requester: FocusRequester) {
        if (embedded) lastControl = key
        onContentFocused(requester)
    }
    var editor by remember { mutableStateOf<CustomSection?>(null) }
    var creatingSection by remember { mutableStateOf(false) }
    var editorOrigin by remember { mutableStateOf<FocusRequester?>(null) }
    var movingSectionKey by remember { mutableStateOf<String?>(null) }
    val windowInfo = LocalWindowInfo.current

    LaunchedEffect(editor, editorOrigin) {
        val origin = editorOrigin ?: return@LaunchedEffect
        if (editor != null) return@LaunchedEffect
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
        withFrameNanos { }
        if (runCatching { origin.requestFocus() }.isFailure) {
            runCatching { entryFocusRequester.requestFocus() }
        }
        editorOrigin = null
    }

    LaunchedEffect(entryFocusRequester) {
        onFirstContentRequester(entryFocusRequester)
        if (embedded) {
            val index = when (entryKey) {
                "create_custom" -> 1
                "hero_movie", "hero_tv" -> HOME_LAYOUT_STATIC_ITEM_COUNT - 1
                "reset" -> HOME_LAYOUT_STATIC_ITEM_COUNT + rows.size
                else -> HOME_LAYOUT_STATIC_ITEM_COUNT + rows.indexOfFirst { it.key == entryKey }
            }
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
        }
    }
    DisposableEffect(Unit) {
        onEntryFocusReadyChanged(false)
        onDispose { onEntryFocusReadyChanged(false) }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = if (embedded) PaddingValues(bottom = 14.dp) else PaddingValues(start = 40.dp, top = 20.dp, end = 40.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (embedded) 1.dp else 8.dp),
    ) {
        // Title
        item(key = "title") {
            if (!embedded) TvSettingCard(
                title = stringResource(R.string.tv_home_layout_title),
                subtitle = "",
                modifier = Modifier
                    .fillMaxWidth()
                    .focusProperties { left = railFocusRequester }
                    .onGloballyPositioned { onEntryFocusReadyChanged(true) },
                focusRequester = entryFocusRequester,
                onFocused = {
                    onEntryFocusFocused()
                    onContentFocused(entryFocusRequester)
                },
                onClick = onBack,
            )
        }

        item(key = "create_custom") {
            val requester = if (embedded && entryKey == "create_custom") entryFocusRequester else remember { FocusRequester() }
            TvSettingCard(
                title = stringResource(R.string.tv_home_layout_create_custom),
                subtitle = if (embedded) "+" else stringResource(R.string.tv_home_layout_create_custom_subtitle),
                modifier = Modifier.fillMaxWidth().focusProperties { left = railFocusRequester },
                focusRequester = requester,
                onFocused = { focused("create_custom", requester) },
                onClick = {
                    if (editor == null) {
                        creatingSection = true
                        editorOrigin = requester
                        editor = CustomSection(
                            id = UUID.randomUUID().toString(),
                            title = "",
                            order = (rows.maxOfOrNull { it.order } ?: -1) + 1,
                        )
                    }
                },
            )
        }

        item(key = "reorder_hint") {
            if (!embedded) Text(
                text = stringResource(R.string.tv_home_layout_instructions),
                style = MaterialTheme.typography.bodySmall,
                color = Ash,
                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp, start = 4.dp),
            )
        }

        item(key = "catalogue_heroes") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Movies" to "movie", "TV Shows" to "tv").forEach { (label, type) ->
                    val enabled = if (type == "movie") settingsState.moviesHeroEnabled else settingsState.showsHeroEnabled
                    val requester = if (embedded && entryKey == "hero_$type") entryFocusRequester else remember(type) { FocusRequester() }
                    TvSettingCard(title = com.torve.android.tv.components.tvSettingsLabel("Show featured hero · $label"), subtitle = com.torve.android.tv.components.tvSettingsLabel(if (enabled) "On" else "Off"),
                        modifier = Modifier.fillMaxWidth().focusProperties { left = railFocusRequester },
                        focusRequester = requester, onFocused = { focused("hero_$type", requester) },
                        onClick = { settingsViewModel.setCatalogueHeroEnabled(type, !enabled) })
                }
            }
        }
        itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
            val requester = if (embedded && entryKey == row.key) entryFocusRequester else remember(row.key) { FocusRequester() }
            val builtIn = (row as? TvHomeLayoutEntry.BuiltIn)?.config
            val custom = (row as? TvHomeLayoutEntry.Custom)?.section
            fun move(direction: Int) {
                val target = index + direction
                val currentKeys = rows.map { it.key }
                val newKeys = moveTvHomeLayoutRow(homeLayoutOrder, currentKeys, index, target) ?: return
                homeViewModel.updateHomeLayoutOrder(newKeys)
                scope.launch {
                    centerHomeLayoutRow(listState, target + HOME_LAYOUT_STATIC_ITEM_COUNT)
                    runCatching { requester.requestFocus() }
                }
            }
            HomeSectionRow(
                title = when {
                    custom != null -> custom.title
                    builtIn?.section == HomeSection.HERO -> com.torve.android.tv.components.tvSettingsLabel("Show featured hero · Home")
                    builtIn != null -> builtIn.customTitle
                        ?: com.torve.android.tv.components.tvSettingsLabel(builtIn.section.defaultTitle)
                    else -> ""
                },
                enabled = row.enabled,
                isCustom = custom != null,
                railFocusRequester = railFocusRequester,
                focusRequester = requester,
                onContentFocused = { focused(row.key, it) },
                isMoveMode = movingSectionKey == row.key,
                onToggleMoveMode = { movingSectionKey = row.key },
                onExitMoveMode = { movingSectionKey = null },
                onToggle = {
                    if (custom != null) {
                        creatingSection = false
                        editorOrigin = requester
                        editor = custom
                    } else if (builtIn != null) {
                        homeViewModel.toggleSection(builtIn.section, !builtIn.enabled)
                    }
                },
                onMoveUp = { move(-1) },
                onMoveDown = { move(1) },
            )
        }

        // Reset to Defaults
        item(key = "reset") {
            val requester = if (embedded && entryKey == "reset") entryFocusRequester else remember { FocusRequester() }
            TvSettingCard(
                title = stringResource(R.string.tv_home_layout_reset),
                subtitle = stringResource(R.string.tv_home_layout_reset_subtitle),
                modifier = Modifier.fillMaxWidth().focusProperties { left = railFocusRequester },
                focusRequester = requester,
                onFocused = { focused("reset", requester) },
                onClick = { homeViewModel.resetSections() },
            )
        }

    }

    editor?.let { section ->
        TvCustomSectionDialog(
            section = section,
            isNew = creatingSection,
            onDismiss = { editor = null },
            duplicateExists = { draft ->
                homeViewModel.customSections.value.any { existing ->
                    existing.id != draft.id && existing.mediaType == draft.mediaType && existing.filters == draft.filters
                }
            },
            onSave = { draft ->
                if (editor?.id == draft.id) {
                    editor = null
                    if (creatingSection) homeViewModel.addCustomSection(draft)
                    else homeViewModel.updateCustomSection(draft)
                }
            },
            onDelete = {
                editor = null
                homeViewModel.deleteCustomSection(section.id)
            },
            keywordSearchService = keywordSearchService,
            aiProvider = settingsState.aiProvider,
            aiKey = settingsState.activeAiApiKey,
        )
    }
}

private sealed interface TvHomeLayoutEntry {
    val key: String
    val order: Int
    val enabled: Boolean

    data class BuiltIn(val config: HomeSectionConfig) : TvHomeLayoutEntry {
        override val key = "section:${config.section.name}"
        override val order = config.order
        override val enabled = config.enabled
    }

    data class Custom(val section: CustomSection) : TvHomeLayoutEntry {
        override val key = "custom:${section.id}"
        override val order = section.order
        override val enabled = section.enabled
    }
}

internal fun moveTvHomeLayoutRow(
    saved: List<String>,
    visible: List<String>,
    from: Int,
    to: Int,
): List<String>? {
    if (from !in visible.indices || to !in visible.indices || from == to) return null
    val edited = visible.toMutableList()
    edited.add(to, edited.removeAt(from))
    return com.torve.presentation.home.AppleHomeLayoutPolicy.reorderedKeys(saved + visible, edited)
}

private const val HOME_LAYOUT_STATIC_ITEM_COUNT = 4

@Composable
private fun TvCustomSectionDialog(
    section: CustomSection,
    isNew: Boolean,
    onDismiss: () -> Unit,
    duplicateExists: (CustomSection) -> Boolean,
    onSave: (CustomSection) -> Unit,
    onDelete: () -> Unit,
    keywordSearchService: KeywordSearchService,
    aiProvider: com.torve.data.ai.AiProvider,
    aiKey: String,
) {
    var title by remember(section.id) { mutableStateOf(section.title) }
    var mediaType by remember(section.id) { mutableStateOf(section.mediaType) }
    var enabled by remember(section.id) { mutableStateOf(section.enabled) }
    var aiQuery by remember(section.id) { mutableStateOf("") }
    var submittedQuery by remember(section.id) { mutableStateOf<String?>(null) }
    var suggestionFilters by remember(section.id) { mutableStateOf<CustomSectionFilters?>(null) }
    var error by remember(section.id) { mutableStateOf<String?>(null) }
    var deleteConfirmation by remember(section.id) { mutableStateOf(false) }
    var saved by remember(section.id) { mutableStateOf(false) }
    val mediaTypes = remember { listOf("movie", "tv", "both") }
    val aiAvailable = aiQuery.isNotBlank() && submittedQuery == null
    val duplicateMessage = stringResource(R.string.tv_home_layout_duplicate_custom)
    val canSave = title.isNotBlank() && submittedQuery == null &&
        (aiQuery.isBlank() || suggestionFilters != null) && !saved

    LaunchedEffect(submittedQuery) {
        val query = submittedQuery ?: return@LaunchedEffect
        error = null
        try {
            val result = if (aiKey.isBlank()) keywordSearchService.searchCatalogueForCustomRow(query, mediaType)
                else keywordSearchService.searchForCustomRow(aiProvider, aiKey, query)
            suggestionFilters = result.customRowFilters()
            if (title.isBlank()) title = result.title
            result.mediaType?.let { mediaType = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Search failed"
        } finally {
            if (submittedQuery == query) submittedQuery = null
        }
    }

    if (deleteConfirmation) {
        TvWorkflowDialog(stringResource(R.string.flow_delete_named, section.title), { deleteConfirmation = false }, null) {
            TvWorkflowAction(stringResource(R.string.common_delete), onDelete, destructive = true)
        }
    } else {
        val label = if (isNew) stringResource(R.string.tv_home_layout_create_custom) else section.title
        TvWorkflowDialog(label, onDismiss, null) {
            Column(
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvClickToEditOutlinedTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        error = null
                    },
                    label = { Text(stringResource(R.string.tv_home_layout_section_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TvWorkflowAction(
                    label = stringResource(R.string.tv_home_layout_media_type),
                    subtitle = when (mediaType) {
                        "movie" -> com.torve.android.tv.components.tvSettingsLabel("Movies")
                        "tv" -> com.torve.android.tv.components.tvSettingsLabel("TV Shows")
                        else -> com.torve.android.tv.components.tvSettingsLabel("Movies and TV Shows")
                    },
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (submittedQuery == null) {
                            mediaType = mediaTypes[(mediaTypes.indexOf(mediaType) + 1) % mediaTypes.size]
                        }
                    },
                )
                if (!isNew) {
                    TvWorkflowAction(
                        label = if (enabled) stringResource(R.string.tv_home_layout_enabled)
                            else stringResource(R.string.tv_home_layout_disabled),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { enabled = !enabled },
                    )
                }
                TvClickToEditOutlinedTextField(
                    value = aiQuery,
                    onValueChange = {
                        aiQuery = it
                        submittedQuery = null
                        suggestionFilters = null
                        error = null
                    },
                    label = { Text(stringResource(R.string.tv_home_layout_ai_prompt)) },
                    placeholder = { Text(stringResource(R.string.tv_home_layout_ai_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val titleCount = suggestionFilters?.let { it.catalogueTitles.size + it.specificTmdbIds.size }
                val subtitle = when {
                    submittedQuery != null -> stringResource(R.string.tv_home_layout_ai_searching)
                    titleCount != null && titleCount > 0 -> stringResource(R.string.tv_home_layout_ai_title_count, titleCount)
                    suggestionFilters != null -> stringResource(R.string.tv_home_layout_ai_ready)
                    else -> null
                }
                TvWorkflowAction(
                    label = stringResource(R.string.tv_home_layout_ai_search),
                    subtitle = subtitle,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { if (aiAvailable) submittedQuery = aiQuery },
                )
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ruby) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                if (!isNew) {
                    TvWorkflowAction(stringResource(R.string.common_delete), { deleteConfirmation = true }, destructive = true)
                }
                TvWorkflowAction(stringResource(R.string.tv_home_layout_save), {
                    if (!canSave || saved) return@TvWorkflowAction
                    val draft = section.copy(
                        title = title.trim(),
                        mediaType = mediaType,
                        enabled = enabled,
                        filters = suggestionFilters ?: section.filters,
                    )
                    if (isNew && suggestionFilters != null && duplicateExists(draft)) {
                        error = duplicateMessage
                    } else {
                        saved = true
                        onSave(draft)
                    }
                })
            }
        }
    }
}

private suspend fun centerHomeLayoutRow(
    listState: LazyListState,
    itemIndex: Int,
) {
    // Wait until the reordered keyed row has reached the new list position.
    yield()
    repeat(2) { withFrameNanos { } }

    val layoutInfo = listState.layoutInfo
    val visibleTarget = layoutInfo.visibleItemsInfo.firstOrNull { it.index == itemIndex }
    val typicalRowSize = visibleTarget?.size
        ?: layoutInfo.visibleItemsInfo
            .filter { it.index >= HOME_LAYOUT_STATIC_ITEM_COUNT }
            .map { it.size }
            .average()
            .takeIf { !it.isNaN() }
            ?.toInt()
        ?: 72
    val viewportSize = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
    val centeredOffset = -((viewportSize - typicalRowSize).coerceAtLeast(0) / 2)
    listState.animateScrollToItem(itemIndex, centeredOffset)
}

@Composable
private fun HomeSectionRow(
    title: String,
    enabled: Boolean,
    isCustom: Boolean,
    railFocusRequester: FocusRequester,
    focusRequester: FocusRequester,
    onContentFocused: (FocusRequester) -> Unit,
    isMoveMode: Boolean,
    onToggleMoveMode: () -> Unit,
    onExitMoveMode: () -> Unit,
    onToggle: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (focused) 1.02f else 1f, label = "sectionScale")
    val borderColor by animateColorAsState(
        targetValue = when {
            isMoveMode && focused -> AmberLight
            focused -> Amber
            else -> Color.Transparent
        },
        label = "sectionBorder",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .focusProperties { left = railFocusRequester }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onContentFocused(focusRequester)
            }
            .onPreviewKeyEvent { event ->
                if (!focused || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionRight -> {
                        if (!isMoveMode) {
                            onToggleMoveMode()
                            true
                        } else {
                            false
                        }
                    }
                    Key.DirectionLeft -> {
                        if (isMoveMode) {
                            onExitMoveMode()
                            true
                        } else {
                            false
                        }
                    }
                    Key.DirectionUp -> {
                        if (isMoveMode) {
                            onMoveUp()
                            true
                        } else {
                            false
                        }
                    }
                    Key.DirectionDown -> {
                        if (isMoveMode) {
                            onMoveDown()
                            true
                        } else {
                            false
                        }
                    }
                    Key.DirectionCenter,
                    Key.Enter,
                    Key.NumPadEnter
                    -> {
                        if (isMoveMode) {
                            onExitMoveMode()
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle,
            )
            .zIndex(if (focused) 1f else 0f)
            .scale(if (fireSettings) 1f else scale)
            .border(
                width = 2.dp,
                color = borderColor,
                shape = RoundedCornerShape(if (fireSettings) 6.dp else 16.dp),
            )
            .background(
                color = if (fireSettings) {
                    if (focused) Color(0xFF30291B) else Color.Transparent
                } else if (focused) Graphite.copy(alpha = 0.5f) else Charcoal.copy(alpha = 0.5f),
                shape = RoundedCornerShape(if (fireSettings) 6.dp else 16.dp),
            )
            .padding(horizontal = 18.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            if (!fireSettings || isMoveMode) Text(
                text = com.torve.android.tv.components.tvSettingsLabel(if (isMoveMode) {
                    "UP/DOWN: reorder  •  LEFT or OK: finish"
                } else if (isCustom) {
                    "OK: edit  •  RIGHT: reorder"
                } else {
                    "OK: toggle  •  RIGHT: reorder"
                }),
                style = MaterialTheme.typography.labelSmall,
                color = if (isMoveMode) Amber else Silver,
            )
        }
        Text(
            text = if (enabled) stringResource(R.string.tv_home_layout_enabled)
                   else stringResource(R.string.tv_home_layout_disabled),
            style = MaterialTheme.typography.bodySmall,
            color = if (enabled) Amber else Ash,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
